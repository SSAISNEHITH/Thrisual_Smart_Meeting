package com.example.meetingminutes.services;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.dto.TranslationDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.Enums.TranslationSegmentStatus;
import com.example.meetingminutes.model.Enums.TranslationStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.model.TranscriptSegmentEntity;
import com.example.meetingminutes.model.TranslationEntity;
import com.example.meetingminutes.model.TranslationSegmentEntity;
import com.example.meetingminutes.repository.MeetingRepository;
import com.example.meetingminutes.repository.TranscriptRepository;
import com.example.meetingminutes.repository.TranscriptSegmentRepository;
import com.example.meetingminutes.repository.TranslationRepository;
import com.example.meetingminutes.repository.TranslationSegmentRepository;
import com.example.meetingminutes.util.SecuritySanitizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Real translation service using Java HttpClient (OpenAI, Gemini, Anthropic).
 * Preserves original transcript, segment IDs, speaker labels, timestamps, and manual edits.
 */
@Service
public class TranslationService {

    private static final int BATCH_SIZE = 35;

    private final AppProperties properties;
    private final AiCapabilitiesService capabilities;
    private final SpeechToTextService httpHelper;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final MeetingRepository meetingRepo;
    private final TranscriptRepository transcriptRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final TranslationRepository translationRepo;
    private final TranslationSegmentRepository translationSegmentRepo;
    private final TransactionTemplate txTemplate;

    private record SegmentSnapshot(String id, String text) {}

    private record TranslationInputSnapshot(
            String transcriptId,
            String detectedLanguage,
            List<SegmentSnapshot> toTranslate,
            String existingId,
            String existingProvider,
            String existingModel,
            int preservedManualCount
    ) {}

    public TranslationService(
            AppProperties properties,
            AiCapabilitiesService capabilities,
            SpeechToTextService httpHelper,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            MeetingRepository meetingRepo,
            TranscriptRepository transcriptRepo,
            TranscriptSegmentRepository segmentRepo,
            TranslationRepository translationRepo,
            TranslationSegmentRepository translationSegmentRepo,
            PlatformTransactionManager transactionManager
    ) {
        this.properties = properties;
        this.capabilities = capabilities;
        this.httpHelper = httpHelper;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.meetingRepo = meetingRepo;
        this.transcriptRepo = transcriptRepo;
        this.segmentRepo = segmentRepo;
        this.translationRepo = translationRepo;
        this.translationSegmentRepo = translationSegmentRepo;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public TranslationsListResponse listTranslations(String meetingId, String ownerId) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (tx == null) {
            return new TranslationsListResponse(null, List.of());
        }
        List<TranslationMetaDto> metas = translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(tx.getId()).stream()
                .map(t -> new TranslationMetaDto(
                        t.getId(), t.getTargetLanguage(), t.getSourceLanguage(),
                        t.getProvider(), t.getModel(), t.getStatus().name(), t.getWarningNote(),
                        translationSegmentRepo.countByTranslationIdAndStatus(t.getId(), TranslationSegmentStatus.failed),
                        translationSegmentRepo.countByTranslationIdAndStatus(t.getId(), TranslationSegmentStatus.uncertain),
                        t.getCreatedAt(), t.getUpdatedAt()
                )).toList();
        return new TranslationsListResponse(tx.getDetectedLanguage(), metas);
    }

    @Transactional(readOnly = true)
    public TranslationDetailResponse getTranslation(String meetingId, String ownerId, String targetLanguage) {
        requireMeeting(meetingId, ownerId);
        String lang = validateLanguage(targetLanguage);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (tx == null) {
            return new TranslationDetailResponse(null, null, List.of());
        }
        TranslationEntity tr = translationRepo.findByTranscriptIdAndTargetLanguage(tx.getId(), lang).orElse(null);
        Map<String, TranslationSegmentEntity> bySegId = new HashMap<>();
        if (tr != null) {
            for (TranslationSegmentEntity tse : translationSegmentRepo.findByTranslationId(tr.getId())) {
                bySegId.put(tse.getTranscriptSegment().getId(), tse);
            }
        }

        List<TranscriptSegmentEntity> segs = segmentRepo
                .findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());
        List<AlignedSegmentDto> rows = segs.stream().map(s -> {
            TranslationSegmentEntity tse = bySegId.get(s.getId());
            String spk = s.getSpeaker() != null ? s.getSpeaker().getDisplayName() : "Unattributed Speaker";
            return new AlignedSegmentDto(
                    s.getId(), s.getStartMs(), s.getEndMs(), spk, s.getText(),
                    tse != null ? tse.getTranslatedText() : null,
                    tse != null ? tse.getStatus().name() : "untranslated",
                    tse != null ? tse.getErrorNote() : null,
                    tse != null && tse.isManuallyEdited(),
                    tse != null ? tse.getUpdatedAt() : null
            );
        }).toList();

