package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.OperatorConflictAdminActions;
import javafx.stage.Window;

/**
 * Temporary stub so DCAM-268 can wire against the Admin reset before DCAM-291 lands; registered by
 * {@link OperatorSyncStubConfiguration} and removed by DCAM-291. It never resets anything.
 */
public class StubOperatorConflictAdminActions implements OperatorConflictAdminActions {

    @Override
    public boolean isAdminResetAvailable() {
        return false;
    }

    @Override
    public boolean openAdminReset(Window owner, String operatorId) {
        return false;
    }
}
