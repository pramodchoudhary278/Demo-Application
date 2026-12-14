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
@Table(schema = "core", name = "server")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ServerEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "server_id", nullable = false, updatable = false)
    private UUID serverId;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "os_family", nullable = false)
    private OsFamily osFamily;

    @Column(name = "os_version", length = 20)
    private String osVersion;

    @Column(name = "host_name", length = 255)
    private String hostName;

    @Column(name = "system_name", length = 64)
    private String systemName;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "status", nullable = false)
    private TenantStatus status;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "registered_by", insertable = false, updatable = false)
    private UUID registeredBy;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "registered_at", insertable = false, updatable = false)
    private Instant registeredAt;

    @Generated
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static ServerEntity create(UUID tenantId, String displayName, OsFamily osFamily, String timeZone) {
        ServerEntity server = new ServerEntity();
        server.tenantId = Objects.requireNonNull(tenantId);
        server.displayName = Objects.requireNonNull(displayName);
        server.osFamily = Objects.requireNonNull(osFamily);
        server.timeZone = Objects.requireNonNull(timeZone);
        server.status = TenantStatus.active;
        server.updatedAt = Instant.now();
        return server;
    }

    public void rename(String newDisplayName) {
        this.displayName = Objects.requireNonNull(newDisplayName);
        this.updatedAt = Instant.now();
    }

    public void updateSystemInfo(String osVersion, String hostName, String systemName, String timeZone) {
        this.osVersion = osVersion;
        this.hostName = hostName;
        this.systemName = systemName;
        this.timeZone = Objects.requireNonNull(timeZone);
        this.updatedAt = Instant.now();
    }

    public void changeStatus(TenantStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus);
        this.updatedAt = Instant.now();
    }
}
