package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.ActionItemStatus;
import jakarta.persistence.*;

@Entity
@Table(name = "action_items")
public class ActionItemEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "minutes_id", nullable = false)
    private MeetingMinutesEntity minutes;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String description;

    @Column(name = "responsible_person", length = 120)
    private String responsiblePerson;

    @Column(length = 120)
    private String deadline;

    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    private ActionItemStatus status = ActionItemStatus.pending;

    @Column(name = "evidence_quote", columnDefinition = "TEXT")
    private String evidenceQuote;

    @Column(name = "source_timestamp_ms")
    private Long sourceTimestampMs;

    @Column(name = "ai_generated", nullable = false)
    private boolean aiGenerated = false;

    @Column(name = "manually_edited", nullable = false)
    private boolean manuallyEdited = false;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public ActionItemEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public MeetingMinutesEntity getMinutes() { return minutes; }
    public void setMinutes(MeetingMinutesEntity minutes) { this.minutes = minutes; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getResponsiblePerson() { return responsiblePerson; }
    public void setResponsiblePerson(String responsiblePerson) { this.responsiblePerson = responsiblePerson; }
    public String getDeadline() { return deadline; }
    public void setDeadline(String deadline) { this.deadline = deadline; }
    public ActionItemStatus getStatus() { return status; }
    public void setStatus(ActionItemStatus status) { this.status = status; }
    public String getEvidenceQuote() { return evidenceQuote; }
    public void setEvidenceQuote(String evidenceQuote) { this.evidenceQuote = evidenceQuote; }
    public Long getSourceTimestampMs() { return sourceTimestampMs; }
    public void setSourceTimestampMs(Long sourceTimestampMs) { this.sourceTimestampMs = sourceTimestampMs; }
    public boolean isAiGenerated() { return aiGenerated; }
    public void setAiGenerated(boolean aiGenerated) { this.aiGenerated = aiGenerated; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
