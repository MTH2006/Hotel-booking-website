import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const FRONTEND_DIR = path.resolve(import.meta.dirname, '..');
const read = (rel) => fs.readFileSync(path.join(FRONTEND_DIR, rel), 'utf8');

test('All standalone frontend JS files parse with zero syntax errors', () => {
  const jsFiles = ['js/main.js', 'js/promotions.js', 'js/reviews.js', 'js/ai-chatbot.js', 'js/verify-email-otp.js', 'js/otp-mailbox.js'];
  for (const rel of jsFiles) {
    const code = read(rel);
    assert.doesNotThrow(() => new vm.Script(code, { filename: rel }), `${rel} has syntax errors`);
  }
});

test('All inline scripts in HTML pages parse cleanly and contain no mock credentials', () => {
  const pages = ['index.html', 'admin-dashboard.html', 'staff-dashboard.html', 'forgot-password.html', 'change-password.html', 'staff-support.html'];
  for (const page of pages) {
    const html = read(page);
    const scripts = [...html.matchAll(/<script(?![^>]*src=)[^>]*>([\s\S]*?)<\/script>/gi)];
    scripts.forEach((m, idx) => {
      assert.doesNotThrow(() => new vm.Script(m[1], { filename: `${page}#${idx}` }), `${page} inline script #${idx} syntax error`);
    });
    assert.equal(html.includes('password123'), false, `${page} must not contain stale mock password123`);
    assert.equal(html.includes('jwt_mock_'), false, `${page} must not contain jwt_mock_`);
  }
});

test('main.js uses zero hardcoded hotel/promo/booking mock fallbacks', () => {
  const mainJs = read('js/main.js');
  assert.equal(mainJs.includes('FEATURED_HOTELS'), false, 'FEATURED_HOTELS mock array should be removed');
  assert.equal(mainJs.includes('localStorage.getItem(\'hotel_bookings\')'), false, 'localStorage booking mock should be removed');
  assert.equal(mainJs.includes('renderMyBookingsList(query)'), false, 'Stale ReferenceError renderMyBookingsList(query) must be fixed');
  assert.ok(mainJs.includes('/hotels/search'), 'main.js must call real /hotels/search');
  assert.ok(mainJs.includes('/payments/process'), 'main.js must call real /payments/process');
  assert.ok(mainJs.includes('/notifications/my'), 'main.js must call real /notifications/my');
  assert.ok(mainJs.includes('/modify'), 'main.js must call real PUT /bookings/{id}/modify');
  assert.ok(mainJs.includes('/faqs'), 'main.js must load FAQs from /faqs');
});

test('index.html exposes every required DOM ID referenced by main.js and promotions.js', () => {
  const indexHtml = read('index.html');
  const requiredIds = [
    'btnNavNotifications', 'notifUnreadBadge', 'navLookupBooking', 'filterPriceRange',
    'sortSelector', 'hotelsGrid', 'bookingModal', 'wizardNode1', 'wizardNode2', 'wizardNode3',
    'wizardStep1', 'wizardStep2', 'wizardStep3', 'bookCheckIn', 'bookCheckOut', 'bookRoomCount',
    'wizardRoomsList', 'addonBuffet', 'addonPickup', 'addonSpa', 'addonLaundry',
    'bookingForm', 'bookGuestName', 'bookGuestPhone', 'bookGuestEmail', 'bookPaymentMethod',
    'bookPromoCode', 'btnApplyPromo', 'promoDetailModal', 'hotelDetailModal', 'voucherModal',
    'paymentModal', 'modifyBookingModal', 'profileModal', 'notificationsModal',
    'supportModal', 'supportTicketForm', 'lookupBookingForm', 'myBookingsModal', 'regPhone'
  ];
  for (const id of requiredIds) {
    assert.ok(indexHtml.includes(`id="${id}"`), `index.html is missing required element id="${id}"`);
  }
});

