package com.app.common.modules.operatorsync.api;

import java.util.List;

/**
 * One Operator change pulled from a camera that already passed DCAM-263 format checks.
 *
 * @param cameraId    camera {@code serial_number}
 * @param syncProfile always the DCAM profile in 0.3; kept so the signature survives a 1:N model at G2
 * @param profile     set when {@code kind == PROFILE} or {@code TOMBSTONE}
 * @param verifier    set only when {@code kind == CREDENTIAL}
 * @param profileParentRevs parents of {@code profileRev}, so DCAM-285 can tell a fast-forward from a conflict
 */
public record PulledChange(
        String changeId,
        String batchId,
        String cameraId,
        String syncProfile,
        String schemaVersion,
        String operatorId,
        String fileUserId,
        ChangeKind kind,
        OperatorProfile profile,
        ProtectedVerifier verifier,
        String profileRev,
        List<String> profileParentRevs,
        CredRevision credRevision) {

    public PulledChange {
        profileParentRevs = profileParentRevs == null ? List.of() : List.copyOf(profileParentRevs);
    }
}
