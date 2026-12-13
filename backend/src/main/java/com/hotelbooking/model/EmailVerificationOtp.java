package com.hotelbooking.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Lưu trữ mã OTP xác thực qua email cho nhiều mục đích nghiệp vụ
 * (EMAIL_VERIFICATION, CHANGE_PASSWORD, PAYMENT).
 * Mã OTP luôn được lưu dạng HMAC-SHA256 hash, hiệu lực 5 phút, tối đa 5 lần thử sai.
 */
@Entity
@Table(name = "email_verification_otps")
public class EmailVerificationOtp {

    public static final int DEFAULT_MAX_ATTEMPTS = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "otp_hash", nullable = false, length = 128)
    private String otpHash;

    @Column(name = "purpose", nullable = false, length = 40)
    private String purpose = "EMAIL_VERIFICATION";

    @Column(name = "reference_id", length = 120)
    private String referenceId;

    @Column(name = "payload_data", columnDefinition = "TEXT")
    private String payloadData;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = DEFAULT_MAX_ATTEMPTS;

    @Column(nullable = false)
    private boolean used = false;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(name = "consumed_at")
    private LocalDateTime consumedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public EmailVerificationOtp() {
    }

    public EmailVerificationOtp(Long userId, String otpHash, LocalDateTime expiresAt) {
        this(userId, otpHash, expiresAt, "EMAIL_VERIFICATION", null, null);
    }

    public EmailVerificationOtp(
            Long userId,
            String otpHash,
            LocalDateTime expiresAt,
            String purpose,
            String referenceId,
            String payloadData) {
        this.userId = userId;
        this.otpHash = otpHash;
        this.expiresAt = expiresAt;
        this.purpose = (purpose != null && !purpose.isBlank()) ? purpose : "EMAIL_VERIFICATION";
        this.referenceId = referenceId;
        this.payloadData = payloadData;
        this.attemptCount = 0;
        this.maxAttempts = DEFAULT_MAX_ATTEMPTS;
        this.used = false;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getOtpHash() { return otpHash; }
    public void setOtpHash(String otpHash) { this.otpHash = otpHash; }

    public String getPurpose() { return purpose; }
    public void setPurpose(String purpose) { this.purpose = purpose; }

    public String getReferenceId() { return referenceId; }
    public void setReferenceId(String referenceId) { this.referenceId = referenceId; }

    public String getPayloadData() { return payloadData; }
    public void setPayloadData(String payloadData) { this.payloadData = payloadData; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public int getAttemptCount() { return attemptCount; }
    public void setAttemptCount(int attemptCount) { this.attemptCount = attemptCount; }

    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }

    public boolean isUsed() { return used; }
    public void setUsed(boolean used) { this.used = used; }

    public LocalDateTime getVerifiedAt() { return verifiedAt; }
    public void setVerifiedAt(LocalDateTime verifiedAt) { this.verifiedAt = verifiedAt; }

    public LocalDateTime getConsumedAt() { return consumedAt; }
    public void setConsumedAt(LocalDateTime consumedAt) { this.consumedAt = consumedAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public boolean isExpired(LocalDateTime now) {
        return expiresAt != null && expiresAt.isBefore(now);
    }
}
