package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EruptionBeatDurationTests {
    @Test void joiningDuringTheFortyFirstDayStillFindsTheNextFountain() {
        // Edifice 7, override starting at tick 24000. Burst indices start at zero.
        var burst = new EruptionBeat.Burst(400, 990023, false);
        assertEquals(burst, EruptionBeat.atOrAfter(7, 24000, 990022));
        assertEquals(burst, EruptionBeat.latestAtOrBefore(7, 24000, 990027));
        assertEquals(399, EruptionBeat.latestAtOrBefore(7, 24000, 990022).index());
    }

    @Test void bothSearchesAgreeWithTheGapSeriesThroughoutAllowedOverrides() {
        for (int id : new int[]{0, 7, 31}) {
            long start = 123456 + id, end = start + 60 * VolcanoClock.DAY;
            long t = start;
            EruptionBeat.Burst previous = null;
            for (int i = 0; ; i++) {
                t += EruptionBeat.gap(id, start, i);
                if (t >= end) break;
                var expected = new EruptionBeat.Burst(i, t, EruptionBeat.vulcanian(id, start, i));
                assertEquals(previous, EruptionBeat.latestAtOrBefore(id, start, t - 1));
                assertEquals(expected, EruptionBeat.latestAtOrBefore(id, start, t));
                assertEquals(expected, EruptionBeat.atOrAfter(id, start, t));
                assertEquals(expected, EruptionBeat.atOrAfter(id, start, t - 1));
                previous = expected;
            }
            assertEquals(previous, EruptionBeat.latestAtOrBefore(id, start, end - 1));
        }
    }

    @Test void searchRemainsBoundedOutsideAnEruption() {
        assertNull(EruptionBeat.latestAtOrBefore(0, 0, -1));
        assertNull(EruptionBeat.atOrAfter(0, 0, Long.MAX_VALUE));
        assertEquals(EruptionBeat.MAX_BURSTS - 1, EruptionBeat.latestAtOrBefore(0, 0, Long.MAX_VALUE).index());
    }
}
