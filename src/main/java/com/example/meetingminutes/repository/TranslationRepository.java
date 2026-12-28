package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.TranslationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TranslationRepository extends JpaRepository<TranslationEntity, String> {
    List<TranslationEntity> findByTranscriptIdOrderByUpdatedAtDesc(String transcriptId);
    Optional<TranslationEntity> findByTranscriptIdAndTargetLanguage(String transcriptId, String targetLanguage);
    void deleteByTranscriptIdAndTargetLanguage(String transcriptId, String targetLanguage);
}
