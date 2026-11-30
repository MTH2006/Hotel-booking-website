package com.hotelbooking.controller;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.BookingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

@RestController
@RequestMapping("/api/bookings")
@CrossOrigin(origins = "*")
public class BookingController {

    private final BookingService bookingService;
    private final AccessControlService accessControl;

    @Autowired
    public BookingController(BookingService bookingService, AccessControlService accessControl) {
        this.bookingService = bookingService;
        this.accessControl = accessControl;
    }

    // FR-20 -> FR-29, FR-TECH-10: Đặt phòng mới (hỗ trợ Idempotency-Key, chống giả
    // mạo userId)
    @PostMapping
    public ResponseEntity<Map<String, Object>> createBooking(
            @RequestBody Booking booking,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        Map<String, Object> response = new HashMap<>();
        try {
            if (authorization != null && !authorization.isBlank()) {
                Optional<User> userOpt = accessControl.authenticate(authorization);
                if (userOpt.isEmpty()) {
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                            .body(Map.of("success", false, "message", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn."));
                }
                User u = userOpt.get();
                booking.setUserId(u.getId());
                if (booking.getGuestName() == null || booking.getGuestName().isBlank())
                    booking.setGuestName(u.getName());
                if (booking.getGuestEmail() == null || booking.getGuestEmail().isBlank())
                    booking.setGuestEmail(u.getEmail());
                if (booking.getGuestPhone() == null || booking.getGuestPhone().isBlank())
                    booking.setGuestPhone(u.getPhone());
            } else {
                booking.setUserId(null);
            }

            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                booking.setIdempotencyKey(idempotencyKey.trim());
            }

            Booking created = bookingService.createBooking(booking);
            response.put("success", true);
            response.put("booking", created);
            response.put("message", "Đặt phòng thành công! Mã đơn của bạn là: " + created.getBookingId());
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
        } catch (IllegalStateException e) {
            response.put("success", false);
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Lỗi xử lý đặt phòng.");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    // FR-30 & FR-84: Lịch sử đặt phòng theo userId (chỉ chính chủ hoặc Staff/Admin)
    @GetMapping("/user/{userId}")
    public ResponseEntity<?> getUserBookings(
            @PathVariable Long userId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập."));
        }
        User caller = userOpt.get();
        if (!caller.getId().equals(userId) && !accessControl.isStaffOrAdmin(caller)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message",
                            "Bạn không có quyền xem đơn đặt phòng của tài khoản khác."));
        }
        return ResponseEntity.ok(bookingService.getBookingsByUserId(userId));
    }

