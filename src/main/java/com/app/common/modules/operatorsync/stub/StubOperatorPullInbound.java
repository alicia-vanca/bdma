package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.OperatorPullInbound;
import com.app.common.modules.operatorsync.api.OperatorSyncNotAvailableException;
import com.app.common.modules.operatorsync.api.PullChangeResult;
import com.app.common.modules.operatorsync.api.PulledChange;

import java.util.List;

/**
 * Temporary stub so DCAM-263 can wire against I1 before DCAM-285 lands; registered by
 * {@link OperatorSyncStubConfiguration} and removed by DCAM-285.
 * It never reports success, so no pulled change is acknowledged and lost.
 */
public class StubOperatorPullInbound implements OperatorPullInbound {

    @Override
    public List<PullChangeResult> applyPulledChanges(String cameraId, List<PulledChange> changes) {
        throw new OperatorSyncNotAvailableException("Operator Pull is not available until DCAM-285");
    }
}
