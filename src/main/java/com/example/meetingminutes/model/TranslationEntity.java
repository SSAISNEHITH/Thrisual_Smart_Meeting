package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.TranslationStatus;
import jakarta.persistence.*;

@Entity
@Table(name = "translations", uniqueConstraints = {
        @UniqueConstraint(name = "uk_translations_tx_lang", columnNames = {"transcript_id", "target_language"})
})
public class TranslationEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transcript_id", nullable = false)
    private TranscriptEntity transcript;

    @Column(name = "target_language", length = 24, nullable = false)
    private String targetLanguage;

    @Column(name = "source_language", length = 24)
    private String sourceLanguage;

    @Column(length = 40, nullable = false)
    private String provider;

    @Column(length = 100, nullable = false)
    private String model;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private TranslationStatus status;

    @Column(name = "warning_note", columnDefinition = "TEXT")
    private String warningNote;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public TranslationEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TranscriptEntity getTranscript() { return transcript; }
    public void setTranscript(TranscriptEntity transcript) { this.transcript = transcript; }
    public String getTargetLanguage() { return targetLanguage; }
    public void setTargetLanguage(String targetLanguage) { this.targetLanguage = targetLanguage; }
    public String getSourceLanguage() { return sourceLanguage; }
    public void setSourceLanguage(String sourceLanguage) { this.sourceLanguage = sourceLanguage; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public TranslationStatus getStatus() { return status; }
    public void setStatus(TranslationStatus status) { this.status = status; }
    public String getWarningNote() { return warningNote; }
    public void setWarningNote(String warningNote) { this.warningNote = warningNote; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
