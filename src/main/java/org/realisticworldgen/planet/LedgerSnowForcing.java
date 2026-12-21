package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosStatics;
import org.realisticworldgen.planet.atmosphere.AtmosTopology;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.PrecipitationLedger;

/**
 * Snow forcing for ONE closed precipitation-ledger slice (PHASE3-TASKS P3-6): the per-model-cell solid and liquid
 * deposit of the slice, and the slice-mean column temperature, both taken from the single atmosphere ledger instead of
 * the daily catalog. It is the LEDGER counterpart of {@link PlanetSnowForcingAdapter}; the snowpack, melt ledger and
 * blowing-snow code downstream are unchanged.
 *
 * <p><b>Precipitation.</b> The slice stores the float32 liquid and solid deposit of every wet model cell. They are used
 * exactly (as {@code double}); {@code totalMm = liquid + solid}, {@code rainFraction = liquid / total}.
 *
 * <p><b>Temperature.</b> The ledger's own phase rule (see {@code PrecipitationLedger}): the bilinear (tent) mean of the
 * slice-mean surface temperature of the up to four atmos cells around the model cell centre, plus
 * {@link PrecipitationLedger#LAPSE_C_PER_BLOCK} times (the tent mean of the atmos cells' mean height minus the model
 * cell's own height, both measured at the air boundary above land or water). An atmos cell whose slice mean is
 * NaN (no sample) is left out of the temperature mean, as the ledger leaves it out; when all four are missing the mean is 0 (the ledger's choice) and the cell is counted in
 * {@link Slice#noDataCells()}. BOUNDED maps drop off-map neighbours, WRAPPED wraps across the seam.
 *
 * <p>Pure and thread-safe after construction (it holds only immutable arrays); {@link StrictMath} is not needed because
 * the arithmetic is add, multiply and divide only.
 */
public final class LedgerSnowForcing {
    public static final long POLICY_ID=0x4c53464f52433031L;

    private final AtmosGrid grid;private final AtmosTopology topology;private final int models,atmosCells,res,mp,seaLevel;
    private final float[] modelHeight,atmosMeanHeight;

    /** One prepared slice: immutable, usable directly as the {@link PlanetSnowpackCheckpoint.Forcing} of the slice. */
    public static final class Slice implements PlanetSnowpackCheckpoint.Forcing {
        private final long fromTick,toTick,fingerprint;private final double[] total,rain,temperature;
        private final int noDataCells;private final double liquidMm,solidMm;
        private Slice(long from,long to,double[] total,double[] rain,double[] temperature,int noData,double liquid,double solid) {
            this.fromTick=from;this.toTick=to;this.total=total;this.rain=rain;this.temperature=temperature;
            this.noDataCells=noData;this.liquidMm=liquid;this.solidMm=solid;
            long hash=(POLICY_ID^from)*0x100000001b3L;hash=(hash^to)*0x100000001b3L;
            for(int cell=0;cell<total.length;cell++) {
                hash=(hash^Double.doubleToRawLongBits(total[cell]))*0x100000001b3L;
                hash=(hash^Double.doubleToRawLongBits(rain[cell]))*0x100000001b3L;
                hash=(hash^Double.doubleToRawLongBits(temperature[cell]))*0x100000001b3L;
            }
            this.fingerprint=hash==0?1:hash;
        }
        public long fromTick(){return fromTick;}public long toTick(){return toTick;}public long lengthTicks(){return toTick-fromTick;}
        public int cells(){return total.length;}public long fingerprint(){return fingerprint;}
        /** Model cells whose four neighbouring atmos cells had no slice-mean temperature. */
        public int noDataCells(){return noDataCells;}
        /** Sum of the liquid and of the solid deposit over every cell (mm over the model cell, not area weighted). */
        public double liquidSumMm(){return liquidMm;}public double solidSumMm(){return solidMm;}
        public double columnCelsius(int cell){return temperature[cell];}
        /** Total deposit (liquid + solid) of one model cell in mm, without building a {@link PlanetSnowpackCheckpoint.Day}. */
        public double totalMm(int cell){return total[cell];}
        /** Liquid share of one model cell's deposit (0 when dry), without building a {@link PlanetSnowpackCheckpoint.Day}. */
        public double rainFraction(int cell){return rain[cell];}
        @Override public PlanetSnowpackCheckpoint.Day cell(int cell) {
            if(cell<0||cell>=total.length)throw new IndexOutOfBoundsException(cell);
            return new PlanetSnowpackCheckpoint.Day(new CellPrecipitation(total[cell],rain[cell]),temperature[cell]);
        }
    }

