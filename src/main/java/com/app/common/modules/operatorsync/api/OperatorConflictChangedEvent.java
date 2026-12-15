package com.app.common.modules.operatorsync.api;

/**
 * Published by DCAM-289 after a commit that locks an Operator or adds a branch to its conflict, so the
 * conflict area of DCAM-268 can refresh. Never published inside an open transaction.
 * Delivered on the committing thread, not the JavaFX application thread: UI listeners switch with
 * {@code Platform.runLater}.
 */
public record OperatorConflictChangedEvent(String operatorId) {
}
