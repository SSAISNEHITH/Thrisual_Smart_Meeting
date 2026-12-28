package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.MeetingMinutesEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MeetingMinutesRepository extends JpaRepository<MeetingMinutesEntity, String> {
    Optional<MeetingMinutesEntity> findByMeetingId(String meetingId);
    boolean existsByMeetingId(String meetingId);
}
