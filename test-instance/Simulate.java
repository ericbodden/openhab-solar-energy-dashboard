import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.rrd4j.ConsolFun;
import org.rrd4j.DsType;
import org.rrd4j.core.RrdDb;
import org.rrd4j.core.RrdDef;
import org.rrd4j.core.Sample;

/**
 * Invented household with solar, battery and car. Writes rrd4j files as openHAB would have, plus the true energy of every day,
 * and can keep feeding a running openHAB. Runs with the rrd4j bundle as class path, see oh.sh.
 *
 * history <map file> <out folder> <days> <zone> | live <map file> <base url> <zone> [seconds]
 * Map file: item, column of the model, factor, unit. "!gap a b" leaves out the days from a to b days ago,
 * "!nobattery" and "!winterreset" (daily counters reset by standard time) change the model.
 * "!europe" is for pictures: a house with a heat pump, clouds that move slowly, dull winters and sun yesterday and today.
 */
public class Simulate {
    record Entry(String item, String column, double factor, String unit) {
    }

    static final long START_TOTAL = 5000;
    final ZoneId zone;
    final boolean battery, winterReset;
    boolean europe;
    double soc = 30, light, temperature;
    final Map<String, Double> total = new TreeMap<>(), day = new TreeMap<>(), counterDay = new TreeMap<>();
    LocalDate date, counterDate;
    double cloud;

    Simulate(ZoneId zone, boolean battery, boolean winterReset) {
        this.zone = zone;
        this.battery = battery;
        this.winterReset = winterReset;
        for (String k : List.of("pv", "direct", "charge", "discharge", "import", "export")) {
            total.put(k, (double) START_TOTAL);
        }
    }

    /** Advances the model to a time; minutes since the last call must be given. */
    Map<String, Double> step(long time, double minutes, Map<LocalDate, Map<String, Double>> truth) {
        ZonedDateTime now = Instant.ofEpochMilli(time).atZone(zone);
        if (!now.toLocalDate().equals(date)) {
            date = now.toLocalDate();
            day.clear();
            cloud = 0.3 + 0.7 * new Random(date.toEpochDay() * 7919).nextDouble();
        }
        ZonedDateTime inverter = winterReset ? now.minusSeconds(zone.getRules().getDaylightSavings(now.toInstant()).toSeconds()) : now;
        if (!inverter.toLocalDate().equals(counterDate)) {
            counterDate = inverter.toLocalDate();
            counterDay.clear();
        }
        double season = 0.5 - 0.5 * Math.cos((date.getDayOfYear() + 10) / 365.0 * 2 * Math.PI);
        double h = now.toLocalTime().toSecondOfDay() / 3600.0, half = 4 + 4 * season, noon = 12.3;
        double sun = Math.abs(h - noon) < half ? Math.cos((h - noon) / half * Math.PI / 2) : 0;
        double flicker = 1 - (1 - cloud) * (0.5 + 0.5 * Math.sin(time / 420000.0) * Math.sin(time / 97000.0));
        double pv = 9500 * sun * (0.35 + 0.65 * season) * flicker;
        double cooking = (h > 12 && h < 12.5) || (h > 18.5 && h < 19) ? 2600 : 0;
        double house = 320 + 90 * Math.sin(time / 540000.0) + (Math.floorMod(time / 60000, 95) < 14 ? 1100 : 0) + cooking;
        double car = date.getDayOfWeek().getValue() % 3 == 0 && h > 13 && h < 16 ? 4200 : 0;
        double forecast = 9.5 * half * 1.27 * (0.35 + 0.65 * season) * 0.8;
        if (europe) {
            double clear = 0.8 * (0.35 + 0.65 * season) * weather(season);
            double waves = 0.35 * (1 - weather(season)) * (1 + Math.sin(time / 1500000.0) * Math.sin(time / 610000.0));
            pv = 9500 * clear * Math.pow(sun, 1.5) * (1 - waves);
            forecast = 9.5 * clear * 2 * half * 0.556 * 1.04;
            house = 300 + 60 * Math.sin(time / 540000.0) + (Math.floorMod(time / 60000, 170) < 25 ? 350 : 0) + cooking / 2
                    + 850 * (1 - season) * (1 - season) * (1 + 0.25 * Math.sin(time / 2900000.0));
        }
        double rest = pv - house - car, bat = 0;
        if (battery) {
            bat = rest > 0 && soc < 100 ? -Math.min(rest, 4000) : rest < 0 && soc > 6 ? Math.min(-rest, 4000) : 0;
            soc = Math.max(0, Math.min(100, soc - bat / 1000 * minutes / 60 / 10 * 100));
        }
        double grid = house + car - pv - bat, k = minutes / 60000;
        double charge = Math.max(0, -bat), discharge = Math.max(0, bat), exported = Math.max(0, -grid);
        Map<String, Double> flows = Map.of("pv", pv, "direct", Math.max(0, pv - charge - exported), "charge", charge, "discharge",
                discharge, "import", Math.max(0, grid), "export", exported);
        flows.forEach((n, w) -> {
            total.merge(n, w * k, Double::sum);
            day.merge(n, w * k, Double::sum);
            counterDay.merge(n, w * k, Double::sum);
        });
        day.merge("home", (house + car) * k, Double::sum);
        if (truth != null) {
            truth.put(date, new TreeMap<>(day));
        }
        Map<String, Double> v = new LinkedHashMap<>();
        v.put("pv", pv);
        v.put("home", house + car);
        v.put("homeWithoutCar", house);
        v.put("car", car);
        v.put("grid", grid);
        v.put("battery", bat);
        v.put("batteryUnsigned", Math.abs(bat));
        v.put("soc", soc);
        v.put("light", sun * 60000 * flicker * (0.4 + 0.6 * season) + (Math.abs(h - noon) < half + 0.6 ? 250 : 0));
        v.put("temperature", 2 + 17 * season + 5 * Math.sin((h - 9) / 24 * 2 * Math.PI));
        v.put("expected", 9500 * sun * (0.35 + 0.65 * season) * 0.8);
        v.put("forecast", forecast);
        v.put("cleanliness", 89.0);
        total.forEach((n, w) -> v.put(n + "Total", Math.floor(w * 10) / 10));
        flows.keySet().forEach(n -> v.put(n + "Day", Math.floor(counterDay.getOrDefault(n, 0.0) * 10) / 10));
        return v;
    }

