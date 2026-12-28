package com.example.meetingminutes.model;

import jakarta.persistence.*;

@Entity
@Table(name = "participants")
public class ParticipantEntity {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meeting_id", nullable = false)
    private MeetingEntity meeting;

    @Column(length = 100, nullable = false)
    private String name;

    @Column(name = "created_at", length = 40, nullable = false)
    private String createdAt;

    public ParticipantEntity() {}

    public ParticipantEntity(String id, MeetingEntity meeting, String name, String createdAt) {
        this.id = id;
        this.meeting = meeting;
        this.name = name;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public MeetingEntity getMeeting() { return meeting; }
    public void setMeeting(MeetingEntity meeting) { this.meeting = meeting; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
