package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodForcingTests {
    @Test
    void zeroAnomalyIsExactlyBaselineForEveryCatchment() {
        var wet = source(1800, 900, .4, false);
        var dry = source(120, 8, .7, false);
        var snow = source(1200, 500, -.7, true);
        assertEquals(0, CaveRiverFloodForcing.excessFlow(wet, 0.0));
        assertEquals(0, CaveRiverFloodForcing.excessFlow(dry, 0.0));
        assertEquals(0, CaveRiverFloodForcing.excessFlow(snow, 0.0));
    }

    @Test
    void rechargeControlsResponseAndSnowOrZeroRechargeFailClosed() {
        var wet = source(1800, 900, .4, false);
        var arid = source(270, 18, .7, false);
        var zero = source(900, 0, .4, false);
        var snow = source(1800, 900, -.7, true);

        double wetFlow = CaveRiverFloodForcing.excessFlow(wet, 1.0);
        double aridFlow = CaveRiverFloodForcing.excessFlow(arid, 1.0);
        assertTrue(wetFlow > aridFlow && aridFlow > 0);
        assertEquals(0, CaveRiverFloodForcing.excessFlow(zero, 1.0));
        assertEquals(0, CaveRiverFloodForcing.excessFlow(snow, 1.0));
        assertEquals(wet.response() * CaveRiverFloodForcing.MAX_EXCESS_FLOW, wetFlow, 0);
        assertTrue(wet.response() >= 0 && wet.response() <= 1);
    }

    @Test
    void journalQuantizationAndContinuousAnomalyUseTheSameCalibration() {
        var source = source(1500, 600, .2, false);
        assertEquals(CaveRiverFloodForcing.excessFlow(source, .437),
            CaveRiverFloodForcing.excessFlowQuantized(source, 437), 0);
        assertThrows(IllegalArgumentException.class, () -> CaveRiverFloodForcing.excessFlowQuantized(source, -1));
        assertThrows(IllegalArgumentException.class, () -> CaveRiverFloodForcing.excessFlowQuantized(source, 1001));
        assertThrows(IllegalArgumentException.class, () -> CaveRiverFloodForcing.excessFlow(source, Double.NaN));
    }

    @Test
    void actualReachReadsOnlyItsPersistedHeadCellClimateAndRecharge() {
        var model = FloodTestPlanet.SMALL;
        var evidence = CaveRiverRoutedReaches.of(model)
            .inspect(0, 8, 0, 15, 7, -5539381330978508097L, 34);
        assertNotNull(evidence);

        var source = CaveRiverFloodForcing.source(model, evidence.routing());
        assertEquals(evidence.headCell(), source.headCell());
        assertEquals(WaterTable.rain(model.moisture(source.headCell())), source.rainMmYear(), 0);
        assertEquals(WaterTable.of(model).recharge(source.headCell()), source.rechargeMmYear(), 0);
        assertEquals(model.temperature(source.headCell()), source.temperature(), 0);
        assertEquals(Freezing.freezesMovingWater(source.temperature()), source.snow());
    }

    @Test
    void malformedClimateAndForcingInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> source(100, 101, .2, false));
        assertThrows(IllegalArgumentException.class, () -> source(100, Double.NaN, .2, false));
        var valid = source(100, 10, .2, false);
        assertThrows(IllegalArgumentException.class, () -> CaveRiverFloodForcing.excessFlow(valid, -0.01));
        assertThrows(IllegalArgumentException.class, () -> CaveRiverFloodForcing.excessFlow(valid, 1.01));
    }

    private static CaveRiverFloodForcing.Source source(
        double rain, double recharge, double temperature, boolean snow
    ) {
        return new CaveRiverFloodForcing.Source(1, rain, recharge, temperature, snow);
    }
}
