package com.app.common.modules.operatorsync.api;

/** Owner of imported media: the local {@code user.id} and the global {@code operator_id}. */
public record OperatorOwnerRef(long userId, String operatorId) {
}
