package com.hotelbooking.repository;

import com.hotelbooking.model.StaffNotification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StaffNotificationRepository extends JpaRepository<StaffNotification, Long> {
    List<StaffNotification> findByStaffUserIdOrderByCreatedAtDesc(Long staffUserId);
    long countByStaffUserIdAndReadFalse(Long staffUserId);
    boolean existsByStaffUserIdAndReviewIdAndType(Long staffUserId, Long reviewId, String type);
    Optional<StaffNotification> findByStaffUserIdAndReviewIdAndType(Long staffUserId, Long reviewId, String type);
    List<StaffNotification> findByReviewIdAndType(Long reviewId, String type);
}
