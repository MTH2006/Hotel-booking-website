package com.hotelbooking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hotelbooking.model.EmailVerificationOtp;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.EmailVerificationOtpRepository;
import com.hotelbooking.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quản lý vòng đời Email OTP: phát hành SecureRandom 6 số, lưu hash HMAC-SHA256,
 * giới hạn 5 lần thử sai, hết hạn sau 5 phút, cooldown gửi lại 60 giây,
 * chống spam theo email & IP và xác thực danh tính bằng challenge token ký HMAC phía server.
 */
@Service
public class EmailVerificationService {

    public static final int OTP_TTL_MINUTES = 5;
    public static final int OTP_TTL_SECONDS = OTP_TTL_MINUTES * 60;
    public static final int RESEND_COOLDOWN_SECONDS = 60;
    public static final int MAX_ATTEMPTS = EmailVerificationOtp.DEFAULT_MAX_ATTEMPTS;
    private static final int MAX_EMAIL_SENDS_PER_WINDOW = 5;
    private static final int MAX_IP_SENDS_PER_WINDOW = 15;
    private static final long RATE_WINDOW_MINUTES = 15;
    private static final long CHALLENGE_TTL_SECONDS = 1800; // 30 minutes

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final String CHALLENGE_HEADER = URL_ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"OTP_CHALLENGE\"}".getBytes(StandardCharsets.UTF_8));

    private final EmailVerificationOtpRepository otpRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final ObjectMapper objectMapper;
    private final byte[] challengeSigningKey;
    private final byte[] otpHmacKey;
    private final Map<String, Deque<Long>> ipSendTimestamps = new ConcurrentHashMap<>();

    public EmailVerificationService(
            EmailVerificationOtpRepository otpRepository,
            UserRepository userRepository,
            EmailService emailService,
            ObjectMapper objectMapper,
            @Value("${APP_AUTH_SECRET:}") String configuredSecret) {
        this.otpRepository = otpRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.objectMapper = objectMapper;

        byte[] baseSecret;
        if (configuredSecret == null || configuredSecret.isBlank()) {
            baseSecret = new byte[32];
            SECURE_RANDOM.nextBytes(baseSecret);
        } else {
            baseSecret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        }
        this.challengeSigningKey = deriveKey(baseSecret, "hestora-otp-challenge-v1");
        this.otpHmacKey = deriveKey(baseSecret, "hestora-otp-hash-v1");
    }

    @Transactional
    public ChallengeIssueResult issueAndSendOtp(User user, String clientIp) {
        LocalDateTime now = LocalDateTime.now();
        enforceSendRateLimits(user.getId(), clientIp, now);

        otpRepository.invalidateAllActiveForUser(user.getId());

        String rawOtp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        String otpHash = hashOtp(user.getId(), normalizedEmail, rawOtp);

        EmailVerificationOtp otpEntity = new EmailVerificationOtp(
                user.getId(),
                otpHash,
                now.plusMinutes(OTP_TTL_MINUTES)
        );
        otpEntity.setCreatedAt(now);
        otpRepository.save(otpEntity);

        emailService.sendVerificationOtpEmail(normalizedEmail, user.getName(), rawOtp, OTP_TTL_MINUTES);
        log.info("Issued 5-minute email verification OTP for userId={}", user.getId());

        String challengeToken = issueChallengeToken(user);
        return new ChallengeIssueResult(challengeToken, maskEmail(normalizedEmail), OTP_TTL_SECONDS, RESEND_COOLDOWN_SECONDS);
    }

    @Transactional
    public ChallengeIssueResult createChallengeForPendingUser(User user) {
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        long cooldownRemaining = computeCooldownRemainingSeconds(user.getId(), LocalDateTime.now());
        String challengeToken = issueChallengeToken(user);
        return new ChallengeIssueResult(
                challengeToken,
                maskEmail(normalizedEmail),
                OTP_TTL_SECONDS,
                (int) Math.max(0, cooldownRemaining)
        );
    }

    @Transactional
    public ResendOutcome resendOtp(String verificationToken, String clientIp) {
        Optional<ChallengeClaims> claimsOpt = validateChallengeToken(verificationToken);
        if (claimsOpt.isEmpty()) {
            return ResendOutcome.failure(400, "Phiên xác thực OTP không hợp lệ hoặc đã hết hạn. Vui lòng đăng ký hoặc đăng nhập lại.", 0);
        }

        ChallengeClaims claims = claimsOpt.get();
        Optional<User> userOpt = userRepository.findById(claims.userId());
        if (userOpt.isEmpty() || !userOpt.get().isActive() || !userOpt.get().getUserUuid().equals(claims.userUuid())) {
            return ResendOutcome.failure(400, "Tài khoản xác thực không tồn tại.", 0);
        }

        User user = userOpt.get();
        if (!user.getEmail().trim().equalsIgnoreCase(claims.email())) {
            return ResendOutcome.failure(400, "Thông tin phiên xác thực không khớp.", 0);
        }
        if (user.isEmailVerified()) {
            return ResendOutcome.failure(400, "Tài khoản này đã được xác thực email trước đó. Bạn có thể đăng nhập ngay.", 0);
        }

        try {
            ChallengeIssueResult issued = issueAndSendOtp(user, clientIp);
            return ResendOutcome.success(issued);
        } catch (OtpRateLimitException ex) {
            return ResendOutcome.failure(429, ex.getMessage(), ex.getRetryAfterSeconds());
        }
    }

    @Transactional
    public VerificationOutcome verifyOtp(String verificationToken, String rawOtp) {
        Optional<ChallengeClaims> claimsOpt = validateChallengeToken(verificationToken);
        if (claimsOpt.isEmpty()) {
            return VerificationOutcome.failure("INVALID_CHALLENGE", "Phiên xác thực OTP không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại để nhận mã mới.", null);
        }

        ChallengeClaims claims = claimsOpt.get();
        Optional<User> userOpt = userRepository.findById(claims.userId());
        if (userOpt.isEmpty() || !userOpt.get().isActive() || !userOpt.get().getUserUuid().equals(claims.userUuid())) {
            return VerificationOutcome.failure("USER_NOT_FOUND", "Không tìm thấy tài khoản cần xác thực.", null);
        }

        User user = userOpt.get();
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        if (!normalizedEmail.equals(claims.email())) {
            return VerificationOutcome.failure("INVALID_CHALLENGE", "Thông tin phiên xác thực không hợp lệ.", null);
        }

        Optional<EmailVerificationOtp> otpOpt = otpRepository.findLatestActiveForUpdate(user.getId());
        if (otpOpt.isEmpty()) {
            if (user.isEmailVerified()) {
                return VerificationOutcome.failure("OTP_ALREADY_USED", "Mã OTP đã được sử dụng hoặc không còn hiệu lực.", 0);
            }
            return VerificationOutcome.failure("OTP_NOT_FOUND", "Không có mã OTP hiệu lực. Vui lòng nhấn Gửi lại mã OTP.", 0);
        }

        EmailVerificationOtp otpRecord = otpOpt.get();
        LocalDateTime now = LocalDateTime.now();

        if (otpRecord.isExpired(now)) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure("OTP_EXPIRED", "Mã OTP đã hết hạn sau 5 phút. Vui lòng nhấn Gửi lại mã mới.", 0);
        }

        if (otpRecord.getAttemptCount() >= otpRecord.getMaxAttempts()) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure("OTP_MAX_ATTEMPTS", "Bạn đã nhập sai quá 5 lần. Mã OTP hiện tại đã bị vô hiệu hóa, vui lòng gửi lại mã mới.", 0);
        }

        String sanitizedOtp = rawOtp != null ? rawOtp.trim() : "";
        if (!sanitizedOtp.matches("^\\d{6}$")) {
            return recordFailedAttempt(otpRecord, "Mã OTP phải gồm đúng 6 chữ số.");
        }

        String expectedHash = otpRecord.getOtpHash();
        String providedHash = hashOtp(user.getId(), normalizedEmail, sanitizedOtp);
        boolean matched = MessageDigest.isEqual(
                providedHash.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8)
        );

        if (!matched) {
            return recordFailedAttempt(otpRecord, "Mã OTP không chính xác.");
        }

        otpRecord.setUsed(true);
        otpRecord.setVerifiedAt(now);
        otpRepository.save(otpRecord);

        user.setEmailVerified(true);
        user.setActive(true);
        userRepository.save(user);
        log.info("Verified email OTP successfully for userId={}", user.getId());

        return VerificationOutcome.success("Xác thực email thành công! Tài khoản đã được kích hoạt.");
    }

    private VerificationOutcome recordFailedAttempt(EmailVerificationOtp otpRecord, String baseMsg) {
        int nextAttempts = otpRecord.getAttemptCount() + 1;
        otpRecord.setAttemptCount(nextAttempts);
        int remaining = Math.max(0, otpRecord.getMaxAttempts() - nextAttempts);
        if (remaining == 0) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure(
                    "OTP_MAX_ATTEMPTS",
                    "Bạn đã nhập sai quá 5 lần cho phép. Mã OTP đã bị vô hiệu hóa, vui lòng yêu cầu mã mới.",
                    0
            );
        }
        otpRepository.save(otpRecord);
        return VerificationOutcome.failure(
                "OTP_INVALID",
                baseMsg + " Còn " + remaining + " lần thử.",
                remaining
        );
    }

    private void enforceSendRateLimits(Long userId, String clientIp, LocalDateTime now) {
        long cooldownRemaining = computeCooldownRemainingSeconds(userId, now);
        if (cooldownRemaining > 0) {
            throw new OtpRateLimitException(
                    "Vui lòng đợi " + cooldownRemaining + " giây trước khi gửi lại mã OTP.",
                    cooldownRemaining
            );
        }

        long recentForEmail = otpRepository.countByUserIdAndCreatedAtAfter(userId, now.minusMinutes(RATE_WINDOW_MINUTES));
        if (recentForEmail >= MAX_EMAIL_SENDS_PER_WINDOW) {
            throw new OtpRateLimitException(
                    "Bạn đã yêu cầu gửi mã OTP quá nhiều lần cho email này. Vui lòng thử lại sau 15 phút.",
                    RATE_WINDOW_MINUTES * 60
            );
        }

        String ipKey = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        long nowMs = System.currentTimeMillis();
        long windowMs = RATE_WINDOW_MINUTES * 60_000L;
        Deque<Long> timestamps = ipSendTimestamps.computeIfAbsent(ipKey, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            long cutoff = nowMs - windowMs;
            while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_IP_SENDS_PER_WINDOW) {
                throw new OtpRateLimitException(
                        "Thiết bị/IP này đã gửi quá nhiều yêu cầu OTP. Vui lòng thử lại sau ít phút.",
                        60
                );
            }
            timestamps.addLast(nowMs);
        }
    }

    private long computeCooldownRemainingSeconds(Long userId, LocalDateTime now) {
        Optional<EmailVerificationOtp> latest = otpRepository.findTopByUserIdOrderByCreatedAtDesc(userId);
        if (latest.isEmpty() || latest.get().getCreatedAt() == null) {
            return 0;
        }
        LocalDateTime nextAllowed = latest.get().getCreatedAt().plusSeconds(RESEND_COOLDOWN_SECONDS);
        if (nextAllowed.isAfter(now)) {
            return Math.max(1, Duration.between(now, nextAllowed).getSeconds());
        }
        return 0;
    }

    public String issueChallengeToken(User user) {
        long now = Instant.now().getEpochSecond();
        ObjectNode claims = objectMapper.createObjectNode()
                .put("typ", "OTP_CHALLENGE")
                .put("iss", "hestora-otp")
                .put("uid", user.getId())
                .put("sub", user.getUserUuid())
                .put("email", user.getEmail().trim().toLowerCase(Locale.ROOT))
                .put("jti", UUID.randomUUID().toString())
                .put("iat", now)
                .put("exp", now + CHALLENGE_TTL_SECONDS);

        try {
            String payload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signed = CHALLENGE_HEADER + "." + payload;
            return signed + "." + URL_ENCODER.encodeToString(hmacSha256(challengeSigningKey, signed.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot issue email verification challenge token", ex);
        }
    }

    public Optional<ChallengeClaims> validateChallengeToken(String token) {
        if (token == null || token.isBlank() || token.length() > 4096) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3 || !CHALLENGE_HEADER.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            String signed = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(challengeSigningKey, signed.getBytes(StandardCharsets.US_ASCII));
            byte[] actualSig = URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return Optional.empty();
            }

            JsonNode claims = objectMapper.readTree(URL_DECODER.decode(parts[1]));
            if (!"OTP_CHALLENGE".equals(claims.path("typ").asText())
                    || !"hestora-otp".equals(claims.path("iss").asText())) {
                return Optional.empty();
            }
            long now = Instant.now().getEpochSecond();
            long exp = claims.path("exp").asLong(-1);
            long uid = claims.path("uid").asLong(-1);
            String sub = claims.path("sub").asText("");
            String email = claims.path("email").asText("").trim().toLowerCase(Locale.ROOT);

            if (uid <= 0 || exp <= now || sub.isBlank() || email.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new ChallengeClaims(uid, sub, email));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    public String hashOtp(Long userId, String normalizedEmail, String otp) {
        String material = userId + ":" + normalizedEmail + ":" + otp;
        byte[] digest = hmacSha256(otpHmacKey, material.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    public static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "***";
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 2) {
            return local.charAt(0) + "***" + domain;
        }
        return local.substring(0, 2) + "***" + domain;
    }

    private static byte[] deriveKey(byte[] master, String purpose) {
        return hmacSha256(master, purpose.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmacSha256(byte[] key, byte[] input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot compute HMAC-SHA256", ex);
        }
    }

    public record ChallengeClaims(long userId, String userUuid, String email) {}

    public record ChallengeIssueResult(
            String verificationToken,
            String maskedEmail,
            int expiresInSeconds,
            int resendCooldownSeconds
    ) {}

    public record VerificationOutcome(
            boolean success,
            String code,
            String message,
            Integer remainingAttempts
    ) {
        public static VerificationOutcome success(String message) {
            return new VerificationOutcome(true, "VERIFIED", message, null);
        }
        public static VerificationOutcome failure(String code, String message, Integer remainingAttempts) {
            return new VerificationOutcome(false, code, message, remainingAttempts);
        }
    }

    public record ResendOutcome(
            boolean success,
            int httpStatus,
            String message,
            ChallengeIssueResult issued,
            long retryAfterSeconds
    ) {
        public static ResendOutcome success(ChallengeIssueResult issued) {
            return new ResendOutcome(true, 200, "Đã gửi lại mã OTP mới tới email của bạn.", issued, 0);
        }
        public static ResendOutcome failure(int httpStatus, String message, long retryAfterSeconds) {
            return new ResendOutcome(false, httpStatus, message, null, retryAfterSeconds);
        }
    }

    public static class OtpRateLimitException extends RuntimeException {
        private final long retryAfterSeconds;

        public OtpRateLimitException(String message, long retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
