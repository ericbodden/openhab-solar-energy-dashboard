package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.ui.solarenergydashboard.internal.DashboardRole.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.types.UnDefType;
import org.openhab.ui.solarenergydashboard.internal.Roles.Assignment;
import org.openhab.ui.solarenergydashboard.internal.Roles.Battery;

class DayCalculatorTest {
    private static final long H = 3_600_000, DAY = 24 * H;

    private static class Fake implements DayCalculator.Source {
        final Map<DashboardRole, List<Sample>> counters = new EnumMap<>(DashboardRole.class);
        final Map<DashboardRole, List<Sample>> power = new EnumMap<>(DashboardRole.class);
        boolean item, before;

        Fake with(DashboardRole role, double begin, double end) {
            List<Sample> list = new ArrayList<>();
            for (int h = 0; h <= 24; h++) {
                list.add(new Sample(h * H, begin + (end - begin) * h / 24));
            }
            counters.put(role, list);
            return this;
        }

        Fake with(DashboardRole role, double watt) {
            List<Sample> list = new ArrayList<>();
            for (long t = 0; t <= DAY; t += 60_000) {
                list.add(new Sample(t, watt));
            }
            power.put(role, list);
            return this;
        }

        @Override
        public List<Sample> counter(DashboardRole role, long from, long to) {
            return counters.get(role);
        }

        @Override
        public boolean expected(DashboardRole role, long from, boolean closed) {
            return role == BATTERY && item && (!closed || before);
        }

        @Override
        public long midnight(long time, int days) {
            return (Math.floorDiv(time, DAY) + days) * DAY;
        }

        @Override
        public List<Sample> power(DashboardRole role, long from, long to) {
            return power.get(role);
        }
    }

    @Test
    void totalCountersFirst() {
        DayRecord day = DayCalculator.compute(new Fake().with(PV_TOTAL, 100, 130).with(PV_DAY, 0, 29)
                .with(DIRECT_TOTAL, 50, 58).with(CHARGE_TOTAL, 10, 19).with(DISCHARGE_TOTAL, 10, 17)
                .with(IMPORT_TOTAL, 5, 6).with(EXPORT_TOTAL, 5, 18), true, 0, DAY, true);
        assertEquals(30, day.pv);
        assertEquals(8, day.direct);
        assertEquals(16, day.home);
        assertNull(day.estimated);
        assertTrue(day.complete);
    }

    @Test
    void dailyCounterWhereTheTotalOneStartsLate() {
        Fake fake = new Fake().with(PV_DAY, 0, 20).with(IMPORT_DAY, 0, 3);
        fake.counters.put(PV_TOTAL, List.of(new Sample(15 * H, 8000), new Sample(20 * H, 8001), new Sample(DAY, 8001)));
        assertEquals(20, DayCalculator.compute(fake, false, 0, DAY, true).pv);
    }

    @Test
    void directUseWithoutCounterIsWhatIsLeft() {
        DayRecord day = DayCalculator.compute(new Fake().with(PV_DAY, 0, 20).with(IMPORT_DAY, 0, 3)
                .with(EXPORT_DAY, 0, 12), false, 0, DAY, true);
        assertEquals(8, day.direct);
        assertEquals(11, day.home);
        assertEquals(0, day.charge);
    }

    /** total counter that gains {@code kwh} on the day, moving on the day before or not */
    private static List<Sample> total(double kwh, boolean movedBefore) {
        List<Sample> list = new ArrayList<>();
        for (int h = -12; h <= 24; h++) {
            list.add(new Sample(h * H, 9000 + (h <= 0 ? movedBefore ? h * 0.1 : 0 : kwh * h / 24)));
        }
        return list;
    }

    @Test
    void impossibleTotalCounterLosesAgainstTheDailyOne() {
        Fake fake = new Fake().with(PV_DAY, 0, 1.4);
        fake.counters.put(PV_TOTAL, total(54, true));
        assertEquals(1.4, DayCalculator.compute(fake, false, 0, DAY, true).pv);
        // the power agrees with the daily counter, or with the total one
        assertEquals(1.4, DayCalculator.compute(fake.with(PV, 60), false, 0, DAY, true).pv);
        assertEquals(54, DayCalculator.compute(fake.with(PV, 2200), false, 0, DAY, true).pv);
        // after a standstill the total counter knows more
        fake = new Fake().with(PV_DAY, 0, 9).with(PV, 380);
        fake.counters.put(PV_TOTAL, total(24, false));
        assertEquals(24, DayCalculator.compute(fake, false, 0, DAY, true).pv);
    }

