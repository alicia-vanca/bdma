package com.app.common.modules.operatorsync.api;

import java.util.List;

/**
 * Everything DCAM-263 needs to package one Operator for Push.
 *
 * @param profileParentRevs  parents of {@code profileRev} in the profile revision DAG
 * @param ancestorCredRevs   intermediate credential revisions a camera may not hold yet, oldest first, so a
 *                           camera more than one step behind can fast-forward without a false conflict;
 *                           empty when not needed
 */
public record OperatorPushSnapshot(
        String operatorId,
        String fileUserId,
        OperatorProfile profile,
        ProtectedVerifier verifier,
        String profileRev,
        List<String> profileParentRevs,
        CredRevision credRevision,
        List<String> ancestorCredRevs) {

    public OperatorPushSnapshot {
        profileParentRevs = profileParentRevs == null ? List.of() : List.copyOf(profileParentRevs);
        ancestorCredRevs = ancestorCredRevs == null ? List.of() : List.copyOf(ancestorCredRevs);
    }
}
