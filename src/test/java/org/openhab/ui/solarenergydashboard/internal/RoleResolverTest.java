package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.ui.solarenergydashboard.internal.DashboardRole.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.openhab.ui.solarenergydashboard.internal.RoleResolver.Link;
import org.openhab.ui.solarenergydashboard.internal.Roles.Battery;

class RoleResolverTest {
    private final List<Link> links = new ArrayList<>();
    private final Map<String, String> types = new HashMap<>();

    private void link(String item, String type, String binding, String thing, String group, String channel) {
        links.add(new Link(item, binding, thing, group, channel));
        types.put(item, type);
    }

    private Roles resolve(Map<String, Object> config) {
        return RoleResolver.resolve(Settings.of(config), links, types::get, preference);
    }

    private RoleResolver.Preference preference = RoleResolver.Preference.NONE;

    private static String item(Roles roles, DashboardRole role) {
        return roles.has(role) ? String.join("+", roles.items().get(role).items()) : null;
    }

    private void sungrow(String thing, String prefix) {
        link(prefix + "a", "Number:Power", "modbus", thing, "sg-overview", "sg-total-dc-power");
        link(prefix + "b", "Number:Power", "modbus", thing, "sg-grid-information", "sg-export-power");
        link(prefix + "c", "Number:Power", "modbus", thing, "sg-load-information", "sg-load-power");
        link(prefix + "d", "Number:Power", "modbus", thing, "sg-battery-information", "sg-battery-power-signed");
    }

    private void evcc() {
        link("p", "Number:Power", "evcc", "evcc:site:x", "", "site-pv-power");
        link("g", "Number:Power", "evcc", "evcc:site:x", "", "site-grid-power");
        link("h", "Number:Power", "evcc", "evcc:site:x", "", "site-home-power");
        link("w1", "Number:Power", "evcc", "evcc:loadpoint:1", "", "loadpoint-charge-power");
        link("w2", "Number:Power", "evcc", "evcc:loadpoint:2", "", "loadpoint-charge-power");
    }

    @Test
    void sungrowByChannel() {
        sungrow("modbus:sungrow-inverter:x", "");
        Roles roles = resolve(Map.of());
        assertEquals("sungrow", roles.profile());
        assertEquals("a", item(roles, PV));
        assertEquals(-1, roles.items().get(GRID).factor());
        assertEquals(Battery.BALANCE, roles.battery());
        assertTrue(roles.hasBattery());
    }

    @Test
    void evccOnlyHasNoHomeItem() {
        evcc();
        Roles roles = resolve(Map.of());
        assertEquals("evcc", roles.profile());
        assertFalse(roles.has(HOME));
        assertEquals("w1+w2", item(roles, CAR));
        assertEquals(1, roles.items().get(GRID).factor());
        assertFalse(roles.hasBattery());
    }

    @Test
    void heatPumpIsNoCar() {
        evcc();
        link("heat", "Number:Power", "evcc", "evcc:heating:demo:pump", "", "loadpoint-charge-power");
        assertEquals("w1+w2", item(resolve(Map.of()), CAR));
    }

    @Test
    void evccBatteriesWithoutSumAtTheSite() {
        evcc();
        link("b1", "Number:Power", "evcc", "evcc:battery:demo:one", "", "battery-power");
        link("s1", "Number:Dimensionless", "evcc", "evcc:battery:demo:one", "", "battery-soc");
        link("b2", "Number:Power", "evcc", "evcc:battery:demo:two", "", "battery-power");
        Roles roles = resolve(Map.of());
        assertEquals("b1+b2", item(roles, BATTERY));
        assertEquals("s1", item(roles, SOC));
        assertEquals(Battery.SIGNED, roles.battery());
        // the sum at the site of older versions is preferred
        link("sum", "Number:Power", "evcc", "evcc:site:x", "", "site-battery-power");
        assertEquals("sum", item(resolve(Map.of()), BATTERY));
        // not mixed into another source
        sungrow("modbus:sungrow-inverter:x", "");
        assertEquals("d", item(resolve(Map.of()), BATTERY));
    }

