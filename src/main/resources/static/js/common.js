/**
 * Shared UI helpers, navigation shell, auth guard, active meeting selector, toasts, and safe DOM builders.
 * Uses textContent/createElement to prevent XSS strictly.
 */
(function () {
  const NAV_ITEMS = [
    { id: 'dashboard', label: 'Dashboard', href: '/dashboard.html', icon: 'M3 12l2-2m0 0l7-7 7 7M5 10v10a1 1 0 001 1h3m10-11l2 2m-2-2v10a1 1 0 01-1 1h-3m-6 0a1 1 0 001-1v-4a1 1 0 011-1h2a1 1 0 011 1v4a1 1 0 001 1m-6 0h6' },
    { id: 'meeting', label: 'New Meeting', href: '/meeting.html', icon: 'M12 4v16m8-8H4' },
    { id: 'transcript', label: 'Transcript Review', href: '/transcript.html', icon: 'M9 12h6m-6 4h6m2 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z' },
    { id: 'translation', label: 'Translation', href: '/translation.html', icon: 'M3 5h12M9 3v2m1.048 9.5A18.022 18.022 0 016.412 9m6.088 9h7M11 21l5-10 5 10M12.751 5C11.783 10.77 8.07 15.61 3 18.129' },
    { id: 'minutes', label: 'Meeting Minutes', href: '/minutes.html', icon: 'M9 5H7a2 2 0 00-2 2v12a2 2 0 002 2h10a2 2 0 002-2V7a2 2 0 00-2-2h-2M9 5a2 2 0 002 2h2a2 2 0 002-2M9 5a2 2 0 012-2h2a2 2 0 012 2m-6 9l2 2 4-4' },
    { id: 'export', label: 'Export', href: '/export.html', icon: 'M4 16v1a3 3 0 003 3h10a3 3 0 003-3v-1m-4-4l-4 4m0 0l-4-4m4 4V4' },
  ];

  const LANGUAGES = [
    { code: 'en', name: 'English' },
    { code: 'es', name: 'Spanish' },
    { code: 'fr', name: 'French' },
    { code: 'de', name: 'German' },
    { code: 'it', name: 'Italian' },
    { code: 'pt', name: 'Portuguese' },
    { code: 'hi', name: 'Hindi' },
    { code: 'te', name: 'Telugu' },
    { code: 'ta', name: 'Tamil' },
    { code: 'bn', name: 'Bengali' },
    { code: 'ar', name: 'Arabic' },
    { code: 'zh-CN', name: 'Chinese (Simplified)' },
    { code: 'ja', name: 'Japanese' },
    { code: 'ko', name: 'Korean' },
    { code: 'ru', name: 'Russian' },
    { code: 'nl', name: 'Dutch' },
    { code: 'tr', name: 'Turkish' },
  ];

  function el(tag, attrs, ...children) {
    const node = document.createElement(tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (v === null || v === undefined || v === false) continue;
        if (k === 'class') node.className = v;
        else if (k === 'text') node.textContent = v;
        else if (k.startsWith('on') && typeof v === 'function') node.addEventListener(k.slice(2), v);
        else node.setAttribute(k, v === true ? '' : String(v));
      }
    }
    for (const child of children.flat()) {
      if (child === null || child === undefined || child === false) continue;
      if (typeof child === 'string' || typeof child === 'number') {
        node.appendChild(document.createTextNode(String(child)));
      } else {
        node.appendChild(child);
      }
    }
    return node;
  }

  function svgIcon(pathData) {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    const path = document.createElementNS(ns, 'path');
    path.setAttribute('d', pathData);
    svg.appendChild(path);
    return svg;
  }

  function formatMs(ms) {
    const totalSec = Math.max(0, Math.floor((Number(ms) || 0) / 1000));
    const h = Math.floor(totalSec / 3600);
    const m = Math.floor((totalSec % 3600) / 60);
    const s = totalSec % 60;
    const mm = String(m).padStart(2, '0');
    const ss = String(s).padStart(2, '0');
    return h > 0 ? `${String(h).padStart(2, '0')}:${mm}:${ss}` : `${mm}:${ss}`;
  }

  function formatDurationSec(sec) {
    if (sec === null || sec === undefined || !Number.isFinite(Number(sec))) return 'Not specified';
    return formatMs(Number(sec) * 1000);
  }

  function formatBytes(bytes) {
    const n = Number(bytes) || 0;
    if (n < 1024) return `${n} B`;
    if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
    return `${(n / (1024 * 1024)).toFixed(2)} MB`;
  }

  function parseTimestampToMs(str) {
    const clean = String(str || '').trim();
    if (!clean) return null;
    const parts = clean.split(':').map((p) => Number(p));
    if (parts.some((n) => !Number.isFinite(n) || n < 0)) return null;
    if (parts.length === 1) return Math.round(parts[0] * 1000);
    if (parts.length === 2) return Math.round((parts[0] * 60 + parts[1]) * 1000);
    if (parts.length === 3) return Math.round((parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000);
    return null;
  }

  function statusBadge(status) {
    const map = {
      draft: ['Draft', 'badge-neutral'],
      audio_ready: ['Audio Ready', 'badge-info'],
      transcribing: ['Processing', 'badge-warn'],
      transcribed: ['Transcribed', 'badge-success'],
      failed: ['Failed', 'badge-danger'],
      completed: ['Completed', 'badge-success'],
      partial: ['Partial', 'badge-warn'],
      manual: ['Manual', 'badge-info'],
      translated: ['Translated', 'badge-success'],
      uncertain: ['Review Needed', 'badge-warn'],
      untranslated: ['Untranslated', 'badge-neutral'],
      pending: ['Pending', 'badge-warn'],
      in_progress: ['In Progress', 'badge-info'],
      approved: ['Approved', 'badge-success'],
    };
    const entry = map[status] || [String(status || 'Unknown'), 'badge-neutral'];
    return el('span', { class: `badge ${entry[1]}`, text: entry[0] });
  }

  function getActiveMeetingId() {
    const params = new URLSearchParams(window.location.search);
    const fromUrl = params.get('meetingId');
    if (fromUrl) {
      sessionStorage.setItem('mm_active_meeting', fromUrl);
      return fromUrl;
    }
    return sessionStorage.getItem('mm_active_meeting') || '';
  }

  function setActiveMeetingId(id) {
    if (id) sessionStorage.setItem('mm_active_meeting', id);
    else sessionStorage.removeItem('mm_active_meeting');
  }

  function toast(message, type = 'info') {
    let container = document.getElementById('toast-container');
    if (!container) {
      container = el('div', { id: 'toast-container', class: 'toast-container', 'aria-live': 'polite' });
      document.body.appendChild(container);
    }
    const item = el('div', { class: `toast ${type}`, text: message });
    container.appendChild(item);
    setTimeout(() => item.remove(), type === 'error' ? 6000 : 3800);
  }

  function confirmDialog({ title, message, confirmLabel = 'Confirm', danger = false }) {
    return new Promise((resolve) => {
      const overlay = el('div', { class: 'modal-overlay', role: 'dialog', 'aria-modal': 'true' });
      const close = (result) => { overlay.remove(); resolve(result); };
      const box = el('div', { class: 'modal-box' },
        el('h3', { text: title }),
        el('p', { text: message }),
        el('div', { class: 'btn-row', style: 'justify-content: flex-end;' },
          el('button', { class: 'btn btn-secondary', type: 'button', text: 'Cancel', onclick: () => close(false) }),
          el('button', { class: `btn ${danger ? 'btn-danger' : 'btn-primary'}`, type: 'button', text: confirmLabel, onclick: () => close(true) })
        )
      );
      overlay.appendChild(box);
      overlay.addEventListener('click', (e) => { if (e.target === overlay) close(false); });
      document.body.appendChild(overlay);
    });
  }

  async function requireAuthAndRenderShell(activePageId) {
    let status;
    try {
      status = await API.get('/api/auth/status');
      API.setCsrfToken(status.csrfToken);
    } catch {
      window.location.href = '/index.html';
      return null;
    }

    if (!status.authenticated) {
      window.location.href = '/index.html';
      return null;
    }

    const activeId = getActiveMeetingId();
    const mount = document.getElementById('app-shell-mount');
    if (mount) {
      const backdrop = el('div', { class: 'sidebar-backdrop', id: 'sidebar-backdrop' });
      const navLinks = NAV_ITEMS.map((item) => {
        const href = (item.id !== 'dashboard' && item.id !== 'meeting' && activeId)
          ? `${item.href}?meetingId=${encodeURIComponent(activeId)}`
          : item.href;
        return el('a', {
          href,
          class: `nav-link${item.id === activePageId ? ' active' : ''}`,
        }, svgIcon(item.icon), el('span', { text: item.label }));
      });

      const logoutBtn = el('button', {
        type: 'button',
        class: 'btn btn-secondary btn-sm',
        text: 'Sign out',
        onclick: async () => {
          try { await API.post('/api/auth/logout'); } catch { /* ignore */ }
          sessionStorage.removeItem('mm_active_meeting');
          window.location.href = '/index.html';
        },
      });

      const sidebar = el('aside', { class: 'sidebar', id: 'sidebar' },
        el('div', { class: 'sidebar-brand' },
          el('a', { href: '/dashboard.html' },
            el('img', { src: '/images/logo.svg', alt: 'MeetScribe logo' }),
            el('div', {},
              el('div', { class: 'brand-name', text: 'MeetScribe' }),
              el('div', { class: 'brand-sub', text: 'Listen. Understand. Document.' })
            )
          )
        ),
        el('nav', { class: 'sidebar-nav', 'aria-label': 'Primary Navigation' },
          el('div', { class: 'nav-section-label', text: 'Workflow' }),
          ...navLinks
        ),
        el('div', { class: 'sidebar-footer' },
          el('div', { class: 'user-pill' },
            el('div', { class: 'user-info' },
              el('div', { class: 'user-name', text: status.user.displayName }),
              el('div', { class: 'user-email', text: status.user.email })
            )
          ),
          logoutBtn
        )
      );

      const menuBtn = el('button', {
        type: 'button',
        class: 'btn btn-secondary btn-sm',
        text: 'Menu',
        'aria-label': 'Open navigation menu',
        onclick: () => {
          sidebar.classList.toggle('open');
          backdrop.classList.toggle('open');
        },
      });
      backdrop.addEventListener('click', () => {
        sidebar.classList.remove('open');
        backdrop.classList.remove('open');
      });

      const topbar = el('header', { class: 'mobile-topbar' },
        el('div', { style: 'display:flex;align-items:center;gap:8px;' },
          el('img', { src: '/images/logo.svg', alt: 'MeetScribe logo', style: 'width:26px;height:26px;' }),
          el('strong', { text: 'MeetScribe' })
        ),
        menuBtn
      );

      mount.prepend(topbar, backdrop, sidebar);

      const mainEl = mount.querySelector('main.main-content');
      if (mainEl && !mainEl.querySelector('.app-footer')) {
        mainEl.appendChild(
          el('footer', { class: 'app-footer' },
            el('strong', { text: 'MeetScribe' }),
            document.createTextNode(' — AI-Powered Meeting Intelligence Platform · Listen. Understand. Document.')
          )
        );
      }
    }

    return status.user;
  }

  async function renderMeetingSelector(containerId, currentMeetingId, onChange) {
    const container = document.getElementById(containerId);
    if (!container) return [];
    const data = await API.get('/api/meetings?page=1&limit=50');
    const meetings = data.meetings || [];
    container.replaceChildren();

    if (meetings.length === 0) {
      return [];
    }

    const select = el('select', { id: 'meeting-context-select', 'aria-label': 'Select active meeting' });
    select.appendChild(el('option', { value: '', text: '— Select a meeting —' }));
    for (const m of meetings) {
      const opt = el('option', { value: m.id, text: `${m.title} (${m.meetingDate})` });
      if (m.id === currentMeetingId) opt.selected = true;
      select.appendChild(opt);
    }
    select.addEventListener('change', () => {
      const nextId = select.value;
      setActiveMeetingId(nextId);
      if (onChange) onChange(nextId);
    });

    const bar = el('div', { class: 'meeting-context-bar' },
      el('div', { style: 'display:flex;align-items:center;gap:10px;flex-wrap:wrap;flex:1;' },
        el('label', { for: 'meeting-context-select', text: 'Active Meeting:' }),
        select
      ),
      el('a', { href: '/meeting.html', class: 'btn btn-secondary btn-sm', text: '+ New Meeting' })
    );
    container.appendChild(bar);
    return meetings;
  }

  function renderProviderNotice(containerId, capabilityKey, capabilities) {
    const container = document.getElementById(containerId);
    if (!container || !capabilities) return;
    container.replaceChildren();
    const cap = capabilities[capabilityKey];
    if (!cap) return;

    if (!cap.configured) {
      container.appendChild(
        el('div', { class: 'alert alert-warn', role: 'status' },
          el('strong', { text: `External AI Provider Not Configured (${capabilityKey})` }),
          el('span', { text: cap.note }),
          el('span', { class: 'muted', text: 'No simulated or fake results will be generated. Manual authoring and editing remain available.' })
        )
      );
    } else {
      container.appendChild(
        el('div', { class: 'alert alert-info', role: 'status' },
          el('strong', { text: `Active AI Provider: ${cap.provider} (${cap.model})` }),
          el('span', { text: cap.note })
        )
      );
    }
  }

  function populateLanguageSelect(selectEl, includeBlank = false, selectedCode = '') {
    selectEl.replaceChildren();
    if (includeBlank) {
      selectEl.appendChild(el('option', { value: '', text: 'Auto-detect language' }));
    }
    for (const lang of LANGUAGES) {
      const opt = el('option', { value: lang.code, text: `${lang.name} (${lang.code})` });
      if (lang.code === selectedCode) opt.selected = true;
      selectEl.appendChild(opt);
    }
  }

  function languageName(code) {
    if (!code) return 'Not specified';
    const found = LANGUAGES.find((l) => l.code.toLowerCase() === code.toLowerCase());
    return found ? `${found.name} (${found.code})` : code;
  }

  window.UI = {
    el,
    formatMs,
    formatDurationSec,
    formatBytes,
    parseTimestampToMs,
    statusBadge,
    getActiveMeetingId,
    setActiveMeetingId,
    toast,
    confirmDialog,
    requireAuthAndRenderShell,
    renderMeetingSelector,
    renderProviderNotice,
    populateLanguageSelect,
    languageName,
  };
})();
