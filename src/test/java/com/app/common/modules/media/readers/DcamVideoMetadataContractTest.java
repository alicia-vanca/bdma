package com.app.common.modules.media.readers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.app.common.modules.media.dtos.GpsCoordinate;
import com.app.common.modules.media.dtos.GpsPoint;
import com.coremedia.iso.IsoFile;
import com.coremedia.iso.boxes.Container;
import com.coremedia.iso.boxes.MovieBox;
import com.coremedia.iso.boxes.SampleDescriptionBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.UnknownBox;
import com.coremedia.iso.boxes.fragment.MovieExtendsBox;
import com.coremedia.iso.boxes.fragment.MovieFragmentBox;
import com.coremedia.iso.boxes.sampleentry.VisualSampleEntry;
import com.googlecode.mp4parser.authoring.AbstractTrack;
import com.googlecode.mp4parser.authoring.Movie;
import com.googlecode.mp4parser.authoring.Sample;
import com.googlecode.mp4parser.authoring.SampleImpl;
import com.googlecode.mp4parser.authoring.TrackMetaData;
import com.googlecode.mp4parser.authoring.builder.FragmentedMp4Builder;
import com.googlecode.mp4parser.util.Matrix;

class DcamVideoMetadataContractTest {
    private static final int BOX_MDAT = 0x6d646174;
    private static final int BOX_UUID = 0x75756964;
    private static final int GPS_ROUTE_BOX_BYTES = 52;
    private static final long GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS = 0x929d6a784ea44f89L;
    private static final long GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS = 0xa10c7b6f2fe4265dL;

    @TempDir
    Path tempDir;

    @Test
    void readsUuidRouteWithoutTimedMetadataTrackAndReleasesFile() throws IOException {
        Path file = tempDir.resolve("dcam-route-uuid-fragmented.mp4");
        writeUuidRouteDcamMp4(file);

        try (IsoFile isoFile = new IsoFile(file.toString())) {
            List<TrackBox> tracks = isoFile.getMovieBox().getBoxes(TrackBox.class);
            assertEquals(1, tracks.size());
            assertEquals(2L, tracks.getFirst().getTrackHeaderBox().getTrackId());
            assertEquals("vide", tracks.getFirst().getMediaBox().getHandlerBox().getHandlerType());
            assertFalse(isoFile.getMovieBox().getBoxes(MovieExtendsBox.class).isEmpty());
            assertFalse(isoFile.getBoxes(MovieFragmentBox.class).isEmpty());
        }

        VideoMetadataReader reader = new VideoMetadataReader();
        assertEquals(List.of(
                new GpsPoint(0.0, 21.034918, 105.767322),
                new GpsPoint(1.0, 21.034919, 105.767323)),
                reader.readGpsTimeline(file));
        assertEquals(90, reader.readRotationDegrees(file));
        Files.delete(file);
    }

    @Test
    void readsLegacyFragmentedMetadataTrackAndReleasesFile() throws IOException {
        Path file = tempDir.resolve("dcam-route-legacy-fragmented.mp4");
        writeLegacyFragmentedDcamMp4(file);

        try (IsoFile isoFile = new IsoFile(file.toString())) {
            List<TrackBox> tracks = isoFile.getMovieBox().getBoxes(TrackBox.class);
            assertEquals(2, tracks.size());
            assertEquals(1L, tracks.getFirst().getTrackHeaderBox().getTrackId());
            assertEquals("meta", tracks.getFirst().getMediaBox().getHandlerBox().getHandlerType());
            assertEquals("mett", tracks.getFirst().getMediaBox().getMediaInformationBox()
                    .getSampleTableBox().getSampleDescriptionBox().getBoxes()
                    .getFirst().getType());
            assertEquals(2L, tracks.get(1).getTrackHeaderBox().getTrackId());
            assertEquals("vide", tracks.get(1).getMediaBox().getHandlerBox().getHandlerType());
            assertFalse(isoFile.getMovieBox().getBoxes(MovieExtendsBox.class).isEmpty());
            assertFalse(isoFile.getBoxes(MovieFragmentBox.class).isEmpty());
        }

        VideoMetadataReader reader = new VideoMetadataReader();
        assertEquals(List.of(
                new GpsPoint(0.5, 21.034918, 105.767322),
                new GpsPoint(1.5, 21.034919, 105.767323)),
                reader.readGpsTimeline(file));
        assertEquals(90, reader.readRotationDegrees(file));
        Files.delete(file);
    }


