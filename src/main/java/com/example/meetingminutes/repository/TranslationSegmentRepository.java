package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.Enums.TranslationSegmentStatus;
import com.example.meetingminutes.model.TranslationSegmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TranslationSegmentRepository extends JpaRepository<TranslationSegmentEntity, String> {
    List<TranslationSegmentEntity> findByTranslationId(String translationId);
    Optional<TranslationSegmentEntity> findByTranslationIdAndTranscriptSegmentId(String translationId, String segmentId);
    long countByTranslationIdAndStatus(String translationId, TranslationSegmentStatus status);
    void deleteByTranslationId(String translationId);
}
