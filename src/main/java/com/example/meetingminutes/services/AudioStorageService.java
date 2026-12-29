package com.example.meetingminutes.services;

import com.example.meetingminutes.config.AppProperties;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.exception.ResourceNotFoundException;
import com.example.meetingminutes.model.AudioRecordingEntity;
import com.example.meetingminutes.model.Enums.AudioSource;
import com.example.meetingminutes.model.Enums.JobStatus;
import com.example.meetingminutes.model.Enums.MeetingStatus;
import com.example.meetingminutes.model.MeetingEntity;
import com.example.meetingminutes.repository.AudioRecordingRepository;
import com.example.meetingminutes.repository.MeetingRepository;
import com.example.meetingminutes.repository.ProcessingJobRepository;
import com.example.meetingminutes.repository.TranscriptRepository;
import com.example.meetingminutes.util.AudioMagicBytes;
import com.example.meetingminutes.util.SecuritySanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Secure private audio storage outside classpath:/static/.
 * Validates magic bytes, enforces UUID filenames and path containment, and streams with HTTP Range support.
 */
@Service
public class AudioStorageService {

    private static final Logger log = LoggerFactory.getLogger(AudioStorageService.class);

    private final Path baseDir;
    private final AppProperties properties;
    private final MeetingRepository meetingRepo;
    private final AudioRecordingRepository audioRepo;
    private final ProcessingJobRepository jobRepo;
    private final TranscriptRepository transcriptRepo;

