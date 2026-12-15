package com.app.common.modules.operatorsync.api;

/**
 * Published by DCAM-291 after the resolve transaction commits, so the conflict area of DCAM-268 can
 * refresh. Never published inside an open transaction.
 * Delivered on the committing thread, not the JavaFX application thread: UI listeners switch with
 * {@code Platform.runLater}.
 */
public record OperatorConflictResolvedEvent(String operatorId, ResolutionKind resolutionKind) {
}
