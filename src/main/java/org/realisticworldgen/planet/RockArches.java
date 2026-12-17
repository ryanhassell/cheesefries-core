package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** E2 openings weathered through narrow, resistant sandstone or limestone fins. */
public final class RockArches {
    private static final long SALT=0xA2C4F17E5L;
    public static final int ROOF=3;
    public enum Host {SANDSTONE,LIMESTONE}
    public record Body(long id,double length,Host host,double resistance,double hardBed,
                       double ax,double ay,double az,double bx,double by,double bz,
                       double finX,double finZ,double halfWidth,double halfHeight,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public Set<Long> chunks() {
            var out=new HashSet<Long>();
            for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)
                for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++) out.add(key(x,z));
            return Set.copyOf(out);
        }
    }
    private final PlanetModel model;
    private final WaterTable table;
    private final int sea;
    private final List<Body> bodies;
    private final Map<Long,List<Body>> index=new HashMap<>();
    private final Map<Long,int[]> columns=new ConcurrentHashMap<>();

    public static RockArches of(PlanetModel model) {
        var held=model.derived(RockArches.class);
        return held!=null?held:model.derive(RockArches.class,new RockArches(model));
    }
    private RockArches(PlanetModel model) {
        this.model=model;
        table=WaterTable.of(model);
        sea=model.config.seaLevel();
        var made=new ArrayList<Body>();
        var strength=model.rockStrength();
        for(int cell=0;cell<model.grid.count;cell++) {
            double resistance=strength.resistance(cell),bed=strength.bedding(cell);
            if(resistance<.52||bed<.10||model.height(cell)<=sea+8) continue;
            double[] point=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
            long draw=Noise.mix(model.seed^SALT^(long)cell*0x9E3779B97F4A7C15L);
            if(Noise.unit(draw)>.16) continue;
            Body body=build(point[0],point[1],resistance,bed,draw);
            if(body==null) continue;
            boolean spaced=true;
            for(var old:made) if(Math.hypot(old.ax-body.ax,old.az-body.az)<96) {spaced=false;break;}
            if(spaced) made.add(body);
        }
        bodies=List.copyOf(made);
        for(var body:bodies) for(long chunk:body.chunks())
            index.computeIfAbsent(chunk,key->new ArrayList<>()).add(body);
    }
    private Body build(double px,double pz,double resistance,double bed,long id) {
        int cx=(int)Math.floor(px),cz=(int)Math.floor(pz),center=ground(cx,cz);
        Host host=hostAt(px,pz,center-2);
        if(host==null) return null;
        double[][] axes={{1,0},{0,1},{.7071067811865476,.7071067811865476},{.7071067811865476,-.7071067811865476}};
        double best=-1,fx=0,fz=0;int ga=0,gb=0;double step=6;
        for(var axis:axes) {
            double sx=-axis[1],sz=axis[0];
            int alongA=ground((int)Math.floor(px+axis[0]*step),(int)Math.floor(pz+axis[1]*step));
            int alongB=ground((int)Math.floor(px-axis[0]*step),(int)Math.floor(pz-axis[1]*step));
            int sideA=ground((int)Math.floor(px+sx*step),(int)Math.floor(pz+sz*step));
            int sideB=ground((int)Math.floor(px-sx*step),(int)Math.floor(pz-sz*step));
            double exposure=Math.min(center-sideA,center-sideB),continuity=Math.min(alongA,alongB)-center;
            if(exposure>=5&&continuity>=-3&&exposure+continuity*.25>best) {
                best=exposure+continuity*.25;fx=axis[0];fz=axis[1];ga=sideA;gb=sideB;
            }
        }
        if(best<0) return null;
        double tx=-fz,tz=fx,half=5.5;
        double ax=px+tx*half,az=pz+tz*half,bx=px-tx*half,bz=pz-tz*half;
        double floor=Math.max(ga,gb)-.5,halfWidth=1.7+1.0*Noise.unit(id^1),halfHeight=2.2+1.2*Noise.unit(id^2);
        if(center-floor<halfHeight+ROOF) return null;
        double ay=floor,by=floor,reach=halfWidth+2;
        int minX=(int)Math.floor(Math.min(ax,bx)-reach),maxX=(int)Math.ceil(Math.max(ax,bx)+reach);
        int minZ=(int)Math.floor(Math.min(az,bz)-reach),maxZ=(int)Math.ceil(Math.max(az,bz)+reach);
        int minY=(int)Math.floor(floor-2),maxY=(int)Math.ceil(floor+halfHeight+ROOF+1);
        var body=new Body(id,Math.hypot(bx-ax,bz-az),host,resistance,bed,ax,ay,az,bx,by,bz,fx,fz,halfWidth,halfHeight,minX,minY,minZ,maxX,maxY,maxZ);
        return openings(body)&&legs(body)&&connected(body)?body:null;
    }
    public List<Body> bodies(){return bodies;}
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)
            throw new IllegalArgumentException("not a chunk minimum");
        var found=index.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));
        return found==null?List.of():List.copyOf(found);
    }
    public boolean touches(int minX,int minZ){return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){return in(y,cachedSpans(x,z));}
    public boolean owns(int x,int y,int z) {
        if(claims(x,y,z)) return true;
        if(y>=ground(x,z)-1) return false;
        for(var direction:NEIGHBOR)
            if(claims(x+direction[0],y+direction[1],z+direction[2])) return true;
        return false;
    }
    public int[] hollowSpans(int x,int z) {
        int[] spans=cachedSpans(x,z);
        return spans.length==0?CaveRegistry.EMPTY:spans.clone();
    }
    private int[] cachedSpans(int x,int z) {
        var near=at(x,z);
        if(near.isEmpty()) return CaveRegistry.EMPTY;
        return columns.computeIfAbsent(key(x,z),ignored->{
            int[] out=CaveRegistry.EMPTY;
            for(var body:near) {
                int[] next=spans(body,x,z);
                if(next.length>0) out=out.length==0?next:merge(out,next);
            }
            return out;
        });
    }
    public void forEachShielded(int minX,int minZ,Shield output) {
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=cachedSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<=spans[i+1];y++) for(var direction:WITH_SELF) {
                int nx=x+direction[0],ny=y+direction[1],nz=z+direction[2];
                if(nx>=minX&&nx<minX+16&&nz>=minZ&&nz<minZ+16&&owns(nx,ny,nz)) output.set(nx,ny,nz);
            }
        }
    }
    public interface Shield {void set(int x,int y,int z);}

    private int[] spans(Body b,int x,int z) {
        if(x<b.minX||x>b.maxX||z<b.minZ||z>b.maxZ) return CaveRegistry.EMPTY;
        double ex=b.bx-b.ax,ez=b.bz-b.az,l2=ex*ex+ez*ez;
        double q=Noise.clamp(((x+.5-b.ax)*ex+(z+.5-b.az)*ez)/l2,0,1),cx=b.ax+q*ex,cz=b.az+q*ez,d=Math.hypot(x+.5-cx,z+.5-cz);
        if(d>=b.halfWidth) return CaveRegistry.EMPTY;
        double shape=Math.sqrt(Math.max(0,1-d*d/(b.halfWidth*b.halfWidth)));
        int lo=(int)Math.ceil(Noise.lerp(b.ay,b.by,q)),hi=(int)Math.floor(lo+b.halfHeight*shape);
        var column=model.column(x,z);
        if(Double.isFinite(column.water())||Double.isFinite(column.fallingWater())
                ||column.wetland()>=Wetlands.BIOME_BAR||column.height()<=sea) return CaveRegistry.EMPTY;
        int ground=column.top(sea);double head=table.headAt(x+.5,z+.5);
        if(!Double.isFinite(head)) return CaveRegistry.EMPTY;
        int wet=(int)Math.floor(head-.5);lo=Math.max(lo,wet+1);
        boolean mouth=q<.13||q>.87;hi=Math.min(hi,ground-(mouth?0:ROOF));
        if(hi-lo+1<2) return CaveRegistry.EMPTY;
        var out=new ArrayList<Integer>();int start=Integer.MIN_VALUE;
        for(int y=lo;y<=hi+1;y++) {
            boolean host=y<=hi&&hostAt(x+.5,z+.5,y+.5)==b.host;
            if(host&&start==Integer.MIN_VALUE) start=y;
            else if(!host&&start!=Integer.MIN_VALUE) {
                if(y-start>=2) {out.add(start);out.add(y-1);}
                start=Integer.MIN_VALUE;
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    private boolean openings(Body b){return opening(b,b.ax,b.az)&&opening(b,b.bx,b.bz);}
    private boolean opening(Body body,double px,double pz) {
        int x=(int)Math.floor(px),z=(int)Math.floor(pz);
        if(!openColumn(body,x,z)) return false;
        int plusX=(int)Math.floor(px+body.finX),plusZ=(int)Math.floor(pz+body.finZ);
        int minusX=(int)Math.floor(px-body.finX),minusZ=(int)Math.floor(pz-body.finZ);
        return ((plusX!=x||plusZ!=z)&&openColumn(body,plusX,plusZ))
                ||((minusX!=x||minusZ!=z)&&openColumn(body,minusX,minusZ));
    }
    private boolean openColumn(Body body,int x,int z) {
        int ground=ground(x,z);int[] spans=spans(body,x,z);
        for(int i=0;i<spans.length;i+=2)
            if(spans[i+1]>=ground&&spans[i+1]-spans[i]+1>=2) return true;
        return false;
    }
    private boolean legs(Body body) {
        double middleX=(body.ax+body.bx)*.5,middleZ=(body.az+body.bz)*.5,side=body.halfWidth+1.5;
        for(int sign:new int[]{-1,1}) {
            int x=(int)Math.floor(middleX+body.finX*side*sign),z=(int)Math.floor(middleZ+body.finZ*side*sign);
            int floor=(int)Math.ceil((body.ay+body.by)*.5);
            for(int y=floor;y<=ground(x,z);y++)
                if(claimsBody(body,x,y,z)||hostAt(x+.5,z+.5,y+.5)!=body.host) return false;
        }
        return true;
    }
    private boolean connected(Body body) {
        var feet=new HashSet<Long>();var starts=new ArrayDeque<Long>();var ends=new HashSet<Long>();
        for(int z=body.minZ;z<=body.maxZ;z++) for(int x=body.minX;x<=body.maxX;x++) {
            int[] spans=spans(body,x,z);double q=along(body,x,z);int ground=ground(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<spans[i+1];y++) {
                long voxel=voxel(x,y,z);feet.add(voxel);
                if(q<.15&&spans[i+1]>=ground) starts.add(voxel);
                if(q>.85&&spans[i+1]>=ground) ends.add(voxel);
            }
        }
        if(starts.isEmpty()||ends.isEmpty()) return false;
        var seen=new HashSet<Long>(starts);
        while(!starts.isEmpty()) {
            long voxel=starts.removeFirst();if(ends.contains(voxel)) return true;
            int x=vx(voxel),y=vy(voxel),z=vz(voxel);
            for(var direction:NEIGHBOR) {
                long next=voxel(x+direction[0],y+direction[1],z+direction[2]);
                if(feet.contains(next)&&seen.add(next)) starts.addLast(next);
            }
        }
        return false;
    }
    private boolean claimsBody(Body b,int x,int y,int z){return in(y,spans(b,x,z));}
    private Host hostAt(double x,double z,double y) {
        return switch(model.lithology.unit(x,z,y)) {
            case SANDSTONE,RED_SANDSTONE->Host.SANDSTONE;
            case LIMESTONE,KARST->Host.LIMESTONE;
            default->null;
        };
    }
    private int ground(int x,int z){return model.column(x,z).top(sea);}
    private List<Body>at(int x,int z){var found=index.get(key(Math.floorDiv(x,16),Math.floorDiv(z,16)));return found==null?List.of():found;}
    private static double along(Body b,int x,int z){double ex=b.bx-b.ax,ez=b.bz-b.az;return Noise.clamp(((x+.5-b.ax)*ex+(z+.5-b.az)*ez)/(ex*ex+ez*ez),0,1);}
    private static int[]merge(int[]a,int[]b) {
        var pairs=new ArrayList<int[]>();
        for(int i=0;i<a.length;i+=2) pairs.add(new int[]{a[i],a[i+1]});
        for(int i=0;i<b.length;i+=2) pairs.add(new int[]{b[i],b[i+1]});
        pairs.sort(Comparator.comparingInt(value->value[0]));
        int[]out=new int[pairs.size()*2];int n=0,lo=pairs.get(0)[0],hi=pairs.get(0)[1];
        for(int i=1;i<pairs.size();i++) {
            var pair=pairs.get(i);
            if(pair[0]<=hi+1) hi=Math.max(hi,pair[1]);
            else {out[n++]=lo;out[n++]=hi;lo=pair[0];hi=pair[1];}
        }
        out[n++]=lo;out[n++]=hi;return Arrays.copyOf(out,n);
    }
    private static boolean in(int y,int[]spans){for(int i=0;i<spans.length;i+=2)if(y>=spans[i]&&y<=spans[i+1])return true;return false;}
    private static final int[][]NEIGHBOR={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}},WITH_SELF={{0,0,0},{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static long key(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
    private static int vx(long v){return(int)((v>>>38)&0x3ffffff)-33_554_432;}
    private static int vz(long v){return(int)((v>>>12)&0x3ffffff)-33_554_432;}
    private static int vy(long v){return(int)(v&0xfff)-2048;}
}
