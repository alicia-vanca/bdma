package com.app.common.modules.operatorsync.api;

/** Current revisions of one Operator in BDMA. */
public record OperatorHead(String operatorId, String profileRev, String credRev) {
}
