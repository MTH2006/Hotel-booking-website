package com.hotelbooking.service;

import com.hotelbooking.dto.AuthRequest;
import com.hotelbooking.dto.AuthResponse;
import com.hotelbooking.model.PasswordResetToken;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.PasswordResetTokenRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final long RESET_TOKEN_TTL_MINUTES = 15;

    private final UserRepository userRepository;
    private final AuthTokenService tokens;
    private final PasswordService passwords;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final EmailVerificationService emailVerificationService;

    public AuthService(
            UserRepository userRepository,
            AuthTokenService tokens,
            PasswordService passwords) {
        this(userRepository, tokens, passwords, null, null);
    }

    public AuthService(
            UserRepository userRepository,
            AuthTokenService tokens,
            PasswordService passwords,
            PasswordResetTokenRepository resetTokenRepository) {
        this(userRepository, tokens, passwords, resetTokenRepository, null);
    }

    @Autowired
    public AuthService(
            UserRepository userRepository,
            AuthTokenService tokens,
            PasswordService passwords,
            @Autowired(required = false) PasswordResetTokenRepository resetTokenRepository,
            @Autowired(required = false) EmailVerificationService emailVerificationService) {

        this.userRepository = userRepository;
        this.tokens = tokens;
        this.passwords = passwords;
        this.resetTokenRepository = resetTokenRepository;
        this.emailVerificationService = emailVerificationService;
    }

    @Transactional
    public AuthResponse login(AuthRequest request) {

        if (request == null
                || request.getEmail() == null
                || request.getPassword() == null
                || request.getPassword().isBlank()) {
            return denied();
        }

        String email = request.getEmail()
                .trim()
                .toLowerCase(Locale.ROOT);

        Optional<User> found = userRepository.findByEmail(email);

        if (found.isEmpty()) {
            return denied();
        }

        User user = found.get();

        // FR-82: Chan tai khoan da bi khoa dang nhap
        if (!user.isActive()) {
            return denied();
        }

        if (!passwords.matches(
                request.getPassword(),
                user.getPasswordHash())) {
            return denied();
        }

        if (!user.isEmailVerified()) {
            AuthResponse pending = new AuthResponse(
                    false,
                    null,
                    null,
                    "Tài khoản chưa xác thực email. Vui lòng nhập mã OTP đã gửi tới email của bạn.");
            pending.setVerificationRequired(true);
            pending.setEmailVerified(false);
            pending.setCode("EMAIL_NOT_VERIFIED");
            if (emailVerificationService != null) {
                EmailVerificationService.ChallengeIssueResult challenge =
                        emailVerificationService.createChallengeForPendingUser(user);
                pending.setVerificationToken(challenge.verificationToken());
                pending.setMaskedEmail(challenge.maskedEmail());
                pending.setExpiresInSeconds(challenge.expiresInSeconds());
                pending.setResendCooldownSeconds(challenge.resendCooldownSeconds());
            }
            return pending;
        }

        if (passwords.needsUpgrade(user.getPasswordHash())) {
            user.setPasswordHash(
                    passwords.hash(request.getPassword()));
            userRepository.save(user);
        }

        return granted(user);
    }

    @Transactional
    public AuthResponse register(AuthRequest request) {
        return register(request, null);
    }

    @Transactional
    public AuthResponse register(AuthRequest request, String clientIp) {

        if (request == null
                || request.getEmail() == null
                || request.getPassword() == null
                || request.getPassword().length() < 6) {
            return denied("Vui lòng nhập email hợp lệ và mật khẩu ít nhất 6 ký tự.");
        }

        String email = request.getEmail()
                .trim()
                .toLowerCase(Locale.ROOT);

        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            return denied("Địa chỉ email chưa đúng định dạng.");
        }
        if (userRepository.existsByEmail(email)) {
            return denied("Email này đã có tài khoản. Hãy đăng nhập hoặc chọn Quên mật khẩu.");
        }

        String name = request.getName();

        if (name == null || name.isBlank()) {
            name = email.substring(0, email.indexOf('@'));
        }

        String uuid = "usr_"
                + UUID.randomUUID()
                        .toString()
                        .replace("-", "")
                        .substring(0, 16);

        String phone = (request.getPhone() != null && !request.getPhone().isBlank())
                ? request.getPhone().trim()
                : null;

        User user = new User(
                uuid,
                name.trim(),
                email,
                passwords.hash(request.getPassword()),
                phone,
                "USER");
        user.setEmailVerified(false);

        User savedUser = userRepository.save(user);

        AuthResponse.UserDto dto = new AuthResponse.UserDto(
                savedUser.getUserUuid(),
                savedUser.getName(),
                savedUser.getEmail(),
                savedUser.getRole());

        if (emailVerificationService == null) {
            AuthResponse fallback = new AuthResponse(true, null, dto, "Đăng ký thành công! Vui lòng xác thực email.");
            fallback.setVerificationRequired(true);
            fallback.setEmailVerified(false);
            return fallback;
        }

        EmailVerificationService.ChallengeIssueResult challenge =
                emailVerificationService.issueAndSendOtp(savedUser, clientIp);

        AuthResponse response = new AuthResponse(
                true,
                null,
                dto,
                "Đăng ký thành công! Mã OTP 6 chữ số đã được gửi tới email của bạn.");
        response.setVerificationRequired(true);
        response.setEmailVerified(false);
        response.setVerificationToken(challenge.verificationToken());
        response.setMaskedEmail(challenge.maskedEmail());
        response.setExpiresInSeconds(challenge.expiresInSeconds());
        response.setResendCooldownSeconds(challenge.resendCooldownSeconds());
        return response;
    }

    @Transactional
    public EmailVerificationService.VerificationOutcome verifyEmailOtp(String verificationToken, String otp) {
        return verifyEmailOtp(verificationToken, otp, null);
    }

    @Transactional
    public EmailVerificationService.VerificationOutcome verifyEmailOtp(
            String verificationToken,
            String otp,
            User authenticatedCaller) {
        if (emailVerificationService == null) {
            return EmailVerificationService.VerificationOutcome.failure(
                    503, "SERVICE_UNAVAILABLE", "Dịch vụ xác thực OTP chưa sẵn sàng.", null);
        }
        return emailVerificationService.verifyOtp(verificationToken, otp, authenticatedCaller);
    }

    @Transactional
    public EmailVerificationService.ResendOutcome resendEmailOtp(String verificationToken, String clientIp) {
        return resendEmailOtp(verificationToken, clientIp, null);
    }

    @Transactional
    public EmailVerificationService.ResendOutcome resendEmailOtp(
            String verificationToken,
            String clientIp,
            User authenticatedCaller) {
        if (emailVerificationService == null) {
            return EmailVerificationService.ResendOutcome.failure(503, "Dịch vụ xác thực OTP chưa sẵn sàng.", 0);
        }
        return emailVerificationService.resendOtp(verificationToken, clientIp, authenticatedCaller);
    }

    @Transactional
    public EmailVerificationService.ChallengeIssueResult requestChangePasswordOtp(
            User currentUser,
            String oldPassword,
            String newPassword,
            String clientIp) {
        if (currentUser == null || !currentUser.isActive()) {
            throw new IllegalArgumentException("Tài khoản không hợp lệ.");
        }
        if (oldPassword == null || newPassword == null || newPassword.length() < 6) {
            throw new IllegalArgumentException("Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        if (!passwords.matches(oldPassword, currentUser.getPasswordHash())) {
            throw new IllegalArgumentException("Mật khẩu hiện tại không chính xác.");
        }
        if (emailVerificationService == null) {
            throw new IllegalStateException("Dịch vụ xác thực OTP chưa sẵn sàng.");
        }
        String pendingPasswordHash = passwords.hash(newPassword);
        String requestId = "cp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return emailVerificationService.issuePurposeOtp(
                currentUser,
                EmailVerificationService.PURPOSE_CHANGE_PASSWORD,
                requestId,
                pendingPasswordHash,
                null,
                clientIp
        );
    }

    // FR-6: Lấy thông tin cá nhân hiện tại
    public Optional<User> getCurrentUser(String authorization) {
        return tokens.authenticate(authorization);
    }

    // FR-7: Cập nhật thông tin tài khoản cá nhân
    @Transactional
    public boolean updateProfile(User currentUser, String newName, String newPhone) {
        if (newName != null && !newName.isBlank()) {
            currentUser.setName(newName.trim());
        }
        if (newPhone != null && !newPhone.isBlank()) {
            currentUser.setPhone(newPhone.trim());
        }
        userRepository.save(currentUser);
        return true;
    }

    // FR-8: Đổi mật khẩu
    @Transactional
    public boolean changePassword(User currentUser, String oldPassword, String newPassword) {
        if (oldPassword == null || newPassword == null || newPassword.length() < 6) {
            return false;
        }
        if (!passwords.matches(oldPassword, currentUser.getPasswordHash())) {
            return false;
        }
        currentUser.setPasswordHash(passwords.hash(newPassword));
        userRepository.save(currentUser);
        return true;
    }

    // FR-3: Đăng xuất & thu hồi token hiện tại
    public boolean logout(String authorization) {
        return tokens.revoke(authorization);
    }

    // FR-4: Tạo mã OTP đặt lại mật khẩu an toàn (không tự ý đổi mật khẩu, không trả
    // mật khẩu qua HTTP)
    @Transactional
    public void requestPasswordReset(String email) {
        if (email == null || email.isBlank() || resetTokenRepository == null) {
            return;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        Optional<User> userOpt = userRepository.findByEmail(normalizedEmail);
        if (userOpt.isEmpty() || !userOpt.get().isActive()) {
            return;
        }
        User user = userOpt.get();
        resetTokenRepository.invalidateAllActiveTokensForUser(user.getId());

        String rawOtp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        PasswordResetToken resetToken = new PasswordResetToken(
                user.getId(),
                sha256Hex(rawOtp),
                LocalDateTime.now().plusMinutes(RESET_TOKEN_TTL_MINUTES));
        resetTokenRepository.save(resetToken);

if (emailVerificationService == null) {
    throw new IllegalStateException("Dịch vụ gửi OTP chưa sẵn sàng.");
}

emailVerificationService.sendPasswordResetOtp(
        user,
        rawOtp,
        (int) RESET_TOKEN_TTL_MINUTES
);

log.info("FR-4: Password reset OTP sent for userId={}",
        user.getId());
    }

    // FR-5: Xác thực OTP/Token và đặt lại mật khẩu mới
    @Transactional
    public boolean confirmPasswordReset(String email, String token, String newPassword) {
        if (email == null || email.isBlank()
                || token == null || token.isBlank()
                || newPassword == null || newPassword.length() < 6
                || resetTokenRepository == null) {
            return false;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        Optional<User> userOpt = userRepository.findByEmail(normalizedEmail);
        if (userOpt.isEmpty() || !userOpt.get().isActive()) {
            return false;
        }

        User user = userOpt.get();
        Optional<PasswordResetToken> tokenOpt = resetTokenRepository
                .findTopByUserIdAndUsedFalseOrderByCreatedAtDesc(user.getId());
        if (tokenOpt.isEmpty()) {
            return false;
        }

        PasswordResetToken resetToken = tokenOpt.get();
        if (resetToken.getExpiresAt().isBefore(LocalDateTime.now())) {
            return false;
        }

        String providedHash = sha256Hex(token.trim());
        if (!MessageDigest.isEqual(
                providedHash.getBytes(StandardCharsets.UTF_8),
                resetToken.getTokenHash().getBytes(StandardCharsets.UTF_8))) {
            return false;
        }

        resetToken.setUsed(true);
        resetTokenRepository.save(resetToken);

        user.setPasswordHash(passwords.hash(newPassword));
        userRepository.save(user);
        return true;
    }

    private String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot hash reset token", ex);
        }
    }

    private AuthResponse granted(User user) {

        AuthResponse.UserDto dto = new AuthResponse.UserDto(
                user.getUserUuid(),
                user.getName(),
                user.getEmail(),
                user.getRole());

        return new AuthResponse(
                true,
                tokens.issue(user),
                dto);
    }

    private AuthResponse denied() {
        return new AuthResponse(false, null, null);
    }

    private AuthResponse denied(String message) {
        return new AuthResponse(false, null, null, message);
    }
}
