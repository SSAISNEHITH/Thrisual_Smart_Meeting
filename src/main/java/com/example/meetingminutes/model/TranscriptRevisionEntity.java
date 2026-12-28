package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.RevisionAction;
import jakarta.persistence.*;

@Entity
@Table(name = "transcript_revisions")
public class TranscriptRevisionEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transcript_id", nullable = false)
    private TranscriptEntity transcript;

    @Column(name = "segment_id", length = 36)
    private String segmentId;

    @Enumerated(EnumType.STRING)
    @Column(length = 40, nullable = false)
    private RevisionAction action;

    @Column(name = "previous_text", columnDefinition = "LONGTEXT")
    private String previousText;

    @Column(name = "new_text", columnDefinition = "LONGTEXT")
    private String newText;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_user_id")
    private UserEntity createdBy;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    public TranscriptRevisionEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TranscriptEntity getTranscript() { return transcript; }
    public void setTranscript(TranscriptEntity transcript) { this.transcript = transcript; }
    public String getSegmentId() { return segmentId; }
    public void setSegmentId(String segmentId) { this.segmentId = segmentId; }
    public RevisionAction getAction() { return action; }
    public void setAction(RevisionAction action) { this.action = action; }
    public String getPreviousText() { return previousText; }
    public void setPreviousText(String previousText) { this.previousText = previousText; }
    public String getNewText() { return newText; }
    public void setNewText(String newText) { this.newText = newText; }
    public String getMetadataJson() { return metadataJson; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }
    public UserEntity getCreatedBy() { return createdBy; }
    public void setCreatedBy(UserEntity createdBy) { this.createdBy = createdBy; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
