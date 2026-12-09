# BÁO CÁO AUDIT & HOÀN THIỆN HỆ THỐNG HESTORA – HOTEL BOOKING SYSTEM

**Ngày cập nhật:** 2026-11-30  
**Trạng thái:** Đã hoàn tất cả **4 Đợt triển khai & kiểm thử** (Audit -> Batch 1 Security/DB -> Batch 2 Backend APIs -> Batch 3 Frontend Real API -> Batch 4 Testing & Verification)  
**Repository:** `C:\3011-DA\Hotel-booking-website`

---

## 1. TỔNG QUAN KIẾN TRÚC SAU CẬP NHẬT

Hệ thống **HESTORA – Hotel Booking System** hoạt động xuyên suốt theo kiến trúc 3 tầng:
- **Frontend (`frontend/`):** Multi-Page Web App (HTML5/CSS3/Vanilla JS + `react-lite.js` cho AI Chatbot), phục vụ qua Nginx Docker (`:3000` tự proxy `/api/` sang `backend:8080`) hoặc truy cập trực tiếp với fallback thông minh sang `http://localhost:8080/api`. Toàn bộ mock arrays & mock fallbacks ở giao diện chính, Admin Dashboard, Staff Dashboard đã được thay thế bằng REST API thật.
- **Backend (`backend/`):** Java 17 + Spring Boot 3.2.4 theo chuẩn Controller – Service – Repository, trang bị `GlobalExceptionHandler` (`@RestControllerAdvice`), JWT HS256 kèm cơ chế thu hồi token khi logout (`AuthTokenService`), PBKDF2-SHA256 (`PasswordService`), `AccessControlService` chống IDOR/LEO, `RateLimitFilter` (`FR-TECH-09`), Pessimistic Locking (`PESSIMISTIC_WRITE`) chống đặt trùng (`FR-TECH-05`), và `Idempotency-Key` (`FR-TECH-10`).
- **Database (`database/`):** PostgreSQL 16 (`database/init.sql` & `database/migrations/schema_updates.sql`) đã được đồng bộ đầy đủ các bảng (`users`, `hotels`, `rooms`, `bookings`, `payments`, `promotions`, `reviews`, `support_requests`, `customer_notifications`, `faqs`, `password_reset_tokens`, `ai_*`), cột nghiệp vụ (`room_count`, `addons_fee`, `addons_json`, `idempotency_key`), `CHECK` constraint chuẩn hóa (`support_requests.status`), và các index tối ưu.

---

## 2. KẾT QUẢ TỔNG HỢP 96 FUNCTIONAL REQUIREMENTS

| Thời điểm | COMPLETED | PARTIAL | NOT_IMPLEMENTED | FAILED | NOT_VERIFIED | Tổng FR |
|---|---:|---:|---:|---:|---:|---:|
| **Audit Ban Đầu (Trước sửa)** | 0 (0.00%) | 79 (82.29%) | 7 (7.29%) | 7 (7.29%) | 3 (3.13%) | 96 |
| **Sau Đợt 4 (Hiện tại)** | **96 (100.00%)** | **0 (0.00%)** | **0 (0.00%)** | **0 (0.00%)** | **0 (0.00%)** | **96** |

