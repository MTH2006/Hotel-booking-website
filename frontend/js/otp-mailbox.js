(() => {
  'use strict';

  // Use native Mailpit path /api/v1 when hosted on Mailpit UI port (8025),
  // or /mailpit-api when opened via frontend nginx on port 3000.
  const API_BASE = window.location.pathname.includes('otp-mailbox')
    ? '/mailpit-api'
    : '/api/v1';

  const mailboxBody = document.getElementById('mailboxBody');
  const inboxListEl = document.getElementById('inboxList');
  const inboxCountBadge = document.getElementById('inboxCountBadge');
  const readerEmpty = document.getElementById('readerEmpty');
  const readerContent = document.getElementById('readerContent');
  const emailHtmlFrame = document.getElementById('emailHtmlFrame');
  const emailTextFallback = document.getElementById('emailTextFallback');
  const emailCanvasScroll = document.getElementById('emailCanvasScroll');

  const metaTo = document.getElementById('metaTo');
  const metaFrom = document.getElementById('metaFrom');
  const metaDate = document.getElementById('metaDate');
  const metaSubject = document.getElementById('metaSubject');

  const searchForm = document.getElementById('searchForm');
  const searchInput = document.getElementById('searchInput');
  const btnClearSearch = document.getElementById('btnClearSearch');
  const btnToggleRead = document.getElementById('btnToggleRead');
  const btnToggleReadLabel = document.getElementById('btnToggleReadLabel');
  const btnDeleteSelected = document.getElementById('btnDeleteSelected');
  const btnMarkAllRead = document.getElementById('btnMarkAllRead');
  const btnMobileBack = document.getElementById('btnMobileBack');

  let messages = [];
  let selectedId = null;
  let selectedDetail = null;
  let currentQuery = '';
  let searchDebounce = null;
  let pollTimer = null;

  function formatAddress(addr) {
    if (!addr) return '—';
    const name = (addr.Name || '').trim();
    const email = (addr.Address || '').trim();
    if (name && email) return `${name} <${email}>`;
    return email || name || '—';
  }

  function formatRecipients(list) {
    if (!Array.isArray(list) || list.length === 0) return '—';
    return list.map(formatAddress).join(', ');
  }

  function formatShortRecipient(list) {
    if (!Array.isArray(list) || list.length === 0) return '—';
    const first = list[0];
    return (first.Name || first.Address || '—').trim();
  }

  function formatRelativeTime(iso) {
    if (!iso) return '';
    const dt = new Date(iso);
    if (Number.isNaN(dt.getTime())) return '';
    const diffSec = Math.max(0, Math.floor((Date.now() - dt.getTime()) / 1000));
    if (diffSec < 60) return 'Vừa xong';
    if (diffSec < 3600) return `${Math.floor(diffSec / 60)} phút trước`;
    if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} giờ trước`;
    return dt.toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit' });
  }

  function formatFullDate(iso, sizeBytes) {
    if (!iso) return '—';
    const dt = new Date(iso);
    if (Number.isNaN(dt.getTime())) return '—';
    const formatted = dt.toLocaleString('vi-VN', {
      weekday: 'long',
      day: 'numeric',
      month: 'long',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit'
    });
    const kb = sizeBytes ? ` (${(sizeBytes / 1024).toFixed(1)} kB)` : '';
    return `${formatted}${kb}`;
  }

  function escapeHtml(str) {
    return String(str || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  async function apiRequest(path, options = {}) {
    const res = await fetch(`${API_BASE}${path}`, options);
    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }
    const ct = res.headers.get('content-type') || '';
    return ct.includes('application/json') ? res.json() : res.text();
  }

  async function fetchMessages(autoSelectFirst = false) {
    try {
      const endpoint = currentQuery
        ? `/search?query=${encodeURIComponent(currentQuery)}&limit=50`
        : '/messages?limit=50';
      const data = await apiRequest(endpoint);
      messages = Array.isArray(data.messages) ? data.messages : [];
      const badgeCount = typeof data.messages_unread === 'number' && data.messages_unread > 0
        ? data.messages_unread
        : messages.length;
      if (inboxCountBadge) inboxCountBadge.textContent = String(badgeCount);

      renderInboxList();

      if (selectedId && !messages.some(m => m.ID === selectedId)) {
        selectedId = null;
        selectedDetail = null;
        showEmptyReader();
      }
      if (!selectedId && autoSelectFirst && messages.length > 0 && window.innerWidth > 760) {
        await selectMessage(messages[0].ID);
      }
      syncHeaderActionState();
    } catch (err) {
      console.error('Failed to fetch Mailpit messages:', err);
      if (inboxListEl) {
        inboxListEl.innerHTML = '<div class="inbox-empty">Không thể kết nối máy chủ Mailpit API.</div>';
      }
    }
  }

  function renderInboxList() {
    if (!inboxListEl) return;
    if (messages.length === 0) {
      inboxListEl.innerHTML = currentQuery
        ? `<div class="inbox-empty">Không tìm thấy email khớp "${escapeHtml(currentQuery)}".</div>`
        : '<div class="inbox-empty">Hộp thư trống.<br>Đăng ký tài khoản mới trên HESTORA để nhận email OTP tại đây.</div>';
      return;
    }

    inboxListEl.innerHTML = messages.map((m) => {
      const isSelected = m.ID === selectedId;
      const isUnread = !m.Read;
      const senderName = (m.From && (m.From.Name || m.From.Address)) || 'HESTORA';
      const recipientShort = formatShortRecipient(m.To);
      const timeLabel = formatRelativeTime(m.Created);
      return `
        <button type="button"
                class="inbox-item${isSelected ? ' selected' : ''}${isUnread ? ' unread' : ''}"
                data-msg-id="${escapeHtml(m.ID)}"
                role="option"
                aria-selected="${isSelected ? 'true' : 'false'}">
          <div class="inbox-item-top">
            <span class="inbox-sender">
              ${isUnread ? '<span class="unread-dot" aria-hidden="true"></span>' : ''}
              <span>${escapeHtml(senderName)}</span>
            </span>
            <span class="inbox-time">${escapeHtml(timeLabel)}</span>
          </div>
          <div class="inbox-subject">${escapeHtml(m.Subject || '(Không có tiêu đề)')}</div>
          <div class="inbox-recipient">Đến: ${escapeHtml(recipientShort)}</div>
        </button>
      `;
    }).join('');

    inboxListEl.querySelectorAll('.inbox-item').forEach((btn) => {
      btn.addEventListener('click', () => {
        const id = btn.getAttribute('data-msg-id');
        if (id) selectMessage(id);
      });
    });
  }

  function showEmptyReader() {
    if (readerContent) readerContent.hidden = true;
    if (readerEmpty) readerEmpty.hidden = false;
    mailboxBody?.classList.remove('mobile-reading');
    btnMobileBack?.classList.remove('visible');
    syncHeaderActionState();
  }

  function syncHeaderActionState() {
    const current = messages.find(m => m.ID === selectedId);
    const hasSelection = Boolean(current);
    if (btnToggleRead) btnToggleRead.disabled = !hasSelection;
    if (btnDeleteSelected) btnDeleteSelected.disabled = !hasSelection;
    if (btnToggleReadLabel) {
      btnToggleReadLabel.textContent = current && !current.Read ? 'Mark read' : 'Mark unread';
    }
    if (btnMarkAllRead) {
      btnMarkAllRead.disabled = messages.length === 0;
    }
  }

  function resizeEmailFrame() {
    if (!emailHtmlFrame) return;
    try {
      const doc = emailHtmlFrame.contentDocument;
      if (!doc || !doc.body) return;
      const height = Math.max(doc.documentElement.scrollHeight, doc.body.scrollHeight, 520);
      emailHtmlFrame.style.height = `${height + 16}px`;
    } catch {
      emailHtmlFrame.style.height = '760px';
    }
  }

  async function selectMessage(id) {
    selectedId = id;
    renderInboxList();
    syncHeaderActionState();

    try {
      const detail = await apiRequest(`/message/${encodeURIComponent(id)}`);
      selectedDetail = detail;

      const targetSummary = messages.find(m => m.ID === id);
      if (targetSummary && !targetSummary.Read) {
        apiRequest('/messages', {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ IDs: [id], Read: true })
        }).then(() => {
          targetSummary.Read = true;
          renderInboxList();
          syncHeaderActionState();
        }).catch(() => {});
      }

      // Order strictly: TO first, FROM second
      if (metaTo) metaTo.textContent = formatRecipients(detail.To);
      if (metaFrom) metaFrom.textContent = formatAddress(detail.From);
      if (metaDate) metaDate.textContent = formatFullDate(detail.Date, detail.Size);
      if (metaSubject) metaSubject.textContent = detail.Subject || '(Không có tiêu đề)';

      if (detail.HTML && detail.HTML.trim()) {
        if (emailTextFallback) emailTextFallback.hidden = true;
        if (emailHtmlFrame) {
          emailHtmlFrame.hidden = false;
          emailHtmlFrame.onload = resizeEmailFrame;
          emailHtmlFrame.srcdoc = detail.HTML;
        }
      } else {
        if (emailHtmlFrame) emailHtmlFrame.hidden = true;
        if (emailTextFallback) {
          emailTextFallback.hidden = false;
          emailTextFallback.textContent = detail.Text || '(Email không có nội dung hiển thị)';
        }
      }

      if (readerEmpty) readerEmpty.hidden = true;
      if (readerContent) readerContent.hidden = false;
      if (emailCanvasScroll) emailCanvasScroll.scrollTop = 0;

      if (window.innerWidth <= 760) {
        mailboxBody?.classList.add('mobile-reading');
        btnMobileBack?.classList.add('visible');
      }
      syncHeaderActionState();
    } catch (err) {
      console.error('Failed to load message detail:', err);
    }
  }

  async function toggleSelectedReadStatus() {
    if (!selectedId) return;
    const current = messages.find(m => m.ID === selectedId);
    if (!current) return;
    const nextRead = !current.Read;
    try {
      await apiRequest('/messages', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ IDs: [selectedId], Read: nextRead })
      });
      current.Read = nextRead;
      renderInboxList();
      syncHeaderActionState();
    } catch (err) {
      console.error('Failed to toggle read status:', err);
    }
  }

  async function markAllRead() {
    if (messages.length === 0) return;
    try {
      await apiRequest('/messages', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ Read: true })
      });
      messages.forEach(m => { m.Read = true; });
      renderInboxList();
      syncHeaderActionState();
    } catch (err) {
      console.error('Failed to mark all read:', err);
    }
  }

  async function deleteSelectedMessage() {
    if (!selectedId) return;
    const deletedIndex = messages.findIndex(m => m.ID === selectedId);
    const idToDelete = selectedId;
    try {
      await apiRequest('/messages', {
        method: 'DELETE',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ IDs: [idToDelete] })
      });
      messages = messages.filter(m => m.ID !== idToDelete);
      selectedId = null;
      selectedDetail = null;
      await fetchMessages(false);
      if (messages.length > 0 && window.innerWidth > 760) {
        const nextIdx = Math.min(deletedIndex, messages.length - 1);
        await selectMessage(messages[Math.max(0, nextIdx)].ID);
      } else {
        showEmptyReader();
      }
    } catch (err) {
      console.error('Failed to delete message:', err);
    }
  }

  function connectLiveEvents() {
    if (typeof WebSocket === 'undefined') return;
    try {
      const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      const wsPath = window.location.pathname.includes('otp-mailbox')
        ? '/mailpit-events'
        : '/api/events';
      const ws = new WebSocket(`${proto}//${window.location.host}${wsPath}`);
      ws.onmessage = () => fetchMessages(false);
      ws.onclose = () => {
        if (!pollTimer) pollTimer = setInterval(() => fetchMessages(false), 6000);
      };
    } catch {
      if (!pollTimer) pollTimer = setInterval(() => fetchMessages(false), 6000);
    }
  }

  function init() {
    searchForm?.addEventListener('submit', (e) => {
      e.preventDefault();
      currentQuery = (searchInput?.value || '').trim();
      fetchMessages(true);
    });

    searchInput?.addEventListener('input', () => {
      const val = searchInput.value.trim();
      if (btnClearSearch) btnClearSearch.hidden = val.length === 0;
      clearTimeout(searchDebounce);
      searchDebounce = setTimeout(() => {
        currentQuery = val;
        fetchMessages(true);
      }, 240);
    });

    btnClearSearch?.addEventListener('click', () => {
      if (searchInput) searchInput.value = '';
      btnClearSearch.hidden = true;
      currentQuery = '';
      fetchMessages(true);
    });

    btnToggleRead?.addEventListener('click', toggleSelectedReadStatus);
    btnDeleteSelected?.addEventListener('click', deleteSelectedMessage);
    btnMarkAllRead?.addEventListener('click', markAllRead);
    btnMobileBack?.addEventListener('click', () => {
      mailboxBody?.classList.remove('mobile-reading');
      btnMobileBack.classList.remove('visible');
    });

    window.addEventListener('resize', resizeEmailFrame);
    fetchMessages(true);
    connectLiveEvents();
  }

  document.addEventListener('DOMContentLoaded', init);
})();
