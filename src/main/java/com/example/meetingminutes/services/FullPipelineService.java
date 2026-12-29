package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.MeetingDtos.JobDto;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.model.Enums.JobStatus;
import com.example.meetingminutes.model.Enums.JobType;
import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.MeetingMinutesEntity;
import com.example.meetingminutes.model.ProcessingJobEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.services.SpeechToTextService.TranscriptionResult;
import com.example.meetingminutes.util.SecuritySanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Runs the full real AI pipeline (Transcription -> Optional Translation -> Meeting Minutes)
 * from a single user click in a background thread after the database commit.
 * Never fabricates output and records partial step warnings honestly.
 */
@Service
public class FullPipelineService {

    private static final Logger log = LoggerFactory.getLogger(FullPipelineService.class);

    public record PipelineStatusResponse(
            String meetingStatus,
            JobDto job,
            boolean hasTranscript,
            int segmentCount,
            String detectedLanguage,
            List<String> translatedLanguages,
            boolean hasMinutes,
            boolean minutesApproved
    ) {}

    private final MeetingRepository meetingRepo;
    private final AudioRecordingRepository audioRepo;
    private final ProcessingJobRepository jobRepo;
    private final TranscriptRepository transcriptRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final SpeakerRepository speakerRepo;
    private final TranslationRepository translationRepo;
    private final MeetingMinutesRepository minutesRepo;
    private final AudioStorageService storageService;
    private final AiCapabilitiesService capabilities;
    private final SpeechToTextService sttService;
    private final TranslationService translationService;
    private final MeetingSummaryService summaryService;
    private final TranscriptionJobService transcriptionJobService;
    private final Executor aiTaskExecutor;
    private final TransactionTemplate txTemplate;

    public FullPipelineService(
            MeetingRepository meetingRepo,
            AudioRecordingRepository audioRepo,
            ProcessingJobRepository jobRepo,
            TranscriptRepository transcriptRepo,
            TranscriptSegmentRepository segmentRepo,
            SpeakerRepository speakerRepo,
            TranslationRepository translationRepo,
            MeetingMinutesRepository minutesRepo,
            AudioStorageService storageService,
            AiCapabilitiesService capabilities,
            SpeechToTextService sttService,
            TranslationService translationService,
            MeetingSummaryService summaryService,
            TranscriptionJobService transcriptionJobService,
            @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
            PlatformTransactionManager transactionManager
    ) {
        this.meetingRepo = meetingRepo;
        this.audioRepo = audioRepo;
        this.jobRepo = jobRepo;
        this.transcriptRepo = transcriptRepo;
        this.segmentRepo = segmentRepo;
        this.speakerRepo = speakerRepo;
        this.translationRepo = translationRepo;
        this.minutesRepo = minutesRepo;
        this.storageService = storageService;
        this.capabilities = capabilities;
        this.sttService = sttService;
        this.translationService = translationService;
        this.summaryService = summaryService;
        this.transcriptionJobService = transcriptionJobService;
        this.aiTaskExecutor = aiTaskExecutor;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public PipelineStatusResponse getStatus(String meetingId, String ownerId) {
        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        ProcessingJobEntity job = jobRepo.findFirstByMeetingIdAndJobTypeOrderByCreatedAtDesc(
                meetingId, JobType.transcription).orElse(null);

        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        int segCount = tx == null ? 0
                : segmentRepo.findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId()).size();
        List<String> langs = tx == null ? List.of()
                : translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(tx.getId()).stream()
                        .map(t -> t.getTargetLanguage()).toList();
        MeetingMinutesEntity mm = minutesRepo.findByMeetingId(meetingId).orElse(null);

        return new PipelineStatusResponse(
                m.getStatus().name(),
                MeetingService.toJobDto(job),
                tx != null,
                segCount,
                tx != null ? tx.getDetectedLanguage() : m.getOriginalLanguage(),
                langs,
                mm != null,
                mm != null && mm.getApprovedAt() != null && !mm.getApprovedAt().isBlank()
        );
    }

