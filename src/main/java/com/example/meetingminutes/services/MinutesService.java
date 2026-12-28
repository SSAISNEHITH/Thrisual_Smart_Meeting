package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.MinutesDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.ActionItemEntity;
import com.example.meetingminutes.model.Enums.ActionItemStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.MeetingMinutesEntity;
import com.example.meetingminutes.model.ParticipantEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.util.SecuritySanitizer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class MinutesService {

    private final MeetingRepository meetingRepo;
    private final ParticipantRepository participantRepo;
    private final TranscriptRepository transcriptRepo;
    private final MeetingMinutesRepository minutesRepo;
    private final ActionItemRepository actionItemRepo;
    private final UserRepository userRepo;
    private final ObjectMapper objectMapper;

    public MinutesService(
            MeetingRepository meetingRepo,
            ParticipantRepository participantRepo,
            TranscriptRepository transcriptRepo,
            MeetingMinutesRepository minutesRepo,
            ActionItemRepository actionItemRepo,
            UserRepository userRepo,
            ObjectMapper objectMapper
    ) {
        this.meetingRepo = meetingRepo;
        this.participantRepo = participantRepo;
        this.transcriptRepo = transcriptRepo;
        this.minutesRepo = minutesRepo;
        this.actionItemRepo = actionItemRepo;
        this.userRepo = userRepo;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public MinutesResponse getMinutes(String meetingId, String ownerId) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        List<String> participants = participantRepo.findByMeetingIdOrderByCreatedAtAscIdAsc(meetingId).stream()
                .map(ParticipantEntity::getName).toList();

        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId).orElse(null);
        MinutesDto dto = entity == null ? null : toDto(entity);
        boolean stale = entity != null && entity.getApprovedAt() != null && tx != null
                && tx.getUpdatedAt().compareTo(entity.getApprovedAt()) > 0;

        String lang = m.getOriginalLanguage() != null ? m.getOriginalLanguage() : (tx != null ? tx.getDetectedLanguage() : null);
        Double dur = m.getDurationSeconds() != null ? m.getDurationSeconds() : (tx != null ? tx.getDurationSeconds() : null);

        return new MinutesResponse(
                new MinutesMeetingHeaderDto(m.getId(), m.getTitle(), m.getMeetingDate(), participants, lang, dur),
                dto, stale
        );
    }

    @Transactional
    public MinutesDto saveMinutes(String meetingId, String ownerId, SaveMinutesRequest req) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        String now = Instant.now().toString();
        MeetingMinutesEntity entity = ensureMinutes(m, now);

        List<DiscussionPointDto> points = (req.discussionPoints() == null ? List.<DiscussionPointDto>of() : req.discussionPoints()).stream()
                .map(p -> new DiscussionPointDto(
                        SecuritySanitizer.sanitizeSingleLine(p.topic()),
                        SecuritySanitizer.sanitizeMultiLine(p.detail()),
                        SecuritySanitizer.sanitizeNullable(p.evidenceQuote(), false),
                        p.sourceTimestampMs()
                )).toList();

        List<DecisionItemDto> decisions = (req.decisions() == null ? List.<DecisionItemDto>of() : req.decisions()).stream()
                .map(d -> new DecisionItemDto(
                        SecuritySanitizer.sanitizeMultiLine(d.decision()),
                        SecuritySanitizer.sanitizeNullable(d.evidenceQuote(), false),
                        d.sourceTimestampMs(),
                        d.certainty() != null ? d.certainty() : "explicit"
                )).toList();

        List<AdditionalNoteDto> notes = (req.additionalNotes() == null ? List.<AdditionalNoteDto>of() : req.additionalNotes()).stream()
                .map(n -> new AdditionalNoteDto(
                        SecuritySanitizer.sanitizeMultiLine(n.note()),
                        n.category() != null ? n.category() : "note",
                        SecuritySanitizer.sanitizeNullable(n.evidenceQuote(), false)
                )).toList();

        try {
            entity.setSummary(SecuritySanitizer.sanitizeMultiLine(req.summary()));
            entity.setDiscussionPointsJson(objectMapper.writeValueAsString(points));
            entity.setDecisionsJson(objectMapper.writeValueAsString(decisions));
            entity.setAdditionalNotesJson(objectMapper.writeValueAsString(notes));
            entity.setManuallyEdited(true);
            entity.setUpdatedAt(now);
            minutesRepo.save(entity);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SERIALIZATION_ERROR", "Failed to save meeting minutes.");
        }

        return toDto(entity);
    }

    @Transactional
    public MinutesDto addActionItem(String meetingId, String ownerId, ActionItemRequest req) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        String now = Instant.now().toString();
        MeetingMinutesEntity entity = ensureMinutes(m, now);

        ActionItemEntity item = new ActionItemEntity();
        item.setId(UUID.randomUUID().toString());
        item.setMinutes(entity);
        item.setDescription(SecuritySanitizer.sanitizeMultiLine(req.description()));
        item.setResponsiblePerson(SecuritySanitizer.sanitizeNullable(req.responsiblePerson(), true));
        item.setDeadline(SecuritySanitizer.sanitizeNullable(req.deadline(), true));
        item.setStatus(req.status() != null ? ActionItemStatus.valueOf(req.status()) : ActionItemStatus.pending);
        item.setEvidenceQuote(SecuritySanitizer.sanitizeNullable(req.evidenceQuote(), false));
        item.setSourceTimestampMs(req.sourceTimestampMs());
        item.setAiGenerated(false);
        item.setManuallyEdited(true);
        item.setSortOrder(actionItemRepo.findMaxSortOrder(entity.getId()) + 1);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        actionItemRepo.save(item);

        entity.setManuallyEdited(true);
        entity.setUpdatedAt(now);
        minutesRepo.save(entity);
        return toDto(entity);
    }

    @Transactional
    public MinutesDto updateActionItem(String meetingId, String ownerId, String itemId, UpdateActionItemRequest req) {
        requireMeeting(meetingId, ownerId);
        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("MINUTES_NOT_FOUND", "Meeting minutes not found."));
        ActionItemEntity item = actionItemRepo.findByIdAndMinutesId(itemId, entity.getId())
                .orElseThrow(() -> new ResourceNotFoundException("ACTION_ITEM_NOT_FOUND", "Action item not found."));

        if (req.description() != null) {
            String desc = SecuritySanitizer.sanitizeMultiLine(req.description());
            if (desc.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Description cannot be empty.");
            item.setDescription(desc);
        }
        if (req.responsiblePerson() != null) {
            item.setResponsiblePerson(SecuritySanitizer.sanitizeNullable(req.responsiblePerson(), true));
        }
        if (req.deadline() != null) {
            item.setDeadline(SecuritySanitizer.sanitizeNullable(req.deadline(), true));
        }
        if (req.status() != null) {
            item.setStatus(ActionItemStatus.valueOf(req.status()));
        }
        if (req.evidenceQuote() != null) {
            item.setEvidenceQuote(SecuritySanitizer.sanitizeNullable(req.evidenceQuote(), false));
        }
        if (req.sourceTimestampMs() != null) {
            item.setSourceTimestampMs(req.sourceTimestampMs());
        }

        String now = Instant.now().toString();
        item.setManuallyEdited(true);
        item.setUpdatedAt(now);
        actionItemRepo.save(item);

        entity.setManuallyEdited(true);
        entity.setUpdatedAt(now);
        minutesRepo.save(entity);
        return toDto(entity);
    }

    @Transactional
    public MinutesDto deleteActionItem(String meetingId, String ownerId, String itemId) {
        requireMeeting(meetingId, ownerId);
        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("MINUTES_NOT_FOUND", "Meeting minutes not found."));
        ActionItemEntity item = actionItemRepo.findByIdAndMinutesId(itemId, entity.getId())
                .orElseThrow(() -> new ResourceNotFoundException("ACTION_ITEM_NOT_FOUND", "Action item not found."));

        actionItemRepo.delete(item);
        entity.setManuallyEdited(true);
        entity.setUpdatedAt(Instant.now().toString());
        minutesRepo.save(entity);
        return toDto(entity);
    }

    @Transactional
    public MinutesDto approve(String meetingId, String ownerId) {
        requireMeeting(meetingId, ownerId);
        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "MINUTES_EMPTY",
                        "Create or generate meeting minutes before approving."));

        List<DiscussionPointDto> pts = parseList(entity.getDiscussionPointsJson(), new TypeReference<>() {});
        List<DecisionItemDto> decs = parseList(entity.getDecisionsJson(), new TypeReference<>() {});
        List<ActionItemEntity> items = actionItemRepo.findByMinutesIdOrderBySortOrderAscCreatedAtAsc(entity.getId());

        boolean hasContent = !entity.getSummary().isBlank() || !pts.isEmpty() || !decs.isEmpty() || !items.isEmpty();
        if (!hasContent) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MINUTES_EMPTY",
                    "Meeting minutes must contain content before approval.");
        }

        String now = Instant.now().toString();
        entity.setApprovedAt(now);
        entity.setApprovedBy(userRepo.getReferenceById(ownerId));
        entity.setUpdatedAt(now);
        minutesRepo.save(entity);
        return toDto(entity);
    }

    @Transactional
    public MinutesDto revokeApproval(String meetingId, String ownerId) {
        requireMeeting(meetingId, ownerId);
        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("MINUTES_NOT_FOUND", "Meeting minutes not found."));
        entity.setApprovedAt(null);
        entity.setApprovedBy(null);
        entity.setUpdatedAt(Instant.now().toString());
        minutesRepo.save(entity);
        return toDto(entity);
    }

    MinutesDto toDto(MeetingMinutesEntity entity) {
        List<DiscussionPointDto> pts = parseList(entity.getDiscussionPointsJson(), new TypeReference<>() {});
        List<DecisionItemDto> decs = parseList(entity.getDecisionsJson(), new TypeReference<>() {});
        List<AdditionalNoteDto> notes = parseList(entity.getAdditionalNotesJson(), new TypeReference<>() {});
        List<ActionItemDto> items = actionItemRepo.findByMinutesIdOrderBySortOrderAscCreatedAtAsc(entity.getId()).stream()
                .map(i -> new ActionItemDto(
                        i.getId(), i.getDescription(), i.getResponsiblePerson(), i.getDeadline(),
                        i.getStatus().name(), i.getEvidenceQuote(), i.getSourceTimestampMs(),
                        i.isAiGenerated(), i.isManuallyEdited(), i.getUpdatedAt()
                )).toList();

        return new MinutesDto(
                entity.getId(), entity.getProvider(), entity.getModel(), entity.getOriginalLanguage(),
                entity.getDurationSeconds(), entity.getSummary(), pts, decs, notes, items,
                entity.isAiGenerated(), entity.isManuallyEdited(), entity.getApprovedAt(),
                entity.getCreatedAt(), entity.getUpdatedAt()
        );
    }

    <T> List<T> parseList(String json, TypeReference<List<T>> type) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            return List.of();
        }
    }

    private MeetingMinutesEntity ensureMinutes(MeetingEntity m, String now) {
        return minutesRepo.findByMeetingId(m.getId()).orElseGet(() -> {
            TranscriptEntity tx = transcriptRepo.findByMeetingId(m.getId()).orElse(null);
            MeetingMinutesEntity mm = new MeetingMinutesEntity();
            mm.setId(UUID.randomUUID().toString());
            mm.setMeeting(m);
            mm.setTranscript(tx);
            mm.setProvider("manual");
            mm.setModel("manual-entry");
            mm.setOriginalLanguage(m.getOriginalLanguage() != null ? m.getOriginalLanguage()
                    : (tx != null ? tx.getDetectedLanguage() : null));
            mm.setDurationSeconds(m.getDurationSeconds() != null ? m.getDurationSeconds()
                    : (tx != null ? tx.getDurationSeconds() : null));
            mm.setSummary("");
            mm.setDiscussionPointsJson("[]");
            mm.setDecisionsJson("[]");
            mm.setAdditionalNotesJson("[]");
            mm.setAiGenerated(false);
            mm.setManuallyEdited(true);
            mm.setCreatedAt(now);
            mm.setUpdatedAt(now);
            return minutesRepo.save(mm);
        });
    }

    private MeetingEntity requireMeeting(String meetingId, String ownerId) {
        return meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
    }
}
