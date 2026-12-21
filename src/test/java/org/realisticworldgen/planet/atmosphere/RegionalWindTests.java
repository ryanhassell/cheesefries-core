package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class RegionalWindTests {
    // Use the real immutable container but avoid building a complete planet.
    static AtmosStatics terrain(int n, int side, boolean wraps, boolean latitude,
                                float land, float moisture, float slope) throws Exception {
        var kind = wraps ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED;
        var grid = new AtmosGrid(1, n, (double) side / n, 1, side, kind);
        var topo = new PlaneTopology(grid, kind);
        int count = grid.count();
        var zero = new float[count];
        var l = new float[count];
        var m = new float[count];
        var sea = new float[count];
        var lat = new float[count];
        var rise = new float[count];
        Arrays.fill(l, land);
        Arrays.fill(m, moisture);
        Arrays.fill(sea, 1 - land);
        Arrays.fill(rise, slope);
        for (int i = 0; i < count; i++) lat[i] = (float) (2 * (grid.z(i) + .5) / n - 1);
        var c = AtmosStatics.class.getDeclaredConstructors()[0];
        c.setAccessible(true);
        return (AtmosStatics) c.newInstance(grid, topo, zero, m, zero, l, sea, zero, zero, zero,
                lat, zero, zero, zero, zero, zero, .05, 0, 0, 0, latitude, zero, rise, zero, 63);
    }

    private static AtmosDiagnostics sample(AtmosStatics terrain, long tick, double scale) {
        var d = new AtmosDiagnostics(terrain.count());
        d.motionScale = scale;
        RegionalWind.sample(terrain, 847, tick, 9000, null, d);
        return d;
    }

    @Test void motionMovesFrontWithoutRescalingPhysicalWindOrTouchingOtherFields() throws Exception {
        var t = terrain(64, 65536, true, false, 1, .5f, 0);
        var a = sample(t, 24000, 1);
        var b = sample(t, 48000, .5);
        assertArrayEquals(a.frontal, b.frontal);
        assertArrayEquals(a.windX, b.windX);
        assertArrayEquals(a.steerZ, b.steerZ);
        assertArrayEquals(a.pPrime, b.pPrime);
        assertFalse(Arrays.equals(a.frontal, sample(t, 48000, 1).frontal));
        Arrays.fill(b.precip, .5f);
        Arrays.fill(b.cloudLow, .25f);
        var prior = new AtmosState(5, 100, t.count());
        Arrays.fill(prior.ts, Float.NaN);
        RegionalWind.sample(t, 847, 48000, 9000, prior, b);
        assertArrayEquals(a.windZ, b.windZ);
        assertArrayEquals(a.steerX, b.steerX);
        assertEquals(.5, b.motionScale);
        for (int i = 0; i < t.count(); i++) {
            assertEquals(.5f, b.precip[i]);
            assertEquals(.25f, b.cloudLow[i]);
            assertTrue(Float.isNaN(prior.ts[i]));
        }
    }

    @Test void wrappedEdgesAndYearBoundaryStayContinuous() throws Exception {
        int n = 128;
        var t = terrain(n, 16384, true, true, 1, .6f, 0);
        for (long tick : new long[]{-1, Year.TICKS - 1, Long.MAX_VALUE - 1, Long.MIN_VALUE}) {
            var a = sample(t, tick, 3);
            var b = sample(t, tick + 1, 3);
            for (int i = 0; i < n; i++) {
                for (float[] field : new float[][]{a.frontal, a.windX, a.windZ, a.steerX, a.steerZ, a.pPrime}) {
                    double limit = field == a.frontal ? .25 : 2.0;
                    assertEquals(field[i], field[n * (n - 1) + i], limit);
                    assertEquals(field[i * n], field[i * n + n - 1], limit);
                }
            }
            for (int i = 0; i < t.count(); i++) {
                assertEquals(a.frontal[i], b.frontal[i], .005);
                assertEquals(a.pPrime[i], b.pPrime[i], .03);
                assertEquals(a.windZ[i], b.windZ[i], .02);
            }
        }
    }

    @Test void terrainDeflectsSurfaceFlowAndTheSunReversesSlopeBreezes() throws Exception {
        var flat = terrain(32, 16384, false, true, 1, .8f, 0);
        var mountain = terrain(32, 16384, false, true, 1, .8f, .08f);
        var ocean = terrain(32, 16384, false, true, 0, .8f, 0);
        var a = sample(flat, 8000, 1);
        var b = sample(mountain, 8000, 1);
        var c = sample(ocean, 8000, 1);
        var night = new AtmosDiagnostics(flat.count());
        RegionalWind.sample(mountain, 847, 8000, 21000, null, night);
        assertArrayEquals(a.steerX, b.steerX);
        assertArrayEquals(a.windZ, b.windZ);
        double ridge = 0, plain = 0, open = 0;
        for (int i = 0; i < flat.count(); i++) {
            assertTrue(b.windX[i] > night.windX[i]);
            ridge += Math.abs(b.windX[i]);
            plain += Math.abs(a.windX[i]);
            open += Math.abs(c.windX[i]);
        }
        assertTrue(ridge < plain && plain < open);
    }

    @Test void frontsMoveWithSteeringAndSeedsDoNotReplayTheSameWeather() throws Exception {
        var t = terrain(64, 65536, true, true, .5f, .4f, 0);
        var now = sample(t, 0, 1);
        // At 10 m/s and 20 ticks/s the dominant wave moves one 1024-block cell.
        var next = sample(t, 2048, 1);
        var other = new AtmosDiagnostics(t.count());
        RegionalWind.sample(t, 848, 0, 9000, null, other);
        assertFalse(Arrays.equals(now.frontal, other.frontal));
        assertFalse(Arrays.equals(now.windX, other.windX));
        double shifted = 0, stationary = 0, reverse = 0;
        for (int i = 0; i < t.count(); i++) {
            int x = t.grid().x(i), z = t.grid().z(i);
            float f = now.frontal[i];
            shifted += Math.abs(f - next.frontal[t.topology().cellOrMinusOne(x + 1, z)]);
            stationary += Math.abs(f - next.frontal[i]);
            reverse += Math.abs(f - next.frontal[t.topology().cellOrMinusOne(x - 1, z)]);
        }
        assertTrue(shifted < stationary * .5 && stationary < reverse);
    }

    @Test void movingFrontBandsAreSparseAndFrameSafe() throws Exception {
        var t = terrain(64, 65536, true, true, .7f, .5f, .01f);
        var d = new AtmosDiagnostics(t.count());
        d.motionScale = .33;
        long active = 0, total = 0, strong = 0;
        float peak = 0;
        for (int step = 0; step < 64; step++) {
            long tick = step * Year.TICKS / 64;
            RegionalWind.sample(t, 847, tick, tick, null, d);
            for (int i = 0; i < d.count; i++) {
                assertTrue(Math.abs(d.windX[i]) < 45 && Math.abs(d.windZ[i]) < 45);
                assertTrue(Math.abs(d.steerX[i]) < 45 && Math.abs(d.steerZ[i]) < 45);
                assertTrue(Math.abs(d.pPrime[i]) < 31.75);
                float f = d.frontal[i];
                assertTrue(f >= 0 && f <= 1);
                if (f > 0) active++;
                if (f >= .5) strong++;
                total++;
                peak = Math.max(f, peak);
            }
        }
        assertTrue(active > .08 * total && active < .25 * total);
        assertTrue(strong > .02 * total && strong < .15 * total);
        assertTrue(peak > .9);
        System.out.printf("Front sample count %d, positive %.3f%%, >=0.5 %.3f%%, peak %.4f%n",
                total, 100.0 * active / total, 100.0 * strong / total, peak);
    }

    @Test void pressureOverOpenWaterDoesNotRepeatInBelts() throws Exception {
        // Check the dominant east-west mode relative to *all* pressure
        // variance. A repeated trough placed half the power in one frequency.
        int n=128;
        var t=terrain(n,131072,true,false,0,.7f,0);
        for(long tick:new long[]{0,20500,144000}) {
            var d=sample(t,tick,1);
            double total=0, peak=0;
            for(int z=0;z<n;z++) {
                double mean=0;
                for(int x=0;x<n;x++) mean+=d.pPrime[z*n+x]/n;
                for(int x=0;x<n;x++) total+=Math.pow(d.pPrime[z*n+x]-mean,2);
            }
            // A single hemispheric high or low is desirable. Check repeated waves only.
            for(int k=2;k<n/2;k++) {
                double mode=0;
                for(int z=0;z<n;z++) {
                    double a=0,b=0;
                    for(int x=0;x<n;x++) {
                        double phase=2*Math.PI*k*x/n;
                        a+=Math.cos(phase)*d.pPrime[z*n+x];
                        b+=Math.sin(phase)*d.pPrime[z*n+x];
                    }
                    mode+=2*(a*a+b*b)/n;
                }
                peak=Math.max(peak,mode);
            }
            assertTrue(total>n*n && peak < .36*total, "Dominant wave fraction "+peak/total);
        }
    }
}
