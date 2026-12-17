package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R301, from play: "beaver dams ... should be findable with locate feature in planet command". THE COLONIES A WORLD
 *  STARTS WITH.
 *
 *  Every dam in the game used to be built at runtime, by an animal, so none existed anywhere a locator could point to.
 *  This is the other half: colonies that have been at work for years before a player arrives, laid with the terrain --
 *  the dam across the channel (an ARCH, {@link DamArc}, bowed upstream, with a stepped foot), the pond behind it, the lodge
 *  built INTO the dam foot with its raft on the pond -- and the colony's beavers spawn there and keep it ({@code Beaver} adopts the nearest one).
 *
 *  <h2>Caused, from the model's own river and climate</h2>
 *  A colony stands on a traced reach carrying a SMALL stream ({@link #FLOW_LEAST}..{@link #FLOW_MOST} of discharge, the
 *  same bar the beaver's spawn rule reads), with no fall or rapid on it, in the wooded valley country R301 names --
 *  unfrozen, no warmer than {@link #WARMEST}, no drier than {@link #WET} -- and the keystone on the channel itself. A share
 *  of such reaches ({@link #KEEP}) holds one, never two within {@link #SPACING} blocks, and the rest are the country a
 *  wandering colony may still settle.
 *
 *  <h2>The pond is terrain that cannot run</h2>
 *  The same standard as the flooded forest's and the runtime pond's: the pond is laid with the ground, before any
 *  feature, as ONE level body at the crest held by its own rim and its own dam, and nothing moves it afterwards. The
 *  layout is worked out on the model's own columns, never the world's, so every chunk it crosses builds the same pond:
 *  <ol>
 *  <li>THE CREST: the stream's own water at the keystone and one to {@link #RAISE_MOST} blocks over it -- the most that
 *      makes a pond which holds, with at least {@link #NEW_LEAST} blocks of new water in it.</li>
 *  <li>THE POND: a walk upstream of the dam's face over every column whose ground stands under the crest. Water the
 *      generator laid above the crest -- the stream coming in over a riser -- is the inflow, not the pond. A walk that
 *      runs out of room ({@link #POND_REACH}, {@link #POND_MOST}) is a pond in country too flat to dam, and refused.</li>
 *  <li>THE DAM: {@link DamArc}'s course across the channel, out from the keystone each way to the first bank at the
 *      crest's height, no wider than {@link #DAM_WIDE}; its foot behind it; the lodge in the foot (BV-5).</li>
 *  <li>THE HOLD: every side of every column of the pond is the pond, the dam, ground at or over the crest (the RIM,
 *      which the build fills solid to the crest and seals under), or the inflow. A low shoulder of the dam line beyond
 *      the dam's end, or anything else, and that crest is refused.</li>
 *  </ol>
 *  So every block of the pond has water or ground on every side, the moment it is generated and at every moment
 *  after, and the game has nowhere to run it. */
public final class BeaverColonies {
    /** The small stream a colony dams, in the model's discharge: the beaver's own spawn bar. */
    public static final double FLOW_LEAST=1.5,FLOW_MOST=60;
    /** The wood a colony lives in, and the warm end of its range (R301: "from boreal forest to temperate broadleaf"). */
    public static final double WET=.42,WARMEST=.34;
    /** How far from the traced centreline a keystone may stand, and how far the stream's water may stand from its bed
     *  there, in blocks. */
    public static final double CHANNEL=2.6,MARGIN_DEPTH=2.5;
    /** The least distance between two colonies, and the share of the reaches that could hold one that do. */
    public static final double SPACING=300,KEEP=.6;
    /** Courses of dam over the stream, the most columns a pond covers, how far behind the dam it reaches, how wide a
     *  channel a dam crosses: the runtime colony's own bounds ({@code BeaverPond}), so a colony the world starts with and
     *  one the animals build are the same size. */
    public static final int RAISE_MOST=3,POND_MOST=900,POND_REACH=40,DAM_WIDE=9;
    /** The least new water behind a dam for it to be a pond and not a wet step in the stream. */
    public static final int NEW_LEAST=10;
    /** Blocks the build seals solid under every pond, dam and rim column. */
    public static final int SEAL=4;
    /** The least water in the lodge's plunge column (BV-5: the lodge stands in the dam foot, not up the pond). */
    public static final int LODGE_DEPTH=2;
    /** BV-6. How far from a colony's water a standing tree may be taken down for a fallen one (Chebyshev, in blocks), and
     *  the one number the census may retune: it multiplies every chance of {@link #fellChance}. */
    public static final int FELL_REACH=16;
    public static final double FELL_SCALE=1.8;
    // FELL_SCALE, the ONE retune (cost policy), from the REAL server census (SMALL 847, 17 colonies, 7x7 chunks round each keystone):
    // at .4 the median was 1 felled per colony (least 0, most 8; 411 trees in reach, 41 felled, 363 left by chance), under the band of 4
    // to 10, because the wood beside these streams is thin (24 trees in reach per colony, not the 100-odd the synthetic census had).
    // 1.8 is the factor that lands the median in the band (.99 near the water, .54, .22), under 1 so the chances stay proportional.
    // The earlier note: the synthetic census. The rule as designed (1.0) predicts a median of 26 felled trees per colony at an
    // ordinary wood's density (BeaverFellingPictures, SYNTHETIC census), over the 4 to 10 the design asks for; .4 lands the
    // prediction at the top of the band before the species and soil skips. The server census line confirms or logs the miss.
    private static final int BIN=64;
    private static final long SALT=0xBEA7_E2C0L;

    /** What a colony does at a column: a pond column, a dam column (the course, and the lodge's ring and plunge), a rim, or
     *  a foot step behind the dam (its {@code arg} is the top block). */
    public static final int POND=1,DAM=2,RIM=3,FOOT=4;
    /** What stands on a column: a lodge wall (the ring, in the dam), the plunge column (water, then the dry chamber and the
     *  vent), the raft on the pond, the lodge's one entrance (a ring cell in the dam's upstream face). The cut logs of
     *  the earlier colonies (gnawed stumps on the bank, drowned poles in the pond) are not laid any more (BV-5). CAP: a
     *  dam column that carries a stick cap on its crest ({@link DamArc#caps}); a spillway notch never does. */
    public static final int NONE=0,LODGE_WALL=1,LODGE_HOLE=2,RAFT=3,LODGE_DOOR=4,CAP=5;
    /** One column of a colony: its role, its floor (the top solid block the build leaves under the water or the dam, or
     *  the ground a rim stands on), the top of the stream's own water there (MIN_VALUE where there is none), what stands
     *  on it, a number for that (a raft's branches, a foot step's top), and the lowest block the build seals solid. */
    public record Cell(int role,int floor,int stream,int feature,int arg,int seal) {}

    /** A reach that could hold a colony, before its pond is worked out. */
    public record Candidate(int id,int from,double x,double z,double downX,double downZ,long seed) {}

    /** One colony, laid out. The keystone is the dam's middle block at the stream's own level; {@code towardX/Z} the
     *  way upstream, which is where the pond lies; the crest the pond's level. */
    public static final class Colony {
        public final int id,keyX,keyY,keyZ,towardX,towardZ,crest,damWidth,columns,newWater;
        /** The lodge's floor: the bed under its plunge column, inside the dam foot (MIN_VALUE where there is no lodge). */
        public final int lodgeX,lodgeY,lodgeZ;
        /** The dam's {@link DamArc.DamShape}, packed: the arch the generator laid and the runtime keeps. */
        public final int shape;
        public final int minX,minZ,maxX,maxZ;
        final Map<Long,Cell> cells;
        Colony(int id,int keyX,int keyY,int keyZ,int towardX,int towardZ,int crest,int damWidth,int columns,int newWater,
               int lodgeX,int lodgeY,int lodgeZ,int shape,Map<Long,Cell> cells) {
            this.shape=shape;
            this.id=id;this.keyX=keyX;this.keyY=keyY;this.keyZ=keyZ;this.towardX=towardX;this.towardZ=towardZ;this.crest=crest;
            this.damWidth=damWidth;this.columns=columns;this.newWater=newWater;
            this.lodgeX=lodgeX;this.lodgeY=lodgeY;this.lodgeZ=lodgeZ;this.cells=cells;
            int x0=Integer.MAX_VALUE,z0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,z1=Integer.MIN_VALUE;
            for(long k:cells.keySet()) {int x=x(k),z=z(k);x0=Math.min(x0,x);z0=Math.min(z0,z);x1=Math.max(x1,x);z1=Math.max(z1,z);}
            minX=x0;minZ=z0;maxX=x1;maxZ=z1;
        }
        /** The colony's column at a block, or null where it touches nothing. */
        public Cell at(int x,int z) {return cells.get(key(x,z));}
        private volatile byte[] reach;
        /** BV-6. The Chebyshev distance from a block to the nearest POND or DAM column of this colony, or
         *  {@link #FELL_REACH}+1 where it is further than that. Worked out once, by a breadth-first walk over the colony's
         *  box padded by {@link #FELL_REACH}; a pure function of the cells, so it is the same in every chunk. */
        public int waterDistance(int x,int z) {
            var field=reach;
            if(field==null) synchronized(this) {if((field=reach)==null) reach=field=distances();}
            int w=maxX-minX+1+2*FELL_REACH;
            int i=x-(minX-FELL_REACH),j=z-(minZ-FELL_REACH);
            if(i<0||j<0||i>=w||j>=maxZ-minZ+1+2*FELL_REACH) return FELL_REACH+1;
            return field[j*w+i];
        }
        private byte[] distances() {
            int w=maxX-minX+1+2*FELL_REACH,h=maxZ-minZ+1+2*FELL_REACH;
            var out=new byte[w*h];
            java.util.Arrays.fill(out,(byte)(FELL_REACH+1));
            int[] queue=new int[w*h];int head=0,tail=0;
            for(var e:cells.entrySet()) {
                int role=e.getValue().role();
                if(role!=POND&&role!=DAM) continue;
                int i=x(e.getKey())-(minX-FELL_REACH),j=z(e.getKey())-(minZ-FELL_REACH);
                out[j*w+i]=0;queue[tail++]=j*w+i;
            }
            while(head<tail) {
                int at=queue[head++],i=at%w,j=at/w,d=out[at];
                if(d>=FELL_REACH) continue;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int a=i+dx,b=j+dz;
                    if(a<0||b<0||a>=w||b>=h||out[b*w+a]<=d+1) continue;
                    out[b*w+a]=(byte)(d+1);queue[tail++]=b*w+a;
                }
            }
            return out;
        }
        public boolean hasLodge() {return lodgeY!=Integer.MIN_VALUE;}
        /** The dam's shape. */
        public DamArc.DamShape arch() {return DamArc.DamShape.unpack(shape);}
        /** Every column the colony owns, by packed key (for tests and the preview). */
        public Map<Long,Cell> cells() {return cells;}
        /** How many courses the dam stands, from the stream's own level to the crest. */
        public int courses() {return crest-keyY+1;}
        public String note() {
            return String.format(Locale.ROOT,"a dam %d blocks across, %d course%s high, holding a pond of %d columns%s",
                    damWidth,courses(),courses()==1?"":"s",columns,hasLodge()?" with a lodge":"");
        }
    }

    private final PlanetModel model;
    private final List<Candidate> candidates;
    private final Map<Long,int[]> bins=new HashMap<>();
    private final Map<Integer,Optional<Colony>> laid=new ConcurrentHashMap<>();
    private final String census;

    public static BeaverColonies of(PlanetModel model) {return model.beaverColonies();}

    BeaverColonies(PlanetModel model) {
        this.model=model;
        var grid=model.grid;var rivers=model.rivers;int sea=model.config.seaLevel();
        record Draw(int from,double x,double z,double dx,double dz,long seed,double rank) {}
        var draws=new ArrayList<Draw>();int reaches=0,country=0;
        for(int i=0;i<grid.count;i++) {
            if(!rivers.contains(i)) continue;
            reaches++;
            double flow=model.drainage.accumulation(i);
            if(flow<FLOW_LEAST||flow>FLOW_MOST) continue;
            double t=model.temperature(i);
            if(t<=Freezing.MOVING_WATER||t>WARMEST||model.moisture(i)<WET) continue;
            if(model.height(i)<=sea+2) continue;
            if(rivers.waterfall(i)!=null||rivers.rapid(i)!=null||rivers.nearFall(i)) continue;
            country++;
            long seed=Noise.mix(model.seed^SALT^(long)i*0x9E3779B97F4A7C15L);
            if(Noise.unit(seed)>=KEEP) continue;
            int face=grid.face(i);
            double t0=.5;
            var p=rivers.point(i,t0);var a=rivers.point(i,Math.max(0,t0-.05));var b=rivers.point(i,Math.min(1,t0+.05));
            double[] P=grid.block(face,p.x(),p.z()),A=grid.block(face,a.x(),a.z()),B=grid.block(face,b.x(),b.z());
            double dx=B[0]-A[0],dz=B[1]-A[1],len=Math.hypot(dx,dz);
            if(len<1e-6) continue;
            draws.add(new Draw(i,P[0],P[1],dx/len,dz/len,seed,Noise.unit(seed^2)));
        }
        // Spaced: the draws in their own random order, each kept only clear of every one kept before it.
        draws.sort(Comparator.comparingDouble(Draw::rank));
        var kept=new ArrayList<Candidate>();var near=new HashMap<Long,List<Candidate>>();
        int cell=(int)Math.ceil(SPACING);
        for(var d:draws) {
            int bx=(int)Math.floor(d.x()/cell),bz=(int)Math.floor(d.z()/cell);
            boolean clear=true;
            for(int oz=-1;oz<=1&&clear;oz++) for(int ox=-1;ox<=1&&clear;ox++)
                for(var o:near.getOrDefault(key(bx+ox,bz+oz),List.of()))
                    if(Math.hypot(o.x()-d.x(),o.z()-d.z())<SPACING) {clear=false;break;}
            if(!clear) continue;
            var c=new Candidate(kept.size(),d.from(),d.x(),d.z(),d.dx(),d.dz(),d.seed());
            kept.add(c);near.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(c);
        }
        candidates=List.copyOf(kept);
        var building=new HashMap<Long,List<Integer>>();
        int reach=POND_REACH+DAM_WIDE+2;
        for(var c:candidates) {
            // The whole reach, since the colony's own search (ALONG) may put its dam anywhere on it.
            double x0=Double.MAX_VALUE,z0=Double.MAX_VALUE,x1=-Double.MAX_VALUE,z1=-Double.MAX_VALUE;int face=grid.face(c.from());
            for(double t=0;t<=1.0001;t+=.125) {
                var p=rivers.point(c.from(),t);double[] b=grid.block(face,p.x(),p.z());
                x0=Math.min(x0,b[0]);z0=Math.min(z0,b[1]);x1=Math.max(x1,b[0]);z1=Math.max(z1,b[1]);
            }
            for(int bz=Math.floorDiv((int)Math.floor(z0)-reach,BIN);bz<=Math.floorDiv((int)Math.ceil(z1)+reach,BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(x0)-reach,BIN);bx<=Math.floorDiv((int)Math.ceil(x1)+reach,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(c.id());
        }
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d candidate colonies: %d traced reaches, %d of them small unfrozen wooded streams with no fall",
                candidates.size(),reaches,country);
    }

    public List<Candidate> candidates() {return candidates;}
    public String census() {return census;}

    /** Whether any colony can reach a 16 by 16 chunk whose least corner is (minX, minZ): the generator's gate. */
    public boolean touches(int minX,int minZ) {
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** Every laid-out colony whose footprint can fall in the block rectangle, inclusive. */
    public List<Colony> near(int minX,int minZ,int maxX,int maxZ) {
        List<Colony> out=null;var seen=new HashSet<Integer>();
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(maxZ,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(maxX,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    var colony=colony(candidates.get(id)).orElse(null);
                    if(colony==null||colony.maxX<minX||colony.minX>maxX||colony.maxZ<minZ||colony.minZ>maxZ) continue;
                    if(out==null) out=new ArrayList<>();
                    out.add(colony);
                }
            }
        return out==null?List.of():out;
    }
    /** BV-6. Whether any colony can lie within {@link #FELL_REACH} of a 16 by 16 chunk whose least corner is (minX, minZ):
     *  the felling pass's gate, one bin lookup a few times over. */
    public boolean mayReach(int minX,int minZ) {
        for(int bz=Math.floorDiv(minZ-FELL_REACH,BIN);bz<=Math.floorDiv(minZ+15+FELL_REACH,BIN);bz++)
            for(int bx=Math.floorDiv(minX-FELL_REACH,BIN);bx<=Math.floorDiv(minX+15+FELL_REACH,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** BV-6. The chance a standing tree at this distance from a colony's water falls: .55 within 6 blocks, .30 within 11,
     *  .12 within {@link #FELL_REACH}, nothing further; times {@link #FELL_SCALE}. */
    public static double fellChance(int distance) {
        double p=distance<=6?.55:distance<=11?.30:distance<=FELL_REACH?.12:0;
        return Math.min(1,p*FELL_SCALE);
    }
    /** BV-6. Whether the tree whose trunk stands at (x, z) falls: ONE draw from the model's seed, the colony and the
     *  trunk's own column, so the answer depends on nothing outside the column (not the chunk, not the order). */
    public static boolean fells(long modelSeed,int colonyId,int x,int z,int distance) {
        double p=fellChance(distance);
        if(p<=0) return false;
        long h=Noise.mix(modelSeed^SALT^0xF311L^(long)colonyId*0xC2B2AE3D27D4EB4FL^(long)x*0x9E3779B97F4A7C15L^(long)z*0xD6E8FEB86659FD93L);
        return Noise.unit(Noise.mix(h))<p;
    }
    /** The colony at a candidate, laid out on first asking, or empty where its stream will not hold a pond. */
    public Optional<Colony> colony(Candidate c) {return laid.computeIfAbsent(c.id(),id->layout(c));}
    /** The nearest laid-out colony whose keystone is within {@code within} blocks, or null. */
    public Colony nearest(int x,int z,int within) {
        Colony best=null;double least=within;
        for(var c:near(x-within,z-within,x+within,z+within)) {
            double d=Math.hypot(c.keyX-x,c.keyZ-z);
            if(d<=least) {least=d;best=c;}
        }
        return best;
    }

    // ---------------------------------------------------------------- the column rule
    /** R202, R301. BEAVER COUNTRY at a column: wooded land above the sea, unfrozen, boreal to temperate, on a small
     *  stream. The one definition: the spawn rule reads it too. */
    public static boolean valleyColumn(PlanetModel model,PlanetModel.Sample s) {
        if(s.height()<=model.config.seaLevel()) return false;
        double t=s.temperature();
        if(t<=Freezing.MOVING_WATER||t>WARMEST) return false;
        if(s.moisture()<WET) return false;
        if(s.channelDistance()>=CHANNEL||!Double.isFinite(s.riverWater())) return false;
        if(Math.abs(s.height()-s.riverWater())>MARGIN_DEPTH) return false;
        return s.flow()>=FLOW_LEAST&&s.flow()<=FLOW_MOST;
    }
    /** The top block of water the generator lays in a column, or MIN_VALUE where it lays none: floor(water) over the
     *  bed, with a falling sheet over the river's surface left out. */
    public static int stream(PlanetModel.Sample s) {
        if(!Double.isFinite(s.water())) return Integer.MIN_VALUE;
        double top=Double.isFinite(s.fallingWater())&&Double.isFinite(s.riverWater())?Math.min(s.water(),s.riverWater()):s.water();
        int y=(int)Math.floor(top);
        return y<=(int)Math.floor(s.height())?Integer.MIN_VALUE:y;
    }
    /** The surface-water stream level from the same column the generator lays. */
    public static int streamAt(PlanetModel model,PlanetModel.Sample s,int x,int z) {
        return stream(s);
    }
    /** The top solid block the generator lays in a column, as the model has it. */
    static int ground(PlanetModel.Sample s) {return (int)Math.floor(s.height());}

    // ---------------------------------------------------------------- the layout
    /** Where along its reach a colony tries for a dam, in the order it tries: the middle first, then out toward the
     *  ends. A beaver looks for the narrow place; this is the colony's own search, on the model. */
    private static final double[] ALONG={.5,.38,.62,.26,.74,.44,.56,.32,.68};
    /** Why the last candidate laid out was refused, tallied: for the census. */
    private final java.util.concurrent.atomic.AtomicIntegerArray refused=new java.util.concurrent.atomic.AtomicIntegerArray(7);
    public static final String[] REFUSALS={"no stream at the keystone","no bank within a dam's width","the pond runs out of room",
            "the pond runs onto low ground","too little new water","no dam site anywhere on the reach",
            "no room for a lodge in the dam"};
    /** The candidates laid out so far, the ones refused whole, and the ones refused whole after the lodge rule turned down
     *  at least one try (a colony whose only fault was no room for a lodge in its dam). */
    private final java.util.concurrent.atomic.AtomicIntegerArray tried=new java.util.concurrent.atomic.AtomicIntegerArray(3);
    private final ThreadLocal<boolean[]> lodgeTurnedDown=ThreadLocal.withInitial(()->new boolean[1]);
    private void refuse(int reason) {
        refused.incrementAndGet(reason);
        if(reason==6) lodgeTurnedDown.get()[0]=true;
    }
    /** BV-5. The lodge rule's share of the refusals, for the census: candidates laid out, refused whole, and refused whole
     *  with the lodge rule among the reasons on some try. */
    public String lodgeRefusalShare() {
        int all=tried.get(0),whole=tried.get(1),lodge=tried.get(2);
        return String.format(Locale.ROOT,"%d candidates laid out, %d refused whole (%.1f %%), %d of those had the lodge rule turn a try down (%.1f %% of the candidates)",
                all,whole,all==0?0:100.0*whole/all,lodge,all==0?0:100.0*lodge/all);
    }
    public String refusals() {
        var out=new StringBuilder();
        for(int i=0;i<REFUSALS.length;i++) if(refused.get(i)>0) out.append(out.length()==0?"":", ").append(refused.get(i)).append(' ').append(REFUSALS[i]);
        return out.toString();
    }

    private Optional<Colony> layout(Candidate c) {
        tried.incrementAndGet(0);lodgeTurnedDown.get()[0]=false;
        var out=layoutTries(c);
        if(out.isEmpty()) {tried.incrementAndGet(1);if(lodgeTurnedDown.get()[0]) tried.incrementAndGet(2);}
        return out;
    }
    private Optional<Colony> layoutTries(Candidate c) {
        var grid=model.grid;var rivers=model.rivers;int face=grid.face(c.from());
        for(double t:ALONG) {
            var p=rivers.point(c.from(),t);var a=rivers.point(c.from(),Math.max(0,t-.05));var b=rivers.point(c.from(),Math.min(1,t+.05));
            double[] P=grid.block(face,p.x(),p.z()),A=grid.block(face,a.x(),a.z()),B=grid.block(face,b.x(),b.z());
            double dx=B[0]-A[0],dz=B[1]-A[1];
            if(Math.hypot(dx,dz)<1e-6) continue;
            var colony=at(c,(int)Math.floor(P[0]),(int)Math.floor(P[1]),dx,dz);
            if(colony!=null) return Optional.of(colony);
        }
        refuse(5);
        return Optional.empty();
    }
    private Colony at(Candidate c,int kx,int kz,double downX,double downZ) {
        var s=model.column(kx,kz);
        int bed=ground(s),water=streamAt(model,s,kx,kz);
        if(!valleyColumn(model,s)||water==Integer.MIN_VALUE||water<=bed) {refuse(0);return null;}
        // Upstream, snapped to the nearer axis; the dam is DamArc's arch across it, skewed to the stream's real direction.
        int tx,tz;
        if(Math.abs(downX)>=Math.abs(downZ)) {tx=downX>0?-1:1;tz=0;} else {tx=0;tz=downZ>0?-1:1;}
        var base=DamArc.DamShape.of(kx,kz).withSkew(skewFor(downX,downZ,tx,tz));
        var columns=new Columns(model,kx,kz);
        int keyY=bed+1;
        // The shape's seed fixes the spillway notch and the caps. The lodge never stands on the notch column, so where that
        // (and the rest of the lodge rule) turns every crest down, the dam is tried again with the next seed: another notch
        // column, the same arch bow, the same stream.
        boolean before=lodgeTurnedDown.get()[0];
        try {
            for(int variant=0;variant<SEED_VARIANTS;variant++) {
                var shape=new DamArc.DamShape(base.cNeg(),base.cPos(),base.skew(),(base.seed()+variant*0x9E3779L)&0xFFFFFFL);
                lodgeTurnedDown.get()[0]=false;
                for(int crest=keyY+RAISE_MOST;crest>water;crest--) {
                    var colony=attempt(c,columns,kx,keyY,kz,tx,tz,crest,shape);
                    if(colony!=null) return colony;
                }
                if(!lodgeTurnedDown.get()[0]) break;   // the lodge was not the trouble: another seed will not help
            }
            return null;
        } finally {lodgeTurnedDown.get()[0]|=before;}
    }
    /** The seeds a dam is tried with (the notch and cap pattern differ with each) before the lodge rule refuses it. */
    private static final int SEED_VARIANTS=4;

    /** BV-5. The lean of the arch from the stream's real direction: the dam stands SQUARE to the water, so its face runs
     *  across the stream and not across the snapped axis. {@code (downX,downZ)} is the real downstream direction,
     *  {@code (tx,tz)} the snapped upstream unit; in the dam's own coordinates the stream runs along
     *  {@code (ds,dv)}, a line square to it climbs {@code -ds/dv} blocks of {@code v} for each block of {@code s}, and
     *  {@link DamArc} leans {@code skew/4} of a block per block, so {@code skew = round(-4*ds/dv)}, clamped to the
     *  shape's -2..2. A stream running along the snapped axis has skew 0. */
    public static int skewFor(double downX,double downZ,int tx,int tz) {
        double ds=-downX*tz+downZ*tx,dv=-(downX*tx+downZ*tz);
        if(dv<1e-9) return 0;
        long k=Math.round(-4*ds/dv);
        return (int)Math.max(-2,Math.min(2,k));
    }

    /** The model's columns round a keystone, read once each: ground, the stream's water, and the model's own water. */
    private static final class Columns {
        final PlanetModel model;final int ox,oz,side;final int[] ground,water;final boolean[] read;
        Columns(PlanetModel model,int kx,int kz) {
            this.model=model;int r=POND_REACH+DAM_WIDE+3;side=2*r+1;ox=kx-r;oz=kz-r;
            ground=new int[side*side];water=new int[side*side];read=new boolean[side*side];
        }
        private int at(int x,int z) {
            int i=x-ox,j=z-oz;
            if(i<0||j<0||i>=side||j>=side) return -1;
            int k=j*side+i;
            if(!read[k]) {var s=model.column(x,z);ground[k]=BeaverColonies.ground(s);water[k]=streamAt(model,s,x,z);read[k]=true;}
            return k;
        }
        int ground(int x,int z) {int k=at(x,z);return k<0?Integer.MAX_VALUE:ground[k];}
        int water(int x,int z) {int k=at(x,z);return k<0?Integer.MIN_VALUE:water[k];}
    }

    /** BV-5. One try at a colony with the keystone at {@code (kx,keyY,kz)} and the pond at {@code crest}: the arch's course
     *  across the channel, the pond behind its face, the lodge in its foot, the foot, the hold. */
    private Colony attempt(Candidate c,Columns cols,int kx,int keyY,int kz,int tx,int tz,int crest,DamArc.DamShape sh) {
        // THE DAM: DamArc's course, outwards from the keystone each way to the first bank (ground at the crest or over it).
        boolean[] banked=new boolean[2];boolean[] overflow=new boolean[1];
        var bankCells=new ArrayList<long[]>();
        var course=DamArc.course(sh,DAM_WIDE,(s,v)->{
            int x=DamArc.x(kx,tx,tz,s,v),z=DamArc.z(kz,tx,tz,s,v);
            if(cols.ground(x,z)>=crest) {
                if(s!=0) {banked[s>0?0:1]=true;bankCells.add(new long[]{x,z});}
                return DamArc.BANK;
            }
            if(cols.water(x,z)>crest) overflow[0]=true;   // water over the crest on the dam: not a channel to wall
            return DamArc.DAM;
        });
        if(course==null||overflow[0]) return null;
        if(!banked[0]||!banked[1]) {refuse(1);return null;}
        var dam=new HashMap<Long,Integer>();
        int sMin=0,sMax=0;
        for(var cell:course) {
            int x=DamArc.x(kx,tx,tz,cell.s(),cell.v()),z=DamArc.z(kz,tx,tz,cell.s(),cell.v());
            dam.put(key(x,z),cols.ground(x,z));
            sMin=Math.min(sMin,cell.s());sMax=Math.max(sMax,cell.s());
        }
        int span=sMax-sMin+1;
        // THE CAPS: which crest cells carry a bundle of sticks (about a third, in clusters), and never the spillway notch.
        var capped=new HashSet<Long>();
        boolean[] caps=DamArc.caps(sh,course);
        for(int i=0;i<caps.length;i++)
            if(caps[i]) capped.add(key(DamArc.x(kx,tx,tz,course.get(i).s(),course.get(i).v()),DamArc.z(kz,tx,tz,course.get(i).s(),course.get(i).v())));
        // THE POND: every column upstream of the arch's face whose ground stands under the crest, reached from the dam.
        var pond=new HashMap<Long,Integer>();var queue=new ArrayDeque<long[]>();
        queue.add(new long[]{kx+tx,kz+tz});
        var seen=new HashSet<Long>();
        while(!queue.isEmpty()) {
            long[] at=queue.poll();int x=(int)at[0],z=(int)at[1];
            long k=key(x,z);
            if(!seen.add(k)) continue;
            if(dam.containsKey(k)) continue;
            if(!pondSide(sh,x-kx,z-kz,tx,tz)) continue;
            if(Math.abs(x-kx)>POND_REACH||Math.abs(z-kz)>POND_REACH) {refuse(2);return null;}
            if(cols.ground(x,z)>=crest) continue;
            if(cols.water(x,z)>crest) continue;   // the inflow: the stream coming in over the crest
            pond.put(k,cols.ground(x,z));
            if(pond.size()>POND_MOST) {refuse(2);return null;}
            queue.add(new long[]{x+1,z});queue.add(new long[]{x-1,z});queue.add(new long[]{x,z+1});queue.add(new long[]{x,z-1});
        }
        if(pond.isEmpty()) return null;

        // THE LODGE, in the dam foot: DamArc picks the column; the ring, the plunge and the door must all stand on ground
        // under the crest, the door's water in front of it on the pond.
        // The spillway notch is never buried: a lodge whose ring (three columns wide) would stand on the notch column of this
        // course is not a spot, so the crest line dips where DamArc says it does.
        final int lo=sMin,hi=sMax;
        int sL=DamArc.lodgeSpot(sh,(s,v)->{
            for(int n:DamArc.notches(sh)) if(n>=lo&&n<=hi&&Math.abs(s-n)<=1) return 0;
            return lodgeDepth(sh,cols,dam,pond,kx,kz,tx,tz,crest,s,v);
        });
        if(sL==Integer.MIN_VALUE) {refuse(6);return null;}
        var plunge=DamArc.plunge(sh,sL);
        int fL=DamArc.face(sh,sL);
        var walls=new HashMap<Long,Cell>();   // the dam: the course, the lodge's ring and plunge
        for(var e:dam.entrySet()) {
            int x=x(e.getKey()),z=z(e.getKey());
            walls.put(e.getKey(),new Cell(DAM,e.getValue(),cols.water(x,z),capped.contains(e.getKey())?CAP:NONE,0,e.getValue()-SEAL));
        }
        int lx=DamArc.x(kx,tx,tz,sL,plunge.v()),lz=DamArc.z(kz,tx,tz,sL,plunge.v()),ly=cols.ground(lx,lz);
        for(int a=-1;a<=1;a++) for(int b=-1;b<=1;b++) {
            int s=sL+a,v=plunge.v()+b,x=DamArc.x(kx,tx,tz,s,v),z=DamArc.z(kz,tx,tz,s,v);long k=key(x,z);
            pond.remove(k);
            int feature=a==0&&b==0?LODGE_HOLE:a==0&&b==-1?LODGE_DOOR:LODGE_WALL;
            walls.put(k,new Cell(DAM,cols.ground(x,z),cols.water(x,z),feature,0,cols.ground(x,z)-SEAL));
        }
        // THE FOOT: a stepped downstream face two blocks thick behind the dam (and behind the lodge's hump), only where the
        // step stands over the ground and does not touch the pond (a step lower than the crest beside the pond would let
        // it run over).
        var foot=new HashMap<Long,Cell>();
        var columnsOfDam=new TreeSet<Integer>();
        for(var cell:course) columnsOfDam.add(cell.s());
        for(int s:columnsOfDam) {
            int from=DamArc.back(sh,s);
            if(Math.abs(s-sL)<=1) from=Math.max(from,plunge.v()+1);
            for(int step=1;step<=2;step++) {
                int v=from+step,x=DamArc.x(kx,tx,tz,s,v),z=DamArc.z(kz,tx,tz,s,v);long k=key(x,z);
                int top=crest-step,ground=cols.ground(x,z);
                if(walls.containsKey(k)||ground>=top) continue;
                boolean nearPond=false;
                for(int[] d:SIDES) nearPond|=pond.containsKey(key(x+d[0],z+d[1]));
                if(nearPond) continue;
                foot.put(k,new Cell(FOOT,ground,cols.water(x,z),NONE,top,ground-SEAL));
            }
        }
        // THE HOLD: every side of every column of the pond is the pond, the dam, ground to the crest, or the inflow.
        var rim=new HashMap<Long,Integer>();
        int newWater=0;
        for(var e:pond.entrySet()) {
            int x=x(e.getKey()),z=z(e.getKey()),floor=e.getValue();
            newWater+=Math.max(0,crest-Math.max(floor,cols.water(x,z)));
            for(int[] d:SIDES) {
                int nx=x+d[0],nz=z+d[1];long nk=key(nx,nz);
                if(pond.containsKey(nk)||walls.containsKey(nk)) continue;
                if(cols.ground(nx,nz)>=crest) {rim.merge(nk,floor,Math::min);continue;}
                if(pondSide(sh,nx-kx,nz-kz,tx,tz)&&cols.water(nx,nz)>crest) continue;   // the inflow
                refuse(3);
                return null;   // low ground the pond would run onto: a shoulder of the dam, or worse
            }
        }
        if(newWater<NEW_LEAST) {refuse(4);return null;}
        // The dam's two ends stand against bank: rim to the crest too.
        for(var b:bankCells) rim.merge(key((int)b[0],(int)b[1]),cols.ground((int)b[0],(int)b[1]),Math::min);
        var cells=new HashMap<Long,Cell>();
        for(var e:pond.entrySet()) {
            int x=x(e.getKey()),z=z(e.getKey());
            cells.put(e.getKey(),new Cell(POND,e.getValue(),cols.water(x,z),NONE,0,e.getValue()-SEAL));
        }
        cells.putAll(walls);
        cells.putAll(foot);
        for(var e:rim.entrySet()) {
            if(cells.containsKey(e.getKey())) continue;
            int x=x(e.getKey()),z=z(e.getKey());
            cells.put(e.getKey(),new Cell(RIM,cols.ground(x,z),Integer.MIN_VALUE,NONE,0,Math.min(e.getValue(),cols.ground(x,z))-SEAL));
        }
        // The winter raft, moored on the open pond water two blocks upstream of the lodge's door.
        long rk=key(DamArc.x(kx,tx,tz,sL,fL-2),DamArc.z(kz,tx,tz,sL,fL-2));
        var raft=cells.get(rk);
        if(raft!=null&&raft.role()==POND&&raft.feature()==NONE)
            cells.put(rk,new Cell(POND,raft.floor(),raft.stream(),RAFT,1+(int)(Noise.unit(c.seed()^7)*4),raft.seal()));
        return new Colony(c.id(),kx,keyY,kz,tx,tz,crest,span,pond.size(),newWater,lx,ly,lz,sh.pack(),Map.copyOf(cells));
    }

    /** Whether a column {@code (dx,dz)} from the keystone stands on the pond side of the arch's face (strictly upstream of
     *  it; beyond the span the nearest end column's face rules). */
    private static boolean pondSide(DamArc.DamShape sh,int dx,int dz,int tx,int tz) {
        int s=Math.max(-DamArc.WIDE,Math.min(DamArc.WIDE,DamArc.sOf(dx,dz,tx,tz)));
        return DamArc.vOf(dx,dz,tx,tz)<DamArc.face(sh,s);
    }
    /** The plunge depth of a lodge at plunge cell {@code (s,v)} of the dam being laid, or 0 where it cannot stand: the cell
     *  must be the first behind a one-cell run, deep enough, and the eight cells of the ring, the door in the face and the
     *  water in front of the door all on ground under the crest and a cell the colony owns (dam, pond, or open ground behind
     *  the dam). */
    private static int lodgeDepth(DamArc.DamShape sh,Columns cols,Map<Long,Integer> dam,Map<Long,Integer> pond,
                                  int kx,int kz,int tx,int tz,int crest,int s,int v) {
        if(DamArc.back(sh,s)+1!=v||DamArc.face(sh,s)!=DamArc.back(sh,s)) return 0;
        int floorP=cols.ground(DamArc.x(kx,tx,tz,s,v),DamArc.z(kz,tx,tz,s,v));
        if(crest-floorP<LODGE_DEPTH) return 0;
        for(int a=-1;a<=1;a++) for(int b=-1;b<=1;b++) {
            if(a==0&&b==0) continue;
            int rs=s+a,rv=v+b,x=DamArc.x(kx,tx,tz,rs,rv),z=DamArc.z(kz,tx,tz,rs,rv);long k=key(x,z);
            if(cols.ground(x,z)>=crest) return 0;
            if(dam.containsKey(k)||pond.containsKey(k)) continue;
            // neither dam nor pond: it must be open ground behind the dam, never a pond-side column the pond did not reach
            if(rv<=DamArc.back(sh,Math.max(-DamArc.WIDE,Math.min(DamArc.WIDE,rs)))) return 0;
        }
        // the door (in the face, one block under the pond's surface) and the water in front of it
        long door=key(DamArc.x(kx,tx,tz,s,v-1),DamArc.z(kz,tx,tz,s,v-1));
        if(!dam.containsKey(door)||dam.get(door)>crest-2) return 0;
        Integer mouth=pond.get(key(DamArc.x(kx,tx,tz,s,v-2),DamArc.z(kz,tx,tz,s,v-2)));
        if(mouth==null||mouth>crest-2) return 0;
        return crest-floorP;
    }

    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    static long key(int x,int z) {return (long)x<<32^(z&0xFFFFFFFFL);}
    static int x(long key) {return (int)(key>>32);}
    static int z(long key) {return (int)key;}
}
