package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.openhab.ui.solarenergydashboard.internal.EnergyMath.Energy;

class EnergyMathTest {
    private static final long H = 3_600_000, M = 60_000;
    private static final long DAY = 24 * H;

    /** alternating hour and value */
    private static List<Sample> at(double... hoursAndValues) {
        List<Sample> list = new ArrayList<>();
        for (int i = 0; i < hoursAndValues.length; i += 2) {
            list.add(new Sample(Math.round(hoursAndValues[i] * H), hoursAndValues[i + 1]));
        }
        return list;
    }

    private static double total(double... v) {
        return EnergyMath.ofTotalCounter(at(v), 0, DAY).kwh();
    }

    private static double daily(double... v) {
        return EnergyMath.ofDailyCounter(at(v), 0, DAY).kwh();
    }

    @Test
    void totalCounterGrowsBetweenTheDayBoundaries() {
        assertEquals(10, total(-0.5, 100, 0, 100, 12, 106, 24, 110, 24.5, 111), 1e-9);
        // boundary between two samples
        assertEquals(6, total(-0.5, 100, 0.5, 102, 23.5, 106, 24.5, 108), 1e-9);
    }

    @Test
    void totalCounterSpreadsAGapEvenly() {
        // no values from 24 h before until 48 h after the start
        Energy e = EnergyMath.ofTotalCounter(at(-24, 100, 48, 160), 0, DAY);
        assertEquals(20, e.kwh(), 1e-9);
        assertTrue(e.estimated());
        assertTrue(e.complete());
    }

    @Test
    void openEndIsNotComplete() {
        Energy e = EnergyMath.ofTotalCounter(at(0, 100, 10, 103), 0, DAY);
        assertEquals(3, e.kwh(), 1e-9);
        assertFalse(e.complete());
        assertNull(EnergyMath.ofTotalCounter(at(-3, 100), 0, DAY));
        assertNull(EnergyMath.ofTotalCounter(List.of(), 0, DAY));
    }

    @Test
    void resetOfTheTotalCounterLosesNothing() {
        assertEquals(7, total(0, 100, 10, 105, 10.1, 0, 20, 2, 24, 2), 1e-9);
    }

    @Test
    void replacedCounterDoesNotCountItsReading() {
        assertEquals(5, total(0, 100, 10, 103, 10.1, 9000, 24, 9002), 1e-9);
    }

    @Test
    void shortReadingErrorIsIgnored() {
        assertEquals(5, total(0, 100, 10, 103, 10.05, 0, 10.1, 103.1, 24, 105), 1e-9);
        assertEquals(12, daily(0, 0, 10, 8, 10.02, 0, 10.05, 8, 24, 12), 1e-9);
        // rrd4j stores averages, so the error may last for several values
        assertEquals(5, total(0, 100, 10, 103, 10.05, 51, 10.1, 0, 10.15, 60, 10.2, 103, 24, 105), 1e-9);
    }

    @Test
    void dailyCounterMayResetEarlyOrLate() {
        // reset an hour late: the first hour still belongs to the counter of the day before
        assertEquals(12.4, daily(-0.1, 20, 0, 20, 0.5, 20.2, 0.99, 20.4, 1, 0, 12, 7, 23.9, 12, 24, 12), 0.01);
        // reset an hour early
        assertEquals(12.5, daily(-0.1, 0.1, 0.5, 0.1, 12, 7, 22.9, 12.1, 23, 0, 23.9, 0.5, 24, 0.5), 1e-9);
    }

    @Test
    void dailyCounterAfterAGapOverMidnight() {
        assertEquals(6, daily(-10, 3, 9, 5, 24, 6), 1e-9);
        assertEquals(6, daily(-10, 12, 9, 5, 24, 6), 1e-9);
        assertEquals(6, daily(9, 5, 24, 6), 1e-9);
        // openHAB started shortly after midnight, the counter still shows the day before
        assertEquals(6, daily(0.2, 20, 0.5, 20, 0.6, 0, 12, 5, 24, 6), 1e-9);
    }

