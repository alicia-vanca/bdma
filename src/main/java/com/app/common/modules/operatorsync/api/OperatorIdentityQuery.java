package com.app.common.modules.operatorsync.api;

import java.util.Optional;

/**
 * I4 — read side of Operator identity. Implemented by DCAM-285 ({@link #resolveByFileUserId(String)}
 * by DCAM-284), read by DCAM-263 (Push), DCAM-266, DCAM-267 and the media import path. Callers never
 * read the identity tables directly.
 */
public interface OperatorIdentityQuery {

    Optional<OperatorHead> head(String operatorId);

    /**
     * Empty means BDMA has no such Operator. A tombstoned Operator is still returned, with
     * {@link OperatorStatus#TOMBSTONED}, so Push carries the tombstone to cameras.
     */
    Optional<OperatorPushSnapshot> snapshotForPush(String operatorId);

    /**
     * DCAM-267 holds pending rows of a locked Operator. Reads the same conflict record as
     * {@link OperatorConflictQuery#status(String)}: {@code true} exactly when that state is
     * {@link ConflictState#BLOCKED}.
     */
    boolean isConflictLocked(String operatorId);

    /**
     * Owner of media whose filename carries {@code fileUserId}, for the media import path. Read-only and
     * needs no Admin session. The token is read with {@link OperatorTokens#normalize(String)}. Never guesses
     * the owner from a username.
     *
     * <p>Empty when the token is malformed, reserved ({@link OperatorTokens#isReservedToken(String)}), not
     * mapped to an Operator, or has a known collision (two people claimed it), even while only one
     * Operator row carries it. A disabled or tombstoned Operator is still returned: media keeps its owner.
     *
     * <p>On empty, a new file is stored with no owner, so it can be assigned later; a file that already
     * has an owner keeps it.
     */
    Optional<OperatorOwnerRef> resolveByFileUserId(String fileUserId);
}
