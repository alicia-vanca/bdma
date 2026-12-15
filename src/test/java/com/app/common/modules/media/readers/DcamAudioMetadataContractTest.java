package com.app.common.modules.media.readers;

import com.app.common.modules.media.dtos.GpsPoint;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class DcamAudioMetadataContractTest {
    private static final int BOX_UUID = 0x75756964;
    private static final int GPS_ROUTE_BOX_BYTES = 52;
    private static final long GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS = 0x929d6a784ea44f89L;
    private static final long GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS = 0xa10c7b6f2fe4265dL;
    private static final List<GpsPoint> EXPECTED_ROUTE = List.of(
            new GpsPoint(0.0, 21.034918, 105.767322),
            new GpsPoint(1.002666, 21.034919, 105.767323),
            new GpsPoint(2.005333, 21.034920, 105.767324));

    @TempDir
    Path tempDir;

    private final VideoMetadataReader reader = new VideoMetadataReader();

    @Test
    void readsDcamUuidRouteFromM4a() throws IOException {
        Path file = tempDir.resolve("dcam-audio-route.m4a");
        Files.write(file, bytes(
                box("ftyp", new byte[] {0}),
                gpsRouteBox(0L, 21.034918, 105.767322),
                gpsRouteBox(1_002_666L, 21.034919, 105.767323),
                gpsRouteBox(2_005_333L, 21.034920, 105.767324)));

        assertEquals(EXPECTED_ROUTE, reader.readGpsTimeline(file));
    }

    @Test
    void readsGpsRouteFromBothRecoveredRecordings() throws IOException {
        for (String name : List.of("production-plain-halt-recovered.m4a", "production-encrypted-halt-recovered.m4a")) {
            Path file = tempDir.resolve(name);
            try (InputStream sample = getClass().getResourceAsStream("/media/dcam/" + name)) {
                assertNotNull(sample, name);
                Files.copy(sample, file);
            }
            assertEquals(EXPECTED_ROUTE, reader.readGpsTimeline(file), name);
        }
    }

    private static byte[] gpsRouteBox(long presentationTimeUs, double latitude, double longitude) {
        ByteBuffer box = ByteBuffer.allocate(GPS_ROUTE_BOX_BYTES);
        box.putInt(GPS_ROUTE_BOX_BYTES);
        box.putInt(BOX_UUID);
        box.putLong(GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS);
        box.putLong(GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS);
        box.putInt(1);
        box.putLong(presentationTimeUs);
        box.putDouble(latitude);
        box.putDouble(longitude);
        return box.array();
    }

    private static byte[] box(String type, byte[] payload) {
        ByteBuffer box = ByteBuffer.allocate(payload.length + 8);
        box.putInt(payload.length + 8);
        box.put(type.getBytes(StandardCharsets.US_ASCII));
        box.put(payload);
        return box.array();
    }

    private static byte[] bytes(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.writeBytes(part);
        }
        return output.toByteArray();
    }
}
