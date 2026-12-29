package org.openhab.ui.solarenergydashboard.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.function.DoubleUnaryOperator;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Energy from counters and power, robust against counter resets, reading errors and gaps. No openHAB dependencies.
 */
@NonNullByDefault
final class EnergyMath {
    static final long MINUTE = 60_000L;
    static final long GAP = 20 * MINUTE;
    private static final long GLITCH = 30 * MINUTE;
    private static final long LONG_GAP = 2 * 60 * MINUTE; // old values of rrd4j are an hour apart
    private static final long FROZEN = 6 * 60 * MINUTE;
    /** No night is that long, so a solar counter standing still for longer was not read. */
    private static final long STANDSTILL = 20 * 60 * MINUTE;
    private static final double JUMP_KW = 15;
    private static final double MAX_KW = 100;
    private static final double TOLERANCE = 0.05;

    /**
     * @param estimated whether the value was interpolated over a gap or integrated from the power
     * @param complete whether later values cannot change it any more
     * @param whole false if the first part is missing because the counter was not stored before
     */
    record Energy(double kwh, boolean estimated, boolean complete, boolean whole) {
    }

    private EnergyMath() {
    }

    /**
     * Growth of a counter that never resets on purpose, from the last sample before to the first one after the period.
     * What a counter gained during a gap is spread evenly over the gap.
     */
    static @Nullable Energy ofTotalCounter(List<Sample> samples, long from, long to) {
        List<Sample> inside = new ArrayList<>();
        Sample before = null, after = null;
        for (Sample s : samples) {
            if (s.time() <= from) {
                before = s;
            } else if (s.time() < to) {
                inside.add(s);
            } else {
                after = s;
                break;
            }
        }
        if (inside.isEmpty() && (before == null || after == null)) {
            return null;
        }
        boolean estimated = false;
        List<Sample> row = new ArrayList<>();
        Sample first = inside.isEmpty() ? after : inside.get(0);
        Sample last = inside.isEmpty() ? before : inside.get(inside.size() - 1);
        if (before != null && first != null) {
            row.add(at(from, before, first));
            estimated |= isEstimate(before, first);
        }
        row.addAll(inside);
        if (after != null && last != null) {
            row.add(at(to, last, after));
            estimated |= isEstimate(last, after);
        }
        return new Energy(growth(row, false), estimated, after != null, before != null);
    }

    /**
     * Growth of a counter that starts from zero every day. The reset may come early or late, as some inverters ignore
     * daylight saving time.
     */
    static @Nullable Energy ofDailyCounter(List<Sample> samples, long from, long to) {
        List<Sample> row = new ArrayList<>();
        Sample earlier = null, before = null, after = null;
        for (Sample s : samples) {
            if (s.time() <= from) {
                earlier = before;
                before = s;
            } else if (s.time() < to) {
                row.add(s);
            } else {
                after = s;
                if (s.time() == to) {
                    row.add(s);
                }
                break;
            }
        }
        boolean complete = after != null;
        if (row.isEmpty()) {
            return null;
        }
        if (before != null && dropFrozen(row, before, from)) {
            if (row.isEmpty()) {
                return new Energy(0, true, complete, true);
            }
            before = null;
        }
        Sample first = row.get(0), last = row.get(row.size() - 1);
        double untilReset = earlier == null || before == null ? 0 : beforeLateReset(List.of(earlier, before), row, from);
        if (before != null && first.time() - before.time() <= LONG_GAP) {
            row.add(0, at(from, before, first));
        } else if (!resetsUntil(row, from + 3 * 60 * MINUTE)) { // otherwise it still shows the previous day
            row.add(0, new Sample(from, 0));
        }
        if (after != null && after != last && after.time() - last.time() <= LONG_GAP) {
            // the counter goes on until midnight, even if the next value comes after the reset
            if (after.value() >= last.value() - TOLERANCE) {
                row.add(at(to, last, after));
            } else if (row.size() > 1 && last.value() < row.get(row.size() - 2).value() - TOLERANCE) {
                row.add(new Sample(to, 0)); // the last average is already a mixture of before and after the reset
            } else {
                row.add(new Sample(to, last.value() + rise(row, row.size() - 1) * (to - last.time())));
            }
        }
        return new Energy(untilReset + growth(row, true), false, complete, true);
    }

