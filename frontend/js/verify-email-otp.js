(() => {
  'use strict';

  const API_AUTH_BASE = ((window.location.protocol.startsWith('http')
    && window.location.port !== '8080'
    && window.location.port !== '5500'
    && window.location.port !== '5173')
    ? '/api'
    : 'http://localhost:8080/api') + '/auth';

  const STORAGE_KEY = 'hestora_pending_otp';

  const card = document.getElementById('liquidOtpCard');
  const stage = document.getElementById('otpStage');
  const form = document.getElementById('otpVerifyForm');
  const cells = Array.from(document.querySelectorAll('.otp-cell'));
  const drops = Array.from(document.querySelectorAll('.liquid-drop'));
  const bridges = Array.from(document.querySelectorAll('.liquid-bridge'));
  const beamFill = document.getElementById('liquidBeamFill');
  const maskedEmailEl = document.getElementById('maskedEmailText');
  const countdownPill = document.getElementById('otpCountdownPill');
  const countdownText = document.getElementById('otpCountdownText');
  const attemptsHint = document.getElementById('otpAttemptsHint');
  const feedbackEl = document.getElementById('otpFeedback');
  const btnVerify = document.getElementById('btnVerifyOtp');
  const btnVerifyLabel = document.getElementById('btnVerifyLabel');
  const btnResend = document.getElementById('btnResendOtp');
  const btnGoToLogin = document.getElementById('btnGoToLogin');

  let pendingSession = loadPendingSession();
  let isVerifying = false;
  let isResending = false;
  let isExpired = false;
  let isVerified = false;
  let timerHandle = null;

  function loadPendingSession() {
    try {
      const raw = sessionStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (!parsed || !parsed.verificationToken) return null;
      return parsed;
    } catch {
      return null;
    }
  }

  function savePendingSession(next) {
    pendingSession = next;
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } catch { /* ignore storage quota errors */ }
  }

  function clearPendingSession() {
    try {
      sessionStorage.removeItem(STORAGE_KEY);
    } catch { /* ignore */ }
  }

  function setFeedback(message, type = '') {
    if (!feedbackEl) return;
    feedbackEl.textContent = message || '';
    feedbackEl.className = 'otp-feedback' + (type ? ` ${type}` : '');
  }

  function formatMmSs(totalSeconds) {
    const clamped = Math.max(0, Math.floor(totalSeconds));
    const mins = String(Math.floor(clamped / 60)).padStart(2, '0');
    const secs = String(clamped % 60).padStart(2, '0');
    return `${mins}:${secs}`;
  }

  function getOtpValue() {
    return cells.map(c => c.value).join('');
  }

  function updateLiquidVisuals(activeIndex = -1) {
    let filledCount = 0;
    cells.forEach((cell, idx) => {
      const hasDigit = /^\d$/.test(cell.value);
      if (hasDigit) filledCount += 1;
      cell.classList.toggle('filled', hasDigit);

      const drop = drops[idx];
      if (drop) {
        drop.classList.toggle('filled', hasDigit);
        drop.classList.toggle('active', idx === activeIndex);
      }
    });

    bridges.forEach((bridge, idx) => {
      const leftFilled = /^\d$/.test(cells[idx]?.value || '');
      const rightFilled = /^\d$/.test(cells[idx + 1]?.value || '');
      bridge.classList.toggle('connected', leftFilled && rightFilled);
    });

    if (beamFill) {
      const pct = Math.round((filledCount / 6) * 100);
      beamFill.style.width = `${pct}%`;
    }

    if (btnVerify) {
      btnVerify.disabled = isVerifying || isExpired || isVerified || !pendingSession || filledCount < 6;
    }
  }

  function setCellsDisabled(disabled) {
    cells.forEach(c => { c.disabled = disabled; });
  }

  function triggerShake() {
    if (!stage) return;
    stage.classList.remove('shake', 'is-error');
    void stage.offsetWidth;
    stage.classList.add('shake', 'is-error');
  }

  function clearOtpInputs(focusFirst = true) {
    cells.forEach(c => {
      c.value = '';
      c.classList.remove('filled', 'just-filled');
    });
    updateLiquidVisuals(focusFirst ? 0 : -1);
    if (focusFirst && cells[0] && !cells[0].disabled) {
      cells[0].focus();
    }
  }

  function updateTimers() {
    if (!pendingSession || isVerified) return;
    const now = Date.now();

    // 5-minute expiration countdown
    const expSec = Math.ceil((Number(pendingSession.expiresAt || 0) - now) / 1000);
    if (expSec <= 0) {
      isExpired = true;
      if (countdownText) countdownText.textContent = '00:00';
      countdownPill?.classList.add('expired');
      if (btnVerify) btnVerify.disabled = true;
      setFeedback('Mã OTP đã hết hạn (5 phút). Vui lòng nhấn "Gửi lại mã OTP".', 'error');
    } else {
      isExpired = false;
      if (countdownText) countdownText.textContent = formatMmSs(expSec);
      countdownPill?.classList.remove('expired');
    }

    // 60-second resend cooldown
    const resendSec = Math.ceil((Number(pendingSession.resendAvailableAt || 0) - now) / 1000);
    if (btnResend) {
      if (isResending) {
        btnResend.disabled = true;
        btnResend.textContent = 'Đang gửi lại mã...';
      } else if (resendSec > 0) {
        btnResend.disabled = true;
        btnResend.textContent = `Gửi lại mã OTP (${resendSec}s)`;
      } else {
        btnResend.disabled = false;
        btnResend.textContent = 'Gửi lại mã OTP';
      }
    }
  }

  function showVerifiedState() {
    isVerified = true;
    if (timerHandle) clearInterval(timerHandle);
    const emailParam = pendingSession?.email ? `&email=${encodeURIComponent(pendingSession.email)}` : '';
    clearPendingSession();
    card?.classList.add('is-verified');

    const redirectUrl = `index.html?auth=login&verified=1${emailParam}`;
    if (btnGoToLogin) {
      btnGoToLogin.onclick = () => { window.location.href = redirectUrl; };
    }
    setTimeout(() => {
      window.location.href = redirectUrl;
    }, 2400);
  }

  async function submitOtpVerification() {
    if (isVerifying || isVerified || !pendingSession) return;
    const otp = getOtpValue();
    if (!/^\d{6}$/.test(otp)) {
      setFeedback('Vui lòng nhập đầy đủ 6 chữ số OTP.', 'error');
      return;
    }
    if (isExpired) {
      setFeedback('Mã OTP đã hết hạn. Vui lòng yêu cầu gửi lại mã mới.', 'error');
      return;
    }

    isVerifying = true;
    stage?.classList.remove('is-error');
    setFeedback('');
    setCellsDisabled(true);
    if (btnVerify) btnVerify.disabled = true;
    if (btnResend) btnResend.disabled = true;
    if (btnVerifyLabel) btnVerifyLabel.innerHTML = '<span class="spinner-ring"></span> Đang xác thực...';

    try {
      const response = await fetch(`${API_AUTH_BASE}/verify-email-otp`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          verificationToken: pendingSession.verificationToken,
          otp
        })
      });
      const result = await response.json().catch(() => ({}));

      if (response.ok && result.success) {
        showVerifiedState();
        return;
      }

      triggerShake();
      if (result.code === 'OTP_EXPIRED') {
        isExpired = true;
        pendingSession.expiresAt = Date.now() - 1000;
        savePendingSession(pendingSession);
        setFeedback(result.message || 'Mã OTP đã hết hạn. Vui lòng gửi lại mã mới.', 'error');
      } else if (result.code === 'OTP_MAX_ATTEMPTS') {
        if (attemptsHint) attemptsHint.textContent = 'Đã hết lượt thử — cần gửi mã mới';
        setFeedback(result.message || 'Bạn đã nhập sai quá số lần cho phép. Vui lòng gửi lại mã OTP.', 'error');
      } else {
        if (typeof result.remainingAttempts === 'number' && attemptsHint) {
          attemptsHint.textContent = `Còn ${result.remainingAttempts} lần thử`;
        }
        setFeedback(result.message || 'Mã OTP không chính xác.', 'error');
      }
      setCellsDisabled(false);
      clearOtpInputs(true);
    } catch {
      triggerShake();
      setFeedback('Không thể kết nối máy chủ xác thực. Vui lòng thử lại.', 'error');
      setCellsDisabled(false);
    } finally {
      isVerifying = false;
      if (!isVerified && btnVerifyLabel) {
        btnVerifyLabel.textContent = 'Xác thực mã OTP';
      }
      updateLiquidVisuals();
      updateTimers();
    }
  }

  async function handleResendOtp() {
    if (isResending || isVerifying || isVerified || !pendingSession) return;
    const now = Date.now();
    if (Number(pendingSession.resendAvailableAt || 0) > now) return;

    isResending = true;
    setFeedback('');
    stage?.classList.remove('is-error');
    updateTimers();

    try {
      const response = await fetch(`${API_AUTH_BASE}/resend-email-otp`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          verificationToken: pendingSession.verificationToken
        })
      });
      const result = await response.json().catch(() => ({}));

      if (response.ok && result.success) {
        isExpired = false;
        savePendingSession({
          ...pendingSession,
          verificationToken: result.verificationToken || pendingSession.verificationToken,
          maskedEmail: result.maskedEmail || pendingSession.maskedEmail,
          expiresAt: Date.now() + (result.expiresInSeconds || 300) * 1000,
          resendAvailableAt: Date.now() + (result.resendCooldownSeconds || 60) * 1000
        });
        if (attemptsHint) attemptsHint.textContent = 'Tối đa 5 lần thử';
        clearOtpInputs(true);
        setFeedback(result.message || 'Đã gửi lại mã OTP mới tới email của bạn.', 'info');
      } else {
        if (result.retryAfterSeconds) {
          pendingSession.resendAvailableAt = Date.now() + Number(result.retryAfterSeconds) * 1000;
          savePendingSession(pendingSession);
        }
        setFeedback(result.message || 'Chưa thể gửi lại mã OTP lúc này.', 'error');
      }
    } catch {
      setFeedback('Không thể kết nối máy chủ để gửi lại OTP.', 'error');
    } finally {
      isResending = false;
      updateTimers();
      updateLiquidVisuals();
    }
  }

  function bindOtpInputs() {
    cells.forEach((cell, idx) => {
      cell.addEventListener('focus', () => {
        updateLiquidVisuals(idx);
        cell.select();
      });

      cell.addEventListener('blur', () => {
        updateLiquidVisuals(-1);
      });

      cell.addEventListener('input', (e) => {
        if (isVerifying || isVerified) return;
        stage?.classList.remove('is-error');
        const digits = (e.target.value || '').replace(/\D/g, '');
        if (!digits) {
          cell.value = '';
          updateLiquidVisuals(idx);
          return;
        }

        // Handle multi-char paste/autofill directly inside input event
        if (digits.length > 1) {
          applyDigitSequence(digits, idx);
          return;
        }

        cell.value = digits;
        cell.classList.remove('just-filled');
        void cell.offsetWidth;
        cell.classList.add('just-filled');

        if (idx < cells.length - 1) {
          cells[idx + 1].focus();
          updateLiquidVisuals(idx + 1);
        } else {
          updateLiquidVisuals(idx);
        }

        if (getOtpValue().length === 6 && !isExpired) {
          submitOtpVerification();
        }
      });

      cell.addEventListener('keydown', (e) => {
        if (isVerifying || isVerified) return;
        if (e.key === 'Backspace') {
          if (cell.value) {
            cell.value = '';
            updateLiquidVisuals(idx);
          } else if (idx > 0) {
            e.preventDefault();
            cells[idx - 1].value = '';
            cells[idx - 1].focus();
            updateLiquidVisuals(idx - 1);
          }
        } else if (e.key === 'ArrowLeft' && idx > 0) {
          e.preventDefault();
          cells[idx - 1].focus();
        } else if (e.key === 'ArrowRight' && idx < cells.length - 1) {
          e.preventDefault();
          cells[idx + 1].focus();
        }
      });

      cell.addEventListener('paste', (e) => {
        e.preventDefault();
        if (isVerifying || isVerified) return;
        const pasted = (e.clipboardData || window.clipboardData)?.getData('text') || '';
        const digits = pasted.replace(/\D/g, '').slice(0, 6);
        if (!digits) return;
        applyDigitSequence(digits, 0);
      });
    });
  }

  function applyDigitSequence(digits, startIdx) {
    const clean = digits.replace(/\D/g, '').slice(0, 6);
    let lastFilled = startIdx;
    for (let i = 0; i < clean.length && (startIdx + i) < cells.length; i++) {
      const target = cells[startIdx + i];
      target.value = clean[i];
      target.classList.remove('just-filled');
      void target.offsetWidth;
      target.classList.add('just-filled');
      lastFilled = startIdx + i;
    }
    const nextFocus = Math.min(cells.length - 1, lastFilled + (lastFilled < 5 ? 1 : 0));
    cells[nextFocus].focus();
    updateLiquidVisuals(nextFocus);
    if (getOtpValue().length === 6 && !isExpired) {
      submitOtpVerification();
    }
  }

  function init() {
    bindOtpInputs();

    form?.addEventListener('submit', (e) => {
      e.preventDefault();
      submitOtpVerification();
    });
    btnResend?.addEventListener('click', handleResendOtp);

    if (!pendingSession) {
      if (maskedEmailEl) maskedEmailEl.textContent = 'Chưa có phiên xác thực';
      setCellsDisabled(true);
      if (btnVerify) btnVerify.disabled = true;
      if (btnResend) btnResend.disabled = true;
      setFeedback('Không tìm thấy phiên đăng ký đang chờ xác thực. Vui lòng đăng ký hoặc đăng nhập lại.', 'error');
      return;
    }

    if (maskedEmailEl) {
      maskedEmailEl.textContent = pendingSession.maskedEmail || pendingSession.email || 'email của bạn';
    }
    updateTimers();
    updateLiquidVisuals(0);
    timerHandle = setInterval(updateTimers, 1000);
    setTimeout(() => cells[0]?.focus(), 80);
  }

  document.addEventListener('DOMContentLoaded', init);
})();
