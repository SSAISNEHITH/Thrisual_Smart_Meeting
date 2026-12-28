package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.TranscriptRevisionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TranscriptRevisionRepository extends JpaRepository<TranscriptRevisionEntity, String> {
    List<TranscriptRevisionEntity> findByTranscriptIdOrderByCreatedAtDesc(String transcriptId, Pageable pageable);
    long countByTranscriptId(String transcriptId);
}
