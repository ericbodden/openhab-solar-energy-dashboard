package org.openhab.ui.solarenergydashboard.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.persistence.PersistenceService;
import org.openhab.core.persistence.PersistenceServiceRegistry;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.core.persistence.registry.PersistenceServiceConfiguration;
import org.openhab.core.persistence.registry.PersistenceServiceConfigurationRegistry;
import org.openhab.core.service.StartLevelService;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.ui.solarenergydashboard.internal.RoleResolver.Link;
import org.openhab.ui.solarenergydashboard.internal.RoleResolver.Preference;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

/**
 * Finds the items, reads their values and keeps the energy of every day. Closed days are stored and not read again
 * unless other items are used.
 */
@Component(service = EnergyService.class, immediate = true, configurationPid = EnergyService.PID, //
        property = Constants.SERVICE_PID + "=" + EnergyService.PID)
@ConfigurableService(category = "ui", label = "Solar Energy Dashboard", description_uri = "ui:solarenergydashboard")
@NonNullByDefault
public class EnergyService {
    static final String PID = "org.openhab.solarenergydashboard";

    /** Raise it when the calculation changes, then all days are computed again. */
    private static final int CALCULATION = 10;
    private static final String META = "progress";
    /** Prefix of the entries that remember which item is used for a channel */
    private static final String ITEM_OF = "item:";
    private static final long STORED_VALID = TimeUnit.MINUTES.toMillis(5);
    private static final int DAYS_PER_STEP = 5;
    private static final int EMPTY_DAYS_AT_START = 100;
    private static final int DAYS_FOR_GAPS = 31;
    private static final long TODAY_VALID = TimeUnit.SECONDS.toMillis(60);

    private static final Roles NO_ROLES = new Roles("", Map.of(), Roles.Battery.SIGNED);

    /** What is kept for a day; {@code day} is null if nothing was stored for it. */
    static class Stored {
        @Nullable
        DayRecord day;
        String source = "";
        boolean complete;
    }

    static class Progress {
        String source = "";
        String done = "";
    }

    private record Known(boolean stored, long time) {
    }

    private record Today(LocalDate date, String source, long time, @Nullable DayRecord day) {
    }

    private final Logger logger = LoggerFactory.getLogger(EnergyService.class);
    private final Gson gson = new Gson();
    private final ItemRegistry items;
    private final ItemChannelLinkRegistry links;
    private final PersistenceServiceRegistry persistence;
    private final PersistenceServiceConfigurationRegistry persistenceConfig;
    private final TimeZoneProvider timeZone;
    private final StartLevelService startLevel;
    private final Storage<String> storage;
    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool(ThreadPoolManager.THREAD_POOL_NAME_COMMON);

    private final ConcurrentSkipListMap<LocalDate, Stored> days = new ConcurrentSkipListMap<>();
    private final Map<String, String> itemOfChannel = new ConcurrentHashMap<>();
    private final Map<String, Known> storedItems = new ConcurrentHashMap<>();
    private volatile Settings settings;
    private volatile @Nullable Today today;
    private volatile boolean active = true;
    private volatile boolean loading = true;
    private @Nullable ScheduledFuture<?> job;

    // progress of reading the history, only used by the job
    private String seenSource = "";
    private String currentSource = "";
    private volatile @Nullable LocalDate next;
    private @Nullable LocalDate doneOn;
    private int emptyDays;

    @Activate
    public EnergyService(final @Reference ItemRegistry items, final @Reference ItemChannelLinkRegistry links,
            final @Reference PersistenceServiceRegistry persistence,
            final @Reference PersistenceServiceConfigurationRegistry persistenceConfig,
            final @Reference TimeZoneProvider timeZone, final @Reference StartLevelService startLevel,
            final @Reference StorageService storageService, Map<String, @Nullable Object> config) {
        this.items = items;
        this.links = links;
        this.persistence = persistence;
        this.persistenceConfig = persistenceConfig;
        this.timeZone = timeZone;
        this.startLevel = startLevel;
        this.settings = Settings.of(config);
        this.storage = storageService.getStorage(PID + ".days", EnergyService.class.getClassLoader());
        load();
        schedule(10);
    }

    @Modified
    protected void modified(Map<String, @Nullable Object> config) {
        settings = Settings.of(config);
        today = null;
    }

    @Deactivate
    protected synchronized void deactivate() {
        active = false;
        ScheduledFuture<?> running = job;
        if (running != null) {
            running.cancel(true);
        }
    }

