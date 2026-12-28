package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.MinutesDtos.*;
import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.MeetingSummaryService;
import com.example.meetingminutes.services.MinutesService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/meetings/{meetingId}/minutes")
public class MinutesController {

    private final MinutesService minutesService;
    private final MeetingSummaryService summaryService;

    public MinutesController(MinutesService minutesService, MeetingSummaryService summaryService) {
        this.minutesService = minutesService;
        this.summaryService = summaryService;
    }

    @GetMapping
    public MinutesResponse get(Authentication auth, @PathVariable String meetingId) {
        return minutesService.getMinutes(meetingId, AuthService.requireUserId(auth));
    }

    @PostMapping("/generate")
    public MinutesResponse generate(
            Authentication auth,
            @PathVariable String meetingId,
            @RequestBody(required = false) GenerateMinutesRequest req
    ) {
        String userId = AuthService.requireUserId(auth);
        summaryService.generateAndPersist(meetingId, userId, req != null && req.forceOverwrite());
        return minutesService.getMinutes(meetingId, userId);
    }

    @PutMapping
    public Map<String, MinutesDto> save(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody SaveMinutesRequest req
    ) {
        return Map.of("minutes", minutesService.saveMinutes(meetingId, AuthService.requireUserId(auth), req));
    }

    @PostMapping("/action-items")
    public Map<String, MinutesDto> addActionItem(
            Authentication auth,
            @PathVariable String meetingId,
            @Valid @RequestBody ActionItemRequest req
    ) {
        return Map.of("minutes", minutesService.addActionItem(meetingId, AuthService.requireUserId(auth), req));
    }

    @PatchMapping("/action-items/{itemId}")
    public Map<String, MinutesDto> updateActionItem(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String itemId,
            @Valid @RequestBody UpdateActionItemRequest req
    ) {
        return Map.of("minutes", minutesService.updateActionItem(meetingId, AuthService.requireUserId(auth), itemId, req));
    }

    @DeleteMapping("/action-items/{itemId}")
    public Map<String, MinutesDto> deleteActionItem(
            Authentication auth,
            @PathVariable String meetingId,
            @PathVariable String itemId
    ) {
        return Map.of("minutes", minutesService.deleteActionItem(meetingId, AuthService.requireUserId(auth), itemId));
    }

    @PostMapping("/approve")
    public Map<String, MinutesDto> approve(Authentication auth, @PathVariable String meetingId) {
        return Map.of("minutes", minutesService.approve(meetingId, AuthService.requireUserId(auth)));
    }

    @PostMapping("/revoke-approval")
    public Map<String, MinutesDto> revokeApproval(Authentication auth, @PathVariable String meetingId) {
        return Map.of("minutes", minutesService.revokeApproval(meetingId, AuthService.requireUserId(auth)));
    }
}
