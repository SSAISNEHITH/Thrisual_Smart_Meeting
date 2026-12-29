(async function () {
  const user = await UI.requireAuthAndRenderShell('dashboard');
  if (!user) return;

  const statTotal = document.getElementById('stat-total');
  const statTranscribed = document.getElementById('stat-transcribed');
  const statMinutes = document.getElementById('stat-minutes');
  const statApproved = document.getElementById('stat-approved');
  const container = document.getElementById('meetings-container');
  const paginationBar = document.getElementById('pagination-bar');
  const errorBox = document.getElementById('dashboard-error');
  const searchForm = document.getElementById('search-form');
  const searchInput = document.getElementById('search-input');
  const statusFilter = document.getElementById('status-filter');

  let currentPage = 1;
  let currentSearch = '';
  let currentStatus = '';

  function showError(msg) {
    errorBox.textContent = msg;
    errorBox.classList.remove('hidden');
  }

  async function loadDashboard() {
    errorBox.classList.add('hidden');
    container.replaceChildren(UI.el('p', { class: 'muted', text: 'Loading meetings…' }));

    try {
      const qs = new URLSearchParams({ page: String(currentPage), limit: '15' });
      if (currentSearch) qs.set('search', currentSearch);
      if (currentStatus) qs.set('status', currentStatus);
      const data = await API.get(`/api/meetings?${qs.toString()}`);

      statTotal.textContent = String(data.stats.totalMeetings);
      statTranscribed.textContent = String(data.stats.transcribedMeetings);
      statMinutes.textContent = String(data.stats.meetingsWithMinutes);
      statApproved.textContent = String(data.stats.approvedMinutes);

      container.replaceChildren();
      paginationBar.replaceChildren();
      paginationBar.classList.add('hidden');

      if (!data.meetings || data.meetings.length === 0) {
        if (currentSearch || currentStatus) {
          container.appendChild(UI.el('div', { class: 'empty-state' },
            UI.el('h3', { text: 'No matching meetings' }),
            UI.el('p', { text: 'No meetings matched the active search or status filter.' }),
            UI.el('button', {
              type: 'button', class: 'btn btn-secondary', text: 'Clear Filters',
              onclick: () => {
                currentSearch = '';
                currentStatus = '';
                searchInput.value = '';
                if (statusFilter) statusFilter.value = '';
                currentPage = 1;
                loadDashboard();
              },
            })
          ));
        } else {
          container.appendChild(UI.el('div', { class: 'empty-state' },
            UI.el('h3', { text: 'No meetings yet' }),
            UI.el('p', { text: 'Create your first meeting to record or upload audio, generate transcripts, translate content, and export approved minutes.' }),
            UI.el('a', { href: '/meeting.html', class: 'btn btn-primary', text: 'Create Your First Meeting' })
          ));
        }
        return;
      }

      const tbody = UI.el('tbody');
      for (const m of data.meetings) {
        const openBtn = UI.el('a', {
          href: `/meeting.html?meetingId=${encodeURIComponent(m.id)}`,
          class: 'btn btn-secondary btn-sm',
          text: 'Open',
          onclick: () => UI.setActiveMeetingId(m.id),
        });
        const txBtn = UI.el('a', {
          href: `/transcript.html?meetingId=${encodeURIComponent(m.id)}`,
          class: 'btn btn-secondary btn-sm',
          text: 'Transcript',
          onclick: () => UI.setActiveMeetingId(m.id),
        });
        const delBtn = UI.el('button', {
          type: 'button',
          class: 'btn btn-danger-outline btn-sm',
          text: 'Delete',
          onclick: async () => {
            const ok = await UI.confirmDialog({
              title: 'Delete Meeting?',
              message: `Permanently delete "${m.title}", its stored audio files, transcript, translations, and minutes from local storage and MySQL?`,
              confirmLabel: 'Delete Permanently',
              danger: true,
            });
            if (!ok) return;
            try {
              const res = await API.del(`/api/meetings/${encodeURIComponent(m.id)}`);
              if (UI.getActiveMeetingId() === m.id) UI.setActiveMeetingId('');
              UI.toast(`Meeting deleted (${res.audioFilesRemoved} audio file(s) removed).`, 'success');
              loadDashboard();
            } catch (err) {
              UI.toast(err.message, 'error');
            }
          },
        });

        const txBadge = m.hasTranscript ? UI.el('span', { class: 'badge badge-success', text: 'Available' })
          : UI.el('span', { class: 'badge badge-neutral', text: 'None' });
        const minBadge = m.minutesApprovedAt ? UI.el('span', { class: 'badge badge-success', text: 'Approved' })
          : m.hasMinutes ? UI.el('span', { class: 'badge badge-warn', text: 'Draft' })
            : UI.el('span', { class: 'badge badge-neutral', text: 'None' });

        tbody.appendChild(UI.el('tr', {},
          UI.el('td', {},
            UI.el('strong', { text: m.title }),
            UI.el('div', { class: 'muted', text: `${m.participantCount} participant(s) · ${m.audioCount} audio file(s)` })
          ),
          UI.el('td', { text: m.meetingDate }),
          UI.el('td', {}, UI.statusBadge(m.status)),
          UI.el('td', {}, txBadge),
          UI.el('td', {}, minBadge),
          UI.el('td', {}, UI.el('div', { class: 'btn-row' }, openBtn, txBtn, delBtn))
        ));
      }

      const table = UI.el('table', { class: 'data-table' },
        UI.el('thead', {},
          UI.el('tr', {},
            UI.el('th', { text: 'Meeting Title' }),
            UI.el('th', { text: 'Date' }),
            UI.el('th', { text: 'Status' }),
            UI.el('th', { text: 'Transcript' }),
            UI.el('th', { text: 'Minutes' }),
            UI.el('th', { text: 'Actions' })
          )
        ),
        tbody
      );
      container.appendChild(UI.el('div', { class: 'table-wrap' }, table));

      const p = data.pagination;
      if (p.totalPages > 1) {
        paginationBar.classList.remove('hidden');
        paginationBar.appendChild(UI.el('span', { class: 'muted', text: `Page ${p.page} of ${p.totalPages} (${p.total} total)` }));
        if (p.page > 1) {
          paginationBar.appendChild(UI.el('button', {
            type: 'button', class: 'btn btn-secondary btn-sm', text: 'Previous',
            onclick: () => { currentPage = p.page - 1; loadDashboard(); },
          }));
        }
        if (p.page < p.totalPages) {
          paginationBar.appendChild(UI.el('button', {
            type: 'button', class: 'btn btn-secondary btn-sm', text: 'Next',
            onclick: () => { currentPage = p.page + 1; loadDashboard(); },
          }));
        }
      }
    } catch (err) {
      container.replaceChildren();
      showError(err.message || 'Failed to load meetings.');
    }
  }

  searchForm.addEventListener('submit', (e) => {
    e.preventDefault();
    currentSearch = searchInput.value.trim();
    currentStatus = statusFilter ? statusFilter.value : '';
    currentPage = 1;
    loadDashboard();
  });

  if (statusFilter) {
    statusFilter.addEventListener('change', () => {
      currentStatus = statusFilter.value;
      currentPage = 1;
      loadDashboard();
    });
  }

  loadDashboard();
})();
