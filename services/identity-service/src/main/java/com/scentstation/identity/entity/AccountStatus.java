package com.scentstation.identity.entity;

public enum AccountStatus {
    PENDING_APPROVAL,
    ACTIVE,
    UNASSIGNED,
    LOCKED,
    DISABLED;

    public static AccountStatus from(boolean active, boolean locked, boolean pendingApproval, boolean unassigned) {
        if (locked) return LOCKED;
        if (pendingApproval) return PENDING_APPROVAL;
        if (!active) return DISABLED;
        return unassigned ? UNASSIGNED : ACTIVE;
    }
}
