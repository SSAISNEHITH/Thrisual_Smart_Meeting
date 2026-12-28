(async function () {
  const user = await UI.requireAuthAndRenderShell('export');
  if (!user) return;

  let meetingId = UI.getActiveMeetingId();

  const workspace = document.getElementById('export-workspace');
  const emptyMount = document.getElementById('export-empty-mount');
  const errorBox = document.getElementById('export-error');
  const txStatus = document.getElementById('tx-export-status');
  const minStatus = document.getElementById('min-export-status');
  const contentSelect = document.getElementById('export-tx-content');
  const langField = document.getElementById('export-lang-field');
  const langSelect = document.getElementById('export-tx-language');
  const txPdfBtn = document.getElementById('export-tx-pdf-btn');
  const txDocxBtn = document.getElementById('export-tx-docx-btn');
  const minPdfBtn = document.getElementById('export-min-pdf-btn');
  const minDocxBtn = document.getElementById('export-min-docx-btn');
  const approveLink = document.getElementById('goto-approve-link');

  function showError(msg) {
    errorBox.textContent = msg;
    errorBox.classList.remove('hidden');
  }

  function toggleLangField() {
    const needsLang = contentSelect.value === 'translation' || contentSelect.value === 'both';
    langField.classList.toggle('hidden', !needsLang);
  }

  contentSelect.addEventListener('change', toggleLangField);

  async function loadExportState() {
    errorBox.classList.add('hidden');
    emptyMount.replaceChildren();
    txStatus.replaceChildren();
    minStatus.replaceChildren();
    approveLink.classList.add('hidden');

    if (!meetingId) {
      workspace.classList.add('hidden');
      emptyMount.appendChild(UI.el('div', { class: 'empty-state' },
        UI.el('h3', { text: 'Select a meeting to export' }),
        UI.el('p', { text: 'Choose a meeting above to download its transcript or approved minutes as PDF or DOCX.' }),
        UI.el('a', { href: '/meeting.html', class: 'btn btn-primary', text: 'New Meeting' })
      ));
      return;
    }

    try {
      const m = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}`);
      workspace.classList.remove('hidden');

      const hasTx = Boolean(m.transcript);
      txPdfBtn.disabled = !hasTx;
      txDocxBtn.disabled = !hasTx;

      if (!hasTx) {
        txStatus.appendChild(UI.el('div', { class: 'alert alert-warn', text: 'No transcript exists yet for this meeting.' }));
      } else {
        txStatus.appendChild(UI.el('div', { class: 'alert alert-success', text: `Transcript ready (${m.translations.length} translation(s) available).` }));
      }

      langSelect.replaceChildren();
      if (m.translations && m.translations.length > 0) {
        for (const t of m.translations) {
          langSelect.appendChild(UI.el('option', { value: t.targetLanguage, text: `${UI.languageName(t.targetLanguage)} (${t.status})` }));
        }
        contentSelect.querySelector('option[value="translation"]').disabled = false;
        contentSelect.querySelector('option[value="both"]').disabled = false;
      } else {
        langSelect.appendChild(UI.el('option', { value: '', text: 'No translations available' }));
        contentSelect.value = 'original';
        contentSelect.querySelector('option[value="translation"]').disabled = true;
        contentSelect.querySelector('option[value="both"]').disabled = true;
      }
      toggleLangField();

      const hasMinutes = Boolean(m.minutes);
      const isApproved = Boolean(m.minutes && m.minutes.approvedAt);
      minPdfBtn.disabled = !isApproved;
      minDocxBtn.disabled = !isApproved;
      approveLink.href = `/minutes.html?meetingId=${encodeURIComponent(meetingId)}`;

      if (!hasMinutes) {
        minStatus.appendChild(UI.el('div', { class: 'alert alert-warn', text: 'No meeting minutes drafted yet.' }));
        approveLink.textContent = 'Create Meeting Minutes';
        approveLink.classList.remove('hidden');
      } else if (!isApproved) {
        minStatus.appendChild(UI.el('div', { class: 'alert alert-warn', text: 'Minutes must be reviewed and approved before exporting.' }));
        approveLink.textContent = 'Review & Approve Minutes';
        approveLink.classList.remove('hidden');
      } else {
        minStatus.appendChild(UI.el('div', { class: 'alert alert-success', text: `Approved on ${new Date(m.minutes.approvedAt).toLocaleString()}. Ready to export.` }));
      }
    } catch (err) {
      showError(err.message || 'Failed to inspect export readiness.');
    }
  }

  async function downloadTranscript(format) {
    errorBox.classList.add('hidden');
    const content = contentSelect.value;
    const qs = new URLSearchParams({ format, content });
    if (content === 'translation' || content === 'both') {
      if (!langSelect.value) { showError('No translation language selected.'); return; }
      qs.set('language', langSelect.value);
    }
    const btn = format === 'pdf' ? txPdfBtn : txDocxBtn;
    btn.disabled = true;
    try {
      const filename = await API.download(`/api/meetings/${encodeURIComponent(meetingId)}/export/transcript?${qs.toString()}`, `transcript.${format}`);
      UI.toast(`Downloaded ${filename}`, 'success');
    } catch (err) {
      showError(err.message);
    } finally {
      btn.disabled = false;
    }
  }

  async function downloadMinutes(format) {
    errorBox.classList.add('hidden');
    const btn = format === 'pdf' ? minPdfBtn : minDocxBtn;
    btn.disabled = true;
    try {
      const filename = await API.download(`/api/meetings/${encodeURIComponent(meetingId)}/export/minutes?format=${format}`, `minutes.${format}`);
      UI.toast(`Downloaded ${filename}`, 'success');
    } catch (err) {
      showError(err.message);
    } finally {
      btn.disabled = false;
    }
  }

  txPdfBtn.addEventListener('click', () => downloadTranscript('pdf'));
  txDocxBtn.addEventListener('click', () => downloadTranscript('docx'));
  minPdfBtn.addEventListener('click', () => downloadMinutes('pdf'));
  minDocxBtn.addEventListener('click', () => downloadMinutes('docx'));

  await UI.renderMeetingSelector('meeting-selector-mount', meetingId, (nextId) => {
    meetingId = nextId;
    history.replaceState(null, '', nextId ? `/export.html?meetingId=${encodeURIComponent(nextId)}` : '/export.html');
    loadExportState();
  });

  loadExportState();
})();
