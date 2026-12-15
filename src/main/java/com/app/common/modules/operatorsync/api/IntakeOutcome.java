package com.app.common.modules.operatorsync.api;

/** Result of {@link OperatorConflictIntake#recordBranch(ConflictBranch)}. */
public enum IntakeOutcome {
    LOCKED,
    ALREADY_RECORDED,
    NOT_A_CONFLICT
}
