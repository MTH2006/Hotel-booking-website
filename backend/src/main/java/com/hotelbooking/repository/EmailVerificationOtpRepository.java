package com.hotelbooking.repository;

import com.hotelbooking.model.EmailVerificationOtp;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface EmailVerificationOtpRepository extends JpaRepository<EmailVerificationOtp, Long> {

    Optional<EmailVerificationOtp> findTopByUserIdAndUsedFalseOrderByCreatedAtDesc(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM EmailVerificationOtp o WHERE o.userId = :userId AND o.used = false ORDER BY o.createdAt DESC LIMIT 1")
    Optional<EmailVerificationOtp> findLatestActiveForUpdate(@Param("userId") Long userId);

    Optional<EmailVerificationOtp> findTopByUserIdOrderByCreatedAtDesc(Long userId);

    long countByUserIdAndCreatedAtAfter(Long userId, LocalDateTime since);

    @Modifying
    @Query("UPDATE EmailVerificationOtp o SET o.used = true WHERE o.userId = :userId AND o.used = false")
    int invalidateAllActiveForUser(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM EmailVerificationOtp o WHERE o.userId = :userId AND o.purpose = :purpose AND o.used = false ORDER BY o.createdAt DESC LIMIT 1")
    Optional<EmailVerificationOtp> findLatestActiveByPurposeForUpdate(
            @Param("userId") Long userId,
            @Param("purpose") String purpose);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM EmailVerificationOtp o WHERE o.id = :id")
    Optional<EmailVerificationOtp> findByIdForUpdate(@Param("id") Long id);

    Optional<EmailVerificationOtp> findTopByUserIdAndPurposeOrderByCreatedAtDesc(Long userId, String purpose);

    Optional<EmailVerificationOtp> findTopByUserIdAndPurposeAndUsedFalseOrderByCreatedAtDesc(Long userId, String purpose);

    long countByUserIdAndPurposeAndCreatedAtAfter(Long userId, String purpose, LocalDateTime since);

    @Modifying
    @Query("UPDATE EmailVerificationOtp o SET o.used = true WHERE o.userId = :userId AND o.purpose = :purpose AND o.used = false")
    int invalidateAllActiveForUserAndPurpose(@Param("userId") Long userId, @Param("purpose") String purpose);
}