    /**
     * @param modelHeightY   absolute Y of every model cell, the same array the ledger was built with
     * @param atmosMeanHeight {@code h̄} of every atmos cell (the ledger reads {@code AtmosStatics.surfaceY})
     */
    public LedgerSnowForcing(AtmosStatics statics,float[] modelHeightY,float[] atmosMeanHeight) {
        if(statics==null||modelHeightY==null||atmosMeanHeight==null||modelHeightY.length!=statics.modelCount()
                ||atmosMeanHeight.length!=statics.count())
            throw new IllegalArgumentException("invalid ledger snow forcing inputs");
        this.grid=statics.grid();this.topology=statics.topology();this.models=statics.modelCount();this.atmosCells=statics.count();
        this.seaLevel=statics.seaLevel();this.res=grid.modelResolution();this.mp=grid.modelPerAtmos();
        this.modelHeight=modelHeightY.clone();this.atmosMeanHeight=atmosMeanHeight.clone();
    }

    /** The forcing over a planet model: model heights from the model, atmos mean heights from the statics. */
    public static LedgerSnowForcing of(AtmosStatics statics,PlanetModel model) {
        if(statics==null||model==null)throw new IllegalArgumentException("missing ledger snow forcing inputs");
        float[] h=new float[statics.modelCount()],a=new float[statics.count()];
        for(int m=0;m<h.length;m++)h[m]=model.height(m);
        for(int i=0;i<a.length;i++)a[i]=statics.surfaceY(i);
        return new LedgerSnowForcing(statics,h,a);
    }

    public int modelCells(){return models;}public int atmosCells(){return atmosCells;}

    /** Solid and liquid per model cell plus the slice-mean column temperature of the closed slice. */
    public Slice prepare(LedgerSlice slice) {
        if(slice==null||slice.endTick()<=slice.startTick()||slice.startTick()<0||slice.meanTs()==null
                ||slice.meanTs().length!=atmosCells||slice.cells()==null||slice.liquid()==null||slice.solid()==null
                ||slice.liquid().length!=slice.cells().length||slice.solid().length!=slice.cells().length)
            throw new IllegalArgumentException("invalid ledger slice for snow forcing");
        double[] liquid=new double[models],solid=new double[models];double sumL=0,sumS=0;
        int[] wet=slice.cells();
        for(int k=0;k<wet.length;k++) {
            int m=wet[k];if(m<0||m>=models)continue;
            double l=slice.liquid()[k],s=slice.solid()[k];
            if(!(l>0)||!Double.isFinite(l))l=0;if(!(s>0)||!Double.isFinite(s))s=0;
            liquid[m]+=l;solid[m]+=s;sumL+=l;sumS+=s;
        }
        double[] total=new double[models],rain=new double[models],temperature=new double[models];
        double[] meanTs=widen(slice.meanTs());int noData=0;int[] tc=new int[4];double[] tw=new double[4];
        for(int m=0;m<models;m++) {
            total[m]=liquid[m]+solid[m];
            rain[m]=total[m]>0?Math.min(1,liquid[m]/total[m]):0;
            int nt=tent(m,tc,tw);
            double ts=tentMean(meanTs,tc,tw,nt);
            if(Double.isNaN(ts)){ts=0;noData++;}
            temperature[m]=ts+PrecipitationLedger.LAPSE_C_PER_BLOCK*(tentHeight(tc,tw,nt)-surfaceY(m));
        }
        return new Slice(slice.startTick(),slice.endTick(),total,rain,temperature,noData,sumL,sumS);
    }

    /**
     * Per-cell access to one closed slice without building the whole-planet {@link Slice}: the sparse snow service asks for
     * at most a few dozen cells per tick, so it must not pay the O(model cells) preparation. {@code day(cell)} equals
     * {@code prepare(slice).cell(cell)} exactly (same sanitising, same {@code liquid / total}, same temperature rule).
     */
    public final class Lookup {
        private final LedgerSlice slice;private final double[] meanTs;
        private Lookup(LedgerSlice slice){this.slice=slice;this.meanTs=widen(slice.meanTs());}
        public long fromTick(){return slice.startTick();}public long toTick(){return slice.endTick();}
        public long lengthTicks(){return slice.endTick()-slice.startTick();}
        public PlanetSnowpackCheckpoint.Day day(int modelCell) {
            if(modelCell<0||modelCell>=models)throw new IndexOutOfBoundsException(modelCell);
            double l=0,s=0;int k=java.util.Arrays.binarySearch(slice.cells(),modelCell);
            if(k>=0){l=slice.liquid()[k];s=slice.solid()[k];if(!(l>0)||!Double.isFinite(l))l=0;if(!(s>0)||!Double.isFinite(s))s=0;}
            double total=l+s,rain=total>0?Math.min(1,l/total):0;
            return new PlanetSnowpackCheckpoint.Day(new CellPrecipitation(total,rain),columnCelsius(meanTs,modelCell));
        }
    }

