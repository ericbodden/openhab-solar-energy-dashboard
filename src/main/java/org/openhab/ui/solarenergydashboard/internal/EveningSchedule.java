package org.openhab.ui.solarenergydashboard.internal;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.PointType;
import org.openhab.core.storage.Storage;

/**
 * Decides when the notification of the day is due. What has to survive a restart is in the storage.
 */
@NonNullByDefault
class EveningSchedule {
    /** Without a place, or where the sun does not set */
    private static final LocalTime OTHERWISE = LocalTime.of(20, 0);
    /** Later than this it is left out, for example if openHAB was not running */
    private static final Duration LATEST = Duration.ofMinutes(30);
    private static final String ON = "on";
    private static final String DONE = "done";

    private final Storage<String> storage;

    EveningSchedule(Storage<String> storage) {
        this.storage = storage;
    }

    static Instant timeOf(LocalDate date, ZoneId zone, @Nullable PointType place) {
        Instant sunset = place == null ? null
                : SunTimes.sunset(date, zone, place.getLatitude().doubleValue(), place.getLongitude().doubleValue());
        return sunset != null ? sunset : date.atTime(OTHERWISE).atZone(zone).toInstant();
    }

    /** Has to be called when the setting changes, too. @return whether the notification was just switched on */
    boolean update(boolean on, ZonedDateTime now, @Nullable PointType place) {
        if (on == Boolean.parseBoolean(storage.get(ON))) {
            return false;
        }
        storage.put(ON, String.valueOf(on));
        if (on && !now.toInstant().isBefore(timeOf(now.toLocalDate(), now.getZone(), place))) {
            done(now.toLocalDate()); // switched on in the evening: not before tomorrow
        }
        return on;
    }

    boolean isDue(ZonedDateTime now, @Nullable PointType place) {
        LocalDate today = now.toLocalDate();
        Instant due = timeOf(today, now.getZone(), place), time = now.toInstant();
        return !time.isBefore(due) && !time.isAfter(due.plus(LATEST)) && !isDone(today);
    }

    void done(LocalDate date) {
        storage.put(DONE, date.toString());
    }

    private boolean isDone(LocalDate date) {
        String last = storage.get(DONE);
        try {
            return last != null && !LocalDate.parse(last).isBefore(date);
        } catch (DateTimeException e) {
            return false;
        }
    }
}
