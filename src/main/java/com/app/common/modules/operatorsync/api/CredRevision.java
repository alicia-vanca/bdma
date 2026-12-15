package com.app.common.modules.operatorsync.api;

import java.util.List;

/**
 * Credential revision in the parent-pointer DAG. The value type of {@code credRev}
 * (proposed UUIDv7) is fixed at G2.
 *
 * @param credRev        this revision
 * @param parentCredRevs revisions this one was derived from; empty for the first revision
 * @param originNodeId   camera {@code serial_number} or {@code bdma_host_id} that created it
 */
public record CredRevision(String credRev, List<String> parentCredRevs, String originNodeId) {

    public CredRevision {
        parentCredRevs = parentCredRevs == null ? List.of() : List.copyOf(parentCredRevs);
    }
}
