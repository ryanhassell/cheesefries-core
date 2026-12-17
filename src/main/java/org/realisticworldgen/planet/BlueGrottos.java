package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Blue Grotto wonder derived from a final D1 sea cave. It adds no hollow: acceptance requires a two-block-high swim
 * route from a genuinely submerged face open to marine source water into the roofed back of the parent cave. The
 * retained lower route cells carry a dimensionless water-path transmission used by the client with live sky light.
 * Nothing here emits light: a closed aperture or night sky must make the effect dark.
 */
public final class BlueGrottos {
    public record Cell(int x,int y,int z) {}
    /** Exact submerged portal and the neighboring open-ocean column whose live sky light drives the effect. */
    public record Aperture(Cell portal,int oceanX,int oceanZ,int waterSurfaceY) {}
    public record OpticalSample(int x,int y,int z,int distance,double transmission) implements BlueGrottoOptics.Source {}
    public record Body(long id,long seaCaveId,Aperture aperture,Cell back,List<Cell> route,List<OpticalSample> samples,double attenuationLength,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ,Set<Long> chunks) {
        public Body {
            route=List.copyOf(route);samples=List.copyOf(samples);chunks=Set.copyOf(chunks);
        }
    }
    public record Stats(int seaCaves,int submergedPortals,int connected,int accepted) {}

    private static final long SALT=0xB10E_6A0770L;
    /** Clear blue marine water: geometry-only attenuation, multiplied by live sky light by the client. */
    public static final double ATTENUATION_LENGTH=24;
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int[][] STEP={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    private final PlanetModel model;
    private final SeaCaves seaCaves;
    private final List<Body> bodies;
    private final Map<Long,List<Body>> byChunk=new HashMap<>();
    private final Map<Long,OpticalSample> samples=new HashMap<>();
    private final Set<Long> route=new HashSet<>();
    private final Stats stats;

    public static BlueGrottos of(PlanetModel model) {
        var held=model.derived(BlueGrottos.class);
        return held!=null?held:model.derive(BlueGrottos.class,new BlueGrottos(model));
    }

    private BlueGrottos(PlanetModel model) {
        this.model=model;seaCaves=SeaCaves.of(model);
        var made=new ArrayList<Body>();int portals=0,connected=0;
        for(var parent:seaCaves.bodies()) {
            var candidate=candidate(parent);
            if(candidate.portals>0)portals++;
            if(candidate.path!=null)connected++;
            if(candidate.path==null)continue;
            var body=body(parent,candidate);
            made.add(body);
            for(long chunk:body.chunks)byChunk.computeIfAbsent(chunk,unused->new ArrayList<>()).add(body);
            for(var cell:body.route)route.add(voxel(cell.x,cell.y,cell.z));
            for(var sample:body.samples)samples.merge(voxel(sample.x,sample.y,sample.z),sample,
                    (a,b)->a.distance<=b.distance?a:b);
        }
        for(var entry:byChunk.entrySet())entry.setValue(List.copyOf(entry.getValue()));
        bodies=List.copyOf(made);stats=new Stats(seaCaves.bodies().size(),portals,connected,bodies.size());
    }

    private record Candidate(int portals,List<Cell> path,Map<Cell,Integer> distances) {}

    private Candidate candidate(SeaCaves.Body body) {
        int sea=model.config.seaLevel();var feet=new HashSet<Cell>();var portals=new ArrayDeque<Cell>();var backs=new HashSet<Cell>();
        for(int z=body.minZ();z<=body.maxZ();z++)for(int x=body.minX();x<=body.maxX();x++) {
            int[] spans=seaCaves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2)for(int y=spans[i];y<spans[i+1]&&y+1<=sea;y++) {
                if(seaCaves.code(x,y,z)!=SeaCaves.WATER||seaCaves.code(x,y+1,z)!=SeaCaves.WATER)continue;
                var cell=new Cell(x,y,z);feet.add(cell);
                if(along(body,x,z)>.65)backs.add(cell);
                if(openOceanFace(x,y,z,sea))portals.add(cell);
            }
        }
        int portalCount=portals.size();
        if(portals.isEmpty()||backs.isEmpty())return new Candidate(portalCount,null,Map.of());
        var seen=new HashSet<Cell>();var previous=new HashMap<Cell,Cell>();var distances=new HashMap<Cell,Integer>();
        for(var portal:portals)if(seen.add(portal)){previous.put(portal,null);distances.put(portal,0);}
        Cell reached=null;
        while(!portals.isEmpty()) {
            var at=portals.removeFirst();
            if(reached==null&&backs.contains(at))reached=at;
            for(var d:STEP) {
                var next=new Cell(at.x+d[0],at.y+d[1],at.z+d[2]);
                if(feet.contains(next)&&seen.add(next)){
                    previous.put(next,at);distances.put(next,distances.get(at)+1);portals.addLast(next);
                }
            }
        }
        if(reached==null)return new Candidate(portalCount,null,Map.copyOf(distances));
        var reversed=new ArrayList<Cell>();
        for(Cell at=reached;at!=null;at=previous.get(at))reversed.add(at);
        var path=new ArrayList<Cell>(reversed.size());
        for(int i=reversed.size()-1;i>=0;i--)path.add(reversed.get(i));
        return new Candidate(portalCount,List.copyOf(path),Map.copyOf(distances));
    }

