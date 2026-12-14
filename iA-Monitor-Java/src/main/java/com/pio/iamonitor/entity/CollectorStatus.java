package com.pio.iamonitor.entity;

/** Values of the PostgreSQL enum type core.collector_status; constants match the database values exactly. */
public enum CollectorStatus {
    pending,
    active,
    revoked
}