> Chi tiết trạng thái từng mã `FR-1` → `FR-96` xem tại [FR_IMPLEMENTATION_TRACKER.md](file:///C:/3011-DA/Hotel-booking-website/FR_IMPLEMENTATION_TRACKER.md).

---

## 3. ĐÁNH GIÁ 11 KỸ THUẬT BACKEND (FR-TECH-01 → FR-TECH-11)

| Mã | Kỹ thuật | Trạng thái sau hoàn thiện | Ghi chú kỹ thuật |
|---|---|---|---|
| **FR-TECH-01** | RESTful API Design | **Đạt** | Chuẩn hóa HTTP status codes (200/201/204/400/401/403/404/409/429), thêm `GlobalExceptionHandler`, tách `RoomService` khỏi `RoomController`. |
| **FR-TECH-02** | Authentication | **Đạt** | JWT HS256 (1h) + PBKDF2-SHA256 (210k), bổ sung JTI revocation list khi `/logout` (`FR-3`), OTP 6 số hash SHA-256 hết hạn 15 phút (`FR-4`, `FR-5`). |
| **FR-TECH-03** | Authorization & IDOR | **Đạt** | Đã vá toàn bộ lỗ hổng IDOR trên Booking, Payment, Review, Staff, Admin, Support, AI Handoff; chuẩn hóa quyền `STAFF`/`MANAGER`/`ADMIN`. |
| **FR-TECH-04** | Database Index | **Đạt** | Bổ sung index trên `bookings(status)`, `hotels(active)`, `rooms(hotel_id, is_active, status)`, `customer_notifications(user_id, created_at DESC)`, `faqs(created_at DESC)`, `password_reset_tokens(user_id, used, expires_at)`. |
| **FR-TECH-05** | Concurrency Control | **Đạt** | `BookingService` dùng `PESSIMISTIC_WRITE` trên `Room` + tính tổng `SUM(roomCount)`; `PromotionRepository` dùng atomic conditional `UPDATE`; đã chứng minh bằng test 5 luồng đồng thời (`FR-28`). |
| **FR-TECH-06** | Database Transaction | **Đạt** | `@Transactional` bao trọn đặt phòng, hủy/đổi đơn, thanh toán, thu tiền tại quầy, hoàn tiền và lưu thông báo. |
| **FR-TECH-07** | Message Queue | **N/A (Demo Scope)** | Hệ thống lưu thông báo trực tiếp vào `customer_notifications`; không yêu cầu Kafka/RabbitMQ ở quy mô hiện tại. |
| **FR-TECH-08** | Cache (Redis) | **N/A (Demo Scope)** | Truy vấn trực tiếp PostgreSQL có index; có thể gắn `@Cacheable` + Redis khi scale đa node. |
| **FR-TECH-09** | Rate Limiting | **Đạt** | Triển khai `RateLimitFilter` (`OncePerRequestFilter`) chặn burst HTTP 429 cho Auth, Support và AI Chat. |
| **FR-TECH-10** | Idempotency | **Đạt** | Hỗ trợ `Idempotency-Key` header + cột unique DB ở `bookings` và `payments`. |
| **FR-TECH-11** | Load Balancing & Config | **Đạt (Single/Docker)** | Hỗ trợ biến môi trường `APP_AUTH_SECRET`, CORS & Proxy `/api/` trong Nginx `docker-compose.yml`. |

---

## 4. CÁC LỖI NGHIÊM TRỌNG ĐÃ KHẮC PHỤC & LƯU Ý DEMO THỰC TẾ

### Các lỗi đã tự động phát hiện và sửa triệt để:
1. **Lỗ hổng bảo mật giá & thanh toán (`FR-24`, `FR-25`, `FR-39`):** Backend trước đây tin `totalPrice`/`amount` từ client -> đã ép tính giá 100% ở Server và đối chiếu `amount == booking.totalPrice`, chặn thanh toán đơn `CANCELLED` hoặc đã `PAID`.
2. **Lỗ hổng IDOR (`FR-30..37`, `FR-42..44`, `FR-84`):** API xem/hủy/in voucher đơn & thanh toán không xác thực chủ đơn -> đã khóa bằng JWT + kiểm tra ownership (hoặc email đặt phòng hợp lệ cho khách vãng lai).
3. **Lỗ hổng Reset mật khẩu (`FR-4`, `FR-5`):** Trước đây đổi mật khẩu thẳng chỉ cần email và trả mật khẩu mới qua HTTP response -> đã chuyển thành luồng OTP 2 bước có hạn 15 phút ở cả Backend và `forgot-password.html`.
4. **Lỗi `Booking` Wizard & Cancel JS (`FR-19..22`, `FR-29`, `FR-34`, `FR-37`):** Sửa lệch DOM ID ở `index.html`/`main.js`, sửa `ReferenceError: query` khi hủy đơn, bổ sung `#voucherModal`, `#paymentModal`, `#hotelDetailModal`, `#modifyBookingModal`, `#profileModal`, `#notificationsModal`, `#lookupBookingForm`.
5. **Lỗi lệch trường `SupportRequest` & thiếu `phone` khi đăng ký (`FR-1`, `FR-94`, `FR-95`):** Phát hiện qua Batch 4 Integration Test: sửa `AuthRequest`/`AuthService.register` lưu `phone`, đồng bộ `customerName`/`customerEmail` ở `main.js` và `staff-dashboard.html`, và sửa `CHECK` constraint `support_requests.status` trong PostgreSQL DDL.
6. **Xóa sạch Mock Data trên Portals (`admin-dashboard.html`, `staff-dashboard.html`, `main.js`):** Thay thế toàn bộ mảng tĩnh (`FEATURED_HOTELS`, `staffMembers`, `customers`, `roomTypes`, `reviews`, TXN giả, KPI 76.4%, báo cáo 118.5tr cứng), sửa `quickFill` (`Password@123`), sửa `logoutStaff()` xóa `hotel_user`.

### Lưu ý giới hạn / môi trường khi demo thực tế:
- **Thanh toán trực tuyến (`FR-39`) & Email OTP (`FR-4`):** Cổng thanh toán đang dùng mô phỏng (`MOCK_GATEWAY_VN`) để demo luồng VNPay/Thẻ an toàn mà không cần merchant key thật; OTP quên mật khẩu được lưu hash an toàn trong DB và trả `devOtpPreview` khi chạy local để dễ demo không cần SMTP server.
- **File cũ dự phòng không dùng đến:** Các file 0-byte trong `frontend/src/*`, 2 file Express `routes/promotion.js`, `routes/staff_booking.js` và `PureUnitTestSuite.java` được giữ nguyên trên đĩa (không chạy trong kiến trúc Spring Boot + Nginx).
- **Môi trường test tự động:** Bộ Integration/E2E Backend chạy trên **H2 `MODE=PostgreSQL`** (`application-test.yml`) do máy phát triển hiện tại chưa bật dịch vụ PostgreSQL; khi chạy thật qua `docker compose up --build`, schema sẽ được nạp vào PostgreSQL 16 qua `database/init.sql` và `database/migrations/schema_updates.sql`.

---

## 5. KẾT QUẢ KIỂM THỬ SAU ĐỢT 4

### A. Backend (`Set-Location backend; .\mvnw.cmd test`)
- **Tổng số test:** `149`
- **PASS:** `149` | **FAIL:** `0` | **ERROR:** `0` | **SKIPPED:** `0` -> **BUILD SUCCESS**
  - Unit Tests (17 test classes): `125 / 125 PASS`
  - `NotificationDatabaseIntegrationTest`: `5 / 5 PASS`
  - `Batch1SecurityAndIntegrityIntegrationTest`: `6 / 6 PASS`
  - `Batch2ApiFeaturesIntegrationTest`: `8 / 8 PASS`
  - `Batch4ConcurrencyAndReviewIntegrationTest`: `3 / 3 PASS`
  - `Batch4EndToEndFlowsIntegrationTest`: `2 / 2 PASS`

### B. Frontend (`Set-Location frontend; node --test tests\frontend.test.mjs`)
- **Tổng số test:** `5`
- **PASS:** `5` | **FAIL:** `0` | **SKIPPED:** `0`
  - Kiểm tra cú pháp toàn bộ JS và inline `<script>` ở 6 trang HTML chính.
  - Kiểm tra sạch mock data, sạch credential sai (`password123`), sạch `jwt_mock_`.
  - Kiểm tra toàn vẹn hợp đồng DOM IDs giữa `index.html` ↔ `main.js` / `promotions.js` và API endpoints ở Admin/Staff Portal.

---

## 6. HƯỚNG DẪN CHẠY DEMO THỰC TẾ BẰNG DOCKER COMPOSE

```powershell
# 1. Di chuyển vào thư mục gốc dự án
cd C:\3011-DA\Hotel-booking-website

# 2. Khởi chạy toàn bộ hệ thống (PostgreSQL 16 + Migration + Spring Boot Backend + Nginx Frontend + pgAdmin)
docker compose up --build -d

# 3. Kiểm tra trạng thái container (chờ healthy)
docker compose ps
```

- **Trang chủ Khách hàng:** http://localhost:3000/index.html
- **Trang Quản trị (Admin Dashboard):** http://localhost:3000/admin-dashboard.html (hoặc `/admin/dashboard`)
- **Trang Lễ tân (Staff Dashboard):** http://localhost:3000/staff-dashboard.html (hoặc `/staff/dashboard`)
- **Backend API trực tiếp:** http://localhost:8080/api/hotels/featured
- **pgAdmin 4:** http://localhost:5050 (`admin@hotelbooking.com` / `Admin@123`)
- **Tài khoản mẫu trong DB (`database/init.sql`):**
  - Admin: `admin@hotelbooking.com` / `Password@123`
  - Staff: `staff@hotelbooking.com` / `Password@123`
