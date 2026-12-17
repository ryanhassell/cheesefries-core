package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Tall calcite columns joining the exact floor and roof of a real dry solver ROOM. The feature adds no hollow: every
 * column cell replaces final {@link SolverCarve#AIR}, both roots meet final native/shell support, and the mineral and
 * drip are read from the same {@link Speleothems}/{@link CaveEnvironment} authority used by ordinary cave dressing.
 * A legacy supported route across the source ROOM remains available as an accessibility diagnostic, but it does not
 * reject a Hall, reserve a corridor, or exclude natural columns. Daylight is measured by the environment but is deliberately not an acceptance
 * gate: a lit tall room is not thereby made chemically or geometrically false. The current finite owner index is
 * deliberately limited to {@link PlanetConfig.Topology#BOUNDED}; other topologies expose no Hall bodies.
 */
public final class HallOfGiants {
    public enum Direction {UP,DOWN}
    public enum Part {BASE,MIDDLE,TIP_MERGE}
    public record Segment(Direction direction,Part part) {}
    /** One feet cell in the legacy bare-room accessibility trace. {@link Hall#route()} is a sorted set of diagnostic
     * tree cells, not a reserved corridor or a polyline. */
    public record RouteStep(int x,int feetY,int z) {}
    public record Column(int x,int floorAirY,int roofAirY,int z) {
        public Column {if(roofAirY<floorAirY)throw new IllegalArgumentException("reversed calcite column");}
        public int height(){return roofAirY-floorAirY+1;}
        /** The exact flat speleothem segment at y, or null outside this column. */
        public Segment segment(int y){if(y<floorAirY||y>roofAirY)return null;int gap=height(),down=(gap+1)/2,up=gap-down;
            if(y>=floorAirY+up){int i=roofAirY-y;return new Segment(Direction.DOWN,part(i,down));}
            int i=y-floorAirY;return new Segment(Direction.UP,part(i,up));}
        private static Part part(int index,int length){return index==0?Part.BASE:index>=length-1?Part.TIP_MERGE:Part.MIDDLE;}
    }
    public record Hall(long id,int sourceSegment,List<Integer> sourceSegments,int system,int stage,double carbonate,double drip,double show,
                       List<Column> columns,List<RouteStep> route,Set<Long> reservedVoxels,
                       int minX,int maxX,int minZ,int maxZ,int minY,int maxY,Set<Long> chunks,int ownerTileX,int ownerTileZ) {
        public Hall {sourceSegments=List.copyOf(sourceSegments);columns=List.copyOf(columns);route=List.copyOf(route);reservedVoxels=Set.copyOf(reservedVoxels);chunks=Set.copyOf(chunks);}
        public Column columnAt(int x,int z){for(var c:columns)if(c.x==x&&c.z==z)return c;return null;}
        public boolean claims(int x,int y,int z){var c=columnAt(x,z);return c!=null&&c.segment(y)!=null;}
        /** Both native roots of every calcite chain. The diagnostic route is deliberately not reserved. */
        public boolean reserved(int x,int y,int z){return reservedVoxels.contains(voxel(x,y,z));}
    }
    public enum Gate {NOT_DRY_ROOM,NO_DRIP,NO_CALCITE_SPAN,BREAKDOWN,NO_ROUTE,TOO_FEW_COLUMNS,LATER_OWNER,OWNER_DISCOVERY,OVERLAP}
    public record Rejection(int segment,Gate gate,int x,int y,int z,int eligibleColumns,int routeSteps) {}
    public record Stats(int ownerTiles,int rooms,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    record Bounds(long id,int segment,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}
    private record RoomGroup(long id,int representative,List<Integer> members,Bounds bounds,int ownerTileX,int ownerTileZ) {
        RoomGroup {members=List.copyOf(members);}
        boolean owns(int segment){return members.contains(segment);}
    }
    private record Candidate(Hall hall,Rejection rejection) {}
    private record Edge(RouteStep a,RouteStep b) {}
    private record RoutePlan(List<RouteStep> steps,List<Edge> edges) {}
    private record Ensured(long key) {}
    private record Node(int x,int y,int z) {}

    /** First span taller than one ordinary formation's calibrated maximum. Ordinary joined columns may still span up
     * to {@link CaveDecorDials#COLUMN_GAP_MAX}; a Hall is distinct through its supported multi-column ensemble. */
    private static final int MIN_GAP=CaveDecorDials.MAX_LEN_BASE+CaveDecorDials.MAX_LEN_SHOW+1;
    private static final int MIN_COLUMNS=3,MAX_COLUMNS=9,MIN_SPACING=4,TILE=1024,OWNER_HALO=1,CONFLICT_HALO=2,MAX_TILES=64;
    private static final long SALT=0x193A110F61A57L;
    private static final int[][] CARD={{1,0},{-1,0},{0,1},{0,-1}};
    private final PlanetModel model;private final CaveSolver solver;private final SolverCarve carve;private final CaveEnvironment environment;
    private final Deposits deposits;private final CaveBreakdown breakdown;private final Map<Long,List<RoomGroup>> groupsByOwner,groupsByChunk;
    private final List<CaveRegistry.System> laterSystems;
    private final Map<Long,List<Hall>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();
    private final Map<Long,Candidate> candidateCache=new ConcurrentHashMap<>();
    private final Map<Long,Boolean> survivorCache=new ConcurrentHashMap<>();
    private final Map<Integer,Rejection> diagnostics=new ConcurrentHashMap<>();private final Set<Long> indexedOwners=ConcurrentHashMap.newKeySet(),indexedGroups=ConcurrentHashMap.newKeySet(),observedOwners=ConcurrentHashMap.newKeySet();
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(4096);
    private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);private int roomsSeen,candidates,accepted;

    public static HallOfGiants of(PlanetModel model){var held=model.derived(HallOfGiants.class);return held!=null?held:model.derive(HallOfGiants.class,new HallOfGiants(model));}
    private HallOfGiants(PlanetModel model){this.model=model;solver=CaveSolver.of(model);carve=SolverCarve.of(model);environment=CaveEnvironment.of(model);deposits=Deposits.of(model);breakdown=CaveBreakdown.of(model);var registry=CaveRegistry.of(model);var later=new ArrayList<CaveRegistry.System>();boolean after=false;for(var type:CaveRegistry.CARVE_ORDER){if(type==CaveRegistry.Type.SOLVER){after=true;continue;}if(after)later.add(registry.system(type));}for(var type:CaveRegistry.BUILD_ORDER)later.add(registry.system(type));laterSystems=List.copyOf(later);
        int[] parent=new int[solver.vertexCount()];for(int i=0;i<parent.length;i++)parent[i]=i;for(int s=0;s<solver.segmentCount();s++)if(solver.type(s)==CaveSolver.Type.ROOM){int a=root(parent,solver.vertexA(s)),b=root(parent,solver.vertexB(s));if(a!=b)parent[b]=a;}
        var members=new HashMap<Integer,List<Integer>>();for(int s=0;s<solver.segmentCount();s++)if(solver.type(s)==CaveSolver.Type.ROOM)members.computeIfAbsent(root(parent,solver.vertexA(s)),k->new ArrayList<>()).add(s);
        var owner=new HashMap<Long,List<RoomGroup>>();for(var entry:members.entrySet()){int representative=entry.getValue().getFirst();double best=Double.NEGATIVE_INFINITY;for(int s:entry.getValue()){var q=solver.segment(s);var e=environment.seg(s);double roomHeight=1.4*(1+SolverCarve.AMP)*Math.max(q.hh0(),q.hh1());double rank=roomHeight*(.1+e.carbonate())*(.1+e.drip())*(.25+e.show());if(rank>best||rank==best&&s<representative){best=rank;representative=s;}}
            Bounds bounds=groupBounds(entry.getKey(),entry.getValue(),representative);var q=solver.segment(representative);int x=(int)Math.floor((q.x0()+q.x1())*.5),z=(int)Math.floor((q.z0()+q.z1())*.5),tx=ownerTile(x),tz=ownerTile(z);var group=new RoomGroup(bounds.id,representative,entry.getValue(),bounds,tx,tz);owner.computeIfAbsent(ownerKey(0,tx,tz),k->new ArrayList<>()).add(group);}
        var frozen=new HashMap<Long,List<RoomGroup>>();var chunks=new HashMap<Long,List<RoomGroup>>();for(var e:owner.entrySet()){var sorted=new ArrayList<>(e.getValue());sorted.sort((a,b)->Long.compareUnsigned(a.id,b.id));frozen.put(e.getKey(),List.copyOf(sorted));for(var group:sorted){var envelope=authorityEnvelope(group.bounds);for(long chunk:chunks(envelope.minX,envelope.maxX,envelope.minZ,envelope.maxZ))chunks.computeIfAbsent(chunk,k->new ArrayList<>()).add(group);}}groupsByOwner=Map.copyOf(frozen);var frozenChunks=new HashMap<Long,List<RoomGroup>>();for(var e:chunks.entrySet()){var sorted=new ArrayList<>(e.getValue());sorted.sort((a,b)->Long.compareUnsigned(a.id,b.id));frozenChunks.put(e.getKey(),List.copyOf(sorted));}groupsByChunk=Map.copyOf(frozenChunks);}

    private void ensure(int worldX,int worldZ){long query=chunkKey(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(query)&(ensured.length()-1));var held=ensured.get(slot);if(held!=null&&held.key==query)return;
        synchronized(this){held=ensured.get(slot);if(held!=null&&held.key==query)return;if(model.config.topology()==PlanetConfig.Topology.BOUNDED)for(var group:groupsByChunk.getOrDefault(query,List.of()))indexGroup(group);ensured.set(slot,new Ensured(query));}}
    private synchronized void index(int face,int tx,int tz){if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);if(face!=0||tx<0||tz<0||tx>=tiles||tz>=tiles)return;
        long owner=ownerKey(face,tx,tz);if(!indexedOwners.add(owner))return;for(var group:groupsByOwner.getOrDefault(owner,List.of()))indexGroup(group);}
    private void indexGroup(RoomGroup group){if(indexedGroups.contains(group.id))return;boolean completed=false;try{observedOwners.add(ownerKey(0,group.ownerTileX,group.ownerTileZ));int segment=group.representative;roomsSeen++;var result=candidateOf(group);if(result.hall==null){record(result.rejection);completed=true;return;}var hall=result.hall;
        if(!discoverable(hall,group.ownerTileX,group.ownerTileZ)){record(reject(segment,Gate.OWNER_DISCOVERY,hall.minX,hall.minY,hall.minZ,hall.columns.size(),hall.route.size()));completed=true;return;}
        if(losesOverlap(group,hall)){record(reject(segment,Gate.OVERLAP,hall.minX,hall.minY,hall.minZ,hall.columns.size(),hall.route.size()));completed=true;return;}
        long owner=ownerKey(0,group.ownerTileX,group.ownerTileZ);byOwner.compute(owner,(k,old)->append(old,hall));for(long chunk:hall.chunks)byChunk.compute(chunk,(k,old)->append(old,hall));accepted++;completed=true;}finally{if(completed)indexedGroups.add(group.id);}}

    private Candidate candidateOf(RoomGroup group){var held=candidateCache.get(group.id);if(held!=null)return held;var made=candidate(group);var prior=candidateCache.putIfAbsent(group.id,made);return prior==null?made:prior;}

    private Candidate candidate(RoomGroup group){int segment=group.representative;var room=solver.segment(segment);int cx=(int)Math.floor((room.x0()+room.x1())*.5),cz=(int)Math.floor((room.z0()+room.z1())*.5);var bounds=group.bounds;
        for(int member:group.members)if(solver.water(member)!=CaveSolver.Water.AIR)return failure(segment,Gate.NOT_DRY_ROOM,cx,(int)Math.floor((room.y0()+room.y1())*.5),cz,0,0);
        boolean supplied=false;for(int member:group.members){var e=environment.seg(member);supplied|=e.drip()>0&&e.carbonate()>0;}if(!supplied)return failure(segment,Gate.NO_DRIP,cx,(int)Math.floor((room.y0()+room.y1())*.5),cz,0,0);
        var falls=breakdown.near(bounds.minX,bounds.minZ,bounds.maxX,bounds.maxZ).stream().filter(f->group.members.stream().anyMatch(f::owns)).toList();
        var source=new Source();var eligible=new ArrayList<Column>();for(int z=bounds.minZ;z<=bounds.maxZ;z++)for(int x=bounds.minX;x<=bounds.maxX;x++)eligibleSpans(source,group,falls,x,z,eligible);
        if(eligible.isEmpty())return failure(segment,Gate.NO_CALCITE_SPAN,cx,bounds.minY,cz,0,0);
        // Keep one real final-AIR component. This is voxel connectivity, not a walking/headroom requirement: a one-block
        // crack can connect the chamber, while columns in an analytically grouped but physically separate void cannot be
        // presented as one formation.
        eligible=connectedColumns(source,group,eligible);candidates++;
        var plan=route(source,group,falls);var route=plan.steps;var reserved=new LinkedHashSet<Long>();
        eligible.sort(Comparator.comparingInt(Column::height).reversed().thenComparingLong(c->Noise.mix(SALT^((long)c.x<<32)^(c.z&0xffffffffL))));
        var chosen=new ArrayList<Column>();for(var c:eligible){boolean close=false;for(var held:chosen)if(sq(c.x-held.x)+sq(c.z-held.z)<MIN_SPACING*MIN_SPACING){close=true;break;}if(!close)chosen.add(c);if(chosen.size()==MAX_COLUMNS)break;}
        if(chosen.size()<MIN_COLUMNS)return failure(segment,Gate.TOO_FEW_COLUMNS,cx,bounds.minY,cz,eligible.size(),route.size());int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        // Dressing runs before terminal Hall placement. Retain both native support blocks as well as the AIR chain, or
        // an otherwise legal decoration can turn one support non-solid and make the adapter silently omit that chain.
        for(var c:chosen){reserved.add(voxel(c.x,c.floorAirY-1,c.z));reserved.add(voxel(c.x,c.roofAirY+1,c.z));}
        var laterOwners=new LaterOwners();int[] conflict=laterConflict(laterOwners,chosen);if(conflict!=null)return failure(segment,Gate.LATER_OWNER,conflict[0],conflict[1],conflict[2],chosen.size(),route.size());
        for(var c:chosen){minX=Math.min(minX,c.x);maxX=Math.max(maxX,c.x);minZ=Math.min(minZ,c.z);maxZ=Math.max(maxZ,c.z);minY=Math.min(minY,c.floorAirY);maxY=Math.max(maxY,c.roofAirY);}for(long v:reserved){minX=Math.min(minX,vx(v));maxX=Math.max(maxX,vx(v));minZ=Math.min(minZ,vz(v));maxZ=Math.max(maxZ,vz(v));minY=Math.min(minY,vy(v));maxY=Math.max(maxY,vy(v));}
        var contributors=new LinkedHashSet<Integer>();for(var column:chosen)for(int y=column.floorAirY;y<=column.roofAirY;y++)contributors.add(source.owner(column.x,y,column.z));
        double carbonate=Double.POSITIVE_INFINITY,drip=Double.POSITIVE_INFINITY,show=0;for(int member:contributors){var e=environment.seg(member);carbonate=Math.min(carbonate,e.carbonate());drip=Math.min(drip,e.drip());show=Math.max(show,e.show());}
        var chunks=chunks(minX,maxX,minZ,maxZ);var hall=new Hall(group.id,segment,group.members,room.system(),room.stage(),carbonate,drip,show,chosen,route,Set.copyOf(reserved),minX,maxX,minZ,maxZ,minY,maxY,chunks,group.ownerTileX,group.ownerTileZ);return new Candidate(hall,null);}

    /** The whole ensemble is accepted only when every placed chain and both native roots survive all modeled post-SOLVER
     * cave owners. BUILD systems are included conservatively even where a biome gate may skip them. */
    private int[] laterConflict(LaterOwners owners,List<Column> columns){for(var c:columns)for(int y=c.floorAirY-1;y<=c.roofAirY+1;y++)if(owners.owns(c.x,y,c.z))return new int[]{c.x,y,c.z};return null;}

    private void eligibleSpans(Source source,RoomGroup group,List<CaveBreakdown.Body> falls,int x,int z,List<Column> out){var volume=source.volume(x,z);if(volume==null)return;int y=volume.yLo;while(y<=volume.yHi){while(y<=volume.yHi&&volume.code(x,y,z)!=SolverCarve.AIR)y++;if(y>volume.yHi)break;int lo=y;while(y<=volume.yHi&&volume.code(x,y,z)==SolverCarve.AIR)y++;int hi=y-1;if(hi-lo+1<MIN_GAP)continue;
            boolean owned=true,entrance=false;for(int q=lo;q<=hi;q++){int owner=source.owner(x,q,z);var e=owner<0?null:environment.seg(owner);owned&=owner>=0&&group.owns(owner)&&solver.water(owner)==CaveSolver.Water.AIR&&e.drip()>0&&e.carbonate()>0&&carve.segmentHollowAt(owner,x,q,z);entrance|=volume.entrance(x,q,z);}if(!owned||entrance||!columnSupport(volume.code(x,lo-1,z))||!columnSupport(volume.code(x,hi+1,z)))continue;
            boolean disturbed=false;for(var fall:falls)if(fall.boundsContain(x,z)&&(breakdown.rubbleHeight(fall,x,z,hi-lo+1)>0||breakdown.scarDepth(fall,x,z,hi-lo+1)>0)){disturbed=true;break;}if(disturbed)continue;
            int ground=volume.ground(x,z);var profile=model.lithology.profile(x,z);var family=Speleothems.at(profile,source.ores(x,z),x,z,hi+1,Math.min(ground,hi+1+CaveDecorDials.SOURCE_REACH));if(family==Speleothems.Family.CALCITE)out.add(new Column(x,lo,hi,z));}}

    /** Eligible roof-to-floor spans in the largest exact six-face source-AIR component. */
    private ArrayList<Column> connectedColumns(Source source,RoomGroup group,List<Column> eligible){var targets=new HashMap<Long,Column>();for(var c:eligible)for(int y=c.floorAirY;y<=c.roofAirY;y++)targets.put(voxel(c.x,y,c.z),c);
        var visited=new HashSet<Long>();Set<Column> best=Set.of();var bounds=group.bounds;
        for(var seed:eligible){long seedKey=voxel(seed.x,seed.floorAirY,seed.z);if(visited.contains(seedKey))continue;var found=new LinkedHashSet<Column>();var queue=new ArrayDeque<Node>();queue.add(new Node(seed.x,seed.floorAirY,seed.z));visited.add(seedKey);
            while(!queue.isEmpty()){var at=queue.removeFirst();var column=targets.get(voxel(at.x,at.y,at.z));if(column!=null)found.add(column);for(var d:new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}){int x=at.x+d[0],y=at.y+d[1],z=at.z+d[2];if(x<bounds.minX||x>bounds.maxX||y<bounds.minY||y>bounds.maxY||z<bounds.minZ||z>bounds.maxZ)continue;long key=voxel(x,y,z);if(visited.contains(key)||!groupAir(source,group,x,y,z))continue;visited.add(key);queue.addLast(new Node(x,y,z));}}
            if(found.size()>best.size())best=Set.copyOf(found);
        }
        var out=new ArrayList<Column>();for(var c:eligible)if(best.contains(c))out.add(c);return out;}
    private boolean groupAir(Source source,RoomGroup group,int x,int y,int z){if(source.code(x,y,z)!=SolverCarve.AIR)return false;int owner=source.owner(x,y,z);return owner>=0&&group.owns(owner)&&solver.water(owner)==CaveSolver.Water.AIR&&carve.segmentHollowAt(owner,x,y,z);}

    /** Legacy accessibility diagnostic through the bare ROOM, never an occurrence or column-placement gate. */
    private RoutePlan route(Source source,RoomGroup group,List<CaveBreakdown.Body> falls){var bounds=group.bounds;var nodes=new HashMap<Long,Integer>();for(int z=bounds.minZ;z<=bounds.maxZ;z++)for(int x=bounds.minX;x<=bounds.maxX;x++){var volume=source.volume(x,z);if(volume==null)continue;int best=Integer.MIN_VALUE;double error=Double.POSITIVE_INFINITY;
            for(int y=Math.max(bounds.minY,volume.yLo+1);y<=Math.min(bounds.maxY-1,volume.yHi-1);y++)if(walkable(source,group,x,y,z)&&breakdownClear(source,falls,x,y,z)){double e=axisError(group,x,y,z);if(e<error){error=e;best=y;}}if(best!=Integer.MIN_VALUE)nodes.put(columnKey(x,z),best);}
        if(nodes.size()<2)return new RoutePlan(List.of(),List.of());var degree=new HashMap<Integer,Integer>();for(int member:group.members){degree.merge(solver.vertexA(member),1,Integer::sum);degree.merge(solver.vertexB(member),1,Integer::sum);}int junction=degree.entrySet().stream().max(Comparator.<Map.Entry<Integer,Integer>>comparingInt(Map.Entry::getValue).thenComparingInt(e->-e.getKey())).orElseThrow().getKey();
        long start=nearest(nodes,solver.vx(junction),solver.vz(junction));var goals=new LinkedHashSet<Long>();for(int vertex:degree.keySet()){long goal=nearest(nodes,solver.vx(vertex),solver.vz(vertex));int gx=(int)(goal>>32),gz=(int)goal;double reach=solver.halfWidth(vertex)+2;if(sq(gx+.5-solver.vx(vertex))+sq(gz+.5-solver.vz(vertex))>reach*reach)return new RoutePlan(List.of(),List.of());goals.add(goal);}goals.remove(start);if(goals.isEmpty())return new RoutePlan(List.of(),List.of());
        var queue=new ArrayDeque<Long>();var previous=new HashMap<Long,Long>();queue.add(start);previous.put(start,Long.MIN_VALUE);while(!queue.isEmpty()){long at=queue.removeFirst();int x=(int)(at>>32),z=(int)at,y=nodes.get(at);for(var d:CARD){long next=columnKey(x+d[0],z+d[1]);Integer ny=nodes.get(next);if(ny==null||Math.abs(ny-y)>1||previous.containsKey(next)||!swept(source,x,y,z,x+d[0],ny,z+d[1]))continue;previous.put(next,at);queue.addLast(next);}}
        for(long goal:goals)if(!previous.containsKey(goal))return new RoutePlan(List.of(),List.of());var retained=new LinkedHashSet<Long>();var edgeKeys=new LinkedHashSet<String>();var edges=new ArrayList<Edge>();for(long goal:goals)for(long at=goal;at!=Long.MIN_VALUE;at=previous.get(at)){retained.add(at);long prior=previous.get(at);if(prior!=Long.MIN_VALUE){long lo=Long.compareUnsigned(at,prior)<0?at:prior,hi=lo==at?prior:at;String key=Long.toUnsignedString(lo)+":"+Long.toUnsignedString(hi);if(edgeKeys.add(key))edges.add(new Edge(step(at,nodes),step(prior,nodes)));}}
        var steps=retained.stream().map(k->step(k,nodes)).sorted(Comparator.comparingInt(RouteStep::x).thenComparingInt(RouteStep::z).thenComparingInt(RouteStep::feetY)).toList();return new RoutePlan(steps,List.copyOf(edges));}
    private boolean breakdownClear(Source source,List<CaveBreakdown.Body> falls,int x,int feetY,int z){if(falls.isEmpty())return true;var v=source.volume(x,z);int lo=feetY,hi=feetY;while(lo>v.yLo&&v.code(x,lo-1,z)==SolverCarve.AIR)lo--;while(hi<v.yHi&&v.code(x,hi+1,z)==SolverCarve.AIR)hi++;for(var fall:falls)if(fall.boundsContain(x,z)&&feetY<lo+breakdown.rubbleHeight(fall,x,z,hi-lo+1))return false;return true;}
    private static RouteStep step(long key,Map<Long,Integer> nodes){return new RouteStep((int)(key>>32),nodes.get(key),(int)key);}
    private boolean walkable(Source source,RoomGroup group,int x,int y,int z){int a=source.owner(x,y,z),b=source.owner(x,y+1,z);return source.code(x,y,z)==SolverCarve.AIR&&source.code(x,y+1,z)==SolverCarve.AIR&&walkSupport(source.code(x,y-1,z))
            &&group.owns(a)&&group.owns(b)&&solver.water(a)==CaveSolver.Water.AIR&&solver.water(b)==CaveSolver.Water.AIR&&carve.segmentHollowAt(a,x,y,z)&&carve.segmentHollowAt(b,x,y+1,z);}
    private boolean swept(Source source,int x,int y,int z,int nx,int ny,int nz){if(y==ny)return true;return y<ny?source.code(x,y+2,z)==SolverCarve.AIR:source.code(nx,ny+2,nz)==SolverCarve.AIR;}
    private static long nearest(Map<Long,Integer> nodes,double x,double z){long best=0;double distance=Double.POSITIVE_INFINITY;for(var e:nodes.entrySet()){int bx=(int)(e.getKey()>>32),bz=(int)(long)e.getKey();double d=sq(bx+.5-x)+sq(bz+.5-z);if(d<distance){distance=d;best=e.getKey();}}return best;}
    private double axisError(RoomGroup group,int x,int y,int z){double best=Double.POSITIVE_INFINITY;for(int member:group.members){var s=solver.segment(member);double dx=s.x1()-s.x0(),dz=s.z1()-s.z0(),l2=dx*dx+dz*dz,q=l2<1e-9?0:Noise.clamp(((x+.5-s.x0())*dx+(z+.5-s.z0())*dz)/l2,0,1);double px=Noise.lerp(s.x0(),s.x1(),q),pz=Noise.lerp(s.z0(),s.z1(),q),py=Noise.lerp(s.y0(),s.y1(),q);best=Math.min(best,Math.hypot(Math.hypot(x+.5-px,z+.5-pz),y+.5-py));}return best;}
    private Bounds groupBounds(int component,List<Integer> members,int representative){int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        for(int segment:members){var s=solver.segment(segment);double pad=Math.max(s.hw0(),s.hw1())*(1+SolverCarve.AMP)+3,vertical=Math.max(s.hh0(),s.hh1())*(1+SolverCarve.AMP)+3;
            minX=Math.min(minX,(int)Math.floor(Math.min(s.x0(),s.x1())-pad));maxX=Math.max(maxX,(int)Math.ceil(Math.max(s.x0(),s.x1())+pad));minZ=Math.min(minZ,(int)Math.floor(Math.min(s.z0(),s.z1())-pad));maxZ=Math.max(maxZ,(int)Math.ceil(Math.max(s.z0(),s.z1())+pad));
            minY=Math.min(minY,(int)Math.floor(Math.min(s.y0(),s.y1())-vertical));maxY=Math.max(maxY,(int)Math.ceil(Math.max(s.y0(),s.y1())+vertical));}
        return new Bounds(Noise.mix(model.seed^SALT^component),representative,minX,maxX,minZ,maxZ,minY,maxY);}
    /** Resolve only conflicts between physically accepted candidates; invalid raw room envelopes have no authority. */
    private boolean losesOverlap(RoomGroup at,Hall hall){return !survives(at,hall);}
    /** Deterministic unsigned-id greedy selection; recursively ignored losers cannot suppress another Hall. */
    private boolean survives(RoomGroup at,Hall hall){var held=survivorCache.get(at.id);if(held!=null)return held;for(int dz=-CONFLICT_HALO;dz<=CONFLICT_HALO;dz++)for(int dx=-CONFLICT_HALO;dx<=CONFLICT_HALO;dx++)for(var q:groupsByOwner.getOrDefault(ownerKey(0,at.ownerTileX+dx,at.ownerTileZ+dz),List.of())){
        if(q.id==at.id||Long.compareUnsigned(q.id,at.id)>=0||!intersects(authorityEnvelope(at.bounds),authorityEnvelope(q.bounds)))continue;var other=candidateOf(q).hall;if(other!=null&&authorityIntersects(hall,other)&&survives(q,other)){survivorCache.putIfAbsent(at.id,false);return false;}}survivorCache.putIfAbsent(at.id,true);return true;}
    static boolean authorityIntersects(Hall a,Hall b){if(a.maxX<b.minX||b.maxX<a.minX||a.maxZ<b.minZ||b.maxZ<a.minZ||a.maxY<b.minY||b.maxY<a.minY)return false;
        Hall small=authoritySize(a)<=authoritySize(b)?a:b,large=small==a?b:a;for(long v:small.reservedVoxels)if(large.reserved(vx(v),vy(v),vz(v))||large.claims(vx(v),vy(v),vz(v)))return true;for(var c:small.columns)for(int y=c.floorAirY;y<=c.roofAirY;y++)if(large.reserved(c.x,y,c.z)||large.claims(c.x,y,c.z))return true;return false;}
    private static long authoritySize(Hall h){long size=h.reservedVoxels.size();for(var c:h.columns)size+=c.height();return size;}
    static boolean intersects(Bounds a,Bounds b){return a.maxX>=b.minX&&b.maxX>=a.minX&&a.maxZ>=b.minZ&&b.maxZ>=a.minZ&&a.maxY>=b.minY&&b.maxY>=a.minY;}
    private static Bounds authorityEnvelope(Bounds b){return new Bounds(b.id,b.segment,b.minX-1,b.maxX+1,b.minZ-1,b.maxZ+1,b.minY,b.maxY);}

    public Segment segment(int x,int y,int z){var column=columnAt(x,z);return column==null?null:column.segment(y);}
    public Column columnAt(int x,int z){Hall best=null;Column found=null;for(var h:bodiesNear(x,z)){var c=h.columnAt(x,z);if(c!=null&&(best==null||Long.compareUnsigned(h.id,best.id)<0)){best=h;found=c;}}return found;}
    public boolean claims(int x,int y,int z){return segment(x,y,z)!=null;}
    public boolean reserved(int x,int y,int z){for(var h:bodiesNear(x,z))if(h.reserved(x,y,z))return true;return false;}
    public Hall bodyAt(int x,int y,int z){Hall best=null;for(var h:bodiesNear(x,z))if((h.claims(x,y,z)||h.reserved(x,y,z))&&(best==null||Long.compareUnsigned(h.id,best.id)<0))best=h;return best;}
    public List<Hall> bodiesNear(int x,int z){ensure(x,z);return byChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    public List<Hall> nearChunk(int minX,int minZ){if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");return bodiesNear(minX,minZ);}
    public List<Hall> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("Hall tile window exceeds 64");for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)index(face,x,z);
        var out=new HashMap<Long,Hall>();for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)for(var h:byOwner.getOrDefault(ownerKey(face,x,z),List.of()))out.put(h.id,h);return out.values().stream().sorted((a,b)->Long.compareUnsigned(a.id,b.id)).toList();}
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();for(var d:diagnostics.values()){var s=solver.segment(d.segment);int x=(int)Math.floor((s.x0()+s.x1())*.5),z=(int)Math.floor((s.z0()+s.z1())*.5),tx=ownerTile(x),tz=ownerTile(z);if(tx>=minTileX&&tx<=maxTileX&&tz>=minTileZ&&tz<=maxTileZ)out.add(d);}out.sort(Comparator.comparingInt(Rejection::segment));return List.copyOf(out);}
    public synchronized Stats stats(){return new Stats(observedOwners.size(),roomsSeen,candidates,accepted,Map.copyOf(rejected));}

    private final class Source {private final Map<Long,SolverCarve.Volume> volumes=new HashMap<>();private final Set<Long> empty=new HashSet<>();private final Map<Long,CaveEnvironment.Context> contexts=new HashMap<>();private final Map<Long,List<Deposit>> ores=new HashMap<>();
        SolverCarve.Volume volume(int x,int z){long key=chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16));if(empty.contains(key))return null;var held=volumes.get(key);if(held==null){int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;held=carve.volume(minX,minZ);if(held==null){empty.add(key);return null;}volumes.put(key,held);}return held;}
        byte code(int x,int y,int z){var v=volume(x,z);return v==null?SolverCarve.KEEP:v.code(x,y,z);}
        int owner(int x,int y,int z){long key=chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16));var c=contexts.get(key);if(c==null){c=environment.context(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);contexts.put(key,c);}return c.owner(x,y,z);}
        List<Deposit> ores(int x,int z){long key=chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16));var list=ores.get(key);if(list==null){int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;list=deposits.near(minX,minZ,minX+15,minZ+15);ores.put(key,list);}return list;}}
    private final class LaterOwners {private final Map<Long,List<CaveRegistry.System>> touching=new HashMap<>();boolean owns(int x,int y,int z){long key=chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16));var systems=touching.get(key);if(systems==null){int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;var found=new ArrayList<CaveRegistry.System>();for(var system:laterSystems)if(system.touches(minX,minZ))found.add(system);systems=List.copyOf(found);touching.put(key,systems);}for(var system:systems)if(system.owns(x,y,z))return true;return false;}}

    private Candidate failure(int segment,Gate gate,int x,int y,int z,int columns,int route){return new Candidate(null,reject(segment,gate,x,y,z,columns,route));}
    private static Rejection reject(int segment,Gate gate,int x,int y,int z,int columns,int route){return new Rejection(segment,gate,x,y,z,columns,route);}
    private synchronized void record(Rejection rejection){diagnostics.putIfAbsent(rejection.segment,rejection);rejected.merge(rejection.gate,1,Integer::sum);}
    private int ownerTile(int world){return(int)Math.floor((world+model.config.side()*.5)/TILE);}
    private boolean discoverable(Hall h,int tx,int tz){for(long chunk:h.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;if(Math.abs(ownerTile(x)-tx)>OWNER_HALO||Math.abs(ownerTile(z)-tz)>OWNER_HALO)return false;}return true;}
    private static boolean columnSupport(byte code){return code==SolverCarve.KEEP||code==SolverCarve.ROCK;}
    private static boolean walkSupport(byte code){return code==SolverCarve.KEEP||code==SolverCarve.ROCK||code==SolverCarve.RIM;}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new LinkedHashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunkKey(x,z));return Set.copyOf(out);}
    private static List<Hall> append(List<Hall> old,Hall hall){if(old==null)return List.of(hall);for(var h:old)if(h.id==hall.id)return old;var out=new ArrayList<>(old);out.add(hall);out.sort((a,b)->Long.compareUnsigned(a.id,b.id));return List.copyOf(out);}
    private static int root(int[] parent,int value){int r=value;while(parent[r]!=r)r=parent[r];while(parent[value]!=value){int next=parent[value];parent[value]=r;value=next;}return r;}
    private static double sq(double x){return x*x;}private static long ownerKey(int face,int x,int z){return((long)face<<42)^((long)x<<21)^(z&0x1fffffL);}
    private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);}
    private static int vx(long v){int x=(int)(v>>38);return x>=0x2000000?x-0x4000000:x;}private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return z>=0x2000000?z-0x4000000:z;}private static int vy(long v){return(int)(v&0xfff)-2048;}
}
