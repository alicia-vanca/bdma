package com.app.common.modules.operatorsync.api;

/**
 * @param sourceCameraId camera that already holds this revision (marked applied, not sent back); null if none
 */
public record RevisionToPublish(
        String operatorId,
        String profileRev,
        String credRev,
        EnqueueReason reason,
        String sourceCameraId) {
}
