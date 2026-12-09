const API = '/api';

const STAR_LABELS = {
  1: '1 sao — Rất tệ',
  2: '2 sao — Chưa hài lòng',
  3: '3 sao — Hài lòng',
  4: '4 sao — Rất tốt',
  5: '5 sao — Tuyệt vời'
};

const STATUS_META = {
  PENDING: { label: 'Chờ duyệt', cls: 'PENDING' },
  PUBLISHED: { label: 'Đã duyệt', cls: 'PUBLISHED' },
  REJECTED: { label: 'Bị từ chối', cls: 'REJECTED' }
};

const state = {
  hotels: [],
  eligibleBookings: [],
  selectedHotelId: '',
  filterRating: '',
  sortOrder: 'newest',
  publicPage: 0,
  publicSize: 6,
  publicItems: [],
  hasMore: false,
  selectedStars: 5,
  subCriteriaTouched: false,
  uploadedImages: [],
  myReviews: [],
  eventSource: null
};

const token = () => {
  try {
    const raw = localStorage.getItem('hotel_user') || '{}';
    return JSON.parse(raw).token || '';
  } catch {
    return '';
  }
};

const currentUser = () => {
  try {
    return JSON.parse(localStorage.getItem('hotel_user') || '{}');
  } catch {
    return {};
  }
};

const headers = () => {
  const t = token();
  return t ? { Authorization: 'Bearer ' + t, 'Content-Type': 'application/json' } : { 'Content-Type': 'application/json' };
};

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;'
}[c]));

function initialsOf(name) {
  const parts = String(name || 'HK').trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'HK';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

function formatDateVi(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return String(iso).slice(0, 10);
  return d.toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit', year: 'numeric' });
}

function renderStarsHtml(score, max = 5) {
  const filled = Math.round(Number(score) || 0);
  let out = '';
  for (let i = 1; i <= max; i++) {
    out += `<span class="star-glyph ${i <= filled ? '' : 'dim'}">&#9733;</span>`;
  }
  return out;
}

function showFeedback(message, type = 'success') {
  const el = document.getElementById('reviewFeedback');
  if (!el) return;
  el.textContent = message;
  el.className = `feedback-banner ${type}`;
  el.style.display = 'block';
}

function clearFeedback() {
  const el = document.getElementById('reviewFeedback');
  if (!el) return;
  el.style.display = 'none';
  el.textContent = '';
}

function showRealtimeToast(message) {
  const toast = document.getElementById('realtimeToast');
  if (!toast) return;
  toast.textContent = message;
  toast.style.display = 'block';
  clearTimeout(showRealtimeToast._timer);
  showRealtimeToast._timer = setTimeout(() => {
    toast.style.display = 'none';
  }, 4200);
}

async function fetchJson(url, options) {
  const res = await fetch(url, options);
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null;
  }
  if (!res.ok) {
    throw new Error((data && data.message) || `Yêu cầu thất bại (${res.status})`);
  }
  return data;
}

async function loadHotels() {
  let list = [];
  try {
    const res = await fetch(`${API}/hotels`);
    if (res.ok) list = await res.json();
  } catch {}

  if (!Array.isArray(list) || !list.length) {
    try {
      const res = await fetch(`${API}/hotels/featured`);
      if (res.ok) list = await res.json();
    } catch {}
  }

  state.hotels = Array.isArray(list) ? list : [];

  const statsSelect = document.getElementById('statsHotelFilter');
  const formHotelSelect = document.getElementById('reviewHotelSelect');

  if (statsSelect) {
    statsSelect.innerHTML = '<option value="">Tất cả khách sạn HESTORA</option>' +
      state.hotels.map((h) => `<option value="${h.id}">${esc(h.name)}</option>`).join('');
  }
  if (formHotelSelect) {
    formHotelSelect.innerHTML = '<option value="">Tất cả khách sạn đủ điều kiện</option>' +
      state.hotels.map((h) => `<option value="${h.id}">${esc(h.name)}</option>`).join('');
  }
}

