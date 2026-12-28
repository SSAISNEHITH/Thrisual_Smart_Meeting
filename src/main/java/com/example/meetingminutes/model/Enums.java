package com.example.meetingminutes.model;

public final class Enums {

    private Enums() {}

    public enum MeetingStatus {
        draft, audio_ready, transcribing, transcribed, failed
    }

    public enum AudioSource {
        recorded, uploaded
    }

    public enum JobType {
        transcription, translation, minutes
    }

    public enum JobStatus {
        queued, processing, completed, failed
    }

    public enum DiarizationStatus {
        available, uncertain, unavailable
    }

    public enum RevisionAction {
        ai_generated,
        segment_edited,
        segment_added,
        segment_deleted,
        segment_restored,
        speaker_renamed,
        language_updated
    }

    public enum TranslationStatus {
        completed, partial, failed, manual
    }

    public enum TranslationSegmentStatus {
        translated, failed, uncertain, manual
    }

    public enum ActionItemStatus {
        pending, in_progress, completed
    }
}
