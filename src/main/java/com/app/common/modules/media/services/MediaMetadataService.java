package com.app.common.modules.media.services;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.app.common.modules.media.dtos.GpsCoordinate;
import com.app.common.modules.media.dtos.GpsPoint;
import com.app.common.modules.media.readers.ImageMetadataReader;
import com.app.common.modules.media.readers.VideoMetadataReader;

@Service
public class MediaMetadataService {

    private final ImageMetadataReader imageReader;
    private final VideoMetadataReader videoReader;

    public MediaMetadataService(ImageMetadataReader imageReader,
            VideoMetadataReader videoReader) {
        this.imageReader = imageReader;
        this.videoReader = videoReader;
    }

    public int readImageRotationDegrees(Path filePath) {
        return imageReader.readRotationDegrees(filePath);
    }

    public int readVideoRotationDegrees(Path filePath) {
        return videoReader.readRotationDegrees(filePath);
    }

    public Optional<GpsCoordinate> readGps(Path filePath, String type) {
        if ("image".equals(type)) {
            return imageReader.readGps(filePath);
        }
        if (isVideoType(type) || isM4aAudio(filePath, type)) {
            return videoReader.readGps(filePath);
        }
        return Optional.empty();
    }

    public List<GpsPoint> readGpsTimeline(Path filePath, String type) {
        if (isVideoType(type) || isM4aAudio(filePath, type)) {
            return videoReader.readGpsTimeline(filePath);
        }
        return List.of();
    }

    private boolean isVideoType(String type) {
        if (type == null) return false;
        return switch (type) {
            case "video", "IMP", "SOS" -> true;
            default -> false;
        };
    }

    private boolean isM4aAudio(Path filePath, String type) {
        return "audio".equals(type)
                && filePath.getFileName().toString()
                        .toLowerCase(Locale.ROOT).endsWith(".m4a");
    }
}
