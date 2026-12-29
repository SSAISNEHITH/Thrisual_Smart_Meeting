package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.MeetingDtos.*;
import com.example.meetingminutes.services.AuthService;
import com.example.meetingminutes.services.MeetingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/meetings")
public class MeetingController {

    private final MeetingService meetingService;

    public MeetingController(MeetingService meetingService) {
        this.meetingService = meetingService;
    }

    @GetMapping
    public PagedMeetingsResponse list(
            Authentication auth,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return meetingService.listMeetings(AuthService.requireUserId(auth), search, status, page, limit);
    }

    @PostMapping
    public ResponseEntity<MeetingDetailResponse> create(
            Authentication auth,
            @Valid @RequestBody CreateMeetingRequest req
    ) {
        MeetingDetailResponse created = meetingService.createMeeting(AuthService.requireUserId(auth), req);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}")
    public MeetingDetailResponse detail(Authentication auth, @PathVariable String id) {
        return meetingService.getMeetingDetail(id, AuthService.requireUserId(auth));
    }

    @PatchMapping("/{id}")
    public MeetingDetailResponse update(
            Authentication auth,
            @PathVariable String id,
            @Valid @RequestBody UpdateMeetingRequest req
    ) {
        return meetingService.updateMeeting(id, AuthService.requireUserId(auth), req);
    }

    @DeleteMapping("/{id}")
    public DeleteMeetingResponse delete(Authentication auth, @PathVariable String id) {
        return meetingService.deleteMeeting(id, AuthService.requireUserId(auth));
    }
}
