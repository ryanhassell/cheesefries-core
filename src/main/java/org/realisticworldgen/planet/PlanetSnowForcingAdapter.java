package org.realisticworldgen.planet;

import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Materializes one immutable complete-planet snow forcing day from the precipitation ledger, read through the router. */
public final class PlanetSnowForcingAdapter {
    public static final int BYTES_PER_CELL=3*Double.BYTES;

    /** Exact sampling contract shared with the current sparse snow owner. */
    public record TemperaturePolicy(int morningOffsetTicks,int nightOffsetTicks,double intensityScaleMm,long id) {
        public TemperaturePolicy(int morningOffsetTicks,int nightOffsetTicks,double intensityScaleMm) {
            this(morningOffsetTicks,nightOffsetTicks,intensityScaleMm,
                    identity(morningOffsetTicks,nightOffsetTicks,intensityScaleMm));
        }
        public TemperaturePolicy {
            if(morningOffsetTicks<0||morningOffsetTicks>=Year.TICKS_A_DAY||nightOffsetTicks<0
                    ||nightOffsetTicks>=Year.TICKS_A_DAY||morningOffsetTicks==nightOffsetTicks
                    ||!Double.isFinite(intensityScaleMm)||intensityScaleMm<=0
                    ||id!=identity(morningOffsetTicks,nightOffsetTicks,intensityScaleMm))
                throw new IllegalArgumentException("invalid snow surface-temperature policy");
        }
        public static TemperaturePolicy surfaceMicroclimate(){return new TemperaturePolicy(6_000,18_000,10);}
        private static long identity(int a,int b,double scale) {
            return Noise.mix(0x534e4f5754454d50L^a^Long.rotateLeft(b,17)^Double.doubleToRawLongBits(scale));
        }
    }

    public record Source(long modelFingerprint,long stormPolicyId,long temperaturePolicyId,int cells,long identity) {
        public Source(long modelFingerprint,long stormPolicyId,long temperaturePolicyId,int cells) {
            this(modelFingerprint,stormPolicyId,temperaturePolicyId,cells,
                    identity(modelFingerprint,stormPolicyId,temperaturePolicyId,cells));
        }
        public Source {
            if(cells<1||cells>PlanetSnowpackCheckpoint.MAX_CELLS
                    ||identity!=identity(modelFingerprint,stormPolicyId,temperaturePolicyId,cells))
                throw new IllegalArgumentException("invalid planet snow forcing source");
        }
        private static long identity(long model,long storm,long temperature,int cells) {
            return Noise.mix(0x534e4f57464f5243L^model^Long.rotateLeft(storm,19)^Long.rotateLeft(temperature,41)^cells);
        }
    }

    public static final class PreparedDay implements PlanetSnowpackCheckpoint.Forcing {
        private final Source source;private final long fromTick,toTick;private final double[] total,rain,temperature;
        private final long fingerprint;
        PreparedDay(Source source,long fromTick,double[] total,double[] rain,double[] temperature) {
            if(source==null||fromTick<0||fromTick%Year.TICKS_A_DAY!=0||total==null||rain==null||temperature==null
                    ||total.length!=source.cells()||rain.length!=source.cells()||temperature.length!=source.cells())
                throw new IllegalArgumentException("invalid prepared snow forcing day");
            for(int cell=0;cell<source.cells();cell++) {
                new CellPrecipitation(total[cell],rain[cell]);
                if(!Double.isFinite(temperature[cell]))throw new IllegalArgumentException("invalid prepared snow temperature");
            }
            this.source=source;this.fromTick=fromTick;this.toTick=fromTick+Year.TICKS_A_DAY;
            this.total=total.clone();this.rain=rain.clone();this.temperature=temperature.clone();this.fingerprint=computeFingerprint();
        }
        public Source source(){return source;}public long fromTick(){return fromTick;}public long toTick(){return toTick;}
        public long compactBytes(){return (long)source.cells()*BYTES_PER_CELL;}public long fingerprint(){return fingerprint;}
        @Override public PlanetSnowpackCheckpoint.Day cell(int cell) {
            if(cell<0||cell>=source.cells())throw new IndexOutOfBoundsException(cell);
            return new PlanetSnowpackCheckpoint.Day(new CellPrecipitation(total[cell],rain[cell]),temperature[cell]);
        }
        private long computeFingerprint() {
            long hash=(source.identity()^fromTick)*0x100000001b3L;
            for(int cell=0;cell<source.cells();cell++) {
                hash=(hash^Double.doubleToRawLongBits(total[cell]))*0x100000001b3L;
                hash=(hash^Double.doubleToRawLongBits(rain[cell]))*0x100000001b3L;
                hash=(hash^Double.doubleToRawLongBits(temperature[cell]))*0x100000001b3L;
            }
            return hash==0?1:hash;
        }
    }