    @Test
    void parsesMovieLocationAndRejectsInvalidCoordinates() {
        assertEquals(Optional.of(new GpsCoordinate(21.034918, 105.767322)),
                VideoMetadataReader.parseIso6709("+21.034918+105.767322/"));
        assertEquals(Optional.empty(),
                VideoMetadataReader.parseIso6709("+91.0+105.767322/"));
        assertEquals(Optional.empty(), VideoMetadataReader.parseIso6709("invalid"));
    }

    @Test
    void rejectsMalformedUnsupportedAndOutOfOrderUuidRouteBoxes() throws IOException {
        byte[] partialRoute = Arrays.copyOf(
                gpsRouteBox(1, 3_000_000L, 21.034920, 105.767324), 30);
        Path file = tempDir.resolve("dcam-route-invalid-uuid.mp4");
        Files.write(file, bytes(
                box("ftyp", new byte[] {0}),
                box("uuid", new byte[16]),
                gpsRouteBox(2, 0L, 21.034918, 105.767322),
                gpsRouteBox(GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS ^ 1L,
                        GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS,
                        1, 1_000_000L, 21.034918, 105.767322),
                gpsRouteBox(1, -1L, 21.034918, 105.767322),
                gpsRouteBox(1, 2_000_000L, 21.034919, 105.767323),
                gpsRouteBox(1, 1_000_000L, 21.034918, 105.767322),
                gpsRouteBox(1, 3_000_000L, Double.NaN, 105.767324),
                partialRoute));

        assertEquals(List.of(new GpsPoint(2.0, 21.034919, 105.767323)),
                VideoMetadataReader.readGpsRouteBoxes(file));
    }

