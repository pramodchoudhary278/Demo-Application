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
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(schema = "access", name = "hub_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HubUserEntity {

    private static final Set<UserType> CLIENT_USER_TYPES = EnumSet.of(UserType.client_admin, UserType.client_user);

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "user_type", nullable = false, updatable = false)
    private UserType userType;

    @Column(name = "tenant_id", updatable = false)
    private UUID tenantId;

    @Column(name = "email", nullable = false, length = 320)
    private String email;

    @Column(name = "display_name", nullable = false, length = 200)
    private String displayName;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @Column(name = "failed_login_count", nullable = false)
    private Short failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    // The guard trigger also sets this on disable, remove and password change, so it is re-read after every update
    @Generated(event = EventType.UPDATE, writable = true)
    @Column(name = "tokens_valid_after")
    private Instant tokensValidAfter;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private UserStatus status;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "status_changed_at", insertable = false, updatable = false)
    private Instant statusChangedAt;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "status_changed_by", insertable = false, updatable = false)
    private UUID statusChangedBy;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "removed_at", insertable = false, updatable = false)
    private Instant removedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** A new user in status {@code invited}; {@code tenantId} is required for client types and must be null otherwise. */
    public static HubUserEntity invited(UserType userType, UUID tenantId, String email, String displayName) {
        Objects.requireNonNull(userType);
        if (CLIENT_USER_TYPES.contains(userType) != (tenantId != null)) {
            throw new IllegalArgumentException("tenantId is required for client users and empty for Programmers.io users");
        }
        HubUserEntity user = new HubUserEntity();
        user.userType = userType;
        user.tenantId = tenantId;
        user.email = Objects.requireNonNull(email);
        user.displayName = Objects.requireNonNull(displayName);
        user.failedLoginCount = 0;
        user.status = UserStatus.invited;
        return user;
    }

    public boolean isActive() {
        return status == UserStatus.active;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public void activate(String newPasswordHash, Instant at) {
        if (status != UserStatus.invited) {
            throw new IllegalStateException("Only an invited user can be activated");
        }
        changePassword(newPasswordHash, at);
        this.status = UserStatus.active;
    }

    public void changePassword(String newPasswordHash, Instant at) {
        requireNotRemoved();
        this.passwordHash = Objects.requireNonNull(newPasswordHash);
        this.passwordChangedAt = Objects.requireNonNull(at);
        this.failedLoginCount = 0;
        this.lockedUntil = null;
    }

    public void changeDisplayName(String newDisplayName) {
        requireNotRemoved();
        this.displayName = Objects.requireNonNull(newDisplayName);
    }

    /** Counts a wrong password or code; locks sign-in for {@code lockout} once {@code maxFailures} is reached in a row. */
    public void recordFailedLogin(int maxFailures, Duration lockout, Instant now) {
        if (failedLoginCount < Short.MAX_VALUE) {
            this.failedLoginCount = (short) (failedLoginCount + 1);
        }
        if (failedLoginCount >= maxFailures) {
            this.lockedUntil = now.plus(lockout);
        }
    }

    public void recordSuccessfulLogin(Instant now) {
        this.failedLoginCount = 0;
        this.lockedUntil = null;
        this.lastLoginAt = Objects.requireNonNull(now);
    }

    /** Signs the user out everywhere: JWTs issued before {@code at} stop working. */
    public void invalidateTokens(Instant at) {
        this.tokensValidAfter = Objects.requireNonNull(at);
    }

    public void disable() {
        requireNotRemoved();
        this.status = UserStatus.disabled;
    }

    public void enable() {
        if (status != UserStatus.disabled) {
            throw new IllegalStateException("Only a disabled user can be enabled");
        }
        this.status = UserStatus.active;
    }

    // Users are never deleted; removed is final and the row stays for audit
    public void remove() {
        this.status = UserStatus.removed;
    }

    private void requireNotRemoved() {
        if (status == UserStatus.removed) {
            throw new IllegalStateException("A removed user cannot change");
        }
    }
}
