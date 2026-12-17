/**
 * HESTORA - Unified Interactive Client (Luxury Edition)
 * 100% Real REST API Integration across Search, Filter, Rooms, Booking Wizard,
 * Payment, Voucher, Modify/Cancel, Profile, Notifications, Support & Dynamic FAQs.
 */

(function () {
  'use strict';

  const API_BASE_URL = (window.location.protocol.startsWith('http')
    && window.location.port !== '8080'
    && window.location.port !== '5500'
    && window.location.port !== '5173')
    ? '/api'
    : 'http://localhost:8080/api';

  const POPULAR_DESTINATIONS = [
    { name: 'TP. Hồ Chí Minh', count: 'Khách sạn trung tâm & ven sông' },
    { name: 'Hà Nội', count: 'Khách sạn phố cổ & hồ Tây' },
    { name: 'Đà Nẵng', count: 'Resort biển Mỹ Khê & bán đảo Sơn Trà' },
    { name: 'Phú Quốc', count: 'Biệt thự biển & nghỉ dưỡng 5 sao' },
    { name: 'Nha Trang', count: 'Tổ hợp nghỉ dưỡng vịnh biển' },
    { name: 'Đà Lạt', count: 'Khu nghỉ dưỡng đồi thông' }
  ];

  function isoDaysFromToday(days) {
    const d = new Date();
    d.setDate(d.getDate() + days);
    return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
  }

  function newIdempotencyKey() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
      return window.crypto.randomUUID();
    }
    return 'idem-' + Date.now() + '-' + Math.random().toString(36).slice(2, 10);
  }

  let savedUser = null;
  try {
    savedUser = JSON.parse(localStorage.getItem('hotel_user') || 'null');
    if (savedUser?.token?.startsWith('jwt_mock_')) {
      localStorage.removeItem('hotel_user');
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      savedUser = null;
    }
  } catch (e) {
    savedUser = null;
  }

  const state = {
    destination: '',
    checkInDate: isoDaysFromToday(1),
    checkOutDate: isoDaysFromToday(2),
    adults: 2,
    children: 0,
    roomCount: 1,
    hotels: [],
    selectedHotel: null,
    selectedHotelRooms: [],
    selectedRoom: null,
    selectedHotelTotal: 0,
    appliedPromo: null,
    pendingPaymentBooking: null,
    currentUser: savedUser,
    lastLookupGuest: null
  };

  function authHeaders(extra = {}) {
    const headers = { ...extra };
    const token = state.currentUser?.token || localStorage.getItem('token');
    if (token) headers['Authorization'] = `Bearer ${token}`;
    return headers;
  }

  // =========================================================================
  // REAL API CLIENT (ZERO MOCK FALLBACKS)
  // =========================================================================
  const HotelAPI = {
    async getFeaturedHotels() {
      try {
        const res = await fetch(`${API_BASE_URL}/hotels/featured`, { signal: AbortSignal.timeout(5000) });
        if (!res.ok) throw new Error('Không thể tải danh sách khách sạn.');
        return await res.json();
      } catch (err) {
        console.error(err);
        showToast('Không thể kết nối máy chủ để tải danh sách khách sạn.', 'error');
        return [];
      }
    },

    async searchHotels(filters = {}) {
      try {
        const params = new URLSearchParams();
        if (filters.q) params.set('q', filters.q);
        if (filters.minPrice != null) params.set('minPrice', filters.minPrice);
        if (filters.maxPrice != null) params.set('maxPrice', filters.maxPrice);
        if (filters.stars && filters.stars.length) params.set('stars', filters.stars.join(','));
        if (filters.amenities && filters.amenities.length) params.set('amenities', filters.amenities.join(','));
        if (filters.minRating != null) params.set('minRating', filters.minRating);
        if (filters.sortBy) params.set('sortBy', filters.sortBy);

        const res = await fetch(`${API_BASE_URL}/hotels/search?${params.toString()}`, { signal: AbortSignal.timeout(5000) });
        if (!res.ok) throw new Error('Lỗi tìm kiếm khách sạn.');
        return await res.json();
      } catch (err) {
        console.error(err);
        showToast('Tìm kiếm khách sạn thất bại. Vui lòng thử lại.', 'error');
        return [];
      }
    },

    async getHotelDetail(hotelId) {
      const res = await fetch(`${API_BASE_URL}/hotels/${hotelId}`, { signal: AbortSignal.timeout(5000) });
      if (!res.ok) return null;
      return await res.json();
    },

    async getHotelRooms(hotelId, opts = {}) {
      try {
        const params = new URLSearchParams();
        if (opts.checkIn) params.set('checkIn', opts.checkIn);
        if (opts.checkOut) params.set('checkOut', opts.checkOut);
        if (opts.guests) params.set('guests', opts.guests);
        const qs = params.toString();
        const url = `${API_BASE_URL}/hotels/${hotelId}/rooms${qs ? `?${qs}` : ''}`;
        const res = await fetch(url, { signal: AbortSignal.timeout(5000) });
        if (!res.ok) throw new Error('Không thể tải danh sách phòng.');
        return await res.json();
      } catch (err) {
        console.error(err);
        return [];
      }
    },

    async getHotelReviews(hotelId) {
      try {
        const res = await fetch(`${API_BASE_URL}/reviews?hotelId=${hotelId}`, { signal: AbortSignal.timeout(4000) });
        if (!res.ok) return [];
        return await res.json();
      } catch {
        return [];
      }
    },

    async createBooking(bookingData, idempotencyKey) {
      try {
        const headers = authHeaders({
          'Content-Type': 'application/json',
          'Idempotency-Key': idempotencyKey || newIdempotencyKey()
        });
        const response = await fetch(`${API_BASE_URL}/bookings`, {
          method: 'POST',
          headers,
          body: JSON.stringify(bookingData),
          signal: AbortSignal.timeout(10000)
        });
        const data = await response.json().catch(() => ({}));
        if (!response.ok) {
          return { success: false, message: data.message || 'Không thể tạo đơn đặt phòng.' };
        }
        return data;
      } catch (err) {
        return {
          success: false,
          message: err.name === 'TimeoutError'
            ? 'Máy chủ xử lý quá lâu. Vui lòng thử lại.'
            : 'Không kết nối được máy chủ. Vui lòng thử lại.'
        };
      }
    },

    async requestPaymentOtp(payload, idempotencyKey) {
      try {
        const headers = authHeaders({
          'Content-Type': 'application/json',
          'Idempotency-Key': idempotencyKey || newIdempotencyKey()
        });
        const res = await fetch(`${API_BASE_URL}/payments/request-otp`, {
          method: 'POST',
          headers,
          body: JSON.stringify(payload),
          signal: AbortSignal.timeout(15000)
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
          return { success: false, code: data.code, message: data.message || 'Không thể gửi mã OTP thanh toán.' };
        }
        return data;
      } catch {
        return { success: false, message: 'Không thể kết nối máy chủ để gửi mã OTP.' };
      }
    },

    async processPayment(payload, idempotencyKey) {
      try {
        const headers = authHeaders({
          'Content-Type': 'application/json',
          'Idempotency-Key': idempotencyKey || newIdempotencyKey()
        });
        const res = await fetch(`${API_BASE_URL}/payments/process`, {
          method: 'POST',
          headers,
          body: JSON.stringify(payload),
          signal: AbortSignal.timeout(10000)
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
          return { success: false, message: data.message || 'Thanh toán thất bại.' };
        }
        return data;
      } catch {
        return { success: false, message: 'Không thể kết nối cổng thanh toán.' };
      }
    },

    async authUser(type, credentials) {
      try {
        const response = await fetch(`${API_BASE_URL}/auth/${type}`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(credentials),
          signal: AbortSignal.timeout(15000)
        });
        const result = await response.json().catch(() => ({}));
        if (!response.ok) {
          return {
            success: false,
            code: result.code,
            verificationRequired: Boolean(result.verificationRequired),
            verificationToken: result.verificationToken || null,
            maskedEmail: result.maskedEmail || null,
            expiresInSeconds: result.expiresInSeconds || null,
            resendCooldownSeconds: result.resendCooldownSeconds ?? null,
            message: result.message || (type === 'register' ? 'Không thể tạo tài khoản.' : 'Email hoặc mật khẩu không chính xác.')
          };
        }
        if (type === 'login' && result.success && result.user && result.token) {
          result.user.token = result.token;
          localStorage.setItem('hotel_user', JSON.stringify(result.user));
          localStorage.setItem('token', result.token);
          localStorage.setItem('user', JSON.stringify(result.user));
        }
        return result;
      } catch (err) {
        return { success: false, message: err.message || 'Không thể kết nối máy chủ.' };
      }
    },

    async logout() {
      try {
        await fetch(`${API_BASE_URL}/auth/logout`, { method: 'POST', headers: authHeaders() });
      } catch (_) { }
      localStorage.removeItem('hotel_user');
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      state.currentUser = null;
    },

    async getProfile() {
      const res = await fetch(`${API_BASE_URL}/auth/me`, { headers: authHeaders() });
      if (!res.ok) return null;
      return await res.json();
    },

    async updateProfile(payload) {
      const res = await fetch(`${API_BASE_URL}/auth/profile`, {
        method: 'PUT',
        headers: authHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify(payload)
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) return { success: false, message: data.message || 'Không thể cập nhật hồ sơ.' };
      return data;
    },

    async getPromotions() {
      try {
        const response = await fetch(`${API_BASE_URL}/promotions`, { signal: AbortSignal.timeout(4000) });
        if (!response.ok) return [];
        return await response.json();
      } catch {
        return [];
      }
    },

    async applyPromotion(code, amount) {
      try {
        const response = await fetch(`${API_BASE_URL}/promotions/apply`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ code, bookingAmount: amount }),
          signal: AbortSignal.timeout(4000)
        });
        const data = await response.json().catch(() => null);
        if (!data || typeof data.valid === 'undefined') {
          return { success: false, message: 'Không thể kiểm tra mã khuyến mãi lúc này.' };
        }
        return {
          success: data.valid === true,
          message: data.message,
          code: data.code,
          discountAmount: data.discountAmount || 0,
          finalAmount: data.finalAmount,
          promotion: data.promotion
        };
      } catch {
        return { success: false, message: 'Không kết nối được máy chủ để kiểm tra mã ưu đãi.' };
      }
    },

    async getMyBookings() {
      if (!state.currentUser?.token) return [];
      try {
        const response = await fetch(`${API_BASE_URL}/bookings/my`, {
          headers: authHeaders(),
          signal: AbortSignal.timeout(4000)
        });
        if (response.ok) {
          const bookings = await response.json();
          return Array.isArray(bookings) ? bookings : [];
        }
        if (response.status === 401) {
          localStorage.removeItem('hotel_user');
          localStorage.removeItem('token');
          state.currentUser = null;
          updateUserUI();
          showToast('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.', 'error');
        }
        return [];
      } catch {
        showToast('Không tải được danh sách đơn đặt phòng.', 'error');
        return [];
      }
    },

    async lookupBooking(identifier, email) {
      try {
        const qs = email ? `?email=${encodeURIComponent(email.trim())}` : '';
        const response = await fetch(`${API_BASE_URL}/bookings/${encodeURIComponent(identifier.trim())}${qs}`, {
          headers: authHeaders(),
          signal: AbortSignal.timeout(4000)
        });
        if (!response.ok) return null;
        return await response.json();
      } catch {
        return null;
      }
    },

    async modifyBooking(bookingId, payload) {
      try {
        const res = await fetch(`${API_BASE_URL}/bookings/${encodeURIComponent(bookingId)}/modify`, {
          method: 'PUT',
          headers: authHeaders({ 'Content-Type': 'application/json' }),
          body: JSON.stringify(payload),
          signal: AbortSignal.timeout(6000)
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) return { success: false, message: data.message || 'Không thể thay đổi đơn đặt phòng.' };
        return data;
      } catch {
        return { success: false, message: 'Không kết nối được máy chủ.' };
      }
    },

    async cancelBooking(bookingId, reason, email) {
      try {
        const res = await fetch(`${API_BASE_URL}/bookings/${encodeURIComponent(bookingId)}/cancel`, {
          method: 'PUT',
          headers: authHeaders({ 'Content-Type': 'application/json' }),
          body: JSON.stringify({ reason: reason || 'Khách hàng yêu cầu hủy đơn', email: email || undefined }),
          signal: AbortSignal.timeout(4000)
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) return { success: false, message: data.message || 'Không thể hủy đơn đặt phòng.' };
        return data;
      } catch {
        return { success: false, message: 'Không kết nối được máy chủ khi hủy đơn.' };
      }
    },

    async hideCancelledBooking(bookingId) {
      if (!state.currentUser?.token) return { success: false, message: 'Vui lòng đăng nhập lại.' };
      try {
        const response = await fetch(`${API_BASE_URL}/bookings/${encodeURIComponent(bookingId)}/my`, {
          method: 'DELETE',
          headers: authHeaders(),
          signal: AbortSignal.timeout(5000)
        });
        const result = await response.json().catch(() => ({}));
        return response.ok ? result : { success: false, message: result.message || 'Không thể xóa đơn.' };
      } catch {
        return { success: false, message: 'Không kết nối được máy chủ.' };
      }
    },

    async getVoucher(identifier, email) {
      try {
        const qs = email ? `?email=${encodeURIComponent(email.trim())}` : '';
        const res = await fetch(`${API_BASE_URL}/bookings/${encodeURIComponent(identifier)}/voucher${qs}`, {
          headers: authHeaders(),
          signal: AbortSignal.timeout(4000)
        });
        if (!res.ok) return null;
        return await res.json();
      } catch {
        return null;
      }
    },

    async getMyNotifications() {
      if (!state.currentUser?.token) return [];
      try {
        const res = await fetch(`${API_BASE_URL}/notifications/my`, { headers: authHeaders(), signal: AbortSignal.timeout(4000) });
        if (!res.ok) return [];
        return await res.json();
      } catch {
        return [];
      }
    },

    async markNotificationRead(id) {
      await fetch(`${API_BASE_URL}/notifications/${id}/read`, { method: 'PUT', headers: authHeaders() }).catch(() => { });
    },

    async markAllNotificationsRead() {
      await fetch(`${API_BASE_URL}/notifications/read-all`, { method: 'PUT', headers: authHeaders() }).catch(() => { });
    },

    async getFaqs() {
      try {
        const res = await fetch(`${API_BASE_URL}/faqs`, { signal: AbortSignal.timeout(4000) });
        if (!res.ok) return [];
        return await res.json();
      } catch {
        return [];
      }
    },

    async submitSupport(data) {
      try {
        const res = await fetch(`${API_BASE_URL}/support/requests`, {
          method: 'POST',
          headers: authHeaders({ 'Content-Type': 'application/json' }),
          body: JSON.stringify(data),
          signal: AbortSignal.timeout(5000)
        });
        const result = await res.json().catch(() => ({}));
        if (!res.ok) return { success: false, message: result.message || 'Không thể gửi yêu cầu hỗ trợ.' };
        return result;
      } catch {
        return { success: false, message: 'Không kết nối được máy chủ khi gửi yêu cầu hỗ trợ.' };
      }
    }
  };

  // =========================================================================
  // HELPERS
  // =========================================================================
  function formatVND(amount) {
    return new Intl.NumberFormat('vi-VN').format(Math.round(amount || 0)) + 'đ';
  }

  function escapeHtml(value) {
    return String(value ?? '').replace(/[&<>"']/g, (char) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    })[char]);
  }

  function formatDateDisplay(dateStr) {
    if (!dateStr) return '';
    const parts = String(dateStr).slice(0, 10).split('-');
    return parts.length === 3 ? `${parts[2]}/${parts[1]}/${parts[0]}` : dateStr;
  }

  function calcNights(inVal, outVal) {
    if (!inVal || !outVal) return 1;
    const diff = Math.round((new Date(outVal) - new Date(inVal)) / (1000 * 60 * 60 * 24));
    return Math.max(1, isNaN(diff) ? 1 : diff);
  }

  function showToast(message, type = 'success') {
    let container = document.getElementById('toastContainer');
    if (!container) {
      container = document.createElement('div');
      container.id = 'toastContainer';
      container.className = 'toast-container';
      document.body.appendChild(container);
    }
    const toast = document.createElement('div');
    toast.className = `toast toast-${type}`;
    toast.innerHTML = `
      <span class="toast-icon">
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"></path>
          <polyline points="22 4 12 14.01 9 11.01"></polyline>
        </svg>
      </span>
      <span class="toast-text">${escapeHtml(message)}</span>
    `;
    container.appendChild(toast);
    setTimeout(() => {
      toast.style.opacity = '0';
      toast.style.transform = 'translateX(50px)';
      toast.style.transition = 'all 0.3s ease';
      setTimeout(() => toast.remove(), 300);
    }, 3800);
  }

  // =========================================================================
  // BOOTSTRAP
  // =========================================================================
  document.addEventListener('DOMContentLoaded', async () => {
    initNavbar();
    initSearchWidget();
    initSidebarFilters();
    initHotelDetailModal();
    initAuthModal();
    initBookingModal();
    initPaymentModal();
    initModifyBookingModal();
    initProfileModal();
    initNotificationsModal();
    initQuickSearch();
    window.HotelAPI = HotelAPI;
    window.HestoraToast = showToast;
    initPromotionsModal();
    initMyBookingsModal();
    initVoucherModal();
    initSupportModal();

    await loadFeaturedHotels();
    updateUserUI();
    refreshNotificationBadge();
    subscribeCustomerNotificationStream();

    const query = new URLSearchParams(window.location.search);
    const recoveryEmail = query.get('email');
    if (recoveryEmail) {
      const loginEmail = document.getElementById('loginEmail');
      if (loginEmail) loginEmail.value = recoveryEmail;
    }
    if (query.get('auth') === 'login') openAuthModal('login');
    if (query.get('verified') === '1') {
      showToast('Xác thực email thành công! Bạn có thể đăng nhập ngay.', 'success');
    }
    const paymentSuccessBookingId = query.get('paymentSuccess');
    if (paymentSuccessBookingId) {
      let receiptMeta = null;
      try {
        receiptMeta = JSON.parse(sessionStorage.getItem('hestora_payment_receipt') || 'null');
        sessionStorage.removeItem('hestora_payment_receipt');
      } catch (_) {}
      const txnNote = receiptMeta?.transactionId ? ` Mã GD: ${receiptMeta.transactionId}` : '';
      showToast(`Thanh toán thành công!${txnNote}`, 'success');
      refreshNotificationBadge();
      openVoucherModal(paymentSuccessBookingId, receiptMeta?.guestEmail || state.currentUser?.email || '');
      if (window.history?.replaceState) {
        window.history.replaceState({}, '', 'index.html');
      }
    }
  });

  // =========================================================================
  // NAVBAR & ACCOUNT MENU
  // =========================================================================
  function initNavbar() {
    const header = document.querySelector('.site-header');
    const mobileToggle = document.getElementById('mobileToggle');
    const navMenu = document.getElementById('navMenu');

    window.addEventListener('scroll', () => {
      if (window.scrollY > 40) header?.classList.add('scrolled');
      else header?.classList.remove('scrolled');
    });

    mobileToggle?.addEventListener('click', () => navMenu?.classList.toggle('active'));

    document.querySelectorAll('.nav-link').forEach(link => {
      link.addEventListener('click', (e) => {
        const href = link.getAttribute('href');
        if (href && href.startsWith('#')) {
          e.preventDefault();
          const target = document.querySelector(href);
          if (target) {
            target.scrollIntoView({ behavior: 'smooth' });
            document.querySelectorAll('.nav-link').forEach(l => l.classList.remove('active'));
            link.classList.add('active');
            navMenu?.classList.remove('active');
          }
        }
      });
    });

    document.getElementById('navPromotions')?.addEventListener('click', () => {
      document.getElementById('promotionsSection')?.scrollIntoView({ behavior: 'smooth' });
      navMenu?.classList.remove('active');
    });
    document.getElementById('navMyBookings')?.addEventListener('click', () => openMyBookingsModal());
    document.getElementById('navLookupBooking')?.addEventListener('click', () => {
      openMyBookingsModal(true);
    });
    document.getElementById('navSupport')?.addEventListener('click', (e) => {
      e.preventDefault();
      openSupportModal();
    });
    document.getElementById('featureSupportItem')?.addEventListener('click', () => openSupportModal());
    document.getElementById('btnNavNotifications')?.addEventListener('click', () => openNotificationsModal());
  }

  function updateUserUI() {
    const loginBtn = document.getElementById('btnNavLogin');
    const registerBtn = document.getElementById('btnNavRegister');
    const adminLink = document.getElementById('navAdmin');
    const staffLink = document.getElementById('navStaff');
    const notifBtn = document.getElementById('btnNavNotifications');

    if (state.currentUser && loginBtn && registerBtn) {
      const role = String(state.currentUser.role || 'USER').toUpperCase();
      const isAdmin = role === 'ADMIN';
      const isStaff = role === 'STAFF' || role === 'MANAGER';

      if (adminLink) adminLink.style.display = isAdmin ? 'inline-block' : 'none';
      if (staffLink) staffLink.style.display = isStaff ? 'inline-block' : 'none';
      if (notifBtn) notifBtn.style.display = 'inline-flex';

      const name = String(state.currentUser.name || state.currentUser.email || 'Tài khoản');
      const safeName = escapeHtml(name);
      const safeEmail = escapeHtml(state.currentUser.email || '');
      const initial = name.trim().charAt(0).toLocaleUpperCase('vi-VN') || 'T';
      loginBtn.classList.add('account-trigger');
      loginBtn.setAttribute('aria-haspopup', 'true');
      loginBtn.setAttribute('aria-expanded', 'false');
      loginBtn.innerHTML = `<span class="account-avatar" aria-hidden="true">${escapeHtml(initial)}</span><span class="account-name">${safeName}</span><span class="account-chevron" aria-hidden="true"></span>`;
      loginBtn.onclick = (event) => {
        event.stopPropagation();
        const existing = document.getElementById('accountMenu');
        if (existing) {
          existing.remove();
          loginBtn.setAttribute('aria-expanded', 'false');
          return;
        }
        document.querySelectorAll('#accountMenu').forEach((m) => m.remove());
        const menu = document.createElement('div');
        menu.id = 'accountMenu';
        menu.className = 'account-menu';

        let roleButtons = '';
        if (isAdmin) roleButtons = '<button type="button" data-action="admin">Trang Quản trị Hệ thống</button>';
        else if (isStaff) roleButtons = '<button type="button" data-action="staff">Bàn làm việc Lễ tân</button>';

        menu.innerHTML = `
          <div class="account-menu-heading">
            <strong>${safeName}</strong>
            <span>${safeEmail} <span style="font-size:10px; color:var(--accent-primary); font-weight:700;">[${escapeHtml(role)}]</span></span>
          </div>
          <button type="button" data-action="profile">Thông tin tài khoản</button>
          <button type="button" data-action="bookings">Đơn đặt phòng của tôi</button>
          <button type="button" data-action="notifications">Thông báo của tôi</button>
          <button type="button" data-action="password">Đổi mật khẩu</button>
          ${roleButtons}
          <button type="button" class="account-logout" data-action="logout">Đăng xuất</button>`;
        loginBtn.parentElement?.appendChild(menu);
        loginBtn.setAttribute('aria-expanded', 'true');
        menu.addEventListener('click', async (e) => {
          const action = e.target.closest('[data-action]')?.dataset.action;
          menu.remove();
          loginBtn.setAttribute('aria-expanded', 'false');
          if (action === 'profile') openProfileModal();
          if (action === 'bookings') openMyBookingsModal();
          if (action === 'notifications') openNotificationsModal();
          if (action === 'password') window.location.href = 'change-password.html';
          if (action === 'admin') window.location.href = '/admin/dashboard';
          if (action === 'staff') window.location.href = '/staff/dashboard';
          if (action === 'logout') {
            await HotelAPI.logout();
            updateUserUI();
            refreshNotificationBadge();
            showToast('Đã đăng xuất thành công', 'info');
          }
        });
        const dismiss = (e) => {
          if (!menu.contains(e.target) && e.target !== loginBtn) {
            menu.remove();
            loginBtn.setAttribute('aria-expanded', 'false');
            document.removeEventListener('click', dismiss);
          }
        };
        setTimeout(() => document.addEventListener('click', dismiss), 0);
      };
      registerBtn.style.display = 'none';
    } else if (loginBtn && registerBtn) {
      loginBtn.classList.remove('account-trigger');
      loginBtn.textContent = 'Đăng nhập';
      loginBtn.onclick = () => openAuthModal('login');
      registerBtn.style.display = 'inline-flex';
      registerBtn.onclick = () => openAuthModal('register');
      if (adminLink) adminLink.style.display = 'none';
      if (staffLink) staffLink.style.display = 'none';
      if (notifBtn) notifBtn.style.display = 'none';
    }
  }

  // =========================================================================
  // SEARCH & SIDEBAR FILTERS + SORTING [FR-10..13]
  // =========================================================================
  function initSearchWidget() {
    const locationInput = document.getElementById('locationInput');
    const locationPopover = document.getElementById('locationPopover');
    const checkInInput = document.getElementById('checkInInput');
    const checkOutInput = document.getElementById('checkOutInput');
    const checkInDisplay = document.getElementById('checkInDisplay');
    const checkOutDisplay = document.getElementById('checkOutDisplay');
    const nightsBadge = document.getElementById('nightsBadge');
    const guestField = document.getElementById('guestField');
    const guestPopover = document.getElementById('guestPopover');
    const guestDisplay = document.getElementById('guestDisplay');
    const searchSubmitBtn = document.getElementById('btnSearchSubmit');

    const updateNightsBadge = () => {
      if (nightsBadge) {
        nightsBadge.textContent = `(${calcNights(state.checkInDate, state.checkOutDate)} đêm)`;
      }
    };

    const popoverList = document.getElementById('locationSuggestions');
    if (popoverList) {
      popoverList.innerHTML = POPULAR_DESTINATIONS.map(d => `
        <div class="location-item" data-value="${escapeHtml(d.name)}">
          <span class="field-icon">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z"></path>
              <circle cx="12" cy="10" r="3"></circle>
            </svg>
          </span>
          <div>
            <div class="location-name">${escapeHtml(d.name)}</div>
            <div class="location-desc">${escapeHtml(d.count)}</div>
          </div>
        </div>
      `).join('');

      popoverList.querySelectorAll('.location-item').forEach(item => {
        item.addEventListener('click', (e) => {
          const val = item.getAttribute('data-value') || '';
          if (locationInput) locationInput.value = val;
          state.destination = val;
          locationPopover?.classList.remove('active');
          e.stopPropagation();
        });
      });
    }

    locationInput?.addEventListener('focus', () => {
      closeAllPopovers();
      locationPopover?.classList.add('active');
    });
    locationInput?.addEventListener('input', (e) => { state.destination = e.target.value; });

    if (checkInInput && checkInDisplay) {
      checkInInput.min = isoDaysFromToday(0);
      checkInInput.value = state.checkInDate;
      checkInDisplay.textContent = formatDateDisplay(state.checkInDate);
      checkInInput.addEventListener('change', (e) => {
        state.checkInDate = e.target.value;
        checkInDisplay.textContent = formatDateDisplay(e.target.value);
        if (state.checkOutDate <= state.checkInDate) {
          const next = new Date(e.target.value);
          next.setDate(next.getDate() + 1);
          const nextStr = next.toISOString().split('T')[0];
          state.checkOutDate = nextStr;
          if (checkOutInput) checkOutInput.value = nextStr;
          if (checkOutDisplay) checkOutDisplay.textContent = formatDateDisplay(nextStr);
        }
        updateNightsBadge();
      });
    }

    if (checkOutInput && checkOutDisplay) {
      checkOutInput.min = isoDaysFromToday(1);
      checkOutInput.value = state.checkOutDate;
      checkOutDisplay.textContent = formatDateDisplay(state.checkOutDate);
      checkOutInput.addEventListener('change', (e) => {
        state.checkOutDate = e.target.value;
        checkOutDisplay.textContent = formatDateDisplay(e.target.value);
        updateNightsBadge();
      });
    }
    updateNightsBadge();

    if (guestField && guestPopover) {
      guestField.addEventListener('click', (e) => {
        e.stopPropagation();
        const isActive = guestPopover.classList.contains('active');
        closeAllPopovers();
        if (!isActive) guestPopover.classList.add('active');
      });

      const updateSummary = () => {
        if (guestDisplay) guestDisplay.textContent = `${state.adults} người lớn, ${state.children} trẻ em`;
      };

      document.getElementById('adultsMinus')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (state.adults > 1) {
          state.adults--;
          document.getElementById('adultsCount').textContent = state.adults;
          updateSummary();
        }
      });
      document.getElementById('adultsPlus')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (state.adults < 10) {
          state.adults++;
          document.getElementById('adultsCount').textContent = state.adults;
          updateSummary();
        }
      });
      document.getElementById('childrenMinus')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (state.children > 0) {
          state.children--;
          document.getElementById('childrenCount').textContent = state.children;
          updateSummary();
        }
      });
      document.getElementById('childrenPlus')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (state.children < 6) {
          state.children++;
          document.getElementById('childrenCount').textContent = state.children;
          updateSummary();
        }
      });
    }

    document.addEventListener('click', (e) => {
      if (!e.target.closest('.search-field') && !e.target.closest('.dropdown-popover')) {
        closeAllPopovers();
      }
    });

    function closeAllPopovers() {
      locationPopover?.classList.remove('active');
      guestPopover?.classList.remove('active');
    }

    searchSubmitBtn?.addEventListener('click', async () => {
      searchSubmitBtn.disabled = true;
      await applyHotelFiltersAndSort();
      searchSubmitBtn.disabled = false;
      document.getElementById('hotelsSection')?.scrollIntoView({ behavior: 'smooth' });
      showToast(`Đã tìm thấy ${state.hotels.length} khách sạn phù hợp!`);
    });
  }

  function initSidebarFilters() {
    const priceRange = document.getElementById('filterPriceRange');
    const priceDisplay = document.getElementById('filterPriceMaxDisplay');
    const sortSel = document.getElementById('sortSelector');
    const btnReset = document.getElementById('btnResetFilters');
    const linkViewAll = document.getElementById('linkViewAll');

    priceRange?.addEventListener('input', () => {
      if (priceDisplay) priceDisplay.textContent = `Tối đa: ${formatVND(priceRange.value)}`;
    });
    priceRange?.addEventListener('change', () => applyHotelFiltersAndSort());

    document.querySelectorAll('.filter-star-cb, .filter-amenity-cb').forEach(cb => {
      cb.addEventListener('change', () => applyHotelFiltersAndSort());
    });

    sortSel?.addEventListener('change', () => applyHotelFiltersAndSort());

    const resetAllFilters = async () => {
      if (priceRange) {
        priceRange.value = priceRange.max || 10000000;
        if (priceDisplay) priceDisplay.textContent = `Tối đa: ${formatVND(priceRange.value)}`;
      }
      document.querySelectorAll('.filter-star-cb').forEach(cb => { cb.checked = true; });
      document.querySelectorAll('.filter-amenity-cb').forEach(cb => { cb.checked = false; });
      const locInp = document.getElementById('locationInput');
      if (locInp) locInp.value = '';
      state.destination = '';
      if (sortSel) sortSel.value = 'featured';
      await applyHotelFiltersAndSort();
    };

    btnReset?.addEventListener('click', resetAllFilters);
    linkViewAll?.addEventListener('click', resetAllFilters);
  }

  async function applyHotelFiltersAndSort() {
    const priceRange = document.getElementById('filterPriceRange');
    const maxPrice = priceRange ? Number(priceRange.value) : null;
    const stars = Array.from(document.querySelectorAll('.filter-star-cb:checked')).map(cb => Number(cb.value));
    const amenities = Array.from(document.querySelectorAll('.filter-amenity-cb:checked')).map(cb => cb.value);
    const sortBy = document.getElementById('sortSelector')?.value || 'featured';

    const results = await HotelAPI.searchHotels({
      q: state.destination,
      maxPrice: (maxPrice && maxPrice < Number(priceRange?.max || 10000000)) ? maxPrice : null,
      stars: stars.length < 3 ? stars : [],
      amenities,
      sortBy
    });
    state.hotels = Array.isArray(results) ? results : [];
    renderHotelCards(state.hotels);
  }

  async function loadFeaturedHotels() {
    const hotels = await HotelAPI.getFeaturedHotels();
    state.hotels = Array.isArray(hotels) ? hotels : [];
    renderHotelCards(state.hotels);
  }

  function renderHotelCards(hotels) {
    const grid = document.getElementById('hotelsGrid');
    const countEl = document.getElementById('resultsCount');
    if (countEl) countEl.textContent = hotels.length;
    if (!grid) return;

    if (hotels.length === 0) {
      grid.innerHTML = `
        <div style="grid-column: 1 / -1; text-align: center; padding: 48px 0; color: var(--text-secondary);">
          <p style="font-size: 1.1rem; margin-bottom: 16px;">Không tìm thấy khách sạn nào phù hợp với bộ lọc hiện tại.</p>
          <button id="btnResetSearch" class="btn-pill btn-primary">Xem tất cả khách sạn</button>
        </div>
      `;
      document.getElementById('btnResetSearch')?.addEventListener('click', () => {
        document.getElementById('btnResetFilters')?.click();
      });
      return;
    }

    grid.innerHTML = hotels.map(hotel => `
      <div class="hotel-card" data-id="${hotel.id}" style="cursor:pointer;">
        <div class="hotel-card-media">
          <span class="card-badge badge-${escapeHtml(hotel.badgeType || 'featured')}">${escapeHtml(hotel.badge || 'Nổi bật')}</span>
          <button class="wishlist-btn ${hotel.isWishlisted ? 'active' : ''}" data-id="${hotel.id}" title="Yêu thích">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="${hotel.isWishlisted ? 'currentColor' : 'none'}" stroke="currentColor" stroke-width="2">
              <path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z"></path>
            </svg>
          </button>
          <img src="${escapeHtml(hotel.image || 'assets/images/hotel_grand_vista.jpg')}" alt="${escapeHtml(hotel.name)}" class="hotel-img" loading="lazy">
        </div>
        <div class="hotel-card-body">
          <h3 class="hotel-name">${escapeHtml(hotel.name)}</h3>
          <div class="hotel-rating">
            <span class="rating-star">★</span>
            <span class="rating-score">${hotel.rating || 5.0}</span>
            <span class="rating-reviews">(${hotel.reviewsCount || 0} đánh giá · ${hotel.stars || 5} sao)</span>
          </div>
          <div class="hotel-location">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z"></path>
              <circle cx="12" cy="10" r="3"></circle>
            </svg>
            <span>${escapeHtml(hotel.location)}</span>
          </div>
          <div class="hotel-pricing">
            <span class="price-main">${formatVND(hotel.price)}</span>
            <span class="price-unit">/ đêm</span>
            ${hotel.originalPrice ? `<span class="price-original">${formatVND(hotel.originalPrice)}</span>` : ''}
          </div>
          <div style="display:flex; gap:8px;">
            <button type="button" class="btn-pill btn-ghost btn-view-detail" data-hotel-id="${hotel.id}" style="flex:1;">Chi tiết</button>
            <button type="button" class="btn-book" data-hotel-id="${hotel.id}" style="flex:1.4;">
              Đặt phòng
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <line x1="5" y1="12" x2="19" y2="12"></line>
                <polyline points="12 5 19 12 12 19"></polyline>
              </svg>
            </button>
          </div>
        </div>
      </div>
    `).join('');

    grid.querySelectorAll('.wishlist-btn').forEach(btn => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const id = parseInt(btn.getAttribute('data-id'));
        const h = state.hotels.find(x => x.id === id);
        if (h) {
          h.isWishlisted = !h.isWishlisted;
          btn.classList.toggle('active', h.isWishlisted);
          btn.querySelector('svg')?.setAttribute('fill', h.isWishlisted ? 'currentColor' : 'none');
          showToast(h.isWishlisted ? `Đã thêm ${h.name} vào Yêu thích!` : `Đã bỏ ${h.name} khỏi Yêu thích.`, 'info');
        }
      });
    });

    grid.querySelectorAll('.btn-book').forEach(btn => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const id = parseInt(btn.getAttribute('data-hotel-id'));
        const hotel = state.hotels.find(h => h.id === id);
        if (hotel) openBookingModal(hotel);
      });
    });

    grid.querySelectorAll('.btn-view-detail, .hotel-card').forEach(el => {
      el.addEventListener('click', (e) => {
        if (e.target.closest('.btn-book') || e.target.closest('.wishlist-btn')) return;
        const id = parseInt(el.getAttribute('data-hotel-id') || el.getAttribute('data-id'));
        const hotel = state.hotels.find(h => h.id === id);
        if (hotel) openHotelDetailModal(hotel);
      });
    });
  }

  // =========================================================================
  // HOTEL DETAIL & REVIEWS MODAL [FR-14, FR-17, FR-47]
  // =========================================================================
  function initHotelDetailModal() {
    const modal = document.getElementById('hotelDetailModal');
    document.getElementById('closeHotelDetailModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });
  }

  async function openHotelDetailModal(hotelSummary) {
    const modal = document.getElementById('hotelDetailModal');
    const body = document.getElementById('hotelDetailBody');
    const title = document.getElementById('hotelDetailTitle');
    if (!modal || !body) return;
    if (title) title.textContent = hotelSummary.name;
    body.innerHTML = '<div style="text-align:center;padding:30px;color:var(--text-secondary);">Đang tải thông tin khách sạn &amp; đánh giá...</div>';
    modal.classList.add('active');

    const [hotel, rooms, reviews] = await Promise.all([
      HotelAPI.getHotelDetail(hotelSummary.id).then(d => d || hotelSummary),
      HotelAPI.getHotelRooms(hotelSummary.id, { checkIn: state.checkInDate, checkOut: state.checkOutDate }),
      HotelAPI.getHotelReviews(hotelSummary.id)
    ]);

    body.innerHTML = `
      <div style="display:grid; grid-template-columns:260px 1fr; gap:18px; margin-bottom:18px;">
        <img src="${escapeHtml(hotel.image || 'assets/images/hotel_grand_vista.jpg')}" alt="${escapeHtml(hotel.name)}" style="width:100%; height:190px; object-fit:cover; border-radius:10px;">
        <div>
          <div style="font-size:0.85rem; color:var(--accent-primary); font-weight:700; margin-bottom:4px;">★ ${hotel.rating || 5.0} (${hotel.reviewsCount || 0} đánh giá) · ${hotel.stars || 5} Sao</div>
          <p style="font-size:0.9rem; color:var(--text-secondary); margin:0 0 10px;">${escapeHtml(hotel.description || '')}</p>
          <div style="font-size:0.85rem; margin-bottom:6px;"><strong>Địa chỉ:</strong> ${escapeHtml(hotel.address || hotel.location)}</div>
          <div style="font-size:0.85rem; margin-bottom:6px;"><strong>Tiện nghi:</strong> ${escapeHtml(hotel.amenities || 'Wifi, Hồ bơi, Nhà hàng')}</div>
          <div style="font-size:0.82rem; color:var(--text-muted);">Check-in: ${escapeHtml(hotel.checkin || '14:00')} · Check-out: ${escapeHtml(hotel.checkout || '12:00')}</div>
          ${hotel.cancellationPolicy ? `<div style="font-size:0.82rem; color:var(--text-muted); margin-top:4px;">Chính sách hủy: ${escapeHtml(hotel.cancellationPolicy)}</div>` : ''}
        </div>
      </div>

      <h4 style="margin:14px 0 8px;">Danh sách hạng phòng (${rooms.length})</h4>
      <div style="display:grid; gap:10px; margin-bottom:18px;">
        ${rooms.length ? rooms.map(r => `
          <div style="display:flex; justify-content:space-between; align-items:center; padding:12px; border:1px solid var(--border-subtle); border-radius:8px; background:rgba(255,255,255,0.02);">
            <div>
              <strong>${escapeHtml(r.roomType)}</strong>
              <div style="font-size:0.82rem; color:var(--text-secondary);">Sức chứa: ${r.capacity || 2} khách · Còn ${r.availableRooms ?? r.totalRooms ?? 1} phòng · ${escapeHtml(r.bedType || 'Queen')} · ${escapeHtml(r.amenities || '')}</div>
            </div>
            <div style="text-align:right;">
              <div style="font-weight:700; color:var(--accent-primary);">${formatVND(r.pricePerNight)}/đêm</div>
              <button type="button" class="btn-pill btn-primary btn-detail-book" data-room-id="${r.id}" style="padding:6px 14px; font-size:0.8rem; margin-top:4px;">Chọn đặt</button>
            </div>
          </div>
        `).join('') : '<div style="color:var(--text-muted);">Chưa có dữ liệu phòng.</div>'}
      </div>

      <h4 style="margin:14px 0 8px;">Đánh giá từ khách lưu trú (${reviews.length})</h4>
      <div style="display:grid; gap:10px;">
        ${reviews.length ? reviews.map(rv => `
          <div style="padding:10px 12px; border:1px solid var(--border-subtle); border-radius:8px;">
            <div style="display:flex; justify-content:space-between; font-size:0.85rem;">
              <strong>${escapeHtml(rv.authorName || rv.userName || rv.guestName || 'Khách hàng')}</strong>
              <span style="color:#eab308;">★ ${rv.rating}/5</span>
            </div>
            <p style="margin:6px 0 0; font-size:0.86rem; color:var(--text-secondary);">${escapeHtml(rv.comment)}</p>
          </div>
        `).join('') : '<div style="color:var(--text-muted); font-size:0.85rem;">Chưa có đánh giá nào được hiển thị.</div>'}
      </div>
    `;

    body.querySelectorAll('.btn-detail-book').forEach(btn => {
      btn.addEventListener('click', () => {
        const roomId = Number(btn.getAttribute('data-room-id'));
        modal.classList.remove('active');
        openBookingModal(hotel, roomId);
      });
    });
  }

  // =========================================================================
  // 3-STEP BOOKING WIZARD MODAL [FR-15..29]
  // =========================================================================
  function setWizardStep(stepNum) {
    [1, 2, 3].forEach(n => {
      document.getElementById(`wizardNode${n}`)?.classList.toggle('active', n === stepNum);
      document.getElementById(`wizardStep${n}`)?.classList.toggle('active', n === stepNum);
    });
    calculateBookingSummary();
  }

  function initBookingModal() {
    const modal = document.getElementById('bookingModal');
    const closeBtn = document.getElementById('closeBookingModal');
    const form = document.getElementById('bookingForm');
    const btnApplyPromo = document.getElementById('btnApplyPromo');
    const promoFeedback = document.getElementById('promoFeedback');

    closeBtn?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    document.getElementById('btnNextToStep2')?.addEventListener('click', () => {
      if (!state.selectedRoom) {
        showToast('Vui lòng chọn một hạng phòng khả dụng.', 'error');
        return;
      }
      const inVal = document.getElementById('bookCheckIn')?.value;
      const outVal = document.getElementById('bookCheckOut')?.value;
      if (!inVal || !outVal || outVal <= inVal) {
        showToast('Ngày trả phòng phải sau ngày nhận phòng.', 'error');
        return;
      }
      setWizardStep(2);
    });
    document.getElementById('btnBackToStep1')?.addEventListener('click', () => setWizardStep(1));
    document.getElementById('btnNextToStep3')?.addEventListener('click', () => setWizardStep(3));
    document.getElementById('btnBackToStep2')?.addEventListener('click', () => setWizardStep(2));

    ['addonBuffet', 'addonPickup', 'addonSpa', 'addonLaundry'].forEach(id => {
      document.getElementById(id)?.addEventListener('change', calculateBookingSummary);
    });

    const reloadWizardRooms = async () => {
      if (!state.selectedHotel) return;
      const checkIn = document.getElementById('bookCheckIn')?.value;
      const checkOut = document.getElementById('bookCheckOut')?.value;
      const roomCount = Math.max(1, Number(document.getElementById('bookRoomCount')?.value || 1));
      state.checkInDate = checkIn;
      state.checkOutDate = checkOut;
      state.roomCount = roomCount;
      state.appliedPromo = null;
      await loadWizardRoomsList(state.selectedHotel.id, state.selectedRoom?.id);
      calculateBookingSummary();
    };
    document.getElementById('bookCheckIn')?.addEventListener('change', reloadWizardRooms);
    document.getElementById('bookCheckOut')?.addEventListener('change', reloadWizardRooms);
    document.getElementById('bookRoomCount')?.addEventListener('change', reloadWizardRooms);

    btnApplyPromo?.addEventListener('click', async () => {
      const code = (document.getElementById('bookPromoCode')?.value || '').trim();
      if (!code) {
        if (promoFeedback) {
          promoFeedback.style.display = 'block';
          promoFeedback.style.color = '#f87171';
          promoFeedback.textContent = 'Vui lòng nhập mã ưu đãi trước khi áp dụng.';
        }
        return;
      }
      btnApplyPromo.disabled = true;
      btnApplyPromo.textContent = 'Đang kiểm tra...';

      const { baseAmount } = computeWizardAmounts();
      const res = await HotelAPI.applyPromotion(code, baseAmount);
      btnApplyPromo.disabled = false;
      btnApplyPromo.textContent = 'Áp dụng';

      if (res.success) {
        state.appliedPromo = { code: String(res.code || code).toUpperCase(), discountAmount: res.discountAmount || 0 };
        if (promoFeedback) {
          promoFeedback.style.display = 'block';
          promoFeedback.style.color = '#4ade80';
          promoFeedback.textContent = `Áp dụng thành công! Giảm ${formatVND(state.appliedPromo.discountAmount)}`;
        }
        calculateBookingSummary();
        showToast(`Áp dụng mã ưu đãi ${state.appliedPromo.code} thành công!`);
      } else {
        state.appliedPromo = null;
        if (promoFeedback) {
          promoFeedback.style.display = 'block';
          promoFeedback.style.color = '#f87171';
          promoFeedback.textContent = res.message || 'Mã ưu đãi không hợp lệ hoặc không đủ điều kiện.';
        }
        calculateBookingSummary();
      }
    });

    form?.addEventListener('submit', async (e) => {
      e.preventDefault();
      if (!state.selectedHotel || !state.selectedRoom) {
        showToast('Vui lòng chọn hạng phòng trước khi đặt.', 'error');
        return;
      }
      const submitBtn = form.querySelector('button[type="submit"]');
      if (submitBtn) { submitBtn.disabled = true; submitBtn.textContent = 'Đang tạo đơn...'; }

      const { addonsKeys } = computeWizardAmounts();
      const paymentMethod = document.getElementById('bookPaymentMethod')?.value || 'CASH_ON_ARRIVAL';
      const roomCount = Math.max(1, Number(document.getElementById('bookRoomCount')?.value || 1));

      const bookingPayload = {
        hotelId: state.selectedHotel.id,
        hotelName: state.selectedHotel.name,
        roomId: state.selectedRoom.id,
        roomType: state.selectedRoom.roomType,
        roomCount,
        adults: state.adults,
        children: state.children,
        addonsJson: addonsKeys.join(','),
        guestName: document.getElementById('bookGuestName')?.value.trim(),
        guestPhone: document.getElementById('bookGuestPhone')?.value.trim(),
        guestEmail: document.getElementById('bookGuestEmail')?.value.trim(),
        checkIn: document.getElementById('bookCheckIn')?.value,
        checkOut: document.getElementById('bookCheckOut')?.value,
        promotionCode: state.appliedPromo?.code || null,
        paymentMethod,
        specialRequests: document.getElementById('bookSpecialRequests')?.value.trim() || ''
      };

      const res = await HotelAPI.createBooking(bookingPayload, newIdempotencyKey());
      if (submitBtn) { submitBtn.disabled = false; submitBtn.textContent = 'Xác nhận đặt phòng ngay'; }

      if (res.success && res.booking) {
        modal?.classList.remove('active');
        state.lastLookupGuest = bookingPayload.guestEmail;
        const b = res.booking;
        if (paymentMethod === 'VNPAY' || paymentMethod === 'CREDIT_CARD') {
          openPaymentModal(b);
        } else {
          showToast(`Đặt phòng thành công! Mã đơn: ${b.bookingId}`);
          openVoucherModal(b.bookingId, b.guestEmail);
        }
      } else {
        showToast(res.message || 'Không thể đặt phòng, vui lòng kiểm tra lại.', 'error');
      }
    });
  }

  async function openBookingModal(hotel, preselectedRoomId = null) {
    state.selectedHotel = hotel;
    state.appliedPromo = null;
    const modal = document.getElementById('bookingModal');
    if (!modal) return;

    document.getElementById('modalHotelName').textContent = hotel.name || '';
    document.getElementById('modalHotelLocation').textContent = hotel.location || '';
    document.getElementById('modalHotelImg').src = hotel.image || 'assets/images/hotel_grand_vista.jpg';
    document.getElementById('promoFeedback').style.display = 'none';
    document.getElementById('bookPromoCode').value = window.__pendingPromoCode || '';

    const inInp = document.getElementById('bookCheckIn');
    const outInp = document.getElementById('bookCheckOut');
    const rcInp = document.getElementById('bookRoomCount');
    if (inInp) { inInp.min = isoDaysFromToday(0); inInp.value = state.checkInDate; }
    if (outInp) { outInp.min = isoDaysFromToday(1); outInp.value = state.checkOutDate; }
    if (rcInp) rcInp.value = state.roomCount || 1;

    ['addonBuffet', 'addonPickup', 'addonSpa', 'addonLaundry'].forEach(id => {
      const el = document.getElementById(id);
      if (el) el.checked = false;
    });

    if (state.currentUser) {
      document.getElementById('bookGuestName').value = state.currentUser.name || '';
      document.getElementById('bookGuestEmail').value = state.currentUser.email || '';
      if (state.currentUser.phone) document.getElementById('bookGuestPhone').value = state.currentUser.phone;
    }

    setWizardStep(1);
    modal.classList.add('active');
    await loadWizardRoomsList(hotel.id, preselectedRoomId);
    calculateBookingSummary();
  }

  async function loadWizardRoomsList(hotelId, preselectedRoomId = null) {
    const container = document.getElementById('wizardRoomsList');
    if (!container) return;
    container.innerHTML = '<div style="padding:20px; text-align:center; color:var(--text-secondary);">Đang kiểm tra tình trạng phòng trống...</div>';

    const checkIn = document.getElementById('bookCheckIn')?.value || state.checkInDate;
    const checkOut = document.getElementById('bookCheckOut')?.value || state.checkOutDate;
    const neededRooms = Math.max(1, Number(document.getElementById('bookRoomCount')?.value || 1));
    const guests = state.adults + state.children;

    const rooms = await HotelAPI.getHotelRooms(hotelId, { checkIn, checkOut, guests });
    state.selectedHotelRooms = Array.isArray(rooms) ? rooms : [];

    if (!state.selectedHotelRooms.length) {
      state.selectedRoom = null;
      container.innerHTML = '<div style="padding:20px; text-align:center; color:#f87171;">Không có hạng phòng nào phù hợp với số khách và ngày đã chọn. Vui lòng thay đổi ngày hoặc số phòng.</div>';
      return;
    }

    let picked = state.selectedHotelRooms.find(r => r.id === preselectedRoomId && (r.availableRooms ?? 1) >= neededRooms)
      || state.selectedHotelRooms.find(r => (r.availableRooms ?? r.totalRooms ?? 1) >= neededRooms)
      || state.selectedHotelRooms[0];
    state.selectedRoom = picked;

    container.innerHTML = state.selectedHotelRooms.map(r => {
      const avail = r.availableRooms ?? r.totalRooms ?? 10;
      const enough = avail >= neededRooms && r.status !== 'MAINTENANCE' && r.isActive !== false;
      const isSelected = state.selectedRoom && state.selectedRoom.id === r.id;
      return `
        <div class="room-option-card ${isSelected ? 'selected' : ''}" data-room-id="${r.id}"
             style="border: 2px solid ${isSelected ? 'var(--accent-primary)' : 'var(--border-subtle)'}; border-radius: 10px; padding: 14px; margin-bottom: 10px; cursor: ${enough ? 'pointer' : 'not-allowed'}; opacity: ${enough ? '1' : '0.55'}; display:flex; justify-content:space-between; align-items:center; gap:12px;">
          <div>
            <div style="font-weight:700; font-size:0.98rem; color:var(--text-primary);">${escapeHtml(r.roomType)}</div>
            <div style="font-size:0.8rem; color:var(--text-secondary); margin-top:3px;">
              Sức chứa: ${r.capacity || 2} người/phòng · Giường: ${escapeHtml(r.bedType || 'Queen')} · Còn: <strong>${avail}</strong> phòng
            </div>
            <div style="font-size:0.78rem; color:var(--text-muted); margin-top:2px;">${escapeHtml(r.amenities || '')}</div>
          </div>
          <div style="text-align:right; white-space:nowrap;">
            <div style="font-weight:700; font-size:1.05rem; color:var(--accent-primary);">${formatVND(r.pricePerNight)}</div>
            <div style="font-size:0.75rem; color:var(--text-muted);">/ đêm / phòng</div>
          </div>
        </div>
      `;
    }).join('');

    container.querySelectorAll('.room-option-card').forEach(card => {
      card.addEventListener('click', () => {
        const id = Number(card.getAttribute('data-room-id'));
        const found = state.selectedHotelRooms.find(r => r.id === id);
        const avail = found ? (found.availableRooms ?? found.totalRooms ?? 10) : 0;
        if (!found || avail < neededRooms || found.status === 'MAINTENANCE') {
          showToast('Hạng phòng này không đủ số lượng trống trong ngày đã chọn.', 'error');
          return;
        }
        state.selectedRoom = found;
        container.querySelectorAll('.room-option-card').forEach(c => {
          c.style.borderColor = c === card ? 'var(--accent-primary)' : 'var(--border-subtle)';
        });
        calculateBookingSummary();
      });
    });
  }

  function computeWizardAmounts() {
    const inVal = document.getElementById('bookCheckIn')?.value || state.checkInDate;
    const outVal = document.getElementById('bookCheckOut')?.value || state.checkOutDate;
    const nights = calcNights(inVal, outVal);
    const roomCount = Math.max(1, Number(document.getElementById('bookRoomCount')?.value || 1));
    const guests = Math.max(1, state.adults + state.children);
    const roomPrice = state.selectedRoom?.pricePerNight ?? state.selectedHotel?.price ?? 0;

    let addonsFee = 0;
    const addonsKeys = [];
    const addonLabels = [];
    if (document.getElementById('addonBuffet')?.checked) { addonsFee += 350000 * guests; addonsKeys.push('BUFFET'); addonLabels.push('Buffet sáng'); }
    if (document.getElementById('addonPickup')?.checked) { addonsFee += 650000; addonsKeys.push('PICKUP'); addonLabels.push('Đưa đón sân bay'); }
    if (document.getElementById('addonSpa')?.checked) { addonsFee += 950000; addonsKeys.push('SPA'); addonLabels.push('Spa trị liệu'); }
    if (document.getElementById('addonLaundry')?.checked) { addonsFee += 120000; addonsKeys.push('LAUNDRY'); addonLabels.push('Giặt ủi nhanh'); }

    const baseAmount = (roomPrice * nights * roomCount) + addonsFee;
    return { nights, roomCount, guests, addonsFee, addonsKeys, addonLabels, baseAmount };
  }

  function calculateBookingSummary() {
    if (!state.selectedHotel) return;
    const { nights, roomCount, guests, addonLabels, baseAmount } = computeWizardAmounts();
    const stayEl = document.getElementById('wizardStayInfo');
    if (stayEl) stayEl.textContent = `${nights} đêm · ${roomCount} phòng · ${guests} khách`;

    const discount = state.appliedPromo?.discountAmount || 0;
    const rowDisc = document.getElementById('rowDiscount');
    const sumDisc = document.getElementById('summaryDiscount');
    if (rowDisc && sumDisc) {
      rowDisc.style.display = discount > 0 ? 'flex' : 'none';
      sumDisc.textContent = `-${formatVND(discount)}`;
    }

    const finalTotal = Math.max(0, baseAmount - discount);
    state.selectedHotelTotal = finalTotal;

    const elRoom = document.getElementById('summarySelectedRoom');
    const elNights = document.getElementById('summaryNights');
    const elSvc = document.getElementById('summaryServicesText');
    const elTotal = document.getElementById('summaryTotalPrice');
    if (elRoom) elRoom.textContent = state.selectedRoom ? `${state.selectedRoom.roomType} (x${roomCount} phòng)` : 'Chưa chọn';
    if (elNights) elNights.textContent = `${nights} đêm (${formatDateDisplay(document.getElementById('bookCheckIn')?.value)} - ${formatDateDisplay(document.getElementById('bookCheckOut')?.value)})`;
    if (elSvc) elSvc.textContent = addonLabels.length ? addonLabels.join(', ') : 'Không chọn';
    if (elTotal) elTotal.textContent = formatVND(finalTotal);
  }

  // =========================================================================
  // ONLINE PAYMENT GATEWAY MODAL [FR-38, FR-39, FR-41]
  // =========================================================================
  function initPaymentModal() {
    const modal = document.getElementById('paymentModal');
    const form = document.getElementById('onlinePaymentForm');
    document.getElementById('closePaymentModal')?.addEventListener('click', () => {
      modal?.classList.remove('active');
      if (state.pendingPaymentBooking) {
        openVoucherModal(state.pendingPaymentBooking.bookingId, state.pendingPaymentBooking.guestEmail);
      }
    });

    form?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const b = state.pendingPaymentBooking;
      if (!b) return;
      if (!state.currentUser?.token) {
        modal?.classList.remove('active');
        showToast('Vui lòng đăng nhập tài khoản để nhận mã OTP xác nhận thanh toán.', 'error');
        openAuthModal('login');
        return;
      }
      const btn = document.getElementById('btnConfirmOnlinePayment');
      if (btn) { btn.disabled = true; btn.textContent = 'Đang gửi mã OTP...'; }

      const cardInfo = document.getElementById('paymentCardOrAccount')?.value.trim();
      const idempotencyKey = newIdempotencyKey();
      const res = await HotelAPI.requestPaymentOtp({
        bookingId: b.bookingId,
        paymentMethod: b.paymentMethod,
        amount: b.totalPrice,
        cardOrBankInfo: cardInfo,
        idempotencyKey
      }, idempotencyKey);

      if (btn) { btn.disabled = false; btn.textContent = 'Gửi mã OTP & Tiếp tục thanh toán'; }
      if (res.success && res.verificationToken) {
        const pendingPayload = JSON.stringify({
          purpose: 'PAYMENT',
          verificationToken: res.verificationToken,
          maskedEmail: res.maskedEmail || state.currentUser.email,
          email: state.currentUser.email,
          bookingId: b.bookingId,
          paymentMethod: res.paymentMethod || b.paymentMethod,
          amount: res.amount ?? b.totalPrice,
          cardOrBankInfo: cardInfo,
          guestEmail: b.guestEmail || state.currentUser.email,
          idempotencyKey: res.idempotencyKey || idempotencyKey,
          expiresAt: Date.now() + (res.expiresInSeconds || 300) * 1000,
          resendAvailableAt: Date.now() + (res.resendCooldownSeconds ?? 60) * 1000,
          returnUrl: 'index.html'
        });
        try {
          sessionStorage.setItem('hestora_pending_otp', pendingPayload);
          localStorage.setItem('hestora_pending_otp_backup', pendingPayload);
        } catch (_) {}
        modal?.classList.remove('active');
        state.pendingPaymentBooking = null;
        showToast(`Đã gửi mã OTP xác nhận thanh toán tới ${res.maskedEmail || 'email của bạn'}.`, 'success');
        setTimeout(() => { window.location.href = 'verify-email-otp.html'; }, 350);
      } else {
        showToast(res.message || 'Không thể khởi tạo xác thực OTP thanh toán.', 'error');
      }
    });
  }

  function openPaymentModal(booking) {
    state.pendingPaymentBooking = booking;
    const modal = document.getElementById('paymentModal');
    const summary = document.getElementById('paymentGatewaySummary');
    if (summary) {
      summary.innerHTML = `
        <div><strong>Mã đơn đặt phòng:</strong> <code>${escapeHtml(booking.bookingId)}</code></div>
        <div><strong>Cổng thanh toán:</strong> ${escapeHtml(booking.paymentMethod)}</div>
        <div><strong>Số tiền cần thanh toán:</strong> <strong style="color:var(--accent-primary); font-size:1.15rem;">${formatVND(booking.totalPrice)}</strong></div>
      `;
    }
    document.getElementById('paymentHolderName').value = (booking.guestName || '').toUpperCase();
    modal?.classList.add('active');
  }

  // =========================================================================
  // PROMOTIONS, MY BOOKINGS, LOOKUP, MODIFY & VOUCHER [FR-29..37, FR-44]
  // =========================================================================
  function initPromotionsModal() {
    const modal = document.getElementById('promotionsModal');
    document.getElementById('closePromotionsModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });
  }

  function initMyBookingsModal() {
    const modal = document.getElementById('myBookingsModal');
    document.getElementById('closeMyBookingsModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    document.getElementById('lookupBookingForm')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const code = document.getElementById('lookupBookingCode')?.value.trim();
      const email = document.getElementById('lookupBookingEmail')?.value.trim();
      if (!code || !email) return;
      state.lastLookupGuest = email;
      const list = document.getElementById('myBookingsList');
      list.innerHTML = '<div style="text-align:center; padding:20px;">Đang tra cứu đơn...</div>';
      const found = await HotelAPI.lookupBooking(code, email);
      renderBookingCards(found ? [found] : [], email);
    });
  }

  async function openMyBookingsModal(focusLookup = false) {
    const modal = document.getElementById('myBookingsModal');
    if (!modal) return;
    modal.classList.add('active');
    if (focusLookup) {
      document.getElementById('lookupBookingCode')?.focus();
      if (!state.currentUser) {
        document.getElementById('myBookingsList').innerHTML = '<div style="text-align:center; padding:20px; color:var(--text-secondary);">Nhập mã đơn và email đặt phòng ở khung trên để tra cứu trạng thái đơn.</div>';
        return;
      }
    }
    await renderMyBookingsList();
  }

  async function renderMyBookingsList() {
    const list = document.getElementById('myBookingsList');
    if (!list) return;
    if (!state.currentUser) {
      list.innerHTML = '<div style="text-align:center; padding:24px; color:var(--text-secondary);">Đăng nhập để xem toàn bộ lịch sử đơn hoặc sử dụng khung Tra cứu phía trên bằng Mã đơn + Email.</div>';
      return;
    }
    list.innerHTML = '<div style="text-align:center; color:var(--text-secondary); padding:24px;">Đang tải danh sách đơn đặt phòng...</div>';
    const bookings = await HotelAPI.getMyBookings();
    renderBookingCards(bookings);
  }

  function renderBookingCards(bookings, guestLookupEmail = null) {
    const list = document.getElementById('myBookingsList');
    if (!list) return;

    if (!bookings || bookings.length === 0) {
      list.innerHTML = `
        <div style="text-align:center; padding:32px 0; color:var(--text-secondary);">
          <p style="font-size:1rem; margin-bottom:8px;">Không tìm thấy đơn đặt phòng nào.</p>
          <small>Vui lòng kiểm tra lại mã đơn hoặc email đặt phòng.</small>
        </div>
      `;
      return;
    }

    const statusBadge = (s) => {
      switch (s) {
        case 'CONFIRMED': return '<span style="background:rgba(34,197,94,0.18); color:#4ade80; padding:4px 10px; border-radius:12px; font-size:0.75rem; font-weight:600;">ĐÃ XÁC NHẬN</span>';
        case 'CHECKED_IN': return '<span style="background:rgba(168,85,247,0.18); color:#c084fc; padding:4px 10px; border-radius:12px; font-size:0.75rem; font-weight:600;">ĐANG LƯU TRÚ</span>';
        case 'COMPLETED': return '<span style="background:rgba(59,130,246,0.18); color:#60a5fa; padding:4px 10px; border-radius:12px; font-size:0.75rem; font-weight:600;">HOÀN TẤT</span>';
        case 'CANCELLED': return '<span style="background:rgba(239,68,68,0.18); color:#f87171; padding:4px 10px; border-radius:12px; font-size:0.75rem; font-weight:600;">ĐÃ HỦY</span>';
        default: return '<span style="background:rgba(234,179,8,0.18); color:#facc15; padding:4px 10px; border-radius:12px; font-size:0.75rem; font-weight:600;">CHỜ XỬ LÝ</span>';
      }
    };

    list.innerHTML = bookings.map(b => {
      const emailForAction = guestLookupEmail || b.guestEmail || '';
      const canModifyOrCancel = b.status === 'CONFIRMED' || b.status === 'PENDING';
      const canPayOnline = canModifyOrCancel && b.paymentStatus !== 'PAID';
      return `
      <div style="background:rgba(255,255,255,0.03); border:1px solid var(--border-light); border-radius:12px; padding:18px; margin-bottom:12px;">
        <div style="display:flex; justify-content:space-between; align-items:flex-start; margin-bottom:10px;">
          <div>
            <div style="font-size:0.78rem; color:var(--text-muted);">MÃ ĐẶT PHÒNG</div>
            <div style="font-size:1.1rem; font-weight:700; color:var(--accent-light); font-family:monospace;">${escapeHtml(b.bookingId)}</div>
          </div>
          <div style="display:flex; gap:6px; align-items:center;">
            <span style="font-size:0.75rem; color:${b.paymentStatus === 'PAID' ? '#4ade80' : '#facc15'}; font-weight:700;">${escapeHtml(b.paymentStatus || 'UNPAID')}</span>
            ${statusBadge(b.status)}
          </div>
        </div>

        <div style="display:grid; grid-template-columns:repeat(auto-fit, minmax(170px, 1fr)); gap:8px; font-size:0.85rem; margin-bottom:14px; color:var(--text-secondary);">
          <div><strong style="color:var(--text-primary);">${escapeHtml(b.hotelName)}</strong><br><small>${escapeHtml(b.roomType)} (${b.roomCount || 1} phòng)</small></div>
          <div>Nhận: <strong style="color:var(--text-primary);">${formatDateDisplay(b.checkIn)}</strong></div>
          <div>Trả: <strong style="color:var(--text-primary);">${formatDateDisplay(b.checkOut)}</strong></div>
          <div>Tổng tiền: <strong style="color:var(--accent-light); font-size:1rem;">${formatVND(b.totalPrice)}</strong></div>
        </div>

        <div style="display:flex; flex-wrap:wrap; gap:8px; justify-content:flex-end; border-top:1px solid var(--border-subtle); padding-top:12px;">
          <button class="btn-pill btn-ghost btn-view-voucher" data-id="${escapeHtml(b.bookingId)}" data-email="${escapeHtml(emailForAction)}" style="padding:6px 14px; font-size:0.8rem;">Voucher / Hóa đơn</button>
          ${canPayOnline ? `<button class="btn-pill btn-primary btn-pay-booking" data-id="${escapeHtml(b.bookingId)}" style="padding:6px 14px; font-size:0.8rem;">Thanh toán ngay</button>` : ''}
          ${canModifyOrCancel ? `<button class="btn-pill btn-ghost btn-modify-booking" data-id="${escapeHtml(b.bookingId)}" data-email="${escapeHtml(emailForAction)}" style="padding:6px 14px; font-size:0.8rem;">Đổi lịch / Phòng</button>` : ''}
          ${canModifyOrCancel ? `<button class="btn-pill btn-ghost btn-cancel-booking" data-id="${escapeHtml(b.bookingId)}" data-email="${escapeHtml(emailForAction)}" style="padding:6px 14px; font-size:0.8rem; color:#f87171; border-color:rgba(239,68,68,0.4);">Hủy phòng</button>` : ''}
          ${b.status === 'CANCELLED' && state.currentUser ? `<button class="btn-pill btn-ghost btn-delete-cancelled-booking" data-id="${escapeHtml(b.bookingId)}" style="padding:6px 14px; font-size:0.8rem; color:#f87171;">Xóa</button>` : ''}
          ${b.status === 'COMPLETED' ? `<a href="reviews.html?bookingId=${encodeURIComponent(b.bookingId)}" class="btn-pill btn-primary" style="padding:6px 14px; font-size:0.8rem; text-decoration:none;">Viết đánh giá</a>` : ''}
        </div>
      </div>`;
    }).join('');

    list.querySelectorAll('.btn-view-voucher').forEach(btn => {
      btn.addEventListener('click', () => openVoucherModal(btn.dataset.id, btn.dataset.email));
    });

    list.querySelectorAll('.btn-pay-booking').forEach(btn => {
      btn.addEventListener('click', () => {
        const b = bookings.find(x => x.bookingId === btn.dataset.id);
        if (b) {
          b.paymentMethod = b.paymentMethod === 'CASH_ON_ARRIVAL' ? 'VNPAY' : b.paymentMethod;
          openPaymentModal(b);
        }
      });
    });

    list.querySelectorAll('.btn-modify-booking').forEach(btn => {
      btn.addEventListener('click', () => {
        const b = bookings.find(x => x.bookingId === btn.dataset.id);
        if (b) openModifyBookingModal(b, btn.dataset.email);
      });
    });

      list.querySelectorAll('.btn-delete-cancelled-booking').forEach(btn => {
          btn.addEventListener('click', async () => {
              if (btn.disabled) return;
              btn.disabled = true;

              const id = btn.dataset.id;
              const dialog = document.createElement('dialog');

              dialog.className = 'modal-card';
              dialog.setAttribute('aria-labelledby', 'deleteBookingTitle');

              dialog.style.cssText = `
      width: min(460px, 92vw);
      margin: auto;
      padding: 0;
      background: #ffffff;
      color: #292d29;
      border: 1px solid #e2e8e0;
      border-radius: 18px;
      box-shadow: 0 20px 60px rgba(0,0,0,0.25);
    `;

              dialog.innerHTML = `
      <div class="modal-head">
        <h3 class="modal-title" id="deleteBookingTitle">
          Xóa đơn khỏi lịch sử
        </h3>
      </div>

      <div class="modal-body">
        <p style="color:#475569; line-height:1.6;">
          Bạn có chắc chắn muốn xóa đơn đặt phòng
          đã hủy khỏi lịch sử tài khoản?
        </p>

        <div style="background:#f4f7f2;
                    padding:14px;
                    border-radius:10px;
                    margin:16px 0;">
          Mã đặt phòng:
          <strong id="deleteBookingCode"></strong>
        </div>

        <div style="background:#fff7ed;
                    border:1px solid #fed7aa;
                    color:#9a3412;
                    padding:12px;
                    border-radius:10px;
                    font-size:0.85rem;
                    line-height:1.6;">
          Thao tác này chỉ ẩn đơn khỏi lịch sử
          tài khoản của bạn, không xóa dữ liệu
          đặt phòng trong hệ thống.
        </div>

        <form method="dialog"
              style="display:flex;
                     justify-content:flex-end;
                     gap:10px;
                     margin-top:24px;
                     flex-wrap:wrap;">

          <button type="submit"
                  value="back"
                  class="btn-pill btn-ghost">
            Quay lại
          </button>

          <button type="submit"
                  value="confirm"
                  class="btn-pill btn-primary"
                  style="background:#b91c1c;color:#ffffff;">
            Xác nhận xóa
          </button>

        </form>
      </div>
    `;

              document.body.appendChild(dialog);
              dialog.querySelector('#deleteBookingCode').textContent = id;

              try {
                  await new Promise(resolve => {
                      dialog.addEventListener('close', resolve, { once: true });
                      dialog.showModal();
                  });

                  if (dialog.returnValue !== 'confirm') return;

                  dialog.remove();

                  const res = await HotelAPI.hideCancelledBooking(id);

                  if (res.success) {
                      showToast(
                          `Đã xóa đơn ${id} khỏi lịch sử đặt phòng.`,
                          'success'
                      );

                      await renderMyBookingsList();
                  } else {
                      showToast(
                          `Không thể xóa đơn ${id}: ${res.message || 'Vui lòng thử lại.'}`,
                          'error'
                      );
                  }
              } catch {
                  showToast(
                      `Không thể xử lý yêu cầu xóa đơn ${id}.`,
                      'error'
                  );
              } finally {
                  dialog.remove();
                  btn.disabled = false;
              }
          });
      });

      list.querySelectorAll('.btn-cancel-booking').forEach(btn => {
          btn.addEventListener('click', async () => {
              const id = btn.dataset.id;
              const email = btn.dataset.email;

              const dialog = document.createElement('dialog');

              dialog.className = 'modal-card';
              dialog.setAttribute('aria-labelledby', 'cancelDialogTitle');
              dialog.style.cssText = `
          width: min(480px, 92vw);
          margin: auto;
          padding: 0;
          background: #ffffff;
          color: #292d29;
          border: 1px solid #e2e8e0;
          border-radius: 18px;
          box-shadow: 0 20px 60px rgba(0,0,0,0.25);
        `;

              dialog.innerHTML = `
          <div class="modal-head">
            <h3 class="modal-title" id="cancelDialogTitle">
              Xác nhận hủy đặt phòng
            </h3>
          </div>

          <div class="modal-body">
            <p style="color:#647067; margin-bottom:12px;">
              Bạn có chắc chắn muốn hủy đơn đặt phòng này?
            </p>

            <div style="background:#f4f7f2; padding:14px;
                        border-radius:10px; margin-bottom:18px;">
              Mã đặt phòng:
              <strong id="cancelBookingCode"></strong>
            </div>

            <form method="dialog">
              <div class="form-group">
                <label class="form-label" for="cancelReason">
                  Lý do hủy phòng *
                </label>

                <textarea id="cancelReason"
                  class="form-control"
                  rows="3"
                  required
                  style="resize:vertical;"
                  placeholder="Nhập lý do hủy phòng..."></textarea>
              </div>

              <p style="font-size:0.82rem; color:#647067;
                        margin:12px 0 20px;">
                Chính sách hủy phòng và hoàn tiền sẽ được
                áp dụng theo điều kiện của đơn đặt phòng.
              </p>

              <div style="display:flex; gap:10px;
                          justify-content:flex-end;">
                <button type="submit"
                  value="back"
                  formnovalidate
                  class="btn-pill btn-ghost">
                  Quay lại
                </button>

                <button type="submit"
                  value="confirm"
                  class="btn-pill btn-primary"
                  style="background:#b91c1c; color:#fff;">
                  Xác nhận hủy phòng
                </button>
              </div>
            </form>
          </div>
        `;

              document.body.appendChild(dialog);

              dialog.querySelector('#cancelBookingCode').textContent = id;

              const reasonInput = dialog.querySelector('#cancelReason');

              reasonInput.addEventListener('input', () => {
                  reasonInput.setCustomValidity(
                      reasonInput.value.trim() ? '' : 'Vui lòng nhập lý do hủy phòng.'
                  );
              });

              await new Promise(resolve => {
                  dialog.addEventListener('close', resolve, { once: true });
                  dialog.showModal();
              });

              const confirmed = dialog.returnValue === 'confirm';
              const reason = reasonInput.value.trim();

              dialog.remove();

              if (!confirmed || !reason) return;

              btn.disabled = true;

              try {
                  const res = await HotelAPI.cancelBooking(id, reason, email);

                  if (res.success) {
                      showToast(
                          `Đơn đặt phòng ${id} đã được hủy thành công.`,
                          'success'
                      );

                      refreshNotificationBadge();
                      await renderMyBookingsList();
                  } else {
                      showToast(
                          `Hủy phòng ${id} thất bại: ${res.message || 'Vui lòng thử lại.'}`,
                          'error'
                      );
                  }
              } catch {
                  showToast('Không thể kết nối máy chủ khi hủy phòng.', 'error');
              } finally {
                  btn.disabled = false;
              }
          });
      });
  }

  function initModifyBookingModal() {
    const modal = document.getElementById('modifyBookingModal');
    document.getElementById('closeModifyBookingModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    document.getElementById('modifyBookingForm')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const id = document.getElementById('modBookingId').value;
      const email = document.getElementById('modGuestEmail').value;
      const payload = {
        checkIn: document.getElementById('modCheckIn').value,
        checkOut: document.getElementById('modCheckOut').value,
        roomType: document.getElementById('modRoomType').value.trim(),
        roomCount: Number(document.getElementById('modRoomCount').value) || 1,
        specialRequests: document.getElementById('modSpecialRequests').value.trim(),
        email: email || undefined
      };
      const res = await HotelAPI.modifyBooking(id, payload);
      if (res.success) {
        modal?.classList.remove('active');
        showToast(res.message || 'Đã cập nhật đơn đặt phòng.');
        refreshNotificationBadge();
        renderMyBookingsList();
      } else {
        showToast(res.message || 'Không thể cập nhật đơn.', 'error');
      }
    });
  }

  function openModifyBookingModal(b, guestEmail) {
    document.getElementById('modBookingId').value = b.bookingId;
    document.getElementById('modGuestEmail').value = guestEmail || b.guestEmail || '';
    document.getElementById('modCheckIn').value = b.checkIn;
    document.getElementById('modCheckOut').value = b.checkOut;
    document.getElementById('modRoomType').value = b.roomType || '';
    document.getElementById('modRoomCount').value = b.roomCount || 1;
    document.getElementById('modSpecialRequests').value = b.specialRequests || '';
    document.getElementById('modifyBookingModal')?.classList.add('active');
  }

  function initVoucherModal() {
    const modal = document.getElementById('voucherModal');
    document.getElementById('closeVoucherModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });
    document.getElementById('btnPrintVoucher')?.addEventListener('click', () => window.print());
  }

  async function openVoucherModal(identifier, email = null) {
    const modal = document.getElementById('voucherModal');
    const content = document.getElementById('voucherContent');
    if (!modal || !content) return;
    modal.classList.add('active');
    content.innerHTML = '<div style="text-align:center; padding:30px; color:var(--text-secondary);">Đang tải phiếu xác nhận...</div>';

    const v = await HotelAPI.getVoucher(identifier, email || state.lastLookupGuest);
    if (!v) {
      content.innerHTML = '<div style="text-align:center; padding:30px; color:#f87171;">Không tìm thấy hoặc bạn không có quyền xem phiếu xác nhận này.</div>';
      return;
    }

    content.innerHTML = `
      <div style="background:linear-gradient(135deg,#fffdf8,#f7f2e8); border:1px solid #dccfb8; border-radius:12px; padding:22px; color:#292d29;">
        <div style="display:flex; justify-content:space-between; align-items:center; border-bottom:1px solid rgba(212,163,115,0.3); padding-bottom:14px; margin-bottom:16px;">
          <div>
            <div style="font-family:var(--font-serif); font-size:1.4rem; font-weight:700; color:var(--accent-light);">HESTORA</div>
            <div style="font-size:0.75rem; letter-spacing:2px; color:var(--text-muted);">LUXURY HOTELS &amp; RESORTS</div>
          </div>
          <div style="text-align:right;">
            <div style="font-size:0.72rem; color:var(--text-muted);">MÃ VOUCHER</div>
            <div style="font-family:monospace; font-size:1.05rem; font-weight:700; color:var(--accent-gold);">${escapeHtml(v.voucherCode || ('VCH-' + v.bookingId))}</div>
          </div>
        </div>
        <div style="display:grid; grid-template-columns:1fr 1fr; gap:14px; font-size:0.85rem; margin-bottom:16px;">
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">KHÁCH HÀNG</span><strong>${escapeHtml(v.guestName)}</strong><div>${escapeHtml(v.guestEmail)} · ${escapeHtml(v.guestPhone)}</div></div>
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">KHÁCH SẠN &amp; PHÒNG</span><strong>${escapeHtml(v.hotelName)}</strong><div>${escapeHtml(v.roomType)} (${v.roomCount || 1} phòng)</div></div>
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">NHẬN PHÒNG</span><strong>${formatDateDisplay(v.checkIn)} (14:00)</strong></div>
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">TRẢ PHÒNG</span><strong>${formatDateDisplay(v.checkOut)} (12:00)</strong></div>
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">THANH TOÁN</span><div>${escapeHtml(v.paymentMethod)} · <strong>${escapeHtml(v.paymentStatus || 'UNPAID')}</strong></div></div>
          <div><span style="color:var(--text-muted); font-size:0.72rem; display:block;">CHI TIẾT CHI PHÍ</span><div>Dịch vụ: ${formatVND(v.addonsFee || 0)} · Giảm: -${formatVND(v.discountAmount || 0)}</div><div style="font-size:1.2rem; font-weight:700; color:var(--accent-light);">${formatVND(v.totalPrice)}</div></div>
        </div>
        <div style="background:#eee8da; border-radius:8px; padding:12px; font-size:0.78rem; color:#57534e;">${escapeHtml(v.terms || '')}</div>
      </div>
    `;
  }

  // =========================================================================
  // CUSTOMER PROFILE & NOTIFICATIONS [FR-6, FR-8, FR-91..93]
  // =========================================================================
  function initProfileModal() {
    const modal = document.getElementById('profileModal');
    document.getElementById('closeProfileModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    document.getElementById('profileForm')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const name = document.getElementById('profFullName').value.trim();
      const phone = document.getElementById('profPhone').value.trim();
      const res = await HotelAPI.updateProfile({ name, phone });
      if (res.success || res.id) {
        const updatedUser = res.user || { ...state.currentUser, name, phone };
        updatedUser.token = state.currentUser?.token || localStorage.getItem('token');
        state.currentUser = updatedUser;
        localStorage.setItem('hotel_user', JSON.stringify(updatedUser));
        localStorage.setItem('user', JSON.stringify(updatedUser));
        updateUserUI();
        modal?.classList.remove('active');
        showToast('Cập nhật thông tin tài khoản thành công!');
      } else {
        showToast(res.message || 'Không thể cập nhật hồ sơ.', 'error');
      }
    });
  }

  async function openProfileModal() {
    if (!state.currentUser) { openAuthModal('login'); return; }
    const user = await HotelAPI.getProfile() || state.currentUser;
    document.getElementById('profFullName').value = user.name || '';
    document.getElementById('profEmail').value = user.email || '';
    document.getElementById('profPhone').value = user.phone || '';
    document.getElementById('profileModal')?.classList.add('active');
  }

  function initNotificationsModal() {
    const modal = document.getElementById('notificationsModal');
    document.getElementById('closeNotificationsModal')?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });
  }

  async function refreshNotificationBadge() {
    const badge = document.getElementById('notifUnreadBadge');
    if (!badge || !state.currentUser) {
      if (badge) badge.style.display = 'none';
      return;
    }
    const items = await HotelAPI.getMyNotifications();
    const unread = items.filter(n => !n.read && !n.isRead).length;
    badge.textContent = unread;
    badge.style.display = unread > 0 ? 'inline-block' : 'none';
  }

  let customerNotifSource = null;

  function subscribeCustomerNotificationStream() {
    if (customerNotifSource) {
      try { customerNotifSource.close(); } catch {}
      customerNotifSource = null;
    }
    const token = state.currentUser?.token;
    if (!token || typeof EventSource === 'undefined') return;
    try {
      customerNotifSource = new EventSource(`${API_BASE_URL}/notifications/stream?token=${encodeURIComponent(token)}`);
      customerNotifSource.addEventListener('notification-created', async (event) => {
        let payload = {};
        try { payload = JSON.parse(event.data || '{}'); } catch {}
        await refreshNotificationBadge();
        const modal = document.getElementById('notificationsModal');
        if (modal && modal.classList.contains('active')) {
          await openNotificationsModal();
        }
        if (payload.title) {
          showToast(payload.title, 'info');
        }
      });
    } catch {}
  }

  async function openNotificationsModal() {
    const modal = document.getElementById('notificationsModal');
    const list = document.getElementById('notificationsList');
    if (!modal || !list) return;
    modal.classList.add('active');
    list.innerHTML = '<div style="text-align:center; padding:24px;">Đang tải thông báo...</div>';
    const items = await HotelAPI.getMyNotifications();
    if (!items.length) {
      list.innerHTML = '<div style="text-align:center; padding:24px; color:var(--text-secondary);">Bạn chưa có thông báo nào.</div>';
      return;
    }
    const hasUnread = items.some(n => !n.read && !n.isRead);
    const headerBar = hasUnread
      ? '<div style="display:flex; justify-content:flex-end; margin-bottom:10px;"><button type="button" id="btnMarkAllNotifRead" class="btn-pill btn-ghost" style="padding:5px 12px; font-size:0.75rem;">Đánh dấu tất cả đã đọc</button></div>'
      : '';
    list.innerHTML = headerBar + items.map(n => {
      const isRead = Boolean(n.read || n.isRead);
      const targetUrl = n.targetUrl || (n.reviewId ? `reviews.html?reviewId=${n.reviewId}#review-${n.reviewId}` : '');
      return `
      <div style="border:1px solid ${isRead ? 'var(--border-subtle)' : 'var(--accent-primary)'}; border-radius:10px; padding:12px 14px; margin-bottom:10px; background:${isRead ? 'transparent' : 'rgba(162,123,92,0.08)'};">
        <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; flex-wrap:wrap;">
          <div style="display:flex; align-items:center; gap:8px; flex-wrap:wrap;">
            <strong style="font-size:0.9rem;">${escapeHtml(n.title || 'Thông báo Hestora')}</strong>
            ${n.hotelName ? `<span style="font-size:0.72rem; padding:2px 8px; border-radius:999px; background:rgba(197,164,109,0.18); color:#8b6914; font-weight:600;">${escapeHtml(n.hotelName)}</span>` : ''}
          </div>
          <small style="color:var(--text-muted);">${escapeHtml(String(n.createdAt || '').replace('T', ' ').slice(0, 16))}</small>
        </div>
        <p style="margin:6px 0 8px; font-size:0.85rem; color:var(--text-secondary);">${escapeHtml(n.message || '')}</p>
        <div style="display:flex; align-items:center; gap:8px; flex-wrap:wrap;">
          ${targetUrl ? `<button type="button" class="btn-pill btn-primary btn-open-notif-target" data-id="${n.id}" data-url="${escapeHtml(targetUrl)}" style="padding:4px 12px; font-size:0.75rem;">Xem đánh giá &amp; phản hồi</button>` : ''}
          ${!isRead ? `<button type="button" class="btn-pill btn-ghost btn-mark-read" data-id="${n.id}" style="padding:4px 10px; font-size:0.75rem;">Đánh dấu đã đọc</button>` : '<span style="font-size:0.75rem; color:var(--text-muted);">Đã đọc</span>'}
        </div>
      </div>`;
    }).join('');

    document.getElementById('btnMarkAllNotifRead')?.addEventListener('click', async () => {
      await HotelAPI.markAllNotificationsRead();
      await openNotificationsModal();
      refreshNotificationBadge();
    });

    list.querySelectorAll('.btn-open-notif-target').forEach(btn => {
      btn.addEventListener('click', async () => {
        await HotelAPI.markNotificationRead(btn.dataset.id);
        refreshNotificationBadge();
        window.location.href = btn.dataset.url;
      });
    });

    list.querySelectorAll('.btn-mark-read').forEach(btn => {
      btn.addEventListener('click', async () => {
        await HotelAPI.markNotificationRead(btn.dataset.id);
        await openNotificationsModal();
        refreshNotificationBadge();
      });
    });
  }

  // =========================================================================
  // SUPPORT MODAL, DYNAMIC FAQS & TICKET FORM [FR-94, FR-96]
  // =========================================================================
  function initSupportModal() {
    const modal = document.getElementById('supportModal');
    const closeBtn = document.getElementById('closeSupportModal');
    const form = document.getElementById('supportTicketForm');

    closeBtn?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    const tabs = [
      { btn: 'tabSupportAI', pane: 'paneSupportAI' },
      { btn: 'tabSupportFAQ', pane: 'paneSupportFAQ' },
      { btn: 'tabSupportContact', pane: 'paneSupportContact' }
    ];
    tabs.forEach(t => {
      document.getElementById(t.btn)?.addEventListener('click', () => {
        tabs.forEach(x => {
          document.getElementById(x.btn)?.classList.toggle('active', x.btn === t.btn);
          document.getElementById(x.pane)?.classList.toggle('active', x.pane === t.pane);
        });
        if (t.pane === 'paneSupportFAQ') loadDynamicFaqs();
      });
    });

    document.getElementById('btnOpenEmbeddedChat')?.addEventListener('click', () => {
      modal?.classList.remove('active');
      if (typeof window.openHestoraAIChatbot === 'function') window.openHestoraAIChatbot();
      else window.dispatchEvent(new CustomEvent('open-hestora-ai'));
    });

    document.querySelectorAll('.quick-ai-ask').forEach(btn => {
      btn.addEventListener('click', () => {
        modal?.classList.remove('active');
        if (typeof window.openHestoraAIChatbot === 'function') window.openHestoraAIChatbot(btn.dataset.query);
        else window.dispatchEvent(new CustomEvent('open-hestora-ai', { detail: { query: btn.dataset.query } }));
      });
    });

    form?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitBtn = form.querySelector('button[type="submit"]');
      if (submitBtn) { submitBtn.disabled = true; submitBtn.textContent = 'Đang gửi yêu cầu...'; }

      const supPhone = document.getElementById('supPhone')?.value.trim();
      const supMsg = document.getElementById('supMessage')?.value.trim() || '';
      const payload = {
        customerName: document.getElementById('supName')?.value.trim(),
        customerEmail: document.getElementById('supEmail')?.value.trim(),
        subject: document.getElementById('supSubject')?.value.trim() || 'Yêu cầu hỗ trợ khách hàng',
        message: supPhone ? `${supMsg}\n(SĐT liên hệ: ${supPhone})` : supMsg
      };

      const res = await HotelAPI.submitSupport(payload);
      if (submitBtn) { submitBtn.disabled = false; submitBtn.textContent = 'Gửi yêu cầu ngay'; }

        if(res.success || res.id || res.requestId) {
            modal?.classList.remove('active');
            form.reset();

            showToast(
                'Gửi yêu cầu hỗ trợ thành công! Nhân viên lễ tân sẽ tiếp nhận và phản hồi yêu cầu của bạn.',
                'success'
            );
        } else {
            showToast(
                'Không thể gửi yêu cầu hỗ trợ. Vui lòng thử lại.',
                'error'
            );
        }
    });
  }

    async function loadDynamicFaqs() {
        const pane = document.getElementById('paneSupportFAQ');
        if (!pane) return;

        const faqs = await HotelAPI.getFaqs();

        if (Array.isArray(faqs) && faqs.length > 0) {
            pane.innerHTML = faqs.map((f, idx) => `
            <div class="faq-accordion-item ${idx === 0 ? 'open' : ''}">
                <button type="button" class="faq-question-btn">
                    <span>${idx + 1}. ${escapeHtml(f.question)}</span>
                    <span style="font-size:16px;">&#9662;</span>
                </button>

                <div class="faq-answer-panel"
                     style="display:${idx === 0 ? 'block' : 'none'};">
                    ${escapeHtml(f.answer)}
                </div>
            </div>
        `).join('');
        }

        pane.onclick = function (event) {
            const btn = event.target.closest('.faq-question-btn');
            if (!btn) return;

            const item = btn.closest('.faq-accordion-item');
            if (!item) return;

            const panel = item.querySelector('.faq-answer-panel');
            const isOpen = item.classList.toggle('open');

            if (panel) {
                panel.style.display = isOpen ? 'block' : 'none';
            }

            btn.setAttribute('aria-expanded', String(isOpen));

            const arrow = btn.lastElementChild;
            if (arrow) {
                arrow.textContent = isOpen ? '\u25B4' : '\u25BE';
            }
        };
    }

  function openSupportModal() {
    const modal = document.getElementById('supportModal');
    if (modal) {
      if (state.currentUser) {
        if (document.getElementById('supName')) document.getElementById('supName').value = state.currentUser.name || '';
        if (document.getElementById('supEmail')) document.getElementById('supEmail').value = state.currentUser.email || '';
        if (document.getElementById('supPhone') && state.currentUser.phone) document.getElementById('supPhone').value = state.currentUser.phone;
      }
      modal.classList.add('active');
      loadDynamicFaqs();
    } else if (typeof window.openHestoraAIChatbot === 'function') {
      window.openHestoraAIChatbot();
    }
  }

  // =========================================================================
  // AUTH MODAL [FR-1, FR-2]
  // =========================================================================
  function initAuthModal() {
    const modal = document.getElementById('authModal');
    const closeBtn = document.getElementById('closeAuthModal');
    const formLogin = document.getElementById('formLogin');
    const formRegister = document.getElementById('formRegister');

    closeBtn?.addEventListener('click', () => modal?.classList.remove('active'));
    modal?.addEventListener('click', (e) => { if (e.target === modal) modal.classList.remove('active'); });

    document.getElementById('toggleLoginPassword')?.addEventListener('click', (e) => {
      const button = e.currentTarget;
      const password = document.getElementById('loginPassword');
      const show = password.type === 'password';
      password.type = show ? 'text' : 'password';
      button.setAttribute('aria-pressed', String(show));
      button.classList.toggle('is-revealing', show);
    });

    document.querySelector('.login-forgot-link')?.addEventListener('click', (event) => {
      const email = document.getElementById('loginEmail')?.value.trim();
      if (!email) return;
      event.preventDefault();
      window.location.href = `forgot-password.html?email=${encodeURIComponent(email)}`;
    });

    formLogin?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitButton = formLogin.querySelector('button[type="submit"]');
      if (submitButton?.disabled) return;
      const email = document.getElementById('loginEmail')?.value.trim();
      const password = document.getElementById('loginPassword')?.value;
      if (submitButton) { submitButton.disabled = true; submitButton.textContent = 'Đang đăng nhập...'; }

      try {
        const res = await HotelAPI.authUser('login', { email, password });
        if (res.success) {
          state.currentUser = res.user;
          updateUserUI();
          refreshNotificationBadge();
          modal?.classList.remove('active');
          showToast(`Đăng nhập thành công! Chào mừng ${res.user.name}`);

          const role = String(res.user.role || '').toUpperCase();
          if (role === 'ADMIN') { setTimeout(() => { window.location.href = '/admin/dashboard'; }, 350); return; }
          if (role === 'STAFF') { setTimeout(() => { window.location.href = '/staff/dashboard'; }, 350); return; }
          const next = new URLSearchParams(window.location.search).get('next');
          if (next === 'change-password.html') window.location.href = next;
          if (document.getElementById('myBookingsModal')?.classList.contains('active')) renderMyBookingsList();
        } else if (res.verificationRequired && res.verificationToken) {
          try {
            sessionStorage.setItem('hestora_pending_otp', JSON.stringify({
              verificationToken: res.verificationToken,
              maskedEmail: res.maskedEmail || email,
              email,
              expiresAt: Date.now() + (res.expiresInSeconds || 300) * 1000,
              resendAvailableAt: Date.now() + (res.resendCooldownSeconds ?? 0) * 1000
            }));
          } catch (_) { }
          showToast(res.message || 'Tài khoản chưa xác thực email. Đang chuyển tới trang nhập OTP...', 'error');
          setTimeout(() => { window.location.href = 'verify-email-otp.html'; }, 700);
        } else {
          showToast(res.message || 'Email hoặc mật khẩu không đúng.', 'error');
        }
      } finally {
        if (submitButton) { submitButton.disabled = false; submitButton.textContent = 'Đăng nhập ngay'; }
      }
    });

    formRegister?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitButton = formRegister.querySelector('button[type="submit"]');
      if (submitButton?.disabled) return;
      const name = document.getElementById('regName')?.value.trim();
      const email = document.getElementById('regEmail')?.value.trim();
      const phone = document.getElementById('regPhone')?.value.trim();
      const password = document.getElementById('regPassword')?.value;
      if (submitButton) { submitButton.disabled = true; submitButton.textContent = 'Đang tạo tài khoản...'; }

      try {
        const res = await HotelAPI.authUser('register', { name, email, phone, password });
        if (res.success && res.verificationRequired && res.verificationToken) {
          try {
            sessionStorage.setItem('hestora_pending_otp', JSON.stringify({
              verificationToken: res.verificationToken,
              maskedEmail: res.maskedEmail || email,
              email,
              expiresAt: Date.now() + (res.expiresInSeconds || 300) * 1000,
              resendAvailableAt: Date.now() + (res.resendCooldownSeconds || 60) * 1000
            }));
          } catch (_) { }
          modal?.classList.remove('active');
          showToast(res.message || 'Đã gửi mã OTP 6 chữ số tới email của bạn!', 'success');
          setTimeout(() => { window.location.href = 'verify-email-otp.html'; }, 400);
        } else if (res.success) {
          const loginEmail = document.getElementById('loginEmail');
          const loginPassword = document.getElementById('loginPassword');
          if (loginEmail) loginEmail.value = res.user?.email || email;
          if (loginPassword) loginPassword.value = '';
          openAuthModal('login');
          showToast('Đăng ký thành công! Vui lòng đăng nhập.', 'success');
        } else {
          showToast(res.message || 'Chưa thể tạo tài khoản.', 'error');
        }
      } finally {
        if (submitButton) { submitButton.disabled = false; submitButton.textContent = 'Tạo tài khoản'; }
      }
    });
  }

  function openAuthModal(mode = 'login') {
    const modal = document.getElementById('authModal');
    if (!modal) return;
    modal.classList.add('active');
    const isRegister = mode === 'register';
    const loginForm = document.getElementById('formLogin');
    const registerForm = document.getElementById('formRegister');
    const title = modal.querySelector('.modal-title');
    if (loginForm) loginForm.style.display = isRegister ? 'none' : 'block';
    if (registerForm) registerForm.style.display = isRegister ? 'block' : 'none';
    if (title) title.textContent = isRegister ? 'Tạo tài khoản Hestora' : 'Đăng nhập Hestora';
  }

  function initQuickSearch() {
    document.getElementById('btnNavSearch')?.addEventListener('click', () => {
      const locationInput = document.getElementById('locationInput');
      locationInput?.focus();
      locationInput?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    });
    document.getElementById('btnCtaExplore')?.addEventListener('click', () => {
      document.getElementById('hotelsSection')?.scrollIntoView({ behavior: 'smooth' });
    });
  }

})();