    /** How much of a clear day is left */
    private double weather(double season) {
        long age = java.time.temporal.ChronoUnit.DAYS.between(date, LocalDate.now(zone));
        if (age <= 2) {
            return age <= 1 ? 0.97 : 0.45;
        }
        double r = (cloud - 0.3) / 0.7;
        return season * (0.35 + 0.65 * r) + (1 - season) * (0.1 + 0.9 * Math.pow(r, 1.6));
    }

    public static void main(String[] a) throws Exception {
        List<Entry> entries = new ArrayList<>();
        int gapFrom = 0, gapTo = 0;
        boolean battery = true, winterReset = false, europe = false;
        for (String line : Files.readAllLines(Path.of(a[1]))) {
            String[] p = line.trim().split("\\s+");
            if (line.startsWith("!gap")) {
                gapFrom = Integer.parseInt(p[1]);
                gapTo = Integer.parseInt(p[2]);
            } else if (line.startsWith("!nobattery")) {
                battery = false;
            } else if (line.startsWith("!winterreset")) {
                winterReset = true;
            } else if (line.startsWith("!europe")) {
                europe = true;
            } else if (p.length >= 3) {
                entries.add(new Entry(p[0], p[1], Double.parseDouble(p[2]), p.length > 3 ? p[3] : ""));
            }
        }
        if (a[0].equals("history")) {
            ZoneId zone = ZoneId.of(a[4]);
            Simulate model = new Simulate(zone, battery, winterReset);
            model.europe = europe;
            history(model, entries, Path.of(a[2]), Integer.parseInt(a[3]), gapFrom, gapTo, zone);
        } else {
            ZoneId zone = ZoneId.of(a[3]);
            Simulate model = new Simulate(zone, battery, winterReset);
            model.europe = europe;
            live(model, entries, a[2], Integer.parseInt(a.length > 4 ? a[4] : "3600"), zone);
        }
    }

