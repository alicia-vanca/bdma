package com.app.common.modules.operatorsync.api;

/**
 * @param verifier null when the branch comes from a Push ACK; filled in when a later Pull brings it
 */
public record ConflictBranch(
        String operatorId,
        String cameraId,
        String changeId,
        CredRevision credRevision,
        ProtectedVerifier verifier,
        BranchSource source) {
}
