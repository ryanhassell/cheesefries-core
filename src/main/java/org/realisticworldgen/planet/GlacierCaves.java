package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** C2: meltwater routes owned by a real valley glacier, from an ablation-zone moulin to its snout cave.
 * Accepted routes have two wet blocks of swimmer clearance throughout; the established snout cave supplies air
 * headroom only at the outlet. FALLING describes the placed fluid state, not proof that a later fluid tick ran. */
public final class GlacierCaves {
    public enum Code {KEEP, ICE, WATER, FALLING}
    public record Body(long id,int tongue,int moulinNode,double[] x,double[] y,double[] z,double radius,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public Body {
            x=x.clone();
            y=y.clone();
            z=z.clone();
        }
        @Override public double[] x(){return x.clone();}
        @Override public double[] y(){return y.clone();}
        @Override public double[] z(){return z.clone();}
        public double length(){
            double length=0;
            for(int i=1;i<x.length;i++) length+=Math.sqrt(sq(x[i]-x[i-1])+sq(y[i]-y[i-1])+sq(z[i]-z[i-1]));
            return length;
        }
        public Set<Long> chunks(){
            var out=new HashSet<Long>();
            double reach=radius+SHELL;
            for(int i=1;i<x.length;i++) {
                int minChunkX=Math.floorDiv((int)Math.floor(Math.min(x[i-1],x[i])-reach),16);
                int maxChunkX=Math.floorDiv((int)Math.ceil(Math.max(x[i-1],x[i])+reach),16);
                int minChunkZ=Math.floorDiv((int)Math.floor(Math.min(z[i-1],z[i])-reach),16);
                int maxChunkZ=Math.floorDiv((int)Math.ceil(Math.max(z[i-1],z[i])+reach),16);
                for(int cz=minChunkZ;cz<=maxChunkZ;cz++) for(int cx=minChunkX;cx<=maxChunkX;cx++) out.add(key(cx,cz));
            }
            return Set.copyOf(out);
        }
    }
    private static final double RADIUS=1.65,SHELL=1.25;
    private final Glaciers glaciers;
    private final List<Body> bodies;
    private final Map<Long,List<Body>> byChunk=new HashMap<>();
    private final Map<Long,Optional<Glaciers.At>> atCache=new ConcurrentHashMap<>();
    private final Map<Long,Column> columns=new ConcurrentHashMap<>();
    private record Column(int lo,Code[] code){}
    private record Relevant(Body body,int[] segments,int lo,int hi){}
    private record V(int x,int y,int z){}
    private static final Column EMPTY_COLUMN=new Column(0,new Code[0]);

