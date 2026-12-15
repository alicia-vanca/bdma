package com.app.common.modules.operatorsync.api;

/**
 * I2 — the single intake point for conflicting credential branches. Implemented by DCAM-289,
 * called by DCAM-285 (Pull) and DCAM-267 (Push ACK).
 *
 * <ul>
 * <li>Must run inside the caller's transaction ({@code Propagation.MANDATORY}).</li>
 * <li>Idempotent on ({@code operator_id}, {@code cred_rev}); a repeat returns
 * {@link IntakeOutcome#ALREADY_RECORDED}.</li>
 * <li>Re-compares revisions itself: a late ACK for a branch already merged into the resolved revision
 * returns {@link IntakeOutcome#NOT_A_CONFLICT}, which DCAM-267 treats as {@code ACK_STALE_IGNORED}.</li>
 * </ul>
 */
public interface OperatorConflictIntake {

    IntakeOutcome recordBranch(ConflictBranch branch);
}
