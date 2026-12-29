package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class StartupTest {
    @Test
    void completeAtTheLastLevelOrAfterAWhile() {
        assertTrue(Startup.isComplete(100, Duration.ZERO));
        assertFalse(Startup.isComplete(80, Duration.ofMinutes(4)));
        for (int level : new int[] { 30, 50, 80 }) {
            assertTrue(Startup.isComplete(level, Startup.PATIENCE), "stuck at " + level);
        }
    }

    @Test
    void neverWithoutTheStatesOfTheItems() {
        assertFalse(Startup.isComplete(20, Duration.ofDays(1)));
        assertFalse(Startup.isComplete(0, Duration.ofDays(1)));
    }
}
