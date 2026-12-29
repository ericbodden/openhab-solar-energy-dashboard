package org.openhab.ui.solarenergydashboard.internal;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The result of the detection: which items play which role.
 *
 * @param profile id of the profile used or an empty string
 * @param items items of each role; several cars or batteries are added up, of the state of charge the mean is taken
 * @param byHand whether the item was chosen in the settings
 */
@NonNullByDefault
record Roles(String profile, Map<DashboardRole, Assignment> items, Battery battery) {

    enum Battery {
        /** the item has a reliable sign */
        SIGNED,
        /** the direction comes from the energy balance */
        BALANCE
    }

    /** @param others further items linked to the same channels, which are not used */
    record Assignment(List<String> items, double factor, boolean byHand, List<String> others) {
        Assignment(List<String> items, double factor, boolean byHand) {
            this(items, factor, byHand, List.of());
        }
    }

    boolean has(DashboardRole role) {
        return items.containsKey(role);
    }

    boolean hasBattery() {
        return has(DashboardRole.BATTERY) || has(DashboardRole.SOC) || has(DashboardRole.CHARGE_TOTAL) || has(DashboardRole.CHARGE_DAY);
    }

    /** Changes when values computed before may no longer be right. */
    String signature() {
        TreeMap<String, String> parts = new TreeMap<>();
        items.forEach((role, a) -> {
            if (role.ordinal() <= DashboardRole.EXPORT_DAY.ordinal() && role != DashboardRole.CAR && role != DashboardRole.SOC) {
                parts.put(role.id, a.items() + "*" + a.factor());
            }
        });
        return parts + battery.name();
    }
}
