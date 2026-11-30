package com.hotelbooking.repository;

import com.hotelbooking.model.Promotion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PromotionRepository extends JpaRepository<Promotion, Long> {
    Optional<Promotion> findByCodeIgnoreCase(String code);
    List<Promotion> findByIsActiveTrueOrderByCreatedAtDesc();
    List<Promotion> findAllByOrderByCreatedAtDesc();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Promotion p SET p.usedCount = COALESCE(p.usedCount, 0) + 1 " +
           "WHERE UPPER(p.code) = UPPER(:code) " +
           "AND p.isActive = true " +
           "AND (p.usageLimit IS NULL OR COALESCE(p.usedCount, 0) < p.usageLimit)")
    int incrementUsedCountIfAvailable(@Param("code") String code);
}

