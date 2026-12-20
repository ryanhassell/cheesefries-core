package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.List;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

/** Opt-in checkpoint benchmark. One stepper, one worker, no world or save files. */
final class WeatherSaveCost {
    public static void main(String[] args) {
        var size = PlanetConfig.Size.valueOf(args[0]);
        long seed = 847;
        AtmosMotion.setPercent(33);
        var model = new PlanetModel(seed, size.config());
        var stepper = AtmosphereStepper.of(model, seed, 1);
        var state = stepper.climatology(0, 0);
        for (int k = 0; k < 31; k++) state = WeatherStepCost.advance(stepper, state).next();
        var input = new StepInput(state.step, 100, state.step * 100, List.of(), true, AtmosMotion.scale());
        var write = new WeatherStepCost(3);
        var read = new WeatherStepCost(3);
        var live = stepper.ledger();
        int sizeBytes = 0;
        for (int k = 0; k < 4; k++) {
            if (k > 0) write.start();
            var payload = AtmosCodec.encode(state, input, live, List.of(), AtmosCodec.ServiceCounters.fresh(), seed);
            if (k > 0) write.stop();
            sizeBytes = payload.length;
            if (k > 0) read.start();
            var result = AtmosCodec.decode(payload, seed);
            if (!result.ok()) throw new AssertionError(result);
            var restored = PrecipitationLedger.of(stepper.statics(), model, state.step * 100);
            String failure = result.parts().restoreLedger(restored);
            if (k > 0) read.stop();
            if (failure != null || live.ledgerTick() != restored.ledgerTick()
                    || live.store().retainedBytes() != restored.store().retainedBytes()
                    || !Arrays.equals(state.digest(), result.parts().state().digest())) throw new AssertionError(failure);
        }
        System.out.printf("%s cells=%d tick=%d retained=%d packed=%d%n", size, state.count(), live.ledgerTick(),
                live.store().retainedBytes(), sizeBytes);
        System.out.print("encode ");
        write.print();
        System.out.print("decode+ledger ");
        read.print();
    }
}
