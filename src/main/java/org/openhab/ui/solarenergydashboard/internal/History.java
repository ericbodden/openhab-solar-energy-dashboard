package org.openhab.ui.solarenergydashboard.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.FilterCriteria.Ordering;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.ui.solarenergydashboard.internal.Roles.Assignment;

/**
 * Stored values of the items behind the roles.
 */
@NonNullByDefault
class History implements DayCalculator.Source {
    /** How far to look for a value before or after a gap */
    private static final long SEARCH = 31 * 24 * 60 * EnergyMath.MINUTE;
    private static final long HOUR = 60 * EnergyMath.MINUTE;
    private static final long MARGIN = 130 * EnergyMath.MINUTE;
    private static final long MARGIN_TOTAL = 12 * 60 * EnergyMath.MINUTE;

    private final QueryablePersistenceService service;
    private final Roles roles;
    private final ZoneId zone;
    private final Map<String, String> aliases;
    private final Predicate<String> averaged;
    private @Nullable Map<DashboardRole, List<Sample>> cached;
    private long cachedFrom;
    private long cachedTo;

    /** @param averaged whether rrd4j keeps averages of an item, not the last value; that depends on its type */
    History(QueryablePersistenceService service, Map<String, String> aliases, Roles roles, ZoneId zone,
            Predicate<String> averaged) {
        this.averaged = averaged;
        this.service = service;
        this.aliases = aliases;
        this.roles = roles;
        this.zone = zone;
    }

    /** rrd4j stores every minute; other services may leave out values that did not change. */
    private boolean storesOnlyChanges() {
        return !"rrd4j".equals(service.getId());
    }

    @Override
    public @Nullable List<Sample> counter(DashboardRole role, long from, long to) {
        Assignment a = roles.items().get(role);
        if (a == null) {
            return null;
        }
        String item = a.items().get(0);
        boolean total = role.id.endsWith("Total");
        long margin = total ? MARGIN_TOTAL : MARGIN;
        List<Sample> samples = new ArrayList<>(query(item, role.kind, from - margin, to + margin));
        if (samples.isEmpty() || samples.get(0).time() > from) {
            Sample before = nearest(item, role.kind, from - SEARCH, from, Ordering.DESCENDING);
            if (before != null) {
                samples.add(0, before);
            }
        }
        if (to < System.currentTimeMillis()
                && (samples.isEmpty() || samples.get(samples.size() - 1).time() < to)) {
            Sample after = nearest(item, role.kind, to, to + SEARCH, Ordering.ASCENDING);
            if (after != null) {
                samples.add(after);
            }
        }
        if (!total) {
            return samples;
        }
        samples = EnergyMath.withoutErrors(samples);
        if (EnergyMath.mayBeFrozen(samples)) {
            List<Sample> wide = new ArrayList<>(query(item, role.kind, from - SEARCH, from - margin - 1));
            wide.addAll(samples);
            wide.addAll(query(item, role.kind, to + margin + 1, to + SEARCH));
            wide.sort(Comparator.comparingLong(Sample::time));
            List<Sample> thawed = EnergyMath.withoutFrozen(EnergyMath.withoutErrors(wide),
                    role == DashboardRole.PV_TOTAL);
            return thawed.isEmpty() ? samples : thawed;
        }
        return EnergyMath.withoutFrozen(samples, role == DashboardRole.PV_TOTAL);
    }

    @Override
    public boolean expected(DashboardRole role, long from, boolean closed) {
        Assignment a = roles.items().get(role);
        return a != null && (!closed || nearest(a.items().get(0), role.kind, from - SEARCH, from, Ordering.DESCENDING) != null);
    }

    @Override
    public long midnight(long time, int days) {
        return Instant.ofEpochMilli(time).atZone(zone).toLocalDate().plusDays(days).atStartOfDay(zone).toInstant()
                .toEpochMilli();
    }

    @Override
    public @Nullable List<Sample> power(DashboardRole role, long from, long to) {
        List<Sample> samples = series(from, to).get(role);
        return samples == null || samples.isEmpty() ? null : samples;
    }