async function loadSummary() {
  const query = state.selectedHotelId ? `?hotelId=${encodeURIComponent(state.selectedHotelId)}` : '';
  const summary = await fetchJson(`${API}/reviews/summary${query}`);

  const total = Number(summary?.totalReviews || 0);
  const avg = Number(summary?.averageRating || 0);
  document.getElementById('summaryScore').textContent = avg.toFixed(1);
  document.getElementById('summaryLabel').textContent = summary?.ratingLabel || 'Chưa có đánh giá';
  document.getElementById('summaryStars').innerHTML = renderStarsHtml(avg);
  document.getElementById('summaryCount').textContent = `${total.toLocaleString('vi-VN')} lượt đánh giá đã xác thực`;

  const distList = Array.isArray(summary?.distribution) ? summary.distribution : [5, 4, 3, 2, 1].map((s) => ({ star: s, percentage: 0, count: 0 }));
  document.getElementById('distributionList').innerHTML = distList.map((row) => `
    <button type="button" class="dist-row" data-filter-star="${row.star}" title="Lọc ${row.star} sao (${row.count || 0} đánh giá)">
      <span class="dist-label">${row.star} sao</span>
      <span class="dist-track"><span class="dist-fill" style="width:${Number(row.percentage || 0)}%"></span></span>
      <span class="dist-percent">${Number(row.percentage || 0)}%</span>
    </button>
  `).join('');

  document.querySelectorAll('#distributionList [data-filter-star]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const star = btn.getAttribute('data-filter-star') || '';
      const filterSelect = document.getElementById('filterStarSelect');
      state.filterRating = state.filterRating === star ? '' : star;
      if (filterSelect) filterSelect.value = state.filterRating;
      loadPublicReviews(true);
      document.getElementById('danh-gia-khach-hang')?.scrollIntoView({ behavior: 'smooth' });
    });
  });

  const criteria = Array.isArray(summary?.criteria) ? summary.criteria : [
    { key: 'cleanliness', label: 'Sạch sẽ', score: 0 },
    { key: 'facilities', label: 'Tiện nghi', score: 0 },
    { key: 'location', label: 'Vị trí', score: 0 },
    { key: 'service', label: 'Dịch vụ', score: 0 },
    { key: 'staff', label: 'Nhân viên', score: 0 }
  ];
  document.getElementById('criteriaStatsList').innerHTML = criteria.map((c) => {
    const score = Number(c.score || 0);
    const pct = Math.min(100, Math.max(0, (score / 5) * 100));
    return `
      <div class="criteria-stat-item">
        <div class="criteria-stat-top">
          <span class="criteria-stat-label">${esc(c.label)}</span>
          <span class="criteria-stat-val">${score.toFixed(1)}</span>
        </div>
        <div class="criteria-track">
          <div class="criteria-fill" style="width:${pct.toFixed(1)}%"></div>
        </div>
      </div>
    `;
  }).join('');
}

async function loadPublicReviews(reset = true) {
  if (reset) {
    state.publicPage = 0;
    state.publicItems = [];
  }

  const params = new URLSearchParams({
    sort: state.sortOrder || 'newest',
    page: String(state.publicPage),
    size: String(state.publicSize)
  });
  if (state.selectedHotelId) params.set('hotelId', state.selectedHotelId);
  if (state.filterRating) params.set('rating', state.filterRating);

  const data = await fetchJson(`${API}/reviews/public?${params.toString()}`);
  const items = Array.isArray(data?.items) ? data.items : [];
  state.publicItems = reset ? items : [...state.publicItems, ...items];
  state.hasMore = Boolean(data?.hasMore);

  renderPublicReviews();
}

function renderStaffReplyHtml(r) {
  if (r.staffReply && String(r.staffReply).trim()) {
    const replier = r.staffReplierName || 'Đội ngũ HESTORA';
    const replyDate = formatDateVi(r.staffReplyUpdatedAt || r.staffRepliedAt);
    return `
      <div class="staff-reply-box">
        <div class="staff-reply-header">
          <span class="staff-reply-author">
            <span>Phản hồi từ ${esc(replier)}</span>
            <span class="staff-reply-badge">Đại diện khách sạn</span>
          </span>
          ${replyDate ? `<span class="staff-reply-date">${esc(replyDate)}</span>` : ''}
        </div>
        <p class="staff-reply-body">${esc(r.staffReply)}</p>
      </div>
    `;
  }
  return '<div class="staff-reply-pending">Chưa có phản hồi từ khách sạn</div>';
}

