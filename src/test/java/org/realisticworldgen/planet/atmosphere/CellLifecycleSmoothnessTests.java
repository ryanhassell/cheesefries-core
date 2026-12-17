package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Surface rain sampled at the moving centre of a storm shaft, before the climate controller. */
class CellLifecycleSmoothnessTests {
    @Test
    void theFirstShowerBuildsOverSeveralFramesWithoutLosingWater() {
        for (int cape : new int[] {600, 1200, 2000, 3200}) {
            for (long life : new long[] {AtmosCells.LIFE_MIN, 14052, AtmosCells.LIFE_MAX}) {
                CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, cape, 25, 8, 3);
                long id = 42;
                w.add(id, 0, 0).life = life;
                double last = 0, first = 0, peak = 0, worst = 0;
                int wet = 0;
                int span = AtmosState.STEP_TICKS;
                while (w.step * span < 0.24 * life) {
                    assertTrue(Math.abs(w.step()) < 1e-10);
                    w.restore();
                    double rate = 0;
                    for (PrecipStamp stamp : w.stamps) {
                        if (stamp.cellId() == id) {
                            rate += stamp.volume() / (CellShape.A_EFF_FACTOR * stamp.r() * stamp.r() * span);
                        }
                    }
                    if (rate > 0) {
                        if (++wet == 1) first = rate;
                        peak = Math.max(peak, rate);
                    }
                    // Linear rate interpolation and the exponential intensity response are steepest
                    // at the lower endpoint. Check one tick there for every frame interval.
                    double low = Math.min(rate, last);
                    double step = Math.abs(rate - last);
                    worst = Math.max(worst, Math.exp(-low / WeatherSampler.P0)
                            - Math.exp(-(low + step / span) / WeatherSampler.P0));
                    last = rate;
                }
                String scenario = "CAPE " + cape + ", life " + life;
                assertTrue(wet >= 4 && peak > 0.005, scenario + " must produce sustained rain");
                assertTrue(first < 0.004, scenario + " first rainfall " + first);
                assertTrue(worst <= 0.004, scenario + " intensity change per tick " + worst);
            }
        }
    }
}
