package com.example.meetingminutes.model;

import jakarta.persistence.*;

@Entity
@Table(name = "speakers", uniqueConstraints = {
        @UniqueConstraint(name = "uk_speakers_transcript_raw", columnNames = {"transcript_id", "raw_label"})
})
public class SpeakerEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transcript_id", nullable = false)
    private TranscriptEntity transcript;

    @Column(name = "raw_label", length = 100, nullable = false)
    private String rawLabel;

    @Column(name = "display_name", length = 80, nullable = false)
    private String displayName;

    @Column(name = "manually_renamed", nullable = false)
    private boolean manuallyRenamed = false;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public SpeakerEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TranscriptEntity getTranscript() { return transcript; }
    public void setTranscript(TranscriptEntity transcript) { this.transcript = transcript; }
    public String getRawLabel() { return rawLabel; }
    public void setRawLabel(String rawLabel) { this.rawLabel = rawLabel; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public boolean isManuallyRenamed() { return manuallyRenamed; }
    public void setManuallyRenamed(boolean manuallyRenamed) { this.manuallyRenamed = manuallyRenamed; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