    private final PlanetModel model;private final TemperaturePolicy temperature;
    private final Source source;
    /** The ledger source of the router: a day is read from its closed slices. */
    private final LedgerSnowForcing ledger;private final PrecipitationRouter router;
    /**
     * The router source (LW-11): a day is the mean of its twenty 1,200-tick ledger slices, read through the router, so a
     * level gets whole-planet snow forcing from the ledger alone. A slice the router does not answer from the
     * ledger (a GAP, a slice the ledger no longer holds) is credited dry, with the
     * surface-microclimate temperature of {@code dryTemperature}, exactly as the sparse service credits it. The source
     * identity binds {@link PrecipitationRouter#identity()} so the source follows the router's lineage.
     */
    public PlanetSnowForcingAdapter(PlanetModel model,LedgerSnowForcing ledger,PrecipitationRouter router,TemperaturePolicy dryTemperature) {
        if(model==null||ledger==null||router==null||dryTemperature==null||ledger.modelCells()!=model.grid.count)
            throw new IllegalArgumentException("missing snow forcing input");
        this.model=model;this.temperature=dryTemperature;this.ledger=ledger;this.router=router;
        this.source=new Source(model.fingerprint(),router.identity(),
                Noise.mix(LedgerSnowForcing.POLICY_ID^dryTemperature.id()),model.grid.count);
    }
    /** True: the router is the only source of snow forcing. */
    public boolean ledgerSource(){return router!=null;}
    public Source source(){return source;}
    public PlanetSnowpackCheckpoint.Source checkpointSource(SurfaceSnowBudget.Policy snowPolicy) {
        if(snowPolicy==null)throw new IllegalArgumentException("missing snow policy");
        return new PlanetSnowpackCheckpoint.Source(source.modelFingerprint(),source.identity(),snowPolicy.id(),source.cells());
    }
    /** Retain the original preparation for recovery of an already staged migration. */
    public PreparedDay prepare(long dayStart) {
        return prepareFromRouter(dayStart,SeasonCalendar.identity(),false);
    }

    /** Pre-journal sparse alignment. Count each deposit once and weight its temperature by time covered. */
    public PreparedDay prepareForAlignment(long dayStart,SeasonCalendar calendar) {
        if(calendar==null)throw new IllegalArgumentException("missing snow calendar");
        return prepareFromRouter(dayStart,calendar,true);
    }

