package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Exact sealed capacity above selected cave-river reaches, plus a bounded storm hydrograph.
 * Geometry is immutable world generation authority. The hydrograph changes no blocks; a later runtime service may use
 * it only after solving persistence, partial loading and player-fluid ownership. */
public final class CaveRiverStages {
    public enum Gate {NO_FLAT_REACH,HYDRAULIC_TRANSITION,NO_SOURCE_WATER,OPEN_BOUNDARY,FOREIGN_OWNER,NO_SPILL_OUTLET,TOO_SMALL}
    public record Cell(int x,int y,int z) {}
    public record Stage(int level,List<Cell> cells,int spillCells) {
        public Stage{cells=List.copyOf(cells);if(cells.isEmpty()||spillCells<=0)throw new IllegalArgumentException("invalid staged layer geometry");}
    }
    public record Body(long id,long riverId,long courseId,double arc,double discharge,double outletRecharge,int lagTicks,int spillCells,
                       List<Stage> stages,Set<Long> chunks) {
        public Body{stages=List.copyOf(stages);chunks=Set.copyOf(chunks);if(stages.isEmpty()||spillCells!=stages.stream().mapToInt(Stage::spillCells).sum())throw new IllegalArgumentException("spill count disagrees with staged geometry");}
        public int maximumStage(){return stages.size();}
        public int capacity(){int total=0;for(var stage:stages)total+=stage.cells.size();return total;}
    }
    /** Pure event reservoir. Storage is in proxy block volumes; instantaneous flows are proxy block volumes per tick;
     * cumulative flows and unresolved overflow are proxy block volumes. None of these fields claims SI discharge. */
    public record Response(int stage,double storage,double inflow,double outflow,
                           double cumulativeInflow,double cumulativeOutflow,double cumulativeOverflow) {}
    /** Quantitative rating in the repository's established gameplay proxy-volume units, not SI discharge. */
    public record SpillRating(double outletAreaBlocks2,double headBlocks,double baselineProxyVolumesPerTick,
                              double eventCapacityProxyVolumesPerTick,double totalCapacityProxyVolumesPerTick) {}
    public record Stats(int rivers,int reaches,int accepted,Map<Gate,Integer> rejected) {}
    public record Diagnostic(Gate gate,long riverId,double arc,int x,int y,int z,CaveRivers.Block code,CaveRivers.Block below,String reason) {}
    private record V(int x,int y,int z) {}
    private static final int MAX_STAGE=3,MIN_RUN=24,PAD=22,MAX_VOXELS=180_000;
    private static final long SALT=0x57A6E_C4A6E5L;
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}};
    private final PlanetModel model;private final CaveRivers rivers;private final WaterTable table;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>();private final Set<Long> built=ConcurrentHashMap.newKeySet();
    private final Map<Long,List<CaveRegistry.System>> foreignByChunk=new ConcurrentHashMap<>();
    private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);private int riverCount,reachCount,accepted;
    private final List<Diagnostic> diagnostics=new ArrayList<>();

    private CaveRiverStages(PlanetModel model){this.model=model;rivers=model.caveRivers();table=WaterTable.of(model);}
    public static CaveRiverStages of(PlanetModel model){var held=model.derived(CaveRiverStages.class);return held!=null?held:model.derive(CaveRiverStages.class,new CaveRiverStages(model));}

    /** Diagnostics/source-preview inventory only: builds 1..64 river owner tiles and returns their accepted bodies. */
    public synchronized List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){
        var source=rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);for(var river:source)build(river);
        var out=new HashMap<Long,Body>();for(var river:source)for(var body:byOwner.getOrDefault(river.id(),List.of()))out.put(body.id(),body);
        return out.values().stream().sorted((a,b)->Long.compareUnsigned(a.id(),b.id())).toList();
    }
    public record Survey(Body body,int head,CaveRiverBackwaterFlowOwnership.Graph graph) {}

    /** Worker only. Discover actual courses within one chunk of the player or a saved source.
     * Use river ownership, since the originating tile can be far from the visible water. */
    public synchronized List<Survey> prepareChunk(int chunkX,int chunkZ) {
        int minX=chunkX*16,minZ=chunkZ*16;
        var found=new TreeMap<Long,CaveRivers.River>();
        for(int z=minZ-16;z<minZ+32;z++)for(int x=minX-16;x<minX+32;x++) {
            var column=rivers.column(x,z);
            if(column!=null&&column.river!=null)found.put(column.river.id(),column.river);
        }
        var nearby=new HashSet<Long>();
        for(int x=chunkX-1;x<=chunkX+1;x++)for(int z=chunkZ-1;z<=chunkZ+1;z++)nearby.add(key(x,z));
        var surveys=new ArrayList<Survey>();
        for(var river:found.values()) {
            build(river);
            for(var body:byOwner.getOrDefault(river.id(),List.of())) {
                if(Collections.disjoint(nearby,body.chunks()))continue;
                surveys.add(new Survey(body,river.sourceCell(),CaveRiverBackwaterOutlets.survey(model,body)));
            }
        }
        return List.copyOf(surveys);
    }
    private void build(CaveRivers.River river){if(built.contains(river.id()))return;riverCount++;var made=new ArrayList<Body>();
        int start=-1;for(int i=0;i<river.vertices()-1;i++){
            boolean flat=river.level(i)==river.level(i+1)&&river.s(i+1)-river.s(i)>=6&&river.s(i)>=river.covered()+32
                    &&river.entrance((river.s(i)+river.s(i+1))*.5)>=40;
            if(flat&&start<0)start=i;if((!flat||i==river.vertices()-2)&&start>=0){int end=flat&&i==river.vertices()-2?i+1:i;
                if(river.s(end)-river.s(start)>=MIN_RUN){reachCount++;var body=body(river,start,end);if(body!=null)made.add(body);}else reject(Gate.NO_FLAT_REACH);start=-1;}}
        made.sort((a,b)->Long.compareUnsigned(a.id(),b.id()));byOwner.put(river.id(),List.copyOf(resolve(made)));built.add(river.id());}
    private Body body(CaveRivers.River river,int a,int b){double arc=(river.s(a)+river.s(b))*.5;int level=river.levelAt(arc);
        double loX=Double.POSITIVE_INFINITY,hiX=Double.NEGATIVE_INFINITY,loZ=Double.POSITIVE_INFINITY,hiZ=Double.NEGATIVE_INFINITY,side=0;
        for(int i=a;i<=b;i++){var p=rivers.world(river.face(),river.x(i),river.z(i));loX=Math.min(loX,p[0]);hiX=Math.max(hiX,p[0]);loZ=Math.min(loZ,p[1]);hiZ=Math.max(hiZ,p[1]);side=Math.max(side,river.side(i));}
        int minX=(int)Math.floor(loX-side-PAD),maxX=(int)Math.ceil(hiX+side+PAD),minZ=(int)Math.floor(loZ-side-PAD),maxZ=(int)Math.ceil(hiZ+side+PAD);
        int mid=a;for(int i=a+1;i<=b;i++)if(Math.abs(river.s(i)-arc)<Math.abs(river.s(mid)-arc))mid=i;
        var centrePoint=rivers.world(river.face(),river.x(mid),river.z(mid));int cx=(int)Math.floor(centrePoint[0]),cz=(int)Math.floor(centrePoint[1]);var centre=rivers.column(cx,cz);
        // A bend's endpoint chord can cross a chamber or even leave the authored river. Search the complete reach for
        // a valid supported seed below; accepting still requires the whole connected stage to avoid every transition.
        var previous=new HashSet<V>();var stages=new ArrayList<Stage>();var spills=new HashSet<V>();
        for(int height=1;height<=MAX_STAGE;height++){int y=level+height;var seeds=new ArrayDeque<V>();var seen=new HashSet<V>();var layerSpills=new HashSet<V>();V seed=null;long seedDistance=Long.MAX_VALUE;
            for(int z=minZ+1;z<maxZ;z++)for(int x=minX+1;x<maxX;x++){var c=rivers.column(x,z);if(c==null||c.river==null||c.river.id()!=river.id()||transition(c))continue;
                boolean below=support(c.at(y-1))||previous.contains(new V(x,y-1,z));if(below&&c.stageStorage(y)){long distance=(long)(x-cx)*(x-cx)+(long)(z-cz)*(z-cz);if(distance<seedDistance){seedDistance=distance;seed=new V(x,y,z);}}}
            if(seed!=null){seen.add(seed);seeds.add(seed);}
            if(seeds.isEmpty()){if(height==1)reject(Gate.NO_SOURCE_WATER);break;}boolean open=false,foreign=false,hydraulic=false;V problem=null;
            while(!seeds.isEmpty()&&seen.size()<=MAX_VOXELS){var v=seeds.removeFirst();if(v.x<=minX||v.x>=maxX||v.z<=minZ||v.z>=maxZ){open=true;problem=v;break;}
                if(foreignOwns(v.x,v.y,v.z)){foreign=true;problem=v;break;}for(var d:HORIZONTAL){int nx=v.x+d[0],nz=v.z+d[1];var c=rivers.column(nx,nz);
                    if(c!=null&&c.at(v.y)==CaveRivers.Block.AIR){
                        if(c.stageOutlet(v.y)){layerSpills.add(new V(nx,v.y,nz));continue;}
                        if(transition(c)){hydraulic=true;problem=new V(nx,v.y,nz);break;}
                        boolean supported=support(c.at(v.y-1))||previous.contains(new V(nx,v.y-1,nz));
                        if(!supported){open=true;problem=new V(nx,v.y,nz);break;}
                        var n=new V(nx,v.y,nz);if(seen.add(n))seeds.add(n);
                    }else if(foreignOwns(nx,v.y,nz)){foreign=true;problem=new V(nx,v.y,nz);break;}}
                if(open||foreign||hydraulic)break;}
            if(open||seen.size()>MAX_VOXELS){reject(Gate.OPEN_BOUNDARY,river,arc,problem==null?cx:problem.x,problem==null?y:problem.y,problem==null?cz:problem.z,problem==null?centre:rivers.column(problem.x,problem.z));break;}if(foreign){reject(Gate.FOREIGN_OWNER,river,arc,problem.x,problem.y,problem.z,rivers.column(problem.x,problem.z));break;}if(hydraulic){reject(Gate.HYDRAULIC_TRANSITION,river,arc,problem.x,problem.y,problem.z,rivers.column(problem.x,problem.z));break;}if(seen.size()<16){if(height==1)reject(Gate.TOO_SMALL);break;}if(layerSpills.isEmpty()){reject(Gate.NO_SPILL_OUTLET);break;}
            var cells=seen.stream().sorted(Comparator.comparingInt(V::y).thenComparingInt(V::x).thenComparingInt(V::z)).map(v->new Cell(v.x,v.y,v.z)).toList();stages.add(new Stage(y,cells,layerSpills.size()));spills.addAll(layerSpills);previous=seen;}
        if(stages.isEmpty())return null;if(spills.isEmpty()){reject(Gate.NO_SPILL_OUTLET);return null;}long id=Noise.mix(model.seed^SALT^river.id()^Double.doubleToLongBits(arc));var chunks=new HashSet<Long>();for(var stage:stages)for(var c:stage.cells)chunks.add(key(Math.floorDiv(c.x,16),Math.floorDiv(c.z,16)));
        int cell=river.sourceCell();double outletRecharge=cell>=0?table.recharge(cell):0,distance=Math.max(0,river.length()-arc),velocity=.35+.22*Math.sqrt(Math.max(0,river.discharge()));int lag=(int)Math.ceil(distance/velocity*20);
        accepted++;return new Body(id,river.id(),river.id(),arc,river.discharge(),outletRecharge,lag,spills.size(),stages,Set.copyOf(chunks));}
    /** Any other authored cave owner at the staged volume or its open perimeter makes runtime water ambiguous. */
    private boolean foreignOwns(int x,int y,int z){int cx=Math.floorDiv(x,16),cz=Math.floorDiv(z,16);long key=key(cx,cz);var systems=foreignByChunk.computeIfAbsent(key,k->{var found=new ArrayList<CaveRegistry.System>();var registry=CaveRegistry.of(model);for(var system:registry.systems())if(system.type()!=CaveRegistry.Type.CAVE_RIVER&&system.type()!=CaveRegistry.Type.BACKGROUND_POROSITY&&system.touches(cx*16,cz*16))found.add(system);return List.copyOf(found);});for(var system:systems)if(system.owns(x,y,z))return true;return false;}
    private static boolean transition(CaveRivers.Column c){return !transitionReason(c).isEmpty();}
    private static String transitionReason(CaveRivers.Column c){if(c==null||c.river==null)return "no owning river";if(c.confluence())return "confluence";if(c.open)return "surface opening";if(c.flooded)return "sump/flooded reach";if(c.notch)return "fall notch";if(c.pool())return "authored pool";if(c.vault!=c.level)return "head change within chamber reach";if(c.entrance<32)return "daylight outlet reach";return "";}
    private static boolean water(CaveRivers.Block b){return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;}
    private static boolean support(CaveRivers.Block b){return water(b)||b==CaveRivers.Block.WALL||b==CaveRivers.Block.SEAL||b==CaveRivers.Block.GRAVEL||b==CaveRivers.Block.CLAY||b==CaveRivers.Block.RIM;}
    private List<Body> resolve(List<Body> made){var out=new ArrayList<Body>();for(var body:made){boolean overlap=false;var cells=new HashSet<Cell>();for(var stage:body.stages)cells.addAll(stage.cells);
            for(var held:out){if(Collections.disjoint(body.chunks,held.chunks))continue;boolean exact=false;for(var stage:held.stages)for(var cell:stage.cells)if(cells.contains(cell)){exact=true;break;}if(exact){overlap=true;break;}}
            if(!overlap)out.add(body);}return out;}
    /** Bounded implicit routing of a rectangular 0..1 event through the authored spill geometry. */
    public static Response response(Body body,long now,long stormStart,long stormEnd,double rain){
        Objects.requireNonNull(body);int capacity=body.capacity();long arrival=stormStart+body.lagTicks;if(capacity<=0||now<=arrival||rain<=0)return new Response(0,0,0,0,0,0,0);
        double inflow=eventInflowProxyVolumesPerTick(body,rain);long activeEnd=stormEnd>=stormStart?Math.addExact(stormEnd,body.lagTicks):Long.MAX_VALUE;var authority=CaveRiverBackwaterState.diagnosticAuthority(body);var state=CaveRiverBackwaterState.empty(authority,arrival);if(activeEnd>arrival){long until=Math.min(now,activeEnd);state=CaveRiverBackwaterState.advance(body,state,new CaveRiverBackwaterState.Forcing(authority,arrival,until,inflow)).state();}if(now>state.tick())state=CaveRiverBackwaterState.advance(body,state,new CaveRiverBackwaterState.Forcing(authority,state.tick(),now,0)).state();double storage=state.storage();
        int stage=0,cumulative=0;for(var layer:body.stages){cumulative+=layer.cells.size();if(storage+1e-9>=cumulative)stage++;else break;}
        double currentInflow=now<activeEnd?inflow:0,currentOutflow=spillRating(body,storage).eventCapacityProxyVolumesPerTick();
        return new Response(stage,storage,currentInflow,currentOutflow,state.cumulativeInflow(),state.cumulativeOutlet(),state.cumulativeOverflow());
    }
    public static int stage(Body body,long now,long stormStart,long stormEnd,double rain){return response(body,now,stormStart,stormEnd,rain).stage;}
    public static double eventInflowProxyVolumesPerTick(Body body,double rain){Objects.requireNonNull(body);double catchment=Noise.clamp(Math.log1p(body.discharge)/4,0,1),residence=4800+4800*(1-catchment);return body.capacity()/residence*1.25*Noise.clamp(rain,0,1)*catchment;}
    /** Maximum-stage outlet capacity. Each horizontal outlet face is one authored block square; square-root head scaling
     * matches {@link CaveRiverFloodRouting#rating} while retaining that model's explicit proxy-volume conversion. */
    public static SpillRating spillRating(Body body){return spillRating(body,body.capacity());}
    public static SpillRating spillRating(Body body,double storage){Objects.requireNonNull(body);if(body.stages.isEmpty()||body.discharge<=0||!Double.isFinite(storage)||storage<0||storage>body.capacity())throw new IllegalArgumentException("invalid staged body or storage");double left=storage,head=0,area=body.stages.getFirst().spillCells;for(int i=0;i<body.stages.size();i++){var layer=body.stages.get(i);int volume=layer.cells.size();if(left<=volume){double part=left/volume;head=i+part;int prior=i==0?layer.spillCells:body.stages.get(i-1).spillCells;area=prior+(layer.spillCells-prior)*part;break;}left-=volume;head=i+1;area=layer.spillCells;}double baseline=body.discharge*CaveRiverFloodRouting.VOLUME_PER_PROXY_TICK,event=baseline*area*Math.sqrt(head);return new SpillRating(area,head,baseline,event,baseline+event);}
    public synchronized Stats stats(){return new Stats(riverCount,reachCount,accepted,Map.copyOf(rejected));}
    public synchronized List<Diagnostic> diagnostics(){return List.copyOf(diagnostics);}
    private void reject(Gate gate,CaveRivers.River river,double arc,int x,int y,int z,CaveRivers.Column column){reject(gate);if(diagnostics.size()<32)diagnostics.add(new Diagnostic(gate,river.id(),arc,x,y,z,column==null?CaveRivers.Block.KEEP:column.at(y),column==null?CaveRivers.Block.KEEP:column.at(y-1),gate==Gate.HYDRAULIC_TRANSITION?transitionReason(column):gate.name().toLowerCase(Locale.ROOT)));}
    private void reject(Gate gate){rejected.merge(gate,1,Integer::sum);}private static long key(int x,int z){return(long)x<<32^(z&0xffffffffL);}
}
