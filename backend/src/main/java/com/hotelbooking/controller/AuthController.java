package com.hotelbooking.controller;

import com.hotelbooking.dto.AuthRequest;
import com.hotelbooking.dto.AuthResponse;
import com.hotelbooking.model.User;
import com.hotelbooking.service.AuthService;
import com.hotelbooking.service.EmailVerificationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // FR-3 & FR-4: Đăng nhập (chặn tài khoản chưa xác thực email)
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@RequestBody AuthRequest request) {
        AuthResponse response = authService.login(request);
        if (!response.isSuccess()) {
            if (Boolean.TRUE.equals(response.getVerificationRequired())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
            }
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
        }
        return ResponseEntity.ok(response);
    }

    // FR-1 & FR-2: Đăng ký tài khoản mới + gửi Email OTP xác thực (không cấp JWT trước khi xác thực)
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@RequestBody AuthRequest request, HttpServletRequest httpRequest) {
        try {
            AuthResponse response = authService.register(request, resolveClientIp(httpRequest));
            if (!response.isSuccess()) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (EmailVerificationService.OtpRateLimitException ex) {
            AuthResponse rateErr = new AuthResponse(false, null, null, ex.getMessage());
            rateErr.setRetryAfterSeconds(ex.getRetryAfterSeconds());
            rateErr.setCode("OTP_RATE_LIMITED");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(rateErr);
        } catch (IllegalStateException ex) {
            AuthResponse mailErr = new AuthResponse(false, null, null, ex.getMessage());
            mailErr.setCode("EMAIL_DELIVERY_FAILED");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(mailErr);
        }
    }

    // Xác thực OTP (hỗ trợ EMAIL_VERIFICATION, CHANGE_PASSWORD, PAYMENT)
    @PostMapping("/verify-email-otp")
    public ResponseEntity<?> verifyEmailOtp(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String verificationToken = body != null ? body.get("verificationToken") : null;
        String otp = body != null ? body.get("otp") : null;
        User caller = authService.getCurrentUser(authorization).orElse(null);

        EmailVerificationService.VerificationOutcome outcome =
                authService.verifyEmailOtp(verificationToken, otp, caller);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("success", outcome.success());
        res.put("code", outcome.code());
        res.put("message", outcome.message());
        if (outcome.purpose() != null) {
            res.put("purpose", outcome.purpose());
        }
        if (outcome.referenceId() != null) {
            res.put("referenceId", outcome.referenceId());
        }
        if (outcome.otpGrantToken() != null) {
            res.put("otpGrantToken", outcome.otpGrantToken());
        }
        if (outcome.success()) {
            res.put("emailVerified", EmailVerificationService.PURPOSE_EMAIL_VERIFICATION.equals(outcome.purpose()));
            return ResponseEntity.ok(res);
        }
        res.put("emailVerified", false);
        if (outcome.remainingAttempts() != null) {
            res.put("remainingAttempts", outcome.remainingAttempts());
        }
        return ResponseEntity.status(outcome.httpStatus()).body(res);
    }

    // Gửi lại Email OTP (cooldown 60s, rate limit theo email & IP)
    @PostMapping("/resend-email-otp")
    public ResponseEntity<?> resendEmailOtp(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest httpRequest) {
        String verificationToken = body != null ? body.get("verificationToken") : null;
        User caller = authService.getCurrentUser(authorization).orElse(null);
        try {
            EmailVerificationService.ResendOutcome outcome =
                    authService.resendEmailOtp(verificationToken, resolveClientIp(httpRequest), caller);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("success", outcome.success());
            res.put("message", outcome.message());
            if (outcome.success() && outcome.issued() != null) {
                res.put("verificationToken", outcome.issued().verificationToken());
                res.put("maskedEmail", outcome.issued().maskedEmail());
                res.put("purpose", outcome.issued().purpose());
                if (outcome.issued().referenceId() != null) {
                    res.put("referenceId", outcome.issued().referenceId());
                }
                res.put("expiresInSeconds", outcome.issued().expiresInSeconds());
                res.put("resendCooldownSeconds", outcome.issued().resendCooldownSeconds());
                return ResponseEntity.ok(res);
            }
            if (outcome.retryAfterSeconds() > 0) {
                res.put("retryAfterSeconds", outcome.retryAfterSeconds());
            }
            return ResponseEntity.status(outcome.httpStatus()).body(res);
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "code", "EMAIL_DELIVERY_FAILED", "message", ex.getMessage()));
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    // FR-3: Đăng xuất và thu hồi token
    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        authService.logout(authorization);
        return ResponseEntity.ok(Map.of("success", true, "message", "Đăng xuất thành công."));
    }

    // FR-6: Xem thông tin tài khoản cá nhân
    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(@RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = authService.getCurrentUser(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Chưa đăng nhập."));
        }
        User u = user.get();
        return ResponseEntity.ok(Map.of(
                "id", u.getId(),
                "userUuid", u.getUserUuid(),
                "name", u.getName(),
                "email", u.getEmail(),
                "phone", u.getPhone() != null ? u.getPhone() : "",
                "role", u.getRole(),
                "isActive", u.isActive()
        ));
    }

    // FR-7: Cập nhật thông tin tài khoản cá nhân
    @PutMapping("/profile")
    public ResponseEntity<?> updateProfile(
            @RequestBody Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authService.getCurrentUser(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Chưa đăng nhập."));
        }

        String name = body.get("name");
        String phone = body.get("phone");
        boolean ok = authService.updateProfile(userOpt.get(), name, phone);
        return ok ? ResponseEntity.ok(Map.of("success", true, "message", "Cập nhật hồ sơ thành công!"))
                  : ResponseEntity.badRequest().body(Map.of("success", false, "message", "Cập nhật thất bại."));
    }

    // FR-8: Yêu cầu gửi OTP đổi mật khẩu về email đăng ký của tài khoản đang đăng nhập
    @PostMapping("/change-password/request-otp")
    public ResponseEntity<?> requestChangePasswordOtp(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest httpRequest) {
        Optional<User> userOpt = authService.getCurrentUser(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập để đổi mật khẩu."));
        }
        String oldPass = body != null ? body.get("oldPassword") : null;
        String newPass = body != null ? body.get("newPassword") : null;
        try {
            EmailVerificationService.ChallengeIssueResult challenge =
                    authService.requestChangePasswordOtp(userOpt.get(), oldPass, newPass, resolveClientIp(httpRequest));
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("success", true);
            res.put("verificationRequired", true);
            res.put("purpose", challenge.purpose());
            res.put("verificationToken", challenge.verificationToken());
            res.put("maskedEmail", challenge.maskedEmail());
            res.put("expiresInSeconds", challenge.expiresInSeconds());
            res.put("resendCooldownSeconds", challenge.resendCooldownSeconds());
            res.put("message", "Mã OTP xác nhận đổi mật khẩu đã được gửi tới email đăng ký của bạn.");
            return ResponseEntity.ok(res);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", ex.getMessage()));
        } catch (EmailVerificationService.OtpRateLimitException ex) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("success", false, "code", "OTP_RATE_LIMITED",
                            "message", ex.getMessage(), "retryAfterSeconds", ex.getRetryAfterSeconds()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "code", "EMAIL_DELIVERY_FAILED", "message", ex.getMessage()));
        }
    }

    // FR-8: Đổi mật khẩu (bắt buộc xác thực OTP hợp lệ trên Backend)
    @PutMapping("/change-password")
    public ResponseEntity<?> changePassword(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authService.getCurrentUser(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Chưa đăng nhập."));
        }

        String verificationToken = body != null ? body.get("verificationToken") : null;
        String otp = body != null ? body.get("otp") : null;
        if (verificationToken == null || verificationToken.isBlank() || otp == null || otp.isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "success", false,
                    "verificationRequired", true,
                    "code", "OTP_REQUIRED",
                    "message", "Yêu cầu xác thực mã OTP qua email trước khi cập nhật mật khẩu."
            ));
        }

        EmailVerificationService.VerificationOutcome outcome =
                authService.verifyEmailOtp(verificationToken, otp, userOpt.get());
        if (!outcome.success()) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("success", false);
            err.put("code", outcome.code());
            err.put("message", outcome.message());
            if (outcome.remainingAttempts() != null) {
                err.put("remainingAttempts", outcome.remainingAttempts());
            }
            return ResponseEntity.status(outcome.httpStatus()).body(err);
        }
        if (!EmailVerificationService.PURPOSE_CHANGE_PASSWORD.equals(outcome.purpose())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "success", false,
                    "code", "OTP_PURPOSE_MISMATCH",
                    "message", "Mã OTP không đúng mục đích đổi mật khẩu."
            ));
        }
        return ResponseEntity.ok(Map.of("success", true, "message", "Đổi mật khẩu thành công!"));
    }

    // FR-4: Yêu cầu quên mật khẩu (tạo OTP có thời hạn, không lộ mật khẩu / không đổi trực tiếp)
    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody Map<String, String> body) {
        String email = body != null ? body.get("email") : null;
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Vui lòng nhập địa chỉ email."));
        }
        authService.requestPasswordReset(email);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "Nếu email tồn tại trong hệ thống, mã xác nhận đặt lại mật khẩu đã được tạo (hiệu lực 15 phút)."
        ));
    }

    // FR-5: Đặt lại mật khẩu bằng mã xác nhận (OTP/Token)
    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody Map<String, String> body) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Thiếu thông tin đặt lại mật khẩu."));
        }
        String email = body.get("email");
        String token = body.get("token");
        String newPassword = body.get("newPassword");
        boolean ok = authService.confirmPasswordReset(email, token, newPassword);
        if (!ok) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Mã xác nhận không hợp lệ, đã hết hạn hoặc mật khẩu mới chưa đủ 6 ký tự."
            ));
        }
        return ResponseEntity.ok(Map.of("success", true, "message", "Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại."));
    }
}
