package com.app.common.services;

import com.app.admin.usermanagement.controllers.UserEditFormController;
import com.app.common.definitions.ViewPaths;
import com.app.common.definitions.enums.Role;
import com.app.common.exceptions.CannotDeleteSelfException;
import com.app.common.exceptions.LastAdminException;
import com.app.common.exceptions.ValidationException;
import com.app.common.models.User;
import com.app.common.modules.databaserecovery.services.DatabaseRecoveryService;
import com.app.common.modules.i18n.I18n;
import com.app.common.modules.session.Session;
import com.app.common.repositories.PatchApplyLogRepository;
import com.app.common.repositories.UserActivationHistoryRepository;
import com.app.common.repositories.UserRepository;
import com.app.common.utils.SecurityUtil;
import com.app.dev.patchmanager.services.PatchApplyLogService;
import com.app.dev.patchmanager.services.PatchCryptoService;
import com.app.dev.patchmanager.services.PatchCryptoService.DecryptResult;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.sqlite.SQLiteDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LastActiveAdminTest {
    private final Session session = new Session();
    private final DatabaseRecoveryService recovery = mock(DatabaseRecoveryService.class);
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private ActiveAdminGuard guard;
    private UserRepository users;
    private UserService service;
    private User admin;
    private User other;

    @BeforeAll
    static void startHeadlessToolkit() {
        System.setProperty("glass.platform", "Monocle");
        System.setProperty("monocle.platform", "Headless");
        System.setProperty("prism.order", "sw");
        Platform.startup(() -> Platform.setImplicitExit(false));
    }

    @BeforeEach
    void setUp(@TempDir Path temp) {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + temp.resolve("users.db"));
        Flyway.configure().dataSource(source).load().migrate();
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new JdbcTransactionManager(source));
        guard = new ActiveAdminGuard(jdbc, transactions);
        users = new UserRepository(jdbc, guard);
        service = new UserService(
                users,
                new UserActivationHistoryRepository(jdbc),
                recovery,
                new AppNoticeService(),
                event -> {
                },
                session,
                transactions);
        admin = users.findByUsername("admin").orElseThrow();
        session.setUser(admin);
        other = users.save(new User(null, "other", "hash", Role.ADMIN, false));
    }

    @Test
    void inactiveAdminCannotReplaceTheLastActiveAdmin() {
        LastAdminException failure = assertThrows(LastAdminException.class, () -> demote(admin));

        assertEquals("ERR_LAST_ACTIVE_ADMIN_PROTECTED", failure.getMessage());
        assertEquals(admin, users.findById(admin.getId()).orElseThrow());
        assertTrue(session.isAdmin());
        verifyNoInteractions(recovery);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 2})
    void protectsEveryAdminThatJdbcReadsAsActive(int activeFlag) {
        jdbc.update("UPDATE user SET is_active = ? WHERE id = ?", activeFlag, admin.getId());
        User stored = users.findById(admin.getId()).orElseThrow();
        assertTrue(stored.isActive());

        assertThrows(LastAdminException.class, () -> demote(stored));

        assertEquals(stored, users.findById(admin.getId()).orElseThrow());
        verifyNoInteractions(recovery);
    }

    @Test
    void repositoryCannotDeleteOrOverwriteLastActiveAdmin() {
        assertThrows(LastAdminException.class, () -> users.deleteById(admin.getId()));
        User change = new User(admin.getId(), admin.getUsername(), "changed", Role.ADMIN, false);
        assertThrows(LastAdminException.class, () -> users.save(change));
        assertEquals(admin, users.findById(admin.getId()).orElseThrow());
        users.deleteById(other.getId());
        assertTrue(users.findById(other.getId()).isEmpty());
    }

    @Test
    void staleAdminSessionCannotDeactivateLastActiveAdmin() {
        session.setUser(other);
        assertThrows(LastAdminException.class, () -> service.deactivate(admin.getId()));

        assertEquals(admin, users.findById(admin.getId()).orElseThrow());
        assertEquals(0, historyCount());
        verifyNoInteractions(recovery);
    }

    @Test
    void selfDeactivationAndNonAdminDeactivationStayForbidden() {
        users.reactivate(other.getId());
        assertThrows(CannotDeleteSelfException.class, () -> service.deactivate(admin.getId()));
        session.clear();
        assertThrows(ValidationException.class, () -> service.deactivate(other.getId()));
        assertEquals(0, historyCount());
        verifyNoInteractions(recovery);
    }

    @Test
    void demotionWithAnotherActiveAdminSucceeds() {
        users.reactivate(other.getId());
        demote(admin);
        assertEquals(Role.USER, users.findById(admin.getId()).orElseThrow().getRole());
        assertEquals(1, activeAdmins());
    }

    @Test
    void deactivationWithAnotherActiveAdminRecordsTheActor() {
        users.reactivate(other.getId());
        service.deactivate(other.getId());
        assertFalse(users.findById(other.getId()).orElseThrow().isActive());
        assertEquals(1, activeAdmins());
        assertEquals(1, historyCount());
        String sql = "SELECT changed_by FROM user_activation_history WHERE is_active = 0";
        assertEquals(admin.getId(), jdbc.queryForObject(sql, Long.class));
    }

    @Test
    void rollbackOfOuterTransactionSkipsBackupAndRestoresUserAndAudit() {
        users.reactivate(other.getId());
        transactions.executeWithoutResult(status -> {
            service.deactivate(other.getId());
            assertEquals(1, historyCount());
            status.setRollbackOnly();
        });

        assertEquals(2, activeAdmins());
        assertEquals(0, historyCount());
        verifyNoInteractions(recovery);
    }

    @Test
    void backupWaitsForTheEnclosingCommit() {
        users.reactivate(other.getId());
        transactions.executeWithoutResult(status -> {
            demote(other);
            verifyNoInteractions(recovery);
        });

        verify(recovery).backupSourceToBackup();
        assertEquals(1, activeAdmins());
    }

    @Test
    void failingAuditRollsBackDeactivationAndSkipsBackup() {
        users.reactivate(other.getId());
        jdbc.execute("""
                CREATE TRIGGER reject_history AFTER INSERT ON user_activation_history
                BEGIN SELECT RAISE(ABORT, 'audit unavailable'); END
                """);

        assertThrows(DataAccessException.class, () -> service.deactivate(other.getId()));
        assertEquals(2, activeAdmins());
        assertEquals(0, historyCount());
        verifyNoInteractions(recovery);
    }

    @Test
    void passwordEditAndInactiveAdminDemotionPreserveActivation() {
        service.update(new User(admin.getId(), admin.getUsername(), "NewPass123", Role.ADMIN, false));
        assertTrue(SecurityUtil.verify("NewPass123", users.findById(admin.getId()).orElseThrow().getPassword()));
        demote(other);
        User updated = users.findById(other.getId()).orElseThrow();
        assertEquals(Role.USER, updated.getRole());
        assertFalse(updated.isActive());
        assertEquals(1, activeAdmins());
    }

    @Test
    void concurrentDemotionAndDeactivationCannotBothCommit() throws Exception {
        users.reactivate(other.getId());
        CyclicBarrier start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> attempt(start, () -> demote(admin)));
            var second = pool.submit(() -> attempt(start, () -> service.deactivate(other.getId())));
            boolean demoted = first.get(10, TimeUnit.SECONDS);
            boolean deactivated = second.get(10, TimeUnit.SECONDS);
            assertTrue(demoted ^ deactivated);
            assertEquals(1, activeAdmins());
            assertEquals(deactivated ? 1 : 0, historyCount());
        }
    }

    @Test
    void creationAndUsernameChangesCannotOverwriteAnExistingAdmin() {
        User change = new User(admin.getId(), "replacement", "NewPass123", Role.USER, true);
        assertThrows(ValidationException.class, () -> service.create(change));
        assertThrows(ValidationException.class, () -> service.update(change));
        assertEquals(admin, users.findById(admin.getId()).orElseThrow());
        verifyNoInteractions(recovery);
    }

    @Test
    void rejectedPatchRollsBackEarlierStatementsAndPatchLog() {
        PatchCryptoService crypto = mock(PatchCryptoService.class);
        Path file = Path.of("change.sql.enc");
        UUID id = UUID.randomUUID();
        List<String> statements = List.of(
                "UPDATE user SET password = 'changed' WHERE username = 'other'",
                "UPDATE user SET is_active = 0 WHERE role = 'ADMIN'");
        when(crypto.decryptAndValidate(file)).thenReturn(new DecryptResult(id, statements));
        PatchApplyLogRepository logs = new PatchApplyLogRepository(jdbc);
        PatchApplyLogService patches = new PatchApplyLogService(crypto, logs, jdbc, guard);

        assertThrows(LastAdminException.class, () -> patches.apply(file));
        assertFalse(logs.existsByPatchId(id));
        assertEquals(other, users.findById(other.getId()).orElseThrow());
        assertEquals(1, activeAdmins());
    }

    @Test
    void rejectedEditLeavesBoundSessionIntactAndCanBeRetried() throws Exception {
        FutureTask<Void> edit = new FutureTask<>(() -> {
            UserEditFormController controller = new UserEditFormController(service);
            FXMLLoader loader = new FXMLLoader(getClass().getResource(ViewPaths.USER_FORM), I18n.getBundle());
            loader.setControllerFactory(type -> controller);
            Parent form = loader.load();
            Stage dialog = new Stage();
            dialog.setScene(new Scene(form));
            controller.prepareForEdit(admin);
            AtomicBoolean saved = new AtomicBoolean();
            controller.setOnSuccess(() -> saved.set(true));
            ComboBox<?> roles = (ComboBox<?>) form.lookup("#cbRole");
            roles.getSelectionModel().select(roles.getItems().indexOf(Role.USER));
            Button save = (Button) form.lookup(".btn-primary");
            save.fire();

            assertTrue(session.isAdmin());
            assertEquals(admin, users.findById(admin.getId()).orElseThrow());
            assertFalse(saved.get());
            assertEquals(I18n.get("user.last.admin.error"), ((Label) form.lookup("#lblError")).getText());
            users.reactivate(other.getId());
            save.fire();
            assertTrue(saved.get());
            assertEquals(Role.USER, session.getUser().getRole());
            assertEquals(Role.USER, users.findById(admin.getId()).orElseThrow().getRole());
            return null;
        });
        Platform.runLater(edit);
        edit.get(15, TimeUnit.SECONDS);
    }

    private void demote(User user) {
        service.update(new User(user.getId(), user.getUsername(), "", Role.USER, true));
    }

    private boolean attempt(CyclicBarrier start, Runnable change) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            change.run();
            return true;
        } catch (LastAdminException rejected) {
            return false;
        }
    }

    private int activeAdmins() {
        return (int) users.findByRole(Role.ADMIN).stream().filter(User::isActive).count();
    }

    private int historyCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM user_activation_history", Integer.class);
    }
}
