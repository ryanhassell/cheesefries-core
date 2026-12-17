package org.realisticworldgen.planet;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Off-thread one-day (or, on a LEDGER level, one-slice) preparation; it owns no live clock, persistence, projection, or
 * runoff routing. The slice overloads take a {@link LedgerSnowForcing.Slice} and prepare exactly its span; blowing snow
 * runs only on the slice that ends a weather day (calm on every other slice), because transport is a daily process
 * driven by the day's mean low-level wind.
 */
public final class PlanetSnowDailyCoordinator {
    public record WindDay(SurfaceBlowingSnow.Policy policy,Map<Integer,PlanetBlowingSnowBridge.Factors> selected,
                          List<SurfaceBlowingSnow.Link> links,Map<Integer,Double> obstacles,double windX,double windZ,
                          PlanetBlowingSnowForcing.Day spatial) {
        public WindDay(SurfaceBlowingSnow.Policy policy,Map<Integer,PlanetBlowingSnowBridge.Factors> selected,
                       List<SurfaceBlowingSnow.Link> links,Map<Integer,Double> obstacles,double windX,double windZ) {
            this(policy,selected,links,obstacles,windX,windZ,null);
        }
        public WindDay {
            if(policy==null||selected==null||links==null||obstacles==null||!Double.isFinite(windX)||!Double.isFinite(windZ))
                throw new IllegalArgumentException("invalid complete snow wind day");
            if(spatial!=null&&(!selected.isEmpty()||!links.isEmpty()||!obstacles.isEmpty()||windX!=0||windZ!=0))
                throw new IllegalArgumentException("spatial snow wind day cannot also contain a bounded selection");
            selected=Map.copyOf(selected);links=List.copyOf(links);obstacles=Map.copyOf(obstacles);
        }
        public static WindDay calm(){return new WindDay(SurfaceBlowingSnow.Policy.temperate(),Map.of(),List.of(),Map.of(),0,0);}
        public static WindDay spatial(SurfaceBlowingSnow.Policy policy,PlanetBlowingSnowForcing.Day spatial) {
            if(spatial==null)throw new IllegalArgumentException("missing spatial snow wind forcing");
            return new WindDay(policy,Map.of(),List.of(),Map.of(),0,0,spatial);
        }
    }
    @FunctionalInterface public interface WindSource {WindDay day(PlanetSnowpackCheckpoint.Snapshot thermalState);}
    public record Request(long bridgeFingerprint,long sourceIdentity,long fromTick,long toTick,long migrationIdentity) {
        public Request {
            if(bridgeFingerprint==0||!PlanetSnowpackCheckpoint.validSpan(fromTick,toTick)||migrationIdentity==0)
                throw new IllegalArgumentException("invalid complete snow day request");
        }
    }
    public record Prepared(Request request,long forcingFingerprint,long windTransactionIdentity,
                           SnowRunoffBridge.PreparedDay day,long identity) {
        public Prepared {
            if(request==null||day==null||forcingFingerprint==0||windTransactionIdentity==0
                    ||day.sourceIdentity()!=request.sourceIdentity()||day.fromTick()!=request.fromTick()
                    ||day.toTick()!=request.toTick()||identity!=PlanetSnowDailyCoordinator.identity(request,forcingFingerprint,windTransactionIdentity,day))
                throw new IllegalArgumentException("invalid prepared complete snow day");
        }
    }

    private final PlanetSnowForcingAdapter forcing;private final PlanetSnowpackCheckpoint.Source expectedSource;
    private final SurfaceSnowBudget.Policy snowPolicy;
    private final AtomicBoolean inFlight=new AtomicBoolean();
    public PlanetSnowDailyCoordinator(PlanetSnowForcingAdapter forcing,SurfaceSnowBudget.Policy snowPolicy) {
        if(forcing==null||snowPolicy==null)throw new IllegalArgumentException("missing complete snow coordinator input");
        this.forcing=forcing;this.snowPolicy=snowPolicy;this.expectedSource=forcing.checkpointSource(snowPolicy);
    }
    /**
     * A coordinator that prepares ledger slices only (no catalog adapter): the snowpack source is given by the caller
     * and the day-long prepareAsync overload is refused.
     */
    public PlanetSnowDailyCoordinator(PlanetSnowpackCheckpoint.Source source,SurfaceSnowBudget.Policy snowPolicy) {
        if(source==null||snowPolicy==null||source.snowPolicyId()!=snowPolicy.id())
            throw new IllegalArgumentException("missing complete snow coordinator input");
        this.forcing=null;this.snowPolicy=snowPolicy;this.expectedSource=source;
    }

    public CompletableFuture<Prepared> prepareAsync(SnowRunoffBridge.State current,WindSource wind,Executor executor) {
        if(forcing==null)throw new IllegalStateException("this coordinator prepares ledger slices only");
        if(current==null||wind==null||executor==null||!current.snow().source().equals(expectedSource))
            throw new IllegalArgumentException("complete snow coordinator source mismatch");
        if(!inFlight.compareAndSet(false,true))throw new IllegalStateException("complete snow day preparation already in flight");
        try {
            return CompletableFuture.supplyAsync(()->prepare(current,request(current,Year.TICKS_A_DAY),wind),executor).whenComplete((ignored,error)->inFlight.set(false));
        } catch(RuntimeException e) {inFlight.set(false);throw e;}
    }

