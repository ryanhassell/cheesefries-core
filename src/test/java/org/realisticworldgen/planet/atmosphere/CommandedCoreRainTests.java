package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class CommandedCoreRainTests {
    @Test void moistSmallPlanetStormDeliversLiquidAtTheObserverWithoutARegionalRainBand() {
        long seed = 847, start = 528000;
        double x = 5632.5, z = 1536.5;
        var model = new PlanetModel(seed, PlanetConfig.Size.SMALL.config());
        var surface = WeatherSampler.surfaceOf(model);
        var engine = RegionalAtmosphere.of(model, seed, 1);
        var state = engine.climatology(start, 0);
        var storm = Perturbations.command(Perturbation.Kind.STORM, start + 175, 5283, x, z, 1, 0, true);
        int wetThunder = 0;
        for (int i = 0; i < 24; i++) {
            var input = new StepInput(state.step, 100, i * 100L,
                    state.step == storm.applyStep ? List.of(storm) : List.of(), true, .33);
            var step = engine.step(state, input);
            assertFalse(step.rejected(), engine::lastRejection);
            assertTrue(step.closureError() < 1e-6);
            state = step.next();
            long tick = state.step * 100;
            assertEquals(0, Perturbations.rainBandAt(state, engine.statics().topology(), x, z, tick));
            for (var cell : state.cells) {
                assertTrue(cell.water >= 0);
                assertTrue(step.diag().coreRate(cell.id) <= .002000001);
            }
            var frame = FrameQuantizer.build(state, step.diag(), engine.statics().grid(), seed,
                    Year.phase(tick), Year.withinDay(tick - 100), 0);
            var eye = WeatherSampler.sample(frame, frame, x, 95.62, z, 94, tick, surface, new WeatherSample());
            if (eye.rainIntensity > .05 && eye.lightningPotential > .01 && eye.snowIntensity == 0) wetThunder++;
        }
        assertTrue(wetThunder >= 3, "Only trace precipitation during a commanded storm on moist, warm land");
    }

    @Test void feedTracksOnlyTheRequestedCellsAndHonoursLocalClear() {
        var topo = AtmosTestPlanets.boundedTopology();
        var state = new AtmosState(10, 100, topo.grid().count());
        var storm = Perturbations.command(Perturbation.Kind.STORM, 3, 0, 0, 0, 1, 12000, true);
        state.perturbations.add(storm);
        var cell = new ConvectiveCell();
        cell.kind = ConvectiveCell.Kind.COMMANDED;
        for (int k = 0; k < 4; k++) {
            cell.id = AtmosMath.mixId(847, Perturbations.STREAM, 3, k);
            assertEquals(k < 3 ? 1 : 0, Perturbations.stormFeed(state, 847, topo, cell, 1000));
        }
        cell.id = AtmosMath.mixId(847, Perturbations.STREAM, 3, 1);
        cell.kind = ConvectiveCell.Kind.THUNDER;
        assertEquals(0, Perturbations.stormFeed(state, 847, topo, cell, 1000));
        cell.kind = ConvectiveCell.Kind.COMMANDED;
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 4, 10, 0, 0, 1, 6000, true);
        clear.radius = 1000;
        state.perturbations.add(clear);
        state.step = 13;
        assertEquals(.5, Perturbations.stormFeed(state, 847, topo, cell, 1300));
        state.step = 16;
        assertEquals(0, Perturbations.stormFeed(state, 847, topo, cell, 1600));
        cell.x = 1500;
        assertEquals(1, Perturbations.stormFeed(state, 847, topo, cell, 1600));
        cell.x = storm.radius + 1;
        assertEquals(0, Perturbations.stormFeed(state, 847, topo, cell, 1600));
        cell.x = 0;
        state.step = storm.endStep;
        assertEquals(0, Perturbations.stormFeed(state, 847, topo, cell, state.step * 100));
    }
}
