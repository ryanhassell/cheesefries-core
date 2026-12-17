package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded proof that one committed swallet and its named resurgence are joined by final
 * {@link SolverCarve#WATER} voxels. This is source geometry only: it deliberately does not include later
 * registry owners or mutable blocks. Surface-flow feedback may use only {@link Connection#connected()} results.
 */
public final class KarstHydrologicConnections {
    public static final int CHUNK_CAP=128,VOXEL_CAP=120_000;

    public enum Refusal {
        CONNECTED, INVALID_SOURCE, NO_SINK_THROAT, NO_OUTLET_THROAT,
        NO_WET_SINK_INTERFACE, NO_WET_RECEIVER_INTERFACE,
        DRY_HOLLOW_INTERRUPTION, DISCONNECTED_WATER, CHUNK_CAP, VOXEL_CAP
    }

    public record Cell(int x,int y,int z) {}

    public record Connection(int systemId,int sinkCell,int receiverCell,boolean connected,
                             int pathLength,int visitedVoxels,int visitedChunks,int sameSystemAirFaces,
                             Cell sinkInterface,Cell receiverInterface,List<Cell> path,Refusal refusal) {}

    private final PlanetModel model;
    private final CaveSolver solver;
    private final SolverCarve carve;
    private final ConcurrentHashMap<Long,Connection> cache=new ConcurrentHashMap<>();

    public static KarstHydrologicConnections of(PlanetModel model) {
        var held=model.derived(KarstHydrologicConnections.class);
        return held!=null?held:model.derive(KarstHydrologicConnections.class,new KarstHydrologicConnections(model));
    }

    private KarstHydrologicConnections(PlanetModel model) {
        this.model=model;solver=CaveSolver.of(model);carve=SolverCarve.of(model);
    }

    /** Validates one immutable committed source; repeated calls retain only its compact result. */
    public Connection connection(CaveSolver.Network network,CaveSolver.Swallet swallet) {
        if(network==null||swallet==null||network.id<0||network.id>=solver.systems().size()
                ||solver.systems().get(network.id)!=network||!network.swallets.contains(swallet)
                ||network.stage!=0||!network.discharge.opens()||network.discharge.gap()!=0)
            return refused(network==null?-1:network.id,swallet==null?-1:swallet.cell(),
                    network==null?-1:network.discharge.cell(),Refusal.INVALID_SOURCE,null,null,0,0,0);
        long key=((long)network.id<<32)^(swallet.cell()&0xffffffffL);
        return cache.computeIfAbsent(key,ignored->build(network,swallet));
    }

    private Connection build(CaveSolver.Network network,CaveSolver.Swallet swallet) {
        var sink=opening(network,swallet.x(),swallet.z());
        if(sink.mouth()==null||sink.distance()>.01) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.NO_SINK_THROAT,null,null,0,0,0);
        var outlet=opening(network,network.discharge.x(),network.discharge.z());
        if(outlet.mouth()==null||outlet.distance()>.01) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.NO_OUTLET_THROAT,null,null,0,0,0);
        var volumes=new VolumeCache();
        var starts=interfaces(volumes,sink,-1);
        if(volumes.capExceeded) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.CHUNK_CAP,null,null,0,volumes.size(),0);
        if(starts.isEmpty()) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.NO_WET_SINK_INTERFACE,null,null,0,0,0);
        var goals=interfaces(volumes,outlet,network.discharge.cell());
        if(volumes.capExceeded) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.CHUNK_CAP,starts.get(0),null,0,volumes.size(),0);
        if(goals.isEmpty()) return refused(network.id,swallet.cell(),network.discharge.cell(),
                Refusal.NO_WET_RECEIVER_INTERFACE,starts.get(0),null,0,volumes.size(),0);

        var queue=new ArrayDeque<Cell>();
        var distance=new HashMap<Cell,Integer>();
        var parent=new HashMap<Cell,Cell>();
        var goalSet=new HashSet<>(goals);
        for(var start:starts) {queue.add(start);distance.put(start,0);parent.put(start,null);}
        int[][] directions={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        int airFaces=0;
        while(!queue.isEmpty()&&distance.size()<VOXEL_CAP&&!volumes.capExceeded) {
            var at=queue.removeFirst();
            if(goalSet.contains(at)) {
                var path=path(parent,at);
                return new Connection(network.id,swallet.cell(),network.discharge.cell(),true,
                        path.size()-1,distance.size(),volumes.size(),airFaces,path.get(0),at,path,Refusal.CONNECTED);
            }
            for(var direction:directions) {
                var next=new Cell(at.x()+direction[0],at.y()+direction[1],at.z()+direction[2]);
                if(distance.containsKey(next)) continue;
                byte code=code(volumes,next.x(),next.y(),next.z());
                boolean owned=solver.contains(network.id,next.x(),next.y(),next.z())
                        ||throatCell(volumes,sink,next)||throatCell(volumes,outlet,next);
                if(!owned) continue;
                if(code==SolverCarve.AIR) {airFaces++;continue;}
                if(code!=SolverCarve.WATER) continue;
                distance.put(next,distance.get(at)+1);parent.put(next,at);queue.addLast(next);
            }
        }
        var refusal=distance.size()>=VOXEL_CAP?Refusal.VOXEL_CAP:volumes.capExceeded?Refusal.CHUNK_CAP
                :airFaces>0?Refusal.DRY_HOLLOW_INTERRUPTION:Refusal.DISCONNECTED_WATER;
        return refused(network.id,swallet.cell(),network.discharge.cell(),refusal,starts.get(0),goals.get(0),
                distance.size(),volumes.size(),airFaces);
    }

    private record Opening(int vertex,double distance,SolverCarve.Mouth mouth) {}

    private Opening opening(CaveSolver.Network network,double targetX,double targetZ) {
        int vertex=-1;double best=Double.POSITIVE_INFINITY;
        for(int segment=network.from;segment<network.to;segment++) for(int candidate:
                new int[]{solver.vertexA(segment),solver.vertexB(segment)}) {
            if(!solver.opening(candidate)) continue;
            double distance=Math.hypot(solver.vx(candidate)-targetX,solver.vz(candidate)-targetZ);
            if(distance<best||(distance==best&&candidate<vertex)) {best=distance;vertex=candidate;}
        }
        if(vertex<0) return new Opening(-1,Double.POSITIVE_INFINITY,null);
        int minX=Math.floorDiv((int)Math.floor(targetX),16)*16;
        int minZ=Math.floorDiv((int)Math.floor(targetZ),16)*16;
        SolverCarve.Mouth mouth=null;
        for(var candidate:carve.mouthsNear(minX,minZ,64)) if(candidate.system()==network.id
                &&!candidate.skylight()&&candidate.vertex()==vertex) {mouth=candidate;break;}
        return new Opening(vertex,best,mouth);
    }

    private List<Cell> interfaces(VolumeCache volumes,Opening opening,int requiredCell) {
        var mouth=opening.mouth();int radius=(int)Math.ceil(mouth.r0()+1);
        int cx=(int)Math.floor(mouth.x()),cz=(int)Math.floor(mouth.z());
        var result=new ArrayList<Cell>();
        for(int x=cx-radius;x<=cx+radius;x++) for(int z=cz-radius;z<=cz+radius;z++) {
            if(Math.hypot(x+.5-mouth.x(),z+.5-mouth.z())>mouth.r0()+1) continue;
            if(requiredCell>=0&&model.grid.cellAt(x+.5,z+.5)!=requiredCell) continue;
            var volume=volume(volumes,x,z);if(volume==null) continue;
            int y=volume.ground(x,z);
            if(surfaceWet(x,z)&&volume.entrance(x,y,z)&&volume.code(x,y,z)==SolverCarve.WATER)
                result.add(new Cell(x,y,z));
        }
        result.sort(Comparator.comparingDouble((Cell cell)->
                Math.hypot(cell.x()+.5-mouth.x(),cell.z()+.5-mouth.z())));
        return List.copyOf(result);
    }

    private boolean throatCell(VolumeCache volumes,Opening opening,Cell cell) {
        var mouth=opening.mouth();
        if(cell.y()<(int)Math.floor(mouth.y0())||cell.y()>mouth.top()) return false;
        if(Math.hypot(cell.x()+.5-mouth.x(),cell.z()+.5-mouth.z())>mouth.r0()*1.6+1) return false;
        var volume=volume(volumes,cell.x(),cell.z());
        return volume!=null&&volume.entrance(cell.x(),cell.y(),cell.z());
    }

    /** Counts every attempted source-volume construction, including empty chunks, against the advertised cap. */
    private final class VolumeCache {
        final Map<Long,SolverCarve.Volume> present=new HashMap<>();
        final HashSet<Long> absent=new HashSet<>();
        boolean capExceeded;
        SolverCarve.Volume get(int x,int z) {
            int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
            long key=((long)minX<<32)^(minZ&0xffffffffL);
            var held=present.get(key);if(held!=null||absent.contains(key)) return held;
            if(size()>=CHUNK_CAP) {capExceeded=true;return null;}
            held=carve.volume(minX,minZ);
            if(held==null) absent.add(key);else present.put(key,held);
            return held;
        }
        int size() {return present.size()+absent.size();}
    }

    private SolverCarve.Volume volume(VolumeCache cache,int x,int z) {return cache.get(x,z);}

    private byte code(VolumeCache cache,int x,int y,int z) {
        var volume=cache.get(x,z);return volume==null?SolverCarve.KEEP:volume.code(x,y,z);
    }

    private boolean surfaceWet(int x,int z) {
        var sample=model.column(x,z);
        return (Double.isFinite(sample.water())&&sample.water()>sample.height())
                ||(Double.isFinite(sample.fallingWater())&&Double.isFinite(sample.riverWater()));
    }

    private static List<Cell> path(Map<Cell,Cell> parent,Cell goal) {
        var reverse=new ArrayList<Cell>();
        for(Cell cell=goal;cell!=null;cell=parent.get(cell)) reverse.add(cell);
        java.util.Collections.reverse(reverse);
        return List.copyOf(reverse);
    }

    private static Connection refused(int system,int sink,int receiver,Refusal refusal,Cell start,Cell goal,
                                      int visited,int chunks,int airFaces) {
        return new Connection(system,sink,receiver,false,-1,visited,chunks,airFaces,start,goal,List.of(),refusal);
    }
}
