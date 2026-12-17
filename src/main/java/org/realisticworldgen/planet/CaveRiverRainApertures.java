package org.realisticworldgen.planet;

import java.util.*;

/**
 * Exact model-source authority for rain falling directly through a cave-river HEAD aperture.
 *
 * <p>This is deliberately smaller than a drainage catchment. Each accepted square-metre column begins at the actual terrain
 * top with authored AIR or FALLING, continues vertically through only AIR/FALLING, and lands in same-river WATER. Every voxel
 * is clear of modeled cave families laid after CAVE_RIVER. Runtime use must still revalidate loaded mutable blocks and sky
 * visibility; this immutable source authority alone does not prove that a player has not roofed the opening.</p>
 */
public final class CaveRiverRainApertures {
    public static final int COLUMN_CAP=256,DEPTH_CAP=192;
    public enum Status {ACCEPTED,NO_RIVER,NO_HEAD,NO_OPEN_COLUMN,AUTHORING_CAP}
    public record Cell(int x,int y,int z) {}
    public record Column(int x,int z,int surfaceY,int landingY,List<Cell> path) {
        public Column {
            path=List.copyOf(path);
            if(path.isEmpty()||path.size()>DEPTH_CAP
                    ||path.getFirst().x()!=x||path.getFirst().z()!=z
                    ||path.getFirst().y()!=surfaceY||path.getLast().y()!=landingY) {
                throw new IllegalArgumentException("invalid rain-aperture column");
            }
            for(int i=0;i<path.size();i++) {
                var cell=path.get(i);
                if(cell.x()!=x||cell.z()!=z||i>0&&cell.y()!=path.get(i-1).y()-1) {
                    throw new IllegalArgumentException("aperture path is not one contiguous vertical column");
                }
            }
        }
    }
    public record Authority(long riverId,int headCell,Status status,List<Column> columns,int obstructedColumns,
                            Set<CaveRegistry.Type> obstructingTypes,boolean requiresMutableWorldRevalidation) {
        public Authority {
            columns=List.copyOf(columns);obstructingTypes=Set.copyOf(obstructingTypes);
            if(columns.size()>COLUMN_CAP||obstructedColumns<0||!requiresMutableWorldRevalidation)
                throw new IllegalArgumentException("invalid aperture authority");
            boolean first=true;int priorX=0,priorZ=0;
            for(var column:columns) {
                if(!first&&(column.x()<priorX||column.x()==priorX&&column.z()<=priorZ))
                    throw new IllegalArgumentException("aperture columns must be unique and ordered");
                first=false;priorX=column.x();priorZ=column.z();
            }
            if((status==Status.ACCEPTED&&columns.isEmpty())||(status!=Status.ACCEPTED&&!columns.isEmpty())) {
                throw new IllegalArgumentException("aperture status differs from columns");
            }
        }
        /** Exact horizontal aperture area: one modeled block column is one square metre. */
        public double areaM2(){return columns.size();}
        /** Rain volume admitted by this source aperture only. No catchment runoff or groundwater is included. */
        public double directRainM3(double depthMm) {
            if(!Double.isFinite(depthMm)||depthMm<0)throw new IllegalArgumentException("rain depth");
            double volume=depthMm*.001*areaM2();
            if(!Double.isFinite(volume))throw new IllegalArgumentException("direct rain volume overflows");
            return volume;
        }
        /** Stable identity for explicit rain-observation consumption; it does not imply runtime validity. */
        public long sourceId() {
            long hash=Noise.mix(riverId^((long)headCell<<32)^columns.size());
            for(var column:columns)hash=Noise.mix(hash^pack(column.x(),column.z())^((long)column.landingY()<<17));
            return hash;
        }
    }

    private CaveRiverRainApertures() {}

