package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolcanoSteamPressureTests {
    @Test void dryFizzleDoesNotOpenCracksByTimeAlone() {
        var clock = new VolcanoClock(847, 53, Volcanoes.Kind.STRATO, .3, .56, false);
        long now = 403631;
        var phase = clock.phase(now);
        assertEquals(VolcanoClock.State.RESTLESS, phase.state());
        assertTrue(clock.cycle(phase.cycle()).fizzled());
        var cracks = VolcanoWarnings.cracks(clock.id(), phase.start(), phase.end() - phase.start(), 480, 32);
        assertEquals(4, VolcanoWarnings.steaming(cracks, phase.ticksIn(now)));
        assertEquals(0.0, clock.overpressure(phase.end()));
        assertEquals(0, VolcanoWarnings.steamingByPressure(cracks, phase.ticksIn(now),
                clock.overpressure(now), clock.overpressure(phase.end())));
    }

    @Test void aRisingChamberOpensOnlyTheFirstCrackEvenWhenTwoHaveReachedTheirTime() {
        var clock = new VolcanoClock(847, 4, Volcanoes.Kind.STRATO, .3, .8, true);
        long now = 96771;
        var phase = clock.phase(now);
        assertEquals(VolcanoClock.State.RESTLESS, phase.state());
        var cracks = VolcanoWarnings.cracks(clock.id(), phase.start(), phase.end() - phase.start(), 480, 32);
        assertEquals(2, VolcanoWarnings.steaming(cracks, phase.ticksIn(now)));
        assertEquals(1, VolcanoWarnings.steamingByPressure(cracks, phase.ticksIn(now),
                clock.overpressure(now), clock.overpressure(phase.end())));
    }

    @Test void invalidReadingsNeverOpenVentsAndASharedOpeningTimeStillNeedsPressure() {
        var cracks = java.util.List.of(new VolcanoWarnings.Crack(.1, 8, 10),
                new VolcanoWarnings.Crack(-.1, 4, 10), new VolcanoWarnings.Crack(.3, 3, 5));
        for(double invalid : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -1, 0}) {
            assertEquals(0, VolcanoWarnings.steamingByPressure(cracks, 100, invalid, 1));
            assertEquals(0, VolcanoWarnings.steamingByPressure(cracks, 100, 1, invalid));
        }
        assertEquals(1, VolcanoWarnings.steamingByPressure(cracks, 9, 1, 1));
        assertEquals(1, VolcanoWarnings.steamingByPressure(cracks, 10, Math.nextDown(.5), 1));
        assertEquals(2, VolcanoWarnings.steamingByPressure(cracks, 10, .5, 1));
        assertEquals(3, VolcanoWarnings.steamingByPressure(cracks, 10, .75, 1));
    }
}
