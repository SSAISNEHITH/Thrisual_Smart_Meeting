package com.example.meetingminutes.controller;

import com.example.meetingminutes.dto.CapabilityDtos.CapabilitiesResponse;
import com.example.meetingminutes.services.AiCapabilitiesService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/capabilities")
public class CapabilitiesController {

    private final AiCapabilitiesService capabilitiesService;

    public CapabilitiesController(AiCapabilitiesService capabilitiesService) {
        this.capabilitiesService = capabilitiesService;
    }

    @GetMapping
    public CapabilitiesResponse getCapabilities() {
        return capabilitiesService.getCapabilities();
    }
}
