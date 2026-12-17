package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The approved Lost World: a real dry logical ROOM whose thin, faulted and jointed roof has failed through warm wet forest ground.
 * The opening is the whole cardinally connected weak-roof patch; there is no independent aperture noise or occurrence
 * roll. Removed rock supplies {@link #BULKING} voxels of supported rubble while its one-block surface substrate is
 * conserved 1:1 (a dimensionless block-volume proxy for voids between broken rock, not a mass unit). A two-high swept route tree to every ROOM arm is kept
 * out of the rubble, and forest floors reserve their clear trunk volume under the actual sky opening.
 */
public final class LostWorlds {
    public static final double BULKING=1.20;
    private static final int MIN_CLEARANCE=4,TREE_CLEARANCE=7,TREE_RADIUS=2,TILE=1024,MAX_TILES=64;
    private static final int[][] CARD={{1,0},{-1,0},{0,1},{0,-1}};
    private static final long SALT=0x1941057A0B1DL;

    public enum Block {KEEP,AIR,RUBBLE,FOREST_FLOOR}
    public enum SourceKind {ROCK,SOIL}
    public enum Gate {NOT_DRY_ROOM,NO_WARM_FOREST,NO_ROUTE_NODES,NO_ROUTE_ENDPOINT,NO_ROUTE_COMPONENT,NO_ROUTE_MASS,NO_ROUTE_FINAL,NO_WEAK_ROOF,NO_OPEN_PATCH,NO_RUBBLE_CAPACITY,NO_FOREST_FLOOR,SOURCE_WATER,OTHER_OWNER,OVERLAP}
    public record Voxel(int x,int y,int z) {}
    public record Cell(int x,int y,int z,Block block) {}
    /** Exact displaced source voxel. SOIL has no lithology unit; ROCK retains its protolith and contact-marble state. */
    public record RemovedSource(int x,int y,int z,SourceKind kind,Lithology.Unit unit,boolean marble) {public RemovedSource {if(kind==SourceKind.ROCK&&unit==null||kind==SourceKind.SOIL&&unit!=null)throw new IllegalArgumentException("source kind/unit mismatch");}}
    public record RouteStep(int x,int feetY,int z) {}
    public record OpeningColumn(int x,int roomRoofY,int surfaceY,int z) {}
    public record ForestFloor(int x,int y,int z) {}
    public record Rejection(int sourceSegment,Gate gate,int x,int y,int z,int amount,String detail) {}
    public record Stats(int groups,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    /** Explicit structural cause used by the opening. The span/cover stress is the same dimensionless relation used by
     * {@link CaveBreakdown}; a roof fails only where its faulted-joint demand exceeds the column's modeled resistance. */
    /** The district joint intensity (0 to 1) below which a faulted roof is not taken as structurally weak. */
    public static final double WEAK_JOINT=.55;
    public static boolean structurallyWeak(double resistance,double jointIntensity,boolean faulted,int cover,double halfWidth){if(!faulted||jointIntensity<WEAK_JOINT||cover<SolverCarve.ROOF||cover>SolverCarve.SKYLIGHT_REACH||cover>halfWidth)return false;double stress=halfWidth/(halfWidth+cover*.35);return jointIntensity*stress>resistance;}
    /** Displaced-volume proxy: intact rock expands by void-bearing bulking; the thin surface substrate is conserved 1:1. */
    public static int rubbleVolume(int rockBlocks,int surfaceBlocks){if(rockBlocks<0||surfaceBlocks<0)throw new IllegalArgumentException("negative source volume");return(int)Math.ceil(rockBlocks*BULKING)+surfaceBlocks;}

    public static final class Body {
        public final long id;public final int sourceSegment,system,stage;public final List<Integer> sourceSegments;
        public final List<RouteStep> route;public final List<OpeningColumn> opening;public final List<ForestFloor> forest;
        public final int removedRoofBlocks,removedRockBlocks,removedSurfaceBlocks,marbleRoofBlocks,rubbleBlocks,talusBlocks;public final Map<Lithology.Unit,Integer> removedUnits;public final List<RemovedSource> removedSources;
        public final double temperature,moisture,resistance,jointIntensity;
        public final int minX,maxX,minY,maxY,minZ,maxZ;public final Set<Long> chunks;public final Set<Voxel> foundations;
        private final Map<Voxel,Block> cells;private final List<Cell> authoredCells;private final Set<Voxel> reserved;
        Body(long id,int sourceSegment,int system,int stage,List<Integer> sourceSegments,List<RouteStep> route,
             List<OpeningColumn> opening,List<ForestFloor> forest,int removedRoofBlocks,int rubbleBlocks,int talusBlocks,
             int removedRockBlocks,int removedSurfaceBlocks,int marbleRoofBlocks,Map<Lithology.Unit,Integer> removedUnits,List<RemovedSource> removedSources,
             double temperature,double moisture,double resistance,double jointIntensity,
             int minX,int maxX,int minY,int maxY,int minZ,int maxZ,Map<Voxel,Block> cells,Set<Voxel> reserved,Set<Voxel> foundations) {
            this.id=id;this.sourceSegment=sourceSegment;this.system=system;this.stage=stage;this.sourceSegments=List.copyOf(sourceSegments);
            this.route=List.copyOf(route);this.opening=List.copyOf(opening);this.forest=List.copyOf(forest);
            this.removedRoofBlocks=removedRoofBlocks;this.removedRockBlocks=removedRockBlocks;this.removedSurfaceBlocks=removedSurfaceBlocks;
            this.marbleRoofBlocks=marbleRoofBlocks;this.removedUnits=Map.copyOf(removedUnits);this.removedSources=List.copyOf(removedSources);this.rubbleBlocks=rubbleBlocks;this.talusBlocks=talusBlocks;this.temperature=temperature;this.moisture=moisture;
            this.resistance=resistance;this.jointIntensity=jointIntensity;this.minX=minX;this.maxX=maxX;this.minY=minY;this.maxY=maxY;
            this.minZ=minZ;this.maxZ=maxZ;this.cells=Map.copyOf(cells);this.authoredCells=cells.entrySet().stream().map(e->new Cell(e.getKey().x,e.getKey().y,e.getKey().z,e.getValue())).sorted(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z).thenComparingInt(Cell::y)).toList();this.reserved=Set.copyOf(reserved);this.foundations=Set.copyOf(foundations);
            this.chunks=chunks(minX,maxX,minZ,maxZ);
        }
        public Block code(int x,int y,int z){return cells.getOrDefault(new Voxel(x,y,z),Block.KEEP);}
        public boolean claims(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
        public boolean reserved(int x,int y,int z){return reserved.contains(new Voxel(x,y,z));}
        public boolean onRoute(int x,int feetY,int z){return route.contains(new RouteStep(x,feetY,z));}
        public boolean bounds(int x,int y,int z){return x>=minX&&x<=maxX&&y>=minY&&y<=maxY&&z>=minZ&&z<=maxZ;}
        /** Immutable authored cells for block adapters; support/reservation cells remain available through {@link #reserved(int,int,int)}. */
        public List<Cell> cells(){return authoredCells;}
    }

    private record Group(long id,int representative,List<Integer> members,int minX,int maxX,int minY,int maxY,int minZ,int maxZ,
                         int ownerTileX,int ownerTileZ) {
        boolean owns(int segment){return java.util.Collections.binarySearch(members,segment)>=0;}
    }
    private record Span(int lo,int hi,int owner) {}
    private record Node(int x,int y,int hi,int z,int baseY) {int fill(){return y-baseY;}}
    private record Edge(RouteStep a,RouteStep b) {}
    private record RoutePlan(List<RouteStep> steps,List<Edge> edges,Set<Voxel> reserved,Set<Voxel> fill,Set<Voxel> foundations,
                             Gate failure,int x,int y,int z,int amount,String detail) {}
    private record RouteFault(Voxel voxel,String detail) {}
    private record Search(Voxel key,int fill,int steps) {}
    private record Roof(Node node,int ground,double halfWidth,double resistance,double joints,boolean faulted,Ecoregions.Zone zone,double temperature,double moisture) {}
    private record RubbleCell(Node node,int layer,int distance) {}
    private record Candidate(Body body,Rejection rejection) {}
    private record Ensured(long key) {}

    private final PlanetModel model;private final CaveSolver solver;private final SolverCarve carve;private final CaveEnvironment environment;private final Deposits deposits;
    private final List<CaveRegistry.System> otherSystems;private final List<Group> groups;private final Map<Long,List<Group>> groupsByOwner,groupsByChunk;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();
    private final Map<Long,Candidate> candidateCache=new ConcurrentHashMap<>();private final Map<Long,Boolean> survivorCache=new ConcurrentHashMap<>();
    private final Map<Integer,Rejection> diagnostics=new ConcurrentHashMap<>();private final Set<Long> indexedGroups=ConcurrentHashMap.newKeySet(),indexedOwners=ConcurrentHashMap.newKeySet(),observedOwners=ConcurrentHashMap.newKeySet();
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(4096);
    private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);private int groupsSeen,candidates,accepted;

    public static LostWorlds of(PlanetModel model){var held=model.derived(LostWorlds.class);return held!=null?held:model.derive(LostWorlds.class,new LostWorlds(model));}
    private LostWorlds(PlanetModel model) {
        this.model=model;solver=CaveSolver.of(model);carve=SolverCarve.of(model);environment=CaveEnvironment.of(model);deposits=Deposits.of(model);
        var registry=CaveRegistry.of(model);var systems=new ArrayList<CaveRegistry.System>();
        for(var type:CaveRegistry.CARVE_ORDER)if(type!=CaveRegistry.Type.SOLVER&&!type.tag.equals("lost_world"))systems.add(registry.system(type));
        for(var type:CaveRegistry.BUILD_ORDER)systems.add(registry.system(type));otherSystems=List.copyOf(systems);
        var all=groups();all.sort((a,b)->Long.compareUnsigned(a.id,b.id));groups=List.copyOf(all);var owners=new HashMap<Long,List<Group>>();var chunks=new HashMap<Long,List<Group>>();
        for(var group:groups){owners.computeIfAbsent(ownerKey(0,group.ownerTileX,group.ownerTileZ),k->new ArrayList<>()).add(group);for(long ck:chunks(group.minX-1,group.maxX+1,group.minZ-1,group.maxZ+1))chunks.computeIfAbsent(ck,k->new ArrayList<>()).add(group);}
        groupsByOwner=freezeGroups(owners);groupsByChunk=freezeGroups(chunks);
    }

    private void ensure(int worldX,int worldZ){if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;long key=chunk(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(key)&(ensured.length()-1));var held=ensured.get(slot);if(held!=null&&held.key==key)return;
        synchronized(this){held=ensured.get(slot);if(held!=null&&held.key==key)return;for(var group:groupsByChunk.getOrDefault(key,List.of()))indexGroup(group);ensured.set(slot,new Ensured(key));}}
    private synchronized void index(int face,int tileX,int tileZ){if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);if(face!=0||tileX<0||tileZ<0||tileX>=tiles||tileZ>=tiles)return;long owner=ownerKey(face,tileX,tileZ);if(!indexedOwners.add(owner))return;for(var group:groupsByOwner.getOrDefault(owner,List.of()))indexGroup(group);}
    private void indexGroup(Group group){if(indexedGroups.contains(group.id))return;boolean completed=false;try{observedOwners.add(ownerKey(0,group.ownerTileX,group.ownerTileZ));groupsSeen++;var made=candidateOf(group);if(made.body==null){record(made.rejection);completed=true;return;}candidates++;if(!survives(group,made.body)){record(reject(group,Gate.OVERLAP,made.body.minX,made.body.minY,made.body.minZ,0));completed=true;return;}
            byOwner.compute(ownerKey(0,group.ownerTileX,group.ownerTileZ),(k,old)->append(old,made.body));for(long ck:made.body.chunks)byChunk.compute(ck,(k,old)->append(old,made.body));accepted++;completed=true;}finally{if(completed)indexedGroups.add(group.id);}}
    private Candidate candidateOf(Group group){var held=candidateCache.get(group.id);if(held!=null)return held;var made=candidate(group);var prior=candidateCache.putIfAbsent(group.id,made);return prior==null?made:prior;}
    private boolean survives(Group group,Body body){var held=survivorCache.get(group.id);if(held!=null)return held;for(var other:groups){if(other.id==group.id||Long.compareUnsigned(other.id,group.id)>=0||!groupBoundsIntersect(group,other))continue;var q=candidateOf(other).body;if(q!=null&&intersects(body,q)&&survives(other,q)){survivorCache.putIfAbsent(group.id,false);return false;}}survivorCache.putIfAbsent(group.id,true);return true;}

    private Candidate candidate(Group group) {
        for(int s:group.members)if(solver.water(s)!=CaveSolver.Water.AIR)return failure(group,Gate.NOT_DRY_ROOM,group.minX,group.minY,group.minZ,0);
        boolean warm=false;for(int s:group.members){var q=solver.segment(s);int x=(int)Math.floor((q.x0()+q.x1())*.5),z=(int)Math.floor((q.z0()+q.z1())*.5);var smp=model.column(x,z);var eco=model.ecoregions().at(x+.5,z+.5,smp);warm|=eco.zone().forest()&&eco.band()>=3;}
        if(!warm)return failure(group,Gate.NO_WARM_FOREST,group.minX,group.minY,group.minZ,0);
        var source=new Source();
        var roofs=weakRoofs(source,group);if(roofs.isEmpty())return failure(group,Gate.NO_WEAK_ROOF,group.minX,group.maxY,group.minZ,0);
        var patch=roofPatch(roofs);if(!twoByTwo(patch))return failure(group,Gate.NO_OPEN_PATCH,patch.isEmpty()?group.minX:patch.getFirst().node.x,group.maxY,patch.isEmpty()?group.minZ:patch.getFirst().node.z,patch.size());

        var cells=new LinkedHashMap<Voxel,Block>();var opening=new ArrayList<OpeningColumn>();var removedSources=new ArrayList<RemovedSource>();int removed=0,removedRock=0,removedSurface=0,marbleRoof=0;var removedUnits=new EnumMap<Lithology.Unit,Integer>(Lithology.Unit.class);
        double temp=0,moisture=0,resistance=0,joints=0;
        for(var roof:patch){var n=roof.node;opening.add(new OpeningColumn(n.x,n.hi,roof.ground,n.z));temp+=roof.temperature;moisture+=roof.moisture;resistance+=roof.resistance;joints+=roof.joints;var sample=model.column(n.x,n.z);int soil=Soil.blocks(model.surfaceSlope(n.x,n.z),sample.temperature(),sample.moisture(),sample.uplift(),model.seed,n.x,n.z),soilBase=roof.ground-soil+1;var profile=model.lithology.profile(n.x,n.z);var marble=deposits.marbleColumn(n.x,n.z,roof.ground,profile);
            for(int y=n.hi+1;y<=roof.ground;y++){cells.put(new Voxel(n.x,y,n.z),Block.AIR);removed++;if(y>=soilBase){removedSurface++;removedSources.add(new RemovedSource(n.x,y,n.z,SourceKind.SOIL,null,false));}else{var unit=profile.at(y);boolean isMarble=marble!=null&&marble.marbleAt(y,unit);removedUnits.merge(unit,1,Integer::sum);removedRock++;if(isMarble)marbleRoof++;removedSources.add(new RemovedSource(n.x,y,n.z,SourceKind.ROCK,unit,isMarble));}}}
        int rubbleTarget=rubbleVolume(removedRock,removedSurface);var route=route(source,group);if(route.failure==Gate.NO_ROUTE_COMPONENT)route=talusRoute(source,group,rubbleTarget);if(route.failure!=null)return failure(group,route.failure,route.x,route.y,route.z,route.amount,route.detail);for(var v:route.fill)cells.put(v,Block.RUBBLE);int looseTarget=rubbleTarget-route.fill.size();
        var rubble=rubble(source,group,route,patch,looseTarget);if(rubble.size()<looseTarget)return failure(group,Gate.NO_RUBBLE_CAPACITY,patch.getFirst().node.x,patch.getFirst().node.y,patch.getFirst().node.z,rubble.size()+route.fill.size());
        var topByColumn=new HashMap<Long,Integer>();var foundations=new LinkedHashSet<Voxel>(route.foundations);for(var rc:rubble){var n=rc.node;int y=n.y+rc.layer;cells.put(new Voxel(n.x,y,n.z),Block.RUBBLE);topByColumn.merge(column(n.x,n.z),y,Math::max);if(rc.layer==0)foundations.add(new Voxel(n.x,n.y-1,n.z));}
        var forest=new ArrayList<ForestFloor>();var reserved=new LinkedHashSet<>(route.reserved);reserved.addAll(foundations);for(var o:opening)for(int dy=1;dy<=TREE_CLEARANCE;dy++)reserved.add(new Voxel(o.x,o.surfaceY+dy,o.z));
        var openingColumns=new HashSet<Long>();for(var o:opening)openingColumns.add(column(o.x,o.z));
        var forestCandidates=new ArrayList<>(topByColumn.entrySet());forestCandidates.sort(Comparator.comparingInt((Map.Entry<Long,Integer> e)->(int)(e.getKey()>>32)).thenComparingInt(e->(int)(long)e.getKey()));
        for(var e:forestCandidates){if(forest.size()>=removedSurface)break;if(openingColumns.contains(e.getKey())){int x=(int)(e.getKey()>>32),z=(int)(long)e.getKey(),y=e.getValue();boolean clear=true;
            for(int dy=1;dy<=TREE_CLEARANCE;dy++)if(finalCode(source,cells,x,y+dy,z)!=Block.AIR){clear=false;break;}
            if(clear){cells.put(new Voxel(x,y,z),Block.FOREST_FLOOR);forest.add(new ForestFloor(x,y,z));for(int dz=-TREE_RADIUS;dz<=TREE_RADIUS;dz++)for(int dx=-TREE_RADIUS;dx<=TREE_RADIUS;dx++)if(x+dx>=group.minX&&x+dx<=group.maxX&&z+dz>=group.minZ&&z+dz<=group.maxZ)for(int dy=1;dy<=TREE_CLEARANCE;dy++)if(finalCode(source,cells,x+dx,y+dy,z+dz)==Block.AIR)reserved.add(new Voxel(x+dx,y+dy,z+dz));reserved.add(new Voxel(x,y,z));}}}
        if(forest.isEmpty())return failure(group,Gate.NO_FOREST_FLOOR,patch.getFirst().node.x,patch.getFirst().node.y,patch.getFirst().node.z,0);
        for(var e:route.edges)if(e.a.feetY!=e.b.feetY){var low=e.a.feetY<e.b.feetY?e.a:e.b;reserved.add(new Voxel(low.x,low.feetY+2,low.z));}
        var routeFault=finalRouteFault(source,route,cells);if(routeFault!=null)return failure(group,Gate.NO_ROUTE_FINAL,routeFault.voxel.x,routeFault.voxel.y,routeFault.voxel.z,0,routeFault.detail);
        var leak=sourceWaterConflict(source,cells);if(leak!=null)return failure(group,Gate.SOURCE_WATER,leak.x,leak.y,leak.z,0);
        var conflict=conflict(cells,reserved);if(conflict!=null)return failure(group,Gate.OTHER_OWNER,conflict.x,conflict.y,conflict.z,0);
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        for(var v:cells.keySet()){minX=Math.min(minX,v.x);maxX=Math.max(maxX,v.x);minY=Math.min(minY,v.y);maxY=Math.max(maxY,v.y);minZ=Math.min(minZ,v.z);maxZ=Math.max(maxZ,v.z);}
        for(var v:reserved){minX=Math.min(minX,v.x);maxX=Math.max(maxX,v.x);minY=Math.min(minY,v.y);maxY=Math.max(maxY,v.y);minZ=Math.min(minZ,v.z);maxZ=Math.max(maxZ,v.z);}
        var q=solver.segment(group.representative);int count=patch.size();var body=new Body(group.id,group.representative,q.system(),q.stage(),group.members,route.steps,opening,forest,removed,rubbleTarget,route.fill.size(),removedRock,removedSurface,marbleRoof,removedUnits,removedSources,
                temp/count,moisture/count,resistance/count,joints/count,minX,maxX,minY,maxY,minZ,maxZ,cells,reserved,foundations);return new Candidate(body,null);
    }

    private List<Roof> weakRoofs(Source source,Group group){var out=new ArrayList<Roof>();for(int z=group.minZ;z<=group.maxZ;z++)for(int x=group.minX;x<=group.maxX;x++){var n=source.node(group,x,z);if(n==null)continue;var v=source.volume(x,z);int ground=v.ground(x,z),cover=ground-n.hi;if(cover<SolverCarve.ROOF||cover>SolverCarve.SKYLIGHT_REACH||source.entrance(n))continue;
            var frame=source.context(x,z).frame(nOwner(source,n),x+.5,z+.5);double hw=frame==null?0:frame[3];
            boolean solid=true;for(int y=n.hi+1;y<=ground;y++){byte c=v.code(x,y,z);if(c!=SolverCarve.KEEP&&c!=SolverCarve.ROCK){solid=false;break;}}if(!solid)continue;
            var smp=model.column(x,z);boolean surfaceWater=Double.isFinite(smp.fallingWater())||Double.isFinite(smp.water())&&smp.water()>smp.height()||ground<=model.config.seaLevel()||smp.wetland()>=SolverCarve.WETLAND;if(surfaceWater)continue;var eco=model.ecoregions().at(x+.5,z+.5,smp);if(!eco.zone().forest()||eco.band()<3)continue;
            var structure=Structure.of(model).at(x+.5,n.hi+1,z+.5);double resistance=model.rockStrengthAt(x+.5,z+.5);if(!structurallyWeak(resistance,structure.jointIntensity(),structure.faulted(),cover,hw))continue;
            out.add(new Roof(n,ground,hw,resistance,structure.jointIntensity(),structure.faulted(),eco.zone(),smp.temperature(),smp.moisture()));}return out;}

    private static int nOwner(Source source,Node n){return source.owner(n.x,n.y,n.z);}
    private List<Roof> roofPatch(List<Roof> roofs){var by=new HashMap<Long,Roof>();for(var r:roofs)by.put(column(r.node.x,r.node.z),r);var components=new ArrayList<List<Roof>>();var seen=new HashSet<Long>();
        for(var start:roofs){long key=column(start.node.x,start.node.z);if(!seen.add(key))continue;var component=new ArrayList<Roof>();var q=new ArrayDeque<Roof>();q.add(start);while(!q.isEmpty()){var at=q.removeFirst();component.add(at);for(var d:CARD){var n=by.get(column(at.node.x+d[0],at.node.z+d[1]));if(n!=null&&Math.abs(n.node.hi-at.node.hi)<=1&&seen.add(column(n.node.x,n.node.z)))q.addLast(n);}}components.add(component);}
        components.sort((a,b)->{int c=Integer.compare(b.size(),a.size());if(c!=0)return c;return Long.compareUnsigned(roofRank(a.getFirst()),roofRank(b.getFirst()));});return components.isEmpty()?List.of():List.copyOf(components.getFirst());}
    private static long roofRank(Roof r){return Noise.mix(((long)r.node.x<<32)^(r.node.z&0xffffffffL));}
    private static boolean twoByTwo(List<Roof> patch){var set=new HashSet<Long>();for(var r:patch)set.add(column(r.node.x,r.node.z));for(var r:patch){int x=r.node.x,z=r.node.z;if(set.contains(column(x+1,z))&&set.contains(column(x,z+1))&&set.contains(column(x+1,z+1)))return true;}return false;}

    private List<RubbleCell> rubble(Source source,Group group,RoutePlan route,List<Roof> patch,int target){var blocked=new HashSet<Long>();for(var p:route.steps)for(var d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}})blocked.add(column(p.x+d[0],p.z+d[1]));
        var nodes=new HashMap<Long,Node>();for(int z=group.minZ;z<=group.maxZ;z++)for(int x=group.minX;x<=group.maxX;x++){if(blocked.contains(column(x,z)))continue;var n=source.node(group,x,z);if(n!=null&&n.hi-n.y+1>MIN_CLEARANCE)nodes.put(column(x,z),n);}if(nodes.isEmpty())return List.of();
        double cx=patch.stream().mapToInt(r->r.node.x).average().orElse(0),cz=patch.stream().mapToInt(r->r.node.z).average().orElse(0);long start=nearest(nodes,cx,cz);var distance=new HashMap<Long,Integer>();var q=new ArrayDeque<Long>();q.add(start);distance.put(start,0);
        while(!q.isEmpty()){long at=q.removeFirst();var n=nodes.get(at);for(var d:CARD){long nk=column(n.x+d[0],n.z+d[1]);var nn=nodes.get(nk);if(nn==null||Math.abs(nn.y-n.y)>1||distance.containsKey(nk))continue;distance.put(nk,distance.get(at)+1);q.addLast(nk);}}
        var cells=new ArrayList<RubbleCell>();for(var e:distance.entrySet()){var n=nodes.get(e.getKey());int cap=n.hi-n.y+1-MIN_CLEARANCE;for(int k=0;k<cap;k++)cells.add(new RubbleCell(n,k,e.getValue()));}
        cells.sort(Comparator.comparingInt((RubbleCell c)->c.distance+2*c.layer).thenComparingInt(c->c.layer).thenComparingInt(c->c.node.x).thenComparingInt(c->c.node.z));
        return List.copyOf(cells.subList(0,Math.min(target,cells.size())));}

    /** Find a single supported route-tree component that reaches every logical ROOM vertex. Multiple floor levels may
     * occupy one x/z; retaining all of them avoids silently selecting an isolated upper floor at an overlap. */
    private RoutePlan route(Source source,Group group){var nodes=new HashMap<Voxel,Node>();var byColumn=new HashMap<Long,List<Node>>();for(int z=group.minZ;z<=group.maxZ;z++)for(int x=group.minX;x<=group.maxX;x++)for(var n:source.walkNodes(group,x,z)){var key=nodeKey(n);nodes.put(key,n);byColumn.computeIfAbsent(column(x,z),k->new ArrayList<>()).add(n);}if(nodes.size()<2)return failedRoute(Gate.NO_ROUTE_NODES,group.minX,group.minY,group.minZ,nodes.size());
        var degree=new HashMap<Integer,Integer>();for(int s:group.members){degree.merge(solver.vertexA(s),1,Integer::sum);degree.merge(solver.vertexB(s),1,Integer::sum);}var orderedVertices=degree.keySet().stream().sorted().toList();
        for(int vertex:orderedVertices)if(endpointCandidates(nodes,vertex).isEmpty())return failedRoute(Gate.NO_ROUTE_ENDPOINT,(int)Math.floor(solver.vx(vertex)),(int)Math.floor(solver.vy(vertex)),(int)Math.floor(solver.vz(vertex)),vertex);
        var unseen=new HashSet<>(nodes.keySet());var components=new ArrayList<Set<Voxel>>();while(!unseen.isEmpty()){var first=unseen.stream().min(NODE_ORDER).orElseThrow();var component=new LinkedHashSet<Voxel>();var queue=new ArrayDeque<Voxel>();queue.add(first);unseen.remove(first);while(!queue.isEmpty()){var at=queue.removeFirst();component.add(at);for(var next:neighbors(source,group,nodes,byColumn,nodes.get(at)))if(unseen.remove(next))queue.addLast(next);}components.add(Set.copyOf(component));}
        int junction=degree.entrySet().stream().max(Comparator.<Map.Entry<Integer,Integer>>comparingInt(Map.Entry::getValue).thenComparingInt(e->-e.getKey())).orElseThrow().getKey();Set<Voxel> chosen=null;double chosenDistance=Double.POSITIVE_INFINITY;for(var component:components){boolean reaches=true;for(int vertex:orderedVertices)if(nearestEndpoint(component,nodes,vertex)==null){reaches=false;break;}if(!reaches)continue;var start=nearestEndpoint(component,nodes,junction);double distance=nodeDistance(nodes.get(start),solver.vx(junction),solver.vy(junction),solver.vz(junction));if(distance<chosenDistance){chosenDistance=distance;chosen=component;}}
        if(chosen==null)return failedRoute(Gate.NO_ROUTE_COMPONENT,(int)Math.floor(solver.vx(junction)),(int)Math.floor(solver.vy(junction)),(int)Math.floor(solver.vz(junction)),components.size(),routeDetail(components,nodes,orderedVertices));
        Voxel start=nearestEndpoint(chosen,nodes,junction);var goals=new LinkedHashSet<Voxel>();for(int vertex:orderedVertices)goals.add(nearestEndpoint(chosen,nodes,vertex));goals.remove(start);if(goals.isEmpty())return failedRoute(Gate.NO_ROUTE_ENDPOINT,start.x,start.y,start.z,0);
        var queue=new ArrayDeque<Voxel>();var previous=new HashMap<Voxel,Voxel>();queue.add(start);previous.put(start,null);while(!queue.isEmpty()){var at=queue.removeFirst();for(var next:neighbors(source,group,nodes,byColumn,nodes.get(at)))if(chosen.contains(next)&&!previous.containsKey(next)){previous.put(next,at);queue.addLast(next);}}
        var kept=new LinkedHashSet<Voxel>();var edges=new ArrayList<Edge>();var edgeKeys=new HashSet<String>();for(var goal:goals)for(Voxel at=goal;at!=null;at=previous.get(at)){kept.add(at);var prior=previous.get(at);if(prior!=null){String key=edgeKey(at,prior);if(edgeKeys.add(key))edges.add(new Edge(step(nodes.get(at)),step(nodes.get(prior))));}}
        var steps=kept.stream().map(k->step(nodes.get(k))).sorted(Comparator.comparingInt(RouteStep::x).thenComparingInt(RouteStep::z).thenComparingInt(RouteStep::feetY)).toList();var reserved=new LinkedHashSet<Voxel>();for(var p:steps)for(var d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}})for(int dy=-1;dy<=1;dy++)reserved.add(new Voxel(p.x+d[0],p.feetY+dy,p.z+d[1]));var foundations=new LinkedHashSet<Voxel>();for(var key:kept){var n=nodes.get(key);foundations.add(new Voxel(n.x,n.baseY-1,n.z));}reserved.addAll(foundations);return new RoutePlan(steps,List.copyOf(edges),Set.copyOf(reserved),Set.of(),Set.copyOf(foundations),null,0,0,0,0,"");}

    /** When the unchanged shell floors form separate levels, spend the already displaced collapse volume on the
     * minimum rubble stair tree through existing dry ROOM air. Nothing is carved for the route: every fill column
     * starts on an explicit solver shell, keeps two AIR cells, and is rejected if its exact voxel budget is too large. */
    private RoutePlan talusRoute(Source source,Group group,int budget) {
        var nodes=new HashMap<Voxel,Node>();
        var byColumn=new HashMap<Long,List<Node>>();
        for(int z=group.minZ;z<=group.maxZ;z++)for(int x=group.minX;x<=group.maxX;x++) {
            for(var base:source.walkNodes(group,x,z))for(int y=base.baseY;y<=base.hi-1;y++) {
                if(!source.groupHollow(group,x,y,z)||!source.groupHollow(group,x,y+1,z))continue;
                var node=new Node(x,y,base.hi,z,base.baseY);var key=nodeKey(node);
                nodes.put(key,node);byColumn.computeIfAbsent(column(x,z),k->new ArrayList<>()).add(node);
            }
        }
        if(nodes.size()<2)return failedRoute(Gate.NO_ROUTE_NODES,group.minX,group.minY,group.minZ,nodes.size(),"talus states");

        var degree=new HashMap<Integer,Integer>();
        for(int member:group.members){degree.merge(solver.vertexA(member),1,Integer::sum);degree.merge(solver.vertexB(member),1,Integer::sum);}
        var vertices=degree.keySet().stream().sorted().toList();var physicalVertices=new ArrayList<Integer>();
        for(int vertex:vertices)if(physicalVertices.stream().noneMatch(held->sameVertex(vertex,held)))physicalVertices.add(vertex);
        var endpoints=new LinkedHashMap<Integer,List<Voxel>>();
        for(int vertex:physicalVertices) {
            var found=endpointCandidates(nodes,vertex);
            var basin=found.stream().filter(key->nearestVertex(nodes.get(key),physicalVertices)==vertex).toList();
            if(basin.isEmpty())return failedRoute(Gate.NO_ROUTE_ENDPOINT,(int)Math.floor(solver.vx(vertex)),(int)Math.floor(solver.vy(vertex)),(int)Math.floor(solver.vz(vertex)),vertex,"no distinct nearest-vertex talus basin");
            // A Voronoi basin keeps local choice without letting one central state satisfy several separated arms.
            endpoints.put(vertex,basin);
        }
        var physicalDegree=new LinkedHashMap<Integer,Integer>();
        for(int vertex:vertices){int physical=physicalVertices.stream().filter(held->sameVertex(held,vertex)).findFirst().orElseThrow();physicalDegree.merge(physical,degree.get(vertex),Integer::sum);}
        int junction=physicalDegree.entrySet().stream().max(Comparator.<Map.Entry<Integer,Integer>>comparingInt(Map.Entry::getValue).thenComparingInt(e->-e.getKey())).orElseThrow().getKey();
        var component=talusComponents(source,group,nodes,byColumn);Set<Integer> common=null;
        for(int vertex:physicalVertices){var ids=new LinkedHashSet<Integer>();for(var key:endpoints.get(vertex))ids.add(component.get(key));if(common==null)common=ids;else common.retainAll(ids);}
        if(common==null||common.isEmpty())return failedRoute(Gate.NO_ROUTE_COMPONENT,(int)Math.floor(solver.vx(junction)),(int)Math.floor(solver.vy(junction)),(int)Math.floor(solver.vz(junction)),0,talusComponentDetail(component,nodes,endpoints,physicalVertices));
        var starts=new ArrayList<Voxel>();for(var key:endpoints.get(junction))if(common.contains(component.get(key)))starts.add(key);
        starts.sort(Comparator.comparingInt((Voxel key)->nodes.get(key).fill()).thenComparingDouble(key->nodeDistance(nodes.get(key),solver.vx(junction),solver.vy(junction),solver.vz(junction))).thenComparing(NODE_ORDER));
        var start=starts.getFirst();

        /* Lock each joined column. Later branches cannot choose another talus height there, and a search path cannot
         * loop through one x/z twice. Its fill cost therefore describes one realizable rubble surface. */
        var kept=new LinkedHashSet<Voxel>();kept.add(start);var locked=new HashMap<Long,Integer>();locked.put(column(start.x,start.z),start.y);
        var edges=new ArrayList<Edge>();var edgeKeys=new HashSet<String>();
        if(nodes.get(start).fill()>budget)return failedRoute(Gate.NO_ROUTE_MASS,start.x,start.y,start.z,nodes.get(start).fill(),"junction talus exceeds available="+budget);
        while(true) {
            var remaining=new ArrayList<Integer>();
            for(int vertex:physicalVertices){boolean reached=false;for(var key:endpoints.get(vertex))if(kept.contains(key)){reached=true;break;}if(!reached)remaining.add(vertex);}
            if(remaining.isEmpty())break;
            int used=0;for(var key:kept)used+=nodes.get(key).fill();int available=budget-used;
            var bestFill=new HashMap<Voxel,Integer>();var bestSteps=new HashMap<Voxel,Integer>();var previous=new HashMap<Voxel,Voxel>();
            var queue=new PriorityQueue<Search>(Comparator.comparingInt(Search::fill).thenComparingInt(Search::steps).thenComparing(Search::key,NODE_ORDER));
            for(var key:kept){bestFill.put(key,0);bestSteps.put(key,0);previous.put(key,null);queue.add(new Search(key,0,0));}
            while(!queue.isEmpty()) {
                var at=queue.remove();
                if(at.fill!=bestFill.getOrDefault(at.key,Integer.MAX_VALUE)||at.steps!=bestSteps.getOrDefault(at.key,Integer.MAX_VALUE))continue;
                for(var next:neighbors(source,group,nodes,byColumn,nodes.get(at.key))) {
                    var node=nodes.get(next);Integer fixed=locked.get(column(node.x,node.z));
                    if(fixed!=null&&fixed!=node.y||!kept.contains(next)&&pathUsesColumn(previous,at.key,column(node.x,node.z)))continue;
                    int fill=at.fill+(fixed==null?node.fill():0);int steps=at.steps+1;
                    int heldFill=bestFill.getOrDefault(next,Integer.MAX_VALUE);int heldSteps=bestSteps.getOrDefault(next,Integer.MAX_VALUE);
                    if(fill>available||fill>heldFill||fill==heldFill&&steps>=heldSteps)continue;
                    bestFill.put(next,fill);bestSteps.put(next,steps);previous.put(next,at.key);queue.add(new Search(next,fill,steps));
                }
            }
            Voxel goal=null;int goalVertex=-1;int goalFill=Integer.MAX_VALUE;int goalSteps=Integer.MAX_VALUE;
            for(int vertex:remaining)for(var key:endpoints.get(vertex)) {
                int fill=bestFill.getOrDefault(key,Integer.MAX_VALUE);int steps=bestSteps.getOrDefault(key,Integer.MAX_VALUE);
                if(fill==Integer.MAX_VALUE)continue;
                if(fill<goalFill||fill==goalFill&&steps<goalSteps||fill==goalFill&&steps==goalSteps&&(goalVertex<0||vertex<goalVertex||vertex==goalVertex&&NODE_ORDER.compare(key,goal)<0)) {
                    goal=key;goalVertex=vertex;goalFill=fill;goalSteps=steps;
                }
            }
            if(goal==null)return failedRoute(Gate.NO_ROUTE_COMPONENT,(int)Math.floor(solver.vx(remaining.getFirst())),(int)Math.floor(solver.vy(remaining.getFirst())),(int)Math.floor(solver.vz(remaining.getFirst())),remaining.getFirst(),"talus graph cannot join remaining vertices; start="+start.x+","+start.y+","+start.z+" visited="+bestFill.size()+" lockedColumns="+locked.size()+" available="+available);
            for(Voxel at=goal;at!=null&&!kept.contains(at);at=previous.get(at)) {
                var node=nodes.get(at);Integer prior=locked.putIfAbsent(column(node.x,node.z),node.y);
                if(prior!=null&&prior!=node.y)return failedRoute(Gate.NO_ROUTE_MASS,node.x,node.y,node.z,budget,"incremental talus column conflict");
                kept.add(at);var parent=previous.get(at);
                if(parent!=null&&edgeKeys.add(edgeKey(at,parent)))edges.add(new Edge(step(node),step(nodes.get(parent))));
            }
        }
        var fill=new LinkedHashSet<Voxel>();var foundations=new LinkedHashSet<Voxel>();
        for(var key:kept){var node=nodes.get(key);foundations.add(new Voxel(node.x,node.baseY-1,node.z));for(int y=node.baseY;y<node.y;y++)fill.add(new Voxel(node.x,y,node.z));}
        for(var key:kept){var node=nodes.get(key);if(fill.contains(new Voxel(node.x,node.y,node.z))||fill.contains(new Voxel(node.x,node.y+1,node.z)))return failedRoute(Gate.NO_ROUTE_MASS,node.x,node.y,node.z,budget,"talus blocks retained feet/head");}
        for(var edge:edges)if(edge.a.feetY!=edge.b.feetY){var low=edge.a.feetY<edge.b.feetY?edge.a:edge.b;var swept=new Voxel(low.x,low.feetY+2,low.z);if(fill.contains(swept))return failedRoute(Gate.NO_ROUTE_MASS,swept.x,swept.y,swept.z,budget,"talus blocks swept headroom");}
        if(fill.size()>budget)return failedRoute(Gate.NO_ROUTE_MASS,nodes.get(start).x,nodes.get(start).y,nodes.get(start).z,fill.size(),"available="+budget);
        var steps=kept.stream().map(k->step(nodes.get(k))).sorted(Comparator.comparingInt(RouteStep::x).thenComparingInt(RouteStep::z).thenComparingInt(RouteStep::feetY)).toList();
        var reserved=new LinkedHashSet<Voxel>();
        for(var step:steps)for(var d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}})for(int dy=-1;dy<=1;dy++)reserved.add(new Voxel(step.x+d[0],step.feetY+dy,step.z+d[1]));
        for(var edge:edges)if(edge.a.feetY!=edge.b.feetY){var low=edge.a.feetY<edge.b.feetY?edge.a:edge.b;reserved.add(new Voxel(low.x,low.feetY+2,low.z));}
        reserved.addAll(foundations);
        return new RoutePlan(steps,List.copyOf(edges),Set.copyOf(reserved),Set.copyOf(fill),Set.copyOf(foundations),null,0,0,0,0,"talusFill="+fill.size()+" budget="+budget);
    }
    private Map<Voxel,Integer> talusComponents(Source source,Group group,Map<Voxel,Node> nodes,Map<Long,List<Node>> byColumn) {
        var unseen=new HashSet<>(nodes.keySet());var component=new HashMap<Voxel,Integer>();int id=0;
        while(!unseen.isEmpty()) {
            var start=unseen.stream().min(NODE_ORDER).orElseThrow();var queue=new ArrayDeque<Voxel>();
            queue.add(start);unseen.remove(start);component.put(start,id);
            while(!queue.isEmpty()) {
                var at=queue.removeFirst();
                for(var next:neighbors(source,group,nodes,byColumn,nodes.get(at)))if(unseen.remove(next)){component.put(next,id);queue.addLast(next);}
            }
            id++;
        }
        return component;
    }
    private static String talusComponentDetail(Map<Voxel,Integer> component,Map<Voxel,Node> nodes,Map<Integer,List<Voxel>> endpoints,List<Integer> vertices) {
        var members=new HashMap<Integer,List<Voxel>>();for(var e:component.entrySet())members.computeIfAbsent(e.getValue(),k->new ArrayList<>()).add(e.getKey());
        var order=new ArrayList<>(members.keySet());order.sort(Comparator.comparingInt((Integer id)->members.get(id).size()).reversed().thenComparingInt(Integer::intValue));
        var out=new StringBuilder("talus components=").append(members.size());
        for(int i=0;i<Math.min(12,order.size());i++) {
            int id=order.get(i),minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
            for(var key:members.get(id)){var node=nodes.get(key);minX=Math.min(minX,node.x);maxX=Math.max(maxX,node.x);minY=Math.min(minY,node.y);maxY=Math.max(maxY,node.y);minZ=Math.min(minZ,node.z);maxZ=Math.max(maxZ,node.z);}
            out.append(';').append(id).append('=').append(members.get(id).size()).append('[').append(minX).append("..").append(maxX).append(',').append(minY).append("..").append(maxY).append(',').append(minZ).append("..").append(maxZ).append("]v");
            for(int vertex:vertices)if(endpoints.get(vertex).stream().anyMatch(key->component.get(key)==id))out.append(vertex).append(',');
        }
        return out.toString();
    }
    private static boolean pathUsesColumn(Map<Voxel,Voxel> previous,Voxel at,long wanted){for(Voxel p=at;p!=null;p=previous.get(p))if(column(p.x,p.z)==wanted)return true;return false;}
    private static final Comparator<Voxel> NODE_ORDER=Comparator.comparingInt(Voxel::x).thenComparingInt(Voxel::z).thenComparingInt(Voxel::y);
    private List<Voxel> neighbors(Source source,Group group,Map<Voxel,Node> nodes,Map<Long,List<Node>> byColumn,Node at){var out=new ArrayList<Voxel>();for(var d:CARD)for(var next:byColumn.getOrDefault(column(at.x+d[0],at.z+d[1]),List.of()))if(Math.abs(next.y-at.y)<=1&&source.swept(group,at,next))out.add(nodeKey(next));out.sort(NODE_ORDER);return out;}
    private List<Voxel> endpointCandidates(Map<Voxel,Node> nodes,int vertex){double reach=solver.halfWidth(vertex)+2,r2=reach*reach,vertical=solver.halfHeight(vertex)+2;var out=new ArrayList<Voxel>();for(var e:nodes.entrySet())if(sq(e.getValue().x+.5-solver.vx(vertex))+sq(e.getValue().z+.5-solver.vz(vertex))<=r2&&Math.abs(e.getValue().y+.5-solver.vy(vertex))<=vertical)out.add(e.getKey());out.sort(Comparator.comparingDouble((Voxel key)->nodeDistance(nodes.get(key),solver.vx(vertex),solver.vy(vertex),solver.vz(vertex))).thenComparing(NODE_ORDER));return List.copyOf(out);}
    private int nearestVertex(Node node,List<Integer> vertices){int best=-1;double distance=Double.POSITIVE_INFINITY;for(int vertex:vertices){double d=sq(node.x+.5-solver.vx(vertex))+sq(node.y+.5-solver.vy(vertex))+sq(node.z+.5-solver.vz(vertex));if(d<distance||d==distance&&(best<0||vertex<best)){best=vertex;distance=d;}}return best;}
    private boolean sameVertex(int a,int b){return Double.doubleToLongBits(solver.vx(a))==Double.doubleToLongBits(solver.vx(b))&&Double.doubleToLongBits(solver.vy(a))==Double.doubleToLongBits(solver.vy(b))&&Double.doubleToLongBits(solver.vz(a))==Double.doubleToLongBits(solver.vz(b));}
    private Voxel nearestEndpoint(Set<Voxel> component,Map<Voxel,Node> nodes,int vertex){for(var key:endpointCandidates(nodes,vertex))if(component.contains(key))return key;return null;}
    private static double nodeDistance(Node n,double x,double y,double z){return sq(n.x+.5-x)+sq(n.z+.5-z)+.15*sq(n.y+.5-y);}
    private static String edgeKey(Voxel a,Voxel b){return NODE_ORDER.compare(a,b)<=0?a+":"+b:b+":"+a;}
    private static Voxel nodeKey(Node n){return new Voxel(n.x,n.y,n.z);}
    private String routeDetail(List<Set<Voxel>> components,Map<Voxel,Node> nodes,List<Integer> vertices){var sorted=new ArrayList<>(components);sorted.sort(Comparator.comparingInt((Set<Voxel> c)->c.size()).reversed());var out=new StringBuilder("nodes=").append(nodes.size()).append(" vertices=");for(int vertex:vertices)out.append(vertex).append('@').append((int)Math.floor(solver.vx(vertex))).append(',').append((int)Math.floor(solver.vy(vertex))).append(',').append((int)Math.floor(solver.vz(vertex))).append(" candidates=").append(endpointCandidates(nodes,vertex).size()).append(';');out.append(" components=");for(int i=0;i<Math.min(8,sorted.size());i++){var c=sorted.get(i);int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;for(var v:c){minX=Math.min(minX,v.x);maxX=Math.max(maxX,v.x);minY=Math.min(minY,v.y);maxY=Math.max(maxY,v.y);minZ=Math.min(minZ,v.z);maxZ=Math.max(maxZ,v.z);}out.append(c.size()).append('[').append(minX).append("..").append(maxX).append(',').append(minY).append("..").append(maxY).append(',').append(minZ).append("..").append(maxZ).append("]v");for(int vertex:vertices)if(nearestEndpoint(c,nodes,vertex)!=null)out.append(vertex).append(',');out.append(';');}return out.toString();}
    private static RoutePlan failedRoute(Gate gate,int x,int y,int z,int amount){return failedRoute(gate,x,y,z,amount,"");}private static RoutePlan failedRoute(Gate gate,int x,int y,int z,int amount,String detail){return new RoutePlan(List.of(),List.of(),Set.of(),Set.of(),Set.of(),gate,x,y,z,amount,detail);}
    private static RouteStep step(Node n){return new RouteStep(n.x,n.y,n.z);}

    private Voxel conflict(Map<Voxel,Block> cells,Set<Voxel> reserved){var chunks=new HashMap<Long,List<CaveRegistry.System>>();for(var v:union(cells.keySet(),reserved)){long ck=chunk(Math.floorDiv(v.x,16),Math.floorDiv(v.z,16));var systems=chunks.computeIfAbsent(ck,k->{int x=Math.floorDiv(v.x,16)*16,z=Math.floorDiv(v.z,16)*16;var found=new ArrayList<CaveRegistry.System>();for(var s:otherSystems)if(s.touches(x,z))found.add(s);return List.copyOf(found);});for(var s:systems)if(s.owns(v.x,v.y,v.z))return v;}return null;}
    /** A dry opening cannot expose the side or underside of another solver passage's retained water. */
    private static Voxel sourceWaterConflict(Source source,Map<Voxel,Block> cells){for(var e:cells.entrySet())if(e.getValue()==Block.AIR){var v=e.getKey();for(var d:CARD)if(finalCode(source,cells,v.x+d[0],v.y,v.z+d[1])==Block.KEEP&&source.code(v.x+d[0],v.y,v.z+d[1])==SolverCarve.WATER)return v;if(finalCode(source,cells,v.x,v.y+1,v.z)==Block.KEEP&&source.code(v.x,v.y+1,v.z)==SolverCarve.WATER)return v;}return null;}
    private static RouteFault finalRouteFault(Source source,RoutePlan route,Map<Voxel,Block> cells) {
        if(route.steps.size()<3)return new RouteFault(route.steps.isEmpty()?new Voxel(0,0,0):routeVoxel(route.steps.getFirst()),"vacuous all-arm route");
        var graph=new HashMap<Voxel,List<Voxel>>();
        for(var step:route.steps) {
            var feet=routeVoxel(step);var head=new Voxel(step.x,step.feetY+1,step.z);var floor=new Voxel(step.x,step.feetY-1,step.z);
            graph.put(feet,new ArrayList<>());
            if(finalCode(source,cells,feet.x,feet.y,feet.z)!=Block.AIR)return new RouteFault(feet,"blocked feet");
            if(finalCode(source,cells,head.x,head.y,head.z)!=Block.AIR)return new RouteFault(head,"blocked head");
            var floorCode=cells.get(floor);
            if(floorCode!=Block.RUBBLE&&floorCode!=Block.FOREST_FLOOR&&!(route.foundations.contains(floor)&&source.solid(floor.x,floor.y,floor.z)))return new RouteFault(floor,"unsupported route floor");
        }
        for(var edge:route.edges) {
            var a=routeVoxel(edge.a);var b=routeVoxel(edge.b);
            if(!graph.containsKey(a)||!graph.containsKey(b))return new RouteFault(a,"edge outside retained route");
            graph.get(a).add(b);graph.get(b).add(a);
            if(edge.a.feetY!=edge.b.feetY) {
                var low=edge.a.feetY<edge.b.feetY?edge.a:edge.b;var swept=new Voxel(low.x,low.feetY+2,low.z);
                if(finalCode(source,cells,swept.x,swept.y,swept.z)!=Block.AIR)return new RouteFault(swept,"blocked swept head");
            }
        }
        var reached=new HashSet<Voxel>();var queue=new ArrayDeque<Voxel>();var first=graph.keySet().stream().min(NODE_ORDER).orElseThrow();
        reached.add(first);queue.add(first);
        while(!queue.isEmpty())for(var next:graph.get(queue.removeFirst()))if(reached.add(next))queue.addLast(next);
        if(reached.size()!=graph.size()) {
            var missing=graph.keySet().stream().filter(v->!reached.contains(v)).min(NODE_ORDER).orElseThrow();
            return new RouteFault(missing,"disconnected all-arm route "+reached.size()+"/"+graph.size());
        }
        return null;
    }
    private static Voxel routeVoxel(RouteStep step){return new Voxel(step.x,step.feetY,step.z);}
    private static Set<Voxel> union(Set<Voxel> a,Set<Voxel> b){var out=new LinkedHashSet<Voxel>(a);out.addAll(b);return out;}
    private static Block finalCode(Source source,Map<Voxel,Block> cells,int x,int y,int z){var c=cells.get(new Voxel(x,y,z));if(c!=null)return c;return source.code(x,y,z)==SolverCarve.AIR?Block.AIR:Block.KEEP;}

    private List<Group> groups(){int[] parent=new int[solver.vertexCount()];for(int i=0;i<parent.length;i++)parent[i]=i;for(int s=0;s<solver.segmentCount();s++)if(solver.type(s)==CaveSolver.Type.ROOM)union(parent,solver.vertexA(s),solver.vertexB(s));var grouped=new HashMap<Integer,List<Integer>>();for(int s=0;s<solver.segmentCount();s++)if(solver.type(s)==CaveSolver.Type.ROOM)grouped.computeIfAbsent(root(parent,solver.vertexA(s)),k->new ArrayList<>()).add(s);var out=new ArrayList<Group>();
        for(var e:grouped.entrySet()){var members=e.getValue();if(members.size()<2)continue;members.sort(Integer::compare);int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;for(int s:members){var q=solver.segment(s);double hp=Math.max(q.hw0(),q.hw1())*(1+SolverCarve.AMP)+2,vp=Math.max(q.hh0(),q.hh1())*(1+SolverCarve.AMP)+2;minX=Math.min(minX,(int)Math.floor(Math.min(q.x0(),q.x1())-hp));maxX=Math.max(maxX,(int)Math.ceil(Math.max(q.x0(),q.x1())+hp));minZ=Math.min(minZ,(int)Math.floor(Math.min(q.z0(),q.z1())-hp));maxZ=Math.max(maxZ,(int)Math.ceil(Math.max(q.z0(),q.z1())+hp));minY=Math.min(minY,(int)Math.floor(Math.min(q.y0(),q.y1())-vp));maxY=Math.max(maxY,(int)Math.ceil(Math.max(q.y0(),q.y1())+vp));}var q=solver.segment(members.getFirst());int cx=(int)Math.floor((q.x0()+q.x1())*.5),cz=(int)Math.floor((q.z0()+q.z1())*.5);out.add(new Group(Noise.mix(model.seed^SALT^e.getKey()),members.getFirst(),List.copyOf(members),minX,maxX,minY,maxY,minZ,maxZ,ownerTile(cx),ownerTile(cz)));}return out;}

    private final class Source {private final Map<Long,SolverCarve.Volume> volumes=new HashMap<>();private final Set<Long> empty=new HashSet<>();private final Map<Long,CaveEnvironment.Context> contexts=new HashMap<>();
        SolverCarve.Volume volume(int x,int z){long k=chunk(Math.floorDiv(x,16),Math.floorDiv(z,16));if(empty.contains(k))return null;var v=volumes.get(k);if(v==null){v=carve.volume(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);if(v==null){empty.add(k);return null;}volumes.put(k,v);}return v;}
        CaveEnvironment.Context context(int x,int z){long k=chunk(Math.floorDiv(x,16),Math.floorDiv(z,16));return contexts.computeIfAbsent(k,q->environment.context(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16));}
        byte code(int x,int y,int z){var v=volume(x,z);return v==null?SolverCarve.KEEP:v.code(x,y,z);}int owner(int x,int y,int z){return context(x,z).owner(x,y,z);}
        Node node(Group group,int x,int z){var v=volume(x,z);if(v==null)return null;Node best=null;for(int y=v.yLo;y<=v.yHi;){while(y<=v.yHi&&v.code(x,y,z)!=SolverCarve.AIR)y++;if(y>v.yHi)break;int lo=y;while(y<=v.yHi&&v.code(x,y,z)==SolverCarve.AIR)y++;int hi=y-1;if(ownedSpan(group,x,lo,hi,z)&&solid(x,lo-1,z)&&(best==null||hi>best.hi))best=new Node(x,lo,hi,z,lo);}return best;}
        boolean ownedSpan(Group group,int x,int lo,int hi,int z){for(int y=lo;y<=hi;y++){int owner=owner(x,y,z);if(!group.owns(owner)||solver.water(owner)!=CaveSolver.Water.AIR||!carve.segmentHollowAt(owner,x,y,z))return false;}return true;}
        List<Node> walkNodes(Group group,int x,int z){var v=volume(x,z);if(v==null)return List.of();var out=new ArrayList<Node>();for(int y=v.yLo;y<=v.yHi;){while(y<=v.yHi&&v.code(x,y,z)!=SolverCarve.AIR)y++;if(y>v.yHi)break;int lo=y;while(y<=v.yHi&&v.code(x,y,z)==SolverCarve.AIR)y++;int hi=y-1;if(hi>=lo+1&&groupHollow(group,x,lo,z)&&groupHollow(group,x,lo+1,z)&&solid(x,lo-1,z))out.add(new Node(x,lo,hi,z,lo));}return List.copyOf(out);}
        boolean groupHollow(Group group,int x,int y,int z){for(int member:group.members)if(solver.water(member)==CaveSolver.Water.AIR&&carve.segmentHollowAt(member,x,y,z))return true;return false;}
        boolean entrance(Node n){var v=volume(n.x,n.z);for(int y=n.y;y<=n.hi;y++)if(v.entrance(n.x,y,n.z))return true;return false;}
        /** Explicit immutable Solver shell, never an inferred KEEP/background-density support. */
        boolean solid(int x,int y,int z){var v=volume(x,z);if(v==null||y>v.ground(x,z))return false;byte c=v.code(x,y,z);return c==SolverCarve.ROCK||c==SolverCarve.RIM;}
        boolean swept(Group group,Node a,Node b){if(a.y==b.y)return true;Node low=a.y<b.y?a:b;return code(low.x,low.y+2,low.z)==SolverCarve.AIR&&groupHollow(group,low.x,low.y+2,low.z);}}

    public List<Body> nearChunk(int minX,int minZ){if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not chunk minimum");ensure(minX,minZ);return byChunk.getOrDefault(chunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of());}
    public List<Rejection> diagnosticsNearChunk(int minX,int minZ){if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not chunk minimum");ensure(minX,minZ);long key=chunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16));var out=new ArrayList<Rejection>();for(var group:groupsByChunk.getOrDefault(key,List.of())){var rejection=diagnostics.get(group.representative);if(rejection!=null)out.add(rejection);}out.sort(Comparator.comparingInt(Rejection::sourceSegment));return List.copyOf(out);}
    /** Explicit bounded inventory for diagnostics and previews; ordinary block queries resolve only relevant groups. */
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("Lost World tile window exceeds 64");for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)index(face,x,z);var found=new HashMap<Long,Body>();for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)for(var body:byOwner.getOrDefault(ownerKey(face,x,z),List.of()))found.put(body.id,body);return found.values().stream().sorted((a,b)->Long.compareUnsigned(a.id,b.id)).toList();}
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();for(var rejection:diagnostics.values()){var q=solver.segment(rejection.sourceSegment);int x=(int)Math.floor((q.x0()+q.x1())*.5),z=(int)Math.floor((q.z0()+q.z1())*.5);int tx=ownerTile(x),tz=ownerTile(z);if(tx>=minTileX&&tx<=maxTileX&&tz>=minTileZ&&tz<=maxTileZ)out.add(rejection);}out.sort(Comparator.comparingInt(Rejection::sourceSegment));return List.copyOf(out);}
    public Block code(int x,int y,int z){Body best=null;Block code=Block.KEEP;for(var b:nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)){var c=b.code(x,y,z);if(c!=Block.KEEP&&(best==null||Long.compareUnsigned(b.id,best.id)<0)){best=b;code=c;}}return code;}
    public boolean claims(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public boolean reserved(int x,int y,int z){for(var b:nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))if(b.reserved(x,y,z))return true;return false;}
    public Body bodyAt(int x,int y,int z){for(var b:nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))if(b.claims(x,y,z)||b.reserved(x,y,z))return b;return null;}
    public int[] hollowSpans(int x,int z){var ys=new ArrayList<Integer>();for(var b:nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))for(int y=b.minY;y<=b.maxY;y++)if(b.code(x,y,z)==Block.AIR)ys.add(y);if(ys.isEmpty())return new int[0];ys.sort(Integer::compare);var out=new ArrayList<Integer>();int lo=ys.getFirst(),hi=lo;for(int i=1;i<ys.size();i++){int y=ys.get(i);if(y<=hi+1)hi=Math.max(hi,y);else{out.add(lo);out.add(hi);lo=hi=y;}}out.add(lo);out.add(hi);return out.stream().mapToInt(Integer::intValue).toArray();}
    public synchronized Stats stats(){return new Stats(groupsSeen,candidates,accepted,Map.copyOf(rejected));}

    private Candidate failure(Group g,Gate gate,int x,int y,int z,int amount){return failure(g,gate,x,y,z,amount,"");}private Candidate failure(Group g,Gate gate,int x,int y,int z,int amount,String detail){return new Candidate(null,reject(g,gate,x,y,z,amount,detail));}
    private static Rejection reject(Group g,Gate gate,int x,int y,int z,int amount){return reject(g,gate,x,y,z,amount,"");}private static Rejection reject(Group g,Gate gate,int x,int y,int z,int amount,String detail){return new Rejection(g.representative,gate,x,y,z,amount,detail);}
    private synchronized void record(Rejection rejection){diagnostics.putIfAbsent(rejection.sourceSegment,rejection);rejected.merge(rejection.gate,1,Integer::sum);}
    private static long nearest(Map<Long,Node> nodes,double x,double z){long best=0;double d=Double.POSITIVE_INFINITY;for(var e:nodes.entrySet()){var n=e.getValue();double q=(n.x+.5-x)*(n.x+.5-x)+(n.z+.5-z)*(n.z+.5-z);if(q<d){d=q;best=e.getKey();}}return best;}
    private static double sq(double x){return x*x;}
    private static boolean groupBoundsIntersect(Group a,Group b){return a.maxX+1>=b.minX-1&&b.maxX+1>=a.minX-1&&a.maxZ+1>=b.minZ-1&&b.maxZ+1>=a.minZ-1;}
    private static boolean intersects(Body a,Body b){if(a.maxX<b.minX||b.maxX<a.minX||a.maxY<b.minY||b.maxY<a.minY||a.maxZ<b.minZ||b.maxZ<a.minZ)return false;for(var v:a.cells.keySet())if(b.claims(v.x,v.y,v.z)||b.reserved(v.x,v.y,v.z))return true;for(var v:a.reserved)if(b.claims(v.x,v.y,v.z)||b.reserved(v.x,v.y,v.z))return true;return false;}
    private static Map<Long,List<Group>> freezeGroups(Map<Long,List<Group>> source){var out=new HashMap<Long,List<Group>>();for(var e:source.entrySet()){var sorted=new ArrayList<>(e.getValue());sorted.sort((a,b)->Long.compareUnsigned(a.id,b.id));out.put(e.getKey(),List.copyOf(sorted));}return Map.copyOf(out);}
    private static List<Body> append(List<Body> old,Body body){if(old==null)return List.of(body);for(var held:old)if(held.id==body.id)return old;var out=new ArrayList<>(old);out.add(body);out.sort((a,b)->Long.compareUnsigned(a.id,b.id));return List.copyOf(out);}
    private static int root(int[] p,int v){int r=v;while(p[r]!=r)r=p[r];while(p[v]!=v){int n=p[v];p[v]=r;v=n;}return r;}private static void union(int[] p,int a,int b){int x=root(p,a),y=root(p,b);if(x!=y)p[y]=x;}
    private int ownerTile(int world){return(int)Math.floor((world+model.config.side()*.5)/TILE);}private static long ownerKey(int face,int x,int z){return((long)face<<42)^((long)x<<21)^(z&0x1fffffL);}
    private static long column(int x,int z){return(long)x<<32^(z&0xffffffffL);}private static long chunk(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new LinkedHashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunk(x,z));return Set.copyOf(out);}
}
