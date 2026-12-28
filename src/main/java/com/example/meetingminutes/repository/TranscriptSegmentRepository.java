package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.TranscriptSegmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TranscriptSegmentRepository extends JpaRepository<TranscriptSegmentEntity, String> {
    List<TranscriptSegmentEntity> findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(String transcriptId);
    List<TranscriptSegmentEntity> findByTranscriptIdOrderByStartMsAscSegmentIndexAscCreatedAtAsc(String transcriptId);
    Optional<TranscriptSegmentEntity> findByIdAndTranscriptId(String id, String transcriptId);
    Optional<TranscriptSegmentEntity> findByIdAndTranscriptIdAndDeletedFalse(String id, String transcriptId);

    @Query("SELECT COALESCE(MAX(s.segmentIndex), -1) FROM TranscriptSegmentEntity s WHERE s.transcript.id = :txId")
    int findMaxSegmentIndex(@Param("txId") String transcriptId);

    @Query("SELECT COUNT(s) FROM TranscriptSegmentEntity s WHERE s.transcript.id = :txId AND (s.manuallyEdited = true OR s.manualAddition = true OR s.deleted = true)")
    long countManualChanges(@Param("txId") String transcriptId);

    void deleteByTranscriptId(String transcriptId);
}
