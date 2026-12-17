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
 * Tall asymmetric passages eroded along coherent bends in an existing cave river.
 *
 * <p>The retained river centreline, water levels, catchment flow and curvature select the reach. This feature adds no
 * water and changes no head: it cuts soluble rock above the original water, leaves an outside cut bank, and carries a
 * supported two-block-high route along the inside bank. Every hollow voxel is checked against the exact integer
 * lithology profile. Drainage accumulation is a relative routed-flow proxy, not a discharge in physical units.</p>
 */
public final class RiverEntrenchedMeanders {
    public enum Block {KEEP,SHELL,FLOOR,AIR}
    public enum Gate {NO_WINDOW,END_TRANSITION,DISCHARGE,HEAD_FALL,WEAK_BEND,REVERSING_BEND,INSOLUBLE,ROOF,
        ORIGINAL_FLUID,OTHER_COURSE,OTHER_FEATURE,NO_CONNECTION,NO_ROUTE,ROUTE_SUPPORT,ROUTE_HEADROOM,ROUTE_SWEEP,
        ROUTE_COMPONENT,TOO_SMALL,OWNER_DISCOVERY,OVERLAP}
    public record Stats(int ownerTiles,int rivers,int windows,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    public record Rejection(long courseId,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,
                            double startArc,double endArc,int headFall,double netTurn,double coherence,
                            int newAir,int outsideAir,int routeCells) {}
    /** One-block-spaced sample of the retained river, with a stable left normal. */
    public record AxisPoint(int x,int z,double arc,int level,double normalX,double normalZ,double half) {}
    public static final class Volume {
        public final int minX,maxX,minZ,maxZ,minY,maxY;
        private final byte[] blocks;
        private Volume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY,byte[] blocks){this.minX=minX;this.maxX=maxX;
            this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;this.blocks=blocks;}
        public Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;
            return Block.values()[blocks[index(x,y,z)]&255];}
        private int index(int x,int y,int z){return((y-minY)*(maxZ-minZ+1)+z-minZ)*(maxX-minX+1)+x-minX;}
        public int[] spans(int x,int z){if(x<minX||x>maxX||z<minZ||z>maxZ)return new int[0];var out=new ArrayList<Integer>();boolean held=false;
            for(int y=minY;y<=maxY+1;y++){boolean now=y<=maxY&&at(x,y,z)==Block.AIR;if(now&&!held){out.add(y);held=true;}
                else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    }
    public record Body(long id,long courseId,double discharge,int startVertex,int endVertex,double startArc,double endArc,
                       int headFall,double netTurn,double totalTurn,double coherence,int insideSign,
                       int downstreamX,int downstreamY,int downstreamZ,int upstreamX,int upstreamY,int upstreamZ,
                       int newAir,int outsideAir,List<AxisPoint> axis,Set<Long> dryRoute,Volume volume,Set<Long> chunks,
                       int ownerTileX,int ownerTileZ){
        public int minX(){return volume.minX;}public int maxX(){return volume.maxX;}public int minZ(){return volume.minZ;}
        public int maxZ(){return volume.maxZ;}public int minY(){return volume.minY;}public int maxY(){return volume.maxY;}
        public boolean onDryRoute(int x,int y,int z){return dryRoute.contains(voxel(x,y,z));}
    }
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}

    private record Bend(double chord,double sinuosity,double signedTurn,double netTurn,double totalTurn,double coherence) {}
    private record Window(int start,int end,double startArc,double endArc,Bend bend,int headFall,double score) {}
    private record Candidate(Body body,Rejection rejection) {}
    private record RouteProblem(Gate gate,int x,int y,int z,Block block) {}
    record Bounds(long id,long courseId,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}
    private record Ensured(long key) {}
    private static final double MIN_REACH=48,IDEAL_REACH=72,MAX_REACH=96,END_BUFFER=32;
    private static final double MIN_FLOW=6,MIN_NET_TURN=.62,MIN_TOTAL_TURN=.82,MIN_COHERENCE=.62,MIN_SINUOSITY=1.035;
    private static final int MIN_HEAD_FALL=2,MIN_COVER=4,MAX_WINDOWS_PER_RIVER=28,MAX_FULL_TRIALS=4;
    private static final int TILE=1024,OWNER_HALO=2,MAX_TILES=64,MIN_NEW_AIR=120,MIN_OUTSIDE_AIR=24,MIN_ROUTE=24;
    private static final int[][] DIR={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private final PlanetModel model;private final CaveRivers rivers;private final RiverCaveFeatures rooms;
    private final RiverCaveCascades cascades;private final RiverSumpAirBells bells;private final RiverCaveDeltas deltas;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();
    private final Map<Long,Rejection> diagnostics=new ConcurrentHashMap<>();private final Set<Long> indexed=ConcurrentHashMap.newKeySet();
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(4096);private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);
    private int riversSeen,windowsSeen,candidates,accepted;

