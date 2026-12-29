(async function () {
  const user = await UI.requireAuthAndRenderShell('meeting');
  if (!user) return;

  const params = new URLSearchParams(window.location.search);
  let meetingId = params.get('meetingId') || '';
  if (meetingId) UI.setActiveMeetingId(meetingId);

  const pageHeading = document.getElementById('page-heading');
  const alertBox = document.getElementById('meeting-alert');
  const form = document.getElementById('meeting-form');
  const titleInput = document.getElementById('m-title');
  const dateInput = document.getElementById('m-date');
  const descInput = document.getElementById('m-description');
  const partInput = document.getElementById('m-participant-input');
  const addPartBtn = document.getElementById('add-participant-btn');
  const partsList = document.getElementById('participants-list');
  const saveBtn = document.getElementById('save-meeting-btn');
  const saveHint = document.getElementById('save-hint');
  const statusBadgeMount = document.getElementById('meeting-status-badge');
  const audioSection = document.getElementById('audio-section');
  const audioList = document.getElementById('audio-list');
  const langHintSelect = document.getElementById('tx-language-hint');
  const targetLangSelect = document.getElementById('pipeline-target-lang');
  const startPipelineBtn = document.getElementById('start-pipeline-btn');
  const startTxBtn = document.getElementById('start-transcribe-btn');
  const gotoTxLink = document.getElementById('goto-transcript-link');

  // Pipeline progress & downloads panel
  const pipelinePanel = document.getElementById('pipeline-results-panel');
  const pipelineElapsed = document.getElementById('pipeline-elapsed');
  const pipelineStageBadge = document.getElementById('pipeline-stage-badge');
  const pipelineStageAlert = document.getElementById('pipeline-stage-alert');
  const pipelineChips = document.getElementById('pipeline-summary-chips');
  const pipelineDownloadsBox = document.getElementById('pipeline-downloads-box');
  const pipelineTxContent = document.getElementById('pipeline-tx-content');
  const pipelineTxLang = document.getElementById('pipeline-tx-lang');
  const pipelineMinNote = document.getElementById('pipeline-min-note');
  const dlTxPdfBtn = document.getElementById('dl-tx-pdf-btn');
  const dlTxDocxBtn = document.getElementById('dl-tx-docx-btn');
  const dlMinPdfBtn = document.getElementById('dl-min-pdf-btn');
  const dlMinDocxBtn = document.getElementById('dl-min-docx-btn');
  const linkTx = document.getElementById('pipeline-link-tx');
  const linkTr = document.getElementById('pipeline-link-tr');
  const linkMin = document.getElementById('pipeline-link-min');
  const linkExport = document.getElementById('pipeline-link-export');

  // Recorder controls
  const recDot = document.getElementById('rec-dot');
  const recStatusText = document.getElementById('rec-status-text');
  const recTimer = document.getElementById('rec-timer');
  const recStartBtn = document.getElementById('rec-start-btn');
  const recPauseBtn = document.getElementById('rec-pause-btn');
  const recResumeBtn = document.getElementById('rec-resume-btn');
  const recStopRunBtn = document.getElementById('rec-stop-run-btn');
  const recStopBtn = document.getElementById('rec-stop-btn');
  const recError = document.getElementById('rec-error');
  const recPreviewBox = document.getElementById('rec-preview-box');
  const recCompressionInfo = document.getElementById('rec-compression-info');
  const recPreviewAudio = document.getElementById('rec-preview-audio');
  const recSaveRunBtn = document.getElementById('rec-save-run-btn');
  const recUploadBtn = document.getElementById('rec-upload-btn');
  const recDiscardBtn = document.getElementById('rec-discard-btn');

  // Upload controls
  const fileInput = document.getElementById('audio-file-input');
  const compressionMode = document.getElementById('upload-compression-mode');
  const compressionStatus = document.getElementById('upload-compression-status');
  const uploadRunBtn = document.getElementById('upload-run-btn');
  const uploadBtn = document.getElementById('upload-file-btn');
  const uploadError = document.getElementById('upload-error');

  let participants = [];
  let pendingRecording = null;
  let pendingPreviewUrl = null;
  let autoRunAfterStop = false;
  let pollTimer = null;
  let elapsedTimer = null;
  let activeJobStartMs = null;
  let latestPipelineStatus = null;
  let userChoseTxContent = false;
  let currentIdempotencyKey = (crypto && crypto.randomUUID) ? crypto.randomUUID() : String(Date.now()) + '-' + Math.random();
  let capabilities = null;

  dateInput.value = new Date().toISOString().slice(0, 10);
  UI.populateLanguageSelect(langHintSelect, true, '');
  UI.populateLanguageSelect(targetLangSelect, true, '');
  if (targetLangSelect.options.length > 0) {
    targetLangSelect.options[0].textContent = 'Skip translation (original language only)';
  }
  try {
    const savedTarget = localStorage.getItem('mm_pipeline_target_lang');
    if (savedTarget !== null) targetLangSelect.value = savedTarget;
  } catch { /* ignore restricted storage */ }
  targetLangSelect.addEventListener('change', () => {
    try { localStorage.setItem('mm_pipeline_target_lang', targetLangSelect.value); } catch { /* ignore */ }
  });

  function showAlert(msg) {
    alertBox.textContent = msg;
    alertBox.classList.remove('hidden');
  }

  function renderParticipants() {
    partsList.replaceChildren();
    participants.forEach((name, idx) => {
      partsList.appendChild(UI.el('span', { class: 'chip' },
        document.createTextNode(name),
        UI.el('button', {
          type: 'button', 'aria-label': `Remove ${name}`, text: '×',
          onclick: () => { participants.splice(idx, 1); renderParticipants(); },
        })
      ));
    });
  }

  function addParticipantFromInput() {
    const val = partInput.value.trim();
    if (!val) return;
    if (!participants.some((p) => p.toLowerCase() === val.toLowerCase())) {
      participants.push(val);
      renderParticipants();
    }
    partInput.value = '';
    partInput.focus();
  }

  addPartBtn.addEventListener('click', addParticipantFromInput);
  partInput.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      addParticipantFromInput();
    }
  });

  function formatStageLabel(stage) {
    if (!stage) return 'Processing…';
    if (stage === 'queued') return 'Queued — waiting for worker…';
    if (stage === 'reading_audio') return 'Reading saved audio file…';
    if (stage === 'saving_transcript') return 'Saving transcript segments to MySQL…';
    if (stage === 'generating_minutes') return 'Generating draft meeting minutes (MoM)…';
    if (stage === 'completed') return 'All steps completed.';
    if (stage === 'completed_with_warnings') return 'Completed with partial warnings.';
    if (stage === 'failed') return 'Processing failed.';
    if (stage === 'interrupted') return 'Processing was interrupted by a server restart.';
    if (stage.startsWith('translating_to_')) {
      const code = stage.slice('translating_to_'.length);
      return `Translating transcript to ${UI.languageName(code)}…`;
    }
    if (stage.startsWith('processing_with_')) {
      const prov = stage.slice('processing_with_'.length);
      return `Transcribing audio with ${prov}…`;
    }
    return stage.replace(/_/g, ' ');
  }

  function stopPolling() {
    if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
    if (elapsedTimer) { clearInterval(elapsedTimer); elapsedTimer = null; }
  }

  function startElapsedTicker(job) {
    if (elapsedTimer) clearInterval(elapsedTimer);
    const parsedStart = job && (job.startedAt || job.createdAt) ? Date.parse(job.startedAt || job.createdAt) : NaN;
    activeJobStartMs = Number.isFinite(parsedStart) ? parsedStart : Date.now();
    const update = () => {
      const sec = Math.max(0, Math.floor((Date.now() - activeJobStartMs) / 1000));
      pipelineElapsed.textContent = `Elapsed: ${sec}s`;
    };
    update();
    elapsedTimer = setInterval(update, 1000);
  }

  function syncTranscriptExportControls(translatedLanguages) {
    const langs = translatedLanguages || [];
    const optTrans = pipelineTxContent.querySelector('option[value="translation"]');
    const optBoth = pipelineTxContent.querySelector('option[value="both"]');

    pipelineTxLang.replaceChildren();
    if (langs.length > 0) {
      for (const code of langs) {
        pipelineTxLang.appendChild(UI.el('option', { value: code, text: UI.languageName(code) }));
      }
      if (optTrans) optTrans.disabled = false;
      if (optBoth) optBoth.disabled = false;
      if (!userChoseTxContent) {
        pipelineTxContent.value = 'both';
      }
    } else {
      if (optTrans) optTrans.disabled = true;
      if (optBoth) optBoth.disabled = true;
      pipelineTxContent.value = 'original';
    }
    const needsLang = pipelineTxContent.value === 'translation' || pipelineTxContent.value === 'both';
    pipelineTxLang.classList.toggle('hidden', !needsLang || langs.length === 0);
  }

  pipelineTxContent.addEventListener('change', () => {
    userChoseTxContent = true;
    const langs = (latestPipelineStatus && latestPipelineStatus.translatedLanguages) || [];
    const needsLang = pipelineTxContent.value === 'translation' || pipelineTxContent.value === 'both';
    pipelineTxLang.classList.toggle('hidden', !needsLang || langs.length === 0);
  });

  function renderPipelinePanel(status) {
    latestPipelineStatus = status;
    if (!status) return;
    const job = status.job;
    const hasData = Boolean(status.hasTranscript || status.hasMinutes || job);
    pipelinePanel.classList.toggle('hidden', !hasData);
    if (!hasData) return;

    const encodedId = encodeURIComponent(meetingId);
    linkTx.href = `/transcript.html?meetingId=${encodedId}`;
    linkTr.href = `/translation.html?meetingId=${encodedId}`;
    linkMin.href = `/minutes.html?meetingId=${encodedId}`;
    linkExport.href = `/export.html?meetingId=${encodedId}`;

    const isActive = Boolean(job && (job.status === 'queued' || job.status === 'processing'));
    if (job) {
      const badgeKey = job.progressStage === 'completed_with_warnings' ? 'partial'
        : isActive ? 'transcribing' : job.status;
      pipelineStageBadge.replaceChildren(UI.statusBadge(badgeKey));
      if (isActive) {
        startElapsedTicker(job);
      } else {
        if (elapsedTimer) { clearInterval(elapsedTimer); elapsedTimer = null; }
        if (job.startedAt && job.completedAt) {
          const totalSec = Math.max(0, Math.round((Date.parse(job.completedAt) - Date.parse(job.startedAt)) / 1000));
          pipelineElapsed.textContent = Number.isFinite(totalSec) ? `Finished in ${totalSec}s` : '';
        } else {
          pipelineElapsed.textContent = '';
        }
      }
    } else {
      pipelineStageBadge.replaceChildren(UI.statusBadge(status.meetingStatus));
      pipelineElapsed.textContent = '';
    }

    pipelineStageAlert.replaceChildren();
    if (isActive) {
      pipelineStageAlert.appendChild(UI.el('div', { class: 'alert alert-info', role: 'status' },
        UI.el('div', { style: 'display:flex;align-items:center;gap:8px;' },
          UI.el('span', { class: 'spinner', 'aria-hidden': 'true' }),
          UI.el('strong', { text: formatStageLabel(job.progressStage) })
        ),
        UI.el('span', { class: 'muted', text: `Provider: ${job.provider || 'configured AI'} — you can wait here for instant downloads.` })
      ));
    } else if (job && job.status === 'failed') {
      pipelineStageAlert.appendChild(UI.el('div', { class: 'alert alert-danger', role: 'alert' },
        UI.el('strong', { text: 'Generation Failed' }),
        UI.el('span', { text: job.errorMessage || 'Processing failed. You can safely retry.' })
      ));
    } else if (job && job.progressStage === 'completed_with_warnings') {
      pipelineStageAlert.appendChild(UI.el('div', { class: 'alert alert-warn', role: 'status' },
        UI.el('strong', { text: 'Completed with Warnings' }),
        UI.el('span', { text: job.errorMessage || 'One or more steps need attention.' })
      ));
    } else if (job && job.status === 'completed') {
      pipelineStageAlert.appendChild(UI.el('div', { class: 'alert alert-success', role: 'status' },
        UI.el('strong', { text: 'Ready to Review & Download' }),
        UI.el('span', { text: job.errorMessage || 'Transcript, requested translation, and draft meeting minutes were generated from the real audio.' })
      ));
    }

    // Real DB status chips
    pipelineChips.replaceChildren(
      UI.el('span', { class: 'speaker-chip' },
        UI.el('strong', { text: 'Transcript:' }),
        document.createTextNode(status.hasTranscript
          ? ` ${status.segmentCount} segment(s)${status.detectedLanguage ? ' · ' + UI.languageName(status.detectedLanguage) : ''}`
          : ' Not generated')
      ),
      UI.el('span', { class: 'speaker-chip' },
        UI.el('strong', { text: 'Translation:' }),
        document.createTextNode((status.translatedLanguages && status.translatedLanguages.length > 0)
          ? ' ' + status.translatedLanguages.map((c) => UI.languageName(c)).join(', ')
          : ' None')
      ),
      UI.el('span', { class: 'speaker-chip' },
        UI.el('strong', { text: 'Minutes:' }),
        document.createTextNode(status.hasMinutes
          ? (status.minutesApproved ? ' Approved' : ' Draft (review before download)')
          : ' Not generated')
      )
    );

    const canDownloadAny = Boolean(status.hasTranscript || status.hasMinutes);
    pipelineDownloadsBox.classList.toggle('hidden', !canDownloadAny);

    syncTranscriptExportControls(status.translatedLanguages);
    dlTxPdfBtn.disabled = !status.hasTranscript;
    dlTxDocxBtn.disabled = !status.hasTranscript;
    dlMinPdfBtn.disabled = !status.hasMinutes;
    dlMinDocxBtn.disabled = !status.hasMinutes;

    if (!status.hasMinutes) {
      pipelineMinNote.textContent = 'No meeting minutes generated yet.';
    } else if (status.minutesApproved) {
      pipelineMinNote.textContent = 'Approved and ready for official PDF / DOCX download.';
    } else {
      pipelineMinNote.textContent = 'Saved as draft. Clicking download asks you to confirm review & approval first.';
    }
  }

  async function refreshPipelineStatus() {
    if (!meetingId) return null;
    try {
      const status = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/pipeline/status`);
      renderPipelinePanel(status);
      const active = Boolean(status.job && (status.job.status === 'queued' || status.job.status === 'processing'));
      if (active) {
        if (!pollTimer) {
          pollTimer = setInterval(async () => {
            try {
              const next = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/pipeline/status`);
              renderPipelinePanel(next);
              const stillRunning = Boolean(next.job && (next.job.status === 'queued' || next.job.status === 'processing'));
              if (!stillRunning) {
                stopPolling();
                await loadMeeting(false);
                if (next.job && next.job.status === 'completed') {
                  UI.toast(
                    next.job.progressStage === 'completed_with_warnings'
                      ? 'Generation finished with warnings. Review the panel below.'
                      : 'Transcript, translation, and meeting minutes are ready to download!',
                    next.job.progressStage === 'completed_with_warnings' ? 'warn' : 'success'
                  );
                } else if (next.job && next.job.status === 'failed') {
                  UI.toast(next.job.errorMessage || 'Generation failed.', 'error');
                }
              }
            } catch { /* keep polling transiently */ }
          }, 1000);
        }
      } else {
        stopPolling();
      }
      return status;
    } catch {
      return null;
    }
  }

  async function runFullPipeline(audioRecordingId, forceOverwrite = false) {
    if (!meetingId) return false;
    const languageHint = langHintSelect.value || undefined;
    const targetLanguage = targetLangSelect.value || undefined;

    startPipelineBtn.disabled = true;
    startTxBtn.disabled = true;
    try {
      const res = await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/pipeline/run`, {
        audioRecordingId: audioRecordingId || undefined,
        languageHint,
        targetLanguage,
        forceOverwrite,
      });
      renderPipelinePanel({
        meetingStatus: 'transcribing',
        job: res.job,
        hasTranscript: latestPipelineStatus ? latestPipelineStatus.hasTranscript : false,
        segmentCount: latestPipelineStatus ? latestPipelineStatus.segmentCount : 0,
        detectedLanguage: latestPipelineStatus ? latestPipelineStatus.detectedLanguage : null,
        translatedLanguages: latestPipelineStatus ? latestPipelineStatus.translatedLanguages : [],
        hasMinutes: latestPipelineStatus ? latestPipelineStatus.hasMinutes : false,
        minutesApproved: latestPipelineStatus ? latestPipelineStatus.minutesApproved : false,
      });
      pipelinePanel.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      UI.toast('Started one-click generation (Transcript → Translation → Minutes).', 'success');
      await refreshPipelineStatus();
      return true;
    } catch (err) {
      if (err.code === 'MANUAL_EDITS_EXIST' && !forceOverwrite) {
        const ok = await UI.confirmDialog({
          title: 'Overwrite Manual Edits?',
          message: err.message,
          confirmLabel: 'Overwrite & Regenerate All',
          danger: true,
        });
        if (ok) {
          return await runFullPipeline(audioRecordingId, true);
        }
      } else {
        UI.toast(err.message || 'Could not start generation pipeline.', 'error');
      }
      return false;
    } finally {
      startPipelineBtn.disabled = false;
      startTxBtn.disabled = false;
    }
  }

  async function downloadTranscriptFromPanel(format) {
    const content = pipelineTxContent.value || 'original';
    const qs = new URLSearchParams({ format, content });
    if (content === 'translation' || content === 'both') {
      if (!pipelineTxLang.value) {
        UI.toast('No translation language is available yet.', 'warn');
        return;
      }
      qs.set('language', pipelineTxLang.value);
    }
    const btn = format === 'pdf' ? dlTxPdfBtn : dlTxDocxBtn;
    btn.disabled = true;
    try {
      const filename = await API.download(
        `/api/meetings/${encodeURIComponent(meetingId)}/export/transcript?${qs.toString()}`,
        `transcript.${format}`
      );
      UI.toast(`Downloaded ${filename}`, 'success');
    } catch (err) {
      UI.toast(err.message || 'Transcript download failed.', 'error');
    } finally {
      btn.disabled = !(latestPipelineStatus && latestPipelineStatus.hasTranscript);
    }
  }

  async function downloadMinutesFromPanel(format) {
    if (!latestPipelineStatus || !latestPipelineStatus.hasMinutes) return;
    const btn = format === 'pdf' ? dlMinPdfBtn : dlMinDocxBtn;
    btn.disabled = true;
    try {
      if (!latestPipelineStatus.minutesApproved) {
        const ok = await UI.confirmDialog({
          title: 'Review & Approve Minutes Before Download?',
          message: 'Generated meeting minutes are saved as a draft. Confirm you have reviewed them for accuracy (or click "Review / Edit Minutes" first) to approve and download now.',
          confirmLabel: 'Approve & Download',
        });
        if (!ok) return;
        await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/approve`);
        await refreshPipelineStatus();
      }
      const filename = await API.download(
        `/api/meetings/${encodeURIComponent(meetingId)}/export/minutes?format=${format}`,
        `minutes.${format}`
      );
      UI.toast(`Downloaded ${filename}`, 'success');
    } catch (err) {
      UI.toast(err.message || 'Minutes download failed.', 'error');
    } finally {
      btn.disabled = !(latestPipelineStatus && latestPipelineStatus.hasMinutes);
    }
  }

  dlTxPdfBtn.addEventListener('click', () => downloadTranscriptFromPanel('pdf'));
  dlTxDocxBtn.addEventListener('click', () => downloadTranscriptFromPanel('docx'));
  dlMinPdfBtn.addEventListener('click', () => downloadMinutesFromPanel('pdf'));
  dlMinDocxBtn.addEventListener('click', () => downloadMinutesFromPanel('docx'));

  function renderAudioList(recordings) {
    audioList.replaceChildren();
    if (!recordings || recordings.length === 0) {
      audioList.appendChild(UI.el('p', { class: 'muted', text: 'No audio recordings saved yet. Record audio or upload a file above.' }));
      startPipelineBtn.disabled = true;
      startTxBtn.disabled = true;
      return;
    }
    startPipelineBtn.disabled = false;
    startTxBtn.disabled = false;

    for (const a of recordings) {
      const audioEl = UI.el('audio', {
        controls: true,
        preload: 'metadata',
        src: `/api/meetings/${encodeURIComponent(meetingId)}/audio/${encodeURIComponent(a.id)}`,
      });
      const runBtn = UI.el('button', {
        type: 'button', class: 'btn btn-primary btn-sm', text: 'Generate All',
        onclick: () => runFullPipeline(a.id, false),
      });
      const delBtn = UI.el('button', {
        type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Delete',
        onclick: async () => {
          const ok = await UI.confirmDialog({
            title: 'Delete Audio Recording?',
            message: `Delete "${a.originalFilename}" from server storage?`,
            confirmLabel: 'Delete Audio',
            danger: true,
          });
          if (!ok) return;
          try {
            await API.del(`/api/meetings/${encodeURIComponent(meetingId)}/audio/${encodeURIComponent(a.id)}`);
            UI.toast('Audio recording deleted.', 'success');
            loadMeeting();
          } catch (err) {
            UI.toast(err.message, 'error');
          }
        },
      });
      audioList.appendChild(UI.el('div', { class: 'audio-item' },
        UI.el('div', { class: 'audio-item-meta' },
          UI.el('div', {},
            UI.el('strong', { text: a.originalFilename }),
            UI.el('span', { class: 'muted', text: ` · ${a.source} · ${UI.formatBytes(a.fileSizeBytes)} · ${UI.formatDurationSec(a.durationSeconds)}` })
          ),
          UI.el('div', { class: 'btn-row' }, runBtn, delBtn)
        ),
        audioEl
      ));
    }
  }

  async function loadMeeting(alsoRefreshPipeline = true) {
    if (!meetingId) return;
    try {
      const m = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}`);
      pageHeading.textContent = m.title;
      titleInput.value = m.title;
      dateInput.value = m.meetingDate;
      descInput.value = m.description || '';
      participants = (m.participants || []).map((p) => p.name);
      renderParticipants();
      saveBtn.textContent = 'Save Changes';
      saveHint.textContent = `Meeting ID: ${m.id}`;
      statusBadgeMount.replaceChildren(UI.statusBadge(m.status));
      audioSection.classList.remove('hidden');
      gotoTxLink.href = `/transcript.html?meetingId=${encodeURIComponent(meetingId)}`;
      renderAudioList(m.audioRecordings);
      if (alsoRefreshPipeline) {
        await refreshPipelineStatus();
      }
    } catch (err) {
      showAlert(err.message || 'Could not load meeting details.');
    }
  }

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    alertBox.classList.add('hidden');
    if (partInput.value.trim()) addParticipantFromInput();

    const title = titleInput.value.trim();
    const meetingDate = dateInput.value;
    const description = descInput.value.trim();

    if (!title) {
      showAlert('Meeting title is required.');
      titleInput.focus();
      return;
    }
    if (!meetingDate) {
      showAlert('Please select a meeting date.');
      dateInput.focus();
      return;
    }

    saveBtn.disabled = true;
    try {
      if (!meetingId) {
        const created = await API.post('/api/meetings', {
          title, meetingDate, description, participants, idempotencyKey: currentIdempotencyKey,
        });
        meetingId = created.id;
        UI.setActiveMeetingId(meetingId);
        history.replaceState(null, '', `/meeting.html?meetingId=${encodeURIComponent(meetingId)}`);
        UI.toast('Meeting created. You can now record or upload audio.', 'success');
      } else {
        await API.patch(`/api/meetings/${encodeURIComponent(meetingId)}`, {
          title, meetingDate, description, participants,
        });
        UI.toast('Meeting details updated.', 'success');
      }
      await loadMeeting();
    } catch (err) {
      showAlert(err.message || 'Failed to save meeting.');
    } finally {
      saveBtn.disabled = false;
    }
  });

  // MediaRecorder setup
  const recorder = new MeetingRecorder({
    onStateChange: (state) => {
      recDot.className = 'rec-dot' + (state === 'recording' ? ' recording' : state === 'paused' ? ' paused' : '');
      const labels = {
        idle: 'Ready to record',
        requesting: 'Requesting microphone permission…',
        recording: 'Recording live audio',
        paused: 'Recording paused',
        stopped: 'Recording stopped',
      };
      recStatusText.textContent = labels[state] || state;

      recStartBtn.classList.toggle('hidden', state === 'recording' || state === 'paused' || state === 'requesting');
      recPauseBtn.classList.toggle('hidden', state !== 'recording');
      recResumeBtn.classList.toggle('hidden', state !== 'paused');
      recStopRunBtn.classList.toggle('hidden', state !== 'recording' && state !== 'paused');
      recStopBtn.classList.toggle('hidden', state !== 'recording' && state !== 'paused');
    },
    onTick: (ms) => {
      recTimer.textContent = UI.formatMs(ms);
    },
    onError: (msg) => {
      autoRunAfterStop = false;
      recError.textContent = msg;
      recError.classList.remove('hidden');
    },
    onComplete: async (result) => {
      const shouldRunNow = autoRunAfterStop;
      autoRunAfterStop = false;
      pendingRecording = result;
      if (pendingPreviewUrl) URL.revokeObjectURL(pendingPreviewUrl);
      pendingPreviewUrl = URL.createObjectURL(result.blob);
      recPreviewAudio.src = pendingPreviewUrl;
      if (recCompressionInfo) {
        const savedPct = result.estimatedRawBytes > result.sizeBytes
          ? Math.round(((result.estimatedRawBytes - result.sizeBytes) / result.estimatedRawBytes) * 100)
          : 0;
        recCompressionInfo.textContent = result.autoCompressed
          ? `Compressed recording: ${UI.formatBytes(result.sizeBytes)} (${result.mimeType}, 32 kbps speech target — ~${savedPct}% smaller than uncompressed PCM).`
          : `Recording size: ${UI.formatBytes(result.sizeBytes)} (${result.mimeType}).`;
      }
      recPreviewBox.classList.remove('hidden');
      if (shouldRunNow) {
        await savePendingRecording(true);
      } else {
        UI.toast('Auto-compressed recording ready. Click "Save & Generate Everything" to generate all outputs.', 'success');
      }
    },
  });

  if (!MeetingRecorder.isSupported()) {
    recError.textContent = 'Your browser does not support audio recording via MediaRecorder. Please upload an audio file instead.';
    recError.classList.remove('hidden');
    recStartBtn.disabled = true;
  }

  recStartBtn.addEventListener('click', () => {
    autoRunAfterStop = false;
    recError.classList.add('hidden');
    recPreviewBox.classList.add('hidden');
    recorder.start();
  });
  recPauseBtn.addEventListener('click', () => recorder.pause());
  recResumeBtn.addEventListener('click', () => recorder.resume());
  recStopRunBtn.addEventListener('click', () => {
    autoRunAfterStop = true;
    recorder.stop();
  });
  recStopBtn.addEventListener('click', () => {
    autoRunAfterStop = false;
    recorder.stop();
  });

  recDiscardBtn.addEventListener('click', () => {
    autoRunAfterStop = false;
    pendingRecording = null;
    if (pendingPreviewUrl) { URL.revokeObjectURL(pendingPreviewUrl); pendingPreviewUrl = null; }
    recPreviewAudio.removeAttribute('src');
    recPreviewBox.classList.add('hidden');
    recorder.reset();
  });

  async function savePendingRecording(runPipelineAfter) {
    if (!pendingRecording || !meetingId) return;
    recSaveRunBtn.disabled = true;
    recUploadBtn.disabled = true;
    recDiscardBtn.disabled = true;
    const origLabel = runPipelineAfter ? recSaveRunBtn.textContent : recUploadBtn.textContent;
    if (runPipelineAfter) recSaveRunBtn.textContent = 'Uploading & starting…';
    else recUploadBtn.textContent = 'Uploading…';
    recError.classList.add('hidden');

    try {
      const fd = new FormData();
      const stamp = new Date().toISOString().replace(/[:.]/g, '-');
      fd.append('audio', pendingRecording.blob, `meeting-recording-${stamp}${pendingRecording.extension}`);
      fd.append('source', 'recorded');
      if (pendingRecording.durationSeconds > 0) {
        fd.append('durationSeconds', String(pendingRecording.durationSeconds));
      }
      const saved = await API.upload(`/api/meetings/${encodeURIComponent(meetingId)}/audio`, fd);
      pendingRecording = null;
      if (pendingPreviewUrl) { URL.revokeObjectURL(pendingPreviewUrl); pendingPreviewUrl = null; }
      recPreviewAudio.removeAttribute('src');
      recPreviewBox.classList.add('hidden');
      recorder.reset();
      await loadMeeting(false);
      if (runPipelineAfter) {
        await runFullPipeline(saved && saved.id ? saved.id : undefined, false);
      } else {
        UI.toast('Recording saved securely to the meeting.', 'success');
      }
    } catch (err) {
      recError.textContent = err.message || 'Upload failed.';
      recError.classList.remove('hidden');
    } finally {
      recSaveRunBtn.disabled = false;
      recUploadBtn.disabled = false;
      recDiscardBtn.disabled = false;
      if (runPipelineAfter) {
        recSaveRunBtn.textContent = origLabel;
      } else {
        recUploadBtn.textContent = origLabel;
      }
    }
  }

  recSaveRunBtn.addEventListener('click', () => savePendingRecording(true));
  recUploadBtn.addEventListener('click', () => savePendingRecording(false));

  async function handleFileUpload(runPipelineAfter) {
    uploadError.classList.add('hidden');
    if (!meetingId) {
      uploadError.textContent = 'Create the meeting first before uploading audio.';
      uploadError.classList.remove('hidden');
      return;
    }
    const file = fileInput.files && fileInput.files[0];
    if (!file) {
      uploadError.textContent = 'Please select an audio file to upload.';
      uploadError.classList.remove('hidden');
      return;
    }
    if (file.size === 0) {
      uploadError.textContent = 'Selected file is empty.';
      uploadError.classList.remove('hidden');
      return;
    }

    uploadRunBtn.disabled = true;
    uploadBtn.disabled = true;
    const activeBtn = runPipelineAfter ? uploadRunBtn : uploadBtn;
    const origText = activeBtn.textContent;
    activeBtn.textContent = 'Preparing audio…';
    compressionStatus.classList.remove('hidden');
    compressionStatus.textContent = '';
    try {
      const mode = compressionMode ? compressionMode.value : 'none';
      const prepared = await AudioCompressor.compressAudioFile(file, mode, (msg) => {
        compressionStatus.textContent = msg;
      });
      compressionStatus.textContent = prepared.note;
      activeBtn.textContent = runPipelineAfter ? 'Uploading & starting…' : 'Uploading…';

      const fd = new FormData();
      fd.append('audio', prepared.blob, prepared.filename);
      fd.append('source', 'uploaded');
      if (prepared.durationSeconds && prepared.durationSeconds > 0) {
        fd.append('durationSeconds', String(prepared.durationSeconds));
      }
      const saved = await API.upload(`/api/meetings/${encodeURIComponent(meetingId)}/audio`, fd);
      fileInput.value = '';
      await loadMeeting(false);
      if (runPipelineAfter) {
        await runFullPipeline(saved && saved.id ? saved.id : undefined, false);
      } else {
        UI.toast(prepared.compressed ? prepared.note : 'Audio file uploaded and validated successfully.', 'success');
      }
    } catch (err) {
      uploadError.textContent = err.message || 'Audio upload failed.';
      uploadError.classList.remove('hidden');
    } finally {
      uploadRunBtn.disabled = false;
      uploadBtn.disabled = false;
      activeBtn.textContent = origText;
    }
  }

  uploadRunBtn.addEventListener('click', () => handleFileUpload(true));
  uploadBtn.addEventListener('click', () => handleFileUpload(false));

  startPipelineBtn.addEventListener('click', () => runFullPipeline(undefined, false));

  startTxBtn.addEventListener('click', async () => {
    if (!meetingId) return;
    startTxBtn.disabled = true;
    const hint = langHintSelect.value || undefined;
    try {
      await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/generate`, {
        languageHint: hint, forceOverwrite: false,
      });
      UI.toast('Transcription job started.', 'success');
      window.location.href = `/transcript.html?meetingId=${encodeURIComponent(meetingId)}`;
    } catch (err) {
      if (err.code === 'MANUAL_EDITS_EXIST') {
        const ok = await UI.confirmDialog({
          title: 'Overwrite Manual Transcript Edits?',
          message: err.message,
          confirmLabel: 'Overwrite & Re-Transcribe',
          danger: true,
        });
        if (ok) {
          try {
            await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/generate`, {
              languageHint: hint, forceOverwrite: true,
            });
            window.location.href = `/transcript.html?meetingId=${encodeURIComponent(meetingId)}`;
            return;
          } catch (retryErr) {
            UI.toast(retryErr.message, 'error');
          }
        }
      } else {
        UI.toast(err.message, 'error');
      }
      startTxBtn.disabled = false;
    }
  });

  window.addEventListener('beforeunload', stopPolling);

  try {
    capabilities = await API.get('/api/capabilities');
    UI.renderProviderNotice('provider-banner', 'transcription', capabilities);
    if (capabilities && capabilities.llm && !capabilities.llm.configured) {
      const banner = document.getElementById('provider-banner');
      if (banner) {
        banner.appendChild(UI.el('div', { class: 'alert alert-warn', role: 'status' },
          UI.el('strong', { text: 'Translation / Minutes AI Provider Not Configured' }),
          UI.el('span', { text: capabilities.llm.note || 'Set an LLM API key to enable one-click translation and minutes.' })
        ));
      }
    }
  } catch { /* non-fatal */ }

  if (meetingId) {
    await loadMeeting();
  }
})();
