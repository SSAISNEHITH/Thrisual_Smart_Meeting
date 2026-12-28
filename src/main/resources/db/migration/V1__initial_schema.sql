-- Safe, idempotent initial MySQL 8 schema (InnoDB + utf8mb4_unicode_ci for full multilingual support).
-- Never drops or resets existing tables or records.

CREATE TABLE IF NOT EXISTS users (
    id VARCHAR(36) NOT NULL,
    email VARCHAR(254) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS meetings (
    id VARCHAR(36) NOT NULL,
    owner_user_id VARCHAR(36) NOT NULL,
    title VARCHAR(160) NOT NULL,
    meeting_date VARCHAR(10) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    original_language VARCHAR(24) NULL,
    duration_seconds DOUBLE NULL,
    idempotency_key VARCHAR(120) NULL,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_meetings_idempotency UNIQUE (idempotency_key),
    CONSTRAINT fk_meetings_owner FOREIGN KEY (owner_user_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_meetings_owner_date (owner_user_id, meeting_date, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS participants (
    id VARCHAR(36) NOT NULL,
    meeting_id VARCHAR(36) NOT NULL,
    name VARCHAR(100) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_participants_meeting FOREIGN KEY (meeting_id) REFERENCES meetings (id) ON DELETE CASCADE,
    INDEX idx_participants_meeting (meeting_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS audio_recordings (
    id VARCHAR(36) NOT NULL,
    meeting_id VARCHAR(36) NOT NULL,
    storage_key VARCHAR(120) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    mime_type VARCHAR(100) NOT NULL,
    file_size_bytes BIGINT NOT NULL,
    duration_seconds DOUBLE NULL,
    source VARCHAR(20) NOT NULL,
    sha256_hash VARCHAR(64) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_audio_storage_key UNIQUE (storage_key),
    CONSTRAINT fk_audio_meeting FOREIGN KEY (meeting_id) REFERENCES meetings (id) ON DELETE CASCADE,
    INDEX idx_audio_meeting (meeting_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS processing_jobs (
    id VARCHAR(36) NOT NULL,
    meeting_id VARCHAR(36) NOT NULL,
    job_type VARCHAR(24) NOT NULL,
    target_language VARCHAR(24) NULL,
    provider VARCHAR(40) NOT NULL,
    status VARCHAR(24) NOT NULL,
    progress_stage VARCHAR(80) NOT NULL,
    error_code VARCHAR(80) NULL,
    error_message TEXT NULL,
    external_job_id VARCHAR(160) NULL,
    attempts INT NOT NULL DEFAULT 1,
    created_at VARCHAR(40) NOT NULL,
    started_at VARCHAR(40) NULL,
    completed_at VARCHAR(40) NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_jobs_meeting FOREIGN KEY (meeting_id) REFERENCES meetings (id) ON DELETE CASCADE,
    INDEX idx_jobs_meeting_type (meeting_id, job_type, created_at),
    INDEX idx_jobs_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS transcripts (
    id VARCHAR(36) NOT NULL,
    meeting_id VARCHAR(36) NOT NULL,
    audio_recording_id VARCHAR(36) NULL,
    provider VARCHAR(40) NOT NULL,
    model VARCHAR(100) NOT NULL,
    detected_language VARCHAR(24) NULL,
    language_confidence DOUBLE NULL,
    diarization_status VARCHAR(20) NOT NULL,
    diarization_note TEXT NULL,
    duration_seconds DOUBLE NULL,
    revision_number INT NOT NULL DEFAULT 1,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transcripts_meeting UNIQUE (meeting_id),
    CONSTRAINT fk_transcripts_meeting FOREIGN KEY (meeting_id) REFERENCES meetings (id) ON DELETE CASCADE,
    CONSTRAINT fk_transcripts_audio FOREIGN KEY (audio_recording_id) REFERENCES audio_recordings (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS speakers (
    id VARCHAR(36) NOT NULL,
    transcript_id VARCHAR(36) NOT NULL,
    raw_label VARCHAR(100) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    manually_renamed TINYINT(1) NOT NULL DEFAULT 0,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_speakers_transcript_raw UNIQUE (transcript_id, raw_label),
    CONSTRAINT fk_speakers_transcript FOREIGN KEY (transcript_id) REFERENCES transcripts (id) ON DELETE CASCADE,
    INDEX idx_speakers_transcript (transcript_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS transcript_segments (
    id VARCHAR(36) NOT NULL,
    transcript_id VARCHAR(36) NOT NULL,
    speaker_id VARCHAR(36) NULL,
    segment_index INT NOT NULL,
    start_ms BIGINT NOT NULL,
    end_ms BIGINT NOT NULL,
    original_text LONGTEXT NOT NULL,
    text LONGTEXT NOT NULL,
    confidence DOUBLE NULL,
    manually_edited TINYINT(1) NOT NULL DEFAULT 0,
    manual_addition TINYINT(1) NOT NULL DEFAULT 0,
    deleted TINYINT(1) NOT NULL DEFAULT 0,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_segments_transcript FOREIGN KEY (transcript_id) REFERENCES transcripts (id) ON DELETE CASCADE,
    CONSTRAINT fk_segments_speaker FOREIGN KEY (speaker_id) REFERENCES speakers (id) ON DELETE SET NULL,
    INDEX idx_segments_transcript_order (transcript_id, start_ms, segment_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS transcript_revisions (
    id VARCHAR(36) NOT NULL,
    transcript_id VARCHAR(36) NOT NULL,
    segment_id VARCHAR(36) NULL,
    action VARCHAR(40) NOT NULL,
    previous_text LONGTEXT NULL,
    new_text LONGTEXT NULL,
    metadata_json TEXT NULL,
    created_by_user_id VARCHAR(36) NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_revisions_transcript FOREIGN KEY (transcript_id) REFERENCES transcripts (id) ON DELETE CASCADE,
    CONSTRAINT fk_revisions_user FOREIGN KEY (created_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_revisions_transcript (transcript_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS translations (
    id VARCHAR(36) NOT NULL,
    transcript_id VARCHAR(36) NOT NULL,
    target_language VARCHAR(24) NOT NULL,
    source_language VARCHAR(24) NULL,
    provider VARCHAR(40) NOT NULL,
    model VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL,
    warning_note TEXT NULL,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_translations_tx_lang UNIQUE (transcript_id, target_language),
    CONSTRAINT fk_translations_transcript FOREIGN KEY (transcript_id) REFERENCES transcripts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS translation_segments (
    id VARCHAR(36) NOT NULL,
    translation_id VARCHAR(36) NOT NULL,
    transcript_segment_id VARCHAR(36) NOT NULL,
    translated_text LONGTEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    error_note TEXT NULL,
    manually_edited TINYINT(1) NOT NULL DEFAULT 0,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_trans_seg_unique UNIQUE (translation_id, transcript_segment_id),
    CONSTRAINT fk_trans_seg_translation FOREIGN KEY (translation_id) REFERENCES translations (id) ON DELETE CASCADE,
    CONSTRAINT fk_trans_seg_segment FOREIGN KEY (transcript_segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE,
    INDEX idx_trans_seg_translation (translation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS meeting_minutes (
    id VARCHAR(36) NOT NULL,
    meeting_id VARCHAR(36) NOT NULL,
    transcript_id VARCHAR(36) NULL,
    provider VARCHAR(40) NOT NULL,
    model VARCHAR(100) NOT NULL,
    original_language VARCHAR(24) NULL,
    duration_seconds DOUBLE NULL,
    summary LONGTEXT NOT NULL,
    discussion_points_json LONGTEXT NOT NULL,
    decisions_json LONGTEXT NOT NULL,
    additional_notes_json LONGTEXT NOT NULL,
    ai_generated TINYINT(1) NOT NULL DEFAULT 0,
    manually_edited TINYINT(1) NOT NULL DEFAULT 0,
    approved_at VARCHAR(40) NULL,
    approved_by_user_id VARCHAR(36) NULL,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_minutes_meeting UNIQUE (meeting_id),
    CONSTRAINT fk_minutes_meeting FOREIGN KEY (meeting_id) REFERENCES meetings (id) ON DELETE CASCADE,
    CONSTRAINT fk_minutes_transcript FOREIGN KEY (transcript_id) REFERENCES transcripts (id) ON DELETE SET NULL,
    CONSTRAINT fk_minutes_approver FOREIGN KEY (approved_by_user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS action_items (
    id VARCHAR(36) NOT NULL,
    minutes_id VARCHAR(36) NOT NULL,
    description TEXT NOT NULL,
    responsible_person VARCHAR(120) NULL,
    deadline VARCHAR(120) NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'pending',
    evidence_quote TEXT NULL,
    source_timestamp_ms BIGINT NULL,
    ai_generated TINYINT(1) NOT NULL DEFAULT 0,
    manually_edited TINYINT(1) NOT NULL DEFAULT 0,
    sort_order INT NOT NULL DEFAULT 0,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_action_items_minutes FOREIGN KEY (minutes_id) REFERENCES meeting_minutes (id) ON DELETE CASCADE,
    INDEX idx_action_items_minutes (minutes_id, sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
