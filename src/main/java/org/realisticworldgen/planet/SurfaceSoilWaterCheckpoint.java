package org.realisticworldgen.planet;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Atomic checkpoint for shallow surface, root-zone, and shallow-groundwater water. */
public final class SurfaceSoilWaterCheckpoint {
    public static final int SCHEMA=2,LEGACY_SCHEMA=1,MAX_CELLS=4096,MAX_SOURCE_LENGTH=128;
    public static final double MAX_SURFACE_STORAGE_MM=100,MAX_SOIL_STORAGE_MM=1000;

    public record Cell(long id,long endSecond,double surfaceStorageMm,double soilStorageMm,
                       double groundwaterStorageMm,double cumulativeDrainageInMm,
                       double cumulativeCapillaryReturnMm,double cumulativeDeepRechargeMm) {
        public Cell {
            if(id<0||endSecond<0||!finite(surfaceStorageMm,soilStorageMm,groundwaterStorageMm,
                    cumulativeDrainageInMm,cumulativeCapillaryReturnMm,cumulativeDeepRechargeMm)
                    ||surfaceStorageMm<0||surfaceStorageMm>MAX_SURFACE_STORAGE_MM
                    ||soilStorageMm<0||soilStorageMm>MAX_SOIL_STORAGE_MM||groundwaterStorageMm<0
                    ||cumulativeDrainageInMm<0||cumulativeCapillaryReturnMm<0||cumulativeDeepRechargeMm<0)
                throw new IllegalArgumentException("invalid combined water cell");
            double owned=groundwaterStorageMm+cumulativeCapillaryReturnMm+cumulativeDeepRechargeMm;
            if(Math.abs(cumulativeDrainageInMm-owned)>tolerance(cumulativeDrainageInMm))
                throw new IllegalArgumentException("combined water cell does not conserve groundwater");
        }
        /** Compatibility constructor: old in-memory callers begin with no groundwater at this exact cursor. */
        public Cell(long id,long endSecond,double surfaceStorageMm,double soilStorageMm) {
            this(id,endSecond,surfaceStorageMm,soilStorageMm,0,0,0,0);
        }
        public ShallowGroundwaterBudget.State groundwaterState(String sourceId,long policyId) {
            return new ShallowGroundwaterBudget.State(sourceId,policyId,endSecond,groundwaterStorageMm,
                cumulativeDrainageInMm,cumulativeCapillaryReturnMm,cumulativeDeepRechargeMm);
        }
    }

    public record Snapshot(String sourceId,long soilPolicyId,long groundwaterPolicyId,List<Cell> cells) {
        public Snapshot {
            if(sourceId==null||sourceId.isBlank()||sourceId.length()>MAX_SOURCE_LENGTH
                    ||soilPolicyId==0||groundwaterPolicyId==0||cells==null||cells.size()>MAX_CELLS)
                throw new IllegalArgumentException("invalid combined water snapshot");
            var sorted=new TreeMap<Long,Cell>();
            for(var cell:cells) {
                if(cell==null||sorted.putIfAbsent(cell.id(),cell)!=null)
                    throw new IllegalArgumentException("null or duplicate combined water cell");
                cell.groundwaterState(sourceId,groundwaterPolicyId);
            }
            cells=List.copyOf(sorted.values());
        }
        /** Compatibility constructor for old in-memory callers; persisted legacy policy is assigned by decode. */
        public Snapshot(String sourceId,long soilPolicyId,List<Cell> cells) {
            this(sourceId,soilPolicyId,ShallowGroundwaterBudget.Policy.shallow().id(),cells);
        }
        public Cell cell(long id) {
            int low=0,high=cells.size()-1;
            while(low<=high) {
                int mid=(low+high)>>>1;var c=cells.get(mid);
                if(c.id()<id)low=mid+1;else if(c.id()>id)high=mid-1;else return c;
            }
            return null;
        }
    }

    /**
     * {@code results} are the soil phase before capillary return; {@code snapshot} is the atomic terminal state after
     * that return. Groundwater diagnostics expose the exact transfer connecting the two.
     */
    public record Advance(Snapshot snapshot,Map<Long,SoilWaterRetentionLedger.Result> results,
                          Map<Long,ShallowGroundwaterBudget.Step> groundwaterResults) {}
    private record RawCell(long id,long endSecond,double surfaceStorageMm,double soilStorageMm,
                           Optional<Double> groundwaterStorageMm,Optional<Double> cumulativeDrainageInMm,
                           Optional<Double> cumulativeCapillaryReturnMm,Optional<Double> cumulativeDeepRechargeMm) {}
    private record Raw(int schema,String sourceId,long soilPolicyId,Optional<Long> groundwaterPolicyId,List<RawCell> cells) {}

