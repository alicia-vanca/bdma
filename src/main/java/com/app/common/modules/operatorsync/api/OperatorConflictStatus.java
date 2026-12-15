package com.app.common.modules.operatorsync.api;

import java.time.Instant;
import java.util.List;

/**
 * Conflict status of one Operator for the Admin conflict area of DCAM-268. Times use the BDMA clock.
 * Field names follow XCFG-CTR-001 as approved at G2.
 *
 * @param state               {@link ConflictState#NONE} when the Operator never had a conflict
 * @param detectedAt          when the latest episode was detected; {@code null} for {@code NONE}
 * @param resolvedAt          when it was resolved; {@code null} unless {@code RESOLVED}
 * @param activeBranches      active branch heads of the latest episode; empty for {@code NONE}
 * @param failedAttempts      failed verification attempts in the latest episode
 * @param maxAttempts         attempts allowed before only an Admin reset can resolve it
 * @param resolutionKind      {@code null} unless {@code RESOLVED}
 * @param resolvedByUsername  Admin who reset the password; {@code null} unless {@link ResolutionKind#ADMIN_RESET}
 */
public record OperatorConflictStatus(
        String operatorId,
        ConflictState state,
        Instant detectedAt,
        Instant resolvedAt,
        List<ConflictBranchView> activeBranches,
        int failedAttempts,
        int maxAttempts,
        ResolutionKind resolutionKind,
        String resolvedByUsername) {

    public OperatorConflictStatus {
        activeBranches = activeBranches == null ? List.of() : List.copyOf(activeBranches);
    }

    public static OperatorConflictStatus none(String operatorId) {
        return new OperatorConflictStatus(operatorId, ConflictState.NONE, null, null, List.of(), 0, 0, null, null);
    }
}