function renderPublicReviews() {
  const container = document.getElementById('publicReviews');
  const loadMoreWrap = document.getElementById('loadMoreWrap');

  if (!state.publicItems.length) {
    container.innerHTML = '<div class="empty-state-box">Chưa có đánh giá công khai nào phù hợp với bộ lọc hiện tại.</div>';
    if (loadMoreWrap) loadMoreWrap.style.display = 'none';
    return;
  }

  container.innerHTML = state.publicItems.map((r) => {
    const photos = Array.isArray(r.images) ? r.images : [];
    const hotelLabel = r.hotelName || (state.hotels.find((h) => Number(h.id) === Number(r.hotelId))?.name) || `Khách sạn #${r.hotelId}`;
    const roomSuffix = r.roomType ? ` &middot; ${esc(r.roomType)}` : '';
    const photosHtml = photos.length
      ? `<div class="review-photos-grid">${photos.map((src) => `<img src="${esc(src)}" alt="Ảnh trải nghiệm từ ${esc(r.authorName)}" class="review-photo-thumb" loading="lazy">`).join('')}</div>`
      : '';
    return `
      <article class="review-item-card" id="review-${r.id}">
        <div class="review-card-head">
          <div class="reviewer-profile">
            <div class="reviewer-avatar">${esc(initialsOf(r.authorName))}</div>
            <div>
              <div class="reviewer-name-line">
                <span class="reviewer-name">${esc(r.authorName || 'Khách hàng HESTORA')}</span>
                <span class="verified-stay-badge">&#10003; Đã lưu trú</span>
              </div>
              <div class="review-meta-sub">${esc(hotelLabel)}${roomSuffix} &middot; ${esc(formatDateVi(r.createdAt))}</div>
            </div>
          </div>
          <div class="review-rating-display">
            <span class="stars-row" aria-label="${Number(r.rating || 0)} trên 5 sao">${renderStarsHtml(r.rating)}</span>
            <span class="review-score-mono">${Number(r.rating || 0).toFixed(1)}</span>
          </div>
        </div>
        ${r.title ? `<h3 class="review-headline">${esc(r.title)}</h3>` : ''}
        <p class="review-body-text">${esc(r.comment)}</p>
        ${photosHtml}
        ${renderStaffReplyHtml(r)}
      </article>
    `;
  }).join('');

  container.querySelectorAll('.review-photo-thumb').forEach((img) => {
    img.addEventListener('click', () => openLightbox(img.getAttribute('src') || ''));
  });

  if (loadMoreWrap) {
    loadMoreWrap.style.display = state.hasMore ? 'flex' : 'none';
  }
}

function updateStarPicker(value) {
  const star = Math.min(5, Math.max(1, Number(value) || 5));
  state.selectedStars = star;
  document.getElementById('rating').value = String(star);
  document.getElementById('overallRatingCaption').textContent = STAR_LABELS[star] || STAR_LABELS[5];

  document.querySelectorAll('#starPicker .star-btn').forEach((btn) => {
    const btnStar = Number(btn.getAttribute('data-star'));
    btn.classList.toggle('active', btnStar <= star);
  });

  if (!state.subCriteriaTouched && !document.getElementById('editingReviewId').value) {
    ['cleanlinessRating', 'facilitiesRating', 'locationRating', 'serviceRating', 'staffRating'].forEach((id) => {
      const sel = document.getElementById(id);
      if (sel) sel.value = String(star);
    });
  }
}

function populateBookingDropdown(filterHotelId = '') {
  const bookingSelect = document.getElementById('bookingId');
  const editingId = document.getElementById('editingReviewId').value;
  if (!bookingSelect) return;

  if (editingId) return;

  const filtered = filterHotelId
    ? state.eligibleBookings.filter((b) => String(b.hotelId) === String(filterHotelId))
    : state.eligibleBookings;

  if (!token()) {
    bookingSelect.innerHTML = '<option value="">Vui lòng đăng nhập để chọn đơn lưu trú</option>';
    bookingSelect.disabled = true;
    return;
  }

  if (!filtered.length) {
    bookingSelect.innerHTML = '<option value="">Không có đơn lưu trú hoàn tất nào chưa đánh giá</option>';
    bookingSelect.disabled = true;
    return;
  }

  bookingSelect.disabled = false;
  bookingSelect.innerHTML = filtered.map((b) => {
    const code = b.bookingId || `#${b.id}`;
    const room = b.roomType ? ` - ${b.roomType}` : '';
    const date = b.checkOut ? ` (Hoàn tất ${formatDateVi(b.checkOut)})` : '';
    return `<option value="${b.id}" data-hotel-id="${b.hotelId}">#${esc(code)}${esc(room)}${esc(date)}</option>`;
  }).join('');
}

