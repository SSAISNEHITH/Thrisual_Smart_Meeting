# MeetScribe — AI-Powered Meeting Intelligence Platform

> **Listen. Understand. Document.** MeetScribe records conversations, converts speech into text, identifies speakers when supported, translates transcripts side by side, generates structured meeting minutes, extracts decisions and action items, and organizes meeting information.

A complete **Java 21 + Spring Boot 3.5 + MySQL 8 + Maven + HTML5/CSS3/Vanilla JavaScript** web application for recording/uploading meeting audio, transcribing speech via real external AI providers, identifying speakers when supported, translating transcripts side by side, drafting evidence-grounded meeting minutes, and exporting formatted PDF and DOCX documents.

> **Strict Accuracy & Privacy Guarantees:**
> - **No fake AI output or hardcoded sample data.** If no AI provider API key is configured, AI endpoints honestly return HTTP `503 AI_PROVIDER_NOT_CONFIGURED` while manual entry, editing, recording, playback, and PDF/DOCX export continue to work.
> - **Private audio storage.** Uploaded/recorded audio is stored outside `src/main/resources/static/` under random UUID filenames and streamed only to the authenticated workspace owner with HTTP `Range` support and `Cache-Control: private, no-store`.
> - **Human review required.** Fresh AI transcripts never silently overwrite manual edits (`409 MANUAL_EDITS_EXIST`). Meeting minutes cannot be exported until explicitly reviewed and approved (`409 MINUTES_NOT_APPROVED`).

---

## Project Architecture

```text
src/main/java/com/example/meetingminutes/
├── MeetingMinutesApplication.java
├── config/          # AppProperties, AsyncConfig, RateLimitFilter, SecurityConfig, StartupRecoveryRunner
├── controller/      # REST API controllers (Health, Auth, Capabilities, Meeting, Audio, Transcript, Translation, Minutes, Export)
├── dao/             # MeetingSummaryDao (parameterized EntityManager queries & dashboard aggregates)
├── dto/             # Immutable Java 21 record DTOs with Jakarta Bean Validation
├── exception/       # ApiException, ProviderNotConfiguredException, ResourceNotFoundException, GlobalExceptionHandler
├── model/           # JPA entities (User, Meeting, Participant, AudioRecording, ProcessingJob, Transcript, Speaker,
│                    #   TranscriptSegment, TranscriptRevision, Translation, TranslationSegment, MeetingMinutes, ActionItem)
├── repository/      # Spring Data JPA repositories
├── services/        # SpeechToTextService, SpeakerIdentificationService, TranslationService, MeetingSummaryService,
│                    #   AiCapabilitiesService, TranscriptionJobService, TranscriptService, MinutesService,
│                    #   MeetingService, AuthService, AudioStorageService, DocumentExportService (PDFBox + Apache POI)
└── util/            # AudioMagicBytes, SecuritySanitizer, TimeFormatUtil

src/main/resources/
├── application.properties
├── db/migration/V1__initial_schema.sql   # Safe Flyway MySQL 8 InnoDB utf8mb4 migration (never drops data)
└── static/
    ├── css/styles.css
    ├── images/logo.svg
    ├── js/ (api.js, common.js, recorder.js, auth.js, dashboard.js, meeting.js, transcript.js, translation.js, minutes.js, export.js)
    └── index.html, dashboard.html, meeting.html, transcript.html, translation.html, minutes.html, export.html
```

---

## Prerequisites

- **JDK 21 LTS** (`JAVA_HOME` pointing to JDK 21)
- **Apache Maven 3.9+** (`MAVEN_HOME` pointing to Maven)
- **MySQL 8.0** running on `127.0.0.1:3306`

---

## 1. Configure MySQL 8

Connect to MySQL using your administrator account (e.g., MySQL Workbench or `mysql -u root -p`) and create the database and a dedicated least-privilege user:

```sql
CREATE DATABASE IF NOT EXISTS meeting_minutes
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'meeting_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_STRONG_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
  ON meeting_minutes.* TO 'meeting_app'@'localhost';
FLUSH PRIVILEGES;
```

Flyway runs `src/main/resources/db/migration/V1__initial_schema.sql` automatically on startup and **never drops or resets existing tables/data**.

Set the database environment variables before launching (PowerShell example):

```powershell
$env:DB_URL = "jdbc:mysql://127.0.0.1:3306/meeting_minutes?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8"
$env:DB_USERNAME = "meeting_app"
$env:DB_PASSWORD = "YOUR_STRONG_PASSWORD"
```

---

## 2. Configure External AI API Credentials (Optional for Manual Use, Required for AI Processing)

All AI keys stay strictly in **server environment variables** — never in frontend JS or `application.properties`.

| Capability | Provider | Env Variable | Notes |
|---|---|---|---|
| Speech-to-text + Diarization + Language Detection | **Deepgram** | `DEEPGRAM_API_KEY` | Recommended for dedicated acoustic speaker diarization (`nova-3`). |
| Speech-to-text + Diarization + Language Detection | **AssemblyAI** | `ASSEMBLYAI_API_KEY` | Async upload + poll workflow with `speaker_labels: true`. |
| Transcription + Translation + Minutes | **OpenAI** | `OPENAI_API_KEY` | Default `OPENAI_TRANSCRIPTION_MODEL=gpt-4o-transcribe-diarize` (max 25 MB/file). `whisper-1` disables diarization honestly. |
| Fast Single-key All-in-One (STT + Translation + Minutes) | **Groq** | `GROQ_API_KEY` | Uses `whisper-large-v3-turbo` (max 25 MB/file; no acoustic diarization — add/rename speakers manually) + `openai/gpt-oss-120b`. |
| Single-key All-in-One (STT + Translation + Minutes) | **Google Gemini** | `GEMINI_API_KEY` | Default `gemini-3.1-flash-lite`. Uses inline audio ≤18 MB and Files API (with post-job remote deletion) for larger files. Speaker labels are marked *uncertain* for human verification. |
| Translation + Minutes only | **Anthropic** | `ANTHROPIC_API_KEY` | Pair with Deepgram, AssemblyAI, OpenAI, or Gemini for transcription. |

