package com.app.common.modules.media.readers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ImageMetadataReaderTest {

    @TempDir
    Path tempDir;

    private final ImageMetadataReader reader = new ImageMetadataReader();

    @ParameterizedTest
    @CsvSource({ "1, 0", "3, 180", "6, 90", "8, 270" })
    void readsExifOrientationAsViewerRotation(int orientation, int expectedDegrees)
            throws IOException {
        Path image = tempDir.resolve("orientation-" + orientation + ".jpg");
        Files.write(image, jpegWithOrientation(orientation));

        assertEquals(expectedDegrees, reader.readRotationDegrees(image));
    }

    @Test
    void defaultsToZeroWithoutExifOrientation() throws IOException {
        Path image = tempDir.resolve("without-orientation.jpg");
        ImageIO.write(new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB), "jpg", image.toFile());

        assertEquals(0, reader.readRotationDegrees(image));
    }

    private static byte[] jpegWithOrientation(int orientation) throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB), "jpg", jpeg);
        byte[] source = jpeg.toByteArray();
        byte[] exif = exifOrientationSegment(orientation);
        ByteArrayOutputStream result = new ByteArrayOutputStream(source.length + exif.length);
        result.write(source, 0, 2);
        result.write(exif);
        result.write(source, 2, source.length - 2);
        return result.toByteArray();
    }

    private static byte[] exifOrientationSegment(int orientation) {
        return new byte[] {
                (byte) 0xff, (byte) 0xe1, 0, 34,
                'E', 'x', 'i', 'f', 0, 0,
                'I', 'I', 42, 0, 8, 0, 0, 0,
                1, 0,
                0x12, 0x01, 3, 0, 1, 0, 0, 0,
                (byte) orientation, 0, 0, 0,
                0, 0, 0, 0
        };
    }
}
