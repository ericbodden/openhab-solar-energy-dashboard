package org.openhab.ui.solarenergydashboard.internal;

import java.util.Arrays;
import java.util.Optional;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;

/**
 * What an item means for the dashboard. Signs: grid + = import, battery + = discharge.
 */
@NonNullByDefault
public enum DashboardRole {
    PV("pv", Kind.POWER),
    HOME("home", Kind.POWER),
    GRID("grid", Kind.POWER),
    BATTERY("battery", Kind.POWER),
    SOC("soc", Kind.PERCENT),
    CAR("car", Kind.POWER),
    PV_TOTAL("pvTotal", Kind.ENERGY),
    DIRECT_TOTAL("directTotal", Kind.ENERGY),
    CHARGE_TOTAL("chargeTotal", Kind.ENERGY),
    DISCHARGE_TOTAL("dischargeTotal", Kind.ENERGY),
    IMPORT_TOTAL("importTotal", Kind.ENERGY),
    EXPORT_TOTAL("exportTotal", Kind.ENERGY),
    PV_DAY("pvDay", Kind.ENERGY),
    DIRECT_DAY("directDay", Kind.ENERGY),
    CHARGE_DAY("chargeDay", Kind.ENERGY),
    DISCHARGE_DAY("dischargeDay", Kind.ENERGY),
    IMPORT_DAY("importDay", Kind.ENERGY),
    EXPORT_DAY("exportDay", Kind.ENERGY),
    FORECAST("forecast", Kind.ENERGY),
    EXPECTED("expected", Kind.POWER),
    LIGHT("light", Kind.LIGHT),
    TEMPERATURE("temperature", Kind.TEMPERATURE),
    CLEANLINESS("cleanliness", Kind.PERCENT);

    /** Unit of the values handed on, also assumed for items without unit. */
    enum Kind {
        POWER(Units.WATT),
        ENERGY(Units.KILOWATT_HOUR),
        PERCENT(Units.PERCENT),
        LIGHT(Units.LUX),
        TEMPERATURE(SIUnits.CELSIUS);

        final Unit<?> unit;

        Kind(Unit<?> unit) {
            this.unit = unit;
        }
    }

    final String id;
    final Kind kind;

    DashboardRole(String id, Kind kind) {
        this.id = id;
        this.kind = kind;
    }

    static Optional<DashboardRole> byId(String id) {
        return Arrays.stream(values()).filter(r -> r.id.equals(id)).findFirst();
    }
}
