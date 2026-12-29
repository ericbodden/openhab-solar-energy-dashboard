package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.LocationProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.PointType;
import org.openhab.core.service.StartLevelService;
import org.openhab.core.storage.StorageService;
import org.openhab.core.test.storage.VolatileStorage;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

class EveningNotificationTest {
    /** Same signatures as the action of the connector, but nothing is sent */
    public static class FakeAction {
        static final List<List<String>> CALLS = new ArrayList<>();

        public static void sendBroadcastNotification(String a, String b, String c, String d, String e, String f, String g, String h,
                String i, String j) {
            CALLS.add(Arrays.asList(a, b, c, d, e, f, g, h, i, j));
        }

        public static void sendNotification(String user, String a, String b, String c, String d, String e, String f, String g, String h,
                String i, String j) {
            if (user.startsWith("broken")) {
                throw new IllegalStateException(user);
            }
            CALLS.add(Arrays.asList(user, a, b, c, d, e, f, g, h, i, j));
        }
    }

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final PointType PLACE = PointType.valueOf("52.52,13.405"); // sunset on 21 June 2026 at 21:33, on 22 June, too

    private final VolatileStorage<String> storage = new VolatileStorage<>();
    private final BundleContext context = mock(BundleContext.class);
    private final Bundle connector = mock(Bundle.class);
    private final EnergyService energy = mock(EnergyService.class);
    private final LocationProvider location = mock(LocationProvider.class);

    @BeforeEach
    void setUp() throws ClassNotFoundException {
        FakeAction.CALLS.clear();
        when(connector.getSymbolicName()).thenReturn("org.openhab.io.openhabcloud");
        when(connector.getState()).thenReturn(Bundle.ACTIVE);
        doReturn(FakeAction.class).when(connector).loadClass("org.openhab.io.openhabcloud.NotificationAction");
        when(context.getBundles()).thenReturn(new Bundle[] { connector });
        when(energy.day(any())).thenReturn(DayRecord.of(13.25, 4.1, 6.4, 1.8, 1.2, 2.7));
        when(location.getLocation()).thenReturn(PLACE);
        settings(true, "");
    }

    private void settings(boolean on, String recipients) {
        when(energy.settings()).thenReturn(Settings.of(Map.of("notification", on, "notificationRecipients", recipients)));
    }

    /** Also what a restart does: everything new except the storage */
    private EveningNotification start() {
        StorageService service = mock(StorageService.class);
        doReturn(storage).when(service).getStorage(any(), any());
        LocaleProvider locale = mock(LocaleProvider.class);
        when(locale.getLocale()).thenReturn(Locale.GERMANY);
        TranslationProvider translation = mock(TranslationProvider.class);
        when(translation.getText(any(), any(), any(), any(), any(Object[].class))).thenAnswer(
                i -> texts("_de").get(i.<String> getArgument(1).substring("notification.".length()), Arrays.copyOfRange(i.getArguments(), 4, i.getArguments().length, String[].class)));
        EveningNotification e = new EveningNotification(context, energy, location, locale, translation, mock(StartLevelService.class), service);
        e.deactivate(); // the test calls check itself
        return e;
    }

    private static EveningNotification.Texts texts(String language) throws IOException {
        Properties p = new Properties();
        try (var in = EveningNotificationTest.class.getResourceAsStream("/OH-INF/i18n/solarenergydashboard" + language + ".properties")) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return (key, values) -> MessageFormat.format(p.getProperty("notification." + key), (Object[]) values);
    }

    private static ZonedDateTime at(int day, String time) {
        return ZonedDateTime.parse("2026-06-" + day + "T" + time + ":00+02:00").withZoneSameInstant(BERLIN);
    }

    @Test
    void onceADayAtSunset() {
        EveningNotification e = start();
        for (String time : List.of("12:00", "20:00", "21:32")) {
            e.check(at(21, time));
        }
        assertEquals(0, FakeAction.CALLS.size());
        for (String time : List.of("21:34", "21:35", "22:00", "23:59")) {
            e.check(at(21, time));
        }
        assertEquals(List.of(Arrays.asList("Solarstrom heute: 13,3 kWh. 83 % des Verbrauchs selbst gedeckt.", "oh:solarplant", "solarenergydashboard",
                "Solar Energy Dashboard", "solarenergydashboard", "ui:/solarenergydashboard/index.html", null, null, null, null)), FakeAction.CALLS);
        verify(energy).day(LocalDate.of(2026, 6, 21));
        e.check(at(22, "21:20"));
        assertEquals(1, FakeAction.CALLS.size());
        e.check(at(22, "21:40"));
        assertEquals(2, FakeAction.CALLS.size());
    }

    @Test
    void restart() {
        start().check(at(21, "12:00"));
        start().check(at(21, "21:50")); // 17 minutes late
        assertEquals(1, FakeAction.CALLS.size());
        start().check(at(21, "21:51"));
        assertEquals(1, FakeAction.CALLS.size());
        start().check(at(22, "22:10")); // more than 30 minutes late
        assertEquals(1, FakeAction.CALLS.size());
        start().check(at(23, "21:40"));
        assertEquals(2, FakeAction.CALLS.size());
    }