    // FR-30: Lịch sử đặt phòng của tài khoản đang đăng nhập
    @GetMapping("/my")
    public ResponseEntity<List<Booking>> getMyBookings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(bookingService.getBookingsByUserId(userOpt.get().getId()));
    }

    @DeleteMapping("/{bookingId}/my")
    public ResponseEntity<Map<String, Object>> hideMyCancelledBooking(
            @PathVariable String bookingId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập lại."));
        }

        boolean hidden = bookingService.hideCancelledBookingForUser(bookingId, userOpt.get().getId());
        if (!hidden) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "message", "Chỉ có thể xóa đơn đã hủy thuộc tài khoản của bạn."));
        }
        return ResponseEntity.ok(Map.of("success", true, "message", "Đã xóa đơn khỏi lịch sử tài khoản."));
    }

    // FR-71 & FR-84: Xem tất cả đơn (Chỉ Admin / Staff / Manager)
    @GetMapping
    public ResponseEntity<?> getAllBookings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập."));
        }
        if (!accessControl.isStaffOrAdmin(userOpt.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message",
                            "Chỉ nhân viên hoặc quản trị viên mới có quyền xem toàn bộ đơn đặt phòng."));
        }
        return ResponseEntity.ok(bookingService.getAllBookings());
    }

    // FR-31, FR-32, FR-33, FR-84: Lấy chi tiết đơn đặt phòng (chủ đơn, Staff/Admin
    // hoặc tra cứu kèm email)
    @GetMapping("/{identifier}")
    public ResponseEntity<?> getBookingByIdentifier(
            @PathVariable String identifier,
            @RequestParam(value = "email", required = false) String guestEmail,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Booking booking = findBookingByIdentifier(identifier);
        if (booking == null) {
            return ResponseEntity.notFound().build();
        }
        ResponseEntity<?> authError = verifyReadAccess(booking, identifier, guestEmail, authorization);
        if (authError != null) {
            return authError;
        }
        return ResponseEntity.ok(booking);
    }

    // FR-34 & FR-84: Hủy đơn đặt phòng theo id hoặc bookingId (bắt buộc quyền sở
    // hữu hoặc Staff/Admin)
    @PutMapping("/{identifier}/cancel")
    public ResponseEntity<Map<String, Object>> cancelBooking(
            @PathVariable String identifier,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> response = new HashMap<>();
        try {
            Booking target = findBookingByIdentifier(identifier);
            if (target == null) {
                response.put("success", false);
                response.put("message", "Không tìm thấy đơn đặt phòng.");
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
            }

            Optional<User> userOpt = accessControl.authenticate(authorization);
            String providedEmail = body != null ? body.get("email") : null;
            if (userOpt.isPresent()) {
                User caller = userOpt.get();
                if (!isOwnerOrStaff(caller, target)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                            .body(Map.of("success", false, "message",
                                    "Bạn không có quyền hủy đơn đặt phòng của người khác."));
                }
            } else if (target.getUserId() == null
                    && !isNumeric(identifier)
                    && providedEmail != null
                    && target.getGuestEmail() != null
                    && target.getGuestEmail().equalsIgnoreCase(providedEmail.trim())) {
                // Khách vãng lai tự hủy bằng mã đơn + email khớp
            } else {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("success", false, "message", "Vui lòng đăng nhập để hủy đơn đặt phòng."));
            }

            String reason = (body != null && body.get("reason") != null && !body.get("reason").isBlank())
                    ? body.get("reason").trim()
                    : "Khách hàng yêu cầu hủy";
            boolean success = bookingService.cancelBooking(target.getBookingId(), reason);

            if (success) {
                response.put("success", true);
                response.put("message", "Đã hủy đơn đặt phòng thành công.");
                return ResponseEntity.ok(response);
            } else {
                response.put("success", false);
                response.put("message", "Không tìm thấy đơn đặt phòng.");
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
            }
        } catch (IllegalStateException e) {
            response.put("success", false);
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
        }
    }

    // FR-35 & FR-84: Yêu cầu thay đổi đặt phòng (chủ đơn, khách vãng lai khớp
    // email, hoặc Staff/Admin)
    @PutMapping("/{identifier}/modify")
    public ResponseEntity<Map<String, Object>> modifyBooking(
            @PathVariable String identifier,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        try {
            Booking target = findBookingByIdentifier(identifier);
            if (target == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("success", false, "message", "Không tìm thấy đơn đặt phòng."));
            }

            Optional<User> userOpt = accessControl.authenticate(authorization);
            String providedEmail = body.get("email") != null ? String.valueOf(body.get("email")) : null;
            if (userOpt.isPresent()) {
                if (!isOwnerOrStaff(userOpt.get(), target)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                            .body(Map.of("success", false, "message",
                                    "Bạn không có quyền thay đổi đơn đặt phòng của người khác."));
                }
            } else if (target.getUserId() == null
                    && !isNumeric(identifier)
                    && providedEmail != null
                    && target.getGuestEmail() != null
                    && target.getGuestEmail().equalsIgnoreCase(providedEmail.trim())) {
                // Khách vãng lai tự sửa bằng mã đơn + email khớp
            } else {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("success", false, "message", "Vui lòng đăng nhập để thay đổi đơn đặt phòng."));
            }

            java.time.LocalDate checkIn = body.get("checkIn") != null && !String.valueOf(body.get("checkIn")).isBlank()
                    ? java.time.LocalDate.parse(String.valueOf(body.get("checkIn")).trim())
                    : null;
            java.time.LocalDate checkOut = body.get("checkOut") != null
                    && !String.valueOf(body.get("checkOut")).isBlank()
                            ? java.time.LocalDate.parse(String.valueOf(body.get("checkOut")).trim())
                            : null;
            String roomType = body.get("roomType") != null ? String.valueOf(body.get("roomType")) : null;
            Integer roomCount = body.get("roomCount") instanceof Number n ? n.intValue() : null;
            String addonsJson = body.get("addonsJson") != null ? String.valueOf(body.get("addonsJson")) : null;
            String guestNotes = body.get("specialRequests") != null
                    ? String.valueOf(body.get("specialRequests"))
                    : (body.get("guestNotes") != null ? String.valueOf(body.get("guestNotes")) : null);

            Booking updated = bookingService.modifyBooking(
                    target.getBookingId(), checkIn, checkOut, roomType, roomCount, addonsJson, guestNotes);

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Đã cập nhật thông tin đặt phòng thành công.",
                    "booking", updated));
        } catch (java.time.format.DateTimeParseException | IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "message", e.getMessage()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    // FR-46 & Quản trị: Hoàn tất đơn đặt phòng sau ngày trả phòng
    @PutMapping("/{bookingId}/complete")
    public ResponseEntity<Map<String, Object>> completeBooking(
            @PathVariable String bookingId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập."));
        }
        if (!accessControl.isAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message", "Chỉ quản trị viên mới có quyền hoàn tất đơn."));
        }
        boolean completed = bookingService.completeBooking(bookingId);
        return completed ? ResponseEntity.ok(Map.of("success", true, "message", "Đơn lưu trú đã hoàn tất."))
                : ResponseEntity.badRequest().body(
                        Map.of("success", false, "message", "Chỉ có thể hoàn tất đơn đã xác nhận sau ngày trả phòng."));
    }

    // FR-37 & FR-84: Xuất dữ liệu biên lai / voucher (chủ đơn hoặc Staff/Admin)
    @GetMapping("/{identifier}/voucher")
    public ResponseEntity<?> getBookingVoucher(
            @PathVariable String identifier,
            @RequestParam(value = "email", required = false) String guestEmail,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Booking booking = findBookingByIdentifier(identifier);
        if (booking == null)
            return ResponseEntity.notFound().build();

        ResponseEntity<?> authError = verifyReadAccess(booking, identifier, guestEmail, authorization);
        if (authError != null) {
            return authError;
        }

        Map<String, Object> voucher = new HashMap<>();
        voucher.put("voucherNumber", "VCH-" + booking.getBookingId());
        voucher.put("bookingId", booking.getBookingId());
        voucher.put("guestName", booking.getGuestName());
        voucher.put("guestEmail", booking.getGuestEmail());
        voucher.put("guestPhone", booking.getGuestPhone());
        voucher.put("hotelName", booking.getHotelName());
        voucher.put("roomType", booking.getRoomType());
        voucher.put("roomCount", booking.getRoomCount() != null ? booking.getRoomCount() : 1);
        voucher.put("checkIn", booking.getCheckIn());
        voucher.put("checkOut", booking.getCheckOut());
        voucher.put("addonsFee", booking.getAddonsFee() != null ? booking.getAddonsFee() : 0L);
        voucher.put("discountAmount", booking.getDiscountAmount() != null ? booking.getDiscountAmount() : 0L);
        voucher.put("totalPrice", booking.getTotalPrice());
        voucher.put("paymentMethod", booking.getPaymentMethod());
        voucher.put("paymentStatus", booking.getPaymentStatus());
        voucher.put("status", booking.getStatus());
        voucher.put("terms",
                "Quý khách vui lòng xuất trình CMND/CCCD và mã voucher này khi làm thủ tục check-in tại quầy lễ tân.");

        return ResponseEntity.ok(voucher);
    }

    private Booking findBookingByIdentifier(String identifier) {
        try {
            Long numericId = Long.parseLong(identifier);
            return bookingService.getBookingById(numericId);
        } catch (NoSuchElementException ex) {
            return null;
        } catch (NumberFormatException e) {
            return bookingService.getBookingById(identifier);
        }
    }

    private boolean isNumeric(String value) {
        try {
            Long.parseLong(value);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private boolean isOwnerOrStaff(User caller, Booking booking) {
        if (accessControl.isStaffOrAdmin(caller)) {
            return true;
        }
        if (booking.getUserId() != null && booking.getUserId().equals(caller.getId())) {
            return true;
        }
        return booking.getUserId() == null
                && caller.getEmail() != null
                && booking.getGuestEmail() != null
                && caller.getEmail().equalsIgnoreCase(booking.getGuestEmail());
    }

    private ResponseEntity<?> verifyReadAccess(Booking booking, String identifier, String guestEmail,
            String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isPresent()) {
            if (isOwnerOrStaff(userOpt.get(), booking)) {
                return null;
            }
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message", "Bạn không có quyền truy cập đơn đặt phòng này."));
        }
        if (!isNumeric(identifier)
                && guestEmail != null
                && booking.getGuestEmail() != null
                && booking.getGuestEmail().equalsIgnoreCase(guestEmail.trim())) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("success", false, "message",
                        "Vui lòng đăng nhập hoặc cung cấp email đặt phòng để xem chi tiết."));
    }
}
