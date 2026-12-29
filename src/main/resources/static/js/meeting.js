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
  const startTxBtn = document.getElementById('start-transcribe-btn');
  const gotoTxLink = document.getElementById('goto-transcript-link');

  // Recorder controls
  const recDot = document.getElementById('rec-dot');
  const recStatusText = document.getElementById('rec-status-text');
  const recTimer = document.getElementById('rec-timer');
  const recStartBtn = document.getElementById('rec-start-btn');
  const recPauseBtn = document.getElementById('rec-pause-btn');
  const recResumeBtn = document.getElementById('rec-resume-btn');
  const recStopBtn = document.getElementById('rec-stop-btn');
  const recError = document.getElementById('rec-error');
  const recPreviewBox = document.getElementById('rec-preview-box');
  const recCompressionInfo = document.getElementById('rec-compression-info');
  const recPreviewAudio = document.getElementById('rec-preview-audio');
  const recUploadBtn = document.getElementById('rec-upload-btn');
  const recDiscardBtn = document.getElementById('rec-discard-btn');

  // Upload controls
  const fileInput = document.getElementById('audio-file-input');
  const compressionMode = document.getElementById('upload-compression-mode');
  const compressionStatus = document.getElementById('upload-compression-status');
  const uploadBtn = document.getElementById('upload-file-btn');
  const uploadError = document.getElementById('upload-error');

  let participants = [];
  let pendingRecording = null;
  let pendingPreviewUrl = null;
  let currentIdempotencyKey = (crypto && crypto.randomUUID) ? crypto.randomUUID() : String(Date.now()) + '-' + Math.random();
  let capabilities = null;

  dateInput.value = new Date().toISOString().slice(0, 10);
  UI.populateLanguageSelect(langHintSelect, true, '');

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

  function renderAudioList(recordings) {
    audioList.replaceChildren();
    if (!recordings || recordings.length === 0) {
      audioList.appendChild(UI.el('p', { class: 'muted', text: 'No audio recordings saved yet. Record audio or upload a file above.' }));
      startTxBtn.disabled = true;
      return;
    }
    startTxBtn.disabled = false;

    for (const a of recordings) {
      const audioEl = UI.el('audio', {
        controls: true,
        preload: 'metadata',
        src: `/api/meetings/${encodeURIComponent(meetingId)}/audio/${encodeURIComponent(a.id)}`,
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
          delBtn
        ),
        audioEl
      ));
    }
  }

  async function loadMeeting() {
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
      recStopBtn.classList.toggle('hidden', state !== 'recording' && state !== 'paused');
    },
    onTick: (ms) => {
      recTimer.textContent = UI.formatMs(ms);
    },
    onError: (msg) => {
      recError.textContent = msg;
      recError.classList.remove('hidden');
    },
    onComplete: (result) => {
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
      UI.toast('Auto-compressed recording ready for preview. Click "Save Recording to Meeting" to persist it.', 'success');
    },
  });

  if (!MeetingRecorder.isSupported()) {
    recError.textContent = 'Your browser does not support audio recording via MediaRecorder. Please upload an audio file instead.';
    recError.classList.remove('hidden');
    recStartBtn.disabled = true;
  }

  recStartBtn.addEventListener('click', () => {
    recError.classList.add('hidden');
    recPreviewBox.classList.add('hidden');
    recorder.start();
  });
  recPauseBtn.addEventListener('click', () => recorder.pause());
  recResumeBtn.addEventListener('click', () => recorder.resume());
  recStopBtn.addEventListener('click', () => recorder.stop());

  recDiscardBtn.addEventListener('click', () => {
    pendingRecording = null;
    if (pendingPreviewUrl) { URL.revokeObjectURL(pendingPreviewUrl); pendingPreviewUrl = null; }
    recPreviewAudio.removeAttribute('src');
    recPreviewBox.classList.add('hidden');
    recorder.reset();
  });

  recUploadBtn.addEventListener('click', async () => {
    if (!pendingRecording || !meetingId) return;
    recUploadBtn.disabled = true;
    recUploadBtn.textContent = 'Uploading…';
    recError.classList.add('hidden');

    try {
      const fd = new FormData();
      const stamp = new Date().toISOString().replace(/[:.]/g, '-');
      fd.append('audio', pendingRecording.blob, `meeting-recording-${stamp}${pendingRecording.extension}`);
      fd.append('source', 'recorded');
      if (pendingRecording.durationSeconds > 0) {
        fd.append('durationSeconds', String(pendingRecording.durationSeconds));
      }
      await API.upload(`/api/meetings/${encodeURIComponent(meetingId)}/audio`, fd);
      pendingRecording = null;
      if (pendingPreviewUrl) { URL.revokeObjectURL(pendingPreviewUrl); pendingPreviewUrl = null; }
      recPreviewAudio.removeAttribute('src');
      recPreviewBox.classList.add('hidden');
      recorder.reset();
      UI.toast('Recording saved securely to the meeting.', 'success');
      await loadMeeting();
    } catch (err) {
      recError.textContent = err.message || 'Upload failed.';
      recError.classList.remove('hidden');
    } finally {
      recUploadBtn.disabled = false;
      recUploadBtn.textContent = 'Save Recording to Meeting';
    }
  });

  uploadBtn.addEventListener('click', async () => {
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

    uploadBtn.disabled = true;
    uploadBtn.textContent = 'Preparing audio…';
    compressionStatus.classList.remove('hidden');
    compressionStatus.textContent = '';
    try {
      const mode = compressionMode ? compressionMode.value : 'none';
      const prepared = await AudioCompressor.compressAudioFile(file, mode, (msg) => {
        compressionStatus.textContent = msg;
      });
      compressionStatus.textContent = prepared.note;
      uploadBtn.textContent = 'Uploading…';

      const fd = new FormData();
      fd.append('audio', prepared.blob, prepared.filename);
      fd.append('source', 'uploaded');
      if (prepared.durationSeconds && prepared.durationSeconds > 0) {
        fd.append('durationSeconds', String(prepared.durationSeconds));
      }
      await API.upload(`/api/meetings/${encodeURIComponent(meetingId)}/audio`, fd);
      fileInput.value = '';
      UI.toast(prepared.compressed ? prepared.note : 'Audio file uploaded and validated successfully.', 'success');
      await loadMeeting();
    } catch (err) {
      uploadError.textContent = err.message || 'Audio upload failed.';
      uploadError.classList.remove('hidden');
    } finally {
      uploadBtn.disabled = false;
      uploadBtn.textContent = 'Upload Selected File';
    }
  });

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

  try {
    capabilities = await API.get('/api/capabilities');
    UI.renderProviderNotice('provider-banner', 'transcription', capabilities);
  } catch { /* non-fatal */ }

  if (meetingId) {
    await loadMeeting();
  }
})();
