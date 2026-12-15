package com.app.common.modules.datasync.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.app.common.modules.device.services.AdbClient;
import com.app.common.modules.device.configs.DeviceMediaLayout;
import com.app.common.services.MassStorageService;

class DcamMediaIntegrityServiceTest {

    @TempDir
    Path tempRoot;

    @Test
    void requiresMd5ForDcamVideoAndImpMp4Only() {
        DcamMediaIntegrityService service = service();

        assertTrue(service.requiresMd5(
                "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-07-28/DCAM_x.mp4"));
        assertTrue(service.requiresMd5(
                "/mass_storage/dcam/IMP/2026-07-28/DCAM_x.mp4"));
        assertFalse(service.requiresMd5(
                "/mass_storage/dcam/Audio/2026-07-28/DCAM_x.mp4"));
        assertFalse(service.requiresMd5(
                "/mass_storage/video/2026-07-28/DSJ_x.mp4"));
    }

    @Test
    void requiresMd5UsesConfiguredDcamPackagePath() {
        DeviceMediaLayout layout = layout("/sdcard/Android/data/com.example.dcam");
        DcamMediaIntegrityService service = new DcamMediaIntegrityService(
                mock(AdbClient.class), new MassStorageService(layout), layout);

        assertTrue(service.requiresMd5(
                "/storage/emulated/0/Android/data/com.example.dcam/files/Media/Video/2026-07-28/DCAM_x.mp4"));
        assertFalse(service.requiresMd5(
                "/storage/emulated/0/Android/data/com.dvid.dcam/files/Media/Video/2026-07-28/DCAM_x.mp4"));
    }

    @Test
    void acceptsMatchingMassStorageVideo() throws Exception {
        Path video = createDcamVideo("matching-video");
        String expected = md5(video);
        Path sidecar = sidecar(video);
        Files.writeString(sidecar, expected + System.lineSeparator(), StandardCharsets.US_ASCII);

        DcamMediaIntegrityService service = service();

        assertEquals(expected, service.qualifiedMd5("device", virtualVideo(), virtualSidecar(), driveLetter()));
        assertTrue(service.matchesLocalFile(video, expected));
        assertFalse(service.matchesLocalFile(video, "d41d8cd98f00b204e9800998ecf8427e"));
        assertTrue(Files.exists(video));
        assertTrue(Files.exists(sidecar));
    }

    @Test
    void expectedMd5DefersVideoValidationUntilAfterPull() throws Exception {
        Path video = createDcamVideo(getClass().getSimpleName());
        String expected = md5(video);
        Path sidecar = sidecar(video);
        Files.writeString(sidecar, expected, StandardCharsets.US_ASCII);
        Files.write(video, new byte[] { 0 });

        DcamMediaIntegrityService service = service();

        assertEquals(expected, service.expectedMd5(null, virtualVideo(), virtualSidecar(), driveLetter()));
        assertFalse(service.matchesLocalFile(video, expected));
    }

    @Test
    void acceptsStandardMd5sumSidecarContent() throws Exception {
        Path video = createDcamVideo("standard-sidecar");
        String expected = md5(video);
        Files.writeString(sidecar(video), expected + "  " + video.getFileName() + "\n", StandardCharsets.US_ASCII);

        assertEquals(expected, service().qualifiedMd5("device", virtualVideo(), virtualSidecar(), driveLetter()));
    }

    @Test
    void rejectsMismatchWithoutDeletingVideoOrSidecar() throws Exception {
        Path video = createDcamVideo("changed-video");
        Path sidecar = sidecar(video);
        Files.writeString(sidecar, "d41d8cd98f00b204e9800998ecf8427e\n", StandardCharsets.US_ASCII);

        DcamMediaIntegrityService service = service();

        assertNull(service.qualifiedMd5("device", virtualVideo(), virtualSidecar(), driveLetter()));
        assertTrue(Files.exists(video));
        assertTrue(Files.exists(sidecar));
    }

    @Test
    void rejectsMissingSidecarWithoutDeletingVideo() throws Exception {
        Path video = createDcamVideo("video-without-sidecar");

        DcamMediaIntegrityService service = service();

        assertNull(service.qualifiedMd5("device", virtualVideo(), null, driveLetter()));
        assertTrue(Files.exists(video));
    }

    private DcamMediaIntegrityService service() {
        DeviceMediaLayout layout = layout("/sdcard/Android/data/com.dvid.dcam");
        return new DcamMediaIntegrityService(mock(AdbClient.class), new MassStorageService(layout), layout);
    }

    private static DeviceMediaLayout layout(String dcamDeviceDataFolder) {
        return new DeviceMediaLayout(
                "/sdcard/Android/data/com.bodycamera.nettysocket",
                dcamDeviceDataFolder);
    }

    private Path createDcamVideo(String content) throws Exception {
        Path video = tempRoot.resolve("Android/data/com.dvid.dcam/files/Media/Video/2026-07-28")
                .resolve("DCAM_000003_000000_20260728_155023.mp4");
        Files.createDirectories(video.getParent());
        Files.writeString(video, content, StandardCharsets.UTF_8);
        return video;
    }

    private Path sidecar(Path video) {
        return video.resolveSibling("DCAM_000003_000000_20260728_155023.md5");
    }

    private String driveLetter() {
        return tempRoot.toAbsolutePath() + File.separator;
    }

    private String virtualVideo() {
        return "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.mp4";
    }

    private String virtualSidecar() {
        return "/mass_storage/dcam/Video/2026-07-28/DCAM_000003_000000_20260728_155023.md5";
    }

    private static String md5(Path file) throws Exception {
        byte[] content = Files.readAllBytes(file);
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(content));
    }
}
