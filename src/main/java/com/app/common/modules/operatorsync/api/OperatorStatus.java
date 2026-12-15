package com.app.common.modules.operatorsync.api;

/**
 * Operator lifecycle state synced with cameras (XCFG-CTR-004). BDMA has no {@code PROVISIONED} state:
 * an Operator created in BDMA starts {@code ACTIVE}.
 */
public enum OperatorStatus {
    ACTIVE,
    /** Blocks new logins; Admin can set it back to {@code ACTIVE} or to {@code TOMBSTONED}. */
    DISABLED,
    /** Permanent; never returns to {@code ACTIVE}. The account and its media are kept, never hard-deleted. */
    TOMBSTONED
}
