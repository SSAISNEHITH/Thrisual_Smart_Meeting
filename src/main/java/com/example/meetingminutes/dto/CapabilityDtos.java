package com.example.meetingminutes.dto;

import java.util.List;

public final class CapabilityDtos {

    private CapabilityDtos() {}

    public record CapabilityStatusDto(
            boolean configured,
            String provider,
            String model,
            boolean requiresExternalApi,
            Boolean diarizationSupported,
            Boolean languageDetectionSupported,
            Long maxDirectBytes,
            String note
    ) {}

    public record ProviderEntryDto(
            String id,
            boolean configured,
            List<String> capabilities,
            String envVar
    ) {}

    public record CapabilitiesResponse(
            CapabilityStatusDto transcription,
            CapabilityStatusDto translation,
            CapabilityStatusDto minutes,
            List<ProviderEntryDto> providers
    ) {}
}