    /** Hourly readings from day 0 to 6; the inverter is offline from 20:00 on day 1 to 10:00 on day 4, 12 kWh a day from 8 to 20 h */
    private static Fake offline(boolean stored) {
        List<Sample> total = new ArrayList<>(), daily = new ArrayList<>();
        for (int h = 0; h <= 6 * 24; h++) {
            boolean off = h > 44 && h < 4 * 24 + 10;
            int seen = off ? 44 : h;
            if (off && !stored) {
                continue;
            }
            int today = Math.max(0, Math.min(12, seen % 24 - 8));
            total.add(new Sample(h * H, 1000 + seen / 24 * 12 + today));
            daily.add(new Sample(h * H, today));
        }
        Fake fake = new Fake() {
            private List<Sample> near(List<Sample> list, long from, long to) {
                List<Sample> near = new ArrayList<>(list);
                near.removeIf(s -> s.time() < from - 5 * DAY || s.time() > to + 5 * DAY);
                return near;
            }

            @Override
            public List<Sample> counter(DashboardRole role, long from, long to) {
                return role == PV_TOTAL ? EnergyMath.withoutFrozen(near(total, from, to), true)
                        : role == PV_DAY || role == IMPORT_DAY ? near(daily, from, to) : null;
            }
        };
        return fake;
    }

    @Test
    void daysAroundAGapKeepWhatWasMeasured() {
        for (boolean stored : new boolean[] { true, false }) {
            double sum = 0;
            for (int d = 1; d <= 5; d++) {
                DayRecord day = DayCalculator.compute(offline(stored), false, d * DAY, (d + 1) * DAY, true);
                sum += day.pv;
                assertEquals(12, day.pv, 0.02, "day " + d + " stored " + stored);
                boolean silent = d == 2 || d == 3;
                assertEquals(silent ? List.of("pv") : null, day.estimated, "day " + d);
                assertEquals(silent, day.unknown != null && day.unknown.contains("import") && day.unknown.contains("home"));
            }
            assertEquals(60, sum, 0.05); // exactly what the total counter gained
        }
    }

    @Test
    void gapIsNotTakenForDirectUse() {
        Fake fake = new Fake().with(EXPORT_DAY, 0, 0);
        fake.counters.put(PV_TOTAL, List.of(new Sample(-DAY, 100), new Sample(2 * DAY, 190)));
        fake.counters.put(DIRECT_DAY, List.of());
        DayRecord day = DayCalculator.compute(fake, false, 0, DAY, true);
        assertEquals(30, day.pv);
        assertEquals(0, day.direct);
        assertEquals(List.of("pv"), day.estimated);
    }

    @Test
    void powerAsLastResortIsMarked() {
        DayRecord day = DayCalculator.compute(new Fake().with(PV, 1000).with(GRID, -400).with(BATTERY, -100), true, 0,
                DAY, true);
        assertEquals(24, day.pv, 0.01);
        assertEquals(9.6, day.exported, 0.01);
        assertEquals(2.4, day.charge, 0.01);
        assertEquals(12, day.home, 0.01);
        assertEquals(List.of("charge", "direct", "export", "home", "pv"), day.estimated);
    }

    @Test
    void aBatteryNobodyRecordedIsNotZero() {
        Fake fake = new Fake().with(PV, 1000).with(GRID, 500);
        fake.item = true;
        DayRecord today = DayCalculator.compute(fake, true, 0, DAY, false);
        assertEquals(List.of("charge", "discharge", "home"), today.unknown);
        assertEquals(24, today.pv);
        assertEquals(12, today.imported);
        // a day that is over: only if there was a battery before
        assertNull(DayCalculator.compute(fake, true, 0, DAY, true).unknown);
        fake.before = true;
        assertEquals(List.of("charge", "discharge", "home"), DayCalculator.compute(fake, true, 0, DAY, true).unknown);
        // the power of the home is known without the balance
        DayRecord measured = DayCalculator.compute(fake.with(HOME, 1500), true, 0, DAY, true);
        assertEquals(List.of("charge", "discharge"), measured.unknown);
        assertEquals(36, measured.home);
    }

