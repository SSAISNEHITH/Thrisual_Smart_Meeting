package com.example.meetingminutes.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class MinutesDtos {

    private MinutesDtos() {}

    public record DiscussionPointDto(
            @NotBlank @Size(max = 200) String topic,
            @Size(max = 2000) String detail,
            @Size(max = 1000) String evidenceQuote,
            @Min(0) Long sourceTimestampMs
    ) {}

    public record DecisionItemDto(
            @NotBlank @Size(max = 1000) String decision,
            @Size(max = 1000) String evidenceQuote,
            @Min(0) Long sourceTimestampMs,
            @Pattern(regexp = "^(explicit|needs_review)$") String certainty
    ) {}

    public record AdditionalNoteDto(
            @NotBlank @Size(max = 2000) String note,
            @Pattern(regexp = "^(open_question|concern|follow_up|note)$") String category,
            @Size(max = 1000) String evidenceQuote
    ) {}

    public record ActionItemDto(
            String id,
            String description,
            String responsiblePerson,
            String deadline,
            String status,
            String evidenceQuote,
            Long sourceTimestampMs,
            boolean isAiGenerated,
            boolean isManuallyEdited,
            String updatedAt
    ) {}

    public record MinutesMeetingHeaderDto(
            String id,
            String title,
            String meetingDate,
            List<String> participants,
            String originalLanguage,
            Double durationSeconds
    ) {}

    public record MinutesDto(
            String id,
            String provider,
            String model,
            String originalLanguage,
            Double durationSeconds,
            String summary,
            List<DiscussionPointDto> discussionPoints,
            List<DecisionItemDto> decisions,
            List<AdditionalNoteDto> additionalNotes,
            List<ActionItemDto> actionItems,
            boolean isAiGenerated,
            boolean isManuallyEdited,
            String approvedAt,
            String createdAt,
            String updatedAt
    ) {}

    public record MinutesResponse(
            MinutesMeetingHeaderDto meeting,
            MinutesDto minutes,
            boolean transcriptUpdatedSinceApproval
    ) {}

    public record GenerateMinutesRequest(boolean forceOverwrite) {}

    public record SaveMinutesRequest(
            @Size(max = 10000) String summary,
            @Valid @Size(max = 100) List<DiscussionPointDto> discussionPoints,
            @Valid @Size(max = 100) List<DecisionItemDto> decisions,
            @Valid @Size(max = 100) List<AdditionalNoteDto> additionalNotes
    ) {}

    public record ActionItemRequest(
            @NotBlank(message = "Task description is required.") @Size(max = 1000) String description,
            @Size(max = 120) String responsiblePerson,
            @Size(max = 120) String deadline,
            @Pattern(regexp = "^(pending|in_progress|completed)$") String status,
            @Size(max = 1000) String evidenceQuote,
            @Min(0) Long sourceTimestampMs
    ) {}

    public record UpdateActionItemRequest(
            @Size(max = 1000) String description,
            @Size(max = 120) String responsiblePerson,
            @Size(max = 120) String deadline,
            @Pattern(regexp = "^(pending|in_progress|completed)$") String status,
            @Size(max = 1000) String evidenceQuote,
            @Min(0) Long sourceTimestampMs
    ) {}
}
