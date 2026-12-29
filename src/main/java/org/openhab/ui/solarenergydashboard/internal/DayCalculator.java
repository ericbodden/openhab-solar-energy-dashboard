package org.openhab.ui.solarenergydashboard.internal;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.ui.solarenergydashboard.internal.EnergyMath.Energy;
import org.openhab.ui.solarenergydashboard.internal.EnergyMath.Gap;

/**
 * Energy of a day in three stages: total counters, daily counters, integral of the stored power.
 */
@NonNullByDefault
final class DayCalculator {
    /** Where the values come from; samples must also cover the time around the period. */
    interface Source {
        /** null if the role has no item */
        @Nullable
        List<Sample> counter(DashboardRole role, long from, long to);

        /** Power per minute with our signs, null if unknown */
        @Nullable
        List<Sample> power(DashboardRole role, long from, long to);

        /**
         * Whether values of the role should exist: there is an item, and for a day that is over it had values shortly before.
         * Without that condition all days before a battery was installed would be incomplete.
         */
        boolean expected(DashboardRole role, long from, boolean closed);

        /** Start of the day a time belongs to, moved by a number of days */
        long midnight(long time, int days);
    }

    private final Source source;
    private final long from;
    private final long to;
    private final boolean closed;
    private final Set<String> estimated = new TreeSet<>();
    private final Set<String> unknown = new TreeSet<>();
    private boolean offline;
    private boolean complete = true;
    private boolean any;

    private DayCalculator(Source source, long from, long to, boolean closed) {
        this.source = source;
        this.from = from;
        this.to = to;
        this.closed = closed;
    }

    /** @param closed whether the day is over */
    static @Nullable DayRecord compute(Source source, boolean battery, long from, long to, boolean closed) {
        return new DayCalculator(source, from, to, closed).compute(battery);
    }

    private @Nullable DayRecord compute(boolean battery) {
        DoubleUnaryOperator plus = v -> Math.max(0, v), minus = v -> Math.max(0, -v);
        Double pv = energy("pv", DashboardRole.PV_TOTAL, DashboardRole.PV_DAY, DashboardRole.PV, plus);
        Double imported = energy("import", DashboardRole.IMPORT_TOTAL, DashboardRole.IMPORT_DAY, DashboardRole.GRID, plus);
        Double exported = energy("export", DashboardRole.EXPORT_TOTAL, DashboardRole.EXPORT_DAY, DashboardRole.GRID, minus);
        Double charge = battery ? energy("charge", DashboardRole.CHARGE_TOTAL, DashboardRole.CHARGE_DAY, DashboardRole.BATTERY, minus) : null;
        Double discharge = battery ? energy("discharge", DashboardRole.DISCHARGE_TOTAL, DashboardRole.DISCHARGE_DAY, DashboardRole.BATTERY, plus) : null;
        Double direct = energy("direct", DashboardRole.DIRECT_TOTAL, DashboardRole.DIRECT_DAY, null, plus);
        Double home = null;
        // The battery exists, but nobody recorded it: that is not the same as zero
        if (battery && to - from > 5 * EnergyMath.MINUTE && batteryExpected()) {
            if (charge == null && !recorded(DashboardRole.CHARGE_TOTAL, DashboardRole.CHARGE_DAY)) {
                unknown.add("charge");
            }
            if (discharge == null && !recorded(DashboardRole.DISCHARGE_TOTAL, DashboardRole.DISCHARGE_DAY)) {
                unknown.add("discharge");
            }
        }
        if (pv == null || imported == null || discharge == null && unknown.contains("discharge")) { // no balance possible
            home = energy("home", null, null, DashboardRole.HOME, plus);
        }
        if (!any) {
            return null;
        }
        // During a gap often only the growth of solar is known; the rest must not pass for direct use.
        if (direct == null && (exported == null || estimated.contains("pv") && hasDirectCounter())) {
            direct = 0.0;
        }
        DayRecord day = DayRecord.of(value(pv), direct, value(charge), value(discharge), value(imported),
                value(exported));
        if (home != null) {
            day.home = DayRecord.round(home);
        }
        if (offline) { // solar is only known from its total counter, the other counters stood still
            for (String name : battery ? List.of("import", "export", "direct", "charge", "discharge")
                    : List.of("import", "export", "direct")) {
                Double v = switch (name) {
                    case "import" -> imported;
                    case "export" -> exported;
                    case "direct" -> direct;
                    case "charge" -> charge;
                    default -> discharge;
                };
                if (v == null || v < 0.05) {
                    unknown.add(name);
                }
            }
        }
        if (home == null && (unknown.contains("direct") || unknown.contains("discharge") || unknown.contains("import"))) {
            unknown.add("home");
        }
        estimated.removeAll(unknown);
        // What is calculated from estimates is an estimate, too
        if (direct == null && (estimated.contains("pv") || estimated.contains("charge") || estimated.contains("export"))) {
            estimated.add("direct");
        }
        if (home == null && (estimated.contains("direct") || estimated.contains("discharge") || estimated.contains("import"))) {
            estimated.add("home");
        }
        estimated.removeAll(unknown);
        day.unknown = unknown.isEmpty() ? null : List.copyOf(unknown);
        day.estimated = estimated.isEmpty() ? null : List.copyOf(estimated);
        day.complete = closed && complete;
        return day;
    }

