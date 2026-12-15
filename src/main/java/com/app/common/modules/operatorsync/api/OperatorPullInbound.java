package com.app.common.modules.operatorsync.api;

import java.util.List;

/**
 * I1 — Pull inbound. Implemented by DCAM-285, called by DCAM-263.
 *
 * <ul>
 * <li>One call is one transaction; it returns only after the commit is durable.</li>
 * <li>The caller reads the whole batch from the camera before calling, so the transaction holds no
 * camera I/O, and splits large batches into ordered calls (about 200 changes each) to stay well
 * under the SQLite {@code busy_timeout} of 3 seconds.</li>
 * <li>{@code change_id} dedupe lives only here: a change seen before returns its earlier result.</li>
 * <li>{@link PullOutcome#REJECTED} counts as processed: the caller advances the Pull cursor and reports
 * the error to the camera.</li>
 * <li>A system failure throws and rolls back the whole call; the caller does not ACK the broker and
 * pulls again later.</li>
 * </ul>
 */
public interface OperatorPullInbound {

    List<PullChangeResult> applyPulledChanges(String cameraId, List<PulledChange> changes);
}
