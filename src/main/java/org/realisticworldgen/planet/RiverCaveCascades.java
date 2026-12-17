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
 * Stepped waterfall gorges cut by the immutable profile of an existing deep cave river.
 * The water keeps every authored vertex level: each midpoint step becomes a falling chute and plunge pool, while a
 * separate bank floor follows the same reach at walkable one-block grades. No head is added or moved to another reach.
 */
public final class RiverCaveCascades {
    public enum Block {KEEP,SHELL,FLOOR,BANK,AIR,WATER,FALLING}
    public enum RouteStage {NONE,SEARCH,FINAL}
    public enum Gate {NO_HEADLOSS,PROFILE_STEP,SURFACE_WATER,OTHER_COURSE,OTHER_FEATURE,INSOLUBLE,ROOF,
        NO_SOURCE_CONNECTION,FLUID_DISCONNECTED,NO_DRY_ROUTE,TOO_SMALL,OWNER_DISCOVERY,OVERLAP}
    public record Stats(int ownerTiles,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    public record Rejection(long courseId,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,int drop,double reach,
                            RouteStage routeStage,int routeCandidates,int routeReachable,int routePath,int minimumClearance) {}
    public static final class Volume {
        public final int minX,maxX,minZ,maxZ,minY,maxY;
        private final byte[] blocks;
        private Volume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY,byte[] blocks) {
            this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;this.blocks=blocks;
        }
        public Block at(int x,int y,int z) {
            if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;
            return Block.values()[blocks[index(x,y,z)]&255];
        }
        private int index(int x,int y,int z){return((y-minY)*(maxZ-minZ+1)+z-minZ)*(maxX-minX+1)+x-minX;}
        public int[] spans(int x,int z) {
            if(x<minX||x>maxX||z<minZ||z>maxZ)return new int[0];var out=new ArrayList<Integer>();boolean held=false;
            for(int y=minY;y<=maxY+1;y++){boolean now=y<=maxY&&open(at(x,y,z));
                if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}
            return out.stream().mapToInt(Integer::intValue).toArray();
        }
    }
    public record Body(long id,long courseId,double discharge,int drop,double reach,int lowerVertex,int upperVertex,
                       int downstreamX,int downstreamY,int downstreamZ,int upstreamX,int upstreamY,int upstreamZ,
                       int chuteCount,Set<Long> dryRoute,int trimmedAir,double length,Volume volume,Set<Long> chunks,int ownerTileX,int ownerTileZ) {
        public int minX(){return volume.minX;}public int maxX(){return volume.maxX;}
        public int minZ(){return volume.minZ;}public int maxZ(){return volume.maxZ;}
        public int minY(){return volume.minY;}public int maxY(){return volume.maxY;}
        public int routeCells(){return dryRoute.size();}
    }
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}

    private record Point(int x,int z,int water,int walk,double arc,int drop) {}
    private record Candidate(Body body,Rejection rejection) {}
    private record RouteFit(List<Long> path,int candidates,int reachable,int minimumClearance) {}
    private record Bounds(long id,long courseId,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}
    private record Ensured(long key) {}
    private static final int TILE=1024,OWNER_HALO=2,MAX_TILES=64;
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}},DIR={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private final PlanetModel model;
    private final CaveRivers rivers;
    private final RiverCaveFeatures rooms;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();
    private final Map<Long,Rejection> diagnostics=new ConcurrentHashMap<>();
    private final Set<Long> indexed=ConcurrentHashMap.newKeySet();
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(8192);
    private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);
    private int candidates,accepted;

    private RiverCaveCascades(PlanetModel model){this.model=model;rivers=model.caveRivers();rooms=RiverCaveFeatures.of(model);}
    public static RiverCaveCascades of(PlanetModel model) {
        var held=model.derived(RiverCaveCascades.class);
        return held!=null?held:model.derive(RiverCaveCascades.class,new RiverCaveCascades(model));
    }

    private void ensure(int worldX,int worldZ) {
        long query=chunkKey(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(query)&(ensured.length()-1));
        var held=ensured.get(slot);if(held!=null&&held.key==query)return;
        synchronized(this){held=ensured.get(slot);if(held!=null&&held.key==query)return;
            if(model.config.topology()==PlanetConfig.Topology.BOUNDED){var p=model.grid.facePoint(worldX,worldZ);int side=model.config.side();
                int tx=(int)Math.floor((p.u()+1)*side*.5/TILE),tz=(int)Math.floor((p.v()+1)*side*.5/TILE);
                for(int dz=-OWNER_HALO;dz<=OWNER_HALO;dz++)for(int dx=-OWNER_HALO;dx<=OWNER_HALO;dx++)index(p.face(),tx+dx,tz+dz);}
            ensured.set(slot,new Ensured(query));}
    }
    private synchronized void index(int face,int tx,int tz) {
        if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);
        if(face!=0||tx<0||tz<0||tx>=tiles||tz>=tiles)return;long owner=ownerKey(face,tx,tz);if(!indexed.add(owner))return;
        var made=byOwner.computeIfAbsent(owner,k->build(face,tx,tz));
        for(var body:made)for(long chunk:body.chunks)byChunk.compute(chunk,(k,old)->append(old,body));
    }
    private List<Body> build(int face,int tx,int tz) {
        var out=new ArrayList<Body>();
        for(var river:rivers.tileRivers(face,tx,tz)) {
            candidates++;var result=candidate(river);
            if(result.body==null){var r=result.rejection;diagnostics.put(river.id(),r);rejected.merge(r.gate,1,Integer::sum);continue;}
            var body=result.body;
            if(!discoverable(body,face,tx,tz)){reject(river,Gate.OWNER_DISCOVERY,body.downstreamX,body.downstreamY,body.downstreamZ,body.drop,body.reach);continue;}
            if(losesOverlap(body,face,tx,tz)){reject(river,Gate.OVERLAP,body.downstreamX,body.downstreamY,body.downstreamZ,body.drop,body.reach);continue;}
            body=owned(body,tx,tz);out.add(body);accepted++;
        }
        return List.copyOf(out);
    }
    private Candidate candidate(CaveRivers.River river) {
        var loss=river.headBudget().max72();
        if(loss.drop()<20||loss.drop()>60||loss.reach()>72||loss.lower()<=0||loss.upper()>=river.vertices())
            return refusal(river,Gate.NO_HEADLOSS,0,0,0,loss.drop(),loss.reach());
        var points=path(river,loss.lower(),loss.upper());
        if(points.isEmpty())return refusal(river,Gate.PROFILE_STEP,0,0,0,loss.drop(),loss.reach());
        int chuteCount=0;for(int i=1;i<points.size();i++)if(points.get(i).water>points.get(i-1).water)chuteCount++;
        if(chuteCount==0)return refusal(river,Gate.NO_HEADLOSS,points.getFirst().x,points.getFirst().water,points.getFirst().z,loss.drop(),loss.reach());
        double flow=river.discharge();int waterHalf=(int)Noise.clamp(Math.round(2+Math.sqrt(Math.max(0,flow))*.18),2,5);
        int gorgeHalf=waterHalf+(int)Noise.clamp(Math.round(2.5+Math.log1p(Math.max(0,flow))*.35+loss.drop()/14.),3,7);
        int height=(int)Noise.clamp(4+Math.round(Math.log1p(Math.max(0,flow))*.45+loss.drop()/10.),5,10);
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=minX,maxY=maxX;
        for(var p:points){int depth=4+Math.min(6,p.drop/2);minX=Math.min(minX,p.x-gorgeHalf-2);maxX=Math.max(maxX,p.x+gorgeHalf+2);
            minZ=Math.min(minZ,p.z-gorgeHalf-2);maxZ=Math.max(maxZ,p.z+gorgeHalf+2);minY=Math.min(minY,p.water-depth-2);maxY=Math.max(maxY,Math.max(p.water,p.walk)+height+2);}
        long cells=(long)(maxX-minX+1)*(maxZ-minZ+1)*(maxY-minY+1);
        if(cells>1_200_000)return refusal(river,Gate.TOO_SMALL,points.getFirst().x,points.getFirst().water,points.getFirst().z,loss.drop(),loss.reach());
        var volume=new MutableVolume(minX,maxX,minZ,maxZ,minY,maxY);
        paint(volume,points,waterHalf,gorgeHalf,height);
        int[] trimmed={0};Rejection invalid=validateRaw(river,volume,loss.drop(),loss.reach(),trimmed);if(invalid!=null)return new Candidate(null,invalid);
        preserveSourceFluid(river,volume);
        RouteFit fitted=stairway(river,volume,points,gorgeHalf);if(fitted.path.isEmpty())
            return routeRefusal(river,points.getFirst(),loss.drop(),loss.reach(),fitted,RouteStage.SEARCH);
        authorStairway(volume,fitted.path);
        shell(river,volume);
        preserveSourceFluid(river,volume);
        int downstreamX=worldX(river,loss.lower()),downstreamZ=worldZ(river,loss.lower());
        int upstreamX=worldX(river,loss.upper()),upstreamZ=worldZ(river,loss.upper());
        if(!source(river,volume,downstreamX,river.level(loss.lower()),downstreamZ)
                ||!source(river,volume,upstreamX,river.level(loss.upper()),upstreamZ))
            return refusal(river,Gate.NO_SOURCE_CONNECTION,upstreamX,river.level(loss.upper()),upstreamZ,loss.drop(),loss.reach());
        if(!fluidConnected(volume,downstreamX,river.level(loss.lower()),downstreamZ,upstreamX,river.level(loss.upper()),upstreamZ))
            return refusal(river,Gate.FLUID_DISCONNECTED,upstreamX,river.level(loss.upper()),upstreamZ,loss.drop(),loss.reach());
        if(!contained(river,volume))return refusal(river,Gate.FLUID_DISCONNECTED,downstreamX,river.level(loss.lower()),downstreamZ,loss.drop(),loss.reach());
        Set<Long> route=Set.copyOf(fitted.path);if(route.size()<24||!routeValid(volume,route))
            return routeRefusal(river,points.getFirst(),loss.drop(),loss.reach(),fitted,RouteStage.FINAL);
        int open=volume.countOpen();if(open<700)return refusal(river,Gate.TOO_SMALL,points.getFirst().x,points.getFirst().water,points.getFirst().z,loss.drop(),loss.reach());
        long id=Noise.mix(river.id()^((long)loss.lower()<<32)^loss.upper()^0xCA5C_ADE5_7EEDL);
        var chunks=chunks(minX,maxX,minZ,maxZ);var frozen=volume.freeze();
        var body=new Body(id,river.id(),flow,loss.drop(),loss.reach(),loss.lower(),loss.upper(),downstreamX,river.level(loss.lower()),downstreamZ,
                upstreamX,river.level(loss.upper()),upstreamZ,chuteCount,route,trimmed[0],loss.reach(),frozen,chunks,-1,-1);
        return new Candidate(body,null);
    }

    /** Exact cardinal rendering of the original midpoint-step profile; walk is a separate monotone bank grade. */
    private List<Point> path(CaveRivers.River river,int lower,int upper) {
        var out=new ArrayList<Point>();
        for(int segment=lower;segment<upper;segment++) {
            int x0=worldX(river,segment),z0=worldZ(river,segment),x1=worldX(river,segment+1),z1=worldZ(river,segment+1);
            int dx=Math.abs(x1-x0),dz=Math.abs(z1-z0),moves=dx+dz;
            if(moves<1)return List.of();var cells=cardinal(x0,z0,x1,z1);if(segment>lower)cells.removeFirst();
            int ordinal=segment==lower?0:1;
            for(var cell:cells) {double t=Noise.clamp(ordinal/(double)Math.max(1,moves),0,1);
                double arc=river.s(segment)+(river.s(segment+1)-river.s(segment))*t;
                int water=river.levelAt(arc);
                if(!out.isEmpty()){var last=out.getLast();int rise=water-last.water;
                    if(rise>0)out.set(out.size()-1,new Point(last.x,last.z,last.water,last.walk,last.arc,Math.max(last.drop,rise)));}
                out.add(new Point(cell[0],cell[1],water,0,arc,0));ordinal++;}
        }
        int totalDrop=river.level(upper)-river.level(lower),moves=out.size()-1;if(moves<totalDrop)return List.of();
        var graded=new ArrayList<Point>(out.size());for(int i=0;i<out.size();i++){var p=out.get(i);
            int walk=river.level(lower)+(int)Math.round(totalDrop*i/(double)Math.max(1,moves));
            graded.add(new Point(p.x,p.z,p.water,walk,p.arc,p.drop));}
        return List.copyOf(graded);
    }
    private void paint(MutableVolume volume,List<Point> points,int waterHalf,int gorgeHalf,int height) {
        for(int z=volume.minZ+1;z<volume.maxZ;z++)for(int x=volume.minX+1;x<volume.maxX;x++) {
            Point best=null;int d2=Integer.MAX_VALUE;
            for(var p:points){int dx=x-p.x,dz=z-p.z,q=dx*dx+dz*dz;if(q<d2){d2=q;best=p;}}
            if(best==null||d2>gorgeHalf*gorgeHalf)continue;double d=Math.sqrt(d2);
            int pool=waterHalf+Math.min(4,best.drop/2),depth=4+Math.min(6,best.drop/2);
            if(d<=pool){volume.put(x,best.water-depth,z,Block.FLOOR);for(int y=best.water-depth+1;y<=best.water;y++)volume.open(x,y,z,Block.WATER);
                int roof=best.water+Math.max(3,height-(int)Math.floor(d*d/Math.max(1,gorgeHalf*gorgeHalf)*height*.45));
                for(int y=best.water+1;y<=roof;y++)volume.open(x,y,z,Block.AIR);
            } else {int floor=best.walk;volume.put(x,floor,z,Block.FLOOR);
                int roof=floor+Math.max(3,height-(int)Math.floor(d*d/Math.max(1,gorgeHalf*gorgeHalf)*height*.55));
                for(int y=floor+1;y<=roof;y++)volume.open(x,y,z,Block.AIR);}
        }
        for(int i=1;i<points.size();i++){var lower=points.get(i-1);var upper=points.get(i);if(upper.water<=lower.water)continue;
            for(int y=lower.water+1;y<=upper.water;y++)volume.open(lower.x,y,lower.z,Block.FALLING);}
    }
    private Rejection validateRaw(CaveRivers.River river,MutableVolume volume,int drop,double reach,int[] trimmed) {
        boolean featureNearby=false;
        for(int z=Math.floorDiv(volume.minZ,16)*16;z<=volume.maxZ&&!featureNearby;z+=16)
            for(int x=Math.floorDiv(volume.minX,16)*16;x<=volume.maxX;x+=16)if(!rooms.bodiesNear(x,z).isEmpty()){featureNearby=true;break;}
        for(int z=volume.minZ;z<=volume.maxZ;z++)for(int x=volume.minX;x<=volume.maxX;x++) {
            boolean used=false;for(int y=volume.minY;y<=volume.maxY;y++)if(open(volume.at(x,y,z))){used=true;break;}if(!used)continue;
            var sample=model.column(x,z);if(Double.isFinite(sample.water())||Double.isFinite(sample.fallingWater())||sample.wetland()>=Wetlands.BIOME_BAR)
                return rejection(river,Gate.SURFACE_WATER,x,sample.top(model.config.seaLevel()),z,null,null,drop,reach);
            var occupied=rivers.column(x,z);
            var profile=model.lithology.profile(x,z);int ground=sample.top(model.config.seaLevel());
            for(int y=volume.minY;y<=volume.maxY;y++)if(open(volume.at(x,y,z))) {
                Block block=volume.at(x,y,z);Lithology.Unit unit=profile.at(y);
                Gate conflict=y>=ground-3?Gate.ROOF:!SolubleBeds.soluble(unit)?Gate.INSOLUBLE:
                        occupied!=null&&occupied.courseId!=river.id()&&occupied.at(y)!=CaveRivers.Block.KEEP?Gate.OTHER_COURSE:
                                featureNearby&&rooms.blocksLaterRiverFeature(river.id(),x,y,z)?Gate.OTHER_FEATURE:null;
                if(conflict==null)continue;
                // Broad chamber air follows exact host, roof and prior-feature shields. The immutable hydraulic route
                // is compulsory: WATER/FALLING never gets clipped to make a candidate pass.
                if(block==Block.AIR){volume.put(x,y,z,Block.KEEP);trimmed[0]++;continue;}
                return rejection(river,conflict,x,y,z,block,unit,drop,reach);
            }
        }
        return null;
    }
    private void shell(CaveRivers.River river,MutableVolume volume) {
        var open=new ArrayList<int[]>();for(int y=volume.minY;y<=volume.maxY;y++)for(int z=volume.minZ;z<=volume.maxZ;z++)for(int x=volume.minX;x<=volume.maxX;x++)
            if(open(volume.at(x,y,z)))open.add(new int[]{x,y,z});
        for(var p:open)if(volume.at(p[0],p[1],p[2])==Block.WATER) {
            for(var d:HORIZONTAL)if(volume.at(p[0]+d[0],p[1],p[2]+d[1])==Block.AIR)volume.put(p[0]+d[0],p[1],p[2]+d[1],Block.BANK);
            if(volume.at(p[0],p[1]-1,p[2])==Block.AIR)volume.put(p[0],p[1]-1,p[2],Block.FLOOR);
        }
        open.clear();for(int y=volume.minY;y<=volume.maxY;y++)for(int z=volume.minZ;z<=volume.maxZ;z++)for(int x=volume.minX;x<=volume.maxX;x++)
            if(open(volume.at(x,y,z)))open.add(new int[]{x,y,z});
        for(var p:open)for(var d:DIR){int x=p[0]+d[0],y=p[1]+d[1],z=p[2]+d[2];Block source=volume.at(p[0],p[1],p[2]);
            if(volume.at(x,y,z)!=Block.KEEP||sameCourseCompatible(river,x,y,z,source))continue;
            volume.put(x,y,z,d[1]<0?Block.FLOOR:Block.SHELL);}
    }
    private boolean sameCourseCompatible(CaveRivers.River river,int x,int y,int z,Block source) {
        var c=rivers.column(x,z);if(c==null||c.courseId!=river.id())return false;var b=c.at(y);
        if(source==Block.AIR)return b==CaveRivers.Block.AIR;
        if(source==Block.WATER||source==Block.FALLING)return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;
        return false;
    }
    /**
     * The immutable volume, rather than a query-time overlay, owns every same-course source fluid cell that falls
     * inside its shell. This runs before connectivity, containment and route validation so a raised source level can
     * invalidate a dry stairway instead of silently flooding it after acceptance.
     */
    private void preserveSourceFluid(CaveRivers.River river,MutableVolume volume) {
        for(int z=volume.minZ;z<=volume.maxZ;z++)for(int x=volume.minX;x<=volume.maxX;x++) {
            var source=rivers.column(x,z);if(source==null||source.courseId!=river.id())continue;
            for(int y=volume.minY;y<=volume.maxY;y++)if(volume.at(x,y,z)!=Block.KEEP) {
                var old=source.at(y);
                if(old==CaveRivers.Block.WATER)volume.put(x,y,z,Block.WATER);
                else if(old==CaveRivers.Block.FALLING)volume.put(x,y,z,Block.FALLING);
            }
        }
    }
    private boolean source(CaveRivers.River river,MutableVolume volume,int x,int y,int z) {
        var c=rivers.column(x,z);return c!=null&&c.courseId==river.id()&&water(c.at(y))&&fluid(volume.at(x,y,z));
    }
    private static boolean fluidConnected(MutableVolume v,int sx,int sy,int sz,int gx,int gy,int gz) {
        var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();long start=voxel(sx,sy,sz);queue.add(start);seen.add(start);
        while(!queue.isEmpty()&&seen.size()<200_000){long q=queue.removeFirst();int x=vx(q),y=vy(q),z=vz(q);if(x==gx&&y==gy&&z==gz)return true;
            for(var d:DIR){int nx=x+d[0],ny=y+d[1],nz=z+d[2];long n=voxel(nx,ny,nz);if(fluid(v.at(nx,ny,nz))&&seen.add(n))queue.addLast(n);}}
        return false;
    }
    private boolean contained(CaveRivers.River river,MutableVolume v) {
        for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.WATER) {
            for(var d:HORIZONTAL)if(!containedFace(river,v,x+d[0],y,z+d[1]))return false;
            if(!containedFace(river,v,x,y-1,z))return false;
        }
        return true;
    }
    private boolean containedFace(CaveRivers.River river,MutableVolume v,int x,int y,int z) {
        Block block=v.at(x,y,z);if(block!=Block.KEEP)return block!=Block.AIR;
        var c=rivers.column(x,z);if(c==null||c.courseId!=river.id())return false;var source=c.at(y);
        return source!=CaveRivers.Block.AIR&&source!=CaveRivers.Block.KEEP&&source!=CaveRivers.Block.WALL;
    }
    private RouteFit stairway(CaveRivers.River river,MutableVolume v,List<Point> points,int gorgeHalf) {
        var corridor=new HashMap<Long,Point>();
        for(int z=v.minZ+1;z<v.maxZ;z++)for(int x=v.minX+1;x<v.maxX;x++){Point best=null;int d2=Integer.MAX_VALUE;
            for(var p:points){int dx=x-p.x,dz=z-p.z,q=dx*dx+dz*dz;if(q<d2){d2=q;best=p;}}
            if(best!=null&&d2<=gorgeHalf*gorgeHalf)corridor.put(columnKey(x,z),best);}
        var candidates=new HashSet<Long>();var starts=new HashSet<Long>();var goals=new HashSet<Long>();int minimum=Integer.MAX_VALUE;
        Point first=points.getFirst(),last=points.getLast();
        for(var entry:corridor.entrySet()){int x=(int)(entry.getKey()>>32),z=(int)(long)entry.getKey();Point p=entry.getValue();
            for(int y=Math.max(v.minY+1,p.walk-5);y<=Math.min(v.maxY-2,p.walk+7);y++)if(routeCell(river,v,x,y,z)) {
                long q=voxel(x,y,z);candidates.add(q);int clearance=model.column(x,z).top(model.config.seaLevel())-(y+1);minimum=Math.min(minimum,clearance);
                if(Math.abs(x-first.x)+Math.abs(z-first.z)<=gorgeHalf&&Math.abs(y-(first.walk+1))<=3)starts.add(q);
                if(Math.abs(x-last.x)+Math.abs(z-last.z)<=gorgeHalf&&Math.abs(y-(last.walk+1))<=3)goals.add(q);
            }}
        if(starts.isEmpty()||goals.isEmpty())return new RouteFit(List.of(),candidates.size(),0,minimum==Integer.MAX_VALUE?0:minimum);
        var queue=new ArrayDeque<Long>(starts);var seen=new HashSet<Long>(starts);var parent=new HashMap<Long,Long>();long goal=Long.MIN_VALUE;
        while(!queue.isEmpty()&&seen.size()<200_000){long q=queue.removeFirst();if(goals.contains(q)){goal=q;break;}int x=vx(q),y=vy(q),z=vz(q);
            for(var d:HORIZONTAL)for(int dy=-1;dy<=1;dy++){int nx=x+d[0],ny=y+dy,nz=z+d[1];long n=voxel(nx,ny,nz);
                if(!candidates.contains(n)||!sweptEdge(river,v,x,y,z,nx,ny,nz)||!seen.add(n))continue;parent.put(n,q);queue.addLast(n);}}
        if(goal==Long.MIN_VALUE)return new RouteFit(List.of(),candidates.size(),seen.size(),minimum==Integer.MAX_VALUE?0:minimum);
        var path=new ArrayList<Long>();for(long at=goal;;at=parent.get(at)){path.add(at);if(!parent.containsKey(at))break;}java.util.Collections.reverse(path);
        return new RouteFit(List.copyOf(path),candidates.size(),seen.size(),minimum==Integer.MAX_VALUE?0:minimum);
    }
    private boolean routeCell(CaveRivers.River river,MutableVolume v,int x,int y,int z) {
        if(!routeAir(river,v,x,y,z)||!routeAir(river,v,x,y+1,z)||open(v.at(x,y-1,z))
                ||sourceFluid(river,x,y-1,z))return false;
        return true;
    }
    private boolean routeAir(CaveRivers.River river,MutableVolume v,int x,int y,int z) {
        Block block=v.at(x,y,z);if(fluid(block)||x<=v.minX||x>=v.maxX||z<=v.minZ||z>=v.maxZ||y<=v.minY||y>=v.maxY)return false;
        for(var d:HORIZONTAL)if(v.at(x+d[0],y,z+d[1])==Block.WATER)return false;
        var sample=model.column(x,z);if(Double.isFinite(sample.water())||Double.isFinite(sample.fallingWater())||sample.wetland()>=Wetlands.BIOME_BAR
                ||y>=sample.top(model.config.seaLevel())-3||!SolubleBeds.soluble(model.lithology.profile(x,z).at(y))
                ||rooms.blocksLaterRiverFeature(river.id(),x,y,z))return false;
        var occupied=rivers.column(x,z);if(occupied==null)return true;var source=occupied.at(y);
        if(occupied.courseId==river.id())return !water(source);
        return source==CaveRivers.Block.KEEP;
    }
    private boolean sourceFluid(CaveRivers.River river,int x,int y,int z) {
        var occupied=rivers.column(x,z);return occupied!=null&&occupied.courseId==river.id()&&water(occupied.at(y));
    }
    private boolean sweptEdge(CaveRivers.River river,MutableVolume v,int x,int y,int z,int nx,int ny,int nz) {
        if(ny==y)return true;int lowerY=Math.min(y,ny),lowerX=ny>y?x:nx,lowerZ=ny>y?z:nz;
        return routeAir(river,v,lowerX,lowerY+2,lowerZ);
    }
    private static void authorStairway(MutableVolume v,List<Long> path) {
        for(long q:path){int x=vx(q),y=vy(q),z=vz(q);v.put(x,y-1,z,Block.FLOOR);v.open(x,y,z,Block.AIR);v.open(x,y+1,z,Block.AIR);}
        for(int i=1;i<path.size();i++){long a=path.get(i-1),b=path.get(i);int ay=vy(a),by=vy(b);if(ay==by)continue;long lower=ay<by?a:b;
            v.open(vx(lower),Math.min(ay,by)+2,vz(lower),Block.AIR);}
    }
    private static boolean routeValid(MutableVolume v,Set<Long> path) {
        for(long q:path)if(!walkable(v,vx(q),vy(q),vz(q)))return false;
        for(long q:path){int x=vx(q),y=vy(q),z=vz(q);boolean connected=path.size()==1;
            for(var d:HORIZONTAL)for(int dy=-1;dy<=1;dy++){long n=voxel(x+d[0],y+dy,z+d[1]);if(!path.contains(n))continue;
                int lowerY=Math.min(y,y+dy),lowerX=dy>0?x:x+d[0],lowerZ=dy>0?z:z+d[1];if(dy==0||v.at(lowerX,lowerY+2,lowerZ)==Block.AIR)connected=true;}
            if(!connected)return false;}
        return true;
    }
    private static boolean walkable(MutableVolume v,int x,int y,int z) {
        return v.at(x,y,z)==Block.AIR&&v.at(x,y+1,z)==Block.AIR&&solid(v.at(x,y-1,z));
    }
    private static boolean solid(Block b){return b==Block.SHELL||b==Block.FLOOR||b==Block.BANK;}
    private static boolean open(Block b){return b==Block.AIR||b==Block.WATER||b==Block.FALLING;}
    private static boolean fluid(Block b){return b==Block.WATER||b==Block.FALLING;}
    private static boolean water(CaveRivers.Block b){return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;}

    public Block code(int x,int y,int z){Block best=Block.KEEP;long id=Long.MAX_VALUE;for(var body:bodiesNear(x,z)){Block b=body.volume.at(x,y,z);if(b!=Block.KEEP&&body.id<id){best=b;id=body.id;}}return best;}
    /** Final authored hollow only. */
    public boolean claims(int x,int y,int z){return open(code(x,y,z));}
    /** Full carve/shield ownership, including containment. */
    public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public Body bodyAt(int x,int y,int z){Body best=null;for(var body:bodiesNear(x,z))if(open(body.volume.at(x,y,z))&&(best==null||body.id<best.id))best=body;return best;}
    public int[] hollowSpans(int x,int z){var near=bodiesNear(x,z);if(near.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var b:near)if(x>=b.minX()&&x<=b.maxX()&&z>=b.minZ()&&z<=b.maxZ()){lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}
        if(lo==Integer.MAX_VALUE)return new int[0];var out=new ArrayList<Integer>();boolean held=false;for(int y=lo;y<=hi+1;y++){boolean now=y<=hi&&claims(x,y,z);
            if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    public void forEachShielded(int minX,int minZ,Shield shield){var near=bodiesNear(minX,minZ);if(near.isEmpty())return;int lo=near.stream().mapToInt(Body::minY).min().orElse(0),hi=near.stream().mapToInt(Body::maxY).max().orElse(-1);
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=lo;y<=hi;y++)if(owns(x,y,z))shield.at(x,y,z);}
    public List<Body> bodiesNear(int x,int z){ensure(x,z);return byChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ) {
        long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("cascade tile window exceeds 64");
        for(int tz=minTileZ;tz<=maxTileZ;tz++)for(int tx=minTileX;tx<=maxTileX;tx++)index(face,tx,tz);var out=new HashMap<Long,Body>();
        for(int tz=minTileZ;tz<=maxTileZ;tz++)for(int tx=minTileX;tx<=maxTileX;tx++)for(var b:byOwner.getOrDefault(ownerKey(face,tx,tz),List.of()))out.put(b.id,b);
        return out.values().stream().sorted(Comparator.comparingLong(Body::id)).toList();
    }
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ) {
        bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();
        for(var r:rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ)){var d=diagnostics.get(r.id());if(d!=null)out.add(d);}
        out.sort(Comparator.comparingLong(Rejection::courseId));return List.copyOf(out);
    }
    public Stats stats(){return new Stats(indexed.size(),candidates,accepted,Map.copyOf(rejected));}

    private Candidate refusal(CaveRivers.River r,Gate g,int x,int y,int z,int drop,double reach){return new Candidate(null,rejection(r,g,x,y,z,null,null,drop,reach));}
    private Candidate routeRefusal(CaveRivers.River r,Point p,int drop,double reach,RouteFit fit,RouteStage stage){return new Candidate(null,
            new Rejection(r.id(),Gate.NO_DRY_ROUTE,p.x,p.walk,p.z,null,null,drop,reach,stage,fit.candidates,fit.reachable,fit.path.size(),fit.minimumClearance));}
    private Rejection rejection(CaveRivers.River r,Gate g,int x,int y,int z,Block block,Lithology.Unit unit,int drop,double reach){return new Rejection(r.id(),g,x,y,z,block,unit,drop,reach,RouteStage.NONE,0,0,0,0);}
    private void reject(CaveRivers.River r,Gate g,int x,int y,int z,int drop,double reach){rejected.merge(g,1,Integer::sum);diagnostics.put(r.id(),rejection(r,g,x,y,z,null,null,drop,reach));}
    private boolean discoverable(Body b,int face,int tx,int tz){if(face!=0)return false;int side=model.config.side();for(long chunk:b.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;
        int bx=(int)Math.floor((x+side*.5)/TILE),bz=(int)Math.floor((z+side*.5)/TILE);if(Math.abs(bx-tx)>OWNER_HALO||Math.abs(bz-tz)>OWNER_HALO)return false;}return true;}
    private boolean losesOverlap(Body body,int face,int ownerX,int ownerZ) {
        var own=new Bounds(body.id,body.courseId,body.minX(),body.maxX(),body.minZ(),body.maxZ(),body.minY(),body.maxY());
        for(int tz=ownerZ-1;tz<=ownerZ+1;tz++)for(int tx=ownerX-1;tx<=ownerX+1;tx++)for(var river:rivers.tileRivers(face,tx,tz)) {
            if(river.id()==body.courseId)continue;var other=potential(river);if(other!=null&&other.id<body.id&&intersects(own,other))return true;
        }
        return false;
    }
    private Bounds potential(CaveRivers.River river) {
        var loss=river.headBudget().max72();if(loss.drop()<20||loss.drop()>60||loss.reach()>72||loss.lower()<=0||loss.upper()>=river.vertices())return null;
        int waterHalf=(int)Noise.clamp(Math.round(2+Math.sqrt(Math.max(0,river.discharge()))*.18),2,5);
        int gorge=waterHalf+(int)Noise.clamp(Math.round(2.5+Math.log1p(Math.max(0,river.discharge()))*.35+loss.drop()/14.),3,7)+2;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=minX,maxY=maxX;
        for(int i=loss.lower();i<=loss.upper();i++){int x=worldX(river,i),z=worldZ(river,i),level=river.level(i);minX=Math.min(minX,x-gorge);maxX=Math.max(maxX,x+gorge);
            minZ=Math.min(minZ,z-gorge);maxZ=Math.max(maxZ,z+gorge);minY=Math.min(minY,level-12);maxY=Math.max(maxY,level+12);}
        long id=Noise.mix(river.id()^((long)loss.lower()<<32)^loss.upper()^0xCA5C_ADE5_7EEDL);return new Bounds(id,river.id(),minX,maxX,minZ,maxZ,minY,maxY);
    }
    private static boolean intersects(Bounds a,Bounds b){return a.maxX>=b.minX&&b.maxX>=a.minX&&a.maxZ>=b.minZ&&b.maxZ>=a.minZ&&a.maxY>=b.minY&&b.maxY>=a.minY;}
    private static Body owned(Body b,int tx,int tz){return new Body(b.id,b.courseId,b.discharge,b.drop,b.reach,b.lowerVertex,b.upperVertex,b.downstreamX,b.downstreamY,b.downstreamZ,
            b.upstreamX,b.upstreamY,b.upstreamZ,b.chuteCount,b.dryRoute,b.trimmedAir,b.length,b.volume,b.chunks,tx,tz);}
    private static List<Body> append(List<Body> old,Body b){if(old==null)return List.of(b);for(var q:old)if(q.id==b.id)return old;var out=new ArrayList<>(old);out.add(b);out.sort(Comparator.comparingLong(Body::id));return List.copyOf(out);}
    private int worldX(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[0]);}
    private int worldZ(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[1]);}
    private static ArrayList<int[]> cardinal(int x0,int z0,int x1,int z1){var out=new ArrayList<int[]>();int x=x0,z=z0,dx=Math.abs(x1-x0),dz=Math.abs(z1-z0),sx=Integer.compare(x1,x0),sz=Integer.compare(z1,z0),ix=0,iz=0;out.add(new int[]{x,z});
        while(ix<dx||iz<dz){if(ix<dx&&(iz>=dz||(1+2*ix)*(long)dz<=(1+2*iz)*(long)dx)){x+=sx;ix++;}else{z+=sz;iz++;}out.add(new int[]{x,z});}return out;}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new HashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunkKey(x,z));return Set.copyOf(out);}
    private static long ownerKey(int face,int tx,int tz){return((long)face<<42)^((long)tx<<21)^(tz&0x1fffffL);}
    private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);}
    private static int vx(long v){int x=(int)(v>>38);return x>=0x2000000?x-0x4000000:x;}
    private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return z>=0x2000000?z-0x4000000:z;}
    private static int vy(long v){return(int)(v&0xfff)-2048;}

    private static final class MutableVolume {
        final int minX,maxX,minZ,maxZ,minY,maxY,nx,nz;final byte[] blocks;
        MutableVolume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY){this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;
            nx=maxX-minX+1;nz=maxZ-minZ+1;blocks=new byte[nx*nz*(maxY-minY+1)];}
        int index(int x,int y,int z){return((y-minY)*nz+z-minZ)*nx+x-minX;}
        Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;return Block.values()[blocks[index(x,y,z)]&255];}
        void put(int x,int y,int z,Block b){if(x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ&&y>=minY&&y<=maxY)blocks[index(x,y,z)]=(byte)b.ordinal();}
        void open(int x,int y,int z,Block b){Block old=at(x,y,z);if(old==Block.WATER||old==Block.FALLING&&b==Block.AIR)return;
            if(b==Block.WATER||b==Block.FALLING||old==Block.KEEP||old==Block.FLOOR||old==Block.SHELL||old==Block.BANK)put(x,y,z,b);}
        int countOpen(){int n=0;for(byte b:blocks)if(RiverCaveCascades.open(Block.values()[b&255]))n++;return n;}
        Volume freeze(){return new Volume(minX,maxX,minZ,maxZ,minY,maxY,blocks.clone());}
    }
}