async function loadEligibleBookings() {
  const banner = document.getElementById('authGuidanceBanner');
  const submitBtn = document.getElementById('btnSubmitReview');

  if (!token()) {
    state.eligibleBookings = [];
    populateBookingDropdown();
    if (banner) {
      banner.style.display = 'flex';
      banner.innerHTML = '<span>Vui lòng đăng nhập bằng tài khoản đã hoàn tất lưu trú để gửi đánh giá khách sạn.</span><a href="index.html" class="btn-outline-warm">Đăng nhập tại trang chủ</a>';
    }
    if (submitBtn) submitBtn.disabled = true;
    return;
  }

  const list = await fetchJson(`${API}/reviews/eligible-bookings`, { headers: headers() });
  state.eligibleBookings = Array.isArray(list) ? list : [];

  const formHotelSelect = document.getElementById('reviewHotelSelect');
  const preBookingParam = new URLSearchParams(location.search).get('bookingId');
  if (preBookingParam && state.eligibleBookings.length) {
    const matched = state.eligibleBookings.find(
      (b) => String(b.id) === preBookingParam || String(b.bookingId) === preBookingParam
    );
    if (matched && formHotelSelect) {
      formHotelSelect.value = String(matched.hotelId);
    }
  }

  populateBookingDropdown(formHotelSelect ? formHotelSelect.value : '');

  if (preBookingParam) {
    const matched = state.eligibleBookings.find(
      (b) => String(b.id) === preBookingParam || String(b.bookingId) === preBookingParam
    );
    if (matched) {
      document.getElementById('bookingId').value = String(matched.id);
    }
  }

  if (!state.eligibleBookings.length && !document.getElementById('editingReviewId').value) {
    if (banner) {
      banner.style.display = 'flex';
      banner.innerHTML = '<span>Bạn hiện chưa có đơn đặt phòng hoàn tất (đã check-out) nào chưa gửi đánh giá.</span><a href="index.html" class="btn-outline-warm">Xem ưu đãi &amp; đặt phòng</a>';
    }
    if (submitBtn) submitBtn.disabled = true;
  } else {
    if (banner) banner.style.display = 'none';
    if (submitBtn) submitBtn.disabled = false;
  }
}

async function loadMyReviews() {
  const el = document.getElementById('myReviews');
  if (!token()) {
    state.myReviews = [];
    el.innerHTML = '<div class="empty-state-box">Đăng nhập để xem và quản lý các đánh giá bạn đã gửi.</div>';
    return;
  }

  const list = await fetchJson(`${API}/reviews/mine`, { headers: headers() });
  state.myReviews = Array.isArray(list) ? list : [];

  if (!state.myReviews.length) {
    el.innerHTML = '<div class="empty-state-box">Bạn chưa gửi đánh giá nào.</div>';
    return;
  }

  el.innerHTML = state.myReviews.map((r) => {
    const st = STATUS_META[r.status] || { label: r.status || 'Chờ duyệt', cls: 'PENDING' };
    const hotelLabel = r.hotelName || (state.hotels.find((h) => Number(h.id) === Number(r.hotelId))?.name) || `Khách sạn #${r.hotelId}`;
    const bookingBadge = r.bookingCode ? ` &middot; #${esc(r.bookingCode)}` : ` &middot; Đơn #${r.bookingId}`;
    const canEdit = r.status !== 'REJECTED';
    return `
      <article class="my-review-card" id="my-review-${r.id}">
        <div class="my-review-content">
          <div class="my-review-top">
            <span class="my-review-hotel">${esc(hotelLabel)}${bookingBadge}</span>
            <span class="status-badge ${esc(st.cls)}">${esc(st.label)}</span>
            <span class="stars-row" aria-label="${Number(r.rating || 0)} sao">${renderStarsHtml(r.rating)}</span>
          </div>
          ${r.title ? `<div style="font-weight:600;color:var(--navy-900);margin-bottom:4px;">${esc(r.title)}</div>` : ''}
          <p class="review-body-text">${esc(r.comment)}</p>
          ${renderStaffReplyHtml(r)}
        </div>
        <div class="my-review-actions">
          ${canEdit ? `<button type="button" class="btn-outline-warm" data-edit-id="${r.id}">Chỉnh sửa</button>` : ''}
          <button type="button" class="btn-outline-warm btn-outline-danger" data-delete-id="${r.id}">Xóa</button>
        </div>
      </article>
    `;
  }).join('');

  el.querySelectorAll('[data-edit-id]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const id = Number(btn.getAttribute('data-edit-id'));
      const rev = state.myReviews.find((item) => Number(item.id) === id);
      if (rev) startEditReview(rev);
    });
  });

  el.querySelectorAll('[data-delete-id]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const id = Number(btn.getAttribute('data-delete-id'));
      deleteReview(id);
    });
  });
}

