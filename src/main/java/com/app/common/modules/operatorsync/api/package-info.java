/**
 * Boundary between Operator identity/conflict handling and the BDMA sync channel/queue
 * (DCAM-283, agreed 2026-12-10).
 *
 * <ul>
 * <li>{@link com.app.common.modules.operatorsync.api.OperatorPullInbound} (I1): implemented by DCAM-285,
 * called by DCAM-263 after a Pull batch passes format checks.</li>
 * <li>{@link com.app.common.modules.operatorsync.api.OperatorConflictIntake} (I2): implemented by DCAM-289,
 * called by DCAM-285 (branch from Pull) and DCAM-267 (branch from a Push ACK).</li>
 * <li>{@link com.app.common.modules.operatorsync.api.OperatorSyncQueue} (I3): implemented by DCAM-266,
 * called by DCAM-285 and by the DCAM-291 conflict resolution, inside the caller's transaction.</li>
 * <li>{@link com.app.common.modules.operatorsync.api.OperatorIdentityQuery} (I4): implemented by
 * {@code operatorsync.identity.OperatorIdentityQueryService} (media owner lookup by DCAM-284, the rest by
 * DCAM-285), read by DCAM-263, DCAM-266, DCAM-267 and the media import path, which
 * also uses {@link com.app.common.modules.operatorsync.api.OperatorTokens}.</li>
 * <li>{@link com.app.common.modules.operatorsync.api.OperatorConflictQuery}: implemented by DCAM-289 and
 * {@link com.app.common.modules.operatorsync.api.OperatorConflictAdminActions}: implemented by DCAM-291,
 * both used by the Admin conflict area of DCAM-268, which refreshes on
 * {@link com.app.common.modules.operatorsync.api.OperatorConflictChangedEvent} and
 * {@link com.app.common.modules.operatorsync.api.OperatorConflictResolvedEvent} (published after commit).</li>
 * </ul>
 *
 * <p>Field names, the revision value type and error codes follow XCFG-CTR-001 as approved at G2;
 * a rename at G2 does not move these boundaries. No type here ever carries a plaintext PIN.
 */
package com.app.common.modules.operatorsync.api;
