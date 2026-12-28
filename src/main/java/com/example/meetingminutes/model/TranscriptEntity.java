package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.DiarizationStatus;
import jakarta.persistence.*;

@Entity
@Table(name = "transcripts")
public class TranscriptEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meeting_id", nullable = false, unique = true)
    private MeetingEntity meeting;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "audio_recording_id")
    private AudioRecordingEntity audioRecording;

    @Column(length = 40, nullable = false)
    private String provider;

    @Column(length = 100, nullable = false)
    private String model;

    @Column(name = "detected_language", length = 24)
    private String detectedLanguage;

    @Column(name = "language_confidence")
    private Double languageConfidence;

    @Enumerated(EnumType.STRING)
    @Column(name = "diarization_status", length = 20, nullable = false)
    private DiarizationStatus diarizationStatus;

    @Column(name = "diarization_note", columnDefinition = "TEXT")
    private String diarizationNote;

    @Column(name = "duration_seconds")
    private Double durationSeconds;

    @Column(name = "revision_number", nullable = false)
    private int revisionNumber = 1;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public TranscriptEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public MeetingEntity getMeeting() { return meeting; }
    public void setMeeting(MeetingEntity meeting) { this.meeting = meeting; }
    public AudioRecordingEntity getAudioRecording() { return audioRecording; }
    public void setAudioRecording(AudioRecordingEntity audioRecording) { this.audioRecording = audioRecording; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getDetectedLanguage() { return detectedLanguage; }
    public void setDetectedLanguage(String detectedLanguage) { this.detectedLanguage = detectedLanguage; }
    public Double getLanguageConfidence() { return languageConfidence; }
    public void setLanguageConfidence(Double languageConfidence) { this.languageConfidence = languageConfidence; }
    public DiarizationStatus getDiarizationStatus() { return diarizationStatus; }
    public void setDiarizationStatus(DiarizationStatus diarizationStatus) { this.diarizationStatus = diarizationStatus; }
    public String getDiarizationNote() { return diarizationNote; }
    public void setDiarizationNote(String diarizationNote) { this.diarizationNote = diarizationNote; }
    public Double getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Double durationSeconds) { this.durationSeconds = durationSeconds; }
    public int getRevisionNumber() { return revisionNumber; }
    public void setRevisionNumber(int revisionNumber) { this.revisionNumber = revisionNumber; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
