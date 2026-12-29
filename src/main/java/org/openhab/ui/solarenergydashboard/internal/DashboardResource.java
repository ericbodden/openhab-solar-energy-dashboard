package org.openhab.ui.solarenergydashboard.internal;

import java.security.Principal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.RESTConstants;
import org.openhab.core.io.rest.RESTResource;
import org.openhab.core.items.Item;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.ui.solarenergydashboard.internal.Roles.Assignment;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.jakartars.whiteboard.JakartarsWhiteboardConstants;
import org.osgi.service.jakartars.whiteboard.propertytypes.JSONRequired;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsApplicationSelect;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsName;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsResource;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Read-only REST resource of the dashboard. Power in W, energy in kWh, grid + = import, battery + = discharge.
 */
@Component
@JakartarsResource
@JakartarsName(DashboardResource.PATH)
@JakartarsApplicationSelect("(" + JakartarsWhiteboardConstants.JAKARTA_RS_NAME + "=" + RESTConstants.JAX_RS_NAME + ")")
@JSONRequired
@RolesAllowed({ Role.USER, Role.ADMIN })
@Path(DashboardResource.PATH)
@Produces(MediaType.APPLICATION_JSON)
@NonNullByDefault
public class DashboardResource implements RESTResource {

    static final String PATH = "solarenergydashboard";

    private final EnergyService energy;

    @Activate
    public DashboardResource(final @Reference EnergyService energy) {
        this.energy = energy;
    }

    /** What was found, for the self-diagnosis of the page */
    @GET
    @RolesAllowed({ Role.USER, Role.ADMIN })
    @Path("/info")
    public Response info(@Context SecurityContext security) {
        Roles roles = energy.roles();
        History history = energy.history(roles);
        List<Map<String, @Nullable Object>> list = new ArrayList<>();
        for (DashboardRole role : DashboardRole.values()) {
            Map<String, @Nullable Object> entry = new LinkedHashMap<>();
            entry.put("role", role.id);
            entry.put("channels", Profile.channelsOf(roles.profile(), role));
            Assignment a = roles.items().get(role);
            if (a != null) {
                entry.put("items", a.items());
                entry.put("byHand", a.byHand());
                entry.put("others", a.others()); // linked to the same channel, but not used
                List<Item> existing = a.items().stream().map(energy::item).filter(i -> i != null).toList();
                entry.put("exists", existing.size() == a.items().size());
                entry.put("state", existing.isEmpty() ? null : existing.get(0).getState().toString());
                entry.put("value", energy.current(roles, role));
                entry.put("stored", history != null && !existing.isEmpty()
                        && history.hasValues(a.items().get(0), role.kind));
            }
            list.add(entry);
        }
        QueryablePersistenceService service = energy.persistenceService();
        Principal user = security.getUserPrincipal();
        Settings settings = energy.settings();
        Map<String, @Nullable Object> info = new LinkedHashMap<>();
        info.put("version", FrameworkUtil.getBundle(DashboardResource.class).getVersion().toString());
        info.put("user", user == null ? "" : String.valueOf(user.getName()));
        info.put("timeZone", energy.zone().getId());
        info.put("today", energy.currentDate().toString());
        info.put("profile", roles.profile());
        info.put("source", settings.source());
        info.put("persistence", service == null ? null : service.getId());
        info.put("battery", roles.hasBattery());
        info.put("batterySign", roles.battery().name().toLowerCase(Locale.ROOT));
        info.put("peakPower", settings.peakPower());
        info.put("loading", energy.loading());
        info.put("roles", list);
        return Response.ok(info).build();
    }

    /** Current values and the energy of today */
    @GET
    @RolesAllowed({ Role.USER, Role.ADMIN })
    @Path("/live")
    public Response live() {
        Roles roles = energy.roles();
        Map<DashboardRole, Double> values = new EnumMap<>(DashboardRole.class);
        for (DashboardRole role : List.of(DashboardRole.PV, DashboardRole.HOME, DashboardRole.GRID,
                DashboardRole.BATTERY, DashboardRole.SOC, DashboardRole.CAR, DashboardRole.FORECAST,
                DashboardRole.EXPECTED, DashboardRole.LIGHT, DashboardRole.TEMPERATURE, DashboardRole.CLEANLINESS)) {
            Double value = energy.current(roles, role);
            if (value != null) {
                values.put(role, value);
            }
        }
        PowerSeries.balance(roles, values);
        Map<String, Object> named = new LinkedHashMap<>();
        values.forEach((role, value) -> named.put(role.id, value));
        Map<String, @Nullable Object> live = new LinkedHashMap<>();
        live.put("time", System.currentTimeMillis());
        live.put("timeZone", energy.zone().getId());
        live.put("colors", energy.settings().colors());
        live.put("configured", roles.has(DashboardRole.PV) || roles.has(DashboardRole.HOME));
        live.put("battery", roles.hasBattery());
        live.put("peakPower", energy.settings().peakPower());
        live.put("values", named);
        live.put("today", energy.day(energy.currentDate()));
        live.put("lastYear", energy.lastYear());
        return Response.ok(live).build();
    }

    /** Power per minute and energy of a day (YYYY-MM-DD) in the time zone of openHAB */
    @GET
    @RolesAllowed({ Role.USER, Role.ADMIN })
    @Path("/day")
    public Response day(@QueryParam("date") @Nullable String date) {
        LocalDate day;
        try {
            day = date == null ? energy.currentDate() : LocalDate.parse(date);
            if (day.getYear() < 1990 || day.getYear() > 2200) {
                throw new DateTimeParseException("out of range", date == null ? "" : date, 0);
            }
        } catch (DateTimeParseException e) {
            return Response.status(Status.BAD_REQUEST).entity(Map.of("error", "date must be YYYY-MM-DD")).build();
        }
        Roles roles = energy.roles();
        History history = energy.history(roles);
        long from = energy.startOf(day), to = energy.startOf(day.plusDays(1));
        Map<String, List<double[]>> series = new LinkedHashMap<>();
        if (history != null && from < System.currentTimeMillis()) {
            history.series(from, to).forEach((role, samples) -> {
                double precision = role == DashboardRole.SOC ? 10 : 1;
                series.put(role.id, samples.stream()
                        .map(s -> new double[] { s.time(), Math.round(s.value() * precision) / precision }).toList());
            });
        }
        Map<String, @Nullable Object> result = new LinkedHashMap<>();
        result.put("date", day.toString());
        result.put("timeZone", energy.zone().getId());
        result.put("colors", energy.settings().colors());
        result.put("from", from);
        result.put("to", to);
        result.put("battery", roles.hasBattery());
        result.put("series", series);
        result.put("energy", energy.day(day));
        return Response.ok(result).build();
    }

    /** Energy of all days, and of the whole life of the system if its total counters are known */
    @GET
    @RolesAllowed({ Role.USER, Role.ADMIN })
    @Path("/days")
    public Response days() {
        Map<String, @Nullable Object> result = new LinkedHashMap<>();
        Roles roles = energy.roles();
        result.put("timeZone", energy.zone().getId());
        result.put("colors", energy.settings().colors());
        result.put("today", energy.currentDate().toString());
        result.put("battery", roles.hasBattery());
        LocalDate pending = energy.pending();
        result.put("pending", pending == null ? null : pending.toString()); // this day and older ones are not read yet
        result.put("days", energy.days());
        result.put("total", energy.total(roles));
        return Response.ok(result).build();
    }
}