    @Test
    void dailyCounterInCoarseArchives() {
        // hourly averages, reset at 1:00 because of daylight saving time
        List<Sample> list = new ArrayList<>();
        for (int h = -2; h <= 26; h++) {
            list.add(new Sample(h * H, h <= 0 ? 28 : h == 1 ? 14 : h < 8 ? 0 : h < 18 ? (h - 7) * 3 : 30));
        }
        assertEquals(30, EnergyMath.ofDailyCounter(list, 0, DAY).kwh(), 1e-9);
    }

    @Test
    void hourlyAveragesOfADailyCounterLoseNothing() {
        // 1 kW all the time; reset at midnight, or an hour late; the averages belong to the middle of an hour
        for (int reset = 0; reset <= 1; reset++) {
            List<Sample> list = new ArrayList<>();
            for (int h = -3; h < 27; h++) {
                list.add(new Sample(h * H + H / 2, Math.floorMod(h - reset, 24) + 0.5));
            }
            assertEquals(24, EnergyMath.ofDailyCounter(list, 0, DAY).kwh(), 1e-9);
        }
    }

    @Test
    void averageAcrossTheResetIsNoEnergy() {
        // quarter hours with 0.4 kW; one average mixes the values before and after the reset, on either side of midnight
        for (int mixed = -1; mixed <= 0; mixed++) {
            List<Sample> list = new ArrayList<>();
            for (int q = -8; q < 104; q++) {
                int ofDay = Math.floorMod(q, 96);
                boolean mix = Math.floorMod(q - mixed, 96) == 0;
                list.add(new Sample(q * H / 4 + H / 8, mix ? 5 : (ofDay + 0.5) * 0.1));
            }
            assertEquals(9.6, EnergyMath.ofDailyCounter(list, 0, DAY).kwh(), 0.15);
        }
    }

    @Test
    void resetWithinAnAverage() {
        // 1 kW all the time, the counter is reset at 0:45, so the average from 0 to 1 h mixes both
        List<Sample> list = new ArrayList<>();
        for (int h = -2; h <= 25; h++) {
            double since = h - 0.25; // hours since the reset in the middle of this hour
            list.add(new Sample(h * H + H / 2,
                    h == 0 ? 0.75 * 23.625 + 0.25 * 0.125 : h == 24 ? 0.75 * 23.625 + 0.25 * 0.125 : Math.floorMod(h, 24) < h || h < 0
                            ? h < 0 ? since + 24 : since - 24 : since));
        }
        assertEquals(24, EnergyMath.ofDailyCounter(list, 0, DAY).kwh(), 0.3);
    }

    @Test
    void averagesBelongToTheMiddleOfTheirPeriod() {
        assertEquals(at(0.5, 1, 1.5, 2, 2.5, 3), EnergyMath.centered(at(1, 1, 2, 2, 3, 3)));
        List<Sample> fine = List.of(new Sample(M, 1), new Sample(2 * M, 1), new Sample(3 * M, 1));
        assertSame(fine, EnergyMath.centered(fine));
    }

    @Test
    void frozenDailyCounterMissedItsReset() {
        List<Sample> list = new ArrayList<>();
        for (int h = -2; h <= 24; h++) {
            list.add(new Sample(h * H, h < 20 ? 28.6 : 34));
        }
        assertEquals(34, EnergyMath.ofDailyCounter(list, 0, DAY).kwh(), 1e-9);
        // back online with a lower value, with one average in between
        assertEquals(39, daily(-1, 28.9, 0, 28.9, 5, 28.9, 9, 28.9, 10, 26.3, 11, 12, 12, 14, 24, 39), 1e-9);
        assertEquals(0, EnergyMath.ofDailyCounter(list.subList(0, 20), 0, DAY).kwh(), 1e-9);
    }

    @Test
    void frozenTotalCounterIsAGap() {
        List<Sample> list = new ArrayList<>();
        for (int h = -48; h <= 72; h++) {
            list.add(new Sample(h * H, h < -30 ? 1000 + h + 30 : h < 50 ? 1000 : h == 50 ? 1100 : 1160 + (h - 50) * 0.5));
        }
        assertTrue(EnergyMath.mayBeFrozen(list.subList(30, 60)));
        Energy e = EnergyMath.ofTotalCounter(EnergyMath.withoutFrozen(list, false), 0, DAY);
        assertEquals(160.5 * 24 / 81, e.kwh(), 0.5);
        assertTrue(e.estimated());
        // standing still and then growing slowly is normal
        List<Sample> normal = at(-20, 100, -10, 100, 0, 100, 10, 100, 11, 104, 12, 110);
        assertSame(normal, EnergyMath.withoutFrozen(normal, false));
        // solar energy never pauses for longer than a night
        assertEquals(List.of(normal.get(0), normal.get(4), normal.get(5)), EnergyMath.withoutFrozen(normal, true));
    }

