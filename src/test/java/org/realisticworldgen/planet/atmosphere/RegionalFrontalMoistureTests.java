package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class RegionalFrontalMoistureTests {
    private record Fallout(double liquid, double solid) {}

    // Reflect both winds and move the calendar half a year. Hold the front and cloud
    // texture fixed so any difference in fallout comes from the air entering the front.
    private static Fallout front(AtmosStatics t, int side, double phase, int span) {
        int site = t.grid().index(0, 4, side > 0 ? 6 : 1);
        var air = new AtmosState(0, span, t.count());
        Arrays.fill(air.ts, 10);
        Arrays.fill(air.ta, -6);
        Arrays.fill(air.q, 8);
        Arrays.fill(air.sst, 11.5f);
        var next = air.copy();
        var d = new AtmosDiagnostics(t.count());
        d.motionScale = .33;
        Arrays.fill(d.frontal, .75f);
        Arrays.fill(d.pPrime, -4);
        Arrays.fill(d.windZ, side * 1.25f);
        Arrays.fill(d.steerZ, side * 5);
        double[] mm = new double[t.count()], drizzle = new double[t.count()];
        double liquid = 0, solid = 0;
        for (int dt = -7200; dt < 7200; dt += span) {
            long date = (long) (phase * Year.TICKS) + dt;
            long sun = 13200 + dt;
            RegionalAir.advance(t, 847, date, sun, span, air, next, d);
            double season = StrictMath.cos(2 * Math.PI * (date / (double) Year.TICKS - Year.SUMMER));
            for (int i = 0; i < t.count(); i++) {
                RegionalSky.column(i, span, next, d, mm, drizzle, 900, 0, 0, 0, AtmosClimatology.sun(sun),
                        season * Math.clamp(t.latC(i) * 3, -1, 1), .75);
            }
            if (dt >= 0) {
                double fraction = AtmosColumn.liquidFraction(next.ta[site], next.ts[site]);
                liquid += mm[site] * fraction;
                solid += mm[site] * (1 - fraction);
            }
            var old = air;
            air = next;
            next = old;
        }
        return new Fallout(liquid, solid);
    }

    @Test void polewardFrontBringsSummerRainAndWinterSnowOnBothSides() throws Exception {
        var t = RegionalWindTests.terrain(8, 8192, false, true, 1, .2f, 0);
        for (int span : new int[]{100, 400}) {
            var summer = front(t, 1, Year.SUMMER, span);
            var winter = front(t, 1, Year.WINTER, span);
            assertTrue(summer.liquid > 0 && summer.solid == 0);
            assertTrue(winter.solid > 0 && winter.liquid == 0);
            var oppositeWinter = front(t, -1, Year.SUMMER, span);
            var oppositeSummer = front(t, -1, Year.WINTER, span);
            assertEquals(summer.liquid, oppositeSummer.liquid, 1e-5);
            assertEquals(0, oppositeSummer.solid);
            assertEquals(winter.solid, oppositeWinter.solid, 1e-5);
            assertEquals(0, oppositeWinter.liquid);
        }
    }

    private static float humidity(AtmosStatics t, int row, float wind, float pressure) {
        var d = new AtmosDiagnostics(t.count());
        Arrays.fill(d.steerZ, wind);
        Arrays.fill(d.pPrime, pressure);
        var air = new AtmosState(0, 100, t.count());
        RegionalAir.advance(t, 847, 0, 6000, 100, air, air.copy(), d);
        return d.rh[t.grid().index(0, 4, row)];
    }

    @Test void equatorHasNoPreferredWindDirectionAndStillRespondsToPressure() throws Exception {
        var t = RegionalWindTests.terrain(9, 9216, false, true, 1, .2f, 0);
        assertEquals(0, t.latC(t.grid().index(0, 4, 4)));
        assertEquals(humidity(t, 4, 5, -4), humidity(t, 4, -5, -4));
        assertTrue(humidity(t, 4, 5, -4) > humidity(t, 4, 5, 4));
        assertTrue(humidity(t, 3, -5, 0) > humidity(t, 3, 5, 0));
        assertTrue(humidity(t, 5, 5, 0) > humidity(t, 5, -5, 0));
    }
}
