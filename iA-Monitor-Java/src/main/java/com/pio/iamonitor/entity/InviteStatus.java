package com.pio.iamonitor.entity;

/** Values of access.invite.status (varchar + CHECK); constants match the database values exactly. */
public enum InviteStatus {
    pending,
    accepted,
    expired,
    revoked
}