function startEditReview(review) {
  clearFeedback();
  document.getElementById('editingReviewId').value = String(review.id);
  document.getElementById('editingBadge').style.display = 'inline-flex';
  document.getElementById('btnCancelEdit').style.display = 'inline-flex';
  document.getElementById('submitBtnText').textContent = 'Lưu thay đổi';
  document.getElementById('btnSubmitReview').disabled = false;

  const hotelSelect = document.getElementById('reviewHotelSelect');
  if (hotelSelect) {
    hotelSelect.value = String(review.hotelId || '');
    hotelSelect.disabled = true;
  }
  const bookingSelect = document.getElementById('bookingId');
  if (bookingSelect) {
    const code = review.bookingCode || `#${review.bookingId}`;
    bookingSelect.innerHTML = `<option value="${review.bookingId}">#${esc(code)} (Đang chỉnh sửa)</option>`;
    bookingSelect.value = String(review.bookingId);
    bookingSelect.disabled = true;
  }

  state.subCriteriaTouched = true;
  updateStarPicker(review.rating || 5);
  document.getElementById('cleanlinessRating').value = String(review.cleanlinessRating || review.rating || 5);
  document.getElementById('facilitiesRating').value = String(review.facilitiesRating || review.rating || 5);
  document.getElementById('locationRating').value = String(review.locationRating || review.rating || 5);
  document.getElementById('serviceRating').value = String(review.serviceRating || review.rating || 5);
  document.getElementById('staffRating').value = String(review.staffRating || review.rating || 5);
  document.getElementById('reviewTitle').value = review.title || '';
  document.getElementById('comment').value = review.comment || '';
  updateCommentCounter();

  state.uploadedImages = Array.isArray(review.images) ? [...review.images] : [];
  renderPhotoPreviews();

  document.getElementById('viet-danh-gia')?.scrollIntoView({ behavior: 'smooth' });
}

function resetFormMode() {
  document.getElementById('editingReviewId').value = '';
  document.getElementById('editingBadge').style.display = 'none';
  document.getElementById('btnCancelEdit').style.display = 'none';
  document.getElementById('submitBtnText').textContent = 'Gửi đánh giá';
  document.getElementById('reviewTitle').value = '';
  document.getElementById('comment').value = '';
  state.subCriteriaTouched = false;
  state.uploadedImages = [];
  renderPhotoPreviews();
  updateStarPicker(5);
  updateCommentCounter();

  const hotelSelect = document.getElementById('reviewHotelSelect');
  if (hotelSelect) hotelSelect.disabled = false;
  populateBookingDropdown(hotelSelect ? hotelSelect.value : '');
}

async function deleteReview(id) {
  if (!confirm('Bạn có chắc muốn xóa đánh giá này?')) return;
  try {
    await fetchJson(`${API}/reviews/${id}`, { method: 'DELETE', headers: headers() });
    showFeedback('Đã xóa đánh giá thành công.', 'success');
    if (Number(document.getElementById('editingReviewId').value) === Number(id)) {
      resetFormMode();
    }
    await refreshAllData();
  } catch (err) {
    showFeedback(err.message, 'error');
  }
}

