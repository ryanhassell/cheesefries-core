package org.realisticworldgen.planet;

/** Pure liquid-mm partition between a finite canopy store and the land surface below it. */
public final class CanopySurfacePrecipitation {
    public static final double MAX_CANOPY_STORAGE_MM=20;
    private CanopySurfacePrecipitation() {}

    public record State(double retainedCanopyMm) {
        public State { bounded("retainedCanopyMm",retainedCanopyMm,MAX_CANOPY_STORAGE_MM); }
    }

    public record Result(double liquidPrecipitationMm,double directRainMm,double delayedThroughfallMm,
                         double canopyEvaporationMm,State state,double closureErrorMm) {}

    /**
     * Partitions the sample's liquid water. Drain fraction and evaporation demand belong to this interval;
     * snow water equivalent is deliberately left to its existing owner.
     */
    public static Result step(State previous,CellPrecipitation precipitation,double canopyCover,
                              double storageCapacityMm,double drainFraction,double evaporationDemandMm) {
        if(previous==null||precipitation==null)throw new IllegalArgumentException("canopy partition state and precipitation required");
        bounded("canopyCover",canopyCover,1);bounded("storageCapacityMm",storageCapacityMm,MAX_CANOPY_STORAGE_MM);
        bounded("drainFraction",drainFraction,1);bounded("evaporationDemandMm",evaporationDemandMm,MAX_CANOPY_STORAGE_MM);
        double liquid=precipitation.liquidMm();
        double direct=liquid*(1-canopyCover);
        double available=previous.retainedCanopyMm()+liquid*canopyCover;
        double overflow=Math.max(0,available-storageCapacityMm);
        double held=Math.min(available,storageCapacityMm);
        double drainage=held*drainFraction;
        held-=drainage;
        double evaporation=Math.min(held,evaporationDemandMm);
        held-=evaporation;
        double throughfall=overflow+drainage;
        var state=new State(held);
        double input=previous.retainedCanopyMm()+liquid;
        double output=direct+throughfall+evaporation+state.retainedCanopyMm();
        return new Result(liquid,direct,throughfall,evaporation,state,input-output);
    }

    private static void bounded(String name,double value,double maximum) {
        if(!Double.isFinite(value)||value<0||value>maximum)
            throw new IllegalArgumentException(name+" must be finite and in 0.."+maximum);
    }
}
