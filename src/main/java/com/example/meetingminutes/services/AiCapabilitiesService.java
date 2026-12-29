package com.example.meetingminutes.services;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.dto.CapabilityDtos.CapabilitiesResponse;
import com.example.meetingminutes.dto.CapabilityDtos.CapabilityStatusDto;
import com.example.meetingminutes.dto.CapabilityDtos.ProviderEntryDto;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AiCapabilitiesService {

    private final AppProperties properties;

    public AiCapabilitiesService(AppProperties properties) {
        this.properties = properties;
    }

    public String resolveTranscriptionProvider() {
        var ai = properties.getAi();
        String explicit = safeLower(ai.getTranscriptionProvider());
        if (!explicit.isEmpty()) {
            return switch (explicit) {
                case "deepgram" -> hasText(ai.getDeepgram().getApiKey()) ? "deepgram" : null;
                case "assemblyai" -> hasText(ai.getAssemblyai().getApiKey()) ? "assemblyai" : null;
                case "openai" -> hasText(ai.getOpenai().getApiKey()) ? "openai" : null;
                case "groq" -> hasText(ai.getGroq().getApiKey()) ? "groq" : null;
                case "gemini" -> hasText(ai.getGemini().getApiKey()) ? "gemini" : null;
                default -> null;
            };
        }
        if (hasText(ai.getDeepgram().getApiKey())) return "deepgram";
        if (hasText(ai.getAssemblyai().getApiKey())) return "assemblyai";
        if (hasText(ai.getOpenai().getApiKey())) return "openai";
        if (hasText(ai.getGroq().getApiKey())) return "groq";
        if (hasText(ai.getGemini().getApiKey())) return "gemini";
        return null;
    }

    public String resolveLlmProvider() {
        var ai = properties.getAi();
        String explicit = safeLower(ai.getLlmProvider());
        if (!explicit.isEmpty()) {
            return switch (explicit) {
                case "openai" -> hasText(ai.getOpenai().getApiKey()) ? "openai" : null;
                case "groq" -> hasText(ai.getGroq().getApiKey()) ? "groq" : null;
                case "gemini" -> hasText(ai.getGemini().getApiKey()) ? "gemini" : null;
                case "anthropic" -> hasText(ai.getAnthropic().getApiKey()) ? "anthropic" : null;
                default -> null;
            };
        }
        if (hasText(ai.getOpenai().getApiKey())) return "openai";
        if (hasText(ai.getGroq().getApiKey())) return "groq";
        if (hasText(ai.getGemini().getApiKey())) return "gemini";
        if (hasText(ai.getAnthropic().getApiKey())) return "anthropic";
        return null;
    }

    public CapabilitiesResponse getCapabilities() {
        var ai = properties.getAi();
        String tx = resolveTranscriptionProvider();
        String llm = resolveLlmProvider();

        String txModel = null;
        boolean diarization = false;
        Long maxDirectBytes = null;
        String txNote = "No transcription API key configured. Set DEEPGRAM_API_KEY, ASSEMBLYAI_API_KEY, OPENAI_API_KEY, GROQ_API_KEY, or GEMINI_API_KEY in the server environment.";

        if ("deepgram".equals(tx)) {
            txModel = ai.getDeepgram().getModel();
            diarization = true;
            maxDirectBytes = properties.getMaxAudioBytes();
            txNote = "Audio is sent to Deepgram API for speech-to-text, language detection, and audio-based speaker diarization.";
        } else if ("assemblyai".equals(tx)) {
            txModel = "assemblyai-v2";
            diarization = true;
            maxDirectBytes = properties.getMaxAudioBytes();
            txNote = "Audio is uploaded to AssemblyAI API for transcription, language detection, and speaker diarization.";
        } else if ("openai".equals(tx)) {
            txModel = ai.getOpenai().getTranscriptionModel();
            diarization = txModel != null && txModel.toLowerCase().contains("diarize");
            maxDirectBytes = 25L * 1024L * 1024L;
            txNote = diarization
                    ? "Audio is sent to OpenAI Audio Transcriptions API (diarized output, max 25 MB per file)."
                    : "Audio is sent to OpenAI Audio Transcriptions API (max 25 MB). Speaker diarization is unavailable with this model.";
        } else if ("groq".equals(tx)) {
            txModel = ai.getGroq().getTranscriptionModel();
            diarization = false;
            maxDirectBytes = 25L * 1024L * 1024L;
            txNote = "Audio is sent to Groq Whisper API (max 25 MB per file) for speech-to-text, language detection, and timestamps. Automated speaker diarization is unavailable on Groq Whisper — add/rename speakers manually.";
        } else if ("gemini".equals(tx)) {
            txModel = ai.getGemini().getModel();
            diarization = true;
            maxDirectBytes = properties.getMaxAudioBytes();
            txNote = "Audio is sent to Google Gemini API for transcription, language detection, and best-effort speaker separation (review labels carefully).";
        }

        String llmModel = null;
        String llmNote = "No LLM API key configured. Set OPENAI_API_KEY, GROQ_API_KEY, GEMINI_API_KEY, or ANTHROPIC_API_KEY in the server environment for AI translation and minutes generation.";
        if ("openai".equals(llm)) {
            llmModel = ai.getOpenai().getLlmModel();
            llmNote = "Transcript text is sent to OpenAI API for translation and structured minutes extraction.";
        } else if ("groq".equals(llm)) {
            llmModel = ai.getGroq().getLlmModel();
            llmNote = "Transcript text is sent to Groq API for translation and structured minutes extraction.";
        } else if ("gemini".equals(llm)) {
            llmModel = ai.getGemini().getModel();
            llmNote = "Transcript text is sent to Google Gemini API for translation and structured minutes extraction.";
        } else if ("anthropic".equals(llm)) {
            llmModel = ai.getAnthropic().getModel();
            llmNote = "Transcript text is sent to Anthropic API for translation and structured minutes extraction.";
        }

        List<ProviderEntryDto> providers = List.of(
                new ProviderEntryDto("deepgram", hasText(ai.getDeepgram().getApiKey()),
                        List.of("transcription", "diarization", "language_detection"), "DEEPGRAM_API_KEY"),
                new ProviderEntryDto("assemblyai", hasText(ai.getAssemblyai().getApiKey()),
                        List.of("transcription", "diarization", "language_detection"), "ASSEMBLYAI_API_KEY"),
                new ProviderEntryDto("openai", hasText(ai.getOpenai().getApiKey()),
                        List.of("transcription", "translation", "minutes"), "OPENAI_API_KEY"),
                new ProviderEntryDto("groq", hasText(ai.getGroq().getApiKey()),
                        List.of("transcription", "language_detection", "translation", "minutes"), "GROQ_API_KEY"),
                new ProviderEntryDto("gemini", hasText(ai.getGemini().getApiKey()),
                        List.of("transcription", "diarization", "language_detection", "translation", "minutes"), "GEMINI_API_KEY"),
                new ProviderEntryDto("anthropic", hasText(ai.getAnthropic().getApiKey()),
                        List.of("translation", "minutes"), "ANTHROPIC_API_KEY")
        );

        return new CapabilitiesResponse(
                new CapabilityStatusDto(tx != null, tx, txModel, true, diarization, tx != null, maxDirectBytes, txNote),
                new CapabilityStatusDto(llm != null, llm, llmModel, true, null, null, null, llmNote),
                new CapabilityStatusDto(llm != null, llm, llmModel, true, null, null, null, llmNote),
                providers
        );
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.trim().toLowerCase();
    }
}
