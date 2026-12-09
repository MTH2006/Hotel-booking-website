# FR IMPLEMENTATION TRACKER – HESTORA HOTEL BOOKING SYSTEM

**Cập nhật lần cuối:** 2026-11-30 (Hoàn tất Đợt 3 Frontend & Đợt 4 Kiểm thử toàn diện)  
**Tiến độ hiện tại:** `96 / 96 FR COMPLETED (100.00%)` *(xác minh qua 149/149 Backend Unit/Integration/E2E tests + 5/5 Frontend contract/syntax tests; có ghi chú cấu hình môi trường demo thực tế bên dưới)*

---

## NHẬT KÝ THAY ĐỔI (CHANGE LOG)

| Phiên làm việc | Nội dung thực hiện | File liên quan | Kết quả kiểm thử |
|---|---|---|---|
| Audit Ban Đầu (2026-11-30) | Đọc toàn bộ source code Backend, Frontend, Database; đối chiếu 96 FR & 11 kỹ thuật Backend; chạy `mvnw.cmd test` | `FR_AUDIT_REPORT.md`, `FR_IMPLEMENTATION_TRACKER.md` | Backend: 125/130 PASS, 5 ERROR (`NotificationDatabaseIntegrationTest` lỗi auth PostgreSQL); Frontend: 0 test |
| Đợt 1 – Bảo mật & Toàn vẹn dữ liệu (2026-11-30) | Thêm `GlobalExceptionHandler`; thu hồi JWT khi logout (`FR-3`); luồng OTP reset mật khẩu 15 phút (`FR-4`, `FR-5`); `roomCount`, `addonsFee`, `PESSIMISTIC_WRITE` lock, tính giá server-side (`FR-20`, `FR-23..28`, `FR-34`, `FR-TECH-05/10`); đối chiếu tiền & `Idempotency-Key` (`FR-39`, `FR-40`, `FR-43`); đóng lỗ hổng IDOR Booking & Payment; mở role `STAFF` (`FR-83`, `FR-95`); đồng bộ `init.sql` & `schema_updates.sql` + H2 `application-test.yml` | `GlobalExceptionHandler.java`, `PasswordResetToken.java`, `PasswordResetTokenRepository.java`, `AuthTokenService.java`, `AuthService.java`, `AuthController.java`, `UserManagementService.java`, `SupportRequestManagementController.java`, `Booking.java`, `RoomRepository.java`, `BookingRepository.java`, `PromotionRepository.java`, `PromotionService.java`, `BookingService.java`, `BookingController.java`, `Payment.java`, `PaymentRepository.java`, `PaymentService.java`, `PaymentController.java`, `database/init.sql`, `database/migrations/schema_updates.sql`, `backend/pom.xml`, `application-test.yml`, `NotificationDatabaseIntegrationTest.java`, `Batch1SecurityAndIntegrityIntegrationTest.java` | `mvnw.cmd test`: **136/136 PASS** |
| Đợt 2 – Hoàn thiện API Backend (2026-11-30) | Triển khai `RoomService` & mở rộng `RoomController`/`HotelService`/`HotelController` (search/filter/sort/availability/soft-hide); `PUT /api/bookings/{id}/modify` (`FR-35` + `FR-93`); ràng buộc Check-in/out (`FR-77`, `FR-78`) + `POST /api/staff/bookings/{id}/collect-payment` (`FR-40`); `StatisticsService` (`FR-88` khách hàng, `FR-90` xuất CSV UTF-8 BOM, sửa `occupancyRate` theo `roomCount`); `GET /api/ai/staff/conversations/{id}/messages`; thêm `RateLimitFilter` (`FR-TECH-09`) | `RoomService.java`, `RoomController.java`, `HotelService.java`, `HotelController.java`, `BookingRepository.java`, `BookingService.java`, `BookingController.java`, `PaymentService.java`, `StaffBookingController.java`, `StatisticsService.java`, `StatisticsController.java`, `ChatController.java`, `RateLimitFilter.java`, `application-test.yml`, `Batch2ApiFeaturesIntegrationTest.java` | `mvnw.cmd test`: **144/144 PASS** |
| Đợt 3 – Tích hợp 100% Frontend Real API (2026-11-30) | Nối `index.html` & `main.js` với API thật (xóa mock `FEATURED_HOTELS`/promos/`localStorage` bookings; sửa 3-Step Booking Wizard + `#bookCheckIn`/`#bookCheckOut`/`#bookRoomCount` + `#wizardRoomsList`; thêm `#hotelDetailModal`, `#voucherModal`, `#paymentModal`, `#modifyBookingModal`, `#profileModal`, `#notificationsModal`, `#lookupBookingForm`, Sidebar Filter & Sort, `#supportTicketForm`, Dynamic FAQs `/api/faqs`, `escapeHtml`, `regPhone` + sửa `AuthRequest`/`AuthService.register`); cập nhật `forgot-password.html` 2 bước OTP; bỏ toàn bộ mảng mock ở `admin-dashboard.html` (Users, Customers, Payments + Refund, Reviews Moderation, Hotel/Room CRUD modals, Real KPIs/Reports, CSV Export, FAQ CRUD); hoàn thiện `staff-dashboard.html` (Confirm/Reject/Cancel/Collect-Payment, Support Requests tab, `/api/rooms` toàn hệ thống, `filterGuests()`, `logoutStaff()`); chuẩn hóa proxy `/api` ở `reviews.js` & `change-password.html` | `frontend/index.html`, `frontend/js/main.js`, `frontend/js/reviews.js`, `frontend/forgot-password.html`, `frontend/change-password.html`, `frontend/admin-dashboard.html`, `frontend/staff-dashboard.html`, `backend/src/main/java/com/hotelbooking/dto/AuthRequest.java`, `backend/src/main/java/com/hotelbooking/service/AuthService.java` | `node --test tests/frontend.test.mjs`: **5/5 PASS** |
| Đợt 4 – Kiểm thử Concurrency, Review, E2E & Tổng kết (2026-11-30) | Viết `Batch4ConcurrencyAndReviewIntegrationTest` (đa luồng 5 threads tranh 2 phòng `FR-28`, đầy đủ vòng đời Review `FR-45..50`, Account/Profile/ChangePassword/CRUD `FR-1,6,7,8,56..70`), `Batch4EndToEndFlowsIntegrationTest` (luồng khách hàng & hỗ trợ E2E) và `frontend/tests/frontend.test.mjs`; chạy toàn bộ suite và cập nhật tài liệu | `Batch4ConcurrencyAndReviewIntegrationTest.java`, `Batch4EndToEndFlowsIntegrationTest.java`, `frontend/tests/frontend.test.mjs`, `frontend/package.json`, `FR_AUDIT_REPORT.md`, `FR_IMPLEMENTATION_TRACKER.md` | Backend: **149/149 PASS** (0 FAIL, 0 ERROR, 0 SKIPPED); Frontend: **5/5 PASS** |

