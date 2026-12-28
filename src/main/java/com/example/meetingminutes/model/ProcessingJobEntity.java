package com.example.meetingminutes.model;

import com.example.meetingminutes.model.Enums.JobStatus;
import com.example.meetingminutes.model.Enums.JobType;
import jakarta.persistence.*;

@Entity
@Table(name = "processing_jobs")
public class ProcessingJobEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meeting_id", nullable = false)
    private MeetingEntity meeting;

    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", length = 24, nullable = false)
    private JobType jobType;

    @Column(name = "target_language", length = 24)
    private String targetLanguage;

    @Column(length = 40, nullable = false)
    private String provider;

    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    private JobStatus status;

    @Column(name = "progress_stage", length = 80, nullable = false)
    private String progressStage;

    @Column(name = "error_code", length = 80)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "external_job_id", length = 160)
    private String externalJobId;

    @Column(nullable = false)
    private int attempts = 1;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    @Column(name = "started_at", length = 40)
    private String startedAt;

    @Column(name = "completed_at", length = 40)
    private String completedAt;

    @Column(name = "updated_at", length = 40, nullable = false)
    private String updatedAt;

    public ProcessingJobEntity() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public MeetingEntity getMeeting() { return meeting; }
    public void setMeeting(MeetingEntity meeting) { this.meeting = meeting; }
    public JobType getJobType() { return jobType; }
    public void setJobType(JobType jobType) { this.jobType = jobType; }
    public String getTargetLanguage() { return targetLanguage; }
    public void setTargetLanguage(String targetLanguage) { this.targetLanguage = targetLanguage; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public JobStatus getStatus() { return status; }
    public void setStatus(JobStatus status) { this.status = status; }
    public String getProgressStage() { return progressStage; }
    public void setProgressStage(String progressStage) { this.progressStage = progressStage; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getExternalJobId() { return externalJobId; }
    public void setExternalJobId(String externalJobId) { this.externalJobId = externalJobId; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getStartedAt() { return startedAt; }
    public void setStartedAt(String startedAt) { this.startedAt = startedAt; }
    public String getCompletedAt() { return completedAt; }
    public void setCompletedAt(String completedAt) { this.completedAt = completedAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
