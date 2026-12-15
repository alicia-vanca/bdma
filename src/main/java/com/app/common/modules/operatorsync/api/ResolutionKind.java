package com.app.common.modules.operatorsync.api;

/** How a password conflict was resolved in BDMA. */
public enum ResolutionKind {
    /** The Operator proved one of the conflicting passwords. */
    OPERATOR_CHOICE,
    /** An Admin set a new password. */
    ADMIN_RESET
}
