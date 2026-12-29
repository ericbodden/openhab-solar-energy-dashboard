package org.openhab.ui.solarenergydashboard.internal;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Settings of the user; everything is optional.
 *
 * @param source auto, sungrow, evcc or manual
 * @param persistence id of the persistence service or empty
 * @param gridSign auto, import or export (what a positive value means)
 * @param batterySign auto, discharge, charge or balance
 * @param items items chosen by hand
 * @param colors by theme (light, dark) and curve (pv, home, grid, battery) as #rrggbb
 * @param notification whether to send the energy of the day in the evening
 * @param recipients addresses at myopenHAB, empty for everybody
 */
@NonNullByDefault
record Settings(String source, String persistence, String gridSign, String batterySign, double peakPower,
        Map<DashboardRole, String> items, Map<String, Map<String, String>> colors, boolean notification,
        List<String> recipients) {
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    static Settings of(Map<String, @Nullable Object> config) {
        Map<DashboardRole, String> items = new EnumMap<>(DashboardRole.class);
        for (DashboardRole role : DashboardRole.values()) {
            String item = text(config, role.id, "");
            if (!item.isEmpty()) {
                items.put(role, item);
            }
        }
        double peak;
        try {
            peak = Double.parseDouble(text(config, "peakPower", "0"));
        } catch (NumberFormatException e) {
            peak = 0;
        }
        return new Settings(text(config, "source", "auto"), text(config, "persistence", ""),
                text(config, "gridSign", "auto"), text(config, "batterySign", "auto"), Math.max(0, peak), items,
                Map.of("light", colors(config, "color.light."), "dark", colors(config, "color.dark.")),
                Boolean.parseBoolean(text(config, "notification", "false")), Stream.of(text(config, "notificationRecipients", "").split("[,;\\s]+"))
                        .filter(r -> !r.isEmpty()).distinct().toList());
    }

    private static Map<String, String> colors(Map<String, @Nullable Object> config, String prefix) {
        Map<String, String> colors = new TreeMap<>();
        for (String curve : List.of("pv", "home", "grid", "battery")) {
            String color = text(config, prefix + curve, "");
            if (COLOR.matcher(color).matches()) { // ends up in a style sheet
                colors.put(curve, color);
            }
        }
        return colors;
    }

    private static String text(Map<String, @Nullable Object> config, String key, String otherwise) {
        Object value = config.get(key);
        String text = value == null ? "" : value.toString().trim();
        return text.isEmpty() ? otherwise : text;
    }
}
