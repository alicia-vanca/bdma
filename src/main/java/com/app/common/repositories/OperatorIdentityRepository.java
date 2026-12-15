package com.app.common.repositories;

import com.app.common.modules.operatorsync.api.OperatorOwnerRef;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Reads the Operator identity columns of {@code user} added by V7_2. Only {@code OperatorIdentityQueryService} (I4)
 * should call it; it lives here so {@code DatabaseConnectionAspect} covers it like the other repositories.
 */
@Repository
public class OperatorIdentityRepository {

    private final JdbcTemplate jdbcTemplate;

    public OperatorIdentityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Accounts carrying {@code fileUserId}; at most one while {@code ux_user_file_user_id} holds. Status is not filtered. */
    public List<OperatorOwnerRef> findByFileUserId(String fileUserId) {
        return jdbcTemplate.query(
                "SELECT id, operator_id FROM user WHERE file_user_id = ? AND operator_id IS NOT NULL",
                (rs, rowNum) -> new OperatorOwnerRef(rs.getLong("id"), rs.getString("operator_id")),
                fileUserId);
    }
}
