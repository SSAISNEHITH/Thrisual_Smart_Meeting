package com.example.meetingminutes.dao;

import com.example.meetingminutes.dto.MeetingDtos.DashboardStatsDto;
import com.example.meetingminutes.dto.MeetingDtos.MeetingListItemDto;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.MeetingEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * Parameterized JPA EntityManager DAO for dashboard aggregate statistics and paginated search.
 * Avoids N+1 queries and prevents SQL injection strictly via named parameters.
 */
@Repository
public class MeetingSummaryDao {

    @PersistenceContext
    private EntityManager em;

    public record PagedMeetingsResult(List<MeetingListItemDto> items, long totalCount) {}

    public PagedMeetingsResult findMeetingsPaged(String ownerId, String search, int page, int limit) {
        return findMeetingsPaged(ownerId, search, null, page, limit);
    }

    public PagedMeetingsResult findMeetingsPaged(String ownerId, String search, String statusFilter, int page, int limit) {
        String escaped = (search != null && !search.isBlank())
                ? "%" + search.trim().toLowerCase()
                        .replace("!", "!!")
                        .replace("%", "!%")
                        .replace("_", "!_") + "%"
                : null;

        String cleanStatus = (statusFilter != null && !statusFilter.isBlank())
                ? statusFilter.trim().toLowerCase() : null;
        MeetingStatus enumStatus = null;
        boolean filterApproved = "approved".equals(cleanStatus);
        if (cleanStatus != null && !filterApproved) {
            try {
                enumStatus = MeetingStatus.valueOf(cleanStatus);
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "Invalid meeting status filter.");
            }
        }

        StringBuilder where = new StringBuilder("WHERE m.owner.id = :ownerId");
        if (escaped != null) {
            where.append(" AND (LOWER(m.title) LIKE :q ESCAPE '!' OR LOWER(m.description) LIKE :q ESCAPE '!')");
        }
        if (filterApproved) {
            where.append(" AND EXISTS (SELECT 1 FROM MeetingMinutesEntity mmf WHERE mmf.meeting.id = m.id AND mmf.approvedAt IS NOT NULL)");
        } else if (enumStatus != null) {
            where.append(" AND m.status = :statusFilter");
        }

        TypedQuery<Long> countQuery = em.createQuery("SELECT COUNT(m) FROM MeetingEntity m " + where, Long.class);
        countQuery.setParameter("ownerId", ownerId);
        if (escaped != null) countQuery.setParameter("q", escaped);
        if (enumStatus != null) countQuery.setParameter("statusFilter", enumStatus);
        long total = countQuery.getSingleResult();

        TypedQuery<Object[]> dataQuery = em.createQuery(
                "SELECT m, " +
                "(SELECT COUNT(p) FROM ParticipantEntity p WHERE p.meeting.id = m.id), " +
                "(SELECT COUNT(a) FROM AudioRecordingEntity a WHERE a.meeting.id = m.id), " +
                "(SELECT COUNT(t) FROM TranscriptEntity t WHERE t.meeting.id = m.id), " +
                "(SELECT mm.approvedAt FROM MeetingMinutesEntity mm WHERE mm.meeting.id = m.id), " +
                "(SELECT COUNT(mm2) FROM MeetingMinutesEntity mm2 WHERE mm2.meeting.id = m.id) " +
                "FROM MeetingEntity m " + where + " ORDER BY m.meetingDate DESC, m.createdAt DESC",
                Object[].class
        );
        dataQuery.setParameter("ownerId", ownerId);
        if (escaped != null) dataQuery.setParameter("q", escaped);
        if (enumStatus != null) dataQuery.setParameter("statusFilter", enumStatus);
        dataQuery.setFirstResult((page - 1) * limit);
        dataQuery.setMaxResults(limit);

        List<Object[]> rows = dataQuery.getResultList();
        List<MeetingListItemDto> items = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            MeetingEntity m = (MeetingEntity) r[0];
            long participantCount = ((Number) r[1]).longValue();
            long audioCount = ((Number) r[2]).longValue();
            long txCount = ((Number) r[3]).longValue();
            String approvedAt = (String) r[4];
            long minCount = ((Number) r[5]).longValue();

            items.add(new MeetingListItemDto(
                    m.getId(),
                    m.getTitle(),
                    m.getMeetingDate(),
                    m.getDescription(),
                    m.getStatus().name(),
                    m.getOriginalLanguage(),
                    m.getDurationSeconds(),
                    participantCount,
                    audioCount,
                    txCount > 0,
                    minCount > 0,
                    approvedAt,
                    m.getCreatedAt(),
                    m.getUpdatedAt()
            ));
        }

        return new PagedMeetingsResult(items, total);
    }

    public DashboardStatsDto getOwnerStats(String ownerId) {
        Object[] row = (Object[]) em.createQuery(
                "SELECT " +
                "COUNT(m), " +
                "SUM(CASE WHEN EXISTS (SELECT 1 FROM TranscriptEntity t WHERE t.meeting.id = m.id) THEN 1 ELSE 0 END), " +
                "SUM(CASE WHEN EXISTS (SELECT 1 FROM MeetingMinutesEntity mm WHERE mm.meeting.id = m.id) THEN 1 ELSE 0 END), " +
                "SUM(CASE WHEN EXISTS (SELECT 1 FROM MeetingMinutesEntity mm2 WHERE mm2.meeting.id = m.id AND mm2.approvedAt IS NOT NULL) THEN 1 ELSE 0 END) " +
                "FROM MeetingEntity m WHERE m.owner.id = :ownerId"
        ).setParameter("ownerId", ownerId).getSingleResult();

        long total = row[0] == null ? 0L : ((Number) row[0]).longValue();
        long transcribed = row[1] == null ? 0L : ((Number) row[1]).longValue();
        long withMinutes = row[2] == null ? 0L : ((Number) row[2]).longValue();
        long approved = row[3] == null ? 0L : ((Number) row[3]).longValue();

        return new DashboardStatsDto(total, transcribed, withMinutes, approved);
    }
}
