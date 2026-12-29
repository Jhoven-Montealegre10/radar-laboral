package com.radar;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StartupSecurityTest {
    @Test
    void rejectsMissingAndDemoPasswordsInPrivateMode() {
        assertThrows(IllegalStateException.class, () -> Radar.requirePrivateDatabasePassword(false, ""));
        assertThrows(IllegalStateException.class,
                () -> Radar.requirePrivateDatabasePassword(false, "radar_demo_local"));
    }

    @Test
    void acceptsAnExplicitPrivatePasswordAndTheLocalDemoConfiguration() {
        assertDoesNotThrow(() -> Radar.requirePrivateDatabasePassword(false, "fixture-only-password"));
        assertDoesNotThrow(() -> Radar.requirePrivateDatabasePassword(true, "radar_demo_local"));
    }
}