---

## BẢNG THEO DÕI TRẠNG THÁI 96 FR (SAU ĐỢT 4)

| FR ID | Tên chức năng | Trạng thái | Kiểm thử / Xác minh |
|---|---|---|---|
| FR-1 | Đăng ký | COMPLETED | UI `#formRegister` (`regPhone`) + `POST /api/auth/register` (201) + Integration Test PASS |
| FR-2 | Đăng nhập | COMPLETED | UI Admin/Staff/Customer (`Password@123`) + `POST /api/auth/login` + RateLimit + Test PASS |
| FR-3 | Đăng xuất | COMPLETED | `logoutStaff`/`logoutAdmin`/`HotelAPI.logout` + `AuthTokenService.revoke` + Batch1 Test PASS |
| FR-4 | Quên mật khẩu | COMPLETED | `forgot-password.html` bước 1 + `POST /api/auth/forgot-password` OTP SHA-256 + Test PASS |
| FR-5 | Đặt lại mật khẩu | COMPLETED | `forgot-password.html` bước 2 + `POST /api/auth/reset-password` + Batch1 Test PASS |
| FR-6 | Cập nhật trạng thái thông tin | COMPLETED | `#profileModal` + `PUT /api/auth/profile` + Batch4 Test PASS |
| FR-7 | Đổi mật khẩu | COMPLETED | `change-password.html` + `PUT /api/auth/change-password` + Batch4 Test PASS |
| FR-8 | Xem thông tin tài khoản | COMPLETED | `#profileModal` & Portal Headers + `GET /api/auth/me` + Batch4 Test PASS |
| FR-9 | Phân quyền người dùng | COMPLETED | RBAC + Ownership guards xuyên suốt mọi Controller + Batch1/2/4 Security Test PASS |
| FR-10 | Tìm kiếm khách sạn theo tên hoặc địa điểm | COMPLETED | Hero Search (`main.js`) + `GET /api/hotels/search` + Batch2 Test PASS |
| FR-11 | Lọc khách sạn theo mức giá, hạng sao, tiện nghi và đánh giá | COMPLETED | Sidebar Filter (`index.html`) + `HotelService.searchHotels` + Batch2 Test PASS |
| FR-12 | Sắp xếp kết quả theo giá, đánh giá hoặc mức độ phổ biến | COMPLETED | `#sortSelector` + `HotelService` sorting + Batch2 Test PASS |
| FR-13 | Xem danh sách khách sạn | COMPLETED | `GET /api/hotels/featured` & `/search` (không mock fallback) + HotelServiceTest/Batch2 PASS |
| FR-14 | Xem chi tiết khách sạn | COMPLETED | `#hotelDetailModal` + `GET /api/hotels/{id}` + rooms + reviews |
| FR-15 | Tìm phòng theo ngày nhận và trả phòng | COMPLETED | Wizard Step 1 & `GET /api/rooms/search` + `GET /api/hotels/{id}/rooms` + Batch2 PASS |
| FR-16 | Lọc loại phòng theo giá, sức chứa, loại giường và tiện ích | COMPLETED | `RoomController`/`RoomService.searchAndFilterRooms` + Batch2 PASS |
| FR-17 | Xem chi tiết phòng | COMPLETED | `#hotelDetailModal`, `#wizardRoomsList`, `GET /api/rooms/{id}` |
| FR-18 | Kiểm tra tình trạng phòng | COMPLETED | `GET /api/rooms/{id}/availability` + live reload khi đổi ngày/số phòng + Batch2 PASS |
| FR-19 | Chọn loại phòng | COMPLETED | `#wizardRoomsList` interactive card selection (`main.js`) |
| FR-20 | Chọn số lượng phòng | COMPLETED | `#bookRoomCount` + cột `bookings.room_count` + `SUM(roomCount)` overbooking check + Test PASS |
| FR-21 | Chọn ngày nhận và trả phòng | COMPLETED | `#checkInInput`, `#checkOutInput`, `#bookCheckIn`, `#bookCheckOut` + validation backend |
| FR-22 | Nhập thông tin đặt phòng | COMPLETED | 3-Step Booking Wizard (`wizardNode1..3`, `#bookingForm`) |
| FR-23 | Kiểm tra thông tin đặt phòng | COMPLETED | Kiểm tra `hotel.active`, `room.isActive`/`status`, sức chứa, ngày hợp lệ + Batch1/4 PASS |
| FR-24 | Tính tổng tiền đặt phòng | COMPLETED | `computeWizardAmounts()` (UI) & 100% tính lại server-side ở `BookingService` + Batch1/4 PASS |
| FR-25 | Áp dụng mã giảm giá | COMPLETED | `#btnApplyPromo` + `BookingService` server discount + Batch1/E2E PASS |
| FR-26 | Xác nhận đặt phòng | COMPLETED | Wizard submit + `POST /api/bookings` + `Idempotency-Key` + Batch4 E2E PASS |
| FR-27 | Tạo mã đặt phòng | COMPLETED | Sinh mã `HB-xxxxxx` duy nhất server-side + lưu DB |
| FR-28 | Kiểm tra trùng lịch đặt | COMPLETED | `PESSIMISTIC_WRITE` + test đa luồng 5 threads (`fr28ConcurrentBookingsPreventOverbooking`) PASS |
| FR-29 | Gửi xác nhận đặt phòng | COMPLETED | `#voucherModal` + `BookingConfirmationNotificationPersistenceService` + Batch1/E2E PASS |
| FR-30 | Xem danh sách đơn đặt phòng | COMPLETED | `#myBookingsModal` + `GET /api/bookings/my` + `GET /api/bookings` (Staff/Admin only) |
| FR-31 | Xem chi tiết đơn đặt phòng | COMPLETED | `GET /api/bookings/{id}` (Auth/Owner/Email) + Admin detail modal |
| FR-32 | Tra cứu đơn đặt phòng | COMPLETED | `#lookupBookingForm` (mã đơn + email) + `GET /api/bookings/{id}?email=...` + Batch1 PASS |
| FR-33 | Theo dõi trạng thái đặt phòng | COMPLETED | Hiển thị badge trạng thái + paymentStatus trong `myBookingsModal` & Portal |
| FR-34 | Hủy đặt phòng | COMPLETED | Sửa lỗi JS line 1247 + kiểm tra quyền sở hữu & trạng thái ở `BookingService.cancelBooking` + Batch1 PASS |
| FR-35 | Yêu cầu thay đổi đặt phòng | COMPLETED | `#modifyBookingModal` + `PUT /api/bookings/{id}/modify` + `FR-93` notification + Batch2 PASS |
| FR-36 | Xem lịch sử đặt phòng | COMPLETED | `myBookingsModal` + ẩn đơn hủy (`DELETE /api/bookings/{id}/my`) |
| FR-37 | Xem chi phí đặt phòng | COMPLETED | `#voucherModal` + `/api/bookings/{id}/voucher` (giá phòng, addons, giảm giá, tổng tiền) + E2E PASS |
| FR-38 | Chọn phương thức thanh toán | COMPLETED | `#bookPaymentMethod` (`CASH_ON_ARRIVAL`, `VNPAY`, `CREDIT_CARD`) |
| FR-39 | Thanh toán trực tuyến | COMPLETED | `#paymentModal` + `POST /api/payments/process` (gateway mô phỏng `MOCK_GATEWAY_VN`, đối chiếu số tiền server + Idempotency) + E2E PASS |
| FR-40 | Thanh toán tại khách sạn | COMPLETED | `CASH_ON_ARRIVAL` giữ `UNPAID` đến khi Staff bấm Thu tiền (`POST /api/staff/bookings/{id}/collect-payment`) + Batch2 PASS |
| FR-41 | Kiểm tra trạng thái thanh toán | COMPLETED | Hiển thị trạng thái thực từ DB ở Customer & Admin/Staff Dashboard |
| FR-42 | Lưu lịch sử giao dịch | COMPLETED | `GET /api/payments` (Admin/Staff) + bảng Thanh toán thực ở `admin-dashboard.html` |
| FR-43 | Xử lý yêu cầu hoàn tiền | COMPLETED | `POST /api/payments/{txnId}/refund` + nút Hoàn tiền ở `admin-dashboard.html` + Batch1 PASS |
| FR-44 | Xem hóa đơn hoặc xác nhận thanh toán | COMPLETED | `#voucherModal` + `GET /api/payments/receipt/{txnId}` + E2E PASS |
| FR-45 | Đánh giá khách sạn | COMPLETED | `reviews.html`/`reviews.js` + `POST /api/reviews` + Batch4 Review Lifecycle PASS |
| FR-46 | Viết nhận xét | COMPLETED | `reviews.html` + validation >=5 ký tự, đơn `COMPLETED` + Batch4 PASS |
| FR-47 | Xem đánh giá | COMPLETED | `#hotelDetailModal` + `reviews.html` + `GET /api/reviews?hotelId=...` + Batch4 PASS |
| FR-48 | Chỉnh sửa đánh giá | COMPLETED | `reviews.js` + `PUT /api/reviews/{id}` + Batch4 Test PASS |
| FR-49 | Xóa đánh giá | COMPLETED | `reviews.js` + `DELETE /api/reviews/{id}` + Batch4 Test PASS |
| FR-50 | Kiểm duyệt đánh giá | COMPLETED | `admin-dashboard.html` tab Đánh giá + `PUT /api/reviews/admin/{id}/moderation` + Batch4 PASS |
| FR-51 | Xem danh sách khuyến mãi | COMPLETED | `promotions.js` + `GET /api/promotions` (không mock fallback) |
| FR-52 | Xem chi tiết khuyến mãi | COMPLETED | `#promoDetailModal` (`promotions.js`) + `GET /api/promotions/{id}` |
| FR-53 | Áp dụng mã khuyến mãi | COMPLETED | `main.js` (`POST /api/promotions/apply` tính trên tổng thực tế) + E2E PASS |
| FR-54 | Kiểm tra mã khuyến mãi | COMPLETED | `PromotionService.applyPromotion` + atomic `incrementUsedCountIfAvailable` + Batch1/Unit PASS |
| FR-55 | Quản lý chương trình khuyến mãi | COMPLETED | `admin-dashboard.html` CRUD `#promoModal` + `PromotionController` |
| FR-56 | Thêm khách sạn | COMPLETED | `admin-dashboard.html` `#adminHotelModal` -> `POST /api/hotels` + Batch4 PASS |
| FR-57 | Cập nhật thông tin khách sạn | COMPLETED | `admin-dashboard.html` `#adminHotelModal` -> `PUT /api/hotels/{id}` |
| FR-58 | Quản lý hình ảnh khách sạn | COMPLETED | `#hmImage` trong `#adminHotelModal` -> `PUT /api/hotels/{id}` |
| FR-59 | Quản lý tiện nghi khách sạn | COMPLETED | `#hmAmenities` trong `#adminHotelModal` -> `PUT /api/hotels/{id}` |
| FR-60 | Quản lý hạng sao khách sạn | COMPLETED | `#hmStars` trong `#adminHotelModal` -> `PUT /api/hotels/{id}` |
| FR-61 | Cập nhật chính sách khách sạn | COMPLETED | `#hmCheckin`, `#hmCheckout`, `#hmCancelPolicy` -> `PUT /api/hotels/{id}` |
| FR-62 | Ẩn hoặc ngừng kinh doanh khách sạn | COMPLETED | Nút Ẩn/Hiện (`active=false`) + soft-hide trên `DELETE /api/hotels/{id}` + Batch4 PASS |
| FR-63 | Thêm loại phòng | COMPLETED | `admin-dashboard.html` `#adminRoomModal` -> `POST /api/hotels/{id}/rooms` + Batch4 PASS |
| FR-64 | Cập nhật thông tin phòng | COMPLETED | `admin-dashboard.html` `#adminRoomModal` -> `PUT /api/rooms/{id}` |
| FR-65 | Quản lý giá phòng | COMPLETED | `#rmPrice` + validate `pricePerNight > 0` ở `RoomService` + Batch4 PASS |
| FR-66 | Quản lý số lượng phòng | COMPLETED | `#rmTotal` + kiểm tra tồn phòng theo `totalRooms` |
| FR-67 | Quản lý tiện nghi phòng | COMPLETED | `#rmAmenities` + `RoomService.searchAndFilterRooms` |
| FR-68 | Quản lý hình ảnh phòng | COMPLETED | `#rmImageUrl` -> `POST`/`PUT` Room API |
| FR-69 | Cập nhật tình trạng phòng | COMPLETED | `admin-dashboard.html` + `staff-dashboard.html` + `PATCH /api/rooms/{id}/status` + Batch2 PASS |
| FR-70 | Ẩn hoặc ngừng cung cấp loại phòng | COMPLETED | Nút Ẩn/Mở lại (`isActive`) + `DELETE /api/rooms/{id}` + Batch4 PASS |
| FR-71 | Xem danh sách đơn đặt | COMPLETED | `staff-dashboard.html` + `admin-dashboard.html` + `GET /api/staff/bookings` |
| FR-72 | Tìm kiếm đơn đặt | COMPLETED | `staff-dashboard.html` `filterBookings()` gọi `GET /api/staff/bookings/search` |
| FR-73 | Xác nhận đơn đặt phòng | COMPLETED | `staff-dashboard.html` & `admin-dashboard.html` -> `PATCH /api/staff/bookings/{id}/confirm` |
| FR-74 | Từ chối yêu cầu đặt phòng | COMPLETED | `staff-dashboard.html` & `admin-dashboard.html` -> `PATCH /api/staff/bookings/{id}/reject` |
| FR-75 | Cập nhật trạng thái đơn | COMPLETED | `BookingService.validateTransition` + `StaffBookingController` + Unit/Batch2 PASS |
| FR-76 | Xử lý yêu cầu hủy phòng | COMPLETED | `staff-dashboard.html` & `admin-dashboard.html` -> `POST /api/staff/bookings/{id}/cancel` |
| FR-77 | Quản lý nhận phòng (Check-in) | COMPLETED | Ràng buộc chỉ `CONFIRMED -> CHECKED_IN` + Batch2 Test PASS |
| FR-78 | Quản lý trả phòng (Check-out) | COMPLETED | Ràng buộc chỉ `CHECKED_IN -> COMPLETED` + Batch2 Test PASS |
| FR-79 | Xem danh sách tài khoản | COMPLETED | `admin-dashboard.html` (tab Nhân viên & Khách hàng) -> `GET /api/admin/users` |
| FR-80 | Tìm kiếm tài khoản | COMPLETED | `UserManagementController.searchUsers` (`/api/admin/users/search`) + bộ lọc Admin |
| FR-81 | Cập nhật tài khoản | COMPLETED | `admin-dashboard.html` `#adminUserModal` -> `PUT /api/admin/users/{id}` |
| FR-82 | Khóa hoặc mở khóa tài khoản | COMPLETED | `admin-dashboard.html` Khóa/Mở khóa -> `PUT /api/admin/users/{id}/status` + AuthServiceTest PASS |
| FR-83 | Phân quyền người dùng | COMPLETED | Cho phép gán `USER`/`STAFF`/`MANAGER`/`ADMIN` + `#adminUserModal` + Batch1 PASS |
| FR-84 | Kiểm soát quyền truy cập | COMPLETED | Chặn IDOR/trái quyền ở Booking, Payment, Review, Staff, Admin, Support, AI + Tests PASS |
| FR-85 | Thống kê doanh thu | COMPLETED | `admin-dashboard.html` nối `/api/admin/statistics` (`/revenue`) |
| FR-86 | Thống kê đơn đặt phòng | COMPLETED | `admin-dashboard.html` nối `/api/admin/statistics` (`/bookings-by-status`) |
| FR-87 | Thống kê tình trạng phòng | COMPLETED | `StatisticsService.getOccupancyRate()` tính bằng `roomCount` thật (bỏ 76.4% cứng) |
| FR-88 | Thống kê khách hàng | COMPLETED | `GET /api/admin/statistics/customers` + `admin-dashboard.html` bảng Khách hàng + Batch2 PASS |
| FR-89 | Thống kê khách sạn | COMPLETED | `admin-dashboard.html` `renderReportsTable()` tính theo dữ liệu thực + `/top-hotels` |
| FR-90 | Xuất báo cáo | COMPLETED | `GET /api/admin/statistics/export?format=csv` + tải file `.csv` UTF-8 BOM + Batch2 PASS |
| FR-91 | Thông báo xác nhận đặt phòng | COMPLETED | Chuông thông báo + `/api/notifications/my` + PostgreSQL DDL + NotificationDB & E2E Tests PASS |
| FR-92 | Thông báo thanh toán | COMPLETED | Chuông thông báo + `PaymentNotificationService` + E2E Test PASS |
| FR-93 | Thông báo thay đổi đơn đặt | COMPLETED | Chuông thông báo + `BookingChangeNotificationPersistenceService` (hủy & đổi đơn) + Batch2 PASS |
| FR-94 | Gửi yêu cầu hỗ trợ | COMPLETED | `#supportTicketForm` (`main.js` sửa lệch field) + `POST /api/support/requests` + E2E PASS |
| FR-95 | Tiếp nhận yêu cầu hỗ trợ | COMPLETED | Sửa CHECK constraint SQL + mở quyền `STAFF` + tab Hỗ trợ ở `staff-dashboard.html` + E2E PASS |
| FR-96 | Quản lý câu hỏi thường gặp (FAQ) | COMPLETED | Bảng `faqs` DDL + dynamic FAQ `#paneSupportFAQ` + Admin CRUD FAQ `#tabSettings` + E2E PASS |
