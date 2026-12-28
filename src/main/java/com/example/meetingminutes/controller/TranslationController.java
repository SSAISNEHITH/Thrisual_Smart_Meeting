package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.TranslationDtos.*;
import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.TranslationService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/meetings/{meetingId}/translations")
public class TranslationController {

    private final TranslationService translationService;

    public TranslationController(TranslationService translationService) {
        this.translationService = translationService;
    }

    @GetMapping
    public TranslationsListResponse list(Authentication auth, @PathVariable String meetingId) {
        return translationService.listTranslations(meetingId, AuthService.requireUserId(auth));
    }

    @GetMapping("/{language}")
    public TranslationDetailResponse get(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String language
    ) {
        return translationService.getTranslation(meetingId, AuthService.requireUserId(auth), language);
    }

    @PostMapping("/{language}/generate")
    public GenerateTranslationResponse generate(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String language,
            @RequestBody(required = false) GenerateTranslationRequest req
    ) {
        boolean overwrite = req != null && req.overwriteManual();
        return translationService.generateTranslation(meetingId, AuthService.requireUserId(auth), language, overwrite);
    }

    @PatchMapping("/{language}/segments/{segmentId}")
    public AlignedSegmentDto editSegment(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String language,
            @PathVariable String segmentId,
            @Valid @RequestBody UpdateTranslationSegmentRequest req
    ) {
        return translationService.editSegmentTranslation(
                meetingId, AuthService.requireUserId(auth), language, segmentId, req.translatedText());
    }

    @DeleteMapping("/{language}")
    public Map<String, Boolean> delete(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String language
    ) {
        translationService.deleteTranslation(meetingId, AuthService.requireUserId(auth), language);
        return Map.of("deleted", true);
    }
}
