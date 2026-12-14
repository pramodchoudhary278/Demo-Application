package com.pio.iamonitor.entity;

/** Values of access.refresh_token.end_reason (varchar + CHECK); constants match the database values exactly. */
public enum TokenEndReason {
    signed_out,
    expired,
    replaced,
    password_changed,
    user_disabled,
    revoked
}
