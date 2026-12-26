package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/** Deterministic full-field canopy parameters from the planet's authored vegetation and the precipitation ledger's slices. */
public final class ModelCanopyForcing {
    private static final long LEDGER_POLICY_VERSION=0x43414e4f50593032L;
    public interface WindSource {double speedMps(int cell,long dayStart);long policyId();}
    public record Profile(Ecoregions.Zone zone,double annualCover,double capacityMm,double deciduousness) {}
    public record DailyCell(CellPrecipitation precipitation,double cover,double capacityMm,double drainFraction,
                            double evaporationDemandMm,double seasonalTemperature,double solarFraction,double windMps) {}
    private final PlanetModel model;
    private final PhysicalPrecipitationEvents.SourcePolicy precipitation;
    private final WindSource wind;
    private final float[] annualCover,capacity,deciduous;private final Ecoregions.Zone[] zones;
    private final long policyId;

    /** The identity binds the router lineage of the ledger the slices come from. */
    private ModelCanopyForcing(PlanetModel model,PhysicalPrecipitationEvents.SourcePolicy precipitation,WindSource wind,
                              ForkJoinPool workers,long policyId,IntPredicate needsProfile) {
        if(model==null||precipitation==null||wind==null)throw new IllegalArgumentException("model canopy authority required");
        this.model=model;this.precipitation=precipitation;this.wind=wind;int n=model.grid.count;
        this.policyId=policyId;
        annualCover=new float[n];capacity=new float[n];deciduous=new float[n];zones=new Ecoregions.Zone[n];
        var eco=model.ecoregions();
        workers.submit(()->IntStream.range(0,n).parallel().forEach(cell->{
            if(!needsProfile.test(cell))return;
            int face=model.grid.face(cell);double u=model.grid.u(cell),v=model.grid.v(cell);
            double[] block=model.grid.block(face,model.grid.x(cell),model.grid.z(cell));var sample=model.sampleFace(face,u,v);
            var region=eco.at(face,u,v,block[0],block[1],sample);zones[cell]=region.zone();
            double cover=cover(region);annualCover[cell]=(float)cover;
            capacity[cell]=(float)(cover==0?0:Math.min(CanopySurfacePrecipitation.MAX_CANOPY_STORAGE_MM,
                .22+1.55*cover*(.65+.35*region.maturity())));
            deciduous[cell]=(float)(region.zone().band==2&&region.zone().forest()?region.autumn():0);
        })).join();
    }

    /**
     * Builds the immutable full-field authority of a LEDGER level: slice forcing
     * ({@link #slice(LedgerSlice,AtmosGrid)}) is the only forcing. {@code authorityId} is the router's
     * lineage; the identity binds it so a consumer never reuses a checkpoint across authorities.
     */
    public static CompletableFuture<ModelCanopyForcing> buildLedgerAsync(PlanetModel model,long authorityId,
            PhysicalPrecipitationEvents.SourcePolicy precipitation,WindSource wind,ForkJoinPool workers) {
        if(workers==null)throw new IllegalArgumentException("canopy build workers required");
        return CompletableFuture.supplyAsync(()->new ModelCanopyForcing(model,precipitation,wind,workers,
            ledgerPolicyId(model==null?0:model.fingerprint(),authorityId,precipitation,wind),cell->true),workers);
    }

    /** Only for advancing this captured slice. With no liquid deposit and no retained water,
     * interception, drainage and evaporation are exactly zero for every canopy profile.
     * Snow bypasses interception. Keep every cell in the budget pass, including its snow.
     * Never expose these partial profiles through the reusable ledger API. */
    static FullFieldCanopyWater.DayForcing runoffField(CanopyPreparedSliceCoordinator.Request request,ForkJoinPool workers) {
        var model=request.model();
        var previous=request.previous();
        var snapshot=request.snapshot();
        long policy=ledgerPolicyId(model.fingerprint(),snapshot.authorityId(),request.precipitation(),request.wind());
        if(policy!=snapshot.forcingPolicyId())
            throw new IllegalArgumentException("canopy forcing identity changed on worker");
        if(previous.cellCount()!=model.grid.count)throw new IllegalArgumentException("canopy and runoff cell counts differ");
        int[] wet=request.slice().cells();
        float[] liquid=request.slice().liquid();
        var forcing=new ModelCanopyForcing(model,request.precipitation(),request.wind(),workers,policy,cell->{
            if(previous.retainedMm(cell)!=0)return true;
            int k=Arrays.binarySearch(wet,cell);
            return k>=0&&liquid[k]!=0;
        });
        return forcing.slice(request.slice(),request.atmos());
    }

