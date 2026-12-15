package com.app.common.modules.media.readers;


import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.app.common.modules.media.dtos.GpsCoordinate;
import com.app.common.modules.media.dtos.GpsPoint;
import com.coremedia.iso.IsoFile;
import com.coremedia.iso.boxes.MediaBox;
import com.coremedia.iso.boxes.TrackHeaderBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.UserDataBox;
import com.googlecode.mp4parser.FileDataSourceViaHeapImpl;
import com.googlecode.mp4parser.authoring.Mp4TrackImpl;
import com.googlecode.mp4parser.authoring.Sample;
import com.googlecode.mp4parser.authoring.Track;
import com.googlecode.mp4parser.boxes.apple.AppleGPSCoordinatesBox;
import com.googlecode.mp4parser.util.Matrix;

@Component
public class VideoMetadataReader implements MediaMetadataReader {

    private static final Logger log = LoggerFactory.getLogger(VideoMetadataReader.class);
    private static final int BOX_UUID = 0x75756964;
    private static final int GPS_ROUTE_BOX_BYTES = 52;
    private static final int GPS_ROUTE_VERSION = 1;
    private static final long GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS = 0x929d6a784ea44f89L;
    private static final long GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS = 0xa10c7b6f2fe4265dL;
    private static final Pattern MSG_PATTERN = Pattern.compile("<msg>(.*?)</msg>", Pattern.DOTALL);
    private static final Pattern LAT_PATTERN = Pattern.compile("<Latitude.*?>(.*?)</Latitude>");
    private static final Pattern LON_PATTERN = Pattern.compile("<Longitude.*?>(.*?)</Longitude>");
    private static final Pattern ISO_6709_PATTERN = Pattern.compile(
            "^([+-]\\d{1,2}(?:\\.\\d+)?)([+-]\\d{1,3}(?:\\.\\d+)?)"
                    + "(?:[+-]\\d+(?:\\.\\d+)?)?/?$");

    // ── MediaMetadataReader ───────────────────────────────────────────────────
    @Override
    public Optional<GpsCoordinate> readGps(Path filePath) {
        List<GpsPoint> timeline = readGpsTimeline(filePath);
        if (timeline.isEmpty()) return Optional.empty();
        return Optional.of(timeline.getFirst().toCoordinate());
    }

    // ── GPS Timeline ──────────────────────────────────────────────────────────
    public List<GpsPoint> readGpsTimeline(Path filePath) {
        try {
            List<GpsPoint> route = readGpsRouteBoxes(filePath);
            if (!route.isEmpty()) return route;
        } catch (IOException e) {
            log.warn("Cannot read GPS route boxes: {}", filePath, e);
        }

        List<GpsPoint> result = new ArrayList<>();
        try (FileDataSourceViaHeapImpl source =
                        new FileDataSourceViaHeapImpl(filePath.toFile());
                IsoFile isoFile = new IsoFile(source)) {
            if (isoFile.getMovieBox() == null) return result;

            for (TrackBox trackBox : isoFile.getMovieBox().getBoxes(TrackBox.class)) {
                MediaBox mediaBox = trackBox.getMediaBox();
                if (mediaBox != null && mediaBox.getHandlerBox() != null
                        && "meta".equals(mediaBox.getHandlerBox().getHandlerType())) {
                    List<GpsPoint> trackPoints = new ArrayList<>();
                    try {
                        Track track = new Mp4TrackImpl(filePath.toString(), trackBox);
                        processMetaTrack(track, trackPoints);
                        result.addAll(trackPoints);
                    } catch (Exception e) {
                        log.warn("Cannot read GPS metadata track: {}", filePath, e);
                    }
                }
            }
            if (result.isEmpty()) processMovieLocation(isoFile, result);
        } catch (Exception e) {
            log.warn("Cannot read GPS timeline: {}", filePath, e);
        }
        return result;
    }

