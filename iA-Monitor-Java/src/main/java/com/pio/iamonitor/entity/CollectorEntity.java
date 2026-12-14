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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(schema = "core", name = "collector")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CollectorEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "collector_id", nullable = false, updatable = false)
    private UUID collectorId;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "server_id", nullable = false, updatable = false)
    private UUID serverId;

    @Column(name = "collector_version", length = 30)
    private String collectorVersion;

    @Column(name = "registration_code_hash")
    private byte[] registrationCodeHash;

    @Column(name = "registration_expires_at")
    private Instant registrationExpiresAt;

    @Column(name = "token_hash")
    private byte[] tokenHash;

    @Column(name = "previous_token_hash")
    private byte[] previousTokenHash;

    @Column(name = "previous_token_valid_until")
    private Instant previousTokenValidUntil;

    @Column(name = "token_issued_at")
    private Instant tokenIssuedAt;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "status", nullable = false)
    private CollectorStatus status;

    @Column(name = "applied_config_version")
    private Integer appliedConfigVersion;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    public static CollectorEntity pending(UUID tenantId, UUID serverId, byte[] registrationCodeHash,
                                          Instant registrationExpiresAt) {
        CollectorEntity collector = new CollectorEntity();
        collector.tenantId = Objects.requireNonNull(tenantId);
        collector.serverId = Objects.requireNonNull(serverId);
        collector.registrationCodeHash = Objects.requireNonNull(registrationCodeHash);
        collector.registrationExpiresAt = Objects.requireNonNull(registrationExpiresAt);
        collector.status = CollectorStatus.pending;
        return collector;
    }

    public boolean isRegistrationCodeUsable(Instant now) {
        return status == CollectorStatus.pending && registrationCodeHash != null
            && registrationExpiresAt != null && registrationExpiresAt.isAfter(now);
    }

    // The registration code is single use: clearing it here is what makes a second exchange fail
    public void activate(byte[] newTokenHash, Instant issuedAt) {
        if (status != CollectorStatus.pending) {
            throw new IllegalStateException("Only a pending collector can be activated");
        }
        this.tokenHash = Objects.requireNonNull(newTokenHash);
        this.tokenIssuedAt = Objects.requireNonNull(issuedAt);
        this.registrationCodeHash = null;
        this.registrationExpiresAt = null;
        this.status = CollectorStatus.active;
    }

    public void rotateToken(byte[] newTokenHash, Instant issuedAt, Instant previousTokenValidUntil) {
        if (status != CollectorStatus.active) {
            throw new IllegalStateException("Only an active collector can rotate its token");
        }
        this.previousTokenHash = this.tokenHash;
        this.previousTokenValidUntil = Objects.requireNonNull(previousTokenValidUntil);
        this.tokenHash = Objects.requireNonNull(newTokenHash);
        this.tokenIssuedAt = Objects.requireNonNull(issuedAt);
    }

    public void revoke() {
        this.status = CollectorStatus.revoked;
        this.registrationCodeHash = null;
        this.registrationExpiresAt = null;
        this.previousTokenHash = null;
        this.previousTokenValidUntil = null;
    }

    public void recordSeen(String collectorVersion, Instant seenAt) {
        this.collectorVersion = collectorVersion;
        this.lastSeenAt = Objects.requireNonNull(seenAt);
    }

    public void recordAppliedConfigVersion(Integer configVersion) {
        this.appliedConfigVersion = configVersion;
    }
}
