package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.*;

/** Exact source geometry for open flood routing. Observation only: it never places water. */
public final class CaveRiverRoutedReaches {
    public record Cell(int x,int y,int z) {
    }
    public record Outlet(Cell upstream,int dx,int dz,List<Cell> receiverPath) {
        public Outlet {
            receiverPath=List.copyOf(receiverPath);
        }
    }
    public record Evidence(long riverId,long courseId,int lowerVertex,int upperVertex,int headCell,
    CaveRiverFloodRouting.Control control,List<List<CaveRiverRoutedReaches.Cell>> layers,List<List<Outlet>> outlets,CaveRiverFloodRouting.Reach routing) {
        public Evidence {
            layers=layers.stream().map(List::copyOf).toList();
            outlets=outlets.stream().map(List::copyOf).toList();
        }
    }
    public record Diagnostic(long riverId,int vertex,String reason,int x,int y,int z) {
    }
    private record V(int x,int y,int z) {
    }
    private record Face(int x,int y,int z,int dx,int dz) {
    }
    /** One hydraulically independent course. Branch arc zero is its real trunk confluence. */
    private record CourseView(CaveRivers.River river,CaveRivers.Branch branch) {
        long courseId() {return branch==null?river.id():branch.id();}
        int face() {return river.face();}
        int vertices() {return branch==null?river.vertices():branch.vertices();}
        double x(int i) {return branch==null?river.x(i):branch.x(i);}
        double z(int i) {return branch==null?river.z(i):branch.z(i);}
        double s(int i) {return branch==null?river.s(i):branch.s(i);}
        int level(int i) {return branch==null?river.level(i):branch.level(i);}
        double length() {return branch==null?river.length():branch.length();}
        double discharge() {return branch==null?river.discharge():branch.discharge();}
        List<CaveRivers.Opening> openings() {return branch==null?river.openings():branch.openings();}
        boolean isBranch() {return branch!=null;}
    }
    private static final int[][] D = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final PlanetModel model;
    private final CaveRivers rivers;
    private final List<Diagnostic> diagnostics=new ArrayList<>();
    private final Map<Long,List<CaveRegistry.System>> foreign=new HashMap<>();
    private final Set<Long> builtRivers=ConcurrentHashMap.newKeySet(),preparedChunks=ConcurrentHashMap.newKeySet();
    private final Map<Long,List<Evidence>> byChunk=new ConcurrentHashMap<>();
    private CaveRiverRoutedReaches(PlanetModel model) {
        this.model=model;
        rivers=model.caveRivers();
    }
    public static CaveRiverRoutedReaches of(PlanetModel model) {
        var held=model.derived(CaveRiverRoutedReaches.class);
        return held!=null?held:model.derive(CaveRiverRoutedReaches.class,new CaveRiverRoutedReaches(model));
    }
    public synchronized List<Evidence> inTiles(int face,int x0,int z0,int x1,int z1) {
        var out=new ArrayList<Evidence>();
        for(var river:rivers.riversInTiles(face,x0,z0,x1,z1))for(int i=1;
        i<river.vertices()-1;
        i++)if(river.level(i)>river.level(i-1)) {
            var e=build(new CourseView(river,null),i);
            if(e!=null)out.add(e);
        }
        return out.stream().sorted(Comparator.comparingLong(Evidence::riverId).thenComparingInt(Evidence::lowerVertex)).toList();
    }
    /** Bounded branch-only inventory. Existing trunk inventory semantics remain unchanged. */
    public synchronized List<Evidence> branchInTiles(int face,int x0,int z0,int x1,int z1) {
        var out=new ArrayList<Evidence>();
        for(var river:rivers.riversInTiles(face,x0,z0,x1,z1))for(var branch:river.branches()) {
            var course=new CourseView(river,branch);
            for(int i=1;i<course.vertices()-1;i++)if(course.level(i)>course.level(i-1)) {
                var evidence=build(course,i);
                if(evidence!=null)out.add(evidence);
            }
        }
        return out.stream().sorted(Comparator.comparingLong(Evidence::riverId)
            .thenComparingLong(Evidence::courseId).thenComparingInt(Evidence::lowerVertex)).toList();
    }
    /** Generation/async preparation only. Bounded 3x3-chunk sampling discovers rivers physically touching this chunk. */
    public synchronized List<Evidence> prepareChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");
        long query=chunkKey(Math.floorDiv(minX,16),Math.floorDiv(minZ,16));
        if(!preparedChunks.contains(query)) {
            var found=new HashMap<Long,CaveRivers.River>();
            for (int z=minZ-16; z<minZ+32; z++)for (int x=minX-16; x<minX+32; x++) {
                var c=rivers.column(x,z);
                if(c!=null&&c.river!=null)found.put(c.river.id(),c.river);
            }
            for(var river:found.values())indexRiver(river);
            // Publish readiness only after every discovered river completed. An exception leaves this chunk retryable.
            preparedChunks.add(query);
        }
        return cachedNearChunk(minX,minZ);
    }
    /** Runtime-safe read. It never discovers rivers or constructs geometry; callers must arrange prepareChunk earlier. */
    public List<Evidence> cachedNearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");
        return byChunk.getOrDefault(chunkKey(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of());
    }
    public boolean prepared(int minX,int minZ) {
        return preparedChunks.contains(chunkKey(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));
    }
    private void indexRiver(CaveRivers.River river) {
        if(builtRivers.contains(river.id()))return;
        var pending=new HashMap<Long,List<Evidence>>();
        for(int i=1;
        i<river.vertices()-1;
        i++)if(river.level(i)>river.level(i-1)) {
            var evidence=build(new CourseView(river,null),i);
            if(evidence==null)continue;
            for(long chunk:evidenceChunks(evidence))pending.compute(chunk,(k,old)->append(old,evidence));
        }
        for(var branch:river.branches()) {
            var course=new CourseView(river,branch);
            for(int i=1;i<course.vertices()-1;i++)if(course.level(i)>course.level(i-1)) {
                var evidence=build(course,i);
                if(evidence==null)continue;
                for(long chunk:evidenceChunks(evidence))pending.compute(chunk,(k,old)->append(old,evidence));
            }
        }
        // Geometry and all chunk memberships are complete before either evidence or the built marker becomes visible.
        for(var entry:pending.entrySet())byChunk.compute(entry.getKey(),(k,old)->appendAll(old,entry.getValue()));
        builtRivers.add(river.id());
    }
    /** Bounded diagnostic for one known trunk transition; does not enumerate any other candidate geometry. */
    public synchronized Evidence inspect(int face,int x0,int z0,int x1,int z1,long riverId,int vertex) {
        for(var river:rivers.riversInTiles(face,x0,z0,x1,z1))if(river.id()==riverId) {
            var course=new CourseView(river,null);
            if(vertex<=0||vertex>=course.vertices()||course.level(vertex)<=course.level(vertex-1))
                return reject(course,vertex,"not a persisted upward level transition",0,0,0);
            return build(course,vertex);
        }
        return null;
    }
    /** Bounded diagnostic for one exact branch transition. */
    public synchronized Evidence inspectBranch(int face,int x0,int z0,int x1,int z1,long riverId,long branchId,int vertex) {
        for(var river:rivers.riversInTiles(face,x0,z0,x1,z1))if(river.id()==riverId)
            for(var branch:river.branches())if(branch.id()==branchId) {
                var course=new CourseView(river,branch);
                if(vertex<=0||vertex>=course.vertices()||course.level(vertex)<=course.level(vertex-1))
                    return reject(course,vertex,"not a persisted upward branch level transition",0,0,0);
                return build(course,vertex);
            }
        return null;
    }
    public synchronized List<Diagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }
    private Evidence build(CourseView course,int upper) {
        var river=course.river();
        var head=course.openings().stream().filter(o->o.kind()==CaveRivers.Opening.HEAD).findFirst().orElse(null);
        if(head==null)return reject(course,upper,"no persisted HEAD",0,0,0);
        int headCell;
        if(course.isBranch())headCell=course.branch().headCell();
        else {
            var hw=rivers.world(course.face(),head.x(),head.z());
            headCell=model.grid.cellAt(hw[0],hw[1]);
        }
        double controlArc=(course.s(upper-1)+course.s(upper))*.5;
        double lx=(course.x(upper-1)+course.x(upper))*.5;
        double lz=(course.z(upper-1)+course.z(upper))*.5;
        double[] p=rivers.world(course.face(),lx,lz);
        int ox=(int)Math.floor(p[0]),oz=(int)Math.floor(p[1]),base=course.level(upper);
        var controlColumn=rivers.column(ox,oz);
        if(controlColumn==null||controlColumn.river==null||controlColumn.river.id()!=river.id()
                ||controlColumn.courseId!=course.courseId())
            return reject(course,upper,"control lacks exact owning course",ox,base,oz);

        var layers=new ArrayList<List<Cell>>();
        var outletLayers=new ArrayList<List<Outlet>>();
        var areas=new ArrayList<Integer>();
        Set<V> prior=Set.of();
        var allowed=faces(course,controlArc,ox,oz,base,base,true,prior);
        outletLayers.add(List.copyOf(allowed.values()));
        areas.add(allowed.size());
        if(areas.getFirst()==0)
            return reject(course,upper,"control lacks final WATER/FALLING crossing",ox,base,oz);

        for(int h=1;h<=3;h++) {
            int y=base+h;
            var seed=findSeed(course,controlArc,upper,y,prior);
            if(seed==null)break;
            var seen=new HashSet<V>();
            var queue=new ArrayDeque<V>();
            seen.add(seed);queue.add(seed);
            boolean bad=false;
            var stageFaces=faces(course,controlArc,ox,oz,base,y,false,prior);
            String badReason="";
            V problem=seed;
            while(!queue.isEmpty()&&seen.size()<120000) {
                var at=queue.removeFirst();
                if(foreignOwns(at.x,at.y,at.z)) {
                    bad=true;badReason="foreign owner in stage";problem=at;break;
                }
                for(var direction:D) {
                    int x=at.x+direction[0],z=at.z+direction[1];
                    var column=rivers.column(x,z);problem=new V(x,y,z);
                    if(exactCourse(course,column)&&column.s<controlArc) {
                        if(column.at(y)==CaveRivers.Block.AIR
                                &&!stageFaces.containsKey(new Face(at.x,at.y,at.z,direction[0],direction[1]))) {
                            bad=true;badReason="uncounted downstream AIR face code="+column.at(y)+" arc="+column.s;
                        }
                        continue;
                    }
                    if(!exactCourse(course,column)) {
                        bad=true;badReason="null/foreign course neighbor";break;
                    }
                    if(column.at(y)!=CaveRivers.Block.AIR) {
                        if(!solid(column.at(y))) {
                            bad=true;badReason="non-solid boundary code="+column.at(y);
                        }
                        continue;
                    }
                    if(foreignOwns(x,y,z)) {
                        bad=true;badReason="foreign owner at AIR neighbor";break;
                    }
                    if(!(solid(column.at(y-1))||prior.contains(new V(x,y-1,z)))) {
                        bad=true;badReason="unsupported AIR below="+column.at(y-1);break;
                    }
                    if(column.s<controlArc||column.s-course.s(upper)>96) {
                        bad=true;badReason="outside reach arc="+column.s+" control="+controlArc;break;
                    }
                    var next=new V(x,y,z);
                    if(seen.add(next))queue.add(next);
                }
                if(bad)break;
            }
            if(bad)return reject(course,upper,badReason,problem.x,problem.y,problem.z);
            if(!queue.isEmpty()||seen.size()>=120000)
                return reject(course,upper,"volume cap",seed.x,y,seed.z);
            if(seen.size()<16)return reject(course,upper,"stage too small",seed.x,y,seed.z);
            var connected=stageFaces.entrySet().stream()
                .filter(e->seen.contains(new V(e.getKey().x,e.getKey().y,e.getKey().z)))
                .map(Map.Entry::getValue).toList();
            outletLayers.add(connected);
            int area=areas.getLast()+connected.size();
            if(area<areas.getLast())return reject(course,upper,"outlet throat narrows",ox,y,oz);
            areas.add(area);
            layers.add(seen.stream().sorted(Comparator.comparingInt(V::x).thenComparingInt(V::z))
                .map(v->new Cell(v.x,v.y,v.z)).toList());
            prior=seen;
        }
        if(layers.isEmpty())return null;

        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,
            ox,base,oz,river.id(),false,areas);
        double downstream=controlArc,upstream=controlArc;
        for(var layer:layers)for(var cell:layer) {
            var column=rivers.column(cell.x(),cell.z());
            if(exactCourse(course,column))upstream=Math.max(upstream,column.s);
        }
        var volume=layers.stream().map(List::size).toList();
        int lag=(int)Math.ceil(Math.max(0,course.length()-upstream)
            /(.35+.22*Math.sqrt(course.discharge()))*20);
        long routingId=course.isBranch()
            ?Noise.mix(river.id()^course.courseId()^upper^0xB4A67EAC4L)
            :Noise.mix(river.id()^upper);
        var routing=new CaveRiverFloodRouting.Reach(routingId,river.id(),headCell,downstream,upstream,
            course.discharge(),lag,volume,control);
        return new Evidence(river.id(),course.courseId(),upper-1,upper,headCell,control,layers,outletLayers,routing);
    }

    private V findSeed(CourseView course,double control,int vertex,int y,Set<V> prior) {
        var point=rivers.world(course.face(),course.x(vertex),course.z(vertex));
        int centreX=(int)Math.floor(point[0]),centreZ=(int)Math.floor(point[1]);
        for(int radius=0;radius<=18;radius++)for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
            int x=centreX+dx,z=centreZ+dz;var column=rivers.column(x,z);
            if(exactCourse(course,column)&&column.s>=control&&column.at(y)==CaveRivers.Block.AIR
                    &&(solid(column.at(y-1))||prior.contains(new V(x,y-1,z))))return new V(x,y,z);
        }
        return null;
    }

    private Map<Face,Outlet> faces(CourseView course,double control,int x,int z,int base,int y,
                                   boolean baseline,Set<V> prior) {
        var out=new HashMap<Face,Outlet>();
        for(int dz=-12;dz<=12;dz++)for(int dx=-12;dx<=12;dx++) {
            var column=rivers.column(x+dx,z+dz);
            if(!exactCourse(course,column)||column.s<control||foreignOwns(x+dx,y,z+dz))continue;
            for(var direction:D) {
                int nx=x+dx+direction[0],nz=z+dz+direction[1];var neighbor=rivers.column(nx,nz);
                if(!exactCourse(course,neighbor)||neighbor.s>=control||foreignOwns(nx,y,nz))continue;
                List<Cell> path=baseline&&water(column.at(y))&&water(neighbor.at(y))
                    ?List.of(new Cell(nx,y,nz))
                    :!baseline&&column.at(y)==CaveRivers.Block.AIR&&neighbor.at(y)==CaveRivers.Block.AIR
                        &&(solid(column.at(y-1))||prior.contains(new V(x+dx,y-1,z+dz)))
                            ?receiver(course,control,nx,nz,base,y):List.of();
                if(!path.isEmpty()) {
                    var face=new Face(x+dx,y,z+dz,direction[0],direction[1]);
                    out.put(face,new Outlet(new Cell(face.x,face.y,face.z),face.dx,face.dz,path));
                }
            }
        }
        return Map.copyOf(out);
    }

    private List<Cell> receiver(CourseView course,double control,int sx,int sz,int base,int top) {
        var queue=new ArrayDeque<V>();var parent=new HashMap<V,V>();var start=new V(sx,top,sz);
        queue.add(start);parent.put(start,null);
        while(!queue.isEmpty()&&parent.size()<=2048) {
            var at=queue.removeFirst();
            if(Math.abs(at.x-sx)>24||Math.abs(at.z-sz)>24||at.y<base-16)continue;
            var column=rivers.column(at.x,at.z);
            if(!exactCourse(course,column)||column.s>=control||foreignOwns(at.x,at.y,at.z))continue;
            var code=column.at(at.y);
            if(at.y<=base&&water(code)) {
                var path=new ArrayList<Cell>();
                for(V held=at;held!=null;held=parent.get(held))path.add(new Cell(held.x,held.y,held.z));
                Collections.reverse(path);return List.copyOf(path);
            }
            if(code!=CaveRivers.Block.AIR&&code!=CaveRivers.Block.FALLING)continue;
            var down=new V(at.x,at.y-1,at.z);
            if(!parent.containsKey(down)){parent.put(down,at);queue.add(down);}
            for(var direction:D) {
                var next=new V(at.x+direction[0],at.y,at.z+direction[1]);
                if(!parent.containsKey(next)){parent.put(next,at);queue.add(next);}
            }
        }
        return List.of();
    }

    private boolean exactCourse(CourseView course,CaveRivers.Column column) {
        return column!=null&&column.river!=null&&column.river.id()==course.river().id()
            &&column.courseId==course.courseId();
    }

    private Evidence reject(CourseView course,int vertex,String reason,int x,int y,int z) {
        if(diagnostics.size()<64)diagnostics.add(new Diagnostic(course.river().id(),vertex,
            (course.isBranch()?"branch "+Long.toUnsignedString(course.courseId())+": ":"")+reason,x,y,z));
        return null;
    }
    private boolean foreignOwns(int x,int y,int z) {
        int cx=Math.floorDiv(x,16),cz=Math.floorDiv(z,16);
        long key=(long)cx<<32^(cz&0xffffffffL);
        var systems=foreign.computeIfAbsent(key,k-> {
            var out=new ArrayList<CaveRegistry.System>();
            for(var s:CaveRegistry.of(model).systems())if(s.type()!=CaveRegistry.Type.CAVE_RIVER&&s.type()!=CaveRegistry.Type.BACKGROUND_POROSITY&&s.touches(cx*16,cz*16))out.add(s);
            return List.copyOf(out);
        }
        );
        for(var s:systems)if(s.owns(x,y,z))return true;
        return false;
    }
    private static boolean water(CaveRivers.Block b) {
        return b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;
    }
    private static boolean solid(CaveRivers.Block b) {
        return b==CaveRivers.Block.WALL||b==CaveRivers.Block.SEAL||b==CaveRivers.Block.GRAVEL||b==CaveRivers.Block.CLAY||b==CaveRivers.Block.RIM||water(b);
    }
    private static long chunkKey(int x,int z) {
        return(long)x<<32^(z&0xffffffffL);
    }
    /** Every chunk containing an authoritative stage, outlet face, receiver route, or named control. */
    private static Set<Long> evidenceChunks(Evidence evidence) {
        var chunks=new HashSet<Long>();
        chunks.add(chunkKey(Math.floorDiv(evidence.control().x(),16),Math.floorDiv(evidence.control().z(),16)));
        for(var layer:evidence.layers())for(var cell:layer)
            chunks.add(chunkKey(Math.floorDiv(cell.x(),16),Math.floorDiv(cell.z(),16)));
        for(var layer:evidence.outlets())for(var outlet:layer) {
            var upstream=outlet.upstream();
            chunks.add(chunkKey(Math.floorDiv(upstream.x(),16),Math.floorDiv(upstream.z(),16)));
            for(var cell:outlet.receiverPath())
                chunks.add(chunkKey(Math.floorDiv(cell.x(),16),Math.floorDiv(cell.z(),16)));
        }
        return Set.copyOf(chunks);
    }
    private static List<Evidence> append(List<Evidence> old,Evidence value) {
        if(old==null)return List.of(value);
        for(var held:old)if(held.routing.id()==value.routing.id())return old;
        var out=new ArrayList<>(old);
        out.add(value);
        out.sort(Comparator.comparingLong(e->e.routing.id()));
        return List.copyOf(out);
    }
    private static List<Evidence> appendAll(List<Evidence> old,List<Evidence> values) {
        var result=old;for(var value:values)result=append(result,value);return result;
    }
}
