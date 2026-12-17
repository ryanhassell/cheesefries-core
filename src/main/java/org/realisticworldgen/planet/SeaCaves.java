package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** D1 chambers cut at present sea level into exposed coastal cliffs. */
public final class SeaCaves {
    public static final byte KEEP=0,AIR=1,WATER=2;
    public static final int ROOF=3;
    private static final long SALT=0xD1EACA7E5L;
    private static final int[][] NEIGHBORS={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    public record Body(long id,double length,Lithology.Unit host,double exposure,double resistance,double weakBed,
                       double mouthX,double mouthZ,double backX,double backZ,double floor,double halfWidth,double height,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public Set<Long> chunks() {
            var chunks=new HashSet<Long>();
            for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)
                for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++) chunks.add(key(x,z));
            return Set.copyOf(chunks);
        }
    }

    private final PlanetModel model;
    private final int sea;
    private final List<Body> bodies;
    private final Map<Long,List<Body>> index=new HashMap<>();
    private final Map<Long,int[]> columns=new ConcurrentHashMap<>();
    private final Set<Long> accessRoute=new HashSet<>();
    private final Map<Long,Set<Long>> validatedRoutes=new HashMap<>();

    public static SeaCaves of(PlanetModel model) {
        var held=model.derived(SeaCaves.class);
        return held!=null?held:model.derive(SeaCaves.class,new SeaCaves(model));
    }

    private SeaCaves(PlanetModel model) {
        this.model=model;
        sea=model.config.seaLevel();
        var made=new ArrayList<Body>();
        for(int cell=0;cell<model.grid.count;cell++) {
            if(model.coasts.kind(cell)!=Coasts.Kind.CLIFF) continue;
            double exposure=model.coasts.exposure(cell);
            double resistance=model.rockStrength().resistance(cell);
            double bed=model.rockStrength().bedding(cell);
            if(exposure<.48||bed>-.08&&resistance>.60) continue;
            long draw=Noise.mix(model.seed^SALT^(long)cell*0x9E3779B97F4A7C15L);
            if(Noise.unit(draw)>.18) continue;
            Body body=build(cell,exposure,resistance,bed,draw);
            if(body==null) continue;
            boolean spaced=true;
            for(var old:made) if(Math.hypot(old.mouthX-body.mouthX,old.mouthZ-body.mouthZ)<112) {spaced=false;break;}
            if(spaced) {made.add(body);accessRoute.addAll(validatedRoutes.getOrDefault(body.id,Set.of()));}
            validatedRoutes.remove(body.id);
        }
        bodies=List.copyOf(made);
        for(var body:bodies) for(long chunk:body.chunks())
            index.computeIfAbsent(chunk,unused->new ArrayList<>()).add(body);
    }

    private Body build(int cell,double exposure,double resistance,double bed,long id) {
        int face=model.grid.face(cell),gx=model.grid.x(cell),gz=model.grid.z(cell);
        double[] land=model.grid.block(face,gx,gz),ocean=null;
        double least=Double.POSITIVE_INFINITY;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            int next=model.grid.neighbor(cell,dx,dz);
            if(model.height(next)>sea||model.grid.face(next)!=face) continue;
            double[] p=model.grid.block(model.grid.face(next),model.grid.x(next),model.grid.z(next));
            double d=Math.hypot(p[0]-land[0],p[1]-land[1]);
            if(d>model.config.cellWidth()*2) continue;// a wrapped/cube layout seam is not adjacent Minecraft terrain
            if(d<least) {least=d;ocean=p;}
        }
        if(ocean==null) return null;
        if(model.column((int)Math.floor(land[0]),(int)Math.floor(land[1])).height()<=sea||!marine(ocean[0],ocean[1])) return null;

        // Keep the coarse landward direction: after bisection the two endpoints are almost coincident and no longer
        // carry a usable normal. Only the shoreline point is refined below.
        double nx=land[0]-ocean[0],nz=land[1]-ocean[1],n=Math.hypot(nx,nz);
        if(n<1) return null;
        nx/=n;nz/=n;
        // Locate the actual fine-column crossing rather than carving at the coarse cell centre.
        double lx=land[0],lz=land[1],ox=ocean[0],oz=ocean[1];
        for(int i=0;i<14;i++) {
            double mx=(lx+ox)*.5,mz=(lz+oz)*.5;
            if(model.column((int)Math.floor(mx),(int)Math.floor(mz)).height()>sea) {lx=mx;lz=mz;}
            else {ox=mx;oz=mz;}
        }
        double mouthX=lx-nx*1.5,mouthZ=lz-nz*1.5;
        if(!marine(mouthX,mouthZ)) return null;
        double length=14+20*Noise.unit(id^1),backX=mouthX+nx*length,backZ=mouthZ+nz*length;
        double halfWidth=2.2+2.1*Noise.unit(id^2),height=4.2+2.8*Noise.unit(id^3),floor=sea-2;
        var host=model.lithology.unit(backX,backZ,sea+.5);
        if(!rock(host)) return null;
        double reach=halfWidth+2;
        int minX=(int)Math.floor(Math.min(mouthX,backX)-reach),maxX=(int)Math.ceil(Math.max(mouthX,backX)+reach);
        int minZ=(int)Math.floor(Math.min(mouthZ,backZ)-reach),maxZ=(int)Math.ceil(Math.max(mouthZ,backZ)+reach);
        int minY=(int)Math.floor(floor-1),maxY=(int)Math.ceil(floor+height+ROOF+1);
        var body=new Body(id,length,host,exposure,resistance,bed,mouthX,mouthZ,backX,backZ,floor,halfWidth,height,
                minX,minY,minZ,maxX,maxY,maxZ);
        return valid(body)?body:null;
    }

    public List<Body> bodies(){return bodies;}
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)
            throw new IllegalArgumentException("not a chunk minimum");
        var found=index.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));
        return found==null?List.of():List.copyOf(found);
    }
    public boolean touches(int minX,int minZ){return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){return code(x,y,z)!=KEEP;}
    /** One deterministic two-block-high route from a real ocean mouth to the cave's roofed back. */
    public boolean accessRoute(int x,int y,int z){return accessRoute.contains(voxel(x,y,z));}
    public boolean owns(int x,int y,int z) {
        if(claims(x,y,z)) return true;
        if(openSea(x,y,z)) return false;
        for(var d:NEIGHBORS) if(claims(x+d[0],y+d[1],z+d[2])) return true;
        return false;
    }
    public byte code(int x,int y,int z) {
        return in(y,cachedSpans(x,z))?(y<=sea?WATER:AIR):KEEP;
    }
    public int[] hollowSpans(int x,int z) {
        int[] spans=cachedSpans(x,z);
        return spans.length==0?CaveRegistry.EMPTY:spans.clone();
    }
    private int[] cachedSpans(int x,int z) {
        if(at(x,z).isEmpty()) return CaveRegistry.EMPTY;
        return columns.computeIfAbsent(key(x,z),unused->{
            int[] out=CaveRegistry.EMPTY;
            for(var body:at(x,z)) {
                int[] next=span(body,x,z);
                if(next.length>0) out=out.length==0?next:merge(out,next);
            }
            return out;
        });
    }
    public void forEachShielded(int minX,int minZ,Shield output) {
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=cachedSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<=spans[i+1];y++) {
                shield(minX,minZ,x,y,z,output);
                for(var d:NEIGHBORS) shield(minX,minZ,x+d[0],y+d[1],z+d[2],output);
            }
        }
    }
    public interface Shield {void set(int x,int y,int z);}

    private int[] span(Body body,int x,int z) {
        if(x<body.minX||x>body.maxX||z<body.minZ||z>body.maxZ) return CaveRegistry.EMPTY;
        double ex=body.backX-body.mouthX,ez=body.backZ-body.mouthZ,l2=ex*ex+ez*ez;
        double q=Noise.clamp(((x+.5-body.mouthX)*ex+(z+.5-body.mouthZ)*ez)/l2,0,1);
        double cx=body.mouthX+q*ex,cz=body.mouthZ+q*ez;
        double d=Math.hypot(x+.5-cx,z+.5-cz);
        double width=body.halfWidth*(.78+.22*Math.sin(Math.PI*q));
        if(d>=width) return CaveRegistry.EMPTY;
        double shape=Math.sqrt(Math.max(0,1-d*d/(width*width)));
        double rough=.90+.10*Noise.value(model.seed^body.id,x/5.0,0,z/5.0);
        int lo=(int)Math.ceil(body.floor+.35*(1-shape));
        int hi=(int)Math.floor(body.floor+body.height*shape*rough);
        var column=model.column(x,z);int ground=column.top(sea);
        boolean mouth=q<=.18&&marine(column);
        if(!mouth&&(Double.isFinite(column.water())||Double.isFinite(column.fallingWater())
                ||column.wetland()>=Wetlands.BIOME_BAR)) return CaveRegistry.EMPTY;
        if(!mouth) hi=Math.min(hi,ground-ROOF);
        if(hi-lo+1<2) return CaveRegistry.EMPTY;

        var parts=new ArrayList<Integer>();int start=Integer.MIN_VALUE;
        for(int y=lo;y<=hi+1;y++) {
            boolean existingWater=y<=hi&&mouth&&y>column.height()&&y<=sea;
            boolean host=y<=hi&&(existingWater||model.lithology.unit(x+.5,z+.5,y+.5)==body.host);
            if(host&&start==Integer.MIN_VALUE) start=y;
            else if(!host&&start!=Integer.MIN_VALUE) {
                if(y-start>=2) {parts.add(start);parts.add(y-1);}
                start=Integer.MIN_VALUE;
            }
        }
        return parts.stream().mapToInt(Integer::intValue).toArray();
    }

    private boolean valid(Body body) {
        int sx=body.maxX-body.minX+1,sy=body.maxY-body.minY+1,sz=body.maxZ-body.minZ+1,plane=sx*sz;
        boolean[] feet=new boolean[plane*sy];var queue=new ArrayDeque<Integer>();var backs=new HashSet<Integer>();
        boolean mouthWater=false,roofedBack=false;
        for(int z=body.minZ;z<=body.maxZ;z++) for(int x=body.minX;x<=body.maxX;x++) {
            int[] spans=span(body,x,z);double q=along(body,x,z);int ground=model.column(x,z).top(sea);
            for(int i=0;i<spans.length;i+=2) {
                if(q<.18&&spans[i]<=sea&&spans[i+1]>=sea) mouthWater=true;
                if(q>.72&&spans[i+1]<=ground-ROOF) roofedBack=true;
                for(int y=spans[i];y<spans[i+1];y++) {
                    int v=(y-body.minY)*plane+(z-body.minZ)*sx+x-body.minX;feet[v]=true;
                    if(q<.18&&marine(x,z)&&y<=sea) queue.add(v);
                    if(q>.72) backs.add(v);
                }
            }
        }
        if(!mouthWater||!roofedBack||queue.isEmpty()||backs.isEmpty()) return false;
        boolean[] seen=new boolean[feet.length];int[] parent=new int[feet.length];Arrays.fill(parent,-2);
        for(int v:queue) {seen[v]=true;parent[v]=-1;}
        while(!queue.isEmpty()) {
            int v=queue.removeFirst();
            if(backs.contains(v)) {
                var route=new HashSet<Long>();
                for(int at=v;at>=0;at=parent[at]) {
                    int yi=at/plane,c=at%plane,zi=c/sx,xi=c%sx;
                    int x=body.minX+xi,y=body.minY+yi,z=body.minZ+zi;
                    route.add(voxel(x,y,z));route.add(voxel(x,y+1,z));
                }
                validatedRoutes.put(body.id,Set.copyOf(route));
                return true;
            }
            int yi=v/plane,c=v%plane,zi=c/sx,xi=c%sx;
            if(xi>0) enqueue(v,v-1,feet,seen,parent,queue);if(xi+1<sx) enqueue(v,v+1,feet,seen,parent,queue);
            if(zi>0) enqueue(v,v-sx,feet,seen,parent,queue);if(zi+1<sz) enqueue(v,v+sx,feet,seen,parent,queue);
            if(yi>0) enqueue(v,v-plane,feet,seen,parent,queue);if(yi+1<sy) enqueue(v,v+plane,feet,seen,parent,queue);
        }
        return false;
    }

    private static boolean rock(Lithology.Unit unit) {return unit!=Lithology.Unit.GYPSUM&&unit!=Lithology.Unit.ANHYDRITE&&unit!=Lithology.Unit.HALITE;}
    private boolean marine(double x,double z){return marine(model.column((int)Math.floor(x),(int)Math.floor(z)));}
    private boolean marine(int x,int z){return marine(model.column(x,z));}
    private boolean marine(PlanetModel.Sample column){return column.height()<sea&&column.water()==sea&&column.channelDistance()>=2.5;}
    private boolean openSea(int x,int y,int z) {
        var column=model.column(x,z);
        return y>column.height()&&(y<=sea?marine(column):y>sea);
    }
    private List<Body> at(int x,int z) {
        var found=index.get(key(Math.floorDiv(x,16),Math.floorDiv(z,16)));
        return found==null?List.of():found;
    }
    private static double along(Body b,int x,int z) {
        double ex=b.backX-b.mouthX,ez=b.backZ-b.mouthZ;
        return Noise.clamp(((x+.5-b.mouthX)*ex+(z+.5-b.mouthZ)*ez)/(ex*ex+ez*ez),0,1);
    }
    private static void enqueue(int from,int v,boolean[] feet,boolean[] seen,int[] parent,ArrayDeque<Integer> queue) {
        if(feet[v]&&!seen[v]) {seen[v]=true;parent[v]=from;queue.addLast(v);}
    }
    private static void shield(int minX,int minZ,int x,int y,int z,Shield out) {
        if(x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16) out.set(x,y,z);
    }
    private static int[] merge(int[] a,int[] b) {
        var pairs=new ArrayList<int[]>();
        for(int i=0;i<a.length;i+=2) pairs.add(new int[]{a[i],a[i+1]});
        for(int i=0;i<b.length;i+=2) pairs.add(new int[]{b[i],b[i+1]});
        pairs.sort(Comparator.comparingInt(v->v[0]));
        int[] out=new int[pairs.size()*2];int n=0,lo=pairs.get(0)[0],hi=pairs.get(0)[1];
        for(int i=1;i<pairs.size();i++) {
            int[] p=pairs.get(i);
            if(p[0]<=hi+1) hi=Math.max(hi,p[1]);
            else {out[n++]=lo;out[n++]=hi;lo=p[0];hi=p[1];}
        }
        out[n++]=lo;out[n++]=hi;return Arrays.copyOf(out,n);
    }
    private static boolean in(int y,int[] spans){for(int i=0;i<spans.length;i+=2)if(y>=spans[i]&&y<=spans[i+1])return true;return false;}
    private static long key(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
}
