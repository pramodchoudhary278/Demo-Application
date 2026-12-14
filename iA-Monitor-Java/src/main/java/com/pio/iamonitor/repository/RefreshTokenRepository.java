package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.RefreshTokenEntity;
import com.pio.iamonitor.entity.TokenEndReason;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, UUID> {

    Optional<RefreshTokenEntity> findByTokenHash(byte[] tokenHash);

    /** Ends every active refresh token of the user; returns how many were ended. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update RefreshTokenEntity t
        set t.endedAt = :at, t.endReason = :reason
        where t.userId = :userId and t.endedAt is null
        """)
    int endAllActive(UUID userId, TokenEndReason reason, Instant at);
}