    public static long ledgerPolicyId(long modelFingerprint,long authorityId,
            PhysicalPrecipitationEvents.SourcePolicy precipitation,WindSource wind) {
        if(precipitation==null||wind==null)throw new IllegalArgumentException("complete canopy authority required");
        long identity=Noise.mix(LEDGER_POLICY_VERSION^modelFingerprint);identity=Noise.mix(identity^authorityId);
        identity=Noise.mix(identity^precipitation.hashCode());return Noise.mix(identity^wind.policyId());
    }

    public Profile profile(int cell) {checkCell(cell);return new Profile(zones[cell],annualCover[cell],capacity[cell],deciduous[cell]);}

    /** The shared parameter formulas: {@code liquidDayMm} is the liquid depth as a per-day rate (the slice depth as a daily-rate equivalent). */
    private DailyCell assemble(int cell,CellPrecipitation rain,double liquidDayMm,double temperature,double solar,
                               double windMps,double cover) {
        double cap=capacity[cell]*(annualCover[cell]<=0?0:cover/annualCover[cell]);
        double windShare=Noise.clamp(windMps/20,0,1),wet=cap<=0?0:Noise.clamp(liquidDayMm/Math.max(.1,cap),0,1);
        double drain=cover<=0?0:Noise.clamp(.08+.30*wet+.18*windShare,.05,.72);
        double cloud=1-.45*Noise.clamp(liquidDayMm/10,0,1);
        double warmth=Noise.clamp((temperature+.25)/1.25,0,1);
        double evaporation=cover*(.035+.16*solar+.09*warmth+.08*windShare)*cloud;
        return new DailyCell(rain,cover,cap,drain,Math.min(cap,evaporation),temperature,solar,windMps);
    }

    /**
     * Canopy parameters of one model cell over one ledger slice: the deposits of the slice at the cell, and sun, wind and
     * temperature from the slice means of the atmos cell that contains it (a mean that is NaN, a cell no step sampled,
     * falls back to the seasonal climatology for the slice midpoint). Drain and evaporation demand are per-DAY
     * rates, built from the slice depth as a daily-rate equivalent, so {@link FullFieldCanopyWater#stepSlice} scales them
     * to the slice length. The slice temperature is converted from Celsius to the model's {@code 15 + 20 t} units.
     */
    public DailyCell slice(int cell,LedgerSlice slice,AtmosGrid atmos) {
        checkCell(cell);checkSlice(slice,atmos);
        long duration=slice.durationTicks(),mid=slice.startTick()+duration/2;
        int day=(int)(Math.floorMod(mid,Year.TICKS)/Year.TICKS_A_DAY);
        int a=atmos.atmosOfModel(cell);
        int k=Arrays.binarySearch(slice.cells(),cell);
        double liquid=k<0?0:slice.liquid()[k],solid=k<0?0:slice.solid()[k];
        double total=liquid+solid;
        var rain=total<=0?new CellPrecipitation(0,0):new CellPrecipitation(total,Noise.clamp(liquid/total,0,1));
        double perDay=Year.TICKS_A_DAY/(double)duration;
        int slot=Math.min(precipitation.slots()-1,(int)Math.floor((day+.5)*precipitation.slots()/Year.DAYS));
        double meanTs=slice.meanTs()[a];
        double temperature=Double.isFinite(meanTs)?(meanTs-15)/20
            :PhysicalPrecipitationEvents.seasonalTemperature(model,precipitation,cell,slot);
        double latitude=model.grid.latitude(cell),shifted=latitude<0?(day+.5)/Year.DAYS+.5:(day+.5)/Year.DAYS;
        double summer=.5-.5*Math.cos(2*Math.PI*shifted);
        double seasonalSolar=Noise.clamp(.22+.18*(1-Math.abs(latitude))+.60*summer*(.35+.65*(1-Math.abs(latitude))),0,1);
        double meanSun=slice.meanSun()[a];double solar=Double.isFinite(meanSun)?Noise.clamp(meanSun,0,1):seasonalSolar;
        double vx=slice.meanVx()[a],vz=slice.meanVz()[a];double windMps=Double.isFinite(vx)&&Double.isFinite(vz)
            ?Math.min(45,Math.hypot(vx,vz)):Math.min(45,Math.max(0,wind.speedMps(cell,Math.floorDiv(mid,Year.TICKS_A_DAY)*Year.TICKS_A_DAY)));
        double leafWarmth=Noise.smooth(Noise.clamp((temperature-(precipitation.allSnowTemperature()-.08))/.35,0,1));
        double cover=annualCover[cell]*(1-deciduousLoss(cell)*(1-leafWarmth));
        return assemble(cell,rain,liquid*perDay,temperature,solar,windMps,cover);
    }

