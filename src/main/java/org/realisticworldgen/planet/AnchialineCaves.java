package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R275. Anchialine caves: the cenotes of Yucatan, the anchialine pools and lava-coast caves of Hawaii, the blue holes and
 *  banana holes of the Bahamas. A coastal cave in soluble rock, flooded to the level of the sea, where fresh ground water
 *  draining off the land floats as a lens on the heavier salt water that has come in under it from the sea. The boundary
 *  between the two — the HALOCLINE — is the point of the place: a real layer a swimmer meets, sees from above and from
 *  below, and passes through, with water that looks and behaves differently on each side of it.
 *
 *  THE CAUSE, one clause each and every one a field the model already holds:
 *  <ul>
 *  <li>A CAVE SYSTEM IN SOLUBLE ROCK. Every system is grown from a {@link CaveRivers} river, and the rock over it is read
 *      bed by bed from {@link Lithology}: {@link #SOLUBLE_SHARE} of the samples up its roof must be limestone or karst.
 *      Nothing else dissolves into a cave that the sea can flood.</li>
 *  <li>THE COAST CLOSE. Open sea within {@link #COAST_MAX} blocks of the river's downstream end, found by looking for it,
 *      which also says which way it lies. Within {@link CaveRivers#COAST} the river seeks
 *      a sump first. A coastal spring can feed the same flooded passage if no sump fits.</li>
 *  <li>THE SEA'S OWN LEVEL. The river's water where it ends must lie within {@link #LEVEL_SLOP} blocks of the sea-level
 *      datum, because at a coast the water table IS the sea. That level, and no other, is the level of every pool in the
 *      cave.</li>
 *  <li>RAIN ON THE LAND BEHIND. {@link #WET} of regional moisture: no rain, no fresh ground water, and with no fresh water
 *      there is no lens and no halocline — a dry coast has sea caves, not anchialine ones.</li>
 *  <li>ROCK ENOUGH FOR A ROOF. {@link #ROOF_MIN} blocks of rock over every ceiling, and somewhere along the system ground
 *      standing {@link #AIR_MIN} blocks higher again, so at least one chamber has a dome of air over its water: a player
 *      who swims in can surface and breathe.</li>
 *  </ul>
 *
 *  WHY THE CAVE IS WHERE THE HALOCLINE IS. Fresh water and salt water are each nearly saturated with lime, and their
 *  mixture is not: the sharpest solution in a coastal aquifer happens in the mixing zone at the halocline, which is why the
 *  Yucatan conduits run in a flat storey at that depth for tens of kilometres. So the system here is dissolved AT the
 *  halocline and not merely flooded past it: its floor is drawn a few blocks UNDER the interface and its roof a few blocks
 *  OVER it, all the way along. The halocline is therefore visible by construction, and visible for the reason it is visible
 *  in Quintana Roo.
 *
 *  THE LENS. The fresh water floats, so its underside is deep where the lens is thick and shallow where it thins, and it
 *  thins to nothing at the shore, where the fresh water discharges into the sea. {@link #lens} is that thickness: nothing at
 *  the mouth, growing inland over {@link Cave#lensRun} blocks to {@link Cave#lensMax}, with its own slow wobble, so the
 *  halocline is a sloping, wandering sheet and never a plane a clamp drew (R168). A diver at the mouth is in sea water to
 *  the surface; a diver in the inland chamber has ten blocks of fresh water over his head and the salt below his fins.
 *
 *  THE FORM. A master conduit walked from the sump toward the sea, wide and low as a water-table conduit is, with its walls
 *  swelling and pinching on their own and a roof that sags and swells with the bed it follows; two to five CHAMBERS along
 *  it where the rock over it is thickest, lobed and fluted rather than round, with pillars of rock left standing in them and
 *  cupolas dissolved up into their roofs; one or two BRANCHES running inland and dying out; a MOUTH where the conduit
 *  reaches the submerged slope and opens into the sea; and over one chamber, where the rock above is deep enough, a CENOTE:
 *  the roof fallen in, a lobed shaft open to the sky, a slumped rim, and the fallen roof heaped in the water below it.
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns. The generator cuts the system into
 *  the chunk after the cave rivers ({@link Column#carve}) and dresses it after the surface pass ({@link Column#dress}); the
 *  report and the census read the same two answers. Sited per cave-river tile and built lazily
 *  ({@link PlanetModel#anchialineCaves()}), so a chunk on the other side of the planet costs nothing.
 *
 *  WHERE THE BLIND ANIMALS LIVE (R291, R292). Everything under the halocline is their water, and this class is how they find
 *  it: {@code AnchialineCaves.of(model).column(x,z)} and, on it, {@link Column#salt(int)} for the salt water below the
 *  interface, {@link Column#fresh(int)} for the lens above it and {@link Column#haloclineY} for the interface itself. The
 *  biome is {@code realistic_worldgen:anchialine_cave} and its {@code underground_water_creature} list is the spawner. */
public final class AnchialineCaves {
    private static final long SALT=0x0A17_C11EL;
    /** Prints why each candidate river was kept or refused, for the report's funnel and for a probe. */
    static final boolean TRACE=Boolean.getBoolean("rwg.anchialine.trace");

    /** How far open sea is looked for from the river's downstream end. Half again the distance at which the cave river
     *  model refuses a river a resurgence at all near the sea ({@link CaveRivers#COAST}), because that distance is where a
     *  mouth stops being honest and this one is only the bound on the search: the bar that decides a coastal aquifer is
     *  the next clause, the level of its water. */
    public static final double COAST_MAX=CaveRivers.COAST*1.5;
    /** How far the river's own water where it sumps may stand ABOVE the sea-level datum, and how far below it. A water
     *  table at a coast stands a little over the sea and slopes up inland -- that head is what pushes the fresh water out
     *  and what floats the lens (see {@link #lensFor}) -- but a table BELOW the datum is a deep karst river's, out of the
     *  sea's reach, and not an anchialine cave at all. */
    public static final int HEAD_MAX=8,HEAD_UNDER=1;
    /** Share of the rock over the system that must be limestone or karst. */
    public static final double SOLUBLE_SHARE=.70;
    /** Regional moisture at which the land behind a coast makes a fresh-water lens worth the name. */
    public static final double WET=.30;
    /** Rock kept over every ceiling, and the rock laid round the whole void so no aquifer pocket drains into it. */
    public static final int ROOF_MIN=6,SEAL=2;
    /** Blocks of air over the water in the cave's air bell, at least: a player who swims in can surface and breathe. */
    public static final int AIR_MIN=3;
    /** Fresh water over the halocline and salt water under it, in blocks, in the chamber that has to show the layer. */
    public static final int FRESH_MIN=5,SALT_MIN=4;
    /** How deep the water is over the sea floor at the mouth, so a swimmer can swim in rather than walk in. */
    public static final int MOUTH_DEPTH=3;
    /** Longest conduit from the sump to the sea, the step the walk takes, and the arc each side of the sea's bearing the
     *  walk may turn into to stay in soluble rock. */
    static final double CONDUIT_MAX=760,STEP=6,SWEEP=1.15,JOINT_SCALE=83;
    /** Steps a conduit may cut through insoluble cover to break out as a submarine spring, and how near the water it has to
     *  be to spend one. A coastal platform carries whatever the sea has laid over it, and a spring discharging through
     *  that cover cuts the last stretch of it: that is real, and it is the difference between a system a diver can swim
     *  into and one he cannot. But it is a BUDGET and not a licence -- it is spendable only at or under the waterline, or
     *  within {@link #COVER_REACH} of the water, and never inland. */
    static final int GRACE=12;
    static final double COVER_REACH=78;
    /** Steps of insoluble rock a conduit may cross INSIDE the karst to reach limestone it can see beyond, and how far
     *  ahead it looks for that limestone, in steps. A carbonate province is not a solid block of limestone: it carries
     *  lenses and tongues of other rock through it, and a conduit crosses a short one rather than stopping dead at it.
     *  The budget is spent crossing and given back the moment the walk is in limestone again, so it can cross a lens
     *  repeatedly but can never run through country that has no limestone at all. */
    static final int LENS=5,LOOK=5;
    /** A branch's length bounds, and the arc of conduit between chambers. */
    static final double BRANCH_MIN=36,BRANCH_MAX=130,ROOM_GAP=95;
    /** Chamber radius bounds, in blocks, and the conduit's half-width bounds. */
    public static final double ROOM_MIN=12,ROOM_MAX=30,HALF_MIN=5,HALF_MAX=14;
    /** The fresh lens: how thick it may grow inland, and over how many blocks of walk from the mouth it grows. */
    static final double LENS_MIN_MAX=8,LENS_MAX_MAX=18,LENS_RUN_MIN=190,LENS_RUN_MAX=340;
    /** Blocks of lens per block of head on the water table, and the lens a table level with the sea still carries because
     *  the inland end of a system stands back from the shore. Ghyben-Herzberg says forty to one, which on a cave twenty
     *  blocks tall would put every halocline through the floor; what is kept is the RELATION -- the higher the table, the
     *  thicker the lens -- scaled to the cave it has to be visible in. */
    static final double LENS_PER_HEAD=1.5,LENS_BASE=7;
    /** R478: the lens does not stop thickening where its ramp ends. The water table keeps rising inland, so the lens keeps
     *  gaining past {@link #LENS_INLAND_FROM} of its run, by {@link #LENS_INLAND} blocks over {@link #LENS_INLAND_RUN} more:
     *  a metre in a hundred, in the same cave-scaled units as the rest. Without it a conduit wholly inland of the ramp had a
     *  constant-thickness lens and so a plane of a layer, on 6 of 20 systems that never reach the sea. */
    static final double LENS_INLAND=3,LENS_INLAND_FROM=.6,LENS_INLAND_RUN=360;
    /** The halocline's own thickness, in blocks: the layer is a blur, not a line. */
    static final double HALO_MIN=1.0,HALO_MAX=2.6;
    /** Rock over a chamber for its roof to have fallen in as a cenote, and how far a shaft may lean. */
    public static final double CENOTE_ROCK=13;
    /** Share of chambers deep enough under rock whose roof has in fact fallen. */
    static final double CENOTE_SHARE=.62;
    /** Least distance between two systems' nodes. */
    static final double GAP=48;
    /** WHERE THE ROOF IS AND WHERE THE FLOOR IS, and they are not dissolved by the same water.
     *
     *  The ROOF is at the WATER TABLE, which at a coast is the sea's own level: above the water the rock is in air and the
     *  roof spalls and falls, below it the passage is full. So a conduit's ceiling stands from {@link #OVER_MIN} blocks
     *  UNDER the datum to {@link #OVER_MAX} over it, by its own field, and where it stands over it there is a dome of air
     *  on the water -- which is where a swimmer surfaces, and where the roots come down.
     *
     *  The FLOOR is at the HALOCLINE, {@link #UNDER_MIN} to {@link #UNDER_MAX} blocks under the interface, because the
     *  mixing of fresh water and salt is where limestone dissolves fastest and the Yucatan conduits run in a storey at
     *  exactly that depth. So the water column in the cave is, from the top down: air, the fresh lens, the halocline, and
     *  the salt water standing on the floor. */
    static final double UNDER_MIN=3,UNDER_MAX=10,OVER_MIN=-4,OVER_MAX=9;
    /** How hard the roof's own field is weighted downward, so a dome of air is the exception along a passage. */
    static final double AIR_BIAS=3.4;
    /** How far from its middle an air bell reaches, in blocks. */
    static final double BELL_SPAN=34;

    /** What the carve and the dressing put at one block. */
    public enum Block {
        KEEP,AIR,FRESH,HALOCLINE,SALT,SEAL,RUBBLE,
        WALL,BREAKDOWN,SILT,FLOWSTONE,GRAVEL,MUD,SOIL,GRASS,MOSS,MOSS_CARPET,VINE,GLOW_LICHEN,
        CALCITE_UP_BASE,CALCITE_UP_TIP,CALCITE_DOWN_BASE,CALCITE_DOWN_MIDDLE,CALCITE_DOWN_TIP,
        ROOT,ROOT_TIP;
        /** Water of any kind: what a swimmer is in. */
        public boolean water() {return this==FRESH||this==HALOCLINE||this==SALT;}
        /** The cave's own void: its air and its water. */
        public boolean open() {return this==AIR||water();}
        /** Laid whatever was there, rather than only into the void. */
        public boolean held() {return this==WALL||this==BREAKDOWN||this==SILT||this==FLOWSTONE||this==GRAVEL||this==MUD
                ||this==SOIL||this==GRASS||this==MOSS||this==RUBBLE;}
    }

    // ---- The system ----
    /** A chamber on the conduit: a wide, low room dissolved at the water table, lobed and fluted rather than round, with
     *  pillars left standing in it and cupolas up into its roof. */
    public static final class Room {
        public final double lx,lz,arc,radius;
        /** How far its floor drops below the conduit's and its roof rises above it. */
        public final double deepen,heighten;
        /** Its own draw, for the outline's lobes and the pillars in it. */
        public final long seed;
        private final double[] lobeAmp,lobePhase;
        public final double stretchX,stretchZ,eccentricity;
        /** The cenote over it, or null. */
        public Cenote cenote;
        Room(double lx,double lz,double arc,double radius,double deepen,double heighten,double fx,double fz,long seed) {
            this.lx=lx;this.lz=lz;this.arc=arc;this.radius=radius;this.deepen=deepen;this.heighten=heighten;this.seed=seed;
            var rng=new Random(seed);
            // Drawn out along the conduit that made it and lobed hard: a dissolution chamber is a swelling of a passage,
            // so it is longer than it is wide and its wall is a run of bays and buttresses. A first draft at a tenth of
            // this drew a string of five near-circular beads along the trunk (R168).
            eccentricity=.22+.34*rng.nextDouble();
            stretchX=fx;stretchZ=fz;
            lobeAmp=new double[5];lobePhase=new double[5];
            for(int k=0;k<5;k++) {lobeAmp[k]=.17*(.3+.7*rng.nextDouble())/Math.pow(k+2,.92);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
        }
        /** The chamber's outline at a bearing: lobed, drawn out along the conduit, never a circle. */
        public double outline(double ux,double uz) {
            double along=ux*stretchX+uz*stretchZ;
            double shape=1+eccentricity*(2*along*along-1);
            double theta=Math.atan2(uz,ux);
            for(int k=0;k<5;k++) shape+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            return radius*shape;
        }
        /** The flutes of the wall, read at the point the outline puts it, so they are a pure function of the bearing and
         *  the same at every height: what keeps a chamber wall from being a drawn curve. */
        double flute(double ux,double uz) {
            double r0=outline(ux,uz);
            double px=lx+r0*ux,pz=lz+r0*uz;
            return r0*(.075*Noise.value(seed^0x31L,px/19.,0,pz/19.)+.035*Noise.value(seed^0x32L,px/6.3,0,pz/6.3));
        }
    }

    /** A cenote: the roof of a chamber fallen in, a shaft open to the sky, and the roof itself heaped in the water below. */
    public static final class Cenote {
        /** Where the shaft meets the ground, the level of that ground, and the shaft's mean radius. */
        public final double lx,lz,radius;
        public final int rim;
        /** How far, and which way, the shaft leans between the chamber's roof and the ground. */
        public final double leanX,leanZ;
        /** The heap of fallen roof under it: how high it stands over the chamber's floor and how wide it spreads. */
        public final double heap,spread;
        public final long seed;
        private final double[] lobeAmp,lobePhase;
        Cenote(double lx,double lz,int rim,double radius,double leanX,double leanZ,double heap,double spread,long seed) {
            this.lx=lx;this.lz=lz;this.rim=rim;this.radius=radius;this.leanX=leanX;this.leanZ=leanZ;
            this.heap=heap;this.spread=spread;this.seed=seed;
            var rng=new Random(seed);
            lobeAmp=new double[4];lobePhase=new double[4];
            for(int k=0;k<4;k++) {lobeAmp[k]=.11*(.35+.65*rng.nextDouble())/Math.pow(k+2,1.0);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
        }
        /** The shaft's outline at a bearing and a height: lobed, and fluted by a field read where the outline puts the wall. */
        public double outline(double ux,double uz,double t) {
            double theta=Math.atan2(uz,ux);
            double shape=1;
            for(int k=0;k<4;k++) shape+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            // The shaft belled out where it broke through, and is narrowest a little under the rim: a collapse is a cone of
            // fallen rock with a hole at its top, not a drilled tube.
            double bell=1+.34*Noise.smooth(Noise.clamp(1-t,0,1));
            double r0=radius*shape*bell;
            double px=lx+r0*ux,pz=lz+r0*uz;
            return r0*(1+.09*Noise.value(seed^0x41L,px/15.,0,pz/15.)+.04*Noise.value(seed^0x42L,px/5.3,0,pz/5.3));
        }
    }

    /** One anchialine system. Geometry is face-local blocks; {@code node} 0 is the inland end at the cave river's sump and
     *  the last node is the mouth in the sea floor. */
    public static final class Cave {
        public final int face;
        public final long id,riverId;
        public final CaveRivers.River river;
        /** The conduit, its arc lengths, and the ground and its half-width at each node. */
        public final double[] nx,nz,ns,nhalf,nground,nover,nunder;
        /** Where the branches start in the node arrays, so one array holds the conduit and every branch. */
        public final int[] runStart,runEnd;
        public final List<Room> rooms;
        /** The sea the system opens into, and how far it is from the inland end. */
        public final double seaX,seaZ,seaDist;
        /** Whether the conduit gets through to open water, so a diver can swim in from the sea. */
        public final boolean reachesSea;
        /** The sea-level datum, which is this cave's water level, and the level the river had where it ended. */
        public final int sea,riverLevel;
        /** The lens: how thick it grows and over how long a walk from the mouth. */
        public final double lensMax,lensRun;
        /** The ground over the best air bell and where along the conduit it is. */
        public final double bellArc,bellAir;
        /** The chamber that shows the layer best: fresh over the halocline and salt under it. */
        public final double showFresh,showSalt;
        public final long seed;
        /** The bounding box in face-local blocks, and how far any block of this cave is from any of its nodes. */
        public final double minX,maxX,minZ,maxZ,reach;
        public final int minY,maxY;
        public final Cenote cenote;
        /** Arc length of the whole conduit and the total of every run. */
        public final double conduit,length;
        private final int[][] bins;private final double binX,binZ;private final int binsX,binsZ;

        Cave(int face,long id,CaveRivers.River river,double[] nx,double[] nz,double[] ns,double[] nhalf,double[] nground,
             double[] nover,double[] nunder,int[] runStart,int[] runEnd,List<Room> rooms,double seaX,double seaZ,double seaDist,
             boolean reachesSea,int sea,int riverLevel,double lensMax,double lensRun,double bellArc,double bellAir,
             double showFresh,double showSalt,Cenote cenote,long seed) {
            this.face=face;this.id=id;this.river=river;this.riverId=river.id();this.nx=nx;this.nz=nz;this.ns=ns;this.nhalf=nhalf;
            this.nground=nground;this.nover=nover;this.nunder=nunder;this.runStart=runStart;this.runEnd=runEnd;this.rooms=rooms;
            this.seaX=seaX;this.seaZ=seaZ;this.seaDist=seaDist;this.reachesSea=reachesSea;this.sea=sea;this.riverLevel=riverLevel;
            this.lensMax=lensMax;this.lensRun=lensRun;this.bellArc=bellArc;this.bellAir=bellAir;
            this.showFresh=showFresh;this.showSalt=showSalt;this.cenote=cenote;this.seed=seed;
            conduit=ns[runEnd[0]];
            double total=0;for(int r=0;r<runStart.length;r++) total+=ns[runEnd[r]]-ns[runStart[r]];
            length=total;
            double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY,lo2=Double.POSITIVE_INFINITY,hi2=Double.NEGATIVE_INFINITY,far=0;
            for(int i=0;i<nx.length;i++) {
                double pad=nhalf[i]*1.45+SEAL+4;
                lo=Math.min(lo,nx[i]-pad);hi=Math.max(hi,nx[i]+pad);lo2=Math.min(lo2,nz[i]-pad);hi2=Math.max(hi2,nz[i]+pad);
                far=Math.max(far,pad);
            }
            for(var room:rooms) {
                double pad=room.radius*1.45+SEAL+4;
                lo=Math.min(lo,room.lx-pad);hi=Math.max(hi,room.lx+pad);lo2=Math.min(lo2,room.lz-pad);hi2=Math.max(hi2,room.lz+pad);
                far=Math.max(far,pad);
            }
            if(cenote!=null) {
                double pad=cenote.radius*1.8+SEAL+6;
                lo=Math.min(lo,cenote.lx-pad);hi=Math.max(hi,cenote.lx+pad);lo2=Math.min(lo2,cenote.lz-pad);hi2=Math.max(hi2,cenote.lz+pad);
            }
            minX=lo;maxX=hi;minZ=lo2;maxZ=hi2;reach=far;
            double deepest=sea,highest=sea;
            for(int i=0;i<nx.length;i++) {deepest=Math.min(deepest,sea-nunder[i]-6);highest=Math.max(highest,sea+nover[i]+4);}
            for(var room:rooms) {deepest=Math.min(deepest,sea-room.deepen-18);highest=Math.max(highest,sea+room.heighten+8);}
            minY=(int)Math.floor(deepest)-SEAL-2;
            maxY=(int)Math.ceil(cenote!=null?cenote.rim+4:highest)+SEAL+2;
            // A coarse bin per cave over its own box, so a column tests the handful of segments near it rather than all of
            // them: a system is a few hundred blocks long and a chunk reads two hundred and fifty-six columns.
            binX=lo;binZ=lo2;
            binsX=Math.max(1,(int)Math.ceil((hi-lo)/BIN));binsZ=Math.max(1,(int)Math.ceil((hi2-lo2)/BIN));
            var lists=new ArrayList<List<Integer>>(binsX*binsZ);
            for(int k=0;k<binsX*binsZ;k++) lists.add(null);
            for(int r=0;r<runStart.length;r++) for(int i=runStart[r];i<runEnd[r];i++) {
                double pad=Math.max(nhalf[i],nhalf[i+1])*1.45+SEAL+4;
                int x0=bx(Math.min(nx[i],nx[i+1])-pad),x1=bx(Math.max(nx[i],nx[i+1])+pad);
                int z0=bz(Math.min(nz[i],nz[i+1])-pad),z1=bz(Math.max(nz[i],nz[i+1])+pad);
                for(int bzz=z0;bzz<=z1;bzz++) for(int bxx=x0;bxx<=x1;bxx++) {
                    int k=bzz*binsX+bxx;
                    if(lists.get(k)==null) lists.set(k,new ArrayList<>());
                    lists.get(k).add(i);
                }
            }
            bins=new int[binsX*binsZ][];
            for(int k=0;k<bins.length;k++) {
                var l=lists.get(k);
                if(l==null) {bins[k]=EMPTY;continue;}
                var a=new int[l.size()];for(int j=0;j<a.length;j++) a[j]=l.get(j);
                bins[k]=a;
            }
        }
        private static final int[] EMPTY=new int[0];
        static final double BIN=24;
        private int bx(double lx) {return Math.clamp((int)Math.floor((lx-binX)/BIN),0,binsX-1);}
        private int bz(double lz) {return Math.clamp((int)Math.floor((lz-binZ)/BIN),0,binsZ-1);}
        int[] segments(double lx,double lz) {
            if(lx<minX-BIN||lx>maxX+BIN||lz<minZ-BIN||lz>maxZ+BIN) return EMPTY;
            return bins[bz(lz)*binsX+bx(lx)];
        }
        public boolean box(double lx,double lz) {return lx>=minX&&lx<=maxX&&lz>=minZ&&lz<=maxZ;}
        /** How thick the fresh lens is at an arc length from the mouth: nothing at the shore, where the fresh water
         *  discharges into the sea, growing inland over {@link #lensRun} to {@link #lensMax}, with its own slow wobble.
         *  Read from the point rather than from the arc, so a branch and the conduit agree where they cross. */
        public double lens(double lx,double lz) {return lensOf(lensMax,lensRun,seed,lx,lz,seaX,seaZ);}
        /** How thick the halocline itself is where it crosses a point: a blur a block or two deep, never a line. */
        public double blur(double lx,double lz) {
            return HALO_MIN+(HALO_MAX-HALO_MIN)*(.5+.5*Noise.value(seed^0x53L,lx/37.,0,lz/37.));
        }
        /** The level of the fresh/salt interface at a point, in blocks: the sea's datum less the lens. */
        public double interfaceY(double lx,double lz) {return sea-lens(lx,lz);}
        /** The same, spelled for a caller that has a face-local point rather than a column. */
        public double interfaceAt(double lx,double lz) {return interfaceY(lx,lz);}
    }

    // ---- Siting ----
    private final PlanetModel model;
    private final CaveRivers caves;
    private final int side,sea;
    private final Map<Long,List<Cave>> tiles=new ConcurrentHashMap<>();
    private final Map<Long,List<Cave>> rawTiles=new ConcurrentHashMap<>();
    /** 0 unused since the resurgence proxy went (see {@link #site}), 1 no sea near, 2 water not at the sea's level,
     *  3 dry air, 4 rock not soluble,
     *  5 no way through to the sea, 6 no land over it, 7 no air over the water, 8 no chamber, 9 no visible layer,
     *  10 crowded, 11 a water table too far ABOVE the datum (2 is one below it, which is a deep karst river). */
    private final int[] rejected=new int[12];
    private int examined,resurging;

    public static AnchialineCaves of(PlanetModel model) {return model.anchialineCaves();}

    AnchialineCaves(PlanetModel model) {
        this.model=model;this.caves=model.caveRivers();
        side=model.config.side();sea=model.config.seaLevel();
    }

    private static long key(int face,int tx,int tz) {return ((long)face<<42)^((long)tx<<21)^(tz&0x1FFFFFL);}

    /** Every system grown from the rivers whose resurgences lie in one tile, kept clear of the systems the eight tiles round
     *  it draw. Order-independent: a candidate gives way to any conflicting candidate with a lower id whether or not that
     *  one is itself kept, so a tile answers the same however the planet is walked. */
    public List<Cave> tileCaves(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=caves.tileCount()||tz>=caves.tileCount()) return List.of();
        long k=key(face,tx,tz);
        var held=tiles.get(k);
        if(held!=null) return held;
        if(tiles.size()>4096) tiles.clear();
        var mine=raw(face,tx,tz);
        List<Cave> kept;
        if(mine.isEmpty()) kept=List.of();
        else {
            var around=new ArrayList<Cave>();
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) if(dx!=0||dz!=0) around.addAll(raw(face,tx+dx,tz+dz));
            var out=new ArrayList<Cave>();
            for(var c:mine) {
                boolean crowded=false;
                for(var q:mine) if(q.id<c.id&&conflict(c,q)) {crowded=true;break;}
                if(!crowded) for(var q:around) if(q.id<c.id&&conflict(c,q)) {crowded=true;break;}
                if(crowded) {rejected[10]++;continue;}
                out.add(c);
            }
            kept=List.copyOf(out);
        }
        var raced=tiles.putIfAbsent(k,kept);
        return raced!=null?raced:kept;
    }
    /** Two systems conflict when any node of one comes within {@link #GAP} of any node of the other: a bounding circle over
     *  a conduit four hundred blocks long and nine wide would refuse half the coast. */
    private static boolean conflict(Cave a,Cave b) {
        if(a.maxX+GAP<b.minX||b.maxX+GAP<a.minX||a.maxZ+GAP<b.minZ||b.maxZ+GAP<a.minZ) return false;
        for(int i=0;i<a.nx.length;i++) for(int j=0;j<b.nx.length;j++) {
            double pad=a.nhalf[i]+b.nhalf[j]+GAP;
            if(Math.hypot(a.nx[i]-b.nx[j],a.nz[i]-b.nz[j])<pad) return true;
        }
        for(var ra:a.rooms) for(var rb:b.rooms) if(Math.hypot(ra.lx-rb.lx,ra.lz-rb.lz)<ra.radius+rb.radius+GAP) return true;
        return false;
    }
    private List<Cave> raw(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=caves.tileCount()||tz>=caves.tileCount()) return List.of();
        long k=key(face,tx,tz);
        var held=rawTiles.get(k);
        if(held!=null) return held;
        if(rawTiles.size()>16384) rawTiles.clear();
        var out=new ArrayList<Cave>();
        for(var river:caves.tileRivers(face,tx,tz)) {
            var cave=site(face,river);
            if(cave!=null) out.add(cave);
        }
        out.sort(Comparator.comparingLong(c->c.id));
        var list=List.copyOf(out);
        var raced=rawTiles.putIfAbsent(k,list);
        return raced!=null?raced:list;
    }

    /** Where the sea a conduit can actually get to lies, as {x, z, distance}, or null where no open sea is within
     *  {@link #COAST_MAX}. Open sea is the column the cave rivers already call it: ground well under the datum, wet, and
     *  at the datum's own water plane rather than a lake's.
     *
     *  NOT simply the nearest. A conduit is dissolved, so it can only go where the rock dissolves, and the sea it reaches
     *  is the sea the LIMESTONE reaches -- which on a coast where the carbonate runs out along one bearing and not another
     *  is not the sea a compass would pick. Every candidate found is scored by its distance and by how much of the line to
     *  it is insoluble, and the best-scoring one is the sea this system is graded to. */
    public double[] seaTarget(int face,double lx,double lz) {
        double best=Double.POSITIVE_INFINITY;double bx=0,bz=0,bd=0;
        for(double radius=24;radius<=COAST_MAX;radius+=24) {
            int steps=Math.max(16,(int)Math.round(radius/5));
            for(int a=0;a<steps;a++) {
                double ang=2*Math.PI*a/steps+radius*.017;
                double px=lx+radius*Math.cos(ang),pz=lz+radius*Math.sin(ang);
                if(px<CaveRivers.MARGIN||pz<CaveRivers.MARGIN||px>side-CaveRivers.MARGIN||pz>side-CaveRivers.MARGIN) continue;
                var q=model.sampleFace(face,px*2/side-1,pz*2/side-1);
                if(!(q.height()<sea-2&&CaveRivers.wet(q)&&Math.floor(q.water())==sea)) continue;
                double d=Math.hypot(px-lx,pz-lz);
                // How much of the way there is rock a conduit can dissolve.
                // Weighted toward the far end: what decides whether a conduit gets out into the water is whether the
                // limestone reaches the SHORE, not whether it is soluble where the cave already is.
                double hit=0,tried=0;
                for(double t=24;t<d;t+=24) {
                    double weight=.35+1.65*t/d;
                    tried+=weight;
                    if(solubleStorey(face,lx+(px-lx)*t/d,lz+(pz-lz)*t/d)) hit+=weight;
                }
                double insoluble=tried==0?0:1-hit/tried;
                double score=d*(1+4*insoluble);
                if(score<best) {best=score;bx=px;bz=pz;bd=d;}
            }
        }
        return best<Double.POSITIVE_INFINITY?new double[]{bx,bz,bd}:null;
    }

    /** The system one coastal cave river holds, or null. One per river: the flooded storey of a karst coast is one
     *  connected thing, and the river's own sump is where it starts. */
    private Cave site(int face,CaveRivers.River r) {
        examined++;
        if(r.resurges()) resurging++;
        // THE RIVER'S WATER TABLE MUST BE THE SEA'S, and that is asked of the table itself a few lines down rather than
        // read off whether the river sumps.
        //
        // It used to refuse every river that resurges, on this reasoning: a resurgence is graded to a valley inland,
        // CaveRivers refuses a resurgence near the sea, so a river that resurged must be inland. The middle step is not
        // true. CaveRivers looks for the sea within its own COAST; this class looks within COAST_MAX, which is defined
        // as COAST*1.5 -- so by construction there is a band between 320 and 480 blocks of the shore where this class
        // calls a river coastal and CaveRivers does not, and every river in that band resurges and was thrown away
        // here. Measured on MEDIUM at seed 847, algorithm 151: of the twelve rivers with open sea within 480 m, eleven
        // were refused by this clause, and their tables stand at +2, +3, +5, +5, +7, +8, +8, +9, +13, +15, +18 and +42
        // over the datum -- SEVEN of them already inside the band this method goes on to require. Ten of the eleven
        // have their sea between 336 and 480 m, outside CaveRivers' reach; one has it at 240 m and CaveRivers' 24
        // bearings at three radii stepped over it.
        //
        // A coastal spring is as good a start for a flooded storey as a sump is -- Yucatan's systems surface at both --
        // and what actually matters is the one thing this method can measure directly and already does: the height of
        // the water. So the proxy is gone and the table is asked.
        double[] end=point(r,0);
        double lx0=end[0],lz0=end[1];
        // The cheap clauses first, so the search for the sea is only run for a river that could hold a system at all.
        int riverLevel=r.levelAt(0);
        if(sea-riverLevel>HEAD_UNDER) {rejected[2]++;return null;}
        if(riverLevel-sea>HEAD_MAX) {rejected[11]++;return null;}
        double[] world=caves.world(face,lx0,lz0);
        if(model.moisture(model.grid.cellAt(world[0],world[1]))<WET) {rejected[3]++;return null;}
        var seaAt=seaTarget(face,lx0,lz0);
        if(seaAt==null) {rejected[1]++;return null;}
        if(TRACE) System.err.printf(Locale.ROOT,"  river %d head %d sea %.0f%n",r.id(),riverLevel-sea,seaAt[2]);
        long seed=Noise.mix(model.seed^SALT^r.id()*0x9E3779B97F4A7C15L);
        var rng=new Random(seed);
        double lensMax=lensFor(riverLevel-sea,rng.nextDouble());
        double lensRun=LENS_RUN_MIN+(LENS_RUN_MAX-LENS_RUN_MIN)*rng.nextDouble();

        // The conduit: walked from the sump toward the sea through the soluble rock, as far as that rock goes.
        var walk=toSea(face,lx0,lz0,seaAt[0],seaAt[1],seed,false);
        // Where two broad joint intervals barely deflect the conduit, resolve a
        // shorter fracture set. Walk the rock again so the same roof, lithology
        // and sea checks constrain every turn of the finer path.
        var last=walk.points().getLast();
        double arc=(walk.points().size()-1)*STEP;
        if(arc>=2*JOINT_SCALE&&Math.hypot(last[0]-lx0,last[1]-lz0)>.96*arc)
            walk=toSea(face,lx0,lz0,seaAt[0],seaAt[1],seed,true);
        if(TRACE) System.err.printf(Locale.ROOT,"  river %d walk: %s%n",r.id(),walk.why());
        var px=new ArrayList<Double>();var pz=new ArrayList<Double>();
        for(double[] p:walk.points()) {px.add(p[0]);pz.add(p[1]);}
        boolean reachesSea=walk.reachedSea();
        int conduitEnd=px.size()-1;
        // A blind end against a bed can have a cenote inland. A walk that
        // exhausted its entire reach without finding the sea or a rock boundary
        // has no physical terminus. Do not turn the step limit into a chamber.
        if(conduitEnd<3||!reachesSea&&conduitEnd>=(int)(CONDUIT_MAX/STEP)) {rejected[5]++;return null;}
        var runStart=new ArrayList<Integer>();var runEnd=new ArrayList<Integer>();
        runStart.add(0);runEnd.add(conduitEnd);
        // Where the seaward rock gives out early the system is developed the other way instead, inland along the karst
        // from the sump: a conduit system is as long as its limestone, and which end of it is the long one is the
        // limestone's business and not the shore's.
        double back=Math.atan2(lz0-seaAt[1],lx0-seaAt[0]);
        var inward=inland(face,lx0,lz0,back,BRANCH_MAX,seed^0x4D2L);
        if(inward.size()>=3) {
            int start=px.size();
            for(double[] p:inward) {px.add(p[0]);pz.add(p[1]);}
            runStart.add(start);runEnd.add(px.size()-1);
        }

        // Branches: one or two conduits leaving the trunk and running inland, dying out. A flooded karst storey is a maze,
        // not a pipe, and a branch that dead-ends is what makes it one.
        int branches=rng.nextDouble()<.72?(rng.nextDouble()<.45?2:1):0;
        for(int b=0;b<branches&&conduitEnd>6;b++) {
            int from=2+rng.nextInt(Math.max(1,conduitEnd-4));
            double bx=px.get(from),bz=pz.get(from);
            double away=Math.atan2(bz-seaAt[1],bx-seaAt[0])+(rng.nextDouble()-.5)*1.7;
            double want=BRANCH_MIN+(BRANCH_MAX-BRANCH_MIN)*rng.nextDouble();
            var run=inland(face,bx,bz,away,want,seed^(0x9E37L*(b+1)));
            if(run.size()<3) continue;
            int start=px.size();
            for(double[] p:run) {px.add(p[0]);pz.add(p[1]);}
            runStart.add(start);runEnd.add(px.size()-1);
        }

        int n=px.size();
        double[] nx=new double[n],nz=new double[n],ns=new double[n],nhalf=new double[n],nground=new double[n],
                nover=new double[n],nunder=new double[n];
        for(int i=0;i<n;i++) {nx[i]=px.get(i);nz[i]=pz.get(i);}
        // Arc length, per run, so a branch's arc continues from where it left the trunk rather than restarting.
        for(int run=0;run<runStart.size();run++) {
            int a=runStart.get(run),b=runEnd.get(run);
            ns[a]=0;
            for(int i=a+1;i<=b;i++) ns[i]=ns[i-1]+Math.hypot(nx[i]-nx[i-1],nz[i]-nz[i-1]);
        }
        // Every node's own ground, half-width, roof and floor. The roof is held under the ground by ROOF_MIN, and the whole
        // section is referred to the halocline: the floor UNDER_MIN to UNDER_MAX below it, the roof OVER_MIN to OVER_MAX
        // over it, because the mixing zone at the interface is where the rock dissolves.
        boolean anyLand=false;double bellArc=-1,bellAir=0;
        for(int i=0;i<n;i++) {
            var s=model.sampleFace(face,nx[i]*2/side-1,nz[i]*2/side-1);
            nground[i]=s.height();
            if(nground[i]>sea) anyLand=true;
            double swell=.5+.5*Noise.value(seed^0x11L,nx[i]/47.,0,nz[i]/47.);
            double fine=.5+.5*Noise.value(seed^0x12L,nx[i]/13.,0,nz[i]/13.);
            nhalf[i]=HALF_MIN+(HALF_MAX-HALF_MIN)*(.55*swell+.45*fine*fine);
            double interfaceHere=sea-lensOf(lensMax,lensRun,seed,nx[i],nz[i],seaAt[0],seaAt[1]);
            double under=UNDER_MIN+(UNDER_MAX-UNDER_MIN)*(.5+.5*Noise.value(seed^0x13L,nx[i]/71.,0,nz[i]/71.));
            // Weighted DOWN hard: the storey is dissolved at the water table and stands full of water, and the roof
            // rises into the air only where it happens to have gone up into the vadose zone -- which is a few stretches
            // of it and not most of it. Unweighted, three fifths of every system stood above the datum with air over it,
            // which is a dry cave with a pond in the bottom and not an anchialine one.
            double over=OVER_MIN+(OVER_MAX-OVER_MIN)*Math.pow(.5+.5*Noise.value(seed^0x14L,nx[i]/59.,3.3,nz[i]/59.),AIR_BIAS);
            double floorY=interfaceHere-under,roofY=sea+over;
            // Rock over it: on land, ROOF_MIN of it; under the sea, two blocks of sea floor, except at the very mouth.
            double cap=nground[i]>sea?nground[i]-ROOF_MIN:nground[i]-2;
            roofY=Math.min(roofY,cap);
            nover[i]=roofY-sea;nunder[i]=sea-floorY;
        }
        if(TRACE) System.err.printf(Locale.ROOT,"  river %d: head %d, sea %.0f m, nodes %d, land %s, bell %.1f, ground max %.0f%n",
                r.id(),riverLevel-sea,seaAt[2],n,anyLand,bellAir,Arrays.stream(nground).max().orElse(0)-sea);
        if(!anyLand) {rejected[6]++;return null;}
        // THE AIR BELLS. With the roof's own field weighted down, most of a system stands full of water to its ceiling,
        // which is right; but a player has to be able to surface and breathe somewhere in it, and every cenote system has
        // chambers with air in them. So one stretch -- the one with the most rock over it, which is where a roof can rise
        // furthest without breaking through -- is lifted into the vadose zone, and a second one is where a roll and the
        // rock allow. Chosen rather than hoped for, because it is a rule R275 states outright.
        int bell=-1;double canAir=0;
        for(int i=0;i<n;i++) {
            double can=Math.min(nground[i]-ROOF_MIN,sea+OVER_MAX)-sea;
            if(can>canAir) {canAir=can;bell=i;}
        }
        if(bell<0||canAir<AIR_MIN) {rejected[7]++;return null;}
        int second=-1;double secondAir=0;
        if(Noise.unit(seed^0x41L)<.55) for(int i=0;i<n;i++) {
            if(Math.hypot(nx[i]-nx[bell],nz[i]-nz[bell])<2*BELL_SPAN) continue;
            double can=Math.min(nground[i]-ROOF_MIN,sea+OVER_MAX)-sea;
            if(can>secondAir&&can>=AIR_MIN) {secondAir=can;second=i;}
        }
        for(int i=0;i<n;i++) {
            double can=Math.min(nground[i]-ROOF_MIN,sea+OVER_MAX)-sea;
            if(can<=0) continue;
            double lift=Noise.smooth(Noise.clamp(1-Math.hypot(nx[i]-nx[bell],nz[i]-nz[bell])/BELL_SPAN,0,1));
            if(second>=0) lift=Math.max(lift,Noise.smooth(Noise.clamp(1-Math.hypot(nx[i]-nx[second],nz[i]-nz[second])/BELL_SPAN,0,1)));
            nover[i]=Math.max(nover[i],lift*can);
        }
        bellArc=ns[bell];bellAir=canAir;
        // Soluble rock: sampled bed by bed through the storey the cave is dissolved IN -- floor, middle and roof -- and
        // again in the rock over the roof, at nodes spread along the whole system. A conduit runs in the rock it has
        // dissolved; a conduit through sandstone is a hole somebody drilled.
        int soluble=0,sampled=0;
        for(int i=0;i<n;i+=Math.max(1,n/14)) {
            double roofY=sea+nover[i],floorY=sea-nunder[i];
            for(int k=0;k<4;k++) {
                double y=k<3?floorY+(roofY-floorY)*(k+.5)/3.:roofY+Math.max(2,(nground[i]-roofY)*.5);
                sampled++;
                if(CaveRivers.soluble(caves.unit(face,nx[i],nz[i],y))) soluble++;
            }
        }
        if(TRACE) {
            int province=0;for(int i=0;i<n;i++) if(caves.soluble(face,nx[i],nz[i])) province++;
            System.err.printf(Locale.ROOT,"    soluble beds %d/%d, carbonate province at %d/%d nodes%n",soluble,sampled,province,n);
        }
        if(sampled==0||soluble<SOLUBLE_SHARE*sampled) {rejected[4]++;return null;}

        // Chambers, on the stretches with the most rock over them: a room grows where the roof could carry one.
        var rooms=new ArrayList<Room>();
        double lastArc=-1e9,wantGap=ROOM_GAP;
        for(int i=3;i<conduitEnd-2;i++) {
            if(ns[i]-lastArc<wantGap) continue;
            double rock=nground[i]-(sea+nover[i]);
            if(nground[i]<=sea+ROOF_MIN||rock<ROOF_MIN) continue;
            if(Noise.unit(seed^0x21L^i*0x9E3779B97F4A7C15L)>.62) continue;
            double roomy=Noise.clamp(rock/26.,0,1);
            // Heavy-tailed: most swellings of a passage are small and now and then one is a hall. A flat draw made every
            // chamber the same size, which with an even spacing read as a string of beads.
            double draw=Noise.clamp(.25+.75*roomy*(.55+.75*Noise.unit(seed^0x22L^i)),0,1);
            double radius=ROOM_MIN+(ROOM_MAX-ROOM_MIN)*Math.pow(draw,1.5);
            double fx=nx[Math.min(n-1,i+1)]-nx[Math.max(0,i-1)],fz=nz[Math.min(n-1,i+1)]-nz[Math.max(0,i-1)];
            double fl=Math.hypot(fx,fz);if(fl<1e-9) {fx=1;fz=0;} else {fx/=fl;fz/=fl;}
            double deepen=2+7*Noise.unit(seed^0x23L^i);
            double heighten=Math.max(0,Math.min(rock-ROOF_MIN,1+6*Noise.unit(seed^0x24L^i)));
            rooms.add(new Room(nx[i],nz[i],ns[i],radius,deepen,heighten,fx,fz,Noise.mix(seed^0x25L^i*0x51L)));
            lastArc=ns[i];
            // The next one is its own distance away, so chambers are not spaced on a lattice.
            wantGap=ROOM_GAP*(.85+1.05*Noise.unit(seed^0x26L^i*0x63L));
            if(rooms.size()>=4) break;
        }
        if(rooms.isEmpty()) {rejected[8]++;return null;}

        // The chamber that shows the layer: fresh water over the interface and salt water under it, both deep enough to see
        // along. Without one the place is a flooded cave and not an anchialine one, so this is a bar and not a decoration.
        double showFresh=0,showSalt=0;
        for(int i=0;i<n;i++) {
            double interfaceHere=sea-lensOf(lensMax,lensRun,seed,nx[i],nz[i],seaAt[0],seaAt[1]);
            double roofY=sea+nover[i],floorY=sea-nunder[i];
            double lift=0,sink=0;
            for(var room:rooms) if(Math.hypot(room.lx-nx[i],room.lz-nz[i])<room.radius) {lift=Math.max(lift,room.heighten);sink=Math.max(sink,room.deepen);}
            double fresh=Math.min(roofY+lift,sea)-interfaceHere,salt=interfaceHere-(floorY-sink);
            if(Math.min(fresh,salt)>Math.min(showFresh,showSalt)) {showFresh=fresh;showSalt=salt;}
        }
        if(showFresh<FRESH_MIN||showSalt<SALT_MIN) {rejected[9]++;return null;}

        // The cenote: over the chamber with the most rock on it, where there is enough of it, and where the ground is dry,
        // level enough and off every channel — a collapse is a hole in the ground, not a notch in a bank.
        Cenote cenote=null;
        Room best=null;double bestRock=0;
        for(var room:rooms) {
            var s=model.sampleFace(face,room.lx*2/side-1,room.lz*2/side-1);
            double rock=s.height()-(sea+room.heighten);
            if(rock>bestRock) {bestRock=rock;best=room;}
        }
        boolean mustCollapse=!reachesSea;
        if(best!=null&&bestRock>=CENOTE_ROCK&&(mustCollapse||Noise.unit(seed^0x31L)<CENOTE_SHARE)) {
            var s=model.sampleFace(face,best.lx*2/side-1,best.lz*2/side-1);
            boolean dry=!Double.isFinite(s.water())&&s.height()>sea+ROOF_MIN&&s.channelDistance()>=3&&s.wetland()<Wetlands.BIOME_BAR;
            if(dry) {
                double lean=(rng.nextDouble()-.5)*best.radius*.5,leanAng=rng.nextDouble()*2*Math.PI;
                // The shaft has to fall INSIDE the chamber whose roof it was, lean and bell included: a shaft wider than
                // the room it opens into hangs over rock that has no floor under it.
                double room=Math.max(4,(best.radius-3-Math.abs(lean))/1.35);
                double radius=Math.max(4,Math.min(best.radius*(.40+.30*rng.nextDouble()),room));
                cenote=new Cenote(best.lx+lean*Math.cos(leanAng),best.lz+lean*Math.sin(leanAng),
                        s.top(model.config.seaLevel()),radius,lean*Math.cos(leanAng),lean*Math.sin(leanAng),
                        bestRock*(.35+.4*rng.nextDouble()),radius*(1.5+.9*rng.nextDouble()),Noise.mix(seed^0x32L));
                best.cenote=cenote;
            }
        }
        // A WAY IN, and it must be one or the other: a mouth the sea can be swum in at, or a roof that has fallen so the
        // sky comes down the shaft. A flooded chamber with neither is a cave nobody could ever reach, and R275 is explicit
        // that the place has to be reachable.
        if(!reachesSea&&cenote==null) {rejected[5]++;return null;}
        int[] rs=new int[runStart.size()],re=new int[runEnd.size()];
        for(int i=0;i<rs.length;i++) {rs[i]=runStart.get(i);re[i]=runEnd.get(i);}
        return new Cave(face,Noise.mix(seed^0xA17L),r,nx,nz,ns,nhalf,nground,nover,nunder,rs,re,rooms,
                seaAt[0],seaAt[1],seaAt[2],reachesSea,sea,riverLevel,lensMax,lensRun,bellArc,bellAir,showFresh,showSalt,cenote,seed);
    }
    /** How thick the fresh lens grows inland, from the head on the water table where the river sumps: the higher the
     *  table stands over the sea, the deeper the fresh water floats before the salt is reached. */
    public static double lensFor(double head,double draw) {
        return Noise.clamp(LENS_BASE+LENS_PER_HEAD*Math.max(0,head)+3*draw,LENS_MIN_MAX,LENS_MAX_MAX);
    }
    /** The lens thickness at a point, before a cave exists to ask: the same field {@link Cave#lens} reads. */
    private static double lensOf(double lensMax,double lensRun,long seed,double lx,double lz,double seaX,double seaZ) {
        double d=Math.hypot(lx-seaX,lz-seaZ);
        double grow=Noise.smooth(Noise.clamp((d-12)/lensRun,0,1));
        double wobble=1.35*Noise.value(seed^0x51L,lx/64.,0,lz/64.)+.55*Noise.value(seed^0x52L,lx/19.,0,lz/19.);
        double inland=LENS_INLAND*Noise.smooth(Noise.clamp((d-LENS_INLAND_FROM*lensRun)/LENS_INLAND_RUN,0,1));
        return Math.max(0,lensMax*grow+inland+wobble*grow);
    }
    /** A per-node field read at the node nearest a point: how the siting measures what the column rule will build. */
    private static double atNearest(double[] field,double[] nx,double[] nz,double lx,double lz) {
        int best=0;double bestD=Double.POSITIVE_INFINITY;
        for(int i=0;i<nx.length;i++) {
            double d=Math.hypot(nx[i]-lx,nz[i]-lz);
            if(d<bestD) {bestD=d;best=i;}
        }
        return field[best];
    }

    /** How far a conduit got, whether it reached open water, and what stopped it. */
    record Walk(List<double[]> points,boolean reachedSea,String why) {}
    /** The walk from the sump toward the sea. Not a line drawn between two points: at every step the conduit looks at
     *  seven bearings within {@link #SWEEP} of the sea's and takes the one that keeps it in SOLUBLE ROCK, breaking ties by
     *  its own wander field and by how much ground it makes toward the water. That is the honest order of things -- a
     *  conduit goes where the limestone goes, and the sea is only what it is graded to -- and it is what stops a system
     *  from running four hundred blocks through sandstone because the shore happened to lie that way.
     *
     *  It stops when it is under open water deep enough to swim in, which gives the system a MOUTH a diver can swim in at,
     *  and otherwise where the soluble rock gives out, which leaves the system with no way in but a collapse from above.
     *  Both are real: the cenotes of Quintana Roo that connect to the sea are dived through, and the ones that do not are
     *  still anchialine, because the salt water below their haloclines seeped in through the rock and never needed a
     *  passage a person could fit through. */
    private Walk toSea(int face,double lx,double lz,double seaX,double seaZ,long seed,boolean fine) {
        var out=new ArrayList<double[]>();
        double x=lx,z=lz,run=0;int cover=GRACE,lens=LENS;
        out.add(new double[]{x,z});
        for(int step=0;step<(int)(CONDUIT_MAX/STEP);step++) {
            double want=Math.atan2(seaZ-z,seaX-x);
            // The wander: a field read at the point, so the same conduit is walked whichever tile asks. A straight line
            // from a sump to a beach is the one thing a conduit is not (R168).
            double swing=1.05*Noise.value(seed^0x61L,x/JOINT_SCALE,0,z/JOINT_SCALE)+.45*Noise.value(seed^0x62L,x/27.,0,z/27.);
            if(fine)swing+=.85*Noise.value(seed^0x63L,x/19.,0,z/19.);
            double prefer=want+swing*.85;
            // The pull toward the water grows as the conduit spends its length: near its sump a conduit wanders where the
            // rock lets it, and near its spring it is a master conduit graded to base level and runs for the water. Flat,
            // the wander spent the whole four hundred and sixty metres meandering and a third of the walks never arrived.
            double pull=.9+4*Math.pow(run/CONDUIT_MAX,2);
            double bestScore=Double.NEGATIVE_INFINITY,bestAng=prefer;
            boolean anyHere=false,anyAhead=false;
            var here=model.sampleFace(face,x*2/side-1,z*2/side-1);
            // Whether this step is near enough the water to be allowed to spend the cover budget. Armed and re-armed by
            // WHERE THE WALK IS, not once and for good: an earlier draft armed the budget the first time the ground
            // dipped to the waterline, which could be a hollow well inland, and the nine steps were spent there and gone
            // by the time the walk actually reached the coast -- so a system whose conduit ended two blocks under water,
            // twenty-four metres from open sea, was recorded as having no way in from it.
            boolean nearWater=here.height()<=sea+2||Math.hypot(seaX-x,seaZ-z)<=COVER_REACH;
            for(int k=-3;k<=3;k++) {
                double ang=prefer+k*SWEEP/3;
                double px=x+STEP*Math.cos(ang),pz=z+STEP*Math.sin(ang);
                if(px<CaveRivers.MARGIN||pz<CaveRivers.MARGIN||px>side-CaveRivers.MARGIN||pz>side-CaveRivers.MARGIN) continue;
                // What the rock offers along this bearing: the next step, and further along it, so the walk can see
                // limestone across a lens of cover and cross to it instead of stopping at its edge.
                boolean soluble=solubleStorey(face,px,pz);
                boolean mid=solubleStorey(face,x+3*STEP*Math.cos(ang),z+3*STEP*Math.sin(ang));
                boolean far=solubleStorey(face,x+LOOK*STEP*Math.cos(ang),z+LOOK*STEP*Math.sin(ang));
                if(soluble) anyHere=true;
                if(mid||far) anyAhead=true;
                double toward=(Math.hypot(seaX-x,seaZ-z)-Math.hypot(seaX-px,seaZ-pz))/STEP;
                // Weighted so the WANDER decides wherever the rock allows it and the sea only breaks ties: at three the
                // pull toward the water beat the swing at every step and the trunk ran dead straight from the sump to the
                // beach, which is the one thing a dissolved conduit never does (R168). Solubility still overrides both.
                double score=(soluble?100:0)+(mid?45:0)+(far?25:0)+toward*pull-Math.abs(k)*.55;
                if(score>bestScore) {bestScore=score;bestAng=ang;}
            }
            // At the shoreline the platform is under whatever the sea has laid over it, and a conduit discharging as a
            // submarine spring cuts the last blocks of that cover: so once the ground is at or below the waterline the
            // walk may carry on out of the soluble rock, but only for GRACE steps and only straight out to sea.
            if(anyHere) lens=LENS;// back in limestone: the crossing budget is given back
            else if(anyAhead) {
                // A lens of cover inside the karst, with limestone beyond it: cross it, on the crossing budget.
                if(lens<=0) return new Walk(out,false,String.format(Locale.ROOT,
                        "the lens of insoluble rock ran past %.0f m, %.0f m short of the water",LENS*STEP,Math.hypot(seaX-x,seaZ-z)));
                lens--;
            } else if(!nearWater)
                return new Walk(out,false,String.format(Locale.ROOT,"the soluble rock gave out %.0f m short of the water",
                        Math.hypot(seaX-x,seaZ-z)));
            else if(cover<=0)
                return new Walk(out,false,String.format(Locale.ROOT,"the cover over the platform ran past %.0f m of cutting, %.0f m short",
                        GRACE*STEP,Math.hypot(seaX-x,seaZ-z)));
            else {cover--;bestAng=want;}
            x+=STEP*Math.cos(bestAng);z+=STEP*Math.sin(bestAng);run+=STEP;
            if(x<CaveRivers.MARGIN||z<CaveRivers.MARGIN||x>side-CaveRivers.MARGIN||z>side-CaveRivers.MARGIN)
                return new Walk(out,false,"it ran into the margin at the edge of the face");
            out.add(new double[]{x,z});
            var s=model.sampleFace(face,x*2/side-1,z*2/side-1);
            if(s.height()<=sea-MOUTH_DEPTH&&CaveRivers.wet(s)&&Math.floor(s.water())==sea) {
                // A few blocks further out, so the mouth is a hole in the slope with water in front of it.
                for(int k=0;k<2;k++) {
                    x+=STEP*Math.cos(bestAng);z+=STEP*Math.sin(bestAng);
                    out.add(new double[]{x,z});
                }
                return new Walk(out,true,"it reached open water");
            }
        }
        return new Walk(out,false,"it ran out of steps");
    }
    /** Whether the storey the conduit runs in is soluble at a face-local point: the beds at the water table and a little
     *  under it, read from {@link Lithology} -- the rock the walls are actually made of, which is finer than the coarse
     *  province the cave rivers site their resurgences by and is the thing the rule is about. */
    boolean solubleStorey(int face,double lx,double lz) {
        // Down to the floor the rule actually cuts, not to the datum: at a shore the ground stands a metre or two over the
        // sea, so a sample at the datum reads whatever cover lies on the platform rather than the platform. The cave's own
        // floor goes to thirty-five blocks under the datum, and limestone anywhere in that storey is a storey a conduit
        // can run in.
        for(int d=0;d<=STOREY;d+=8) if(CaveRivers.soluble(caves.unit(face,lx,lz,sea-d))) return true;
        return false;
    }
    /** How far under the datum the storey a conduit can run in reaches. */
    static final int STOREY=32;
    /** A branch: walked inland from a point on the trunk, wandering, dying out where it runs out of rock over it. */
    private List<double[]> inland(int face,double lx,double lz,double bearing,double want,long seed) {
        var out=new ArrayList<double[]>();
        double x=lx,z=lz;
        out.add(new double[]{x,z});
        for(double run=0;run<want;run+=STEP) {
            double swing=1.2*Noise.value(seed^0x71L,x/61.,0,z/61.)+.5*Noise.value(seed^0x72L,x/21.,0,z/21.);
            double ang=bearing+swing*.9;
            x+=STEP*Math.cos(ang);z+=STEP*Math.sin(ang);
            if(x<CaveRivers.MARGIN||z<CaveRivers.MARGIN||x>side-CaveRivers.MARGIN||z>side-CaveRivers.MARGIN) break;
            if(!solubleStorey(face,x,z)) break;
            var s=model.sampleFace(face,x*2/side-1,z*2/side-1);
            if(s.height()<sea+ROOF_MIN) break;
            out.add(new double[]{x,z});
        }
        return out;
    }

    /** The face-local point at an arc length along a cave river. */
    private static double[] point(CaveRivers.River r,double s) {
        int j=r.segment(s);
        double t=Noise.clamp((s-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);
        return new double[]{r.x(j)+(r.x(j+1)-r.x(j))*t,r.z(j)+(r.z(j+1)-r.z(j))*t};
    }
    /** World block X/Z of a cave's inland end, and of any face-local point on its face. */
    public double[] world(Cave c) {return caves.world(c.face,c.nx[0],c.nz[0]);}
    public double[] world(int face,double lx,double lz) {return caves.world(face,lx,lz);}
    /** World block X/Z of a cave's mouth in the sea floor, and of its cenote where it has one. */
    public double[] mouth(Cave c) {return caves.world(c.face,c.nx[c.runEnd[0]],c.nz[c.runEnd[0]]);}

    // ---- Lookup ----
    /** Every system whose river's resurgence lies in the tile holding a world column or in the tiles round it. A conduit
     *  runs up to {@link #CONDUIT_MAX} blocks away from its river, so the ring is two tiles wide where a tile is 1024. */
    public List<Cave> cavesAround(double blockX,double blockZ) {
        double[] p=caves.faceLocal(blockX,blockZ);
        if(p==null) return List.of();
        int face=(int)p[0];
        int tx=(int)Math.floor(p[1]/CaveRivers.TILE),tz=(int)Math.floor(p[2]/CaveRivers.TILE);
        var out=new ArrayList<Cave>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) out.addAll(tileCaves(face,tx+dx,tz+dz));
        return out;
    }
    /** Every system on the planet, tile by tile. Builds every cave-river tile; for the census and the reports only. */
    public List<Cave> all() {
        var out=new ArrayList<Cave>();
        for(int f=0;f<model.config.faces();f++) for(int tz=0;tz<caves.tileCount();tz++) for(int tx=0;tx<caves.tileCount();tx++)
            out.addAll(tileCaves(f,tx,tz));
        return out;
    }
    public String census() {
        return String.format(Locale.ROOT,"%d cave rivers examined, %d of them resurging rather than sumping (which is no "
                        +"longer a reason to refuse one); rejected: %d unused, "
                        +"%d with no open sea within %.0f m, %d whose water table lies below the datum (deep karst rivers), "
                        +"%d whose water table stands over %d m above it, %d under dry air, "
                        +"%d whose rock is not soluble, %d with no way through to the sea, %d with no land over them, "
                        +"%d with no air over the water, %d with no chamber, %d with no visible layer, "
                        +"%d crowding a system already drawn",
                examined,resurging,rejected[0],rejected[1],COAST_MAX,rejected[2],rejected[11],HEAD_MAX,rejected[3],rejected[4],
                rejected[5],rejected[6],rejected[7],rejected[8],rejected[9],rejected[10]);
    }

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[16384];
    private static final Column NONE=new Column();
    /** The system at one world block column, or null where none reaches. Racy direct-mapped memo, as the tiankeng's and the
     *  blue holes' are: the biome source asks a column once per vertical quart and the answer is a pure function of
     *  position. */
    public Column column(int blockX,int blockZ) {
        long k=(long)blockX<<32^(blockZ&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(blockX,blockZ);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }
    private Column compute(int blockX,int blockZ) {
        double[] p=caves.faceLocal(blockX+.5,blockZ+.5);
        if(p==null) return null;
        int face=(int)p[0];
        int tx=(int)Math.floor(p[1]/CaveRivers.TILE),tz=(int)Math.floor(p[2]/CaveRivers.TILE);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            for(var cave:tileCaves(face,tx+dx,tz+dz)) {
                if(!cave.box(p[1],p[2])) continue;
                var column=new Column(this,cave,p[1],p[2],blockX,blockZ);
                if(column.touched) return column;
            }
        return null;
    }
    /** Whether any system can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        for(int z=0;z<=16;z+=16) for(int x=0;x<=16;x+=16) {
            double[] p=caves.faceLocal(minX+x,minZ+z);
            if(p==null) continue;
            int face=(int)p[0];
            int tx=(int)Math.floor(p[1]/CaveRivers.TILE),tz=(int)Math.floor(p[2]/CaveRivers.TILE);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
                for(var cave:tileCaves(face,tx+dx,tz+dz))
                    if(p[1]>=cave.minX-16&&p[1]<=cave.maxX+16&&p[2]>=cave.minZ-16&&p[2]<=cave.maxZ+16) return true;
        }
        return false;
    }
    /** R275's biome claim at a block (a quart's centre): the cave's own void and the rock just round it, so the water, the
     *  air over it, the walls and the floor are one biome and the country outside is not. The cenote's shaft is claimed up
     *  to a little over its rim, so the shaft of daylight is the cave's too. */
    public boolean claims(int blockX,int y,int blockZ) {
        var c=column(blockX,blockZ);
        return c!=null&&c.inside&&y>=c.floorY-3&&y<=c.ceilY+3;
    }

    // ---- One block column ----
    /** How one system treats one block column, resolved once for every height. */
    public static final class Column {
        public final Cave cave;
        public final int x,z,minY,maxY;
        /** Face-local position. */
        public final double lx,lz;
        /** Whether the column stands in the cave's own void at any height, and whether it is touched at all (the void or
         *  the rock sealed round it). */
        public final boolean inside,touched;
        /** The top of the floor and the underside of the roof, in blocks. */
        public final int floorY,ceilY;
        /** The fresh/salt interface here and the blur round it, and the level of the sea, which is the water's level. */
        public final double haloclineY,blur;
        public final int sea;
        /** Whether the column stands under the cenote's shaft, and whether it is open to the sky there. */
        public final boolean shaft;
        /** Whether a pillar of rock was left standing here: the column is inside the system and solid through it. */
        public final boolean pillar;
        /** Where the column stands: in a chamber, in the mouth's last blocks, over the heap under a cenote. */
        public final boolean room,mouth;
        /** The nearest node's ground, and how far the nearest wall is (0 inside). */
        public final double ground,outside;
        private final byte[] code;
        private final AnchialineCaves owner;
        static final byte OUT=0,VOID=1,FLOOR=2,RING=3,PILLAR=4;

        private Column() {owner=null;cave=null;x=z=minY=maxY=floorY=ceilY=sea=0;lx=lz=haloclineY=blur=ground=outside=0;
            inside=touched=shaft=room=mouth=pillar=false;code=new byte[0];}

        Column(AnchialineCaves owner,Cave cave,double lx,double lz,int blockX,int blockZ) {
            this.owner=owner;this.cave=cave;this.lx=lx;this.lz=lz;this.x=blockX;this.z=blockZ;this.sea=cave.sea;
            haloclineY=cave.interfaceY(lx,lz);blur=cave.blur(lx,lz);
            // What the conduit and its branches offer here: the nearest segment's wall, roof and floor.
            double bestOut=Double.POSITIVE_INFINITY,roof=Double.NEGATIVE_INFINITY,floor=Double.POSITIVE_INFINITY,near=cave.nground[0];
            double nearOver=cave.nover[0],nearUnder=cave.nunder[0];
            boolean any=false,inMouth=false;
            int mouthNode=cave.runEnd[0];
            for(int i:cave.segments(lx,lz)) {
                double ax=cave.nx[i],az=cave.nz[i],vx=cave.nx[i+1]-ax,vz=cave.nz[i+1]-az;
                double len2=Math.max(1e-9,vx*vx+vz*vz);
                double t=Noise.clamp(((lx-ax)*vx+(lz-az)*vz)/len2,0,1);
                double d=Math.hypot(lx-ax-vx*t,lz-az-vz*t);
                double half=Noise.lerp(cave.nhalf[i],cave.nhalf[i+1],t);
                // The walls swell and pinch on their own and are frayed at the block scale, so no run of conduit is a
                // swept tube: the field is read at the point, not along the arc.
                double swell=1+.26*Noise.value(cave.seed^0x81L,lx/23.,0,lz/23.)+.13*Noise.value(cave.seed^0x82L,lx/7.1,0,lz/7.1);
                double wall=Math.max(1.4,half*swell);
                double out=d-wall;
                if(out<bestOut) {
                    bestOut=out;
                    near=Noise.lerp(cave.nground[i],cave.nground[i+1],t);
                    nearOver=Noise.lerp(cave.nover[i],cave.nover[i+1],t);
                    nearUnder=Noise.lerp(cave.nunder[i],cave.nunder[i+1],t);
                }
                if(out<=SEAL) {
                    double over=Noise.lerp(cave.nover[i],cave.nover[i+1],t),under=Noise.lerp(cave.nunder[i],cave.nunder[i+1],t);
                    // The roof sags and swells with the bed it follows, and the floor is lumpy with breakdown; neither is
                    // a swept surface.
                    over+=1.5*Noise.value(cave.seed^0x83L,lx/29.,0,lz/29.)+.75*Noise.value(cave.seed^0x84L,lx/8.3,0,lz/8.3);
                    under+=1.3*Noise.value(cave.seed^0x85L,lx/31.,7.1,lz/31.)+.6*Noise.value(cave.seed^0x86L,lx/6.7,1.3,lz/6.7);
                    if(out<=0) any=true;
                    double[] band=pinch(cave.sea+over,cave.sea-under,wall,d);
                    roof=Math.max(roof,band[0]);floor=Math.min(floor,band[1]);
                    // The mouth: the last blocks of the trunk, where the roof is lifted to the sea floor so the conduit
                    // opens into the water rather than ending under it.
                    if(cave.reachesSea&&i>=mouthNode-3&&i<mouthNode) {
                        double open=Noise.smooth(Noise.clamp((i+t-(mouthNode-3))/3.,0,1));
                        double g=Noise.lerp(cave.nground[i],cave.nground[i+1],t);
                        roof=Math.max(roof,Noise.lerp(roof,g+1,open));
                        if(open>.35) inMouth=true;
                    }
                }
            }
            // The chambers: wider, deeper and taller than the conduit through them, lobed and fluted rather than round.
            boolean inRoom=false;
            for(var r:cave.rooms) {
                double dx=lx-r.lx,dz=lz-r.lz,d=Math.hypot(dx,dz);
                if(d>r.radius*1.6+SEAL+2) continue;
                double ux=d>1e-6?dx/d:1,uz=d>1e-6?dz/d:0;
                double wall=r.outline(ux,uz)+r.flute(ux,uz);
                double out=d-wall;
                if(out>=bestOut&&out>SEAL) continue;
                if(out<bestOut) bestOut=out;
                if(out<=SEAL) {
                    // Toward its wall the chamber closes back down to the conduit's own section rather than ending as a
                    // cylinder: a room is a swelling of a passage.
                    double taper=Noise.smooth(Noise.clamp((wall-d)/Math.max(4,wall*.45),0,1));
                    double base=cave.sea-nearUnder;
                    double top=cave.sea+nearOver;
                    double cupola=r.heighten*taper*(.6+.6*(.5+.5*Noise.value(r.seed^0x91L,lx/17.,0,lz/17.)));
                    double sink=r.deepen*taper*(.5+.7*(.5+.5*Noise.value(r.seed^0x92L,lx/21.,3.7,lz/21.)));
                    if(out<=0) {any=true;inRoom=true;}
                    double[] band=pinch(top+cupola,base-sink,wall,d);
                    roof=Math.max(roof,band[0]);floor=Math.min(floor,band[1]);
                }
            }
            room=inRoom;mouth=inMouth;
            // The cenote's shaft, from the chamber's roof to the sky.
            boolean inShaft=false;
            var cen=cave.cenote;
            if(cen!=null) {
                double dx=lx-cen.lx,dz=lz-cen.lz,d=Math.hypot(dx,dz);
                if(d<=cen.radius*2.2+SEAL) {
                    double ux=d>1e-6?dx/d:1,uz=d>1e-6?dz/d:0;
                    double wall=cen.outline(ux,uz,.5);
                    double out=d-wall;
                    if(out<bestOut) bestOut=out;
                    // Only INSIDE the shaft: the seal ring round it is rock, and raising its roof too made a ring of
                    // columns forty blocks tall that the census counted as air over the water.
                    if(out<=0) {any=true;inShaft=true;roof=Math.max(roof,cen.rim+1);}
                }
            }
            shaft=inShaft;
            // A void that got a roof and no floor, or the other way about: a shaft column the chamber's own outline does
            // not reach. Its floor is the storey's own, which is where the water in it stands. Left unguarded this rolled
            // an infinite floor into Integer.MAX_VALUE and the column's whole band overflowed to nothing.
            if(any) {
                if(!Double.isFinite(floor)) floor=cave.sea-nearUnder;
                if(!Double.isFinite(roof)) roof=cave.sea+nearOver;
            }
            outside=Math.max(0,bestOut);ground=near;
            inside=any;touched=bestOut<=SEAL&&roof>Double.NEGATIVE_INFINITY;
            if(!touched) {floorY=ceilY=cave.sea;minY=maxY=cave.sea;code=new byte[0];pillar=false;return;}
            // Under the cenote, the roof that fell is on the floor: a heap of breakdown in the water, sometimes standing
            // out of it as an island, banked and lumpy rather than a cone.
            if(cen!=null) {
                double d=Math.hypot(lx-cen.lx,lz-cen.lz);
                double pile=cen.heap*Noise.smooth(Noise.clamp(1-d/Math.max(6,cen.spread),0,1));
                pile*=(.55+.75*(.5+.5*Noise.value(cen.seed^0xA1L,lx/11.,0,lz/11.)))
                        +.9*Noise.value(cen.seed^0xA2L,lx/4.3,0,lz/4.3);
                if(pile>0) floor=Math.max(floor,Math.min(cave.sea+3,floor+pile));
            }
            int rawFloor=(int)Math.floor(floor),rawCeil=(int)Math.floor(roof);
            if(rawCeil<=rawFloor) rawCeil=rawFloor+1;
            floorY=rawFloor;ceilY=rawCeil;
            minY=floorY-SEAL-1;maxY=ceilY+SEAL+1;
            code=new byte[maxY-minY+1];
            // R478: never inside a cenote's own shaft. A dissolution pillar is a patch of a noise field inside a chamber, and
            // nothing asked whether the patch fell under the opening: on MEDIUM seeds 19 and 23 one stood in the shaft's
            // rim column and plugged it with 30 and 38 blocks of rock from the water to the ground, so the collapse the shaft
            // is meant to be was capped. Two of the three sealed cenotes in 31 were this.
            boolean stand=inRoom&&!inShaft&&standing(cave,lx,lz,floorY,ceilY);
            pillar=stand;
            for(int y=minY;y<=maxY;y++) {
                byte c;
                if(!any||stand) c=y>=floorY-SEAL&&y<=ceilY+SEAL?RING:OUT;
                else if(y>floorY&&y<=ceilY) c=VOID;
                else if(y>floorY-3&&y<=floorY) c=FLOOR;
                else if(y>=floorY-SEAL-1&&y<=ceilY+SEAL) c=RING;
                else c=OUT;
                if(stand&&y>floorY&&y<=ceilY) c=PILLAR;
                code[y-minY]=c;
            }
        }
        /** The section a void has at a distance {@code d} from a wall {@code wall} blocks out: the roof arches down over
         *  the outer two fifths and the sediment banks up against the wall over the outer third, so a passage pinches at
         *  its walls as a dissolved one does. Without this every cross section was a rectangle with its corners chamfered,
         *  which is exactly the machine-made section R168 forbids -- and a flat roof meeting a vertical wall at a right
         *  angle is not a shape water cuts. The roof gives less than the floor because a water-table conduit really does
         *  have a flattish roof on a bedding plane, and it is the sediment that banks. */
        private static double[] pinch(double roof,double floor,double wall,double d) {
            double h=Math.max(1,roof-floor);
            double tRoof=Noise.smooth(Noise.clamp((wall-d)/Math.max(3,wall*.50),0,1));
            double tFloor=Noise.smooth(Noise.clamp((wall-d)/Math.max(3,wall*.40),0,1));
            return new double[]{roof-h*.45*(1-tRoof),floor+h*.62*(1-tFloor)};
        }
        /** Whether a pillar of rock was left standing here: patches of a field inside a chamber, waisted between the floor
         *  and the roof, which is what a dissolution pillar is. */
        private static boolean standing(Cave cave,double lx,double lz,int floorY,int ceilY) {
            if(ceilY-floorY<8) return false;
            double f=Noise.value(cave.seed^0xB1L,lx/11.7,0,lz/11.7)*.72+Noise.value(cave.seed^0xB2L,lx/3.7,0,lz/3.7)*.28;
            return f>.70;
        }
        /** The cave's own void at a height: its air and its water. */
        public boolean open(int y) {return y>=minY&&y<=maxY&&code[y-minY]==VOID;}
        /** The salt water under the halocline, and the fresh lens over it: the hook the blind cave animals use (R291, R292). */
        public boolean salt(int y) {return open(y)&&y<=Math.floor(haloclineY-blur);}
        public boolean fresh(int y) {return open(y)&&y>Math.floor(haloclineY)&&y<=sea;}
        /** The blurred layer between them. */
        public boolean halocline(int y) {return open(y)&&y>Math.floor(haloclineY-blur)&&y<=Math.floor(haloclineY)&&y<=sea;}
        /** Air over the water: where a swimmer surfaces and breathes. */
        public boolean air(int y) {return open(y)&&y>sea;}
        public boolean rock(int y) {
            if(y<minY||y>maxY) return false;
            byte c=code[y-minY];
            return c==RING||c==FLOOR||c==PILLAR||c==OUT&&y<=floorY;
        }

        /** The carve, after the cave rivers: the cave's water and the air over it, rock where its floor has to be solid,
         *  and rock round the whole of it wherever the fill left a void or an aquifer's fluid. */
        public Block carve(int y,int groundY) {
            if(y<minY||y>maxY) return Block.KEEP;
            return switch(code[y-minY]) {
                case VOID -> {
                    if(y>sea) yield y<=Math.max(groundY,ceilY)+2?Block.AIR:Block.KEEP;
                    if(y<=Math.floor(haloclineY-blur)) yield Block.SALT;
                    if(y<=Math.floor(haloclineY)) yield Block.HALOCLINE;
                    yield Block.FRESH;
                }
                case FLOOR -> Block.RUBBLE;
                // The seal is rock laid round the void so nothing can drain it or pour into it -- but NEVER above the
                // column's own ground. Over a cenote the void runs to the rim, and an unbounded seal laid two blocks of
                // stone over the opening and capped the shaft: the one thing a collapse must not be is roofed.
                case RING,PILLAR -> {
                    // R478: above its roof a shaft column is open to the sky. The roof is set from the rim recorded when the
                    // cenote was sited, and the ground the column really has can stand a block or two over that: on MEDIUM
                    // seed 12 the rim is 88, the roof 89 and the ground 90, and the one ring block at the ground was a lid
                    // laid over the opening. The air runs as far over the ground as the void's own does.
                    if(shaft&&y>ceilY) yield y<=Math.max(groundY,ceilY)+2?Block.AIR:Block.KEEP;
                    yield y<=groundY?Block.SEAL:Block.KEEP;
                }
                default -> Block.KEEP;
            };
        }
        /** The dressing, after the surface pass: the bedded rock of the walls, the silt and breakdown of the floor, the
         *  drowned dripstone on the ceilings, the roots that hang to the fresh water, and what grows round a cenote's
         *  shaft where the daylight reaches. */
        public Block dress(int y,int groundY) {
            if(y<minY||y>maxY) return Block.KEEP;
            byte c=code[y-minY];
            if(c==VOID) return owner.growth(this,y);
            if(c==FLOOR) return y==floorY?owner.cover(this,y):Block.BREAKDOWN;
            // Only a real face of the wall is painted, and under a cenote's rim only below the ground's own soil, so the
            // lip keeps the country's own grass rather than a clean ring of bare rock (R168).
            if((c==RING||c==PILLAR)&&y<=groundY&&(open(y-1)||owner.besideVoid(this,y))) {
                if(shaft&&y>=Math.min(cave.cenote.rim,groundY)-2) return Block.KEEP;
                return Block.WALL;
            }
            return Block.KEEP;
        }
    }

    // ---- What the dressing puts where ----
    private static final int[][] AROUND={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int[][] SIDES={{0,-1},{0,1},{1,0},{-1,0}};
    /** Whether a block has the cave's void on one of its four sides. */
    boolean besideVoid(Column c,int y) {
        for(int[] o:AROUND) {
            var n=column(c.x+o[0],c.z+o[1]);
            if(n!=null&&n.cave==c.cave&&n.open(y)) return true;
        }
        return false;
    }
    /** R275. Which of the four horizontal sides of a block of the cave's void have rock against them, as a bitmask in the
     *  order north, south, east, west: what a vine climbs and a patch of glow lichen clings to. Answered from the RULE and
     *  never from the chunk, because the chunk beside this one may not have been carved yet. */
    public int rockSides(Column c,int y) {
        int mask=0;
        for(int k=0;k<SIDES.length;k++) {
            var n=column(c.x+SIDES[k][0],c.z+SIDES[k][1]);
            if(n!=null&&n.cave==c.cave&&n.rock(y)) mask|=1<<k;
        }
        return mask;
    }
    private int faces(Column c,int y) {
        int n=0;
        for(int[] o:AROUND) {
            var k=column(c.x+o[0],c.z+o[1]);
            if(k!=null&&k.cave==c.cave&&k.rock(y)) n++;
        }
        return n;
    }

    /** What stands in the cave's void at a block.
     *
     *  ABOVE THE WATER, in the air bells and up a cenote's shaft: roots. A tree on the thin soil of a karst coast puts its
     *  roots down the joints until they find the water table, and in every cenote they hang from the roof in curtains to
     *  the fresh water and stop there, because that is where the drinking is. So roots hang only where the rock over the
     *  roof is thin enough for a root to have reached ({@link #ROOT_ROCK}), only in air, and they run from the ceiling down
     *  to the block over the water and no further.
     *
     *  IN THE FRESH WATER, over the halocline: dripstone. Every one of these caves was dry when the sea stood lower, and
     *  the stalactites it grew then are still hanging, drowned. Glow lichen and moss where a shaft lets the daylight in.
     *
     *  UNDER THE HALOCLINE: nothing. The salt water below is dark, still and all but lifeless bar what is blind, and the
     *  one thing that must be true of it on sight is that it is not the water above. */
    Block growth(Column c,int y) {
        var cave=c.cave;
        if(y>c.sea) {
            // Roots: a curtain hanging from THIS column's own roof, as long as the draw makes it, and never past the
            // block over the water, because that is where the drinking stops.
            int len=rootLength(c);
            if(len>0&&y>c.ceilY-len&&y<=c.ceilY) {
                // In a collapsed shaft ceilY is the rim, with air above it even when the nearest
                // conduit reports overburden. Leave the rejected strand empty without rerolling wall flora.
                if(c.shaft) return Block.KEEP;
                return y==Math.max(c.sea+1,c.ceilY-len+1)?Block.ROOT_TIP:Block.ROOT;
            }
            if(c.shaft) {
                int sides=faces(c,y);
                if(sides>0&&y<cave.cenote.rim-1&&SubBiomes.roll(cave.seed,c.x*31+y,c.z,0xE12FL)<.26) return Block.VINE;
                if(sides>0&&SubBiomes.roll(cave.seed,c.x,c.z*31+y,0xE13FL)<.13) return Block.GLOW_LICHEN;
            }
            return Block.KEEP;
        }
        // Dripstone hanging from the roof of the fresh water: every one of these caves was dry when the sea stood lower,
        // and the stalactites it grew then hang there still, drowned. Never under the halocline, where nothing has grown
        // since the water came in.
        if(y>Math.floor(c.haloclineY)) {
            int len=dripLength(c);
            int top=Math.min(c.ceilY,c.sea);
            if(len>0&&y>top-len&&y<=top) {
                if(y==top-len+1) return Block.CALCITE_DOWN_TIP;
                return y==top?Block.CALCITE_DOWN_BASE:Block.CALCITE_DOWN_MIDDLE;
            }
            if(c.shaft&&faces(c,y)>0&&SubBiomes.roll(cave.seed,c.x,c.z*13+y,0xE23FL)<.10) return Block.GLOW_LICHEN;
        }
        return Block.KEEP;
    }
    /** Blocks of rock over a roof through which a tree's roots still reach the water. */
    public static final double ROOT_ROCK=22;
    /** How far a root curtain hangs down this column, or 0 for none. A tree on the thin soil of a karst coast puts its
     *  roots down the joints until they find the water table; where the rock over the roof is thicker than
     *  {@link #ROOT_ROCK} none of them gets there, and the thinner it is the more of them do. Most curtains reach the
     *  water -- that is the sight -- and the rest stop short of it. */
    int rootLength(Column c) {
        if(c.ceilY<=c.sea||c.ground<=c.sea) return 0;
        double rock=c.ground-c.ceilY;
        // There has to BE a roof for a root to come through: under a cenote's open shaft the roof is on the floor and
        // the block over the top of the void is the sky, so a curtain started there hung off nothing and would not
        // survive a block update. What grows on a shaft's wall is the vines and the lichen, which take a face.
        if(rock<1||rock>ROOT_ROCK) return 0;
        var cave=c.cave;
        double patch=Noise.clamp(.62*Noise.value(cave.seed^0xC1L,c.lx/11.,0,c.lz/11.)
                +.38*Noise.value(cave.seed^0xC3L,c.lx/3.7,0,c.lz/3.7)+.24,0,1);
        double chance=Noise.clamp(.72*patch*patch*(1-rock/Math.max(4.,ROOT_ROCK)),0,1);
        if(SubBiomes.roll(cave.seed,c.x,c.z,0xE11FL)>=chance) return 0;
        int full=c.ceilY-c.sea;
        if(full<1) return 0;
        double draw=SubBiomes.roll(cave.seed,c.x*31,c.z,0xE14FL);
        return draw<.62?full:Math.max(1,(int)Math.ceil(full*(.25+.6*draw)));
    }
    /** How long the drowned drip hanging from this column's roof is, or 0 for none. */
    int dripLength(Column c) {
        int top=Math.min(c.ceilY,c.sea);
        if(top<=Math.floor(c.haloclineY)+1||!c.open(top)) return 0;
        var cave=c.cave;
        double patch=.5+.5*Noise.value(cave.seed^0xC5L,c.lx/13.,0,c.lz/13.);
        if(SubBiomes.roll(cave.seed,c.x*17,c.z,0xE21FL)>=.20*patch) return 0;
        int room=(int)(top-Math.floor(c.haloclineY))-1;
        if(room<1) return 0;
        return Math.min(room,1+(int)(3*SubBiomes.roll(cave.seed,c.x,c.z*17,0xE22FL)));
    }
    /** The floor's top block. The fine pale carbonate silt of these caves settles level and fills the hollows, so the floor
     *  is silt between blocks of fallen roof rather than a rubble field; flowstone where a seep has crusted it; and under a
     *  cenote, where the daylight and the leaf fall come in, mud. */
    Block cover(Column c,int y) {
        var cave=c.cave;
        double lumpy=Noise.value(cave.seed^0xD1L,c.lx/5.3,0,c.lz/5.3);
        if(lumpy>.46) return Block.BREAKDOWN;
        double p=SubBiomes.roll(cave.seed,c.x,c.z,0xE31FL);
        if(c.shaft||c.cave.cenote!=null&&Math.hypot(c.lx-cave.cenote.lx,c.lz-cave.cenote.lz)<cave.cenote.spread) {
            if(y>c.sea) return p<.42?Block.MOSS:p<.62?Block.SOIL:Block.BREAKDOWN;
            if(p<.34) return Block.MUD;
        }
        double m=.5+.5*Noise.value(cave.seed^0xD2L,c.lx/9.7,0,c.lz/9.7);
        if(p<.12+.16*m) return Block.FLOWSTONE;
        if(p<.28+.20*m) return Block.GRAVEL;
        return Block.SILT;
    }
}
