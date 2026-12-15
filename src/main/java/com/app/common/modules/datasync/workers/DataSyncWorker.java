package com.app.common.modules.datasync.workers;

import java.io.File;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.app.common.modules.session.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.app.common.definitions.AppConstants;
import com.app.common.definitions.enums.DeviceEventType;
import com.app.common.definitions.enums.FileType;
import com.app.common.definitions.enums.FolderType;
import com.app.common.definitions.enums.ServiceRulePhase;
import com.app.common.definitions.enums.StorageIssueReason;
import com.app.common.dtos.FileInfo;
import com.app.common.dtos.SyncContext;
import com.app.common.modules.device.dtos.DeviceSpec;
import com.app.common.modules.device.events.DeviceEvent;
import com.app.common.modules.device.events.DeviceSpecUpdatedEvent;
import com.app.common.events.FailureSummaryRequestedEvent;
import com.app.common.events.FailureSummaryRequestedEvent.FailureSummaryRow;
import com.app.common.exceptions.DeviceDisconnectedException;
import com.app.common.models.FileRecord;
import com.app.common.modules.crypto.services.BodycamCryptoService;
import com.app.common.modules.databaserecovery.services.DatabaseRecoveryService;
import com.app.common.modules.device.configs.DeviceMediaLayout;
import com.app.common.modules.datasync.events.FileSyncCompletedEvent;
import com.app.common.modules.datasync.queues.DeviceSyncQueue;
import com.app.common.modules.datasync.services.DataSyncService;
import com.app.common.modules.datasync.services.DcamMediaIntegrityService;
import com.app.common.modules.datasync.services.RemoteMediaCleanupService;
import com.app.common.modules.foldermanager.dtos.PathResolutionResult;
import com.app.common.modules.foldermanager.events.StorageRecoveryDeferredEvent;
import com.app.common.modules.foldermanager.events.StorageRestoredEvent;
import com.app.common.modules.foldermanager.events.StorageUnavailableEvent;
import com.app.common.modules.foldermanager.services.FolderManagerService;
import com.app.common.modules.i18n.I18n;
import com.app.common.modules.queuemanager.services.QueueManagerService;
import com.app.common.modules.device.services.AdbClient;
import com.app.common.services.AppNoticeService;
import com.app.common.modules.device.services.DeviceMiniStatus;
import com.app.common.modules.device.services.DeviceDriveLetterResolver;
import com.app.common.modules.device.services.DeviceSpecMonitor;
import com.app.common.modules.device.services.DeviceTracker;
import com.app.common.services.MassStorageService;
import com.app.common.services.UserService;
import com.app.common.utils.FileUtil;

import lombok.Getter;

