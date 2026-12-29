package com.example.meetingminutes.services;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.services.SpeakerIdentificationService.DiarizationResult;
import com.example.meetingminutes.services.SpeakerIdentificationService.RawSegment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * Real speech-to-text integration via Java HttpClient.
 * Supports Deepgram, AssemblyAI, OpenAI Audio Transcriptions, and Google Gemini.
 * Never returns fake or hardcoded transcripts.
 */
@Service
public class SpeechToTextService {

    private static final long OPENAI_MAX_BYTES = 25L * 1024L * 1024L;
    private static final long GEMINI_INLINE_MAX_BYTES = 18L * 1024L * 1024L;

    public record TranscriptionResult(
            String provider,
            String model,
            String detectedLanguage,
            Double languageConfidence,
            Double durationSeconds,
            DiarizationResult diarization
    ) {}

    private final AppProperties properties;
    private final AiCapabilitiesService capabilities;
    private final SpeakerIdentificationService speakerService;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public SpeechToTextService(
            AppProperties properties,
            AiCapabilitiesService capabilities,
            SpeakerIdentificationService speakerService,
            HttpClient httpClient,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.capabilities = capabilities;
        this.speakerService = speakerService;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    public TranscriptionResult transcribe(
            byte[] audioBytes,
            String mimeType,
            String filename,
            String languageHint,
            BiConsumer<String, String> stageCallback
    ) {
        String provider = capabilities.resolveTranscriptionProvider();
        if (provider == null) {
            throw new ProviderNotConfiguredException(
                    "No transcription AI provider is configured. Set DEEPGRAM_API_KEY, ASSEMBLYAI_API_KEY, OPENAI_API_KEY, GROQ_API_KEY, or GEMINI_API_KEY in server environment variables."
            );
        }

        return switch (provider) {
            case "deepgram" -> transcribeWithDeepgram(audioBytes, mimeType, languageHint, stageCallback);
            case "assemblyai" -> transcribeWithAssemblyAi(audioBytes, languageHint, stageCallback);
            case "openai" -> transcribeWithOpenAiCompatible(
                    "openai", "OpenAI",
                    stripSlash(properties.getAi().getOpenai().getBaseUrl()) + "/v1/audio/transcriptions",
                    properties.getAi().getOpenai().getApiKey(),
                    properties.getAi().getOpenai().getTranscriptionModel(),
                    audioBytes, mimeType, filename, languageHint, stageCallback);
            case "groq" -> transcribeWithOpenAiCompatible(
                    "groq", "Groq",
                    stripSlash(properties.getAi().getGroq().getBaseUrl()) + "/openai/v1/audio/transcriptions",
                    properties.getAi().getGroq().getApiKey(),
                    properties.getAi().getGroq().getTranscriptionModel(),
                    audioBytes, mimeType, filename, languageHint, stageCallback);
            case "gemini" -> transcribeWithGemini(audioBytes, mimeType, languageHint, stageCallback);
            default -> throw new ProviderNotConfiguredException("Unsupported transcription provider configured.");
        };
    }

    private Duration requestTimeout() {
        return Duration.ofSeconds(Math.max(10, properties.getAi().getRequestTimeoutSeconds()));
    }

    private TranscriptionResult transcribeWithDeepgram(
            byte[] audioBytes, String mimeType, String languageHint, BiConsumer<String, String> stageCallback
    ) {
        var cfg = properties.getAi().getDeepgram();
        notify(stageCallback, "uploading_to_deepgram", null);

        StringBuilder url = new StringBuilder(stripSlash(cfg.getBaseUrl()))
                .append("/v1/listen?model=").append(enc(cfg.getModel()))
                .append("&smart_format=true&punctuate=true&diarize=true&utterances=true");
        if (languageHint != null && !languageHint.isBlank()) {
            url.append("&language=").append(enc(languageHint.trim()));
        } else {
            url.append("&detect_language=true");
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url.toString()))
                .timeout(requestTimeout())
                .header("Authorization", "Token " + cfg.getApiKey())
                .header("Content-Type", (mimeType != null && !mimeType.isBlank()) ? mimeType : "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(audioBytes))
                .build();

        JsonNode root = executeJson(req, "Deepgram");
        JsonNode channel = root.path("results").path("channels").path(0);
        JsonNode utterances = root.path("results").path("utterances");
        JsonNode alt = channel.path("alternatives").path(0);

        List<RawSegment> raw = new ArrayList<>();
        if (utterances.isArray() && !utterances.isEmpty()) {
            for (JsonNode u : utterances) {
                String txt = u.path("transcript").asText("").trim();
                if (txt.isEmpty()) continue;
                String spk = u.has("speaker") && !u.get("speaker").isNull() ? u.get("speaker").asText() : null;
                Double conf = u.has("confidence") && u.get("confidence").isNumber() ? u.get("confidence").asDouble() : null;
                Double spkConf = u.has("speaker_confidence") && u.get("speaker_confidence").isNumber() ? u.get("speaker_confidence").asDouble() : null;
                raw.add(new RawSegment(spk, Math.round(u.path("start").asDouble(0) * 1000),
                        Math.round(u.path("end").asDouble(0) * 1000), txt, conf, spkConf));
            }
        } else if (!alt.path("transcript").asText("").isBlank()) {
            double dur = root.path("metadata").path("duration").asDouble(0);
            Double conf = alt.has("confidence") && alt.get("confidence").isNumber() ? alt.get("confidence").asDouble() : null;
            raw.add(new RawSegment(null, 0L, Math.round(dur * 1000), alt.path("transcript").asText().trim(), conf, null));
        }

        String lang = nullableText(channel.path("detected_language"));
        if (lang == null && languageHint != null && !languageHint.isBlank()) lang = languageHint.trim();
        Double langConf = channel.has("language_confidence") && channel.get("language_confidence").isNumber()
                ? channel.get("language_confidence").asDouble() : null;
        Double duration = root.path("metadata").has("duration") && root.path("metadata").get("duration").isNumber()
                ? root.path("metadata").get("duration").asDouble() : null;

        DiarizationResult diarization = speakerService.normalize("dg", raw, true, false, null);
        return new TranscriptionResult("deepgram", cfg.getModel(), lang, langConf, duration, diarization);
    }

    private TranscriptionResult transcribeWithAssemblyAi(
            byte[] audioBytes, String languageHint, BiConsumer<String, String> stageCallback
    ) {
        var cfg = properties.getAi().getAssemblyai();
        String base = stripSlash(cfg.getBaseUrl());

        notify(stageCallback, "uploading_to_assemblyai", null);
        HttpRequest uploadReq = HttpRequest.newBuilder()
                .uri(URI.create(base + "/v2/upload"))
                .timeout(requestTimeout())
                .header("authorization", cfg.getApiKey())
                .header("content-type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(audioBytes))
                .build();
        JsonNode uploadJson = executeJson(uploadReq, "AssemblyAI");
        String uploadUrl = nullableText(uploadJson.path("upload_url"));
        if (uploadUrl == null) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ASSEMBLYAI_UPLOAD_ERROR", "AssemblyAI did not return an upload URL.");
        }

        Map<String, Object> submitPayload = new LinkedHashMap<>();
        submitPayload.put("audio_url", uploadUrl);
        submitPayload.put("speaker_labels", true);
        submitPayload.put("punctuate", true);
        submitPayload.put("format_text", true);
        if (languageHint != null && !languageHint.isBlank()) {
            submitPayload.put("language_code", languageHint.trim());
        } else {
            submitPayload.put("language_detection", true);
        }

        HttpRequest submitReq = HttpRequest.newBuilder()
                .uri(URI.create(base + "/v2/transcript"))
                .timeout(Duration.ofSeconds(60))
                .header("authorization", cfg.getApiKey())
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(toJson(submitPayload), StandardCharsets.UTF_8))
                .build();
        JsonNode result = executeJson(submitReq, "AssemblyAI");
        String jobId = nullableText(result.path("id"));
        if (jobId == null) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ASSEMBLYAI_SUBMIT_ERROR", "AssemblyAI did not return a job ID.");
        }

