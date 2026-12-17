package org.realisticworldgen.planet;

/** Pure, single-owner daily river input assembled from canopy-filtered rain and released snowmelt. */
public final class WeatherRiverDayComposition {
    public static final class Prepared {
        private final long dayStart,runoffFieldDigest;
        private final double[] rates;
        private final double canopyRunoffM3,meltInputM3,meltRunoffM3,meltLossM3;
        private Prepared(long dayStart,double[] rates,double canopyRunoffM3,double meltInputM3,
                         double meltRunoffM3,double meltLossM3) {
            this.dayStart=dayStart;this.rates=rates;this.runoffFieldDigest=digest(dayStart,rates);
            this.canopyRunoffM3=canopyRunoffM3;
            this.meltInputM3=meltInputM3;this.meltRunoffM3=meltRunoffM3;this.meltLossM3=meltLossM3;
        }
        public long dayStart(){return dayStart;}
        /** Stable identity for the complete daily rates credited by the pending melt-routing ledger. */
        public long runoffFieldDigest(){return runoffFieldDigest;}
        public int cellCount(){return rates.length;}
        public double rate(int cell){return rates[cell];}
        public double canopyRunoffM3(){return canopyRunoffM3;}
        public double meltInputM3(){return meltInputM3;}
        public double meltRunoffM3(){return meltRunoffM3;}
        public double meltLossM3(){return meltLossM3;}
        public double closureErrorM3(){return meltInputM3-meltRunoffM3-meltLossM3;}
        public SurfaceRiverRunoffForcing forcing(long from,long to) {
            if(from<dayStart||to>dayStart+Year.TICKS_A_DAY||to<=from)
                throw new IllegalArgumentException("river forcing slice is outside composed weather day");
            return new SurfaceRiverRunoffForcing(from,to,rates);
        }
    }
    private WeatherRiverDayComposition() {}

    private static long digest(long dayStart,double[] rates) {
        long hash=(0xcbf29ce484222325L^dayStart)*0x100000001b3L;
        hash=(hash^rates.length)*0x100000001b3L;
        for(double rate:rates)hash=(hash^Double.doubleToLongBits(rate))*0x100000001b3L;
        return hash==0?1:hash;
    }

    /** Both physical owners must supply the same exact day and cell field; this method never credits either owner. */
    public static Prepared compose(WeatherRunoffAdapter runoff,FullFieldCanopyRunoffDay.Checkpoint canopy,
                                   SnowRunoffBridge.PreparedDay snow) {
        if(runoff==null||canopy==null||snow==null||canopy.dayStart()!=snow.fromTick()
                ||snow.toTick()!=canopy.dayStart()+Year.TICKS_A_DAY
                ||canopy.cellCount()!=runoff.cellCount()||snow.snow().state().cells()!=canopy.cellCount()
                ||snow.snow().initial().cells()!=canopy.cellCount()
                ||snow.snow().initial().source().identity()!=snow.sourceIdentity()
                ||snow.snow().initial().nextWeatherTick()!=snow.fromTick()
                ||snow.snow().state().nextWeatherTick()!=snow.toTick())
            throw new IllegalArgumentException("canopy and snow must describe the same complete weather day");
        double[] melt=snow.snow().meltMm();
        double[] rates=new double[canopy.cellCount()];
        double canopyRunoff=0,meltInput=0,meltRunoff=0,meltLoss=0;
        for(int cell=0;cell<rates.length;cell++) {
            double depth=melt[cell];
            if(!Double.isFinite(depth)||depth<0)throw new IllegalArgumentException("invalid released snowmelt");
            var budget=runoff.budget(cell,new CellPrecipitation(depth,1),Year.TICKS_A_DAY);
            double canopyRate=canopy.rate(cell),meltRate=budget.runoffRateM3PerTick();
            double combined=canopyRate+meltRate;
            if(!Double.isFinite(combined)||combined>SurfaceRiverRunoffForcing.MAX_CELL_RATE)
                throw new IllegalArgumentException("combined weather runoff exceeds cell-rate bound");
            rates[cell]=combined;
            canopyRunoff+=canopyRate*Year.TICKS_A_DAY;
            meltInput+=budget.liquidInputM3();meltRunoff+=budget.runoffM3();
            meltLoss+=budget.evaporationLossM3()+budget.infiltrationStorageM3();
        }
        return new Prepared(canopy.dayStart(),rates,canopyRunoff,meltInput,meltRunoff,meltLoss);
    }
}