async function loadPendingAdminReviews() {
  const section = document.getElementById('adminModerationSection');
  const container = document.getElementById('pendingReviews');
  const user = currentUser();
  const wantsAdmin = new URLSearchParams(location.search).get('admin') === 'true' || user.role === 'ADMIN';
  if (!wantsAdmin || !token()) {
    section.style.display = 'none';
    return;
  }

  try {
    const list = await fetchJson(`${API}/reviews/admin/pending`, { headers: headers() });
    section.style.display = 'block';
    if (!Array.isArray(list) || !list.length) {
      container.innerHTML = '<div class="empty-state-box">Không có đánh giá nào đang chờ kiểm duyệt.</div>';
      return;
    }
    container.innerHTML = list.map((r) => `
      <article class="my-review-card">
        <div class="my-review-content">
          <div class="my-review-top">
            <span class="my-review-hotel">${esc(r.authorName)} &middot; ${esc(r.hotelName || ('Khách sạn #' + r.hotelId))}</span>
            <span class="status-badge PENDING">Chờ duyệt</span>
            <span class="stars-row">${renderStarsHtml(r.rating)}</span>
          </div>
          ${r.title ? `<div style="font-weight:600;color:var(--navy-900);margin-bottom:4px;">${esc(r.title)}</div>` : ''}
          <p class="review-body-text">${esc(r.comment)}</p>
        </div>
        <div class="my-review-actions">
          <button type="button" class="btn-outline-warm" data-mod-id="${r.id}" data-mod-status="PUBLISHED">Duyệt</button>
          <button type="button" class="btn-outline-warm btn-outline-danger" data-mod-id="${r.id}" data-mod-status="REJECTED">Từ chối</button>
        </div>
      </article>
    `).join('');

    container.querySelectorAll('[data-mod-id]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const id = Number(btn.getAttribute('data-mod-id'));
        const status = btn.getAttribute('data-mod-status');
        try {
          await fetchJson(`${API}/reviews/admin/${id}/moderation`, {
            method: 'PUT',
            headers: headers(),
            body: JSON.stringify({ status })
          });
          showFeedback(status === 'PUBLISHED' ? 'Đã duyệt đánh giá hiển thị công khai.' : 'Đã từ chối đánh giá.', 'success');
          await refreshAllData();
        } catch (err) {
          showFeedback(err.message, 'error');
        }
      });
    });
  } catch {
    section.style.display = 'none';
  }
}

function updateCommentCounter() {
  const commentEl = document.getElementById('comment');
  const counterEl = document.getElementById('commentCounter');
  if (commentEl && counterEl) {
    counterEl.textContent = `${commentEl.value.length} / 3000 ký tự`;
  }
}

function renderPhotoPreviews() {
  const container = document.getElementById('photoPreviewList');
  if (!container) return;
  container.innerHTML = state.uploadedImages.map((src, idx) => `
    <div class="preview-thumb-item">
      <img src="${esc(src)}" alt="Ảnh xem trước ${idx + 1}">
      <button type="button" class="preview-remove-btn" data-remove-img="${idx}" aria-label="Xóa ảnh">&times;</button>
    </div>
  `).join('');

  container.querySelectorAll('[data-remove-img]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const idx = Number(btn.getAttribute('data-remove-img'));
      state.uploadedImages.splice(idx, 1);
      renderPhotoPreviews();
    });
  });
}

function compressImageToDataUrl(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Không thể đọc tệp ảnh.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Tệp ảnh không hợp lệ.'));
      img.onload = () => {
        const maxDim = 960;
        let { width, height } = img;
        if (width > maxDim || height > maxDim) {
          const ratio = Math.min(maxDim / width, maxDim / height);
          width = Math.round(width * ratio);
          height = Math.round(height * ratio);
        }
        const canvas = document.createElement('canvas');
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(img, 0, 0, width, height);
        resolve(canvas.toDataURL('image/jpeg', 0.8));
      };
      img.src = String(reader.result);
    };
    reader.readAsDataURL(file);
  });
}

function openLightbox(src) {
  if (!src) return;
  const modal = document.getElementById('photoLightbox');
  const img = document.getElementById('lightboxImg');
  if (modal && img) {
    img.src = src;
    modal.style.display = 'flex';
  }
}

