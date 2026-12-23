package org.realisticworldgen.planet;

import java.util.*;

/** Lake components share a quantized hydraulic grade and retain the same acyclic drainage outlets. */
public final class LakeGraph {
    public record Lake(int id,int outlet,float level,int area,int inflows) {}
    private final int[] lakeId;
    private final List<Lake> lakes;
    private final Drainage drainage;
    private final float[] hydraulicGrades;
    private final boolean[] nearby;
    private record Scratch(int[] ids,double[] distances) {}
    private static final ThreadLocal<Scratch> SCRATCH=ThreadLocal.withInitial(()->new Scratch(new int[25],new double[25]));
    public LakeGraph(PlanetGrid grid,float[] height,Drainage drainage,int sea) {
        this.drainage=drainage;hydraulicGrades=null;lakeId=new int[grid.count];Arrays.fill(lakeId,-1);nearby=new boolean[grid.count];
        var result=new ArrayList<Lake>();boolean[] seen=new boolean[grid.count];var queue=new ArrayDeque<Integer>();
        for(int start=0;start<grid.count;start++) {
            if(seen[start]||!ponds(drainage,height,sea,start)) continue;
            var component=new ArrayList<Integer>();seen[start]=true;queue.add(start);float minimum=Float.POSITIVE_INFINITY;
            while(!queue.isEmpty()) {
                int i=queue.remove();component.add(i);minimum=Math.min(minimum,drainage.spill(i));
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int next=grid.neighbor(i,dx,dz);
                    if(!seen[next]&&ponds(drainage,height,sea,next)&&
                            Math.floor(drainage.spill(next))==Math.floor(drainage.spill(start))) {seen[next]=true;queue.add(next);}
                }
            }
            int id=result.size();float surface=(float)Math.floor(minimum);int wet=0;
            for(int i:component) {lakeId[i]=id;if(height[i]<surface) wet++;}
            int outlet=-1;float low=Float.POSITIVE_INFINITY;int inflows=0;
            for(int i:component) {
                int to=drainage.downstream(i);
                if(to>=0&&lakeId[to]!=id&&drainage.spill(to)<low) {outlet=to;low=drainage.spill(to);}
            }
            for(int i:component) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int from=grid.neighbor(i,dx,dz);if(lakeId[from]!=id&&drainage.downstream(from)==i) inflows++;
            }
            if(outlet<0) throw new IllegalStateException("Filled lake has no graph outlet");
            result.add(new Lake(id,outlet,surface,wet,inflows));
        }
        lakes=List.copyOf(result);
        for(int i=0;i<lakeId.length;i++)if(lakeId[i]>=0)
            for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++)nearby[grid.neighbor(i,dx,dz)]=true;
    }
    /** Whether water stands over a cell: ground the flood filled at least a tenth of a metre, that is not the sea. BASE
     *  LEVEL: ground under the waterline inland that the open sea does not reach is a hollow like any other (Drainage), and
     *  holds a lake where its hollow's surface stands over the sea; where that surface is the sea's own level, its water is
     *  the sea's level anyway, and the sampler floods it there. Wherever every cell under the sea is an outlet, the old
     *  test, ground over the sea. */
    private static boolean ponds(Drainage drainage,float[] height,int sea,int cell) {
        if(drainage.downstream(cell)<0||drainage.spill(cell)-height[cell]<.1) return false;
        return height[cell]>sea||Math.floor(drainage.spill(cell))>sea;
    }
    public List<Lake> lakes() {return lakes;}
    public int lake(int cell) {return lakeId[cell];}
    public float grade(int cell) {if(hydraulicGrades!=null)return hydraulicGrades[cell];int id=lakeId[cell];return id<0?(float)Math.floor(drainage.spill(cell)):lakes.get(id).level;}
    private LakeGraph(LakeGraph source,float[] grades,float[] height) {
        drainage=source.drainage;hydraulicGrades=grades;nearby=source.nearby;
        int[] areas=new int[source.lakes.size()];float[] levels=new float[areas.length];Arrays.fill(levels,Float.POSITIVE_INFINITY);
        for(int i=0;i<source.lakeId.length;i++) if(source.lakeId[i]>=0) {
            int id=source.lakeId[i];
            levels[id]=Math.min(levels[id],grades[i]);if(height[i]<grades[i])areas[id]++;
        }
        // A record whose AREA is zero is kept, deliberately, and this is worth stating because dropping
        // them looks like an obvious cleanup and is not. The area counts cells whose COARSE height sits
        // below the level; the sampler works on a finer surface, coarse height plus the unresolved part of
        // the regional displacement, which on a large preset runs tens of metres below the coarse value.
        // So a basin that holds nothing by the coarse measure can still pond water in the world, and the
        // cell ids are what the sampler uses to do it. Dropping the records removed that, and a river whose
        // grade had been set by one of those lakes was left with its water plane 17 m above the sampled
        // ground and no basin to hold it — caught by the river geometry test, not by the lake tests.
        lakeId=source.lakeId;
        var updated=new ArrayList<Lake>();
        for(var lake:source.lakes) updated.add(new Lake(lake.id,lake.outlet,levels[lake.id],areas[lake.id],lake.inflows));
        lakes=List.copyOf(updated);
    }
    LakeGraph withHydraulicGrades(float[] grades,float[] height) {return new LakeGraph(this,grades,height);}
    public double water(PlanetGrid grid,int face,double gx,double gz,double height) {
        int lake=lakeAt(grid,face,gx,gz,height);return lake<0?Double.NEGATIVE_INFINITY:lakes.get(lake).level;
    }
    /** R241. Whether lake {@code only} has a basin cell within {@code cells} of this grid point: a channel cut below
     *  the lake's surface there would drain it through its own valley walls. */
    boolean within(PlanetGrid grid,int face,double gx,double gz,double cells,int only) {
        int x=(int)Math.round(gx),z=(int)Math.round(gz),reach=(int)Math.ceil(cells);
        for(int dz=-reach;dz<=reach;dz++)for(int dx=-reach;dx<=reach;dx++) {
            int id=lakeId[grid.index(face,x+dx,z+dz)];
            if(id==only&&Math.hypot(gx-x-dx,gz-z-dz)<cells) return true;
        }
        return false;
    }
    int lakeAt(PlanetGrid grid,int face,double gx,double gz,double height) {
        int x=(int)Math.round(gx),z=(int)Math.round(gz);
        if(!nearby[grid.index(face,x,z)])return -1;
        // contain() authors a bank for every nearby lake, not just the nearest basin cell.
        // Where two admitted wet interiors overlap, the higher contained plane governs until
        // actual terrain separates them. Choosing a nearest-cell ID first printed its Voronoi
        // boundary as a water step through deep, continuous lake ground.
        int selected=-1;double level=Double.NEGATIVE_INFINITY,best=Double.POSITIVE_INFINITY;
        // The rounded centre is at most .5 away on each axis. An offset of two
        // is at least 1.5 away, outside the 1.15 footprint even after the float
        // cast. Grid folding changes cell IDs, not these local distances.
        // contain() still needs the outer ring for its wider bank fade.
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            int id=lakeId[grid.index(face,x+dx,z+dz)];if(id<0)continue;
            double candidate=lakes.get(id).level;if(!(height<candidate))continue;
            double distance=Math.hypot(gx-x-dx,gz-z-dz);
            // Keep the existing float-packed distance's footprint test exactly.
            if(!((float)distance<1.15))continue;
            if(candidate>level||candidate==level&&(distance<best||distance==best&&(selected<0||id<selected))) {
                selected=id;level=candidate;best=distance;
            }
        }
        return selected;
    }
    /** Continuous enclosing banks replace square water footprints at coarse-cell borders.
     * Channels subsequently cut their shared graph outlets through these banks. */
    public double contain(PlanetGrid grid,int face,double gx,double gz,double height) {
        int x=(int)Math.round(gx),z=(int)Math.round(gz);
        int centre=grid.index(face,x,z);
        if(!nearby[centre])return height;
        // At the centre of a square of four lake cells the nearest distance is sqrt(.5).
        // Starting the bank at .55 there raised a spike at every lattice crossing. Omit that
        // lake's bank inside the square. Its edges are already within .5 of a wet centre,
        // so this joins the original shore continuously and keeps other basins' banks.
        int interior=lakeId[centre];
        if(interior>=0) {
            int nx=gx<x?x-1:x+1,nz=gz<z?z-1:z+1;
            int across=grid.index(face,nx,z),along=grid.index(face,x,nz);
            if(across==centre||along==centre||lakeId[across]!=interior||lakeId[along]!=interior
                    ||lakeId[grid.index(face,nx,nz)]!=interior) interior=-1;
        }
        var scratch=SCRATCH.get();int count=0;
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++) {
            int id=lakeId[grid.index(face,x+dx,z+dz)];if(id<0||id==interior)continue;
            double distance=Math.hypot(gx-x-dx,gz-z-dz);int slot=0;
            while(slot<count&&scratch.ids[slot]!=id)slot++;
            if(slot==count) {scratch.ids[count]=id;scratch.distances[count++]=distance;}
            else scratch.distances[slot]=Math.min(scratch.distances[slot],distance);
        }
        double result=height;
        for(int slot=0;slot<count;slot++) {
            double distance=scratch.distances[slot];
            double rise=Noise.smooth(Noise.clamp((distance-.55)/.60,0,1));
            double fade=1-Noise.smooth(Noise.clamp((distance-1.45)/.70,0,1));
            result=Math.max(result,Noise.lerp(height,Math.max(height,lakes.get(scratch.ids[slot]).level+2),rise*fade));
        }
        return result;
    }
}