    @Test
    void switchedOnInTheEvening() {
        settings(false, "");
        EveningNotification e = start();
        e.check(at(21, "21:30"));
        e.check(at(21, "21:40"));
        settings(true, "");
        e.check(at(21, "21:41"));
        start().check(at(21, "21:42"));
        assertEquals(0, FakeAction.CALLS.size());
        e.check(at(22, "21:40"));
        assertEquals(1, FakeAction.CALLS.size());
        settings(false, "");
        e.check(at(23, "21:40"));
        assertEquals(1, FakeAction.CALLS.size());
        settings(true, "");
        e.check(at(24, "10:00")); // on again before the sunset
        e.check(at(24, "21:40"));
        assertEquals(2, FakeAction.CALLS.size());
    }

    @Test
    void placeAndTimeZoneMayChange() {
        when(location.getLocation()).thenReturn(null);
        EveningNotification e = start();
        e.check(at(21, "19:59"));
        assertEquals(0, FakeAction.CALLS.size());
        e.check(at(21, "20:00"));
        assertEquals(1, FakeAction.CALLS.size());
        when(location.getLocation()).thenReturn(PLACE);
        e.check(at(22, "20:01"));
        assertEquals(1, FakeAction.CALLS.size());
        ZoneId tokyo = ZoneId.of("Asia/Tokyo");
        when(location.getLocation()).thenReturn(PointType.valueOf("35.6762,139.6503")); // sunset on 23 June at 19:00
        e.check(ZonedDateTime.of(2026, 6, 23, 18, 55, 0, 0, tokyo));
        assertEquals(1, FakeAction.CALLS.size());
        e.check(ZonedDateTime.of(2026, 6, 23, 19, 5, 0, 0, tokyo));
        assertEquals(2, FakeAction.CALLS.size());
    }

    @Test
    void eightInTheEveningWithoutASunset() {
        PointType tromso = PointType.valueOf("69.6492,18.9553");
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        for (LocalDate date : List.of(LocalDate.of(2026, 6, 21), LocalDate.of(2026, 12, 21))) {
            assertEquals(date.atTime(20, 0).atZone(oslo).toInstant(), EveningSchedule.timeOf(date, oslo, tromso));
        }
    }

    @Test
    void onlyToTheRecipients() {
        settings(true, " one@example.org, two@example.org ,,one@example.org");
        EveningNotification e = start();
        e.check(at(21, "12:00"));
        e.check(at(21, "21:40"));
        assertEquals(List.of("one@example.org", "two@example.org"), FakeAction.CALLS.stream().map(c -> c.get(0)).toList());
        assertEquals("ui:/solarenergydashboard/index.html", FakeAction.CALLS.get(0).get(6));
    }

    @Test
    void aFailingRecipientDoesNotStopTheOthers() {
        assertEquals(1, CloudConnector.send(FakeAction.class, new CloudConnector.Notification("m", "i", "t", "T", "r", "c"),
                List.of("broken@example.org", "one@example.org")));
        assertEquals(1, FakeAction.CALLS.size());
    }

    @Test
    void withoutConnector() {
        when(context.getBundles()).thenReturn(new Bundle[0]);
        EveningNotification e = start();
        e.check(at(21, "12:00"));
        e.check(at(21, "21:40"));
        when(connector.getState()).thenReturn(Bundle.RESOLVED); // installed, but not running
        when(context.getBundles()).thenReturn(new Bundle[] { connector });
        assertNull(CloudConnector.find(context));
        assertEquals(1, CloudConnector.send(String.class, new CloudConnector.Notification("m", "i", "t", "T", "r", "c"), List.of())); // other version
        assertEquals(0, FakeAction.CALLS.size());
    }

    @Test
    void noSolarEnergyNoNotification() {
        when(energy.day(any())).thenReturn(null);
        EveningNotification e = start();
        e.check(at(21, "12:00"));
        e.check(at(21, "21:40"));
        assertEquals(0, FakeAction.CALLS.size());
        when(energy.day(any())).thenReturn(DayRecord.of(5, null, 0, 0, 1, 2)); // the values come a little later
        e.check(at(21, "21:45"));
        assertEquals(1, FakeAction.CALLS.size());
        DayRecord unknown = DayRecord.of(5, null, 0, 0, 1, 2);
        unknown.unknown = List.of("pv");
        assertNull(EveningNotification.message(unknown, null, Locale.GERMANY, (k, v) -> k));
    }

    @Test
    void textsInBothLanguages() throws IOException {
        DayRecord day = DayRecord.of(13.2, 4.1, 6.4, 1.8, 1.2, 2.7);
        assertEquals("Today's solar energy: 13.2 kWh. Forecast: 21.4 kWh. 83 % of the consumption self-supplied.",
                EveningNotification.message(day, 21.4, Locale.UK, texts("")));
        day.estimated = List.of("pv", "import");
        assertEquals("Solarstrom heute: ≈ 13,2 kWh. Vorhersage: 21,4 kWh. ≈ 83 % des Verbrauchs selbst gedeckt.",
                EveningNotification.message(day, 21.4, Locale.GERMANY, texts("_de")));
        day.unknown = List.of("import");
        assertEquals("Solarstrom heute: ≈ 13,2 kWh.", EveningNotification.message(day, 0.0, Locale.GERMANY, texts("_de")));
        assertEquals("Solarstrom heute: 0,0 kWh.", EveningNotification.message(DayRecord.of(0, 0.0, 0, 0, 0, 0), null, Locale.GERMANY, texts("_de")));
    }
}