    public static GlacierCaves of(PlanetModel model){
        var held=model.derived(GlacierCaves.class);
        return held!=null?held:model.derive(GlacierCaves.class,new GlacierCaves(model));
    }
    /** Cheap conservative gate before deriving this world's complete conduit inventory.
     *
     *  Every conduit point is either on its owning tongue's persisted centreline or at that tongue's persisted snout
     *  cave, and its complete owned radius is {@code RADIUS+SHELL}.  A tongue's source box already includes its traced
     *  wander, full ice/trimline reach, meltwater and a further 32-block margin, so that box contains every possible
     *  conduit and shell cell.  {@link Glaciers#touches(int, int)} indexes those boxes in coarse bins; it deliberately
     *  admits false positives at bin edges but cannot reject a chunk that a glacier cave could own. */
    public static boolean mayTouch(PlanetModel model,int minX,int minZ){
        return Glaciers.of(model).touches(minX,minZ);
    }
    private GlacierCaves(PlanetModel model){
        glaciers=Glaciers.of(model);
        var made=new ArrayList<Body>();
        for(var tongue:glaciers.tongues()){
            var body=build(tongue);
            if(body!=null&&connected(body))made.add(body);
        }
        bodies=List.copyOf(made);
        for(var b:bodies)for(long chunk:b.chunks())byChunk.computeIfAbsent(chunk,k->new ArrayList<>()).add(b);
    }
    private Body build(Glaciers.Tongue tongue){
        var layout=glaciers.layout(tongue);if(!layout.valid||layout.cave==null||tongue.tidewater()||layout.nodes()<8)return null;
        int first=Math.max(layout.ela+2,2);if(first>=layout.nodes()-5)return null;int last=layout.nodes()-5,m=-1;
        for(int i=first;i<=last;i++){
            double thick=layout.surface[i]-layout.floor[i];
            var at=glaciers.at((int)Math.floor(layout.px[i]),(int)Math.floor(layout.pz[i]));
            if(thick>=14&&layout.crevasse[i]<.20&&at!=null&&at.part()==Glaciers.Part.ICE&&at.tongue().id()==tongue.id()&&at.thickness()>=12){m=i;break;}
        }
        if(m<0)return null;
        var xs=new ArrayList<Double>();var ys=new ArrayList<Double>();var zs=new ArrayList<Double>();
        // The surface shaft is the only roof opening. Its water falls to the glacier bed.
        var moulin=glaciers.at((int)Math.floor(layout.px[m]),(int)Math.floor(layout.pz[m]));
        xs.add(layout.px[m]);ys.add((double)Math.floor(moulin.surface()));zs.add(layout.pz[m]);
        xs.add(layout.px[m]);ys.add(moulin.floor()+1.5);zs.add(layout.pz[m]);
        // Thereafter the conduit follows the glacier's own down-flow bed, safely under its ice roof.
        for(int i=m+1;i<layout.nodes();i+=2){var at=glaciers.at((int)Math.floor(layout.px[i]),(int)Math.floor(layout.pz[i]));if(at==null||at.part()!=Glaciers.Part.ICE||at.tongue().id()!=tongue.id())return null;xs.add(layout.px[i]);ys.add(at.floor()+1.5);zs.add(layout.pz[i]);}
        int end=layout.nodes()-1;if(xs.get(xs.size()-1)!=layout.px[end]){var at=glaciers.at((int)Math.floor(layout.px[end]),(int)Math.floor(layout.pz[end]));if(at==null||at.part()!=Glaciers.Part.ICE||at.tongue().id()!=tongue.id())return null;xs.add(layout.px[end]);ys.add(at.floor()+1.5);zs.add(layout.pz[end]);}
        var outlet=glaciers.at((int)Math.floor(layout.cave.x()),(int)Math.floor(layout.cave.z()));
        if(outlet==null||outlet.part()!=Glaciers.Part.ICE||outlet.tongue().id()!=tongue.id()
                ||!layout.caveAir(layout.cave.x(),layout.cave.floor(),layout.cave.z()))return null;
        xs.add(layout.cave.x());ys.add((double)layout.cave.floor());zs.add(layout.cave.z());
        double[] x=values(xs),y=values(ys),z=values(zs);double reach=RADIUS+SHELL;
        int minX=(int)Math.floor(Arrays.stream(x).min().orElse(0)-reach),maxX=(int)Math.ceil(Arrays.stream(x).max().orElse(0)+reach);
        int minY=(int)Math.floor(Arrays.stream(y).min().orElse(0)-reach),maxY=(int)Math.ceil(Arrays.stream(y).max().orElse(0)+reach);
        int minZ=(int)Math.floor(Arrays.stream(z).min().orElse(0)-reach),maxZ=(int)Math.ceil(Arrays.stream(z).max().orElse(0)+reach);
        if(x.length>512)return null;
        return new Body(Noise.mix(tongue.seed()^0xC2CA7EL),tongue.id(),m,x,y,z,RADIUS,minX,minY,minZ,maxX,maxY,maxZ);
    }
    private boolean connected(Body b){
        var wet=new HashSet<V>();double reach=b.radius+SHELL;
        for(int i=1;i<b.x.length;i++){
            int x0=(int)Math.floor(Math.min(b.x[i-1],b.x[i])-reach),x1=(int)Math.ceil(Math.max(b.x[i-1],b.x[i])+reach);
            int z0=(int)Math.floor(Math.min(b.z[i-1],b.z[i])-reach),z1=(int)Math.ceil(Math.max(b.z[i-1],b.z[i])+reach);
            int y0=(int)Math.floor(Math.min(b.y[i-1],b.y[i])-reach),y1=(int)Math.ceil(Math.max(b.y[i-1],b.y[i])+reach);
            for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)
                if(segmentDistance(b,i,x+.5,y+.5,z+.5)<=b.radius&&hollow(interiorCode(b,x,y,z)))wet.add(new V(x,y,z));
        }
        V start=new V((int)Math.floor(b.x[0]),(int)Math.floor(b.y[0])-1,(int)Math.floor(b.z[0]));
        int n=b.x.length-1;
        V end=new V((int)Math.floor(b.x[n]),(int)Math.floor(b.y[n]),(int)Math.floor(b.z[n]));
        if(!wet.contains(start)||!wet.contains(end)||!clearance(b,wet,start)||!clearance(b,wet,end))return false;
        var seen=new HashSet<V>();var q=new ArrayDeque<V>();seen.add(start);q.add(start);int[][] d={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!q.isEmpty()){
            var v=q.removeFirst();
            for(var a:d){
                var w=new V(v.x+a[0],v.y+a[1],v.z+a[2]);
                if(wet.contains(w)&&clearance(b,wet,w)&&seen.add(w))q.addLast(w);
            }
        }
        return seen.contains(end);
    }
    /** A swimmer has a second water cell overhead, except at the established snout cave where its existing air is the head space. */
    private boolean clearance(Body b,Set<V> wet,V value){
        if(wet.contains(new V(value.x,value.y+1,value.z)))return true;
        return glaciers.layout(b.tongue).caveAir(value.x+.5,value.y+1,value.z+.5);
    }
    public List<Body> bodies(){return bodies;}
    public boolean touches(int minX,int minZ){return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){return hollow(code(x,y,z));}
    public boolean owns(int x,int y,int z){return code(x,y,z)!=Code.KEEP;}
    public int[] bounds(int x,int z){
        Column column=column(x,z);
        return column.code.length==0?CaveRegistry.EMPTY:new int[]{column.lo,column.lo+column.code.length-1};
    }
    public int[] hollowSpans(int x,int z){
        int[] bounds=bounds(x,z);
        if(bounds.length==0)return CaveRegistry.EMPTY;
        int[] out=new int[(bounds[1]-bounds[0]+1)*2];
        int count=0,start=Integer.MIN_VALUE;
        for(int y=bounds[0];y<=bounds[1]+1;y++){
            boolean in=y<=bounds[1]&&hollow(code(x,y,z));
            if(in&&start==Integer.MIN_VALUE)start=y;
            else if(!in&&start!=Integer.MIN_VALUE){
                out[count++]=start;
                out[count++]=y-1;
                start=Integer.MIN_VALUE;
            }
        }
        return count==0?CaveRegistry.EMPTY:Arrays.copyOf(out,count);
    }
    public Code code(int x,int y,int z){
        Column column=column(x,z);
        return y<column.lo||y>=column.lo+column.code.length?Code.KEEP:column.code[y-column.lo];
    }
    private Column column(int x,int z){
        if(near(x,z).isEmpty())return EMPTY_COLUMN;
        return columns.computeIfAbsent(blockKey(x,z),k->makeColumn(x,z));
    }
    private Column makeColumn(int x,int z){
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        var relevant=new ArrayList<Relevant>();
        for(var body:near(x,z)){
            int[] segments=relevantSegments(body,x+.5,z+.5);
            if(segments.length==0)continue;
            double reach=body.radius+SHELL;int bodyLo=Integer.MAX_VALUE,bodyHi=Integer.MIN_VALUE;
            for(int segment:segments){
                bodyLo=Math.min(bodyLo,(int)Math.floor(Math.min(body.y[segment-1],body.y[segment])-reach));
                bodyHi=Math.max(bodyHi,(int)Math.ceil(Math.max(body.y[segment-1],body.y[segment])+reach));
            }
            relevant.add(new Relevant(body,segments,bodyLo,bodyHi));lo=Math.min(lo,bodyLo);hi=Math.max(hi,bodyHi);
        }
        if(lo>hi)return EMPTY_COLUMN;
        Code[] code=new Code[hi-lo+1];
        Arrays.fill(code,Code.KEEP);
        for(int y=lo;y<=hi;y++)for(var entry:relevant){
            if(y<entry.lo||y>entry.hi)continue;
            Code candidate=code(entry.body,entry.segments,x,y,z);int i=y-lo;
            if(candidate==Code.WATER||candidate==Code.FALLING){code[i]=candidate;break;}
            if(candidate==Code.ICE)code[i]=candidate;
        }
        return new Column(lo,code);
    }
    private Code code(Body b,int[] segments,int x,int y,int z){
        double d=distance(b,segments,x+.5,y+.5,z+.5);if(d>b.radius+SHELL)return Code.KEEP;
        return code(b,d,x,y,z);
    }
    private Code code(Body b,double d,int x,int y,int z){
        if(d<=b.radius)return interiorCode(b,x,y,z);
        var at=at(x,z);if(at==null||at.tongue().id()!=b.tongue||at.part()!=Glaciers.Part.ICE)return Code.KEEP;
        int surface=(int)Math.floor(at.surface()),floor=(int)Math.floor(at.floor());if(y<floor||y>surface)return Code.KEEP;
        var layout=glaciers.layout(b.tongue);if(layout.caveAir(x+.5,y,z+.5))return Code.KEEP;
        return Code.ICE;
    }
    private Code interiorCode(Body b,int x,int y,int z){
        var at=at(x,z);if(at==null||at.tongue().id()!=b.tongue||at.part()!=Glaciers.Part.ICE)return Code.KEEP;
        int surface=(int)Math.floor(at.surface()),floor=(int)Math.floor(at.floor());if(y<floor||y>surface)return Code.KEEP;
        var layout=glaciers.layout(b.tongue);boolean existingCave=layout.caveAir(x+.5,y,z+.5);
        if(existingCave&&y>layout.cave.floor())return Code.KEEP;
        int n=b.x.length-1;boolean moulin=Math.hypot(x+.5-b.x[0],z+.5-b.z[0])<=b.radius+1;
        boolean outlet=Math.hypot(x+.5-b.x[n],z+.5-b.z[n])<=b.radius+1;
        if(!moulin&&!outlet&&y>surface-3)return Code.KEEP;
        return moulin&&y<surface?Code.FALLING:Code.WATER;
    }
    private static double distance(Body body,int[] segments,double x,double y,double z){
        double best=Double.POSITIVE_INFINITY;
        for(int segment:segments)best=Math.min(best,segmentDistance(body,segment,x,y,z));
        return best;
    }
    private static int[] relevantSegments(Body body,double x,double z){
        int[] found=new int[body.x.length-1];int count=0;double reach=body.radius+SHELL;
        for(int i=1;i<body.x.length;i++)if(horizontalSegmentDistance(body,i,x,z)<=reach)found[count++]=i;
        return Arrays.copyOf(found,count);
    }
    private static double horizontalSegmentDistance(Body body,int i,double x,double z){
        double ax=body.x[i-1],az=body.z[i-1],dx=body.x[i]-ax,dz=body.z[i]-az;
        double lengthSquared=dx*dx+dz*dz;
        double q=lengthSquared<1e-9?0:Noise.clamp(((x-ax)*dx+(z-az)*dz)/lengthSquared,0,1);
        return Math.hypot(x-ax-q*dx,z-az-q*dz);
    }
    private static double segmentDistance(Body body,int i,double x,double y,double z){
        double ax=body.x[i-1],ay=body.y[i-1],az=body.z[i-1];
        double dx=body.x[i]-ax,dy=body.y[i]-ay,dz=body.z[i]-az;
        double lengthSquared=dx*dx+dy*dy+dz*dz;
        double q=lengthSquared<1e-9?0:Noise.clamp(((x-ax)*dx+(y-ay)*dy+(z-az)*dz)/lengthSquared,0,1);
        return Math.sqrt(sq(x-ax-q*dx)+sq(y-ay-q*dy)+sq(z-az-q*dz));
    }
    public void forEachShielded(int minX,int minZ,Shield out){
        if(!touches(minX,minZ))return;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++){
            int[] b=bounds(x,z);if(b.length==0)continue;
            for(int y=b[0];y<=b[1];y++)if(code(x,y,z)!=Code.KEEP)out.set(x,y,z);
        }
    }
    public interface Shield{void set(int x,int y,int z);}
    private List<Body>nearChunk(int minX,int minZ){var a=byChunk.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return a==null?List.of():a;}
    private List<Body>near(int x,int z){return nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);}
    private Glaciers.At at(int x,int z){return atCache.computeIfAbsent(blockKey(x,z),k->Optional.ofNullable(glaciers.at(x,z))).orElse(null);}
    private static double[] values(List<Double>a){return a.stream().mapToDouble(Double::doubleValue).toArray();}
    private static boolean hollow(Code code){return code==Code.WATER||code==Code.FALLING;}
    private static double sq(double x){return x*x;}
    private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}
    private static long blockKey(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
