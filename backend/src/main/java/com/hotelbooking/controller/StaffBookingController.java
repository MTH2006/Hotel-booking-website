package com.hotelbooking.controller;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Payment;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.BookingService;
import com.hotelbooking.service.PaymentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping("/api/staff/bookings")
@CrossOrigin(origins = "*")
public class StaffBookingController {

    private static final Set<String> VALID_STATUSES = Set.of(
            "PENDING", "CONFIRMED", "CHECKED_IN", "COMPLETED", "CHECKED_OUT", "CANCELLED", "REJECTED"
    );

    private final BookingService bookingService;
    private final AccessControlService accessControl;
    private PaymentService paymentService;

    public StaffBookingController(BookingService bookingService, AccessControlService accessControl) {
        this.bookingService = bookingService;
        this.accessControl = accessControl;
    }

    @Autowired(required = false)
    public void setPaymentService(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    private boolean isStaffOrAdmin(String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) return false;
        String role = user.get().getRole();
        return "ADMIN".equalsIgnoreCase(role) || "STAFF".equalsIgnoreCase(role) || "MANAGER".equalsIgnoreCase(role);
    }

    // FR-71: Xem danh sách đơn đặt phòng thuộc phạm vi quản lý
    @GetMapping
    public ResponseEntity<?> getStaffBookings(
            @RequestParam(required = false) Long hotelId,
            @RequestParam(required = false) String status,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Chỉ nhân viên hoặc quản trị viên mới có quyền truy cập."));
        }
        List<Booking> bookings = (hotelId != null || (status != null && !status.isBlank()))
                ? bookingService.searchStaffBookings(null, hotelId, status)
                : bookingService.getAllBookings();
        return ResponseEntity.ok(Map.of("status", "success", "data", bookings));
    }

    // FR-72: Tìm kiếm đơn đặt theo mã đơn, khách hàng, khách sạn hoặc thời gian
    @GetMapping("/search")
    public ResponseEntity<?> searchStaffBookings(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long hotelId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Chỉ nhân viên hoặc quản trị viên mới có quyền truy cập."));
        }
        List<Booking> bookings = bookingService.searchStaffBookings(keyword, hotelId, status);
        if (fromDate != null || toDate != null) {
            bookings = bookings.stream().filter(b -> {
                LocalDate ci = b.getCheckIn();
                LocalDate co = b.getCheckOut();
                if (fromDate != null && co != null && co.isBefore(fromDate)) return false;
                if (toDate != null && ci != null && ci.isAfter(toDate)) return false;
                return true;
            }).toList();
        }
        return ResponseEntity.ok(Map.of("status", "success", "data", bookings));
    }

    // FR-73: Xác nhận đơn đặt phòng theo quy trình nghiệp vụ
    @PatchMapping("/{id}/confirm")
    public ResponseEntity<?> confirmBooking(
            @PathVariable String id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        try {
            Booking b = updateBookingStatus(id, Booking.BookingStatus.CONFIRMED, "Đã xác nhận đơn đặt phòng.");
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã xác nhận đơn đặt phòng thành công!",
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-74: Từ chối yêu cầu đặt phòng và ghi nhận lý do
    @PatchMapping("/{id}/reject")
    public ResponseEntity<?> rejectBooking(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        String reason = body != null ? body.get("reason") : null;
        if (reason == null || reason.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Vui lòng nhập lý do từ chối đơn đặt phòng."));
        }
        try {
            Booking b = updateBookingStatus(id, Booking.BookingStatus.CANCELLED, "Từ chối đặt phòng: " + reason.trim());
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã từ chối đơn đặt phòng và lưu lý do.",
                    "reason", reason.trim(),
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-75: Cập nhật trạng thái đơn theo tiến trình xử lý thực tế
    @PatchMapping("/{id}/status")
    public ResponseEntity<?> updateStatus(
            @PathVariable String id,
            @RequestBody Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        String status = body != null ? body.get("status") : null;
        String reason = body != null ? body.get("reason") : null;
        if (status == null || status.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Trạng thái không được để trống."));
        }
        String normalizedStatus = status.trim().toUpperCase();
        if ("CHECK_OUT".equals(normalizedStatus) || "CHECKED_OUT".equals(normalizedStatus)) {
            normalizedStatus = Booking.BookingStatus.COMPLETED;
        }
        if ("REJECTED".equals(normalizedStatus)) {
            normalizedStatus = Booking.BookingStatus.CANCELLED;
        }
        if (!VALID_STATUSES.contains(normalizedStatus)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Trạng thái không hợp lệ: " + normalizedStatus));
        }
        try {
            Booking b = updateBookingStatus(id, normalizedStatus, reason);
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Cập nhật trạng thái thành công!",
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-76: Xử lý yêu cầu hủy phòng theo chính sách
    @PostMapping("/{id}/cancel")
    public ResponseEntity<?> cancelBooking(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        String reason = body != null && body.get("reason") != null && !body.get("reason").isBlank()
                ? body.get("reason").trim()
                : "Xử lý hủy phòng theo chính sách";
        try {
            Booking b = updateBookingStatus(id, Booking.BookingStatus.CANCELLED, reason);
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã xử lý yêu cầu hủy phòng theo chính sách!",
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-77: Quản lý nhận phòng (Check-in) - chỉ hợp lệ khi đơn đang CONFIRMED
    @PatchMapping("/{id}/check-in")
    public ResponseEntity<?> checkIn(
            @PathVariable String id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        try {
            Booking existing = resolveBooking(id);
            if (existing == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Không tìm thấy đơn đặt phòng."));
            }
            if (!Booking.BookingStatus.CONFIRMED.equalsIgnoreCase(existing.getStatus())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "message", "Chỉ có thể check-in đơn ở trạng thái CONFIRMED (hiện tại: " + existing.getStatus() + ")."));
            }
            String timeStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
            Booking b = updateBookingStatus(id, Booking.BookingStatus.CHECKED_IN, "Check-in lúc " + timeStr);
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Check-in thành công!",
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-78: Quản lý trả phòng (Check-out) - chỉ hợp lệ khi khách đã CHECKED_IN
    @PatchMapping("/{id}/check-out")
    public ResponseEntity<?> checkOut(
            @PathVariable String id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        try {
            Booking existing = resolveBooking(id);
            if (existing == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Không tìm thấy đơn đặt phòng."));
            }
            if (!Booking.BookingStatus.CHECKED_IN.equalsIgnoreCase(existing.getStatus())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "message", "Chỉ có thể check-out đơn đã CHECKED_IN (hiện tại: " + existing.getStatus() + ")."));
            }
            String timeStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
            Booking b = updateBookingStatus(id, Booking.BookingStatus.COMPLETED, "Check-out lúc " + timeStr);
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Check-out thành công!",
                    "booking", b
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    // FR-40: Nhân viên xác nhận thu tiền thanh toán tại quầy khách sạn
    @PostMapping("/{id}/collect-payment")
    public ResponseEntity<?> collectHotelPayment(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isStaffOrAdmin(authorization)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Từ chối truy cập."));
        }
        if (paymentService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Dịch vụ thanh toán chưa sẵn sàng."));
        }
        Booking existing = resolveBooking(id);
        if (existing == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Không tìm thấy đơn đặt phòng."));
        }
        try {
            String method = body != null ? body.get("paymentMethod") : "CASH_ON_ARRIVAL";
            String note = body != null ? body.get("note") : null;
            Payment payment = paymentService.collectPaymentAtHotel(existing.getBookingId(), method, note);
            Booking updated = bookingService.getBookingById(existing.getBookingId());
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã xác nhận thu tiền tại khách sạn thành công!",
                    "payment", payment,
                    "booking", updated
            ));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    private Booking resolveBooking(String id) {
        try {
            return bookingService.getBookingById(Long.parseLong(id));
        } catch (java.util.NoSuchElementException ex) {
            return null;
        } catch (NumberFormatException e) {
            return bookingService.getBookingById(id);
        }
    }

    private Booking updateBookingStatus(String id, String status, String reason) {
        try {
            Long numericId = Long.parseLong(id);
            return bookingService.updateStatus(numericId, status, reason);
        } catch (NumberFormatException e) {
            return bookingService.updateStatusByBookingId(id, status, reason);
        }
    }
}
