package com.pio.iamonitor.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.net.InetAddress;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(schema = "access", name = "refresh_token")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefreshTokenEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "token_id", nullable = false, updatable = false)
    private UUID tokenId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, updatable = false)
    private byte[] tokenHash;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "replaced_by")
    private UUID replacedBy;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 20)
    private TokenEndReason endReason;

    @JdbcTypeCode(SqlTypes.INET)
    @Column(name = "client_ip", updatable = false)
    private InetAddress clientIp;

    @Column(name = "user_agent", length = 500, updatable = false)
    private String userAgent;

    public static RefreshTokenEntity issue(UUID userId, byte[] tokenHash, Instant expiresAt,
                                           InetAddress clientIp, String userAgent) {
        RefreshTokenEntity token = new RefreshTokenEntity();
        token.userId = Objects.requireNonNull(userId);
        token.tokenHash = Objects.requireNonNull(tokenHash);
        token.expiresAt = Objects.requireNonNull(expiresAt);
        token.clientIp = clientIp;
        token.userAgent = userAgent;
        return token;
    }

    public boolean isActive(Instant now) {
        return endedAt == null && expiresAt.isAfter(now);
    }

    public void recordUse(Instant at) {
        this.lastUsedAt = Objects.requireNonNull(at);
    }

    /** Ends this token because {@code successor} replaced it; the successor must already have its ID. */
    public void replaceWith(RefreshTokenEntity successor, Instant at) {
        requireActive();
        this.replacedBy = Objects.requireNonNull(successor.getTokenId());
        this.endedAt = Objects.requireNonNull(at);
        this.endReason = TokenEndReason.replaced;
    }

    public void end(TokenEndReason reason, Instant at) {
        Objects.requireNonNull(reason);
        if (reason == TokenEndReason.replaced) {
            throw new IllegalArgumentException("Use replaceWith to end a token as replaced");
        }
        requireActive();
        this.endedAt = Objects.requireNonNull(at);
        this.endReason = reason;
    }

    private void requireActive() {
        if (endedAt != null) {
            throw new IllegalStateException("The token has already ended");
        }
    }
}
