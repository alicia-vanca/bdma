package com.app.common.services;

import com.app.common.exceptions.LastAdminException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ActiveAdminGuard {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public ActiveAdminGuard(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    /**
     * Check the transition inside the writer transaction, including changes made by SQL patches.
     * A database already missing its admin can still be repaired.
     */
    public void run(Runnable change) {
        transactions.executeWithoutResult(status -> {
            // SQLite starts deferred transactions. Take the writer lock before reading without touching any row.
            jdbc.update("UPDATE user SET is_active = is_active WHERE 0");
            boolean hadAdmin = hasActiveAdmin();
            change.run();
            if (hadAdmin && !hasActiveAdmin()) {
                throw new LastAdminException();
            }
        });
    }

    private boolean hasActiveAdmin() {
        // Read SQLite flags exactly as UserRepository does, including nonstandard integer values.
        return Boolean.TRUE.equals(jdbc.query("SELECT is_active FROM user WHERE role = 'ADMIN'", rows -> {
            while (rows.next()) {
                if (rows.getBoolean("is_active")) {
                    return true;
                }
            }
            return false;
        }));
    }
}
