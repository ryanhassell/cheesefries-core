package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Trapped-air chambers dissolved into an existing cave river's sealed inland sump tube.
 * The river's final sump level is the only water head: the chamber raises a local roof above that head while both
 * ends retain drowned connections to the original flooded tube. This models stable geometry, not gas pressure.
 */
public final class RiverSumpAirBells {
    public enum Block {KEEP,SHELL,FLOOR,AIR,WATER}
    public enum Gate {NO_SUMP,SHORT_FLOOD,THROAT,INSOLUBLE,ROOF,OTHER_COURSE,OTHER_FEATURE,AIR_SEAL,
        CONTAINMENT,SWIM_ROUTE,TOO_SMALL,OWNER_DISCOVERY,OVERLAP}
    public record Stats(int ownerTiles,int rivers,int sumps,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    public record Rejection(long courseId,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,
                            double sumpLength,int head,int openCells,int airCells,int swimCells) {}
    /** Centreline sample of the real sump reach. {@code sourceTop} is the original tube's highest fluid block. */
    public record AxisPoint(int x,int z,double arc,int sourceBottom,int sourceTop,int floor,int top) {}
    public static final class Volume {
        public final int minX,maxX,minZ,maxZ,minY,maxY;
        private final byte[] blocks;
        private Volume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY,byte[] blocks){this.minX=minX;this.maxX=maxX;
            this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;this.blocks=blocks;}
        public Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;
            return Block.values()[blocks[index(x,y,z)]&255];}
        private int index(int x,int y,int z){return((y-minY)*(maxZ-minZ+1)+z-minZ)*(maxX-minX+1)+x-minX;}
        public int[] spans(int x,int z){if(x<minX||x>maxX||z<minZ||z>maxZ)return new int[0];var out=new ArrayList<Integer>();boolean held=false;
            for(int y=minY;y<=maxY+1;y++){boolean now=y<=maxY&&open(at(x,y,z));if(now&&!held){out.add(y);held=true;}
                else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    }
    public record Body(long id,long courseId,double discharge,int head,double sumpLength,double centerArc,
                       int downstreamX,int downstreamY,int downstreamZ,int upstreamX,int upstreamY,int upstreamZ,
                       List<AxisPoint> axis,Set<Long> swimRoute,int airCells,Volume volume,Set<Long> chunks,int ownerTileX,int ownerTileZ){
        public int minX(){return volume.minX;}public int maxX(){return volume.maxX;}public int minZ(){return volume.minZ;}
        public int maxZ(){return volume.maxZ;}public int minY(){return volume.minY;}public int maxY(){return volume.maxY;}
    }
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}

    private record FluidRange(int low,int high) {}
    private record Candidate(Body body,Rejection rejection) {}
    record Bounds(long id,long courseId,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}
    private record Ensured(long key) {}
    private static final int TILE=1024,OWNER_HALO=1,MAX_TILES=64;
    private static final int[][] DIR={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private final PlanetModel model;private final CaveRivers rivers;private final RiverCaveFeatures rooms;
    private final RiverCaveCascades cascades;private final RiverCaveDeltas deltas;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();
    private final Map<Long,Rejection> diagnostics=new ConcurrentHashMap<>();private final Set<Long> indexed=ConcurrentHashMap.newKeySet();
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(4096);private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);
    private int riversSeen,sumps,candidates,accepted;

    private RiverSumpAirBells(PlanetModel model){this.model=model;rivers=model.caveRivers();rooms=RiverCaveFeatures.of(model);
        cascades=RiverCaveCascades.of(model);deltas=RiverCaveDeltas.of(model);}
    public static RiverSumpAirBells of(PlanetModel model){var held=model.derived(RiverSumpAirBells.class);
        return held!=null?held:model.derive(RiverSumpAirBells.class,new RiverSumpAirBells(model));}

