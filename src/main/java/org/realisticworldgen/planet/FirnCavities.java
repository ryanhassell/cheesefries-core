package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Inventory of existing two-high cavities beneath authored firn bridges; this class carves no new ice. */
public final class FirnCavities {
    public record Cell(int x,int y,int z) {}
    public record Body(long id,int tongue,int node,int roofY,List<Cell> cells,Cell entry,Set<Long> chunks) {
        public Body {cells=List.copyOf(cells);chunks=Set.copyOf(chunks);}
    }
    public record Stats(int tongues,int firnNodes,int bridgeSeeds,int capped,int tooSmall,int noEntry,int duplicate,int accepted) {}
    private record Component(List<Cell> cells,boolean capped) {}
    private static final int COMPONENT_CAP=4096;
    private final PlanetModel model;
    private final Glaciers glaciers;
    private final List<Body> bodies;
    private final Stats stats;

    public static FirnCavities of(PlanetModel model) {
        var held=model.derived(FirnCavities.class);
        return held!=null?held:model.derive(FirnCavities.class,new FirnCavities(model));
    }
    private FirnCavities(PlanetModel model) {
        this.model=model;glaciers=Glaciers.of(model);var out=new ArrayList<Body>();var consumed=new HashSet<Long>();var occupied=new HashSet<Cell>();
        int firnNodes=0,seeds=0,capped=0,small=0,noEntry=0,duplicate=0;
        for(var tongue:glaciers.tongues()) {
            var layout=glaciers.layout(tongue.id());
            if(!layout.valid)continue;
            for(int node=0;node<Math.min(layout.ela,layout.nodes());node+=2) {
                firnNodes++;if(layout.crevasse[node]<=0)continue;
                double[] heading=Glaciers.Layout.heading(layout.px,layout.pz,node);double nx=-heading[1],nz=heading[0];
                int half=(int)Math.ceil(layout.half[node]);
                for(int q=-half;q<=half;q++) {
                    int x=(int)Math.floor(layout.px[node]+nx*q),z=(int)Math.floor(layout.pz[node]+nz*q);
                    var at=glaciers.at(x,z);if(at==null||at.tongue().id()!=tongue.id()||!at.firn())continue;
                    int roof=(int)Math.floor(at.surface()),feet=supportedFeet(x,z);if(feet==Integer.MIN_VALUE)continue;
                    long seed=key(x,feet,z);if(consumed.contains(seed))continue;
                    seeds++;var result=component(tongue.id(),x,feet,z);var component=result.cells();
                    consumed.addAll(component.stream().map(c->key(c.x,c.y,c.z)).toList());
                    if(result.capped()){capped++;continue;}
                    if(component.size()<4){small++;continue;}var entry=entry(tongue.id(),component);
                    if(entry==null){noEntry++;continue;}
                    if(component.stream().anyMatch(occupied::contains)){duplicate++;continue;}occupied.addAll(component);
                    var chunks=new HashSet<Long>();
                    for(var c:component)chunks.add(chunk(c.x,c.z));chunks.add(chunk(entry.x,entry.z));
                    long id=Noise.mix(tongue.seed()^seed^0xF17C4A7EL);
                    out.add(new Body(id,tongue.id(),node,roof,component,entry,chunks));
                }
            }
        }
        out.sort(Comparator.comparingLong(Body::id));bodies=List.copyOf(out);
        stats=new Stats(glaciers.tongues().size(),firnNodes,seeds,capped,small,noEntry,duplicate,bodies.size());
    }
    private Component component(int tongue,int sx,int sy,int sz) {
        var seen=new HashSet<Cell>();var queue=new ArrayDeque<Cell>();var start=new Cell(sx,sy,sz);seen.add(start);queue.add(start);
        int[][] dirs={{1,0},{-1,0},{0,1},{0,-1}};
        while(!queue.isEmpty()&&seen.size()<COMPONENT_CAP) {
            var c=queue.removeFirst();for(var d:dirs){var n=new Cell(c.x+d[0],sy,c.z+d[1]);
                if(Math.abs(n.x-sx)>48||Math.abs(n.z-sz)>48||seen.contains(n)||!cavityCell(tongue,n.x,sy,n.z))continue;
                var at=glaciers.at(n.x,n.z);if(at!=null&&at.tongue().id()==tongue&&seen.add(n))queue.add(n);}
        }
        var cells=seen.stream().sorted(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z)).toList();
        return new Component(cells,!queue.isEmpty());
    }
    private Cell entry(int tongue,List<Cell> cells) {
        var held=new HashSet<>(cells);int[][] dirs={{1,0},{-1,0},{0,1},{0,-1}};
        for(var c:cells)for(var d:dirs){var n=new Cell(c.x+d[0],c.y,c.z+d[1]);if(held.contains(n))continue;
            var at=glaciers.at(n.x,n.z);if(at==null||at.tongue().id()!=tongue)continue;
            if(material(n.x,n.y,n.z)==Glaciers.Material.AIR&&material(n.x,n.y+1,n.z)==Glaciers.Material.AIR
                    &&solid(n.x,n.y-1,n.z)&&openToSurface(n))return n;}
        return null;
    }
    private boolean openToSurface(Cell cell) {
        var at=glaciers.at(cell.x,cell.z);if(at==null)return false;int surface=(int)Math.floor(at.surface());
        if(surface-cell.y>96)return false;
        for(int y=cell.y;y<=surface;y++)if(material(cell.x,y,cell.z)!=Glaciers.Material.AIR)return false;
        return material(cell.x,surface+1,cell.z)==Glaciers.Material.NONE;
    }
    private int supportedFeet(int x,int z) {
        var at=glaciers.at(x,z);if(at==null||!at.firn())return Integer.MIN_VALUE;int roof=(int)Math.floor(at.surface());
        if(material(x,roof,z)!=Glaciers.Material.FIRN)return Integer.MIN_VALUE;
        for(int y=roof-2;y>=Math.floor(at.floor());y--)
            if(material(x,y,z)==Glaciers.Material.AIR&&material(x,y+1,z)==Glaciers.Material.AIR&&solid(x,y-1,z))return y;
        return Integer.MIN_VALUE;
    }
    private boolean cavityCell(int tongue,int x,int y,int z) {
        var at=glaciers.at(x,z);if(at==null||at.tongue().id()!=tongue||!at.firn())return false;
        int roof=(int)Math.floor(at.surface());return material(x,roof,z)==Glaciers.Material.FIRN
                &&material(x,y,z)==Glaciers.Material.AIR&&material(x,y+1,z)==Glaciers.Material.AIR&&solid(x,y-1,z);
    }
    private boolean solid(int x,int y,int z) {var m=material(x,y,z);return m==Glaciers.Material.PACKED_ICE||m==Glaciers.Material.BLUE_ICE||m==Glaciers.Material.DIRTY_ICE;}
    private Glaciers.Material material(int x,int y,int z) {var at=glaciers.at(x,z);if(at==null)return Glaciers.Material.NONE;
        return glaciers.layout(at.tongue()).code(at,x,y,z,model.column(x,z).top(model.config.seaLevel()));}
    public List<Body> bodies(){return bodies;}
    public Body body(long id){for(var body:bodies)if(body.id()==id)return body;return null;}
    public boolean touches(int minX,int minZ){long wanted=chunk(minX,minZ);for(var body:bodies)if(body.chunks().contains(wanted))return true;return false;}
    public Stats stats(){return stats;}
    private static long key(int x,int y,int z){return Noise.mix(((long)x<<32)^(z&0xffffffffL)^((long)y*0x9E3779B97F4A7C15L));}
    private static long chunk(int x,int z){return (long)Math.floorDiv(x,16)<<32^(Math.floorDiv(z,16)&0xffffffffL);}
}
