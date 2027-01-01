package com.sports.repository.audit;

import com.sports.entity.audit.LoginLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface LoginLogRepository extends JpaRepository<LoginLog, Long> {

    List<LoginLog> findTop200ByUserIdAndStatusOrderByCreatedAtDesc(Long userId, String status);

    List<LoginLog> findTop20ByUserIdAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
            Long userId, String status, LocalDateTime since);

    List<LoginLog> findTop50ByStatusAndCreatedAtAfterOrderByCreatedAtDesc(
            String status, LocalDateTime since);

    List<LoginLog> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<LoginLog> findAllByIsAbnormalTrueOrderByCreatedAtDesc(Pageable pageable);

    Optional<LoginLog> findFirstByJtiOrderByCreatedAtDesc(String jti);

    Optional<LoginLog> findFirstByUserIdAndStatusOrderByCreatedAtDesc(Long userId, String status);

    List<LoginLog> findByUserIdAndRevokedFalse(Long userId);

    @Modifying
    @Query("update LoginLog l set l.revoked = true, l.loggedOutAt = :now where l.jti = :jti")
    int revokeByJti(@Param("jti") String jti, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update LoginLog l set l.revoked = true where l.userId = :userId and l.revoked = false")
    int revokeAllByUserId(@Param("userId") Long userId);

    long countByStatusAndCreatedAtAfter(String status, LocalDateTime since);

    long countByUserIdAndStatusAndCreatedAtAfter(Long userId, String status, LocalDateTime since);

    long countByIpAndStatusAndCreatedAtAfter(String ip, String status, LocalDateTime since);
}
