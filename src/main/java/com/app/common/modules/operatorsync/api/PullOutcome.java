package com.app.common.modules.operatorsync.api;

/** Result of applying one pulled change. {@code REJECTED} still counts as processed. */
public enum PullOutcome {
    APPLIED,
    ALREADY_APPLIED,
    STALE_IGNORED,
    CONFLICT_RECORDED,
    REJECTED
}
