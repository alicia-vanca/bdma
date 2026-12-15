package com.app.common.dtos;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class FileInfoTest {

    @Test
    void parsesDcamAudioFile() {
        FileInfo info = FileInfo.parse("DCAM_000003_000000_20260728_155023.aac", 42, "Audio");

        assertNotNull(info);
        assertEquals("000003", info.cameraId());
        assertEquals("000000", info.username());
        assertEquals("2026-07-28 15:50:23", info.createDate());
        assertEquals("Audio", info.type());
    }

    @Test
    void acceptsSupportedAudioExtensionsForBothFilePrefixes() {
        assertNotNull(FileInfo.parse("DSJ_000003_000000_20260728_155023.aac", 0, "audio"));
        assertNotNull(FileInfo.parse("DSJ_000003_000000_20260728_155023.mp3", 0, "audio"));
        assertNotNull(FileInfo.parse("DCAM_000003_000000_20260728_155023.wav", 0, "Audio"));
        assertNotNull(FileInfo.parse("DCAM_000003_000000_20260728_155023.m4a", 0, "Audio"));
    }

    @Test
    void acceptsMp4InAudioFoldersForBothFilePrefixes() {
        assertNotNull(FileInfo.parse("DSJ_000003_000000_20260728_155023.mp4", 0, "audio"));
        assertNotNull(FileInfo.parse("DCAM_000003_000000_20260728_155023.mp4", 0, "Audio"));
        assertNotNull(FileInfo.parse("DCAM_000003_000000_20260728_155023.mp4", 0, "Video"));
    }
}
