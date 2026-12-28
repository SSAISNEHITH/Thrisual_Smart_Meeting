package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.SpeakerEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SpeakerRepository extends JpaRepository<SpeakerEntity, String> {
    List<SpeakerEntity> findByTranscriptIdOrderByCreatedAtAscIdAsc(String transcriptId);
    Optional<SpeakerEntity> findByIdAndTranscriptId(String id, String transcriptId);
    boolean existsByTranscriptIdAndManuallyRenamedTrue(String transcriptId);
    void deleteByTranscriptId(String transcriptId);
}
