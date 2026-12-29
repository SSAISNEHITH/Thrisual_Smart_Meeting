package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.MeetingDtos.JobDto;
import com.example.meetingminutes.dto.TranscriptDtos.JobStatusResponse;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.model.Enums.*;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.ProcessingJobEntity;
import com.example.meetingminutes.model.SpeakerEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.model.TranscriptRevisionEntity;
import com.example.meetingminutes.model.TranscriptSegmentEntity;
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
import java.util.*;
import java.util.concurrent.Executor;

@Service
public class TranscriptionJobService {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionJobService.class);

    private final MeetingRepository meetingRepo;
    private final AudioRecordingRepository audioRepo;
    private final ProcessingJobRepository jobRepo;
    private final TranscriptRepository transcriptRepo;
    private final SpeakerRepository speakerRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final TranscriptRevisionRepository revisionRepo;
    private final TranslationRepository translationRepo;
    private final TranslationSegmentRepository translationSegmentRepo;
    private final UserRepository userRepo;
    private final AudioStorageService storageService;
    private final AiCapabilitiesService capabilities;
    private final SpeechToTextService sttService;
    private final Executor aiTaskExecutor;
    private final TransactionTemplate txTemplate;

    public TranscriptionJobService(
            MeetingRepository meetingRepo,
            AudioRecordingRepository audioRepo,
            ProcessingJobRepository jobRepo,
            TranscriptRepository transcriptRepo,
            SpeakerRepository speakerRepo,
            TranscriptSegmentRepository segmentRepo,
            TranscriptRevisionRepository revisionRepo,
            TranslationRepository translationRepo,
            TranslationSegmentRepository translationSegmentRepo,
            UserRepository userRepo,
            AudioStorageService storageService,
            AiCapabilitiesService capabilities,
            SpeechToTextService sttService,
            @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
            PlatformTransactionManager transactionManager
    ) {
        this.meetingRepo = meetingRepo;
        this.audioRepo = audioRepo;
        this.jobRepo = jobRepo;
        this.transcriptRepo = transcriptRepo;
        this.speakerRepo = speakerRepo;
        this.segmentRepo = segmentRepo;
        this.revisionRepo = revisionRepo;
        this.translationRepo = translationRepo;
        this.translationSegmentRepo = translationSegmentRepo;
        this.userRepo = userRepo;
        this.storageService = storageService;
        this.capabilities = capabilities;
        this.sttService = sttService;
        this.aiTaskExecutor = aiTaskExecutor;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public int recoverInterruptedJobs() {
        List<ProcessingJobEntity> stuck = jobRepo.findByStatusIn(List.of(JobStatus.queued, JobStatus.processing));
        String now = Instant.now().toString();
        for (ProcessingJobEntity j : stuck) {
            j.setStatus(JobStatus.failed);
            j.setProgressStage("interrupted");
            j.setErrorCode("SERVER_RESTARTED");
            j.setErrorMessage("Processing was interrupted by a server restart. You can safely retry.");
            j.setCompletedAt(now);
            j.setUpdatedAt(now);
            jobRepo.save(j);
        }
        for (MeetingEntity m : meetingRepo.findByStatus(MeetingStatus.transcribing)) {
            if (transcriptRepo.existsByMeetingId(m.getId())) m.setStatus(MeetingStatus.transcribed);
            else if (audioRepo.countByMeetingId(m.getId()) > 0) m.setStatus(MeetingStatus.audio_ready);
            else m.setStatus(MeetingStatus.draft);
            m.setUpdatedAt(now);
            meetingRepo.save(m);
        }
        return stuck.size();
    }

    @Transactional(readOnly = true)
    public JobStatusResponse getStatus(String meetingId, String ownerId) {
        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        ProcessingJobEntity job = jobRepo.findFirstByMeetingIdAndJobTypeOrderByCreatedAtDesc(meetingId, JobType.transcription).orElse(null);
        return new JobStatusResponse(m.getStatus().name(), MeetingService.toJobDto(job));
    }

    @Transactional
    public JobDto enqueueTranscription(String meetingId, String ownerId, String audioId, String languageHint, boolean forceOverwrite) {
        MeetingEntity meeting = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        if (languageHint != null && !languageHint.isBlank() && !SecuritySanitizer.isValidLanguageCode(languageHint)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LANGUAGE", "Invalid BCP-47 language hint.");
        }

        AudioRecordingEntity audio = (audioId != null && !audioId.isBlank())
                ? audioRepo.findByIdAndMeetingId(audioId, meetingId)
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_AUDIO_RECORDING", "Selected audio recording not found."))
                : audioRepo.findFirstByMeetingIdOrderByCreatedAtDesc(meetingId)
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_AUDIO_RECORDING",
                                "Record or upload audio before generating a transcript."));

        String provider = capabilities.resolveTranscriptionProvider();
        if (provider == null) {
            throw new ProviderNotConfiguredException(
                    "No transcription AI provider is configured. Set DEEPGRAM_API_KEY, ASSEMBLYAI_API_KEY, OPENAI_API_KEY, GROQ_API_KEY, or GEMINI_API_KEY in server environment variables."
            );
        }

        // Prevent silently overwriting manual user corrections
        TranscriptEntity existingTx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (existingTx != null && !forceOverwrite) {
            boolean hasEdits = segmentRepo.countManualChanges(existingTx.getId()) > 0
                    || speakerRepo.existsByTranscriptIdAndManuallyRenamedTrue(existingTx.getId());
            if (hasEdits) {
                throw new ApiException(HttpStatus.CONFLICT, "MANUAL_EDITS_EXIST",
                        "This transcript contains manual edits or speaker renames. Confirm overwrite before regenerating (previous text is archived in revision history).");
            }
        }

        // Avoid duplicate concurrent jobs & double billing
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
        job.setProvider(provider);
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
        final String origFilename = audio.getOriginalFilename();
        final String recId = audio.getId();
        final String hint = languageHint != null ? languageHint.trim() : null;

        // Dispatch async work ONLY after DB commit so the worker sees the queued job row reliably.
        Runnable dispatch = () -> aiTaskExecutor.execute(
                () -> executeJob(jobId, meetingId, recId, storageKey, mime, origFilename, hint, ownerId, forceOverwrite));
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

    private void executeJob(
            String jobId, String meetingId, String audioId, String storageKey,
            String mimeType, String originalFilename, String languageHint, String ownerId, boolean forceOverwrite
    ) {
        long startNanos = System.nanoTime();
        String currentStage = "reading_audio";
        try {
            updateStage(jobId, currentStage, null, true);
            byte[] audioBytes = storageService.readBytes(storageKey);
            log.info("Transcription job {} started ({} bytes, mime={})", jobId, audioBytes.length, mimeType);

            currentStage = "transcribing";
            TranscriptionResult result = sttService.transcribe(
                    audioBytes, mimeType, originalFilename, languageHint,
                    (stage, extId) -> updateStage(jobId, stage, extId, false)
            );

            currentStage = "saving_transcript";
            updateStage(jobId, currentStage, null, false);
            persistTranscriptionResult(jobId, meetingId, audioId, ownerId, forceOverwrite, result);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("Transcription job {} completed via {} ({}) in {} ms ({} segment(s))",
                    jobId, result.provider(), result.model(), elapsedMs, result.diarization().segments().size());
        } catch (ApiException e) {
            log.warn("Transcription job {} failed at stage {} [{}]: {}", jobId, currentStage, e.getCode(), e.getMessage());
            markFailed(jobId, meetingId, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("Unexpected failure in transcription job {} at stage {}: {}", jobId, currentStage, e.getMessage(), e);
            markFailed(jobId, meetingId, "TRANSCRIPTION_FAILED",
                    "Transcription failed due to an unexpected error. Please verify audio integrity and provider configuration.");
        }
    }

    private void updateStage(String jobId, String stage, String externalJobId, boolean setStarted) {
        // Use TransactionTemplate to avoid Spring @Transactional self-invocation bypass
        txTemplate.executeWithoutResult(status -> {
            ProcessingJobEntity job = jobRepo.findById(jobId).orElse(null);
            if (job == null) return;
            String now = Instant.now().toString();
            job.setStatus(JobStatus.processing);
            job.setProgressStage(stage);
            if (externalJobId != null) job.setExternalJobId(externalJobId);
            if (setStarted && job.getStartedAt() == null) job.setStartedAt(now);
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

    private void persistTranscriptionResult(
            String jobId, String meetingId, String audioId, String ownerId,
            boolean forceOverwrite, TranscriptionResult result
    ) {
        persistTranscriptionResult(jobId, meetingId, audioId, ownerId, forceOverwrite, result, true);
    }

    void persistTranscriptionResult(
            String jobId, String meetingId, String audioId, String ownerId,
            boolean forceOverwrite, TranscriptionResult result, boolean markJobCompleted
    ) {
        txTemplate.executeWithoutResult(status -> doPersistTranscriptionResult(
                jobId, meetingId, audioId, ownerId, forceOverwrite, result, markJobCompleted));
    }

    private void doPersistTranscriptionResult(
            String jobId, String meetingId, String audioId, String ownerId,
            boolean forceOverwrite, TranscriptionResult result, boolean markJobCompleted
    ) {
        String now = Instant.now().toString();
        MeetingEntity meeting = meetingRepo.findById(meetingId).orElseThrow();
        AudioRecordingEntity audio = audioRepo.findById(audioId).orElse(null);

        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (tx != null) {
            // Archive prior transcript text in revision history before replacing
            List<TranscriptSegmentEntity> oldSegs = segmentRepo
                    .findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());
            StringBuilder snapshot = new StringBuilder();
            for (TranscriptSegmentEntity os : oldSegs) {
                if (!snapshot.isEmpty()) snapshot.append('\n');
                snapshot.append(os.getText());
            }
            TranscriptRevisionEntity arch = new TranscriptRevisionEntity();
            arch.setId(UUID.randomUUID().toString());
            arch.setTranscript(tx);
            arch.setAction(RevisionAction.ai_generated);
            arch.setPreviousText(snapshot.toString());
            arch.setMetadataJson("{\"reason\":\"retranscribed\",\"forceOverwrite\":" + forceOverwrite + "}");
            arch.setCreatedBy(userRepo.getReferenceById(ownerId));
            arch.setCreatedAt(now);
            revisionRepo.save(arch);

            // Remove child rows in FK-safe order and FLUSH before inserting new speakers/segments.
            // Without flush(), Hibernate can execute INSERT before DELETE and violate uk_speakers_transcript_raw.
            var existingTranslations = translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(tx.getId());
            for (var tr : existingTranslations) {
                translationSegmentRepo.deleteByTranslationId(tr.getId());
            }
            if (!existingTranslations.isEmpty()) {
                translationSegmentRepo.flush();
            }
            segmentRepo.deleteByTranscriptId(tx.getId());
            segmentRepo.flush();
            speakerRepo.deleteByTranscriptId(tx.getId());
            speakerRepo.flush();
            tx.setRevisionNumber(tx.getRevisionNumber() + 1);
        } else {
            tx = new TranscriptEntity();
            tx.setId(UUID.randomUUID().toString());
            tx.setMeeting(meeting);
            tx.setRevisionNumber(1);
            tx.setCreatedAt(now);
        }

        tx.setAudioRecording(audio);
        tx.setProvider(result.provider());
        tx.setModel(result.model());
        tx.setDetectedLanguage(result.detectedLanguage());
        tx.setLanguageConfidence(result.languageConfidence());
        tx.setDiarizationStatus(result.diarization().status());
        tx.setDiarizationNote(result.diarization().note());
        if (result.durationSeconds() != null) tx.setDurationSeconds(result.durationSeconds());
        tx.setUpdatedAt(now);
        transcriptRepo.save(tx);

        Map<String, SpeakerEntity> speakerByRaw = new HashMap<>();
        for (var sp : result.diarization().speakers()) {
            SpeakerEntity se = new SpeakerEntity();
            se.setId(UUID.randomUUID().toString());
            se.setTranscript(tx);
            se.setRawLabel(sp.rawLabel());
            se.setDisplayName(sp.displayName());
            se.setManuallyRenamed(false);
            se.setCreatedAt(now);
            se.setUpdatedAt(now);
            speakerRepo.save(se);
            speakerByRaw.put(sp.rawLabel(), se);
        }

        int idx = 0;
        for (var seg : result.diarization().segments()) {
            TranscriptSegmentEntity entity = new TranscriptSegmentEntity();
            entity.setId(UUID.randomUUID().toString());
            entity.setTranscript(tx);
            entity.setSpeaker(seg.speakerRawLabel() != null ? speakerByRaw.get(seg.speakerRawLabel()) : null);
            entity.setSegmentIndex(idx++);
            entity.setStartMs(seg.startMs());
            entity.setEndMs(seg.endMs());
            entity.setOriginalText(seg.text());
            entity.setText(seg.text());
            entity.setConfidence(seg.confidence());
            entity.setManuallyEdited(false);
            entity.setManualAddition(false);
            entity.setDeleted(false);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            segmentRepo.save(entity);
        }

        TranscriptRevisionEntity rev = new TranscriptRevisionEntity();
        rev.setId(UUID.randomUUID().toString());
        rev.setTranscript(tx);
        rev.setAction(RevisionAction.ai_generated);
        rev.setNewText("Generated " + idx + " segment(s) via " + result.provider() + " (" + result.model() + ").");
        rev.setCreatedBy(userRepo.getReferenceById(ownerId));
        rev.setCreatedAt(now);
        revisionRepo.save(rev);

        if (audio != null && result.durationSeconds() != null) {
            audio.setDurationSeconds(result.durationSeconds());
            audioRepo.save(audio);
        }

        meeting.setStatus(MeetingStatus.transcribed);
        if (result.detectedLanguage() != null) meeting.setOriginalLanguage(result.detectedLanguage());
        if (result.durationSeconds() != null) meeting.setDurationSeconds(result.durationSeconds());
        meeting.setUpdatedAt(now);
        meetingRepo.save(meeting);

        if (markJobCompleted) {
            ProcessingJobEntity job = jobRepo.findById(jobId).orElse(null);
            if (job != null) {
                job.setStatus(JobStatus.completed);
                job.setProgressStage("completed");
                job.setCompletedAt(now);
                job.setUpdatedAt(now);
                jobRepo.save(job);
            }
        }
    }
}
