package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.MeetingStatus;
import jakarta.persistence.*;

@Entity
@Table(name = "meetings")
public class MeetingEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_user_id", nullable = false)
    private UserEntity owner;

    @Column(length = 160, nullable = false)
    private String title;

    @Column(name = "meeting_date", length = 10, nullable = false)
    private String meetingDate;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String description = "";

    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    private MeetingStatus status = MeetingStatus.draft;

    @Column(name = "original_language", length = 24)
    private String originalLanguage;

    @Column(name = "duration_seconds")
    private Double durationSeconds;

    @Column(name = "idempotency_key", length = 120, unique = true)
    private String idempotencyKey;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public MeetingEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public UserEntity getOwner() { return owner; }
    public void setOwner(UserEntity owner) { this.owner = owner; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getMeetingDate() { return meetingDate; }
    public void setMeetingDate(String meetingDate) { this.meetingDate = meetingDate; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public MeetingStatus getStatus() { return status; }
    public void setStatus(MeetingStatus status) { this.status = status; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
    public Double getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Double durationSeconds) { this.durationSeconds = durationSeconds; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
