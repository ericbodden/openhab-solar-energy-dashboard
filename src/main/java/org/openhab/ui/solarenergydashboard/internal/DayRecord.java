package org.openhab.ui.solarenergydashboard.internal;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * Energy of one day in kWh, also the JSON format of the REST API and of the store.
 */
@NonNullByDefault
public class DayRecord {
    public double pv;
    public double direct;
    public double charge;
    public double discharge;
    @SerializedName("import")
    public double imported;
    @SerializedName("export")
    public double exported;
    public double home;
    /** Names of the values that were integrated from the power or interpolated over a gap, null if there are none */
    public @Nullable List<String> estimated;

    /** Names of the values that nobody recorded, for example while the inverter was offline; null if there are none */
    public @Nullable List<String> unknown;

    /** false if later values may still change this day */
    public transient boolean complete;

    /** Fills in what follows from the balance: direct use without a counter, and home. */
    static DayRecord of(double pv, @Nullable Double direct, double charge, double discharge, double imported,
            double exported) {
        DayRecord day = new DayRecord();
        day.pv = round(pv);
        day.charge = round(charge);
        day.discharge = round(discharge);
        day.imported = round(imported);
        day.exported = round(exported);
        day.direct = round(direct != null ? direct : Math.max(0, pv - charge - exported));
        day.home = round(day.direct + day.discharge + day.imported);
        return day;
    }

    static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
