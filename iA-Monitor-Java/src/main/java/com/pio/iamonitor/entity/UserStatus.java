package com.pio.iamonitor.entity;

/** Values of access.hub_user.status (varchar + CHECK); constants match the database values exactly. */
public enum UserStatus {
    invited,
    active,
    disabled,
    removed
}
