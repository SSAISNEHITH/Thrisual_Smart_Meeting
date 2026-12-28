package com.example.meetingminutes.services;

import com.example.meetingminutes.model.Enums.DiarizationStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Normalizes real audio-based speaker diarization output from speech-to-text providers.
 * Never invents speakers and never assumes speaker identity from participant names.
 */
@Service
public class SpeakerIdentificationService {

    public record RawSegment(String providerSpeakerId, long startMs, long endMs, String text, Double confidence, Double speakerConfidence) {}
    public record NormalizedSpeaker(String rawLabel, String displayName) {}
    public record NormalizedSegment(String speakerRawLabel, long startMs, long endMs, String text, Double confidence) {}
    public record DiarizationResult(
            DiarizationStatus status,
            String note,
            List<NormalizedSpeaker> speakers,
            List<NormalizedSegment> segments
    ) {}

    public DiarizationResult normalize(
            String providerPrefix,
            List<RawSegment> rawSegments,
            boolean providerSupportsDiarization,
            boolean isMultimodalEstimate,
            String providerNoteOverride
    ) {
        Map<String, String> rawToDisplay = new LinkedHashMap<>();
        List<NormalizedSpeaker> speakers = new ArrayList<>();
        List<NormalizedSegment> segments = new ArrayList<>();
        boolean sawSpeaker = false;
        boolean sawLowConfidence = false;

        for (RawSegment seg : rawSegments) {
            if (seg.text() == null || seg.text().isBlank()) continue;

            if (seg.speakerConfidence() != null && seg.speakerConfidence() < 0.6) {
                sawLowConfidence = true;
            }

            String mappedRaw = null;
            if (seg.providerSpeakerId() != null && !seg.providerSpeakerId().isBlank()) {
                sawSpeaker = true;
                String key = providerPrefix + "_" + seg.providerSpeakerId().trim().toLowerCase().replaceAll("\\s+", "_");
                if (key.length() > 100) key = key.substring(0, 100);
                if (!rawToDisplay.containsKey(key)) {
                    String display = "Speaker " + (speakers.size() + 1);
                    rawToDisplay.put(key, display);
                    speakers.add(new NormalizedSpeaker(key, display));
                }
                mappedRaw = key;
            }

            long start = Math.max(0L, seg.startMs());
            long end = Math.max(start, seg.endMs());
            segments.add(new NormalizedSegment(mappedRaw, start, end, seg.text().trim(), seg.confidence()));
        }

        DiarizationStatus status;
        String note;
        if (!providerSupportsDiarization) {
            status = DiarizationStatus.unavailable;
            note = providerNoteOverride != null ? providerNoteOverride
                    : "The configured transcription model does not provide audio-based speaker diarization.";
        } else if (!sawSpeaker) {
            status = DiarizationStatus.unavailable;
            note = providerNoteOverride != null ? providerNoteOverride
                    : "No distinct speaker labels were detected in this recording.";
        } else if (isMultimodalEstimate || sawLowConfidence) {
            status = DiarizationStatus.uncertain;
            note = providerNoteOverride != null ? providerNoteOverride
                    : "Speaker labels were estimated automatically and some assignments may be uncertain. Verify against the audio before renaming speakers.";
        } else {
            status = DiarizationStatus.available;
            note = providerNoteOverride != null ? providerNoteOverride
                    : "Speakers were separated from audio features. Automated diarization is not guaranteed to be 100% accurate — verify and rename speakers using participant names as needed.";
        }

        return new DiarizationResult(status, note, speakers, segments);
    }
}
