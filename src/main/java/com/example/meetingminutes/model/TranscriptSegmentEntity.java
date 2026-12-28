package com.example.meetingminutes.model;

import jakarta.persistence.*;

@Entity
@Table(name = "transcript_segments")
public class TranscriptSegmentEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transcript_id", nullable = false)
    private TranscriptEntity transcript;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "speaker_id")
    private SpeakerEntity speaker;

    @Column(name = "segment_index", nullable = false)
    private int segmentIndex;

    @Column(name = "start_ms", nullable = false)
    private long startMs;

    @Column(name = "end_ms", nullable = false)
    private long endMs;

    @Column(name = "original_text", columnDefinition = "LONGTEXT", nullable = false)
    private String originalText;

    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String text;

    private Double confidence;

    @Column(name = "manually_edited", nullable = false)
    private boolean manuallyEdited = false;

    @Column(name = "manual_addition", nullable = false)
    private boolean manualAddition = false;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public TranscriptSegmentEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TranscriptEntity getTranscript() { return transcript; }
    public void setTranscript(TranscriptEntity transcript) { this.transcript = transcript; }
    public SpeakerEntity getSpeaker() { return speaker; }
    public void setSpeaker(SpeakerEntity speaker) { this.speaker = speaker; }
    public int getSegmentIndex() { return segmentIndex; }
    public void setSegmentIndex(int segmentIndex) { this.segmentIndex = segmentIndex; }
    public long getStartMs() { return startMs; }
    public void setStartMs(long startMs) { this.startMs = startMs; }
    public long getEndMs() { return endMs; }
    public void setEndMs(long endMs) { this.endMs = endMs; }
    public String getOriginalText() { return originalText; }
    public void setOriginalText(String originalText) { this.originalText = originalText; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public Double getConfidence() { return confidence; }
    public void setConfidence(Double confidence) { this.confidence = confidence; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public boolean isManualAddition() { return manualAddition; }
    public void setManualAddition(boolean manualAddition) { this.manualAddition = manualAddition; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
