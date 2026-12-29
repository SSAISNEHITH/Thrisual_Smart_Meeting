(async function () {
  const user = await UI.requireAuthAndRenderShell('transcript');
  if (!user) return;

  let meetingId = UI.getActiveMeetingId();
  let pollTimer = null;
  let currentData = null;
  let currentMeeting = null;

  const workspace = document.getElementById('tx-workspace');
  const emptyMount = document.getElementById('tx-empty-mount');
  const statusBanner = document.getElementById('tx-status-banner');
  const diarBanner = document.getElementById('diarization-banner');
  const audioCard = document.getElementById('audio-player-card');
  const audioPlayer = document.getElementById('review-audio-player');
  const txMetaSummary = document.getElementById('tx-meta-summary');
  const speakerList = document.getElementById('speaker-list');
  const addSpeakerForm = document.getElementById('add-speaker-form');
  const newSpeakerName = document.getElementById('new-speaker-name');
  const origLangSelect = document.getElementById('original-lang-select');
  const saveLangBtn = document.getElementById('save-lang-btn');
  const segContainer = document.getElementById('segments-container');
  const showDeletedToggle = document.getElementById('show-deleted-toggle');
  const openAddSegBtn = document.getElementById('open-add-seg-btn');
  const addSegForm = document.getElementById('add-segment-form');
  const cancelAddSegBtn = document.getElementById('cancel-add-seg-btn');
  const segAddSpeaker = document.getElementById('seg-add-speaker');
  const genBtn = document.getElementById('generate-tx-btn');
  const historyBtn = document.getElementById('toggle-history-btn');
  const historyCard = document.getElementById('history-card');
  const historyList = document.getElementById('history-list');
  const nextTransLink = document.getElementById('next-translation-link');

  UI.populateLanguageSelect(origLangSelect, true, '');

  function stopPolling() {
    if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
  }

  function renderSpeakers(speakers) {
    speakerList.replaceChildren();
    segAddSpeaker.replaceChildren(UI.el('option', { value: '', text: 'Unattributed Speaker' }));

    if (!speakers || speakers.length === 0) {
      speakerList.appendChild(UI.el('span', { class: 'muted', text: 'No speakers labeled yet.' }));
      return;
    }

    for (const sp of speakers) {
      segAddSpeaker.appendChild(UI.el('option', { value: sp.id, text: sp.displayName }));

      const renameBtn = UI.el('button', {
        type: 'button', class: 'btn btn-secondary btn-sm', style: 'padding:2px 8px;font-size:11.5px;',
        text: 'Rename',
        onclick: () => openSpeakerRenamePrompt(sp),
      });

      speakerList.appendChild(UI.el('div', { class: 'speaker-chip' },
        UI.el('strong', { text: sp.displayName }),
        sp.isManuallyRenamed ? UI.el('span', { class: 'badge badge-info', text: 'renamed' }) : null,
        renameBtn
      ));
    }
  }

  function openSpeakerRenamePrompt(sp) {
    const input = UI.el('input', { type: 'text', value: sp.displayName, maxlength: '80', style: 'margin-bottom:12px;' });
    // Suggest participant names as quick-fill buttons (never auto-applied!)
    const suggestions = (currentMeeting && currentMeeting.participants) ? currentMeeting.participants : [];
    const suggRow = UI.el('div', { class: 'participants-chips mb-12' });
    for (const p of suggestions) {
      suggRow.appendChild(UI.el('button', {
        type: 'button', class: 'btn btn-secondary btn-sm', text: p.name,
        onclick: () => { input.value = p.name; },
      }));
    }

    const overlay = UI.el('div', { class: 'modal-overlay', role: 'dialog', 'aria-modal': 'true' });
    const close = () => overlay.remove();
    const box = UI.el('div', { class: 'modal-box' },
      UI.el('h3', { text: `Rename "${sp.displayName}"` }),
      UI.el('p', { text: 'Confirm who this voice belongs to using audio playback before renaming.' }),
      input,
      suggestions.length ? UI.el('div', { class: 'muted', style: 'margin-bottom:6px;', text: 'Meeting participants (click to fill):' }) : null,
      suggestions.length ? suggRow : null,
      UI.el('div', { class: 'btn-row', style: 'justify-content:flex-end;' },
        UI.el('button', { type: 'button', class: 'btn btn-secondary', text: 'Cancel', onclick: close }),
        UI.el('button', {
          type: 'button', class: 'btn btn-primary', text: 'Save Name',
          onclick: async () => {
            const name = input.value.trim();
            if (!name) return;
            try {
              await API.patch(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/speakers/${encodeURIComponent(sp.id)}`, { displayName: name });
              close();
              UI.toast('Speaker renamed.', 'success');
              loadTranscript();
            } catch (err) {
              UI.toast(err.message, 'error');
            }
          },
        })
      )
    );
    overlay.appendChild(box);
    document.body.appendChild(overlay);
    input.focus();
  }

  function renderSegments(segments, speakers) {
    segContainer.replaceChildren();
    if (!segments || segments.length === 0) {
      segContainer.appendChild(UI.el('p', { class: 'muted', text: 'No transcript segments yet. Generate a transcript from audio or add a segment manually.' }));
      return;
    }

    for (const seg of segments) {
      const card = UI.el('article', { class: `segment-card${seg.isDeleted ? ' deleted' : ''}` });
      const tsLabel = `${UI.formatMs(seg.startMs)} – ${UI.formatMs(seg.endMs)}`;
      const tsBtn = UI.el('button', {
        type: 'button', class: 'ts-btn', title: 'Seek audio to segment start', text: tsLabel,
        onclick: () => {
          if (audioPlayer.src) {
            audioPlayer.currentTime = Math.max(0, seg.startMs / 1000);
            audioPlayer.play().catch(() => {});
          }
        },
      });

      const meta = UI.el('div', { class: 'segment-meta' },
        tsBtn,
        UI.el('strong', { text: seg.speakerName }),
        seg.isManuallyEdited ? UI.el('span', { class: 'badge badge-info', text: 'Edited' }) : null,
        seg.isManualAddition ? UI.el('span', { class: 'badge badge-neutral', text: 'Manual' }) : null,
        seg.isDeleted ? UI.el('span', { class: 'badge badge-danger', text: 'Deleted' }) : null
      );

      const actions = UI.el('div', { class: 'btn-row' });
      if (seg.isDeleted) {
        actions.appendChild(UI.el('button', {
          type: 'button', class: 'btn btn-secondary btn-sm', text: 'Restore',
          onclick: async () => {
            try {
              await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/segments/${encodeURIComponent(seg.id)}/restore`);
              UI.toast('Segment restored.', 'success');
              loadTranscript();
            } catch (err) { UI.toast(err.message, 'error'); }
          },
        }));
      } else {
        actions.appendChild(UI.el('button', {
          type: 'button', class: 'btn btn-secondary btn-sm', text: 'Edit',
          onclick: () => showInlineEditor(card, seg, speakers),
        }));
        actions.appendChild(UI.el('button', {
          type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Delete',
          onclick: async () => {
            try {
              await API.del(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/segments/${encodeURIComponent(seg.id)}`);
              UI.toast('Segment deleted (can be restored from deleted view).', 'success');
              loadTranscript();
            } catch (err) { UI.toast(err.message, 'error'); }
          },
        }));
      }

      card.appendChild(UI.el('div', { class: 'segment-head' }, meta, actions));
      card.appendChild(UI.el('p', { class: 'segment-text', text: seg.text }));

      if (seg.isManuallyEdited && seg.originalText !== seg.text) {
        card.appendChild(UI.el('div', { class: 'segment-orig-diff', text: `Original: ${seg.originalText}` }));
      }
      segContainer.appendChild(card);
    }
  }

  function showInlineEditor(card, seg, speakers) {
    const spkSelect = UI.el('select', { 'aria-label': 'Speaker' },
      UI.el('option', { value: '', text: 'Unattributed Speaker' }),
      ...(speakers || []).map((s) => {
        const opt = UI.el('option', { value: s.id, text: s.displayName });
        if (s.id === seg.speakerId) opt.selected = true;
        return opt;
      })
    );
    const startInput = UI.el('input', { type: 'text', value: UI.formatMs(seg.startMs) });
    const endInput = UI.el('input', { type: 'text', value: UI.formatMs(seg.endMs) });
    const textArea = UI.el('textarea', { rows: '3', maxlength: '10000' }, seg.text);

    const editor = UI.el('div', { class: 'mt-12' },
      UI.el('div', { class: 'grid-3' },
        UI.el('div', { class: 'field' }, UI.el('label', { text: 'Speaker' }), spkSelect),
        UI.el('div', { class: 'field' }, UI.el('label', { text: 'Start (MM:SS)' }), startInput),
        UI.el('div', { class: 'field' }, UI.el('label', { text: 'End (MM:SS)' }), endInput)
      ),
      UI.el('div', { class: 'field' }, UI.el('label', { text: 'Text' }), textArea),
      UI.el('div', { class: 'btn-row' },
        UI.el('button', {
          type: 'button', class: 'btn btn-primary btn-sm', text: 'Save',
          onclick: async () => {
            const sMs = UI.parseTimestampToMs(startInput.value);
            const eMs = UI.parseTimestampToMs(endInput.value);
            const nextText = textArea.value.trim();
            if (sMs === null || eMs === null || eMs < sMs) {
              UI.toast('Enter valid MM:SS timestamps with end ≥ start.', 'error');
              return;
            }
            if (!nextText) {
              UI.toast('Segment text cannot be empty.', 'error');
              return;
            }
            try {
              await API.patch(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/segments/${encodeURIComponent(seg.id)}`, {
                speakerId: spkSelect.value || null,
                clearSpeaker: !spkSelect.value,
                startMs: sMs,
                endMs: eMs,
                text: nextText,
              });
              UI.toast('Segment updated (original preserved in history).', 'success');
              loadTranscript();
            } catch (err) { UI.toast(err.message, 'error'); }
          },
        }),
        UI.el('button', { type: 'button', class: 'btn btn-secondary btn-sm', text: 'Cancel', onclick: () => loadTranscript() })
      )
    );
    card.replaceChildren(editor);
    textArea.focus();
  }

  function renderJobBanner(statusResp) {
    statusBanner.replaceChildren();
    if (!statusResp || !statusResp.job) return;
    const j = statusResp.job;
    if (j.status === 'queued' || j.status === 'processing') {
      const startedTs = j.startedAt || j.createdAt;
      const elapsedSec = startedTs ? Math.max(0, Math.floor((Date.now() - Date.parse(startedTs)) / 1000)) : 0;
      statusBanner.appendChild(UI.el('div', { class: 'alert alert-info', role: 'status' },
        UI.el('div', { style: 'display:flex;align-items:center;gap:8px;' },
          UI.el('span', { class: 'spinner' }),
          UI.el('strong', { text: `Transcribing via ${j.provider}… (${elapsedSec}s elapsed)` })
        ),
        UI.el('span', { text: `Current stage: ${j.progressStage.replace(/_/g, ' ')}` })
      ));
      genBtn.disabled = true;
      if (!pollTimer) {
        pollTimer = setInterval(async () => {
          try {
            const st = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/status`);
            renderJobBanner(st);
            if (!st.job || (st.job.status !== 'queued' && st.job.status !== 'processing')) {
              stopPolling();
              genBtn.disabled = false;
              await loadTranscript();
            }
          } catch { stopPolling(); genBtn.disabled = false; }
        }, 1000);
      }
    } else if (j.status === 'failed') {
      statusBanner.appendChild(UI.el('div', { class: 'alert alert-danger', role: 'alert' },
        UI.el('strong', { text: `Transcription Failed (${j.errorCode || 'ERROR'})` }),
        UI.el('span', { text: j.errorMessage || 'Unknown processing failure.' })
      ));
      genBtn.disabled = false;
    } else {
      genBtn.disabled = false;
    }
  }

  async function loadTranscript() {
    emptyMount.replaceChildren();
    diarBanner.replaceChildren();
    if (!meetingId) {
      workspace.classList.add('hidden');
      genBtn.disabled = true;
      emptyMount.appendChild(UI.el('div', { class: 'empty-state' },
        UI.el('h3', { text: 'Select or create a meeting' }),
        UI.el('p', { text: 'Choose an existing meeting above or create a new meeting with audio to review its transcript.' }),
        UI.el('a', { href: '/meeting.html', class: 'btn btn-primary', text: 'New Meeting' })
      ));
      return;
    }

    nextTransLink.href = `/translation.html?meetingId=${encodeURIComponent(meetingId)}`;

    try {
      const [meeting, statusResp, txResp] = await Promise.all([
        API.get(`/api/meetings/${encodeURIComponent(meetingId)}`),
        API.get(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/status`),
        API.get(`/api/meetings/${encodeURIComponent(meetingId)}/transcript?includeDeleted=${showDeletedToggle.checked}`),
      ]);
      currentMeeting = meeting;
      currentData = txResp;

      workspace.classList.remove('hidden');
      renderJobBanner(statusResp);

      if (meeting.audioRecordings && meeting.audioRecordings.length > 0) {
        const audio = meeting.audioRecordings[0];
        audioCard.classList.remove('hidden');
        const nextSrc = `/api/meetings/${encodeURIComponent(meetingId)}/audio/${encodeURIComponent(audio.id)}`;
        if (audioPlayer.getAttribute('src') !== nextSrc) audioPlayer.setAttribute('src', nextSrc);
      } else {
        audioCard.classList.add('hidden');
        audioPlayer.removeAttribute('src');
      }

      if (txResp.transcript) {
        const t = txResp.transcript;
        txMetaSummary.textContent = `Source: ${t.provider} (${t.model}) · Language: ${UI.languageName(t.detectedLanguage)} · Rev ${t.revisionNumber}`;
        origLangSelect.value = t.detectedLanguage || '';

        const alertClass = t.diarizationStatus === 'available' ? 'alert-info'
          : t.diarizationStatus === 'uncertain' ? 'alert-warn' : 'alert-warn';
        const title = t.diarizationStatus === 'available' ? 'Speaker Identification Active'
          : t.diarizationStatus === 'uncertain' ? 'Speaker Identification Uncertain' : 'Speaker Identification Unavailable';
        if (t.diarizationNote) {
          diarBanner.appendChild(UI.el('div', { class: `alert ${alertClass}` },
            UI.el('strong', { text: title }),
            UI.el('span', { text: t.diarizationNote })
          ));
        }
      } else {
        txMetaSummary.textContent = 'No transcript generated yet.';
      }

      renderSpeakers(txResp.speakers);
      renderSegments(txResp.segments, txResp.speakers);
    } catch (err) {
      UI.toast(err.message || 'Failed to load transcript.', 'error');
    }
  }

  async function loadRevisions() {
    if (!meetingId) return;
    historyList.replaceChildren(UI.el('p', { class: 'muted', text: 'Loading history…' }));
    try {
      const data = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/revisions`);
      historyList.replaceChildren();
      if (!data.revisions || data.revisions.length === 0) {
        historyList.appendChild(UI.el('p', { class: 'muted', text: 'No revisions recorded yet.' }));
        return;
      }
      for (const r of data.revisions) {
        historyList.appendChild(UI.el('div', { class: 'minutes-list-item' },
          UI.el('div', { class: 'flex-between' },
            UI.el('span', { class: 'badge badge-neutral', text: r.action.replace(/_/g, ' ') }),
            UI.el('span', { class: 'muted', text: new Date(r.createdAt).toLocaleString() })
          ),
          r.previousText ? UI.el('div', { class: 'muted mt-12', text: `Previous: ${r.previousText}` }) : null,
          r.newText ? UI.el('div', { style: 'font-size:13.5px;margin-top:4px;', text: `New: ${r.newText}` }) : null
        ));
      }
    } catch (err) {
      historyList.replaceChildren(UI.el('p', { class: 'muted', text: err.message }));
    }
  }

  genBtn.addEventListener('click', async () => {
    if (!meetingId) return;
    const trigger = async (forceOverwrite) => {
      await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/generate`, { forceOverwrite });
      UI.toast('Transcription started.', 'success');
      loadTranscript();
    };
    try {
      await trigger(false);
    } catch (err) {
      if (err.code === 'MANUAL_EDITS_EXIST') {
        const ok = await UI.confirmDialog({
          title: 'Overwrite Manual Edits?',
          message: err.message,
          confirmLabel: 'Archive & Regenerate',
          danger: true,
        });
        if (ok) {
          try { await trigger(true); } catch (e2) { UI.toast(e2.message, 'error'); }
        }
      } else {
        UI.toast(err.message, 'error');
      }
    }
  });

  addSpeakerForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const name = newSpeakerName.value.trim();
    if (!name) return;
    try {
      await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/speakers`, { displayName: name });
      newSpeakerName.value = '';
      UI.toast('Speaker added.', 'success');
      loadTranscript();
    } catch (err) { UI.toast(err.message, 'error'); }
  });

  saveLangBtn.addEventListener('click', async () => {
    const lang = origLangSelect.value;
    if (!lang) { UI.toast('Select a language first.', 'warn'); return; }
    try {
      await API.patch(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/language`, { originalLanguage: lang });
      UI.toast('Original language updated.', 'success');
      loadTranscript();
    } catch (err) { UI.toast(err.message, 'error'); }
  });

  openAddSegBtn.addEventListener('click', () => addSegForm.classList.remove('hidden'));
  cancelAddSegBtn.addEventListener('click', () => addSegForm.classList.add('hidden'));

  addSegForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const startMs = UI.parseTimestampToMs(document.getElementById('seg-add-start').value);
    const endMs = UI.parseTimestampToMs(document.getElementById('seg-add-end').value);
    const text = document.getElementById('seg-add-text').value.trim();
    if (startMs === null || endMs === null || endMs < startMs) {
      UI.toast('Enter valid MM:SS timestamps (end ≥ start).', 'error');
      return;
    }
    if (!text) { UI.toast('Segment text is required.', 'error'); return; }
    try {
      await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/transcript/segments`, {
        speakerId: segAddSpeaker.value || null, startMs, endMs, text,
      });
      document.getElementById('seg-add-text').value = '';
      addSegForm.classList.add('hidden');
      UI.toast('Segment added.', 'success');
      loadTranscript();
    } catch (err) { UI.toast(err.message, 'error'); }
  });

  showDeletedToggle.addEventListener('change', loadTranscript);
  historyBtn.addEventListener('click', () => {
    historyCard.classList.toggle('hidden');
    if (!historyCard.classList.contains('hidden')) loadRevisions();
  });

  try {
    const caps = await API.get('/api/capabilities');
    UI.renderProviderNotice('provider-banner', 'transcription', caps);
  } catch { /* ignore */ }

  await UI.renderMeetingSelector('meeting-selector-mount', meetingId, (nextId) => {
    stopPolling();
    meetingId = nextId;
    history.replaceState(null, '', nextId ? `/transcript.html?meetingId=${encodeURIComponent(nextId)}` : '/transcript.html');
    loadTranscript();
  });

  loadTranscript();
})();
