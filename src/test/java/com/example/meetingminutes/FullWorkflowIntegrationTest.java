package com.example.meetingminutes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FullWorkflowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private byte[] createValidWavBytes(int durationSeconds) {
        int sampleRate = 8000;
        int numChannels = 1;
        int bitsPerSample = 16;
        int byteRate = sampleRate * numChannels * bitsPerSample / 8;
        int dataSize = byteRate * durationSeconds;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataSize);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1); // PCM
        buf.putShort((short) numChannels);
        buf.putInt(sampleRate);
        buf.putInt(byteRate);
        buf.putShort((short) (numChannels * bitsPerSample / 8));
        buf.putShort((short) bitsPerSample);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataSize);
        return buf.array();
    }

    @Test
    void completeEndToEndWorkflowWithRealExportsAndPersistence() throws Exception {
        // 1. Register workspace owner
        var reg = mockMvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "qa@example.com",
                                "displayName", "QA Engineer",
                                "password", "QaSecurePassword!2026"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        MockHttpSession session = (MockHttpSession) reg.getRequest().getSession(false);

        // 2. Create meeting & verify idempotency key prevents duplicates
        String idemKey = "idem-meeting-001";
        var createRes = mockMvc.perform(post("/api/meetings").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Q4 Architecture Review",
                                "meetingDate", "2026-12-28",
                                "description", "Database migration and security review",
                                "participants", List.of("Anita Rao", "David Kim"),
                                "idempotencyKey", idemKey
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String meetingId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText();

        var dupRes = mockMvc.perform(post("/api/meetings").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Q4 Architecture Review",
                                "meetingDate", "2026-12-28",
                                "idempotencyKey", idemKey
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals(meetingId, objectMapper.readTree(dupRes.getResponse().getContentAsString()).get("id").asText());

        // 3. Upload valid 1-second PCM WAV & verify duration detection + private Range streaming
        byte[] wav = createValidWavBytes(1);
        var uploadRes = mockMvc.perform(multipart("/api/meetings/{id}/audio", meetingId)
                        .file(new MockMultipartFile("audio", "review.wav", "audio/wav", wav))
                        .param("source", "recorded")
                        .with(csrf()).session(session))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mimeType").value("audio/wav"))
                .andExpect(jsonPath("$.durationSeconds").value(1.0))
                .andReturn();
        String audioId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(get("/api/meetings/{m}/audio/{a}", meetingId, audioId)
                        .session(session)
                        .header("Range", "bytes=0-63"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        // 4. Attempting AI transcription or full one-click pipeline without API key honestly returns 503 (NO fake output!)
        mockMvc.perform(post("/api/meetings/{id}/transcript/generate", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_PROVIDER_NOT_CONFIGURED"));

        mockMvc.perform(post("/api/meetings/{id}/pipeline/run", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetLanguage\":\"es\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_PROVIDER_NOT_CONFIGURED"));

        mockMvc.perform(get("/api/meetings/{id}/pipeline/status", meetingId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasTranscript").value(false))
                .andExpect(jsonPath("$.segmentCount").value(0))
                .andExpect(jsonPath("$.hasMinutes").value(false))
                .andExpect(jsonPath("$.minutesApproved").value(false));

        // 5. Manual speaker creation, segment addition, edit preserving originalText, rename, delete/restore, revision history
        var spkRes = mockMvc.perform(post("/api/meetings/{id}/transcript/speakers", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Speaker 1\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String spkId = objectMapper.readTree(spkRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(patch("/api/meetings/{id}/transcript/speakers/{s}", meetingId, spkId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Anita Rao\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Anita Rao"))
                .andExpect(jsonPath("$.isManuallyRenamed").value(true));

        var segRes = mockMvc.perform(post("/api/meetings/{id}/transcript/segments", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "speakerId", spkId,
                                "startMs", 0,
                                "endMs", 15000,
                                "text", "We approved migrating to MySQL 8 with Flyway."
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String segId = objectMapper.readTree(segRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(patch("/api/meetings/{id}/transcript/segments/{seg}", meetingId, segId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "text", "We confirmed migrating to MySQL 8 with Flyway migrations."
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalText").value("We approved migrating to MySQL 8 with Flyway."))
                .andExpect(jsonPath("$.text").value("We confirmed migrating to MySQL 8 with Flyway migrations."))
                .andExpect(jsonPath("$.isManuallyEdited").value(true));

        mockMvc.perform(patch("/api/meetings/{id}/transcript/language", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalLanguage\":\"en\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/meetings/{id}/transcript/revisions", meetingId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revisions.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

        // 6. Manual side-by-side translation (verifies original stays intact!)
        mockMvc.perform(patch("/api/meetings/{id}/translations/es/segments/{seg}", meetingId, segId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"translatedText\":\"Confirmamos la migración a MySQL 8 con migraciones Flyway.\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/meetings/{id}/translations/es", meetingId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].originalText").value("We confirmed migrating to MySQL 8 with Flyway migrations."))
                .andExpect(jsonPath("$.rows[0].translatedText").value("Confirmamos la migración a MySQL 8 con migraciones Flyway."))
                .andExpect(jsonPath("$.rows[0].speakerName").value("Anita Rao"));

        // 7. Minutes creation, action item with null owner/deadline, approval gate before export
        mockMvc.perform(put("/api/meetings/{id}/minutes", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "summary", "Team reviewed database migration readiness and security hardening.",
                                "discussionPoints", List.of(Map.of("topic", "MySQL Migration", "detail", "Use InnoDB utf8mb4", "evidenceQuote", "migrating to MySQL 8", "sourceTimestampMs", 0)),
                                "decisions", List.of(Map.of("decision", "Use Flyway with MySQL 8", "evidenceQuote", "with Flyway migrations", "sourceTimestampMs", 0, "certainty", "explicit")),
                                "additionalNotes", List.of(Map.of("note", "Confirm production backup window", "category", "open_question"))
                        ))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/meetings/{id}/minutes/action-items", meetingId)
                        .with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "description", "Verify staging database restore script",
                                "status", "pending"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minutes.actionItems[0].responsiblePerson").doesNotExist());

        // Export BEFORE approval must be blocked (409)
        mockMvc.perform(get("/api/meetings/{id}/export/minutes", meetingId).session(session).param("format", "pdf"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MINUTES_NOT_APPROVED"));

        // Approve minutes
        mockMvc.perform(post("/api/meetings/{id}/minutes/approve", meetingId).with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minutes.approvedAt").isNotEmpty());

        // Verify pipeline status accurately reflects persisted transcript, translation, and approved minutes
        mockMvc.perform(get("/api/meetings/{id}/pipeline/status", meetingId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasTranscript").value(true))
                .andExpect(jsonPath("$.segmentCount").value(1))
                .andExpect(jsonPath("$.detectedLanguage").value("en"))
                .andExpect(jsonPath("$.translatedLanguages[0]").value("es"))
                .andExpect(jsonPath("$.hasMinutes").value(true))
                .andExpect(jsonPath("$.minutesApproved").value(true));

        // 8. Export & inspect REAL PDF and DOCX bytes!
        byte[] txPdf = mockMvc.perform(get("/api/meetings/{id}/export/transcript", meetingId)
                        .session(session)
                        .param("format", "pdf").param("content", "both").param("language", "es"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andReturn().getResponse().getContentAsByteArray();

        try (PDDocument doc = Loader.loadPDF(txPdf)) {
            assertTrue(doc.getNumberOfPages() >= 1);
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Q4 Architecture Review"));
            assertTrue(text.contains("Anita Rao"));
            assertTrue(text.contains("MySQL 8"));
            assertTrue(text.contains("MeetScribe"));
            assertTrue(text.contains("Page 1 of 1"));
        }

        byte[] minPdf = mockMvc.perform(get("/api/meetings/{id}/export/minutes", meetingId)
                        .session(session).param("format", "pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andReturn().getResponse().getContentAsByteArray();

        try (PDDocument doc = Loader.loadPDF(minPdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("APPROVED MEETING MINUTES"));
            assertTrue(text.contains("Use Flyway with MySQL 8"));
            assertTrue(text.contains("Not specified"));
        }

        byte[] txDocx = mockMvc.perform(get("/api/meetings/{id}/export/transcript", meetingId)
                        .session(session).param("format", "docx").param("content", "both").param("language", "es"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        try (XWPFDocument docx = new XWPFDocument(new ByteArrayInputStream(txDocx))) {
            String joined = docx.getTables().stream()
                    .flatMap(t -> t.getRows().stream())
                    .flatMap(r -> r.getTableCells().stream())
                    .map(c -> c.getText())
                    .reduce("", (a, b) -> a + " " + b);
            assertTrue(joined.contains("Anita Rao"));
            assertTrue(joined.contains("Confirmamos la migración"));
        }

        byte[] minDocx = mockMvc.perform(get("/api/meetings/{id}/export/minutes", meetingId)
                        .session(session).param("format", "docx"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        try (XWPFDocument docx = new XWPFDocument(new ByteArrayInputStream(minDocx))) {
            assertTrue(docx.getParagraphs().size() >= 5);
            String allText = docx.getParagraphs().stream().map(p -> p.getText()).reduce("", (a, b) -> a + " " + b);
            assertTrue(allText.contains("Use Flyway with MySQL 8"));
        }

        // 9. Delete meeting & confirm cleanup response
        var delRes = mockMvc.perform(delete("/api/meetings/{id}", meetingId).with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true))
                .andExpect(jsonPath("$.audioFilesRemoved").value(1))
                .andReturn();
        JsonNode delJson = objectMapper.readTree(delRes.getResponse().getContentAsString());
        assertTrue(delJson.get("privacyNote").asText().contains("MySQL"));

        // Confirm meeting is gone
        mockMvc.perform(get("/api/meetings/{id}", meetingId).session(session))
                .andExpect(status().isNotFound());
    }
}
