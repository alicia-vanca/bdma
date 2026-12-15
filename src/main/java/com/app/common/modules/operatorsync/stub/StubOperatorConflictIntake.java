package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.ConflictBranch;
import com.app.common.modules.operatorsync.api.IntakeOutcome;
import com.app.common.modules.operatorsync.api.OperatorConflictIntake;
import com.app.common.modules.operatorsync.api.OperatorSyncNotAvailableException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Temporary stub so DCAM-267 can wire against I2 before DCAM-289 lands; registered by
 * {@link OperatorSyncStubConfiguration} and removed by DCAM-289.
 * It already enforces the caller's transaction ({@code MANDATORY}) so a missing transaction
 * fails now rather than after the real implementation arrives.
 */
public class StubOperatorConflictIntake implements OperatorConflictIntake {

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IntakeOutcome recordBranch(ConflictBranch branch) {
        throw new OperatorSyncNotAvailableException("Operator conflict intake is not available until DCAM-289");
    }
}
