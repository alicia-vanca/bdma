package com.app.common.modules.operatorsync.api;

/** Why a revision is queued for cameras. */
public enum EnqueueReason {
    ADMIN_EDIT,
    PULLED_FROM_CAMERA,
    CONFLICT_RESOLVED
}