    /** What was counted between midnight and a reset shortly afterwards, if one average covers both */
    private static double beforeLateReset(List<Sample> before, List<Sample> row, long from) {
        double peak = before.get(1).value(), mixed = row.get(0).value();
        long time = row.get(0).time(), span = time - before.get(1).time();
        if (row.size() < 2 || span > LONG_GAP || mixed >= peak - TOLERANCE || row.get(1).value() >= mixed - TOLERANCE) {
            return 0;
        }
        return rise(before, 1) * Math.max(0, time - span / 2 + span * mixed / peak - from);
    }

    /** Growth per millisecond just before a value, 0 if unknown */
    private static double rise(List<Sample> row, int i) {
        if (i < 1) {
            return 0;
        }
        Sample a = row.get(i - 1), b = row.get(i);
        long span = b.time() - a.time();
        return span <= 0 || span > LONG_GAP || b.value() < a.value() || b.value() - a.value() > possible(span) ? 0
                : (b.value() - a.value()) / span;
    }

    /** Hours after midnight a daily counter must have been reset; if it still shows the old value, the inverter was offline. */
    private static boolean dropFrozen(List<Sample> row, Sample before, long from) {
        int same = 0;
        while (same < row.size() && Math.abs(row.get(same).value() - before.value()) < 0.01) {
            same++;
        }
        if (before.value() <= TOLERANCE || same == 0 || row.get(same - 1).time() < from + 3 * 60 * MINUTE) {
            return false;
        }
        row.subList(0, same).clear();
        while (row.size() > 1 && row.get(0).value() < before.value()
                && row.get(1).value() < row.get(0).value() - TOLERANCE) {
            row.remove(0); // an average of the old and the new value
        }
        return true;
    }

