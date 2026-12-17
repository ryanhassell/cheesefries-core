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
 * Joint-aligned avens enlarging real {@link CaveSolver.Type#SHAFT} connections between two paleo-stage passages.
 * The repaired final solver shaft volume and both two-block-high passage anchors remain the causal core. New AIR is cut
 * only from exact soluble host; present-flooded shafts are rejected rather than drained, and no stair or helical descent
 * is invented. The chamber follows the local structural joint but does not claim a traversable descent route.
 */
public final class InterlevelAvens {
    public enum Block {KEEP,SHELL,FLOOR,AIR}
    public enum Gate {DROP,ANCHORS,STAGES,PRESENT_WATER,VERTICAL_CORE,INSOLUBLE,ROOF,SOURCE_WATER,SOURCE_SOLID,
        OTHER_FEATURE,NO_CONNECTION,TOO_SMALL,OWNER_DISCOVERY,OVERLAP}
    public record Stats(int ownerTiles,int shafts,int candidates,int accepted,Map<Gate,Integer> rejected) {}
    public record Rejection(int shaft,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,int drop,
                            int upperSegment,int lowerSegment,int preservedVoxels,int newVoxels) {}
    /** Supported two-block-high position where the aven meets its named lower paleo-stage passage. */
    public record Landing(long bodyId,int x,int feetY,int z) {}
    public static final class Volume {
        public final int minX,maxX,minZ,maxZ,minY,maxY;private final byte[] blocks;
        private Volume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY,byte[] blocks){this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;this.blocks=blocks;}
        public Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;return Block.values()[blocks[index(x,y,z)]&255];}
        private int index(int x,int y,int z){return((y-minY)*(maxZ-minZ+1)+z-minZ)*(maxX-minX+1)+x-minX;}
        public int[] spans(int x,int z){if(x<minX||x>maxX||z<minZ||z>maxZ)return new int[0];var out=new ArrayList<Integer>();boolean held=false;
            for(int y=minY;y<=maxY+1;y++){boolean now=y<=maxY&&at(x,y,z)==Block.AIR;if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    }
    public record Body(long id,int shaft,int system,int upperSegment,int lowerSegment,int upperStage,int lowerStage,
                       int x,int z,int bottom,int top,double sourceRadius,double majorRadius,double minorRadius,double jointAngle,
                       double stageYears,int preservedVoxels,int newVoxels,Set<Long> coreColumns,
                       int upperX,int upperY,int upperZ,int lowerX,int lowerY,int lowerZ,
                       Volume volume,Set<Long> chunks,int ownerTileX,int ownerTileZ){
        public int drop(){return top-bottom;}public int minX(){return volume.minX;}public int maxX(){return volume.maxX;}
        public int minZ(){return volume.minZ;}public int maxZ(){return volume.maxZ;}public int minY(){return volume.minY;}public int maxY(){return volume.maxY;}
        public boolean coreColumn(int x,int z){return coreColumns.contains(columnKey(x,z));}
        public Landing lowerLanding(){return new Landing(id,lowerX,lowerY,lowerZ);}
    }
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}
    private record Anchors(int upper,int lower) {}
    private record Candidate(Body body,Rejection rejection) {}
    record Bounds(long id,int shaft,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}
    private record Ensured(long key) {}
    /** Discrete distinctness floor, not a calibrated dissolution volume: smaller cuts are visually just the parent shaft. */
    private static final int MIN_DROP=10,MAX_DROP=80,MIN_COVER=4,MIN_NEW=64,TILE=1024,OWNER_HALO=1,MAX_TILES=64,SHAFT_BIN=128,MAX_BODY_PAD=16;
    private static final int[][] DIR={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private final PlanetModel model;private final CaveSolver solver;private final SolverCarve carve;private final Map<Long,int[]> shaftsByOwner,shaftsByBin;
    private final Map<Long,List<Body>> byOwner=new ConcurrentHashMap<>(),byChunk=new ConcurrentHashMap<>();private final Map<Integer,Rejection> diagnostics=new ConcurrentHashMap<>();
    private final Set<Long> indexed=ConcurrentHashMap.newKeySet();private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(4096);private final EnumMap<Gate,Integer> rejected=new EnumMap<>(Gate.class);
    private int shaftsSeen,candidates,accepted;

    private InterlevelAvens(PlanetModel model){this.model=model;solver=CaveSolver.of(model);carve=SolverCarve.of(model);var owner=new HashMap<Long,List<Integer>>();var bin=new HashMap<Long,List<Integer>>();for(int shaft:solver.shaftSegments()){var s=solver.segment(shaft);int x=(int)Math.floor(s.x0()),z=(int)Math.floor(s.z0());owner.computeIfAbsent(ownerKey(0,ownerTile(x),ownerTile(z)),k->new ArrayList<>()).add(shaft);bin.computeIfAbsent(chunkKey(Math.floorDiv(x,SHAFT_BIN),Math.floorDiv(z,SHAFT_BIN)),k->new ArrayList<>()).add(shaft);}shaftsByOwner=freezeIndex(owner);shaftsByBin=freezeIndex(bin);}
    public static InterlevelAvens of(PlanetModel model){var held=model.derived(InterlevelAvens.class);return held!=null?held:model.derive(InterlevelAvens.class,new InterlevelAvens(model));}

    private void ensure(int worldX,int worldZ){long query=chunkKey(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(query)&(ensured.length()-1));var held=ensured.get(slot);if(held!=null&&held.key==query)return;
        synchronized(this){held=ensured.get(slot);if(held!=null&&held.key==query)return;if(model.config.topology()==PlanetConfig.Topology.BOUNDED){var p=model.grid.facePoint(worldX,worldZ);int side=model.config.side();int tx=(int)Math.floor((p.u()+1)*side*.5/TILE),tz=(int)Math.floor((p.v()+1)*side*.5/TILE);
            for(int dz=-OWNER_HALO;dz<=OWNER_HALO;dz++)for(int dx=-OWNER_HALO;dx<=OWNER_HALO;dx++)index(p.face(),tx+dx,tz+dz);}ensured.set(slot,new Ensured(query));}}
    private synchronized void index(int face,int tx,int tz){if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);if(face!=0||tx<0||tz<0||tx>=tiles||tz>=tiles)return;
        long owner=ownerKey(face,tx,tz);if(!indexed.add(owner))return;var made=byOwner.computeIfAbsent(owner,k->build(face,tx,tz));for(var b:made)for(long chunk:b.chunks)byChunk.compute(chunk,(k,old)->append(old,b));}
    private List<Body> build(int face,int tx,int tz){var out=new ArrayList<Body>();for(int shaft:shaftsByOwner.getOrDefault(ownerKey(face,tx,tz),new int[0])){var segment=solver.segment(shaft);shaftsSeen++;
        var result=candidate(segment);if(result.body==null){record(result.rejection);continue;}var body=result.body;if(!discoverable(body,face,tx,tz)){record(bodyRejection(body,Gate.OWNER_DISCOVERY));continue;}if(losesOverlap(body)){record(bodyRejection(body,Gate.OVERLAP));continue;}
        body=owned(body,tx,tz);out.add(body);accepted++;}return List.copyOf(out);}
    private Candidate candidate(CaveSolver.Segment shaft){int x=(int)Math.floor(shaft.x0()),z=(int)Math.floor(shaft.z0());int bottom=(int)Math.ceil(Math.min(shaft.y0(),shaft.y1())-.5),top=(int)Math.floor(Math.max(shaft.y0(),shaft.y1())-.5),drop=top-bottom;
        if(drop<MIN_DROP||drop>MAX_DROP)return refusal(shaft,Gate.DROP,x,bottom,z,null,null,drop,-1,-1,0,0);var anchors=anchors(shaft);if(anchors.upper<0||anchors.lower<0)return refusal(shaft,Gate.ANCHORS,x,bottom,z,null,null,drop,anchors.upper,anchors.lower,0,0);
        var upper=solver.segment(anchors.upper);var lower=solver.segment(anchors.lower);if(upper.stage()==lower.stage()||upper.stage()!=shaft.stage())return refusal(shaft,Gate.STAGES,x,top,z,null,null,drop,anchors.upper,anchors.lower,0,0);
        if(upper.water()!=CaveSolver.Water.AIR||lower.water()!=CaveSolver.Water.AIR||solver.table().headAt(x,z)>=bottom-1)return refusal(shaft,Gate.PRESENT_WATER,x,bottom,z,null,null,drop,anchors.upper,anchors.lower,0,0);
        var source=new SourceVolume();var core=coreColumns(source,x,z,bottom,top);if(!cardinalPair(core))return refusal(shaft,Gate.VERTICAL_CORE,x,bottom,z,null,null,drop,anchors.upper,anchors.lower,0,0);candidates++;
        double years=Math.min(solver.durationYears(upper.stage()),solver.durationYears(lower.stage())),sourceR=Math.max(1.2,shaft.hw0());double extra=Noise.clamp(1.4+Math.log1p(years/1000)*.55+drop*.025,2.2,6.5),major=sourceR+extra,minor=Math.max(sourceR+1,major*.68),angle=solver.jointAngles(x,(bottom+top)*.5,z)[0];
        int radius=(int)Math.ceil(major)+3,minX=x-radius,maxX=x+radius,minZ=z-radius,maxZ=z+radius,minY=bottom-2,maxY=top+2;var volume=new MutableVolume(minX,maxX,minZ,maxZ,minY,maxY);paint(volume,shaft,bottom,top,sourceR,major,minor,angle);var prior=priorOwnership(minX-1,minZ-1,maxX+1,maxZ+1);
        int preserved=0,added=0;for(int bz=minZ;bz<=maxZ;bz++)for(int bx=minX;bx<=maxX;bx++){var profile=model.lithology.profile(bx,bz);int ground=model.column(bx,bz).top(model.config.seaLevel());for(int y=minY;y<=maxY;y++)if(volume.at(bx,y,bz)==Block.AIR){
            byte old=source.at(bx,y,bz);if(old==SolverCarve.WATER)return refusal(shaft,Gate.SOURCE_WATER,bx,y,bz,Block.AIR,null,drop,anchors.upper,anchors.lower,preserved,added);if(old==SolverCarve.AIR){preserved++;continue;}
            if(old==SolverCarve.RIM)return refusal(shaft,Gate.SOURCE_SOLID,bx,y,bz,Block.AIR,null,drop,anchors.upper,anchors.lower,preserved,added);
            if(prior.ownsOrTouches(bx,y,bz))return refusal(shaft,Gate.OTHER_FEATURE,bx,y,bz,Block.AIR,null,drop,anchors.upper,anchors.lower,preserved,added);
            if(adjacentSourceWater(source,bx,y,bz))return refusal(shaft,Gate.SOURCE_WATER,bx,y,bz,Block.AIR,null,drop,anchors.upper,anchors.lower,preserved,added);
            if(y>=ground-MIN_COVER)return refusal(shaft,Gate.ROOF,bx,y,bz,Block.AIR,profile.at(y),drop,anchors.upper,anchors.lower,preserved,added);
            var unit=profile.at(y);if(!SolubleBeds.soluble(unit))return refusal(shaft,Gate.INSOLUBLE,bx,y,bz,Block.AIR,unit,drop,anchors.upper,anchors.lower,preserved,added);added++;}}
        if(added<MIN_NEW||added*4<preserved||!materialUpperWidening(volume,source,bottom,top))return refusal(shaft,Gate.TOO_SMALL,x,(bottom+top)/2,z,null,null,drop,anchors.upper,anchors.lower,preserved,added);shell(volume,source);
        for(int bz=minZ;bz<=maxZ;bz++)for(int bx=minX;bx<=maxX;bx++)for(int y=minY;y<=maxY;y++){Block q=volume.at(bx,y,bz);if((q==Block.SHELL||q==Block.FLOOR)&&prior.owns(bx,y,bz))return refusal(shaft,Gate.OTHER_FEATURE,bx,y,bz,q,null,drop,anchors.upper,anchors.lower,preserved,added);}
        var leak=openBoundary(volume,source);
        if(leak!=null)return refusal(shaft,leak[3]==1?Gate.SOURCE_WATER:Gate.NO_CONNECTION,leak[0],leak[1],leak[2],Block.AIR,null,drop,anchors.upper,anchors.lower,preserved,added);
        int[] upperJoin=connection(volume,source,anchors.upper,x,z,top-1,top+1,false),lowerJoin=connection(volume,source,anchors.lower,x,z,bottom-2,bottom,true);if(upperJoin==null||lowerJoin==null)return refusal(shaft,Gate.NO_CONNECTION,x,upperJoin==null?top:bottom,z,null,null,drop,anchors.upper,anchors.lower,preserved,added);
        if(airComponent(volume)!=volume.countAir())return refusal(shaft,Gate.NO_CONNECTION,x,(bottom+top)/2,z,null,null,drop,anchors.upper,anchors.lower,preserved,added);
        long id=featureId(shaft.index());var frozen=volume.freeze();var body=new Body(id,shaft.index(),shaft.system(),anchors.upper,anchors.lower,upper.stage(),lower.stage(),x,z,bottom,top,sourceR,major,minor,angle,years,preserved,added,Set.copyOf(core),
                upperJoin[0],upperJoin[1],upperJoin[2],lowerJoin[0],lowerJoin[1],lowerJoin[2],frozen,chunks(minX,maxX,minZ,maxZ),-1,-1);return new Candidate(body,null);}

    private void paint(MutableVolume v,CaveSolver.Segment shaft,int bottom,int top,double sourceR,double major,double minor,double angle){for(int z=v.minZ+1;z<v.maxZ;z++)for(int x=v.minX+1;x<v.maxX;x++)for(int y=bottom;y<=top;y++){double t=(y-bottom)/(double)Math.max(1,top-bottom),bulge=.35+.65*Math.max(Math.exp(-sq((t-.80)/.24)),.58*Math.exp(-sq((t-.12)/.20))),a=sourceR+(major-sourceR)*bulge,b=sourceR+(minor-sourceR)*bulge;
        double dx=x+.5-shaft.x0(),dz=z+.5-shaft.z0(),u=dx*Math.cos(angle)+dz*Math.sin(angle),w=-dx*Math.sin(angle)+dz*Math.cos(angle);if(u*u/(a*a)+w*w/(b*b)<=1)v.put(x,y,z,Block.AIR);}}
    private void shell(MutableVolume v,SourceVolume source){var air=new ArrayList<int[]>();for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR)air.add(new int[]{x,y,z});
        for(var p:air)for(var d:DIR){int x=p[0]+d[0],y=p[1]+d[1],z=p[2]+d[2];if(v.at(x,y,z)!=Block.KEEP||source.at(x,y,z)!=SolverCarve.KEEP)continue;v.put(x,y,z,d[1]<0?Block.FLOOR:Block.SHELL);}}
    private int[] openBoundary(MutableVolume v,SourceVolume source){for(int y=v.minY;y<=v.maxY;y++)for(int z=v.minZ;z<=v.maxZ;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR)for(var d:DIR){int nx=x+d[0],ny=y+d[1],nz=z+d[2];if(v.at(nx,ny,nz)!=Block.KEEP)continue;byte old=source.at(nx,ny,nz);if(old==SolverCarve.AIR||old==SolverCarve.ROCK||old==SolverCarve.RIM)continue;if(old==SolverCarve.WATER)return new int[]{nx,ny,nz,1};return new int[]{nx,ny,nz,0};}return null;}
    private int[] connection(MutableVolume v,SourceVolume source,int namedSegment,int x,int z,int minFeet,int maxFeet,boolean supported){for(int radius=0;radius<=8;radius++)for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++){if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;int bx=x+dx,bz=z+dz;for(int feet=minFeet;feet<=maxFeet;feet++){if(source.at(bx,feet,bz)!=SolverCarve.AIR||source.at(bx,feet+1,bz)!=SolverCarve.AIR)continue;if(v.at(bx,feet,bz)!=Block.AIR&&v.at(bx,feet+1,bz)!=Block.AIR)continue;if(!namedAnchorWitness(namedSegment,bx,feet,bz))continue;if(supported&&!compositeSolid(v,source,bx,feet-1,bz))continue;return new int[]{bx,feet,bz};}}return null;}
    /** Segment geometry establishes lineage; final SolverCarve AIR establishes the real two-block opening. */
    private boolean namedAnchorWitness(int segment,int x,int feetY,int z){var s=solver.segment(segment);double ex=s.x1()-s.x0(),ez=s.z1()-s.z0(),l2=ex*ex+ez*ez,t=l2<1e-9?0:Noise.clamp(((x+.5-s.x0())*ex+(z+.5-s.z0())*ez)/l2,0,1);double px=Noise.lerp(s.x0(),s.x1(),t),pz=Noise.lerp(s.z0(),s.z1(),t),axis=Noise.lerp(s.y0(),s.y1(),t),hw=Noise.lerp(s.hw0(),s.hw1(),t),hh=Noise.lerp(s.hh0(),s.hh1(),t),horizontal=hw*(1+SolverCarve.AMP)+.75,vertical=hh*(1+SolverCarve.AMP)+.75;return Math.hypot(x+.5-px,z+.5-pz)<=horizontal&&feetY+.5>=axis-vertical&&feetY+1.5<=axis+vertical;}
    private static boolean compositeSolid(MutableVolume v,SourceVolume source,int x,int y,int z){Block q=v.at(x,y,z);if(q==Block.SHELL||q==Block.FLOOR)return true;byte old=source.at(x,y,z);return q==Block.KEEP&&(old==SolverCarve.ROCK||old==SolverCarve.RIM);}
    private static boolean compositeSolid(Volume v,SourceVolume source,int x,int y,int z){Block q=v.at(x,y,z);if(q==Block.SHELL||q==Block.FLOOR)return true;byte old=source.at(x,y,z);return q==Block.KEEP&&(old==SolverCarve.ROCK||old==SolverCarve.RIM);}
    private static boolean compositeAir(Volume v,SourceVolume source,int x,int y,int z){Block q=v.at(x,y,z);return q==Block.AIR||q==Block.KEEP&&source.at(x,y,z)==SolverCarve.AIR;}
    /** Exact parent segments persisted when CaveSolver creates this A9 shaft. The lower parent may intentionally belong
     * to another system: the shaft itself inherits the upper parent's system and stage. */
    private Anchors anchors(CaveSolver.Segment shaft){return new Anchors(solver.shaftUpperSegment(shaft.index()),solver.shaftLowerSegment(shaft.index()));}
    private static Set<Long> coreColumns(SourceVolume source,int x,int z,int bottom,int top){var out=new HashSet<Long>();for(int bz=z-8;bz<=z+8;bz++)for(int bx=x-8;bx<=x+8;bx++){boolean all=true;for(int y=bottom;y<=top&&all;y++)all=source.at(bx,y,bz)==SolverCarve.AIR;if(all)out.add(columnKey(bx,bz));}return Set.copyOf(out);}
    private static boolean cardinalPair(Set<Long> columns){for(long q:columns){int x=(int)(q>>32),z=(int)q;for(var d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})if(columns.contains(columnKey(x+d[0],z+d[1])))return true;}return false;}
    /** Two adjacent columns each widened through at least two upper-dome levels prove a chamber, rather than isolated wall pixels. */
    private static boolean materialUpperWidening(MutableVolume volume,SourceVolume source,int bottom,int top){var columns=new HashSet<Long>();int lo=bottom+(top-bottom)/2;for(int z=volume.minZ;z<=volume.maxZ;z++)for(int x=volume.minX;x<=volume.maxX;x++){int levels=0;for(int y=lo;y<=top;y++)if(volume.at(x,y,z)==Block.AIR&&source.at(x,y,z)!=SolverCarve.AIR)levels++;if(levels>=2)columns.add(columnKey(x,z));}return cardinalPair(columns);}
    private static boolean adjacentSourceWater(SourceVolume source,int x,int y,int z){return source.at(x+1,y,z)==SolverCarve.WATER||source.at(x-1,y,z)==SolverCarve.WATER||source.at(x,y,z+1)==SolverCarve.WATER||source.at(x,y,z-1)==SolverCarve.WATER||source.at(x,y+1,z)==SolverCarve.WATER;}
    /** Candidate-local exact solver volumes. SolverCarve's public volume is chunk-scoped; this bounded memo avoids rebuilding
     * alternating chunks while retaining the final repaired AIR/WATER/RIM/ROCK authority. */
    private final class SourceVolume {private final Map<Long,SolverCarve.Volume> volumes=new HashMap<>();private final Set<Long> empty=new HashSet<>();
        byte at(int x,int y,int z){int cx=Math.floorDiv(x,16),cz=Math.floorDiv(z,16);long key=chunkKey(cx,cz);SolverCarve.Volume v=volumes.get(key);if(v==null&&!empty.contains(key)){v=carve.volume(cx*16,cz*16);if(v==null)empty.add(key);else volumes.put(key,v);}return v==null?SolverCarve.KEEP:v.code(x,y,z);}}
    private record PriorOwnership(List<CaveRegistry.System> systems){boolean owns(int x,int y,int z){for(var s:systems)if(s.owns(x,y,z))return true;return false;}
        boolean ownsOrTouches(int x,int y,int z){if(owns(x,y,z))return true;for(var d:DIR)if(owns(x+d[0],y+d[1],z+d[2]))return true;return false;}}
    private PriorOwnership priorOwnership(int minX,int minZ,int maxX,int maxZ){var registry=CaveRegistry.of(model);var systems=new ArrayList<CaveRegistry.System>();
        for(var type:CaveRegistry.CARVE_ORDER){if(type==CaveRegistry.Type.SOLVER)break;var system=registry.system(type);boolean touches=false;for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16)&&!touches;cz++)for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)if(system.touches(cx*16,cz*16)){touches=true;break;}if(touches)systems.add(system);}return new PriorOwnership(List.copyOf(systems));}
    private static int airComponent(MutableVolume v){long start=Long.MIN_VALUE;for(int y=v.minY;y<=v.maxY&&start==Long.MIN_VALUE;y++)for(int z=v.minZ;z<=v.maxZ&&start==Long.MIN_VALUE;z++)for(int x=v.minX;x<=v.maxX;x++)if(v.at(x,y,z)==Block.AIR){start=voxel(x,y,z);break;}if(start==Long.MIN_VALUE)return 0;
        var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();queue.add(start);seen.add(start);while(!queue.isEmpty()){long q=queue.removeFirst();int x=vx(q),y=vy(q),z=vz(q);for(var d:DIR){long n=voxel(x+d[0],y+d[1],z+d[2]);if(v.at(x+d[0],y+d[1],z+d[2])==Block.AIR&&seen.add(n))queue.addLast(n);}}return seen.size();}

    public Block code(int x,int y,int z){Block best=Block.KEEP;long id=Long.MAX_VALUE;for(var b:bodiesNear(x,z)){Block q=b.volume.at(x,y,z);if(q!=Block.KEEP&&b.id<id){best=q;id=b.id;}}return best;}
    public boolean claims(int x,int y,int z){return code(x,y,z)==Block.AIR;}public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public Body bodyAt(int x,int y,int z){Body best=null;for(var b:bodiesNear(x,z))if(b.volume.at(x,y,z)==Block.AIR&&(best==null||b.id<best.id))best=b;return best;}
    public int[] hollowSpans(int x,int z){var near=bodiesNear(x,z);if(near.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;for(var b:near)if(x>=b.minX()&&x<=b.maxX()&&z>=b.minZ()&&z<=b.maxZ()){lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}if(lo==Integer.MAX_VALUE)return new int[0];
        var out=new ArrayList<Integer>();boolean held=false;for(int y=lo;y<=hi+1;y++){boolean now=y<=hi&&claims(x,y,z);if(now&&!held){out.add(y);held=true;}else if(!now&&held){out.add(y-1);held=false;}}return out.stream().mapToInt(Integer::intValue).toArray();}
    public void forEachShielded(int minX,int minZ,Shield shield){var near=bodiesNear(minX,minZ);if(near.isEmpty())return;int lo=near.stream().mapToInt(Body::minY).min().orElse(0),hi=near.stream().mapToInt(Body::maxY).max().orElse(-1);for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=lo;y<=hi;y++)if(owns(x,y,z))shield.at(x,y,z);}
    /** Exact locator contract. Returns a supported AIR/AIR landing at the named lower passage, never a mid-shaft cell. */
    public int lowerLandingY(int x,int z){var source=new SourceVolume();for(var b:bodiesNear(x,z))if(b.lowerX==x&&b.lowerZ==z){int y=b.lowerY;if(compositeAir(b.volume,source,x,y,z)&&compositeAir(b.volume,source,x,y+1,z)&&compositeSolid(b.volume,source,x,y-1,z)&&namedAnchorWitness(b.lowerSegment,x,y,z))return y;}return Integer.MIN_VALUE;}
    public List<Body> bodiesNear(int x,int z){ensure(x,z);return byChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);if(count<1||count>MAX_TILES)throw new IllegalArgumentException("aven tile window exceeds 64");for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)index(face,x,z);
        var out=new HashMap<Long,Body>();for(int z=minTileZ;z<=maxTileZ;z++)for(int x=minTileX;x<=maxTileX;x++)for(var b:byOwner.getOrDefault(ownerKey(face,x,z),List.of()))out.put(b.id,b);return out.values().stream().sorted(Comparator.comparingLong(Body::id)).toList();}
    public List<Rejection> diagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ){bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);var out=new ArrayList<Rejection>();for(var d:diagnostics.values()){var s=solver.segment(d.shaft);int tx=ownerTile((int)Math.floor(s.x0())),tz=ownerTile((int)Math.floor(s.z0()));if(tx>=minTileX&&tx<=maxTileX&&tz>=minTileZ&&tz<=maxTileZ)out.add(d);}out.sort(Comparator.comparingInt(Rejection::shaft));return List.copyOf(out);}
    public Stats stats(){return new Stats(indexed.size(),shaftsSeen,candidates,accepted,Map.copyOf(rejected));}

    private int ownerTile(int world){return(int)Math.floor((world+model.config.side()*.5)/TILE);}
    private boolean discoverable(Body b,int face,int tx,int tz){if(face!=0)return false;for(long chunk:b.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;if(Math.abs(ownerTile(x)-tx)>OWNER_HALO||Math.abs(ownerTile(z)-tz)>OWNER_HALO)return false;}return true;}
    private boolean losesOverlap(Body body){var own=new Bounds(body.id,body.shaft,body.minX(),body.maxX(),body.minZ(),body.maxZ(),body.minY(),body.maxY());int minBX=Math.floorDiv(body.minX()-MAX_BODY_PAD,SHAFT_BIN),maxBX=Math.floorDiv(body.maxX()+MAX_BODY_PAD,SHAFT_BIN),minBZ=Math.floorDiv(body.minZ()-MAX_BODY_PAD,SHAFT_BIN),maxBZ=Math.floorDiv(body.maxZ()+MAX_BODY_PAD,SHAFT_BIN);for(int bz=minBZ;bz<=maxBZ;bz++)for(int bx=minBX;bx<=maxBX;bx++)for(int shaft:shaftsByBin.getOrDefault(chunkKey(bx,bz),new int[0])){if(shaft==body.shaft)continue;var other=potential(solver.segment(shaft));if(other!=null&&losesToLower(own,other))return true;}return false;}
    Bounds potential(CaveSolver.Segment shaft){int x=(int)Math.floor(shaft.x0()),z=(int)Math.floor(shaft.z0()),bottom=(int)Math.ceil(Math.min(shaft.y0(),shaft.y1())-.5),top=(int)Math.floor(Math.max(shaft.y0(),shaft.y1())-.5),drop=top-bottom;if(drop<MIN_DROP||drop>MAX_DROP)return null;
        var a=anchors(shaft);if(a.upper<0||a.lower<0)return null;double years=Math.min(solver.durationYears(solver.stage(a.upper)),solver.durationYears(solver.stage(a.lower))),r=Math.max(1.2,shaft.hw0()),major=r+Noise.clamp(1.4+Math.log1p(years/1000)*.55+drop*.025,2.2,6.5);int pad=(int)Math.ceil(major)+3;
        return new Bounds(featureId(shaft.index()),shaft.index(),x-pad,x+pad,z-pad,z+pad,bottom-2,top+2);}
    static boolean intersects(Bounds a,Bounds b){return a.maxX>=b.minX&&b.maxX>=a.minX&&a.maxZ>=b.minZ&&b.maxZ>=a.minZ&&a.maxY>=b.minY&&b.maxY>=a.minY;}
    static boolean losesToLower(Bounds own,Bounds other){return own.shaft!=other.shaft&&other.id<own.id&&intersects(own,other);}
    private Candidate refusal(CaveSolver.Segment s,Gate gate,int x,int y,int z,Block block,Lithology.Unit unit,int drop,int upper,int lower,int preserved,int added){return new Candidate(null,new Rejection(s.index(),gate,x,y,z,block,unit,drop,upper,lower,preserved,added));}
    private static Rejection bodyRejection(Body b,Gate gate){return new Rejection(b.shaft,gate,b.x,b.bottom,b.z,null,null,b.drop(),b.upperSegment,b.lowerSegment,b.preservedVoxels,b.newVoxels);}
    private void record(Rejection r){diagnostics.put(r.shaft,r);rejected.merge(r.gate,1,Integer::sum);}
    private static long featureId(int shaft){return Noise.mix(shaft^0x4156_454E_4C45_5645L);}
    private static Body owned(Body b,int tx,int tz){return new Body(b.id,b.shaft,b.system,b.upperSegment,b.lowerSegment,b.upperStage,b.lowerStage,b.x,b.z,b.bottom,b.top,b.sourceRadius,b.majorRadius,b.minorRadius,b.jointAngle,b.stageYears,b.preservedVoxels,b.newVoxels,b.coreColumns,b.upperX,b.upperY,b.upperZ,b.lowerX,b.lowerY,b.lowerZ,b.volume,b.chunks,tx,tz);}
    private static List<Body> append(List<Body> old,Body b){if(old==null)return List.of(b);for(var q:old)if(q.id==b.id)return old;var out=new ArrayList<>(old);out.add(b);out.sort(Comparator.comparingLong(Body::id));return List.copyOf(out);}
    private static Map<Long,int[]> freezeIndex(Map<Long,List<Integer>> source){var out=new HashMap<Long,int[]>();for(var e:source.entrySet())out.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());return Map.copyOf(out);}
    private static Set<Long> chunks(int minX,int maxX,int minZ,int maxZ){var out=new HashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(chunkKey(x,z));return Set.copyOf(out);}
    private static double sq(double x){return x*x;}private static long ownerKey(int face,int x,int z){return((long)face<<42)^((long)x<<21)^(z&0x1fffffL);}private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);}private static int vx(long v){int x=(int)(v>>38);return x>=0x2000000?x-0x4000000:x;}private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return z>=0x2000000?z-0x4000000:z;}private static int vy(long v){return(int)(v&0xfff)-2048;}
    private static final class MutableVolume {final int minX,maxX,minZ,maxZ,minY,maxY,nx,nz;final byte[] blocks;MutableVolume(int minX,int maxX,int minZ,int maxZ,int minY,int maxY){this.minX=minX;this.maxX=maxX;this.minZ=minZ;this.maxZ=maxZ;this.minY=minY;this.maxY=maxY;nx=maxX-minX+1;nz=maxZ-minZ+1;blocks=new byte[nx*nz*(maxY-minY+1)];}
        int index(int x,int y,int z){return((y-minY)*nz+z-minZ)*nx+x-minX;}Block at(int x,int y,int z){if(x<minX||x>maxX||z<minZ||z>maxZ||y<minY||y>maxY)return Block.KEEP;return Block.values()[blocks[index(x,y,z)]&255];}void put(int x,int y,int z,Block b){if(x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ&&y>=minY&&y<=maxY)blocks[index(x,y,z)]=(byte)b.ordinal();}
        int countAir(){int n=0;for(byte b:blocks)if(Block.values()[b&255]==Block.AIR)n++;return n;}Volume freeze(){return new Volume(minX,maxX,minZ,maxZ,minY,maxY,blocks.clone());}}
}