    @Test
    void sungrowWinsOverEvccButKeepsTheCar() {
        evcc();
        sungrow("modbus:sungrow-inverter:x", "");
        Roles roles = resolve(Map.of());
        assertEquals("sungrow", roles.profile());
        assertEquals("a", item(roles, PV));
        assertEquals("w1+w2", item(roles, CAR));
        assertEquals("evcc", resolve(Map.of("source", "evcc")).profile());
        assertEquals("p", item(resolve(Map.of("source", "evcc")), PV));
    }

    @Test
    void thingsAreNotMixed() {
        link("lonely", "Number:Power", "modbus", "modbus:sungrow-inverter:a", "sg-overview", "sg-total-dc-power");
        sungrow("modbus:sungrow-inverter:b", "");
        assertEquals("a", item(resolve(Map.of()), PV));
    }

    @Test
    void onlyNumbersCount() {
        link("text", "String", "modbus", "t", "sg-overview", "sg-total-dc-power");
        link("gone", null, "modbus", "t", "sg-overview", "sg-total-dc-power");
        link("plain", "Number", "modbus", "t", "sg-overview", "sg-total-dc-power");
        link("unit", "Number:Power", "modbus", "t", "sg-overview", "sg-total-dc-power");
        assertEquals("unit", item(resolve(Map.of()), PV));
    }

    @Test
    void severalItemsAtOneChannel() {
        for (String item : List.of("c", "a", "b")) {
            link(item, "Number:Power", "modbus", "t", "sg-overview", "sg-total-dc-power");
        }
        assertEquals("a", item(resolve(Map.of()), PV));
        assertEquals(List.of("b", "c"), resolve(Map.of()).items().get(PV).others());
        // a history is worth more than the name
        preference = new RoleResolver.Preference(Map.of(), (i, r) -> !"a".equals(i));
        assertEquals("b", item(resolve(Map.of()), PV));
        // the item used so far stays, unless its link is gone
        String key = "t:sg-overview#sg-total-dc-power";
        preference = new RoleResolver.Preference(Map.of(key, "c"), (i, r) -> !"c".equals(i));
        assertEquals("c", item(resolve(Map.of()), PV));
        preference = new RoleResolver.Preference(Map.of(key, "gone"), (i, r) -> "b".equals(i));
        assertEquals("b", item(resolve(Map.of()), PV));
        assertEquals("a", item(resolve(Map.of("pv", "a")), PV));
    }

    @Test
    void severalItemsAtOneChargePoint() {
        evcc();
        link("w0", "Number", "evcc", "evcc:loadpoint:1", "", "loadpoint-charge-power");
        Roles roles = resolve(Map.of());
        assertEquals("w1+w2", item(roles, CAR));
        assertEquals(List.of("w0"), roles.items().get(CAR).others());
    }

    @Test
    void choiceOfTheUserWins() {
        sungrow("modbus:sungrow-inverter:x", "");
        Roles roles = resolve(Map.of("pv", "mine", "gridSign", "import"));
        assertEquals("mine", item(roles, PV));
        assertTrue(roles.items().get(PV).byHand());
        assertEquals(1, roles.items().get(GRID).factor());
        assertEquals(Battery.BALANCE, roles.battery());
        roles = resolve(Map.of("battery", "mine", "batterySign", "charge"));
        assertEquals(-1, roles.items().get(BATTERY).factor());
        assertEquals(Battery.SIGNED, roles.battery());
        assertEquals(Battery.SIGNED, resolve(Map.of("battery", "mine")).battery());
    }

    @Test
    void manualIgnoresChannels() {
        sungrow("modbus:sungrow-inverter:x", "");
        evcc();
        Roles roles = resolve(Map.of("source", "manual", "pv", "mine", "grid", "other"));
        assertEquals("", roles.profile());
        assertEquals(java.util.Set.of(PV, GRID), roles.items().keySet());
    }

    @Test
    void forecastPrefersTheSite() {
        link("plane", "Number:Energy", "solarforecast", "solarforecast:fs-plane:a", "", "energy-today");
        link("site", "Number:Energy", "solarforecast", "solarforecast:fs-site:z", "", "energy-today");
        assertEquals("site", item(resolve(Map.of()), FORECAST));
    }

    @Test
    void nothingLinked() {
        Roles roles = resolve(Map.of("peakPower", "abc"));
        assertTrue(roles.items().isEmpty());
    }
}