    private synchronized void schedule(long seconds) {
        if (active) {
            job = scheduler.schedule(this::run, seconds, TimeUnit.SECONDS);
        }
    }

    private void load() {
        for (String key : List.copyOf(storage.getKeys())) {
            if (META.equals(key)) {
                continue;
            }
            if (key.startsWith(ITEM_OF)) {
                String item = storage.get(key);
                if (item != null) {
                    itemOfChannel.put(key.substring(ITEM_OF.length()), item);
                }
                continue;
            }
            try {
                Stored stored = gson.fromJson(storage.get(key), Stored.class);
                if (stored != null) {
                    days.put(LocalDate.parse(key), stored);
                }
            } catch (JsonSyntaxException | java.time.DateTimeException e) {
                logger.warn("Ignoring unreadable values of {}: {}", key, e.getMessage());
            }
        }
    }

    // ---- items ----

    Settings settings() {
        return settings;
    }

    ZoneId zone() {
        return timeZone.getTimeZone();
    }

    LocalDate currentDate() {
        return LocalDate.now(zone());
    }

    Roles roles() {
        return RoleResolver.resolve(settings, links(), name -> {
            Item item = items.get(name);
            return item == null ? null : item.getType();
        }, new Preference(itemOfChannel, this::isStored));
    }

    /** Whether there is a history of an item. The answer is kept for a while, as it needs queries. */
    private boolean isStored(String item, DashboardRole role) {
        QueryablePersistenceService service = persistenceService();
        if (service == null || startLevel.getStartLevel() < StartLevelService.STARTLEVEL_COMPLETE) {
            return false;
        }
        String key = service.getId() + " " + item;
        Known known = storedItems.get(key);
        long now = System.currentTimeMillis();
        if (known == null || now - known.time() > STORED_VALID) {
            known = new Known(history(service, NO_ROLES).hasValues(item, role.kind), now);
            storedItems.put(key, known);
        }
        return known.stored();
    }

    /**
     * Remembers the items found by channel once they have a history, so that another item linked later does not replace
     * them.
     */
    private void rememberItems(Roles roles) {
        Collection<Link> all = links();
        roles.items().forEach((role, a) -> {
            if (a.byHand()) {
                return;
            }
            for (Link link : all) {
                if (a.items().contains(link.item()) && Profile.isChannelOf(role, link)
                        && !link.item().equals(itemOfChannel.get(link.key())) && isStored(link.item(), role)) {
                    itemOfChannel.put(link.key(), link.item());
                    storage.put(ITEM_OF + link.key(), link.item());
                }
            }
        });
    }

    private Collection<Link> links() {
        return links.getAll().stream().map(link -> {
            ChannelUID channel = link.getLinkedUID();
            String group = channel.getGroupId();
            return new Link(link.getItemName(), channel.getBindingId(), channel.getThingUID().getAsString(),
                    group == null ? "" : group, channel.getIdWithoutGroup());
        }).toList();
    }

    @Nullable
    Item item(String name) {
        return items.get(name);
    }

    /** Current value with our sign, several items together; null if there is none */
    @Nullable
    Double current(Roles roles, DashboardRole role) {
        Roles.Assignment a = roles.items().get(role);
        if (a == null) {
            return null;
        }
        Double sum = null;
        int count = 0;
        for (String name : a.items()) {
            Item item = items.get(name);
            Double value = item == null ? null : Values.read(item.getState(), role.kind);
            if (value != null) {
                sum = (sum == null ? 0 : sum) + value * a.factor();
                count++;
            }
        }
        return sum == null || role.kind != DashboardRole.Kind.PERCENT ? sum : (Double) (sum / count);
    }

    // ---- history ----

    /** The chosen service, else the default one, else any that can be queried for a period. */
    @Nullable
    QueryablePersistenceService persistenceService() {
        String wanted = settings.persistence();
        if (!wanted.isEmpty()) {
            return persistence.get(wanted) instanceof QueryablePersistenceService q ? q : null;
        }
        if (persistence.getDefault() instanceof QueryablePersistenceService q && !"mapdb".equals(q.getId())) {
            return q;
        }
        Map<String, QueryablePersistenceService> others = new TreeMap<>();
        for (PersistenceService s : persistence.getAll()) {
            if (s instanceof QueryablePersistenceService q && !"mapdb".equals(q.getId())) { // only latest values
                others.put(q.getId(), q);
            }
        }
        return others.containsKey("rrd4j") ? others.get("rrd4j")
                : others.isEmpty() ? null : others.values().iterator().next();
    }

