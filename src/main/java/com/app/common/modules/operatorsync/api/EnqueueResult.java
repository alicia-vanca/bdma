package com.app.common.modules.operatorsync.api;

/** Row counts written by {@link OperatorSyncQueue#enqueueRevision(RevisionToPublish)}. */
public record EnqueueResult(int created, int superseded, int unchanged) {
}
