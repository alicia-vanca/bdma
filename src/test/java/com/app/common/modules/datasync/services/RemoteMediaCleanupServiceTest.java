package com.app.common.modules.datasync.services;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;

import com.app.common.modules.device.services.AdbClient;
import com.app.common.modules.device.configs.DeviceMediaLayout;
import com.app.common.services.MassStorageService;

class RemoteMediaCleanupServiceTest {

    @Test
    void keepsSidecarWhenMediaDeletionFails() {
        AdbClient adbClient = mock(AdbClient.class);
        MassStorageService massStorageService = mock(MassStorageService.class);
        RemoteMediaCleanupService service = service(adbClient, massStorageService);
        String media = "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.mp4";
        String sidecar = "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.md5";
        when(massStorageService.deleteFile("E:\\", media)).thenReturn(false);

        service.deleteRemoteFile("device", media, "E:\\");

        verify(massStorageService).deleteFile("E:\\", media);
        verify(massStorageService, never()).deleteFile("E:\\", sidecar);
    }

    @Test
    void deletesSidecarAfterMediaDeletionSucceeds() {
        AdbClient adbClient = mock(AdbClient.class);
        MassStorageService massStorageService = mock(MassStorageService.class);
        RemoteMediaCleanupService service = service(adbClient, massStorageService);
        String media = "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.mp4";
        String sidecar = "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.md5";
        when(massStorageService.deleteFile("E:\\", media)).thenReturn(true);

        service.deleteRemoteFile("device", media, "E:\\");

        verify(massStorageService).deleteFile("E:\\", media);
        verify(massStorageService).deleteFile("E:\\", sidecar);
    }

    private static RemoteMediaCleanupService service(AdbClient adbClient,
            MassStorageService massStorageService) {
        return new RemoteMediaCleanupService(adbClient, massStorageService,
                new DeviceMediaLayout(
                        "/sdcard/Android/data/com.bodycamera.nettysocket",
                        "/sdcard/Android/data/com.dvid.dcam"));
    }
}
