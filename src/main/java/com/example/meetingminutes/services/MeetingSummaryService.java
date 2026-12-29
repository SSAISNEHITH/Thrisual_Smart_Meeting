package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.MinutesDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.model.ActionItemEntity;
import com.example.meetingminutes.model.Enums.ActionItemStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.MeetingMinutesEntity;
import com.example.meetingminutes.model.ParticipantEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.model.TranscriptSegmentEntity;
import com.example.meetingminutes.repository.ActionItemRepository;
import com.example.meetingminutes.repository.MeetingMinutesRepository;
import com.example.meetingminutes.repository.MeetingRepository;
import com.example.meetingminutes.repository.ParticipantRepository;
import com.example.meetingminutes.repository.TranscriptRepository;
import com.example.meetingminutes.repository.TranscriptSegmentRepository;
import com.example.meetingminutes.util.SecuritySanitizer;
import com.example.meetingminutes.util.TimeFormatUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Generates structured, evidence-grounded meeting minutes from the actual reviewed transcript.
 * Never invents decisions, responsible persons, or deadlines.
 */
@Service
public class MeetingSummaryService {

    private final AiCapabilitiesService capabilities;
    private final TranslationService llmTransport;
    private final ObjectMapper objectMapper;
    private final MeetingRepository meetingRepo;
    private final ParticipantRepository participantRepo;
    private final TranscriptRepository transcriptRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final MeetingMinutesRepository minutesRepo;
    private final ActionItemRepository actionItemRepo;
    private final TransactionTemplate txTemplate;

    private record MinutesInputSnapshot(
            String title,
            String meetingDate,
            List<String> participants,
            String originalLanguage,
            Double durationSeconds,
            String transcriptId,
            String transcriptText
    ) {}

