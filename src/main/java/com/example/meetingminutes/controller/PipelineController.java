package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.MeetingDtos.JobDto;
import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.FullPipelineService;
import com.example.meetingminutes.services.FullPipelineService.PipelineStatusResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/meetings/{meetingId}/pipeline")
public class PipelineController {

    public record RunPipelineRequest(
            @Size(max = 36) String audioRecordingId,
            @Size(max = 20) String languageHint,
            @Size(max = 20) String targetLanguage,
            boolean forceOverwrite
    ) {}

    private final FullPipelineService pipelineService;

    public PipelineController(FullPipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    @PostMapping("/run")
    public ResponseEntity<Map<String, JobDto>> run(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody(required = false) RunPipelineRequest req
    ) {
        RunPipelineRequest body = req != null ? req : new RunPipelineRequest(null, null, null, false);
        JobDto job = pipelineService.enqueueFullPipeline(
                meetingId,
                AuthService.requireUserId(auth),
                body.audioRecordingId(),
                body.languageHint(),
                body.targetLanguage(),
                body.forceOverwrite()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("job", job));
    }

    @GetMapping("/status")
    public PipelineStatusResponse status(Authentication auth, @PathVariable String meetingId) {
        return pipelineService.getStatus(meetingId, AuthService.requireUserId(auth));
    }
}
