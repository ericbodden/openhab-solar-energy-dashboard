package org.openhab.ui.solarenergydashboard.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

class SettingsTest {
    @Test
    void onlyRealColorsAreUsed() {
        Settings s = Settings.of(Map.of("color.light.pv", "#12aBcd", "color.light.grid", "red;}body{display:none",
                "color.dark.home", "#000000", "peakPower", "9.5"));
        assertEquals(Map.of("pv", "#12aBcd"), s.colors().get("light"));
        assertEquals(Map.of("home", "#000000"), s.colors().get("dark"));
        assertEquals(9.5, s.peakPower());
    }

    @Test
    void emptySettings() {
        Settings s = Settings.of(Map.of("pv", " "));
        assertEquals("auto", s.source());
        assertTrue(s.items().isEmpty());
        assertTrue(s.colors().get("light").isEmpty());
    }
}
