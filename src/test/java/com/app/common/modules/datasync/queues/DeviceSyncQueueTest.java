package com.app.common.modules.datasync.queues;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.File;

import org.junit.jupiter.api.Test;

import com.app.common.dtos.SyncContext;
import com.app.common.modules.device.services.DeviceMiniStatus;
import com.app.common.modules.queuemanager.services.QueueManagerService;

class DeviceSyncQueueTest {

    @Test
    void removesOnlyQueuedDeviceAndLeavesCurrentSyncRunning() throws InterruptedException {
        DeviceMiniStatus deviceMiniStatus = mock(DeviceMiniStatus.class);
        QueueManagerService queueManagerService = mock(QueueManagerService.class);
        DeviceSyncQueue queue = new DeviceSyncQueue(deviceMiniStatus, queueManagerService);

        assertTrue(queue.add(context("camera-a", "hardware-a")));
        assertTrue(queue.add(context("camera-b", "hardware-b")));
        assertEquals("camera-a", queue.take().context().cameraId());

        assertFalse(queue.removeQueued("camera-a"));
        assertTrue(queue.isInQueue("camera-a"));
        assertTrue(queue.removeQueued("camera-b"));
        assertFalse(queue.isInQueue("camera-b"));

        verify(deviceMiniStatus, never()).markCancelled("camera-a");
        verify(queueManagerService, never()).removeDeviceFromSyncTracker("camera-a");
        verify(deviceMiniStatus).markCancelled("camera-b");
        verify(queueManagerService).removeDeviceFromSyncTracker("camera-b");
    }

    private SyncContext context(String cameraId, String hardwareId) {
        return new SyncContext(new File("sync"), false, false, cameraId, hardwareId, cameraId);
    }
}