    /** Power and state of charge per minute with our signs */
    synchronized Map<DashboardRole, List<Sample>> series(long from, long to) {
        Map<DashboardRole, List<Sample>> known = cached;
        if (known != null && cachedFrom == from && cachedTo == to) {
            return known;
        }
        Map<DashboardRole, List<TreeMap<Long, Double>>> single = new EnumMap<>(DashboardRole.class);
        List<@Nullable Double> before = new ArrayList<>();
        for (DashboardRole role : PowerSeries.ROLES) {
            Assignment a = roles.items().get(role);
            if (a == null) {
                continue;
            }
            List<TreeMap<Long, Double>> list = new ArrayList<>();
            for (String item : a.items()) {
                TreeMap<Long, Double> values = EnergyMath.perMinute(query(item, role.kind, from, to), from, to);
                values.replaceAll((t, v) -> v * a.factor());
                list.add(values);
                Sample s = storesOnlyChanges() ? nearest(item, role.kind, from - SEARCH, from, Ordering.DESCENDING)
                        : null;
                before.add(s == null ? null : s.value() * a.factor());
            }
            single.put(role, list);
        }
        if (storesOnlyChanges()) {
            EnergyMath.fillUnchanged(single.values().stream().flatMap(List::stream).toList(), before);
        }
        Map<DashboardRole, TreeMap<Long, Double>> minutes = new EnumMap<>(DashboardRole.class);
        single.forEach((role, list) -> minutes.put(role,
                EnergyMath.together(list, role.kind == DashboardRole.Kind.PERCENT)));
        Map<DashboardRole, List<Sample>> result = PowerSeries.balanceAll(roles, minutes);
        cached = result;
        cachedFrom = from;
        cachedTo = to;
        return result;
    }

    boolean hasValues(String item, DashboardRole.Kind kind) {
        long now = System.currentTimeMillis();
        return nearest(item, kind, now - SEARCH, now, Ordering.DESCENDING) != null;
    }

    private List<Sample> query(String item, DashboardRole.Kind kind, long from, long to) {
        List<Sample> samples = new ArrayList<>();
        if (from >= System.currentTimeMillis()) {
            return samples; // some services reject periods in the future
        }
        boolean averages = !storesOnlyChanges() && averaged.test(item);
        for (HistoricItem h : fetch(filter(item, from, averages ? to + HOUR : to))) {
            Double value = Values.read(h.getState(), kind);
            if (value != null) {
                samples.add(new Sample(h.getInstant().toEpochMilli(), value));
            }
        }
        samples.sort(Comparator.comparingLong(Sample::time));
        if (averages) {
            samples = EnergyMath.centered(samples);
        }
        samples.removeIf(s -> s.time() < from || s.time() > to);
        return samples;
    }

    private @Nullable Sample nearest(String item, DashboardRole.Kind kind, long from, long to, Ordering ordering) {
        boolean first = ordering == Ordering.ASCENDING;
        if ("rrd4j".equals(service.getId())) { // supports neither order nor pages for a period
            // near the edge first, as long periods are only available in coarse steps
            for (long span = 6 * 60 * EnergyMath.MINUTE; span <= to - from; span *= 5) {
                List<Sample> samples = first ? query(item, kind, from, from + span) : query(item, kind, to - span, to);
                if (!samples.isEmpty()) {
                    return first ? samples.get(0) : samples.get(samples.size() - 1);
                }
            }
            return null;
        }
        FilterCriteria filter = filter(item, from, to).setOrdering(ordering).setPageSize(5);
        for (HistoricItem h : fetch(filter)) {
            Double value = Values.read(h.getState(), kind);
            if (value != null) {
                return new Sample(h.getInstant().toEpochMilli(), value);
            }
        }
        return null;
    }

    private FilterCriteria filter(String item, long from, long to) {
        return new FilterCriteria().setItemName(item).setBeginDate(at(from))
                .setEndDate(at(Math.min(to, System.currentTimeMillis()))).setOrdering(Ordering.ASCENDING);
    }

    private Iterable<HistoricItem> fetch(FilterCriteria filter) {
        return service.query(filter, aliases.get(filter.getItemName()));
    }

    private ZonedDateTime at(long time) {
        return Instant.ofEpochMilli(time).atZone(zone);
    }
}
