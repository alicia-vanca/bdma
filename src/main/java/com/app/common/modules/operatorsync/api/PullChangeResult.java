package com.app.common.modules.operatorsync.api;

/**
 * @param errorCode set only for {@link PullOutcome#REJECTED}; codes follow FIX-NEG-01..08 at G2
 */
public record PullChangeResult(String changeId, PullOutcome outcome, String errorCode) {
}
