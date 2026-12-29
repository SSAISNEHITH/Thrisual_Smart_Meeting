package com.example.meetingminutes;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ProviderNotConfiguredException;
import com.example.meetingminutes.model.Enums.DiarizationStatus;
import com.example.meetingminutes.services.AiCapabilitiesService;
import com.example.meetingminutes.services.SpeakerIdentificationService;
import com.example.meetingminutes.services.SpeechToTextService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated contract tests using a local JDK HttpServer strictly inside src/test.
 * Verifies real HTTP serialization, parsing, diarization normalization, and error honesty.
 */
class AiServicesContractTest {

    private HttpServer server;
    private String baseUrl;
    private AppProperties props;
    private ObjectMapper mapper;
    private HttpClient httpClient;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        props = new AppProperties();
        mapper = new ObjectMapper();
        httpClient = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void unconfiguredProviderThrows503NeverFakeData() {
        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        assertThrows(ProviderNotConfiguredException.class,
                () -> stt.transcribe(new byte[100], "audio/wav", "test.wav", null, null));
    }

    @Test
    void deepgramResponseNormalizedWithSpeakersAndLowConfidenceFlag() {
        server.createContext("/v1/listen", exchange -> {
            String json = """
                    {
                      "metadata": {"duration": 14.5},
                      "results": {
                        "channels": [{"detected_language": "en", "language_confidence": 0.99}],
                        "utterances": [
                          {"start": 0.2, "end": 4.0, "confidence": 0.98, "speaker": 0, "speaker_confidence": 0.92, "transcript": "Let us review the launch date."},
                          {"start": 4.2, "end": 8.1, "confidence": 0.91, "speaker": 1, "speaker_confidence": 0.45, "transcript": "We need security sign-off first."}
                        ]
                      }
                    }
                    """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getDeepgram().setApiKey("test-key-not-real");
        props.getAi().getDeepgram().setBaseUrl(baseUrl);

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        var result = stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null);

        assertEquals("deepgram", result.provider());
        assertEquals("en", result.detectedLanguage());
        assertEquals(14.5, result.durationSeconds());
        assertEquals(2, result.diarization().speakers().size());
        assertEquals("Speaker 1", result.diarization().speakers().get(0).displayName());
        assertEquals("Speaker 2", result.diarization().speakers().get(1).displayName());
        assertEquals(DiarizationStatus.uncertain, result.diarization().status());
        assertEquals(2, result.diarization().segments().size());
    }

    @Test
    void providerErrorPropagatedHonestlyWithoutFabrication() {
        server.createContext("/v1/listen", exchange -> {
            byte[] body = "{\"err_msg\":\"Invalid credentials\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getDeepgram().setApiKey("bad-key");
        props.getAi().getDeepgram().setBaseUrl(baseUrl);

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        ApiException ex = assertThrows(ApiException.class,
                () -> stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null));
        assertTrue(ex.getMessage().contains("401"));
        assertFalse(ex.getMessage().contains("bad-key"));
    }

    @Test
    void openAiWhisperWithoutDiarizeReportsDiarizationUnavailable() {
        server.createContext("/v1/audio/transcriptions", exchange -> {
            String json = """
                    {
                      "language": "english",
                      "duration": 6.0,
                      "segments": [{"start": 0.0, "end": 5.5, "text": "Testing OpenAI transcription."}]
                    }
                    """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getOpenai().setApiKey("test-openai-key");
        props.getAi().getOpenai().setTranscriptionModel("whisper-1");
        props.getAi().getOpenai().setBaseUrl(baseUrl);

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        var result = stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null);

        assertEquals("openai", result.provider());
        assertEquals(DiarizationStatus.unavailable, result.diarization().status());
        assertEquals(1, result.diarization().segments().size());
        assertNull(result.diarization().segments().get(0).speakerRawLabel());
    }

    @Test
    void geminiMultimodalDiarizationMarkedUncertainForHumanVerification() {
        server.createContext("/v1beta/models/", exchange -> {
            String json = """
                    {
                      "candidates": [{
                        "content": {
                          "parts": [{
                            "text": "{\\"detectedLanguage\\":\\"hi\\",\\"languageConfidence\\":0.88,\\"durationSeconds\\":10.0,\\"diarizationCertainty\\":\\"available\\",\\"segments\\":[{\\"speakerLabel\\":\\"Speaker 1\\",\\"startSeconds\\":0,\\"endSeconds\\":5,\\"text\\":\\"नमस्ते टीम।\\"}]}"
                          }]
                        }
                      }]
                    }
                    """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getGemini().setApiKey("test-gemini-key");
        props.getAi().getGemini().setBaseUrl(baseUrl);

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        var result = stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null);

        assertEquals("gemini", result.provider());
        assertEquals("hi", result.detectedLanguage());
        assertEquals("नमस्ते टीम।", result.diarization().segments().get(0).text());
        assertEquals(DiarizationStatus.uncertain, result.diarization().status());
    }

    @Test
    void groqWhisperTranscriptionNormalizesLanguageAndMarksDiarizationUnavailable() {
        server.createContext("/openai/v1/audio/transcriptions", exchange -> {
            String json = """
                    {
                      "language": "English",
                      "duration": 9.2,
                      "segments": [{"start": 0.5, "end": 4.5, "text": "Hello everyone, welcome to the meeting."}]
                    }
                    """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getGroq().setApiKey("gsk_test_not_real");
        props.getAi().getGroq().setBaseUrl(baseUrl);

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        var result = stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null);

        assertEquals("groq", result.provider());
        assertEquals("whisper-large-v3-turbo", result.model());
        assertEquals("en", result.detectedLanguage());
        assertEquals(9.2, result.durationSeconds());
        assertEquals(DiarizationStatus.unavailable, result.diarization().status());
        assertEquals(500L, result.diarization().segments().get(0).startMs());
        assertEquals(4500L, result.diarization().segments().get(0).endMs());
    }

    @Test
    void retriesTransient429AndSucceedsWithBoundedBackoff() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/v1beta/models/gemini-3.1-flash-lite:generateContent", exchange -> {
            int attempt = calls.incrementAndGet();
            if (attempt == 1) {
                byte[] err = "{\"error\":{\"message\":\"Rate limit exceeded\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.getResponseHeaders().add("Retry-After", "0");
                exchange.sendResponseHeaders(429, err.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(err); }
                return;
            }
            String json = """
                    {"candidates":[{"content":{"parts":[{"text":"{\\"detectedLanguage\\":\\"en\\",\\"segments\\":[{\\"speakerLabel\\":\\"Speaker 1\\",\\"startSeconds\\":0,\\"endSeconds\\":2,\\"text\\":\\"Hello MeetScribe.\\"}]}"}]}}]}
                    """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
        });

        props.getAi().getGemini().setApiKey("test-gemini-not-real");
        props.getAi().getGemini().setBaseUrl(baseUrl);
        props.getAi().getGemini().setModel("gemini-3.1-flash-lite");

        SpeechToTextService stt = new SpeechToTextService(
                props, new AiCapabilitiesService(props), new SpeakerIdentificationService(), httpClient, mapper);
        var result = stt.transcribe(new byte[128], "audio/wav", "test.wav", null, null);

        assertEquals(2, calls.get());
        assertEquals("gemini", result.provider());
        assertEquals("Hello MeetScribe.", result.diarization().segments().get(0).text());
    }
}
