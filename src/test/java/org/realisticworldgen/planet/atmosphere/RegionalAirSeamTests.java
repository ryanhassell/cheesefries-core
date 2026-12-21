package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RegionalAirSeamTests {
    static final int N = 16;
    static final long SUMMER = (long) (Year.SUMMER * Year.TICKS);

    static AtmosStatics plane(boolean wrapped) throws Exception {
        return RegionalWindTests.terrain(N, 8192, wrapped, true, 1, .5f, 0);
    }

    static AtmosState climate(AtmosStatics t, long tick) {
        var s = new AtmosState(tick / 100, 100, t.count());
        for (int i = 0; i < t.count(); i++) {
            double day = AtmosClimatology.tDay(t.tModel(i), t.latC(i), tick);
            s.ts[i] = (float) day;
            s.ta[i] = (float) (day - 16);
        }
        return s;
    }

    static AtmosState step(AtmosStatics t, AtmosState s, long tick, int span, int i,
                           float east, float south, float upperSouth, double speed) {
        var d = new AtmosDiagnostics(t.count());
        d.motionScale = speed;
        d.windX[i] = d.steerX[i] = east;
        d.windZ[i] = south;
        d.steerZ[i] = upperSouth;
        var out = s.copy();
        RegionalAir.advance(t, 847, tick, tick, span, s, out, d);
        return out;
    }

    @Test void polarBackgroundDoesNotCrossInEitherDirectionOrLayer() throws Exception {
        var wrap = plane(true);
        var bound = plane(false);
        for (long tick : new long[]{0, SUMMER, SUMMER + Year.TICKS / 2, Year.TICKS - 100}) {
            var air = climate(wrap, tick);
            for (int i : new int[]{4, N * (N - 1) + 4}) {
                int sign = i < N ? 1 : -1;
                for (int span : new int[]{100, 400}) for (int upper : new int[]{-1, 1}) {
                    var a = step(wrap, air, tick, span, i, 0, 9 * sign, 8 * upper, .33);
                    var b = step(bound, air, tick, span, i, 0, 9 * sign, 8 * upper, .33);
                    assertEquals(b.ts[i], a.ts[i], 1e-5);
                    assertEquals(b.ta[i], a.ta[i], 1e-5);
                }
            }
        }
    }

    @Test void hotAndColdPulsesStillCrossUsingTheirOwnTransportRates() throws Exception {
        var wrap = plane(true);
        var bound = plane(false);
        int i = 6, donor = N * (N - 1) + i;
        for (int pulse : new int[]{-7, 7}) for (double speed : new double[]{.05, .33, 1, 3}) {
            var s = climate(wrap, SUMMER);
            s.ts[donor] += pulse;
            s.ta[donor] -= pulse;
            var a = step(wrap, s, SUMMER, 100, i, 0, 8, 5, speed);
            var b = step(bound, s, SUMMER, 100, i, 0, 8, 5, speed);
            assertEquals(pulse * 40.0 / 512 * StrictMath.exp(-100.0 / 1250), a.ts[i] - b.ts[i], 1e-5);
            assertEquals(-pulse * speed * 25 / 512 * StrictMath.exp(-100.0 / 3600), a.ta[i] - b.ta[i], 1e-5);
        }
    }

    @Test void fastDiagonalAdvectionPreservesBothUpwindWeightsAtTheCorner() throws Exception {
        var t = plane(true);
        var s = climate(t, SUMMER);
        var ref = step(plane(false), s, SUMMER, 400, 0, 25, 35, 35, 1);
        s.ts[N - 1] += 6;
        s.ts[N * (N - 1)] -= 3;
        s.ta[N - 1] -= 6;
        s.ta[N * (N - 1)] += 3;
        var out = step(t, s, SUMMER, 400, 0, 25, 35, 35, 1);
        double delta = (25 * 6 - 35 * 3) / 60.0;
        assertEquals(delta * StrictMath.exp(-400.0 / 1250), out.ts[0] - ref.ts[0], 1e-5);
        assertEquals(-delta * StrictMath.exp(-400.0 / 3600), out.ta[0] - ref.ta[0], 1e-5);
    }

    @Test void interiorDonorKeepsItsFullTemperatureContrast() throws Exception {
        var t = plane(true);
        var s = climate(t, SUMMER);
        int i = 7 * N + 3;
        var base = step(t, s, SUMMER, 100, i, 0, 8, 8, 1);
        double contrast = s.ts[i - N] - s.ts[i];
        s.ts[i - N] = s.ts[i];
        s.ta[i - N] = s.ta[i];
        var flat = step(t, s, SUMMER, 100, i, 0, 8, 8, 1);
        assertEquals(contrast * 40 / 512 * StrictMath.exp(-100.0 / 1250), base.ts[i] - flat.ts[i], 1e-5);
        assertEquals(contrast * 40 / 512 * StrictMath.exp(-100.0 / 3600), base.ta[i] - flat.ta[i], 1e-5);
    }

    @Test void invalidPolarDonorFallsBackToLocalAirWithoutOffset() throws Exception {
        var wrap = plane(true);
        var s = climate(wrap, SUMMER);
        s.ts[0] = Float.NaN;
        s.ta[0] = Float.NEGATIVE_INFINITY;
        int i = N * (N - 1);
        var a = step(wrap, s, SUMMER, 100, i, 0, -9, -9, 1);
        var b = step(plane(false), s, SUMMER, 100, i, 0, -9, -9, 1);
        assertEquals(b.ts[i], a.ts[i]);
        assertEquals(b.ta[i], a.ta[i]);
    }
}