    @Transactional
    public JobDto enqueueFullPipeline(
            String meetingId,
            String ownerId,
            String audioId,
            String languageHint,
            String targetLanguage,
            boolean forceOverwrite
    ) {
        MeetingEntity meeting = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        if (languageHint != null && !languageHint.isBlank() && !SecuritySanitizer.isValidLanguageCode(languageHint)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LANGUAGE", "Invalid spoken language hint.");
        }
        String cleanTarget = (targetLanguage != null && !targetLanguage.isBlank()) ? targetLanguage.trim() : null;
        if (cleanTarget != null && !SecuritySanitizer.isValidLanguageCode(cleanTarget)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LANGUAGE", "Invalid target translation language.");
        }

        AudioRecordingEntity audio = (audioId != null && !audioId.isBlank())
                ? audioRepo.findByIdAndMeetingId(audioId, meetingId)
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_AUDIO_RECORDING", "Selected audio recording not found."))
                : audioRepo.findFirstByMeetingIdOrderByCreatedAtDesc(meetingId)
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_AUDIO_RECORDING",
                                "Record or upload audio before running the full pipeline."));

        String sttProvider = capabilities.resolveTranscriptionProvider();
        String llmProvider = capabilities.resolveLlmProvider();
        if (sttProvider == null) {
            throw new ProviderNotConfiguredException(
                    "No transcription AI provider is configured. Set DEEPGRAM_API_KEY, ASSEMBLYAI_API_KEY, OPENAI_API_KEY, GROQ_API_KEY, or GEMINI_API_KEY in server environment variables.");
        }
        if (llmProvider == null) {
            throw new ProviderNotConfiguredException(
                    "No LLM AI provider is configured for translation/minutes. Set OPENAI_API_KEY, GROQ_API_KEY, GEMINI_API_KEY, or ANTHROPIC_API_KEY in server environment variables.");
        }

        if (!forceOverwrite) {
            TranscriptEntity existingTx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
            if (existingTx != null && (segmentRepo.countManualChanges(existingTx.getId()) > 0
                    || speakerRepo.existsByTranscriptIdAndManuallyRenamedTrue(existingTx.getId()))) {
                throw new ApiException(HttpStatus.CONFLICT, "MANUAL_EDITS_EXIST",
                        "This transcript contains manual edits or speaker renames. Confirm overwrite to re-run the full pipeline.");
            }
            MeetingMinutesEntity existingMin = minutesRepo.findByMeetingId(meetingId).orElse(null);
            if (existingMin != null && existingMin.isManuallyEdited()) {
                throw new ApiException(HttpStatus.CONFLICT, "MANUAL_EDITS_EXIST",
                        "These meeting minutes contain manual edits. Confirm overwrite to re-run the full pipeline.");
            }
        }

        ProcessingJobEntity active = jobRepo
                .findFirstByMeetingIdAndJobTypeAndStatusInOrderByCreatedAtDesc(
                        meetingId, JobType.transcription, List.of(JobStatus.queued, JobStatus.processing))
                .orElse(null);
        if (active != null) {
            return MeetingService.toJobDto(active);
        }

        String now = Instant.now().toString();
        ProcessingJobEntity job = new ProcessingJobEntity();
        job.setId(UUID.randomUUID().toString());
        job.setMeeting(meeting);
        job.setJobType(JobType.transcription);
        job.setTargetLanguage(cleanTarget);
        job.setProvider(sttProvider);
        job.setStatus(JobStatus.queued);
        job.setProgressStage("queued");
        job.setAttempts(1);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobRepo.save(job);

        meeting.setStatus(MeetingStatus.transcribing);
        meeting.setUpdatedAt(now);
        meetingRepo.save(meeting);

        final String jobId = job.getId();
        final String storageKey = audio.getStorageKey();
        final String mime = audio.getMimeType();
        final String origName = audio.getOriginalFilename();
        final String recId = audio.getId();
        final String hint = (languageHint != null && !languageHint.isBlank()) ? languageHint.trim() : null;

        Runnable dispatch = () -> aiTaskExecutor.execute(() -> executePipeline(
                jobId, meetingId, recId, storageKey, mime, origName, hint, cleanTarget, ownerId, forceOverwrite));

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }

        return MeetingService.toJobDto(job);
    }

    private void executePipeline(
            String jobId, String meetingId, String audioId, String storageKey,
            String mimeType, String originalFilename, String languageHint, String targetLanguage,
            String ownerId, boolean forceOverwrite
    ) {
        long startNanos = System.nanoTime();
        List<String> warnings = new ArrayList<>();
        String infoNote = null;
        String currentStage = "reading_audio";
        try {
            // Step 1: Speech-to-text transcription
            updateStage(jobId, currentStage, JobStatus.processing, null);
            byte[] audioBytes = storageService.readBytes(storageKey);

            currentStage = "transcribing";
            TranscriptionResult txResult = sttService.transcribe(
                    audioBytes, mimeType, originalFilename, languageHint,
                    (stage, extId) -> updateStage(jobId, stage, JobStatus.processing, null)
            );

            currentStage = "saving_transcript";
            updateStage(jobId, currentStage, JobStatus.processing, null);
            // Save transcript WITHOUT closing the job yet so translation & minutes continue under the same job
            transcriptionJobService.persistTranscriptionResult(
                    jobId, meetingId, audioId, ownerId, forceOverwrite, txResult, false);

            int segCount = txResult.diarization().segments().size();
            if (segCount == 0) {
                warnings.add("No intelligible speech was detected in this recording, so translation and minutes generation were skipped.");
                finishJob(jobId, warnings, null);
                return;
            }

            // Step 2: Translation (if requested and different from detected language)
            if (targetLanguage != null && !targetLanguage.isBlank()) {
                String detected = txResult.detectedLanguage();
                if (detected != null && detected.equalsIgnoreCase(targetLanguage)) {
                    infoNote = "Spoken audio was already detected as " + detected + ", so translation was skipped.";
                } else {
                    currentStage = "translating_to_" + targetLanguage;
                    updateStage(jobId, currentStage, JobStatus.processing, null);
                    try {
                        var trRes = translationService.generateTranslation(meetingId, ownerId, targetLanguage, forceOverwrite);
                        if (trRes.warningNote() != null && !trRes.warningNote().isBlank()) {
                            warnings.add("Translation note: " + trRes.warningNote());
                        }
                    } catch (Exception trErr) {
                        log.warn("Pipeline {} translation step failed: {}", jobId, trErr.getMessage());
                        warnings.add("Translation failed (" + safeMsg(trErr) + "). Transcript was preserved — retry on the Translation screen.");
                    }
                }
            }

            // Step 3: Meeting Minutes (draft requiring human review/approval before official export)
            currentStage = "generating_minutes";
            updateStage(jobId, currentStage, JobStatus.processing, null);
            try {
                summaryService.generateAndPersist(meetingId, ownerId, forceOverwrite);
            } catch (Exception minErr) {
                log.warn("Pipeline {} minutes step failed: {}", jobId, minErr.getMessage());
                warnings.add("Minutes generation failed (" + safeMsg(minErr) + "). Transcript was preserved — retry on the Meeting Minutes screen.");
            }

            finishJob(jobId, warnings, infoNote);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("Full pipeline job {} finished in {} ms ({} warning(s))", jobId, elapsedMs, warnings.size());
        } catch (ApiException e) {
            log.warn("Full pipeline job {} failed at stage {} [{}]: {}", jobId, currentStage, e.getCode(), e.getMessage());
            markFailed(jobId, meetingId, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("Unexpected failure in full pipeline job {} at stage {} ({}): {}",
                    jobId, currentStage, e.getClass().getSimpleName(), e.getMessage(), e);
            markFailed(jobId, meetingId, "PIPELINE_FAILED",
                    "Processing failed at step \"" + currentStage.replace('_', ' ')
                            + "\". Please verify audio integrity, provider settings, and server logs.");
        }
    }

    private void updateStage(String jobId, String stage, JobStatus st, String errMsg) {
        txTemplate.executeWithoutResult(status -> {
            ProcessingJobEntity job = jobRepo.findById(jobId).orElse(null);
            if (job == null) return;
            String now = Instant.now().toString();
            job.setStatus(st);
            job.setProgressStage(stage);
            if (errMsg != null) job.setErrorMessage(errMsg);
            if (job.getStartedAt() == null) job.setStartedAt(now);
            job.setUpdatedAt(now);
            jobRepo.save(job);
        });
    }

    private void finishJob(String jobId, List<String> warnings, String infoNote) {
        txTemplate.executeWithoutResult(status -> {
            ProcessingJobEntity job = jobRepo.findById(jobId).orElse(null);
            if (job == null) return;
            String now = Instant.now().toString();
            job.setStatus(JobStatus.completed);
            job.setProgressStage(warnings.isEmpty() ? "completed" : "completed_with_warnings");
            job.setErrorCode(warnings.isEmpty() ? null : "PARTIAL_WARNING");
            job.setErrorMessage(warnings.isEmpty() ? infoNote : String.join(" ", warnings));
            job.setCompletedAt(now);
            job.setUpdatedAt(now);
            jobRepo.save(job);
        });
    }

    private void markFailed(String jobId, String meetingId, String code, String message) {
        txTemplate.executeWithoutResult(status -> {
            String now = Instant.now().toString();
            ProcessingJobEntity job = jobRepo.findById(jobId).orElse(null);
            if (job != null) {
                job.setStatus(JobStatus.failed);
                job.setProgressStage("failed");
                job.setErrorCode(code);
                job.setErrorMessage(message);
                job.setCompletedAt(now);
                job.setUpdatedAt(now);
                jobRepo.save(job);
            }
            MeetingEntity m = meetingRepo.findById(meetingId).orElse(null);
            if (m != null) {
                m.setStatus(transcriptRepo.existsByMeetingId(meetingId) ? MeetingStatus.transcribed : MeetingStatus.failed);
                m.setUpdatedAt(now);
                meetingRepo.save(m);
            }
        });
    }

    private static String safeMsg(Exception e) {
        if (e instanceof ApiException ae && ae.getMessage() != null && !ae.getMessage().isBlank()) {
            return ae.getMessage();
        }
        return "provider error";
    }
}
