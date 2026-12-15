package com.app.common.modules.media.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MediaPlaybackControllerTest {

    @Test
    void swapsDimensionsOnlyForQuarterTurnRotation() {
        assertEquals("1920 × 1080", MediaPlaybackController.orientedDimensions(1920, 1080, 0));
        assertEquals("1080 × 1920", MediaPlaybackController.orientedDimensions(1920, 1080, 90));
        assertEquals("1920 × 1080", MediaPlaybackController.orientedDimensions(1920, 1080, 180));
        assertEquals("1080 × 1920", MediaPlaybackController.orientedDimensions(1920, 1080, 270));
    }

    @Test
    void keepsSeekTargetAtMediaEnd() {
        assertEquals(10_000, MediaPlaybackController.clampSeekTargetMillis(9_000, 30_000, 10_000));
        assertEquals(10_000, MediaPlaybackController.sliderTargetMillis(10_000, 100));
        assertEquals(50, MediaPlaybackController.maxSeekTargetMillis(50));
    }

    @Test
    void interpolatesBetweenUnevenVlcTimeEvents() {
        assertEquals(1_500,
                MediaPlaybackController.interpolatePlaybackMillis(1_000, 500_000_000, 1.0, 10_000));
        assertEquals(2_000,
                MediaPlaybackController.interpolatePlaybackMillis(1_000, 500_000_000, 2.0, 10_000));
        assertEquals(10_000,
                MediaPlaybackController.interpolatePlaybackMillis(9_500, 1_000_000_000, 1.0, 10_000));
    }

    @Test
    void waitsForSeekSampleToCrossTargetDirection() {
        assertFalse(MediaPlaybackController.hasReachedSeekTarget(10_000, 5_000, 9_999));
        assertTrue(MediaPlaybackController.hasReachedSeekTarget(10_000, 5_000, 10_000));
        assertFalse(MediaPlaybackController.hasReachedSeekTarget(5_000, 10_000, 5_001));
        assertTrue(MediaPlaybackController.hasReachedSeekTarget(5_000, 10_000, 5_000));
    }
}
