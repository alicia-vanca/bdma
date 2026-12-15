package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.OperatorConflictQuery;
import com.app.common.modules.operatorsync.api.OperatorConflictStatus;

/**
 * Temporary stub so DCAM-268 can wire against the conflict query before DCAM-289 lands; registered by
 * {@link OperatorSyncStubConfiguration} and removed by DCAM-289. Until then no Operator has a conflict.
 */
public class StubOperatorConflictQuery implements OperatorConflictQuery {

    @Override
    public OperatorConflictStatus status(String operatorId) {
        return OperatorConflictStatus.none(operatorId);
    }
}
