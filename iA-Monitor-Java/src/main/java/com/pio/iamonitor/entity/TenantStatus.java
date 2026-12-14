package com.pio.iamonitor.entity;

/** Values of the PostgreSQL enum type core.tenant_status, used by tenants and servers; constants match the database values exactly. */
public enum TenantStatus {
    active,
    suspended,
    offboarding,
    closed
}