    static void history(Simulate model, List<Entry> entries, Path out, int days, int gapFrom, int gapTo, ZoneId zone) throws Exception {
        Files.createDirectories(out);
        long end = System.currentTimeMillis() / 60000 * 60000;
        long begin = LocalDate.now(zone).minusDays(days).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli();
        long fine = end - 9 * 86400000L, gapStart = end - gapFrom * 86400000L, gapEnd = end - gapTo * 86400000L;
        List<Long> times = new ArrayList<>();
        List<double[]> rows = new ArrayList<>();
        Map<LocalDate, Map<String, Double>> truth = new TreeMap<>();
        for (long t = begin; t <= end;) {
            int step = t < fine ? 5 : 1;
            Map<String, Double> v = model.step(t, step, truth);
            if (t < gapStart || t >= gapEnd) {
                times.add(t / 1000);
                rows.add(entries.stream().mapToDouble(e -> v.get(e.column) * e.factor).toArray());
            }
            t += step * 60000L;
        }
        int[] order = java.util.stream.IntStream.range(0, entries.size()).toArray();
        Arrays.stream(order).parallel().forEach(i -> write(out.resolve(entries.get(i).item + ".rrd"), times, rows, i));
        StringBuilder json = new StringBuilder("{");
        truth.forEach((d, v) -> json.append(json.length() > 1 ? "," : "").append("\n\"").append(d).append("\":{")
                .append(String.join(",", v.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + Math.round(e.getValue() * 1000) / 1000.0).toList()))
                .append("}"));
        Files.writeString(out.resolve("truth.json"), json + "\n}\n");
        Files.writeString(out.resolve("state.txt"), model.soc + " " + String.join(" ", model.total.values().stream().map(String::valueOf).toList()));
        System.out.println(times.size() + " samples for " + entries.size() + " items");
    }

    /** Same archives as the openHAB default for items with a unit */
    static void write(Path file, List<Long> times, List<double[]> rows, int column) {
        try {
            RrdDef def = new RrdDef(file.toString(), times.get(0) - 1, 10);
            def.addDatasource("state", DsType.GAUGE, 600, Double.NaN, Double.NaN);
            int[][] archives = { { 1, 360 }, { 6, 10080 }, { 90, 36500 }, { 360, 43800 }, { 8640, 3650 } };
            for (int[] x : archives) {
                def.addArchive(ConsolFun.AVERAGE, 0.5, x[0], x[1]);
            }
            try (RrdDb db = RrdDb.getBuilder().setRrdDef(def).setBackendFactory(new org.rrd4j.core.RrdMemoryBackendFactory()).build()) {
                Sample sample = db.createSample();
                for (int i = 0; i < times.size(); i++) {
                    sample.setTime(times.get(i));
                    sample.setValue(0, rows.get(i)[column]);
                    sample.update();
                }
                Files.write(file, db.getBytes());
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static void live(Simulate model, List<Entry> entries, String base, int seconds, ZoneId zone) throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String auth = "Basic " + Base64.getEncoder().encodeToString("admin:admin".getBytes());
        Path state = Path.of(System.getProperty("state", ""));
        if (Files.isRegularFile(state)) {
            String[] p = Files.readString(state).split(" ");
            model.soc = Double.parseDouble(p[0]);
            int i = 1;
            for (String k : List.copyOf(model.total.keySet())) {
                model.total.put(k, Double.parseDouble(p[i++]));
            }
        }
        long start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli(), now = System.currentTimeMillis();
        double soc = model.soc;
        Map<String, Double> totals = new TreeMap<>(model.total);
        for (long t = start; t < now; t += 60000) { // daily counters need the day so far
            model.step(t, 1, null);
        }
        model.soc = soc;
        model.total.putAll(totals);
        for (long stop = now + seconds * 1000L; now < stop; now = System.currentTimeMillis()) {
            Map<String, Double> v = model.step(now, 5 / 60.0, null);
            for (Entry e : entries) {
                double value = v.get(e.column) * e.factor;
                String text = String.format(java.util.Locale.ROOT, "%.4f", value) + (e.unit.isEmpty() ? "" : " " + e.unit);
                HttpRequest r = HttpRequest.newBuilder(URI.create(base + "/rest/items/" + e.item + "/state")).header("Content-Type", "text/plain")
                        .header("Authorization", auth).PUT(HttpRequest.BodyPublishers.ofString(text)).build();
                int status = http.send(r, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status >= 300) {
                    System.err.println(e.item + ": HTTP " + status);
                }
            }
            Thread.sleep(5000);
        }
    }
}
