package org.openhab.ui.solarenergydashboard.internal;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.service.StartLevelService;

/**
 * Whether openHAB has started, so that items, links and persistence services are there.
 */
@NonNullByDefault
final class Startup {
    /** Some systems never reach the last start level, for example because a thing does not initialize. */
    static final Duration PATIENCE = Duration.ofMinutes(5);

    private final StartLevelService levels;
    private final long since = System.nanoTime();

    Startup(StartLevelService levels) {
        this.levels = levels;
    }

    boolean isComplete() {
        return isComplete(levels.getStartLevel(), Duration.ofNanos(System.nanoTime() - since));
    }

    static boolean isComplete(int level, Duration waited) {
        return level >= StartLevelService.STARTLEVEL_COMPLETE
                || level >= StartLevelService.STARTLEVEL_STATES && waited.compareTo(PATIENCE) >= 0;
    }
}
