package com.app.common.modules.operatorsync.api;

import javafx.stage.Window;

/**
 * Admin actions on a password conflict, opened from the conflict area of DCAM-268. Implemented by DCAM-291,
 * which owns the dialog, the resolve transaction and its audit.
 */
public interface OperatorConflictAdminActions {

    /**
     * Whether the Admin reset flow is approved and installed. DCAM-268 shows the reset button only when this
     * returns {@code true}; the stub returns {@code false} until DCAM-291 lands.
     */
    boolean isAdminResetAvailable();

    /**
     * Opens the Admin password-reset dialog and returns after it closes. Call only on the JavaFX
     * application thread, in an Admin session, while the Operator is {@link ConflictState#BLOCKED} and
     * {@link #isAdminResetAvailable()} is {@code true}.
     *
     * @return {@code true} if the reset was committed; {@code false} if the Admin cancelled
     */
    boolean openAdminReset(Window owner, String operatorId);
}
