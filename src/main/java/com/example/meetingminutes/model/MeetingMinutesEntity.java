package com.example.meetingminutes.model;

import jakarta.persistence.*;

@Entity
@Table(name = "meeting_minutes")
public class MeetingMinutesEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meeting_id", nullable = false, unique = true)
    private MeetingEntity meeting;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transcript_id")
    private TranscriptEntity transcript;

    @Column(length = 40, nullable = false)
    private String provider;

    @Column(length = 100, nullable = false)
    private String model;

    @Column(name = "original_language", length = 24)
    private String originalLanguage;

    @Column(name = "duration_seconds")
    private Double durationSeconds;

    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String summary = "";

    @Column(name = "discussion_points_json", columnDefinition = "LONGTEXT", nullable = false)
    private String discussionPointsJson = "[]";

    @Column(name = "decisions_json", columnDefinition = "LONGTEXT", nullable = false)
    private String decisionsJson = "[]";

    @Column(name = "additional_notes_json", columnDefinition = "LONGTEXT", nullable = false)
    private String additionalNotesJson = "[]";

    @Column(name = "ai_generated", nullable = false)
    private boolean aiGenerated = false;

    @Column(name = "manually_edited", nullable = false)
    private boolean manuallyEdited = false;

    @Column(name = "approved_at", length = 40)
    private String approvedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by_user_id")
    private UserEntity approvedBy;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public MeetingMinutesEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public MeetingEntity getMeeting() { return meeting; }
    public void setMeeting(MeetingEntity meeting) { this.meeting = meeting; }
    public TranscriptEntity getTranscript() { return transcript; }
    public void setTranscript(TranscriptEntity transcript) { this.transcript = transcript; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
    public Double getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Double durationSeconds) { this.durationSeconds = durationSeconds; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getDiscussionPointsJson() { return discussionPointsJson; }
    public void setDiscussionPointsJson(String discussionPointsJson) { this.discussionPointsJson = discussionPointsJson; }
    public String getDecisionsJson() { return decisionsJson; }
    public void setDecisionsJson(String decisionsJson) { this.decisionsJson = decisionsJson; }
    public String getAdditionalNotesJson() { return additionalNotesJson; }
    public void setAdditionalNotesJson(String additionalNotesJson) { this.additionalNotesJson = additionalNotesJson; }
    public boolean isAiGenerated() { return aiGenerated; }
    public void setAiGenerated(boolean aiGenerated) { this.aiGenerated = aiGenerated; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public String getApprovedAt() { return approvedAt; }
    public void setApprovedAt(String approvedAt) { this.approvedAt = approvedAt; }
    public UserEntity getApprovedBy() { return approvedBy; }
    public void setApprovedBy(UserEntity approvedBy) { this.approvedBy = approvedBy; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