    /** Number of the day's 1,200-tick slices the router answers from a closed ledger slice (the rest are credited dry). */
    public int ledgerSlicesOf(long dayStart) {
        if(router==null)throw new IllegalStateException("not a router source");
        int held=0;
        for(long from=dayStart;from<dayStart+Year.TICKS_A_DAY;from+=PrecipitationRouter.SLICE)if(ledgerSliceAt(from)!=null)held++;
        return held;
    }
    private org.realisticworldgen.planet.atmosphere.LedgerSlice ledgerSliceAt(long from) {
        return router.modeAt(from)==PrecipitationRouter.Mode.LEDGER?router.slice(from):null;
    }
    private PreparedDay prepareFromRouter(long dayStart,SeasonCalendar calendar,boolean alignment) {
        if(dayStart<0||dayStart%Year.TICKS_A_DAY!=0)throw new IllegalArgumentException("snow forcing requires a day boundary");
        if(router==null)throw new IllegalStateException("the old storm authority no longer prepares snow days");
        int cells=source.cells();int slices=(int)(Year.TICKS_A_DAY/PrecipitationRouter.SLICE);
        double[] total=new double[cells],liquid=new double[cells],sumT=new double[cells],rain=new double[cells];
        int dry=0;
        for(int k=0;k<slices;k++) {
            var closed=ledgerSliceAt(dayStart+(long)k*PrecipitationRouter.SLICE);
            if(closed==null){dry++;continue;}
            int slots=1;
            if(alignment) {
                if(!PlanetSnowpackCheckpoint.validSpan(closed.startTick(),closed.endTick()))
                    throw new IllegalArgumentException("invalid snow alignment span");
                slots=(int)(closed.durationTicks()/PrecipitationRouter.SLICE);
                k+=slots-1;
            }
            var forcing=ledger.prepare(closed);
            for(int cell=0;cell<cells;cell++) {
                double t=forcing.totalMm(cell);total[cell]+=t;liquid[cell]+=t*forcing.rainFraction(cell);
                sumT[cell]+=slots*forcing.columnCelsius(cell);
            }
        }
        long morning=dayStart+temperature.morningOffsetTicks(),night=dayStart+temperature.nightOffsetTicks();
        long morningDate=calendar.seasonTick(morning),nightDate=calendar.seasonTick(night);
        for(int cell=0;cell<cells;cell++) {
            if(dry>0) {
                double[] block=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
                double a=SurfaceMicroclimate.sampleAtSeason(model,block[0],block[1],morning,0,morningDate,0,0).surfaceCelsius();
                double b=SurfaceMicroclimate.sampleAtSeason(model,block[0],block[1],night,0,nightDate,0,0).surfaceCelsius();
                sumT[cell]+=dry*(a+b)*.5;
            }
            sumT[cell]/=slices;rain[cell]=total[cell]>0?Math.min(1,liquid[cell]/total[cell]):0;
        }
        return new PreparedDay(source,dayStart,total,rain,sumT);
    }
    /**
     * The snow forcing of one hydrology span {@code [from,from+ticks)} of a router source (LW-12): the closed ledger slice
     * when the span is exactly that slice, otherwise dry weather (a GAP span, or a slice the ledger no longer holds) with
     * the surface-microclimate temperature of the span's middle, exactly as {@link #prepare} credits a slice it cannot answer.
     */
    public PlanetSnowpackCheckpoint.Forcing sliceForcing(long from,long ticks) {
        if(router==null)throw new IllegalStateException("not a router source");
        if(from<0||ticks<=0||from%PrecipitationRouter.SLICE!=0||ticks%PrecipitationRouter.SLICE!=0)
            throw new IllegalArgumentException("snow slice forcing needs whole 1,200-tick slices");
        var closed=ticks==PrecipitationRouter.SLICE?ledgerSliceAt(from):null;
        if(closed!=null)return ledger.prepare(closed);
        long middle=from+ticks/2;
        return cell->{
            double[] block=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
            return new PlanetSnowpackCheckpoint.Day(new CellPrecipitation(0,0),
                    SurfaceMicroclimate.sample(model,block[0],block[1],middle,0,0).surfaceCelsius());
        };
    }
    /** Caller owns the executor; no mutable world or chunk state is captured. */
    public CompletableFuture<PreparedDay> prepareAsync(long dayStart,Executor executor) {
        if(executor==null)throw new IllegalArgumentException("missing snow forcing executor");
        return CompletableFuture.supplyAsync(()->prepare(dayStart),executor);
    }
}
