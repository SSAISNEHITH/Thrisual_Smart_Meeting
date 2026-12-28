package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.ParticipantEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ParticipantRepository extends JpaRepository<ParticipantEntity, String> {
    List<ParticipantEntity> findByMeetingIdOrderByCreatedAtAscIdAsc(String meetingId);
    void deleteByMeetingId(String meetingId);
    long countByMeetingId(String meetingId);
}
