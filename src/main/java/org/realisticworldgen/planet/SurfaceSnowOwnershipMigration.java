package org.realisticworldgen.planet;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** Pure day-boundary transfer from sparse physical snow into the complete-planet authority. */
public final class SurfaceSnowOwnershipMigration {
    public static final int MAX_CATCH_UP_DAYS_PER_CELL=4;
    @FunctionalInterface public interface PreparedDays {PlanetSnowForcingAdapter.PreparedDay day(long dayStart);}
    public record CatchUp(Snapshot snapshot,int advancedCellDays) {
        public CatchUp {if(snapshot==null||advancedCellDays<0)throw new IllegalArgumentException("invalid snow migration catch-up");}
    }
    public record SparseSource(long modelFingerprint,long forcingPolicyId,SurfaceSnowBudget.Policy snowPolicy) {
        public SparseSource {if(snowPolicy==null)throw new IllegalArgumentException("missing sparse snow policy");}
    }
    public record Snapshot(SparseSource sparseSource,PlanetSnowpackCheckpoint.Snapshot physical,
                           Map<Integer,SurfaceSnowVisualLedger.State> visualMarkers,
                           double importedSweMm,long identity) {
        public Snapshot {
            if(sparseSource==null||physical==null||visualMarkers==null||!Double.isFinite(importedSweMm)||importedSweMm<0
                    ||sparseSource.modelFingerprint()!=physical.source().modelFingerprint()
                    ||sparseSource.snowPolicy().id()!=physical.source().snowPolicyId())
                throw new IllegalArgumentException("invalid surface snow migration snapshot");
            var copy=new TreeMap<Integer,SurfaceSnowVisualLedger.State>();
            visualMarkers.forEach((cell,markers)->{
                if(cell==null||cell<0||cell>=physical.cells()||markers==null||copy.putIfAbsent(cell,markers)!=null)
                    throw new IllegalArgumentException("invalid visual marker owner");
            });
            visualMarkers=Collections.unmodifiableMap(copy);
            double total=totalSwe(physical);
            if(Double.doubleToLongBits(total)!=Double.doubleToLongBits(importedSweMm)
                    ||identity!=SurfaceSnowOwnershipMigration.identity(sparseSource,physical,visualMarkers,importedSweMm))
                throw new IllegalArgumentException("surface snow migration content mismatch");
        }
    }

    private SurfaceSnowOwnershipMigration() {}

    /** Bounded canonical replay for sparse cells that have not yet reached the agreed migration day boundary. */
    public static CatchUp catchUpAndCapture(PlanetSnowpackCheckpoint.Source source,SparseSource sparseSource,long boundary,
                                            Map<Integer,SurfaceSnowBudget.State> sparsePhysical,
                                            Map<Integer,SurfaceSnowVisualLedger.State> visualMarkers,
                                            int maxDaysPerCell,PreparedDays days) {
        if(source==null||sparseSource==null||sparsePhysical==null||visualMarkers==null||days==null
                ||maxDaysPerCell<0||maxDaysPerCell>MAX_CATCH_UP_DAYS_PER_CELL||boundary<0||boundary%Year.TICKS_A_DAY!=0
                ||source.modelFingerprint()!=sparseSource.modelFingerprint()||source.snowPolicyId()!=sparseSource.snowPolicy().id())
            throw new IllegalArgumentException("invalid sparse snow catch-up input");
        var aligned=new TreeMap<Integer,SurfaceSnowBudget.State>();int advanced=0;
        for(var entry:sparsePhysical.entrySet()) {
            Integer cell=entry.getKey();var state=entry.getValue();
            if(cell==null||cell<0||cell>=source.cells()||state==null||state.nextWeatherTick()<0
                    ||state.nextWeatherTick()%Year.TICKS_A_DAY!=0||state.nextWeatherTick()>boundary)
                throw new IllegalArgumentException("invalid sparse snow catch-up cell");
            long trusted=SurfaceSnowBudget.initial(sparseSource.modelFingerprint(),sparseSource.forcingPolicyId(),cell,
                    sparseSource.snowPolicy(),state.nextWeatherTick()).sourceIdentity();
            if(state.sourceIdentity()!=trusted)throw new IllegalArgumentException("sparse snow catch-up source mismatch");
            long missing=(boundary-state.nextWeatherTick())/Year.TICKS_A_DAY;
            if(missing>maxDaysPerCell)throw new IllegalArgumentException("sparse snow catch-up bound exceeded");
            while(state.nextWeatherTick()<boundary) {
                long from=state.nextWeatherTick();var prepared=days.day(from);
                if(prepared==null||prepared.fromTick()!=from||prepared.toTick()!=from+Year.TICKS_A_DAY
                        ||prepared.source().identity()!=source.forcingPolicyId()||prepared.source().cells()!=source.cells())
                    throw new IllegalArgumentException("canonical snow forcing day mismatch");
                var forcing=prepared.cell(cell);state=SurfaceSnowBudget.advance(sparseSource.snowPolicy(),state,
                        from+Year.TICKS_A_DAY,forcing.precipitation(),forcing.meanSurfaceCelsius()).state();advanced=Math.addExact(advanced,1);
            }
            aligned.put(cell,state);
        }
        return new CatchUp(capture(source,sparseSource,boundary,aligned,visualMarkers),advanced);
    }

