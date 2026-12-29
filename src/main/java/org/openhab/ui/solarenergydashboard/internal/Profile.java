package org.openhab.ui.solarenergydashboard.internal;

import static java.util.Map.entry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Which channels of a binding play which role. Another manufacturer is another table.
 *
 * @param channels channel ids without group for each role, the best one first
 * @param inverted roles whose sign is the opposite of ours
 * @param unsignedBattery whether the direction of the battery power has to come from the energy balance
 */
@NonNullByDefault
record Profile(String id, String binding, Map<DashboardRole, List<String>> channels, List<DashboardRole> inverted,
        boolean unsignedBattery) {

    /** Modbus binding with the Sungrow extension. The sign of its battery power differs between models. */
    static final Profile SUNGROW = new Profile("sungrow", "modbus", Map.ofEntries( //
            entry(DashboardRole.PV, List.of("sg-total-dc-power")), //
            entry(DashboardRole.HOME, List.of("sg-load-power")), //
            entry(DashboardRole.GRID, List.of("sg-export-power")), //
            entry(DashboardRole.BATTERY,
                    List.of("sg-battery-power-signed", "sg-battery-power", "sg-battery-power-wide-range")), //
            entry(DashboardRole.SOC, List.of("sg-battery-level")), //
            entry(DashboardRole.PV_TOTAL, List.of("sg-total-pv-generation")), //
            entry(DashboardRole.DIRECT_TOTAL, List.of("sg-total-direct-energy-consumption")), //
            entry(DashboardRole.CHARGE_TOTAL, List.of("sg-total-charge-energy")), //
            entry(DashboardRole.DISCHARGE_TOTAL, List.of("sg-total-battery-discharge-energy")), //
            entry(DashboardRole.IMPORT_TOTAL, List.of("sg-total-import-energy")), //
            entry(DashboardRole.EXPORT_TOTAL, List.of("sg-total-export-energy")), //
            entry(DashboardRole.PV_DAY, List.of("sg-daily-pv-generation")), //
            entry(DashboardRole.DIRECT_DAY, List.of("sg-daily-direct-energy-consumption")), //
            entry(DashboardRole.CHARGE_DAY, List.of("sg-daily-charge-energy")), //
            entry(DashboardRole.DISCHARGE_DAY, List.of("sg-daily-battery-discharge-energy")), //
            entry(DashboardRole.IMPORT_DAY, List.of("sg-daily-import-energy")), //
            entry(DashboardRole.EXPORT_DAY, List.of("sg-daily-export-energy"))), List.of(DashboardRole.GRID, DashboardRole.BATTERY), true);

    /** Site of evcc. Its home power leaves out the charge points, so home comes from the balance instead. */
    static final Profile EVCC = new Profile("evcc", "evcc", Map.of( //
            DashboardRole.PV, List.of("site-pv-power"), //
            DashboardRole.GRID, List.of("site-grid-power"), //
            DashboardRole.BATTERY, List.of("site-battery-power"), //
            DashboardRole.SOC, List.of("site-battery-soc"), //
            DashboardRole.PV_TOTAL, List.of("site-pv-energy"), //
            DashboardRole.IMPORT_TOTAL, List.of("site-grid-energy")), List.of(), false);

    static final Profile FORECAST = new Profile("forecast", "solarforecast", Map.of( //
            DashboardRole.EXPECTED, List.of("power-actual"), //
            DashboardRole.FORECAST, List.of("energy-today")), List.of(), false);

    /** Order of preference */
    static final List<Profile> SOURCES = List.of(SUNGROW, EVCC);

    /** A role filled by all things of a type together */
    record Several(String thingType, String channel) {
        boolean matches(RoleResolver.Link link) {
            return EVCC.binding.equals(link.binding()) && channel.equals(link.channel())
                    && link.thing().startsWith(EVCC.binding + ":" + thingType + ":");
        }
    }

    /** Heat pumps are things of the type heating, but have the same channel as cars. */
    static final Several CARS = new Several("loadpoint", "loadpoint-charge-power");
    /** Current versions of evcc only deliver each battery, older ones also their sum at the site. */
    static final Map<DashboardRole, Several> BATTERIES = Map.of( //
            DashboardRole.BATTERY, new Several("battery", "battery-power"), //
            DashboardRole.SOC, new Several("battery", "battery-soc"));

    /** Channels that would fill a role; of all bindings if none was found yet */
    static Map<String, List<String>> channelsOf(String profile, DashboardRole role) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (role == DashboardRole.CAR) {
            result.put(EVCC.id, List.of(CARS.channel()));
        }
        Stream.concat(SOURCES.stream().filter(p -> profile.isEmpty() || p.id.equals(profile)), Stream.of(FORECAST))
                .forEach(p -> {
                    List<String> channels = p.channels.get(role);
                    if (channels != null) {
                        Several several = p == EVCC ? BATTERIES.get(role) : null;
                        result.put(p.id, several == null ? List.of(channels.get(0))
                                : List.of(several.channel(), channels.get(0)));
                    }
                });
        return result;
    }

    static boolean isChannelOf(DashboardRole role, RoleResolver.Link link) {
        Several several = role == DashboardRole.CAR ? CARS : BATTERIES.get(role);
        return several != null && several.matches(link)
                || Stream.concat(SOURCES.stream(), Stream.of(FORECAST)).anyMatch(p -> p.binding.equals(link.binding())
                        && p.channels.getOrDefault(role, List.of()).contains(link.channel()));
    }
}
