package com.app.common.modules.datasync.workers;

import com.app.common.dtos.SyncContext;
import com.app.common.modules.crypto.exceptions.CryptoException;
import com.app.common.modules.crypto.services.AesCtrCryptoService;
import com.app.common.modules.crypto.services.AesGcmCryptoService;
import com.app.common.modules.crypto.services.BodycamCryptoService;
import com.app.common.modules.crypto.services.DcamSegmentedGcmContractVector;
import com.app.common.modules.crypto.services.SegmentedAesGcmCryptoService;
import com.app.common.modules.databaserecovery.services.DatabaseRecoveryService;
import com.app.common.modules.datasync.events.FileSyncCompletedEvent;
import com.app.common.modules.datasync.queues.DeviceSyncQueue;
import com.app.common.modules.datasync.services.DataSyncService;
import com.app.common.modules.datasync.services.DcamMediaIntegrityService;
import com.app.common.modules.datasync.services.RemoteMediaCleanupService;
import com.app.common.modules.device.configs.DeviceMediaLayout;
import com.app.common.modules.device.services.AdbClient;
import com.app.common.modules.device.services.DeviceDriveLetterResolver;
import com.app.common.modules.device.services.DeviceMiniStatus;
import com.app.common.modules.device.services.DeviceSpecMonitor;
import com.app.common.modules.device.services.DeviceTracker;
import com.app.common.modules.foldermanager.services.FolderManagerService;
import com.app.common.modules.queuemanager.services.QueueManagerService;
import com.app.common.modules.session.Session;
import com.app.common.services.AppNoticeService;
import com.app.common.services.MassStorageService;
import com.app.common.services.UserService;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataSyncWorkerDcamIntegrityTest {

    @TempDir
    File saveDir;

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void autoDeleteSkipsSyncAndKeepsUnqualifiedDcamVideoRegardlessOfSidecarOrder(boolean sidecarFirst)
            throws Exception {
        DataSyncService dataSyncService = mock(DataSyncService.class);
        DcamMediaIntegrityService integrityService = mock(DcamMediaIntegrityService.class);
        RemoteMediaCleanupService cleanupService = mock(RemoteMediaCleanupService.class);
        AdbClient adbClient = mock(AdbClient.class);
        DeviceDriveLetterResolver driveLetterResolver = mock(DeviceDriveLetterResolver.class);
        UserService userService = mock(UserService.class);
        FolderManagerService folderManagerService = mock(FolderManagerService.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        String video = "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-07-28/"
                + "DCAM_000003_000000_20260728_155023.mp4";
        String sidecar = "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-07-28/"
                + "DCAM_000003_000000_20260728_155023.md5";

        when(dataSyncService.loadSyncedFiles(1L)).thenReturn(List.of());
        when(dataSyncService.resolveDeviceId("000003")).thenReturn(1L);
        when(userService.getOrCreateSyncUser("000000")).thenReturn(2L);
        when(folderManagerService.toRelativeDataPath(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(adbClient.findFiles(anyString(), anyString(), anyList())).thenAnswer(invocation -> {
            String root = invocation.getArgument(1);
            if (!root.contains("com.dvid.dcam")) {
                return List.of();
            }
            return sidecarFirst ? List.of(sidecar, video) : List.of(video, sidecar);
        });
        when(adbClient.getExternalStorage("hardware")).thenReturn(null);
        when(driveLetterResolver.resolve("hardware")).thenReturn(null);
        when(integrityService.requiresMd5(video)).thenReturn(true);
        when(integrityService.expectedMd5("hardware", video, sidecar, null)).thenReturn(null);

        DataSyncWorker worker = worker(dataSyncService, cleanupService, integrityService, userService,
                folderManagerService, adbClient, driveLetterResolver, queueManagerService);
        SyncContext context = new SyncContext(saveDir, true, false, "DCAM", "hardware", "000003");

        Method prepare = DataSyncWorker.class.getDeclaredMethod(
                "prepareSyncFiles", Long.class, SyncContext.class, boolean.class);
        prepare.setAccessible(true);
        Object preparation = prepare.invoke(worker, 1L, context, true);
        Method filesToBeProcessed = preparation.getClass().getDeclaredMethod("filesToBeProcessed");
        filesToBeProcessed.setAccessible(true);
        List<?> files = (List<?>) filesToBeProcessed.invoke(preparation);
        Method fileCollection = preparation.getClass().getDeclaredMethod("fileCollection");
        fileCollection.setAccessible(true);
        Object collection = fileCollection.invoke(preparation);
        Method rejectedFiles = collection.getClass().getDeclaredMethod("rejectedFiles");
        rejectedFiles.setAccessible(true);
        List<?> rejected = (List<?>) rejectedFiles.invoke(collection);
        assertTrue(files.isEmpty());
        assertEquals(1, rejected.size());
        verifyNoInteractions(queueManagerService);

        Method trackPrepared = DataSyncWorker.class.getDeclaredMethod(
                "trackPreparedSyncFiles", String.class, preparation.getClass());
        trackPrepared.setAccessible(true);
        trackPrepared.invoke(worker, "000003", preparation);

        verify(queueManagerService).markSyncFileFailed(anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq("device.sync.error.md5_unqualified"));
        verify(integrityService, never()).qualifiedMd5(anyString(), anyString(), anyString(), any());
        verifyNoInteractions(cleanupService);
    }

    @Test
    void postPullMd5MismatchDoesNotPublishLocalFile() throws Exception {
        DataSyncService dataSyncService = mock(DataSyncService.class);
        RemoteMediaCleanupService cleanupService = mock(RemoteMediaCleanupService.class);
        DcamMediaIntegrityService integrityService = mock(DcamMediaIntegrityService.class);
        UserService userService = mock(UserService.class);
        FolderManagerService folderManagerService = mock(FolderManagerService.class);
        AdbClient adbClient = mock(AdbClient.class);
        DeviceDriveLetterResolver driveLetterResolver = mock(DeviceDriveLetterResolver.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        Path localFile = saveDir.toPath().resolve("video.mp4");
        String remote = "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-07-28/video.mp4";
        String expectedMd5 = "d41d8cd98f00b204e9800998ecf8427e";

        when(folderManagerService.withSpecificDirPrepared(any(File.class), any())).thenAnswer(invocation -> {
            Callable<?> action = invocation.getArgument(1);
            return action.call();
        });
        when(adbClient.pullFile(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            try {
                Path tempFile = Path.of(invocation.getArgument(2, String.class));
                Files.createDirectories(tempFile.getParent());
                Files.writeString(tempFile, "changed");
                return true;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        when(integrityService.matchesLocalFile(any(Path.class), eq(expectedMd5))).thenReturn(false);
        DataSyncWorker worker = worker(dataSyncService, cleanupService, integrityService, userService,
                folderManagerService, adbClient, driveLetterResolver, queueManagerService);

        Method pullAndVerify = DataSyncWorker.class.getDeclaredMethod(
                "pullAndVerify", String.class, String.class, String.class, long.class, String.class);
        pullAndVerify.setAccessible(true);
        Object result = pullAndVerify.invoke(worker, "hardware", remote, localFile.toString(), 7L, expectedMd5);
        Method isSuccess = result.getClass().getDeclaredMethod("isSuccess");
        Method failureReason = result.getClass().getDeclaredMethod("failureReason");
        isSuccess.setAccessible(true);
        failureReason.setAccessible(true);

        verify(adbClient).pullFile("hardware", remote, localFile + ".tmp");
        assertFalse((boolean) isSuccess.invoke(result));
        assertEquals("device.sync.error.md5_mismatch", failureReason.invoke(result));
        assertFalse(Files.exists(localFile));
        assertFalse(Files.exists(Path.of(localFile + ".tmp")));
        verifyNoInteractions(cleanupService);
    }

    @Test
    void encryptedSyncDelegatesDecryptionToCryptoService() throws Exception {
        DataSyncService dataSyncService = mock(DataSyncService.class);
        RemoteMediaCleanupService cleanupService = mock(RemoteMediaCleanupService.class);
        DcamMediaIntegrityService integrityService = mock(DcamMediaIntegrityService.class);
        UserService userService = mock(UserService.class);
        FolderManagerService folderManagerService = mock(FolderManagerService.class);
        AdbClient adbClient = mock(AdbClient.class);
        DeviceDriveLetterResolver driveLetterResolver = mock(DeviceDriveLetterResolver.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        BodycamCryptoService cryptoService = mock(BodycamCryptoService.class);
        byte[] encrypted = { 1, 2, 3, 4 };
        byte[] decrypted = { 5, 6, 7 };
        Path localFile = saveDir.toPath().resolve("recording.mp4");
        String remote = "/storage/emulated/0/DCAM_recording_enc.mp4";

        when(folderManagerService.withSpecificDirPrepared(any(File.class), any())).thenAnswer(invocation -> {
            Callable<?> action = invocation.getArgument(1);
            return action.call();
        });
        when(adbClient.pullFile(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Path tempFile = Path.of(invocation.getArgument(2, String.class));
            Files.createDirectories(tempFile.getParent());
            Files.write(tempFile, encrypted);
            return true;
        });
        doAnswer(invocation -> {
            Path encryptedFile = invocation.getArgument(0);
            Path decryptedFile = invocation.getArgument(1);
            assertArrayEquals(encrypted, Files.readAllBytes(encryptedFile));
            Files.write(decryptedFile, decrypted);
            return null;
        }).when(cryptoService).decryptMediaFile(any(Path.class), any(Path.class));
        DataSyncWorker worker = worker(dataSyncService, cleanupService, integrityService, userService,
                folderManagerService, adbClient, driveLetterResolver, queueManagerService, cryptoService);

        Method pullAndVerify = DataSyncWorker.class.getDeclaredMethod(
                "pullAndVerify", String.class, String.class, String.class, long.class, String.class);
        pullAndVerify.setAccessible(true);
        Object result = pullAndVerify.invoke(
                worker, "hardware", remote, localFile.toString(), encrypted.length, null);
        Method isSuccess = result.getClass().getDeclaredMethod("isSuccess");
        isSuccess.setAccessible(true);

        assertTrue((boolean) isSuccess.invoke(result));
        assertArrayEquals(decrypted, Files.readAllBytes(localFile));
        verify(cryptoService).decryptMediaFile(
                Path.of(localFile + ".tmp"), Path.of(localFile + ".dec.tmp"));
        assertFalse(Files.exists(Path.of(localFile + ".tmp")));
        assertFalse(Files.exists(Path.of(localFile + ".dec.tmp")));
    }

    @Test
    void encryptedSyncDecryptsSegmentedGcmAndSavesPlaintextSize() throws Exception {
        DataSyncService dataSyncService = mock(DataSyncService.class);
        RemoteMediaCleanupService cleanupService = mock(RemoteMediaCleanupService.class);
        DcamMediaIntegrityService integrityService = mock(DcamMediaIntegrityService.class);
        UserService userService = mock(UserService.class);
        FolderManagerService folderManagerService = mock(FolderManagerService.class);
        AdbClient adbClient = mock(AdbClient.class);
        DeviceDriveLetterResolver driveLetterResolver = mock(DeviceDriveLetterResolver.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        BodycamCryptoService cryptoService = new BodycamCryptoService(
                new AesCtrCryptoService(),
                new SegmentedAesGcmCryptoService(new AesGcmCryptoService()),
                "legacy-test-password",
                DcamSegmentedGcmContractVector.TEST_PASSWORD);
        byte[] encrypted = DcamSegmentedGcmContractVector.encrypted();
        byte[] decrypted = DcamSegmentedGcmContractVector.plaintext();
        String remote = "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-08-12/"
                + "DCAM_123456_B01OPR_20260812_100201_enc.mp4";

        when(dataSyncService.loadSyncedFiles(1L)).thenReturn(List.of());
        when(dataSyncService.resolveDeviceId("123456")).thenReturn(1L);
        when(userService.getOrCreateSyncUser("B01OPR")).thenReturn(2L);
        when(folderManagerService.toRelativeDataPath(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(folderManagerService.isSyncDirAccessible(saveDir)).thenReturn(true);
        when(folderManagerService.hasSufficientSpace(saveDir, encrypted.length * 2L)).thenReturn(true);
        when(folderManagerService.withSpecificDirPrepared(any(File.class), any())).thenAnswer(invocation -> {
            Callable<?> action = invocation.getArgument(1);
            return action.call();
        });
        when(adbClient.findFiles(anyString(), anyString(), anyList())).thenAnswer(invocation -> {
            String root = invocation.getArgument(1);
            return root.contains("com.dvid.dcam") ? List.of(remote) : List.of();
        });
        when(adbClient.getExternalStorage("hardware")).thenReturn(null);
        when(adbClient.getRemoteSize("hardware", remote)).thenReturn((long) encrypted.length);
        when(driveLetterResolver.resolve("hardware")).thenReturn(null);
        when(adbClient.pullFile(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Path tempFile = Path.of(invocation.getArgument(2, String.class));
            Files.createDirectories(tempFile.getParent());
            Files.write(tempFile, encrypted);
            return true;
        });

        DataSyncWorker worker = worker(dataSyncService, cleanupService, integrityService, userService,
                folderManagerService, adbClient, driveLetterResolver, queueManagerService, cryptoService);
        SyncContext context = new SyncContext(saveDir, false, false, "DCAM", "hardware", "123456");

        Method prepare = DataSyncWorker.class.getDeclaredMethod(
                "prepareSyncFiles", Long.class, SyncContext.class, boolean.class);
        prepare.setAccessible(true);
        Object preparation = prepare.invoke(worker, 1L, context, false);
        Method process = DataSyncWorker.class.getDeclaredMethod(
                "processSyncFiles", SyncContext.class, preparation.getClass(), List.class,
                DataSyncWorker.SyncCounters.class);
        process.setAccessible(true);

        assertTrue((boolean) process.invoke(worker, context, preparation, new java.util.ArrayList<>(),
                new DataSyncWorker.SyncCounters(1, 0, 0)));
        Path localFile = saveDir.toPath().resolve("B01OPR").resolve("video")
                .resolve("DCAM_123456_B01OPR_20260812_100201.mp4");
        assertArrayEquals(decrypted, Files.readAllBytes(localFile));
        verify(dataSyncService).saveFile(eq(2L), eq(1L),
                eq("DCAM_123456_B01OPR_20260812_100201.mp4"), anyString(),
                argThat(info -> info.size() == decrypted.length));
    }

    @Test
    void encryptedSyncDecryptFailurePublishesNothing() throws Exception {
        DataSyncService dataSyncService = mock(DataSyncService.class);
        RemoteMediaCleanupService cleanupService = mock(RemoteMediaCleanupService.class);
        DcamMediaIntegrityService integrityService = mock(DcamMediaIntegrityService.class);
        UserService userService = mock(UserService.class);
        FolderManagerService folderManagerService = mock(FolderManagerService.class);
        AdbClient adbClient = mock(AdbClient.class);
        DeviceDriveLetterResolver driveLetterResolver = mock(DeviceDriveLetterResolver.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        BodycamCryptoService cryptoService = mock(BodycamCryptoService.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        byte[] encrypted = { 1, 2, 3, 4, 5 };
        String remote = "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-08-12/"
                + "DCAM_123456_B01OPR_20260812_100202_enc.mp4";

        when(dataSyncService.loadSyncedFiles(1L)).thenReturn(List.of());
        when(dataSyncService.resolveDeviceId("123456")).thenReturn(1L);
        when(userService.getOrCreateSyncUser("B01OPR")).thenReturn(2L);
        when(folderManagerService.toRelativeDataPath(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(folderManagerService.isSyncDirAccessible(saveDir)).thenReturn(true);
        when(folderManagerService.hasSufficientSpace(saveDir, encrypted.length * 2L)).thenReturn(true);
        when(folderManagerService.withSpecificDirPrepared(any(File.class), any())).thenAnswer(invocation -> {
            Callable<?> action = invocation.getArgument(1);
            return action.call();
        });
        when(adbClient.findFiles(anyString(), anyString(), anyList())).thenAnswer(invocation -> {
            String root = invocation.getArgument(1);
            return root.contains("com.dvid.dcam") ? List.of(remote) : List.of();
        });
        when(adbClient.getExternalStorage("hardware")).thenReturn(null);
        when(adbClient.getRemoteSize("hardware", remote)).thenReturn((long) encrypted.length);
        when(driveLetterResolver.resolve("hardware")).thenReturn(null);
        when(adbClient.pullFile(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Path tempFile = Path.of(invocation.getArgument(2, String.class));
            Files.createDirectories(tempFile.getParent());
            Files.write(tempFile, encrypted);
            return true;
        });
        doAnswer(invocation -> {
            throw new CryptoException("bad tag");
        }).when(cryptoService).decryptMediaFile(any(Path.class), any(Path.class));
        DataSyncWorker worker = worker(dataSyncService, cleanupService, integrityService, userService,
                folderManagerService, adbClient, driveLetterResolver, queueManagerService, cryptoService, publisher);
        SyncContext context = new SyncContext(saveDir, true, false, "DCAM", "hardware", "123456");

        Method prepare = DataSyncWorker.class.getDeclaredMethod(
                "prepareSyncFiles", Long.class, SyncContext.class, boolean.class);
        prepare.setAccessible(true);
        Object preparation = prepare.invoke(worker, 1L, context, true);
        Method process = DataSyncWorker.class.getDeclaredMethod(
                "processSyncFiles", SyncContext.class, preparation.getClass(), List.class,
                DataSyncWorker.SyncCounters.class);
        process.setAccessible(true);
        process.invoke(worker, context, preparation, new java.util.ArrayList<>(),
                new DataSyncWorker.SyncCounters(1, 0, 0));

        Path localFile = saveDir.toPath().resolve("B01OPR").resolve("video")
                .resolve("DCAM_123456_B01OPR_20260812_100202.mp4");
        assertFalse(Files.exists(localFile));
        assertFalse(Files.exists(Path.of(localFile + ".tmp")));
        assertFalse(Files.exists(Path.of(localFile + ".dec.tmp")));
        verify(dataSyncService, never()).saveFile(any(), any(), anyString(), anyString(), any());
        verify(publisher, never()).publishEvent(any(FileSyncCompletedEvent.class));
        verifyNoInteractions(cleanupService);
    }
    private static DataSyncWorker worker(DataSyncService dataSyncService,
            RemoteMediaCleanupService cleanupService,
            DcamMediaIntegrityService integrityService,
            UserService userService,
            FolderManagerService folderManagerService,
            AdbClient adbClient,
            DeviceDriveLetterResolver driveLetterResolver,
            QueueManagerService queueManagerService) {
        return worker(dataSyncService, cleanupService, integrityService, userService, folderManagerService,
                adbClient, driveLetterResolver, queueManagerService, mock(BodycamCryptoService.class));
    }

    private static DataSyncWorker worker(DataSyncService dataSyncService,
            RemoteMediaCleanupService cleanupService,
            DcamMediaIntegrityService integrityService,
            UserService userService,
            FolderManagerService folderManagerService,
            AdbClient adbClient,
            DeviceDriveLetterResolver driveLetterResolver,
            QueueManagerService queueManagerService,
            BodycamCryptoService cryptoService) {
        return worker(dataSyncService, cleanupService, integrityService, userService, folderManagerService,
                adbClient, driveLetterResolver, queueManagerService, cryptoService,
                mock(ApplicationEventPublisher.class));
    }

    private static DataSyncWorker worker(DataSyncService dataSyncService,
            RemoteMediaCleanupService cleanupService,
            DcamMediaIntegrityService integrityService,
            UserService userService,
            FolderManagerService folderManagerService,
            AdbClient adbClient,
            DeviceDriveLetterResolver driveLetterResolver,
            QueueManagerService queueManagerService,
            BodycamCryptoService cryptoService,
            ApplicationEventPublisher publisher) {
        return new DataSyncWorker(
                mock(DeviceSyncQueue.class),
                dataSyncService,
                cleanupService,
                integrityService,
                new DeviceMediaLayout(
                        "/sdcard/Android/data/com.bodycamera.nettysocket",
                        "/sdcard/Android/data/com.dvid.dcam"),
                userService,
                folderManagerService,
                adbClient,
                mock(DeviceMiniStatus.class),
                publisher,
                mock(AppNoticeService.class),
                driveLetterResolver,
                mock(DeviceTracker.class),
                mock(DeviceSpecMonitor.class),
                mock(MassStorageService.class),
                queueManagerService,
                cryptoService,
                mock(DatabaseRecoveryService.class),
                mock(Session.class));
    }
}