    private static final Codec<RawCell> CELL_CODEC=RecordCodecBuilder.create(i->i.group(
        Codec.LONG.fieldOf("id").forGetter(RawCell::id),
        Codec.LONG.fieldOf("end_second").forGetter(RawCell::endSecond),
        Codec.DOUBLE.fieldOf("surface_storage_mm").forGetter(RawCell::surfaceStorageMm),
        Codec.DOUBLE.fieldOf("soil_storage_mm").forGetter(RawCell::soilStorageMm),
        Codec.DOUBLE.optionalFieldOf("groundwater_storage_mm").forGetter(RawCell::groundwaterStorageMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_drainage_in_mm").forGetter(RawCell::cumulativeDrainageInMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_capillary_return_mm").forGetter(RawCell::cumulativeCapillaryReturnMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_deep_recharge_mm").forGetter(RawCell::cumulativeDeepRechargeMm)
    ).apply(i,RawCell::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
        Codec.INT.fieldOf("schema").forGetter(Raw::schema),
        Codec.STRING.fieldOf("source_id").forGetter(Raw::sourceId),
        Codec.LONG.fieldOf("soil_policy_id").forGetter(Raw::soilPolicyId),
        Codec.LONG.optionalFieldOf("groundwater_policy_id").forGetter(Raw::groundwaterPolicyId),
        CELL_CODEC.listOf(0,MAX_CELLS).fieldOf("cells").forGetter(Raw::cells)
    ).apply(i,Raw::new));
    public static final Codec<Snapshot> CODEC=RAW_CODEC.flatXmap(SurfaceSoilWaterCheckpoint::decode,
        snapshot->DataResult.success(encode(snapshot)));

    private SurfaceSoilWaterCheckpoint() {}

    /** All selected cells are computed before one immutable terminal snapshot is constructed. */
    public static Advance advance(Snapshot before,SoilWaterRetentionLedger.Policy soilPolicy,
                                  ShallowGroundwaterBudget.Policy groundwaterPolicy,
                                  Map<Long,SurfaceWetnessBudget.Forcing> selected) {
        if(before==null||soilPolicy==null||groundwaterPolicy==null||selected==null||selected.isEmpty()
                ||before.soilPolicyId()!=soilPolicy.id()||before.groundwaterPolicyId()!=groundwaterPolicy.id())
            throw new IllegalArgumentException("matching combined checkpoint, policies, and forcings required");
        if(selected.size()>MAX_CELLS)throw new IllegalArgumentException("too many combined water forcings");
        for(var entry:selected.entrySet())if(entry.getKey()==null||entry.getKey()<0||entry.getValue()==null)
            throw new IllegalArgumentException("null or negative combined water selection");
        var terminal=new TreeMap<Long,Cell>();for(var cell:before.cells())terminal.put(cell.id(),cell);
        var results=new TreeMap<Long,SoilWaterRetentionLedger.Result>();
        var groundwaterResults=new TreeMap<Long,ShallowGroundwaterBudget.Step>();
        for(var entry:new TreeMap<>(selected).entrySet()) {
            var cell=terminal.get(entry.getKey());var forcing=entry.getValue();
            if(cell==null||!forcing.sourceId().equals(before.sourceId()))
                throw new IllegalArgumentException("missing or mixed-source combined water forcing");
            var surface=new SurfaceWetnessBudget.State(before.sourceId(),cell.endSecond(),cell.surfaceStorageMm());
            var soil=SoilWaterRetentionLedger.initial(before.sourceId(),soilPolicy,cell.endSecond(),cell.soilStorageMm());
            var result=SoilWaterRetentionLedger.advance(soilPolicy,soil,surface,forcing);
            if(Math.abs(result.combinedClosureErrorMm())>1e-9)
                throw new IllegalStateException("combined surface/soil water budget did not close");
            // The reservoir remains liquid-only in this slice. At and below freezing, retain it rather than
            // manufacturing an unfrozen capillary flux without a pore-ice phase model.
            double demand=forcing.temperatureC()>0
                ?Math.max(0,soilPolicy.fieldCapacityMm()-result.state().storageMm()):0;
            var groundwater=ShallowGroundwaterBudget.advance(groundwaterPolicy,before.sourceId(),
                cell.groundwaterState(before.sourceId(),before.groundwaterPolicyId()),cell.endSecond(),
                result.state().endSecond(),result.drainageMm(),demand);
            double returnedSoil=result.state().storageMm()+groundwater.returnedMm();
            if(returnedSoil>soilPolicy.capacityMm()+tolerance(soilPolicy.capacityMm())
                    ||groundwater.returnedMm()>demand+tolerance(demand)
                    ||Math.abs(groundwater.balanceErrorMm())>1e-9)
                throw new IllegalStateException("combined groundwater return did not close");
            results.put(cell.id(),result);groundwaterResults.put(cell.id(),groundwater);
            var ground=groundwater.state();
            terminal.put(cell.id(),new Cell(cell.id(),ground.endSecond(),result.surface().state().storageMm(),returnedSoil,
                ground.storageMm(),ground.cumulativeDrainageInMm(),ground.cumulativeCapillaryReturnMm(),
                ground.cumulativeDeepRechargeMm()));
        }
        return new Advance(new Snapshot(before.sourceId(),before.soilPolicyId(),before.groundwaterPolicyId(),
            List.copyOf(terminal.values())),Collections.unmodifiableMap(results),
            Collections.unmodifiableMap(groundwaterResults));
    }

    /** Compatibility overload for callers that use the current shallow-groundwater policy. */
    public static Advance advance(Snapshot before,SoilWaterRetentionLedger.Policy policy,
                                  Map<Long,SurfaceWetnessBudget.Forcing> selected) {
        return advance(before,policy,ShallowGroundwaterBudget.Policy.shallow(),selected);
    }

    private static DataResult<Snapshot> decode(Raw raw) {
        try {
            if(raw.schema()!=LEGACY_SCHEMA&&raw.schema()!=SCHEMA)
                return DataResult.error(()->"unsupported combined water schema "+raw.schema());
            if(raw.schema()==LEGACY_SCHEMA&&(raw.groundwaterPolicyId().isPresent()||raw.cells().stream().anyMatch(SurfaceSoilWaterCheckpoint::hasGroundwater)))
                throw new IllegalArgumentException("legacy combined checkpoint carries groundwater");
            long groundwaterPolicy=raw.schema()==LEGACY_SCHEMA?ShallowGroundwaterBudget.Policy.shallow().id()
                :raw.groundwaterPolicyId().orElseThrow(()->new IllegalArgumentException("combined checkpoint lacks groundwater policy"));
            var cells=raw.cells().stream().map(cell->raw.schema()==LEGACY_SCHEMA
                ?new Cell(cell.id(),cell.endSecond(),cell.surfaceStorageMm(),cell.soilStorageMm())
                :new Cell(cell.id(),cell.endSecond(),cell.surfaceStorageMm(),cell.soilStorageMm(),
                    required(cell.groundwaterStorageMm(),"groundwater storage"),required(cell.cumulativeDrainageInMm(),"drainage input"),
                    required(cell.cumulativeCapillaryReturnMm(),"capillary return"),required(cell.cumulativeDeepRechargeMm(),"deep recharge"))).toList();
            return DataResult.success(new Snapshot(raw.sourceId(),raw.soilPolicyId(),groundwaterPolicy,cells));
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid combined water checkpoint: "+e.getMessage());
        }
    }
    private static Raw encode(Snapshot snapshot) {
        return new Raw(SCHEMA,snapshot.sourceId(),snapshot.soilPolicyId(),Optional.of(snapshot.groundwaterPolicyId()),
            snapshot.cells().stream().map(c->new RawCell(c.id(),c.endSecond(),c.surfaceStorageMm(),c.soilStorageMm(),
                Optional.of(c.groundwaterStorageMm()),Optional.of(c.cumulativeDrainageInMm()),
                Optional.of(c.cumulativeCapillaryReturnMm()),Optional.of(c.cumulativeDeepRechargeMm()))).toList());
    }
    private static boolean hasGroundwater(RawCell c) {
        return c.groundwaterStorageMm().isPresent()||c.cumulativeDrainageInMm().isPresent()
            ||c.cumulativeCapillaryReturnMm().isPresent()||c.cumulativeDeepRechargeMm().isPresent();
    }
    private static double required(Optional<Double> value,String name) {
        return value.orElseThrow(()->new IllegalArgumentException("combined cell lacks "+name));
    }
    private static boolean finite(double... values){for(double value:values)if(!Double.isFinite(value))return false;return true;}
    private static double tolerance(double value){return Math.max(1e-10,Math.abs(value)*1e-12);}
}
