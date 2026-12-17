package org.realisticworldgen.planet;

/**
 * Pure conversion from a live rain anomaly at a routed river's persisted drainage head to the routing model's
 * dimensionless {@code excessFlow}. This class owns no weather history and samples no loaded world state.
 *
 * <p>The immutable source climate supplies annual rain and groundwater recharge in mm/year. Live rain is a bounded
 * anomaly in [0,1]: zero is climatological baseline/clear weather and one is the strongest journaled event. The
 * gameplay calibration allows a maximally recharged catchment to add at most three baseline-flow equivalents. It is
 * dimensionless and does not claim that annual recharge is an instantaneous storm discharge. Scaling by the exact
 * recharge fraction makes dry or impermeable heads respond weakly; zero recharge cannot flood. A head whose climate
 * freezes moving water is excluded because no snow storage or melt forcing has been implemented. Snowmelt needs its
 * own dated forcing rather than silently becoming rain runoff.</p>
 */
public final class CaveRiverFloodForcing {
    /** Maximum event flow above baseline at maximum modeled annual recharge. */
    public static final double MAX_EXCESS_FLOW = 3.0;
    private static final double MAX_RECHARGE_MM_YEAR = .6 * WaterTable.RAIN;

    public record Source(int headCell, double rainMmYear, double rechargeMmYear, double temperature, boolean snow) {
        public Source {
            if (headCell < 0
                || !Double.isFinite(rainMmYear) || rainMmYear < 0
                || !Double.isFinite(rechargeMmYear) || rechargeMmYear < 0 || rechargeMmYear > rainMmYear
                || !Double.isFinite(temperature)) {
                throw new IllegalArgumentException("invalid flood-forcing source");
            }
        }

        /** Immutable source-cell response, from zero to one. */
        public double response() {
            return snow ? 0 : Noise.clamp(rechargeMmYear / MAX_RECHARGE_MM_YEAR, 0, 1);
        }
    }

    private CaveRiverFloodForcing() {}

    public static Source source(PlanetModel model, CaveRiverFloodRouting.Reach reach) {
        int cell = reach.headCell();
        double moisture = model.moisture(cell);
        double temperature = model.temperature(cell);
        return new Source(
            cell,
            WaterTable.rain(moisture),
            WaterTable.of(model).recharge(cell),
            temperature,
            Freezing.freezesMovingWater(temperature)
        );
    }

    /** Converts a bounded live anomaly to the dimensionless multiplier consumed by flood routing. */
    public static double excessFlow(Source source, double liveRainAnomaly) {
        if (!Double.isFinite(liveRainAnomaly) || liveRainAnomaly < 0 || liveRainAnomaly > 1) {
            throw new IllegalArgumentException("rain anomaly outside [0,1]");
        }
        return liveRainAnomaly * source.response() * MAX_EXCESS_FLOW;
    }

    /** Exact boundary for the persisted journal's 0..1000 quantization. */
    public static double excessFlowQuantized(Source source, int rainQ) {
        if (rainQ < 0 || rainQ > 1000) throw new IllegalArgumentException("rainQ outside [0,1000]");
        return excessFlow(source, rainQ / 1000.0);
    }
}
