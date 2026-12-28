package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.MeetingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MeetingRepository extends JpaRepository<MeetingEntity, String> {
    Optional<MeetingEntity> findByIdAndOwnerId(String id, String ownerId);
    Optional<MeetingEntity> findByIdempotencyKeyAndOwnerId(String idempotencyKey, String ownerId);
    List<MeetingEntity> findByStatus(MeetingStatus status);
}
