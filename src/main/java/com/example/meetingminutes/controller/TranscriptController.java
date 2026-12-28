package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.MeetingDtos.JobDto;
import com.example.meetingminutes.dto.TranscriptDtos.*;
import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.TranscriptService;
import com.example.meetingminutes.services.TranscriptionJobService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/meetings/{meetingId}/transcript")
public class TranscriptController {

    private final TranscriptionJobService jobService;
    private final TranscriptService transcriptService;

    public TranscriptController(TranscriptionJobService jobService, TranscriptService transcriptService) {
        this.jobService = jobService;
        this.transcriptService = transcriptService;
    }

    @PostMapping("/generate")
    public ResponseEntity<Map<String, JobDto>> generate(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody(required = false) GenerateTranscriptRequest req
    ) {
        GenerateTranscriptRequest body = req != null ? req : new GenerateTranscriptRequest(null, null, false);
        JobDto job = jobService.enqueueTranscription(
                meetingId, AuthService.requireUserId(auth), body.audioRecordingId(), body.languageHint(), body.forceOverwrite());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("job", job));
    }

    @GetMapping("/status")
    public JobStatusResponse status(Authentication auth, @PathVariable String meetingId) {
        return jobService.getStatus(meetingId, AuthService.requireUserId(auth));
    }

    @GetMapping
    public TranscriptResponse get(
            Authentication auth,
            @PathVariable String meetingId,
            @RequestParam(defaultValue = "false") boolean includeDeleted
    ) {
        return transcriptService.getTranscript(meetingId, AuthService.requireUserId(auth), includeDeleted);
    }

    @PatchMapping("/language")
    public Map<String, String> updateLanguage(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody LanguageUpdateRequest req
    ) {
        String lang = transcriptService.updateLanguage(meetingId, AuthService.requireUserId(auth), req.originalLanguage());
        return Map.of("originalLanguage", lang);
    }

    @PostMapping("/speakers")
    public ResponseEntity<SpeakerDto> addSpeaker(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody SpeakerNameRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(transcriptService.addSpeaker(meetingId, AuthService.requireUserId(auth), req.displayName()));
    }

    @PatchMapping("/speakers/{speakerId}")
    public SpeakerDto renameSpeaker(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String speakerId,
            @Valid @RequestBody SpeakerNameRequest req
    ) {
        return transcriptService.renameSpeaker(meetingId, AuthService.requireUserId(auth), speakerId, req.displayName());
    }

    @PostMapping("/segments")
    public ResponseEntity<SegmentDto> addSegment(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody CreateSegmentRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(transcriptService.addSegment(meetingId, AuthService.requireUserId(auth), req));
    }

    @PatchMapping("/segments/{segmentId}")
    public SegmentDto editSegment(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String segmentId,
            @Valid @RequestBody UpdateSegmentRequest req
    ) {
        return transcriptService.editSegment(meetingId, AuthService.requireUserId(auth), segmentId, req);
    }

    @DeleteMapping("/segments/{segmentId}")
    public Map<String, Object> deleteSegment(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String segmentId
    ) {
        transcriptService.deleteSegment(meetingId, AuthService.requireUserId(auth), segmentId);
        return Map.of("deleted", true, "id", segmentId);
    }

    @PostMapping("/segments/{segmentId}/restore")
    public Map<String, Object> restoreSegment(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String segmentId
    ) {
        transcriptService.restoreSegment(meetingId, AuthService.requireUserId(auth), segmentId);
        return Map.of("restored", true, "id", segmentId);
    }

    @GetMapping("/revisions")
    public Map<String, List<RevisionDto>> revisions(Authentication auth, @PathVariable String meetingId) {
        return Map.of("revisions", transcriptService.getRevisions(meetingId, AuthService.requireUserId(auth)));
    }
}
