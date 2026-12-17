package org.realisticworldgen.planet;

/**
 * Pure slice runoff of the LEDGER path (LW-12): the replacement of {@link WeatherRiverDayComposition} for a closed ledger
 * slice (or a dry GAP span). One field is the canopy runoff of the slice plus the runoff of the melt water the snowpack
 * released in the same span, and it carries the water budget of that melt.
 *
 * <p>CLOSURE INVARIANT: for every slice, {@code released = delivered + carried + counted} to 1e-9 (relative). Delivered is
 * the surface runoff handed to the river; carried is the water the ground keeps (infiltration storage); counted is the
 * evaporation loss and, on a GAP span, the whole melt, because a GAP delivers nothing to the river and is counted instead.
 * A slice is built once from the melt of exactly one prepared snow span, so a melt field can be delivered at most once:
 * the pending ledger of {@link SnowMeltRoutingLedger} credits its ticks exactly once across a reload.
 */
public final class SnowSliceRunoff {
    /** Water of one slice in cubic metres. */
    public record Budget(double releasedM3,double deliveredM3,double carriedM3,double countedM3) {
        public static final Budget ZERO=new Budget(0,0,0,0);
        public double closureErrorM3(){return releasedM3-deliveredM3-carriedM3-countedM3;}
        public boolean closes(){return Math.abs(closureErrorM3())<=1e-9*Math.max(1,releasedM3);}
        public Budget plus(Budget other) {
            return new Budget(releasedM3+other.releasedM3,deliveredM3+other.deliveredM3,
                    carriedM3+other.carriedM3,countedM3+other.countedM3);
        }
    }

    /** The complete runoff field of one slice, constant over {@code [from,to)}. */
    public static final class Field {
        private final long from,to,digest;
        private final double[] rates;
        private final boolean gap;
        private final Budget budget;
        private Field(long from,long to,double[] rates,boolean gap,Budget budget) {
            this.from=from;this.to=to;this.rates=rates;this.gap=gap;this.budget=budget;this.digest=SnowSliceRunoff.digestOf(from,to,rates);
        }
        public long from(){return from;}
        public long to(){return to;}
        public boolean gap(){return gap;}
        /** Stable identity of the complete rates, credited by the pending melt ledger. */
        public long digest(){return digest;}
        public int cellCount(){return rates.length;}
        public double rate(int cell){return rates[cell];}
        public Budget budget(){return budget;}
        /** The runoff of any canonical sub-interval of the slice: the rate is constant over it. */
        public SurfaceRiverRunoffForcing forcing(long fromTick,long toTick) {
            if(fromTick<from||toTick>to||toTick<=fromTick)
                throw new IllegalArgumentException("river forcing interval is outside the runoff slice");
            return new SurfaceRiverRunoffForcing(fromTick,toTick,rates);
        }
    }

    private SnowSliceRunoff() {}

    /**
     * The field of one slice. {@code meltMm} is the melt of this very span (a span prepared by
     * {@link SnowRunoffBridge#prepare(SurfaceSnowBudget.Policy,SnowRunoffBridge.State,PlanetSnowpackCheckpoint.Forcing,long)}),
     * {@code gap} true for a dry GAP span whose melt is counted and not delivered.
     */
    public static Field compose(WeatherRunoffAdapter runoff,FullFieldCanopyRunoffSlice.Checkpoint canopy,double[] meltMm,
                                boolean gap) {
        if(runoff==null||canopy==null||meltMm==null||canopy.cellCount()!=runoff.cellCount()||meltMm.length!=runoff.cellCount())
            throw new IllegalArgumentException("canopy slice and melt must describe the same cells");
        long from=canopy.sliceStart(),ticks=canopy.sliceTicks();
        double[] rates=new double[meltMm.length];
        double released=0,delivered=0,carried=0,counted=0;
        for(int cell=0;cell<rates.length;cell++) {
            double depth=meltMm[cell];
            if(!Double.isFinite(depth)||depth<0)throw new IllegalArgumentException("invalid released snowmelt");
            var budget=runoff.budget(cell,new CellPrecipitation(depth,1),ticks);
            released+=budget.liquidInputM3();
            if(gap) {
                counted+=budget.liquidInputM3();rates[cell]=canopy.rate(cell);
            } else {
                delivered+=budget.runoffM3();carried+=budget.infiltrationStorageM3();counted+=budget.evaporationLossM3();
                rates[cell]=canopy.rate(cell)+budget.runoffRateM3PerTick();
            }
            if(!Double.isFinite(rates[cell])||rates[cell]>SurfaceRiverRunoffForcing.MAX_CELL_RATE)
                throw new IllegalArgumentException("combined slice runoff exceeds cell-rate bound");
        }
        return new Field(from,from+ticks,rates,gap,new Budget(released,delivered,carried,counted));
    }

    static long digestOf(long from,long to,double[] rates) {
        long hash=(0xcbf29ce484222325L^from)*0x100000001b3L;
        hash=(hash^to)*0x100000001b3L;hash=(hash^rates.length)*0x100000001b3L;
        for(double rate:rates)hash=(hash^Double.doubleToLongBits(rate))*0x100000001b3L;
        return hash==0?1:hash;
    }
}
