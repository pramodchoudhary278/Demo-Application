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
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(schema = "access", name = "email_otp")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmailOtpEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "otp_id", nullable = false, updatable = false)
    private UUID otpId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 20, updatable = false)
    private OtpPurpose purpose;

    @Column(name = "code_hash", nullable = false, updatable = false)
    private byte[] codeHash;

    @Column(name = "sent_to", nullable = false, length = 320, updatable = false)
    private String sentTo;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false)
    private Short attempts;

    @Column(name = "used_at")
    private Instant usedAt;

    /**
     * A new code. The caller deletes the user's unused code for the same purpose in the same
     * transaction first, or the insert fails on {@code uk_email_otp_unused}.
     */
    public static EmailOtpEntity issue(UUID userId, OtpPurpose purpose, byte[] codeHash, String sentTo,
                                       Instant expiresAt) {
        EmailOtpEntity otp = new EmailOtpEntity();
        otp.userId = Objects.requireNonNull(userId);
        otp.purpose = Objects.requireNonNull(purpose);
        otp.codeHash = Objects.requireNonNull(codeHash);
        otp.sentTo = Objects.requireNonNull(sentTo);
        otp.expiresAt = Objects.requireNonNull(expiresAt);
        otp.attempts = 0;
        return otp;
    }

    public boolean isUsable(Instant now, int maxAttempts) {
        return usedAt == null && attempts < maxAttempts && expiresAt.isAfter(now);
    }

    public void recordWrongAttempt() {
        if (attempts < Short.MAX_VALUE) {
            this.attempts = (short) (attempts + 1);
        }
    }

    public void markUsed(Instant at) {
        if (usedAt != null) {
            throw new IllegalStateException("A code works only once");
        }
        this.usedAt = Objects.requireNonNull(at);
    }
}