    @Test
    void anIdleBatteryAndNoBatteryAreZero() {
        Fake fake = new Fake().with(PV, 1000).with(GRID, 500).with(BATTERY, 0);
        fake.item = fake.before = true;
        DayRecord idle = DayCalculator.compute(fake, true, 0, DAY, true);
        assertNull(idle.unknown);
        assertEquals(36, idle.home);
        DayRecord none = DayCalculator.compute(new Fake().with(PV, 1000).with(GRID, 500), false, 0, DAY, false);
        assertNull(none.unknown);
        assertEquals(36, none.home);
        // in winter the daily counter may stand at zero all day
        fake.power.remove(BATTERY);
        assertNull(DayCalculator.compute(fake.with(CHARGE_DAY, 0, 0).with(DISCHARGE_DAY, 0, 0), true, 0, DAY, true).unknown);
        fake.counters.clear();
        // just after midnight nothing can be stored yet
        assertNull(DayCalculator.compute(fake, true, 0, 2 * 60_000, false).unknown);
    }

    @Test
    void counterThatNeverCountsIsReplaced() {
        DayRecord day = DayCalculator.compute(new Fake().with(PV_TOTAL, 0, 0).with(PV, 500).with(GRID, 0), false, 0,
                DAY, true);
        assertEquals(12, day.pv, 0.01);
    }

    @Test
    void withoutSolarHomeComesFromItsPower() {
        DayRecord day = DayCalculator.compute(new Fake().with(HOME, 500), false, 0, DAY, true);
        assertEquals(12, day.home, 0.01);
        assertNull(DayCalculator.compute(new Fake(), true, 0, DAY, true));
    }

    @Test
    void balanceFillsWhatIsMissing() {
        Assignment some = new Assignment(List.of("x"), 1, false);
        Roles evcc = new Roles("evcc", Map.of(PV, some, GRID, some, BATTERY, some), Battery.SIGNED);
        Map<DashboardRole, Double> v = new EnumMap<>(Map.of(PV, 3000d, GRID, -500d, BATTERY, -1000d));
        PowerSeries.balance(evcc, v);
        assertEquals(1500, v.get(HOME));
        v = new EnumMap<>(Map.of(PV, 3000d, GRID, -500d)); // battery unknown right now
        PowerSeries.balance(evcc, v);
        assertNull(v.get(HOME));
        Roles sungrow = new Roles("sungrow", Map.of(PV, some, GRID, some, BATTERY, some, HOME, some), Battery.BALANCE);
        TreeMap<Long, Double> pv = new TreeMap<>(Map.of(0L, 0d)), home = new TreeMap<>(Map.of(0L, 700d)),
                grid = new TreeMap<>(Map.of(0L, 0d)), battery = new TreeMap<>(Map.of(0L, -700d));
        assertEquals(700, PowerSeries.balanceAll(sungrow, Map.of(PV, pv, HOME, home, GRID, grid, BATTERY, battery))
                .get(BATTERY).get(0).value());
    }

    /** Measured on an inverter whose "signed" battery power is always positive; its wide range register confirms the direction */
    @Test
    void theBalanceFindsTheDirectionOfAnUnsignedBattery() {
        Assignment some = new Assignment(List.of("x"), 1, false);
        Roles sungrow = new Roles("sungrow", Map.of(PV, some, GRID, some, BATTERY, some, HOME, some), Battery.BALANCE);
        // PV, home, grid (+ = import), battery as reported (inverted by the profile), battery as it should be
        double[][] measured = { { 236, 5267, 10351, -5320, -5320 }, { 741, 585, -1, -155, -155 }, { 778, 537, 1, -242, -242 },
                { 517, 2034, 1, -1517, 1517 }, { 689, 1568, 6, -873, 873 }, { 602, 1495, 5, -888, 888 } };
        for (double[] m : measured) {
            Map<DashboardRole, Double> v = new EnumMap<>(Map.of(PV, m[0], HOME, m[1], GRID, m[2], BATTERY, m[3]));
            PowerSeries.balance(sungrow, v);
            assertEquals(m[4], v.get(BATTERY));
        }
    }

    @Test
    void unitsDecide() {
        assertEquals(1400, Values.read(new QuantityType<>("1.4 kW"), POWER_KIND));
        assertEquals(2, Values.read(new QuantityType<>("2000 Wh"), DashboardRole.Kind.ENERGY), 1e-9);
        assertEquals(64, Values.read(new QuantityType<>("0.64"), DashboardRole.Kind.PERCENT), 1e-9);
        assertEquals(64, Values.read(new QuantityType<>("64 %"), DashboardRole.Kind.PERCENT), 1e-9);
        assertEquals(64, Values.read(new DecimalType(64), DashboardRole.Kind.PERCENT), 1e-9);
        assertNull(Values.read(new QuantityType<>("3 °C"), POWER_KIND));
        assertNull(Values.read(UnDefType.UNDEF, POWER_KIND));
        assertNull(Values.read(null, POWER_KIND));
    }

    private static final DashboardRole.Kind POWER_KIND = DashboardRole.Kind.POWER;
}