    private RiverEntrenchedMeanders(PlanetModel model){this.model=model;rivers=model.caveRivers();rooms=RiverCaveFeatures.of(model);
        cascades=RiverCaveCascades.of(model);bells=RiverSumpAirBells.of(model);deltas=RiverCaveDeltas.of(model);}
    public static RiverEntrenchedMeanders of(PlanetModel model){var held=model.derived(RiverEntrenchedMeanders.class);
        return held!=null?held:model.derive(RiverEntrenchedMeanders.class,new RiverEntrenchedMeanders(model));}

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
        if(!discoverable(body,face,tx,tz)){record(bodyRejection(body,Gate.OWNER_DISCOVERY));continue;}
        if(losesOverlap(body,face,tx,tz)){record(bodyRejection(body,Gate.OVERLAP));continue;}
        body=owned(body,tx,tz);out.add(body);accepted++;}return List.copyOf(out);}

    private Candidate candidate(CaveRivers.River river){var ranked=windows(river,true);if(ranked.isEmpty())return refusal(river,Gate.NO_WINDOW,0,0,0,null,null,null,0,0,0);
        candidates++;Candidate last=null;for(int i=0;i<Math.min(MAX_FULL_TRIALS,ranked.size());i++){last=build(river,ranked.get(i));if(last.body!=null)return last;}
        return last;}
    private List<Window> windows(CaveRivers.River river,boolean observe){var out=new ArrayList<Window>();int tried=0;for(int start=1;start<river.vertices()-3&&tried<MAX_WINDOWS_PER_RIVER;start+=2){int end=windowEnd(river,start);if(end<0)continue;tried++;if(observe)windowsSeen++;
        double a0=river.s(start),a1=river.s(end);if(transition(river,start,end,a0,a1)){if(observe)remember(river,Gate.END_TRANSITION,start,end,null);continue;}
        if(river.discharge()<MIN_FLOW){if(observe)remember(river,Gate.DISCHARGE,start,end,null);continue;}int fall=river.levelAt(a1)-river.levelAt(a0);
        if(fall<MIN_HEAD_FALL){if(observe)remember(river,Gate.HEAD_FALL,start,end,null);continue;}var bend=bend(river,start,end);
        if(bend.totalTurn<MIN_TOTAL_TURN||bend.netTurn<MIN_NET_TURN||bend.sinuosity<MIN_SINUOSITY){if(observe)remember(river,Gate.WEAK_BEND,start,end,bend);continue;}
        if(bend.coherence<MIN_COHERENCE){if(observe)remember(river,Gate.REVERSING_BEND,start,end,bend);continue;}
        double score=bend.netTurn*bend.coherence*bend.sinuosity*Math.log1p(river.discharge())*Math.sqrt(fall);
        out.add(new Window(start,end,a0,a1,bend,fall,score));}
        out.sort(Comparator.comparingDouble(Window::score).reversed().thenComparingInt(Window::start));return List.copyOf(out);}
    private Candidate build(CaveRivers.River river,Window w){var axis=axis(river,w);if(axis.size()<16)return refusal(river,Gate.TOO_SMALL,0,0,0,null,w,null,0,0,0);
        int height=height(river,w),pad=(int)Math.ceil(maxSide(axis)+outsideExtra(river,w))+3;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        for(var p:axis){minX=Math.min(minX,p.x-pad);maxX=Math.max(maxX,p.x+pad);minZ=Math.min(minZ,p.z-pad);maxZ=Math.max(maxZ,p.z+pad);
            minY=Math.min(minY,p.level-2);maxY=Math.max(maxY,p.level+height+2);}
        long cells=(long)(maxX-minX+1)*(maxZ-minZ+1)*(maxY-minY+1);if(cells>360_000)return refusal(river,Gate.TOO_SMALL,axis.getFirst().x,axis.getFirst().level,axis.getFirst().z,null,w,null,0,0,0);
        var volume=new MutableVolume(minX,maxX,minZ,maxZ,minY,maxY);int inside=w.bend.signedTurn>=0?1:-1;paintCut(volume,axis,river,w,height,inside);
        var route=paintRoute(volume,axis,river,inside);if(route.isEmpty())return refusal(river,Gate.NO_ROUTE,axis.getFirst().x,axis.getFirst().level,axis.getFirst().z,null,w,null,0,0,0);
        Rejection invalid=validateAir(river,w,volume,route);if(invalid!=null)return new Candidate(null,invalid);shell(river,volume);
        invalid=postShellConflict(river,w,volume,route);if(invalid!=null)return new Candidate(null,invalid);
        var first=connection(river,volume,axis,true);var last=connection(river,volume,axis,false);
        if(first==null||last==null)return refusal(river,Gate.NO_CONNECTION,axis.getFirst().x,axis.getFirst().level,axis.getFirst().z,null,w,null,volume.newAir,volume.outsideAir,route.size());
        var routeProblem=routeProblem(volume,route);if(routeProblem!=null)return refusal(river,routeProblem.gate,routeProblem.x,routeProblem.y,routeProblem.z,routeProblem.block,w,null,volume.newAir,volume.outsideAir,route.size());
        if(route.size()<MIN_ROUTE)return refusal(river,Gate.NO_ROUTE,first[0],first[1],first[2],null,w,null,volume.newAir,volume.outsideAir,route.size());
        if(volume.newAir<MIN_NEW_AIR||volume.outsideAir<MIN_OUTSIDE_AIR)return refusal(river,Gate.TOO_SMALL,first[0],first[1],first[2],null,w,null,volume.newAir,volume.outsideAir,route.size());
        if(airComponent(volume)!=volume.countAir())return refusal(river,Gate.NO_CONNECTION,first[0],first[1],first[2],null,w,null,volume.newAir,volume.outsideAir,route.size());
        long id=featureId(river);var frozen=volume.freeze();var body=new Body(id,river.id(),river.discharge(),w.start,w.end,w.startArc,w.endArc,w.headFall,
                w.bend.netTurn,w.bend.totalTurn,w.bend.coherence,inside,first[0],first[1],first[2],last[0],last[1],last[2],volume.newAir,volume.outsideAir,
                List.copyOf(axis),Set.copyOf(route),frozen,chunks(minX,maxX,minZ,maxZ),-1,-1);return new Candidate(body,null);}

    private List<AxisPoint> axis(CaveRivers.River river,Window w){var out=new ArrayList<AxisPoint>();int steps=Math.max(2,(int)Math.ceil(w.endArc-w.startArc));int lastX=Integer.MIN_VALUE,lastZ=Integer.MIN_VALUE;
        for(int i=0;i<=steps;i++){double arc=w.startArc+(w.endArc-w.startArc)*i/steps;double[] p=worldAt(river,arc),t=tangentAt(river,arc);int x=(int)Math.floor(p[0]),z=(int)Math.floor(p[1]);
            if(x==lastX&&z==lastZ)continue;out.add(new AxisPoint(x,z,arc,river.levelAt(arc),-t[1],t[0],halfAt(river,arc)));lastX=x;lastZ=z;}return List.copyOf(out);}
    private void paintCut(MutableVolume v,List<AxisPoint> axis,CaveRivers.River river,Window w,int height,int insideSign){double outsideSpan=outsideExtra(river,w);
        for(int z=v.minZ+1;z<v.maxZ;z++)for(int x=v.minX+1;x<v.maxX;x++){AxisPoint best=null;double dist=Double.POSITIVE_INFINITY,signed=0;int bi=0,index=0;
            for(var p:axis){double dx=x+.5-(p.x+.5),dz=z+.5-(p.z+.5),d=Math.hypot(dx,dz);if(d<dist){dist=d;best=p;signed=insideSign*(dx*p.normalX+dz*p.normalZ);bi=index;}index++;}
            if(best==null)continue;double t=bi/(double)Math.max(1,axis.size()-1),taper=.30+.70*Math.pow(Math.sin(Math.PI*t),.55);
            double inner=best.half+2.25*taper,outer=best.half+outsideSpan*taper;if(dist>Math.max(inner,outer)||signed>inner||signed<-outer)continue;
            double q=signed>=0?signed/Math.max(1,inner):(-signed)/Math.max(1,outer),bank=.35+.65*(1-Math.min(1,q));
            int top=best.level+Math.max(2,(int)Math.round(2+(height-2)*bank));boolean outside=signed<-(best.half+1);int bottom=best.level+1;
            bottom=aboveNearbyWater(river,x,z,bottom);
            for(int y=bottom;y<=top;y++)v.open(x,y,z,outside);}}
    private Set<Long> paintRoute(MutableVolume v,List<AxisPoint> axis,CaveRivers.River river,int insideSign){var route=new ArrayList<long[]>();int lastX=Integer.MIN_VALUE,lastY=0,lastZ=0;
        for(var p:axis){double offset=p.half+1.25;int x=(int)Math.floor(p.x+.5+insideSign*p.normalX*offset),z=(int)Math.floor(p.z+.5+insideSign*p.normalZ*offset),y=aboveNearbyWater(river,x,z,p.level+1);
            if(lastX==Integer.MIN_VALUE)route.add(new long[]{x,y,z});else{var segment=cardinal(lastX,lastY,lastZ,x,y,z);if(segment.isEmpty())return Set.of();route.addAll(segment.subList(1,segment.size()));}
            lastX=x;lastY=y;lastZ=z;}
        var out=new HashSet<Long>();long[] previous=null;for(var p:route){int x=(int)p[0],y=(int)p[1],z=(int)p[2];v.put(x,y-1,z,Block.FLOOR);v.open(x,y,z);v.open(x,y+1,z);out.add(voxel(x,y,z));
            if(previous!=null&&previous[1]!=y){int lower=Math.min((int)previous[1],y);v.open((int)previous[0],lower+2,(int)previous[2]);v.open(x,lower+2,z);}
            previous=p;}return Set.copyOf(out);}
    private static List<long[]> cardinal(int x0,int y0,int z0,int x1,int y1,int z1){int steps=Math.abs(x1-x0)+Math.abs(z1-z0);if(Math.abs(y1-y0)>steps)return List.of();var out=new ArrayList<long[]>();out.add(new long[]{x0,y0,z0});int x=x0,z=z0;
        for(int i=1;i<=steps;i++){if(x!=x1)x+=Integer.signum(x1-x);else z+=Integer.signum(z1-z);int y=y0+(int)Math.round((y1-y0)*i/(double)steps);out.add(new long[]{x,y,z});}return out;}

    private Rejection validateAir(CaveRivers.River river,Window w,MutableVolume v,Set<Long> route){for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++){
        var profile=model.lithology.profile(x,z);int ground=model.column(x,z).top(model.config.seaLevel());for(int y=v.minY;y<=v.maxY;y++){Block made=v.at(x,y,z);if(made==Block.KEEP)continue;
            var source=rivers.column(x,z);var original=source==null?CaveRivers.Block.KEEP:source.at(y);if(source!=null&&source.courseId!=river.id()&&original!=CaveRivers.Block.KEEP)return rejection(river,Gate.OTHER_COURSE,x,y,z,made,null,w,v.newAir,v.outsideAir,route.size());
            if(made==Block.AIR){Lithology.Unit unit=profile.at(y);if(y>=ground-MIN_COVER)return rejection(river,Gate.ROOF,x,y,z,made,unit,w,v.newAir,v.outsideAir,route.size());
                if(!SolubleBeds.soluble(unit))return rejection(river,Gate.INSOLUBLE,x,y,z,made,unit,w,v.newAir,v.outsideAir,route.size());
                if(sourceWater(original))return rejection(river,Gate.ORIGINAL_FLUID,x,y,z,made,unit,w,v.newAir,v.outsideAir,route.size());
                if(otherFeature(x,y,z))return rejection(river,Gate.OTHER_FEATURE,x,y,z,made,unit,w,v.newAir,v.outsideAir,route.size());
                if(original!=CaveRivers.Block.AIR){v.newAir++;if(v.outside.contains(voxel(x,y,z)))v.outsideAir++;}}
            if(made==Block.FLOOR&&(sourceWater(original)||original==CaveRivers.Block.AIR))return rejection(river,Gate.ORIGINAL_FLUID,x,y,z,made,null,w,v.newAir,v.outsideAir,route.size());
        }}return null;}
    private void shell(CaveRivers.River river,MutableVolume v){var air=new ArrayList<int[]>();for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR)air.add(new int[]{x,y,z});
        for(var p:air)for(var d:DIR){int x=p[0]+d[0],y=p[1]+d[1],z=p[2]+d[2];if(v.at(x,y,z)!=Block.KEEP)continue;var source=rivers.column(x,z);var original=source==null?CaveRivers.Block.KEEP:source.at(y);
            if(source!=null&&source.courseId==river.id()&&(original==CaveRivers.Block.AIR||sourceWater(original)))continue;
            v.put(x,y,z,d[1]<0?Block.FLOOR:Block.SHELL);}}
    private Rejection postShellConflict(CaveRivers.River river,Window w,MutableVolume v,Set<Long> route){for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)for(int y=v.minY;y<=v.maxY;y++){
        Block made=v.at(x,y,z);if(made==Block.KEEP)continue;var source=rivers.column(x,z);var original=source==null?CaveRivers.Block.KEEP:source.at(y);
        if(source!=null&&source.courseId!=river.id()&&original!=CaveRivers.Block.KEEP)return rejection(river,Gate.OTHER_COURSE,x,y,z,made,null,w,v.newAir,v.outsideAir,route.size());
        if((made==Block.FLOOR||made==Block.SHELL)&&(sourceWater(original)||source!=null&&source.courseId==river.id()&&original==CaveRivers.Block.AIR))return rejection(river,Gate.ORIGINAL_FLUID,x,y,z,made,null,w,v.newAir,v.outsideAir,route.size());
        if(otherFeature(x,y,z))return rejection(river,Gate.OTHER_FEATURE,x,y,z,made,null,w,v.newAir,v.outsideAir,route.size());}
        var leak=sealLeak(river,v);return leak==null?null:rejection(river,Gate.NO_CONNECTION,leak[0],leak[1],leak[2],Block.AIR,null,w,v.newAir,v.outsideAir,route.size());}
    private int[] sealLeak(CaveRivers.River river,MutableVolume v){for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR)
        for(var d:DIR){int nx=x+d[0],ny=y+d[1],nz=z+d[2];if(v.at(nx,ny,nz)!=Block.KEEP)continue;var source=rivers.column(nx,nz);if(source==null||source.courseId!=river.id())return new int[]{nx,ny,nz};
            var original=source.at(ny);if(original!=CaveRivers.Block.AIR&&(d[1]!=-1||!sourceWater(original)))return new int[]{nx,ny,nz};}return null;}
    private int[] connection(CaveRivers.River river,MutableVolume v,List<AxisPoint> axis,boolean first){int n=axis.size(),from=first?0:Math.max(0,n-8),to=first?Math.min(n,8):n;
        for(int i=from;i<to;i++){var p=axis.get(i);var c=rivers.column(p.x,p.z);if(c==null||c.courseId!=river.id())continue;for(int y=p.level+1;y<=Math.min(v.maxY,p.level+12);y++)if(v.at(p.x,y,p.z)==Block.AIR&&c.at(y)==CaveRivers.Block.AIR)return new int[]{p.x,y,p.z};}return null;}
    private static RouteProblem routeProblem(MutableVolume v,Set<Long> route){if(route.isEmpty())return new RouteProblem(Gate.NO_ROUTE,v.minX,v.minY,v.minZ,Block.KEEP);for(long q:route){int x=vx(q),y=vy(q),z=vz(q);
        if(v.at(x,y,z)!=Block.AIR)return new RouteProblem(Gate.ROUTE_HEADROOM,x,y,z,v.at(x,y,z));if(v.at(x,y+1,z)!=Block.AIR)return new RouteProblem(Gate.ROUTE_HEADROOM,x,y+1,z,v.at(x,y+1,z));
        if(!solid(v.at(x,y-1,z)))return new RouteProblem(Gate.ROUTE_SUPPORT,x,y-1,z,v.at(x,y-1,z));}
        long start=route.iterator().next();var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();queue.add(start);seen.add(start);while(!queue.isEmpty()){long q=queue.removeFirst();int x=vx(q),y=vy(q),z=vz(q);
            for(var d:DIR)if(d[1]==0)for(int dy=-1;dy<=1;dy++){long n=voxel(x+d[0],y+dy,z+d[2]);if(!route.contains(n)||seen.contains(n))continue;int lower=Math.min(y,y+dy);
                if(dy==0||v.at(x,lower+2,z)==Block.AIR&&v.at(x+d[0],lower+2,z+d[2])==Block.AIR){seen.add(n);queue.addLast(n);}}}
        if(seen.size()==route.size())return null;for(long q:route)if(!seen.contains(q)){int x=vx(q),y=vy(q),z=vz(q);for(var d:DIR)if(d[1]==0)for(int dy:new int[]{-1,1}){long n=voxel(x+d[0],y+dy,z+d[2]);if(!seen.contains(n))continue;int lower=Math.min(y,y+dy);
                    if(v.at(x,lower+2,z)!=Block.AIR)return new RouteProblem(Gate.ROUTE_SWEEP,x,lower+2,z,v.at(x,lower+2,z));if(v.at(x+d[0],lower+2,z+d[2])!=Block.AIR)return new RouteProblem(Gate.ROUTE_SWEEP,x+d[0],lower+2,z+d[2],v.at(x+d[0],lower+2,z+d[2]));}
                return new RouteProblem(Gate.ROUTE_COMPONENT,x,y,z,v.at(x,y,z));}return new RouteProblem(Gate.ROUTE_COMPONENT,v.minX,v.minY,v.minZ,Block.KEEP);}
    private static int airComponent(MutableVolume v){long start=Long.MIN_VALUE;for(int y=v.minY;y<=v.maxY&&start==Long.MIN_VALUE;y++)for(int z=v.minZ;z<=v.maxZ&&start==Long.MIN_VALUE;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR){start=voxel(x,y,z);break;}
        if(start==Long.MIN_VALUE)return 0;var q=new ArrayDeque<Long>();var seen=new HashSet<Long>();q.add(start);seen.add(start);while(!q.isEmpty()){long at=q.removeFirst();int x=vx(at),y=vy(at),z=vz(at);for(var d:DIR){long n=voxel(x+d[0],y+d[1],z+d[2]);if(v.at(x+d[0],y+d[1],z+d[2])==Block.AIR&&seen.add(n))q.addLast(n);}}return seen.size();}
    private boolean otherFeature(int x,int y,int z){return rooms.owns(x,y,z)||cascades.owns(x,y,z)||bells.owns(x,y,z)||deltas.code(x,y,z)!=RiverCaveDeltas.Block.KEEP;}
    private int aboveNearbyWater(CaveRivers.River river,int x,int z,int floor){int result=floor;for(var d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}}){var c=rivers.column(x+d[0],z+d[1]);if(c==null||c.courseId!=river.id())continue;
        for(int y=c.minY;y<=c.maxY;y++)if(sourceWater(c.at(y)))result=Math.max(result,y+1);}return result;}

    public Block code(int x,int y,int z){Block best=Block.KEEP;long id=Long.MAX_VALUE;for(var b:bodiesNear(x,z)){Block q=b.volume.at(x,y,z);if(q!=Block.KEEP&&b.id<id){best=q;id=b.id;}}return best;}
    public boolean claims(int x,int y,int z){return code(x,y,z)==Block.AIR;}public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public Body bodyAt(int x,int y,int z){Body best=null;for(var b:bodiesNear(x,z))if(b.volume.at(x,y,z)==Block.AIR&&(best==null||b.id<best.id))best=b;return best;}
    public int[] hollowSpans(int x,int z){var near=bodiesNear(x,z);if(near.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;for(var b:near)if(x>=b.minX()&&x<=b.maxX()&&z>=b.minZ()&&z<=b.maxZ()){lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}
        if(lo==Integer.MAX_VALUE)return new int[0];var out=new ArrayList<Integer>();boolean held=false;for(int y=lo;y<=hi+1;y++){boolean now=y<=hi&&claims(x,y,z);if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    public void forEachShielded(int minX,int minZ,Shield shield){var near=bodiesNear(minX,minZ);if(near.isEmpty())return;int lo=near.stream().mapToInt(Body::minY).min().orElse(0),hi=near.stream().mapToInt(Body::maxY).max().orElse(-1);
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=lo;y<=hi;y++)if(owns(x,y,z))shield.at(x,y,z);}
    public List<Body> bodiesNear(int x,int z){ensure(x,z);return byChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("meander tile window exceeds 64");
        for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)index(face,x,z);var out=new HashMap<Long,Body>();for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)for(var b:byOwner.getOrDefault(ownerKey(face,x,z),List.of()))out.put(b.id,b);
        return out.values().stream().sorted(Comparator.comparingLong(Body::id)).toList();}
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();
        for(var r:rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ)){var d=diagnostics.get(r.id());if(d!=null)out.add(d);}out.sort(Comparator.comparingLong(Rejection::courseId));return List.copyOf(out);}
    public Stats stats(){return new Stats(indexed.size(),riversSeen,windowsSeen,candidates,accepted,Map.copyOf(rejected));}

    private boolean transition(CaveRivers.River r,int start,int end,double a0,double a1){boolean q=a0<r.covered()+END_BUFFER||a1>r.length()-END_BUFFER||Double.isFinite(r.sump())&&a0<r.sump()+END_BUFFER;
        for(int i=start;i<=end&&!q;i++)q=r.entrance(r.s(i))<END_BUFFER;return q;}
    private int windowEnd(CaveRivers.River r,int start){int best=-1;double delta=Double.POSITIVE_INFINITY;for(int end=start+2;end<r.vertices();end++){double reach=r.s(end)-r.s(start);if(reach<MIN_REACH)continue;if(reach>MAX_REACH)break;double d=Math.abs(reach-IDEAL_REACH);if(d<delta){delta=d;best=end;}}return best;}
    private Bend bend(CaveRivers.River r,int start,int end){double[] first=world(r,start),last=world(r,end);double signed=0,total=0;for(int i=start+1;i<end;i++){double[] a=world(r,i-1),b=world(r,i),c=world(r,i+1);double ax=b[0]-a[0],az=b[1]-a[1],bx=c[0]-b[0],bz=c[1]-b[1];double turn=Math.atan2(ax*bz-az*bx,ax*bx+az*bz);signed+=turn;total+=Math.abs(turn);}
        double chord=Math.hypot(last[0]-first[0],last[1]-first[1]),reach=r.s(end)-r.s(start),net=Math.abs(signed);return new Bend(chord,reach/Math.max(1e-9,chord),signed,net,total,total<1e-9?0:net/total);}
    Bounds potential(CaveRivers.River r){var ranked=windows(r,false);if(ranked.isEmpty())return null;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        for(int trial=0;trial<Math.min(MAX_FULL_TRIALS,ranked.size());trial++){var w=ranked.get(trial);var axis=axis(r,w);if(axis.isEmpty())continue;int height=height(r,w),pad=(int)Math.ceil(maxSide(axis)+outsideExtra(r,w))+3;
            for(var p:axis){minX=Math.min(minX,p.x-pad);maxX=Math.max(maxX,p.x+pad);minZ=Math.min(minZ,p.z-pad);maxZ=Math.max(maxZ,p.z+pad);minY=Math.min(minY,p.level-2);maxY=Math.max(maxY,p.level+height+2);}}
        return minX==Integer.MAX_VALUE?null:new Bounds(featureId(r),r.id(),minX,maxX,minZ,maxZ,minY,maxY);}
    private boolean discoverable(Body b,int face,int tx,int tz){if(face!=0)return false;int side=model.config.side();for(long chunk:b.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;int bx=(int)Math.floor((x+side*.5)/TILE),bz=(int)Math.floor((z+side*.5)/TILE);if(Math.abs(bx-tx)>OWNER_HALO||Math.abs(bz-tz)>OWNER_HALO)return false;}return true;}
    private boolean losesOverlap(Body b,int face,int tx,int tz){var own=new Bounds(b.id,b.courseId,b.minX(),b.maxX(),b.minZ(),b.maxZ(),b.minY(),b.maxY());for(int z=tz-OWNER_HALO;z<=tz+OWNER_HALO;z++)for(int x=tx-OWNER_HALO;x<=tx+OWNER_HALO;x++)for(var r:rivers.tileRivers(face,x,z)){if(r.id()==b.courseId)continue;var other=potential(r);if(other!=null&&losesToLower(own,other))return true;}return false;}
    static boolean intersects(Bounds a,Bounds b){return a.maxX>=b.minX&&b.maxX>=a.minX&&a.maxZ>=b.minZ&&b.maxZ>=a.minZ&&a.maxY>=b.minY&&b.maxY>=a.minY;}
    static boolean losesToLower(Bounds own,Bounds other){return own.courseId!=other.courseId&&other.id<own.id&&intersects(own,other);}

    private void remember(CaveRivers.River r,Gate gate,int start,int end,Bend bend){rejected.merge(gate,1,Integer::sum);diagnostics.putIfAbsent(r.id(),rejection(r,gate,0,0,0,null,null,
            new Window(start,end,r.s(start),r.s(end),bend==null?new Bend(0,0,0,0,0,0):bend,r.levelAt(r.s(end))-r.levelAt(r.s(start)),0),0,0,0));}
    private Candidate refusal(CaveRivers.River r,Gate gate,int x,int y,int z,Block block,Window w,Lithology.Unit unit,int newAir,int outside,int route){return new Candidate(null,rejection(r,gate,x,y,z,block,unit,w,newAir,outside,route));}
    private Rejection rejection(CaveRivers.River r,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,Window w,int newAir,int outside,int route){return new Rejection(r.id(),gate,x,y,z,block,unit,w==null?0:w.startArc,w==null?0:w.endArc,w==null?0:w.headFall,w==null?0:w.bend.netTurn,w==null?0:w.bend.coherence,newAir,outside,route);}
    private static Rejection bodyRejection(Body b,Gate gate){return new Rejection(b.courseId,gate,b.downstreamX,b.downstreamY,b.downstreamZ,null,null,b.startArc,b.endArc,b.headFall,b.netTurn,b.coherence,b.newAir,b.outsideAir,b.dryRoute.size());}
    private void record(Rejection r){if(r==null)return;diagnostics.put(r.courseId,r);rejected.merge(r.gate,1,Integer::sum);}
    private static int height(CaveRivers.River r,Window w){return(int)Noise.clamp(Math.round(7+w.headFall*.55+Math.log1p(r.discharge())*.55),7,15);}
    private static double outsideExtra(CaveRivers.River r,Window w){return Noise.clamp(3.5+Math.log1p(r.discharge())*.35+w.bend.netTurn*.7,4.5,8.5);}
    private static double maxSide(List<AxisPoint> axis){double q=0;for(var p:axis)q=Math.max(q,p.half);return q;}
    private double halfAt(CaveRivers.River r,double arc){int j=0;while(j<r.vertices()-2&&r.s(j+1)<arc)j++;double t=Noise.clamp((arc-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);return Noise.lerp(r.side(j),r.side(j+1),t);}
    private double[] worldAt(CaveRivers.River r,double arc){int j=0;while(j<r.vertices()-2&&r.s(j+1)<arc)j++;double t=Noise.clamp((arc-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);return rivers.world(r.face(),Noise.lerp(r.x(j),r.x(j+1),t),Noise.lerp(r.z(j),r.z(j+1),t));}
    private double[] tangentAt(CaveRivers.River r,double arc){double[] a=worldAt(r,Math.max(0,arc-1)),b=worldAt(r,Math.min(r.length(),arc+1));double dx=b[0]-a[0],dz=b[1]-a[1],n=Math.max(1e-9,Math.hypot(dx,dz));return new double[]{dx/n,dz/n};}
    private double[] world(CaveRivers.River r,int i){return rivers.world(r.face(),r.x(i),r.z(i));}
    private static boolean sourceWater(CaveRivers.Block b){return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;}
    private static boolean solid(Block b){return b==Block.FLOOR||b==Block.SHELL;}
    private static long featureId(CaveRivers.River r){return Noise.mix(r.id()^0x6D45_414E_4445_52L);}
    private static Body owned(Body b,int tx,int tz){return new Body(b.id,b.courseId,b.discharge,b.startVertex,b.endVertex,b.startArc,b.endArc,b.headFall,b.netTurn,b.totalTurn,b.coherence,b.insideSign,
            b.downstreamX,b.downstreamY,b.downstreamZ,b.upstreamX,b.upstreamY,b.upstreamZ,b.newAir,b.outsideAir,b.axis,b.dryRoute,b.volume,b.chunks,tx,tz);}
    private static List<Body> append(List<Body> old,Body b){if(old==null)return List.of(b);for(var q:old)if(q.id==b.id)return old;var out=new ArrayList<>(old);out.add(b);out.sort(Comparator.comparingLong(Body::id));return List.copyOf(out);}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new HashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunkKey(x,z));return Set.copyOf(out);}
    private static long ownerKey(int face,int x,int z){return((long)face<<42)^((long)x<<21)^(z&0x1fffffL);}private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);}private static int vx(long v){int x=(int)(v>>38);return x>=0x2000000?x-0x4000000:x;}
    private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return z>=0x2000000?z-0x4000000:z;}private static int vy(long v){return(int)(v&0xfff)-2048;}

    private static final class MutableVolume {final int minX,maxX,minZ,maxZ,minY,maxY,nx,nz;final byte[] blocks;final Set<Long> outside=new HashSet<>();int newAir,outsideAir;
        MutableVolume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY){this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;nx=maxX-minX+1;nz=maxZ-minZ+1;blocks=new byte[nx*nz*(maxY-minY+1)];}
        int index(int x,int y,int z){return((y-minY)*nz+z-minZ)*nx+x-minX;}Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;return Block.values()[blocks[index(x,y,z)]&255];}
        void put(int x,int y,int z,Block b){if(x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ&&y>=minY&&y<=maxY)blocks[index(x,y,z)]=(byte)b.ordinal();}
        void open(int x,int y,int z){open(x,y,z,false);}void open(int x,int y,int z,boolean outer){Block old=at(x,y,z);if(old==Block.KEEP||old==Block.SHELL||old==Block.FLOOR)put(x,y,z,Block.AIR);if(outer)outside.add(voxel(x,y,z));}
        int countAir(){int n=0;for(byte b:blocks)if(Block.values()[b&255]==Block.AIR)n++;return n;}
        Volume freeze(){return new Volume(minX,maxX,minZ,maxZ,minY,maxY,blocks.clone());}}
}
