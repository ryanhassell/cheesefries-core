package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Immutable, one-time eligibility bridge from committed solver geometry to {@link KarstTransfers} accounting.
 * Construction is intentionally expensive and bounded: a generator prepares it once after the planet model exists.
 * Terrain sampling and server ticks must only read the resulting compact records and ledger; they must never call
 * {@link #of(PlanetModel)}, because CaveSolver and SolverCarve themselves read finished planet columns.
 *
 * <p>This authority proves source geometry and rejects a retained path claimed by any modeled cave family laid after
 * {@link CaveRegistry.Type#SOLVER}. It does not inspect mutable world blocks. A future runtime consumer must still
 * revalidate player or feature obstructions before displaying transient water.</p>
 */
public final class KarstTransferAuthority {
    /** Explicit whole-planet preparation budgets. Exceeding either fails closed instead of installing a partial ledger. */
    public static final int SYSTEM_CAP=65_536,SWALLET_CAP=8192;
    public static final int PREPARE_VOXEL_BUDGET=2_000_000,PREPARE_CHUNK_BUDGET=4096;

    public enum Rejection {
        PALEO_NETWORK, CLOSED_DISCHARGE, NON_RIVER_DISCHARGE, INVALID_FLOW, HYDROLOGIC_PATH,
        LATER_REGISTRY_OWNER, LEDGER
    }

    public record Entry(KarstTransfers.Source source,KarstHydrologicConnections.Connection connection) {}
    public record Rejected(int systemId,int sinkCell,Rejection reason,
                           KarstHydrologicConnections.Refusal pathRefusal) {}
    public record Stats(int systems,int swallets,int accepted,int rejected,int visitedVoxels,int visitedChunks) {}

    private final List<Entry> entries;
    private final List<Rejected> rejected;
    private final KarstTransfers.Ledger ledger;
    private final Stats stats;

    public static KarstTransferAuthority of(PlanetModel model) {
        if(model==null)throw new IllegalArgumentException("null planet");
        var held=model.derived(KarstTransferAuthority.class);
        return held!=null?held:model.derive(KarstTransferAuthority.class,new KarstTransferAuthority(model));
    }

    private KarstTransferAuthority(PlanetModel model) {
        var solver=CaveSolver.of(model);
        if(solver.systems().size()>SYSTEM_CAP)
            throw new IllegalStateException("karst transfer system budget exceeded: "+solver.systems().size()+">"+SYSTEM_CAP);
        int swalletCount=0;
        for(var network:solver.systems())swalletCount+=network.swallets.size();
        if(swalletCount>SWALLET_CAP)
            throw new IllegalStateException("karst transfer swallet budget exceeded: "+swalletCount+">"+SWALLET_CAP);

        var connections=KarstHydrologicConnections.of(model);
        var registry=CaveRegistry.of(model);
        var accepted=new ArrayList<Entry>();
        var refused=new ArrayList<Rejected>();
        int visitedVoxels=0,visitedChunks=0;
        var networks=new ArrayList<>(solver.systems());
        networks.sort(Comparator.comparingInt(network->network.id));
        for(var network:networks) {
            var swallets=new ArrayList<>(network.swallets);
            swallets.sort(Comparator.comparingInt(CaveSolver.Swallet::cell));
            for(var swallet:swallets) {
                Rejection simple=null;
                if(network.stage!=0)simple=Rejection.PALEO_NETWORK;
                else if(!network.discharge.opens())simple=Rejection.CLOSED_DISCHARGE;
                else if(network.discharge.kind()!=CaveSolver.Outlet.RIVER)simple=Rejection.NON_RIVER_DISCHARGE;
                else if(!validFlow(swallet))simple=Rejection.INVALID_FLOW;
                if(simple!=null) {
                    refused.add(new Rejected(network.id,swallet.cell(),simple,null));
                    continue;
                }
                var connection=connections.connection(network,swallet);
                visitedVoxels+=connection.visitedVoxels();
                visitedChunks+=connection.visitedChunks();
                if(visitedVoxels>PREPARE_VOXEL_BUDGET||visitedChunks>PREPARE_CHUNK_BUDGET)
                    throw new IllegalStateException("karst transfer preparation budget exceeded: voxels="
                            +visitedVoxels+"/"+PREPARE_VOXEL_BUDGET+", chunks="+visitedChunks+"/"+PREPARE_CHUNK_BUDGET);
                if(!connection.connected()||connection.sameSystemAirFaces()!=0) {
                    refused.add(new Rejected(network.id,swallet.cell(),Rejection.HYDROLOGIC_PATH,connection.refusal()));
                    continue;
                }
                if(laterOwner(registry,connection)!=null) {
                    refused.add(new Rejected(network.id,swallet.cell(),Rejection.LATER_REGISTRY_OWNER,null));
                    continue;
                }
                long id=((long)network.id<<32)^(swallet.cell()&0xffffffffL);
                var source=new KarstTransfers.Source(id,network.id,swallet.cell(),network.discharge.cell(),
                        swallet.capturedFlowM3PerYear(),swallet.preLossFlowM3PerYear());
                accepted.add(new Entry(source,connection));
            }
        }
        accepted.sort(Comparator.comparingLong(entry->entry.source().id()));
        refused.sort(Comparator.comparingInt(Rejected::systemId).thenComparingInt(Rejected::sinkCell));
        var candidateLedger=KarstTransfers.build(model,accepted.stream().map(Entry::source).toList());
        var acceptedIds=new java.util.HashSet<Long>();
        for(var transfer:candidateLedger.transfers())acceptedIds.add(transfer.source().id());
        for(var rejection:candidateLedger.rejected())
            refused.add(new Rejected(rejection.source().systemId(),rejection.source().sinkCell(),Rejection.LEDGER,null));
        accepted.removeIf(entry->!acceptedIds.contains(entry.source().id()));
        refused.sort(Comparator.comparingInt(Rejected::systemId).thenComparingInt(Rejected::sinkCell));
        entries=List.copyOf(accepted);
        rejected=List.copyOf(refused);
        ledger=candidateLedger;
        stats=new Stats(networks.size(),swalletCount,entries.size(),rejected.size(),visitedVoxels,visitedChunks);
    }

    private static boolean validFlow(CaveSolver.Swallet swallet) {
        return Double.isFinite(swallet.capturedFlowM3PerYear())&&swallet.capturedFlowM3PerYear()>0
                &&Double.isFinite(swallet.preLossFlowM3PerYear())
                &&swallet.preLossFlowM3PerYear()>=swallet.capturedFlowM3PerYear();
    }

    /**
     * Returns the first modeled owner that is laid after SOLVER and intersects the exact retained water path.
     * Chunk gates are evaluated once per path chunk, so this never asks a family for a whole-planet body census.
     */
    static CaveRegistry.Type laterOwner(CaveRegistry registry,KarstHydrologicConnections.Connection connection) {
        if(registry==null||connection==null||!connection.connected())
            throw new IllegalArgumentException("connected transfer required");
        var systems=new ArrayList<CaveRegistry.System>();
        int solver=CaveRegistry.CARVE_ORDER.indexOf(CaveRegistry.Type.SOLVER);
        for(int i=solver+1;i<CaveRegistry.CARVE_ORDER.size();i++)
            systems.add(registry.system(CaveRegistry.CARVE_ORDER.get(i)));
        for(var type:CaveRegistry.BUILD_ORDER)systems.add(registry.system(type));

        var pathChunks=new HashSet<Long>();
        for(var cell:connection.path())pathChunks.add(CaveRegistry.chunk(Math.floorDiv(cell.x(),16),Math.floorDiv(cell.z(),16)));
        Map<CaveRegistry.System,HashSet<Long>> touching=new HashMap<>();
        for(var system:systems) {
            var chunks=new HashSet<Long>();
            for(long packed:pathChunks) {
                int minX=CaveRegistry.chunkX(packed)*16,minZ=CaveRegistry.chunkZ(packed)*16;
                if(system.touches(minX,minZ))chunks.add(packed);
            }
            if(!chunks.isEmpty())touching.put(system,chunks);
        }
        for(var cell:connection.path()) {
            long chunk=CaveRegistry.chunk(Math.floorDiv(cell.x(),16),Math.floorDiv(cell.z(),16));
            for(var system:systems) {
                var chunks=touching.get(system);
                if(chunks!=null&&chunks.contains(chunk)&&system.owns(cell.x(),cell.y(),cell.z()))return system.type();
            }
        }
        return null;
    }

    public List<Entry> entries() {return entries;}
    public List<Rejected> rejected() {return rejected;}
    public KarstTransfers.Ledger ledger() {return ledger;}
    public Stats stats() {return stats;}
}
