package com.example.meetingminutes.services;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.dto.MinutesDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.*;
import com.example.meetingminutes.repository.*;
import com.example.meetingminutes.util.SecuritySanitizer;
import com.example.meetingminutes.util.TimeFormatUtil;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Real document exporter using Apache PDFBox 3.x (PDF) and Apache POI (OOXML DOCX).
 * Embeds Unicode TrueType fonts when available, formats headings, tables, timestamps, speakers,
 * page numbers, and enforces human approval before exporting meeting minutes.
 */
@Service
public class DocumentExportService {

    public record ExportResult(byte[] bytes, String contentType, String filename) {}

    private record ExportMeta(String title, String date, String description, List<String> participants, String language, Double duration) {}
    private record ExportSeg(long startMs, long endMs, String speaker, String original, String translated, boolean edited) {}

    private final AppProperties properties;
    private final MeetingRepository meetingRepo;
    private final ParticipantRepository participantRepo;
    private final TranscriptRepository transcriptRepo;
    private final TranscriptSegmentRepository segmentRepo;
    private final TranslationRepository translationRepo;
    private final TranslationSegmentRepository translationSegmentRepo;
    private final MeetingMinutesRepository minutesRepo;
    private final ActionItemRepository actionItemRepo;
    private final MinutesService minutesService;

    public DocumentExportService(
            AppProperties properties,
            MeetingRepository meetingRepo,
            ParticipantRepository participantRepo,
            TranscriptRepository transcriptRepo,
            TranscriptSegmentRepository segmentRepo,
            TranslationRepository translationRepo,
            TranslationSegmentRepository translationSegmentRepo,
            MeetingMinutesRepository minutesRepo,
            ActionItemRepository actionItemRepo,
            MinutesService minutesService
    ) {
        this.properties = properties;
        this.meetingRepo = meetingRepo;
        this.participantRepo = participantRepo;
        this.transcriptRepo = transcriptRepo;
        this.segmentRepo = segmentRepo;
        this.translationRepo = translationRepo;
        this.translationSegmentRepo = translationSegmentRepo;
        this.minutesRepo = minutesRepo;
        this.actionItemRepo = actionItemRepo;
        this.minutesService = minutesService;
    }

