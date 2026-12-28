package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.TranscriptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TranscriptRepository extends JpaRepository<TranscriptEntity, String> {
    Optional<TranscriptEntity> findByMeetingId(String meetingId);
    boolean existsByMeetingId(String meetingId);
}
