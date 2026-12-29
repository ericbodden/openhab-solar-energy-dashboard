package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Expected times from the Python library astral, for the centres of large cities */
class SunTimesTest {
    @ParameterizedTest
    @CsvSource({ //
            "52.52, 13.405, Europe/Berlin, 2026-03-28T18:33:14",
            "52.52, 13.405, Europe/Berlin, 2026-03-29T19:35:00",
            "52.52, 13.405, Europe/Berlin, 2026-06-21T21:32:54",
            "52.52, 13.405, Europe/Berlin, 2026-10-24T17:52:08",
            "52.52, 13.405, Europe/Berlin, 2026-10-25T16:50:05",
            "52.52, 13.405, Europe/Berlin, 2026-12-21T15:53:35",
            "-33.8688, 151.2093, Australia/Sydney, 2026-03-28T18:55:53",
            "-33.8688, 151.2093, Australia/Sydney, 2026-03-29T18:54:32",
            "-33.8688, 151.2093, Australia/Sydney, 2026-06-21T16:53:35",
            "-33.8688, 151.2093, Australia/Sydney, 2026-10-24T19:15:30",
            "-33.8688, 151.2093, Australia/Sydney, 2026-10-25T19:16:21",
            "-33.8688, 151.2093, Australia/Sydney, 2026-12-21T20:05:11",
            "40.7128, -74.006, America/New_York, 2026-03-28T19:16:25",
            "40.7128, -74.006, America/New_York, 2026-03-29T19:17:28",
            "40.7128, -74.006, America/New_York, 2026-06-21T20:30:29",
            "40.7128, -74.006, America/New_York, 2026-10-24T18:02:17",
            "40.7128, -74.006, America/New_York, 2026-10-25T18:00:55",
            "40.7128, -74.006, America/New_York, 2026-12-21T16:31:33",
            "-0.1807, -78.4678, America/Guayaquil, 2026-03-28T18:21:52",
            "-0.1807, -78.4678, America/Guayaquil, 2026-03-29T18:21:34",
            "-0.1807, -78.4678, America/Guayaquil, 2026-06-21T18:18:55",
            "-0.1807, -78.4678, America/Guayaquil, 2026-10-24T18:01:20",
            "-0.1807, -78.4678, America/Guayaquil, 2026-10-25T18:01:14",
            "-0.1807, -78.4678, America/Guayaquil, 2026-12-21T18:15:56",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-03-28T19:20:57",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-03-29T19:19:29",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-06-21T17:11:24",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-10-24T19:45:10",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-10-25T19:46:09",
            "-36.8485, 174.7633, Pacific/Auckland, 2026-12-21T20:39:19",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-03-28T18:46:30",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-03-29T18:45:09",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-06-21T17:44:40",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-10-24T19:07:01",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-10-25T19:07:54",
            "-33.9249, 18.4241, Africa/Johannesburg, 2026-12-21T19:56:39",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-03-28T18:44:55",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-03-29T18:45:14",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-06-21T19:16:05",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-10-24T17:59:49",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-10-25T17:59:08",
            "21.3069, -157.8583, Pacific/Honolulu, 2026-12-21T17:54:38" })
    void sunsetOfCities(double latitude, double longitude, String zone, String expected) {
        LocalDateTime time = LocalDateTime.parse(expected);
        Instant sunset = SunTimes.sunset(time.toLocalDate(), ZoneId.of(zone), latitude, longitude);
        assertNotNull(sunset);
        long seconds = Duration.between(time.atZone(ZoneId.of(zone)), sunset.atZone(ZoneId.of(zone))).abs().toSeconds();
        assertTrue(seconds <= 60, () -> sunset.atZone(ZoneId.of(zone)) + " instead of " + expected);
    }

    @Test
    void noSunsetNearThePoles() {
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        assertNull(SunTimes.sunset(LocalDate.of(2026, 6, 21), oslo, 69.6492, 18.9553)); // Tromsø, midnight sun
        assertNull(SunTimes.sunset(LocalDate.of(2026, 12, 21), oslo, 69.6492, 18.9553)); // polar night
        assertNotNull(SunTimes.sunset(LocalDate.of(2026, 3, 21), oslo, 69.6492, 18.9553));
        assertNull(SunTimes.sunset(LocalDate.of(2026, 6, 21), oslo, 90, 0));
    }

    @Test
    void aSunsetAfterMidnightDoesNotCount() { // Reykjavik, 00:03 of the next day
        assertNull(SunTimes.sunset(LocalDate.of(2026, 6, 21), ZoneId.of("Atlantic/Reykjavik"), 64.1466, -21.9426));
    }
}
