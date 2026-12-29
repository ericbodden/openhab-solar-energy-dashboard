package org.openhab.ui.solarenergydashboard.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.ui.solarenergydashboard.internal.Roles.Assignment;
import org.openhab.ui.solarenergydashboard.internal.Roles.Battery;

/**
 * Finds the items of the dashboard: first the ones chosen by the user, then by the channel an item is linked to.
 */
@NonNullByDefault
final class RoleResolver {
    private static final List<DashboardRole> CORE = List.of(DashboardRole.PV, DashboardRole.GRID, DashboardRole.HOME, DashboardRole.BATTERY, DashboardRole.SOC);

    /** A link between an item and a channel, {@code thing} being the UID of the thing. */
    record Link(String item, String binding, String thing, String group, String channel) {
        /** Identifies the channel */
        String key() {
            return thing + ":" + (group.isEmpty() ? "" : group + "#") + channel;
        }
    }

    /**
     * Decides between several items linked to the same channel.
     *
     * @param remembered item used so far by {@link Link#key()}; it stays in use as long as it is linked
     * @param stored whether there is a history of an item
     */
    record Preference(Map<String, String> remembered, BiPredicate<String, DashboardRole> stored) {
        static final Preference NONE = new Preference(Map.of(), (item, role) -> false);
    }

    private record Pick(Link link, List<String> others) {
    }

    private RoleResolver() {
    }

    /** @param type type of an item like Number:Power or null if there is no such item */
    static Roles resolve(Settings settings, Collection<Link> links, Function<String, @Nullable String> type,
            Preference preference) {
        final Map<DashboardRole, Assignment> result = new EnumMap<>(DashboardRole.class);
        Profile used = null;
        if (!"manual".equals(settings.source())) {
            int best = 0;
            for (Profile profile : Profile.SOURCES) {
                if (!"auto".equals(settings.source()) && !profile.id().equals(settings.source())) {
                    continue;
                }
                Map<DashboardRole, Assignment> found = find(profile, links, type, preference);
                if (profile == Profile.EVCC) {
                    Profile.BATTERIES.forEach((role, several) -> {
                        if (!found.containsKey(role)) {
                            findAll(several, links, role, type, preference).ifPresent(b -> found.put(role, b));
                        }
                    });
                }
                int score = score(found);
                if (score > best) {
                    best = score;
                    used = profile;
                    result.clear();
                    result.putAll(found);
                }
            }
            result.putAll(find(Profile.FORECAST, links, type, preference));
            findAll(Profile.CARS, links, DashboardRole.CAR, type, preference)
                    .ifPresent(a -> result.put(DashboardRole.CAR, a));
        }
        boolean unsigned = used != null && used.unsignedBattery();
        for (Map.Entry<DashboardRole, String> choice : settings.items().entrySet()) {
            result.put(choice.getKey(), new Assignment(List.of(choice.getValue()), 1, true));
            unsigned &= choice.getKey() != DashboardRole.BATTERY;
        }
        sign(result, DashboardRole.GRID, settings.gridSign(), "import", "export");
        sign(result, DashboardRole.BATTERY, settings.batterySign(), "discharge", "charge");
        Battery battery = switch (settings.batterySign()) {
            case "discharge", "charge" -> Battery.SIGNED;
            case "balance" -> Battery.BALANCE;
            default -> unsigned ? Battery.BALANCE : Battery.SIGNED;
        };
        return new Roles(used == null ? "" : used.id(), result, battery);
    }

    private static void sign(Map<DashboardRole, Assignment> result, DashboardRole role, String setting, String plus, String minus) {
        Assignment a = result.get(role);
        if (a != null && (plus.equals(setting) || minus.equals(setting))) {
            result.put(role, new Assignment(a.items(), plus.equals(setting) ? 1 : -1, a.byHand()));
        }
    }

    /** Solar and grid are enough for a dashboard, so they weigh most. */
    private static int score(Map<DashboardRole, Assignment> found) {
        boolean usable = found.containsKey(DashboardRole.PV) && (found.containsKey(DashboardRole.GRID) || found.containsKey(DashboardRole.HOME));
        return (usable ? 100 : 0) + (int) CORE.stream().filter(found::containsKey).count() * 10
                + Math.min(9, found.size());
    }

    /** One item of every thing of a type */
    private static Optional<Assignment> findAll(Profile.Several several, Collection<Link> links, DashboardRole role,
            Function<String, @Nullable String> type, Preference preference) {
        TreeSet<String> items = new TreeSet<>();
        List<String> others = new ArrayList<>();
        byThing(links.stream().filter(several::matches).toList(), Profile.EVCC.binding()).values().forEach(
                thing -> pick(thing, several.channel(), role, type, preference).ifPresent(p -> {
                    items.add(p.link().item());
                    others.addAll(p.others());
                }));
        return items.isEmpty() ? Optional.empty()
                : Optional.of(new Assignment(List.copyOf(items), 1, false, others));
    }

    /** The thing of the profile that fills most roles; things are not mixed. */
    private static Map<DashboardRole, Assignment> find(Profile profile, Collection<Link> links,
            Function<String, @Nullable String> type, Preference preference) {
        Map<DashboardRole, Assignment> best = new EnumMap<>(DashboardRole.class);
        int bestScore = 0;
        for (Map.Entry<String, List<Link>> thing : byThing(links, profile.binding()).entrySet()) {
            Map<DashboardRole, Assignment> found = new EnumMap<>(DashboardRole.class);
            profile.channels()
                    .forEach((role, channels) -> channels.stream()
                            .flatMap(c -> pick(thing.getValue(), c, role, type, preference).stream()).findFirst()
                            .ifPresent(p -> found.put(role, new Assignment(List.of(p.link().item()),
                                    profile.inverted().contains(role) ? -1 : 1, false, p.others()))));
            // a site covers all its planes or meters
            int score = score(found) * 2 + (thing.getKey().contains("site") && !found.isEmpty() ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = found;
            }
        }
        return best;
    }

    private static Map<String, List<Link>> byThing(Collection<Link> links, String binding) {
        Map<String, List<Link>> things = new TreeMap<>();
        links.stream().filter(l -> l.binding().equals(binding))
                .forEach(l -> things.computeIfAbsent(l.thing(), k -> new ArrayList<>()).add(l));
        return things;
    }

    /**
     * One item of a channel: the one used so far, else one with a history, else one with a unit, else the first by name.
     */
    private static Optional<Pick> pick(List<Link> thing, String channel, DashboardRole role,
            Function<String, @Nullable String> type, Preference preference) {
        List<Link> candidates = thing.stream()
                .filter(l -> l.channel().equals(channel) && isNumber(type.apply(l.item()))).toList();
        if (candidates.stream().anyMatch(l -> "average".equals(l.group()))) { // of several forecasts
            candidates = candidates.stream().filter(l -> "average".equals(l.group())).toList();
        }
        if (candidates.size() > 1) {
            candidates = candidates.stream().sorted(
                    Comparator.comparing((Link l) -> !l.item().equals(preference.remembered().get(l.key())))
                            .thenComparing(l -> !preference.stored().test(l.item(), role))
                            .thenComparing(l -> !String.valueOf(type.apply(l.item())).contains(":"))
                            .thenComparing(Link::item))
                    .toList();
        }
        List<Link> sorted = candidates;
        return sorted.stream().findFirst().map(l -> new Pick(l, sorted.stream().map(Link::item)
                .filter(i -> !i.equals(l.item())).distinct().sorted().toList()));
    }

    private static boolean isNumber(@Nullable String type) {
        return type != null && (type.startsWith("Number") || "Dimmer".equals(type));
    }
}
