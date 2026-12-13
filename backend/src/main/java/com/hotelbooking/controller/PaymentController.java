package com.hotelbooking.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Payment;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.BookingService;
import com.hotelbooking.service.EmailVerificationService;
import com.hotelbooking.service.PaymentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
@CrossOrigin(origins = "*")
public class PaymentController {

    private final PaymentService paymentService;
    private final AccessControlService accessControl;
    private final BookingService bookingService;
    private final EmailVerificationService emailVerificationService;
    private final ObjectMapper objectMapper;

    public PaymentController(PaymentService paymentService, AccessControlService accessControl) {
        this(paymentService, accessControl, null, null, new ObjectMapper());
    }

    public PaymentController(
            PaymentService paymentService,
            AccessControlService accessControl,
            BookingService bookingService) {
        this(paymentService, accessControl, bookingService, null, new ObjectMapper());
    }

    @Autowired
    public PaymentController(
            PaymentService paymentService,
            AccessControlService accessControl,
            @Autowired(required = false) BookingService bookingService,
            @Autowired(required = false) EmailVerificationService emailVerificationService,
            @Autowired(required = false) ObjectMapper objectMapper) {
        this.paymentService = paymentService;
        this.accessControl = accessControl;
        this.bookingService = bookingService;
        this.emailVerificationService = emailVerificationService;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    // Bước 1 Thanh toán trực tuyến: Yêu cầu gửi OTP về email tài khoản đang đăng nhập
    @PostMapping("/request-otp")
    public ResponseEntity<?> requestPaymentOtp(
            @RequestBody(required = false) Map<String, Object> payload,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) {
        Optional<User> callerOpt = accessControl.authenticate(authorization);
        if (callerOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập tài khoản để nhận mã OTP xác nhận thanh toán."));
        }
        if (payload == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Thiếu thông tin thanh toán."));
        }

        String bookingId = strVal(payload.get("bookingId"));
        if (bookingId == null || bookingId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Mã đặt phòng không được để trống."));
        }

        String paymentMethod = strVal(payload.get("paymentMethod"));
        if (paymentMethod == null || paymentMethod.isBlank()) {
            paymentMethod = "VNPAY";
        } else {
            paymentMethod = paymentMethod.trim().toUpperCase();
        }
        Number amountNum = payload.get("amount") instanceof Number ? (Number) payload.get("amount") : null;
        Long requestedAmount = amountNum != null ? amountNum.longValue() : null;
        String cardInfo = firstNonBlank(strVal(payload.get("cardOrBankInfo")), strVal(payload.get("cardInfo")));
        String key = firstNonBlank(idempotencyKey, strVal(payload.get("idempotencyKey")));
        if (key == null || key.isBlank()) {
            key = "pay-" + UUID.randomUUID();
        }

        if (bookingService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "message", "Dịch vụ đặt phòng chưa sẵn sàng."));
        }

