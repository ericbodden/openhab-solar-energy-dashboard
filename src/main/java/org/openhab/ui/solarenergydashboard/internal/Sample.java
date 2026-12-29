package org.openhab.ui.solarenergydashboard.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A value at a time in epoch milliseconds.
 */
@NonNullByDefault
public record Sample(long time, double value) {
}