    /**
     * Slice overload: prepares the ledger slice from slice.fromTick to slice.toTick, which must start at the bridge's
     * cursor. The wind source is asked only when the slice ends a weather day (its snapshot is then the day's);
     * every other slice is calm. The span is the slice length, so a day-long slice is today's day.
     */
    public CompletableFuture<Prepared> prepareAsync(SnowRunoffBridge.State current,WindSource wind,Executor executor,
                                                    LedgerSnowForcing.Slice slice) {
        if(current==null||wind==null||executor==null||slice==null||!current.snow().source().equals(expectedSource)
                ||slice.fromTick()!=current.snow().nextWeatherTick()
                ||!PlanetSnowpackCheckpoint.validSpan(slice.fromTick(),slice.toTick())
                ||slice.cells()!=current.snow().cells())
            throw new IllegalArgumentException("complete snow coordinator slice mismatch");
        if(!inFlight.compareAndSet(false,true))throw new IllegalStateException("complete snow day preparation already in flight");
        try {
            return CompletableFuture.supplyAsync(()->prepareSlice(current,request(current,slice.lengthTicks()),wind,slice),executor)
                    .whenComplete((ignored,error)->inFlight.set(false));
        } catch(RuntimeException e) {inFlight.set(false);throw e;}
    }

    /** Server-thread seam: stale or changed bridge state cannot accept off-thread work. */
    public SnowRunoffBridge.PreparedDay accept(SnowRunoffBridge.State current,Prepared prepared) {
        if(current==null||prepared==null||!request(current,prepared.request().toTick()-prepared.request().fromTick()).equals(prepared.request())
                ||prepared.identity()!=identity(prepared.request(),prepared.forcingFingerprint(),prepared.windTransactionIdentity(),prepared.day()))
            throw new IllegalArgumentException("stale complete snow day preparation");
        return prepared.day();
    }

    /** O(1) server-thread acceptance for a caller that retained the exact immutable bridge object dispatched to the worker. */
    public SnowRunoffBridge.PreparedDay acceptUnchangedReference(SnowRunoffBridge.State current,
                                                                  SnowRunoffBridge.State captured,Prepared prepared) {
        if(current==null||captured==null||prepared==null||current!=captured)
            throw new IllegalArgumentException("full snow bridge changed while preparation was in flight");
        var request=prepared.request();
        if(request.sourceIdentity()!=current.snow().source().identity()
                ||request.fromTick()!=current.snow().nextWeatherTick()
                ||!PlanetSnowpackCheckpoint.validSpan(request.fromTick(),request.toTick())
                ||request.migrationIdentity()!=current.migrationIdentity()
                ||prepared.day().sourceIdentity()!=request.sourceIdentity()
                ||prepared.day().fromTick()!=request.fromTick()||prepared.day().toTick()!=request.toTick()
                ||prepared.day().snow().initial()!=current.snow())
            throw new IllegalArgumentException("stale complete snow day reference");
        return prepared.day();
    }

    private Prepared prepare(SnowRunoffBridge.State current,Request request,WindSource windSource) {
        var forcingDay=forcing.prepare(request.fromTick());
        var thermal=SnowRunoffBridge.prepare(snowPolicy,current,forcingDay);
        return finish(request,windSource,thermal,forcingDay.fingerprint(),true);
    }
    private Prepared prepareSlice(SnowRunoffBridge.State current,Request request,WindSource windSource,LedgerSnowForcing.Slice slice) {
        var thermal=SnowRunoffBridge.prepare(snowPolicy,current,slice,slice.lengthTicks());
        return finish(request,windSource,thermal,slice.fingerprint(),request.toTick()%Year.TICKS_A_DAY==0);
    }
    private Prepared finish(Request request,WindSource windSource,SnowRunoffBridge.PreparedDay thermal,
                            long forcingFingerprint,boolean askWind) {
        WindDay wind=askWind?windSource.day(thermal.snow().state()):WindDay.calm();
        if(wind==null)throw new IllegalArgumentException("missing complete snow wind forcing");
        var transport=wind.spatial()==null
                ?PlanetBlowingSnowBridge.prepare(wind.policy(),thermal.snow().state(),wind.selected(),wind.links(),
                    wind.obstacles(),wind.windX(),wind.windZ())
                :PlanetBlowingSnowBridge.prepareSpatial(wind.policy(),thermal.snow().state(),wind.spatial());
        var finalMelt=new PlanetSnowpackCheckpoint.MeltDay(thermal.snow().initial(),transport.result(),thermal.snow().meltMm(),
                thermal.snow().totalMeltMm(),thermal.snow().balanceErrorMm()+transport.balanceErrorMm());
        var day=new SnowRunoffBridge.PreparedDay(thermal.sourceIdentity(),thermal.fromTick(),thermal.toTick(),finalMelt,
                thermal.meltDigest(),thermal.massErrorMm()+transport.balanceErrorMm());
        return prepared(request,forcingFingerprint,transport.identity(),day);
    }
    private static Request request(SnowRunoffBridge.State state,long lengthTicks) {
        long hash=PlanetBlowingSnowBridge.fingerprint(state.snow());
        hash=mix(hash,state.runoffAuthority());hash=mix(hash,state.runoffCreditedThroughTick());
        hash=mix(hash,state.runoffStateFingerprint());hash=mix(hash,state.migrationIdentity());if(hash==0)hash=1;
        return new Request(hash,state.snow().source().identity(),state.snow().nextWeatherTick(),
                state.snow().nextWeatherTick()+lengthTicks,state.migrationIdentity());
    }
    private static Prepared prepared(Request request,long forcing,long wind,SnowRunoffBridge.PreparedDay day) {
        return new Prepared(request,forcing,wind,day,identity(request,forcing,wind,day));
    }
    private static long identity(Request request,long forcing,long wind,SnowRunoffBridge.PreparedDay day) {
        long hash=request.bridgeFingerprint();hash=mix(hash,forcing);hash=mix(hash,wind);hash=mix(hash,day.meltDigest());
        hash=mix(hash,PlanetBlowingSnowBridge.fingerprint(day.snow().state()));return hash==0?1:hash;
    }
    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
}
