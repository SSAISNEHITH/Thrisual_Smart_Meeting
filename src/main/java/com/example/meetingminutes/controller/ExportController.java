package com.example.meetingminutes.controller;

import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.DocumentExportService;
import com.example.meetingminutes.services.DocumentExportService.ExportResult;
import com.example.meetingminutes.util.SecuritySanitizer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/meetings/{meetingId}/export")
public class ExportController {

    private final DocumentExportService exportService;

    public ExportController(DocumentExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/transcript")
    public ResponseEntity<byte[]> exportTranscript(
            Authentication auth,
            @PathVariable String meetingId,
            @RequestParam(defaultValue = "pdf") String format,
            @RequestParam(defaultValue = "original") String content,
            @RequestParam(required = false) String language
    ) {
        ExportResult result = exportService.exportTranscript(
                meetingId, AuthService.requireUserId(auth), format, content, language);
        return toFileResponse(result);
    }

    @GetMapping("/minutes")
    public ResponseEntity<byte[]> exportMinutes(
            Authentication auth,
            @PathVariable String meetingId,
            @RequestParam(defaultValue = "pdf") String format
    ) {
        ExportResult result = exportService.exportMinutes(meetingId, AuthService.requireUserId(auth), format);
        return toFileResponse(result);
    }

    private static ResponseEntity<byte[]> toFileResponse(ExportResult result) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(result.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, SecuritySanitizer.buildContentDisposition(result.filename(), "attachment"))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0")
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(result.bytes().length)
                .body(result.bytes());
    }
}