        TranslationMetaDto meta = tr == null ? null : new TranslationMetaDto(
                tr.getId(), tr.getTargetLanguage(), tr.getSourceLanguage(),
                tr.getProvider(), tr.getModel(), tr.getStatus().name(), tr.getWarningNote(),
                translationSegmentRepo.countByTranslationIdAndStatus(tr.getId(), TranslationSegmentStatus.failed),
                translationSegmentRepo.countByTranslationIdAndStatus(tr.getId(), TranslationSegmentStatus.uncertain),
                tr.getCreatedAt(), tr.getUpdatedAt()
        );
        return new TranslationDetailResponse(tx.getDetectedLanguage(), meta, rows);
    }

    public GenerateTranslationResponse generateTranslation(
            String meetingId, String ownerId, String targetLanguage, boolean overwriteManual
    ) {
        String lang = validateLanguage(targetLanguage);
        String provider = capabilities.resolveLlmProvider();
        if (provider == null) {
            throw new ProviderNotConfiguredException(
                    "No translation AI provider is configured. Set OPENAI_API_KEY, GROQ_API_KEY, GEMINI_API_KEY, or ANTHROPIC_API_KEY in server environment variables."
            );
        }

        // Load snapshot inside a clean read transaction before long external HTTP call
        TranslationInputSnapshot snap = txTemplate.execute(status -> {
            requireMeeting(meetingId, ownerId);
            TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "TRANSCRIPT_REQUIRED",
                            "Generate or add a transcript before translating."));
            List<TranscriptSegmentEntity> active = segmentRepo
                    .findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());
            if (active.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_TRANSCRIPT", "Transcript has no active segments to translate.");
            }

            TranslationEntity existing = translationRepo.findByTranscriptIdAndTargetLanguage(tx.getId(), lang).orElse(null);
            Set<String> manualIds = new HashSet<>();
            if (existing != null && !overwriteManual) {
                for (TranslationSegmentEntity tse : translationSegmentRepo.findByTranslationId(existing.getId())) {
                    if (tse.isManuallyEdited()) manualIds.add(tse.getTranscriptSegment().getId());
                }
            }

            List<SegmentSnapshot> toTranslate = active.stream()
                    .filter(s -> !manualIds.contains(s.getId()))
                    .map(s -> new SegmentSnapshot(s.getId(), s.getText()))
                    .toList();

            return new TranslationInputSnapshot(
                    tx.getId(), tx.getDetectedLanguage(), toTranslate,
                    existing != null ? existing.getId() : null,
                    existing != null ? existing.getProvider() : null,
                    existing != null ? existing.getModel() : null,
                    manualIds.size()
            );
        });

        if (snap.toTranslate().isEmpty() && snap.existingId() != null) {
            return new GenerateTranslationResponse(
                    snap.existingId(), lang, snap.detectedLanguage(), snap.existingProvider(),
                    snap.existingModel(), "skipped", "All segments already have manual translations.",
                    0, 0, snap.preservedManualCount()
            );
        }

        // Call external LLM provider in batches (outside DB transaction)
        List<ReconciledSegment> merged = new ArrayList<>();
        String modelName = resolveModelName(provider);
        int failedTotal = 0;
        int uncertainTotal = 0;

        for (int i = 0; i < snap.toTranslate().size(); i += BATCH_SIZE) {
            List<SegmentSnapshot> batch = snap.toTranslate().subList(i, Math.min(i + BATCH_SIZE, snap.toTranslate().size()));
            List<ReconciledSegment> batchResults = translateBatch(provider, batch, snap.detectedLanguage(), lang);
            for (ReconciledSegment r : batchResults) {
                if (r.status() == TranslationSegmentStatus.failed) failedTotal++;
                if (r.status() == TranslationSegmentStatus.uncertain) uncertainTotal++;
                merged.add(r);
            }
        }

        List<String> warnings = new ArrayList<>();
        if (failedTotal > 0) warnings.add(failedTotal + " segment(s) failed to translate and were not fabricated.");
        if (uncertainTotal > 0) warnings.add(uncertainTotal + " segment(s) were flagged uncertain and should be reviewed.");
        String warningNote = warnings.isEmpty() ? null : String.join(" ", warnings);
        TranslationStatus overallStatus = failedTotal > 0 ? TranslationStatus.partial : TranslationStatus.completed;

        // Explicit TransactionTemplate avoids Spring @Transactional self-invocation bypass
        return txTemplate.execute(status -> persistTranslation(
                snap.transcriptId(), lang, snap.detectedLanguage(), provider, modelName,
                overallStatus, warningNote, merged, snap.preservedManualCount()));
    }

    GenerateTranslationResponse persistTranslation(
            String transcriptId, String targetLanguage, String sourceLanguage,
            String provider, String model, TranslationStatus status, String warningNote,
            List<ReconciledSegment> results, int preservedManualCount
    ) {
        String now = Instant.now().toString();
        TranscriptEntity tx = transcriptRepo.getReferenceById(transcriptId);
        TranslationEntity tr = translationRepo.findByTranscriptIdAndTargetLanguage(transcriptId, targetLanguage)
                .orElseGet(() -> {
                    TranslationEntity created = new TranslationEntity();
                    created.setId(UUID.randomUUID().toString());
                    created.setTranscript(tx);
                    created.setTargetLanguage(targetLanguage);
                    created.setCreatedAt(now);
                    return created;
                });
        tr.setSourceLanguage(sourceLanguage);
        tr.setProvider(provider);
        tr.setModel(model);
        tr.setStatus(status);
        tr.setWarningNote(warningNote);
        tr.setUpdatedAt(now);
        translationRepo.save(tr);

        int translatedCount = 0;
        int failedCount = 0;
        for (ReconciledSegment r : results) {
            TranslationSegmentEntity tse = translationSegmentRepo
                    .findByTranslationIdAndTranscriptSegmentId(tr.getId(), r.segmentId())
                    .orElseGet(() -> {
                        TranslationSegmentEntity created = new TranslationSegmentEntity();
                        created.setId(UUID.randomUUID().toString());
                        created.setTranslation(tr);
                        created.setTranscriptSegment(segmentRepo.getReferenceById(r.segmentId()));
                        return created;
                    });
            tse.setTranslatedText(r.translatedText());
            tse.setStatus(r.status());
            tse.setErrorNote(r.errorNote());
            tse.setManuallyEdited(false);
            tse.setUpdatedAt(now);
            translationSegmentRepo.save(tse);
            if (r.status() == TranslationSegmentStatus.failed) failedCount++;
            else translatedCount++;
        }

        return new GenerateTranslationResponse(
                tr.getId(), targetLanguage, sourceLanguage, provider, model,
                status.name(), warningNote, translatedCount, failedCount, preservedManualCount
        );
    }

    @Transactional
    public AlignedSegmentDto editSegmentTranslation(
            String meetingId, String ownerId, String targetLanguage, String segmentId, String rawText
    ) {
        requireMeeting(meetingId, ownerId);
        String lang = validateLanguage(targetLanguage);
        String cleaned = SecuritySanitizer.sanitizeMultiLine(rawText);
        if (cleaned.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Translated text cannot be empty.");
        }

        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        TranscriptSegmentEntity seg = segmentRepo.findByIdAndTranscriptIdAndDeletedFalse(segmentId, tx.getId())
                .orElseThrow(() -> new ResourceNotFoundException("SEGMENT_NOT_FOUND", "Transcript segment not found."));

        String now = Instant.now().toString();
        TranslationEntity tr = translationRepo.findByTranscriptIdAndTargetLanguage(tx.getId(), lang)
                .orElseGet(() -> {
                    TranslationEntity created = new TranslationEntity();
                    created.setId(UUID.randomUUID().toString());
                    created.setTranscript(tx);
                    created.setTargetLanguage(lang);
                    created.setSourceLanguage(tx.getDetectedLanguage());
                    created.setProvider("manual");
                    created.setModel("manual-entry");
                    created.setStatus(TranslationStatus.manual);
                    created.setCreatedAt(now);
                    created.setUpdatedAt(now);
                    return translationRepo.save(created);
                });
        tr.setUpdatedAt(now);
        translationRepo.save(tr);

        TranslationSegmentEntity tse = translationSegmentRepo
                .findByTranslationIdAndTranscriptSegmentId(tr.getId(), seg.getId())
                .orElseGet(() -> {
                    TranslationSegmentEntity created = new TranslationSegmentEntity();
                    created.setId(UUID.randomUUID().toString());
                    created.setTranslation(tr);
                    created.setTranscriptSegment(seg);
                    return created;
                });
        tse.setTranslatedText(cleaned);
        tse.setStatus(TranslationSegmentStatus.manual);
        tse.setErrorNote(null);
        tse.setManuallyEdited(true);
        tse.setUpdatedAt(now);
        translationSegmentRepo.save(tse);

        String spk = seg.getSpeaker() != null ? seg.getSpeaker().getDisplayName() : "Unattributed Speaker";
        return new AlignedSegmentDto(
                seg.getId(), seg.getStartMs(), seg.getEndMs(), spk, seg.getText(),
                cleaned, "manual", null, true, now
        );
    }

    @Transactional
    public void deleteTranslation(String meetingId, String ownerId, String targetLanguage) {
        requireMeeting(meetingId, ownerId);
        String lang = validateLanguage(targetLanguage);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        translationRepo.deleteByTranscriptIdAndTargetLanguage(tx.getId(), lang);
    }

    JsonNode invokeLlmJson(String provider, String systemPrompt, String userContent) {
        Duration timeout = Duration.ofSeconds(Math.max(10, properties.getAi().getRequestTimeoutSeconds()));
        try {
            if ("openai".equals(provider) || "groq".equals(provider)) {
                boolean isGroq = "groq".equals(provider);
                String baseUrl = isGroq ? properties.getAi().getGroq().getBaseUrl() : properties.getAi().getOpenai().getBaseUrl();
                String endpoint = stripSlash(baseUrl) + (isGroq ? "/openai/v1/chat/completions" : "/v1/chat/completions");
                String apiKey = isGroq ? properties.getAi().getGroq().getApiKey() : properties.getAi().getOpenai().getApiKey();
                String model = isGroq ? properties.getAi().getGroq().getLlmModel() : properties.getAi().getOpenai().getLlmModel();
                String label = isGroq ? "Groq" : "OpenAI";

                Map<String, Object> body = Map.of(
                        "model", model,
                        "temperature", 0.1,
                        "response_format", Map.of("type", "json_object"),
                        "messages", List.of(
                                Map.of("role", "system", "content", systemPrompt),
                                Map.of("role", "user", "content", userContent)
                        )
                );
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(endpoint))
                        .timeout(timeout)
                        .header("Authorization", "Bearer " + apiKey)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build();
                JsonNode res = httpHelper.executeJson(req, label);
                String content = res.path("choices").path(0).path("message").path("content").asText("");
                if (content.isBlank()) throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", label + " returned an empty response.");
                return httpHelper.extractJson(content);
            }
            if ("gemini".equals(provider)) {
                var cfg = properties.getAi().getGemini();
                Map<String, Object> body = Map.of(
                        "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                        "contents", List.of(Map.of("parts", List.of(Map.of("text", userContent)))),
                        "generationConfig", Map.of(
                                "temperature", 0.1,
                                "responseMimeType", "application/json",
                                "maxOutputTokens", 8192,
                                "thinkingConfig", Map.of("thinkingBudget", 0)
                        )
                );
                String url = stripSlash(cfg.getBaseUrl()) + "/v1beta/models/"
                        + URLEncoder.encode(cfg.getModel(), StandardCharsets.UTF_8) + ":generateContent";
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(timeout)
                        .header("x-goog-api-key", cfg.getApiKey())
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build();
                JsonNode res = httpHelper.executeJson(req, "Gemini");
                String content = res.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
                if (content.isBlank()) throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", "Gemini returned an empty response.");
                return httpHelper.extractJson(content);
            }
            if ("anthropic".equals(provider)) {
                var cfg = properties.getAi().getAnthropic();
                Map<String, Object> body = Map.of(
                        "model", cfg.getModel(),
                        "max_tokens", 4096,
                        "temperature", 0.1,
                        "system", systemPrompt,
                        "messages", List.of(Map.of("role", "user", "content", userContent))
                );
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(stripSlash(cfg.getBaseUrl()) + "/v1/messages"))
                        .timeout(timeout)
                        .header("x-api-key", cfg.getApiKey())
                        .header("anthropic-version", cfg.getApiVersion())
                        .header("content-type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build();
                JsonNode res = httpHelper.executeJson(req, "Anthropic");
                String content = null;
                for (JsonNode block : res.path("content")) {
                    if ("text".equals(block.path("type").asText())) {
                        content = block.path("text").asText("");
                        break;
                    }
                }
                if (content == null || content.isBlank()) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", "Anthropic returned an empty response.");
                }
                return httpHelper.extractJson(content);
            }
            throw new ProviderNotConfiguredException("Unsupported LLM provider.");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_REQUEST_FAILED", "Failed to build LLM request.");
        }
    }

    String resolveModelName(String provider) {
        return switch (provider) {
            case "openai" -> properties.getAi().getOpenai().getLlmModel();
            case "groq" -> properties.getAi().getGroq().getLlmModel();
            case "gemini" -> properties.getAi().getGemini().getModel();
            case "anthropic" -> properties.getAi().getAnthropic().getModel();
            default -> "unknown";
        };
    }

    private List<ReconciledSegment> translateBatch(
            String provider, List<SegmentSnapshot> batch, String sourceLanguage, String targetLanguage
    ) {
        String system = String.join("\n",
                "You are a faithful translator for meeting transcripts.",
                "Rules:",
                "1. Translate EVERY segment accurately into the target language.",
                "2. NEVER invent, add, summarize, or omit meaning.",
                "3. Preserve proper nouns, numbers, dates, and technical terms.",
                "4. If ambiguous or difficult to translate, provide the best faithful rendering and set uncertain=true with a short note.",
                "5. Keep each segment's exact id. Do not merge or split segments.",
                "6. Output ONLY valid JSON: {\"translations\":[{\"id\":\"...\",\"translatedText\":\"...\",\"uncertain\":false,\"note\":null}]}"
        );
        try {
            List<Map<String, String>> segList = batch.stream()
                    .map(s -> Map.of("id", s.id(), "text", s.text()))
                    .toList();
            String user = objectMapper.writeValueAsString(Map.of(
                    "sourceLanguage", sourceLanguage != null ? sourceLanguage : "auto-detect",
                    "targetLanguage", targetLanguage,
                    "segments", segList
            ));
            JsonNode json = invokeLlmJson(provider, system, user);
            JsonNode arr = json.path("translations");
            if (!arr.isArray()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_INVALID_SCHEMA",
                        "Translation provider returned an unexpected response structure.");
            }
            Map<String, JsonNode> byId = new HashMap<>();
            for (JsonNode n : arr) {
                String id = n.path("id").asText("");
                if (!id.isEmpty()) byId.put(id, n);
            }

            List<ReconciledSegment> results = new ArrayList<>(batch.size());
            for (SegmentSnapshot seg : batch) {
                JsonNode match = byId.get(seg.id());
                String trText = match != null ? match.path("translatedText").asText("").trim() : "";
                if (match == null || trText.isEmpty()) {
                    results.add(new ReconciledSegment(seg.id(), "", TranslationSegmentStatus.failed,
                            "Provider did not return a translation for this segment. Please retry or edit manually."));
                } else if (match.path("uncertain").asBoolean(false)) {
                    String note = match.path("note").isTextual() ? match.path("note").asText() : "Marked uncertain; please review.";
                    results.add(new ReconciledSegment(seg.id(), trText, TranslationSegmentStatus.uncertain, note));
                } else {
                    results.add(new ReconciledSegment(seg.id(), trText, TranslationSegmentStatus.translated, null));
                }
            }
            return results;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "TRANSLATION_FAILED", "Failed to process translation response.");
        }
    }

    private MeetingEntity requireMeeting(String meetingId, String ownerId) {
        return meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
    }

    private static String validateLanguage(String code) {
        if (!SecuritySanitizer.isValidLanguageCode(code)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LANGUAGE", "Invalid BCP-47 language code.");
        }
        return code.trim();
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    record ReconciledSegment(String segmentId, String translatedText, TranslationSegmentStatus status, String errorNote) {}
}
