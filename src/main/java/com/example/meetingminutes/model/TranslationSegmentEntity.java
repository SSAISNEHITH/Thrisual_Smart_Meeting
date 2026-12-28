package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.TranslationSegmentStatus;
import jakarta.persistence.*;

@Entity
@Table(name = "translation_segments", uniqueConstraints = {
        @UniqueConstraint(name = "uk_trans_seg_unique", columnNames = {"translation_id", "transcript_segment_id"})
})
public class TranslationSegmentEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "translation_id", nullable = false)
    private TranslationEntity translation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transcript_segment_id", nullable = false)
    private TranscriptSegmentEntity transcriptSegment;

    @Column(name = "translated_text", columnDefinition = "LONGTEXT", nullable = false)
    private String translatedText;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private TranslationSegmentStatus status;

    @Column(name = "error_note", columnDefinition = "TEXT")
    private String errorNote;

    @Column(name = "manually_edited", nullable = false)
    private boolean manuallyEdited = false;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public TranslationSegmentEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TranslationEntity getTranslation() { return translation; }
    public void setTranslation(TranslationEntity translation) { this.translation = translation; }
    public TranscriptSegmentEntity getTranscriptSegment() { return transcriptSegment; }
    public void setTranscriptSegment(TranscriptSegmentEntity transcriptSegment) { this.transcriptSegment = transcriptSegment; }
    public String getTranslatedText() { return translatedText; }
    public void setTranslatedText(String translatedText) { this.translatedText = translatedText; }
    public TranslationSegmentStatus getStatus() { return status; }
    public void setStatus(TranslationSegmentStatus status) { this.status = status; }
    public String getErrorNote() { return errorNote; }
    public void setErrorNote(String errorNote) { this.errorNote = errorNote; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
