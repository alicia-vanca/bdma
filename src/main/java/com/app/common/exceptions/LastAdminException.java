package com.app.common.exceptions;

public class LastAdminException extends AppException {
    public LastAdminException() {
        super("ERR_LAST_ACTIVE_ADMIN_PROTECTED");
    }
}