    @Nullable
    History history(Roles roles) {
        QueryablePersistenceService service = persistenceService();
        return service == null ? null : history(service, roles);
    }

    private History history(QueryablePersistenceService service, Roles roles) {
        PersistenceServiceConfiguration config = persistenceConfig.get(service.getId());
        return new History(service, config == null ? Map.of() : config.getAliases(), roles, zone(), name -> {
            Item item = items.get(name);
            return item != null && item.getType().contains(":"); // number with a unit
        });
    }

    long startOf(LocalDate date) {
        return date.atStartOfDay(zone()).toInstant().toEpochMilli();
    }

    private String source(Roles roles, @Nullable QueryablePersistenceService service) {
        return Integer.toHexString((CALCULATION + roles.signature() + zone()).hashCode()) + (service == null ? "" : service.getId());
    }

    private @Nullable DayRecord compute(LocalDate date, Roles roles, History history) {
        LocalDate now = currentDate();
        boolean closed = date.isBefore(now);
        long to = closed ? startOf(date.plusDays(1)) : Instant.now().toEpochMilli();
        return DayCalculator.compute(history, roles.hasBattery(), startOf(date), to, closed);
    }

    @Nullable
    DayRecord day(LocalDate date) {
        LocalDate now = currentDate();
        if (date.isEqual(now)) {
            return today();
        }
        Stored stored = days.get(date);
        if (stored != null || date.isAfter(now)) {
            return stored == null ? null : stored.day;
        }
        Roles roles = roles(); // not reached yet by the job
        History history = history(roles);
        return history == null ? null : compute(date, roles, history);
    }

    private synchronized @Nullable DayRecord today() {
        Roles roles = roles();
        String source = source(roles, persistenceService());
        Today known = today;
        LocalDate now = currentDate();
        if (known != null && known.date().equals(now) && known.source().equals(source)
                && System.currentTimeMillis() - known.time() < TODAY_VALID) {
            return known.day();
        }
        History history = history(roles);
        DayRecord day = history == null ? null : compute(now, roles, history);
        if (day == null) {
            day = todayFromCounters(roles);
        }
        today = new Today(now, source, System.currentTimeMillis(), day);
        return day;
    }

    /** Readings of the daily counters, for systems that do not store anything */
    private @Nullable DayRecord todayFromCounters(Roles roles) {
        Double pv = current(roles, DashboardRole.PV_DAY), imported = current(roles, DashboardRole.IMPORT_DAY),
                exported = current(roles, DashboardRole.EXPORT_DAY);
        Double charge = roles.hasBattery() ? current(roles, DashboardRole.CHARGE_DAY) : Double.valueOf(0);
        Double discharge = roles.hasBattery() ? current(roles, DashboardRole.DISCHARGE_DAY) : Double.valueOf(0);
        return pv == null || imported == null || exported == null || charge == null || discharge == null ? null
                : DayRecord.of(pv, current(roles, DashboardRole.DIRECT_DAY), charge, discharge, imported, exported);
    }

    /** Solar energy of the last 365 days in kWh, null if some of them are missing */
    @Nullable
    Double lastYear() {
        LocalDate now = currentDate();
        List<DayRecord> year = new ArrayList<>();
        days.subMap(now.minusDays(365), now).values().forEach(stored -> {
            DayRecord day = stored.day;
            if (day != null) {
                year.add(day);
            }
        });
        return year.size() < 360 ? null : year.stream().mapToDouble(d -> d.pv).sum();
    }

    /** All days with values including today */
    Map<String, DayRecord> days() {
        Map<String, DayRecord> result = new TreeMap<>();
        LocalDate now = currentDate();
        days.headMap(now).forEach((date, stored) -> {
            DayRecord day = stored.day;
            if (day != null) {
                result.put(date.toString(), day);
            }
        });
        DayRecord current = today();
        if (current != null) {
            result.put(now.toString(), current);
        }
        return result;
    }

    /** Readings of the total counters, null unless they cover everything */
    @Nullable
    DayRecord total(Roles roles) {
        Double pv = current(roles, DashboardRole.PV_TOTAL), imported = current(roles, DashboardRole.IMPORT_TOTAL),
                exported = current(roles, DashboardRole.EXPORT_TOTAL);
        Double charge = roles.hasBattery() ? current(roles, DashboardRole.CHARGE_TOTAL) : Double.valueOf(0);
        Double discharge = roles.hasBattery() ? current(roles, DashboardRole.DISCHARGE_TOTAL) : Double.valueOf(0);
        if (pv == null || imported == null || exported == null || charge == null || discharge == null || pv == 0) {
            return null;
        }
        Double direct = current(roles, DashboardRole.DIRECT_TOTAL);
        return DayRecord.of(pv, direct, charge, discharge, imported, exported);
    }