test('admin-dashboard.html and staff-dashboard.html connect to real APIs without static mock tables', () => {
  const adminHtml = read('admin-dashboard.html');
  assert.equal(adminHtml.includes('let staffMembers = ['), false, 'Mock staffMembers array must be removed');
  assert.equal(adminHtml.includes('let customers = ['), false, 'Mock customers array must be removed');
  assert.equal(adminHtml.includes('TXN-202611-'), false, 'Fake transaction ID generator must be removed');
  assert.equal(adminHtml.includes('118,500,000'), false, 'Hardcoded fake report numbers must be removed');
  assert.ok(adminHtml.includes('/admin/users'), 'Admin must fetch real users');
  assert.ok(adminHtml.includes('/admin/statistics'), 'Admin must fetch real statistics');
  assert.ok(adminHtml.includes('/admin/statistics/export'), 'Admin must export CSV via backend');
  assert.ok(adminHtml.includes('/payments'), 'Admin must fetch real payments');
  assert.ok(adminHtml.includes('/faqs'), 'Admin must manage FAQs via /faqs');

  const staffHtml = read('staff-dashboard.html');
  assert.ok(staffHtml.includes('/staff/bookings/search'), 'Staff must search bookings via API');
  assert.ok(staffHtml.includes('/collect-payment'), 'Staff must support collect-payment');
  assert.ok(staffHtml.includes('/support/requests'), 'Staff must manage support requests');
  assert.ok(staffHtml.includes("localStorage.removeItem('hotel_user')"), 'Staff logout must clear hotel_user');
});

test('Email OTP verification page and script connect to real backend endpoints with Liquid Glass UI', () => {
  const otpHtml = read('verify-email-otp.html');
  const otpJs = read('js/verify-email-otp.js');
  const otpCss = read('css/liquid-glass-otp.css');
  assert.ok(otpHtml.includes('liquid-glass-goo'), 'SVG liquid glass filter must exist');
  assert.ok(otpHtml.includes('otpVerifiedView'), 'Verified state view must exist');
  assert.ok(otpJs.includes('/verify-email-otp'), 'Must call real /verify-email-otp endpoint');
  assert.ok(otpJs.includes('/resend-email-otp'), 'Must call real /resend-email-otp endpoint');
  assert.equal((otpCss.match(/\{/g) || []).length, (otpCss.match(/\}/g) || []).length, 'Liquid glass CSS braces must balance');
});

test('HESTORA Mailpit Email Preview UI renders real messages without HTML/Source tabs', () => {
  const html = read('otp-mailbox.html');
  const js = read('js/otp-mailbox.js');
  const css = read('css/otp-mailbox.css');
  assert.ok(html.includes('OTP HESTORA'));
  assert.ok(html.includes('emailHtmlFrame'));
  assert.equal(html.includes('Raw HTML'), false);
  assert.equal(html.includes('Check Link'), false);
  assert.ok(html.indexOf('id="metaTo"') < html.indexOf('id="metaFrom"'), 'TO must appear before FROM');
  assert.ok(js.includes('/messages'));
  assert.ok(js.includes('/search'));
  assert.equal((css.match(/\{/g) || []).length, (css.match(/\}/g) || []).length);
});

test('Luxury Reviews page, CSS, and script connect to real backend APIs and SSE', () => {
  const html = read('reviews.html');
  const js = read('js/reviews.js');
  const css = read('css/reviews.css');
  assert.equal((css.match(/\{/g) || []).length, (css.match(/\}/g) || []).length, 'reviews.css braces must balance');

  const requiredIds = [
    'statsHotelFilter', 'summaryScore', 'summaryLabel', 'summaryStars', 'summaryCount',
    'distributionList', 'criteriaStatsList', 'reviewForm', 'reviewHotelSelect', 'bookingId',
    'starPicker', 'cleanlinessRating', 'facilitiesRating', 'locationRating', 'serviceRating',
    'staffRating', 'reviewTitle', 'comment', 'commentCounter', 'reviewPhotosInput',
    'photoPreviewList', 'btnSubmitReview', 'publicReviews', 'filterStarSelect',
    'sortReviewSelect', 'btnLoadMoreReviews', 'myReviews', 'photoLightbox'
  ];
  for (const id of requiredIds) {
    assert.ok(html.includes(`id="${id}"`), `reviews.html is missing required id="${id}"`);
  }

  assert.ok(js.includes('/reviews/summary'), 'reviews.js must fetch /reviews/summary');
  assert.ok(js.includes('/reviews/public'), 'reviews.js must fetch /reviews/public');
  assert.ok(js.includes('/reviews/eligible-bookings'), 'reviews.js must fetch /reviews/eligible-bookings');
  assert.ok(js.includes('/reviews/mine'), 'reviews.js must fetch /reviews/mine');
  assert.ok(js.includes('/reviews/stream'), 'reviews.js must subscribe to SSE /reviews/stream');
  assert.equal(js.includes('1.248'), false, 'reviews.js must not hardcode sample review count');
});
