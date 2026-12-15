package com.app.common.modules.device.configs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;

class DeviceMediaLayoutTest {

    @Test
    void resolvesLegacyAndDcamMediaLocationsFromConfiguredDeviceFolders() {
        DeviceMediaLayout layout = new DeviceMediaLayout(
                "sdcard/Android/data/com.example.legacy/",
                "/sdcard/Android/data/com.example.dcam/");

        assertEquals("/sdcard/Android/data/com.example.legacy", layout.legacyDeviceDataFolder());
        assertEquals("/sdcard/Android/data/com.example.dcam", layout.dcamDeviceDataFolder());
        assertEquals("com.example.dcam", layout.dcamPackageName());
        assertEquals(System.getProperty("app.internal.root", "/storage/emulated/0/DCIM"),
                layout.legacyInternalMediaRoot());
        assertEquals("/storage/1234-ABCD/Android/data/com.example.legacy/cache",
                layout.legacyExternalMediaRoot("/storage/1234-ABCD/"));
        assertEquals("/sdcard/Android/data/com.example.dcam/files/Media", layout.dcamInternalMediaRoot());
        assertEquals("/storage/1234-ABCD/Android/data/com.example.dcam/files/Media",
                layout.dcamExternalMediaRoot("/storage/1234-ABCD/"));
        assertEquals(String.join(File.separator, "Android", "data", "com.example.legacy", "cache"),
                layout.legacyMassStorageMediaPath());
        assertEquals(String.join(File.separator, "Android", "data", "com.example.dcam", "files", "Media"),
                layout.dcamMassStorageMediaPath());
        assertTrue(layout.isDcamMediaPath(
                "/storage/emulated/0/Android/data/com.example.dcam/files/Media"));
        assertTrue(layout.isDcamMediaPath(
                "/storage/emulated/0/Android/data/com.example.dcam/files/Media/Video/2026-07-28/file.mp4"));
        assertFalse(layout.isDcamMediaPath(
                "/storage/emulated/0/Android/data/com.example.legacy/cache/Video/2026-07-28/file.mp4"));
        assertTrue(layout.isDcamMediaPath(
                "/mass_storage/dcam/Video/2026-07-28/file.mp4"));
    }

    @Test
    void rejectsMediaRootsInsteadOfDeviceDataFolders() {
        assertThrows(IllegalArgumentException.class,
                () -> new DeviceMediaLayout(
                        "/sdcard/Android/data/com.example.legacy/cache",
                        "/sdcard/Android/data/com.example.dcam"));
        assertThrows(IllegalArgumentException.class,
                () -> new DeviceMediaLayout(
                        "/sdcard/Android/data/com.example.legacy",
                        "/sdcard/Android/data/com.example.dcam/files/Media"));
    }
}
