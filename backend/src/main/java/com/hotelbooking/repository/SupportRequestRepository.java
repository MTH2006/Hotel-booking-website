
package com.hotelbooking.repository;

import com.hotelbooking.model.SupportRequest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

@Repository
public interface SupportRequestRepository
        extends JpaRepository<SupportRequest, Long> {

    // FR-95: Chi tiep nhan yeu cau dang PENDING
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SupportRequest s
            SET s.status = 'IN_PROGRESS'
            WHERE s.id = :requestId
              AND s.status = 'PENDING'
            """)
    int acceptIfPending(
            @Param("requestId") Long requestId
    );

    // FR-95: Chi dong yeu cau dang IN_PROGRESS
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SupportRequest s
            SET s.status = 'RESOLVED',
                s.responseMessage = :responseMessage,
                s.resolvedAt = :resolvedAt
            WHERE s.id = :requestId
              AND s.status = 'IN_PROGRESS'
            """)
    int resolveIfInProgress(
            @Param("requestId") Long requestId,
            @Param("responseMessage") String responseMessage,
            @Param("resolvedAt") LocalDateTime resolvedAt
    );
}
