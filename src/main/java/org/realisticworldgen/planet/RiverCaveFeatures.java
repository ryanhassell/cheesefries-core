package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Large rooms made by an existing modeled cave river: broad phreatic lakes and tall waterfall shafts. */
public final class RiverCaveFeatures {
    public enum Type {LAKE_CHAMBER,FALL_SHAFT,HEAD_PIT}
    public enum Block {KEEP,SHELL,FLOOR,BANK,AIR,WATER,FALLING}
    public enum Gate {NO_LAKE_REACH,NO_HEADLOSS,WATER_OR_WETLAND,OTHER_COURSE,INSOLUBLE,GROUNDWATER_HEAD,ROOF,
        TOO_SMALL,NO_SOURCE_CONNECTION,NO_HEAD_PIT,OWNER_DISCOVERY,OVERLAP}
    public record Stats(int ownerTiles,int candidates,int acceptedLakes,int acceptedFalls,int acceptedHeadPits,Map<Gate,Integer> rejected) {}
    public enum FallPart {LOWER_POOL,SHAFT,SPILLWAY,CONNECTION_AIR,DRY_CHAMBER}
    /** First exact voxel that rejected one proposed fall host, plus the nearest soluble package in its coarse column. */
    public record HostWitness(int x,int y,int z,FallPart part,Lithology.Unit unit,int packageLow,int packageHigh) {}
    /** One of the at most six fallAt trials, including the actual proposed body dimensions. */
    public record FallTrial(int lowerVertex,int upperVertex,int drop,double reach,double along,double across,
                            int floor,int roof,Gate gate,HostWitness witness) {}
    /** Exact fall-supply and fall-only acceptance funnel for one final cave-river profile. */
    public record FallDiagnostic(long courseId,CaveRivers.HeadBudget headBudget,int candidateWindows,
                                 int bestDrop,double bestReach,int lowerVertex,int upperVertex,
                                 boolean accepted,long featureId,Map<Gate,Integer> rejected,List<FallTrial> trials) {}
    private static final class FallAttempt {
        Gate gate;HostWitness witness;double along,across;int floor,roof;
    }
    /** Immutable local roof of optional dry fall-chamber air; compulsory water and connections ignore this cap. */
    public static final class FallCeilings {
        private static final FallCeilings NONE=new FallCeilings(Map.of());
        private final Map<Long,Integer> byColumn;
        private FallCeilings(Map<Long,Integer> byColumn){this.byColumn=Map.copyOf(byColumn);}
        private int at(int x,int z,int fallback){return byColumn.getOrDefault(columnKey(x,z),fallback);}
        public int columns(){return byColumn.size();}
        public int minimum(){return byColumn.values().stream().mapToInt(Integer::intValue).min().orElse(Integer.MIN_VALUE);}
        public int maximum(){return byColumn.values().stream().mapToInt(Integer::intValue).max().orElse(Integer.MIN_VALUE);}
    }
    public record Body(long id,Type type,long courseId,int head,double discharge,double x,double z,
                       double tx,double tz,double along,double across,int floor,int roof,
                       int inletX,int inletY,int inletZ,int outletX,int outletY,int outletZ,
                       int minX,int maxX,int minZ,int maxZ,int minY,int maxY,double length,
                       CaveRivers.SedimentSupply sedimentSupply,FallCeilings dryCeilings,
                       boolean glowHabitat,Set<Long> chunks,int ownerTileX,int ownerTileZ) {
        /** CaveRivers vertices are downstream-first: this is the lake/shaft's lower exit. */
        public int downstreamX(){return inletX;}public int downstreamY(){return inletY;}public int downstreamZ(){return inletZ;}
        /** Higher upstream river connection feeding this body. */
        public int upstreamX(){return outletX;}public int upstreamY(){return outletY;}public int upstreamZ(){return outletZ;}
        /** Local cap of optional chamber air. Compulsory pool/chute/connection geometry remains authoritative above it. */
        public int dryCeiling(int x,int z){return dryCeilings.at(x,z,roof);}
    }
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}

    private static final int TILE=1024,OWNER_HALO=2;
    private final PlanetModel model;
    private final CaveRivers rivers;
    private final SolubleBeds beds;
    private final WaterTable table;
    private final Map<Long,List<Body>> bodiesByOwner=new ConcurrentHashMap<>();
    private final Map<Long,List<Body>> bodiesByChunk=new ConcurrentHashMap<>();
    private final Map<Long,FallDiagnostic> fallDiagnostics=new ConcurrentHashMap<>();
    private final Set<Long> indexed=ConcurrentHashMap.newKeySet();
    private record Ensured(long key) {}
    private record HeldCodes(long key,Codes codes) {}
    private final AtomicReferenceArray<Ensured> ensured=new AtomicReferenceArray<>(8192);
    private final AtomicReferenceArray<HeldCodes> codeCache=new AtomicReferenceArray<>(8192);
    private int candidates,acceptedLakes,acceptedFalls,acceptedHeadPits;
    private final Map<Gate,Integer> gates=new java.util.EnumMap<>(Gate.class);
    public static final class Codes {
        public final int minX,minZ,minY,maxY;private final byte[] values;
        private Codes(int minX,int minZ,int minY,int maxY,byte[] values){this.minX=minX;this.minZ=minZ;this.minY=minY;this.maxY=maxY;this.values=values;}
        public Block at(int x,int y,int z){if(values==null||x<minX||x>=minX+16||z<minZ||z>=minZ+16||y<minY||y>maxY)return Block.KEEP;
            return Block.values()[values[((y-minY)*16+z-minZ)*16+x-minX]&255];}
    }

    private RiverCaveFeatures(PlanetModel model) {
        this.model=model;rivers=model.caveRivers();beds=SolubleBeds.of(model);table=WaterTable.of(model);
    }
    public static RiverCaveFeatures of(PlanetModel model) {
        var held=model.derived(RiverCaveFeatures.class);
        return held!=null?held:model.derive(RiverCaveFeatures.class,new RiverCaveFeatures(model));
    }

    private void ensure(int worldX,int worldZ) {
        long query=chunkKey(Math.floorDiv(worldX,16),Math.floorDiv(worldZ,16));int slot=(int)(Noise.mix(query)&(ensured.length()-1));
        var held=ensured.get(slot);if(held!=null&&held.key==query)return;
        ensureSlow(worldX,worldZ,query);
    }
    private synchronized void ensureSlow(int worldX,int worldZ,long query) {
        int slot=(int)(Noise.mix(query)&(ensured.length()-1));var held=ensured.get(slot);if(held!=null&&held.key==query)return;
        if(model.config.topology()!=PlanetConfig.Topology.BOUNDED){ensured.set(slot,new Ensured(query));return;}
        var p=model.grid.facePoint(worldX,worldZ);int face=p.face(),side=model.config.side();
        double lx=(p.u()+1)*side*.5,lz=(p.v()+1)*side*.5;
        int tx=(int)Math.floor(lx/TILE),tz=(int)Math.floor(lz/TILE);
        for(int dz=-OWNER_HALO;dz<=OWNER_HALO;dz++)for(int dx=-OWNER_HALO;dx<=OWNER_HALO;dx++)index(face,tx+dx,tz+dz);
        ensured.set(slot,new Ensured(query));
    }
    private synchronized void index(int face,int tx,int tz) {
        if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return;
        int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);
        if(tx<0||tz<0||tx>=tiles||tz>=tiles)return;
        long owner=ownerKey(face,tx,tz);if(!indexed.add(owner))return;
        var made=bodiesByOwner.computeIfAbsent(owner,k->build(face,tx,tz));
        for(var body:made)for(long chunk:body.chunks)
            bodiesByChunk.compute(chunk,(k,old)->append(old,body));
    }
    private static List<Body> append(List<Body> old,Body body) {
        if(old==null)return List.of(body);for(var held:old)if(held.id==body.id)return old;
        var out=new ArrayList<>(old);out.add(body);out.sort(java.util.Comparator.comparingLong(Body::id));return List.copyOf(out);
    }
    private List<Body> build(int face,int tx,int tz) {
        var out=new ArrayList<Body>();
        for(var river:rivers.tileRivers(face,tx,tz)) {
            candidates+=3;
            Body lake=lake(river),fall=fall(river),pit=headPit(river);
            if(pit!=null&&fall!=null&&Math.hypot(pit.x-fall.x,pit.z-fall.z)<pit.along+fall.along){reject(Gate.OVERLAP);rejectAcceptedFall(river.id(),Gate.OVERLAP);fall=null;}
            if(pit!=null&&lake!=null&&Math.hypot(pit.x-lake.x,pit.z-lake.z)<pit.along+lake.along){reject(Gate.OVERLAP);lake=null;}
            if(lake!=null&&fall!=null&&Math.hypot(lake.x-fall.x,lake.z-fall.z)<lake.along+fall.along){reject(Gate.OVERLAP);lake=null;}
            if(lake!=null&&!discoverable(lake,face,tx,tz)){reject(Gate.OWNER_DISCOVERY);lake=null;}
            if(fall!=null&&!discoverable(fall,face,tx,tz)){reject(Gate.OWNER_DISCOVERY);rejectAcceptedFall(river.id(),Gate.OWNER_DISCOVERY);fall=null;}
            if(pit!=null&&!discoverable(pit,face,tx,tz)){reject(Gate.OWNER_DISCOVERY);pit=null;}
            if(lake!=null)lake=owned(lake,tx,tz);if(fall!=null)fall=owned(fall,tx,tz);if(pit!=null)pit=owned(pit,tx,tz);
            if(lake!=null){out.add(lake);acceptedLakes++;}
            if(fall!=null){out.add(fall);acceptedFalls++;}
            if(pit!=null){out.add(pit);acceptedHeadPits++;}
        }
        return List.copyOf(out);
    }
    private boolean discoverable(Body body,int face,int ownerTileX,int ownerTileZ) {
        if(face!=0)return false;int side=model.config.side();
        for(long chunk:body.chunks){int x=(int)(chunk>>32)*16+8,z=(int)chunk*16+8;
            int bodyTileX=(int)Math.floor((x+side*.5)/TILE),bodyTileZ=(int)Math.floor((z+side*.5)/TILE);
            if(Math.abs(bodyTileX-ownerTileX)>OWNER_HALO||Math.abs(bodyTileZ-ownerTileZ)>OWNER_HALO)return false;}
        return true;
    }
    private static Body owned(Body b,int tx,int tz){return new Body(b.id,b.type,b.courseId,b.head,b.discharge,b.x,b.z,b.tx,b.tz,b.along,b.across,
            b.floor,b.roof,b.inletX,b.inletY,b.inletZ,b.outletX,b.outletY,b.outletZ,b.minX,b.maxX,b.minZ,b.maxZ,b.minY,b.maxY,
            b.length,b.sedimentSupply,b.dryCeilings,b.glowHabitat,b.chunks,tx,tz);}
    private Body lake(CaveRivers.River river) {
        var ranked=new ArrayList<Integer>();
        for(int i=3;i<river.vertices()-3;i++) {
            if(river.s(i)<river.covered()+48||river.level(i-2)!=river.level(i+2))continue;
            if(river.room(i)>=5.5)ranked.add(i);
        }
        ranked.sort(java.util.Comparator.<Integer>comparingDouble(i->river.half(i)*river.depth(i)*Math.min(18,river.room(i))).reversed().thenComparingInt(i->i));
        if(ranked.isEmpty()){reject(Gate.NO_LAKE_REACH);return null;}for(int n=0;n<Math.min(6,ranked.size());n++){Body b=lakeAt(river,ranked.get(n));if(b!=null)return b;}return null;
    }
    private Body lakeAt(CaveRivers.River river,int i) {
        double shapeScore=river.half(i)*river.depth(i)*Math.min(18,river.room(i));int head=river.level(i);double vx=river.x(i+1)-river.x(i-1),vz=river.z(i+1)-river.z(i-1);
        double vl=Math.max(1,Math.hypot(vx,vz)),tx=vx/vl,tz=vz/vl;
        double flow=river.discharge(),along=Noise.clamp(20+Math.log1p(flow)*3+shapeScore*.12,24,58);
        double across=Noise.clamp(9+Math.sqrt(flow)*.35+river.half(i)*1.35,12,28);
        double[] w=rivers.world(river.face(),river.x(i),river.z(i));long id=Noise.mix(river.id()^0x1A4E_C4A6_8E2BL);
        return accepted(new Body(id,Type.LAKE_CHAMBER,river.id(),head,flow,w[0],w[1],tx,tz,along,across,
                head-(int)Noise.clamp(Math.round(4+river.depth(i)),5,11),head+(int)Noise.clamp(Math.round(7+river.room(i)*.35),8,15),
                worldX(river,i-2),river.level(i-2),worldZ(river,i-2),worldX(river,i+2),river.level(i+2),worldZ(river,i+2),
                0,0,0,0,0,0,along*2,river.sedimentSupply(),FallCeilings.NONE,false,Set.of(),-1,-1));
    }
    private Body fall(CaveRivers.River river) {
        record Drop(int upper,int lower,int drop){}var ranked=new ArrayList<Drop>();
        // A large pit spends only head the river already loses across a compact run of authored steps.
        for(int hi=2;hi<river.vertices();hi++)for(int lo=hi-1;lo>=1;lo--) {
            double reach=river.s(hi)-river.s(lo);if(reach>72)break;
            int d=river.level(hi)-river.level(lo);
            if(d>=20&&d<=60&&river.s(lo)>river.covered()+32)ranked.add(new Drop(hi,lo,d));
        }
        ranked.sort(java.util.Comparator.comparingInt(Drop::drop).reversed().thenComparingInt(Drop::upper).thenComparingInt(Drop::lower));
        var rejected=new java.util.EnumMap<Gate,Integer>(Gate.class);
        if(ranked.isEmpty()) {
            reject(Gate.NO_HEADLOSS);rejected.put(Gate.NO_HEADLOSS,1);
            fallDiagnostics.put(river.id(),new FallDiagnostic(river.id(),river.headBudget(),0,
                    river.headBudget().max72().drop(),river.headBudget().max72().reach(),
                    river.headBudget().max72().lower(),river.headBudget().max72().upper(),false,0,Map.copyOf(rejected),List.of()));
            return null;
        }
        var best=ranked.getFirst();double bestReach=river.s(best.upper())-river.s(best.lower());
        var trials=new ArrayList<FallTrial>();
        for(int n=0;n<Math.min(6,ranked.size());n++) {var d=ranked.get(n);
            var attempt=new FallAttempt();Body b=fallAt(river,d.upper(),d.lower(),d.drop(),attempt);
            if(attempt.gate!=null)rejected.merge(attempt.gate,1,Integer::sum);
            trials.add(new FallTrial(d.lower(),d.upper(),d.drop(),river.s(d.upper())-river.s(d.lower()),
                    attempt.along,attempt.across,attempt.floor,attempt.roof,attempt.gate,attempt.witness));
            if(b!=null) {
                fallDiagnostics.put(river.id(),new FallDiagnostic(river.id(),river.headBudget(),ranked.size(),
                        best.drop(),bestReach,best.lower(),best.upper(),true,b.id(),Map.copyOf(rejected),List.copyOf(trials)));
                return b;
            }
        }
        fallDiagnostics.put(river.id(),new FallDiagnostic(river.id(),river.headBudget(),ranked.size(),
                best.drop(),bestReach,best.lower(),best.upper(),false,0,Map.copyOf(rejected),List.copyOf(trials)));
        return null;
    }
    private Body fallAt(CaveRivers.River river,int upper,int lower,int drop,FallAttempt attempt) {
        int low=river.level(lower),high=river.level(upper);
        double[] lowWorld=rivers.world(river.face(),river.x(lower),river.z(lower));
        double[] highWorld=rivers.world(river.face(),river.x(upper),river.z(upper));
        double vx=highWorld[0]-lowWorld[0],vz=highWorld[1]-lowWorld[1],vl=Math.max(1,Math.hypot(vx,vz));
        double tx=vx/vl,tz=vz/vl,across=Noise.clamp(8+river.half(upper)*1.25,10,20),along=Math.min(42,vl*.5+across);
        double wx=(lowWorld[0]+highWorld[0])*.5,wz=(lowWorld[1]+highWorld[1])*.5;
        long id=Noise.mix(river.id()^upper^((long)lower<<32)^0xFA11_5A4F_7EEDL);
        int floor=low-(int)Noise.clamp(4+Math.round(river.depth(upper)),5,12),roof=high+8;
        Body proposed=fallBody(river,id,wx,wz,tx,tz,along,across,floor,roof,lower,upper,low,high,drop,FallCeilings.NONE);
        // Optional dry chamber air follows the real soluble package independently in every column. The lower pool and
        // exact existing river endpoints remain compulsory and subject to the exact host gate. The stepped source flow
        // is preserved; the later cascade owns its four chutes. Thus a sloping bed makes a sloping dome rather than
        // forcing a uniform roof or inventing a straight 27-block freefall.
        proposed=fallBody(river,id,wx,wz,tx,tz,along,across,floor,roof,lower,upper,low,high,drop,fallCeilings(proposed));
        attempt.along=along;attempt.across=across;attempt.floor=floor;attempt.roof=roof;
        return accepted(proposed,attempt);
    }
    private Body fallBody(CaveRivers.River river,long id,double x,double z,double tx,double tz,double along,double across,
                          int floor,int roof,int lower,int upper,int low,int high,int drop,FallCeilings ceilings) {
        return new Body(id,Type.FALL_SHAFT,river.id(),low,river.discharge(),x,z,tx,tz,along,across,
                floor,roof,
                worldX(river,lower),low,worldZ(river,lower),worldX(river,upper),high,worldZ(river,upper),
                0,0,0,0,0,0,drop+12,river.sedimentSupply(),ceilings,false,Set.of(),-1,-1);
    }
    private FallCeilings fallCeilings(Body body) {
        double ex=Math.abs(body.tx)*body.along+Math.abs(body.tz)*body.across;
        double ez=Math.abs(body.tz)*body.along+Math.abs(body.tx)*body.across;
        int minX=(int)Math.floor(body.x-ex)-1,maxX=(int)Math.ceil(body.x+ex)+1;
        int minZ=(int)Math.floor(body.z-ez)-1,maxZ=(int)Math.ceil(body.z+ez)+1;
        var ceilings=new HashMap<Long,Integer>();
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++) {
            var profile=model.lithology.profile(x,z);
            int ground=model.column(x,z).top(model.config.seaLevel()),ceiling=body.roof;
            boolean optional=false;
            for(int y=body.head+1;y<=Math.min(body.roof,ground-1);y++)if(fallOptional(body,x,y,z)) {
                optional=true;if(!fallCompulsory(body,x,y,z)&&!SolubleBeds.soluble(profile.at(y)))ceiling=Math.min(ceiling,y-1);
            }
            if(optional)ceilings.put(columnKey(x,z),ceiling);
        }
        return new FallCeilings(ceilings);
    }
    private void rejectAcceptedFall(long courseId,Gate gate) {
        fallDiagnostics.computeIfPresent(courseId,(id,old)->{
            var rejected=new java.util.EnumMap<Gate,Integer>(Gate.class);rejected.putAll(old.rejected());
            rejected.merge(gate,1,Integer::sum);
            return new FallDiagnostic(old.courseId(),old.headBudget(),old.candidateWindows(),old.bestDrop(),old.bestReach(),
                    old.lowerVertex(),old.upperVertex(),false,0,Map.copyOf(rejected),old.trials());
        });
    }
    private Body headPit(CaveRivers.River river) {
        CaveRivers.Opening best=null;double drop=0;
        for(var opening:river.openings())if(opening.kind()==CaveRivers.Opening.HEAD) {
            double d=opening.surface()-opening.level();if(d>=20&&d<=65&&(best==null||d>drop)){best=opening;drop=d;}
        }
        if(best==null){reject(Gate.NO_HEAD_PIT);return null;}
        double[] w=rivers.world(river.face(),best.x(),best.z());int last=river.vertices()-1;
        double[] before=rivers.world(river.face(),river.x(Math.max(0,last-1)),river.z(Math.max(0,last-1)));
        double vx=w[0]-before[0],vz=w[1]-before[1],vl=Math.max(1,Math.hypot(vx,vz)),tx=vx/vl,tz=vz/vl;
        int mouthX=(int)Math.floor(w[0]),mouthZ=(int)Math.floor(w[1]);double radius=Noise.clamp(5.5+drop*.11+Math.sqrt(river.discharge())*.22,7,13);
        int head=best.level(),surface=model.column(mouthX,mouthZ).top(model.config.seaLevel());drop=surface-head;if(drop<20||drop>65)return reject(Gate.NO_HEAD_PIT);
        long id=Noise.mix(river.id()^0x4EAD_9175_EEDL);var proposed=new Body(id,Type.HEAD_PIT,river.id(),head,river.discharge(),w[0],w[1],tx,tz,radius,radius,
                head-(int)Noise.clamp(3+Math.sqrt(river.discharge())*.3,4,10),surface+1,
                mouthX,head,mouthZ,mouthX,surface,mouthZ,
                0,0,0,0,0,0,drop,river.sedimentSupply(),FallCeilings.NONE,false,Set.of(),-1,-1);
        return accepted(proposed);
    }
    private int worldX(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[0]);}
    private int worldZ(CaveRivers.River r,int i){return(int)Math.floor(rivers.world(r.face(),r.x(i),r.z(i))[1]);}

    private Body accepted(Body proposed) {return accepted(proposed,null);}
    private Body accepted(Body proposed,FallAttempt attempt) {
        int pad=3;double ex=Math.abs(proposed.tx)*proposed.along+Math.abs(proposed.tz)*proposed.across;
        double ez=Math.abs(proposed.tz)*proposed.along+Math.abs(proposed.tx)*proposed.across;
        int minX=(int)Math.floor(proposed.x-ex)-pad,maxX=(int)Math.ceil(proposed.x+ex)+pad;
        int minZ=(int)Math.floor(proposed.z-ez)-pad,maxZ=(int)Math.ceil(proposed.z+ez)+pad;
        int dry=0,host=0,hollow=0,waterWitness=0,bankWitness=0;boolean glow=false;
        for(int z=minZ;z<=maxZ;z++)for(int x=minX;x<=maxX;x++)if(footprint(proposed,x,z)) {
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;for(int y=proposed.floor;y<=proposed.roof;y++)if(interior(proposed,x,y,z)){low=Math.min(low,y);high=Math.max(high,y);hollow++;}
            if(high==Integer.MIN_VALUE)continue;
            var sample=model.column(x,z);if(Double.isFinite(sample.water())||Double.isFinite(sample.fallingWater())
                    ||sample.wetland()>=Wetlands.BIOME_BAR)return reject(Gate.WATER_OR_WETLAND,attempt);
            var occupied=rivers.column(x,z);if(occupied!=null&&occupied.courseId!=proposed.courseId)return reject(Gate.OTHER_COURSE,attempt);
            int cell=model.grid.cellAt(x,z);
            int ground=sample.top(model.config.seaLevel()),hostHigh=Math.min(high,ground-1);
            // Only rock removed into the body's below-ground hollow has to be soluble. A column's low..high envelope
            // also includes untouched rock between the pool, shaft and spillway, and the one-block FLOOR/SHELL outside
            // the hollow is native containment. Requiring either to dissolve rejected real shafts whose limestone
            // ended exactly at the roof, despite every carved voxel remaining inside that soluble package.
            var profile=model.lithology.profile(x,z);
            for(int y=low;y<=hostHigh;y++)if(interior(proposed,x,y,z)
                    &&!preservesExistingCourseVoid(proposed,x,y,z)&&!SolubleBeds.soluble(profile.at(y))) {
                if(attempt!=null)attempt.witness=hostWitness(proposed,x,y,z,cell,profile.at(y));
                return reject(Gate.INSOLUBLE,attempt);
            }
            if(proposed.type==Type.LAKE_CHAMBER&&Math.abs(table.headAt(x,z)-proposed.head)>6)return reject(Gate.GROUNDWATER_HEAD,attempt);
            if(proposed.type!=Type.HEAD_PIT&&ground<high+4)return reject(Gate.ROOF,attempt);
            host++;if(proposed.type==Type.HEAD_PIT||ground-high>=8)dry++;if(proposed.type!=Type.HEAD_PIT&&ground-high>=16)glow=true;
            if(proposed.type==Type.LAKE_CHAMBER) {
                if(interior(proposed,x,proposed.head,z))waterWitness++;
                else if(interior(proposed,x,proposed.head+1,z)&&interior(proposed,x,proposed.head+2,z))bankWitness++;
            }
        }
        if(host<90||dry<host*.8||hollow<500
                ||proposed.type==Type.LAKE_CHAMBER&&(waterWitness<80||bankWitness<20))return reject(Gate.TOO_SMALL,attempt);
        // The old river must physically enter at both witnesses; this is the causal and navigable connection.
        boolean connection=interior(proposed,proposed.inletX,proposed.inletY,proposed.inletZ)
                &&interior(proposed,proposed.outletX,proposed.outletY,proposed.outletZ)
                &&riverConnection(proposed.inletX,proposed.inletY,proposed.inletZ);
        if(proposed.type!=Type.HEAD_PIT)connection&=riverConnection(proposed.outletX,proposed.outletY,proposed.outletZ);
        else {connection&=proposed.outletY-proposed.inletY>=20&&proposed.outletY-proposed.inletY<=65
                    &&model.column(proposed.outletX,proposed.outletZ).top(model.config.seaLevel())==proposed.outletY;
            for(int y=proposed.inletY+1;y<=proposed.outletY+1&&connection;y++)
                connection=interior(proposed,proposed.outletX,y,proposed.outletZ)
                        &&interior(proposed,proposed.outletX+1,y,proposed.outletZ);}
        if(!connection)return reject(Gate.NO_SOURCE_CONNECTION,attempt);
        var chunks=new HashSet<Long>();for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)
            for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)chunks.add(chunkKey(cx,cz));
        return new Body(proposed.id,proposed.type,proposed.courseId,proposed.head,proposed.discharge,proposed.x,proposed.z,
                proposed.tx,proposed.tz,proposed.along,proposed.across,proposed.floor,proposed.roof,
                proposed.inletX,proposed.inletY,proposed.inletZ,proposed.outletX,proposed.outletY,proposed.outletZ,
                minX,maxX,minZ,maxZ,proposed.floor-2,proposed.roof+2,proposed.length,proposed.sedimentSupply,
                proposed.dryCeilings,glow,Set.copyOf(chunks),-1,-1);
    }
    private HostWitness hostWitness(Body body,int x,int y,int z,int cell,Lithology.Unit actualUnit) {
        FallPart part=y<=body.head+1?FallPart.LOWER_POOL:
                fallCompulsory(body,x,y,z)?FallPart.CONNECTION_AIR:FallPart.DRY_CHAMBER;
        int packageLow=Integer.MIN_VALUE,packageHigh=Integer.MIN_VALUE,distance=Integer.MAX_VALUE;
        for(int k=0;k<beds.packages(cell);k++) {
            int low=beds.packageLow(cell,k),high=beds.packageHigh(cell,k);
            int d=y<low?low-y:y>high?y-high:0;
            if(d<distance){distance=d;packageLow=low;packageHigh=high;}
        }
        return new HostWitness(x,y,z,part,actualUnit,packageLow,packageHigh);
    }
    private boolean riverConnection(int x,int y,int z) {
        var c=rivers.column(x,z);if(c==null)return false;
        return (c.at(y)==CaveRivers.Block.WATER||c.at(y)==CaveRivers.Block.FALLING)
                &&(c.at(y+1)==CaveRivers.Block.AIR||c.at(y+1)==CaveRivers.Block.FALLING);
    }

    /**
     * An accepted feature may retain the owning river's already-authored hollow through a non-soluble contact.
     * This is not permission to excavate that host: the exact old AIR/WATER/FALLING state must remain the feature's
     * final intent. In particular, old fluid is never converted to connection air, and old air beside newly authored
     * feature water is not exempt because final fluid repair would turn it into a bank.
     */
    private boolean preservesExistingCourseVoid(Body body,int x,int y,int z) {
        if(body.type!=Type.FALL_SHAFT)return false;
        var source=rivers.column(x,z);
        if(source==null||source.courseId!=body.courseId)return false;
        return switch(source.at(y)) {
            case WATER,FALLING->true;
            case AIR->y>body.head&&!adjacentFeatureWater(body,x,y,z);
            default->false;
        };
    }

    private boolean adjacentFeatureWater(Body body,int x,int y,int z) {
        for(var direction:HORIZONTAL)if(featureWaterIntent(body,x+direction[0],y,z+direction[1]))return true;
        return featureWaterIntent(body,x,y+1,z);
    }

    private boolean featureWaterIntent(Body body,int x,int y,int z) {
        if(!interior(body,x,y,z))return false;
        var source=rivers.column(x,z);
        if(source!=null&&source.courseId==body.courseId) {
            var old=source.at(y);if(old==CaveRivers.Block.WATER||old==CaveRivers.Block.FALLING)return true;
        }
        return y<=body.head;
    }

    public List<Body> bodiesNear(int minX,int minZ) {ensure(minX+8,minZ+8);return bodiesByChunk.getOrDefault(chunkKey(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of());}
    /** Bounded reporting/preview lookup. At most 64 owner tiles may be requested at once. */
    public List<Body> bodiesInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ) {
        long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);
        if(count<0||count>64)throw new IllegalArgumentException("preview tile window exceeds 64");
        for(int tz=minTileZ;tz<=maxTileZ;tz++)for(int tx=minTileX;tx<=maxTileX;tx++)index(face,tx,tz);
        var out=new HashMap<Long,Body>();for(int tz=minTileZ;tz<=maxTileZ;tz++)for(int tx=minTileX;tx<=maxTileX;tx++)
            for(var body:bodiesByOwner.getOrDefault(ownerKey(face,tx,tz),List.of()))out.put(body.id,body);
        return out.values().stream().sorted(java.util.Comparator.comparingLong(Body::id)).toList();
    }
    /** Fall-only diagnostics for the same bounded owner window. Building them evaluates the ordinary feature gates unchanged. */
    public List<FallDiagnostic> fallDiagnosticsInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ) {
        bodiesInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ);
        var out=new ArrayList<FallDiagnostic>();
        for(var river:rivers.riversInTiles(face,minTileX,minTileZ,maxTileX,maxTileZ)) {
            var diagnostic=fallDiagnostics.get(river.id());if(diagnostic!=null)out.add(diagnostic);
        }
        out.sort(java.util.Comparator.comparingLong(FallDiagnostic::courseId));return List.copyOf(out);
    }
    /** Reports only: full census in bounded 8x8 batches. Generation and previews must use bounded query APIs. */
    public List<Body> bodies() {
        int tiles=Math.max(1,(model.config.side()+TILE-1)/TILE);var out=new HashMap<Long,Body>();
        for(int face=0;face<model.config.faces();face++)for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
            for(var body:bodiesInTiles(face,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))out.put(body.id,body);
        return out.values().stream().sorted(java.util.Comparator.comparingLong(Body::id)).toList();
    }
    public Stats stats(){return new Stats(indexed.size(),candidates,acceptedLakes,acceptedFalls,acceptedHeadPits,Map.copyOf(gates));}
    private Body reject(Gate gate){gates.merge(gate,1,Integer::sum);return null;}
    private Body reject(Gate gate,FallAttempt attempt) {
        if(attempt!=null)attempt.gate=gate;return reject(gate);
    }
    public boolean touches(int minX,int minZ){return!bodiesNear(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){return finalOpen(x,y,z)||preservedCode(x,y,z)!=Block.KEEP;}
    /** Stable lowest-id owner of an exact final hollow voxel, shared with habitat classification. */
    public Body bodyAt(int x,int y,int z){if(finalOpen(x,y,z))return analyticOwner(x,y,z);return preservedCode(x,y,z)!=Block.KEEP?shellOwner(x,y,z):null;}
    private Body analyticOwner(int x,int y,int z){Body owner=null;for(var b:near(x,z))if(interior(b,x,y,z)&&(owner==null||b.id<owner.id))owner=b;return owner;}
    private boolean finalOpen(int x,int y,int z){Block base=baseCode(x,y,z);if(base!=Block.AIR)return base==Block.WATER||base==Block.FALLING;
        for(var d:HORIZONTAL){Block n=baseCode(x+d[0],y,z+d[1]);if(n==Block.WATER||n==Block.FALLING)return false;}
        Block above=baseCode(x,y+1,z);return above!=Block.WATER&&above!=Block.FALLING;}
    public boolean owns(int x,int y,int z){if(finalOpen(x,y,z))return true;
        for(var body:near(x,z))if(body.type==Type.HEAD_PIT&&y>model.column(x,z).top(model.config.seaLevel()))return false;
        for(var d:DIR)if(finalOpen(x+d[0],y+d[1],z+d[2]))return true;return false;}
    public Block code(int x,int y,int z) {return codes(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16).at(x,y,z);}
    private Block rawCode(int x,int y,int z) {
        Body owner=analyticOwner(x,y,z);
        if(owner!=null) {
            var source=rivers.column(x,z);
            if(source!=null&&source.at(y)==CaveRivers.Block.WATER)return Block.WATER;
            if(source!=null&&source.at(y)==CaveRivers.Block.FALLING)return Block.FALLING;
            if(y<=owner.head)return Block.WATER;
            Block open=Block.AIR;
            for(var d:HORIZONTAL)if(baseCode(x+d[0],y,z+d[1])==Block.WATER||baseCode(x+d[0],y,z+d[1])==Block.FALLING)return Block.BANK;
            Block above=baseCode(x,y+1,z);if(above==Block.WATER||above==Block.FALLING)return Block.BANK;
            return open;
        }
        if(!owns(x,y,z))return Block.KEEP;
        Block preserved=preservedCode(x,y,z);if(preserved!=Block.KEEP)return preserved;
        if(finalOpen(x,y+1,z))return Block.FLOOR;
        if(finalOpen(x,y-1,z))return Block.SHELL;
        return Block.BANK;
    }
    private Block baseCode(int x,int y,int z){Body owner=analyticOwner(x,y,z);if(owner==null)return Block.KEEP;var source=rivers.column(x,z);
        if(source!=null&&source.at(y)==CaveRivers.Block.WATER)return Block.WATER;if(source!=null&&source.at(y)==CaveRivers.Block.FALLING)return Block.FALLING;
        return y<=owner.head?Block.WATER:Block.AIR;}
    private Body shellOwner(int x,int y,int z){Body best=null;for(var d:DIR){Body b=analyticOwner(x+d[0],y+d[1],z+d[2]);if(b!=null&&(best==null||b.id<best.id))best=b;}return best;}
    private Block preservedCode(int x,int y,int z){Body shell=shellOwner(x,y,z);if(shell==null)return Block.KEEP;
        if(shell.type==Type.HEAD_PIT&&y>model.column(x,z).top(model.config.seaLevel()))return Block.KEEP;
        var source=rivers.column(x,z);if(source==null||source.courseId!=shell.courseId)return Block.KEEP;
        // Lakes and head pits join a level surface at their one authored head. A fall cavity spans several immutable
        // upstream levels; requiring every retained shell column to equal its lower head plugged those higher source
        // WATER/FALLING voxels with solid. Preserve their exact old state throughout the same-course fall shell.
        if(shell.type!=Type.FALL_SHAFT&&source.level!=shell.head)return Block.KEEP;
        return switch(source.at(y)){case AIR->Block.AIR;case WATER->Block.WATER;case FALLING->Block.FALLING;default->Block.KEEP;};}
    public Codes codes(int minX,int minZ){minX=Math.floorDiv(minX,16)*16;minZ=Math.floorDiv(minZ,16)*16;
        long chunk=chunkKey(Math.floorDiv(minX,16),Math.floorDiv(minZ,16));int slot=(int)(Noise.mix(chunk)&(codeCache.length()-1));
        var held=codeCache.get(slot);if(held!=null&&held.key==chunk)return held.codes;return codesSlow(minX,minZ,chunk,slot);}
    private synchronized Codes codesSlow(int minX,int minZ,long chunk,int slot){var held=codeCache.get(slot);if(held!=null&&held.key==chunk)return held.codes;
        Codes made;if(!touches(minX,minZ))made=new Codes(minX,minZ,0,-1,null);else{int[] b=yBounds(minX,minZ);if(b.length==0)made=new Codes(minX,minZ,0,-1,null);else{int lo=b[0],hi=b[1];byte[] v=new byte[256*(hi-lo+1)];
            for(int y=lo;y<=hi;y++)for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)v[((y-lo)*16+z-minZ)*16+x-minX]=(byte)rawCode(x,y,z).ordinal();made=new Codes(minX,minZ,lo,hi,v);}}
        codeCache.set(slot,new HeldCodes(chunk,made));return made;}
    public int[] yBounds(int minX,int minZ){var list=bodiesNear(minX,minZ);if(list.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var b:list){lo=Math.min(lo,b.minY);hi=Math.max(hi,b.maxY);}return new int[]{lo,hi};}
    public int[] hollowSpans(int x,int z){return computeSpans(x,z);}
    private int[] computeSpans(int x,int z){var n=near(x,z);if(n.isEmpty())return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var b:n){lo=Math.min(lo,b.minY);hi=Math.max(hi,b.maxY);}var a=new ArrayList<Integer>();boolean open=false;
        for(int y=lo;y<=hi+1;y++){boolean now=y<=hi&&claims(x,y,z);if(now&&!open){a.add(y);open=true;}else if(!now&&open){a.add(y-1);open=false;}}
        return a.stream().mapToInt(Integer::intValue).toArray();}
    public void forEachShielded(int minX,int minZ,Shield shield){for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(var b:near(x,z))
        for(int y=b.minY;y<=b.maxY;y++)if(owns(x,y,z))shield.at(x,y,z);}
    public boolean glowHabitat(int x,int y,int z){
        if(code(x,y,z)!=Block.SHELL)return false;
        for(var b:near(x,z))if(b.glowHabitat&&roofNeighbor(b,x,y,z))return true;
        return false;
    }
    /** Original same-course river voxel retained through the feature's one-block shell. */
    public boolean courseJoin(int x,int y,int z){return preservedCode(x,y,z)!=Block.KEEP;}
    /** Exact existing same-course open voxel whose AIR/WATER/FALLING state survives in the final feature volume. */
    public boolean preservedCourseVoid(int x,int y,int z) {
        var body=bodyAt(x,y,z);if(body==null)return false;var source=rivers.column(x,z);
        if(source==null||source.courseId!=body.courseId)return false;
        return switch(source.at(y)) {
            case AIR->code(x,y,z)==Block.AIR;
            case WATER->code(x,y,z)==Block.WATER;
            case FALLING->code(x,y,z)==Block.FALLING;
            default->false;
        };
    }
    /**
     * Whether this earlier river feature blocks a later feature on {@code courseId}. A fall shaft and cascade are two
     * scales of the same measured compact drop, so the later cascade may replace their overlap. Lakes, head pits and
     * every feature belonging to another course remain hard conflicts.
     */
    public boolean blocksLaterRiverFeature(long courseId,int x,int y,int z) {
        if(!owns(x,y,z))return false;
        var body=bodyAt(x,y,z);
        if(body==null)body=finalShellOwner(x,y,z);
        return body==null||body.type!=Type.FALL_SHAFT||body.courseId!=courseId;
    }

    /** Owner of an emitted solid boundary, derived only from adjacent final hollow rather than suppressed raw interior. */
    private Body finalShellOwner(int x,int y,int z) {
        Body best=null;
        for(var d:DIR)if(finalOpen(x+d[0],y+d[1],z+d[2])) {
            var body=analyticOwner(x+d[0],y+d[1],z+d[2]);
            if(body!=null&&(best==null||body.id<best.id))best=body;
        }
        return best;
    }

    private List<Body> near(int x,int z){ensure(x,z);return bodiesByChunk.getOrDefault(chunkKey(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    private static boolean footprint(Body b,int x,int z){double dx=x+.5-b.x,dz=z+.5-b.z;
        double a=(dx*b.tx+dz*b.tz)/b.along,c=(-dx*b.tz+dz*b.tx)/b.across;
        return a*a+c*c<=(b.type==Type.FALL_SHAFT||b.type==Type.HEAD_PIT?1.25:1);}
    private static boolean interior(Body b,int x,int y,int z){if(y<b.floor||y>b.roof)return false;double dx=x+.5-b.x,dz=z+.5-b.z;
        double a=(dx*b.tx+dz*b.tz)/b.along,c=(-dx*b.tz+dz*b.tx)/b.across;
        if(b.type==Type.LAKE_CHAMBER){double radial=a*a+c*c,vertical=(y-(b.head+1.5))/Math.max(3,b.roof-b.head);
            int bankFloor=b.floor+(int)Math.ceil(Noise.clamp((radial-.55)/.45,0,1)*(b.head-b.floor));
            return y>bankFloor&&radial+vertical*vertical*.45<=1;}
        double radial=a*a+c*c;if(b.type==Type.HEAD_PIT){if(y<=b.head)return radial<=1.2;
            double rise=Noise.clamp((y-b.head)/(double)Math.max(1,b.upstreamY()-b.head),0,1),radius=1-.58*rise;
            return radial<=radius*radius;}
        if(y<=b.head)return radial<=1.25;
        if(fallCompulsory(b,x,y,z))return true;
        return fallOptional(b,x,y,z)&&y<=b.dryCeiling(x,z);}
    private static boolean fallOptional(Body b,int x,int y,int z) {
        if(b.type!=Type.FALL_SHAFT||y<=b.head||y>b.roof)return false;
        double dx=x+.5-b.x,dz=z+.5-b.z;
        double a=(dx*b.tx+dz*b.tz)/b.along,c=(-dx*b.tz+dz*b.tx)/b.across,radial=a*a+c*c;
        return radial<=.14||y>=b.upstreamY()&&y<=b.upstreamY()+2
                &&lineDistance(x+.5,z+.5,b.upstreamX()+.5,b.upstreamZ()+.5,b.x,b.z)<=1.8;
    }
    private static boolean fallCompulsory(Body b,int x,int y,int z) {
        if(b.type!=Type.FALL_SHAFT||y<=b.head||y>b.roof)return false;
        double dx=x+.5-b.x,dz=z+.5-b.z;
        double a=(dx*b.tx+dz*b.tz)/b.along,c=(-dx*b.tz+dz*b.tx)/b.across,radial=a*a+c*c;
        if(y<=b.head+2&&radial<=.14)return true; // two dry blocks over the lower pool's central route
        // The source profile is a stepped fall. Preserve its exact two endpoint columns; do not invent a straight
        // horizontal chord or a single 27-block freefall through whatever rock lies between an endpoint and the room.
        return (x==b.downstreamX()&&z==b.downstreamZ()&&y<=b.downstreamY()+1)
                ||(x==b.upstreamX()&&z==b.upstreamZ()&&y<=b.upstreamY()+1);
    }
    private static double lineDistance(double x,double z,double ax,double az,double bx,double bz){double vx=bx-ax,vz=bz-az;
        double t=Noise.clamp(((x-ax)*vx+(z-az)*vz)/Math.max(1,vx*vx+vz*vz),0,1);return Math.hypot(x-ax-vx*t,z-az-vz*t);}
    private static boolean roofNeighbor(Body b,int x,int y,int z){return y>b.head+3&&interior(b,x,y-1,z)&&!interior(b,x,y,z);}
    private static final int[][] DIR={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}};
    private static long ownerKey(int face,int tx,int tz){return((long)face<<42)^((long)tx<<21)^(tz&0x1fffffL);}
    private static long chunkKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
}
