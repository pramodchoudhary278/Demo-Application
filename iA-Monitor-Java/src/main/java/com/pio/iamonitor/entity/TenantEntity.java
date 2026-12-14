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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(schema = "core", name = "tenant")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "tenant_code", nullable = false, length = 32)
    private String tenantCode;

    @Column(name = "tenant_name", nullable = false, length = 200)
    private String tenantName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "status", nullable = false)
    private TenantStatus status;

    @Column(name = "client_admin_settings_right", nullable = false)
    private boolean clientAdminSettingsRight;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "client_admin_settings_right_changed_by", insertable = false, updatable = false)
    private UUID clientAdminSettingsRightChangedBy;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "client_admin_settings_right_changed_at", insertable = false, updatable = false)
    private Instant clientAdminSettingsRightChangedAt;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static TenantEntity create(String tenantCode, String tenantName) {
        TenantEntity tenant = new TenantEntity();
        tenant.tenantCode = Objects.requireNonNull(tenantCode);
        tenant.tenantName = Objects.requireNonNull(tenantName);
        tenant.status = TenantStatus.active;
        tenant.clientAdminSettingsRight = false;
        tenant.updatedAt = Instant.now();
        return tenant;
    }

    public void rename(String newTenantName) {
        this.tenantName = Objects.requireNonNull(newTenantName);
        this.updatedAt = Instant.now();
    }

    public void changeStatus(TenantStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus);
        this.updatedAt = Instant.now();
    }

    public void changeClientAdminSettingsRight(boolean allowed) {
        this.clientAdminSettingsRight = allowed;
        this.updatedAt = Instant.now();
    }
}