    public AudioStorageService(
            AppProperties properties,
            MeetingRepository meetingRepo,
            AudioRecordingRepository audioRepo,
            ProcessingJobRepository jobRepo,
            TranscriptRepository transcriptRepo
    ) {
        this.properties = properties;
        this.baseDir = Path.of(properties.getAudioStorageDir()).toAbsolutePath().normalize();
        this.meetingRepo = meetingRepo;
        this.audioRepo = audioRepo;
        this.jobRepo = jobRepo;
        this.transcriptRepo = transcriptRepo;
        try {
            Files.createDirectories(this.baseDir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot initialize private audio storage directory.", e);
        }
    }

    @Transactional
    public AudioRecordingEntity storeUpload(
            String meetingId, String ownerId, MultipartFile file, String sourceRaw, Double clientDurationSeconds
    ) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AUDIO_MISSING", "No audio file was provided or the file is empty.");
        }
        MeetingEntity meeting = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));

        Path tempPath = baseDir.resolve("tmp-" + UUID.randomUUID() + ".bin");
        Path finalPath = null;
        try {
            Files.createDirectories(baseDir);
            file.transferTo(tempPath);

            String origName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "recording.audio";
            AudioMagicBytes.DetectionResult detected = AudioMagicBytes.validateFile(
                    tempPath, origName, properties.getMaxAudioBytes());
            if (!detected.valid()) {
                deleteQuietly(tempPath);
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AUDIO_FILE", detected.error());
            }

            String sha256 = computeSha256(tempPath);
            long sizeBytes = Files.size(tempPath);
            String storageKey = UUID.randomUUID() + detected.extension();
            finalPath = SecuritySanitizer.resolveContainedPath(baseDir, storageKey);
            Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING);

            Double duration = detected.wavDurationSeconds();
            if (duration == null && clientDurationSeconds != null
                    && Double.isFinite(clientDurationSeconds)
                    && clientDurationSeconds > 0 && clientDurationSeconds < 86400 * 7) {
                duration = Math.round(clientDurationSeconds * 100.0) / 100.0;
            }

            AudioSource source = "recorded".equalsIgnoreCase(sourceRaw) ? AudioSource.recorded : AudioSource.uploaded;
            String safeDisplayName = SecuritySanitizer.sanitizeFilename(origName, "recording" + detected.extension());
            String now = Instant.now().toString();

            AudioRecordingEntity entity = new AudioRecordingEntity();
            entity.setId(UUID.randomUUID().toString());
            entity.setMeeting(meeting);
            entity.setStorageKey(storageKey);
            entity.setOriginalFilename(safeDisplayName);
            entity.setMimeType(detected.mimeType());
            entity.setFileSizeBytes(sizeBytes);
            entity.setDurationSeconds(duration);
            entity.setSource(source);
            entity.setSha256Hash(sha256);
            entity.setCreatedAt(now);
            audioRepo.save(entity);

            if (meeting.getStatus() == MeetingStatus.draft || meeting.getStatus() == MeetingStatus.failed) {
                meeting.setStatus(MeetingStatus.audio_ready);
            }
            if (duration != null && meeting.getDurationSeconds() == null) {
                meeting.setDurationSeconds(duration);
            }
            meeting.setUpdatedAt(now);
            meetingRepo.save(meeting);

            return entity;
        } catch (ApiException e) {
            deleteQuietly(tempPath);
            if (finalPath != null) deleteQuietly(finalPath);
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempPath);
            if (finalPath != null) deleteQuietly(finalPath);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to store audio file safely.");
        }
    }

    public byte[] readBytes(String storageKey) {
        try {
            Path p = SecuritySanitizer.resolveContainedPath(baseDir, storageKey);
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "AUDIO_FILE_MISSING", "Stored audio file could not be read.");
        }
    }

    @Transactional(readOnly = true)
    public ResponseEntity<StreamingResponseBody> streamPrivateAudio(
            String meetingId, String audioId, String ownerId, String rangeHeader
    ) {
        meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        AudioRecordingEntity audio = audioRepo.findByIdAndMeetingId(audioId, meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("AUDIO_NOT_FOUND", "Audio recording not found."));

        Path filePath = SecuritySanitizer.resolveContainedPath(baseDir, audio.getStorageKey());
        if (!Files.isReadable(filePath)) {
            throw new ResourceNotFoundException("AUDIO_FILE_MISSING", "Audio file is no longer available on disk.");
        }

        long total;
        try {
            total = Files.size(filePath);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Unable to access audio file.");
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(audio.getMimeType()));
        headers.set("Accept-Ranges", "bytes");
        headers.set("Cache-Control", "private, no-store, max-age=0");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Disposition", SecuritySanitizer.buildContentDisposition(audio.getOriginalFilename(), "inline"));

        long start = 0;
        long end = total - 1;
        boolean isPartial = false;

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            String spec = rangeHeader.substring(6).trim();
            int dash = spec.indexOf('-');
            if (dash < 0) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header("Content-Range", "bytes */" + total).build();
            }
            try {
                String startStr = spec.substring(0, dash).trim();
                String endStr = spec.substring(dash + 1).trim();
                start = startStr.isEmpty() ? 0 : Long.parseLong(startStr);
                end = endStr.isEmpty() ? total - 1 : Math.min(Long.parseLong(endStr), total - 1);
            } catch (NumberFormatException e) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header("Content-Range", "bytes */" + total).build();
            }
            if (start < 0 || start > end || start >= total) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header("Content-Range", "bytes */" + total).build();
            }
            isPartial = true;
            headers.set("Content-Range", "bytes " + start + "-" + end + "/" + total);
        }

        final long finalStart = start;
        final long contentLength = end - start + 1;
        headers.setContentLength(contentLength);

        StreamingResponseBody body = out -> {
            try (InputStream in = Files.newInputStream(filePath)) {
                if (finalStart > 0) {
                    long skipped = 0;
                    while (skipped < finalStart) {
                        long n = in.skip(finalStart - skipped);
                        if (n <= 0) break;
                        skipped += n;
                    }
                }
                byte[] buf = new byte[16384];
                long remaining = contentLength;
                while (remaining > 0) {
                    int read = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                    if (read == -1) break;
                    try {
                        out.write(buf, 0, read);
                    } catch (IOException clientAbort) {
                        // Browser commonly cancels HTTP Range streams when seeking or refreshing tabs
                        log.debug("Audio stream closed early by client: {}", clientAbort.getMessage());
                        return;
                    }
                    remaining -= read;
                }
            }
        };

        return ResponseEntity.status(isPartial ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
                .headers(headers)
                .body(body);
    }

    @Transactional
    public boolean deleteAudio(String meetingId, String audioId, String ownerId) {
        MeetingEntity meeting = meetingRepo.findByIdAndOwnerId(meetingId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("MEETING_NOT_FOUND", "Meeting not found."));
        AudioRecordingEntity audio = audioRepo.findByIdAndMeetingId(audioId, meetingId)
                .orElseThrow(() -> new ResourceNotFoundException("AUDIO_NOT_FOUND", "Audio recording not found."));

        if (jobRepo.existsByMeetingIdAndStatusIn(meetingId, List.of(JobStatus.queued, JobStatus.processing))) {
            throw new ApiException(HttpStatus.CONFLICT, "JOB_IN_PROGRESS",
                    "Cannot delete audio while processing is running.");
        }

        String storageKey = audio.getStorageKey();
        audioRepo.delete(audio);
        boolean removed = deleteByKey(storageKey);

        if (audioRepo.countByMeetingId(meetingId) == 0 && !transcriptRepo.existsByMeetingId(meetingId)) {
            meeting.setStatus(MeetingStatus.draft);
            meeting.setUpdatedAt(Instant.now().toString());
            meetingRepo.save(meeting);
        }
        return removed;
    }

    public boolean deleteByKey(String storageKey) {
        try {
            Path target = SecuritySanitizer.resolveContainedPath(baseDir, storageKey);
            return Files.deleteIfExists(target);
        } catch (Exception e) {
            return false;
        }
    }

    public int cleanupStaleTempFiles(int maxAgeHours) {
        if (maxAgeHours <= 0) return 0;
        long cutoff = System.currentTimeMillis() - maxAgeHours * 3600_000L;
        int removed = 0;
        try (Stream<Path> stream = Files.list(baseDir)) {
            for (Path p : stream.toList()) {
                String name = p.getFileName().toString();
                if (name.startsWith("tmp-") && Files.isRegularFile(p) && Files.getLastModifiedTime(p).toMillis() < cutoff) {
                    if (Files.deleteIfExists(p)) removed++;
                }
            }
        } catch (IOException ignored) {
            // Non-fatal startup maintenance
        }
        return removed;
    }

    private void deleteQuietly(Path path) {
        try {
            if (path != null && path.toAbsolutePath().normalize().startsWith(baseDir)) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // Ignore cleanup failure
        }
    }

    private static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file);
                 DigestInputStream din = new DigestInputStream(in, md)) {
                din.readAllBytes();
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IOException("SHA-256 computation failed", e);
        }
    }
}
