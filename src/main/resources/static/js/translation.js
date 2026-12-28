(async function () {
  const user = await UI.requireAuthAndRenderShell('translation');
  if (!user) return;

  let meetingId = UI.getActiveMeetingId();
  let selectedLang = 'es';

  const controlsCard = document.getElementById('translation-controls-card');
  const targetLangSelect = document.getElementById('target-lang-select');
  const overwriteManual = document.getElementById('overwrite-manual-toggle');
  const translateBtn = document.getElementById('translate-btn');
  const sourceLabel = document.getElementById('source-lang-label');
  const existingRow = document.getElementById('existing-langs-row');
  const warningBox = document.getElementById('translation-warning');
  const rowsMount = document.getElementById('translation-rows-mount');
  const emptyMount = document.getElementById('translation-empty-mount');
  const nextMinutesLink = document.getElementById('next-minutes-link');

  UI.populateLanguageSelect(targetLangSelect, false, selectedLang);

  async function loadTranslationsList() {
    if (!meetingId) return [];
    const list = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/translations`);
    sourceLabel.textContent = `Original Language: ${UI.languageName(list.sourceLanguage)}`;
    existingRow.replaceChildren();
    if (list.translations && list.translations.length > 0) {
      existingRow.appendChild(UI.el('span', { class: 'muted', text: 'Saved translations:' }));
      for (const t of list.translations) {
        existingRow.appendChild(UI.el('button', {
          type: 'button',
          class: `btn btn-sm ${t.targetLanguage === selectedLang ? 'btn-primary' : 'btn-secondary'}`,
          text: `${UI.languageName(t.targetLanguage)} (${t.status})`,
          onclick: () => {
            selectedLang = t.targetLanguage;
            targetLangSelect.value = selectedLang;
            loadTranslationDetail();
          },
        }));
      }
    }
    return list.translations || [];
  }

  async function loadTranslationDetail() {
    rowsMount.replaceChildren();
    emptyMount.replaceChildren();
    warningBox.classList.add('hidden');

    if (!meetingId) {
      controlsCard.classList.add('hidden');
      emptyMount.appendChild(UI.el('div', { class: 'empty-state' },
        UI.el('h3', { text: 'Select a meeting' }),
        UI.el('p', { text: 'Choose a meeting with a transcript to translate it into another language.' }),
        UI.el('a', { href: '/meeting.html', class: 'btn btn-primary', text: 'New Meeting' })
      ));
      return;
    }

    nextMinutesLink.href = `/minutes.html?meetingId=${encodeURIComponent(meetingId)}`;
    controlsCard.classList.remove('hidden');

    try {
      await loadTranslationsList();
      const detail = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/translations/${encodeURIComponent(selectedLang)}`);

      if (!detail.rows || detail.rows.length === 0) {
        emptyMount.appendChild(UI.el('div', { class: 'empty-state' },
          UI.el('h3', { text: 'No transcript available' }),
          UI.el('p', { text: 'Generate or manually add transcript segments before translating.' }),
          UI.el('a', { href: `/transcript.html?meetingId=${encodeURIComponent(meetingId)}`, class: 'btn btn-primary', text: 'Go to Transcript Review' })
        ));
        return;
      }

      if (detail.translation && detail.translation.warningNote) {
        warningBox.textContent = detail.translation.warningNote;
        warningBox.classList.remove('hidden');
      }

      for (const row of detail.rows) {
        const textarea = UI.el('textarea', {
          rows: '3',
          maxlength: '10000',
          placeholder: 'No translation yet — run Translate Transcript or enter manually.',
        }, row.translatedText || '');

        const saveBtn = UI.el('button', {
          type: 'button', class: 'btn btn-secondary btn-sm', text: 'Save Translation',
          onclick: async () => {
            const val = textarea.value.trim();
            if (!val) { UI.toast('Translation text cannot be empty.', 'warn'); return; }
            saveBtn.disabled = true;
            try {
              await API.patch(
                `/api/meetings/${encodeURIComponent(meetingId)}/translations/${encodeURIComponent(selectedLang)}/segments/${encodeURIComponent(row.segmentId)}`,
                { translatedText: val }
              );
              UI.toast('Translation saved (original transcript preserved).', 'success');
              loadTranslationDetail();
            } catch (err) {
              UI.toast(err.message, 'error');
              saveBtn.disabled = false;
            }
          },
        });

        rowsMount.appendChild(UI.el('section', { class: 'card' },
          UI.el('div', { class: 'segment-head' },
            UI.el('div', { class: 'segment-meta' },
              UI.el('span', { class: 'ts-btn', text: `${UI.formatMs(row.startMs)} – ${UI.formatMs(row.endMs)}` }),
              UI.el('strong', { text: row.speakerName }),
              UI.statusBadge(row.status),
              row.isManuallyEdited ? UI.el('span', { class: 'badge badge-info', text: 'Manually Edited' }) : null
            ),
            saveBtn
          ),
          row.errorNote ? UI.el('div', { class: 'alert alert-warn', text: row.errorNote }) : null,
          UI.el('div', { class: 'translation-grid' },
            UI.el('div', {},
              UI.el('div', { class: 'translation-col-label', text: `Original (${detail.sourceLanguage || 'source'})` }),
              UI.el('div', { class: 'translation-orig-box', text: row.originalText })
            ),
            UI.el('div', {},
              UI.el('div', { class: 'translation-col-label translated', text: `Translation (${UI.languageName(selectedLang)})` }),
              textarea
            )
          )
        ));
      }
    } catch (err) {
      UI.toast(err.message || 'Failed to load translations.', 'error');
    }
  }

  targetLangSelect.addEventListener('change', () => {
    selectedLang = targetLangSelect.value;
    loadTranslationDetail();
  });

  translateBtn.addEventListener('click', async () => {
    if (!meetingId) return;
    translateBtn.disabled = true;
    const origLabel = translateBtn.textContent;
    translateBtn.textContent = 'Translating…';
    try {
      const res = await API.post(
        `/api/meetings/${encodeURIComponent(meetingId)}/translations/${encodeURIComponent(selectedLang)}/generate`,
        { overwriteManual: overwriteManual.checked }
      );
      if (res.warningNote) UI.toast(res.warningNote, 'warn');
      else UI.toast(`Translation complete (${res.translatedCount} segment(s)).`, 'success');
      await loadTranslationDetail();
    } catch (err) {
      UI.toast(err.message, 'error');
    } finally {
      translateBtn.disabled = false;
      translateBtn.textContent = origLabel;
    }
  });

  try {
    const caps = await API.get('/api/capabilities');
    UI.renderProviderNotice('provider-banner', 'translation', caps);
  } catch { /* ignore */ }

  await UI.renderMeetingSelector('meeting-selector-mount', meetingId, (nextId) => {
    meetingId = nextId;
    history.replaceState(null, '', nextId ? `/translation.html?meetingId=${encodeURIComponent(nextId)}` : '/translation.html');
    loadTranslationDetail();
  });

  loadTranslationDetail();
})();