    private Body body(SeaCaves.Body parent,Candidate candidate) {
        var path=candidate.path;long id=Noise.mix(model.seed^SALT^parent.id());var optical=new ArrayList<OpticalSample>();
        for(var entry:candidate.distances.entrySet()) {
            var cell=entry.getKey();int distance=entry.getValue();
            optical.add(new OpticalSample(cell.x,cell.y,cell.z,distance,Math.exp(-distance/ATTENUATION_LENGTH)));
        }
        optical.sort(java.util.Comparator.comparingInt(OpticalSample::x).thenComparingInt(OpticalSample::z).thenComparingInt(OpticalSample::y));
        int minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE;
        int maxX=Integer.MIN_VALUE,maxY=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        var chunks=new LinkedHashSet<Long>();
        for(var sample:optical) {
            minX=Math.min(minX,sample.x);minY=Math.min(minY,sample.y);minZ=Math.min(minZ,sample.z);
            maxX=Math.max(maxX,sample.x);maxY=Math.max(maxY,sample.y+1);maxZ=Math.max(maxZ,sample.z);
            chunks.add(CaveRegistry.chunk(Math.floorDiv(sample.x,16),Math.floorDiv(sample.z,16)));
        }
        var aperture=aperture(path.getFirst(),model.config.seaLevel());
        if(aperture==null)throw new IllegalStateException("accepted Blue Grotto route lost its open-ocean aperture");
        return new Body(id,parent.id(),aperture,path.getLast(),path,optical,ATTENUATION_LENGTH,
                minX,minY,minZ,maxX,maxY,maxZ,chunks);
    }

    public List<Body> bodies(){return bodies;}
    public Stats stats(){return stats;}
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");
        return byChunk.getOrDefault(CaveRegistry.chunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of());
    }
    public boolean touches(int minX,int minZ){return !nearChunk(minX,minZ).isEmpty();}
    public boolean route(int x,int y,int z){return route.contains(voxel(x,y,z));}
    public List<Body> near(int x,int z){return byChunk.getOrDefault(CaveRegistry.chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    /** Lower or upper cell of a two-high connected water sample; constant-time after the chunk lookup. */
    public OpticalSample sample(int x,int y,int z){
        var lower=samples.get(voxel(x,y,z));var upper=samples.get(voxel(x,y-1,z));
        if(lower==null)return upper;if(upper==null)return lower;
        return lower.transmission>=upper.transmission?lower:upper;
    }
    /** Water-path transmission only. Callers must multiply by live sky light at {@link Body#aperture()}. */
    public double transmission(int x,int y,int z){var sample=sample(x,y,z);return sample==null?0:sample.transmission;}
    /** Pure client contract: water-path transmission multiplied by live aperture daylight and weather. */
    public static double daylight(double transmission,int sky,boolean sunUp,double night,double rain,double thunder) {
        if(!sunUp)return 0;
        double weather=(1-.65*Noise.clamp(rain,0,1))*(1-.85*Noise.clamp(thunder,0,1));
        return Noise.clamp(transmission*Noise.clamp(sky/15.0,0,1)*(1-Noise.clamp(night,0,1))*weather,0,1);
    }

    private boolean openOceanFace(int x,int y,int z,int sea) {
        return aperture(new Cell(x,y,z),sea)!=null;
    }
    private Aperture aperture(Cell portal,int sea) {
        for(var d:HORIZONTAL) {
            int nx=portal.x+d[0],nz=portal.z+d[1];var column=model.column(nx,nz);
            if(seaCaves.code(nx,portal.y,nz)==SeaCaves.KEEP&&seaCaves.code(nx,portal.y+1,nz)==SeaCaves.KEEP
                    &&column.top(sea)<portal.y&&portal.y+1<=sea&&column.water()==sea&&column.channelDistance()>=2.5)
                return new Aperture(portal,nx,nz,sea);
        }
        return null;
    }

    private static double along(SeaCaves.Body body,int x,int z) {
        double ex=body.backX()-body.mouthX(),ez=body.backZ()-body.mouthZ();
        return Noise.clamp(((x+.5-body.mouthX())*ex+(z+.5-body.mouthZ())*ez)/(ex*ex+ez*ez),0,1);
    }
    private static long voxel(int x,int y,int z) {
        return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);
    }
}
