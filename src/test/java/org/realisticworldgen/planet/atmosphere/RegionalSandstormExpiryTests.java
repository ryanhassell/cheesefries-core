package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class RegionalSandstormExpiryTests {
    @Test void dryOutflowCannotBecomeAThunderstormAfterExpiryOrReload() {
        var model = new PlanetModel(847, new PlanetConfig(8192, 128, 32, .70, 1, .45, 63,
                PlanetConfig.Topology.BOUNDED, true));
        for (int span : new int[] {100, 400}) {
            var engine = RegionalAtmosphere.of(model, 847, 1);
            var state = engine.climatology(6000, 6000);
            var sand = Perturbations.command(Perturbation.Kind.SANDSTORM, 20, state.step,
                    -3100, 3800, 1, 1100, true);
            var storm = Perturbations.command(Perturbation.Kind.STORM, 21, state.step,
                    256, 256, 1, 12000, true);
            long dryId = 0;
            while (state.step < sand.endStep) {
                var commands = state.step == sand.applyStep ? List.of(sand, storm) : List.<Perturbation>of();
                var result = engine.step(state, new StepInput(state.step, span, state.step * 100, commands, false, .33));
                assertFalse(result.rejected(), engine.lastRejection());
                state = result.next();
                dryId = Perturbations.spawnedCellId(state, 847, sand.id);
                assertNotEquals(0, dryId);
                assertEquals(0, result.diag().coreRate(dryId));
            }
            // 400-tick catch-up strides over the 1100-tick end. Save before the next forecast.
            var input = new StepInput(state.step, span, state.step * 100, List.of(), false, .33);
            var bytes = AtmosCodec.encode(state, input, engine.ledger(), List.of(), AtmosCodec.ServiceCounters.fresh(), 49);
            assertNotNull(bytes);
            var decoded = AtmosCodec.decode(bytes, 49);
            assertTrue(decoded.ok(), decoded.detail());
            var resumed = RegionalAtmosphere.of(model, 847, 1);
            var ledger = PrecipitationLedger.of(resumed.statics(), model, state.step * 100);
            assertNull(decoded.parts().restoreLedger(ledger));
            resumed.useLedger(ledger);
            var live = engine.step(state, input);
            var replay = resumed.step(decoded.parts().state(), input);
            assertFalse(live.rejected(), engine.lastRejection());
            assertFalse(replay.rejected(), resumed.lastRejection());
            assertArrayEquals(live.next().digest(), replay.next().digest());
            assertEquals(0, Perturbations.spawnedCellId(replay.next(), 847, sand.id));
            assertEquals(0, replay.diag().coreRate(dryId));
            long wetId = Perturbations.spawnedCellId(replay.next(), 847, storm.id);
            assertNotEquals(0, wetId);
            assertTrue(replay.diag().coreRate(wetId) > 0);
        }
    }
}
