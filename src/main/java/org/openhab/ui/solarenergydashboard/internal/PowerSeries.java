package org.openhab.ui.solarenergydashboard.internal;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.ui.solarenergydashboard.internal.Roles.Battery;

/**
 * Applies the energy balance: sign of the battery, home and grid where no item delivers them. Used alike for current
 * and for stored values.
 */
@NonNullByDefault
final class PowerSeries {
    static final List<DashboardRole> ROLES = List.of(DashboardRole.PV, DashboardRole.HOME, DashboardRole.GRID, DashboardRole.BATTERY, DashboardRole.SOC);

    private PowerSeries() {
    }

    /** Completes values of one moment in place; a role without item is missing, a value never read is missing too. */
    static void balance(Roles roles, Map<DashboardRole, Double> v) {
        Double pv = v.get(DashboardRole.PV), home = v.get(DashboardRole.HOME), grid = v.get(DashboardRole.GRID), battery = v.get(DashboardRole.BATTERY);
        if (battery != null && roles.battery() == Battery.BALANCE) {
            battery = EnergyMath.signed(battery, pv, home, grid);
            v.put(DashboardRole.BATTERY, battery);
        }
        boolean batteryKnown = battery != null || !roles.has(DashboardRole.BATTERY);
        double b = battery == null ? 0 : battery;
        if (!roles.has(DashboardRole.HOME) && pv != null && grid != null && batteryKnown) {
            v.put(DashboardRole.HOME, Math.max(0, pv + grid + b));
        } else if (!roles.has(DashboardRole.GRID) && pv != null && home != null && batteryKnown) {
            v.put(DashboardRole.GRID, home - pv - b);
        }
    }

    static Map<DashboardRole, List<Sample>> balanceAll(Roles roles, Map<DashboardRole, TreeMap<Long, Double>> minutes) {
        TreeSet<Long> times = new TreeSet<>();
        minutes.values().forEach(m -> times.addAll(m.keySet()));
        Map<DashboardRole, List<Sample>> result = new EnumMap<>(DashboardRole.class);
        ROLES.forEach(r -> result.put(r, new ArrayList<>()));
        for (long t : times) {
            Map<DashboardRole, Double> v = new EnumMap<>(DashboardRole.class);
            minutes.forEach((role, m) -> {
                @Nullable
                Double value = m.get(t);
                if (value != null) {
                    v.put(role, value);
                }
            });
            balance(roles, v);
            v.forEach((role, value) -> {
                List<Sample> list = result.get(role);
                if (list != null) {
                    list.add(new Sample(t, value));
                }
            });
        }
        return result;
    }
}
