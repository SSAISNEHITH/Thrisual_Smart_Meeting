package com.example.meetingminutes.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class TranslationDtos {

    private TranslationDtos() {}

    public record TranslationMetaDto(
            String id,
            String targetLanguage,
            String sourceLanguage,
            String provider,
            String model,
            String status,
            String warningNote,
            long failedCount,
            long uncertainCount,
            String createdAt,
            String updatedAt
    ) {}

    public record AlignedSegmentDto(
            String segmentId,
            long startMs,
            long endMs,
            String speakerName,
            String originalText,
            String translatedText,
            String status,
            String errorNote,
            boolean isManuallyEdited,
            String updatedAt
    ) {}

    public record TranslationsListResponse(String sourceLanguage, List<TranslationMetaDto> translations) {}

    public record TranslationDetailResponse(
            String sourceLanguage,
            TranslationMetaDto translation,
            List<AlignedSegmentDto> rows
    ) {}

    public record GenerateTranslationRequest(boolean overwriteManual) {}

    public record UpdateTranslationSegmentRequest(
            @NotBlank(message = "Translated text cannot be empty.") @Size(max = 10000) String translatedText
    ) {}

    public record GenerateTranslationResponse(
            String translationId,
            String targetLanguage,
            String sourceLanguage,
            String provider,
            String model,
            String status,
            String warningNote,
            int translatedCount,
            int failedCount,
            int preservedManualCount
    ) {}
}
