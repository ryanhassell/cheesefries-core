package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** A8's fallen chamber roofs. The solver supplies the ROOM void; this supplies one stable, bounded fall body shared by
 *  an angular floor pile and its shallow causal ceiling scar. It does not read chunks. A body is deliberately narrower
 *  than its room, leaves every owning ROOM arm clear, and {@link #rubbleHeight} always preserves
 *  {@link #MIN_CLEARANCE} blocks over the rubble. */
public final class CaveBreakdown {
    public static final int MIN_CLEARANCE=4,MAX_PEAK=7;
    public static final double CORRIDOR_HALF_WIDTH=1.5;
    private static final long SALT=0xA8B2EA4D0A11L;

    /** One clear route from the shared chamber centre along one of its ROOM arms. */
    public record Axis(double x,double z,double cos,double sin,double length) {}
    /** One roof fall, tied by {@code segments} and {@code id} to one logical solver chamber. Bounds are inclusive block columns. */
    public record Body(long id,List<Integer> segments,List<Axis> corridors,double x,double z,double cos,double sin,double roomHalfWidth,double alongRadius,double acrossRadius,
                       int peak,int minX,int maxX,int minZ,int maxZ) {
        public boolean boundsContain(int bx,int bz) {return bx>=minX&&bx<=maxX&&bz>=minZ&&bz<=maxZ;}
        public boolean owns(int segment) {return segments.contains(segment);}
        /** Width of the centreline band in which this body can never place rubble. */
        public double reservedCorridorWidth() {return 2*CORRIDOR_HALF_WIDTH;}
    }

    private final long seed;
    private final HashMap<Long,List<Body>> byChunk=new HashMap<>();

    public static CaveBreakdown of(PlanetModel model) {
        return model.deriveOnce(CaveBreakdown.class,()->new CaveBreakdown(model));
    }

    private CaveBreakdown(PlanetModel model) {
        seed=model.seed;
        var solver=CaveSolver.of(model);
        int sea=model.config.seaLevel();
        int[] roomDegree=new int[solver.vertexCount()];
        int[] parent=new int[solver.vertexCount()];for(int v=0;v<parent.length;v++) parent[v]=v;
        for(int s=0;s<solver.segmentCount();s++) if(solver.type(s)==CaveSolver.Type.ROOM) {
            int a=solver.vertexA(s),b=solver.vertexB(s);roomDegree[a]++;roomDegree[b]++;
            int ra=root(parent,a),rb=root(parent,b);if(ra!=rb) parent[rb]=ra;
        }
        var chambers=new java.util.TreeMap<Integer,List<Integer>>();
        for(int s=0;s<solver.segmentCount();s++) if(solver.type(s)==CaveSolver.Type.ROOM) {
            chambers.computeIfAbsent(root(parent,solver.vertexA(s)),k->new ArrayList<>()).add(s);
        }
        for(var entry:chambers.entrySet()) {
            var members=entry.getValue();int centre=-1;
            for(int s:members) for(int v:new int[]{solver.vertexA(s),solver.vertexB(s)})
                if(centre<0||roomDegree[v]>roomDegree[centre]||roomDegree[v]==roomDegree[centre]&&v<centre) centre=v;
            if(members.size()<2||members.stream().anyMatch(s->solver.water(s)!=CaveSolver.Water.AIR)) continue;
            double cx=solver.vx(centre),cz=solver.vz(centre),len=0,cos=1,sin=0;
            double hw=Double.MAX_VALUE,hh=Double.MAX_VALUE,cover=Double.MAX_VALUE;
            var axes=new ArrayList<Axis>();
            for(int s:members) {
                int a=solver.vertexA(s),b=solver.vertexB(s);
                double sx=solver.vx(a),sz=solver.vz(a),dx=solver.vx(b)-sx,dz=solver.vz(b)-sz,d=Math.hypot(dx,dz);
                if(d>0) {axes.add(new Axis(sx,sz,dx/d,dz/d,d));if(d>len) {len=d;cos=dx/d;sin=dz/d;}}
                hw=Math.min(hw,(solver.halfWidth(a)+solver.halfWidth(b))*.5);
                hh=Math.min(hh,(solver.halfHeight(a)+solver.halfHeight(b))*.5);
                double mx=(solver.vx(a)+solver.vx(b))*.5,mz=(solver.vz(a)+solver.vz(b))*.5;
                double my=(solver.vy(a)+solver.vy(b))*.5;
                double roof=my+(solver.halfHeight(a)+solver.halfHeight(b))*.5;
                cover=Math.min(cover,Math.max(0,model.column((int)Math.floor(mx),(int)Math.floor(mz)).top(sea)-roof));
            }
            if(axes.size()<2||len<2||hw<5||hh<3||cover<6) continue;
            // Wide rooms under a finite roof fail most often. This is one decision per solver room, never per chunk.
            double stress=Noise.clamp(hw/(hw+cover*.35),0,1);
            long id=Noise.mix(seed^SALT^((long)centre*0x9E3779B97F4A7C15L));
            if(Noise.unit(id)<.25+.55*stress) add(body(id,List.copyOf(members),List.copyOf(axes),cx,cz,cos,sin,len,hw,hh));
        }
    }

    private static int root(int[] parent,int v) {
        int r=v;while(parent[r]!=r) r=parent[r];
        while(parent[v]!=v) {int next=parent[v];parent[v]=r;v=next;}
        return r;
    }

    private Body body(long id,List<Integer> segments,List<Axis> corridors,double axisX,double axisZ,double cos,double sin,double len,double hw,double hh) {
        double along=(Noise.unit(id^0x11L)-.5)*Math.min(len*.35,hw*.7);
        double cr=Math.max(1.5,Math.min(hw*.32,hw*.58-CORRIDOR_HALF_WIDTH));
        double side=Noise.unit(id^0x12L)<.5?-1:1;
        double across=side*(CORRIDOR_HALF_WIDTH+cr*.72);
        double x=axisX+along*cos-across*sin,z=axisZ+along*sin+across*cos;
        double ar=Math.max(2,Math.min(len*.28+hw*.35,hw*1.15));
        int peak=Math.max(1,(int)Math.floor(Math.min(MAX_PEAK,(hh*2-MIN_CLEARANCE)*(.45+.25*Noise.unit(id^0x14L)))));
        double ex=Math.abs(cos)*ar+Math.abs(sin)*cr,ez=Math.abs(sin)*ar+Math.abs(cos)*cr;
        double minX=x-ex,maxX=x+ex,minZ=z-ez,maxZ=z+ez;
        // Index the clear routes as well as the rubble ellipse. Otherwise a chunk containing the far end of a ROOM arm
        // would not see this body and could put an incidental boulder into the route the chamber reserves.
        for(var axis:corridors) {
            double x1=axis.x+axis.cos*axis.length,z1=axis.z+axis.sin*axis.length;
            minX=Math.min(minX,Math.min(axis.x,x1)-CORRIDOR_HALF_WIDTH);maxX=Math.max(maxX,Math.max(axis.x,x1)+CORRIDOR_HALF_WIDTH);
            minZ=Math.min(minZ,Math.min(axis.z,z1)-CORRIDOR_HALF_WIDTH);maxZ=Math.max(maxZ,Math.max(axis.z,z1)+CORRIDOR_HALF_WIDTH);
        }
        return new Body(id,segments,corridors,x,z,cos,sin,hw,ar,cr,peak,(int)Math.floor(minX),(int)Math.ceil(maxX),
                (int)Math.floor(minZ),(int)Math.ceil(maxZ));
    }

    private void add(Body body) {
        int cx0=Math.floorDiv(body.minX,16),cx1=Math.floorDiv(body.maxX,16);
        int cz0=Math.floorDiv(body.minZ,16),cz1=Math.floorDiv(body.maxZ,16);
        for(int cz=cz0;cz<=cz1;cz++) for(int cx=cx0;cx<=cx1;cx++)
            byChunk.computeIfAbsent(key(cx,cz),k->new ArrayList<>()).add(body);
    }

    /** Every body whose conservative bounds intersect exactly the 16x16 chunk beginning at {@code minX,minZ}. */
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0) throw new IllegalArgumentException("not a chunk minimum: "+minX+","+minZ);
        var found=byChunk.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));
        return found==null?List.of():List.copyOf(found);
    }

    /** Stable bodies whose conservative bounds meet an inclusive column rectangle. Used by the authoritative carve's
     *  halo without constructing decoration or depending on {@link CaveEnvironment}. */
    public List<Body> near(int minX,int minZ,int maxX,int maxZ) {
        if(maxX<minX||maxZ<minZ) throw new IllegalArgumentException("reversed breakdown bounds");
        var found=new java.util.TreeMap<Long,Body>();
        for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)
            for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++) {
                var at=byChunk.get(key(cx,cz));if(at==null) continue;
                for(var body:at) if(body.maxX>=minX&&body.minX<=maxX&&body.maxZ>=minZ&&body.minZ<=maxZ)
                    found.put(body.id,body);
            }
        return List.copyOf(found.values());
    }

    /** Rubble blocks above the carved floor at this column, clamped so the actual carved height keeps a walkable gap. */
    public int rubbleHeight(Body body,int x,int z,int carvedHeight) {
        int max=carvedHeight-MIN_CLEARANCE;
        if(max<=0||!body.boundsContain(x,z)) return 0;
        double dx=x+.5-body.x,dz=z+.5-body.z;
        for(var axis:body.corridors) {
            double axisDx=x+.5-axis.x,axisDz=z+.5-axis.z;
            double alongAxis=axisDx*axis.cos+axisDz*axis.sin;
            if(alongAxis>=-CORRIDOR_HALF_WIDTH&&alongAxis<=axis.length+CORRIDOR_HALF_WIDTH
                    &&Math.abs(-axisDx*axis.sin+axisDz*axis.cos)<CORRIDOR_HALF_WIDTH) return 0;
        }
        double along=(dx*body.cos+dz*body.sin)/body.alongRadius;
        double across=(-dx*body.sin+dz*body.cos)/body.acrossRadius;
        double d2=along*along+across*across;
        if(d2>=1) return 0;
        double cone=Math.pow(1-d2,.72);
        double rough=.72+.28*Noise.unit(seed^body.id^((long)x*0x632BE59BD9B4E019L)^((long)z*0x85157AF5D66D8415L));
        return Math.min(max,(int)Math.floor(body.peak*cone*rough+.35));
    }

    public int remainingClearance(Body body,int x,int z,int carvedHeight) {
        return carvedHeight-rubbleHeight(body,x,z,carvedHeight);
    }

    /** Blocks removed from the roof over this body's own debris column. The fall never removes more volume from a
     *  column than its planned rubble pile occupies, and it leaves the same reserved ROOM-arm corridors untouched. */
    public int scarDepth(Body body,int x,int z,int carvedHeight) {
        int rubble=rubbleHeight(body,x,z,carvedHeight);
        if(rubble<=0) return 0;
        int irregular=Noise.unit(seed^body.id^((long)x*0x9E3779B97F4A7C15L)^((long)z*0xC2B2AE3D27D4EB4FL))<.35?2:1;
        return Math.min(rubble,irregular);
    }

    /** The angular slab-rich heart of the fall; its apron uses smaller stable rock rubble. */
    public boolean core(Body body,int x,int z) {
        double dx=x+.5-body.x,dz=z+.5-body.z;
        double along=(dx*body.cos+dz*body.sin)/body.alongRadius;
        double across=(-dx*body.sin+dz*body.cos)/body.acrossRadius;
        return along*along+across*across<.32;
    }

    private static long key(int cx,int cz) {return ((long)cx<<32)|(cz&0xffffffffL);}
}
