package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;

/**
 * Slice sibling of {@link CanopyPreparedDayCoordinator}: off-thread preparation and a server-thread acceptance barrier
 * for one immutable canopy-filtered runoff slice. A request captures one {@link LedgerSlice}. The accepted cursor is
 * monotone in slice start, so a completion can never credit a slice twice or go back in time.
 */
public final class CanopyPreparedSliceCoordinator {
    /**
     * {@code authorityId} is the router lineage; {@code sliceDigest} is the content digest of the ledger slice.
     */
    public record Snapshot(String sourceId,long modelFingerprint,long authorityId,int precipitationPolicyId,
                           long windPolicyId,long forcingPolicyId,long sliceStart,long sliceTicks,long canopyCursor,
                           int cellCount,long sliceDigest) {
        public Snapshot {
            if(sourceId==null||sourceId.isBlank()||sourceId.length()>80||sliceStart<0
                    ||sliceStart%FullFieldCanopyWater.CURSOR_QUANTUM!=0||sliceTicks<=0||sliceTicks>Year.TICKS_A_DAY
                    ||sliceTicks%FullFieldCanopyWater.CURSOR_QUANTUM!=0||canopyCursor!=sliceStart||cellCount<1
                    ||cellCount>FullFieldCanopyWater.MAX_CELLS)
                throw new IllegalArgumentException("invalid canopy prepared-slice authority snapshot");
        }
    }
    public record Request(Snapshot snapshot,PlanetModel model,AtmosGrid atmos,LedgerSlice slice,
                          PhysicalPrecipitationEvents.SourcePolicy precipitation,ModelCanopyForcing.WindSource wind,
                          FullFieldCanopyWater.State previous) {
        public Request {
            if(snapshot==null||model==null||atmos==null||slice==null||precipitation==null||wind==null||previous==null)
                throw new IllegalArgumentException("complete canopy request required: a ledger slice and the atmos grid");
        }
    }
    public record Candidate(Snapshot snapshot,long forcingPolicyId,FullFieldCanopyRunoffSlice.Prepared prepared) {}
    public record Authorization(Snapshot snapshot,FullFieldCanopyRunoffSlice.Prepared prepared) {}

    private Snapshot accepted;private Authorization pending;private long acceptedStart=-1;

    /** Captures one closed ledger slice and the exact immutable canopy cursor before any worker is launched. */
    public static Request captureSlice(String sourceId,long cachedModelFingerprint,long routerIdentity,PlanetModel model,
            AtmosGrid atmos,PhysicalPrecipitationEvents.SourcePolicy precipitation,ModelCanopyForcing.WindSource wind,
            LedgerSlice slice,FullFieldCanopyWater.State previous) {
        if(model==null||atmos==null||precipitation==null||wind==null||slice==null||previous==null)
            throw new IllegalArgumentException("complete canopy prepared-slice capture required");
        long forcingPolicy=ModelCanopyForcing.ledgerPolicyId(cachedModelFingerprint,routerIdentity,precipitation,wind);
        var snapshot=new Snapshot(sourceId,cachedModelFingerprint,routerIdentity,precipitation.hashCode(),wind.policyId(),
            forcingPolicy,slice.startTick(),slice.durationTicks(),previous.endTick(),model.grid.count,sliceDigest(slice));
        checkSource(snapshot,previous);
        return new Request(snapshot,model,atmos,slice,precipitation,wind,previous);
    }

    private static void checkSource(Snapshot snapshot,FullFieldCanopyWater.State previous) {
        if(previous.cellCount()!=snapshot.cellCount())throw new IllegalArgumentException("canopy capture field size changed");
        var authority=new FullFieldCanopyRunoffDay.Authority(snapshot.sourceId(),snapshot.modelFingerprint(),snapshot.forcingPolicyId());
        if(!previous.sourceId().equals(authority.checkpointSource()))
            throw new IllegalArgumentException("captured canopy source does not match complete forcing identity");
    }

    /** Content digest of a slice: ticks and every array bit, so a recomputed or compacted slice cannot pass for this one. */
    public static long sliceDigest(LedgerSlice slice) {
        long h=Noise.mix(slice.startTick()^Noise.mix(slice.endTick()));
        for(int c:slice.cells())h=Noise.mix(h^c);
        for(float v:slice.liquid())h=Noise.mix(h^Float.floatToRawIntBits(v));
        for(float v:slice.solid())h=Noise.mix(h^Float.floatToRawIntBits(v));
        for(float[] means:new float[][]{slice.meanTs(),slice.meanRh(),slice.meanVx(),slice.meanVz(),slice.meanSun(),slice.meanCloudLow()})
            for(float v:means)h=Noise.mix(h^Float.floatToRawIntBits(v));
        return h==0?1:h;
    }

    /** Worker-only pure computation. Neither this method nor its completion mutates SavedData. */
    public static CompletableFuture<Candidate> prepareAsync(Request request,ForkJoinPool workers) {
        if(request==null||workers==null)throw new IllegalArgumentException("canopy request and workers required");
        var snapshot=request.snapshot();
        var built=ModelCanopyForcing.buildLedgerAsync(request.model(),snapshot.authorityId(),request.precipitation(),request.wind(),workers);
        return built.thenApplyAsync(forcing->{
            if(forcing.policyId()!=snapshot.forcingPolicyId())
                throw new IllegalArgumentException("canopy forcing identity changed on worker");
            var authority=new FullFieldCanopyRunoffDay.Authority(snapshot.sourceId(),snapshot.modelFingerprint(),forcing.policyId());
            var field=forcing.slice(request.slice(),request.atmos());
            var prepared=FullFieldCanopyRunoffSlice.prepare(new WeatherRunoffAdapter(request.model()),authority,
                snapshot.sliceStart(),snapshot.sliceTicks(),request.previous(),field);
            return new Candidate(snapshot,forcing.policyId(),prepared);
        },workers);
    }

    /** Server-thread phase one. This does not advance the accepted cursor; durable installation must happen next. */
    public synchronized Optional<Authorization> authorize(Candidate candidate,Snapshot current) {
        if(candidate==null||current==null||!candidate.snapshot().equals(current)||current.sliceStart()<=acceptedStart
                ||accepted!=null&&accepted.equals(current))
            return Optional.empty();
        var prepared=candidate.prepared();var authority=prepared.authority();
        if(prepared.sliceStart()!=current.sliceStart()||prepared.sliceTicks()!=current.sliceTicks()
                ||authority.modelFingerprint()!=current.modelFingerprint()
                ||authority.forcingPolicyId()!=candidate.forcingPolicyId()
                ||candidate.forcingPolicyId()!=current.forcingPolicyId()
                ||!authority.sourceId().equals(current.sourceId())||prepared.budgetCount()!=current.cellCount())
            return Optional.empty();
        if(pending!=null&&pending.snapshot().equals(current)&&pending.prepared()==prepared)
            return Optional.of(pending);
        pending=new Authorization(current,prepared);
        return Optional.of(pending);
    }

    /** Server-thread phase two, called only after the matching checkpoint is durably installed. */
    public synchronized void commit(Authorization authorization) {
        if(authorization==null||pending!=authorization)
            throw new IllegalArgumentException("canopy authorization is not pending");
        accepted=pending.snapshot();acceptedStart=accepted.sliceStart();pending=null;
    }
}
