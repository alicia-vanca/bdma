package com.app.common.modules.operatorsync.api;

/**
 * One active branch head of a conflict, for display only. Never carries a PIN, verifier or hash.
 *
 * @param cameraId           camera serial that reported the branch; {@code null} when the branch is BDMA's own
 * @param originNodeId       camera {@code serial_number} or {@code bdma_host_id} that created the revision
 * @param verifierAvailable  {@code false} while the branch is known only from an ACK and waits for the next Pull
 */
public record ConflictBranchView(String cameraId, String originNodeId, boolean verifierAvailable) {
}
