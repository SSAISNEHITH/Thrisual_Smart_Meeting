package com.example.meetingminutes.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String allowedOrigins = "http://localhost:8080,http://127.0.0.1:8080";
    private boolean cookieSecure = false;
    private String audioStorageDir = "./data/audio";
    private int maxAudioFileMb = 100;
    private int tempCleanupHours = 24;
    private String pdfFontPath = "";
    private String pdfFontBoldPath = "";
    private RateLimit rateLimit = new RateLimit();
    private Ai ai = new Ai();

    public String getAllowedOrigins() { return allowedOrigins; }
    public void setAllowedOrigins(String allowedOrigins) { this.allowedOrigins = allowedOrigins; }
    public boolean isCookieSecure() { return cookieSecure; }
    public void setCookieSecure(boolean cookieSecure) { this.cookieSecure = cookieSecure; }
    public String getAudioStorageDir() { return audioStorageDir; }
    public void setAudioStorageDir(String audioStorageDir) { this.audioStorageDir = audioStorageDir; }
    public int getMaxAudioFileMb() { return maxAudioFileMb; }
    public void setMaxAudioFileMb(int maxAudioFileMb) { this.maxAudioFileMb = maxAudioFileMb; }
    public long getMaxAudioBytes() { return (long) maxAudioFileMb * 1024L * 1024L; }
    public int getTempCleanupHours() { return tempCleanupHours; }
    public void setTempCleanupHours(int tempCleanupHours) { this.tempCleanupHours = tempCleanupHours; }
    public String getPdfFontPath() { return pdfFontPath; }
    public void setPdfFontPath(String pdfFontPath) { this.pdfFontPath = pdfFontPath; }
    public String getPdfFontBoldPath() { return pdfFontBoldPath; }
    public void setPdfFontBoldPath(String pdfFontBoldPath) { this.pdfFontBoldPath = pdfFontBoldPath; }
    public RateLimit getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimit rateLimit) { this.rateLimit = rateLimit; }
    public Ai getAi() { return ai; }
    public void setAi(Ai ai) { this.ai = ai; }

    public static class RateLimit {
        private int authPer15Min = 30;
        private int apiPerMin = 300;
        private int uploadPer15Min = 30;
        private int aiPer15Min = 20;
        private int exportPer15Min = 60;

        public int getAuthPer15Min() { return authPer15Min; }
        public void setAuthPer15Min(int v) { this.authPer15Min = v; }
        public int getApiPerMin() { return apiPerMin; }
        public void setApiPerMin(int v) { this.apiPerMin = v; }
        public int getUploadPer15Min() { return uploadPer15Min; }
        public void setUploadPer15Min(int v) { this.uploadPer15Min = v; }
        public int getAiPer15Min() { return aiPer15Min; }
        public void setAiPer15Min(int v) { this.aiPer15Min = v; }
        public int getExportPer15Min() { return exportPer15Min; }
        public void setExportPer15Min(int v) { this.exportPer15Min = v; }
    }

    public static class Ai {
        private String transcriptionProvider = "";
        private String llmProvider = "";
        private int requestTimeoutSeconds = 180;
        private Deepgram deepgram = new Deepgram();
        private AssemblyAi assemblyai = new AssemblyAi();
        private OpenAi openai = new OpenAi();
        private Groq groq = new Groq();
        private Gemini gemini = new Gemini();
        private Anthropic anthropic = new Anthropic();

        public String getTranscriptionProvider() { return transcriptionProvider; }
        public void setTranscriptionProvider(String v) { this.transcriptionProvider = v; }
        public String getLlmProvider() { return llmProvider; }
        public void setLlmProvider(String v) { this.llmProvider = v; }
        public int getRequestTimeoutSeconds() { return requestTimeoutSeconds; }
        public void setRequestTimeoutSeconds(int v) { this.requestTimeoutSeconds = v; }
        public Deepgram getDeepgram() { return deepgram; }
        public void setDeepgram(Deepgram v) { this.deepgram = v; }
        public AssemblyAi getAssemblyai() { return assemblyai; }
        public void setAssemblyai(AssemblyAi v) { this.assemblyai = v; }
        public OpenAi getOpenai() { return openai; }
        public void setOpenai(OpenAi v) { this.openai = v; }
        public Groq getGroq() { return groq; }
        public void setGroq(Groq v) { this.groq = v; }
        public Gemini getGemini() { return gemini; }
        public void setGemini(Gemini v) { this.gemini = v; }
        public Anthropic getAnthropic() { return anthropic; }
        public void setAnthropic(Anthropic v) { this.anthropic = v; }
    }

    public static class Deepgram {
        private String apiKey = "";
        private String model = "nova-3";
        private String baseUrl = "https://api.deepgram.com";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getModel() { return model; }
        public void setModel(String v) { this.model = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }

    public static class AssemblyAi {
        private String apiKey = "";
        private String baseUrl = "https://api.assemblyai.com";
        private long pollIntervalMs = 3000;
        private long timeoutMs = 600000;

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
        public long getPollIntervalMs() { return pollIntervalMs; }
        public void setPollIntervalMs(long v) { this.pollIntervalMs = v; }
        public long getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(long v) { this.timeoutMs = v; }
    }

    public static class OpenAi {
        private String apiKey = "";
        private String transcriptionModel = "gpt-4o-transcribe-diarize";
        private String llmModel = "gpt-4o-mini";
        private String baseUrl = "https://api.openai.com";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getTranscriptionModel() { return transcriptionModel; }
        public void setTranscriptionModel(String v) { this.transcriptionModel = v; }
        public String getLlmModel() { return llmModel; }
        public void setLlmModel(String v) { this.llmModel = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }

    public static class Groq {
        private String apiKey = "";
        private String transcriptionModel = "whisper-large-v3-turbo";
        private String llmModel = "openai/gpt-oss-120b";
        private String baseUrl = "https://api.groq.com";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getTranscriptionModel() { return transcriptionModel; }
        public void setTranscriptionModel(String v) { this.transcriptionModel = v; }
        public String getLlmModel() { return llmModel; }
        public void setLlmModel(String v) { this.llmModel = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }

    public static class Gemini {
        private String apiKey = "";
        private String model = "gemini-3.1-flash-lite";
        private String baseUrl = "https://generativelanguage.googleapis.com";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getModel() { return model; }
        public void setModel(String v) { this.model = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }

    public static class Anthropic {
        private String apiKey = "";
        private String model = "claude-sonnet-5";
        private String apiVersion = "2023-06-01";
        private String baseUrl = "https://api.anthropic.com";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getModel() { return model; }
        public void setModel(String v) { this.model = v; }
        public String getApiVersion() { return apiVersion; }
        public void setApiVersion(String v) { this.apiVersion = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }
}
