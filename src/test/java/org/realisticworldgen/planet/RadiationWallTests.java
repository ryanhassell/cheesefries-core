package org.realisticworldgen.planet;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RadiationWallTests {
    private static Deposit lode(double x, double angle) {
        return new Deposit(Deposits.Type.GRANITE_URANIUM, 17, x, 0, 64, 2, 4, 1, angle,
                1, 0, 0, 0, false, false);
    }

    private static Radiation near(Deposit... bodies) {
        return new Radiation((a, b, c, d) -> List.of(bodies));
    }

    @Test void noRayWithoutAnAttenuableField() {
        Radiation.Transmission never = (x, y, z) -> fail("Unexpected wall check");
        var a = lode(0, 0);
        assertEquals(0, near().shieldedFieldAt(8, 64, 0, never));
        assertEquals(0, near(a).shieldedFieldAt(26.1, 64, 0, never));
        assertEquals(1, near(a).shieldedFieldAt(1, 62, 0, never));
        assertEquals(.5, near(a, lode(16, 0)).shieldedFieldAt(8, 64, 0, never));
    }

    @Test void closestPointOnRotatedVeinBoxIsTheRayEndpoint() {
        var deposit = lode(0, Math.PI / 2);
        var radiation = near(deposit);
        var calls = new AtomicInteger();
        double raw = radiation.fieldAt(7, 70, -8);
        assertEquals(Radiation.field(Math.sqrt(88)), raw, 1e-12);
        double result = radiation.shieldedFieldAt(7, 70, -8, (x, y, z) -> {
            calls.incrementAndGet();
            assertEquals(1, x, 1e-12);
            assertEquals(66, y, 1e-12);
            assertEquals(-2, z, 1e-12);
            assertEquals(0, Radiation.coreDistance(deposit, x, y, z), 1e-12);
            return .25;
        });
        assertEquals(raw * .25, result, 1e-12);
        assertEquals(1, calls.get());
        assertEquals(raw, radiation.fieldAt(7, 70, -8));
    }

    @Test void onlyTheStrongestSourceIsScreenedRegardlessOfOrder() {
        var a = lode(0, 0);
        var b = lode(18, 0);
        for (var radiation : List.of(near(a, b), near(b, a))) {
            var calls = new AtomicInteger();
            double result = radiation.shieldedFieldAt(8, 64, 0, (x, y, z) -> {
                calls.incrementAndGet();
                assertEquals(2, x);
                assertEquals(64, y);
                assertEquals(0, z);
                return .5;
            });
            assertEquals(1, calls.get());
            assertEquals(Radiation.field(8), result);
            assertEquals(.5, radiation.fieldAt(8, 64, 0));
        }
    }

    @Test void onlyFieldChangesBeforeArmourAndCarry() {
        var radiation = near(lode(0, 0));
        var field = radiation.shieldedFieldAt(8, 64, 0, (x, y, z) -> .5);
        assertEquals(.25, field);
        assertEquals((.25 + .1 + 2 * Radiation.CARRY_RATE) * .8, Radiation.rate(field, .1, 2, .2), 1e-12);
        assertEquals(Radiation.field(24), radiation.shieldedFieldAt(-26, 64, 0, (x, y, z) -> 1));
    }
}
