package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.ActionItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ActionItemRepository extends JpaRepository<ActionItemEntity, String> {
    List<ActionItemEntity> findByMinutesIdOrderBySortOrderAscCreatedAtAsc(String minutesId);
    Optional<ActionItemEntity> findByIdAndMinutesId(String id, String minutesId);
    void deleteByMinutesId(String minutesId);

    @Query("SELECT COALESCE(MAX(a.sortOrder), -1) FROM ActionItemEntity a WHERE a.minutes.id = :minutesId")
    int findMaxSortOrder(@Param("minutesId") String minutesId);
}
