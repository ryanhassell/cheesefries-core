package org.realisticworldgen.planet;

/**
 * A bounded source model for shallow liquid water held at the land surface.
 * All water quantities are millimetres over the represented surface area.
 */
public final class SurfaceWetnessBudget {
    public static final long MAX_INTERVAL_SECONDS=86_400;
    private SurfaceWetnessBudget() {}

    /** The end instant and shallow-water storage belonging to one forcing source. */
    public record State(String sourceId,long endSecond,double storageMm) {
        public State {
            requireSource(sourceId);
            finiteNonnegative("storageMm",storageMm);
        }
    }

    /**
     * Water and atmospheric forcing for one contiguous interval. Direct precipitation and canopy
     * throughfall are separate inputs so callers do not have to disguise interception as rainfall.
     */
    public record Forcing(String sourceId,long startSecond,long durationSeconds,
                          double directPrecipitationMm,double canopyThroughfallMm,
                          double temperatureC,double windMetresPerSecond,double solarFraction,
                          double infiltrationCapacityMmPerHour,double storageCapacityMm) {
        public Forcing {
            requireSource(sourceId);
            if(durationSeconds<=0||durationSeconds>MAX_INTERVAL_SECONDS)
                throw new IllegalArgumentException("durationSeconds must be in 1.."+MAX_INTERVAL_SECONDS);
            finiteNonnegative("directPrecipitationMm",directPrecipitationMm);
            finiteNonnegative("canopyThroughfallMm",canopyThroughfallMm);
            if(!Double.isFinite(temperatureC)) throw new IllegalArgumentException("temperatureC must be finite");
            finiteNonnegative("windMetresPerSecond",windMetresPerSecond);
            if(!Double.isFinite(solarFraction)||solarFraction<0||solarFraction>1)
                throw new IllegalArgumentException("solarFraction must be in 0..1");
            finiteNonnegative("infiltrationCapacityMmPerHour",infiltrationCapacityMmPerHour);
            finiteNonnegative("storageCapacityMm",storageCapacityMm);
            try { Math.addExact(startSecond,durationSeconds); }
            catch(ArithmeticException ex) { throw new IllegalArgumentException("interval end overflows",ex); }
        }
        public long endSecond() { return startSecond+durationSeconds; }
    }

    /** Fluxes and terminal storage for one interval; closureErrorMm should remain at roundoff. */
    public record Result(State state,double infiltrationMm,double evaporationMm,double runoffMm,
                         double closureErrorMm) {}

    public static Result step(State previous,Forcing forcing) {
        if(!previous.sourceId().equals(forcing.sourceId()))
            throw new IllegalArgumentException("forcing source does not own this wetness state");
        if(previous.endSecond()!=forcing.startSecond())
            throw new IllegalArgumentException("forcing interval must begin at the state's exact end");

        double hours=forcing.durationSeconds()/3600.0;
        double total=previous.storageMm()+forcing.directPrecipitationMm()+forcing.canopyThroughfallMm();
        double infiltration=Math.min(total,forcing.infiltrationCapacityMmPerHour()*hours);
        double afterInfiltration=total-infiltration;
        // Compact potential evaporation: a small aerodynamic floor plus sunlight, warmth and wind.
        double evaporation=Math.min(afterInfiltration,potentialEvaporationMm(forcing));
        double afterEvaporation=afterInfiltration-evaporation;
        double runoff=Math.max(0,afterEvaporation-forcing.storageCapacityMm());
        double stored=afterEvaporation-runoff;
        var state=new State(previous.sourceId(),forcing.endSecond(),stored);
        double outputs=state.storageMm()+infiltration+evaporation+runoff;
        return new Result(state,infiltration,evaporation,runoff,total-outputs);
    }
    /** Exact atmospheric evaporation demand shared with downstream soil ownership. */
    public static double potentialEvaporationMm(Forcing forcing) {
        if(forcing==null)throw new IllegalArgumentException("surface wetness forcing required");
        double hours=forcing.durationSeconds()/3600.0;
        return (.015+.11*forcing.solarFraction()+.006*Math.max(0,forcing.temperatureC())
            +.018*forcing.windMetresPerSecond())*hours;
    }

    private static void requireSource(String sourceId) {
        if(sourceId==null||sourceId.isBlank()) throw new IllegalArgumentException("sourceId must be nonblank");
    }
    private static void finiteNonnegative(String name,double value) {
        if(!Double.isFinite(value)||value<0) throw new IllegalArgumentException(name+" must be finite and nonnegative");
    }
}