@Component
public class DataSyncWorker implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(DataSyncWorker.class);

    private static final String ERROR_DISCONNECTED = "device.sync.error.disconnected";
    private static final String ERROR_EXCEPTION = "device.sync.error.exception";
    private static final String ERROR_STORAGE_UNAVAILABLE = "device.sync.error.storage_unavailable";
    private static final String ERROR_STORAGE_FULL = "device.sync.error.storage_full";
    private static final String ERROR_BAD_CONNECTION = "device.sync.error.bad_connection";
    private static final String ERROR_REMOTE_SIZE_UNAVAILABLE = "device.sync.error.remote_size_unavailable";
    private static final String ERROR_DEVICE_NOT_FOUND = "device.sync.error.device_not_found";
    private static final String ERROR_USER_NOT_FOUND = "device.sync.error.user_not_found";
    private static final String ERROR_UNKNOWN = "device.sync.error.unknown";
    private static final String ERROR_PERMISSION_DENIED = "device.sync.error.permission_denied";
    private static final String ERROR_FILE_NOT_CREATED = "device.sync.error.file_not_created";
    private static final String ERROR_SIZE_MISMATCH = "device.sync.error.size_mismatch";
    private static final String ERROR_MD5_MISMATCH = "device.sync.error.md5_mismatch";
    private static final String ERROR_MD5_UNQUALIFIED = "device.sync.error.md5_unqualified";
    private static final String ERROR_TRANSFER = "device.sync.error.transfer";
    private static final String ERROR_ADB_PULL_FAILED = "device.sync.error.adb_pull_failed";

    private static final String SYNC_SUMMARY_TITLE = "device.sync.summary.title";
    private static final String SYNC_SUMMARY_HEADER = "device.sync.summary.header";
    private static final String SYNC_SUMMARY_CONTENT = "device.sync.summary.content";
    private static final String SYNC_SUMMARY_COLUMN_FILENAME = "device.sync.summary.column.filename";
    private static final String SYNC_SUMMARY_COLUMN_REASON = "device.sync.summary.column.reason";

    private final DeviceSyncQueue queue;
    private final DataSyncService dataSyncService;
    private final RemoteMediaCleanupService remoteMediaCleanupService;
    private final DcamMediaIntegrityService dcamMediaIntegrityService;
    private final DeviceMediaLayout deviceMediaLayout;
    private final UserService userService;
    private final FolderManagerService folderManagerService;
    private final AdbClient adbClient;
    private final DeviceMiniStatus deviceMiniStatus;
    private final ApplicationEventPublisher publisher;
    private final AppNoticeService appNoticeService;
    private final DeviceDriveLetterResolver deviceDriveLetterResolver;
    private final DeviceTracker deviceTracker;
    private final DeviceSpecMonitor deviceSpecMonitor;
    private final MassStorageService massStorageService;
    private final QueueManagerService queueManagerService;
    private final BodycamCryptoService bodycamCryptoService;
    private final DatabaseRecoveryService databaseRecoveryService;
    private final Session session;

    private final Map<String, String> driveLetterCache = new ConcurrentHashMap<>();
    private final Set<String> disconnectedDevices = ConcurrentHashMap.newKeySet();
    private volatile boolean shutdownRequested = false;
    private volatile boolean forcedShutdownRequested;
    private volatile boolean processingDevice;
    private volatile boolean saveRecoveryDeferred = false;
    private volatile boolean saveRecoveryRestored = false;
    private final Object recoveryLock = new Object();

    // Records and inner classes
    private record SyncFile(String remotePath, String localPath, String relativeLocalPath, FileInfo info,
            String expectedMd5, String failureReason) {
    }

    private record PullResult(boolean succeeded, String failureReason, long outputSize) {
        private static PullResult success() {
            return new PullResult(true, null, -1L);
        }

        private static PullResult success(long outputSize) {
            return new PullResult(true, null, outputSize);
        }

        private static PullResult failure(String reason) {
            return new PullResult(false, reason, -1L);
        }

        public boolean isSuccess() {
            return succeeded;
        }
    }

    private record SyncPreparation(SyncFileCollection fileCollection, Set<String> syncedPaths,
            LookupCache lookupCache, List<SyncFile> filesToBeProcessed, List<String> mediaRoots) {
    }

    private record SyncFileCollection(List<SyncFile> allSyncFiles, List<SyncFile> unsyncedFiles,
            List<SyncFile> rejectedFiles, List<SyncFile> queueFiles, int alreadySyncedCount) {
    }

    private record SyncFileBuckets(List<SyncFile> allSyncFiles, List<SyncFile> unsyncedFiles,
            List<SyncFile> rejectedFiles, List<SyncFile> queueFiles) {
    }

    private static final class RemoteFileState {
        private String sidecarPath;
        private boolean hasMedia;
        private final List<String> pendingMediaPaths = new ArrayList<>();
    }

    /**
     * Result of processing a single file, indicating next action.
     */
    private static class FileProcessingResult {
        private final boolean abort;
        private final boolean retry;
        @Getter
        private final boolean success;
        @Getter
        private final String failureReason;
        private final SyncContext updatedContext;

        private FileProcessingResult(boolean abort, boolean retry, boolean success, String failureReason,
                SyncContext updatedContext) {
            this.abort = abort;
            this.retry = retry;
            this.success = success;
            this.failureReason = failureReason;
            this.updatedContext = updatedContext;
        }

        public static FileProcessingResult abort(String reason) {
            return new FileProcessingResult(true, false, false, reason, null);
        }

        public static FileProcessingResult retryWithContext(SyncContext context) {
            return new FileProcessingResult(false, true, false, null, context);
        }

        public static FileProcessingResult success() {
            return new FileProcessingResult(false, false, true, null, null);
        }

        public static FileProcessingResult failure(String reason) {
            return new FileProcessingResult(false, false, false, reason, null);
        }

        public boolean shouldAbort() {
            return abort;
        }

        public boolean shouldRetry() {
            return retry;
        }

        public boolean contextUpdated() {
            return updatedContext != null;
        }

        public SyncContext updatedContext() {
            return updatedContext;
        }
    }

    public static class SyncCounters {
        int total;
        int passed;
        int failed;

        public SyncCounters(int total, int passed, int failed) {
            this.total = total;
            this.passed = passed;
            this.failed = failed;
        }
    }

    private final class LookupCache {
        private final Map<String, Long> deviceIds = new HashMap<>();
        private final Map<String, Long> userIds = new HashMap<>();

        private Long deviceId(String cameraId) {
            return deviceIds.computeIfAbsent(cameraId, dataSyncService::resolveDeviceId);
        }

        private Long userId(String userName) {
            return userIds.computeIfAbsent(userName, userService::getOrCreateSyncUser);
        }
    }

    private static final class PreflightException extends RuntimeException {
        private PreflightException(String message) {
            super(message);
        }
    }

    // -------------------------------------------------------------------------
    // Construction and lifecycle
    // -------------------------------------------------------------------------

    public DataSyncWorker(DeviceSyncQueue queue,
            DataSyncService dataSyncService,
            RemoteMediaCleanupService remoteMediaCleanupService,
            DcamMediaIntegrityService dcamMediaIntegrityService,
            DeviceMediaLayout deviceMediaLayout,
            UserService userService,
            FolderManagerService folderManagerService,
            @Lazy AdbClient adbClient,
            DeviceMiniStatus progressTracker,
            ApplicationEventPublisher publisher,
            AppNoticeService appNoticeService,
            DeviceDriveLetterResolver deviceDriveLetterResolver,
            @Lazy DeviceTracker deviceTracker,
            DeviceSpecMonitor deviceSpecMonitor,
            MassStorageService massStorageService,
            QueueManagerService queueManagerService,
            BodycamCryptoService bodycamCryptoService,
            DatabaseRecoveryService databaseRecoveryService,
            Session session) {
        this.queue = queue;
        this.dataSyncService = dataSyncService;
        this.remoteMediaCleanupService = remoteMediaCleanupService;
        this.dcamMediaIntegrityService = dcamMediaIntegrityService;
        this.deviceMediaLayout = deviceMediaLayout;
        this.userService = userService;
        this.folderManagerService = folderManagerService;
        this.adbClient = adbClient;
        this.deviceMiniStatus = progressTracker;
        this.publisher = publisher;
        this.appNoticeService = appNoticeService;
        this.deviceDriveLetterResolver = deviceDriveLetterResolver;
        this.deviceTracker = deviceTracker;
        this.deviceSpecMonitor = deviceSpecMonitor;
        this.massStorageService = massStorageService;
        this.queueManagerService = queueManagerService;
        this.bodycamCryptoService = bodycamCryptoService;
        this.databaseRecoveryService = databaseRecoveryService;
        this.session = session;
    }

    @Override
    public void run() {
        log.info("Sync worker started");
        while (!shutdownRequested && !Thread.currentThread().isInterrupted()) {
            try {
                DeviceSyncQueue.Entry entry = queue.take();
                processingDevice = true;
                try {
                    processDevice(entry);
                } finally {
                    processingDevice = false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.error("SyncWorker error", e);
            }
        }
        if (!forcedShutdownRequested) {
            log.info("Sync worker stopped gracefully");
        }
    }

    /**
     * Request graceful shutdown. Worker will finish current file then stop.
     */
    public void requestShutdown() {
        shutdownRequested = true;
    }

    public void requestForcedShutdown() {
        forcedShutdownRequested = true;
        shutdownRequested = true;
    }

    /**
     * Returns true when no device lifecycle, including AFTER_SYNC cleanup, is running.
     */
    public boolean isIdleForShutdown() {
        return !processingDevice;
    }

    /**
     * Reset shutdown flag when restarting the worker.
     */
    public void resetShutdownFlag() {
        shutdownRequested = false;
        forcedShutdownRequested = false;
    }

    // -------------------------------------------------------------------------
    // Sync orchestration and preparation
    // -------------------------------------------------------------------------

    // Discover and prepare files for sync from device
    private SyncPreparation prepareSyncFiles(Long deviceId, SyncContext syncContext, boolean autoDelete) {
        String hardwareId = syncContext.hardwareId();
        List<FileRecord> syncedFiles = dataSyncService.loadSyncedFiles(deviceId);
        Set<String> relativeSyncedPaths = new java.util.HashSet<>();
        for (FileRecord syncedFile : syncedFiles) {
            PathResolutionResult resolution = folderManagerService
                    .findAbsolutePathFromNonDriveLetterPath(syncedFile.getSyncedPath(), syncedFile.getFileSize());

            if (!resolution.isFound()) {
                continue;
            }

            try {
                relativeSyncedPaths.add(
                        folderManagerService.toRelativeDataPath(resolution.getPath().toString()));
            } catch (IOException e) {
                log.warn("Invalid syncedPath, resync: {}", syncedFile.getSyncedPath());
            }
        }

        List<String> mediaRoots = new ArrayList<>();
        String legacyInternalRoot = deviceMediaLayout.legacyInternalMediaRoot();
        List<String> remoteFilePaths = new ArrayList<>(findFiles(hardwareId, legacyInternalRoot, FileType.ALL_VALUES));
        mediaRoots.add(legacyInternalRoot);
        String dcamInternalRoot = deviceMediaLayout.dcamInternalMediaRoot();
        remoteFilePaths.addAll(findFiles(hardwareId, dcamInternalRoot, FileType.DCAM_VALUES));
        mediaRoots.add(dcamInternalRoot);

        String ext = getExternalStorage(hardwareId);
        if (ext != null) {
            String externalRoot = deviceMediaLayout.legacyExternalMediaRoot(ext);
            remoteFilePaths.addAll(findFiles(hardwareId, externalRoot, FileType.ALL_VALUES));
            mediaRoots.add(externalRoot);
            String dcamExternalRoot = deviceMediaLayout.dcamExternalMediaRoot(ext);
            remoteFilePaths.addAll(findFiles(hardwareId, dcamExternalRoot, FileType.DCAM_VALUES));
            mediaRoots.add(dcamExternalRoot);
        } else {
            List<String> massStorageFiles = findFilesFromMassStorage(hardwareId);
            if (!massStorageFiles.isEmpty()) {
                remoteFilePaths.addAll(massStorageFiles);
                mediaRoots.add(MassStorageService.MASS_STORAGE_PREFIX);
            }
        }

        LookupCache lookupCache = new LookupCache();
        SyncFileCollection fileCollection = collectSyncFiles(syncContext, remoteFilePaths,
                relativeSyncedPaths,
                lookupCache,
                autoDelete);

        List<SyncFile> filesToBeProcessed = autoDelete ? fileCollection.allSyncFiles()
                : fileCollection.unsyncedFiles();

        return new SyncPreparation(fileCollection, relativeSyncedPaths, lookupCache, filesToBeProcessed,
                mediaRoots);
    }

    private String getExternalStorage(String hardwareId) {
        try {
            return adbClient.getExternalStorage(hardwareId);
        } catch (DeviceDisconnectedException e) {
            disconnectedDevices.add(hardwareId);
            throw new PreflightException(I18n.get(ERROR_DISCONNECTED));
        }
    }

    private List<String> findFilesFromMassStorage(String hardwareId) {
        String driveLetter = deviceDriveLetterResolver.resolve(hardwareId);
        if (driveLetter == null) {
            log.info("[{}] No external storage or mass-storage drive found; continuing with internal files only",
                    hardwareId);
            return List.of();
        }
        driveLetterCache.put(hardwareId, driveLetter);
        log.info("[{}] MassStorage fallback: using drive {}", hardwareId, driveLetter);
        return massStorageService.findFiles(driveLetter, FileType.ALL_VALUES);
    }

    private SyncFileCollection collectSyncFiles(SyncContext syncContext,
            List<String> remoteFilePaths,
            Set<String> syncedPaths,
            LookupCache lookupCache,
            boolean autoDelete) {

        SyncFileBuckets files = new SyncFileBuckets(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>());
        Map<String, RemoteFileState> fileStates = new HashMap<>();
        int alreadySyncedCount = 0;

        String hardwareId = syncContext.hardwareId();
        String driveLetter = driveLetterCache.get(hardwareId);

        for (String path : remoteFilePaths) {
            RemoteFileState state = fileStates.computeIfAbsent(fileStemKey(path), ignored -> new RemoteFileState());
            if (isRemoteMd5Sidecar(path)) {
                state.sidecarPath = path;
                for (String pendingMediaPath : state.pendingMediaPaths) {
                    alreadySyncedCount += collectMediaSyncFile(syncContext, syncedPaths, lookupCache,
                            files, autoDelete, driveLetter,
                            pendingMediaPath, state.sidecarPath);
                }
                state.pendingMediaPaths.clear();
            } else {
                state.hasMedia = true;
                if (dcamMediaIntegrityService.requiresMd5(path) && state.sidecarPath == null) {
                    state.pendingMediaPaths.add(path);
                } else {
                    alreadySyncedCount += collectMediaSyncFile(syncContext, syncedPaths, lookupCache,
                            files, autoDelete, driveLetter,
                            path, state.sidecarPath);
                }
            }
        }

        for (RemoteFileState state : fileStates.values()) {
            for (String pendingMediaPath : state.pendingMediaPaths) {
                alreadySyncedCount += collectMediaSyncFile(syncContext, syncedPaths, lookupCache,
                        files, autoDelete, driveLetter,
                        pendingMediaPath, state.sidecarPath);
            }
            if (!state.hasMedia && state.sidecarPath != null) {
                deleteOrphanSidecar(hardwareId, driveLetter, state.sidecarPath);
            }
        }

        return new SyncFileCollection(files.allSyncFiles(), files.unsyncedFiles(), files.rejectedFiles(),
                files.queueFiles(), alreadySyncedCount);
    }

    private int collectMediaSyncFile(SyncContext syncContext, Set<String> syncedPaths, LookupCache lookupCache,
            SyncFileBuckets files,
            boolean autoDelete, String driveLetter, String path, String sidecarPath) {
        SyncFile syncFile = buildSyncFile(path, syncContext, lookupCache);
        if (syncFile == null) {
            return 0;
        }

        boolean alreadySynced = syncedPaths.contains(syncFile.relativeLocalPath());
        if (dcamMediaIntegrityService.requiresMd5(path)) {
            String expectedMd5 = resolveDcamMd5(syncContext.hardwareId(), driveLetter, path, sidecarPath,
                    autoDelete && alreadySynced);
            if (expectedMd5 == null) {
                SyncFile rejectedFile = withUnqualifiedMd5Failure(syncFile);
                files.rejectedFiles().add(rejectedFile);
                files.queueFiles().add(rejectedFile);
                return 0;
            }
            syncFile = withExpectedMd5(syncFile, expectedMd5);
        }

        files.allSyncFiles().add(syncFile);
        files.queueFiles().add(syncFile);
        if (!alreadySynced) {
            files.unsyncedFiles().add(syncFile);
            return 0;
        }

        return 1;
    }

    private void trackPreparedSyncFiles(String cameraId, SyncPreparation preparation) {
        for (SyncFile file : preparation.fileCollection().queueFiles()) {
            queueManagerService.addFileToSyncTracker(cameraId,
                    nonEncFileName(name(file.remotePath())), file.localPath());
            if (file.failureReason() != null) {
                queueManagerService.markSyncFileFailed(cameraId, file.localPath(), file.failureReason());
            } else if (preparation.syncedPaths().contains(file.relativeLocalPath())) {
                queueManagerService.markSyncFileCompleted(cameraId, file.localPath());
            }
        }
    }

    private String resolveDcamMd5(String hardwareId, String driveLetter, String mediaPath,
            String sidecarPath, boolean verifyRemote) {
        try {
            return verifyRemote
                    ? dcamMediaIntegrityService.qualifiedMd5(hardwareId, mediaPath, sidecarPath, driveLetter)
                    : dcamMediaIntegrityService.expectedMd5(hardwareId, mediaPath, sidecarPath, driveLetter);
        } catch (DeviceDisconnectedException e) {
            disconnectedDevices.add(hardwareId);
            throw new PreflightException(I18n.get(ERROR_DISCONNECTED));
        }
    }

    // Delete an orphan .md5 sidecar file (no corresponding media file).
    private void deleteOrphanSidecar(String hardwareId, String driveLetter, String path) {
        if (path.startsWith(MassStorageService.MASS_STORAGE_PREFIX)) {
            if (driveLetter != null) {
                massStorageService.deleteFile(driveLetter, path);
            }
        } else {
            adbClient.deleteRemoteFile(hardwareId, path);
        }
    }

    // Build SyncFile from remote path, validating user permissions and database
    // references. Size is retrieved later only for unsynced files.
    // Returns null if relative path cannot be determined or validation fails.
    private SyncFile buildSyncFile(String path, SyncContext syncContext, LookupCache lookupCache) {
        String type = extractType(path);
        FileInfo info = FileInfo.parse(name(path), 0, type);

        if (info == null || !syncContext.canSync(info.cameraId())) {
            return null;
        }

        String localPath = resolveLocalPath(info, path, syncContext.saveDir());
        if (localPath == null
                || lookupCache.deviceId(info.cameraId()) == null
                || lookupCache.userId(info.username()) == null) {
            return null;
        }

        // Fail fast if relative path cannot be determined
        String relativeLocalPath;
        try {
            relativeLocalPath = folderManagerService.toRelativeDataPath(localPath);
        } catch (IOException e) {
            log.warn("Failed to convert to relative path, skipping file: {}", localPath);
            return null;
        }

        return new SyncFile(path, localPath, relativeLocalPath, info, null, null);
    }

    private SyncFile withExpectedMd5(SyncFile file, String expectedMd5) {
        return new SyncFile(file.remotePath(), file.localPath(), file.relativeLocalPath(), file.info(), expectedMd5,
                file.failureReason());
    }

    private SyncFile withUnqualifiedMd5Failure(SyncFile file) {
        return new SyncFile(file.remotePath(), file.localPath(), file.relativeLocalPath(), file.info(),
                file.expectedMd5(), ERROR_MD5_UNQUALIFIED);
    }

    private List<String> findFiles(String hardwareId, String root, List<String> types) {
        try {
            return adbClient.findFiles(hardwareId, root, types);
        } catch (DeviceDisconnectedException e) {
            disconnectedDevices.add(hardwareId);
            throw new PreflightException(I18n.get(ERROR_DISCONNECTED));
        }
    }

    // Build local file path from FileInfo and remote path structure using captured
    // saveDir.
    private String resolveLocalPath(FileInfo info, String remotePath, File saveDir) {
        String[] parts = remotePath.split("/");
        if (parts.length < 3)
            return null;

        if (saveDir == null)
            return null;

        File dir = new File(new File(saveDir, info.username()), info.type());
        return new File(dir, nonEncFileName(parts[parts.length - 1])).getAbsolutePath();
    }

    // Strip the encrypted filename marker so local records show the playable media
    // name.
    private String nonEncFileName(String remoteFileName) {
        int extensionIndex = remoteFileName.lastIndexOf('.');
        if (extensionIndex <= 0) {
            return remoteFileName;
        }

        String baseName = remoteFileName.substring(0, extensionIndex);
        if (!baseName.endsWith(AppConstants.BODYCAM_ENCRYPTED_FILENAME_MARKER)) {
            return remoteFileName;
        }

        return baseName.substring(0, baseName.length() - AppConstants.BODYCAM_ENCRYPTED_FILENAME_MARKER.length())
                + remoteFileName.substring(extensionIndex);
    }

    private static String removeExtension(String path) {
        int lastSeparator = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        int lastDot = path.lastIndexOf('.');
        return lastDot > lastSeparator + 1 ? path.substring(0, lastDot) : path;
    }

    private static String fileStemKey(String path) {
        return removeExtension(path).toLowerCase(Locale.ROOT);
    }

    private static boolean isRemoteMd5Sidecar(String path) {
        int extensionStart = path.length() - AppConstants.REMOTE_MD5_EXTENSION.length();
        return extensionStart >= 0
                && path.regionMatches(true, extensionStart, AppConstants.REMOTE_MD5_EXTENSION, 0,
                        AppConstants.REMOTE_MD5_EXTENSION.length());
    }

    // Extract canonical folder type from any supported remote path layout.
    private String extractType(String remotePath) {
        String[] parts = remotePath.split("/");
        for (int index = parts.length - 2; index >= 0; index--) {
            String type = FileType.canonicalValue(parts[index]);
            if (type != null) {
                return type;
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Device-level sync flow
    // -------------------------------------------------------------------------

    private void processDevice(DeviceSyncQueue.Entry entry) {
        String hardwareId = entry.hardwareId();
        SyncContext syncContext = entry.context();
        long startedAt = System.currentTimeMillis();
        saveRecoveryDeferred = false;

        try {
            Long deviceId = dataSyncService.resolveDeviceId(syncContext.cameraId());
            if (deviceId == null)
                return;

            String deviceName = syncContext.deviceName();
            queueManagerService.markDeviceSyncProcessing(syncContext.cameraId());
            adbClient.executeServiceRules(hardwareId, ServiceRulePhase.BEFORE_SYNC);
            adbClient.setUsbFunctionsNone(hardwareId);

            boolean autoDelete = syncContext.autoDelete();

            SyncPreparation preparedSyncFiles = prepareSyncFiles(deviceId, syncContext, autoDelete);

            int totalRemoteFileCount = preparedSyncFiles.fileCollection().allSyncFiles().size()
                    + preparedSyncFiles.fileCollection().rejectedFiles().size();

            SyncCounters counters = new SyncCounters(
                    totalRemoteFileCount,
                    autoDelete ? 0 : preparedSyncFiles.fileCollection().alreadySyncedCount(),
                    preparedSyncFiles.fileCollection().rejectedFiles().size());

            if (counters.passed > 0) {
                log.info("Skipped {} already synced files", counters.passed);
            }

            updateSyncProgress(syncContext.cameraId(), counters);
            trackPreparedSyncFiles(syncContext.cameraId(), preparedSyncFiles);
            List<SyncFile> failedList = new ArrayList<>();
            boolean shouldRetryFailures = processSyncFiles(syncContext, preparedSyncFiles, failedList, counters);

            if (shouldRetryFailures && !failedList.isEmpty()) {
                retryFailed(syncContext, preparedSyncFiles, failedList, counters);
            }
            failedList.addAll(preparedSyncFiles.fileCollection().rejectedFiles());

            // Clean up empty date-folders if both parent and child settings are enabled
            if (syncContext.autoDelete() && syncContext.deleteEmptyDateFolders()
                    && !isDeviceDead(hardwareId)) {
                String driveLetter = driveLetterCache.get(hardwareId);
                remoteMediaCleanupService.cleanupEmptyDateFolders(hardwareId,
                        preparedSyncFiles.mediaRoots(), driveLetter);
            }

            long elapsedMs = System.currentTimeMillis() - startedAt;
            log.info("Finished sync for {}: total={}, passed={}, failed={}, elapsedMs={}",
                    hardwareId, counters.total, counters.passed, counters.failed, elapsedMs);

            // Update database
            dataSyncService.markDeviceSyncCompleted(syncContext.cameraId());

            databaseRecoveryService.backupSourceToBackup();

            if (syncContext.autoDelete() && !isDeviceDead(syncContext.hardwareId())) {
                refreshDeviceSpec(syncContext);
            }

            // Update UI
            queueManagerService.markDeviceSyncCompleted(syncContext.cameraId(), counters.total, counters.passed,
                    counters.failed);

            if (counters.failed > 0 && !shutdownRequested) {
                showSyncFailureSummary(syncContext, deviceName, counters, failedList);
            }
        } catch (PreflightException e) {
            log.warn("Aborting sync for {} before file processing: {}", hardwareId, e.getMessage());
            deviceMiniStatus.markCancelled(syncContext.cameraId());
            queueManagerService.removeDeviceFromSyncTracker(syncContext.cameraId());
            appNoticeService.showError(e.getMessage());
        } finally {
            disconnectedDevices.remove(hardwareId);
            driveLetterCache.remove(hardwareId);
            queue.done(syncContext.cameraId());
            if (!isDeviceDead(syncContext.hardwareId())) {
                adbClient.executeServiceRules(hardwareId, ServiceRulePhase.AFTER_SYNC);
            }
        }
    }

    /**
     * Refreshes the displayed device spec after remote files are deleted.
     */
    private void refreshDeviceSpec(SyncContext syncContext) {

        try {
            DeviceSpec deviceSpec = deviceSpecMonitor.getDeviceSpecInfo(syncContext.hardwareId());
            publisher.publishEvent(new DeviceSpecUpdatedEvent(
                    syncContext.cameraId(),
                    deviceSpec));
        } catch (Exception e) {
            log.warn("Failed to refresh device spec after auto-delete for {}: {}",
                    syncContext.hardwareId(), e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Per-file processing pipeline
    // -------------------------------------------------------------------------

    // Process each file in the sync list
    private boolean processSyncFiles(SyncContext syncContext, SyncPreparation prep,
            List<SyncFile> failedList, SyncCounters counters) {

        String hardwareId = syncContext.hardwareId();
        List<SyncFile> filesToBeProcessed = prep.filesToBeProcessed();
        int i = 0;
        while (i < filesToBeProcessed.size()) {
            SyncFile file = filesToBeProcessed.get(i);

            if (!checkCanContinueProcessing(syncContext.cameraId(), hardwareId, filesToBeProcessed, i, failedList,
                    counters)) {
                return false;
            }

            logProcessingFile(file, counters);

            FileProcessingResult result = processSingleFile(syncContext, prep, i, file, counters);

            if (result.shouldAbort() || isDeviceDead(hardwareId)) {
                abortAndFailRemaining(syncContext.cameraId(), hardwareId, result, filesToBeProcessed, i, failedList,
                        counters);
                return false;
            }

            if (result.contextUpdated()) {
                syncContext = result.updatedContext();
                rebaseRemainingSyncFiles(filesToBeProcessed, i, syncContext.saveDir());
                rebaseRemainingSyncFiles(failedList, 0, syncContext.saveDir());
            }

            if (!result.shouldRetry()) {
                i++;

                if (result.isSuccess()) {
                    recordFileSyncSuccess(syncContext.cameraId(), file, counters);
                } else {
                    handleFailedFileSync(file, result, failedList);
                }
            }
        }

        return true;
    }

    // Abort the sync loop if the result requests abort or the device is dead,
    // failing all remaining files in one pass.
    private void abortAndFailRemaining(String cameraId, String hardwareId, FileProcessingResult result,
            List<SyncFile> filesToBeProcessed, int index, List<SyncFile> failedList, SyncCounters counters) {
        String reason = result.getFailureReason();
        if (reason == null) {
            reason = isDeviceDead(hardwareId) ? ERROR_DISCONNECTED : ERROR_UNKNOWN;
        }
        failRemaining(cameraId, hardwareId, filesToBeProcessed, index, failedList, counters, reason);
    }

    // Classify a failed file result and add it to the failed list.
    private void handleFailedFileSync(SyncFile file, FileProcessingResult result, List<SyncFile> failedList) {
        String reason;
        reason = result.getFailureReason() != null ? result.getFailureReason() : ERROR_UNKNOWN;
        failedList
                .add(new SyncFile(file.remotePath(), file.localPath(), file.relativeLocalPath(), file.info(),
                        file.expectedMd5(), reason));
        log.debug("Added to retry list: {}. Reason: {}", file.localPath(), reason);
    }

    // Update counters, log, and notify queue/progress tracker after a successful
    // file sync.
    private void recordFileSyncSuccess(String cameraId, SyncFile file, SyncCounters counters) {
        counters.passed++;
        queueManagerService.markSyncFileCompleted(cameraId, file.localPath());
        updateSyncProgress(cameraId, counters);
    }

    private void logProcessingFile(SyncFile file, SyncCounters counters) {
        if (log.isInfoEnabled()) {
            int current = counters.passed + counters.failed + 1;
            log.info("Processing file ({}/{}): {}", current, counters.total, name(file.remotePath()));
        }
    }

    /**
     * Process a single file and return the result indicating next action.
     */
    private FileProcessingResult processSingleFile(SyncContext syncContext, SyncPreparation prep,
            int index, SyncFile file, SyncCounters counters) {

        String hardwareId = syncContext.hardwareId();
        if (handleAlreadySyncedFile(syncContext, prep.syncedPaths(), file)) {
            return FileProcessingResult.success();
        }

        if (!folderManagerService.isSyncDirAccessible(syncContext.saveDir())) {
            return handleSyncDirInaccessible(syncContext, index);
        }

        SyncFile sizedFile;
        try {
            sizedFile = withResolvedRemoteSize(hardwareId, file);
        } catch (DeviceDisconnectedException e) {
            disconnectedDevices.add(hardwareId);
            return FileProcessingResult.failure(ERROR_DISCONNECTED);
        } catch (IOException e) {
            return FileProcessingResult.failure(ERROR_REMOTE_SIZE_UNAVAILABLE);
        }

        List<SyncFile> filesToBeProcessed = prep.filesToBeProcessed();
        filesToBeProcessed.set(index, sizedFile);

        file = sizedFile;

        long requiredBytes = requiredBytesForSync(file);
        if (!prep.syncedPaths().contains(file.relativeLocalPath())
                && requiredBytes > 0
                && !folderManagerService.hasSufficientSpace(syncContext.saveDir(), requiredBytes)) {
            return handleInsufficientSpace(syncContext, filesToBeProcessed, index, requiredBytes);
        }

        // Mark as processing before attempting
        queueManagerService.markSyncFileProcessing(syncContext.cameraId(), file.localPath());

        return processFile(syncContext, prep, file, counters);
    }

    private FileProcessingResult processFile(SyncContext syncContext, SyncPreparation prep,
            SyncFile file, SyncCounters counters) {

        String hardwareId = syncContext.hardwareId();
        LookupCache lookupCache = prep.lookupCache();

        Set<String> syncedPaths = prep.syncedPaths();

        Long dId = lookupCache.deviceId(file.info().cameraId());
        Long uId = lookupCache.userId(file.info().username());
        if (dId == null || uId == null) {
            String reason = dId == null ? ERROR_DEVICE_NOT_FOUND : ERROR_USER_NOT_FOUND;
            return FileProcessingResult.failure(reason);
        }

        PullResult result = pullAndVerify(hardwareId, file.remotePath(), file.localPath(), file.info().size(),
                file.expectedMd5());
        if (result.isSuccess()) {
            String nonDriverLetterSyncedPath = FileUtil.stripDriveLetter(file.localPath());
            FileInfo outputInfo = new FileInfo(file.info().cameraId(), file.info().username(),
                    file.info().createDate(), result.outputSize(), file.info().type());
            dataSyncService.saveFile(uId, dId, nonEncFileName(name(file.remotePath())), nonDriverLetterSyncedPath,
                    outputInfo);
            syncedPaths.add(file.relativeLocalPath());
            logSyncedFile(file.localPath(), counters.passed + 1, counters.total);

            publisher.publishEvent(new FileSyncCompletedEvent(hardwareId, nonDriverLetterSyncedPath));

            if (syncContext.autoDelete()) {
                remoteMediaCleanupService.deleteRemoteFile(hardwareId, file.remotePath(),
                        driveLetterCache.get(hardwareId));
            }
            return FileProcessingResult.success();
        }
        if (result.failureReason() != null && result.failureReason().equals(ERROR_DISCONNECTED)) {
            // If device disconnected during file processing, abort immediately without
            // retry
            return FileProcessingResult.abort(result.failureReason());
        }
        return FileProcessingResult.failure(result.failureReason());
    }

    // Pull file from device and verify size and optional DCAM MD5.
    private PullResult pullAndVerify(String hardwareId, String remotePath, String localPath, long expectedSize,
            String expectedMd5) {
        String tempPath = localPath + AppConstants.TMP_EXTENSION;
        String decryptedTempPath = localPath + ".dec" + AppConstants.TMP_EXTENSION;
        boolean moveSucceeded = false;
        try {
            PullResult result = folderManagerService
                    .withSpecificDirPrepared(new File(tempPath).getParentFile(),
                            () -> pullAndVerifyInternal(hardwareId, remotePath, tempPath, expectedSize));
            if (result.isSuccess() && expectedMd5 != null
                    && !dcamMediaIntegrityService.matchesLocalFile(Path.of(tempPath), expectedMd5)) {
                log.warn("DCAM video MD5 changed during transfer: {}", remotePath);
                return PullResult.failure(ERROR_MD5_MISMATCH);
            }
            if (result.isSuccess()) {
                String sourcePath = tempPath;
                if (isEncryptedRemoteFile(remotePath)) {
                    sourcePath = decryptPulledEncryptedFile(remotePath, tempPath, decryptedTempPath);
                    cleanupIncompleteFile(tempPath);
                }
                long outputSize = Files.size(Path.of(sourcePath));
                Files.move(Path.of(sourcePath), Path.of(localPath), StandardCopyOption.REPLACE_EXISTING);
                moveSucceeded = true;
                return PullResult.success(outputSize);
            }
            return result;
        } catch (AccessDeniedException e) {
            log.warn("Exception during pullAndVerify for {} -> {}: {}", name(remotePath), localPath, e.getMessage(),
                    e);
            return PullResult.failure(ERROR_PERMISSION_DENIED);
        } catch (Exception e) {
            if (log.isWarnEnabled()) {
                log.warn("Exception during pullAndVerify for {} -> {}: {}", name(remotePath), localPath, e.getMessage(),
                        e);
            }
            return PullResult.failure(ERROR_EXCEPTION);
        } finally {
            if (!moveSucceeded) {
                cleanupIncompleteFile(tempPath);
                cleanupIncompleteFile(decryptedTempPath);
            }
        }
    }

    private String decryptPulledEncryptedFile(String remotePath, String encryptedTempPath, String decryptedTempPath) {
        if (!deleteExistingFile(decryptedTempPath)) {
            throw new IllegalStateException("Cannot prepare decrypted temp file: " + decryptedTempPath);
        }
        bodycamCryptoService.decryptMediaFile(Path.of(encryptedTempPath), Path.of(decryptedTempPath));
        if (log.isDebugEnabled()) {
            log.debug("Decrypted encrypted sync file {} -> {}", name(remotePath), decryptedTempPath);
        }
        return decryptedTempPath;
    }

    private PullResult pullAndVerifyInternal(String hardwareId, String remotePath, String localPath,
            long expectedSize) {
        File f = new File(localPath);

        if (!deleteExistingFile(localPath)) {
            if (log.isWarnEnabled()) {
                log.warn("Failed to delete existing file before pull: {}", localPath);
            }
            return PullResult.failure(ERROR_PERMISSION_DENIED);
        }

        PullResult pullResult = pullFile(hardwareId, remotePath, localPath);
        if (!pullResult.isSuccess()) {
            if (log.isWarnEnabled()) {
                log.warn("ADB pull failed for: {} -> {} - Reason: {}", name(remotePath), localPath,
                        I18n.get(pullResult.failureReason()));
            }
            return pullResult;
        }

        if (!f.exists()) {
            if (log.isWarnEnabled()) {
                File parent = f.getParentFile();
                log.warn("File not created after successful pull: {} (parent exists: {}, parent writable: {})",
                        localPath, parent != null && parent.exists(), parent != null && parent.canWrite());
            }
            return PullResult.failure(ERROR_FILE_NOT_CREATED);
        }

        return verifyFileSize(f, expectedSize, remotePath);
    }

    private PullResult pullFile(String hardwareId, String remotePath, String localPath) {
        // Fail fast if device disconnected to avoid unnecessary ADB operations
        if (isDeviceDead(hardwareId)) {
            return PullResult.failure(ERROR_DISCONNECTED);
        }

        if (remotePath.startsWith(MassStorageService.MASS_STORAGE_PREFIX)) {
            String driveLetter = driveLetterCache.get(hardwareId);
            if (driveLetter == null) {
                return PullResult.failure(ERROR_TRANSFER);
            }
            boolean success = massStorageService.copyFile(driveLetter, remotePath, localPath);
            return success ? PullResult.success() : PullResult.failure(ERROR_TRANSFER);
        }
        try {
            boolean success = adbClient.pullFile(hardwareId, remotePath, localPath);
            return success ? PullResult.success() : PullResult.failure(ERROR_ADB_PULL_FAILED);
        } catch (DeviceDisconnectedException e) {
            disconnectedDevices.add(hardwareId);
            return PullResult.failure(ERROR_DISCONNECTED);
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().startsWith(AdbClient.ERR_DEVICE_NOT_FOUND)) {
                return PullResult.failure(ERROR_BAD_CONNECTION);
            }
            return PullResult.failure(ERROR_ADB_PULL_FAILED);
        }
    }

    // -------------------------------------------------------------------------
    // Retry flow
    // -------------------------------------------------------------------------

    // Retry failed file transfers up to MAX_RETRY times, updating counters directly
    private void retryFailed(SyncContext syncContext, SyncPreparation prep,
            List<SyncFile> failedList,
            SyncCounters counters) {

        String hardwareId = syncContext.hardwareId();
        List<SyncFile> failedFilesRemaining = new ArrayList<>();

        int i = 0;
        while (i < failedList.size()) {
            SyncFile file = failedList.get(i);

            if (shouldAbortRetry(hardwareId)) {
                handleAbortedRetry(syncContext.cameraId(), hardwareId, failedList, file, failedFilesRemaining,
                        counters);
                return;
            }

            FileProcessingResult result = retryFileWithAttempts(failedList, i, prep, syncContext, counters);

            if (result.shouldAbort()) {
                handleAbortedRetry(syncContext.cameraId(), hardwareId, failedList, file, failedFilesRemaining,
                        counters);
                return;
            }

            // Update queue status based on result
            if (result.isSuccess()) {
                counters.passed++;
                queueManagerService.markSyncFileCompleted(syncContext.cameraId(), file.localPath());
            } else {
                counters.failed++;
                failedFilesRemaining.add(file);
                showErrorNotification(file);
                String reason = result.getFailureReason() != null ? result.getFailureReason() : ERROR_UNKNOWN;
                queueManagerService.markSyncFileFailed(syncContext.cameraId(), file.localPath(), reason);
            }
            if (!result.shouldRetry()) {
                i++;
                updateSyncProgress(syncContext.cameraId(), counters);
            }
        }

        logFailedFiles(failedFilesRemaining);
    }

    // Attempt to retry a single file up to MAX_RETRY times
    private FileProcessingResult retryFileWithAttempts(List<SyncFile> failedList, int index, SyncPreparation prep,
            SyncContext syncContext, SyncCounters counters) {
        String hardwareId = syncContext.hardwareId();
        SyncFile file = failedList.get(index);
        FileProcessingResult result = FileProcessingResult.failure(ERROR_UNKNOWN);
        int attempt = 1;
        while (attempt <= AppConstants.MAX_RETRY) {
            result = processSingleFile(syncContext, prep, index, file, counters);

            if (result.shouldAbort()) {
                logOneRetryAbortion(hardwareId, file);
                return result;
            }

            if (result.isSuccess()) {
                return result;
            } else {
                if (isDeviceDead(hardwareId)) {
                    // If device disconnected during retry, abort immediately without further
                    // attempts
                    return result;
                } else {
                    logRetryAttemptFailure(attempt, file);
                }
            }

            if (result.contextUpdated()) {
                syncContext = result.updatedContext();
                rebaseRemainingSyncFiles(failedList, index, syncContext.saveDir());
            }

            if (!result.shouldRetry()) {
                attempt++;
            }
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Storage recovery handling
    // -------------------------------------------------------------------------

    /**
     * Handle sync directory inaccessibility during file processing.
     */
    private FileProcessingResult handleSyncDirInaccessible(SyncContext syncContext, int index) {
        String hardwareId = syncContext.hardwareId();
        if (log.isWarnEnabled()) {
            log.warn("[{}] Sync directory became inaccessible during sync: {}",
                    hardwareId,
                    syncContext.saveDir() != null ? syncContext.saveDir().getAbsolutePath() : "null");
        }
        log.debug(
                "DataSyncWorker.handleSyncDirInaccessible firing StorageUnavailableEvent: target={} reason={} device={}",
                FolderType.SYNC, StorageIssueReason.DRIVE_UNAVAILABLE, hardwareId);
        publisher.publishEvent(
                new StorageUnavailableEvent(FolderType.SYNC, StorageIssueReason.DRIVE_UNAVAILABLE));

        // Non-admin users cannot change sync directory, wait for alert dismissal then
        // fail
        if (!session.isAdmin()) {
            if (log.isWarnEnabled()) {
                log.warn(
                        "[{}] Non-admin user cannot recover from inaccessible sync directory, waiting for alert dismissal",
                        hardwareId);
            }
            waitForStorageAlertDismissal(hardwareId);
            return FileProcessingResult.abort(ERROR_STORAGE_UNAVAILABLE);
        }

        SyncContext resumedContext = waitForSyncDirRecovery(hardwareId, syncContext, 0L);
        if (resumedContext == null) {
            if (log.isWarnEnabled()) {
                log.warn("[{}] Sync directory recovery aborted while waiting for accessible sync dir",
                        hardwareId);
            }
            return FileProcessingResult.abort(ERROR_STORAGE_UNAVAILABLE);
        }
        if (log.isInfoEnabled()) {
            log.info("[{}] Sync directory recovered, resuming sync from index {} using {}",
                    hardwareId,
                    index,
                    resumedContext.saveDir() != null ? resumedContext.saveDir().getAbsolutePath() : "null");
        }
        return FileProcessingResult.retryWithContext(resumedContext);
    }

    private SyncFile withResolvedRemoteSize(String hardwareId, SyncFile file) throws IOException {
        long remoteSize = getRemoteSize(hardwareId, file.remotePath());
        return createFileWithSize(file, remoteSize);
    }

    // Create a new SyncFile with updated size information
    private SyncFile createFileWithSize(SyncFile file, long size) {
        FileInfo updatedInfo = new FileInfo(file.info().cameraId(), file.info().username(),
                file.info().createDate(), size, file.info().type());
        return new SyncFile(file.remotePath(), file.localPath(), file.relativeLocalPath(), updatedInfo,
                file.expectedMd5(), null);
    }

    // Encrypted files need space for pulled encrypted temp and decrypted temp.
    private long requiredBytesForSync(SyncFile file) {
        long size = file.info().size();
        if (size <= 0 || !isEncryptedRemoteFile(file.remotePath())) {
            return size;
        }
        return size > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : size * 2;
    }

    private boolean isEncryptedRemoteFile(String remotePath) {
        return !nonEncFileName(name(remotePath)).equals(name(remotePath));
    }

    // Get remote file size strictly.
    // Throws DeviceDisconnectedException if device disconnected, IOException
    // otherwise.
    private long getRemoteSize(String hardwareId, String remotePath) throws IOException, DeviceDisconnectedException {
        if (remotePath.startsWith(MassStorageService.MASS_STORAGE_PREFIX)) {
            String driveLetter = driveLetterCache.get(hardwareId);
            if (driveLetter == null) {
                throw new IOException("Mass storage drive letter is missing");
            }

            long size = massStorageService.getFileSize(driveLetter, remotePath);
            if (size < 0) {
                throw new IOException("Mass storage size unavailable");
            }
            return size;
        }
        try {
            long size = adbClient.getRemoteSize(hardwareId, remotePath);
            if (size < 0) {
                throw new IOException("ADB returned negative size");
            }
            return size;
        } catch (DeviceDisconnectedException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to read remote size", e);
        }
    }

    /**
     * Handle insufficient space during file processing.
     */
    private FileProcessingResult handleInsufficientSpace(SyncContext syncContext,
            List<SyncFile> filesToBeProcessed, int index, long requiredBytes) {
        String hardwareId = syncContext.hardwareId();
        if (log.isWarnEnabled()) {
            log.warn("[{}] Insufficient space detected for {} (required={} bytes, saveDir={})",
                    hardwareId,
                    name(filesToBeProcessed.get(index).remotePath()),
                    requiredBytes,
                    syncContext.saveDir() != null ? syncContext.saveDir().getAbsolutePath() : "null");
        }
        log.debug(
                "DataSyncWorker.handleInsufficientSpace firing StorageUnavailableEvent: target={} reason={} requiredBytes={} device={}",
                FolderType.SYNC, StorageIssueReason.LOW_SPACE, requiredBytes, hardwareId);
        publisher.publishEvent(
                new StorageUnavailableEvent(FolderType.SYNC, StorageIssueReason.LOW_SPACE, requiredBytes));

        // Non-admin users cannot change save directory, wait for alert dismissal then
        // fail
        if (!session.isAdmin()) {
            if (log.isWarnEnabled()) {
                log.warn("[{}] Non-admin user cannot recover from insufficient space, waiting for alert dismissal",
                        hardwareId);
            }
            waitForStorageAlertDismissal(hardwareId);
            return FileProcessingResult.abort(ERROR_STORAGE_FULL);
        }

        SyncContext resumedContext = waitForSyncDirRecovery(hardwareId, syncContext, requiredBytes);
        if (resumedContext == null) {
            if (log.isWarnEnabled()) {
                log.warn("[{}] Sync directory recovery aborted while waiting for enough free space",
                        hardwareId);
            }
            return FileProcessingResult.abort(ERROR_STORAGE_FULL);
        }
        if (log.isInfoEnabled()) {
            log.info("[{}] Sync directory has recovered capacity, resuming sync from index {} using {}",
                    hardwareId,
                    index,
                    resumedContext.saveDir() != null ? resumedContext.saveDir().getAbsolutePath() : "null");
        }
        return FileProcessingResult.retryWithContext(resumedContext);
    }

    /**
     * Wait for non-admin user to dismiss storage unavailable alert.
     * Blocks until StorageRecoveryDeferredEvent is fired.
     */
    private void waitForStorageAlertDismissal(String hardwareId) {
        synchronized (recoveryLock) {
            saveRecoveryDeferred = false;

            while (!saveRecoveryDeferred && !shutdownRequested && !Thread.currentThread().isInterrupted()
                    && !isDeviceDead(hardwareId)) {
                try {
                    recoveryLock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            if (log.isDebugEnabled()) {
                log.debug("[{}] Storage alert dismissed", hardwareId);
            }
        }
    }

    private SyncContext waitForSyncDirRecovery(String hardwareId,
            SyncContext currentContext,
            long requiredBytes) {
        synchronized (recoveryLock) {
            saveRecoveryDeferred = false;
            saveRecoveryRestored = false;
        }

        while (shouldContinueRecoveryWait(hardwareId)) {
            if (!waitForRecoverySignal(hardwareId)) {
                return null;
            }

            if (isRecoveryDeferred(hardwareId)) {
                return null;
            }

            File latestSyncDir = folderManagerService.getSyncDir();
            if (!isRecoveredSyncDirReady(latestSyncDir, requiredBytes)) {
                logRecoveryDirNotReady(hardwareId, latestSyncDir, requiredBytes);
                synchronized (recoveryLock) {
                    saveRecoveryRestored = false;
                }
                continue;
            }

            return buildRecoveredContext(currentContext, latestSyncDir, requiredBytes);
        }
        return null;
    }

    private boolean waitForRecoverySignal(String hardwareId) {
        synchronized (recoveryLock) {
            while (!saveRecoveryDeferred
                    && !saveRecoveryRestored
                    && shouldContinueRecoveryWait(hardwareId)) {
                try {
                    recoveryLock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return !Thread.currentThread().isInterrupted();
        }
    }

    private boolean isRecoveryDeferred(String hardwareId) {
        if (!saveRecoveryDeferred) {
            return false;
        }
        if (log.isDebugEnabled()) {
            log.debug("[{}] Recovery wait canceled because user selected 'Later'", hardwareId);
        }
        return true;
    }

    private void logRecoveryDirNotReady(String hardwareId, File latestSyncDir, long requiredBytes) {
        if (log.isDebugEnabled()) {
            log.debug("[{}] Recovery signal received but sync directory is not ready yet. dir={} requiredBytes={}",
                    hardwareId,
                    latestSyncDir != null ? latestSyncDir.getAbsolutePath() : "null",
                    requiredBytes);
        }
    }

    private SyncContext buildRecoveredContext(SyncContext currentContext, File latestSyncDir,
            long requiredBytes) {
        String hardwareId = currentContext.hardwareId();
        if (log.isInfoEnabled()) {
            log.info(
                    "[{}] Sync directory recovery completed. activeSyncDir={} requiredBytes={}",
                    hardwareId,
                    latestSyncDir.getAbsolutePath(),
                    requiredBytes);
        }
        return new SyncContext(
                latestSyncDir,
                currentContext.autoDelete(),
                currentContext.deleteEmptyDateFolders(),
                currentContext.deviceName(),
                hardwareId,
                currentContext.cameraId());
    }

    /**
     * Validate that the recovered sync directory is accessible and has enough free
     * space.
     */
    private boolean isRecoveredSyncDirReady(File syncDir, long requiredBytes) {
        if (syncDir == null || !folderManagerService.isSyncDirAccessible(syncDir)) {
            return false;
        }
        return requiredBytes <= 0 || folderManagerService.hasSufficientSpace(syncDir, requiredBytes);
    }

    /**
     * Check if recovery wait loop should continue.
     */
    private boolean shouldContinueRecoveryWait(String hardwareId) {
        return !shutdownRequested && !Thread.currentThread().isInterrupted() && !isDeviceDead(hardwareId);
    }

    private void rebaseRemainingSyncFiles(List<SyncFile> syncFiles, int fromIndex, File newSaveDir) {
        for (int i = fromIndex; i < syncFiles.size(); i++) {
            SyncFile file = syncFiles.get(i);
            String rebasedLocalPath = resolveLocalPath(file.info(), file.remotePath(), newSaveDir);
            if (rebasedLocalPath == null) {
                continue;
            }

            String rebasedRelativePath;
            try {
                rebasedRelativePath = folderManagerService.toRelativeDataPath(rebasedLocalPath);
            } catch (IOException e) {
                rebasedRelativePath = file.relativeLocalPath();
            }

            syncFiles.set(i,
                    new SyncFile(file.remotePath(), rebasedLocalPath, rebasedRelativePath, file.info(),
                            file.expectedMd5(), null));

        }
    }

    // -------------------------------------------------------------------------
    // Abort/failure bookkeeping
    // -------------------------------------------------------------------------

    /**
     * Check if processing can continue or should abort due to shutdown/disconnect.
     */
    private boolean checkCanContinueProcessing(String cameraId, String hardwareId, List<SyncFile> syncFiles, int index,
            List<SyncFile> failedList, SyncCounters counters) {
        if (shutdownRequested || Thread.currentThread().isInterrupted() || isDeviceDead(hardwareId)) {
            String abortReason;
            String failureReason;

            if (isDeviceDead(hardwareId)) {
                abortReason = "Device disconnected";
                failureReason = ERROR_DISCONNECTED;
            } else if (shutdownRequested) {
                abortReason = "Shutdown requested";
                failureReason = ERROR_EXCEPTION;
            } else {
                abortReason = "Thread interrupted";
                failureReason = ERROR_EXCEPTION;
            }

            if (log.isWarnEnabled()) {
                log.warn("[{}] {}. Breaking sync file loop", hardwareId, abortReason);
            }
            failRemaining(cameraId, hardwareId, syncFiles, index, failedList, counters, failureReason);
            return false;
        }
        return true;
    }

    private void failRemaining(String cameraId, String hardwareId, List<SyncFile> syncFiles, int fromIndex,
            List<SyncFile> failedList, SyncCounters counters, String reason) {
        int remainingCount = counters.total - counters.passed - counters.failed;
        int existingFailedCount = counters.failed;
        failRemainingFiles(cameraId, syncFiles, fromIndex, failedList, reason);

        counters.failed = existingFailedCount + failedList.size();

        updateSyncProgress(cameraId, counters);

        if (log.isWarnEnabled()) {
            log.warn("[{}] sync aborted. Marked remaining {} files as failed without retry",
                    hardwareId,
                    remainingCount);
        }
    }

    private void failRemainingFiles(String cameraId, List<SyncFile> syncFiles,
            int fromIndex, List<SyncFile> failedList, String reason) {
        for (int i = fromIndex; i < syncFiles.size(); i++) {
            SyncFile remaining = syncFiles.get(i);
            failedList.add(new SyncFile(
                    remaining.remotePath(),
                    remaining.localPath(),
                    remaining.relativeLocalPath(),
                    remaining.info(),
                    remaining.expectedMd5(),
                    reason));
        }
        for (SyncFile failedFile : failedList) {
            reason = failedFile.failureReason() != null ? failedFile.failureReason() : reason;
            queueManagerService.markSyncFileFailed(cameraId, failedFile.localPath(), reason);
        }
    }

    private void cleanupIncompleteFile(String localPath) {
        boolean deleted = deleteExistingFile(localPath);
        if (deleted && log.isDebugEnabled()) {
            log.debug("Cleaned up left-over file: {}", localPath);
        }
        if (!deleted && log.isDebugEnabled()) {
            log.debug("Failed to clean up left-over file: {}", localPath);
        }
    }

    private boolean deleteExistingFile(String path) {
        Path filePath = Path.of(path);
        if (Files.exists(filePath)) {
            try {
                Files.delete(filePath);
            } catch (IOException e) {
                if (log.isWarnEnabled()) {
                    log.warn("Failed to delete file: {} message: {}", path, e.getMessage());
                }
                return false;
            }
        }
        return true;
    }

    private PullResult verifyFileSize(File file, long expectedSize, String remotePath) {
        long actualSize = file.length();

        if (actualSize != expectedSize) {
            if (log.isWarnEnabled()) {
                log.warn("File size verification failed: {} (expected: {} bytes, actual: {} bytes)",
                        name(remotePath), expectedSize, actualSize);
            }
            return PullResult.failure(ERROR_SIZE_MISMATCH);
        }
        return PullResult.success();
    }

    private boolean handleAlreadySyncedFile(
            SyncContext syncContext,
            Set<String> syncedPaths,
            SyncFile file) {
        if (!syncedPaths.contains(file.relativeLocalPath())) {
            return false;
        }

        if (syncContext.autoDelete()) {
            remoteMediaCleanupService.deleteRemoteFile(syncContext.hardwareId(), file.remotePath(),
                    driveLetterCache.get(syncContext.hardwareId()));
        }

        return true;
    }

    // -------------------------------------------------------------------------
    // User notifications
    // -------------------------------------------------------------------------

    /**
     * Show detailed sync failure summary with device name, counts, and failed file
     * table.
     */
    private void showSyncFailureSummary(SyncContext syncContext, String deviceName,
            SyncCounters counters,
            List<SyncFile> failedList) {
        if (failedList.isEmpty()) {
            return;
        }

        List<FailureSummaryRow> rows = new ArrayList<>();
        for (SyncFile pf : failedList) {
            String fileName = name(pf.remotePath());
            String reason = pf.failureReason() != null ? pf.failureReason() : ERROR_UNKNOWN;
            rows.add(new FailureSummaryRow(fileName, I18n.get(reason)));
        }

        String header = I18n.get(SYNC_SUMMARY_HEADER, deviceName, counters.failed);
        String content = I18n.get(SYNC_SUMMARY_CONTENT, counters.total, counters.passed, counters.failed);
        appNoticeService.showError(header + "\n" + content);
        publisher.publishEvent(new FailureSummaryRequestedEvent(
                I18n.get(SYNC_SUMMARY_TITLE),
                header,
                content,
                I18n.get(SYNC_SUMMARY_COLUMN_FILENAME),
                I18n.get(SYNC_SUMMARY_COLUMN_REASON),
                rows,
                () -> requeueRetry(syncContext)));
    }

    /**
     * Queue a new sync attempt from the failure summary dialog or retry button.
     * Public to allow reuse from QueueDialogController.
     */
    public void requeueRetry(SyncContext syncContext) {
        String hardwareId = syncContext.hardwareId();
        if (!isDeviceConnectedForRetry(hardwareId)) {
            return;
        }

        boolean queued = queue.add(syncContext);
        if (!queued) {
            if (log.isInfoEnabled()) {
                log.info("Skipped retry queue for {} because the device is already queued or syncing", hardwareId);
            }
            return;
        }
        log.info("Requeued sync for {} from failure summary dialog", hardwareId);
        appNoticeService.showSuccess(I18n.get("device.sync.queued", syncContext.deviceName()));
    }

    /**
     * Retry actions must use tracker-confirmed connection state, not only the
     * worker's per-run disconnected flag, because failure-summary dialogs can stay
     * open after a device has been unplugged.
     */
    private boolean isDeviceConnectedForRetry(String hardwareId) {
        if (isDeviceDead(hardwareId) || !deviceTracker.isConnected(hardwareId)) {
            if (log.isWarnEnabled()) {
                log.warn("Cannot requeue sync for {} because device is disconnected", hardwareId);
            }
            appNoticeService.showError(I18n.get(ERROR_DISCONNECTED));
            return false;
        }
        return true;
    }

    // Check if retry should be aborted due to shutdown, interruption, or device
    // disconnect
    private boolean shouldAbortRetry(String hardwareId) {
        return shutdownRequested || Thread.currentThread().isInterrupted() || isDeviceDead(hardwareId);
    }

    // Log failed files after all retry attempts exhausted
    private void logFailedFiles(List<SyncFile> failedFilesRemaining) {
        for (SyncFile pf : failedFilesRemaining) {
            if (log.isWarnEnabled()) {
                String reasonKey = pf.failureReason() != null ? pf.failureReason() : ERROR_UNKNOWN;
                log.warn("File failed after retries: {} - Reason: {}", name(pf.remotePath()), I18n.get(reasonKey));
            }
        }
    }

    // Handle retry abortion mid-process, marking remaining files as failed
    private void handleAbortedRetry(String cameraId, String hardwareId, List<SyncFile> failedList,
            SyncFile currentFile, List<SyncFile> failedFilesRemaining, SyncCounters counters) {
        logAllRetryAbortion(hardwareId);

        collectRemainingFiles(failedList, currentFile, failedFilesRemaining);
        markPendingFilesFailedInQueue(cameraId, failedFilesRemaining, getAbortReasonMessage(hardwareId));
        counters.failed += failedFilesRemaining.size();
        updateSyncProgress(cameraId, counters);
        appNoticeService.showError(I18n.get(ERROR_DISCONNECTED));
        logFailedFiles(failedFilesRemaining);
    }

    /**
     * Ensure queue state transitions to failed for all pending files when retry is
     * skipped or aborted.
     */
    private void markPendingFilesFailedInQueue(String cameraId, List<SyncFile> pendingFiles, String reason) {
        for (SyncFile pendingFile : pendingFiles) {
            queueManagerService.markSyncFileFailed(cameraId, pendingFile.localPath(), reason);
        }
    }

    // Collect all remaining files from current position to end of list
    private void collectRemainingFiles(List<SyncFile> failedList, SyncFile currentFile,
            List<SyncFile> failedFilesRemaining) {
        for (int i = failedList.indexOf(currentFile); i < failedList.size(); i++) {
            failedFilesRemaining.add(failedList.get(i));
        }
    }

    // Get localized abort reason message for queue status
    private String getAbortReasonMessage(String hardwareId) {
        if (isDeviceDead(hardwareId)) {
            return ERROR_DISCONNECTED;
        }
        return ERROR_EXCEPTION;
    }

    // Determine the reason for aborting retry
    private String getAbortReasonForLogging(String hardwareId) {
        if (isDeviceDead(hardwareId)) {
            return "Device disconnected";
        }
        return shutdownRequested ? "Shutdown requested" : "Thread interrupted";
    }

    // Log retry abortion with appropriate reason
    private void logOneRetryAbortion(String hardwareId, SyncFile pf) {
        if (log.isDebugEnabled()) {
            String abortReason = getAbortReasonForLogging(hardwareId);
            log.debug("[{}] Aborting retry for {} due to {}", hardwareId, name(pf.remotePath()), abortReason);
        }
    }

    // Log retry abortion with appropriate reason
    private void logAllRetryAbortion(String hardwareId) {
        String abortReason = getAbortReasonForLogging(hardwareId);
        if (log.isDebugEnabled()) {
            log.debug("[{}] {} during retry. Marking remaining files as failed", hardwareId, abortReason);
        }
    }

    // Log individual retry attempt failure
    private void logRetryAttemptFailure(int attempt, SyncFile pf) {
        if (log.isDebugEnabled()) {
            log.info("Retry attempt {}/{} failed for: {}", attempt, AppConstants.MAX_RETRY,
                    name(pf.remotePath()));
        }
    }

    private void logSyncedFile(String localPath, int current, int total) {
        String syncedFileName;
        try {
            syncedFileName = folderManagerService.toRelativeDataPath(localPath);
        } catch (IOException e) {
            syncedFileName = localPath;
        }
        log.info("Synced ({}/{}): {}", current, total, syncedFileName);
    }

    private void showErrorNotification(SyncFile pf) {
        String fileName = name(pf.remotePath());
        String reasonKey = pf.failureReason() != null ? pf.failureReason() : ERROR_UNKNOWN;
        String message = I18n.get("device.sync.error.failed", fileName) + "\n" +
                I18n.get("device.sync.error.reason", I18n.get(reasonKey));
        appNoticeService.showError(message);
    }

    // -------------------------------------------------------------------------
    // Event listeners
    // -------------------------------------------------------------------------

    // Listen for device disconnect events and mark device as disconnected to abort
    // sync
    @EventListener
    public void onDeviceEvent(DeviceEvent event) {
        if (event.type() == DeviceEventType.DISCONNECTED) {
            disconnectedDevices.add(event.hardwareId());
        } else if (event.type() == DeviceEventType.CONNECTED) {
            disconnectedDevices.remove(event.hardwareId());
        }
    }

    @EventListener
    public void onStorageRecoveryDeferred(StorageRecoveryDeferredEvent event) {
        if (event != null && event.getTarget() == FolderType.SYNC) {
            synchronized (recoveryLock) {
                saveRecoveryDeferred = true;
                saveRecoveryRestored = false;
                recoveryLock.notifyAll();
            }
            if (log.isDebugEnabled()) {
                log.debug("Storage recovery was deferred by user for target={}", event.getTarget());
            }
        }
    }

    @EventListener
    public void onStorageRestored(StorageRestoredEvent event) {
        if (event != null && event.getTarget() == FolderType.SYNC) {
            synchronized (recoveryLock) {
                saveRecoveryDeferred = false;
                saveRecoveryRestored = true;
                recoveryLock.notifyAll();
            }
        }
    }

    // -------------------------------------------------------------------------
    // Small utilities
    // -------------------------------------------------------------------------

    // Keep queue dialog and device mini-card progress in sync whenever aggregate
    // counters change.
    private void updateSyncProgress(String cameraId, SyncCounters counters) {
        queueManagerService.updateDeviceSyncProgress(cameraId, counters.total, counters.passed, counters.failed);
        deviceMiniStatus.markSyncing(cameraId, counters.total, counters.passed, counters.failed);
    }

    // Check if device disconnected during sync using event-driven flag
    private boolean isDeviceDead(String hardwareId) {
        return disconnectedDevices.contains(hardwareId);
    }

    private String name(String path) {
        return path.substring(path.lastIndexOf("/") + 1);
    }
}