    /** Whether a counter had values on this day, even if it stood at zero */
    private boolean recorded(DashboardRole... counters) {
        for (DashboardRole role : counters) {
            List<Sample> samples = source.counter(role, from, to);
            if (samples != null && samples.stream().anyMatch(s -> s.time() > from && s.time() <= to)) {
                return true;
            }
        }
        return false;
    }

    private boolean batteryExpected() {
        return List.of(DashboardRole.BATTERY, DashboardRole.CHARGE_TOTAL, DashboardRole.DISCHARGE_TOTAL, DashboardRole.CHARGE_DAY,
                DashboardRole.DISCHARGE_DAY).stream().anyMatch(role -> source.expected(role, from, closed));
    }

    private @Nullable Double energy(String name, @Nullable DashboardRole total, @Nullable DashboardRole daily, @Nullable DashboardRole power,
            DoubleUnaryOperator part) {
        Energy e = null;
        if (total != null) {
            e = ofCounter(total, s -> ofTotal(s, total, daily));
        }
        if ((e == null || !e.whole()) && daily != null) {
            Energy other = ofCounter(daily, s -> EnergyMath.ofDailyCounter(s, from, to));
            e = other == null ? e : other;
        } else if (e != null && !e.estimated() && total != null && daily != null) {
            Energy other = ofCounter(daily, s -> EnergyMath.ofDailyCounter(s, from, to));
            if (other != null && contradicts(e.kwh(), other.kwh(), total, power, part)) {
                e = other;
            }
        }
        if (e == null && power != null) {
            List<Sample> samples = source.power(power, from, to);
            e = samples == null ? null : EnergyMath.ofPower(samples, part, true);
        }
        if (e == null) {
            return null;
        }
        any = true;
        if (e.estimated()) {
            (e.kwh() == 0 ? unknown : estimated).add(name);
        }
        complete &= e.complete();
        return e.kwh();
    }

    /**
     * Growth of a total counter. If a gap reaches into the day, what was measured counts for the day it was measured on:
     * before the gap by the total counter, on the day after it by the daily counter, which knows everything since
     * midnight. Only the rest belongs to the time without values. So all days together gain what the counter gained.
     */
    private @Nullable Energy ofTotal(List<Sample> samples, DashboardRole total, @Nullable DashboardRole daily) {
        Energy plain = EnergyMath.ofTotalCounter(samples, from, to);
        Gap before = EnergyMath.gapAt(samples, from), after = EnergyMath.gapAt(samples, to);
        if (plain == null || before == null && after == null) {
            return plain;
        }
        boolean silent = before != null && before.end().time() >= to;
        if (silent && plain.kwh() > 0.05) {
            offline |= total == DashboardRole.PV_TOTAL;
        }
        if (daily == null || source.counter(daily, from, to) == null) {
            return plain;
        }
        double kwh;
        if (silent) {
            kwh = 0;
        } else if (before != null) { // the day after the gap
            Double own = dailyAfter(daily, before);
            if (own == null || lost(before, total, daily) == null) {
                return plain;
            }
            kwh = own;
        } else {
            Energy measured = EnergyMath.ofTotalCounter(samples, from, after.start().time());
            kwh = measured == null ? 0 : measured.kwh();
        }
        double share = 0;
        if (silent || after != null) {
            Double part = share(silent ? before : after, total, daily);
            if (part == null) {
                return plain;
            }
            share = part;
        }
        return new Energy(kwh + share, share > 0.05, plain.complete(), plain.whole());
    }

