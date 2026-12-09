package com.hotelbooking.controller;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Payment;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.BookingService;
import com.hotelbooking.service.PaymentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/payments")
@CrossOrigin(origins = "*")
public class PaymentController {

    private final PaymentService paymentService;
    private final AccessControlService accessControl;
    private final BookingService bookingService;

    public PaymentController(PaymentService paymentService, AccessControlService accessControl) {
        this(paymentService, accessControl, null);
    }

    @Autowired
    public PaymentController(
            PaymentService paymentService,
            AccessControlService accessControl,
            @Autowired(required = false) BookingService bookingService) {
        this.paymentService = paymentService;
        this.accessControl = accessControl;
        this.bookingService = bookingService;
    }

    // FR-38, 39, 40, 41, FR-TECH-10: Khởi tạo và xử lý thanh toán (có Auth/Ownership & Idempotency-Key)
    @PostMapping("/process")
    public ResponseEntity<?> processPayment(
            @RequestBody Map<String, Object> payload,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        if (payload == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Thiếu thông tin thanh toán."));
        }

        String bookingId = payload.get("bookingId") != null ? String.valueOf(payload.get("bookingId")) : null;
        String paymentMethod = payload.get("paymentMethod") != null ? String.valueOf(payload.get("paymentMethod")) : null;
        Number amountNum = payload.get("amount") instanceof Number ? (Number) payload.get("amount") : null;
        Long amount = amountNum != null ? amountNum.longValue() : null;
        String cardInfo = payload.get("cardInfo") != null ? String.valueOf(payload.get("cardInfo")) : null;
        String guestEmail = payload.get("guestEmail") != null ? String.valueOf(payload.get("guestEmail")) : null;
        String key = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey
                : (payload.get("idempotencyKey") != null ? String.valueOf(payload.get("idempotencyKey")) : null);

        if (bookingId == null || bookingId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Mã đặt phòng không được để trống."));
        }

        if (bookingService != null) {
            Booking booking = bookingService.getBookingById(bookingId.trim());
            if (booking == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("success", false, "message", "Không tìm thấy đơn đặt phòng với mã: " + bookingId));
            }
            ResponseEntity<?> authErr = verifyBookingPaymentAccess(booking, guestEmail, authorization);
            if (authErr != null) {
                return authErr;
            }
        }

        try {
            Payment payment = paymentService.processPayment(bookingId, paymentMethod, amount, cardInfo, key);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "SUCCESS".equalsIgnoreCase(payment.getStatus())
                            ? "Thanh toán thành công!"
                            : "Đã ghi nhận phương thức thanh toán tại khách sạn.",
                    "payment", payment
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "message", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "message", "Lỗi xử lý thanh toán."));
        }
    }

    // FR-42 & FR-84: Danh sách toàn bộ giao dịch (Chỉ Staff/Admin)
    @GetMapping
    public ResponseEntity<?> getAllPayments(@RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Vui lòng đăng nhập."));
        }
        if (!accessControl.isStaffOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Chỉ nhân viên hoặc quản trị viên mới có quyền xem toàn bộ giao dịch."));
        }
        return ResponseEntity.ok(paymentService.getAllPayments());
    }

    // FR-42 & FR-84: Lấy lịch sử giao dịch của 1 đơn đặt phòng (chủ đơn hoặc Staff/Admin)
    @GetMapping("/booking/{bookingId}")
    public ResponseEntity<?> getPaymentsByBooking(
            @PathVariable String bookingId,
            @RequestParam(value = "email", required = false) String guestEmail,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (bookingService != null) {
            Booking booking = bookingService.getBookingById(bookingId);
            if (booking == null) {
                return ResponseEntity.notFound().build();
            }
            ResponseEntity<?> authErr = verifyBookingPaymentAccess(booking, guestEmail, authorization);
            if (authErr != null) {
                return authErr;
            }
        }
        return ResponseEntity.ok(paymentService.getPaymentsByBookingId(bookingId));
    }

    // FR-43 & FR-84: Xử lý hoàn tiền (Staff/Manager/Admin)
    @PostMapping("/{transactionId}/refund")
    public ResponseEntity<?> refundPayment(
            @PathVariable String transactionId,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Vui lòng đăng nhập."));
        }
        if (!accessControl.isStaffOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Chỉ nhân viên hoặc quản trị viên mới có quyền hoàn tiền."));
        }

        String reason = body != null ? body.get("reason") : "Hoàn tiền cho khách hàng";
        try {
            Payment refunded = paymentService.processRefund(transactionId, reason);
            return ResponseEntity.ok(Map.of("success", true, "message", "Đã xử lý hoàn tiền thành công!", "payment", refunded));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "message", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    // FR-44 & FR-84: Lấy biên lai điện tử (chủ đơn hoặc Staff/Admin)
    @GetMapping("/receipt/{transactionId}")
    public ResponseEntity<?> getReceipt(
            @PathVariable String transactionId,
            @RequestParam(value = "email", required = false) String guestEmail,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        try {
            Map<String, Object> receipt = paymentService.generateReceipt(transactionId);
            String bookingId = (String) receipt.get("bookingId");
            if (bookingService != null && bookingId != null) {
                Booking booking = bookingService.getBookingById(bookingId);
                if (booking != null) {
                    ResponseEntity<?> authErr = verifyBookingPaymentAccess(booking, guestEmail, authorization);
                    if (authErr != null) {
                        return authErr;
                    }
                }
            }
            return ResponseEntity.ok(receipt);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", e.getMessage()));
        }
    }

    private ResponseEntity<?> verifyBookingPaymentAccess(Booking booking, String guestEmail, String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isPresent()) {
            User caller = userOpt.get();
            boolean isOwner = (booking.getUserId() != null && booking.getUserId().equals(caller.getId()))
                    || (booking.getUserId() == null && caller.getEmail() != null && booking.getGuestEmail() != null
                    && caller.getEmail().equalsIgnoreCase(booking.getGuestEmail()));
            if (isOwner || accessControl.isStaffOrAdmin(caller)) {
                return null;
            }
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message", "Bạn không có quyền truy cập thanh toán của đơn đặt phòng khác."));
        }
        if (booking.getUserId() == null
                && guestEmail != null
                && booking.getGuestEmail() != null
                && booking.getGuestEmail().equalsIgnoreCase(guestEmail.trim())) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("success", false, "message", "Vui lòng đăng nhập để thực hiện hoặc xem thanh toán."));
    }
}