    @Transactional(readOnly = true)
    public ExportResult exportTranscript(String meetingId, String ownerId, String format, String content, String language) {
        boolean isDocx = "docx".equalsIgnoreCase(format);
        if (!isDocx && !"pdf".equalsIgnoreCase(format)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FORMAT", "Format must be \"pdf\" or \"docx\".");
        }
        String mode = ("translation".equalsIgnoreCase(content) || "both".equalsIgnoreCase(content))
                ? content.toLowerCase() : "original";

        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        TranscriptEntity tx = transcriptRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_TRANSCRIPT",
                        "No transcript exists for this meeting yet."));

        Map<String, String> translatedBySegId = new HashMap<>();
        String targetLang = (language != null) ? language.trim() : "";
        if ("translation".equals(mode) || "both".equals(mode)) {
            if (!SecuritySanitizer.isValidLanguageCode(targetLang)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LANGUAGE_REQUIRED",
                        "Select a valid target language to export translations.");
            }
            TranslationEntity tr = translationRepo.findByTranscriptIdAndTargetLanguage(tx.getId(), targetLang)
                    .orElseThrow(() -> new ResourceNotFoundException("TRANSLATION_NOT_FOUND",
                            "No translation exists for language \"" + targetLang + "\"."));
            for (TranslationSegmentEntity tse : translationSegmentRepo.findByTranslationId(tr.getId())) {
                if (tse.getTranslatedText() != null && !tse.getTranslatedText().isBlank()) {
                    translatedBySegId.put(tse.getTranscriptSegment().getId(), tse.getTranslatedText());
                }
            }
        }

        List<TranscriptSegmentEntity> segRows = segmentRepo
                .findByTranscriptIdAndDeletedFalseOrderByStartMsAscSegmentIndexAscCreatedAtAsc(tx.getId());
        if (segRows.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_TRANSCRIPT", "Transcript contains no segments to export.");
        }

        List<String> participants = participantRepo.findByMeetingIdOrderByCreatedAtAscIdAsc(meetingId).stream()
                .map(ParticipantEntity::getName).toList();
        ExportMeta meta = new ExportMeta(m.getTitle(), m.getMeetingDate(), m.getDescription(), participants,
                m.getOriginalLanguage() != null ? m.getOriginalLanguage() : tx.getDetectedLanguage(),
                m.getDurationSeconds() != null ? m.getDurationSeconds() : tx.getDurationSeconds());

        List<ExportSeg> segs = segRows.stream().map(s -> new ExportSeg(
                s.getStartMs(), s.getEndMs(),
                s.getSpeaker() != null ? s.getSpeaker().getDisplayName() : "Unattributed Speaker",
                s.getText(), translatedBySegId.get(s.getId()), s.isManuallyEdited()
        )).toList();

        try {
            byte[] bytes = isDocx
                    ? buildTranscriptDocx(meta, mode, targetLang, tx.getDiarizationNote(), segs)
                    : buildTranscriptPdf(meta, mode, targetLang, tx.getDiarizationNote(), segs);

            String baseName = SecuritySanitizer.sanitizeFilename(
                    m.getTitle() + "_transcript" + (!targetLang.isEmpty() && !"original".equals(mode) ? "_" + targetLang : ""),
                    "transcript");
            return new ExportResult(
                    bytes,
                    isDocx ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document" : "application/pdf",
                    baseName + (isDocx ? ".docx" : ".pdf")
            );
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                    "Failed to generate " + format.toUpperCase() + " document.");
        }
    }

    @Transactional(readOnly = true)
    public ExportResult exportMinutes(String meetingId, String ownerId, String format) {
        boolean isDocx = "docx".equalsIgnoreCase(format);
        if (!isDocx && !"pdf".equalsIgnoreCase(format)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FORMAT", "Format must be \"pdf\" or \"docx\".");
        }

        MeetingEntity m = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        MeetingMinutesEntity mm = minutesRepo.findByMeetingId(meetingId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "NO_MINUTES",
                        "Meeting minutes have not been created yet."));

        if (mm.getApprovedAt() == null || mm.getApprovedAt().isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, "MINUTES_NOT_APPROVED",
                    "Please review and approve the meeting minutes before exporting.");
        }

        List<String> participants = participantRepo.findByMeetingIdOrderByCreatedAtAscIdAsc(meetingId).stream()
                .map(ParticipantEntity::getName).toList();
        ExportMeta meta = new ExportMeta(m.getTitle(), m.getMeetingDate(), m.getDescription(), participants,
                mm.getOriginalLanguage() != null ? mm.getOriginalLanguage() : m.getOriginalLanguage(),
                mm.getDurationSeconds() != null ? mm.getDurationSeconds() : m.getDurationSeconds());
        MinutesDto dto = minutesService.toDto(mm);

        try {
            byte[] bytes = isDocx ? buildMinutesDocx(meta, dto) : buildMinutesPdf(meta, dto);
            String baseName = SecuritySanitizer.sanitizeFilename(m.getTitle() + "_minutes", "minutes");
            return new ExportResult(
                    bytes,
                    isDocx ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document" : "application/pdf",
                    baseName + (isDocx ? ".docx" : ".pdf")
            );
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                    "Failed to generate " + format.toUpperCase() + " minutes document.");
        }
    }

    // =========================================================================
    // Apache PDFBox 3.x Generator (Unicode TrueType + word wrap + page numbers)
    // =========================================================================

    private byte[] buildTranscriptPdf(ExportMeta meta, String mode, String targetLang, String diarizationNote, List<ExportSeg> segs) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PdfCursor c = new PdfCursor(doc, properties);
            String label = "both".equals(mode) ? "TRANSCRIPT & TRANSLATION (" + targetLang.toUpperCase() + ")"
                    : "translation".equals(mode) ? "TRANSLATED TRANSCRIPT (" + targetLang.toUpperCase() + ")"
                    : "MEETING TRANSCRIPT";

            c.writeHeader(meta, label);
            if (diarizationNote != null && !diarizationNote.isBlank()) {
                c.writeText("Speaker Identification Note: " + diarizationNote, 8.5f, false, new Color(100, 116, 139));
                c.gap(8);
            }

            float usable = c.pageWidth();
            for (ExportSeg seg : segs) {
                String head = "[" + TimeFormatUtil.formatMs(seg.startMs()) + " - " + TimeFormatUtil.formatMs(seg.endMs()) + "]  "
                        + seg.speaker() + (seg.edited() ? " (edited)" : "");
                c.ensureSpace(48);
                c.writeText(head, 9.5f, true, new Color(30, 64, 175));
                c.gap(2);

                if ("both".equals(mode)) {
                    float colGap = 14f;
                    float colW = (usable - colGap) / 2f;
                    List<String> leftLines = c.wrapLines(seg.original(), 9.2f, false, colW);
                    String tr = (seg.translated() != null && !seg.translated().isBlank()) ? seg.translated() : "[Translation unavailable]";
                    List<String> rightLines = c.wrapLines(tr, 9.2f, false, colW);
                    int maxLines = Math.max(leftLines.size(), rightLines.size());

                    c.ensureSpace(14 + maxLines * 12.5f);
                    float y = c.y;
                    c.drawTextAt("ORIGINAL", c.margin, y, 7.5f, true, new Color(100, 116, 139));
                    c.drawTextAt("TRANSLATION (" + targetLang.toUpperCase() + ")", c.margin + colW + colGap, y, 7.5f, true, new Color(15, 118, 110));
                    y -= 12f;

                    for (int i = 0; i < maxLines; i++) {
                        if (y < c.bottomLimit) {
                            c.newPage();
                            y = c.y;
                        }
                        if (i < leftLines.size()) {
                            c.drawTextAt(leftLines.get(i), c.margin, y, 9.2f, false, new Color(15, 23, 42));
                        }
                        if (i < rightLines.size()) {
                            Color col = (seg.translated() != null && !seg.translated().isBlank())
                                    ? new Color(15, 23, 42) : new Color(180, 83, 9);
                            c.drawTextAt(rightLines.get(i), c.margin + colW + colGap, y, 9.2f, false, col);
                        }
                        y -= 12.5f;
                    }
                    c.y = y - 4f;
                } else if ("translation".equals(mode)) {
                    String tr = (seg.translated() != null && !seg.translated().isBlank()) ? seg.translated() : "[Translation unavailable]";
                    Color col = (seg.translated() != null && !seg.translated().isBlank())
                            ? new Color(15, 23, 42) : new Color(180, 83, 9);
                    c.writeText(tr, 9.8f, false, col);
                } else {
                    c.writeText(seg.original(), 9.8f, false, new Color(15, 23, 42));
                }

                c.gap(4);
                c.drawRule(new Color(226, 232, 240), 0.5f);
                c.gap(8);
            }

            c.finishWithFooters("MeetScribe • " + meta.title() + " • " + label);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private byte[] buildMinutesPdf(ExportMeta meta, MinutesDto minutes) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PdfCursor c = new PdfCursor(doc, properties);
            c.writeHeader(meta, "APPROVED MEETING MINUTES");

            String src = (minutes.isAiGenerated() && minutes.isManuallyEdited())
                    ? "AI-drafted (" + minutes.provider() + ") and manually reviewed"
                    : minutes.isAiGenerated() ? "AI-drafted (" + minutes.provider() + ")" : "Manually authored";
            c.writeText("Approval Status: Approved " + minutes.approvedAt() + "  |  Source: " + src,
                    8.5f, true, new Color(22, 101, 52));
            c.gap(6);

            c.writeSectionHeading("A. Meeting Summary");
            c.writeText(!minutes.summary().isBlank() ? minutes.summary() : "Not specified", 9.8f, false, new Color(15, 23, 42));

            c.writeSectionHeading("B. Key Discussion Points");
            if (minutes.discussionPoints().isEmpty()) {
                c.writeText("Not specified", 9.5f, false, new Color(100, 116, 139));
            } else {
                for (DiscussionPointDto pt : minutes.discussionPoints()) {
                    c.ensureSpace(32);
                    c.writeText("• " + pt.topic(), 9.8f, true, new Color(15, 23, 42));
                    if (pt.detail() != null && !pt.detail().isBlank()) {
                        c.writeText("  " + pt.detail(), 9.3f, false, new Color(51, 65, 85));
                    }
                    if (pt.evidenceQuote() != null && !pt.evidenceQuote().isBlank()) {
                        String ts = pt.sourceTimestampMs() != null ? " [" + TimeFormatUtil.formatMs(pt.sourceTimestampMs()) + "]" : "";
                        c.writeText("  Evidence" + ts + ": \"" + pt.evidenceQuote() + "\"", 8.3f, false, new Color(100, 116, 139));
                    }
                    c.gap(4);
                }
            }

            c.writeSectionHeading("C. Decisions Made");
            if (minutes.decisions().isEmpty()) {
                c.writeText("No explicit decisions recorded.", 9.5f, false, new Color(100, 116, 139));
            } else {
                for (DecisionItemDto d : minutes.decisions()) {
                    c.ensureSpace(28);
                    String tag = "needs_review".equals(d.certainty()) ? " [AI interpretation — verify]" : "";
                    c.writeText("• " + d.decision() + tag, 9.8f, true, new Color(15, 23, 42));
                    if (d.evidenceQuote() != null && !d.evidenceQuote().isBlank()) {
                        String ts = d.sourceTimestampMs() != null ? " [" + TimeFormatUtil.formatMs(d.sourceTimestampMs()) + "]" : "";
                        c.writeText("  Evidence" + ts + ": \"" + d.evidenceQuote() + "\"", 8.3f, false, new Color(100, 116, 139));
                    }
                    c.gap(4);
                }
            }

            c.writeSectionHeading("D. Action Items");
            if (minutes.actionItems().isEmpty()) {
                c.writeText("No action items specified.", 9.5f, false, new Color(100, 116, 139));
            } else {
                int i = 1;
                for (ActionItemDto item : minutes.actionItems()) {
                    c.ensureSpace(36);
                    c.writeText(i++ + ". " + item.description(), 9.8f, true, new Color(15, 23, 42));
                    String details = "   Responsible: " + (item.responsiblePerson() != null ? item.responsiblePerson() : "Not specified")
                            + "  |  Deadline: " + (item.deadline() != null ? item.deadline() : "Not specified")
                            + "  |  Status: " + item.status().replace('_', ' ');
                    c.writeText(details, 9f, false, new Color(51, 65, 85));
                    if (item.evidenceQuote() != null && !item.evidenceQuote().isBlank()) {
                        String ts = item.sourceTimestampMs() != null ? " [" + TimeFormatUtil.formatMs(item.sourceTimestampMs()) + "]" : "";
                        c.writeText("   Evidence" + ts + ": \"" + item.evidenceQuote() + "\"", 8.3f, false, new Color(100, 116, 139));
                    }
                    c.gap(4);
                }
            }

            c.writeSectionHeading("E. Additional Notes & Open Questions");
            if (minutes.additionalNotes().isEmpty()) {
                c.writeText("Not specified", 9.5f, false, new Color(100, 116, 139));
            } else {
                for (AdditionalNoteDto n : minutes.additionalNotes()) {
                    c.ensureSpace(24);
                    c.writeText("• [" + n.category().replace('_', ' ').toUpperCase() + "] " + n.note(),
                            9.3f, false, new Color(15, 23, 42));
                    if (n.evidenceQuote() != null && !n.evidenceQuote().isBlank()) {
                        c.writeText("  Evidence: \"" + n.evidenceQuote() + "\"", 8.3f, false, new Color(100, 116, 139));
                    }
                    c.gap(3);
                }
            }

            c.finishWithFooters("MeetScribe • " + meta.title() + " • Approved Meeting Minutes");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static final class PdfCursor {
        final PDDocument doc;
        final PDFont regular;
        final PDFont bold;
        final boolean isType0;
        final float margin = 48f;
        final float bottomLimit = 56f;
        PDPage currentPage;
        PDPageContentStream cs;
        float y;

        PdfCursor(PDDocument doc, AppProperties props) throws IOException {
            this.doc = doc;
            PDFont reg = null;
            PDFont bld = null;
            boolean type0 = false;

            Path regPath = findFont(props.getPdfFontPath(), List.of(
                    "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
                    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                    "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
                    "C:\\Windows\\Fonts\\arial.ttf",
                    "C:\\Windows\\Fonts\\segoeui.ttf"
            ));
            Path boldPath = findFont(props.getPdfFontBoldPath(), List.of(
                    "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
                    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
                    "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
                    "C:\\Windows\\Fonts\\arialbd.ttf",
                    "C:\\Windows\\Fonts\\segoeuib.ttf"
            ));

            if (regPath != null) {
                reg = PDType0Font.load(doc, Files.newInputStream(regPath));
                bld = boldPath != null ? PDType0Font.load(doc, Files.newInputStream(boldPath)) : reg;
                type0 = true;
            } else {
                reg = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                bld = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            }
            this.regular = reg;
            this.bold = bld;
            this.isType0 = type0;
            newPage();
        }

        private static Path findFont(String custom, List<String> candidates) {
            if (custom != null && !custom.isBlank()) {
                Path p = Path.of(custom.trim());
                if (Files.isReadable(p)) return p;
            }
            for (String c : candidates) {
                Path p = Path.of(c);
                if (Files.isReadable(p)) return p;
            }
            return null;
        }

        float pageWidth() {
            return PDRectangle.A4.getWidth() - margin * 2;
        }

        void newPage() throws IOException {
            if (cs != null) cs.close();
            currentPage = new PDPage(PDRectangle.A4);
            doc.addPage(currentPage);
            cs = new PDPageContentStream(doc, currentPage);
            y = PDRectangle.A4.getHeight() - margin;
        }

        void ensureSpace(float needed) throws IOException {
            if (y - needed < bottomLimit) {
                newPage();
            }
        }

        void gap(float pts) {
            y -= pts;
        }

        void drawRule(Color color, float width) throws IOException {
            cs.setStrokingColor(color);
            cs.setLineWidth(width);
            cs.moveTo(margin, y);
            cs.lineTo(PDRectangle.A4.getWidth() - margin, y);
            cs.stroke();
        }

        void writeHeader(ExportMeta meta, String docLabel) throws IOException {
            writeText(docLabel, 8.5f, true, new Color(37, 99, 235));
            gap(2);
            writeText(meta.title(), 18f, true, new Color(15, 23, 42));
            gap(4);
            writeText("Date: " + (meta.date() != null ? meta.date() : "Not specified"), 9.5f, false, new Color(51, 65, 85));
            writeText("Participants: " + (meta.participants().isEmpty() ? "Not specified" : String.join(", ", meta.participants())),
                    9.5f, false, new Color(51, 65, 85));
            writeText("Original Language: " + (meta.language() != null ? meta.language() : "Not specified")
                    + "   |   Duration: " + TimeFormatUtil.formatDurationSeconds(meta.duration()),
                    9.5f, false, new Color(51, 65, 85));
            if (meta.description() != null && !meta.description().isBlank()) {
                writeText("Description: " + meta.description(), 9.2f, false, new Color(71, 85, 105));
            }
            gap(6);
            drawRule(new Color(203, 213, 225), 1.0f);
            gap(10);
        }

        void writeSectionHeading(String heading) throws IOException {
            ensureSpace(34);
            gap(8);
            writeText(heading, 11.5f, true, new Color(15, 23, 42));
            cs.setStrokingColor(new Color(37, 99, 235));
            cs.setLineWidth(1.2f);
            cs.moveTo(margin, y + 2);
            cs.lineTo(margin + 90, y + 2);
            cs.stroke();
            gap(8);
        }

        void writeText(String text, float size, boolean isBold, Color color) throws IOException {
            float lineHeight = size * 1.32f;
            List<String> lines = wrapLines(text, size, isBold, pageWidth());
            for (String line : lines) {
                ensureSpace(lineHeight);
                drawTextAt(line, margin, y, size, isBold, color);
                y -= lineHeight;
            }
        }

        void drawTextAt(String text, float x, float yPos, float size, boolean isBold, Color color) throws IOException {
            PDFont font = isBold ? bold : regular;
            String safe = sanitizeForFont(text, font);
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(color);
            cs.newLineAtOffset(x, yPos);
            cs.showText(safe);
            cs.endText();
        }

        List<String> wrapLines(String raw, float size, boolean isBold, float maxWidth) {
            PDFont font = isBold ? bold : regular;
            List<String> result = new ArrayList<>();
            String[] paragraphs = (raw == null ? "" : raw).split("\\r?\\n", -1);
            for (String para : paragraphs) {
                String safePara = sanitizeForFont(para, font);
                if (safePara.isEmpty()) {
                    result.add("");
                    continue;
                }
                String[] words = safePara.split(" ");
                StringBuilder line = new StringBuilder();
                for (String word : words) {
                    String candidate = line.isEmpty() ? word : line + " " + word;
                    if (measureWidth(font, candidate, size) <= maxWidth) {
                        line.setLength(0);
                        line.append(candidate);
                    } else {
                        if (!line.isEmpty()) {
                            result.add(line.toString());
                            line.setLength(0);
                        }
                        if (measureWidth(font, word, size) <= maxWidth) {
                            line.append(word);
                        } else {
                            // Break very long token cleanly by characters
                            StringBuilder chunk = new StringBuilder();
                            for (int i = 0; i < word.length(); i++) {
                                chunk.append(word.charAt(i));
                                if (measureWidth(font, chunk.toString(), size) > maxWidth && chunk.length() > 1) {
                                    result.add(chunk.substring(0, chunk.length() - 1));
                                    char last = chunk.charAt(chunk.length() - 1);
                                    chunk.setLength(0);
                                    chunk.append(last);
                                }
                            }
                            line.append(chunk);
                        }
                    }
                }
                result.add(line.toString());
            }
            return result;
        }

        private float measureWidth(PDFont font, String s, float size) {
            try {
                return (font.getStringWidth(s) / 1000f) * size;
            } catch (Exception e) {
                return s.length() * size * 0.5f;
            }
        }

        /**
         * Avoid IllegalArgumentException when a specific glyph (e.g. rare emoji) isn't in the TTF.
         */
        private String sanitizeForFont(String input, PDFont font) {
            if (input == null) return "";
            StringBuilder sb = new StringBuilder(input.length());
            input.codePoints().forEach(cp -> {
                if (cp == '\t') {
                    sb.append("  ");
                    return;
                }
                if (cp < 0x20 || cp == 0x7F) return;
                String ch = new String(Character.toChars(cp));
                try {
                    font.encode(ch);
                    sb.append(ch);
                } catch (Exception e) {
                    sb.append(isType0 ? "?" : " ");
                }
            });
            return sb.toString();
        }

        void finishWithFooters(String footerLeft) throws IOException {
            if (cs != null) cs.close();
            int total = doc.getNumberOfPages();
            for (int i = 0; i < total; i++) {
                PDPage page = doc.getPage(i);
                try (PDPageContentStream fcs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    float footerY = 30f;
                    fcs.setStrokingColor(new Color(226, 232, 240));
                    fcs.setLineWidth(0.5f);
                    fcs.moveTo(margin, footerY + 12);
                    fcs.lineTo(PDRectangle.A4.getWidth() - margin, footerY + 12);
                    fcs.stroke();

                    String left = sanitizeForFont(footerLeft, regular);
                    if (left.length() > 95) left = left.substring(0, 92) + "...";
                    fcs.beginText();
                    fcs.setFont(regular, 8f);
                    fcs.setNonStrokingColor(new Color(100, 116, 139));
                    fcs.newLineAtOffset(margin, footerY);
                    fcs.showText(left);
                    fcs.endText();

                    String right = "Page " + (i + 1) + " of " + total;
                    float rw = measureWidth(regular, right, 8f);
                    fcs.beginText();
                    fcs.setFont(regular, 8f);
                    fcs.setNonStrokingColor(new Color(100, 116, 139));
                    fcs.newLineAtOffset(PDRectangle.A4.getWidth() - margin - rw, footerY);
                    fcs.showText(right);
                    fcs.endText();
                }
            }
        }
    }

    // =========================================================================
    // Apache POI 5.4.1 OOXML DOCX Generator
    // =========================================================================

    private byte[] buildTranscriptDocx(ExportMeta meta, String mode, String targetLang, String diarizationNote, List<ExportSeg> segs) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            String label = "both".equals(mode) ? "TRANSCRIPT & TRANSLATION (" + targetLang.toUpperCase() + ")"
                    : "translation".equals(mode) ? "TRANSLATED TRANSCRIPT (" + targetLang.toUpperCase() + ")"
                    : "MEETING TRANSCRIPT";
            addHeaderFooter(doc, meta.title() + " — " + label);
            addDocTitleAndMeta(doc, meta, label);

            if (diarizationNote != null && !diarizationNote.isBlank()) {
                XWPFParagraph noteP = doc.createParagraph();
                noteP.setSpacingAfter(140);
                XWPFRun r1 = noteP.createRun();
                r1.setText("Speaker Identification Note: ");
                r1.setBold(true);
                r1.setFontSize(9);
                r1.setColor("475569");
                XWPFRun r2 = noteP.createRun();
                r2.setText(diarizationNote);
                r2.setItalic(true);
                r2.setFontSize(9);
                r2.setColor("64748B");
            }

            boolean both = "both".equals(mode);
            XWPFTable table = doc.createTable(segs.size() + 1, both ? 4 : 3);
            setTableWidth100(table);

            String[] headers = both
                    ? new String[]{"Time", "Speaker", "Original Transcript", "Translation (" + targetLang + ")"}
                    : new String[]{"Time", "Speaker", "translation".equals(mode) ? "Translated Text (" + targetLang + ")" : "Transcript Text"};
            int[] widths = both ? new int[]{1400, 1600, 3100, 3100} : new int[]{1500, 1800, 5900};

            XWPFTableRow hRow = table.getRow(0);
            for (int c = 0; c < headers.length; c++) {
                XWPFTableCell cell = hRow.getCell(c);
                styleHeaderCell(cell, headers[c], widths[c]);
            }

            for (int i = 0; i < segs.size(); i++) {
                ExportSeg seg = segs.get(i);
                XWPFTableRow row = table.getRow(i + 1);
                String ts = TimeFormatUtil.formatMs(seg.startMs()) + "–" + TimeFormatUtil.formatMs(seg.endMs());
                styleBodyCell(row.getCell(0), ts, false, "475569", 9, widths[0]);
                styleBodyCell(row.getCell(1), seg.speaker() + (seg.edited() ? " (edited)" : ""), true, "1E40AF", 9, widths[1]);
                if (both) {
                    styleBodyCell(row.getCell(2), seg.original(), false, "0F172A", 10, widths[2]);
                    String tr = (seg.translated() != null && !seg.translated().isBlank()) ? seg.translated() : "[Translation unavailable]";
                    styleBodyCell(row.getCell(3), tr, false, seg.translated() != null ? "0F172A" : "B45309", 10, widths[3]);
                } else if ("translation".equals(mode)) {
                    String tr = (seg.translated() != null && !seg.translated().isBlank()) ? seg.translated() : "[Translation unavailable]";
                    styleBodyCell(row.getCell(2), tr, false, seg.translated() != null ? "0F172A" : "B45309", 10, widths[2]);
                } else {
                    styleBodyCell(row.getCell(2), seg.original(), false, "0F172A", 10, widths[2]);
                }
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private byte[] buildMinutesDocx(ExportMeta meta, MinutesDto minutes) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            addHeaderFooter(doc, meta.title() + " — Approved Meeting Minutes");
            addDocTitleAndMeta(doc, meta, "APPROVED MEETING MINUTES");

            XWPFParagraph appP = doc.createParagraph();
            appP.setSpacingBefore(80);
            appP.setSpacingAfter(120);
            String src = (minutes.isAiGenerated() && minutes.isManuallyEdited())
                    ? "AI-drafted (" + minutes.provider() + ") and manually edited"
                    : minutes.isAiGenerated() ? "AI-drafted (" + minutes.provider() + ")" : "Manually authored";
            XWPFRun ar = appP.createRun();
            ar.setText("Approval Status: Approved " + minutes.approvedAt() + "  |  Source: " + src);
            ar.setBold(true);
            ar.setFontSize(9);
            ar.setColor("166534");

            addSectionHeading(doc, "A. Meeting Summary");
            addSimpleParagraph(doc, !minutes.summary().isBlank() ? minutes.summary() : "Not specified", "0F172A");

            addSectionHeading(doc, "B. Key Discussion Points");
            if (minutes.discussionPoints().isEmpty()) {
                addSimpleParagraph(doc, "Not specified", "64748B");
            } else {
                for (DiscussionPointDto pt : minutes.discussionPoints()) {
                    XWPFParagraph p = doc.createParagraph();
                    p.setSpacingAfter(60);
                    XWPFRun t = p.createRun();
                    t.setText("• " + pt.topic() + ": ");
                    t.setBold(true);
                    t.setFontSize(10);
                    XWPFRun d = p.createRun();
                    d.setText(pt.detail() != null ? pt.detail() : "");
                    d.setFontSize(10);
                    if (pt.evidenceQuote() != null && !pt.evidenceQuote().isBlank()) {
                        addEvidenceLine(doc, pt.evidenceQuote(), pt.sourceTimestampMs());
                    }
                }
            }

            addSectionHeading(doc, "C. Decisions Made");
            if (minutes.decisions().isEmpty()) {
                addSimpleParagraph(doc, "No explicit decisions recorded.", "64748B");
            } else {
                for (DecisionItemDto d : minutes.decisions()) {
                    XWPFParagraph p = doc.createParagraph();
                    p.setSpacingAfter(60);
                    XWPFRun r = p.createRun();
                    r.setText("• " + d.decision());
                    r.setBold(true);
                    r.setFontSize(10);
                    if ("needs_review".equals(d.certainty())) {
                        XWPFRun warn = p.createRun();
                        warn.setText(" [AI interpretation — verify]");
                        warn.setItalic(true);
                        warn.setColor("B45309");
                        warn.setFontSize(9);
                    }
                    if (d.evidenceQuote() != null && !d.evidenceQuote().isBlank()) {
                        addEvidenceLine(doc, d.evidenceQuote(), d.sourceTimestampMs());
                    }
                }
            }

            addSectionHeading(doc, "D. Action Items");
            if (minutes.actionItems().isEmpty()) {
                addSimpleParagraph(doc, "No action items specified.", "64748B");
            } else {
                XWPFTable table = doc.createTable(minutes.actionItems().size() + 1, 4);
                setTableWidth100(table);
                int[] w = {4200, 1900, 1700, 1400};
                styleHeaderCell(table.getRow(0).getCell(0), "Task Description", w[0]);
                styleHeaderCell(table.getRow(0).getCell(1), "Responsible", w[1]);
                styleHeaderCell(table.getRow(0).getCell(2), "Deadline", w[2]);
                styleHeaderCell(table.getRow(0).getCell(3), "Status", w[3]);

                for (int i = 0; i < minutes.actionItems().size(); i++) {
                    ActionItemDto item = minutes.actionItems().get(i);
                    XWPFTableRow r = table.getRow(i + 1);
                    String desc = item.description()
                            + (item.evidenceQuote() != null ? "\nEvidence: \"" + item.evidenceQuote() + "\"" : "");
                    styleBodyCell(r.getCell(0), desc, false, "0F172A", 10, w[0]);
                    styleBodyCell(r.getCell(1), item.responsiblePerson() != null ? item.responsiblePerson() : "Not specified", false, "334155", 9, w[1]);
                    styleBodyCell(r.getCell(2), item.deadline() != null ? item.deadline() : "Not specified", false, "334155", 9, w[2]);
                    styleBodyCell(r.getCell(3), item.status().replace('_', ' '), false, "334155", 9, w[3]);
                }
            }

            addSectionHeading(doc, "E. Additional Notes & Open Questions");
            if (minutes.additionalNotes().isEmpty()) {
                addSimpleParagraph(doc, "Not specified", "64748B");
            } else {
                for (AdditionalNoteDto n : minutes.additionalNotes()) {
                    XWPFParagraph p = doc.createParagraph();
                    p.setSpacingAfter(60);
                    XWPFRun c = p.createRun();
                    c.setText("• [" + n.category().replace('_', ' ').toUpperCase() + "] ");
                    c.setBold(true);
                    c.setColor("475569");
                    c.setFontSize(9);
                    XWPFRun t = p.createRun();
                    t.setText(n.note());
                    t.setFontSize(10);
                }
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static void addHeaderFooter(XWPFDocument doc, String headerText) {
        CTSectPr sectPr = doc.getDocument().getBody().addNewSectPr();
        XWPFHeaderFooterPolicy policy = new XWPFHeaderFooterPolicy(doc, sectPr);
        XWPFHeader header = policy.createHeader(XWPFHeaderFooterPolicy.DEFAULT);
        XWPFParagraph hp = header.createParagraph();
        hp.setAlignment(ParagraphAlignment.RIGHT);
        XWPFRun hr = hp.createRun();
        hr.setText(headerText);
        hr.setFontSize(8);
        hr.setColor("64748B");

        XWPFFooter footer = policy.createFooter(XWPFHeaderFooterPolicy.DEFAULT);
        XWPFParagraph fp = footer.createParagraph();
        fp.setAlignment(ParagraphAlignment.CENTER);
        XWPFRun r0 = fp.createRun();
        r0.setText("MeetScribe — Listen. Understand. Document.   |   ");
        r0.setFontSize(8);
        r0.setColor("64748B");
        XWPFRun r1 = fp.createRun();
        r1.setText("Page ");
        r1.setFontSize(8);
        r1.setColor("64748B");
        fp.getCTP().addNewFldSimple().setInstr("PAGE");
        XWPFRun r2 = fp.createRun();
        r2.setText(" of ");
        r2.setFontSize(8);
        r2.setColor("64748B");
        fp.getCTP().addNewFldSimple().setInstr("NUMPAGES");
    }

    private static void addDocTitleAndMeta(XWPFDocument doc, ExportMeta meta, String label) {
        XWPFParagraph lp = doc.createParagraph();
        lp.setSpacingAfter(40);
        XWPFRun lr = lp.createRun();
        lr.setText(label);
        lr.setBold(true);
        lr.setFontSize(9);
        lr.setColor("2563EB");

        XWPFParagraph tp = doc.createParagraph();
        tp.setSpacingAfter(140);
        XWPFRun tr = tp.createRun();
        tr.setText(meta.title());
        tr.setBold(true);
        tr.setFontSize(18);
        tr.setColor("0F172A");

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"Date", meta.date() != null ? meta.date() : "Not specified"});
        rows.add(new String[]{"Participants", meta.participants().isEmpty() ? "Not specified" : String.join(", ", meta.participants())});
        rows.add(new String[]{"Original Language", meta.language() != null ? meta.language() : "Not specified"});
        rows.add(new String[]{"Duration", TimeFormatUtil.formatDurationSeconds(meta.duration())});
        if (meta.description() != null && !meta.description().isBlank()) {
            rows.add(new String[]{"Description", meta.description()});
        }

        XWPFTable metaTable = doc.createTable(rows.size(), 2);
        setTableWidth100(metaTable);
        for (int i = 0; i < rows.size(); i++) {
            XWPFTableCell c0 = metaTable.getRow(i).getCell(0);
            c0.setColor("F1F5F9");
            styleBodyCell(c0, rows.get(i)[0], true, "334155", 9, 2500);
            styleBodyCell(metaTable.getRow(i).getCell(1), rows.get(i)[1], false, "0F172A", 9, 6700);
        }
        XWPFParagraph spacer = doc.createParagraph();
        spacer.setSpacingAfter(100);
    }

    private static void addSectionHeading(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(220);
        p.setSpacingAfter(80);
        p.setBorderBottom(Borders.SINGLE);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(12);
        r.setColor("0F172A");
    }

    private static void addSimpleParagraph(XWPFDocument doc, String text, String colorHex) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingAfter(100);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setFontSize(10);
        r.setColor(colorHex);
    }

    private static void addEvidenceLine(XWPFDocument doc, String quote, Long tsMs) {
        XWPFParagraph ep = doc.createParagraph();
        ep.setIndentationLeft(360);
        ep.setSpacingAfter(80);
        XWPFRun er = ep.createRun();
        String ts = tsMs != null ? " [" + TimeFormatUtil.formatMs(tsMs) + "]" : "";
        er.setText("Evidence" + ts + ": \"" + quote + "\"");
        er.setItalic(true);
        er.setFontSize(8);
        er.setColor("64748B");
    }

    private static void setTableWidth100(XWPFTable table) {
        CTTblPr tblPr = table.getCTTbl().getTblPr();
        CTTblWidth width = tblPr.isSetTblW() ? tblPr.getTblW() : tblPr.addNewTblW();
        width.setType(STTblWidth.PCT);
        width.setW(BigInteger.valueOf(5000));
    }

    private static void styleHeaderCell(XWPFTableCell cell, String text, int widthTwips) {
        cell.setColor("1E293B");
        setCellWidth(cell, widthTwips);
        XWPFParagraph p = cell.getParagraphs().get(0);
        p.setSpacingBefore(40);
        p.setSpacingAfter(40);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setColor("FFFFFF");
        r.setFontSize(9);
    }

    private static void styleBodyCell(XWPFTableCell cell, String text, boolean bold, String colorHex, int fontSize, int widthTwips) {
        setCellWidth(cell, widthTwips);
        XWPFParagraph p = cell.getParagraphs().get(0);
        p.setSpacingBefore(40);
        p.setSpacingAfter(40);
        String[] lines = (text == null ? "" : text).split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            XWPFRun r = p.createRun();
            r.setText(lines[i]);
            r.setBold(bold);
            r.setColor(colorHex);
            r.setFontSize(fontSize);
            if (i < lines.length - 1) r.addBreak();
        }
    }

    private static void setCellWidth(XWPFTableCell cell, int widthTwips) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTTblWidth w = tcPr.isSetTcW() ? tcPr.getTcW() : tcPr.addNewTcW();
        w.setType(STTblWidth.DXA);
        w.setW(BigInteger.valueOf(widthTwips));
    }
}
