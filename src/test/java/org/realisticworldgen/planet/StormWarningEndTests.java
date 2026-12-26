package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.StormWarningPolicy.*;

class StormWarningEndTests {
    @Test void currentTouchdownOnlyDefersAnOtherwiseDueClear() {
        var watch = new PlayerState();
        assertEquals(Action.NONE, decide(watch, true, null, 0, true).action());
        assertFalse(watch.active());
        var approaching = assess(KIND_TORNADO, 39, 2.842, 20.629, 1.1660068, -.227365);
        assertTrue(decide(watch, true, approaching, 20, true).chime());
        for (int tick = 40; tick <= 260; tick += 20) {
            assertEquals(Action.NONE, decide(watch, true, null, tick, tick >= 240).action());
            assertTrue(watch.active());
        }
        var end = decide(watch, true, null, 280, false);
        assertEquals(Action.CLEAR, end.action());
        assertFalse(end.chime());
        assertEquals("message.realistic_worldgen.storm_warning.clear", end.message().template().key);
        assertEquals("Storm warning ended. Check local conditions.", end.message().english());
        assertEquals(Action.NONE, decide(watch, true, null, 300, false).action());
    }

    @Test void contactDoesNotBlockHandoverBypassCooldownOrSurviveDisable() {
        var watch = new PlayerState();
        var approaching = assess(KIND_BAND_TORNADO, 50, -10, 0, 2, 0);
        var receding = assess(KIND_CYCLONE, 36, 9000, 0, 1, 0);
        assertTrue(decide(watch, true, approaching, 0).chime());
        assertEquals(Action.NONE, decide(watch, true, receding, 80, true).action());
        var update = decide(watch, true, receding, 100, true);
        assertEquals(Action.ISSUE, update.action());
        assertFalse(update.chime());
        assertEquals(Action.NONE, decide(watch, false, null, 120, true).action());
        assertFalse(watch.active());
        assertEquals(Action.NONE, decide(watch, true, null, 400, true).action());
    }
}