PowerShell example (choose one or more):

```powershell
$env:DEEPGRAM_API_KEY = "your-deepgram-key"
$env:OPENAI_API_KEY = "your-openai-key"
# Optional explicit selection:
# $env:TRANSCRIPTION_PROVIDER = "deepgram"
# $env:LLM_PROVIDER = "openai"
```

> **Privacy Notice:** When you trigger AI transcription, translation, or minutes generation, the audio file or transcript text is sent over HTTPS to the configured third-party AI provider. Review each provider's data retention policy for confidential meetings.

### Multilingual PDF Export Font (Optional on Linux)
On Windows, Apache PDFBox auto-detects `C:\Windows\Fonts\arial.ttf` / `segoeui.ttf`. On Linux servers or for scripts not covered by system Arial (e.g., Devanagari/Tamil/Telugu/CJK/Arabic), install Noto Sans TTF fonts and set:

```powershell
$env:APP_PDF_FONT_PATH = "/path/to/NotoSans-Regular.ttf"
$env:APP_PDF_FONT_BOLD_PATH = "/path/to/NotoSans-Bold.ttf"
```

---

## 3. Build, Test, and Run

```powershell
# Run isolated automated tests (H2 MySQL-mode; does not modify your MySQL database)
& "$env:MAVEN_HOME\bin\mvn.cmd" test

# Build executable JAR
& "$env:MAVEN_HOME\bin\mvn.cmd" clean package -DskipTests

# Run Spring Boot server
& "$env:MAVEN_HOME\bin\mvn.cmd" spring-boot:run
# Or run the packaged JAR:
# & "$env:JAVA_HOME\bin\java.exe" -jar target/meeting-minutes-1.0.0.jar
```

By default the server binds to `http://127.0.0.1:8080`.

---

## 4. Open in Browser & First-Time Setup

1. Open `http://127.0.0.1:8080` in Chrome, Edge, or Firefox (required for `MediaRecorder` microphone access on `localhost` / HTTPS).
2. Because this is a private single-owner workspace with **no hardcoded passwords**, you will be prompted to **Create Owner Account** (minimum 10-character password, hashed with BCrypt strength 12).
3. Once registered, open signup is automatically locked (`403 REGISTRATION_CLOSED`).

---

## 5. Testing Checklist

1. **Dashboard (`dashboard.html`)**: Confirm empty state with 0 meetings; verify statistics match MySQL records.
2. **Meeting Setup & Recording (`meeting.html`)**: Create a meeting with title, date, participants, and description. Confirm participant consent, then start, pause, resume, and stop audio recording (auto-compressed in real time to 32 kbps mono Opus/WebM, ~14 MB/hour; test denying mic permission too). Use **`Stop & Generate All`**, **`Upload & Generate Everything`**, or **`Generate All`** to run transcription, optional translation, and draft minutes in one click with live stage polling and instant PDF/DOCX downloads. Try uploading an invalid `.txt`/`.exe` renamed to `.wav` and confirm rejection.
3. **Transcript Review (`transcript.html`)**: Click **Generate Transcript** (confirm `503` guidance if unconfigured, or real transcript + timestamps + diarization status if configured). Test audio seeking by clicking a timestamp, adding a segment manually, editing text (original preserved), renaming a speaker, deleting/restoring a segment, and viewing **Revision History**.
4. **Translation (`translation.html`)**: Choose a target language, run **Translate Transcript** (or enter manual translations), verify original text stays intact side by side, and edit individual translations.
5. **Meeting Minutes (`minutes.html`)**: Click **Generate Minutes (AI)** (or compose manually), confirm absent owners/deadlines display `"Not specified"`, edit sections, manage action item status, and click **Review & Approve**.
6. **Document Export (`export.html`)**: Confirm minutes export is blocked until approved. Download Transcript PDF & DOCX (original, translation, both) and Approved Minutes PDF & DOCX, and open them to inspect headings, timestamps, speakers, multilingual characters, and `Page X of Y` footers.
7. **Deletion**: Delete a test meeting from the Dashboard and verify MySQL records and the stored file in `./data/audio/` are removed.

---

## Production Deployment & Backup Recommendations

- Terminate **HTTPS** via Nginx, Caddy, or a cloud load balancer (required for remote browser `MediaRecorder` microphone access and secure session cookies).
- Set `APP_COOKIE_SECURE=true`, `APP_ALLOWED_ORIGINS=https://your-domain.example`, and `SERVER_ADDRESS=127.0.0.1` behind the reverse proxy.
- Store `./data/audio` on an encrypted disk volume outside any web root.
- **Database backup:** schedule nightly `mysqldump --single-transaction --routines --triggers meeting_minutes > backup_YYYYMMDD.sql` encrypted at rest.
- **Audio backup:** synchronize `./data/audio` with encrypted object storage or snapshot backups on the same schedule as MySQL backups so metadata and files stay consistent.
- **Recovery test:** periodically restore both the SQL dump and audio directory into an isolated staging environment and verify playback and export.