    public MeetingSummaryService(
            AiCapabilitiesService capabilities,
            TranslationService llmTransport,
            ObjectMapper objectMapper,
            MeetingRepository meetingRepo,
            ParticipantRepository participantRepo,
            TranscriptRepository transcriptRepo,
            TranscriptSegmentRepository segmentRepo,
            MeetingMinutesRepository minutesRepo,
            ActionItemRepository actionItemRepo,
            PlatformTransactionManager transactionManager
    ) {
        this.capabilities = capabilities;
        this.llmTransport = llmTransport;
        this.objectMapper = objectMapper;
        this.meetingRepo = meetingRepo;
        this.participantRepo = participantRepo;
        this.transcriptRepo = transcriptRepo;
        this.segmentRepo = segmentRepo;
        this.minutesRepo = minutesRepo;
        this.actionItemRepo = actionItemRepo;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    public void generateAndPersist(String meetingId, String ownerId, boolean forceOverwrite) {
        String provider = capabilities.resolveLlmProvider();
        if (provider == null) {
            throw new ProviderNotConfiguredException(
                    "No LLM AI provider is configured for minutes generation. Set OPENAI_API_KEY, GROQ_API_KEY, GEMINI_API_KEY, or ANTHROPIC_API_KEY in server environment variables."
            );
        }

        // Read all lazy entities (including segment speaker display names) inside a real DB transaction
        // so background pipeline threads never hit LazyInitializationException outside OSIV.
        MinutesInputSnapshot snap = txTemplate.execute(status -> {
            MeetingEntity meeting = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_NOT_FOUND", "Meeting not found."));
            TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "TRANSCRIPT_REQUIRED",
                            "Generate or enter a transcript before generating meeting minutes."));
            List<TranscriptSegmentEntity> segs = segmentRepo
                    .findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());
            if (segs.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_TRANSCRIPT", "Transcript has no active segments to analyze.");
            }

            MeetingMinutesEntity existing = minutesRepo.findByMeetingId(meetingId).orElse(null);
            if (existing != null && existing.isManuallyEdited() && !forceOverwrite) {
                throw new ApiException(HttpStatus.CONFLICT, "MANUAL_EDITS_EXIST",
                        "These meeting minutes contain manual edits. Confirm overwrite before regenerating from the transcript.");
            }

            List<String> participants = participantRepo.findByMeetingIdOrderByCreatedAtAscIdAsc(meetingId).stream()
                    .map(ParticipantEntity::getName).toList();

            StringBuilder transcriptText = new StringBuilder();
            for (TranscriptSegmentEntity s : segs) {
                String spk = s.getSpeaker() != null ? s.getSpeaker().getDisplayName() : "Unattributed Speaker";
                transcriptText.append('[')
                        .append(TimeFormatUtil.formatMs(s.getStartMs()))
                        .append(" | ").append(s.getStartMs()).append("ms] ")
                        .append(spk).append(": ").append(s.getText()).append('\n');
            }

            String origLang = meeting.getOriginalLanguage() != null ? meeting.getOriginalLanguage() : tx.getDetectedLanguage();
            Double duration = meeting.getDurationSeconds() != null ? meeting.getDurationSeconds() : tx.getDurationSeconds();
            return new MinutesInputSnapshot(
                    meeting.getTitle(), meeting.getMeetingDate(), participants,
                    origLang, duration, tx.getId(), transcriptText.toString()
            );
        });

        String system = String.join("\n",
                "You are an objective meeting minutes analyst.",
                "STRICT ACCURACY RULES:",
                "1. Base EVERY statement strictly on the provided transcript. Never invent facts, decisions, owners, or deadlines.",
                "2. Do NOT turn suggestions, brainstorming, or questions into confirmed decisions.",
                "3. If no decisions were explicitly made, return an empty decisions array [].",
                "4. For action items: set responsiblePerson to null if no person is explicitly identified. Set deadline to null if no deadline is explicitly mentioned.",
                "5. Include a short verbatim evidenceQuote from the transcript and sourceTimestampMs (ms) wherever possible.",
                "6. Put unresolved questions, concerns, and follow-ups in additionalNotes.",
                "7. Output ONLY valid JSON matching:",
                "{\"summary\":\"...\",\"discussionPoints\":[{\"topic\":\"...\",\"detail\":\"...\",\"evidenceQuote\":\"...\",\"sourceTimestampMs\":0}],\"decisions\":[{\"decision\":\"...\",\"evidenceQuote\":\"...\",\"sourceTimestampMs\":0,\"certainty\":\"explicit\"}],\"actionItems\":[{\"description\":\"...\",\"responsiblePerson\":null,\"deadline\":null,\"evidenceQuote\":\"...\",\"sourceTimestampMs\":0}],\"additionalNotes\":[{\"note\":\"...\",\"category\":\"open_question\",\"evidenceQuote\":null}]}"
        );

        String user = "Meeting Title: " + snap.title() + "\n"
                + "Meeting Date: " + snap.meetingDate() + "\n"
                + "Participants listed by user (do NOT assume speakers unless transcript confirms): "
                + (snap.participants().isEmpty() ? "Not specified" : String.join(", ", snap.participants())) + "\n"
                + "Original Language: " + (snap.originalLanguage() != null ? snap.originalLanguage() : "Not specified") + "\n\n"
                + "TRANSCRIPT:\n" + snap.transcriptText();

        JsonNode json = llmTransport.invokeLlmJson(provider, system, user);
        String model = llmTransport.resolveModelName(provider);

        // Explicit TransactionTemplate avoids Spring @Transactional self-invocation bypass
        txTemplate.executeWithoutResult(status -> saveGenerated(
                meetingId, snap.transcriptId(), provider, model, snap.originalLanguage(), snap.durationSeconds(), json));
    }

    void saveGenerated(
            String meetingId, String transcriptId, String provider, String model,
            String originalLanguage, Double durationSeconds, JsonNode json
    ) {
        String summary = SecuritySanitizer.sanitizeMultiLine(json.path("summary").asText(""));

        List<DiscussionPointDto> points = new ArrayList<>();
        for (JsonNode p : json.path("discussionPoints")) {
            String topic = SecuritySanitizer.sanitizeSingleLine(p.path("topic").asText(""));
            if (topic.isEmpty()) continue;
            points.add(new DiscussionPointDto(
                    topic,
                    SecuritySanitizer.sanitizeMultiLine(p.path("detail").asText("")),
                    SecuritySanitizer.sanitizeNullable(textOrNull(p.path("evidenceQuote")), false),
                    nonNegLongOrNull(p.path("sourceTimestampMs"))
            ));
        }

        List<DecisionItemDto> decisions = new ArrayList<>();
        for (JsonNode d : json.path("decisions")) {
            String text = SecuritySanitizer.sanitizeMultiLine(d.path("decision").asText(""));
            if (text.isEmpty()) continue;
            String cert = "needs_review".equals(d.path("certainty").asText()) ? "needs_review" : "explicit";
            decisions.add(new DecisionItemDto(
                    text,
                    SecuritySanitizer.sanitizeNullable(textOrNull(d.path("evidenceQuote")), false),
                    nonNegLongOrNull(d.path("sourceTimestampMs")),
                    cert
            ));
        }

        List<AdditionalNoteDto> notes = new ArrayList<>();
        for (JsonNode n : json.path("additionalNotes")) {
            String text = SecuritySanitizer.sanitizeMultiLine(n.path("note").asText(""));
            if (text.isEmpty()) continue;
            String cat = n.path("category").asText("note");
            if (!List.of("open_question", "concern", "follow_up", "note").contains(cat)) cat = "note";
            notes.add(new AdditionalNoteDto(text, cat,
                    SecuritySanitizer.sanitizeNullable(textOrNull(n.path("evidenceQuote")), false)));
        }

        String now = Instant.now().toString();
        MeetingMinutesEntity entity = minutesRepo.findByMeetingId(meetingId).orElseGet(() -> {
            MeetingMinutesEntity m = new MeetingMinutesEntity();
            m.setId(UUID.randomUUID().toString());
            m.setMeeting(meetingRepo.getReferenceById(meetingId));
            m.setCreatedAt(now);
            return m;
        });

        try {
            entity.setTranscript(transcriptRepo.getReferenceById(transcriptId));
            entity.setProvider(provider);
            entity.setModel(model);
            entity.setOriginalLanguage(originalLanguage);
            entity.setDurationSeconds(durationSeconds);
            entity.setSummary(summary);
            entity.setDiscussionPointsJson(objectMapper.writeValueAsString(points));
            entity.setDecisionsJson(objectMapper.writeValueAsString(decisions));
            entity.setAdditionalNotesJson(objectMapper.writeValueAsString(notes));
            entity.setAiGenerated(true);
            entity.setManuallyEdited(false);
            // Fresh AI minutes always require human review & approval before export
            entity.setApprovedAt(null);
            entity.setApprovedBy(null);
            entity.setUpdatedAt(now);
            minutesRepo.save(entity);
            minutesRepo.flush();
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SERIALIZATION_ERROR", "Failed to save generated minutes.");
        }

        actionItemRepo.deleteByMinutesId(entity.getId());
        actionItemRepo.flush();
        int idx = 0;
        for (JsonNode a : json.path("actionItems")) {
            String desc = SecuritySanitizer.sanitizeMultiLine(a.path("description").asText(""));
            if (desc.isEmpty()) continue;
            ActionItemEntity item = new ActionItemEntity();
            item.setId(UUID.randomUUID().toString());
            item.setMinutes(entity);
            item.setDescription(desc);
            item.setResponsiblePerson(SecuritySanitizer.sanitizeNullable(textOrNull(a.path("responsiblePerson")), true));
            item.setDeadline(SecuritySanitizer.sanitizeNullable(textOrNull(a.path("deadline")), true));
            item.setStatus(ActionItemStatus.pending);
            item.setEvidenceQuote(SecuritySanitizer.sanitizeNullable(textOrNull(a.path("evidenceQuote")), false));
            item.setSourceTimestampMs(nonNegLongOrNull(a.path("sourceTimestampMs")));
            item.setAiGenerated(true);
            item.setManuallyEdited(false);
            item.setSortOrder(idx++);
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            actionItemRepo.save(item);
        }
    }

    private static String textOrNull(JsonNode n) {
        return (n != null && !n.isMissingNode() && !n.isNull() && n.isTextual()) ? n.asText() : null;
    }

    private static Long nonNegLongOrNull(JsonNode n) {
        if (n == null || !n.isNumber()) return null;
        long val = n.asLong();
        return val >= 0 ? val : null;
    }
}
