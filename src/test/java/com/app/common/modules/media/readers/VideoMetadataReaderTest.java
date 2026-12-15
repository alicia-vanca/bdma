package com.app.common.modules.media.readers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import com.coremedia.iso.boxes.HandlerBox;
import com.coremedia.iso.boxes.MediaBox;
import com.coremedia.iso.boxes.MediaInformationBox;
import com.coremedia.iso.boxes.MovieBox;
import com.coremedia.iso.boxes.SampleTableBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.TrackHeaderBox;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class VideoMetadataReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void ignoresEmptyNonMetadataTrackWithoutWarning() throws IOException {
        Path file = tempDir.resolve("empty-audio.mp4");
        writeEmptyAudioMp4(file);

        Logger logger = (Logger) LoggerFactory.getLogger(VideoMetadataReader.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(logger.getLoggerContext());
        appender.start();
        logger.addAppender(appender);
        try {
            assertEquals(List.of(), new VideoMetadataReader().readGpsTimeline(file));
            assertFalse(appender.list.stream()
                    .anyMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN)));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private void writeEmptyAudioMp4(Path file) throws IOException {
        TrackHeaderBox trackHeaderBox = new TrackHeaderBox();
        trackHeaderBox.setTrackId(1);

        HandlerBox handlerBox = new HandlerBox();
        handlerBox.setHandlerType("soun");
        handlerBox.setName("");

        MediaInformationBox mediaInformationBox = new MediaInformationBox();
        mediaInformationBox.addBox(new SampleTableBox());

        MediaBox mediaBox = new MediaBox();
        mediaBox.addBox(handlerBox);
        mediaBox.addBox(mediaInformationBox);

        TrackBox trackBox = new TrackBox();
        trackBox.addBox(trackHeaderBox);
        trackBox.addBox(mediaBox);

        MovieBox movieBox = new MovieBox();
        movieBox.addBox(trackBox);

        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            movieBox.getBox(channel);
        }
    }
}