    static List<GpsPoint> readGpsRouteBoxes(Path filePath) throws IOException {
        List<GpsPoint> result = new ArrayList<>();
        try (FileChannel channel = FileChannel.open(filePath, StandardOpenOption.READ)) {
            long fileLength = channel.size();
            long offset = 0L;
            long lastPresentationTimeUs = -1L;
            ByteBuffer header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN);
            ByteBuffer extendedSize = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN);
            ByteBuffer route = ByteBuffer.allocate(GPS_ROUTE_BOX_BYTES - 8)
                    .order(ByteOrder.BIG_ENDIAN);
            while (offset + 8L <= fileLength) {
                header.clear();
                if (!readFully(channel, header, offset)) break;
                header.flip();
                long boxSize = Integer.toUnsignedLong(header.getInt());
                int boxType = header.getInt();
                int headerBytes = 8;
                if (boxSize == 1L) {
                    if (offset + 16L > fileLength) break;
                    extendedSize.clear();
                    if (!readFully(channel, extendedSize, offset + 8L)) break;
                    extendedSize.flip();
                    boxSize = extendedSize.getLong();
                    headerBytes = 16;
                } else if (boxSize == 0L) {
                    boxSize = fileLength - offset;
                }
                if (boxSize < headerBytes || boxSize > fileLength - offset) break;

                if (boxType == BOX_UUID && headerBytes == 8
                        && boxSize == GPS_ROUTE_BOX_BYTES) {
                    route.clear();
                    if (!readFully(channel, route, offset + 8L)) break;
                    route.flip();
                    long mostSignificantBits = route.getLong();
                    long leastSignificantBits = route.getLong();
                    int version = route.getInt();
                    long presentationTimeUs = route.getLong();
                    double latitude = route.getDouble();
                    double longitude = route.getDouble();
                    if (mostSignificantBits == GPS_ROUTE_UUID_MOST_SIGNIFICANT_BITS
                            && leastSignificantBits == GPS_ROUTE_UUID_LEAST_SIGNIFICANT_BITS
                            && version == GPS_ROUTE_VERSION
                            && presentationTimeUs >= 0L
                            && presentationTimeUs >= lastPresentationTimeUs
                            && isValidCoordinate(latitude, longitude)) {
                        result.add(new GpsPoint(
                                presentationTimeUs / 1_000_000.0, latitude, longitude));
                        lastPresentationTimeUs = presentationTimeUs;
                    }
                }
                offset += boxSize;
            }
        }
        return List.copyOf(result);
    }

    private static boolean readFully(FileChannel channel, ByteBuffer target, long offset)
            throws IOException {
        while (target.hasRemaining()) {
            int bytes = channel.read(target, offset + target.position());
            if (bytes <= 0) return false;
        }
        return true;
    }
    private void processMovieLocation(IsoFile isoFile, List<GpsPoint> result) {
        for (UserDataBox userData : isoFile.getMovieBox().getBoxes(UserDataBox.class)) {
            for (AppleGPSCoordinatesBox location
                    : userData.getBoxes(AppleGPSCoordinatesBox.class)) {
                Optional<GpsCoordinate> coordinate = parseIso6709(location.getValue());
                if (coordinate.isEmpty()) continue;
                GpsCoordinate gps = coordinate.get();
                result.add(new GpsPoint(0, gps.latitude(), gps.longitude()));
                return;
            }
        }
    }

    static Optional<GpsCoordinate> parseIso6709(String value) {
        if (value == null) return Optional.empty();
        Matcher matcher = ISO_6709_PATTERN.matcher(value.trim());
        if (!matcher.matches()) return Optional.empty();
        try {
            double latitude = Double.parseDouble(matcher.group(1));
            double longitude = Double.parseDouble(matcher.group(2));
            if (!isValidCoordinate(latitude, longitude)) return Optional.empty();
            return Optional.of(new GpsCoordinate(latitude, longitude));
        } catch (NumberFormatException error) {
            return Optional.empty();
        }
    }

    private void processMetaTrack(Track track, List<GpsPoint> result) {
        long[] durations = track.getSampleDurations();
        long timescale = track.getTrackMetaData().getTimescale();
        if (timescale <= 0) throw new IllegalArgumentException("Invalid GPS track timescale");
        double currentTime = 0;

        List<Sample> samples = track.getSamples();
        for (int i = 0; i < samples.size(); i++) {
            processSample(samples.get(i), currentTime, result);
            if (i < durations.length) {
                currentTime += (double) durations[i] / timescale;
            }
        }
    }

    private void processSample(Sample sample, double currentTime, List<GpsPoint> result) {
        ByteBuffer buffer = sample.asByteBuffer();
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);

        String content = new String(bytes, StandardCharsets.ISO_8859_1);
        Matcher msgMatcher = MSG_PATTERN.matcher(content);

        while (msgMatcher.find()) {
            parseGpsPoint(msgMatcher.group(1), currentTime, result);
        }
    }

    private void parseGpsPoint(String msg, double currentTime, List<GpsPoint> result) {
        String lat = extract(msg, LAT_PATTERN);
        String lon = extract(msg, LON_PATTERN);

        if (lat == null || lon == null) return;

        try {
            double latitude = Double.parseDouble(lat.trim());
            double longitude = Double.parseDouble(lon.trim());
            if (!isValidCoordinate(latitude, longitude)) {
                log.warn("Invalid GPS: lat={} lon={}", lat, lon);
                return;
            }
            result.add(new GpsPoint(currentTime, latitude, longitude));
        } catch (NumberFormatException e) {
            log.warn("Invalid GPS: lat={} lon={}", lat, lon);
        }
    }

    public int readRotationDegrees(Path filePath) {
        try (IsoFile isoFile = new IsoFile(filePath.toString())) {
            if (isoFile.getMovieBox() == null) return 0;
            for (TrackBox trackBox : isoFile.getMovieBox().getBoxes(TrackBox.class)) {
                MediaBox mediaBox = trackBox.getMediaBox();
                TrackHeaderBox header = trackBox.getTrackHeaderBox();
                if (mediaBox != null && mediaBox.getHandlerBox() != null
                        && "vide".equals(mediaBox.getHandlerBox().getHandlerType())
                        && header != null) {
                    return rotationDegrees(header.getMatrix());
                }
            }
        } catch (Exception e) {
            log.warn("Cannot read video orientation: {}", filePath, e);
        }
        return 0;
    }

    static int rotationDegrees(Matrix matrix) {
        if (Matrix.ROTATE_90.equals(matrix)) return 90;
        if (Matrix.ROTATE_180.equals(matrix)) return 180;
        if (Matrix.ROTATE_270.equals(matrix)) return 270;
        return 0;
    }

    static boolean isValidCoordinate(double latitude, double longitude) {
        return Double.isFinite(latitude) && Double.isFinite(longitude)
                && latitude >= -90 && latitude <= 90
                && longitude >= -180 && longitude <= 180;
    }

    // ── Helper ────────────────────────────────────────────────────────────────
    private String extract(String text, Pattern pattern) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