    @Test
    void noisyTotalCounter() {
        List<Sample> clean = EnergyMath.withoutErrors(at(-12, 9130, -5, 9050, 0, 8900, 5, 9131, 9, 9010, 12, 9135, 20, 9000,
                24, 8950, 30, 9136));
        assertEquals(5.3, EnergyMath.ofTotalCounter(clean, 0, DAY).kwh(), 0.5);
        assertEquals(3, EnergyMath.ofTotalCounter(EnergyMath.withoutErrors(at(0, 100, 5, 101, 5.1, 60000, 5.2, 101, 24, 103)),
                0, DAY).kwh(), 1e-9);
        // a real reset stays
        assertEquals(4, EnergyMath.ofTotalCounter(EnergyMath.withoutErrors(at(0, 100, 5, 102, 6, 0, 24, 2)), 0, DAY).kwh(), 1e-9);
    }

    @Test
    void powerIsIntegratedWithoutGaps() {
        List<Sample> power = new ArrayList<>();
        for (int m = 0; m <= 60; m++) {
            power.add(new Sample(m * M, 1000));
        }
        for (int m = 180; m <= 240; m++) {
            power.add(new Sample(m * M, -2000));
        }
        assertEquals(1, EnergyMath.ofPower(power, v -> Math.max(0, v), true).kwh(), 1e-9);
        assertEquals(2, EnergyMath.ofPower(power, v -> Math.max(0, -v), true).kwh(), 1e-9);
        assertTrue(EnergyMath.ofPower(power, v -> v, true).estimated());
    }

    @Test
    void severalBatteriesTogether() {
        TreeMap<Long, Double> a = new TreeMap<>(java.util.Map.of(0L, 10.0, M, 20.0)), b = new TreeMap<>(java.util.Map.of(M, 40.0));
        assertEquals(java.util.Map.of(M, 60.0), EnergyMath.together(List.of(a, b), false));
        assertEquals(java.util.Map.of(M, 30.0), EnergyMath.together(List.of(a, b), true));
        assertEquals(a, EnergyMath.together(List.of(a), true));
    }

    @Test
    void powerInHourlyAverages() {
        List<Sample> power = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            power.add(new Sample(h * H + H / 2, h < 12 ? 1000 : -500));
        }
        assertEquals(12, EnergyMath.ofPower(power, v -> Math.max(0, v), true).kwh(), 1e-9);
        assertEquals(6, EnergyMath.ofPower(power, v -> Math.max(0, -v), true).kwh(), 1e-9);
        power.subList(3, 6).clear(); // a gap
        assertEquals(9, EnergyMath.ofPower(power, v -> Math.max(0, v), true).kwh(), 1e-9);
    }

    @Test
    void batteryDirectionFollowsFromTheBalance() {
        assertEquals(500, EnergyMath.signed(-500, 0d, 600d, 100d));
        assertEquals(-500, EnergyMath.signed(500, 1000d, 500d, 0d));
        assertEquals(500, EnergyMath.signed(500, null, 500d, 0d));
    }

    @Test
    void unchangedValuesAreRepeatedOnlyWhileOpenhabWasRunning() {
        TreeMap<Long, Double> home = new TreeMap<>(), pv = new TreeMap<>();
        for (long m = 0; m < 60; m += 5) {
            home.put(m * M, 300.0 + m);
        }
        home.put(300 * M, 400.0);
        List<Double> before = Arrays.asList(null, 0.0);
        EnergyMath.fillUnchanged(List.of(home, pv), before);
        assertEquals(0.0, pv.get(0L));
        assertEquals(0.0, pv.get(33 * M));
        assertEquals(330.0, home.get(33 * M));
        assertNull(pv.get(120 * M));
        assertEquals(0.0, pv.get(300 * M));
    }
}
