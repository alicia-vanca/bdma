package com.app.common.modules.media.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.app.common.modules.media.dtos.GpsCoordinate;
import com.app.common.modules.media.dtos.GpsPoint;
import com.app.common.modules.media.readers.ImageMetadataReader;
import com.app.common.modules.media.readers.VideoMetadataReader;

@ExtendWith(MockitoExtension.class)
class MediaMetadataServiceTest {

    @Mock
    private ImageMetadataReader imageReader;

    @Mock
    private VideoMetadataReader videoReader;

    private MediaMetadataService service;

    @BeforeEach
    void setUp() {
        service = new MediaMetadataService(imageReader, videoReader);
    }

    @Test
    void readsImageRotationWithImageReader() {
        Path file = Path.of("photo.jpg");
        when(imageReader.readRotationDegrees(file)).thenReturn(270);

        assertEquals(270, service.readImageRotationDegrees(file));
    }

    @Test
    void readsSosGpsWithVideoReader() {
        Path file = Path.of("record_SOS.mp4");
        Optional<GpsCoordinate> expected = Optional.of(new GpsCoordinate(21.1, 105.8));
        when(videoReader.readGps(file)).thenReturn(expected);

        assertEquals(expected, service.readGps(file, "SOS"));
    }

    @Test
    void readsAudioGpsWithVideoReader() {
        Path file = Path.of("record.m4a");
        Optional<GpsCoordinate> expected = Optional.of(new GpsCoordinate(21.1, 105.8));
        when(videoReader.readGps(file)).thenReturn(expected);

        assertEquals(expected, service.readGps(file, "audio"));
    }

    @Test
    void readsAudioGpsTimelineWithVideoReader() {
        Path file = Path.of("record.m4a");
        List<GpsPoint> expected = List.of(new GpsPoint(1.5, 21.1, 105.8));
        when(videoReader.readGpsTimeline(file)).thenReturn(expected);

        assertEquals(expected, service.readGpsTimeline(file, "audio"));
    }

    @Test
    void skipsNonM4aAudioGps() {
        assertEquals(Optional.empty(), service.readGps(Path.of("record.aac"), "audio"));
        assertEquals(Optional.empty(), service.readGps(Path.of("record.mp3"), "mp3"));

        verifyNoInteractions(videoReader);
    }

    @Test
    void skipsNonM4aAudioGpsTimeline() {
        assertEquals(List.of(), service.readGpsTimeline(Path.of("record.aac"), "audio"));
        assertEquals(List.of(), service.readGpsTimeline(Path.of("record.mp3"), "mp3"));

        verifyNoInteractions(videoReader);
    }
}
