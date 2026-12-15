package com.app.common.modules.operatorsync.api;

/**
 * Read side of the password-conflict state. Implemented by DCAM-289, read by the Admin conflict area of
 * DCAM-268. Callers never read the conflict tables directly.
 */
public interface OperatorConflictQuery {

    /**
     * Read only. Returns {@link OperatorConflictStatus#none(String)} when the Operator never had a conflict.
     * Same source as {@link OperatorIdentityQuery#isConflictLocked(String)}, so the two never disagree.
     */
    OperatorConflictStatus status(String operatorId);
}