    private static boolean resetsUntil(List<Sample> row, long time) {
        for (int i = 1; i < row.size() && row.get(i).time() <= time; i++) {
            if (row.get(i).value() < row.get(i - 1).value() - TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes reading errors of a total counter: values that are too low although the counter had been and will be higher
     * again, and values that jump up only to fall back.
     */
    static List<Sample> withoutErrors(List<Sample> samples) {
        List<Sample> result = new ArrayList<>();
        double[] later = new double[samples.size() + 1];
        later[samples.size()] = Double.NEGATIVE_INFINITY;
        for (int i = samples.size() - 1; i >= 0; i--) {
            later[i] = Math.max(later[i + 1], samples.get(i).value());
        }
        double peak = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < samples.size(); i++) {
            Sample s = samples.get(i);
            Sample prev = result.isEmpty() ? null : result.get(result.size() - 1);
            if (s.value() < peak - TOLERANCE && later[i + 1] >= peak - TOLERANCE) {
                continue;
            }
            if (prev != null && s.value() - prev.value() > possible(s.time() - prev.time())
                    && fallsBack(samples, i, prev)) {
                continue;
            }
            peak = s.value() < peak / 2 ? s.value() : Math.max(peak, s.value()); // half or less is a reset
            result.add(s);
        }
        return result;
    }

    private static boolean fallsBack(List<Sample> samples, int i, Sample prev) {
        for (Sample s : samples.subList(i + 1, samples.size())) {
            if (s.value() < samples.get(i).value() - TOLERANCE && s.value() >= prev.value() - TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    /**
     * While the inverter is offline openHAB may go on storing the last value, and then the counter jumps. Removes the
     * repeated values, so that the time counts as a gap. Returns the same list if there is nothing to remove.
     *
     * @param daily whether the counter normally moves every day, as for solar energy
     */
    static List<Sample> withoutFrozen(List<Sample> samples, boolean daily) {
        List<Sample> result = null;
        int runStart = 0;
        for (int i = 1; i < samples.size(); i++) {
            Sample prev = samples.get(i - 1), s = samples.get(i);
            if (Math.abs(s.value() - samples.get(runStart).value()) < 0.01) {
                continue;
            }
            long run = prev.time() - samples.get(runStart).time();
            if (run >= FROZEN && isJump(prev, s) || daily && run >= STANDSTILL && s.value() > prev.value()) {
                int end = i; // averages may spread the jump over a few values
                while (end + 1 < samples.size() && end < i + 3 && isJump(samples.get(end), samples.get(end + 1))) {
                    end++;
                }
                if (result == null) {
                    result = new ArrayList<>(samples);
                }
                result.removeAll(new HashSet<>(samples.subList(runStart + 1, end)));
                i = end;
            }
            runStart = i;
        }
        return result == null ? samples : result;
    }

    private static boolean isJump(Sample a, Sample b) {
        return b.value() - a.value() > 1 + JUMP_KW * (b.time() - a.time()) / 3_600_000.0;
    }

    /** Whether the values at the start or end of a list stay the same for so long that the inverter may have been offline */
    static boolean mayBeFrozen(List<Sample> samples) {
        if (samples.isEmpty()) {
            return false;
        }
        Sample first = samples.get(0), last = samples.get(samples.size() - 1);
        long head = first.time(), tail = last.time();
        for (Sample s : samples) {
            if (Math.abs(s.value() - first.value()) >= 0.01) {
                break;
            }
            head = s.time();
        }
        for (int i = samples.size() - 1; i >= 0 && Math.abs(samples.get(i).value() - last.value()) < 0.01; i--) {
            tail = samples.get(i).time();
        }
        return head - first.time() >= FROZEN || last.time() - tail >= FROZEN;
    }

    private static double possible(long span) {
        return 2 + MAX_KW * span / 3_600_000.0;
    }

    private static boolean isEstimate(Sample a, Sample b) {
        return b.time() - a.time() > LONG_GAP && b.value() - a.value() > 1;
    }

    private static Sample at(long time, Sample a, Sample b) {
        if (b.value() < a.value()) { // reset in between
            return new Sample(time, a.value());
        }
        double share = b.time() == a.time() ? 0 : (double) (time - a.time()) / (b.time() - a.time());
        return new Sample(time, a.value() + share * (b.value() - a.value()));
    }

    private static double growth(List<Sample> row, boolean daily) {
        double sum = 0, sumAtDrop = 0, risePeak = 0, peak = 0;
        Sample prev = null, drop = null;
        boolean falling = false;
        for (int i = 0; i < row.size(); i++) {
            Sample s = row.get(i);
            if (prev == null) {
                prev = s;
                continue;
            }
            double delta = s.value() - prev.value();
            long span = s.time() - prev.time();
            if (delta < 0 && delta >= -TOLERANCE) {
                continue; // rounding
            }
            if (delta < 0) {
                if (drop == null || prev.time() - drop.time() > GLITCH) {
                    drop = prev;
                    sumAtDrop = sum;
                }
                if (daily && !falling) { // it went on until the reset somewhere in between
                    risePeak = span <= LONG_GAP ? rise(row, i - 1) : 0;
                    peak = prev.value();
                    sum += risePeak * span / 2;
                } else if (daily) { // the last value was an average across the reset; the higher, the later the reset
                    sum += risePeak * (prev.time() - row.get(i - 2).time()) * prev.value() / peak;
                    risePeak = 0;
                }
                falling = true;
            } else {
                if (drop != null && s.value() >= drop.value() && s.time() - drop.time() <= GLITCH) {
                    sum = sumAtDrop + s.value() - drop.value(); // a reading error, not a reset
                    drop = null;
                    falling = false;
                    prev = s;
                    continue;
                }
                if (daily && falling) {
                    sum += prev.value(); // counted since the reset; averages may never show zero
                }
                falling = false;
                if (delta <= possible(span)) { // more is impossible, like a replaced counter
                    sum += delta;
                }
            }
            prev = s;
        }
        return daily && falling && prev != null ? sum + prev.value() : sum;
    }

    /** Usual time between two values, 0 if there are too few */
    private static long period(List<Sample> samples) {
        if (samples.size() < 3) {
            return 0;
        }
        long[] spans = new long[samples.size() - 1];
        for (int i = 1; i < samples.size(); i++) {
            spans[i - 1] = samples.get(i).time() - samples.get(i - 1).time();
        }
        Arrays.sort(spans);
        return spans[spans.length / 2];
    }

    /**
     * rrd4j gives an average the time at which its period ends. For old values with long periods the middle is right,
     * or everything would seem to happen up to half an hour late.
     */
    static List<Sample> centered(List<Sample> samples) {
        long period = period(samples);
        if (period < 5 * MINUTE) {
            return samples;
        }
        List<Sample> result = new ArrayList<>(samples.size());
        samples.forEach(s -> result.add(new Sample(s.time() - period / 2, s.value())));
        return result;
    }

    /** Two consecutive values without anything in between for hours */
    record Gap(Sample start, Sample end) {
    }

    /** The gap a time lies in, null if there is none */
    static @Nullable Gap gapAt(List<Sample> samples, long time) {
        for (int i = 1; i < samples.size(); i++) {
            Sample a = samples.get(i - 1), b = samples.get(i);
            if (a.time() <= time && b.time() >= time && b.time() - a.time() > LONG_GAP) {
                return new Gap(a, b);
            }
        }
        return null;
    }

    /** Reading of a counter at a time, the last one if the values end before; null if they begin later */
    static @Nullable Double valueAt(List<Sample> samples, long time) {
        Sample before = null;
        for (Sample s : samples) {
            if (s.time() > time) {
                return before == null ? null : (Double) at(time, before, s).value();
            }
            before = s;
        }
        return before == null ? null : (Double) before.value();
    }

    /** Whether a counter did not move at all in the half day before a time; then it may catch up afterwards. */
    static boolean stoodStill(List<Sample> samples, long time) {
        Sample first = null;
        long last = 0;
        for (Sample s : samples) {
            if (s.time() > time) {
                break;
            }
            if (s.time() < time - 11 * 60 * MINUTE) {
                continue;
            }
            if (first == null) {
                first = s;
            } else if (Math.abs(s.value() - first.value()) >= 0.01) {
                return false;
            }
            last = s.time();
        }
        return first != null && last - first.time() >= FROZEN;
    }

    /** Integral of a power in W over the parts without gaps, in kWh; {@code part} picks e.g. the positive part. */
    static @Nullable Energy ofPower(List<Sample> power, DoubleUnaryOperator part, boolean complete) {
        if (power.size() < 2) {
            return null;
        }
        double sum = 0;
        long period = period(power);
        if (period >= 5 * MINUTE && period <= LONG_GAP) { // every value is the average of its period
            for (Sample s : power) {
                sum += part.applyAsDouble(s.value()) * period;
            }
            double kwh = sum / 3.6e9;
            return new Energy(kwh, Math.abs(kwh) > 0.05, complete, true);
        }
        for (int i = 1; i < power.size(); i++) {
            Sample a = power.get(i - 1), b = power.get(i);
            if (b.time() - a.time() <= GAP) {
                sum += (part.applyAsDouble(a.value()) + part.applyAsDouble(b.value())) / 2 * (b.time() - a.time());
            }
        }
        double kwh = sum / 3.6e9;
        return new Energy(kwh, Math.abs(kwh) > 0.05, complete, true);
    }

    /** Averages per minute, so that values of different items can be compared; the time is the start of the minute. */
    static TreeMap<Long, Double> perMinute(List<Sample> samples, long from, long to) {
        TreeMap<Long, double[]> sums = new TreeMap<>();
        for (Sample s : samples) {
            if (s.time() >= from && s.time() < to) {
                double[] sum = sums.computeIfAbsent(s.time() - Math.floorMod(s.time(), MINUTE), k -> new double[2]);
                sum[0] += s.value();
                sum[1]++;
            }
        }
        TreeMap<Long, Double> result = new TreeMap<>();
        sums.forEach((t, sum) -> result.put(t, sum[0] / sum[1]));
        return result;
    }

    /** Sum or mean of several items, for the minutes in which all of them have a value */
    static TreeMap<Long, Double> together(List<TreeMap<Long, Double>> list, boolean mean) {
        TreeMap<Long, Double> result = new TreeMap<>(list.get(0));
        for (TreeMap<Long, Double> other : list.subList(1, list.size())) {
            result.keySet().retainAll(other.keySet());
            result.replaceAll((t, v) -> v + other.getOrDefault(t, 0.0));
        }
        if (mean) {
            result.replaceAll((t, v) -> v / list.size());
        }
        return result;
    }

    /**
     * Repeats the last value for a service that only stores changes. Only where at least one item was stored within
     * the last minutes, otherwise openHAB was probably not running.
     */
    static void fillUnchanged(List<TreeMap<Long, Double>> series, List<@Nullable Double> valuesBefore) {
        TreeMap<Long, Boolean> stored = new TreeMap<>();
        series.forEach(s -> s.keySet().forEach(t -> stored.put(t, true)));
        if (stored.isEmpty()) {
            return;
        }
        for (int i = 0; i < series.size(); i++) {
            TreeMap<Long, Double> s = series.get(i);
            Double value = valuesBefore.get(i);
            Long previous = null;
            for (Long t : List.copyOf(stored.keySet())) {
                if (value != null && previous != null && t - previous <= GAP) {
                    for (long m = previous + MINUTE; m < t; m += MINUTE) {
                        s.putIfAbsent(m, value);
                    }
                }
                Double own = s.get(t);
                if (own != null) {
                    value = own;
                } else if (value != null) {
                    s.put(t, value);
                }
                previous = t;
            }
        }
    }

    /** Battery power with sign (+ = discharge): the battery delivers what home needs beyond solar and grid. */
    static double signed(double battery, @Nullable Double pv, @Nullable Double home, @Nullable Double grid) {
        if (pv == null || home == null || grid == null) {
            return battery;
        }
        return home - pv - grid >= 0 ? Math.abs(battery) : -Math.abs(battery);
    }
}