function closeLightbox() {
  const modal = document.getElementById('photoLightbox');
  if (modal) modal.style.display = 'none';
}

function subscribeRealtime() {
  if (typeof EventSource === 'undefined') return;
  try {
    state.eventSource = new EventSource(`${API}/reviews/stream`);
    state.eventSource.addEventListener('review-updated', async (event) => {
      let payload = {};
      try {
        payload = JSON.parse(event.data || '{}');
      } catch {}
      if (!state.selectedHotelId || !payload.hotelId || String(state.selectedHotelId) === String(payload.hotelId)) {
        await refreshAllData(true);
        if (payload.action && String(payload.action).startsWith('MODERATED_PUBLISHED')) {
          showRealtimeToast('Vừa có đánh giá mới được công bố.');
        } else if (payload.action && String(payload.action).startsWith('STAFF_REPL')) {
          showRealtimeToast('Nhân viên khách sạn vừa cập nhật phản hồi đánh giá.');
        }
      }
    });
  } catch {}
}

async function focusTargetReview(reviewId) {
  if (!reviewId) return;
  const publicEl = document.getElementById(`review-${reviewId}`);
  const myEl = document.getElementById(`my-review-${reviewId}`);
  let target = publicEl || myEl;

  if (!target) {
    try {
      const single = await fetchJson(`${API}/reviews/${reviewId}`, token() ? { headers: headers() } : undefined);
      if (single && single.status === 'PUBLISHED' && !state.publicItems.some((x) => Number(x.id) === Number(single.id))) {
        state.publicItems = [single, ...state.publicItems];
        renderPublicReviews();
      }
      target = document.getElementById(`review-${reviewId}`) || document.getElementById(`my-review-${reviewId}`);
    } catch {}
  }

  if (target) {
    target.classList.add('review-highlight-pulse');
    target.scrollIntoView({ behavior: 'smooth', block: 'center' });
    setTimeout(() => target.classList.remove('review-highlight-pulse'), 5000);
  }
}

async function refreshAllData(fromRealtime = false) {
  await Promise.all([
    loadSummary(),
    loadPublicReviews(true),
    loadEligibleBookings(),
    loadMyReviews(),
    loadPendingAdminReviews()
  ]);
  if (fromRealtime) {
    updateCommentCounter();
  }
}

