package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegionalSkyTests {
    private final AtmosState s = new AtmosState(1, 100, 1);
    private final AtmosDiagnostics d = new AtmosDiagnostics(1);
    private final double[] rain = new double[1], drizzle = new double[1];

    private void run(double rh, double front, double annual, double mountain, double rise,
                     double sun, double summer, double patch, int span) {
        d.rh[0] = (float) rh;
        d.frontal[0] = (float) front;
        double before = (double) s.c[0] + s.q[0];
        RegionalSky.column(0, span, s, d, rain, drizzle, annual, 0, mountain, rise, sun, summer, patch);
        assertEquals(before - ((double) s.c[0] + s.q[0]), rain[0], 1e-12);
        assertTrue(s.c[0] >= 0 && s.q[0] >= 0 && drizzle[0] >= 0 && drizzle[0] <= rain[0]);
        assertTrue(d.cloudLow[0] >= 0 && d.cloudLow[0] <= 1);
        assertTrue(d.cloudMid[0] >= 0 && d.cloudMid[0] <= 1);
        assertTrue(d.cloudHigh[0] >= 0 && d.cloudHigh[0] <= 1);
    }

    @Test void stableDayAndFogNeverLeakRainOrOldFlags() {
        s.q[0] = 30;
        s.ts[0] = 16;
        s.c[0] = .35f;
        run(1, 0, 1150, 0, 0, 0, 1, .67, 100);
        assertTrue(d.fog[0]);
        assertEquals(0, rain[0]);
        run(.68, 0, 1150, 0, 0, 1, 1, .67, 100);
        assertFalse(d.fog[0]);
        assertEquals(AtmosMicrophysics.LowType.CUMULUS, d.lowType[0]);
        assertTrue(d.cloudLow[0] > .08 && d.cloudLow[0] <= .34);
        float summer = d.cloudLow[0];
        run(.68, 0, 1150, 0, 0, 1, -1, .67, 100);
        assertTrue(d.cloudLow[0] < summer);
        run(.19, 0, 20, 0, 0, 1, 1, .67, 100);
        assertEquals(AtmosMicrophysics.LowType.NONE, d.lowType[0]);
        assertEquals(0, rain[0]);
    }

    @Test void frontSpendsCloudFirstAndResetsOnDryBed() {
        s.ts[0] = 14;
        s.q[0] = 36;
        s.c[0] = 1;
        s.lnK[0] = 3;
        run(.98, .93, 1500, 0, 0, 1, 0, 1, 100);
        assertEquals(3.6, rain[0], 2e-6);
        assertEquals(0, s.c[0]);
        assertEquals(0, drizzle[0]);
        assertTrue(d.cloudLow[0] > .85);
        assertEquals(3, s.lnK[0]);
        run(.98, .93, 20, 0, 0, 1, 0, 1, 100);
        assertEquals(0, rain[0]);
        assertEquals(0, drizzle[0]);
        s.q[0] = 0;
        run(.98, .93, 1500, 0, 0, 1, 0, 1, 100);
        assertEquals(0, rain[0]);
    }

    @Test void drizzleIsIncludedAndSpanScalesFallout() {
        s.ts[0] = 12;
        s.c[0] = 5;
        run(.86, .54, 1600, 0, 0, .5, 0, .66, 100);
        double amount = rain[0];
        assertTrue(drizzle[0] > 0 && amount > 0);
        assertEquals(0, s.q[0]);
        s.c[0] = 5;
        run(.86, .54, 1600, 0, 0, .5, 0, .66, 400);
        assertEquals(4 * amount, rain[0], 2e-6);
    }

    @Test void windwardSnowAndWarmNoseAreDifferent() {
        s.q[0] = 6;
        s.ts[0] = -8;
        s.ta[0] = -23;
        run(.95, 0, 90, 1, .9, .5, -1, .6, 100);
        assertTrue(rain[0] > 0);
        assertFalse(d.freezing[0]);
        assertTrue(s.q[0] >= 5.33);
        s.ts[0] = -1;
        s.ta[0] = -9;
        run(.95, .93, 1000, 1, 0, .5, -1, .6, 100);
        assertTrue(d.freezing[0]);
        s.ts[0] = 2;
        run(.95, 0, 1000, 1, -.9, .5, -1, .6, 100);
        assertFalse(d.freezing[0]);
        assertEquals(0, rain[0]);
    }
}
