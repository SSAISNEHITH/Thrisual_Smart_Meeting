package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.AudioRecordingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AudioRecordingRepository extends JpaRepository<AudioRecordingEntity, String> {
    List<AudioRecordingEntity> findByMeetingIdOrderByCreatedAtDesc(String meetingId);
    Optional<AudioRecordingEntity> findByIdAndMeetingId(String id, String meetingId);
    Optional<AudioRecordingEntity> findFirstByMeetingIdOrderByCreatedAtDesc(String meetingId);
    long countByMeetingId(String meetingId);
}