        Booking booking = bookingService.getBookingById(bookingId.trim());
        if (booking == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "message", "Không tìm thấy đơn đặt phòng với mã: " + bookingId));
        }

        User caller = callerOpt.get();
        if (!isOwnerOrStaffOrAdmin(booking, caller)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message", "Bạn không có quyền thanh toán cho đơn đặt phòng của người khác."));
        }

        if (Booking.BookingStatus.CANCELLED.equalsIgnoreCase(booking.getStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "message", "Không thể thanh toán cho đơn đặt phòng đã bị hủy."));
        }
        if ("PAID".equalsIgnoreCase(booking.getPaymentStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "message", "Đơn đặt phòng này đã được thanh toán trước đó."));
        }

        Long expectedAmount = booking.getTotalPrice();
        if (expectedAmount == null || expectedAmount < 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "message", "Đơn đặt phòng chưa có tổng tiền hợp lệ."));
        }
        if (requestedAmount != null && !requestedAmount.equals(expectedAmount)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Số tiền thanh toán (" + requestedAmount + ") không khớp với tổng tiền đơn đặt phòng (" + expectedAmount + ")."
            ));
        }

        if (emailVerificationService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "message", "Dịch vụ xác thực OTP chưa sẵn sàng."));
        }

        try {
            Map<String, Object> intent = new LinkedHashMap<>();
            intent.put("bookingId", booking.getBookingId());
            intent.put("paymentMethod", paymentMethod);
            intent.put("amount", expectedAmount);
            intent.put("idempotencyKey", key.trim());
            intent.put("cardMasked", maskCardInfo(cardInfo));
            String intentJson = objectMapper.writeValueAsString(intent);

            String contextDetail = booking.getBookingId() + " (" + String.format("%,d", expectedAmount) + " VNĐ)";
            EmailVerificationService.ChallengeIssueResult challenge = emailVerificationService.issuePurposeOtp(
                    caller,
                    EmailVerificationService.PURPOSE_PAYMENT,
                    booking.getBookingId(),
                    intentJson,
                    contextDetail,
                    resolveClientIp(httpRequest)
            );

            Map<String, Object> res = new LinkedHashMap<>();
            res.put("success", true);
            res.put("verificationRequired", true);
            res.put("purpose", challenge.purpose());
            res.put("verificationToken", challenge.verificationToken());
            res.put("maskedEmail", challenge.maskedEmail());
            res.put("expiresInSeconds", challenge.expiresInSeconds());
            res.put("resendCooldownSeconds", challenge.resendCooldownSeconds());
            res.put("bookingId", booking.getBookingId());
            res.put("amount", expectedAmount);
            res.put("paymentMethod", paymentMethod);
            res.put("idempotencyKey", key.trim());
            res.put("message", "Mã OTP xác nhận thanh toán đã được gửi tới email đăng ký của bạn.");
            return ResponseEntity.ok(res);
        } catch (EmailVerificationService.OtpRateLimitException ex) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("success", false, "code", "OTP_RATE_LIMITED",
                            "message", ex.getMessage(), "retryAfterSeconds", ex.getRetryAfterSeconds()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "code", "EMAIL_DELIVERY_FAILED", "message", ex.getMessage()));
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "message", "Không thể khởi tạo yêu cầu OTP thanh toán."));
        }
    }

    // FR-38, 39, 40, 41, FR-TECH-10: Khởi tạo và xử lý thanh toán (bắt buộc xác thực OTP + Auth/Ownership + Idempotency-Key)
    @PostMapping("/process")
    public ResponseEntity<?> processPayment(
            @RequestBody Map<String, Object> payload,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        if (payload == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Thiếu thông tin thanh toán."));
        }

        String bookingId = strVal(payload.get("bookingId"));
        String paymentMethod = strVal(payload.get("paymentMethod"));
        Number amountNum = payload.get("amount") instanceof Number ? (Number) payload.get("amount") : null;
        Long amount = amountNum != null ? amountNum.longValue() : null;
        String cardInfo = firstNonBlank(strVal(payload.get("cardOrBankInfo")), strVal(payload.get("cardInfo")));
        String guestEmail = firstNonBlank(strVal(payload.get("guestEmail")), strVal(payload.get("email")));
        String key = firstNonBlank(idempotencyKey, strVal(payload.get("idempotencyKey")));
        String otpGrantToken = strVal(payload.get("otpGrantToken"));
        String verificationToken = strVal(payload.get("verificationToken"));
        String otp = strVal(payload.get("otp"));

        if (bookingId == null || bookingId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Mã đặt phòng không được để trống."));
        }
        String trimmedBookingId = bookingId.trim();

        Optional<User> callerOpt = accessControl.authenticate(authorization);
        if (bookingService != null) {
            Booking booking = bookingService.getBookingById(trimmedBookingId);
            if (booking == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("success", false, "message", "Không tìm thấy đơn đặt phòng với mã: " + bookingId));
            }
            ResponseEntity<?> authErr = verifyBookingPaymentAccess(booking, guestEmail, authorization);
            if (authErr != null) {
                return authErr;
            }
        } else if (callerOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập để thực hiện thanh toán."));
        }

        // Idempotent retry short-circuit: return existing transaction without consuming OTP again
        Optional<Payment> existingPayment = paymentService.findExistingByIdempotencyKey(key, trimmedBookingId);
        if (existingPayment.isPresent()) {
            Payment existing = existingPayment.get();
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "SUCCESS".equalsIgnoreCase(existing.getStatus())
                            ? "Thanh toán thành công!"
                            : "Đã ghi nhận phương thức thanh toán tại khách sạn.",
                    "payment", existing
            ));
        }

        if (emailVerificationService != null) {
            if (callerOpt.isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                        "success", false,
                        "message", "Vui lòng đăng nhập tài khoản để xác thực OTP và thanh toán."
                ));
            }
            User caller = callerOpt.get();

            EmailVerificationService.PaymentGrantResult grantResult;
            if (otpGrantToken != null && !otpGrantToken.isBlank()) {
                grantResult = emailVerificationService.consumePaymentGrant(otpGrantToken, caller, trimmedBookingId);
            } else if (verificationToken != null && !verificationToken.isBlank() && otp != null && !otp.isBlank()) {
                grantResult = emailVerificationService.verifyAndConsumePaymentOtp(verificationToken, otp, caller, trimmedBookingId);
            } else {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                        "success", false,
                        "verificationRequired", true,
                        "code", "OTP_REQUIRED",
                        "message", "Vui lòng xác thực mã OTP qua email trước khi hoàn tất thanh toán."
                ));
            }

            if (!grantResult.success()) {
                return ResponseEntity.status(grantResult.httpStatus()).body(Map.of(
                        "success", false,
                        "code", grantResult.code(),
                        "message", grantResult.message()
                ));
            }

            // Use server-bound intent metadata when present so client cannot tamper amount/method post-OTP
            if (grantResult.payloadData() != null && !grantResult.payloadData().isBlank()) {
                try {
                    JsonNode intent = objectMapper.readTree(grantResult.payloadData());
                    if (intent.hasNonNull("paymentMethod") && (paymentMethod == null || paymentMethod.isBlank())) {
                        paymentMethod = intent.get("paymentMethod").asText();
                    }
                    if (intent.hasNonNull("amount") && amount == null) {
                        amount = intent.get("amount").asLong();
                    }
                    if (intent.hasNonNull("idempotencyKey") && (key == null || key.isBlank())) {
                        key = intent.get("idempotencyKey").asText();
                    }
                } catch (Exception ignored) {
                    // Fallback to validated request fields
                }
            }
        }

        try {
            Payment payment = paymentService.processPayment(trimmedBookingId, paymentMethod, amount, cardInfo, key);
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

    private boolean isOwnerOrStaffOrAdmin(Booking booking, User caller) {
        boolean isOwner = (booking.getUserId() != null && booking.getUserId().equals(caller.getId()))
                || (booking.getUserId() == null && caller.getEmail() != null && booking.getGuestEmail() != null
                && caller.getEmail().equalsIgnoreCase(booking.getGuestEmail()));
        return isOwner || accessControl.isStaffOrAdmin(caller);
    }

    private ResponseEntity<?> verifyBookingPaymentAccess(Booking booking, String guestEmail, String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isPresent()) {
            User caller = userOpt.get();
            if (isOwnerOrStaffOrAdmin(booking, caller)) {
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

    private String resolveClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private String strVal(Object val) {
        return val != null ? String.valueOf(val) : null;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return null;
    }

    private String maskCardInfo(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String digits = raw.replaceAll("\\s+", "");
        if (digits.length() <= 4) return "****";
        return "****" + digits.substring(digits.length() - 4);
    }
}
