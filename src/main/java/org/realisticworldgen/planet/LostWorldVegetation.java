package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Forest colonisation of an accepted collapse. Roots use its retained soil; trees add no cavity or biome. */
public final class LostWorldVegetation {
    public enum Block {LOG,LEAVES}
    public record Cell(int x,int y,int z,Block block) {}
    public record Tree(int x,int soilY,int z,int height,boolean tropical,List<Cell> cells) {
        public Tree {cells=List.copyOf(cells);}
    }
    public record Plan(long bodyId,List<Tree> trees) {
        public Plan {trees=List.copyOf(trees);}
        public List<Cell> cells(){return trees.stream().flatMap(t->t.cells.stream()).toList();}
    }
    private record V(int x,int y,int z) {}
    private static final int[][] CROSS={{0,0},{1,0},{-1,0},{0,1},{0,-1}};
    private final PlanetModel model;
    private final SolverCarve carve;
    private final Map<Long,Plan> plans=new ConcurrentHashMap<>();

    public static LostWorldVegetation of(PlanetModel model) {
        var held=model.derived(LostWorldVegetation.class);
        return held!=null?held:model.derive(LostWorldVegetation.class,new LostWorldVegetation(model));
    }
    private LostWorldVegetation(PlanetModel model){this.model=model;carve=SolverCarve.of(model);}
    public Plan plan(LostWorlds.Body body){return plans.computeIfAbsent(body.id,id->build(body));}

    private Plan build(LostWorlds.Body body) {
        var openings=new HashMap<Long,LostWorlds.OpeningColumn>();
        for(var o:body.opening)openings.put(column(o.x(),o.z()),o);
        var route=new HashSet<V>();
        // Include head sweep when stepping up and a one-column margin beside the retained route.
        for(var p:body.route)for(var d:CROSS)for(int dy=-1;dy<=2;dy++)route.add(new V(p.x()+d[0],p.feetY()+dy,p.z()+d[1]));
        var floors=new ArrayList<>(body.forest);
        floors.sort(Comparator.<LostWorlds.ForestFloor>comparingInt(f->-sunColumns(openings,f.x(),f.z()))
                .thenComparingInt(LostWorlds.ForestFloor::x).thenComparingInt(LostWorlds.ForestFloor::z));
        var volumes=new HashMap<Long,SolverCarve.Volume>();
        var occupied=new HashSet<V>();var trees=new ArrayList<Tree>();
        for(var floor:floors) {
            if(!openings.containsKey(column(floor.x(),floor.z()))||sunColumns(openings,floor.x(),floor.z())<5)continue;
            boolean spaced=true;
            for(var tree:trees)if(sq(tree.x-floor.x())+sq(tree.z-floor.z())<25){spaced=false;break;}
            if(!spaced||body.code(floor.x(),floor.y(),floor.z())!=LostWorlds.Block.FOREST_FLOOR)continue;
            var sample=model.column(floor.x(),floor.z());
            boolean tropical=model.ecoregions().at(floor.x()+.5,floor.z()+.5,sample).band()>=4;
            int preferred=sample.moisture()>=.7?6:5;
            Tree accepted=null;
            for(int height=preferred;height>=4;height--) {
                var cells=shape(floor,height);
                boolean clear=true;
                for(var cell:cells) {
                    var v=new V(cell.x,cell.y,cell.z);
                    if(!body.bounds(cell.x,cell.y,cell.z)||!body.reserved(cell.x,cell.y,cell.z)||route.contains(v)||occupied.contains(v)
                            ||!air(body,volumes,cell.x,cell.y,cell.z)){clear=false;break;}
                }
                if(clear){accepted=new Tree(floor.x(),floor.y(),floor.z(),height,tropical,cells);break;}
            }
            if(accepted!=null){trees.add(accepted);for(var cell:accepted.cells)occupied.add(new V(cell.x,cell.y,cell.z));}
        }
        return new Plan(body.id,trees);
    }

    /** Compact native tree crown. Full clearance is required, so stone and route cells never clip it. */
    private static List<Cell> shape(LostWorlds.ForestFloor floor,int height) {
        var cells=new LinkedHashMap<V,Cell>();int top=floor.y()+height;
        for(int y=top-2;y<=top+1;y++) {
            int radius=y>=top?1:2;
            for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
                if(Math.abs(dx)==radius&&Math.abs(dz)==radius)continue;
                var v=new V(floor.x()+dx,y,floor.z()+dz);cells.put(v,new Cell(v.x,v.y,v.z,Block.LEAVES));
            }
        }
        for(int y=floor.y()+1;y<=top;y++) {
            var v=new V(floor.x(),y,floor.z());cells.put(v,new Cell(v.x,v.y,v.z,Block.LOG));
        }
        return cells.values().stream().sorted(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z)).toList();
    }
    private boolean air(LostWorlds.Body body,Map<Long,SolverCarve.Volume> volumes,int x,int y,int z) {
        var code=body.code(x,y,z);
        if(code!=LostWorlds.Block.KEEP)return code==LostWorlds.Block.AIR;
        long key=column(Math.floorDiv(x,16),Math.floorDiv(z,16));
        var volume=volumes.computeIfAbsent(key,k->carve.volume(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16));
        return volume!=null&&volume.code(x,y,z)==SolverCarve.AIR;
    }
    private static int sunColumns(Map<Long,LostWorlds.OpeningColumn> opening,int x,int z) {
        int n=0;for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(opening.containsKey(column(x+dx,z+dz)))n++;return n;
    }
    private static int sq(int x){return x*x;}
    private static long column(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