        notify(stageCallback, "processing_at_assemblyai", jobId);
        long deadline = System.currentTimeMillis() + Math.max(10_000L, cfg.getTimeoutMs());
        String status = result.path("status").asText("");
        while ("queued".equals(status) || "processing".equals(status)) {
            if (System.currentTimeMillis() > deadline) {
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI_PROVIDER_TIMEOUT",
                        "AssemblyAI transcription timed out before completion.");
            }
            try {
                Thread.sleep(Math.max(200L, cfg.getPollIntervalMs()));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "TRANSCRIPTION_INTERRUPTED",
                        "Transcription polling was interrupted.");
            }
            HttpRequest pollReq = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/v2/transcript/" + enc(jobId)))
                    .timeout(Duration.ofSeconds(30))
                    .header("authorization", cfg.getApiKey())
                    .GET()
                    .build();
            result = executeJson(pollReq, "AssemblyAI");
            status = result.path("status").asText("");
            notify(stageCallback, "assemblyai_" + status, jobId);
        }

        if ("error".equals(status)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ASSEMBLYAI_TRANSCRIPTION_FAILED",
                    "AssemblyAI failed: " + truncate(result.path("error").asText("Unknown error"), 220));
        }

        List<RawSegment> raw = new ArrayList<>();
        JsonNode utterances = result.path("utterances");
        if (utterances.isArray() && !utterances.isEmpty()) {
            for (JsonNode u : utterances) {
                String txt = u.path("text").asText("").trim();
                if (txt.isEmpty()) continue;
                String spk = nullableText(u.path("speaker"));
                Double conf = u.has("confidence") && u.get("confidence").isNumber() ? u.get("confidence").asDouble() : null;
                raw.add(new RawSegment(spk, u.path("start").asLong(0), u.path("end").asLong(0), txt, conf, null));
            }
        } else if (!result.path("text").asText("").isBlank()) {
            double dur = result.path("audio_duration").asDouble(0);
            raw.add(new RawSegment(null, 0L, Math.round(dur * 1000), result.path("text").asText().trim(), null, null));
        }

        String lang = nullableText(result.path("language_code"));
        if (lang == null && languageHint != null && !languageHint.isBlank()) lang = languageHint.trim();
        Double langConf = result.has("language_confidence") && result.get("language_confidence").isNumber()
                ? result.get("language_confidence").asDouble() : null;
        Double duration = result.has("audio_duration") && result.get("audio_duration").isNumber()
                ? result.get("audio_duration").asDouble() : null;
        String model = nullableText(result.path("speech_model_used"));

        DiarizationResult diarization = speakerService.normalize("aai", raw, true, false, null);
        return new TranscriptionResult("assemblyai", model != null ? model : "assemblyai-v2", lang, langConf, duration, diarization);
    }

    private TranscriptionResult transcribeWithOpenAiCompatible(
            String providerId, String providerLabel, String endpointUrl, String apiKey, String model,
            byte[] audioBytes, String mimeType, String filename, String languageHint, BiConsumer<String, String> stageCallback
    ) {
        if (audioBytes.length > OPENAI_MAX_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE_FOR_PROVIDER",
                    "Audio exceeds " + providerLabel + "'s 25 MB limit. Configure Deepgram, AssemblyAI, or Gemini for larger recordings.");
        }

        boolean isDiarize = "openai".equals(providerId) && model.toLowerCase().contains("diarize");
        notify(stageCallback, "uploading_to_" + providerId, null);

        String boundary = "----MMBoundary" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            writeFormField(baos, boundary, "model", model);
            if (languageHint != null && !languageHint.isBlank()) {
                writeFormField(baos, boundary, "language", languageHint.trim());
            }
            if (isDiarize) {
                writeFormField(baos, boundary, "response_format", "diarized_json");
                writeFormField(baos, boundary, "chunking_strategy", "auto");
            } else {
                writeFormField(baos, boundary, "response_format", "verbose_json");
                writeFormField(baos, boundary, "timestamp_granularities[]", "segment");
            }
            writeFileField(baos, boundary, "file", (filename != null && !filename.isBlank()) ? filename : "recording.webm",
                    (mimeType != null && !mimeType.isBlank()) ? mimeType : "audio/webm", audioBytes);
            baos.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "MULTIPART_ERROR", "Failed to prepare audio upload payload.");
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(endpointUrl))
                .timeout(requestTimeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(baos.toByteArray()))
                .build();

        JsonNode root = executeJson(req, providerLabel);
        List<RawSegment> raw = new ArrayList<>();
        JsonNode segs = root.path("segments");
        if (segs.isArray() && !segs.isEmpty()) {
            for (JsonNode s : segs) {
                String txt = s.path("text").asText("").trim();
                if (txt.isEmpty()) continue;
                String spk = nullableText(s.path("speaker"));
                raw.add(new RawSegment(spk, Math.round(s.path("start").asDouble(0) * 1000),
                        Math.round(s.path("end").asDouble(s.path("start").asDouble(0)) * 1000), txt, null, null));
            }
        } else if (!root.path("text").asText("").isBlank()) {
            double dur = root.path("duration").asDouble(0);
            raw.add(new RawSegment(null, 0L, Math.round(dur * 1000), root.path("text").asText().trim(), null, null));
        }

        String lang = normalizeWhisperLanguage(nullableText(root.path("language")));
        if (lang == null && languageHint != null && !languageHint.isBlank()) lang = languageHint.trim();
        Double duration = root.has("duration") && root.get("duration").isNumber() ? root.get("duration").asDouble() : null;

        String note = isDiarize ? null
                : "Speaker diarization is unavailable with " + providerLabel + " model \"" + model + "\". You can add and assign speakers manually.";
        DiarizationResult diarization = speakerService.normalize("groq".equals(providerId) ? "groq" : "oai", raw, isDiarize, false, note);
        return new TranscriptionResult(providerId, model, lang, null, duration, diarization);
    }

    private static final Map<String, String> WHISPER_LANG_CODES = Map.ofEntries(
            Map.entry("english", "en"), Map.entry("spanish", "es"), Map.entry("french", "fr"),
            Map.entry("german", "de"), Map.entry("italian", "it"), Map.entry("portuguese", "pt"),
            Map.entry("hindi", "hi"), Map.entry("telugu", "te"), Map.entry("tamil", "ta"),
            Map.entry("bengali", "bn"), Map.entry("arabic", "ar"), Map.entry("chinese", "zh-CN"),
            Map.entry("japanese", "ja"), Map.entry("korean", "ko"), Map.entry("russian", "ru"),
            Map.entry("dutch", "nl"), Map.entry("turkish", "tr"), Map.entry("urdu", "ur"),
            Map.entry("malayalam", "ml"), Map.entry("kannada", "kn"), Map.entry("marathi", "mr"),
            Map.entry("punjabi", "pa"), Map.entry("gujarati", "gu")
    );

    private static String normalizeWhisperLanguage(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String lower = raw.trim().toLowerCase();
        return WHISPER_LANG_CODES.getOrDefault(lower, raw.trim());
    }

    private TranscriptionResult transcribeWithGemini(
            byte[] audioBytes, String mimeType, String languageHint, BiConsumer<String, String> stageCallback
    ) {
        var cfg = properties.getAi().getGemini();
        String base = stripSlash(cfg.getBaseUrl());
        String uploadedFileName = null;
        String safeMime = (mimeType != null && !mimeType.isBlank()) ? mimeType : "audio/webm";

        try {
            Map<String, Object> audioPart;
            if (audioBytes.length <= GEMINI_INLINE_MAX_BYTES) {
                notify(stageCallback, "processing_with_gemini", null);
                audioPart = Map.of("inline_data", Map.of(
                        "mime_type", safeMime,
                        "data", Base64.getEncoder().encodeToString(audioBytes)
                ));
            } else {
                notify(stageCallback, "uploading_to_gemini", null);
                String[] uploaded = uploadGeminiResumable(base, cfg.getApiKey(), audioBytes, safeMime);
                uploadedFileName = uploaded[0];
                notify(stageCallback, "processing_with_gemini", uploadedFileName);
                audioPart = Map.of("file_data", Map.of(
                        "mime_type", safeMime,
                        "file_uri", uploaded[1]
                ));
            }

            String prompt = String.join("\n",
                    "Transcribe the provided audio VERBATIM in its ORIGINAL spoken language.",
                    "STRICT RULES:",
                    "1. NEVER invent, guess, or complete unintelligible speech. Use [inaudible] when unclear.",
                    "2. NEVER translate the audio — preserve the exact spoken language.",
                    "3. Label distinct voices consistently as Speaker 1, Speaker 2, etc. based ONLY on voice differences. Never infer real names.",
                    "4. Provide accurate segment timestamps in seconds (startSeconds, endSeconds). Never fabricate timestamps beyond the audio.",
                    "5. If no intelligible speech exists, return segments: [].",
                    languageHint != null && !languageHint.isBlank()
                            ? "Language hint: " + languageHint.trim()
                            : "Detect the spoken language automatically (BCP-47 code).",
                    "Return ONLY JSON: {\"detectedLanguage\":\"en\",\"languageConfidence\":0.9,\"durationSeconds\":null,\"diarizationCertainty\":\"uncertain\",\"diarizationNote\":\"...\",\"segments\":[{\"speakerLabel\":\"Speaker 1\",\"startSeconds\":0,\"endSeconds\":4.2,\"text\":\"...\"}]}"
            );

            Map<String, Object> generationConfig = new LinkedHashMap<>();
            generationConfig.put("temperature", 0.1);
            generationConfig.put("responseMimeType", "application/json");
            generationConfig.put("maxOutputTokens", 8192);
            // Disable hidden reasoning tokens for faster verbatim transcription on Gemini 3.x/2.5 Flash models
            generationConfig.put("thinkingConfig", Map.of("thinkingBudget", 0));

            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of("parts", List.of(audioPart, Map.of("text", prompt)))),
                    "generationConfig", generationConfig
            );

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/v1beta/models/" + enc(cfg.getModel()) + ":generateContent"))
                    .timeout(requestTimeout())
                    .header("x-goog-api-key", cfg.getApiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8))
                    .build();

            JsonNode resJson = executeJson(req, "Gemini");
            String text = resJson.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
            if (text.isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", "Gemini returned an empty transcription response.");
            }
            JsonNode parsed = extractJson(text);
            if (parsed == null || parsed.isNull()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", "Gemini returned null transcription JSON.");
            }
            if (parsed.isArray() && parsed.size() == 1) {
                parsed = parsed.get(0);
            }

            List<RawSegment> raw = new ArrayList<>();
            for (JsonNode s : parsed.path("segments")) {
                String segText = s.path("text").asText("").trim();
                if (segText.isEmpty()) continue;
                String spk = nullableText(s.path("speakerLabel"));
                long startMs = Math.round(Math.max(0.0, s.path("startSeconds").asDouble(0)) * 1000);
                long endMs = Math.round(Math.max(0.0, s.path("endSeconds").asDouble(0)) * 1000);
                raw.add(new RawSegment(spk, startMs, endMs, segText, null, null));
            }

            String lang = nullableText(parsed.path("detectedLanguage"));
            if (lang == null && languageHint != null && !languageHint.isBlank()) lang = languageHint.trim();
            Double langConf = parsed.has("languageConfidence") && parsed.get("languageConfidence").isNumber()
                    ? parsed.get("languageConfidence").asDouble() : null;
            Double duration = parsed.has("durationSeconds") && parsed.get("durationSeconds").isNumber()
                    ? parsed.get("durationSeconds").asDouble() : null;
            String note = nullableText(parsed.path("diarizationNote"));
            if (note == null) {
                note = "Speaker labels were estimated via Gemini multimodal audio analysis. Please verify against the recording.";
            }

            DiarizationResult diarization = speakerService.normalize("gem", raw, true, true, note);
            return new TranscriptionResult("gemini", cfg.getModel(), lang, langConf, duration, diarization);
        } finally {
            if (uploadedFileName != null) {
                deleteGeminiFileQuietly(base, cfg.getApiKey(), uploadedFileName);
            }
        }
    }

    private String[] uploadGeminiResumable(String base, String apiKey, byte[] audioBytes, String mimeType) {
        HttpRequest startReq = HttpRequest.newBuilder()
                .uri(URI.create(base + "/upload/v1beta/files"))
                .timeout(Duration.ofSeconds(60))
                .header("x-goog-api-key", apiKey)
                .header("X-Goog-Upload-Protocol", "resumable")
                .header("X-Goog-Upload-Command", "start")
                .header("X-Goog-Upload-Header-Content-Length", String.valueOf(audioBytes.length))
                .header("X-Goog-Upload-Header-Content-Type", mimeType)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"file\":{\"display_name\":\"meeting-audio\"}}", StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> startRes = httpClient.send(startReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (startRes.statusCode() < 200 || startRes.statusCode() >= 300) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "GEMINI_UPLOAD_ERROR", "Gemini file upload initialization failed (HTTP " + startRes.statusCode() + ").");
            }
            String uploadUrl = startRes.headers().firstValue("x-goog-upload-url").orElse(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "GEMINI_UPLOAD_ERROR", "Gemini Files API did not return an upload URL.");
            }
            HttpRequest dataReq = HttpRequest.newBuilder()
                    .uri(URI.create(uploadUrl))
                    .timeout(requestTimeout())
                    .header("X-Goog-Upload-Offset", "0")
                    .header("X-Goog-Upload-Command", "upload, finalize")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(audioBytes))
                    .build();
            JsonNode payload = executeJson(dataReq, "Gemini");
            JsonNode file = payload.path("file");
            String name = nullableText(file.path("name"));
            String uri = nullableText(file.path("uri"));
            if (name == null || uri == null) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "GEMINI_UPLOAD_ERROR", "Gemini Files API response missing file URI.");
            }
            String state = file.path("state").asText("ACTIVE");
            long deadline = System.currentTimeMillis() + 120_000L;
            while ("PROCESSING".equals(state) && System.currentTimeMillis() < deadline) {
                Thread.sleep(2000L);
                HttpRequest check = HttpRequest.newBuilder()
                        .uri(URI.create(base + "/v1beta/" + name))
                        .timeout(Duration.ofSeconds(30))
                        .header("x-goog-api-key", apiKey)
                        .GET()
                        .build();
                JsonNode stateJson = executeJson(check, "Gemini");
                state = stateJson.path("state").asText(state);
            }
            if ("FAILED".equals(state)) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "GEMINI_PROCESSING_FAILED", "Gemini failed to process the uploaded audio file.");
            }
            return new String[]{name, uri};
        } catch (ApiException e) {
            throw e;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_INTERRUPTED", "Audio upload was interrupted.");
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GEMINI_UPLOAD_ERROR", "Failed to upload audio file to Gemini.");
        }
    }

    private void deleteGeminiFileQuietly(String base, String apiKey, String fileName) {
        try {
            HttpRequest del = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/v1beta/" + fileName))
                    .timeout(Duration.ofSeconds(15))
                    .header("x-goog-api-key", apiKey)
                    .DELETE()
                    .build();
            httpClient.send(del, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // Best effort remote privacy cleanup
        }
    }

    private static final int MAX_TRANSIENT_RETRIES = 2;

    JsonNode executeJson(HttpRequest request, String providerLabel) {
        for (int attempt = 0; attempt <= MAX_TRANSIENT_RETRIES; attempt++) {
            try {
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int status = response.statusCode();
                if ((status == 429 || status == 503) && attempt < MAX_TRANSIENT_RETRIES) {
                    long delayMs = computeRetryDelayMs(response, attempt);
                    Thread.sleep(delayMs);
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR",
                            formatSafeError(providerLabel, status, response.body()));
                }
                return objectMapper.readTree(response.body());
            } catch (ApiException e) {
                throw e;
            } catch (HttpTimeoutException e) {
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI_PROVIDER_TIMEOUT",
                        providerLabel + " request timed out. Please retry or check file size.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "AI_REQUEST_INTERRUPTED",
                        providerLabel + " request was interrupted.");
            } catch (Exception e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_NETWORK_ERROR",
                        "Failed to communicate with " + providerLabel + ". Check server network access and configuration.");
            }
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR",
                providerLabel + " remained unavailable after retrying.");
    }

    private static long computeRetryDelayMs(HttpResponse<String> response, int attempt) {
        String retryAfter = response.headers().firstValue("retry-after").orElse(null);
        if (retryAfter != null && !retryAfter.isBlank()) {
            try {
                long seconds = Long.parseLong(retryAfter.trim());
                return Math.min(8000L, Math.max(500L, seconds * 1000L));
            } catch (NumberFormatException ignored) {
                // Fall back to exponential backoff when header is an HTTP date
            }
        }
        long baseMs = 1000L * (1L << attempt); // 1000ms, 2000ms
        long jitterMs = (long) (Math.random() * 250.0);
        return Math.min(8000L, baseMs + jitterMs);
    }

    JsonNode extractJson(String rawText) {
        String trimmed = rawText.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                trimmed = trimmed.substring(firstNewline + 1, lastFence).trim();
            }
        }
        try {
            return objectMapper.readTree(trimmed);
        } catch (Exception e) {
            int start = trimmed.indexOf('{');
            int end = trimmed.lastIndexOf('}');
            if (start >= 0 && end > start) {
                try {
                    return objectMapper.readTree(trimmed.substring(start, end + 1));
                } catch (Exception ignored) {
                    // fall through
                }
            }
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_INVALID_JSON", "AI provider returned malformed JSON output.");
        }
    }

    private String formatSafeError(String provider, int status, String body) {
        String msg = "HTTP " + status;
        if (body != null && !body.isBlank()) {
            try {
                JsonNode n = objectMapper.readTree(body);
                String extracted = n.path("error").isTextual() ? n.path("error").asText()
                        : n.path("error").path("message").asText(n.path("message").asText(n.path("err_msg").asText("")));
                if (!extracted.isBlank()) {
                    msg = "HTTP " + status + ": " + truncate(extracted, 200);
                }
            } catch (Exception ignored) {
                msg = "HTTP " + status + ": " + truncate(body, 160);
            }
        }
        return provider + " returned an error (" + msg + ").";
    }

    private static void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        String part = "--" + boundary + "\r\n" +
                "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" +
                value + "\r\n";
        out.write(part.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFileField(ByteArrayOutputStream out, String boundary, String name, String filename, String contentType, byte[] data) throws IOException {
        String safeFile = filename.replaceAll("[\\r\\n\"\\\\]", "_");
        String header = "--" + boundary + "\r\n" +
                "Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + safeFile + "\"\r\n" +
                "Content-Type: " + contentType + "\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "JSON_ERROR", "Failed to serialize request payload.");
        }
    }

    private static void notify(BiConsumer<String, String> cb, String stage, String extId) {
        if (cb != null) cb.accept(stage, extId);
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String nullableText(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        String t = node.asText("").trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