    /** A whole-field forcing for one ledger slice; each cell is read once by {@link FullFieldCanopyWater#stepSlice}. */
    public FullFieldCanopyWater.DayForcing slice(LedgerSlice slice,AtmosGrid atmos) {
        checkSlice(slice,atmos);
        return cell->{var d=slice(cell,slice,atmos);return new FullFieldCanopyWater.CellForcing(
            d.precipitation(),d.cover(),d.capacityMm(),d.drainFraction(),d.evaporationDemandMm());};
    }

    private void checkSlice(LedgerSlice slice,AtmosGrid atmos) {
        if(slice==null||atmos==null)throw new IllegalArgumentException("canopy slice forcing needs a slice and the atmos grid");
        long d=slice.durationTicks();
        if(slice.startTick()<0||d<=0||d>Year.TICKS_A_DAY||d%FullFieldCanopyWater.CURSOR_QUANTUM!=0
                ||slice.startTick()%FullFieldCanopyWater.CURSOR_QUANTUM!=0)
            throw new IllegalArgumentException("canopy slice must start and last whole 1,200-tick slices, at most one day");
        long modelCells=(long)atmos.faces()*atmos.modelResolution()*atmos.modelResolution();
        if(modelCells!=model.grid.count||slice.meanTs().length!=atmos.count())
            throw new IllegalArgumentException("slice and atmos grid do not match the canopy model");
    }

    public long policyId(){return policyId;}
    public long bytes(){return (long)model.grid.count*(3*Float.BYTES+8);}

    private double deciduousLoss(int cell){return .78*deciduous[cell];}
    public static WindSource prevailingWind(PlanetModel model) {
        if(model==null)throw new IllegalArgumentException("model canopy authority required");
        long policy=Noise.mix(0x5052455657494e44L^model.fingerprint());
        return new WindSource() {
            public double speedMps(int cell,long dayStart){return Winds.speed(model,model.grid.face(cell),model.grid.u(cell),model.grid.v(cell));}
            public long policyId(){return policy;}
        };
    }
    private static double cover(Ecoregions.Region region) {
        var zone=region.zone();
        if(zone==Ecoregions.Zone.MANGROVE)return .78;
        if(zone==Ecoregions.Zone.MONTANE_WOODLAND)return .30;
        if(zone.forest())return Noise.clamp(.57+.30*region.maturity(),0,1);
        if(zone.lattice()&&zone.band>=1&&zone.pos==2)return Noise.clamp(.16+.22*region.maturity(),0,.42);
        return 0;
    }
    private void checkCell(int cell){if(cell<0||cell>=model.grid.count)throw new IllegalArgumentException("canopy cell outside model");}
}
