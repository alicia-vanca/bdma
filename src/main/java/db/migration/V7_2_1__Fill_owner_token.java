package db.migration;

import com.app.common.modules.operatorsync.api.OperatorTokens;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * DCAM-284: fills {@code files.owner_token} (added by V7_2) for files imported before it, then indexes it.
 * Written in Java so the fill uses {@link OperatorTokens#ownerTokenOf(String)}, the rule of the media import path,
 * instead of a second copy of the filename parser in SQL. {@code user_id} is not touched.
 */
public class V7_2_1__Fill_owner_token extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        record Fill(long fileId, String token) {
        }
        List<Fill> fills = new ArrayList<>();
        // Read everything first: SQLite should not update a table while a cursor on it is still open.
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT file_id, name FROM files WHERE owner_token IS NULL")) {
            while (rows.next()) {
                long fileId = rows.getLong("file_id");
                OperatorTokens.ownerTokenOf(rows.getString("name"))
                        .ifPresent(token -> fills.add(new Fill(fileId, token)));
            }
        }
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE files SET owner_token = ? WHERE file_id = ?")) {
            for (Fill fill : fills) {
                update.setString(1, fill.token());
                update.setLong(2, fill.fileId());
                update.addBatch();
            }
            update.executeBatch();
        }
        try (Statement statement = connection.createStatement()) {
            // Created after the fill, so the fill does not also rewrite the index.
            statement.execute("CREATE INDEX idx_files_owner_token ON files (owner_token)");
        }
    }
}
