package org.openhab.ui.solarenergydashboard.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Time of the sunset from the place, by the equations of the NOAA. Accurate to about a minute outside the polar regions.
 */
@NonNullByDefault
final class SunTimes {
    /** Upper edge of the sun at the horizon, including the refraction */
    private static final double ZENITH = 90.833;
    private static final long DAY = Duration.ofDays(1).toMillis();
    private static final long J2000 = Instant.parse("2000-01-01T12:00:00Z").toEpochMilli();

    private SunTimes() {
    }

    /** @return null if the sun does not set on this day, or only after midnight */
    static @Nullable Instant sunset(LocalDate date, ZoneId zone, double latitude, double longitude) {
        long midday = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
        long noon = noon(midday, longitude, midday);
        long sunset = noon;
        for (int i = 0; i < 4; i++) { // the sun moves on until the evening
            double declination = sun(sunset)[0], lat = Math.toRadians(latitude);
            double cos = (Math.cos(Math.toRadians(ZENITH)) - Math.sin(lat) * Math.sin(declination))
                    / (Math.cos(lat) * Math.cos(declination));
            if (!(Math.abs(cos) <= 1)) {
                return null;
            }
            sunset = noon(midday, longitude, sunset) + Math.round(Math.toDegrees(Math.acos(cos)) / 360 * DAY);
        }
        Instant time = Instant.ofEpochMilli(sunset);
        return time.atZone(zone).toLocalDate().equals(date) ? time : null;
    }

    /** Highest position of the sun next to the middle of the day, with the equation of time of the given moment */
    private static long noon(long midday, double longitude, long moment) {
        long noon = Math.floorDiv(midday, DAY) * DAY + DAY / 2
                - Math.round((4 * longitude + sun(moment)[1]) * EnergyMath.MINUTE);
        return noon + Math.round((midday - noon) / (double) DAY) * DAY;
    }

    /** Declination in radians and equation of time in minutes */
    private static double[] sun(long time) {
        double t = (time - J2000) / (double) DAY / 36525;
        double meanLongitude = Math.toRadians((280.46646 + t * (36000.76983 + t * 0.0003032)) % 360);
        double anomaly = Math.toRadians(357.52911 + t * (35999.05029 - 0.0001537 * t));
        double eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
        double center = Math.toRadians(Math.sin(anomaly) * (1.914602 - t * (0.004817 + 0.000014 * t))
                + Math.sin(2 * anomaly) * (0.019993 - 0.000101 * t) + Math.sin(3 * anomaly) * 0.000289);
        double node = Math.toRadians(125.04 - 1934.136 * t);
        double apparent = meanLongitude + center - Math.toRadians(0.00569 + 0.00478 * Math.sin(node));
        double tilt = Math.toRadians(23.439291 - 0.0130042 * t + 0.00256 * Math.cos(node));
        double declination = Math.asin(Math.sin(tilt) * Math.sin(apparent));
        double y = Math.pow(Math.tan(tilt / 2), 2);
        double equation = y * Math.sin(2 * meanLongitude) - 2 * eccentricity * Math.sin(anomaly)
                + 4 * eccentricity * y * Math.sin(anomaly) * Math.cos(2 * meanLongitude)
                - 0.5 * y * y * Math.sin(4 * meanLongitude) - 1.25 * eccentricity * eccentricity * Math.sin(2 * anomaly);
        return new double[] { declination, 4 * Math.toDegrees(equation) };
    }
}