    /** The newest day whose energy still has to be read, null if nothing is missing */
    @Nullable
    LocalDate pending() {
        LocalDate date = next;
        return !loading ? null : date != null ? date : days.isEmpty() ? currentDate().minusDays(1) : null;
    }

    boolean loading() {
        return loading;
    }

    // ---- reading the history in small steps, newest days first ----

    private void run() {
        long wait = doneOn == null ? 10 : 60;
        try {
            boolean started = startLevel.getStartLevel() >= StartLevelService.STARTLEVEL_COMPLETE;
            if (!started) {
                loading = true; // until then nobody knows whether there is a history
            } // afterwards only step() decides, or requests in between would find the history complete
            if (started && step()) {
                wait = 1;
            }
        } catch (RuntimeException e) {
            loading = false;
            logger.warn("Reading the history failed, trying again later: {}", e.getMessage());
            logger.debug("Details", e);
        }
        schedule(wait);
    }

    /** @return whether there is more to do */
    private boolean step() {
        Roles roles = roles();
        QueryablePersistenceService service = persistenceService();
        History history = history(roles);
        String source = source(roles, service);
        if (history == null || !(roles.has(DashboardRole.PV) || roles.has(DashboardRole.PV_TOTAL) || roles.has(DashboardRole.PV_DAY))) {
            loading = false;
            return false;
        }
        if (!source.equals(seenSource)) { // items may still be appearing, so wait until nothing changes any more
            seenSource = source;
            loading = true;
            return false;
        }
        rememberItems(roles);
        LocalDate now = currentDate();
        if (!source.equals(currentSource) || !now.equals(doneOn) && next == null) {
            currentSource = source;
            next = now.minusDays(1);
            emptyDays = 0;
            doneOn = null;
        }
        LocalDate date = next;
        if (date == null) {
            loading = false;
            return false;
        }
        Progress progress = progress();
        LocalDate oldest = progress.source.equals(source) && !progress.done.isEmpty() ? LocalDate.parse(progress.done)
                : LocalDate.MIN;
        loading = true;
        int read = 0;
        while (active && read < DAYS_PER_STEP) {
            Stored stored = days.get(date);
            boolean known = stored != null && stored.source.equals(source)
                    && (stored.complete || date.isBefore(now.minusDays(DAYS_FOR_GAPS)));
            if (!known) {
                read++;
                DayRecord day = compute(date, roles, history);
                if (day != null || stored == null || stored.day == null) {
                    stored = new Stored();
                    stored.day = day;
                    stored.complete = day != null && day.complete;
                } // else keep what was computed from the items used before
                stored.source = source;
                days.put(date, stored);
                storage.put(date.toString(), gson.toJson(stored));
            }
            emptyDays = stored == null || stored.day == null ? emptyDays + 1 : 0;
            if (emptyDays >= EMPTY_DAYS_AT_START || !date.isAfter(oldest)) {
                finish(now, date, source);
                return false;
            }
            date = date.minusDays(1);
        }
        next = date;
        return true;
    }

    private void finish(LocalDate now, LocalDate date, String source) {
        // empty days before the first value are not worth keeping
        for (LocalDate d : List.copyOf(days.keySet())) {
            Stored stored = days.get(d);
            if (stored != null && stored.day != null) {
                break;
            }
            days.remove(d);
            storage.remove(d.toString());
        }
        Progress progress = new Progress();
        progress.source = source;
        progress.done = (days.isEmpty() ? now.minusDays(1) : days.firstKey()).toString();
        storage.put(META, gson.toJson(progress));
        next = null;
        doneOn = now;
        loading = false;
        logger.debug("History complete with {} days since {}", days.size(), progress.done);
    }

    private Progress progress() {
        String text = storage.get(META);
        if (text != null) {
            try {
                Progress progress = gson.fromJson(text, Progress.class);
                if (progress != null) {
                    return progress;
                }
            } catch (JsonSyntaxException e) {
                logger.debug("Ignoring unreadable progress", e);
            }
        }
        return new Progress();
    }
}
