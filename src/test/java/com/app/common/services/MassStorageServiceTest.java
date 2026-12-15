package com.app.common.services;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.common.modules.device.configs.DeviceMediaLayout;

class MassStorageServiceTest {

    @Test
    void deleteFileRemovesVirtualMassStoragePath() throws IOException {
        Path tempRoot = Files.createTempDirectory("mass-storage-test");
        Path cacheFile = tempRoot.resolve("Android")
                .resolve("data")
                .resolve("com.bodycamera.nettysocket")
                .resolve("cache")
                .resolve("video")
                .resolve("2026-04-21")
                .resolve("sample.mp4");
        Files.createDirectories(cacheFile.getParent());
        Files.writeString(cacheFile, "test-data");

        MassStorageService service = createService();
        String driveLetter = tempRoot.toAbsolutePath() + File.separator;

        boolean deleted = service.deleteFile(driveLetter, "/mass_storage/video/2026-04-21/sample.mp4");

        assertTrue(deleted);
        assertFalse(Files.exists(cacheFile));
    }
    @Test
    void findsCopiesAndDeletesDcamMediaPath() throws IOException {
        Path tempRoot = Files.createTempDirectory("mass-storage-dcam-test");
        Path mediaFile = tempRoot.resolve("Android")
                .resolve("data")
                .resolve("com.dvid.dcam")
                .resolve("files")
                .resolve("Media")
                .resolve("Audio")
                .resolve("2026-07-28")
                .resolve("DCAM_000003_000000_20260728_155023.aac");
        Files.createDirectories(mediaFile.getParent());
        Files.writeString(mediaFile, "audio-data");

        MassStorageService service = createService();
        String driveLetter = tempRoot.toAbsolutePath() + File.separator;
        String virtualPath = "/mass_storage/dcam/Audio/2026-07-28/DCAM_000003_000000_20260728_155023.aac";
        Path destination = tempRoot.resolve("destination.aac");

        assertTrue(service.findFiles(driveLetter, java.util.List.of("audio")).contains(virtualPath));
        assertTrue(service.copyFile(driveLetter, virtualPath, destination.toString()));
        assertTrue(Files.exists(destination));
        assertTrue(service.deleteFile(driveLetter, virtualPath));
        assertFalse(Files.exists(mediaFile));
    }

    @Test
    void listsDcamDateDirectoriesWithoutLegacyCacheRoot() throws IOException {
        Path tempRoot = Files.createTempDirectory("mass-storage-dcam-directories-test");
        Files.createDirectories(tempRoot.resolve("Android")
                .resolve("data")
                .resolve("com.dvid.dcam")
                .resolve("files")
                .resolve("Media")
                .resolve("Video")
                .resolve("2026-07-28"));

        MassStorageService service = createService();
        String driveLetter = tempRoot.toAbsolutePath() + File.separator;

        assertTrue(service.listDateDirectories(driveLetter, java.util.List.of("video"))
                .contains("/mass_storage/dcam/Video/2026-07-28"));
    }

    private static MassStorageService createService() {
        return new MassStorageService(new DeviceMediaLayout(
                "/sdcard/Android/data/com.bodycamera.nettysocket",
                "/sdcard/Android/data/com.dvid.dcam"));
    }
}
