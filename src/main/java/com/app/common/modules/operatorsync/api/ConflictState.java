package com.app.common.modules.operatorsync.api;

/** Password-conflict state of one Operator, from its latest conflict episode. */
public enum ConflictState {
    /** No conflict episode has ever been recorded. */
    NONE,
    /** Interactive login is blocked until the conflict is resolved. */
    BLOCKED,
    /** The latest episode was resolved in BDMA; cameras apply the result through the queue. */
    RESOLVED
}
