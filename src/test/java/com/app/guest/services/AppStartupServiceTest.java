package com.app.guest.services;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.app.common.modules.databackup.DataBackupRunner;
import com.app.common.modules.databackup.services.DataBackupService;
import com.app.common.modules.datasync.DataSyncRunner;
import com.app.common.modules.device.services.DeviceListState;
import com.app.common.modules.foldermanager.services.FolderManagerService;

class AppStartupServiceTest {

    @Test
    void initializeDoesNotWaitForSavedDeviceList() throws InterruptedException {
        FolderManagerService folderManager = mock(FolderManagerService.class);
        DataSyncRunner syncRunner = mock(DataSyncRunner.class);
        DataBackupRunner backupRunner = mock(DataBackupRunner.class);
        DataBackupService backupService = mock(DataBackupService.class);
        DeviceListState deviceListState = mock(DeviceListState.class);
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);
        CountDownLatch initializeReturned = new CountDownLatch(1);

        doAnswer(invocation -> {
            loadStarted.countDown();
            releaseLoad.await(5, TimeUnit.SECONDS);
            return null;
        }).when(deviceListState).loadSavedDevicesIfNeeded();

        AppStartupService service = new AppStartupService(
                folderManager,
                syncRunner,
                backupRunner,
                backupService,
                deviceListState);
        Thread caller = new Thread(() -> {
            service.initialize();
            initializeReturned.countDown();
        });

        caller.start();
        try {
            assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
            assertTrue(initializeReturned.await(1, TimeUnit.SECONDS));
        } finally {
            releaseLoad.countDown();
            caller.join(5_000);
        }

        assertFalse(caller.isAlive());
        InOrder startupOrder = inOrder(folderManager, syncRunner, backupRunner, backupService);
        startupOrder.verify(folderManager).init();
        startupOrder.verify(syncRunner).startSyncWorker();
        startupOrder.verify(backupRunner).startBackupWorker();
        startupOrder.verify(backupService).recoverPendingBackups();
    }
}