    public static Snapshot capture(PlanetSnowpackCheckpoint.Source source,SparseSource sparseSource,long boundary,
                                   Map<Integer,SurfaceSnowBudget.State> sparsePhysical,
                                   Map<Integer,SurfaceSnowVisualLedger.State> visualMarkers) {
        if(source==null||sparseSource==null||sparsePhysical==null||visualMarkers==null
                ||source.modelFingerprint()!=sparseSource.modelFingerprint()||source.snowPolicyId()!=sparseSource.snowPolicy().id()
                ||boundary<0||boundary%Year.TICKS_A_DAY!=0)
            throw new IllegalArgumentException("invalid surface snow migration input");
        var target=PlanetSnowpackCheckpoint.empty(source,boundary);var rebound=new TreeMap<Integer,SurfaceSnowBudget.State>();
        sparsePhysical.forEach((cell,state)->{
            if(cell==null||cell<0||cell>=source.cells()||state==null)throw new IllegalArgumentException("invalid sparse snow cell");
            long trusted=SurfaceSnowBudget.initial(sparseSource.modelFingerprint(),sparseSource.forcingPolicyId(),cell,
                    sparseSource.snowPolicy(),boundary).sourceIdentity();
            if(state.sourceIdentity()!=trusted||state.nextWeatherTick()!=boundary)
                throw new IllegalArgumentException("sparse snow source or cursor mismatch");
            var targetCell=target.state(cell);rebound.put(cell,new SurfaceSnowBudget.State(targetCell.sourceIdentity(),boundary,
                    state.storedSweMm(),state.cumulativeSnowfallSweMm(),state.cumulativeMeltMm(),
                    state.bulkDensityKgM3(),state.coldContentMJPerM2(),state.cumulativeTransportInMm(),state.cumulativeTransportOutMm()));
        });
        var physical=PlanetSnowpackCheckpoint.fromStates(source,boundary,rebound);
        var visuals=new TreeMap<Integer,SurfaceSnowVisualLedger.State>();visuals.putAll(visualMarkers);
        double imported=totalSwe(physical);
        return new Snapshot(sparseSource,physical,visuals,imported,identity(sparseSource,physical,visuals,imported));
    }

    /** Restart replay is accepted only when recapturing the exact same source, cursor, physical mass and markers. */
    public static Snapshot replay(Snapshot installed,PlanetSnowpackCheckpoint.Source source,SparseSource sparseSource,long boundary,
                                  Map<Integer,SurfaceSnowBudget.State> sparsePhysical,
                                  Map<Integer,SurfaceSnowVisualLedger.State> visualMarkers) {
        if(installed==null)throw new IllegalArgumentException("missing installed snow migration");
        var replay=capture(source,sparseSource,boundary,sparsePhysical,visualMarkers);
        if(installed.identity()!=replay.identity()||!installed.physical().source().equals(replay.physical().source())
                ||installed.physical().nextWeatherTick()!=replay.physical().nextWeatherTick())
            throw new IllegalArgumentException("surface snow migration replay differs from installed snapshot");
        return installed;
    }

    private static double totalSwe(PlanetSnowpackCheckpoint.Snapshot physical) {
        double total=0;for(int cell=0;cell<physical.cells();cell++)total+=physical.state(cell).storedSweMm();return total;
    }
    public static long sparseCellSource(Snapshot migration,int cell) {
        if(migration==null||cell<0||cell>=migration.physical().cells())throw new IllegalArgumentException("invalid sparse marker cell");
        return SurfaceSnowBudget.initial(migration.sparseSource().modelFingerprint(),migration.sparseSource().forcingPolicyId(),cell,
                migration.sparseSource().snowPolicy(),migration.physical().nextWeatherTick()).sourceIdentity();
    }

    private static long identity(SparseSource sparseSource,PlanetSnowpackCheckpoint.Snapshot physical,
                                 Map<Integer,SurfaceSnowVisualLedger.State> visuals,double imported) {
        long hash=(physical.source().identity()^physical.nextWeatherTick()^sparseSource.forcingPolicyId())*0x100000001b3L;
        for(int cell=0;cell<physical.cells();cell++) {
            var state=physical.state(cell);hash=mix(hash,state.sourceIdentity());hash=mix(hash,state.nextWeatherTick());
            hash=mix(hash,Double.doubleToRawLongBits(state.storedSweMm()));
            hash=mix(hash,Double.doubleToRawLongBits(state.cumulativeSnowfallSweMm()));
            hash=mix(hash,Double.doubleToRawLongBits(state.cumulativeMeltMm()));
            hash=mix(hash,Double.doubleToRawLongBits(state.bulkDensityKgM3()));
            hash=mix(hash,Double.doubleToRawLongBits(state.coldContentMJPerM2()));
            hash=mix(hash,Double.doubleToRawLongBits(state.cumulativeTransportInMm()));
            hash=mix(hash,Double.doubleToRawLongBits(state.cumulativeTransportOutMm()));
        }
        for(var cell:visuals.entrySet()) {hash=mix(hash,cell.getKey());for(var marker:cell.getValue().layers().entrySet()) {
            hash=mix(hash,marker.getKey());hash=mix(hash,marker.getValue());
        }}
        hash=mix(hash,Double.doubleToRawLongBits(imported));return hash==0?1:hash;
    }
    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
}