    public static Authority inspect(PlanetModel model,int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ,long riverId) {
        if(model==null)throw new IllegalArgumentException("null model");
        var rivers=model.caveRivers();
        CaveRivers.River river=null;
        for(var candidate:rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ)) {
            if(candidate.id()==riverId) {river=candidate;break;}
        }
        if(river==null)return empty(riverId,-1,Status.NO_RIVER);
        var head=river.openings().stream().filter(o->o.kind()==CaveRivers.Opening.HEAD).findFirst().orElse(null);
        if(head==null)return empty(riverId,-1,Status.NO_HEAD);
        double[] world=rivers.world(face,head.x(),head.z());int cx=(int)Math.floor(world[0]),cz=(int)Math.floor(world[1]);
        int headCell=model.grid.cellAt(world[0],world[1]),reach=(int)Math.ceil(head.radius()+2);
        var registry=CaveRegistry.of(model);
        var later=laterSystems(registry);
        var accepted=new ArrayList<Column>();
        var blockedTypes=EnumSet.noneOf(CaveRegistry.Type.class);
        int blocked=0,candidates=0;
        for(int z=cz-reach;z<=cz+reach;z++)for(int x=cx-reach;x<=cx+reach;x++) {
            double dx=x+.5-world[0],dz=z+.5-world[1];
            if(dx*dx+dz*dz>(head.radius()+1)*(head.radius()+1))continue;
            int surface=model.column(x,z).top(model.config.seaLevel());
            var column=rivers.column(x,z);
            if(column==null||column.river.id()!=river.id())continue;
            var path=verticalPath(column,x,z,surface,Math.max(head.level()-8,surface-DEPTH_CAP+1));
            if(path==null)continue;
            if(++candidates>COLUMN_CAP)return empty(river.id(),headCell,Status.AUTHORING_CAP);
            var owners=laterOwners(later,path);
            if(!owners.isEmpty()) {blocked++;blockedTypes.addAll(owners);continue;}
            accepted.add(new Column(x,z,surface,path.getLast().y(),path));
        }
        accepted.sort(Comparator.comparingInt(Column::x).thenComparingInt(Column::z));
        return new Authority(river.id(),headCell,accepted.isEmpty()?Status.NO_OPEN_COLUMN:Status.ACCEPTED,
            accepted,blocked,blockedTypes,true);
    }

    private static List<Cell> verticalPath(CaveRivers.Column column,int x,int z,int surface,int minimumY) {
        var path=new ArrayList<Cell>();boolean open=false;
        for(int y=surface;y>=minimumY;y--) {
            var code=column.at(y);
            if(code==CaveRivers.Block.AIR||code==CaveRivers.Block.FALLING) {
                open=true;path.add(new Cell(x,y,z));continue;
            }
            if(open&&code==CaveRivers.Block.WATER) {
                path.add(new Cell(x,y,z));return List.copyOf(path);
            }
            return null;
        }
        return null;
    }

    private static List<CaveRegistry.System> laterSystems(CaveRegistry registry) {
        var result=new ArrayList<CaveRegistry.System>();int river=CaveRegistry.CARVE_ORDER.indexOf(CaveRegistry.Type.CAVE_RIVER);
        for(int i=river+1;i<CaveRegistry.CARVE_ORDER.size();i++)result.add(registry.system(CaveRegistry.CARVE_ORDER.get(i)));
        for(var type:CaveRegistry.BUILD_ORDER)result.add(registry.system(type));
        return List.copyOf(result);
    }
    private static Set<CaveRegistry.Type> laterOwners(List<CaveRegistry.System> systems,List<Cell> path) {
        var owners=EnumSet.noneOf(CaveRegistry.Type.class);var touching=new ArrayList<CaveRegistry.System>();
        int minX=path.getFirst().x()&-16,minZ=path.getFirst().z()&-16;
        for(var system:systems)if(system.touches(minX,minZ))touching.add(system);
        for(var cell:path)for(var system:touching)if(system.owns(cell.x(),cell.y(),cell.z()))owners.add(system.type());
        return owners;
    }
    private static Authority empty(long riverId,int headCell,Status status) {
        return new Authority(riverId,headCell,status,List.of(),0,Set.of(),true);
    }
    private static long pack(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
