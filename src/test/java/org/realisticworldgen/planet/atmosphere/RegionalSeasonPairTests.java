package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class RegionalSeasonPairTests {
    private record Reading(float target, float air, float upper) {}

    // Isolate the seasonal clock from the sun, holding terrain and all atmospheric forcing equal.
    private static Reading[] settle(long date, long sun, float land) throws Exception {
        var t = RegionalWindTests.terrain(8, 8192, false, true, land, .5f, 0);
        var d = new AtmosDiagnostics(t.count());
        var a = new AtmosState(0, 100, t.count());
        var b = new AtmosState(0, 100, t.count());
        Arrays.fill(a.ts, 10f);
        Arrays.fill(a.ta, -6f);
        Arrays.fill(a.sst, 11.5f);
        for (int k = 0; k < 240; k++) {
            RegionalAir.advance(t, 847, date, sun, 100, a, b, d);
            var old = a;
            a = b;
            b = old;
        }
        var out = new Reading[8];
        for (int row = 0; row < 8; row++) {
            int i = t.grid().index(0, 4, row);
            out[row] = new Reading(d.tDay[i], a.ts[i], a.ta[i]);
        }
        return out;
    }

    @Test void mirroredLatitudesExchangeSeasonAndPrecipitationPhase() throws Exception {
        var summer = settle((long) (Year.SUMMER * Year.TICKS), 21000, 1);
        var winter = settle((long) (Year.WINTER * Year.TICKS), 21000, 1);
        for (int z = 4; z < 8; z++) {
            assertEquals(summer[z].target, winter[7-z].target, .001);
            assertEquals(winter[z].target, summer[7-z].target, .001);
            assertTrue(summer[z].air > winter[z].air);
            assertTrue(summer[7-z].air < winter[7-z].air);
        }
        assertTrue(summer[6].target - winter[6].target > summer[4].target - winter[4].target);
        for (var cold : new Reading[]{winter[6], summer[1]})
            assertEquals(0, AtmosColumn.liquidFraction(cold.upper, cold.air), .001);
        for (var warm : new Reading[]{summer[6], winter[1]})
            assertEquals(1, AtmosColumn.liquidFraction(warm.upper, warm.air), .001);
    }

    @Test void afternoonWarmsBothHemispheresMoreOverLandThanWater() throws Exception {
        long date = (long) (Year.SPRING * Year.TICKS);
        var landDay = settle(date, 9000, 1);
        var landNight = settle(date, 21000, 1);
        var seaDay = settle(date, 9000, 0);
        var seaNight = settle(date, 21000, 0);
        for (int z : new int[]{1, 6}) {
            assertEquals(landDay[z].target, landNight[z].target, .001);
            double sea = seaDay[z].air - seaNight[z].air;
            assertTrue(sea > 0);
            assertTrue(landDay[z].air - landNight[z].air > sea);
        }
    }
}
