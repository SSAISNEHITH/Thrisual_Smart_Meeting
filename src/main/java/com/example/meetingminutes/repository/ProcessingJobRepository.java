package com.example.meetingminutes.repository;

import com.example.meetingminutes.model.Enums.JobStatus;
import com.example.meetingminutes.model.Enums.JobType;
import com.example.meetingminutes.model.ProcessingJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProcessingJobRepository extends JpaRepository<ProcessingJobEntity, String> {
    Optional<ProcessingJobEntity> findFirstByMeetingIdAndJobTypeOrderByCreatedAtDesc(String meetingId, JobType jobType);
    Optional<ProcessingJobEntity> findFirstByMeetingIdAndJobTypeAndStatusInOrderByCreatedAtDesc(
            String meetingId, JobType jobType, Collection<JobStatus> statuses);
    boolean existsByMeetingIdAndStatusIn(String meetingId, Collection<JobStatus> statuses);
    List<ProcessingJobEntity> findByStatusIn(Collection<JobStatus> statuses);
    void deleteByMeetingId(String meetingId);
}