    /** What the daily counter shows for the whole day on which the values return */
    private @Nullable Double dailyAfter(DashboardRole daily, Gap gap) {
        long start = source.midnight(gap.end().time(), 0), end = source.midnight(gap.end().time(), 1);
        List<Sample> samples = source.counter(daily, start, end);
        Energy e = samples == null ? null : EnergyMath.ofDailyCounter(samples, start, end);
        return e == null || e.estimated() ? null : e.kwh();
    }

    /** What the total counter gained during a gap apart from the day on which the values return, null if unclear */
    private @Nullable Double lost(Gap gap, DashboardRole total, DashboardRole daily) {
        long start = source.midnight(gap.end().time(), 0), end = source.midnight(gap.end().time(), 1);
        List<Sample> samples = source.counter(total, start, end);
        Double reading = samples == null ? null : EnergyMath.valueAt(samples, end), own = dailyAfter(daily, gap);
        if (reading == null || own == null) {
            return null;
        }
        double rest = reading - gap.start().value() - own;
        return rest < -1 ? null : (Double) Math.max(0, rest);
    }

    /** Share of this day in what was lost: every day counts the same, the first one from the start of the gap */
    private @Nullable Double share(Gap gap, DashboardRole total, DashboardRole daily) {
        Double rest = lost(gap, total, daily);
        if (rest == null) {
            return null;
        }
        long first = source.midnight(gap.start().time(), 0), second = source.midnight(gap.start().time(), 1);
        long days = Math.max(0, Math.round((source.midnight(gap.end().time(), 0) - second) / 86_400_000.0));
        double begun = usualRest(total, first, gap.start().time(), second);
        if (days + begun < 0.01) {
            begun = 1;
        }
        return rest * (from == first ? begun : 1) / (days + begun);
    }

    /** Which part of a day usually comes after a time, as on the day before; after sunset there is no solar energy. */
    private double usualRest(DashboardRole total, long midnight, long time, long next) {
        long previous = source.midnight(midnight, -1);
        List<Sample> samples = source.counter(total, previous, midnight);
        if (samples != null) {
            Double a = EnergyMath.valueAt(samples, previous), b = EnergyMath.valueAt(samples, midnight),
                    then = EnergyMath.valueAt(samples, previous + time - midnight);
            if (a != null && b != null && then != null && b - a > 0.5) {
                return Math.min(1, Math.max(0, (b - then) / (b - a)));
            }
        }
        return (double) (next - time) / (next - midnight);
    }

    /**
     * Whether the daily counter is right and not the total one, for example because the latter delivers noise. The
     * stored power decides. A total counter that catches up after a standstill is right: the daily one missed that time.
     */
    private boolean contradicts(double total, double daily, DashboardRole totalRole, @Nullable DashboardRole powerRole,
            DoubleUnaryOperator part) {
        if (Math.abs(total - daily) <= Math.max(2, daily / 4)) {
            return false;
        }
        List<Sample> samples = source.counter(totalRole, from, to);
        if (total > daily && samples != null && EnergyMath.stoodStill(samples, from)) {
            return false;
        }
        List<Sample> stored = powerRole == null ? null : source.power(powerRole, from, to);
        Energy judge = stored == null ? null : EnergyMath.ofPower(stored, part, true);
        return judge == null ? total > daily : Math.abs(judge.kwh() - daily) < Math.abs(judge.kwh() - total);
    }

    private boolean hasDirectCounter() {
        return source.counter(DashboardRole.DIRECT_TOTAL, from, to) != null
                || source.counter(DashboardRole.DIRECT_DAY, from, to) != null;
    }

    private @Nullable Energy ofCounter(DashboardRole role, Function<List<Sample>, @Nullable Energy> how) {
        List<Sample> samples = source.counter(role, from, to);
        // some meters only deliver power, their counter stays at zero
        return samples == null || samples.stream().allMatch(s -> s.value() == 0) ? null : how.apply(samples);
    }

    private static double value(@Nullable Double v) {
        return v == null ? 0 : v;
    }
}
