package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodPrecisionTests {
    // Rain-fed SMALL 847 fixture, CF-0. Positive lags exercise split integration steps.
    static final long RIVER = -5539381330978508097L;
    static final long LAST = Long.MAX_VALUE - Long.MAX_VALUE % CaveRiverFloodJournal.SAMPLE_TICKS;
    static final CaveRiverFloodForcing.Source SOURCE = new CaveRiverFloodForcing.Source(
            22459, 931.4922894088085, 302.14422607421875, -0.20506572723388672, false);

    static CaveRiverFloodRouting.Reach reach(int lag) {
        var control = new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,
                3850, 121, -2547, RIVER, false, List.of(1, 7, 12, 16));
        return new CaveRiverFloodRouting.Reach(-6850430163273445072L, RIVER, SOURCE.headCell(),
                200.00000000000114, 281.0000000000017, 7.378539085388184, lag, List.of(459, 493, 463), control);
    }

    static CaveRiverFloodJournal.Journal pulse(long start) {
        return new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(start, start + 40, 0),
                new CaveRiverFloodJournal.Run(start + 40, start + 80, 1000),
                new CaveRiverFloodJournal.Run(start + 80, start + 160, 0)));
    }

    @Test void shiftingARecordedStormByWholeServiceIntervalsPreservesEveryFlux() {
        for (int lag : new int[]{0, 1, 17, 39}) {
            var reach = reach(lag);
            var control = CaveRiverFloodState.advance(reach, SOURCE, pulse(0), CaveRiverFloodState.emptyAt(40), 160);
            assertTrue(control.state().storage() > 0);
            long start = LAST - 160;
            var journal = pulse(start);
            var initial = CaveRiverFloodState.emptyAt(start + 40);
            var shifted = CaveRiverFloodState.advance(reach, SOURCE, journal, initial, LAST);
            assertEquals(control.result(), shifted.result(), "lag " + lag);
            var first = CaveRiverFloodState.advance(reach, SOURCE, journal, initial, start + 80);
            var restored = new CaveRiverFloodState.ReachState(first.state().storage(), first.state().lastAdvancedTick());
            var next = CaveRiverFloodState.advance(reach, SOURCE, journal, restored, LAST);
            assertEquals(shifted.state(), next.state());
            assertEquals(shifted.result().inflow(), first.result().inflow() + next.result().inflow(), 1e-14);
        }
    }

    @Test void reloadingOneTickAfterArrivalDoesNotDiscardTheFirstWetTick() {
        var reach = reach(39);
        long start = (1L << 52) - (1L << 52) % 40;
        var journal = pulse(start);
        var initial = CaveRiverFloodState.emptyAt(start + 40);
        var whole = CaveRiverFloodState.advance(reach, SOURCE, journal, initial, start + 160);
        var first = CaveRiverFloodState.advance(reach, SOURCE, journal, initial, start + 80);
        assertTrue(first.state().storage() > 0);
        var restored = new CaveRiverFloodState.ReachState(first.state().storage(), start + 80);
        assertEquals(whole.state(), CaveRiverFloodState.advance(reach, SOURCE, journal, restored, start + 160).state());
    }

    @Test void delayedOneTickPulseIncludesArrivalAndExcludesDeparture() {
        var r = reach(17);
        var empty = new CaveRiverFloodRouting.State(0);
        double base = r.discharge() * CaveRiverFloodRouting.VOLUME_PER_PROXY_TICK;
        for (long start : new long[]{0, LAST - 40}) {
            var result = CaveRiverFloodRouting.advance(r, empty, start, start + 40, start, start + 1, 1);
            assertEquals(41 * base, result.inflow(), 1e-14);
            assertEquals(0, result.balanceError(), 1e-14);
        }
    }

    @Test void ongoingRainReachesTheFinalRepresentableTick() {
        var r = reach(0);
        var empty = new CaveRiverFloodRouting.State(0);
        var result = CaveRiverFloodRouting.advance(r, empty, LAST, Long.MAX_VALUE, LAST, -1, 1);
        assertEquals((Long.MAX_VALUE - LAST) * 2 * r.discharge() * CaveRiverFloodRouting.VOLUME_PER_PROXY_TICK,
                result.inflow(), 1e-14);
        assertTrue(result.storage() > 0);
    }
}
