package org.openhab.ui.solarenergydashboard.internal;

import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.LocationProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.PointType;
import org.openhab.core.service.StartLevelService;
import org.openhab.core.storage.StorageService;
import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the solar energy of the day to the phone at sunset, if the user wants it.
 */
@Component(service = EveningNotification.class, immediate = true)
@NonNullByDefault
public class EveningNotification {
    static final String TITLE = "Solar Energy Dashboard";
    private static final String ID = "solarenergydashboard";
    private static final int SECONDS = 20;

    /** Text of a key in the language of openHAB, with its values */
    interface Texts {
        String get(String key, String... values);
    }

    private final Logger logger = LoggerFactory.getLogger(EveningNotification.class);
    private final BundleContext context;
    private final EnergyService energy;
    private final LocationProvider location;
    private final LocaleProvider locale;
    private final TranslationProvider translation;
    private final StartLevelService startLevel;
    private final EveningSchedule schedule;
    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool(ThreadPoolManager.THREAD_POOL_NAME_COMMON);
    private final ScheduledFuture<?> job;

    @Activate
    public EveningNotification(BundleContext context, final @Reference EnergyService energy,
            final @Reference LocationProvider location, final @Reference LocaleProvider locale,
            final @Reference TranslationProvider translation, final @Reference StartLevelService startLevel,
            final @Reference StorageService storage) {
        this.context = context;
        this.energy = energy;
        this.location = location;
        this.locale = locale;
        this.translation = translation;
        this.startLevel = startLevel;
        this.schedule = new EveningSchedule(storage.getStorage(EnergyService.PID + ".notification", EveningNotification.class.getClassLoader()));
        job = scheduler.scheduleWithFixedDelay(this::run, SECONDS, SECONDS, TimeUnit.SECONDS);
    }

    @Deactivate
    protected void deactivate() {
        job.cancel(false); // a notification being sent may finish
    }

    private void run() {
        try {
            if (startLevel.getStartLevel() >= StartLevelService.STARTLEVEL_COMPLETE) {
                check(ZonedDateTime.now(energy.zone()));
            }
        } catch (RuntimeException e) {
            logger.warn("The evening notification failed: {}", e.getClass().getSimpleName()); // no message, it could contain an address
        }
    }

    void check(ZonedDateTime now) {
        Settings settings = energy.settings();
        PointType place = location.getLocation(); // asked every time, as it can be changed
        if (schedule.update(settings.notification(), now, place) && CloudConnector.find(context) == null) {
            warnNoConnector();
        }
        if (!settings.notification() || !schedule.isDue(now, place)) {
            return;
        }
        Roles roles = energy.roles();
        String message = message(energy.day(now.toLocalDate()), energy.current(roles, DashboardRole.FORECAST),
                locale.getLocale(), this::text);
        if (message == null) {
            return; // perhaps the values arrive a little later
        }
        schedule.done(now.toLocalDate()); // before sending: better none than two
        Class<?> action = CloudConnector.find(context);
        if (action == null) {
            warnNoConnector();
            return;
        }
        int failed = CloudConnector.send(action, new CloudConnector.Notification(message, "oh:solarplant", ID, TITLE, ID,
                "ui:" + DashboardTile.RESOURCE_PATH + "/index.html"), settings.recipients());
        if (failed > 0) {
            logger.warn("The evening notification could not be sent to {} of {} recipients", failed,
                    Math.max(1, settings.recipients().size()));
        } else {
            logger.debug("Evening notification handed over to the openHAB Cloud Connector");
        }
    }

    private void warnNoConnector() {
        logger.warn("The evening notification needs the openHAB Cloud Connector. Install it in the add-on store or switch the notification off.");
    }

    private String text(String key, String... values) {
        String text = translation.getText(context.getBundle(), "notification." + key, null, locale.getLocale(), (Object[]) values);
        return text == null ? String.join(" ", values) : text;
    }

    /** The same values as on the page. @return null if the solar energy is not known */
    static @Nullable String message(@Nullable DayRecord day, @Nullable Double forecast, Locale locale, Texts texts) {
        if (day == null || has(day.unknown, "pv")) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        parts.add(texts.get("solar", number(day.pv, locale, 1, has(day.estimated, "pv"))));
        if (forecast != null && forecast > 0) {
            parts.add(texts.get("forecast", number(forecast, locale, 1, false)));
        }
        if (day.home > 0 && !has(day.unknown, "home") && !has(day.unknown, "import")) {
            double own = Math.min(100, Math.max(0, (1 - day.imported / day.home) * 100));
            parts.add(texts.get("own", number(own, locale, 0, has(day.estimated, "home") || has(day.estimated, "import"))));
        }
        return String.join(" ", parts);
    }

    private static boolean has(@Nullable List<String> names, String name) {
        return names != null && names.contains(name);
    }

    private static String number(double value, Locale locale, int digits, boolean estimated) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        format.setRoundingMode(RoundingMode.HALF_UP); // like the browser
        format.setMinimumFractionDigits(digits);
        format.setMaximumFractionDigits(digits);
        return (estimated ? "≈ " : "") + format.format(value);
    }
}
