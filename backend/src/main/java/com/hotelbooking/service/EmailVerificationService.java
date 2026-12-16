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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quản lý vòng đời Email OTP đa mục đích (EMAIL_VERIFICATION, CHANGE_PASSWORD, PAYMENT):
 * phát hành SecureRandom 6 số, lưu hash HMAC-SHA256, giới hạn 5 lần thử sai,
 * hết hạn sau 5 phút, cooldown gửi lại 60 giây, chống spam theo email & IP,
 * gắn chặt OTP với tài khoản, mục đích và yêu cầu nghiệp vụ.
 */
@Service
public class EmailVerificationService {

    public static final String PURPOSE_EMAIL_VERIFICATION = "EMAIL_VERIFICATION";
    public static final String PURPOSE_CHANGE_PASSWORD = "CHANGE_PASSWORD";
    public static final String PURPOSE_PAYMENT = "PAYMENT";

    public static final int OTP_TTL_MINUTES = 5;
    public static final int OTP_TTL_SECONDS = OTP_TTL_MINUTES * 60;
    public static final int RESEND_COOLDOWN_SECONDS = 60;
    public static final int MAX_ATTEMPTS = EmailVerificationOtp.DEFAULT_MAX_ATTEMPTS;
    private static final int MAX_EMAIL_SENDS_PER_WINDOW = 5;
    private static final int MAX_IP_SENDS_PER_WINDOW = 15;
    private static final long RATE_WINDOW_MINUTES = 15;
    private static final long CHALLENGE_TTL_SECONDS = 1800; // 30 minutes
    private static final long ACTION_GRANT_TTL_SECONDS = 300; // 5 minutes

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final String CHALLENGE_HEADER = URL_ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"OTP_CHALLENGE\"}".getBytes(StandardCharsets.UTF_8));
    private static final String GRANT_HEADER = URL_ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"OTP_GRANT\"}".getBytes(StandardCharsets.UTF_8));

    private final EmailVerificationOtpRepository otpRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final ObjectMapper objectMapper;
    private final byte[] challengeSigningKey;
    private final byte[] otpHmacKey;
    private final byte[] grantSigningKey;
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
        this.grantSigningKey = deriveKey(baseSecret, "hestora-otp-grant-v1");
    }

    @Transactional
    public void sendPasswordResetOtp(User user, String otp, int ttlMinutes) {
    emailService.sendPurposeOtpEmail(
            user.getEmail(),
            user.getName(),
            otp,
            ttlMinutes,
            "RESET_PASSWORD",
            null
    );
}
    public ChallengeIssueResult issueAndSendOtp(User user, String clientIp) {
        LocalDateTime now = LocalDateTime.now();
        enforceSendRateLimits(user.getId(), PURPOSE_EMAIL_VERIFICATION, clientIp, now);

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

        String challengeToken = issueChallengeToken(user, PURPOSE_EMAIL_VERIFICATION, null);
        return new ChallengeIssueResult(
                challengeToken,
                maskEmail(normalizedEmail),
                OTP_TTL_SECONDS,
                RESEND_COOLDOWN_SECONDS,
                PURPOSE_EMAIL_VERIFICATION,
                null
        );
    }

    @Transactional
    public ChallengeIssueResult issuePurposeOtp(
            User user,
            String purpose,
            String referenceId,
            String payloadData,
            String emailContextDetail,
            String clientIp) {
        String normalizedPurpose = normalizePurpose(purpose);
        if (PURPOSE_EMAIL_VERIFICATION.equals(normalizedPurpose)) {
            return issueAndSendOtp(user, clientIp);
        }

        LocalDateTime now = LocalDateTime.now();
        enforceSendRateLimits(user.getId(), normalizedPurpose, clientIp, now);

        otpRepository.invalidateAllActiveForUserAndPurpose(user.getId(), normalizedPurpose);

        String rawOtp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        String otpHash = hashScopedOtp(user.getId(), normalizedEmail, normalizedPurpose, referenceId, rawOtp);

        EmailVerificationOtp otpEntity = new EmailVerificationOtp(
                user.getId(),
                otpHash,
                now.plusMinutes(OTP_TTL_MINUTES),
                normalizedPurpose,
                referenceId,
                payloadData
        );
        otpEntity.setCreatedAt(now);
        otpRepository.save(otpEntity);

        emailService.sendPurposeOtpEmail(
                normalizedEmail,
                user.getName(),
                rawOtp,
                OTP_TTL_MINUTES,
                normalizedPurpose,
                emailContextDetail
        );
        log.info("Issued 5-minute OTP for userId={}, purpose={}", user.getId(), normalizedPurpose);

        String challengeToken = issueChallengeToken(user, normalizedPurpose, referenceId);
        return new ChallengeIssueResult(
                challengeToken,
                maskEmail(normalizedEmail),
                OTP_TTL_SECONDS,
                RESEND_COOLDOWN_SECONDS,
                normalizedPurpose,
                referenceId
        );
    }

    @Transactional
    public ChallengeIssueResult createChallengeForPendingUser(User user) {
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        long cooldownRemaining = computeCooldownRemainingSeconds(user.getId(), PURPOSE_EMAIL_VERIFICATION, LocalDateTime.now());
        String challengeToken = issueChallengeToken(user, PURPOSE_EMAIL_VERIFICATION, null);
        return new ChallengeIssueResult(
                challengeToken,
                maskEmail(normalizedEmail),
                OTP_TTL_SECONDS,
                (int) Math.max(0, cooldownRemaining),
                PURPOSE_EMAIL_VERIFICATION,
                null
        );
    }

    @Transactional
    public ResendOutcome resendOtp(String verificationToken, String clientIp) {
        return resendOtp(verificationToken, clientIp, null);
    }

    @Transactional
    public ResendOutcome resendOtp(String verificationToken, String clientIp, User authenticatedCaller) {
        Optional<ChallengeClaims> claimsOpt = validateChallengeToken(verificationToken);
        if (claimsOpt.isEmpty()) {
            return ResendOutcome.failure(400, "Phiên xác thực OTP không hợp lệ hoặc đã hết hạn. Vui lòng thực hiện lại yêu cầu.", 0);
        }

        ChallengeClaims claims = claimsOpt.get();
        String purpose = claims.purpose();
        boolean requiresAuth = !PURPOSE_EMAIL_VERIFICATION.equals(purpose);
        if (requiresAuth) {
            if (authenticatedCaller == null) {
                return ResendOutcome.failure(401, "Vui lòng đăng nhập tài khoản để gửi lại mã OTP.", 0);
            }
            if (!authenticatedCaller.getId().equals(claims.userId())) {
                return ResendOutcome.failure(403, "Phiên OTP không thuộc về tài khoản đang đăng nhập.", 0);
            }
        }

        Optional<User> userOpt = userRepository.findById(claims.userId());
        if (userOpt.isEmpty() || !userOpt.get().isActive() || !userOpt.get().getUserUuid().equals(claims.userUuid())) {
            return ResendOutcome.failure(400, "Tài khoản xác thực không tồn tại.", 0);
        }

        User user = userOpt.get();
        if (!user.getEmail().trim().equalsIgnoreCase(claims.email())) {
            return ResendOutcome.failure(400, "Thông tin phiên xác thực không khớp.", 0);
        }

        if (PURPOSE_EMAIL_VERIFICATION.equals(purpose)) {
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

        Optional<EmailVerificationOtp> previousOpt = otpRepository
                .findTopByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), purpose);
        if (previousOpt.isEmpty() || !Objects.equals(claims.referenceId(), previousOpt.get().getReferenceId())) {
            return ResendOutcome.failure(400, "Không tìm thấy yêu cầu xác thực OTP tương ứng. Vui lòng tạo lại yêu cầu.", 0);
        }

        EmailVerificationOtp previous = previousOpt.get();
        if (previous.getConsumedAt() != null || (previous.isUsed() && previous.getVerifiedAt() != null)) {
            return ResendOutcome.failure(400, "Yêu cầu OTP này đã được hoàn tất trước đó.", 0);
        }

        try {
            String contextDetail = PURPOSE_PAYMENT.equals(purpose) ? claims.referenceId() : null;
            ChallengeIssueResult issued = issuePurposeOtp(
                    user,
                    purpose,
                    claims.referenceId(),
                    previous.getPayloadData(),
                    contextDetail,
                    clientIp
            );
            return ResendOutcome.success(issued);
        } catch (OtpRateLimitException ex) {
            return ResendOutcome.failure(429, ex.getMessage(), ex.getRetryAfterSeconds());
        }
    }

    @Transactional
    public VerificationOutcome verifyOtp(String verificationToken, String rawOtp) {
        return verifyOtp(verificationToken, rawOtp, null);
    }

    @Transactional
    public VerificationOutcome verifyOtp(String verificationToken, String rawOtp, User authenticatedCaller) {
        Optional<ChallengeClaims> claimsOpt = validateChallengeToken(verificationToken);
        if (claimsOpt.isEmpty()) {
            return VerificationOutcome.failure(400, "INVALID_CHALLENGE",
                    "Phiên xác thực OTP không hợp lệ hoặc đã hết hạn. Vui lòng thực hiện lại yêu cầu để nhận mã mới.", null);
        }

        ChallengeClaims claims = claimsOpt.get();
        String purpose = claims.purpose();
        boolean requiresAuth = !PURPOSE_EMAIL_VERIFICATION.equals(purpose);
        if (requiresAuth) {
            if (authenticatedCaller == null) {
                return VerificationOutcome.failure(401, "UNAUTHORIZED",
                        "Vui lòng đăng nhập tài khoản để xác thực mã OTP.", null);
            }
            if (!authenticatedCaller.getId().equals(claims.userId())) {
                return VerificationOutcome.failure(403, "FORBIDDEN",
                        "Phiên OTP không thuộc về tài khoản đang đăng nhập.", null);
            }
        }

        Optional<User> userOpt = userRepository.findById(claims.userId());
        if (userOpt.isEmpty() || !userOpt.get().isActive() || !userOpt.get().getUserUuid().equals(claims.userUuid())) {
            return VerificationOutcome.failure(400, "USER_NOT_FOUND", "Không tìm thấy tài khoản cần xác thực.", null);
        }

        User user = userOpt.get();
        String normalizedEmail = user.getEmail().trim().toLowerCase(Locale.ROOT);
        if (!normalizedEmail.equals(claims.email())) {
            return VerificationOutcome.failure(400, "INVALID_CHALLENGE", "Thông tin phiên xác thực không hợp lệ.", null);
        }

        Optional<EmailVerificationOtp> otpOpt = PURPOSE_EMAIL_VERIFICATION.equals(purpose)
                ? otpRepository.findLatestActiveForUpdate(user.getId())
                : otpRepository.findLatestActiveByPurposeForUpdate(user.getId(), purpose);

        if (otpOpt.isEmpty()) {
            if (PURPOSE_EMAIL_VERIFICATION.equals(purpose) && user.isEmailVerified()) {
                return VerificationOutcome.failure(400, "OTP_ALREADY_USED", "Mã OTP đã được sử dụng hoặc không còn hiệu lực.", 0);
            }
            return VerificationOutcome.failure(400, "OTP_NOT_FOUND", "Không có mã OTP hiệu lực. Vui lòng nhấn Gửi lại mã OTP.", 0);
        }

        EmailVerificationOtp otpRecord = otpOpt.get();
        if (!purpose.equals(normalizePurpose(otpRecord.getPurpose()))
                || !Objects.equals(claims.referenceId(), otpRecord.getReferenceId())) {
            return VerificationOutcome.failure(400, "OTP_CONTEXT_MISMATCH",
                    "Mã OTP không khớp với yêu cầu hoặc mục đích xác thực hiện tại.", null);
        }

        LocalDateTime now = LocalDateTime.now();

        if (otpRecord.isExpired(now)) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure(400, "OTP_EXPIRED",
                    "Mã OTP đã hết hạn sau 5 phút. Vui lòng nhấn Gửi lại mã mới.", 0);
        }

        if (otpRecord.getAttemptCount() >= otpRecord.getMaxAttempts()) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure(429, "OTP_MAX_ATTEMPTS",
                    "Bạn đã nhập sai quá 5 lần. Mã OTP hiện tại đã bị vô hiệu hóa, vui lòng gửi lại mã mới.", 0);
        }

        String sanitizedOtp = rawOtp != null ? rawOtp.trim() : "";
        if (!sanitizedOtp.matches("^\\d{6}$")) {
            return recordFailedAttempt(otpRecord, "Mã OTP phải gồm đúng 6 chữ số.");
        }

        String expectedHash = otpRecord.getOtpHash();
        String providedHash = PURPOSE_EMAIL_VERIFICATION.equals(purpose)
                ? hashOtp(user.getId(), normalizedEmail, sanitizedOtp)
                : hashScopedOtp(user.getId(), normalizedEmail, purpose, otpRecord.getReferenceId(), sanitizedOtp);

        boolean matched = MessageDigest.isEqual(
                providedHash.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8)
        );

        if (!matched) {
            return recordFailedAttempt(otpRecord, "Mã OTP không chính xác.");
        }

        otpRecord.setUsed(true);
        otpRecord.setVerifiedAt(now);

        if (PURPOSE_EMAIL_VERIFICATION.equals(purpose)) {
            otpRecord.setConsumedAt(now);
            otpRepository.save(otpRecord);
            user.setEmailVerified(true);
            user.setActive(true);
            userRepository.save(user);
            log.info("Verified email OTP successfully for userId={}", user.getId());
            return VerificationOutcome.success(
                    PURPOSE_EMAIL_VERIFICATION,
                    null,
                    null,
                    "Xác thực email thành công! Tài khoản đã được kích hoạt."
            );
        }

        if (PURPOSE_CHANGE_PASSWORD.equals(purpose)) {
            String pendingHash = otpRecord.getPayloadData();
            if (pendingHash == null || pendingHash.isBlank()) {
                otpRepository.save(otpRecord);
                return VerificationOutcome.failure(400, "MISSING_PASSWORD_PAYLOAD",
                        "Yêu cầu đổi mật khẩu không còn hợp lệ. Vui lòng thao tác lại.", null);
            }
            otpRecord.setConsumedAt(now);
            otpRepository.save(otpRecord);
            user.setPasswordHash(pendingHash);
            userRepository.save(user);
            log.info("Completed CHANGE_PASSWORD via OTP for userId={}", user.getId());
            return VerificationOutcome.success(
                    PURPOSE_CHANGE_PASSWORD,
                    otpRecord.getReferenceId(),
                    null,
                    "Xác thực OTP thành công! Mật khẩu của bạn đã được cập nhật."
            );
        }

        if (PURPOSE_PAYMENT.equals(purpose)) {
            otpRepository.save(otpRecord);
            String grantToken = issueActionGrantToken(user, otpRecord);
            log.info("Verified PAYMENT OTP for userId={}, bookingId={}", user.getId(), otpRecord.getReferenceId());
            return VerificationOutcome.success(
                    PURPOSE_PAYMENT,
                    otpRecord.getReferenceId(),
                    grantToken,
                    "Xác thực OTP thành công! Đang hoàn tất thanh toán..."
            );
        }

        return VerificationOutcome.failure(400, "UNSUPPORTED_PURPOSE", "Mục đích xác thực OTP không hợp lệ.", null);
    }

    /**
     * Xác minh và tiêu thụ single-use OTP grant token cho giao dịch thanh toán.
     * Đảm bảo chỉ tài khoản sở hữu phiên OTP và đúng mã đơn đặt phòng mới được tiếp tục thanh toán.
     */
    @Transactional
    public PaymentGrantResult consumePaymentGrant(String grantToken, User authenticatedCaller, String expectedBookingId) {
        if (authenticatedCaller == null) {
            return PaymentGrantResult.failure(401, "UNAUTHORIZED", "Vui lòng đăng nhập để xác nhận thanh toán.");
        }
        Optional<ActionGrantClaims> grantOpt = validateActionGrantToken(grantToken);
        if (grantOpt.isEmpty()) {
            return PaymentGrantResult.failure(403, "OTP_INVALID", "Mã xác thực thanh toán OTP không hợp lệ hoặc đã hết hạn.");
        }
        ActionGrantClaims grant = grantOpt.get();
        if (!PURPOSE_PAYMENT.equals(grant.purpose())) {
            return PaymentGrantResult.failure(403, "OTP_PURPOSE_MISMATCH", "Mã xác thực OTP không dành cho thanh toán.");
        }
        if (!authenticatedCaller.getId().equals(grant.userId())) {
            return PaymentGrantResult.failure(403, "FORBIDDEN", "Mã xác thực thanh toán không thuộc về tài khoản đang đăng nhập.");
        }
        if (expectedBookingId != null && !expectedBookingId.trim().equals(grant.referenceId())) {
            return PaymentGrantResult.failure(403, "OTP_BOOKING_MISMATCH", "Mã xác thực OTP không khớp với đơn đặt phòng này.");
        }

        Optional<EmailVerificationOtp> otpOpt = otpRepository.findByIdForUpdate(grant.otpId());
        if (otpOpt.isEmpty()) {
            return PaymentGrantResult.failure(403, "OTP_NOT_FOUND", "Không tìm thấy phiên xác thực OTP thanh toán.");
        }
        EmailVerificationOtp otpRecord = otpOpt.get();
        if (!otpRecord.isUsed() || otpRecord.getVerifiedAt() == null
                || !PURPOSE_PAYMENT.equals(normalizePurpose(otpRecord.getPurpose()))
                || !authenticatedCaller.getId().equals(otpRecord.getUserId())
                || (expectedBookingId != null && !expectedBookingId.trim().equals(otpRecord.getReferenceId()))) {
            return PaymentGrantResult.failure(403, "OTP_INVALID", "Phiên xác thực OTP thanh toán không hợp lệ.");
        }
        if (otpRecord.getConsumedAt() != null) {
            return PaymentGrantResult.failure(409, "OTP_ALREADY_USED", "Mã OTP thanh toán này đã được sử dụng.");
        }

        otpRecord.setConsumedAt(LocalDateTime.now());
        otpRepository.save(otpRecord);
        return PaymentGrantResult.success(otpRecord.getReferenceId(), otpRecord.getPayloadData());
    }

    /**
     * Cho phép xác minh trực tiếp (verificationToken + otp) và tiêu thụ ngay trong một bước
     * khi gọi API thanh toán có kèm OTP trực tiếp.
     */
    @Transactional
    public PaymentGrantResult verifyAndConsumePaymentOtp(
            String verificationToken,
            String rawOtp,
            User authenticatedCaller,
            String expectedBookingId) {
        VerificationOutcome outcome = verifyOtp(verificationToken, rawOtp, authenticatedCaller);
        if (!outcome.success()) {
            return PaymentGrantResult.failure(outcome.httpStatus(), outcome.code(), outcome.message());
        }
        if (!PURPOSE_PAYMENT.equals(outcome.purpose())) {
            return PaymentGrantResult.failure(403, "OTP_PURPOSE_MISMATCH", "Mã OTP không đúng mục đích thanh toán.");
        }
        return consumePaymentGrant(outcome.otpGrantToken(), authenticatedCaller, expectedBookingId);
    }

    private VerificationOutcome recordFailedAttempt(EmailVerificationOtp otpRecord, String baseMsg) {
        int nextAttempts = otpRecord.getAttemptCount() + 1;
        otpRecord.setAttemptCount(nextAttempts);
        int remaining = Math.max(0, otpRecord.getMaxAttempts() - nextAttempts);
        if (remaining == 0) {
            otpRecord.setUsed(true);
            otpRepository.save(otpRecord);
            return VerificationOutcome.failure(
                    429,
                    "OTP_MAX_ATTEMPTS",
                    "Bạn đã nhập sai quá 5 lần cho phép. Mã OTP đã bị vô hiệu hóa, vui lòng yêu cầu mã mới.",
                    0
            );
        }
        otpRepository.save(otpRecord);
        return VerificationOutcome.failure(
                400,
                "OTP_INVALID",
                baseMsg + " Còn " + remaining + " lần thử.",
                remaining
        );
    }

    private void enforceSendRateLimits(Long userId, String purpose, String clientIp, LocalDateTime now) {
        long cooldownRemaining = computeCooldownRemainingSeconds(userId, purpose, now);
        if (cooldownRemaining > 0) {
            throw new OtpRateLimitException(
                    "Vui lòng đợi " + cooldownRemaining + " giây trước khi gửi lại mã OTP.",
                    cooldownRemaining
            );
        }

        long recentForEmail = PURPOSE_EMAIL_VERIFICATION.equals(purpose)
                ? otpRepository.countByUserIdAndCreatedAtAfter(userId, now.minusMinutes(RATE_WINDOW_MINUTES))
                : otpRepository.countByUserIdAndPurposeAndCreatedAtAfter(userId, purpose, now.minusMinutes(RATE_WINDOW_MINUTES));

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

    private long computeCooldownRemainingSeconds(Long userId, String purpose, LocalDateTime now) {
        Optional<EmailVerificationOtp> latest = PURPOSE_EMAIL_VERIFICATION.equals(purpose)
                ? otpRepository.findTopByUserIdOrderByCreatedAtDesc(userId)
                : otpRepository.findTopByUserIdAndPurposeOrderByCreatedAtDesc(userId, purpose);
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
        return issueChallengeToken(user, PURPOSE_EMAIL_VERIFICATION, null);
    }

    public String issueChallengeToken(User user, String purpose, String referenceId) {
        long now = Instant.now().getEpochSecond();
        String normalizedPurpose = normalizePurpose(purpose);
        ObjectNode claims = objectMapper.createObjectNode()
                .put("typ", "OTP_CHALLENGE")
                .put("iss", "hestora-otp")
                .put("uid", user.getId())
                .put("sub", user.getUserUuid())
                .put("email", user.getEmail().trim().toLowerCase(Locale.ROOT))
                .put("purpose", normalizedPurpose)
                .put("jti", UUID.randomUUID().toString())
                .put("iat", now)
                .put("exp", now + CHALLENGE_TTL_SECONDS);
        if (referenceId != null && !referenceId.isBlank()) {
            claims.put("ref", referenceId);
        }

        try {
            String payload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signed = CHALLENGE_HEADER + "." + payload;
            return signed + "." + URL_ENCODER.encodeToString(
                    hmacSha256(challengeSigningKey, signed.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot issue OTP challenge token", ex);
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
            String purpose = normalizePurpose(claims.path("purpose").asText(PURPOSE_EMAIL_VERIFICATION));
            String ref = claims.hasNonNull("ref") ? claims.path("ref").asText(null) : null;

            if (uid <= 0 || exp <= now || sub.isBlank() || email.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new ChallengeClaims(uid, sub, email, purpose, ref));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private String issueActionGrantToken(User user, EmailVerificationOtp otpRecord) {
        long now = Instant.now().getEpochSecond();
        ObjectNode claims = objectMapper.createObjectNode()
                .put("typ", "OTP_GRANT")
                .put("iss", "hestora-otp")
                .put("oid", otpRecord.getId())
                .put("uid", user.getId())
                .put("sub", user.getUserUuid())
                .put("purpose", normalizePurpose(otpRecord.getPurpose()))
                .put("jti", UUID.randomUUID().toString())
                .put("iat", now)
                .put("exp", now + ACTION_GRANT_TTL_SECONDS);
        if (otpRecord.getReferenceId() != null) {
            claims.put("ref", otpRecord.getReferenceId());
        }

        try {
            String payload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signed = GRANT_HEADER + "." + payload;
            return signed + "." + URL_ENCODER.encodeToString(
                    hmacSha256(grantSigningKey, signed.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot issue OTP grant token", ex);
        }
    }

    private Optional<ActionGrantClaims> validateActionGrantToken(String token) {
        if (token == null || token.isBlank() || token.length() > 4096) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3 || !GRANT_HEADER.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            String signed = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(grantSigningKey, signed.getBytes(StandardCharsets.US_ASCII));
            byte[] actualSig = URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return Optional.empty();
            }

            JsonNode claims = objectMapper.readTree(URL_DECODER.decode(parts[1]));
            if (!"OTP_GRANT".equals(claims.path("typ").asText())
                    || !"hestora-otp".equals(claims.path("iss").asText())) {
                return Optional.empty();
            }
            long now = Instant.now().getEpochSecond();
            long exp = claims.path("exp").asLong(-1);
            long oid = claims.path("oid").asLong(-1);
            long uid = claims.path("uid").asLong(-1);
            String sub = claims.path("sub").asText("");
            String purpose = normalizePurpose(claims.path("purpose").asText(""));
            String ref = claims.hasNonNull("ref") ? claims.path("ref").asText(null) : null;

            if (oid <= 0 || uid <= 0 || exp <= now || sub.isBlank() || purpose.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new ActionGrantClaims(oid, uid, sub, purpose, ref));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    public String hashOtp(Long userId, String normalizedEmail, String otp) {
        String material = userId + ":" + normalizedEmail + ":" + otp;
        byte[] digest = hmacSha256(otpHmacKey, material.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    public String hashScopedOtp(Long userId, String normalizedEmail, String purpose, String referenceId, String otp) {
        String ref = referenceId != null ? referenceId : "";
        String material = userId + ":" + normalizedEmail + ":" + normalizePurpose(purpose) + ":" + ref + ":" + otp;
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

    private static String normalizePurpose(String purpose) {
        if (purpose == null || purpose.isBlank()) {
            return PURPOSE_EMAIL_VERIFICATION;
        }
        return purpose.trim().toUpperCase(Locale.ROOT);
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

    public record ChallengeClaims(long userId, String userUuid, String email, String purpose, String referenceId) {}

    public record ActionGrantClaims(long otpId, long userId, String userUuid, String purpose, String referenceId) {}

    public record ChallengeIssueResult(
            String verificationToken,
            String maskedEmail,
            int expiresInSeconds,
            int resendCooldownSeconds,
            String purpose,
            String referenceId
    ) {}

    public record VerificationOutcome(
            boolean success,
            int httpStatus,
            String code,
            String message,
            Integer remainingAttempts,
            String purpose,
            String referenceId,
            String otpGrantToken
    ) {
        public static VerificationOutcome success(
                String purpose,
                String referenceId,
                String otpGrantToken,
                String message) {
            return new VerificationOutcome(true, 200, "VERIFIED", message, null, purpose, referenceId, otpGrantToken);
        }

        public static VerificationOutcome failure(
                int httpStatus,
                String code,
                String message,
                Integer remainingAttempts) {
            return new VerificationOutcome(false, httpStatus, code, message, remainingAttempts, null, null, null);
        }
    }

    public record PaymentGrantResult(
            boolean success,
            int httpStatus,
            String code,
            String message,
            String bookingId,
            String payloadData
    ) {
        public static PaymentGrantResult success(String bookingId, String payloadData) {
            return new PaymentGrantResult(true, 200, "OK", null, bookingId, payloadData);
        }

        public static PaymentGrantResult failure(int httpStatus, String code, String message) {
            return new PaymentGrantResult(false, httpStatus, code, message, null, null);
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
