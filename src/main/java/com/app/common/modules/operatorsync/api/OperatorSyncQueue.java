package com.app.common.modules.operatorsync.api;

/**
 * I3 — queue a new Operator revision for cameras. Implemented by DCAM-266, called by DCAM-285
 * (Admin edit, applied Pull) and by DCAM-291 in the same transaction that commits the resolved revision.
 *
 * <ul>
 * <li>Must run inside the caller's transaction; writes the database only, no camera I/O.</li>
 * <li>Idempotent on ({@code operator_id}, {@code profile_rev}, {@code cred_rev}).</li>
 * <li>Never moves back: accepts only the current head from {@link OperatorIdentityQuery#head(String)};
 * an older revision counts as unchanged. So DCAM-291 first makes {@code rev_resolved} the current
 * {@code cred_rev}, then calls this method in the same transaction; calling it earlier returns
 * {@code unchanged} and cameras never receive the resolved revision.</li>
 * <li>One row per ({@code operator_id}, {@code camera_id}), keyed by {@code user.operator_id}; a newer
 * target supersedes a pending one with a new {@code change_id}.</li>
 * <li>Pairing and unpairing cameras are handled inside DCAM-266, not through this interface.</li>
 * </ul>
 */
public interface OperatorSyncQueue {

    EnqueueResult enqueueRevision(RevisionToPublish revision);
}
