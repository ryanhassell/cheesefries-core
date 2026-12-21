package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class RegionalStormOutflowTests {
    private static final double WATER = 124436.019741;

    private static ConvectiveCell departing(double x, double z) {
        var cell = new ConvectiveCell();
        cell.id = 42;
        cell.x = x;
        cell.z = z;
        cell.kind = ConvectiveCell.Kind.THUNDER;
        cell.stage = ConvectiveCell.Stage.DISSIPATING;
        cell.age = 15900;
        cell.life = 16000;
        cell.rTarget = 1380;
        cell.water = cell.peakWater = WATER;
        return cell;
    }

    @Test void expiredReservoirOnlyReachesAnActualReceivingColumn() {
        for (var terrain : List.of(AtmosTestPlanets.boundedStatics(), AtmosTestPlanets.wrappedStatics())) {
            var grid = terrain.grid();
            double edge = grid.side() / 2.0;
            for (double distance : new double[] {-edge - 1, -edge, edge - 1, edge, edge + 3716,
                    edge + AtmosGrid.HALO_BLOCKS + 1}) {
                for (int span : new int[] {100, 400}) {
                    checkExpiry(terrain, span, distance, 256);
                    checkExpiry(terrain, span, 256, distance);
                }
            }
        }
    }

    private static void checkExpiry(AtmosStatics terrain, int span, double x, double z) {
        var grid = terrain.grid();
        double edge = grid.side() / 2.0;
        var state = new AtmosState(159, 100, terrain.count());
        Arrays.fill(state.h, .07f);
        var cell = departing(x, z);
        state.cells.add(cell);
        var air = new AtmosDiagnostics(terrain.count());
        float[] expected = state.h.clone();
        boolean outside = grid.topology() == PlanetConfig.Topology.BOUNDED
                && (x < -edge || x >= edge || z < -edge || z >= edge);
        double rounding = 0;
        if (!outside) {
            int ix = Math.floorMod((int) Math.floor((x + edge) / grid.cellWidth()), grid.n());
            int iz = Math.floorMod((int) Math.floor((z + edge) / grid.cellWidth()), grid.n());
            int idx = grid.index(0, ix, iz);
            expected[idx] += (float) (WATER / grid.areaBlocks2());
            rounding = ((double) expected[idx] - state.h[idx]) * grid.areaBlocks2() - WATER;
        }
        new RegionalStorms().advance(terrain, 847,
                new StepInput(159, span, 15900, List.of(), false, 1),
                state, air, new ArrayList<>());
        assertTrue(state.cells.isEmpty());
        assertEquals(1, air.cells.removed);
        assertEquals(outside ? WATER : 0, air.cells.outflow);
        assertEquals(outside ? 0 : WATER, air.cells.remainder);
        assertEquals(rounding, air.cells.rounding);
        assertArrayEquals(expected, state.h);
    }

    @Test void stormOutsideTheMapExpiresOnceAfterRestoreWithoutCreatingEdgeCloud() {
        var model = AtmosTestPlanets.bounded();
        var live = RegionalAtmosphere.of(model, 847, 1);
        var resumed = RegionalAtmosphere.of(model, 847, 1);
        var clear = RegionalAtmosphere.of(model, 847, 1);
        var state = live.climatology(15900, 15900);
        var reference = state.copy();
        state.cells.add(departing(7812, 3840));
        for (var engine : List.of(live, resumed, clear)) {
            engine.useLedger(PrecipitationLedger.of(engine.statics(), model, 15900));
        }
        var saved = AtmosCodec.encode(state, new StepInput(159, 100, 15900, List.of()), live.ledger(),
                List.of(), AtmosCodec.ServiceCounters.fresh(), 847);
        var parts = AtmosCodec.decode(saved, 847).parts();
        assertNotNull(parts);
        assertNull(parts.restoreLedger(resumed.ledger()));
        var restored = parts.state();
        for (int j = 0; j < 3; j++) {
            var input = new StepInput(state.step, 100, state.step * 100, List.of(), false, 1);
            var a = live.step(state, input);
            var b = resumed.step(restored, input);
            var c = clear.step(reference, input);
            assertFalse(a.rejected() || b.rejected() || c.rejected());
            state = a.next();
            restored = b.next();
            reference = c.next();
            assertEquals(j == 0 ? -WATER : 0, live.budget().get(WaterBudget.Term.BOUNDARY_FLUX), 0.0);
            assertArrayEquals(state.digest(), restored.digest());
            assertArrayEquals(reference.digest(), state.digest());
            assertArrayEquals(c.diag().cloudHigh, a.diag().cloudHigh);
            assertArrayEquals(c.diag().cloudHigh, b.diag().cloudHigh);
        }
    }
}
