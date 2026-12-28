(async function () {
  const user = await UI.requireAuthAndRenderShell('minutes');
  if (!user) return;

  let meetingId = UI.getActiveMeetingId();
  let state = {
    summary: '',
    discussionPoints: [],
    decisions: [],
    additionalNotes: [],
    actionItems: [],
    approvedAt: null,
  };

  const workspace = document.getElementById('minutes-workspace');
  const emptyMount = document.getElementById('minutes-empty-mount');
  const statusBanner = document.getElementById('minutes-status-banner');
  const infoGrid = document.getElementById('minutes-info-grid');
  const approvalBadge = document.getElementById('minutes-approval-badge');
  const summaryEl = document.getElementById('min-summary');
  const pointsList = document.getElementById('points-list');
  const decisionsList = document.getElementById('decisions-list');
  const notesList = document.getElementById('notes-list');
  const actionContainer = document.getElementById('action-items-container');
  const actionForm = document.getElementById('action-item-form');
  const genBtn = document.getElementById('generate-minutes-btn');
  const saveBtn = document.getElementById('save-minutes-btn');
  const approveBtn = document.getElementById('approve-minutes-btn');
  const nextExportLink = document.getElementById('next-export-link');

  function renderInfo(meeting) {
    infoGrid.replaceChildren(
      UI.el('div', {}, UI.el('div', { class: 'muted', text: 'Title' }), UI.el('strong', { text: meeting.title })),
      UI.el('div', {}, UI.el('div', { class: 'muted', text: 'Date' }), UI.el('strong', { text: meeting.meetingDate })),
      UI.el('div', {}, UI.el('div', { class: 'muted', text: 'Duration' }), UI.el('strong', { text: UI.formatDurationSec(meeting.durationSeconds) })),
      UI.el('div', {}, UI.el('div', { class: 'muted', text: 'Original Language' }), UI.el('strong', { text: UI.languageName(meeting.originalLanguage) })),
      UI.el('div', { style: 'grid-column:span 2;' },
        UI.el('div', { class: 'muted', text: 'Participants' }),
        UI.el('strong', { text: (meeting.participants && meeting.participants.length) ? meeting.participants.join(', ') : 'Not specified' })
      )
    );
  }

  function renderPoints() {
    pointsList.replaceChildren();
    if (state.discussionPoints.length === 0) {
      pointsList.appendChild(UI.el('p', { class: 'muted', text: 'Not specified' }));
      return;
    }
    state.discussionPoints.forEach((pt, idx) => {
      const topicIn = UI.el('input', { type: 'text', value: pt.topic || '', maxlength: '200', placeholder: 'Topic' });
      const detailIn = UI.el('textarea', { rows: '2', maxlength: '2000', placeholder: 'Discussion detail…' }, pt.detail || '');
      topicIn.addEventListener('input', () => { pt.topic = topicIn.value; });
      detailIn.addEventListener('input', () => { pt.detail = detailIn.value; });

      pointsList.appendChild(UI.el('div', { class: 'minutes-list-item' },
        UI.el('div', { class: 'flex-between mb-12' },
          UI.el('strong', { text: `Point ${idx + 1}` }),
          UI.el('button', {
            type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Remove',
            onclick: () => { state.discussionPoints.splice(idx, 1); renderPoints(); },
          })
        ),
        UI.el('div', { class: 'field' }, UI.el('label', { text: 'Topic' }), topicIn),
        UI.el('div', { class: 'field', style: 'margin-bottom:0;' }, UI.el('label', { text: 'Detail' }), detailIn),
        pt.evidenceQuote ? UI.el('div', { class: 'evidence-line', text: `Evidence${pt.sourceTimestampMs != null ? ' [' + UI.formatMs(pt.sourceTimestampMs) + ']' : ''}: "${pt.evidenceQuote}"` }) : null
      ));
    });
  }

  function renderDecisions() {
    decisionsList.replaceChildren();
    if (state.decisions.length === 0) {
      decisionsList.appendChild(UI.el('p', { class: 'muted', text: 'No explicit decisions recorded.' }));
      return;
    }
    state.decisions.forEach((d, idx) => {
      const textIn = UI.el('textarea', { rows: '2', maxlength: '1000', placeholder: 'Confirmed decision…' }, d.decision || '');
      const certSel = UI.el('select', { style: 'width:auto;' },
        UI.el('option', { value: 'explicit', text: 'Explicitly confirmed' }),
        UI.el('option', { value: 'needs_review', text: 'AI interpretation — review' })
      );
      certSel.value = d.certainty || 'explicit';
      textIn.addEventListener('input', () => { d.decision = textIn.value; });
      certSel.addEventListener('change', () => { d.certainty = certSel.value; });

      decisionsList.appendChild(UI.el('div', { class: 'minutes-list-item' },
        UI.el('div', { class: 'flex-between mb-12' },
          certSel,
          UI.el('button', {
            type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Remove',
            onclick: () => { state.decisions.splice(idx, 1); renderDecisions(); },
          })
        ),
        textIn,
        d.evidenceQuote ? UI.el('div', { class: 'evidence-line', text: `Evidence${d.sourceTimestampMs != null ? ' [' + UI.formatMs(d.sourceTimestampMs) + ']' : ''}: "${d.evidenceQuote}"` }) : null
      ));
    });
  }

  function renderNotes() {
    notesList.replaceChildren();
    if (state.additionalNotes.length === 0) {
      notesList.appendChild(UI.el('p', { class: 'muted', text: 'Not specified' }));
      return;
    }
    state.additionalNotes.forEach((n, idx) => {
      const catSel = UI.el('select', { style: 'width:auto;' },
        UI.el('option', { value: 'open_question', text: 'Open Question' }),
        UI.el('option', { value: 'concern', text: 'Concern' }),
        UI.el('option', { value: 'follow_up', text: 'Follow-up' }),
        UI.el('option', { value: 'note', text: 'Note' })
      );
      catSel.value = n.category || 'note';
      const txtIn = UI.el('textarea', { rows: '2', maxlength: '2000', placeholder: 'Note or unresolved question…' }, n.note || '');
      catSel.addEventListener('change', () => { n.category = catSel.value; });
      txtIn.addEventListener('input', () => { n.note = txtIn.value; });

      notesList.appendChild(UI.el('div', { class: 'minutes-list-item' },
        UI.el('div', { class: 'flex-between mb-12' },
          catSel,
          UI.el('button', {
            type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Remove',
            onclick: () => { state.additionalNotes.splice(idx, 1); renderNotes(); },
          })
        ),
        txtIn
      ));
    });
  }

  function renderActionItems() {
    actionContainer.replaceChildren();
    if (state.actionItems.length === 0) {
      actionContainer.appendChild(UI.el('p', { class: 'muted', text: 'No action items specified.' }));
      return;
    }

    const tbody = UI.el('tbody');
    for (const item of state.actionItems) {
      const statusSel = UI.el('select', { style: 'min-width:120px;' },
        UI.el('option', { value: 'pending', text: 'Pending' }),
        UI.el('option', { value: 'in_progress', text: 'In Progress' }),
        UI.el('option', { value: 'completed', text: 'Completed' })
      );
      statusSel.value = item.status || 'pending';
      statusSel.addEventListener('change', async () => {
        try {
          const res = await API.patch(
            `/api/meetings/${encodeURIComponent(meetingId)}/minutes/action-items/${encodeURIComponent(item.id)}`,
            { status: statusSel.value }
          );
          applyMinutes(res.minutes);
          UI.toast('Action item status updated.', 'success');
        } catch (err) { UI.toast(err.message, 'error'); }
      });

      const delBtn = UI.el('button', {
        type: 'button', class: 'btn btn-danger-outline btn-sm', text: 'Delete',
        onclick: async () => {
          try {
            const res = await API.del(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/action-items/${encodeURIComponent(item.id)}`);
            applyMinutes(res.minutes);
            UI.toast('Action item removed.', 'success');
          } catch (err) { UI.toast(err.message, 'error'); }
        },
      });

      tbody.appendChild(UI.el('tr', {},
        UI.el('td', {},
          UI.el('div', { text: item.description }),
          item.evidenceQuote ? UI.el('div', { class: 'evidence-line', text: `Evidence: "${item.evidenceQuote}"` }) : null
        ),
        UI.el('td', { text: item.responsiblePerson || 'Not specified' }),
        UI.el('td', { text: item.deadline || 'Not specified' }),
        UI.el('td', {}, statusSel),
        UI.el('td', {}, delBtn)
      ));
    }

    actionContainer.appendChild(UI.el('div', { class: 'table-wrap' },
      UI.el('table', { class: 'data-table' },
        UI.el('thead', {}, UI.el('tr', {},
          UI.el('th', { text: 'Task' }),
          UI.el('th', { text: 'Responsible' }),
          UI.el('th', { text: 'Deadline' }),
          UI.el('th', { text: 'Status' }),
          UI.el('th', { text: '' })
        )),
        tbody
      )
    ));
  }

  function applyMinutes(min) {
    if (!min) {
      state = { summary: '', discussionPoints: [], decisions: [], additionalNotes: [], actionItems: [], approvedAt: null };
      approvalBadge.replaceChildren(UI.el('span', { class: 'badge badge-neutral', text: 'Not drafted' }));
      approveBtn.textContent = 'Review & Approve';
    } else {
      state = {
        summary: min.summary || '',
        discussionPoints: (min.discussionPoints || []).map((x) => Object.assign({}, x)),
        decisions: (min.decisions || []).map((x) => Object.assign({}, x)),
        additionalNotes: (min.additionalNotes || []).map((x) => Object.assign({}, x)),
        actionItems: min.actionItems || [],
        approvedAt: min.approvedAt || null,
      };
      if (min.approvedAt) {
        approvalBadge.replaceChildren(UI.el('span', { class: 'badge badge-success', text: `Approved · ${new Date(min.approvedAt).toLocaleDateString()}` }));
        approveBtn.textContent = 'Revoke Approval';
        approveBtn.className = 'btn btn-secondary';
      } else {
        approvalBadge.replaceChildren(UI.el('span', { class: 'badge badge-warn', text: 'Pending Human Review' }));
        approveBtn.textContent = 'Review & Approve';
        approveBtn.className = 'btn btn-success';
      }
    }
    summaryEl.value = state.summary;
    renderPoints();
    renderDecisions();
    renderNotes();
    renderActionItems();
  }

  async function loadMinutes() {
    emptyMount.replaceChildren();
    statusBanner.replaceChildren();
    if (!meetingId) {
      workspace.classList.add('hidden');
      genBtn.disabled = true;
      saveBtn.disabled = true;
      approveBtn.disabled = true;
      emptyMount.appendChild(UI.el('div', { class: 'empty-state' },
        UI.el('h3', { text: 'Select a meeting' }),
        UI.el('p', { text: 'Choose a meeting to draft, review, and approve structured meeting minutes.' }),
        UI.el('a', { href: '/meeting.html', class: 'btn btn-primary', text: 'New Meeting' })
      ));
      return;
    }

    nextExportLink.href = `/export.html?meetingId=${encodeURIComponent(meetingId)}`;
    genBtn.disabled = false;
    saveBtn.disabled = false;
    approveBtn.disabled = false;

    try {
      const resp = await API.get(`/api/meetings/${encodeURIComponent(meetingId)}/minutes`);
      workspace.classList.remove('hidden');
      renderInfo(resp.meeting);
      applyMinutes(resp.minutes);

      if (resp.transcriptUpdatedSinceApproval) {
        statusBanner.appendChild(UI.el('div', { class: 'alert alert-warn' },
          UI.el('strong', { text: 'Transcript Updated Since Approval' }),
          UI.el('span', { text: 'The transcript was modified after these minutes were approved. Review the minutes again before exporting.' })
        ));
      } else if (resp.minutes && resp.minutes.isAiGenerated) {
        statusBanner.appendChild(UI.el('div', { class: 'alert alert-info' },
          UI.el('strong', { text: `AI-Generated Draft (${resp.minutes.provider} · ${resp.minutes.model})` }),
          UI.el('span', { text: 'Verify every decision, owner, and deadline against the evidence quotes before clicking Review & Approve.' })
        ));
      }
    } catch (err) {
      UI.toast(err.message || 'Failed to load minutes.', 'error');
    }
  }

  async function saveSections() {
    const cleanPoints = state.discussionPoints.filter((p) => p.topic && p.topic.trim());
    const cleanDecisions = state.decisions.filter((d) => d.decision && d.decision.trim());
    const cleanNotes = state.additionalNotes.filter((n) => n.note && n.note.trim());

    const res = await API.put(`/api/meetings/${encodeURIComponent(meetingId)}/minutes`, {
      summary: summaryEl.value,
      discussionPoints: cleanPoints,
      decisions: cleanDecisions,
      additionalNotes: cleanNotes,
    });
    applyMinutes(res.minutes);
    UI.toast('Meeting minutes saved.', 'success');
  }

  saveBtn.addEventListener('click', async () => {
    saveBtn.disabled = true;
    try { await saveSections(); }
    catch (err) { UI.toast(err.message, 'error'); }
    finally { saveBtn.disabled = false; }
  });

  genBtn.addEventListener('click', async () => {
    genBtn.disabled = true;
    const origLabel = genBtn.textContent;
    genBtn.textContent = 'Generating…';
    const run = async (forceOverwrite) => {
      const resp = await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/generate`, { forceOverwrite });
      applyMinutes(resp.minutes);
      UI.toast('Draft meeting minutes generated. Please review carefully before approving.', 'success');
      loadMinutes();
    };
    try {
      await run(false);
    } catch (err) {
      if (err.code === 'MANUAL_EDITS_EXIST') {
        const ok = await UI.confirmDialog({
          title: 'Overwrite Manual Minutes Edits?',
          message: err.message,
          confirmLabel: 'Overwrite & Regenerate',
          danger: true,
        });
        if (ok) {
          try { await run(true); } catch (e2) { UI.toast(e2.message, 'error'); }
        }
      } else {
        UI.toast(err.message, 'error');
      }
    } finally {
      genBtn.disabled = false;
      genBtn.textContent = origLabel;
    }
  });

  approveBtn.addEventListener('click', async () => {
    if (!meetingId) return;
    if (state.approvedAt) {
      try {
        const res = await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/revoke-approval`);
        applyMinutes(res.minutes);
        UI.toast('Approval revoked.', 'warn');
      } catch (err) { UI.toast(err.message, 'error'); }
      return;
    }

    const ok = await UI.confirmDialog({
      title: 'Approve Meeting Minutes for Export?',
      message: 'Confirm that you have reviewed the summary, decisions, action items, owners, and deadlines against the actual transcript.',
      confirmLabel: 'Confirm & Approve',
    });
    if (!ok) return;
    try {
      await saveSections();
      const res = await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/approve`);
      applyMinutes(res.minutes);
      UI.toast('Minutes approved! Ready for PDF/DOCX export.', 'success');
    } catch (err) { UI.toast(err.message, 'error'); }
  });

  document.getElementById('add-point-btn').addEventListener('click', () => {
    state.discussionPoints.push({ topic: '', detail: '', evidenceQuote: null, sourceTimestampMs: null });
    renderPoints();
  });
  document.getElementById('add-decision-btn').addEventListener('click', () => {
    state.decisions.push({ decision: '', evidenceQuote: null, sourceTimestampMs: null, certainty: 'explicit' });
    renderDecisions();
  });
  document.getElementById('add-note-btn').addEventListener('click', () => {
    state.additionalNotes.push({ note: '', category: 'note', evidenceQuote: null });
    renderNotes();
  });

  document.getElementById('open-action-form-btn').addEventListener('click', () => actionForm.classList.remove('hidden'));
  document.getElementById('cancel-action-btn').addEventListener('click', () => actionForm.classList.add('hidden'));

  actionForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const desc = document.getElementById('ai-desc').value.trim();
    if (!desc) { UI.toast('Task description is required.', 'warn'); return; }
    try {
      const res = await API.post(`/api/meetings/${encodeURIComponent(meetingId)}/minutes/action-items`, {
        description: desc,
        responsiblePerson: document.getElementById('ai-owner').value.trim() || null,
        deadline: document.getElementById('ai-deadline').value.trim() || null,
        status: document.getElementById('ai-status').value,
      });
      actionForm.reset();
      actionForm.classList.add('hidden');
      applyMinutes(res.minutes);
      UI.toast('Action item added.', 'success');
    } catch (err) { UI.toast(err.message, 'error'); }
  });

  try {
    const caps = await API.get('/api/capabilities');
    UI.renderProviderNotice('provider-banner', 'minutes', caps);
  } catch { /* ignore */ }

  await UI.renderMeetingSelector('meeting-selector-mount', meetingId, (nextId) => {
    meetingId = nextId;
    history.replaceState(null, '', nextId ? `/minutes.html?meetingId=${encodeURIComponent(nextId)}` : '/minutes.html');
    loadMinutes();
  });

  loadMinutes();
})();
