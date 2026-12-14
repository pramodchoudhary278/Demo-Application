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
@Table(schema = "access", name = "invite")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InviteEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "invite_id", nullable = false, updatable = false)
    private UUID inviteId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "user_type", nullable = false, updatable = false)
    private UserType userType;

    @Column(name = "tenant_id", updatable = false)
    private UUID tenantId;

    @Column(name = "email", nullable = false, length = 320, updatable = false)
    private String email;

    @Column(name = "invited_by", nullable = false, updatable = false)
    private UUID invitedBy;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "inviter_user_type", nullable = false, updatable = false)
    private UserType inviterUserType;

    @Column(name = "inviter_tenant_id", updatable = false)
    private UUID inviterTenantId;

    @Generated
    @Column(name = "invited_at", nullable = false, insertable = false, updatable = false)
    private Instant invitedAt;

    @Column(name = "token_hash", nullable = false)
    private byte[] tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private InviteStatus status;

    @Column(name = "resend_count", nullable = false)
    private Short resendCount;

    @Column(name = "last_sent_at", nullable = false)
    private Instant lastSentAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "revoked_by")
    private UUID revokedBy;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "outside_client_domain", nullable = false)
    private boolean outsideClientDomain;

    /** A pending invite for {@code invitee}, sent by {@code inviter}; the database checks who may invite whom. */
    public static InviteEntity pending(HubUserEntity invitee, HubUserEntity inviter, byte[] tokenHash,
                                       Instant expiresAt, boolean outsideClientDomain, Instant sentAt) {
        InviteEntity invite = new InviteEntity();
        invite.userId = Objects.requireNonNull(invitee.getUserId());
        invite.userType = invitee.getUserType();
        invite.tenantId = invitee.getTenantId();
        invite.email = invitee.getEmail();
        invite.invitedBy = Objects.requireNonNull(inviter.getUserId());
        invite.inviterUserType = inviter.getUserType();
        invite.inviterTenantId = inviter.getTenantId();
        invite.tokenHash = Objects.requireNonNull(tokenHash);
        invite.expiresAt = Objects.requireNonNull(expiresAt);
        invite.status = InviteStatus.pending;
        invite.resendCount = 0;
        invite.lastSentAt = Objects.requireNonNull(sentAt);
        invite.outsideClientDomain = outsideClientDomain;
        return invite;
    }

    public boolean isUsable(Instant now) {
        return status == InviteStatus.pending && expiresAt.isAfter(now);
    }

    // Only the hash is stored, so a resend issues a new token and the old link stops working
    public void resend(byte[] newTokenHash, Instant newExpiresAt, Instant sentAt) {
        requirePending();
        this.tokenHash = Objects.requireNonNull(newTokenHash);
        this.expiresAt = Objects.requireNonNull(newExpiresAt);
        this.lastSentAt = Objects.requireNonNull(sentAt);
        this.resendCount = (short) (resendCount + 1);
    }

    public void accept(Instant at) {
        requirePending();
        this.status = InviteStatus.accepted;
        this.acceptedAt = Objects.requireNonNull(at);
    }

    public void revoke(UUID byUserId, Instant at) {
        requirePending();
        this.status = InviteStatus.revoked;
        this.revokedBy = Objects.requireNonNull(byUserId);
        this.revokedAt = Objects.requireNonNull(at);
    }

    public void expire() {
        requirePending();
        this.status = InviteStatus.expired;
    }

    private void requirePending() {
        if (status != InviteStatus.pending) {
            throw new IllegalStateException("Only a pending invite can change");
        }
    }
}
