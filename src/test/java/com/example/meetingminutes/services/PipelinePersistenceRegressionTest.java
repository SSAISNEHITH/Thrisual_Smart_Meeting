package com.example.meetingminutes.services;

import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.model.Enums.*;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.model.ProcessingJobEntity;
import com.example.meetingminutes.model.UserEntity;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.services.SpeakerIdentificationService.DiarizationResult;
import com.example.meetingminutes.services.SpeakerIdentificationService.NormalizedSegment;
import com.example.meetingminutes.services.SpeakerIdentificationService.NormalizedSpeaker;
import com.example.meetingminutes.services.SpeechToTextService.TranscriptionResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelinePersistenceRegressionTest {

    @Autowired private UserRepository userRepo;
    @Autowired private MeetingRepository meetingRepo;
    @Autowired private AudioRecordingRepository audioRepo;
    @Autowired private ProcessingJobRepository jobRepo;
    @Autowired private TranscriptRepository transcriptRepo;
    @Autowired private SpeakerRepository speakerRepo;
    @Autowired private TranscriptSegmentRepository segmentRepo;
    @Autowired private TranslationRepository translationRepo;
    @Autowired private TranslationSegmentRepository translationSegmentRepo;
    @Autowired private MeetingMinutesRepository minutesRepo;
    @Autowired private ActionItemRepository actionItemRepo;
    @Autowired private TranscriptionJobService transcriptionJobService;
    @Autowired private TranslationService translationService;
    @Autowired private MeetingSummaryService summaryService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PlatformTransactionManager txManager;

    @Test
    void reTranscribingSameSpeakerLabelsWithExistingTranslationsAndSavingMinutesWorksCleanly() throws Exception {
        String now = Instant.now().toString();
        String userId = UUID.randomUUID().toString();
        String meetingId = UUID.randomUUID().toString();
        String audioId = UUID.randomUUID().toString();
        String job1Id = UUID.randomUUID().toString();
        String job2Id = UUID.randomUUID().toString();

        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            UserEntity u = new UserEntity(userId, "regression@example.com", "Tester", "hash", now);
            userRepo.save(u);

            MeetingEntity m = new MeetingEntity();
            m.setId(meetingId);
            m.setOwner(u);
            m.setTitle("Re-run Pipeline Test");
            m.setMeetingDate("2026-12-29");
            m.setDescription("");
            m.setStatus(MeetingStatus.audio_ready);
            m.setCreatedAt(now);
            m.setUpdatedAt(now);
            meetingRepo.save(m);

            AudioRecordingEntity a = new AudioRecordingEntity();
            a.setId(audioId);
            a.setMeeting(m);
            a.setStorageKey(UUID.randomUUID() + ".mp3");
            a.setOriginalFilename("clip.mp3");
            a.setMimeType("audio/mpeg");
            a.setFileSizeBytes(1000L);
            a.setDurationSeconds(10.0);
            a.setSource(AudioSource.uploaded);
            a.setSha256Hash("0".repeat(64));
            a.setCreatedAt(now);
            audioRepo.save(a);

            for (String jid : List.of(job1Id, job2Id)) {
                ProcessingJobEntity j = new ProcessingJobEntity();
                j.setId(jid);
                j.setMeeting(m);
                j.setJobType(JobType.transcription);
                j.setProvider("gemini");
                j.setStatus(JobStatus.processing);
                j.setProgressStage("saving_transcript");
                j.setAttempts(1);
                j.setCreatedAt(now);
                j.setUpdatedAt(now);
                jobRepo.save(j);
            }
        });

        DiarizationResult diar = new DiarizationResult(
                DiarizationStatus.uncertain,
                "Estimated labels",
                List.of(
                        new NormalizedSpeaker("gem_speaker_1", "Speaker 1"),
                        new NormalizedSpeaker("gem_speaker_2", "Speaker 2")
                ),
                List.of(
                        new NormalizedSegment("gem_speaker_1", 0, 3000, "First line.", null),
                        new NormalizedSegment("gem_speaker_2", 3000, 6000, "Second line.", null)
                )
        );
        TranscriptionResult result1 = new TranscriptionResult("gemini", "gemini-3.1-flash-lite", "en", 0.95, 6.0, diar);

        // 1. Initial persist (closes job1)
        transcriptionJobService.persistTranscriptionResult(job1Id, meetingId, audioId, userId, false, result1, true);
        String txId = transcriptRepo.findByMeetingId(meetingId).orElseThrow().getId();
        String segId = segmentRepo.findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(txId)
                .get(0).getId();

        // 2. Persist a translation referencing old segment via TransactionTemplate (simulates prior run)
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                translationService.persistTranslation(
                        txId, "es", "en", "gemini", "gemini-3.1-flash-lite",
                        TranslationStatus.completed, null,
                        List.of(new TranslationService.ReconciledSegment(segId, "Primera línea.", TranslationSegmentStatus.translated, null)),
                        0
                ));
        assertEquals(1, translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(txId).size());

        // 3. Re-persist WITH IDENTICAL raw_labels (gem_speaker_1, gem_speaker_2) and markJobCompleted=false
        // Previously failed with uk_speakers_transcript_raw duplicate entry due to missing flush()!
        transcriptionJobService.persistTranscriptionResult(job2Id, meetingId, audioId, userId, true, result1, false);

        var reloadedTx = transcriptRepo.findByMeetingId(meetingId).orElseThrow();
        assertEquals(2, reloadedTx.getRevisionNumber());
        assertEquals(2, speakerRepo.findByTranscriptIdOrderByCreatedAtAscIdAsc(txId).size());
        assertEquals(JobStatus.processing, jobRepo.findById(job2Id).orElseThrow().getStatus());
        assertEquals(0, translationSegmentRepo.findByTranslationId(
                translationRepo.findByTranscriptIdOrderByUpdatedAtDesc(txId).get(0).getId()).size());

        // 4. Verify MeetingSummaryService saves & replaces action items atomically via TransactionTemplate
        var json1 = objectMapper.readTree("{\"summary\":\"Test summary\",\"discussionPoints\":[],\"decisions\":[],\"actionItems\":[{\"description\":\"Task 1\",\"responsiblePerson\":null,\"deadline\":null}],\"additionalNotes\":[]}");
        var json2 = objectMapper.readTree("{\"summary\":\"Updated summary\",\"discussionPoints\":[],\"decisions\":[],\"actionItems\":[{\"description\":\"Task 2\",\"responsiblePerson\":\"Speaker 1\",\"deadline\":\"Friday\"}],\"additionalNotes\":[]}");

        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> summaryService.saveGenerated(meetingId, txId, "gemini", "gemini-3.1-flash-lite", "en", 6.0, json1));
        tx.executeWithoutResult(status -> summaryService.saveGenerated(meetingId, txId, "gemini", "gemini-3.1-flash-lite", "en", 6.0, json2));

        var mm = minutesRepo.findByMeetingId(meetingId).orElseThrow();
        assertEquals("Updated summary", mm.getSummary());
        var items = actionItemRepo.findByMinutesIdOrderBySortOrderAscCreatedAtAsc(mm.getId());
        assertEquals(1, items.size());
        assertEquals("Task 2", items.get(0).getDescription());
    }
}