    private void writeUuidRouteDcamMp4(Path file) throws IOException {
        Movie movie = new Movie();
        movie.addTrack(new VideoTrack());
        Container container = new FragmentedMp4Builder().build(movie);
        container.getBoxes(MovieBox.class).getFirst().getBoxes(TrackBox.class).getFirst()
                .getTrackHeaderBox().setMatrix(Matrix.ROTATE_90);
        ByteArrayOutputStream fragmentedOutput = new ByteArrayOutputStream();
        container.writeContainer(Channels.newChannel(fragmentedOutput));

        byte[] fragmented = fragmentedOutput.toByteArray();
        ByteArrayOutputStream routed = new ByteArrayOutputStream();
        int offset = 0;
        int routeIndex = 0;
        while (offset + 8 <= fragmented.length) {
            int boxSize = ByteBuffer.wrap(fragmented, offset, 4).getInt();
            if (boxSize < 8 || boxSize > fragmented.length - offset) {
                throw new IOException("Invalid fragmented MP4 fixture");
            }
            int boxType = ByteBuffer.wrap(fragmented, offset + 4, 4).getInt();
            routed.write(fragmented, offset, boxSize);
            if (boxType == BOX_MDAT && routeIndex == 0) {
                routed.writeBytes(gpsRouteBox(1, 0L, 21.034918, 105.767322));
                routed.writeBytes(gpsRouteBox(1, 1_000_000L, 21.034919, 105.767323));
                routeIndex = 2;
            }
            offset += boxSize;
        }
        if (offset != fragmented.length || routeIndex != 2) {
            throw new IOException("Fragmented MP4 fixture route placement failed");
        }
        Files.write(file, routed.toByteArray(), StandardOpenOption.CREATE_NEW);
    }
    private void writeLegacyFragmentedDcamMp4(Path file) throws IOException {
        Movie movie = new Movie();
        movie.addTrack(new GpsMetadataTrack());
        movie.addTrack(new VideoTrack());
        Container container = new FragmentedMp4Builder().build(movie);
        container.getBoxes(MovieBox.class).getFirst().getBoxes(TrackBox.class).get(1)
                .getTrackHeaderBox().setMatrix(Matrix.ROTATE_90);
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            container.writeContainer(channel);
        }
    }

    private static byte[] gpsRouteBox(
            int version, long presentationTimeUs, double latitude, double longitude) {
        return gpsRouteBox(GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS,
                GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS,
                version, presentationTimeUs, latitude, longitude);
    }

    private static byte[] gpsRouteBox(long mostSignificantBits, long leastSignificantBits,
            int version, long presentationTimeUs, double latitude, double longitude) {
        ByteBuffer box = ByteBuffer.allocate(GPS_ROUTE_BOX_BYTES);
        box.putInt(GPS_ROUTE_BOX_BYTES);
        box.putInt(BOX_UUID);
        box.putLong(mostSignificantBits);
        box.putLong(leastSignificantBits);
        box.putInt(version);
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
        for (byte[] part : parts) output.writeBytes(part);
        return output.toByteArray();
    }
    private static byte[] gpsPayload(double latitude, double longitude) {
        return ("<msg><Latitude>" + latitude + "</Latitude><Longitude>" + longitude
                + "</Longitude></msg>").getBytes(StandardCharsets.US_ASCII);
    }

    private static SampleDescriptionBox gpsSampleDescription() {
        byte[] mime = "application/vnd.dvid.dcam.gps+xml".getBytes(StandardCharsets.UTF_8);
        ByteBuffer data = ByteBuffer.allocate(8 + mime.length * 2 + 2);
        data.putInt(0);
        data.putShort((short) 0);
        data.putShort((short) 1);
        data.put(mime).put((byte) 0);
        data.put(mime).put((byte) 0);
        data.flip();

        UnknownBox sampleEntry = new UnknownBox("mett");
        sampleEntry.setData(data);
        SampleDescriptionBox description = new SampleDescriptionBox();
        description.addBox(sampleEntry);
        return description;
    }

    private static SampleDescriptionBox videoSampleDescription() {
        VisualSampleEntry sampleEntry = new VisualSampleEntry(VisualSampleEntry.TYPE3);
        sampleEntry.setDataReferenceIndex(1);
        sampleEntry.setWidth(1920);
        sampleEntry.setHeight(1080);
        SampleDescriptionBox description = new SampleDescriptionBox();
        description.addBox(sampleEntry);
        return description;
    }

    private static final class GpsMetadataTrack extends AbstractTrack {
        private final List<Sample> samples = List.of(
                new SampleImpl(ByteBuffer.wrap(new byte[] {(byte) ' '})),
                new SampleImpl(ByteBuffer.wrap(gpsPayload(21.034918, 105.767322))),
                new SampleImpl(ByteBuffer.wrap(new byte[] {(byte) ' '})),
                new SampleImpl(ByteBuffer.wrap(gpsPayload(21.034919, 105.767323))));
        private final long[] sampleDurations = {45_000L, 45_000L, 45_000L, 0L};
        private final SampleDescriptionBox sampleDescription = gpsSampleDescription();
        private final TrackMetaData trackMetaData = trackMetaData(1L, Matrix.ROTATE_0);

        private GpsMetadataTrack() {
            super("dcam-gps");
        }

        @Override
        public SampleDescriptionBox getSampleDescriptionBox() {
            return sampleDescription;
        }

        @Override
        public long[] getSampleDurations() {
            return sampleDurations;
        }

        @Override
        public TrackMetaData getTrackMetaData() {
            return trackMetaData;
        }

        @Override
        public String getHandler() {
            return "meta";
        }

        @Override
        public List<Sample> getSamples() {
            return samples;
        }

        @Override
        public void close() {}
    }

    private static final class VideoTrack extends AbstractTrack {
        private final List<Sample> samples = List.of(
                videoSample(), videoSample(), videoSample(), videoSample());
        private final long[] sampleDurations = {45_000L, 45_000L, 45_000L, 45_000L};
        private final SampleDescriptionBox sampleDescription = videoSampleDescription();
        private final TrackMetaData trackMetaData = trackMetaData(2L, Matrix.ROTATE_90);

        private VideoTrack() {
            super("video");
            trackMetaData.setWidth(1920);
            trackMetaData.setHeight(1080);
        }

        @Override
        public SampleDescriptionBox getSampleDescriptionBox() {
            return sampleDescription;
        }

        @Override
        public long[] getSampleDurations() {
            return sampleDurations;
        }

        @Override
        public long[] getSyncSamples() {
            return new long[] {1L, 2L, 3L, 4L};
        }

        @Override
        public TrackMetaData getTrackMetaData() {
            return trackMetaData;
        }

        @Override
        public String getHandler() {
            return "vide";
        }

        @Override
        public List<Sample> getSamples() {
            return samples;
        }

        @Override
        public void close() {}
    }

    private static TrackMetaData trackMetaData(long trackId, Matrix matrix) {
        TrackMetaData metadata = new TrackMetaData();
        metadata.setTrackId(trackId);
        metadata.setTimescale(90_000L);
        metadata.setLanguage("und");
        metadata.setMatrix(matrix);
        return metadata;
    }

    private static Sample videoSample() {
        return new SampleImpl(ByteBuffer.wrap(new byte[] {0, 0, 0, 1}));
    }
}