function bindEvents() {
  document.getElementById('mobileMenuBtn')?.addEventListener('click', () => {
    document.getElementById('topbarNav')?.classList.toggle('open');
  });

  document.querySelectorAll('#topbarNav a').forEach((link) => {
    link.addEventListener('click', () => {
      document.querySelectorAll('#topbarNav a').forEach((a) => a.classList.remove('active'));
      link.classList.add('active');
      document.getElementById('topbarNav')?.classList.remove('open');
    });
  });

  document.getElementById('statsHotelFilter')?.addEventListener('change', async (e) => {
    state.selectedHotelId = e.target.value;
    await Promise.all([loadSummary(), loadPublicReviews(true)]);
  });

  document.getElementById('reviewHotelSelect')?.addEventListener('change', (e) => {
    populateBookingDropdown(e.target.value);
  });

  document.getElementById('bookingId')?.addEventListener('change', (e) => {
    const selectedOpt = e.target.selectedOptions?.[0];
    const hid = selectedOpt?.getAttribute('data-hotel-id');
    const hotelSelect = document.getElementById('reviewHotelSelect');
    if (hid && hotelSelect && !hotelSelect.value) {
      hotelSelect.value = hid;
    }
  });

  document.querySelectorAll('#starPicker .star-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      updateStarPicker(Number(btn.getAttribute('data-star')));
    });
  });

  ['cleanlinessRating', 'facilitiesRating', 'locationRating', 'serviceRating', 'staffRating'].forEach((id) => {
    document.getElementById(id)?.addEventListener('change', () => {
      state.subCriteriaTouched = true;
    });
  });

  document.getElementById('comment')?.addEventListener('input', updateCommentCounter);

  document.getElementById('btnUploadPhotos')?.addEventListener('click', () => {
    document.getElementById('reviewPhotosInput')?.click();
  });

  document.getElementById('reviewPhotosInput')?.addEventListener('change', async (e) => {
    const files = Array.from(e.target.files || []);
    if (!files.length) return;
    if (state.uploadedImages.length + files.length > 4) {
      showFeedback('Mỗi đánh giá chỉ hỗ trợ tối đa 4 ảnh trải nghiệm.', 'error');
      e.target.value = '';
      return;
    }
    try {
      for (const file of files) {
        const dataUrl = await compressImageToDataUrl(file);
        state.uploadedImages.push(dataUrl);
      }
      renderPhotoPreviews();
      clearFeedback();
    } catch (err) {
      showFeedback(err.message, 'error');
    }
    e.target.value = '';
  });

  document.getElementById('btnCancelEdit')?.addEventListener('click', () => {
    clearFeedback();
    resetFormMode();
    loadEligibleBookings();
  });

  document.getElementById('filterStarSelect')?.addEventListener('change', (e) => {
    state.filterRating = e.target.value;
    loadPublicReviews(true);
  });

  document.getElementById('sortReviewSelect')?.addEventListener('change', (e) => {
    state.sortOrder = e.target.value || 'newest';
    loadPublicReviews(true);
  });

  document.getElementById('btnLoadMoreReviews')?.addEventListener('click', () => {
    state.publicPage += 1;
    loadPublicReviews(false);
  });

  document.getElementById('lightboxClose')?.addEventListener('click', closeLightbox);
  document.getElementById('photoLightbox')?.addEventListener('click', (e) => {
    if (e.target.id === 'photoLightbox') closeLightbox();
  });

  document.getElementById('reviewForm')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    clearFeedback();
    if (!token()) {
      showFeedback('Vui lòng đăng nhập để gửi đánh giá.', 'error');
      return;
    }

    const editingId = document.getElementById('editingReviewId').value;
    const bookingIdVal = Number(document.getElementById('bookingId').value);
    const commentText = document.getElementById('comment').value.trim();

    if (!editingId && !bookingIdVal) {
      showFeedback('Vui lòng chọn đơn lưu trú đã hoàn tất.', 'error');
      return;
    }
    if (commentText.length < 5 || commentText.length > 3000) {
      showFeedback('Nội dung nhận xét cần từ 5 đến 3000 ký tự.', 'error');
      return;
    }

    const payload = {
      bookingId: bookingIdVal,
      rating: Number(document.getElementById('rating').value || 5),
      title: document.getElementById('reviewTitle').value.trim(),
      cleanlinessRating: Number(document.getElementById('cleanlinessRating').value || 5),
      facilitiesRating: Number(document.getElementById('facilitiesRating').value || 5),
      locationRating: Number(document.getElementById('locationRating').value || 5),
      serviceRating: Number(document.getElementById('serviceRating').value || 5),
      staffRating: Number(document.getElementById('staffRating').value || 5),
      comment: commentText,
      images: state.uploadedImages
    };

    const submitBtn = document.getElementById('btnSubmitReview');
    if (submitBtn) submitBtn.disabled = true;

    try {
      const endpoint = editingId ? `${API}/reviews/${editingId}` : `${API}/reviews`;
      const method = editingId ? 'PUT' : 'POST';
      await fetchJson(endpoint, { method, headers: headers(), body: JSON.stringify(payload) });

      showFeedback(
        editingId
          ? 'Đã cập nhật đánh giá và gửi lại hàng chờ kiểm duyệt.'
          : 'Cảm ơn Quý khách! Đánh giá đã được gửi và đang chờ kiểm duyệt.',
        'success'
      );
      resetFormMode();
      await refreshAllData();
    } catch (err) {
      showFeedback(err.message, 'error');
      if (submitBtn) submitBtn.disabled = false;
    }
  });
}

(async function init() {
  bindEvents();
  updateStarPicker(5);
  updateCommentCounter();
  await loadHotels();

  const urlParams = new URLSearchParams(location.search);
  const hotelParam = urlParams.get('hotelId');
  if (hotelParam && state.hotels.some((h) => String(h.id) === String(hotelParam))) {
    state.selectedHotelId = hotelParam;
    const statsFilter = document.getElementById('statsHotelFilter');
    if (statsFilter) statsFilter.value = hotelParam;
  }

  await refreshAllData();
  const reviewParam = urlParams.get('reviewId');
  if (reviewParam) {
    await focusTargetReview(reviewParam);
  }
  subscribeRealtime();
})();
