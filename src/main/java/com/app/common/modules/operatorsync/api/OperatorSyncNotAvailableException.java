package com.app.common.modules.operatorsync.api;

/**
 * Thrown by the temporary stubs until DCAM-285 / DCAM-289 land. Writes fail instead of pretending
 * success, so a Pull is rolled back and pulled again rather than silently dropped.
 */
public class OperatorSyncNotAvailableException extends RuntimeException {

    public OperatorSyncNotAvailableException(String message) {
        super(message);
    }
}
