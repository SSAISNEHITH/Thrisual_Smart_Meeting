package com.example.meetingminutes.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class MeetingDtos {

    private MeetingDtos() {}

    public record ParticipantDto(String id, String name) {}

    public record AudioRecordingDto(
            String id,
            String originalFilename,
            String mimeType,
            long fileSizeBytes,
            Double durationSeconds,
            String source,
            String sha256Hash,
            String createdAt
    ) {}

    public record JobDto(
            String id,
            String provider,
            String status,
            String progressStage,
            String errorCode,
            String errorMessage,
            String createdAt,
            String startedAt,
            String completedAt,
            String updatedAt
    ) {}

    public record TranscriptSummaryDto(
            String id,
            String provider,
            String model,
            String detectedLanguage,
            String diarizationStatus,
            int revisionNumber,
            String updatedAt
    ) {}

    public record TranslationSummaryDto(
            String id,
            String targetLanguage,
            String sourceLanguage,
            String provider,
            String model,
            String status,
            String warningNote,
            long failedCount,
            long uncertainCount,
            String updatedAt
    ) {}

    public record MinutesSummaryDto(
            String id,
            String approvedAt,
            boolean isAiGenerated,
            boolean isManuallyEdited,
            String updatedAt
    ) {}

    public record MeetingListItemDto(
            String id,
            String title,
            String meetingDate,
            String description,
            String status,
            String originalLanguage,
            Double durationSeconds,
            long participantCount,
            long audioCount,
            boolean hasTranscript,
            boolean hasMinutes,
            String minutesApprovedAt,
            String createdAt,
            String updatedAt
    ) {}

    public record DashboardStatsDto(
            long totalMeetings,
            long transcribedMeetings,
            long meetingsWithMinutes,
            long approvedMinutes
    ) {}

    public record PaginationDto(int page, int limit, long total, int totalPages) {}

    public record PagedMeetingsResponse(
            List<MeetingListItemDto> meetings,
            PaginationDto pagination,
            DashboardStatsDto stats
    ) {}

    public record MeetingDetailResponse(
            String id,
            String title,
            String meetingDate,
            String description,
            String status,
            String originalLanguage,
            Double durationSeconds,
            String createdAt,
            String updatedAt,
            List<ParticipantDto> participants,
            List<AudioRecordingDto> audioRecordings,
            TranscriptSummaryDto transcript,
            List<TranslationSummaryDto> translations,
            MinutesSummaryDto minutes,
            JobDto latestTranscriptionJob
    ) {}

    public record CreateMeetingRequest(
            @NotBlank(message = "Meeting title is required.")
            @Size(max = 160, message = "Title must be 160 characters or fewer.")
            String title,

            @NotBlank(message = "Meeting date is required.")
            @Pattern(regexp = "^\\d{4}-\\d{2}-\\d{2}$", message = "Meeting date must use YYYY-MM-DD format.")
            String meetingDate,

            @Size(max = 2000, message = "Description must be 2000 characters or fewer.")
            String description,

            @Size(max = 100, message = "Too many participants.")
            List<@Size(max = 100) String> participants,

            @Size(max = 120)
            String idempotencyKey
    ) {}

    public record UpdateMeetingRequest(
            @Size(max = 160)
            String title,

            @Pattern(regexp = "^\\d{4}-\\d{2}-\\d{2}$", message = "Meeting date must use YYYY-MM-DD format.")
            String meetingDate,

            @Size(max = 2000)
            String description,

            @Size(max = 100)
            List<@Size(max = 100) String> participants
    ) {}

    public record DeleteMeetingResponse(
            boolean deleted,
            int audioFilesRemoved,
            int audioFilesFailed,
            String privacyNote
    ) {}
}
