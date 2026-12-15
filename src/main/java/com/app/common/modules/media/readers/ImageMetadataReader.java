package com.app.common.modules.media.readers;

import java.nio.file.Path;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.app.common.modules.media.dtos.GpsCoordinate;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.GpsDirectory;

@Component
public class ImageMetadataReader implements MediaMetadataReader {

    private static final Logger log = LoggerFactory.getLogger(ImageMetadataReader.class);

    @Override
    public Optional<GpsCoordinate> readGps(Path filePath) {
        try {
            Metadata metadata = com.drew.imaging.ImageMetadataReader.readMetadata(filePath.toFile());
            GpsDirectory gpsDir = metadata.getFirstDirectoryOfType(GpsDirectory.class);

            if (gpsDir == null || !gpsDir.containsTag(GpsDirectory.TAG_LATITUDE)
                    || !gpsDir.containsTag(GpsDirectory.TAG_LONGITUDE)) {
                return Optional.empty();
            }

            com.drew.lang.GeoLocation location = gpsDir.getGeoLocation();
            if (location == null) {
                return Optional.empty();
            }

            return Optional.of(new GpsCoordinate(location.getLatitude(), location.getLongitude()));

        } catch (Exception e) {
            log.warn("Cannot read GPS from image: {}", filePath, e);
            return Optional.empty();
        }
    }

    public int readRotationDegrees(Path filePath) {
        try {
            Metadata metadata = com.drew.imaging.ImageMetadataReader.readMetadata(filePath.toFile());
            ExifIFD0Directory exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
            if (exif == null || !exif.containsTag(ExifIFD0Directory.TAG_ORIENTATION)) {
                return 0;
            }
            return switch (exif.getInt(ExifIFD0Directory.TAG_ORIENTATION)) {
                case 3 -> 180;
                case 6 -> 90;
                case 8 -> 270;
                default -> 0;
            };
        } catch (Exception e) {
            log.warn("Cannot read EXIF orientation from image: {}", filePath, e);
            return 0;
        }
    }
}
