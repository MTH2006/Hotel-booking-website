package com.hotelbooking.controller;

import com.hotelbooking.dto.AuthRequest;
import com.hotelbooking.dto.AuthResponse;
import com.hotelbooking.model.User;
import com.hotelbooking.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    // FR-3 & FR-4: Đăng nhập
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@RequestBody AuthRequest request) {
        AuthResponse response = authService.login(request);
        if (!response.isSuccess()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
        }
        return ResponseEntity.ok(response);
    }

    // FR-1 & FR-2: Đăng ký tài khoản mới
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@RequestBody AuthRequest request) {
        AuthResponse response = authService.register(request);
        if (!response.isSuccess()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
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

    // FR-8: Đổi mật khẩu
    @PutMapping("/change-password")
    public ResponseEntity<?> changePassword(
            @RequestBody Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authService.getCurrentUser(authorization);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Chưa đăng nhập."));
        }

        String oldPass = body.get("oldPassword");
        String newPass = body.get("newPassword");
        boolean ok = authService.changePassword(userOpt.get(), oldPass, newPass);
        return ok ? ResponseEntity.ok(Map.of("success", true, "message", "Đổi mật khẩu thành công!"))
                  : ResponseEntity.badRequest().body(Map.of("success", false, "message", "Mật khẩu cũ không chính xác hoặc mật khẩu mới chưa đủ độ dài (tối thiểu 6 ký tự)."));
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
