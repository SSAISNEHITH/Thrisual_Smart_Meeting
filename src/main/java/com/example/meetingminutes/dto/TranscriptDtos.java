package com.example.meetingminutes.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class TranscriptDtos {

    private TranscriptDtos() {}

    public record SpeakerDto(
            String id,
            String rawLabel,
            String displayName,
            boolean isManuallyRenamed,
            String updatedAt
    ) {}

    public record SegmentDto(
            String id,
            String speakerId,
            String speakerName,
            int segmentIndex,
            long startMs,
            long endMs,
            String originalText,
            String text,
            Double confidence,
            boolean isManuallyEdited,
            boolean isManualAddition,
            boolean isDeleted,
            String updatedAt
    ) {}

    public record TranscriptMetaDto(
            String id,
            String audioRecordingId,
            String provider,
            String model,
            String detectedLanguage,
            Double languageConfidence,
            String diarizationStatus,
            String diarizationNote,
            Double durationSeconds,
            int revisionNumber,
            String createdAt,
            String updatedAt
    ) {}

    public record TranscriptResponse(
            TranscriptMetaDto transcript,
            List<SpeakerDto> speakers,
            List<SegmentDto> segments,
            long revisionCount
    ) {}

    public record RevisionDto(
            String id,
            String segmentId,
            String action,
            String previousText,
            String newText,
            String metadataJson,
            String userName,
            String createdAt
    ) {}

    public record GenerateTranscriptRequest(
            @Size(max = 36) String audioRecordingId,
            @Size(max = 20) String languageHint,
            boolean forceOverwrite
    ) {}

    public record CreateSegmentRequest(
            @Size(max = 36) String speakerId,
            @NotNull @Min(0) Long startMs,
            @NotNull @Min(0) Long endMs,
            @NotBlank(message = "Transcript text cannot be empty.") @Size(max = 10000) String text
    ) {}

    public record UpdateSegmentRequest(
            @Size(max = 36) String speakerId,
            boolean clearSpeaker,
            @Min(0) Long startMs,
            @Min(0) Long endMs,
            @Size(max = 10000) String text
    ) {}

    public record SpeakerNameRequest(
            @NotBlank(message = "Speaker name is required.") @Size(max = 80) String displayName
    ) {}

    public record LanguageUpdateRequest(
            @NotBlank(message = "Language code is required.") @Size(max = 20) String originalLanguage
    ) {}

    public record JobStatusResponse(String meetingStatus, MeetingDtos.JobDto job) {}
}