    private void ensure(int worldX,int worldZ){long query=chunkKey(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(query)&(ensured.length()-1));
        var held=ensured.get(slot);if(held!=null&&held.key==query)return;synchronized(this){held=ensured.get(slot);if(held!=null&&held.key==query)return;
            if(model.config.topology()==PlanetConfig.Topology.BOUNDED){var p=model.grid.facePoint(worldX,worldZ);int side=model.config.side();
                int tx=(int)Math.floor((p.u()+1)*side*.5/TILE),tz=(int)Math.floor((p.v()+1)*side*.5/TILE);
                for(int dz=-OWNER_HALO;dz<=OWNER_HALO;dz++)for(int dx=-OWNER_HALO;dx<=OWNER_HALO;dx++)index(p.face(),tx+dx,tz+dz);}
            ensured.set(slot,new Ensured(query));}}
    private synchronized void index(int face,int tx,int tz){if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;
        int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);if(face!=0||tx<0||tz<0||tx>=tiles||tz>=tiles)return;
        long owner=ownerKey(face,tx,tz);if(!indexed.add(owner))return;var made=byOwner.computeIfAbsent(owner,k->build(face,tx,tz));
        for(var body:made)for(long chunk:body.chunks)byChunk.compute(chunk,(k,old)->append(old,body));}
    private List<Body> build(int face,int tx,int tz){var out=new ArrayList<Body>();for(var river:rivers.tileRivers(face,tx,tz)){riversSeen++;
        var result=candidate(river);if(result.body==null){record(result.rejection);continue;}var body=result.body;
        if(!discoverable(body,face,tx,tz)){record(rejection(river,Gate.OWNER_DISCOVERY,body.downstreamX,body.downstreamY,body.downstreamZ,null,null,0,0,0));continue;}
        if(losesOverlap(body,face,tx,tz)){record(rejection(river,Gate.OVERLAP,body.downstreamX,body.downstreamY,body.downstreamZ,null,null,0,0,0));continue;}
        body=owned(body,tx,tz);out.add(body);accepted++;}return List.copyOf(out);}

    private Candidate candidate(CaveRivers.River river){double sump=river.sump();if(!Double.isFinite(sump))return refusal(river,Gate.NO_SUMP,0,0,0,null,null,0,0,0);
        sumps++;if(sump<14)return refusal(river,Gate.SHORT_FLOOD,worldX(river,0),river.levelAt(sump),worldZ(river,0),null,null,0,0,0);
        candidates++;double flow=river.discharge();double length=Noise.clamp(10+Math.sqrt(Math.max(0,flow))*.22,10,Math.max(10,sump-4));
        length=Math.min(length,sump-4);double start=(sump-length)*.5,end=start+length,center=(start+end)*.5;
        double width=Noise.clamp(3+Math.sqrt(Math.max(0,flow))*.10,3,6.5);int height=(int)Noise.clamp(Math.round(3+Math.log1p(Math.max(0,flow))*.45),3,7);
        int head=river.levelAt(sump);var axis=axis(river,start,end,head,height);if(axis.size()<8)return refusal(river,Gate.THROAT,worldX(river,0),head,worldZ(river,0),null,null,0,0,0);
        int pad=(int)Math.ceil(width)+3,minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        for(var p:axis){minX=Math.min(minX,p.x-pad);maxX=Math.max(maxX,p.x+pad);minZ=Math.min(minZ,p.z-pad);maxZ=Math.max(maxZ,p.z+pad);
            minY=Math.min(minY,p.floor-2);maxY=Math.max(maxY,p.top+2);}long cells=(long)(maxX-minX+1)*(maxZ-minZ+1)*(maxY-minY+1);
        if(cells>240_000)return refusal(river,Gate.TOO_SMALL,axis.getFirst().x,head,axis.getFirst().z,null,null,0,0,0);
        var volume=new MutableVolume(minX,maxX,minZ,maxZ,minY,maxY);paint(volume,axis,width,head);Rejection invalid=validate(river,volume,sump,head);if(invalid!=null)return new Candidate(null,invalid);
        shell(river,volume);var overwritten=postShellConflict(river,volume);if(overwritten!=null)return new Candidate(null,overwritten);
        var first=axis.getFirst();var last=axis.getLast();int downY=throat(volume,river,first),upY=throat(volume,river,last);
        if(downY==Integer.MIN_VALUE||upY==Integer.MIN_VALUE)return refusal(river,Gate.THROAT,first.x,head,first.z,null,null,volume.countOpen(),volume.countAir(),0);
        var swim=swim(volume,first.x,downY,first.z,last.x,upY,last.z);if(swim.isEmpty())return refusal(river,Gate.SWIM_ROUTE,first.x,downY,first.z,null,null,volume.countOpen(),volume.countAir(),0);
        if(!contained(river,volume))return refusal(river,Gate.CONTAINMENT,first.x,downY,first.z,null,null,volume.countOpen(),volume.countAir(),swim.size());
        int air=airComponent(volume);if(air<24||air!=volume.countAir()||!airSealed(river,volume)||!breathable(volume,swim))
            return refusal(river,Gate.AIR_SEAL,axis.get(axis.size()/2).x,head+1,axis.get(axis.size()/2).z,null,null,volume.countOpen(),air,swim.size());
        if(volume.countOpen()<120)return refusal(river,Gate.TOO_SMALL,first.x,head,first.z,null,null,volume.countOpen(),air,swim.size());
        long id=featureId(river);var frozen=volume.freeze();var body=new Body(id,river.id(),flow,head,sump,center,first.x,downY,first.z,last.x,upY,last.z,
                List.copyOf(axis),Set.copyOf(swim),air,frozen,chunks(minX,maxX,minZ,maxZ),-1,-1);return new Candidate(body,null);}

    private List<AxisPoint> axis(CaveRivers.River river,double start,double end,int head,int height){var out=new ArrayList<AxisPoint>();int steps=Math.max(2,(int)Math.ceil(end-start));
        int lastX=Integer.MIN_VALUE,lastZ=Integer.MIN_VALUE;for(int i=0;i<=steps;i++){double arc=start+(end-start)*i/steps;double[] point=worldAt(river,arc);int x=(int)Math.floor(point[0]),z=(int)Math.floor(point[1]);
            if(x==lastX&&z==lastZ)continue;var fluid=fluidRange(river,x,z,head);if(fluid==null)return List.of();double bell=Math.pow(Math.sin(Math.PI*i/steps),.72);
            int floor=Math.min(fluid.low-1,head-3-(int)Math.round(2*bell));int top=fluid.high+(int)Math.round((head+height-fluid.high)*bell);
            out.add(new AxisPoint(x,z,arc,fluid.low,fluid.high,floor,top));lastX=x;lastZ=z;}return List.copyOf(out);}
    private void paint(MutableVolume v,List<AxisPoint> axis,double width,int head){for(int z=v.minZ+1;z<v.maxZ;z++)for(int x=v.minX+1;x<v.maxX;x++){
        AxisPoint best=null;double distance=Double.POSITIVE_INFINITY;int bi=0,index=0;for(var p:axis){double d=Math.hypot(x-p.x,z-p.z);if(d<distance){distance=d;best=p;bi=index;}index++;}
        if(best==null)continue;double t=bi/(double)Math.max(1,axis.size()-1),bell=Math.pow(Math.sin(Math.PI*t),.72),radius=1.15+(width-1.15)*bell;if(distance>radius)continue;
        double q=distance/radius;int floor=best.floor+(int)Math.floor(q*q*2.1),top=best.top-(int)Math.floor(q*q*Math.max(2,(best.top-best.floor)*.42));if(top<=floor)continue;
        v.put(x,floor,z,Block.FLOOR);for(int y=floor+1;y<=Math.min(head,top);y++)v.open(x,y,z,Block.WATER);
        for(int y=head+1;y<=top;y++)v.open(x,y,z,Block.AIR);}}
    private Rejection validate(CaveRivers.River river,MutableVolume v,double sump,int head){for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++){
        var profile=model.lithology.profile(x,z);int ground=model.column(x,z).top(model.config.seaLevel());for(int y=v.minY;y<=v.maxY;y++)if(open(v.at(x,y,z))){Block block=v.at(x,y,z);Lithology.Unit unit=profile.at(y);
            if(y>=ground-3)return rejection(river,Gate.ROOF,x,y,z,block,unit,v.countOpen(),v.countAir(),0);
            if(!SolubleBeds.soluble(unit))return rejection(river,Gate.INSOLUBLE,x,y,z,block,unit,v.countOpen(),v.countAir(),0);
            if(otherFeature(x,y,z))return rejection(river,Gate.OTHER_FEATURE,x,y,z,block,unit,v.countOpen(),v.countAir(),0);
            var source=rivers.column(x,z);if(source!=null){var original=source.at(y);
                if(source.courseId!=river.id()&&original!=CaveRivers.Block.KEEP)
                    return rejection(river,Gate.OTHER_COURSE,x,y,z,block,unit,v.countOpen(),v.countAir(),0);
                if(source.courseId==river.id()&&block==Block.AIR&&(original==CaveRivers.Block.AIR||sourceWater(original)))
                    return rejection(river,Gate.AIR_SEAL,x,y,z,block,unit,v.countOpen(),v.countAir(),0);
                if(source.courseId==river.id()&&block==Block.WATER&&original==CaveRivers.Block.AIR)
                    return rejection(river,Gate.CONTAINMENT,x,y,z,block,unit,v.countOpen(),v.countAir(),0);}}}return null;}
    private boolean otherFeature(int x,int y,int z){return rooms.owns(x,y,z)||cascades.owns(x,y,z)||deltas.code(x,y,z)!=RiverCaveDeltas.Block.KEEP;}
    private void shell(CaveRivers.River river,MutableVolume v){var open=new ArrayList<int[]>();for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(open(v.at(x,y,z)))open.add(new int[]{x,y,z});
        for(var p:open)for(var d:DIR){int x=p[0]+d[0],y=p[1]+d[1],z=p[2]+d[2];if(v.at(x,y,z)!=Block.KEEP)continue;Block source=v.at(p[0],p[1],p[2]);
            if(source==Block.WATER&&sameCourseWater(river,x,y,z))continue;v.put(x,y,z,d[1]<0?Block.FLOOR:Block.SHELL);}}
    private Rejection postShellConflict(CaveRivers.River river,MutableVolume v){for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++){
        var source=rivers.column(x,z);if(source!=null)for(int y=v.minY;y<=v.maxY;y++){Block made=v.at(x,y,z);var original=source.at(y);
            if(source.courseId!=river.id()&&made!=Block.KEEP&&original!=CaveRivers.Block.KEEP)return rejection(river,Gate.OTHER_COURSE,x,y,z,made,null,v.countOpen(),v.countAir(),0);
            if(source.courseId==river.id()&&(made==Block.SHELL||made==Block.FLOOR)&&sourceWater(original))return rejection(river,Gate.THROAT,x,y,z,made,null,v.countOpen(),v.countAir(),0);
            if(source.courseId==river.id()&&(made==Block.SHELL||made==Block.FLOOR)&&original==CaveRivers.Block.AIR)return rejection(river,Gate.AIR_SEAL,x,y,z,made,null,v.countOpen(),v.countAir(),0);}
        for(int y=v.minY;y<=v.maxY;y++)if(v.at(x,y,z)!=Block.KEEP&&otherFeature(x,y,z))
            return rejection(river,Gate.OTHER_FEATURE,x,y,z,v.at(x,y,z),null,v.countOpen(),v.countAir(),0);
        }return null;}
    private boolean contained(CaveRivers.River river,MutableVolume v){for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.WATER){
        for(var d:DIR){if(d[1]>0)continue;int nx=x+d[0],ny=y+d[1],nz=z+d[2];Block q=v.at(nx,ny,nz);if(q==Block.AIR)return false;
            if(q==Block.KEEP&&!sameCourseWater(river,nx,ny,nz))return false;}}return true;}
    private boolean airSealed(CaveRivers.River river,MutableVolume v){for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR)
        for(var d:DIR){Block q=v.at(x+d[0],y+d[1],z+d[2]);if(q==Block.KEEP)return false;if(q==Block.AIR||q==Block.WATER)continue;
            var source=rivers.column(x+d[0],z+d[2]);if(source!=null&&source.courseId==river.id()&&source.at(y+d[1])==CaveRivers.Block.AIR)return false;}return true;}
    private static Set<Long> swim(MutableVolume v,int sx,int sy,int sz,int gx,int gy,int gz){long start=voxel(sx,sy,sz),goal=voxel(gx,gy,gz),surface=Long.MIN_VALUE;
        if(v.at(sx,sy,sz)!=Block.WATER||v.at(gx,gy,gz)!=Block.WATER)return Set.of();
        for(int z=v.minZ;z<=v.maxZ&&surface==Long.MIN_VALUE;z++)for(int x=v.minX;x<=v.maxX&&surface==Long.MIN_VALUE;x++)for(int y=v.minY;y<v.maxY;y++)
            if(v.at(x,y,z)==Block.WATER&&v.at(x,y+1,z)==Block.AIR){surface=voxel(x,y,z);break;}
        if(surface==Long.MIN_VALUE)return Set.of();var first=waterPath(v,start,surface);var second=waterPath(v,surface,goal);if(first.isEmpty()||second.isEmpty())return Set.of();
        var route=new HashSet<Long>(first);route.addAll(second);return Set.copyOf(route);}
    private static Set<Long> waterPath(MutableVolume v,long start,long goal){var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();var parent=new HashMap<Long,Long>();queue.add(start);seen.add(start);
        while(!queue.isEmpty()&&seen.size()<100_000){long q=queue.removeFirst();if(q==goal){var path=new HashSet<Long>();for(long at=q;;at=parent.get(at)){path.add(at);if(!parent.containsKey(at))break;}return Set.copyOf(path);}
            int x=vx(q),y=vy(q),z=vz(q);for(var d:DIR){long n=voxel(x+d[0],y+d[1],z+d[2]);if(v.at(x+d[0],y+d[1],z+d[2])==Block.WATER&&seen.add(n)){parent.put(n,q);queue.addLast(n);}}}return Set.of();}
    private static boolean breathable(MutableVolume v,Set<Long> swim){boolean surface=false,twoHigh=false;for(long q:swim)if(v.at(vx(q),vy(q)+1,vz(q))==Block.AIR){surface=true;break;}
        for(int y=v.minY;y<v.maxY&&!twoHigh;y++)for(int z=v.minZ;z<=v.maxZ&&!twoHigh;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR&&v.at(x,y+1,z)==Block.AIR){twoHigh=true;break;}return surface&&twoHigh;}
    private static int airComponent(MutableVolume v){long start=Long.MIN_VALUE;for(int y=v.minY;y<=v.maxY&&start==Long.MIN_VALUE;y++)for(int z=v.minZ;z<=v.maxZ&&start==Long.MIN_VALUE;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR){start=voxel(x,y,z);break;}
        if(start==Long.MIN_VALUE)return 0;var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();queue.add(start);seen.add(start);while(!queue.isEmpty()){long q=queue.removeFirst();int x=vx(q),y=vy(q),z=vz(q);
            for(var d:DIR){long n=voxel(x+d[0],y+d[1],z+d[2]);if(v.at(x+d[0],y+d[1],z+d[2])==Block.AIR&&seen.add(n))queue.addLast(n);}}return seen.size();}
    private int throat(MutableVolume v,CaveRivers.River river,AxisPoint p){var source=rivers.column(p.x,p.z);if(source==null||source.courseId!=river.id())return Integer.MIN_VALUE;
        for(int y=p.sourceTop;y>=p.sourceBottom;y--)if(sourceWater(source.at(y))&&v.at(p.x,y,p.z)==Block.WATER)return y;return Integer.MIN_VALUE;}
    private FluidRange fluidRange(CaveRivers.River river,int x,int z,int head){var c=rivers.column(x,z);if(c==null||c.courseId!=river.id())return null;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(int y=Math.max(c.minY,head-28);y<=Math.min(c.maxY,head);y++)if(sourceWater(c.at(y))){lo=Math.min(lo,y);hi=Math.max(hi,y);}return lo==Integer.MAX_VALUE?null:new FluidRange(lo,hi);}
    private boolean sameCourseWater(CaveRivers.River river,int x,int y,int z){var c=rivers.column(x,z);return c!=null&&c.courseId==river.id()&&sourceWater(c.at(y));}

    public Block code(int x,int y,int z){Block best=Block.KEEP;long id=Long.MAX_VALUE;for(var body:bodiesNear(x,z)){Block q=body.volume.at(x,y,z);if(q!=Block.KEEP&&body.id<id){best=q;id=body.id;}}return best;}
    public boolean claims(int x,int y,int z){return open(code(x,y,z));}public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public Body bodyAt(int x,int y,int z){Body best=null;for(var body:bodiesNear(x,z))if(open(body.volume.at(x,y,z))&&(best==null||body.id<best.id))best=body;return best;}
    public int[] hollowSpans(int x,int z){var near=bodiesNear(x,z);if(near.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;for(var b:near)if(x>=b.minX()&&x<=b.maxX()&&z>=b.minZ()&&z<=b.maxZ()){lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}
        if(lo==Integer.MAX_VALUE)return new int[0];var out=new ArrayList<Integer>();boolean held=false;for(int y=lo;y<=hi+1;y++){boolean now=y<=hi&&claims(x,y,z);if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    public void forEachShielded(int minX,int minZ,Shield shield){var near=bodiesNear(minX,minZ);if(near.isEmpty())return;int lo=near.stream().mapToInt(Body::minY).min().orElse(0),hi=near.stream().mapToInt(Body::maxY).max().orElse(-1);
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=lo;y<=hi;y++)if(owns(x,y,z))shield.at(x,y,z);}
    public List<Body> bodiesNear(int x,int z){ensure(x,z);return byChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("air-bell tile window exceeds 64");
        for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)index(face,x,z);var out=new HashMap<Long,Body>();for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)for(var b:byOwner.getOrDefault(ownerKey(face,x,z),List.of()))out.put(b.id,b);
        return out.values().stream().sorted(Comparator.comparingLong(Body::id)).toList();}
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();
        for(var r:rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ)){var d=diagnostics.get(r.id());if(d!=null)out.add(d);}out.sort(Comparator.comparingLong(Rejection::courseId));return List.copyOf(out);}
    public Stats stats(){return new Stats(indexed.size(),riversSeen,sumps,candidates,accepted,Map.copyOf(rejected));}

    private boolean discoverable(Body b,int face,int tx,int tz){if(face!=0)return false;int side=model.config.side();for(long chunk:b.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;
        int bx=(int)Math.floor((x+side*.5)/TILE),bz=(int)Math.floor((z+side*.5)/TILE);if(Math.abs(bx-tx)>OWNER_HALO||Math.abs(bz-tz)>OWNER_HALO)return false;}return true;}
    private boolean losesOverlap(Body b,int face,int tx,int tz){var own=new Bounds(b.id,b.courseId,b.minX(),b.maxX(),b.minZ(),b.maxZ(),b.minY(),b.maxY());
        for(int z=tz-1;z<=tz+1;z++)for(int x=tx-1;x<=tx+1;x++)for(var river:rivers.tileRivers(face,x,z)){if(river.id()==b.courseId)continue;var other=potential(river);if(other!=null&&losesToLower(own,other))return true;}return false;}
    Bounds potential(CaveRivers.River r){double sump=r.sump();if(!Double.isFinite(sump)||sump<14)return null;double flow=r.discharge();
        double length=Noise.clamp(10+Math.sqrt(Math.max(0,flow))*.22,10,Math.max(10,sump-4));length=Math.min(length,sump-4);
        double start=(sump-length)*.5,end=start+length,width=Noise.clamp(3+Math.sqrt(Math.max(0,flow))*.10,3,6.5);
        int height=(int)Noise.clamp(Math.round(3+Math.log1p(Math.max(0,flow))*.45),3,7),head=r.levelAt(sump);var axis=axis(r,start,end,head,height);if(axis.size()<8)return null;
        int pad=(int)Math.ceil(width)+3,minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=minX,maxY=maxX;
        for(var p:axis){minX=Math.min(minX,p.x-pad);maxX=Math.max(maxX,p.x+pad);minZ=Math.min(minZ,p.z-pad);maxZ=Math.max(maxZ,p.z+pad);minY=Math.min(minY,p.floor-2);maxY=Math.max(maxY,p.top+2);}
        return new Bounds(featureId(r),r.id(),minX,maxX,minZ,maxZ,minY,maxY);}
    static boolean intersects(Bounds a,Bounds b){return a.maxX>=b.minX&&b.maxX>=a.minX&&a.maxZ>=b.minZ&&b.maxZ>=a.minZ&&a.maxY>=b.minY&&b.maxY>=a.minY;}
    static boolean losesToLower(Bounds own,Bounds other){return own.courseId!=other.courseId&&other.id<own.id&&intersects(own,other);}
    private Candidate refusal(CaveRivers.River r,Gate g,int x,int y,int z,Block block,Lithology.Unit unit,int open,int air,int swim){return new Candidate(null,rejection(r,g,x,y,z,block,unit,open,air,swim));}
    private Rejection rejection(CaveRivers.River r,Gate g,int x,int y,int z,Block block,Lithology.Unit unit,int open,int air,int swim){return new Rejection(r.id(),g,x,y,z,block,unit,r.sump(),Double.isFinite(r.sump())?r.levelAt(r.sump()):Integer.MIN_VALUE,open,air,swim);}
    private void record(Rejection r){diagnostics.put(r.courseId,r);rejected.merge(r.gate,1,Integer::sum);}
    private double[] worldAt(CaveRivers.River r,double arc){int j=0;while(j<r.vertices()-2&&r.s(j+1)<arc)j++;double t=Noise.clamp((arc-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);
        return rivers.world(r.face(),Noise.lerp(r.x(j),r.x(j+1),t),Noise.lerp(r.z(j),r.z(j+1),t));}
    private int worldX(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[0]);}private int worldZ(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[1]);}
    private static long featureId(CaveRivers.River r){return Noise.mix(r.id()^0xA17B_E115_5A4DL);}
    private static Body owned(Body b,int tx,int tz){return new Body(b.id,b.courseId,b.discharge,b.head,b.sumpLength,b.centerArc,b.downstreamX,b.downstreamY,b.downstreamZ,b.upstreamX,b.upstreamY,b.upstreamZ,b.axis,b.swimRoute,b.airCells,b.volume,b.chunks,tx,tz);}
    private static List<Body> append(List<Body> old,Body b){if(old==null)return List.of(b);for(var q:old)if(q.id==b.id)return old;var out=new ArrayList<>(old);out.add(b);out.sort(Comparator.comparingLong(Body::id));return List.copyOf(out);}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new HashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunkKey(x,z));return Set.copyOf(out);}
    private static boolean open(Block b){return b==Block.AIR||b==Block.WATER;}private static boolean sourceWater(CaveRivers.Block b){return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;}
    private static long ownerKey(int face,int x,int z){return((long)face<<42)^((long)x<<21)^(z&0x1fffffL);}private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);}private static int vx(long v){int x=(int)(v>>38);return x>=0x2000000?x-0x4000000:x;}
    private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return z>=0x2000000?z-0x4000000:z;}private static int vy(long v){return(int)(v&0xfff)-2048;}

    private static final class MutableVolume {final int minX,maxX,minZ,maxZ,minY,maxY,nx,nz;final byte[] blocks;
        MutableVolume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY){this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;nx=maxX-minX+1;nz=maxZ-minZ+1;blocks=new byte[nx*nz*(maxY-minY+1)];}
        int index(int x,int y,int z){return((y-minY)*nz+z-minZ)*nx+x-minX;}Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;return Block.values()[blocks[index(x,y,z)]&255];}
        void put(int x,int y,int z,Block b){if(x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ&&y>=minY&&y<=maxY)blocks[index(x,y,z)]=(byte)b.ordinal();}
        void open(int x,int y,int z,Block b){Block old=at(x,y,z);if(old==Block.WATER&&b==Block.AIR)return;if(b==Block.WATER||old==Block.KEEP||old==Block.FLOOR||old==Block.SHELL)put(x,y,z,b);}
        int countOpen(){int n=0;for(byte b:blocks)if(RiverSumpAirBells.open(Block.values()[b&255]))n++;return n;}int countAir(){int n=0;for(byte b:blocks)if(Block.values()[b&255]==Block.AIR)n++;return n;}
        Volume freeze(){return new Volume(minX,maxX,minZ,maxZ,minY,maxY,blocks.clone());}}
}
