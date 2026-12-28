package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.MeetingDtos.AudioRecordingDto;
import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.services.AudioStorageService;
import com.example.meetingminutes.services.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Map;

@RestController
@RequestMapping("/api/meetings/{meetingId}/audio")
public class AudioController {

    private final AudioStorageService storageService;

    public AudioController(AudioStorageService storageService) {
        this.storageService = storageService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<AudioRecordingDto> upload(
            Authentication auth,
            @PathVariable String meetingId,
            @RequestPart("audio") MultipartFile file,
            @RequestParam(defaultValue = "uploaded") String source,
            @RequestParam(required = false) Double durationSeconds
    ) {
        AudioRecordingEntity saved = storageService.storeUpload(
                meetingId, AuthService.requireUserId(auth), file, source, durationSeconds);
        AudioRecordingDto dto = new AudioRecordingDto(
                saved.getId(), saved.getOriginalFilename(), saved.getMimeType(),
                saved.getFileSizeBytes(), saved.getDurationSeconds(), saved.getSource().name(),
                saved.getSha256Hash(), saved.getCreatedAt()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @GetMapping("/{audioId}")
    public ResponseEntity<StreamingResponseBody> stream(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String audioId,
            @RequestHeader(value = "Range", required = false) String rangeHeader
    ) {
        return storageService.streamPrivateAudio(meetingId, audioId, AuthService.requireUserId(auth), rangeHeader);
    }

    @DeleteMapping("/{audioId}")
    public Map<String, Object> delete(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String audioId
    ) {
        boolean removed = storageService.deleteAudio(meetingId, audioId, AuthService.requireUserId(auth));
        return Map.of("deleted", true, "fileRemoved", removed);
    }
}
