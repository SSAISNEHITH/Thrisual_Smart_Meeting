package com.example.meetingminutes.services;

import com.example.meetingminutes.dao.MeetingSummaryDao;
import com.example.meetingminutes.dto.MeetingDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.model.Enums.JobStatus;
import com.example.meetingminutes.model.Enums.JobType;
import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.MeetingMinutesEntity;
import com.example.meetingminutes.model.ParticipantEntity;
import com.example.meetingminutes.model.ProcessingJobEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.model.Enums.TranslationSegmentStatus;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.util.SecuritySanitizer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class MeetingService {

    private final MeetingRepository meetingRepo;
    private final UserRepository userRepo;
    private final ParticipantRepository participantRepo;
    private final AudioRecordingRepository audioRepo;
    private final TranscriptRepository transcriptRepo;
    private final TranslationRepository translationRepo;
    private final TranslationSegmentRepository translationSegmentRepo;
    private final MeetingMinutesRepository minutesRepo;
    private final ProcessingJobRepository jobRepo;
    private final TranscriptRevisionRepository revisionRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final SpeakerRepository speakerRepo;
    private final ActionItemRepository actionItemRepo;
    private final MeetingSummaryDao summaryDao;
    private final AudioStorageService storageService;

    public MeetingService(
            MeetingRepository meetingRepo,
            UserRepository userRepo,
            ParticipantRepository participantRepo,
            AudioRecordingRepository audioRepo,
            TranscriptRepository transcriptRepo,
            TranscriptRevisionRepository revisionRepo,
            TranscriptSegmentRepository segmentRepo,
            SpeakerRepository speakerRepo,
            TranslationRepository translationRepo,
            TranslationSegmentRepository translationSegmentRepo,
            MeetingMinutesRepository minutesRepo,
            ActionItemRepository actionItemRepo,
            ProcessingJobRepository jobRepo,
            MeetingSummaryDao summaryDao,
            AudioStorageService storageService
    ) {
        this.meetingRepo = meetingRepo;
        this.userRepo = userRepo;
        this.participantRepo = participantRepo;
        this.audioRepo = audioRepo;
        this.transcriptRepo = transcriptRepo;
        this.revisionRepo = revisionRepo;
        this.segmentRepo = segmentRepo;
        this.speakerRepo = speakerRepo;
        this.translationRepo = translationRepo;
        this.translationSegmentRepo = translationSegmentRepo;
        this.minutesRepo = minutesRepo;
        this.actionItemRepo = actionItemRepo;
        this.jobRepo = jobRepo;
        this.summaryDao = summaryDao;
        this.storageService = storageService;
    }

    @Transactional(readOnly = true)
    public PagedMeetingsResponse listMeetings(String ownerId, String search, int page, int limit) {
        return listMeetings(ownerId, search, null, page, limit);
    }

    @Transactional(readOnly = true)
    public PagedMeetingsResponse listMeetings(String ownerId, String search, String status, int page, int limit) {
        int safePage = Math.max(1, page);
        int safeLimit = Math.min(50, Math.max(1, limit));
        var paged = summaryDao.findMeetingsPaged(ownerId, search, status, safePage, safeLimit);
        var stats = summaryDao.getOwnerStats(ownerId);
        int totalPages = Math.max(1, (int) Math.ceil((double) paged.totalCount() / safeLimit));
        return new PagedMeetingsResponse(paged.items(), new PaginationDto(safePage, safeLimit, paged.totalCount(), totalPages), stats);
    }

    @Transactional
    public MeetingDetailResponse createMeeting(String ownerId, CreateMeetingRequest req) {
        String title = SecuritySanitizer.sanitizeSingleLine(req.title());
        if (title.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Meeting title is required.");
        }

        if (req.idempotencyKey() != null && !req.idempotencyKey().isBlank()) {
            String key = req.idempotencyKey().trim();
            Optional<MeetingEntity> existing = meetingRepo.findByIdempotencyKeyAndOwnerId(key, ownerId);
            if (existing.isPresent()) {
                return getMeetingDetail(existing.get().getId(), ownerId);
            }
        }

        String now = Instant.now().toString();
        MeetingEntity meeting = new MeetingEntity();
        meeting.setId(UUID.randomUUID().toString());
        meeting.setOwner(userRepo.getReferenceById(ownerId));
        meeting.setTitle(title);
        meeting.setMeetingDate(req.meetingDate().trim());
        meeting.setDescription(SecuritySanitizer.sanitizeMultiLine(req.description()));
        meeting.setStatus(MeetingStatus.draft);
        meeting.setIdempotencyKey(req.idempotencyKey() != null && !req.idempotencyKey().isBlank()
                ? req.idempotencyKey().trim() : null);
        meeting.setCreatedAt(now);
        meeting.setUpdatedAt(now);
        meetingRepo.save(meeting);

        for (String name : cleanParticipants(req.participants())) {
            participantRepo.save(new ParticipantEntity(UUID.randomUUID().toString(), meeting, name, now));
        }

        return getMeetingDetail(meeting.getId(), ownerId);
    }

    @Transactional(readOnly = true)
    public MeetingDetailResponse getMeetingDetail(String meetingId, String ownerId) {
        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        List<ParticipantDto> participants = participantRepo.findByMeetingIdOrderByCreatedAtAscIdAsc(meetingId).stream()
                .map(p -> new ParticipantDto(p.getId(), p.getName())).toList();

        List<AudioRecordingDto> audios = audioRepo.findByMeetingIdOrderByCreatedAtDesc(meetingId).stream()
                .map(a -> new AudioRecordingDto(a.getId(), a.getOriginalFilename(), a.getMimeType(),
                        a.getFileSizeBytes(), a.getDurationSeconds(), a.getSource().name(), a.getSha256Hash(), a.getCreatedAt()))
                .toList();

        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        TranscriptSummaryDto txDto = tx == null ? null : new TranscriptSummaryDto(
                tx.getId(), tx.getProvider(), tx.getModel(), tx.getDetectedLanguage(),
                tx.getDiarizationStatus().name(), tx.getRevisionNumber(), tx.getUpdatedAt()
        );

        List<TranslationSummaryDto> translations = tx == null ? List.of() :
                translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(tx.getId()).stream()
                        .map(t -> new TranslationSummaryDto(
                                t.getId(), t.getTargetLanguage(), t.getSourceLanguage(),
                                t.getProvider(), t.getModel(), t.getStatus().name(), t.getWarningNote(),
                                translationSegmentRepo.countByTranslationIdAndStatus(t.getId(), TranslationSegmentStatus.failed),
                                translationSegmentRepo.countByTranslationIdAndStatus(t.getId(), TranslationSegmentStatus.uncertain),
                                t.getUpdatedAt()
                        )).toList();

        MeetingMinutesEntity mm = minutesRepo.findByMeetingId(meetingId).orElse(null);
        MinutesSummaryDto mmDto = mm == null ? null : new MinutesSummaryDto(
                mm.getId(), mm.getApprovedAt(), mm.isAiGenerated(), mm.isManuallyEdited(), mm.getUpdatedAt()
        );

        ProcessingJobEntity job = jobRepo.findFirstByMeetingIdAndJobTypeOrderByCreatedAtDesc(meetingId, JobType.transcription).orElse(null);
        JobDto jobDto = toJobDto(job);

        return new MeetingDetailResponse(
                m.getId(), m.getTitle(), m.getMeetingDate(), m.getDescription(), m.getStatus().name(),
                m.getOriginalLanguage(), m.getDurationSeconds(), m.getCreatedAt(), m.getUpdatedAt(),
                participants, audios, txDto, translations, mmDto, jobDto
        );
    }

    @Transactional
    public MeetingDetailResponse updateMeeting(String meetingId, String ownerId, UpdateMeetingRequest req) {
        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        if (req.title() != null) {
            String t = SecuritySanitizer.sanitizeSingleLine(req.title());
            if (t.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Meeting title cannot be empty.");
            m.setTitle(t);
        }
        if (req.meetingDate() != null) {
            m.setMeetingDate(req.meetingDate().trim());
        }
        if (req.description() != null) {
            m.setDescription(SecuritySanitizer.sanitizeMultiLine(req.description()));
        }
        String now = Instant.now().toString();
        m.setUpdatedAt(now);
        meetingRepo.save(m);

        if (req.participants() != null) {
            participantRepo.deleteByMeetingId(meetingId);
            for (String name : cleanParticipants(req.participants())) {
                participantRepo.save(new ParticipantEntity(UUID.randomUUID().toString(), m, name, now));
            }
        }
        return getMeetingDetail(meetingId, ownerId);
    }

    @Transactional
    public DeleteMeetingResponse deleteMeeting(String meetingId, String ownerId) {
        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        if (jobRepo.existsByMeetingIdAndStatusIn(meetingId, List.of(JobStatus.queued, JobStatus.processing))) {
            throw new ApiException(HttpStatus.CONFLICT, "JOB_IN_PROGRESS",
                    "Cannot delete a meeting while audio processing is running. Wait for completion and retry.");
        }

        List<AudioRecordingEntity> audios = audioRepo.findByMeetingIdOrderByCreatedAtDesc(meetingId);
        List<String> storageKeys = audios.stream().map(AudioRecordingEntity::getStorageKey).toList();

        // Explicit FK-safe deletion order keeps Hibernate persistence context clean on MySQL & H2
        minutesRepo.findByMeetingId(meetingId).ifPresent(mm -> {
            actionItemRepo.deleteByMinutesId(mm.getId());
            minutesRepo.delete(mm);
        });
        transcriptRepo.findByMeetingId(meetingId).ifPresent(tx -> {
            for (var tr : translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(tx.getId())) {
                translationSegmentRepo.deleteAll(translationSegmentRepo.findByTranslationId(tr.getId()));
                translationRepo.delete(tr);
            }
            revisionRepo.deleteAll(revisionRepo.findByTranscriptIdOrderByCreatedAtDesc(
                    tx.getId(), org.springframework.data.domain.Pageable.unpaged()));
            segmentRepo.deleteByTranscriptId(tx.getId());
            speakerRepo.deleteByTranscriptId(tx.getId());
            transcriptRepo.delete(tx);
        });
        jobRepo.deleteByMeetingId(meetingId);
        audioRepo.deleteAll(audios);
        participantRepo.deleteByMeetingId(meetingId);
        meetingRepo.delete(m);
        meetingRepo.flush();

        int removed = 0;
        int failed = 0;
        for (String key : storageKeys) {
            if (storageService.deleteByKey(key)) removed++;
            else failed++;
        }

        return new DeleteMeetingResponse(
                true, removed, failed,
                "Local MySQL records and stored audio files were deleted. External backups or copies sent to third-party AI providers are governed by those systems' retention policies."
        );
    }

    public static JobDto toJobDto(ProcessingJobEntity job) {
        if (job == null) return null;
        return new JobDto(
                job.getId(), job.getProvider(), job.getStatus().name(), job.getProgressStage(),
                job.getErrorCode(), job.getErrorMessage(), job.getCreatedAt(),
                job.getStartedAt(), job.getCompletedAt(), job.getUpdatedAt()
        );
    }

    private static List<String> cleanParticipants(List<String> raw) {
        if (raw == null) return List.of();
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (String s : raw) {
            String clean = SecuritySanitizer.sanitizeSingleLine(s);
            if (!clean.isEmpty() && seen.add(clean.toLowerCase())) {
                out.add(clean);
            }
        }
        return out;
    }
}
