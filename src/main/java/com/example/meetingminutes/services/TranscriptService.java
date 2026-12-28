package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.TranscriptDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.Enums.DiarizationStatus;
import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.Enums.RevisionAction;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.SpeakerEntity;
import com.example.meetingminutes.model.TranscriptEntity;
import com.example.meetingminutes.model.TranscriptRevisionEntity;
import com.example.meetingminutes.model.TranscriptSegmentEntity;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.util.SecuritySanitizer;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TranscriptService {

    private final MeetingRepository meetingRepo;
    private final TranscriptRepository transcriptRepo;
    private final SpeakerRepository speakerRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final TranscriptRevisionRepository revisionRepo;
    private final UserRepository userRepo;

    public TranscriptService(
            MeetingRepository meetingRepo,
            TranscriptRepository transcriptRepo,
            SpeakerRepository speakerRepo,
            TranscriptSegmentRepository segmentRepo,
            TranscriptRevisionRepository revisionRepo,
            UserRepository userRepo
    ) {
        this.meetingRepo = meetingRepo;
        this.transcriptRepo = transcriptRepo;
        this.speakerRepo = speakerRepo;
        this.segmentRepo = segmentRepo;
        this.revisionRepo = revisionRepo;
        this.userRepo = userRepo;
    }

    @Transactional(readOnly = true)
    public TranscriptResponse getTranscript(String meetingId, String ownerId, boolean includeDeleted) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (tx == null) {
            return new TranscriptResponse(null, List.of(), List.of(), 0);
        }

        List<SpeakerDto> speakers = speakerRepo.findByTranscriptIdOrderByCreatedAtAscIdAsc(tx.getId()).stream()
                .map(sp -> new SpeakerDto(sp.getId(), sp.getRawLabel(), sp.getDisplayName(), sp.isManuallyRenamed(), sp.getUpdatedAt()))
                .toList();

        List<TranscriptSegmentEntity> segRows = includeDeleted
                ? segmentRepo.findByTranscriptIdOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId())
                : segmentRepo.findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());

        List<SegmentDto> segments = segRows.stream().map(TranscriptService::toSegmentDto).toList();
        long revCount = revisionRepo.countByTranscriptId(tx.getId());

        TranscriptMetaDto meta = new TranscriptMetaDto(
                tx.getId(),
                tx.getAudioRecording() != null ? tx.getAudioRecording().getId() : null,
                tx.getProvider(), tx.getModel(), tx.getDetectedLanguage(), tx.getLanguageConfidence(),
                tx.getDiarizationStatus().name(), tx.getDiarizationNote(), tx.getDurationSeconds(),
                tx.getRevisionNumber(), tx.getCreatedAt(), tx.getUpdatedAt()
        );
        return new TranscriptResponse(meta, speakers, segments, revCount);
    }

    @Transactional
    public String updateLanguage(String meetingId, String ownerId, String rawLang) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        if (!SecuritySanitizer.isValidLanguageCode(rawLang)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LANGUAGE", "Invalid BCP-47 language code.");
        }
        String lang = rawLang.trim();
        String now = Instant.now().toString();
        TranscriptEntity tx = ensureManualTranscript(m, now);
        String prev = tx.getDetectedLanguage();
        tx.setDetectedLanguage(lang);
        tx.setUpdatedAt(now);
        transcriptRepo.save(tx);

        m.setOriginalLanguage(lang);
        m.setUpdatedAt(now);
        meetingRepo.save(m);

        recordRevision(tx, null, RevisionAction.language_updated, prev, lang, null, ownerId, now);
        return lang;
    }

    @Transactional
    public SpeakerDto addSpeaker(String meetingId, String ownerId, String rawName) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        String name = SecuritySanitizer.sanitizeSingleLine(rawName);
        if (name.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Speaker name cannot be empty.");

        String now = Instant.now().toString();
        TranscriptEntity tx = ensureManualTranscript(m, now);
        SpeakerEntity sp = new SpeakerEntity();
        sp.setId(UUID.randomUUID().toString());
        sp.setTranscript(tx);
        sp.setRawLabel("manual_" + sp.getId().substring(0, 8));
        sp.setDisplayName(name);
        sp.setManuallyRenamed(true);
        sp.setCreatedAt(now);
        sp.setUpdatedAt(now);
        speakerRepo.save(sp);
        return new SpeakerDto(sp.getId(), sp.getRawLabel(), sp.getDisplayName(), true, now);
    }

    @Transactional
    public SpeakerDto renameSpeaker(String meetingId, String ownerId, String speakerId, String rawName) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        SpeakerEntity sp = speakerRepo.findByIdAndTranscriptId(speakerId, tx.getId())
                .orElseThrow(() -> new ResourceNotFoundException("SPEAKER_NOT_FOUND", "Speaker not found."));

        String name = SecuritySanitizer.sanitizeSingleLine(rawName);
        if (name.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Speaker name cannot be empty.");

        String now = Instant.now().toString();
        String prev = sp.getDisplayName();
        sp.setDisplayName(name);
        sp.setManuallyRenamed(true);
        sp.setUpdatedAt(now);
        speakerRepo.save(sp);

        bumpRevision(tx, now);
        recordRevision(tx, null, RevisionAction.speaker_renamed, prev, name,
                "{\"speakerId\":\"" + sp.getId() + "\"}", ownerId, now);
        return new SpeakerDto(sp.getId(), sp.getRawLabel(), sp.getDisplayName(), true, now);
    }

    @Transactional
    public SegmentDto addSegment(String meetingId, String ownerId, CreateSegmentRequest req) {
        MeetingEntity m = requireMeeting(meetingId, ownerId);
        if (req.endMs() < req.startMs()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "End time must be greater than or equal to start time.");
        }
        String text = SecuritySanitizer.sanitizeMultiLine(req.text());
        if (text.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Transcript text cannot be empty.");

        String now = Instant.now().toString();
        TranscriptEntity tx = ensureManualTranscript(m, now);
        SpeakerEntity speaker = null;
        if (req.speakerId() != null && !req.speakerId().isBlank()) {
            speaker = speakerRepo.findByIdAndTranscriptId(req.speakerId(), tx.getId())
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "SPEAKER_NOT_FOUND", "Speaker not found."));
        }

        TranscriptSegmentEntity seg = new TranscriptSegmentEntity();
        seg.setId(UUID.randomUUID().toString());
        seg.setTranscript(tx);
        seg.setSpeaker(speaker);
        seg.setSegmentIndex(segmentRepo.findMaxSegmentIndex(tx.getId()) + 1);
        seg.setStartMs(req.startMs());
        seg.setEndMs(req.endMs());
        seg.setOriginalText(text);
        seg.setText(text);
        seg.setManuallyEdited(false);
        seg.setManualAddition(true);
        seg.setDeleted(false);
        seg.setCreatedAt(now);
        seg.setUpdatedAt(now);
        segmentRepo.save(seg);

        bumpRevision(tx, now);
        recordRevision(tx, seg.getId(), RevisionAction.segment_added, null, text,
                "{\"startMs\":" + req.startMs() + ",\"endMs\":" + req.endMs() + "}", ownerId, now);
        return toSegmentDto(seg);
    }

    @Transactional
    public SegmentDto editSegment(String meetingId, String ownerId, String segmentId, UpdateSegmentRequest req) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        TranscriptSegmentEntity seg = segmentRepo.findByIdAndTranscriptId(segmentId, tx.getId())
                .orElseThrow(() -> new ResourceNotFoundException("SEGMENT_NOT_FOUND", "Transcript segment not found."));

        String prevText = seg.getText();
        if (req.text() != null) {
            String cleaned = SecuritySanitizer.sanitizeMultiLine(req.text());
            if (cleaned.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Segment text cannot be empty.");
            seg.setText(cleaned);
        }
        long nextStart = req.startMs() != null ? req.startMs() : seg.getStartMs();
        long nextEnd = req.endMs() != null ? req.endMs() : seg.getEndMs();
        if (nextEnd < nextStart) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "End time must be greater than or equal to start time.");
        }
        seg.setStartMs(nextStart);
        seg.setEndMs(nextEnd);

        if (req.clearSpeaker()) {
            seg.setSpeaker(null);
        } else if (req.speakerId() != null && !req.speakerId().isBlank()) {
            SpeakerEntity sp = speakerRepo.findByIdAndTranscriptId(req.speakerId(), tx.getId())
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "SPEAKER_NOT_FOUND", "Speaker not found."));
            seg.setSpeaker(sp);
        }

        String now = Instant.now().toString();
        seg.setManuallyEdited(true);
        seg.setUpdatedAt(now);
        segmentRepo.save(seg);

        bumpRevision(tx, now);
        recordRevision(tx, seg.getId(), RevisionAction.segment_edited, prevText, seg.getText(), null, ownerId, now);
        return toSegmentDto(seg);
    }

    @Transactional
    public void deleteSegment(String meetingId, String ownerId, String segmentId) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        TranscriptSegmentEntity seg = segmentRepo.findByIdAndTranscriptId(segmentId, tx.getId())
                .orElseThrow(() -> new ResourceNotFoundException("SEGMENT_NOT_FOUND", "Transcript segment not found."));

        String now = Instant.now().toString();
        seg.setDeleted(true);
        seg.setUpdatedAt(now);
        segmentRepo.save(seg);

        bumpRevision(tx, now);
        recordRevision(tx, seg.getId(), RevisionAction.segment_deleted, seg.getText(), null, null, ownerId, now);
    }

    @Transactional
    public void restoreSegment(String meetingId, String ownerId, String segmentId) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("TRANSCRIPT_NOT_FOUND", "Transcript not found."));
        TranscriptSegmentEntity seg = segmentRepo.findByIdAndTranscriptId(segmentId, tx.getId())
                .orElseThrow(() -> new ResourceNotFoundException("SEGMENT_NOT_FOUND", "Transcript segment not found."));

        String now = Instant.now().toString();
        seg.setDeleted(false);
        seg.setUpdatedAt(now);
        segmentRepo.save(seg);

        bumpRevision(tx, now);
        recordRevision(tx, seg.getId(), RevisionAction.segment_restored, null, seg.getText(), null, ownerId, now);
    }

    @Transactional(readOnly = true)
    public List<RevisionDto> getRevisions(String meetingId, String ownerId) {
        requireMeeting(meetingId, ownerId);
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId).orElse(null);
        if (tx == null) return List.of();
        return revisionRepo.findByTranscriptIdOrderByCreatedAtDesc(tx.getId(), PageRequest.of(0, 200)).stream()
                .map(r -> new RevisionDto(
                        r.getId(), r.getSegmentId(), r.getAction().name(), r.getPreviousText(), r.getNewText(),
                        r.getMetadataJson(), r.getCreatedBy() != null ? r.getCreatedBy().getDisplayName() : null,
                        r.getCreatedAt()
                )).toList();
    }

    private TranscriptEntity ensureManualTranscript(MeetingEntity meeting, String now) {
        return transcriptRepo.findByMeetingId(meeting.getId()).orElseGet(() -> {
            TranscriptEntity tx = new TranscriptEntity();
            tx.setId(UUID.randomUUID().toString());
            tx.setMeeting(meeting);
            tx.setProvider("manual");
            tx.setModel("manual-entry");
            tx.setDiarizationStatus(DiarizationStatus.unavailable);
            tx.setDiarizationNote("Transcript created manually (no automated diarization applied).");
            tx.setRevisionNumber(1);
            tx.setCreatedAt(now);
            tx.setUpdatedAt(now);
            transcriptRepo.save(tx);

            meeting.setStatus(MeetingStatus.transcribed);
            meeting.setUpdatedAt(now);
            meetingRepo.save(meeting);
            return tx;
        });
    }

    private void bumpRevision(TranscriptEntity tx, String now) {
        tx.setRevisionNumber(tx.getRevisionNumber() + 1);
        tx.setUpdatedAt(now);
        transcriptRepo.save(tx);
    }

    private void recordRevision(
            TranscriptEntity tx, String segmentId, RevisionAction action,
            String prev, String next, String meta, String ownerId, String now
    ) {
        TranscriptRevisionEntity rev = new TranscriptRevisionEntity();
        rev.setId(UUID.randomUUID().toString());
        rev.setTranscript(tx);
        rev.setSegmentId(segmentId);
        rev.setAction(action);
        rev.setPreviousText(prev);
        rev.setNewText(next);
        rev.setMetadataJson(meta);
        rev.setCreatedBy(userRepo.getReferenceById(ownerId));
        rev.setCreatedAt(now);
        revisionRepo.save(rev);
    }

    private MeetingEntity requireMeeting(String meetingId, String ownerId) {
        return meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
    }

    private static SegmentDto toSegmentDto(TranscriptSegmentEntity s) {
        return new SegmentDto(
                s.getId(),
                s.getSpeaker() != null ? s.getSpeaker().getId() : null,
                s.getSpeaker() != null ? s.getSpeaker().getDisplayName() : "Unattributed Speaker",
                s.getSegmentIndex(), s.getStartMs(), s.getEndMs(),
                s.getOriginalText(), s.getText(), s.getConfidence(),
                s.isManuallyEdited(), s.isManualAddition(), s.isDeleted(), s.getUpdatedAt()
        );
    }
}
