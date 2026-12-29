package org.openhab.ui.solarenergydashboard.internal;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.types.State;

/**
 * Reads numbers from states. The unit of the state decides; plain numbers count as W, kWh, %, lx or °C.
 */
@NonNullByDefault
final class Values {

    private Values() {
    }

    static @Nullable Double read(@Nullable State state, DashboardRole.Kind kind) {
        double value;
        if (state instanceof QuantityType<?> quantity) {
            Unit<?> unit = kind.unit;
            QuantityType<?> converted = quantity.toUnit(unit);
            if (converted == null) {
                return null;
            }
            value = converted.doubleValue();
        } else if (state instanceof DecimalType decimal) { // includes PercentType
            value = decimal.doubleValue();
        } else {
            return null;
        }
        return Double.isFinite(value) ? value : null;
    }
}
