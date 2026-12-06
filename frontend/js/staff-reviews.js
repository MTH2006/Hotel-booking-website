/* ============================================================================
   HESTORA STAFF TWO-WAY REVIEW & NOTIFICATION WORKSPACE MODULE
   Connects directly to /api/staff/reviews, /api/staff/notifications, and SSE
   ============================================================================ */
(function () {
  let staffReviewState = {
    reviews: [],
    notifications: [],
    unreadCount: 0,
    totalCount: 0,
    repliedCount: 0,
    unrepliedCount: 0,
    activeReview: null,
    sseSource: null
  };

  function getApiBase() {
    return (window.location.protocol.startsWith('http') && window.location.port !== '8080')
      ? '/api'
      : `${window.location.protocol}//${window.location.hostname || 'localhost'}:8080/api`;
  }

  function getToken() {
    try {
      return localStorage.getItem('token') || (JSON.parse(localStorage.getItem('hotel_user') || '{}').token) || '';
    } catch {
      return '';
    }
  }

  function esc(v) {
    return String(v ?? '').replace(/[&<>"']/g, (c) => ({
      '&': '&amp;',
      '<': '&lt;',
      '>': '&gt;',
      '"': '&quot;',
      "'": '&#39;'
    }[c]));
  }

  function initials(name) {
    const parts = String(name || 'HK').trim().split(/\s+/).filter(Boolean);
    if (!parts.length) return 'HK';
    if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
    return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
  }

  function formatDateTime(iso) {
    if (!iso) return '—';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return String(iso).slice(0, 16);
    return d.toLocaleString('vi-VN', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit'
    });
  }

  function starsText(score) {
    const n = Math.max(0, Math.min(5, Math.round(Number(score) || 0)));
    return '★'.repeat(n) + '☆'.repeat(5 - n);
  }

  function showToast(msg) {
    if (typeof window.showStaffToast === 'function') {
      window.showStaffToast(msg);
      return;
    }
    const toast = document.getElementById('staffToast');
    if (!toast) return;
    toast.textContent = msg;
    toast.style.display = 'block';
    clearTimeout(showToast._timer);
    showToast._timer = setTimeout(() => { toast.style.display = 'none'; }, 4200);
  }

  function syncReviewBadges(unreadCount) {
    const count = Number(unreadCount || 0);
    staffReviewState.unreadCount = count;

    const sideBadge = document.getElementById('sidebarReviewBadge');
    if (sideBadge) {
      sideBadge.textContent = String(count);
      sideBadge.classList.toggle('has-alert', count > 0);
    }

    const topBadge = document.getElementById('topbarReviewNotifBadge');
    if (topBadge) {
      topBadge.textContent = String(count);
      topBadge.style.display = count > 0 ? 'inline-block' : 'none';
    }
  }

  async function loadStaffReviews(hotelsList) {
    const token = getToken();
    if (!token) return;
    const API_BASE = getApiBase();

    const hotelSelect = document.getElementById('staffReviewHotelFilter');
    if (hotelSelect && Array.isArray(hotelsList) && hotelSelect.options.length <= 1) {
      hotelSelect.innerHTML = '<option value="">Tất cả khách sạn</option>' +
        hotelsList.map((h) => `<option value="${h.id}">${esc(h.name)}</option>`).join('');
    }

    const params = new URLSearchParams();
    const hotelId = document.getElementById('staffReviewHotelFilter')?.value || '';
    const rating = document.getElementById('staffReviewStarFilter')?.value || '';
    const replyStatus = document.getElementById('staffReviewReplyFilter')?.value || 'ALL';
    const readStatus = document.getElementById('staffReviewReadFilter')?.value || 'ALL';
    const keyword = document.getElementById('staffReviewSearchInput')?.value.trim() || '';
    const fromDate = document.getElementById('staffReviewFromDate')?.value || '';
    const toDate = document.getElementById('staffReviewToDate')?.value || '';

    if (hotelId) params.set('hotelId', hotelId);
    if (rating) params.set('rating', rating);
    if (replyStatus) params.set('replyStatus', replyStatus);
    if (readStatus) params.set('readStatus', readStatus);
    if (keyword) params.set('keyword', keyword);
    if (fromDate) params.set('fromDate', fromDate);
    if (toDate) params.set('toDate', toDate);

    try {
      const res = await fetch(`${API_BASE}/staff/reviews?${params.toString()}`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      if (!res.ok) return;
      const data = await res.json();

      staffReviewState.reviews = Array.isArray(data.reviews) ? data.reviews : [];
      staffReviewState.totalCount = Number(data.totalCount || 0);
      staffReviewState.repliedCount = Number(data.repliedCount || 0);
      staffReviewState.unrepliedCount = Number(data.unrepliedCount || 0);
      syncReviewBadges(Number(data.unreadCount || 0));

      renderReviewCounters();
      renderStaffReviewsList();
    } catch (err) {
      console.error('Error loading staff reviews:', err);
    }
  }

  async function loadStaffNotifications() {
    const token = getToken();
    if (!token) return;
    try {
      const res = await fetch(`${getApiBase()}/staff/notifications`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      if (!res.ok) return;
      const data = await res.json();
      staffReviewState.notifications = Array.isArray(data.notifications) ? data.notifications : [];
      syncReviewBadges(Number(data.unreadCount || 0));
      renderStaffNotificationsModal();
    } catch (err) {
      console.error('Error loading staff notifications:', err);
    }
  }

  function renderReviewCounters() {
    const set = (id, val) => {
      const el = document.getElementById(id);
      if (el) el.textContent = String(val);
    };
    set('revStatTotal', staffReviewState.totalCount);
    set('revStatUnread', staffReviewState.unreadCount);
    set('revStatUnreplied', staffReviewState.unrepliedCount);
    set('revStatReplied', staffReviewState.repliedCount);
  }

  function renderStaffReviewsList() {
    const container = document.getElementById('staffReviewsContainer');
    if (!container) return;

    if (!staffReviewState.reviews.length) {
      container.innerHTML = '<div style="text-align:center; padding:34px; color:var(--text-muted); border:1px dashed var(--border-warm); border-radius:12px;">Chưa có đánh giá nào phù hợp với bộ lọc hiện tại.</div>';
      return;
    }

    container.innerHTML = staffReviewState.reviews.map((r) => {
      const hasReply = Boolean(r.staffReply && String(r.staffReply).trim());
      const isUnread = Boolean(r.unreadForStaff);
      const hotelLabel = r.hotelName || `Khách sạn #${r.hotelId}`;
      const bookingBadge = r.bookingCode ? `#${esc(r.bookingCode)}` : `#${r.bookingId}`;
      const modMap = {
        PUBLISHED: { label: 'Đã công khai', cls: 'pill-published' },
        PENDING: { label: 'Chờ duyệt công khai', cls: 'pill-pending' },
        REJECTED: { label: 'Bị từ chối', cls: 'pill-rejected' }
      };
      const mod = modMap[r.status] || { label: r.status || 'PENDING', cls: 'pill-muted' };

      return `
        <article class="staff-review-card ${isUnread ? 'is-unread' : ''}" data-review-card="${r.id}">
          <div class="staff-review-head">
            <div class="staff-review-author">
              <div class="staff-review-avatar">${esc(initials(r.authorName))}</div>
              <div>
                <div style="display:flex; align-items:center; gap:8px; flex-wrap:wrap;">
                  <strong style="color:var(--navy-900); font-size:14.5px;">${esc(r.authorName || 'Khách hàng')}</strong>
                  ${isUnread ? '<span class="status-pill pill-unread">Mới · Chưa xem</span>' : ''}
                  <span class="status-pill ${hasReply ? 'pill-replied' : 'pill-unreplied'}">${hasReply ? 'Đã phản hồi' : 'Chưa phản hồi'}</span>
                  <span class="status-pill ${mod.cls}">${esc(mod.label)}</span>
                </div>
                <div class="staff-review-meta">
                  <strong>${esc(hotelLabel)}</strong> &middot; Đơn ${bookingBadge} ${r.roomType ? `&middot; ${esc(r.roomType)}` : ''} &middot; ${esc(formatDateTime(r.createdAt))}
                </div>
              </div>
            </div>

            <div style="display:flex; align-items:center; gap:10px;">
              <span class="staff-review-stars" title="${r.rating}/5 sao">${starsText(r.rating)}</span>
              <span style="font-family:var(--font-mono); font-weight:700; color:var(--navy-900);">${Number(r.rating || 0).toFixed(1)}</span>
            </div>
          </div>

          ${r.title ? `<div style="font-weight:700; color:var(--navy-900); margin-bottom:4px;">${esc(r.title)}</div>` : ''}
          <p style="margin:0; font-size:13.5px; color:var(--text-secondary); line-height:1.6;">${esc(r.comment)}</p>

          ${hasReply ? `
            <div class="staff-reply-preview">
              <div class="staff-reply-preview-head">
                Phản hồi từ ${esc(r.staffReplierName || 'Lễ tân HESTORA')} &middot; ${esc(formatDateTime(r.staffReplyUpdatedAt || r.staffRepliedAt))}
              </div>
              <div>${esc(r.staffReply)}</div>
            </div>
          ` : ''}

          <div style="margin-top:14px; display:flex; justify-content:flex-end; gap:8px; flex-wrap:wrap;">
            <button type="button" class="btn-sm-action btn-navy-sm" onclick="window.StaffReviewsModule.openReviewDetail(${r.id})">
              ${hasReply ? 'Xem chi tiết &amp; Sửa phản hồi' : 'Xem chi tiết &amp; Phản hồi'}
            </button>
          </div>
        </article>
      `;
    }).join('');
  }

  async function openReviewDetail(reviewId) {
    const token = getToken();
    if (!token) return;
    try {
      const res = await fetch(`${getApiBase()}/staff/reviews/${reviewId}`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      const data = await res.json();
      if (!res.ok || !data.review) {
        showToast(data.message || 'Không thể tải chi tiết đánh giá.');
        return;
      }

      const r = data.review;
      staffReviewState.activeReview = r;
      if (typeof data.unreadCount === 'number') {
        syncReviewBadges(data.unreadCount);
      }

      const localIdx = staffReviewState.reviews.findIndex((x) => Number(x.id) === Number(r.id));
      if (localIdx >= 0) {
        staffReviewState.reviews[localIdx] = { ...r, unreadForStaff: false };
        renderReviewCounters();
        renderStaffReviewsList();
      }

      const modal = document.getElementById('staffReviewDetailModal');
      const body = document.getElementById('staffReviewDetailBody');
      if (!modal || !body) return;

      const hasReply = Boolean(r.staffReply && String(r.staffReply).trim());
      const photos = Array.isArray(r.images) ? r.images : [];
      const photosHtml = photos.length
        ? `<div style="display:flex; gap:8px; flex-wrap:wrap; margin-top:12px;">${photos.map((src) => `<img src="${esc(src)}" alt="Ảnh đánh giá" style="width:104px; height:70px; object-fit:cover; border-radius:8px; border:1px solid var(--border-warm);">`).join('')}</div>`
        : '';

      const criteriaHtml = `
        <div style="display:flex; gap:10px; flex-wrap:wrap; margin:10px 0 12px; font-size:12px;">
          <span class="status-pill pill-muted">Sạch sẽ: ${r.cleanlinessRating ?? r.rating}/5</span>
          <span class="status-pill pill-muted">Tiện nghi: ${r.facilitiesRating ?? r.rating}/5</span>
          <span class="status-pill pill-muted">Vị trí: ${r.locationRating ?? r.rating}/5</span>
          <span class="status-pill pill-muted">Dịch vụ: ${r.serviceRating ?? r.rating}/5</span>
          <span class="status-pill pill-muted">Nhân viên: ${r.staffRating ?? r.rating}/5</span>
        </div>
      `;

      body.innerHTML = `
        <div class="detail-kv-grid">
          <div class="detail-kv-item"><small>Khách hàng</small><strong>${esc(r.authorName)}</strong></div>
          <div class="detail-kv-item"><small>Khách sạn &amp; Phòng</small><strong>${esc(r.hotelName || ('#' + r.hotelId))}${r.roomType ? ' · ' + esc(r.roomType) : ''}</strong></div>
          <div class="detail-kv-item"><small>Mã đơn lưu trú</small><strong>${esc(r.bookingCode || ('#' + r.bookingId))}</strong></div>
          <div class="detail-kv-item"><small>Thời gian gửi</small><strong>${esc(formatDateTime(r.createdAt))}</strong></div>
        </div>

        <div style="margin-bottom:14px;">
          <div style="display:flex; align-items:center; justify-content:space-between; gap:10px;">
            <span class="staff-review-stars" style="font-size:18px;">${starsText(r.rating)} <strong style="color:var(--navy-900); font-size:14px;">(${r.rating}/5)</strong></span>
            <span class="status-pill ${r.status === 'PUBLISHED' ? 'pill-published' : (r.status === 'REJECTED' ? 'pill-rejected' : 'pill-pending')}">${esc(r.status)}</span>
          </div>
          ${criteriaHtml}
          ${r.title ? `<h4 style="margin:8px 0 4px; color:var(--navy-900); font-size:15px;">${esc(r.title)}</h4>` : ''}
          <p style="margin:0; font-size:13.5px; color:var(--text-primary); line-height:1.65;">${esc(r.comment)}</p>
          ${photosHtml}
        </div>

        ${hasReply ? `
          <div class="staff-reply-preview" style="margin-bottom:16px;">
            <div class="staff-reply-preview-head">Phản hồi hiện tại (${esc(r.staffReplierName || 'Nhân viên HESTORA')} · ${esc(formatDateTime(r.staffReplyUpdatedAt || r.staffRepliedAt))})</div>
            <div>${esc(r.staffReply)}</div>
          </div>
        ` : ''}

        <div style="border-top:1px solid var(--border-soft); padding-top:16px;">
          <label for="staffReviewReplyTextarea" style="display:block; font-size:13px; font-weight:700; color:var(--navy-900); margin-bottom:6px;">
            ${hasReply ? 'Chỉnh sửa phản hồi của khách sạn' : 'Gửi phản hồi tới khách hàng'}
          </label>
          <textarea id="staffReviewReplyTextarea" class="luxury-field" rows="4" maxlength="2000" style="width:100%; resize:vertical;"
            placeholder="Nhập lời cảm ơn hoặc phản hồi chuyên nghiệp gửi tới Quý khách...">${esc(r.staffReply || '')}</textarea>
          <div id="staffReviewReplyError" style="display:none; margin-top:8px; color:var(--danger-text); font-size:12.5px; font-weight:600;"></div>
          <div style="display:flex; justify-content:space-between; align-items:center; gap:10px; margin-top:12px; flex-wrap:wrap;">
            <div>
              ${hasReply ? `<button type="button" class="btn-sm-action btn-danger-outline" onclick="window.StaffReviewsModule.deleteReply(${r.id})">Xóa phản hồi</button>` : ''}
            </div>
            <div style="display:flex; gap:8px;">
              <button type="button" class="btn-sm-action" onclick="window.StaffReviewsModule.closeReviewDetail()">Đóng</button>
              <button type="button" class="btn-sm-action btn-navy-sm" style="padding:8px 18px;" onclick="window.StaffReviewsModule.submitReply(${r.id})">
                ${hasReply ? 'Cập nhật phản hồi' : 'Gửi phản hồi'}
              </button>
            </div>
          </div>
        </div>
      `;

      modal.classList.add('open');
      loadStaffNotifications();
    } catch (err) {
      showToast('Lỗi tải chi tiết đánh giá: ' + err.message);
    }
  }

  function closeReviewDetail() {
    document.getElementById('staffReviewDetailModal')?.classList.remove('open');
  }

  async function submitReply(reviewId) {
    const token = getToken();
    const textarea = document.getElementById('staffReviewReplyTextarea');
    const errEl = document.getElementById('staffReviewReplyError');
    const reply = textarea ? textarea.value.trim() : '';

    if (errEl) errEl.style.display = 'none';
    if (reply.length < 3 || reply.length > 2000) {
      if (errEl) {
        errEl.textContent = 'Nội dung phản hồi cần từ 3 đến 2000 ký tự.';
        errEl.style.display = 'block';
      }
      return;
    }

    try {
      const res = await fetch(`${getApiBase()}/staff/reviews/${reviewId}/reply`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json'
        },
        body: JSON.stringify({ reply })
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (errEl) {
          errEl.textContent = data.message || 'Không thể gửi phản hồi.';
          errEl.style.display = 'block';
        }
        return;
      }
      closeReviewDetail();
      showToast('Đã lưu phản hồi và gửi thông báo tới khách hàng.');
      await Promise.all([loadStaffReviews(), loadStaffNotifications()]);
    } catch (err) {
      if (errEl) {
        errEl.textContent = 'Lỗi kết nối: ' + err.message;
        errEl.style.display = 'block';
      }
    }
  }

  async function deleteReply(reviewId) {
    if (!confirm('Bạn có chắc muốn xóa phản hồi này?')) return;
    const token = getToken();
    const errEl = document.getElementById('staffReviewReplyError');
    try {
      const res = await fetch(`${getApiBase()}/staff/reviews/${reviewId}/reply`, {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${token}` }
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (errEl) {
          errEl.textContent = data.message || 'Không thể xóa phản hồi.';
          errEl.style.display = 'block';
        }
        return;
      }
      closeReviewDetail();
      showToast('Đã xóa phản hồi đánh giá.');
      await loadStaffReviews();
    } catch (err) {
      showToast('Lỗi xóa phản hồi: ' + err.message);
    }
  }

  function renderStaffNotificationsModal() {
    const list = document.getElementById('staffNotificationsModalList');
    if (!list) return;
    if (!staffReviewState.notifications.length) {
      list.innerHTML = '<div style="text-align:center; padding:26px; color:var(--text-muted);">Chưa có thông báo đánh giá nào.</div>';
      return;
    }
    list.innerHTML = staffReviewState.notifications.map((n) => `
      <div style="border:1px solid ${n.read ? 'var(--border-warm)' : 'var(--gold-500)'}; background:${n.read ? 'var(--bg-surface)' : '#fffdf5'}; border-radius:12px; padding:13px 15px; margin-bottom:10px; display:flex; justify-content:space-between; align-items:flex-start; gap:12px;">
        <div style="min-width:0;">
          <div style="display:flex; align-items:center; gap:8px; flex-wrap:wrap;">
            <strong style="color:var(--navy-900); font-size:13.5px;">${esc(n.title)}</strong>
            ${!n.read ? '<span class="status-pill pill-unread">Chưa đọc</span>' : '<span class="status-pill pill-muted">Đã đọc</span>'}
          </div>
          <p style="margin:5px 0 4px; font-size:13px; color:var(--text-secondary);">${esc(n.message)}</p>
          <small style="color:var(--text-muted);">${esc(formatDateTime(n.createdAt))}</small>
        </div>
        <button type="button" class="btn-sm-action btn-navy-sm" onclick="window.StaffReviewsModule.openFromNotification(${n.reviewId})">Mở đánh giá</button>
      </div>
    `).join('');
  }

  function openNotificationsModal() {
    loadStaffNotifications();
    document.getElementById('staffNotificationsModal')?.classList.add('open');
  }

  function closeNotificationsModal() {
    document.getElementById('staffNotificationsModal')?.classList.remove('open');
  }

  async function markAllNotificationsRead() {
    const token = getToken();
    if (!token) return;
    await fetch(`${getApiBase()}/staff/notifications/read-all`, {
      method: 'PUT',
      headers: { Authorization: `Bearer ${token}` }
    });
    await Promise.all([loadStaffNotifications(), loadStaffReviews()]);
    showToast('Đã đánh dấu tất cả thông báo là đã đọc.');
  }

  function openFromNotification(reviewId) {
    closeNotificationsModal();
    if (typeof window.showStaffTab === 'function') {
      const navEl = document.getElementById('navStaffReviewsItem');
      window.showStaffTab('tabStaffReviews', navEl);
    }
    if (reviewId) {
      openReviewDetail(reviewId);
    }
  }

  function subscribeRealtime() {
    const token = getToken();
    if (!token || typeof EventSource === 'undefined') return;
    if (staffReviewState.sseSource) {
      try { staffReviewState.sseSource.close(); } catch {}
    }
    try {
      const source = new EventSource(`${getApiBase()}/staff/reviews/stream?token=${encodeURIComponent(token)}`);
      source.addEventListener('review-updated', async (event) => {
        let payload = {};
        try { payload = JSON.parse(event.data || '{}'); } catch {}
        await Promise.all([loadStaffReviews(), loadStaffNotifications()]);
        if (payload.action === 'CREATED') {
          showToast('Khách hàng vừa gửi một đánh giá mới!');
        }
      });
      staffReviewState.sseSource = source;
    } catch {}
  }

  window.StaffReviewsModule = {
    loadStaffReviews,
    loadStaffNotifications,
    openReviewDetail,
    closeReviewDetail,
    submitReply,
    deleteReply,
    openNotificationsModal,
    closeNotificationsModal,
    markAllNotificationsRead,
    openFromNotification,
    subscribeRealtime
  };
})();
