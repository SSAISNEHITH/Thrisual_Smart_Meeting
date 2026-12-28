package com.example.meetingminutes.config;

import com.example.meetingminutes.services.AiCapabilitiesService;
import com.example.meetingminutes.services.AudioStorageService;
import com.example.meetingminutes.services.TranscriptionJobService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class StartupRecoveryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupRecoveryRunner.class);

    private final TranscriptionJobService jobService;
    private final AudioStorageService storageService;
    private final AiCapabilitiesService capabilitiesService;
    private final AppProperties properties;

    public StartupRecoveryRunner(
            TranscriptionJobService jobService,
            AudioStorageService storageService,
            AiCapabilitiesService capabilitiesService,
            AppProperties properties
    ) {
        this.jobService = jobService;
        this.storageService = storageService;
        this.capabilitiesService = capabilitiesService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        int recovered = jobService.recoverInterruptedJobs();
        if (recovered > 0) {
            log.info("Recovered {} interrupted background job(s) after restart.", recovered);
        }
        int deleted = storageService.cleanupStaleTempFiles(properties.getTempCleanupHours());
        if (deleted > 0) {
            log.info("Removed {} stale temporary upload file(s).", deleted);
        }
        var caps = capabilitiesService.getCapabilities();
        log.info("AI Capabilities — Transcription: {}, Translation/Minutes: {}",
                caps.transcription().configured() ? caps.transcription().provider() : "NOT CONFIGURED",
                caps.translation().configured() ? caps.translation().provider() : "NOT CONFIGURED");
    }
}
