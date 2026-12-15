package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.EnqueueResult;
import com.app.common.modules.operatorsync.api.OperatorSyncQueue;
import com.app.common.modules.operatorsync.api.RevisionToPublish;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Temporary stub so DCAM-285 and DCAM-291 can call I3 before the DCAM-266 queue and its migration
 * {@code V8_2} land; registered by {@link OperatorSyncStubConfiguration} and removed by DCAM-266.
 * It already enforces the caller's transaction ({@code MANDATORY}). It queues nothing, as if no camera
 * were paired, so callers keep working; it does not throw.
 */
public class StubOperatorSyncQueue implements OperatorSyncQueue {

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public EnqueueResult enqueueRevision(RevisionToPublish revision) {
        return new EnqueueResult(0, 0, 0);
    }
}
