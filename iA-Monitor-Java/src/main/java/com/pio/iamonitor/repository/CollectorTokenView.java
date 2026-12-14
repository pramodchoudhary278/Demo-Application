package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.TenantStatus;

import java.util.UUID;

/** One row of {@code core.collector_for_token(bytea)}: the collector, its server and client, and their statuses. */
public interface CollectorTokenView {

    UUID getCollectorId();

    UUID getServerId();

    UUID getTenantId();

    TenantStatus getServerStatus();

    TenantStatus getTenantStatus();
}