    /** A per-cell view of a closed slice (validated like {@link #prepare}). */
    public Lookup lookup(LedgerSlice slice) {
        if(slice==null||slice.endTick()<=slice.startTick()||slice.startTick()<0||slice.meanTs()==null
                ||slice.meanTs().length!=atmosCells||slice.cells()==null||slice.liquid()==null||slice.solid()==null
                ||slice.liquid().length!=slice.cells().length||slice.solid().length!=slice.cells().length)
            throw new IllegalArgumentException("invalid ledger slice for snow forcing");
        return new Lookup(slice);
    }

    /**
     * The bilinear (tent) value of a dense per-atmos-cell field at a model cell centre, skipping non-finite atmos values;
     * NaN when none of the neighbours has a value. Same weights and the same seam handling as the ledger.
     */
    public double bilinear(double[] atmosField,int modelCell) {
        if(atmosField==null||atmosField.length!=atmosCells||modelCell<0||modelCell>=models)
            throw new IllegalArgumentException("invalid bilinear lookup");
        int[] tc=new int[4];double[] tw=new double[4];
        return tentMean(atmosField,tc,tw,tent(modelCell,tc,tw));
    }

    /** The slice-mean column temperature at a model cell by the ledger rule (0 plus the lapse where no mean exists). */
    public double columnCelsius(double[] meanTs,int modelCell) {
        if(meanTs==null||meanTs.length!=atmosCells||modelCell<0||modelCell>=models)
            throw new IllegalArgumentException("invalid column temperature lookup");
        int[] tc=new int[4];double[] tw=new double[4];int nt=tent(modelCell,tc,tw);
        double ts=tentMean(meanTs,tc,tw,nt);if(Double.isNaN(ts))ts=0;
        return ts+PrecipitationLedger.LAPSE_C_PER_BLOCK*(tentHeight(tc,tw,nt)-surfaceY(modelCell));
    }

    /**
     * One tent search for the season field's per-cell sample (SN-19a): {@code out[0]} is the column temperature of
     * {@code meanTs} by the ledger rule exactly as {@link #columnCelsius}, or NaN when none of the neighbours has a mean (where
     * {@code columnCelsius} answers the ledger's 0 plus the lapse); {@code out[1+k]} is {@link #bilinear} of {@code fields[k]}.
     * The same weights and the same seam handling, one neighbour search instead of {@code 1 + fields.length}.
     */
    public void sample(double[] meanTs,double[][] fields,int modelCell,double[] out) {
        if(meanTs==null||meanTs.length!=atmosCells||fields==null||out==null||out.length<1+fields.length||modelCell<0||modelCell>=models)
            throw new IllegalArgumentException("invalid ledger sample lookup");
        int[] tc=new int[4];double[] tw=new double[4];int nt=tent(modelCell,tc,tw);
        double ts=tentMean(meanTs,tc,tw,nt);
        out[0]=Double.isNaN(ts)?Double.NaN:ts+PrecipitationLedger.LAPSE_C_PER_BLOCK*(tentHeight(tc,tw,nt)-surfaceY(modelCell));
        for(int k=0;k<fields.length;k++)out[1+k]=tentMean(fields[k],tc,tw,nt);
    }

    private float surfaceY(int cell){return Math.max(modelHeight[cell],seaLevel);}

    public float modelHeight(int modelCell){return modelHeight[modelCell];}

    private static double[] widen(float[] values){double[] out=new double[values.length];for(int i=0;i<out.length;i++)out[i]=values[i];return out;}

    private static double tentMean(double[] field,int[] tc,double[] tw,int nt) {
        double num=0,den=0;
        for(int k=0;k<nt;k++){double v=field[tc[k]];if(!Double.isFinite(v))continue;num+=tw[k]*v;den+=tw[k];}
        return den>0?num/den:Double.NaN;
    }
    private double tentHeight(int[] tc,double[] tw,int nt) {
        double num=0,den=0;for(int k=0;k<nt;k++){num+=tw[k]*atmosMeanHeight[tc[k]];den+=tw[k];}
        return den>0?num/den:0;
    }
    /** The ledger's {@code tentCells}: atmos cells within one cell width of the model centre with bilinear-hat weights. */
    private int tent(int m,int[] tc,double[] tw) {
        int local=m%(res*res),mx=local%res,mz=local/res;
        double gxm=(mx+0.5)/mp-0.5,gzm=(mz+0.5)/mp-0.5;
        int x0=(int)Math.floor(gxm),z0=(int)Math.floor(gzm),nt=0;
        for(int dz=0;dz<=1;dz++)for(int dx=0;dx<=1;dx++) {
            int xi=x0+dx,zi=z0+dz;double wx=1-Math.abs(gxm-xi),wz=1-Math.abs(gzm-zi);
            if(wx<=0||wz<=0)continue;
            int a=topology.cellOrMinusOne(xi,zi);if(a<0)continue;
            tc[nt]=a;tw[nt]=wx*wz;nt++;
        }
        if(nt==0){tc[0]=grid.atmosOfModel(m);tw[0]=1;nt=1;}
        return nt;
    }
}
