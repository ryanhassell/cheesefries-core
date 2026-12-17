package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R268. The tiankeng: Xiaozhai Tiankeng in Chongqing, Dashiwei in Guangxi, the Sotano de las Golondrinas. A pit a hundred
 *  blocks or more across and as deep, with sheer, overhung walls, opened where the roof of a large cave chamber fell in.
 *  A cave river runs across its floor and out through the passage at the far side; the floor, sheltered, wet and out of
 *  the wind, grows a forest of its own that the plateau above does not carry. A hidden world you fall into.
 *
 *  THE CAUSE, one clause each and every one a field the model already holds:
 *  <ul>
 *  <li>a LARGE CAVE PASSAGE beneath. A tiankeng is not a hole dissolved from above; it is a chamber's roof on the floor.
 *      So every pit is sited on a stretch of a {@link CaveRivers} passage, and only where that passage is one of its wide,
 *      roomy sections ({@link #ROOM_MIN} of headroom and {@link #HALF_MIN} of half-width), under a full roof, well upstream
 *      of the mouth and clear of any sump. The river that cut the chamber is the river that runs across the floor, and the
 *      passage it leaves by is a way out on foot.</li>
 *  <li>THICK SOLUBLE CARBONATE. The rock between the passage roof and the plateau is read bed by bed from
 *      {@link Lithology}: {@link #SOLUBLE_SHARE} of it must be limestone or karst, which is what lets a chamber grow big
 *      enough to fall in and what holds the walls up afterwards.</li>
 *  <li>HEAVY RAINFALL, {@link #WET} of regional moisture, because solution is rain: dry karst has shafts, not tiankeng.</li>
 *  <li>A PLATEAU over it, {@link #DEPTH_MIN} blocks or more of rock over the passage roof, dry, off every channel, lake
 *      and wetland, well above the sea, and level enough over the whole footprint ({@link #PLATEAU_SPREAD}) that the
 *      collapse is a pit in level ground rather than a notch in a hillside.</li>
 *  </ul>
 *
 *  THE FORM. The outline is lobed and drawn out along the passage, because the chamber was: a chamber is longer than it is
 *  wide. The wall is sheer and undercut — its radius GROWS with depth over part of the circuit, so the rim overhangs — and
 *  ribbed bed by bed, which is where the ferns and the moss root. One sector of the rim has failed: there the wall leans
 *  back and a bench of collapse debris climbs it, wrapping {@link Pit#rampSpan} radians round the pit at under a block of
 *  rise per block of walk, so a player who falls in can walk out without building.
 *
 *  The floor is the top of the breakdown: a lumpy field of fallen roof with hollows in it and talus banked under the walls
 *  that shed most, never a cone, with the river's own channel cut across it and graded as the river grades. Drainage off
 *  the rim spills in at a notch or two as a fall down the wall.
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns. The generator cuts the pit into the
 *  chunk after the cave rivers ({@link Column#carve}) and dresses it after the surface pass ({@link Column#dress}); the
 *  report and the census read the same two answers. Sited per cave-river tile and built lazily
 *  ({@link PlanetModel#tiankengs()}), so a chunk on the other side of the planet costs nothing. */
public final class Tiankengs {
    private static final long SALT=0x71A0_6E67L;

    /** Least headroom and half-width of the passage under a pit: a tiankeng needs a chamber, not a crawl. */
    public static final double ROOM_MIN=7.5,HALF_MIN=1.5;
    /** Least rock over the passage roof, and most depth from the rim to the floor. The pit is deeper than the roof is
     *  thick by the chamber's own height, since its floor is the chamber's. */
    public static final int DEPTH_MIN=22,DEPTH_MAX=150;
    /** Share of the rock between the passage roof and the plateau that must be limestone or karst. */
    public static final double SOLUBLE_SHARE=.72;
    /** Regional moisture at which a karst plateau collapses into tiankeng rather than shafts. */
    public static final double WET=.52;
    /** How far the ground over the footprint may spread, in blocks, for the collapse to be a pit in a plateau. */
    public static final double PLATEAU_SPREAD=30;
    /** Opening radius bounds, in blocks: a pit is about as wide as it is deep, which is what makes it a tiankeng rather
     *  than a shaft or a doline. */
    public static final double RADIUS_MIN=24,RADIUS_MAX=94;
    /** How wide a pit is for its depth, before its own draw. */
    static final double RADIUS_PER_DEPTH_MIN=.55,RADIUS_PER_DEPTH_MAX=.98;
    /** Arc of passage a pit needs each side of its centre, per block of its radius, and the arc it needs clear of the
     *  mouth and of any sump: so the river runs IN through one wall and OUT through the other rather than beginning or
     *  ending inside the pit. */
    static final double REACH_PER_RADIUS=1.2,PASSAGE_MARGIN=14;
    /** Rock laid round the pit's air to hold back aquifer water, in blocks. */
    public static final int SEAL=2;
    /** How far down from the rim the pit's lip flares out through the plateau's soil, and how fast, as a cave river's
     *  shafts flare (R243): what slumps at a lip is soil, and below it the rock stands where the wall puts it. */
    static final double LIP_SOIL=3,LIP_FLARE=.8;
    /** The grade the debris bench is drawn for, and the steepest it may be, in blocks of rise per block of walk. Under
     *  one, so that after rounding no step up it is ever more than a block, which is the whole point of it. */
    static final double RAMP_GRADE=.42,RAMP_GRADE_MAX=.70;
    /** How far round the pit a bench may wrap, in radians. */
    static final double RAMP_SPAN_MAX=5.0;
    /** How wide the bench's crest is: never less than {@code BENCH_MIN} blocks, and as much as {@code BENCH_MIN+BENCH_VARY}
     *  where the debris was banked deeper. The wall's own roughness takes up to two blocks off whatever it draws, and a
     *  player needs two columns to walk on, so the least is not allowed to fall under what survives it. */
    static final double BENCH_MIN=4.5,BENCH_VARY=5.0;
    /** How steeply the breakdown rises away from the stream's trench, in blocks of height per block of walk. */
    static final double REPOSE=.70;
    /** Least rock between two pits. */
    static final double GAP=64;
    /** Blocks of arc between the candidate points examined along a passage. */
    private static final double SCAN=8;

    /** What the carve and the dressing put at one block. */
    /** SEAL is rock laid where the fill left air or fluid; PLUG is rock laid only where it left fluid (the column's top
     *  block, where air is a cave's mouth open to the sky and not a pocket that could drain into the pit). */
    public enum Block {
        KEEP,AIR,SEAL,PLUG,RUBBLE,
        WALL,BOULDER,SOIL,GRASS,PODZOL,MOSS,MUD,
        MOSS_CARPET,FERN,LARGE_FERN_LOWER,LARGE_FERN_UPPER,BUSH,VINE,GLOW_LICHEN,
        HANGING_MOSS,HANGING_MOSS_TIP,WALL_FERN,SPRING,FALL
    }

    // ---- The pit ----
    /** One tiankeng. {@code lx, lz} is the centre of its opening in face-local blocks, {@code radius} the opening's mean
     *  radius, {@code rim} the plateau's own level round it and {@code base} the river's water level under its centre. */
    public static final class Pit {
        public final int face;
        public final long id,riverId;
        public final CaveRivers.River river;
        /** Centre, in face-local blocks, and the arc of the passage it stands over. */
        public final double lx,lz,arc;
        /** The plateau round the rim, the river's water under the centre, and the difference. */
        public final int rim,base;
        public final double depth,radius;
        /** The passage's bearing at the centre: the chamber, and so the pit, is drawn out along it. */
        public final double fx,fz;
        /** Passage headroom and half-width under the centre, which is how big the chamber was. */
        public final double room,half;
        /** The wall's undercut: how far out it bells below the rim, where that is deepest, and the band it does it in. */
        public final double bell,bellBearing,neck,widest;
        /** The debris bench: where its foot is, which way it turns, how far round it goes and how steeply it climbs. */
        public final double rampFrom,rampSpan,rampGrade;
        public final int rampTurn;
        /** Talus banked under the walls, the general depth of breakdown over the floor, and which walls shed most. */
        public final double talus,heap,shedBearing;
        public final double eccentricity;
        private final double[] lobeAmp,lobePhase,wallAmp,wallPhase,wallTurn;
        /** The bearings the rim's drainage spills in at. */
        public final double[] fallBearing;
        /** How far from the centre anything of this pit reaches. */
        public final double reach;
        public final long seed;
        static final int BINS=360;
        /** The plateau's ground just beyond the lip, by bearing, filled in as it is asked for. */
        final double[] beyond=new double[BINS];
        /** Whether the bench reaches the rim at a grade a step can take: a way out on foot that is not the passage. */
        public final boolean wayOut;

        Pit(int face,long id,CaveRivers.River river,double lx,double lz,double arc,int rim,int base,double radius,
            double fx,double fz,double room,double half,double[] crossings,long seed) {
            this.face=face;this.id=id;this.river=river;this.riverId=river.id();this.lx=lx;this.lz=lz;this.arc=arc;
            this.rim=rim;this.base=base;this.depth=rim-base;this.radius=radius;this.fx=fx;this.fz=fz;
            this.room=room;this.half=half;this.seed=seed;
            Arrays.fill(beyond,Double.NaN);
            Random rng=new Random(seed);
            // The chamber was longer than it was wide, and so is the pit: drawn out along the passage.
            eccentricity=.10+.16*rng.nextDouble();
            lobeAmp=new double[5];lobePhase=new double[5];wallAmp=new double[3];wallPhase=new double[3];wallTurn=new double[3];
            for(int k=0;k<5;k++) {lobeAmp[k]=.085*(.35+.65*rng.nextDouble())/Math.pow(k+2,1.05);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
            for(int k=0;k<3;k++) {wallAmp[k]=.055*(.4+.6*rng.nextDouble())/(k+1);wallPhase[k]=rng.nextDouble()*2*Math.PI;wallTurn[k]=(rng.nextDouble()-.5)*.10;}
            // The undercut, held to about eighteen blocks of overhang however wide the pit is: as far as a bedded
            // limestone roof will stand out over nothing.
            bell=(.07+.17*rng.nextDouble())*Math.min(1,18/Math.max(9,radius*.24));
            bellBearing=rng.nextDouble()*2*Math.PI;
            neck=Math.max(4,depth*(.08+.14*rng.nextDouble()));
            widest=neck+(depth-neck)*(.35+.4*rng.nextDouble());
            talus=Math.min(.34*depth,7+.30*radius*(.55+.9*rng.nextDouble()));
            heap=3+.10*radius*(.5+rng.nextDouble());
            shedBearing=rng.nextDouble()*2*Math.PI;
            // The bench climbs the sector of rim that failed, starting from the foot of the wall on the side the river
            // does NOT leave by — a collapse slope at the passage's mouth would dam it — and wrapping as far round as it
            // needs to climb at a grade a step can take. Where even five radians will not do it, there is no bench, and
            // the way out is the passage the river leaves by.
            double a=crossings[0],b=crossings[1];
            double sweep=wrap(b-a);if(sweep<0) sweep+=2*Math.PI;
            double gapStart=sweep>=2*Math.PI-sweep?a:b;
            double gapSize=Math.max(sweep,2*Math.PI-sweep);
            int turn=rng.nextDouble()<.5?1:-1;
            double want=depth/Math.max(1e-6,RAMP_GRADE*radius*.86);
            double span=Math.min(want,RAMP_SPAN_MAX);
            double grade=span>.2?depth/(span*radius*.86):Double.POSITIVE_INFINITY;
            if(grade>RAMP_GRADE_MAX) {span=0;grade=Double.POSITIVE_INFINITY;}
            rampSpan=span;rampGrade=grade;rampTurn=turn;
            // Its foot sits a little inside the gap between the two crossings, so the bottom of the slope is never across
            // the passage's mouth; from there it climbs whichever way its own draw turns.
            double foot=gapStart+Math.min(.5,gapSize*.25);
            rampFrom=turn>0?foot:foot+span;
            wayOut=span>0;
            // One or two runnels off the rim, where the plateau's own drainage gathers. Drawn from the pit's own seed:
            // a rim is a closed curve, and any lattice field read round one repeats.
            int falls=rng.nextDouble()<.66?(rng.nextDouble()<.45?2:1):0;
            fallBearing=new double[falls];
            for(int k=0;k<falls;k++) fallBearing[k]=rng.nextDouble()*2*Math.PI;
            reach=radius*(1.28+eccentricity)*(1+bell)+LIP_SOIL*LIP_FLARE+SEAL+6;
        }

        static double wrap(double a) {return a-2*Math.PI*Math.floor((a+Math.PI)/(2*Math.PI));}

        /** The opening's outline at a bearing: lobed, drawn out along the passage, never a circle. */
        public double outline(double ux,double uz) {
            double along=ux*fx+uz*fz;
            double shape=1+eccentricity*(2*along*along-1);
            double theta=Math.atan2(uz,ux);
            for(int k=0;k<5;k++) shape+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            return radius*shape;
        }
        /** The wall's radius at a bearing and {@code d} blocks under the rim, before block-scale roughness: the outline,
         *  undercut below the rim over the sectors that overhang, leaning back over the sector that failed, and turning
         *  slowly down the pit so no two cross-sections are the same shape. */
        public double wall(double ux,double uz,double d) {
            double theta=Math.atan2(uz,ux);
            double rise=Noise.smooth(Noise.clamp((d-neck)/Math.max(3,widest-neck),0,1));
            double fall=Noise.smooth(Noise.clamp((d-widest)/Math.max(3,depth-widest),0,1));
            // Only part of the circuit overhangs; the rest stands sheer.
            double side=.15+.85*Noise.smooth(Noise.clamp(.5+.5*Math.cos(theta-bellBearing),0,1));
            double shape=1+bell*side*rise*(1-.3*fall);
            double lobe=0;
            for(int k=0;k<3;k++) lobe+=wallAmp[k]*Math.cos((k+1)*theta+wallPhase[k]+wallTurn[k]*d);
            shape+=lobe*Noise.smooth(Noise.clamp(d/6,0,1));
            return outline(ux,uz)*shape+flute(ux,uz)+rampLean(theta,d);
        }
        /** The vertical flutes and scallops of the wall: a two-scale field read at the point the outline puts the wall,
         *  so it is a pure function of the bearing and the same at every depth. It is what keeps the rim from being a drawn
         *  curve — a collapse rim is broken into buttresses and re-entrants, and the wall below each is a flute. */
        double flute(double ux,double uz) {
            double r0=outline(ux,uz);
            double px=lx+r0*ux,pz=lz+r0*uz;
            return r0*(.085*Noise.value(seed^0x31L,px/17.,0,pz/17.)+.040*Noise.value(seed^0x32L,px/5.9,0,pz/5.9));
        }
        /** How far the failed sector's wall is set back at a bearing and depth: nothing at its foot, a fifth of the radius
         *  at the rim, faded in across the sector's edges, so the bench has a leaning slope to lie against. */
        double rampLean(double theta,double d) {
            if(rampSpan<=0) return 0;
            double t=turned(theta);
            if(t<-.45||t>rampSpan+.45) return 0;
            double edge=Noise.smooth(Noise.clamp((t+.45)/.9,0,1))*Noise.smooth(Noise.clamp((rampSpan+.45-t)/.9,0,1));
            return radius*.13*edge*Noise.smooth(Noise.clamp((depth-d)/Math.max(6,depth*.75),0,1));
        }
        /** How far the bench's debris is banked against the wall at a bearing and a height, from 0 (not at all) to 1 (the wall
         *  is buried): everything up to two blocks over the crest, faded out across the next three, and faded in and out
         *  across the sector's own ends. Buried wall cannot stand proud into the bench, so {@link Column} lets no bed of it
         *  do so there: debris banked against a fluted wall buries its buttresses. */
        public double benchBuried(double theta,double y) {
            if(rampSpan<=0) return 0;
            double t=turned(theta);
            double edge=Noise.smooth(Noise.clamp((t+.3)/.5,0,1))*Noise.smooth(Noise.clamp((rampSpan+.6-t)/.5,0,1));
            if(edge<=0) return 0;
            double crest=base+depth*Noise.clamp(t/rampSpan,0,1.20);
            return edge*(1-Noise.smooth(Noise.clamp((y-(crest+2))/3,0,1)));
        }
        /** How much a bearing is at the head of the bench, where it steps onto the plateau: 0 short of it, 1 over the last
         *  stretch and the little way past, where the floor is allowed to stand flush with the ground and not a block under. */
        public double exitWeight(double theta) {
            if(rampSpan<=0) return 0;
            double t=turned(theta);
            return Noise.smooth(Noise.clamp((t-(rampSpan-.6))/.3,0,1))*Noise.smooth(Noise.clamp((rampSpan+.7-t)/.3,0,1));
        }
        /** How far round the bench a bearing is, in radians from its foot, in the direction it climbs. */
        double turned(double theta) {
            double t=(theta-rampFrom)*rampTurn;
            t=t-2*Math.PI*Math.floor(t/(2*Math.PI));
            return t>Math.PI*1.7?t-2*Math.PI:t;
        }
        /** Block-scale roughness of the wall: a ledge or a recess on each bed by that bed's own draw, so the wall is
         *  bedded without being striped, plus a two-scale fray. Faded out over the top blocks, so the lip is the
         *  outline's alone. */
        public double rough(double bedHeight,int y,double px,double pz,double d) {
            double bed=bedHeight<2?4:bedHeight;
            int index=(int)Math.floor(y/bed);
            double ledge=(Noise.unit(seed^SALT^index*0x9E3779B97F4A7C15L)-.45)*1.9;
            double within=y/bed-index;
            ledge*=Noise.smooth(Noise.clamp(within*3,0,1))*Noise.smooth(Noise.clamp((1-within)*3,0,1));
            // Broken round the circuit: a bed stands out here and is cut back there, so a wall is bedded without any bed
            // running as a continuous shelf all the way round the pit (R168).
            ledge*=Noise.clamp(.5+1.3*Noise.value(seed^SALT^0x23L^index*0x51L,px/13.,0,pz/13.),0,1.25);
            double fray=1.05*Noise.value(seed^0x21L,px/6.9,y/4.7,pz/6.9)+.45*Noise.value(seed^0x22L,px/2.4,y/2.2,pz/2.4);
            return (ledge+fray)*(.40+.60*Noise.smooth(Noise.clamp((d-1)/4,0,1)));
        }
    }

    // ---- Siting ----
    private final PlanetModel model;
    private final CaveRivers caves;
    private final int side,sea;
    private final Map<Long,List<Pit>> tiles=new ConcurrentHashMap<>();
    private final Map<Long,List<Pit>> rawTiles=new ConcurrentHashMap<>();
    /** 0 too short, 1 no large covered passage, 2 no depth, 3 not soluble, 4 dry, 5 no plateau, 6 crowded. */
    private final int[] rejected=new int[7];
    private int examined;

    public static Tiankengs of(PlanetModel model) {return model.tiankengs();}

    Tiankengs(PlanetModel model) {
        this.model=model;this.caves=model.caveRivers();
        side=model.config.side();sea=model.config.seaLevel();
    }

    private static long key(int face,int tx,int tz) {return ((long)face<<42)^((long)tx<<21)^(tz&0x1FFFFFL);}

    /** Every pit sited from the rivers whose resurgences lie in one tile, kept clear of the pits the eight tiles round it
     *  draw. Order-independent: a candidate gives way to any conflicting candidate with a lower id, whether or not that
     *  one is itself kept, so a tile answers the same however the planet is walked. */
    public List<Pit> tilePits(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=caves.tileCount()||tz>=caves.tileCount()) return List.of();
        long k=key(face,tx,tz);
        var held=tiles.get(k);
        if(held!=null) return held;
        if(tiles.size()>4096) tiles.clear();
        var mine=raw(face,tx,tz);
        List<Pit> kept;
        if(mine.isEmpty()) kept=List.of();
        else {
            var around=new ArrayList<Pit>();
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(dx!=0||dz!=0) around.addAll(raw(face,tx+dx,tz+dz));
            var out=new ArrayList<Pit>();
            for(var p:mine) {
                boolean crowded=false;
                for(var q:mine) if(q.id<p.id&&conflict(p,q)) {crowded=true;break;}
                if(!crowded) for(var q:around) if(q.id<p.id&&conflict(p,q)) {crowded=true;break;}
                if(crowded) {rejected[6]++;continue;}
                out.add(p);
            }
            kept=List.copyOf(out);
        }
        var raced=tiles.putIfAbsent(k,kept);
        return raced!=null?raced:kept;
    }
    private static boolean conflict(Pit a,Pit b) {return Math.hypot(a.lx-b.lx,a.lz-b.lz)<a.reach+b.reach+GAP;}
    private List<Pit> raw(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=caves.tileCount()||tz>=caves.tileCount()) return List.of();
        long k=key(face,tx,tz);
        var held=rawTiles.get(k);
        if(held!=null) return held;
        if(rawTiles.size()>16384) rawTiles.clear();
        var out=new ArrayList<Pit>();
        for(var river:caves.tileRivers(face,tx,tz)) {
            var pit=site(face,river);
            if(pit!=null) out.add(pit);
        }
        out.sort(Comparator.comparingLong(p->p.id));
        var list=List.copyOf(out);
        var raced=rawTiles.putIfAbsent(k,list);
        return raced!=null?raced:list;
    }

    /** What the best stretch of one river's passage offers a collapse, ignoring every bar: its headroom, its half-width,
     *  the rock over its roof, the arc it is at, the water level there and the ground over it. Null where the river is too
     *  short to hold a pit at all. The census reads this to say what the planet's caves offer, and {@link #site} applies the
     *  bars to it. */
    public double[] offer(int face,CaveRivers.River r) {
        double from=Math.max(r.covered()+PASSAGE_MARGIN,Double.isNaN(r.sump())?0:r.sump()+PASSAGE_MARGIN);
        double to=r.length()-PASSAGE_MARGIN;
        // The pit cannot be wider than the passage it stands on is long: the river has to come IN through one wall and go
        // OUT through the other, so the smallest pit needs its own radius of passage each side of its centre, and a
        // longer passage is what lets a bigger chamber fall in.
        if(to-from<2*RADIUS_MIN*REACH_PER_RADIUS) return null;
        double bestScore=-1;double[] best=null;
        for(double s=from+RADIUS_MIN*REACH_PER_RADIUS;s<=to-RADIUS_MIN*REACH_PER_RADIUS;s+=SCAN) {
            double room=at(r,s,1),half=at(r,s,0);
            double[] p=point(r,s);
            int level=r.levelAt(s);
            double ground=model.sampleFace(face,p[0]*2/side-1,p[1]*2/side-1).height();
            double roof=ground-level-CaveRivers.ceiling(room);
            double room2=Math.min(s-from,to-s)/REACH_PER_RADIUS;
            // A chamber worth falling in is a big room under a great deal of rock, and neither on its own will do; the
            // rock counts twice over, because it is what makes a tiankeng rather than a doline.
            double depth=Math.max(0,roof);
            double score=depth*depth*(room+3*half)*Math.min(1,room2/RADIUS_MIN);
            if(room<ROOM_MIN||half<HALF_MIN||roof<DEPTH_MIN) score*=1e-6;
            if(score>bestScore) {bestScore=score;best=new double[]{room,half,roof,s,level,ground,room2};}
        }
        return best;
    }

    /** The pit one river's passage can hold, or null. One per river: a chamber big enough to fall in is the biggest room
     *  the passage has, and there is only one of those. */
    private Pit site(int face,CaveRivers.River r) {
        examined++;
        double[] best=offer(face,r);
        if(best==null) {rejected[0]++;return null;}
        double bestRoom=best[0],bestHalf=best[1],bestArc=best[3],bestGround=best[5],passage=best[6];
        int bestLevel=(int)best[4];
        if(bestRoom<ROOM_MIN||bestHalf<HALF_MIN) {rejected[1]++;return null;}
        if(best[2]<DEPTH_MIN) {rejected[2]++;return null;}
        double[] centre=point(r,bestArc);
        double lx=centre[0],lz=centre[1];
        long seed=Noise.mix(model.seed^SALT^r.id()*0x9E3779B97F4A7C15L);
        int base=bestLevel;
        double depth=Math.min(bestGround,base+DEPTH_MAX)-base;
        double ratio=RADIUS_PER_DEPTH_MIN+(RADIUS_PER_DEPTH_MAX-RADIUS_PER_DEPTH_MIN)*Noise.unit(seed^3);
        // A bigger chamber makes a bigger pit: half the draw is the passage's own size.
        double roomy=Noise.clamp((bestRoom-ROOM_MIN)/12+(bestHalf-HALF_MIN)/7,0,1);
        double radius=Noise.clamp(Math.min(depth*ratio*(.82+.36*roomy),passage),RADIUS_MIN,RADIUS_MAX);
        if(radius>passage) {rejected[0]++;return null;}
        // The air over it has to be wet.
        double[] world=caves.world(face,lx,lz);
        if(model.moisture(model.grid.cellAt(world[0],world[1]))<WET) {rejected[4]++;return null;}
        // The rock between the passage and the plateau has to be soluble, sampled up the pit's own wall.
        int soluble=0,sampled=0;
        double roof0=base+CaveRivers.ceiling(bestRoom);
        for(int k=0;k<9;k++) {
            double y=roof0+(base+depth-roof0)*k/8.0;
            for(int a=0;a<3;a++) {
                double ang=a*2*Math.PI/3+k*.4,px=lx+radius*.6*Math.cos(ang),pz=lz+radius*.6*Math.sin(ang);
                sampled++;
                if(CaveRivers.soluble(caves.unit(face,px,pz,y))) soluble++;
            }
        }
        if(soluble<SOLUBLE_SHARE*sampled) {rejected[3]++;return null;}
        // The plateau: dry, off every channel and wetland, well above the sea, and level over the whole footprint.
        double span=radius*1.3+LIP_SOIL*LIP_FLARE+SEAL+6;
        if(lx-span<CaveRivers.MARGIN||lz-span<CaveRivers.MARGIN||lx+span>side-CaveRivers.MARGIN||lz+span>side-CaveRivers.MARGIN) {rejected[5]++;return null;}
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        var heights=new ArrayList<Double>();
        for(int ring=0;ring<2;ring++) {
            double rr=ring==0?radius*1.06:span;
            for(int a=0;a<18;a++) {
                double ang=2*Math.PI*a/18+ring*.17,px=lx+rr*Math.cos(ang),pz=lz+rr*Math.sin(ang);
                var s=model.sampleFace(face,px*2/side-1,pz*2/side-1);
                if(Double.isFinite(s.water())||s.height()<=sea+6||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) {rejected[5]++;return null;}
                low=Math.min(low,s.height());high=Math.max(high,s.height());heights.add(s.height());
            }
        }
        if(high-low>PLATEAU_SPREAD) {rejected[5]++;return null;}
        // R382. A tiankeng is a plateau's roof on the floor of the chamber it fell into, so it needs a plateau. Tower karst
        // is the same carbonate after the plateau has gone -- worn down to its own water table, with the towers all that
        // is left of it -- so there is nothing left over a chamber there to collapse, and a pit inside a tower karst field
        // is refused outright. Counted as no plateau, because that is exactly what it is.
        double[] here=world(face,lx,lz);
        if(model.towerKarst.covers(here[0],here[1])) {rejected[5]++;return null;}
        Collections.sort(heights);
        int rim=(int)Math.floor(heights.get(heights.size()/2));
        depth=rim-base;
        if(depth<DEPTH_MIN) {rejected[2]++;return null;}
        if(depth>DEPTH_MAX) {rim=base+DEPTH_MAX;depth=DEPTH_MAX;}
        radius=Noise.clamp(Math.min(depth*ratio*(.82+.36*roomy),passage),RADIUS_MIN,RADIUS_MAX);
        // pkg/rock. A TIANKENG IS NOT A SHAFT: it is at least as wide as it is deep. The draw above gives a diameter of 1.1 to 2 times the depth
        // only while the depth is the shelf's; under a plateau raised to a hundred blocks and more over the passage (the platform now stands
        // there) the same draw, or a narrow passage, made pits deeper than they were wide (0.84 at the worst). A collapse is as wide as the
        // rock over it is thick; where the passage cannot give it that width the river has no tiankeng, only the shaft it always had.
        radius=Math.max(radius,Math.min(depth/2+.01,RADIUS_MAX));
        if(radius>passage) {rejected[0]++;return null;}
        // The passage's bearing at the centre, and the bearings it leaves the pit by.
        double[] ahead=point(r,Math.min(r.length(),bestArc+12)),behind=point(r,Math.max(0,bestArc-12));
        double fx=ahead[0]-behind[0],fz=ahead[1]-behind[1],fl=Math.hypot(fx,fz);
        if(fl<1e-9) {fx=1;fz=0;} else {fx/=fl;fz/=fl;}
        return new Pit(face,Noise.mix(seed^0xB17L),r,lx,lz,bestArc,rim,base,radius,fx,fz,bestRoom,bestHalf,
                crossings(r,bestArc,lx,lz,radius),seed);
    }
    /** The bearings, from a pit's centre, at which the passage crosses its outline upstream and downstream. */
    private static double[] crossings(CaveRivers.River r,double arc,double lx,double lz,double radius) {
        double[] out={0,Math.PI};
        for(int dir=0;dir<2;dir++) {
            double step=dir==0?4:-4;
            for(double s=arc;s>=0&&s<=r.length();s+=step) {
                double[] p=point(r,s);
                if(Math.hypot(p[0]-lx,p[1]-lz)>=radius*.92) {out[dir]=Math.atan2(p[1]-lz,p[0]-lx);break;}
            }
        }
        return out;
    }
    /** A river field at an arc length: 0 its half-width, 1 its headroom, 2 its bank half-width. */
    private static double at(CaveRivers.River r,double s,int field) {
        int j=r.segment(s);
        double t=Noise.clamp((s-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);
        double a=field==0?r.half(j):field==1?r.room(j):r.side(j);
        double b=field==0?r.half(j+1):field==1?r.room(j+1):r.side(j+1);
        return a+(b-a)*t;
    }
    /** The face-local point at an arc length along a river. */
    private static double[] point(CaveRivers.River r,double s) {
        int j=r.segment(s);
        double t=Noise.clamp((s-r.s(j))/Math.max(1e-9,r.s(j+1)-r.s(j)),0,1);
        return new double[]{r.x(j)+(r.x(j+1)-r.x(j))*t,r.z(j)+(r.z(j+1)-r.z(j))*t};
    }
    /** World block X/Z of a pit's centre. */
    public double[] world(Pit pit) {return caves.world(pit.face,pit.lx,pit.lz);}
    /** World block X/Z of a face-local point on a pit's face. */
    public double[] world(int face,double lx,double lz) {return caves.world(face,lx,lz);}


    // ---- A walk out ----
    /** What a walk out of a pit finds. {@code path} is the route from the lowest standable block of the floor to the plateau
     *  (or, where there is none, to the highest block the walk reached), as world x, z and the standing block's y; {@code
     *  needed} is, for a walk that did not get out, the smallest rise any step off its highest block would have to make. */
    public record Walk(boolean walkable,int lowest,int highest,int visited,int needed,int[] x,int[] z,int[] y,int blockedX,int blockedZ,
                       boolean[] reached,int originX,int originZ,int side) {}

    /** R268's claim, as a player takes it: from the lowest block of the floor, step to any of the eight neighbouring blocks
     *  whose standing block is at most one higher and not more than {@code maxDrop} lower, over columns that have two blocks
     *  of air to stand in, and see whether the plateau is reached. Never builds, never jumps; three is the longest drop a
     *  player takes without being hurt. Reads the rule's own columns and the model's ground, not the generated chunks. */
    public Walk walk(Pit p,int maxDrop) {
        double[] w=world(p);
        int cx=(int)Math.round(w[0]),cz=(int)Math.round(w[1]);
        int span=(int)Math.ceil(p.reach),side=2*span+1;
        int[] surface=new int[side*side];
        byte[] kind=new byte[side*side];   // 0 ground, 1 standable floor, 2 open but too low to stand in
        int low=Integer.MAX_VALUE;
        for(int z=0;z<side;z++) for(int x=0;x<side;x++) {
            int bx=cx-span+x,bz=cz-span+z;
            var c=column(bx,bz);
            int i=z*side+x;
            if(c!=null&&c.air(c.floorY+1)) {
                surface[i]=c.floorY;
                kind[i]=(byte)(c.air(c.floorY+2)?1:2);
                if(kind[i]==1) low=Math.min(low,c.floorY);
            } else surface[i]=model.column(bx,bz).top(sea);
        }
        if(low==Integer.MAX_VALUE) return new Walk(false,0,0,0,0,new int[0],new int[0],new int[0],0,0,new boolean[0],0,0,0);
        int start=-1;
        for(int i=0;i<side*side;i++) if(kind[i]==1&&surface[i]==low) {start=i;break;}
        int[] parent=new int[side*side];Arrays.fill(parent,-2);
        var queue=new ArrayDeque<Integer>();
        queue.add(start);parent[start]=-1;
        int visited=0,best=start,exit=-1;
        final int[][] around={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
        while(!queue.isEmpty()&&exit<0) {
            int at=queue.poll();
            int ax=at%side,az=at/side,here=surface[at];
            visited++;
            if(here>surface[best]) best=at;
            for(int[] o:around) {
                int nx=ax+o[0],nz=az+o[1];
                if(nx<0||nz<0||nx>=side||nz>=side) continue;
                int n=nz*side+nx;
                if(parent[n]!=-2||kind[n]==2) continue;
                int rise=surface[n]-here;
                if(rise>1||-rise>maxDrop) continue;
                parent[n]=at;
                if(kind[n]==0) {if(surface[n]>=p.rim-10) {exit=n;break;} continue;}
                queue.add(n);
            }
        }
        int end=exit>=0?exit:best;
        int needed=0,blockedX=0,blockedZ=0;
        if(exit<0) {
            needed=Integer.MAX_VALUE;
            int ax=best%side,az=best/side;
            for(int[] o:around) {
                int nx=ax+o[0],nz=az+o[1];
                if(nx<0||nz<0||nx>=side||nz>=side||kind[nz*side+nx]==2) continue;
                int rise=surface[nz*side+nx]-surface[best];
                if(rise>1&&rise<needed) {needed=rise;blockedX=cx-span+nx;blockedZ=cz-span+nz;}
            }
            if(needed==Integer.MAX_VALUE) needed=0;
        }
        var xs=new ArrayList<Integer>();
        for(int i=end;i>=0;i=parent[i]) xs.add(i);
        Collections.reverse(xs);
        int[] px=new int[xs.size()],pz=new int[xs.size()],py=new int[xs.size()];
        for(int k=0;k<px.length;k++) {int i=xs.get(k);px[k]=cx-span+i%side;pz[k]=cz-span+i/side;py[k]=surface[i];}
        boolean[] reached=new boolean[side*side];
        for(int i=0;i<reached.length;i++) reached[i]=parent[i]!=-2;
        return new Walk(exit>=0,low,surface[best],visited,needed,px,pz,py,blockedX,blockedZ,reached,cx-span,cz-span,side);
    }

    // ---- Lookup ----
    /** Every pit whose centre lies in the tile holding a world column or in the eight tiles round it. */
    public List<Pit> pitsAround(double blockX,double blockZ) {
        double[] p=caves.faceLocal(blockX,blockZ);
        if(p==null) return List.of();
        int face=(int)p[0];
        int tx=(int)Math.floor(p[1]/CaveRivers.TILE),tz=(int)Math.floor(p[2]/CaveRivers.TILE);
        var out=new ArrayList<Pit>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) out.addAll(tilePits(face,tx+dx,tz+dz));
        return out;
    }
    /** Every pit on the planet, tile by tile. Builds every cave-river tile; for the census and the reports only. */
    public List<Pit> all() {
        var out=new ArrayList<Pit>();
        for(int f=0;f<model.config.faces();f++) for(int tz=0;tz<caves.tileCount();tz++) for(int tx=0;tx<caves.tileCount();tx++)
            out.addAll(tilePits(f,tx,tz));
        return out;
    }
    public String census() {
        return String.format(Locale.ROOT,"%d cave rivers examined; rejected: %d too short, %d with no large covered passage, "
                        +"%d with under %d m of rock over the roof, %d whose rock is not soluble, %d under dry air, "
                        +"%d with no plateau over them, %d crowding a pit already drawn",
                examined,rejected[0],rejected[1],rejected[2],DEPTH_MIN,rejected[3],rejected[4],rejected[5],rejected[6]);
    }

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[8192];
    private static final Column NONE=new Column();
    /** The pit at one world block column, or null where none reaches. Racy direct-mapped memo, as the blue holes' is: the
     *  biome source asks a column once per vertical quart and the answer is a pure function of position. */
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
        Pit best=null;double bestD=Double.POSITIVE_INFINITY;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            for(var pit:tilePits(face,tx+dx,tz+dz)) {
                double d=Math.hypot(p[1]-pit.lx,p[2]-pit.lz);
                if(d<=pit.reach&&d<bestD) {bestD=d;best=pit;}
            }
        return best==null?null:new Column(this,best,p[1],p[2],blockX,blockZ);
    }
    /** Whether any pit can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. It costs
     *  the cave-river tiles the chunk's own river carve has already built. */
    public boolean touches(int minX,int minZ) {
        for(int z=0;z<=16;z+=16) for(int x=0;x<=16;x+=16) {
            double[] p=caves.faceLocal(minX+x,minZ+z);
            if(p==null) continue;
            int face=(int)p[0];
            int tx=(int)Math.floor(p[1]/CaveRivers.TILE),tz=(int)Math.floor(p[2]/CaveRivers.TILE);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
                for(var pit:tilePits(face,tx+dx,tz+dz)) if(Math.hypot(p[1]-pit.lx,p[2]-pit.lz)<=pit.reach+24) return true;
        }
        return false;
    }
    /** R268's biome claim at a block (a quart's centre): inside the pit's own walls, from a little under its floor to a
     *  little over its rim. The plateau outside the outline keeps its own biome, and so does the rock under the floor. */
    public boolean claims(int blockX,int y,int blockZ) {
        var c=column(blockX,blockZ);
        return c!=null&&c.inside&&y>=c.floorY-6&&y<=c.pit.rim+4;
    }

    // ---- One block column ----
    /** How a pit treats one block column, resolved once for every height. */
    public static final class Column {
        public final Pit pit;
        public final int x,z,minY,maxY;
        /** Face-local position and where it stands in the pit. */
        public final double lx,lz,r,ux,uz,theta;
        /** Whether the column stands inside the opening at any depth, and the top of its floor. */
        public final boolean inside;
        public final int floorY;
        /** The plateau's own top block over this column: the rock this pit's ring stands in ends there, and above it is air.
         *  A dressing that anchored a plant on the ring over lower ground hung it on nothing. */
        public final int ground;
        /** The pit's river here: its water level, how far this column is from its centreline, and how wide it runs. */
        public final int level;
        public final double riverDist,riverHalf,riverSide;
        /** The opening's radius at this bearing, for the report. */
        public final double open;
        /** Whether the rim's drainage spills down this column. */
        public final boolean fall;
        /** How deep the plateau's soil slumps at the lip over this column: the flared band at the top of the wall, which
         *  keeps the plateau's own ground rather than being painted as rock. */
        public final double lipSoil;
        private final byte[] code;
        private final Tiankengs owner;
        static final byte OUT=0,AIR=1,FLOOR=2,RING=3;

        private Column() {owner=null;pit=null;x=z=minY=maxY=floorY=level=ground=0;lx=lz=r=ux=uz=theta=0;
            inside=fall=false;riverDist=riverHalf=riverSide=open=lipSoil=0;code=new byte[0];}

        Column(Tiankengs owner,Pit pit,double lx,double lz,int blockX,int blockZ) {
            this.owner=owner;this.pit=pit;this.lx=lx;this.lz=lz;this.x=blockX;this.z=blockZ;
            double dx=lx-pit.lx,dz=lz-pit.lz;
            r=Math.hypot(dx,dz);
            ux=r>1e-6?dx/r:1;uz=r>1e-6?dz/r:0;theta=Math.atan2(uz,ux);
            double[] onRiver=owner.onRiver(pit,lx,lz);
            riverDist=onRiver[0];level=(int)onRiver[1];riverHalf=onRiver[2];riverSide=onRiver[3];
            open=pit.outline(ux,uz);
            // The column's OWN ground, not just the rim: the plateau is level to within PLATEAU_SPREAD, not exactly, so
            // stopping at the rim left the higher ground inside the outline standing on nothing -- and left the top of the
            // debris bench a step of several blocks under the plateau it is supposed to deliver a player onto. The REAL top
            // block, the one the density leaves (Sample.top): floor(height) is a block under it on half the columns.
            int ground=owner.model.column(blockX,blockZ).top(owner.sea);
            this.ground=ground;
            double raw=owner.floorTop(pit,lx,lz,riverDist,level,onRiver[4],riverHalf,riverSide);
            // As the rule's floor comes up to this column's own ground it is drawn SMOOTHLY onto it, over the last nine
            // blocks: that is the head of the debris bench, or a talus meeting the rim, and it has to step onto the plateau
            // rather than stop a few blocks under it, because the plateau is level to within PLATEAU_SPREAD and not exactly.
            // Switched rather than blended, this is itself a six-block cliff at the bearing where the switch falls.
            double onto=Noise.smooth(Noise.clamp((raw-(ground-10))/9,0,1));
            // Flush with the ground, not a block under it, at the head of the bench: a step up of one is what a player takes,
            // and a floor a block under the ground meeting ground a block over its own is two.
            int cap=ground-1+(pit.exitWeight(theta)>.5?1:0);
            floorY=Math.min(cap,(int)Math.floor(Noise.lerp(raw,cap,onto)));
            double widest=Math.max(open,pit.wall(ux,uz,pit.widest));
            inside=r<widest;
            minY=floorY-6;maxY=Math.max(pit.rim,ground)+6;
            code=new byte[maxY-minY+1];
            double bed=owner.bedHeight(blockX,blockZ);
            // The lip's soil is as deep as the plateau's soil happens to be here, which wanders: a fixed depth all round
            // the rim drew a clean pale bench three blocks under it, right round the pit.
            lipSoil=LIP_SOIL*(.30+1.45*(.5+.5*Noise.value(pit.seed^0x33L,lx/12.,0,lz/12.)));
            for(int y=Math.max(minY,floorY-3);y<=maxY;y++) {
                double d=pit.rim-y;
                double radius=pit.wall(ux,uz,Math.max(0,d));
                // The lip flares out through the plateau's own soil, so what slumps at the rim is soil and the rock
                // below it stands where the wall puts it. Held at its widest above six blocks over the rim, never
                // dropped back: where the plateau stands more than six blocks over the rim (it is level only to within
                // PLATEAU_SPREAD) the flare used to stop there, the opening narrowed by seven to eleven blocks at once, and
                // the plateau's top hung over the pit in a shelf -- a sheet of grass a block thick with air under it, 40
                // blocks of it round MEDIUM's pit at seed 847.
                if(d<lipSoil) radius+=Math.max(0,lipSoil-Math.max(d,-6))*LIP_FLARE;
                if(Math.abs(radius-r)<4.4) {
                    double rough=pit.rough(bed,y,lx,lz,Math.max(0,d));
                    // A bed may stand back from the bench, never proud into it.
                    if(rough<0) rough*=1-pit.benchBuried(theta,y);
                    radius+=rough;
                }
                if(r<radius) code[y-minY]=y>floorY?AIR:y>=floorY-2?FLOOR:OUT;
                else if(r<radius+SEAL+.5) code[y-minY]=RING;
            }
            // No sliver of wall a block thick with the pit's air under it and air over it -- the wall's fray drawn at two
            // blocks' wavelength cuts one now and then, and the column's top block over the lip's air is the same thing
            // with the sky over it. Both read as a block hanging in the open, and both are cut away with the air round them.
            for(int y=Math.max(minY,floorY+2);y<maxY;y++) {
                int k=y-minY;
                if(code[k]==AIR||code[k-1]!=AIR) continue;
                if(code[k+1]==AIR||y>=ground) code[k]=AIR;
            }
            boolean falling=false;
            for(double b:pit.fallBearing) if(Math.abs(Pit.wrap(theta-b))*Math.max(10,open)<1.5) {falling=true;break;}
            fall=falling;
        }

        public boolean air(int y) {return y>=minY&&y<=maxY&&code[y-minY]==AIR;}
        public boolean floorBlock(int y) {return y>=minY&&y<=maxY&&code[y-minY]==FLOOR;}
        /** Rock the pit needs round its air: every block just outside the wall, so no aquifer pocket opens into it. */
        public boolean ring(int y) {return y>=minY&&y<=maxY&&code[y-minY]==RING;}
        /** Whether the block is rock this pit knows about: the ring outside the wall, or the floor under the air. */
        public boolean rock(int y) {return ring(y)&&y<=ground||floorBlock(y)||y>=minY&&y<=maxY&&code[y-minY]==OUT&&y<floorY;}

        /** The carve, after the cave rivers: air in the pit above its floor, rock where the floor has to be solid, and
         *  rock round the whole of it wherever the fill left fluid. {@code ground} is the column's own top block
         *  ({@link PlanetModel.Sample#top(int)}).
         *
         *  The seal is rock laid into a VOID the fill left in the ground round the pit -- an aquifer pocket, a cave -- and
         *  never into the air over the plateau. The ring is drawn to {@link #maxY}, six blocks over the higher of the rim
         *  and the ground, because the lip flares out above the rim; laid there, it stood in the open sky as a ring of rock
         *  round the top of the pit (401 limestone blocks floating in the open round MEDIUM's pit at seed 847, with the soil
         *  and ores the later passes laid on them), highest on the side where the plateau sits under the rim. At the top
         *  block itself only standing fluid is plugged: air there is a cave's mouth in the plateau, and rock laid in it was a
         *  lid a block thick over the cave. */
        public Block carve(int y,int ground) {
            if(y<minY||y>maxY) return Block.KEEP;
            // Never inside the river's own channel: the stream and the bed it runs on are the cave river's, and the
            // collapse neither buries them nor cuts them open.
            if(riverDist<riverSide+1&&y<=level) return Block.KEEP;
            return switch(code[y-minY]) {
                case AIR -> y<=Math.max(ground,pit.rim)+5?Block.AIR:Block.KEEP;
                case FLOOR -> Block.RUBBLE;
                case RING -> y<ground?Block.SEAL:y==ground?Block.PLUG:Block.KEEP;
                default -> Block.KEEP;
            };
        }
        /** The dressing, after the surface pass: the wall's bedded rock and what grows on it, the floor's cover over the
         *  breakdown, and the fall off the rim. */
        public Block dress(int y,int ground) {
            if(y<minY||y>maxY) return Block.KEEP;
            if(riverDist<riverSide+1&&y<=level) return Block.KEEP;
            byte c=code[y-minY];
            if(c==AIR) {
                if(y>Math.max(ground,pit.rim)+5) return Block.KEEP;
                if(fall&&y<pit.rim&&y>floorY&&r>pit.wall(ux,uz,pit.rim-y)-2.8)
                    return y==pit.rim-1?Block.SPRING:Block.FALL;
                return owner.growth(this,y);
            }
            if(c==FLOOR) return y==floorY?owner.cover(this):Block.RUBBLE;
            // Only a real face of the wall is painted as rock, and only under the slumped soil of the lip: a block whose
            // neighbour beside it or under it is the pit's air, below the band the plateau's own soil has fallen into.
            // Painting the lip's band rock drew a clean pale bench right round the rim, which is the one thing a collapse
            // must not look like (R168).
            if(c==RING&&y<=pit.rim-lipSoil&&(air(y-1)||owner.besideAir(this,y))) return Block.WALL;
            return Block.KEEP;
        }
    }

    // ---- The floor, the wall's growth and the floor's cover ----
    /** The nearest point of a pit's own river to a face-local point: distance from the centreline, the water level there,
     *  the stream's half-width and the passage's bank half-width. */
    double[] onRiver(Pit pit,double lx,double lz) {
        var r=pit.river;
        double best=Double.POSITIVE_INFINITY,bestS=pit.arc;
        double window=pit.reach+24;
        int j0=r.segment(Math.max(0,pit.arc-window)),j1=r.segment(Math.min(r.length(),pit.arc+window));
        for(int j=j0;j<=j1&&j<r.vertices()-1;j++) {
            double ax=r.x(j),az=r.z(j),vx=r.x(j+1)-ax,vz=r.z(j+1)-az;
            double len2=Math.max(1e-9,vx*vx+vz*vz);
            double t=Noise.clamp(((lx-ax)*vx+(lz-az)*vz)/len2,0,1);
            double d=Math.hypot(lx-ax-vx*t,lz-az-vz*t);
            if(d<best) {best=d;bestS=r.s(j)+t*(r.s(j+1)-r.s(j));}
        }
        // The water level averaged over the stream's own length either side: the floor away from the water follows this and
        // not the level itself, which steps by a block or three at every cascade and, followed across a whole floor, cut
        // it into terraces a player could not climb between.
        double sum=0;int n=0;
        for(double k=-18;k<=18;k+=6) {sum+=r.levelAt(Noise.clamp(bestS+k,0,r.length()));n++;}
        return new double[]{best,r.levelAt(bestS),at(r,bestS,0),at(r,bestS,2),sum/n};
    }
    /** The top of the floor at a face-local point: the river's own channel and bank where the stream runs, the breakdown
     *  and the talus banked under the walls everywhere else, and the debris bench where the rim has failed.
     *
     *  Nothing here is a cone. The breakdown is a lumpy field at three scales with hollows in it; the talus is banked by
     *  bearing, so some sectors have shed a great deal and others almost nothing; and both are referred to the river's own
     *  GRADED water level rather than to one datum, so the floor falls the way the stream on it does. */
    double floorTop(Pit pit,double px,double pz,double riverDist,int level,double levelSmooth,double riverHalf,double riverSide) {
        double dx=px-pit.lx,dz=pz-pit.lz,r=Math.hypot(dx,dz);
        double ux=r>1e-6?dx/r:1,uz=r>1e-6?dz/r:0,theta=Math.atan2(uz,ux);
        // The stream's own bank, which rises a few blocks out of the water and then stops: a tiankeng's floor is a broad
        // breakdown plain with the river incised in it, not a funnel draining to a point.
        double lv=Noise.lerp(level,levelSmooth,Noise.smooth(Noise.clamp((riverDist-riverHalf)/10,0,1)));
        double bank=lv+Math.min(5.5,Math.max(0,riverDist-riverHalf)*.55);
        double wallFloor=Math.max(3,pit.wall(ux,uz,pit.depth));
        double t=r/wallFloor;
        // Talus under the walls: short and steep, banked against the foot of the wall over the outer third of the floor
        // and no further in. Which walls shed is its own draw round the circuit, broken further by a field read across the
        // floor, so the apron is a run of cones and gaps and never a ring.
        double shed=Noise.clamp(.06+.94*Noise.smooth(Noise.clamp(.5+.62*Math.cos(theta-pit.shedBearing)
                +.45*Noise.value(pit.seed^0x51L,Math.cos(theta)*3.2,0,Math.sin(theta)*3.2),0,1)),0,1);
        double apron=pit.talus*shed*Noise.smooth(Noise.clamp((t-.70)/.30,0,1));
        // Along the failed sector the debris IS the bench: the apron is what the bench is made of there, not a second slope
        // for a player to climb before reaching it.
        if(pit.rampSpan>0) {
            double bt=pit.turned(theta);
            apron*=1-.85*Noise.smooth(Noise.clamp((bt+.3)/.9,0,1))*Noise.smooth(Noise.clamp((pit.rampSpan+.6-bt)/.9,0,1));
        }
        // The breakdown itself: fallen roof, so slabs and hollows at three scales rather than a heap. The block-scale term
        // is deliberately as tall as a block: without it a gentle slope quantises into concentric contour terraces, which
        // is the one thing a collapse floor must never read as (R168).
        double warpX=9*Noise.value(pit.seed^0x59L,px/37.,0,pz/37.),warpZ=9*Noise.value(pit.seed^0x5AL,px/37.,3.7,pz/37.);
        double pile=pit.heap*(.42+.58*Noise.value(pit.seed^0x52L,(px+warpX)/23.,0,(pz+warpZ)/23.))
                +.42*pit.heap*Noise.value(pit.seed^0x53L,px/8.3,0,pz/8.3)
                +1.05*Noise.value(pit.seed^0x54L,px/5.1,0,pz/5.1)
                +.5*Noise.value(pit.seed^0x57L,px/2.7,0,pz/2.7);
        double rubble=lv+3+Math.max(0,apron+pile);
        // Within the stream's own envelope nothing is piled: the river washes its bed clear.
        double w=Noise.smooth(Noise.clamp((riverDist-(riverSide+1))/6,0,1));
        double floor=Noise.lerp(bank,Math.max(bank,rubble),w);
        // Breakdown banked beside a stream lies at its angle of repose and no steeper: the floor climbs out of the stream's
        // own trench at under a block per block of walk however high the pile beyond is, so a player in the channel can
        // climb out of it.
        floor=Math.min(floor,lv+Math.min(5.5,Math.max(0,riverSide+1-riverHalf)*.55)+REPOSE*Math.max(0,riverDist-(riverSide+1)));
        double ceiling=pit.rim+.20*pit.depth;
        // The bench up the failed wall.
        if(pit.rampSpan>0) {
            double turn=pit.turned(theta);
            if(turn>=-.3&&turn<=pit.rampSpan+.6) {
                double frac=Noise.clamp(turn/pit.rampSpan,0,1.20);
                double climb=pit.depth*frac;
                double crest=pit.base+climb;
                // Over the upper two thirds the crest leaves the nominal grade by degrees for the plateau's own level at this
                // bearing, so it arrives where the ground is and not where the median rim was, without a steeper last stretch.
                if(frac>.35) {
                    double g=groundBeyond(pit,theta);
                    crest=Noise.lerp(crest,Math.max(crest,g-1),Noise.smooth(Noise.clamp((frac-.35)/.65,0,1)));
                    ceiling=Math.max(ceiling,crest+2);
                }
                // The bench never dams the stream: where it is still down at the water it gives way to the channel, and
                // higher up it simply passes over the passage's mouth, which is a hole in the wall below it. Faded rather
                // than switched, because a bench that stops dead at one bearing is a nineteen-block step in the walk.
                double overStream=1-Noise.smooth(Noise.clamp((riverDist-(riverSide+1))/6,0,1));
                double clear=Noise.smooth(Noise.clamp((crest-(level+4))/9,0,1));
                double allow=1-overStream*(1-clear);
                double out=pit.wall(ux,uz,Math.max(0,pit.rim-crest));
                // Banked deeper in some places than others, over a wavelength of a few dozen blocks of its length, and never
                // under BENCH_MIN: read along the bench's own arc, not round a circle of the lattice, which wrapped it through
                // several cycles in one pass.
                double width=BENCH_MIN+BENCH_VARY*(.5+.5*Noise.value(pit.seed^0x55L,turn*pit.radius/26.,3.1,7.7));
                double inner=out-width;
                // The inner face steepens as the bench climbs: at its foot it merges into the talus on the floor, and
                // near the rim it is a ledge on the wall with a drop off it, so a bench does not eat the pit's floor.
                // Outward the crest simply runs on until the wall stops it: dropping it off at a fixed radius cut a moat
                // between the top of the bench and the plateau, exactly where a player has to step out.
                double innerSlope=.9+4.1*Noise.smooth(Noise.clamp((climb/Math.max(1,pit.depth)-.30)/.70,0,1));
                double top=r>=inner?crest:crest-(inner-r)*innerSlope;
                // Lumpy, but under a block of rise per block of walk: after rounding no step up the bench is over one.
                top+=.55*Noise.value(pit.seed^0x56L,px/13.,0,pz/13.)+.26*Noise.value(pit.seed^0x58L,px/5.1,0,pz/5.1);
                if(turn>pit.rampSpan) top-=(turn-pit.rampSpan)*pit.radius*.9;
                // Faded in at the foot, so the bench grows out of the talus instead of starting as a wall.
                double ends=Noise.smooth(Noise.clamp((turn+.3)/.9,0,1))*allow;
                floor=Math.max(floor,Noise.lerp(floor,top,ends));
            }
        }
        // Nothing is piled far above the median rim; the column itself caps its floor under its OWN ground, which is what
        // lets the top of the bench meet ground that stands a few blocks over that median.
        return Math.min(floor,ceiling);
    }
    /** The plateau's own ground just outside the pit's lip at a bearing: the level the head of the bench has to reach to
     *  step out onto. The plateau is level over the footprint only to within {@link #PLATEAU_SPREAD}, so it can stand
     *  several blocks over the median rim at the bearing the bench leaves by, and a bench that climbed only to the rim
     *  ended in a wall. */
    double groundBeyond(Pit pit,double theta) {
        double u=(theta+Math.PI)/(2*Math.PI)*Pit.BINS;
        int i0=(int)Math.floor(u);
        double f=u-i0;
        return Noise.lerp(groundBin(pit,Math.floorMod(i0,Pit.BINS)),groundBin(pit,Math.floorMod(i0+1,Pit.BINS)),f);
    }
    /** One bearing's ground beyond the lip, kept on the pit: a bench's columns all ask for the same few hundred bearings. */
    private double groundBin(Pit pit,int bin) {
        double held=pit.beyond[bin];
        if(!Double.isNaN(held)) return held;
        double theta=(bin+.0)/Pit.BINS*2*Math.PI-Math.PI,ux=Math.cos(theta),uz=Math.sin(theta);
        double lip=pit.wall(ux,uz,0);
        double sum=0;
        for(double k:new double[]{SEAL+3,SEAL+7}) {
            double[] at=caves.world(pit.face,pit.lx+(lip+k)*ux,pit.lz+(lip+k)*uz);
            sum+=model.column((int)Math.floor(at[0]),(int)Math.floor(at[1])).top(sea);
        }
        return pit.beyond[bin]=sum/2;
    }
    /** Whether a block has the pit's air on one of its four sides, for the dressing. */
    boolean besideAir(Column c,int y) {
        for(int[] o:AROUND) {
            var n=column(c.x+o[0],c.z+o[1]);
            if(n!=null&&n.pit==c.pit&&n.air(y)) return true;
        }
        return false;
    }
    private static final int[][] AROUND={{1,0},{-1,0},{0,1},{0,-1}};
    /** North, south, east and west, in the order the dressing reads them. */
    private static final int[][] SIDES={{0,-1},{0,1},{1,0},{-1,0}};
    /** R268. Which of the four horizontal sides of a block of the pit's air have rock against them, as a bitmask in the
     *  order north, south, east, west: what a vine has to climb, a patch of glow lichen to cling to and a wall fern to root
     *  in. Answered from the RULE and never from the chunk, because the chunk beside this one may not have been carved yet
     *  and a dressing that asked it laid a different wall depending on which chunk was built first. */
    public int rockSides(Column c,int y) {
        int mask=0;
        for(int k=0;k<SIDES.length;k++) {
            var n=column(c.x+SIDES[k][0],c.z+SIDES[k][1]);
            if(n!=null&&n.pit==c.pit&&n.rock(y)) mask|=1<<k;
        }
        return mask;
    }
    /** How many of the four sides of a block of the pit's air are rock, for the growth. */
    private int faces(Column c,int y) {
        int n=0;
        for(int[] o:AROUND) {
            var k=column(c.x+o[0],c.z+o[1]);
            if(k==null||k.pit!=c.pit) continue;
            if(k.rock(y)) n++;
        }
        return n;
    }
    /** The bed thickness of the region's rock at a column, which is what ribs the wall. */
    double bedHeight(int blockX,int blockZ) {return model.lithology.profile(blockX,blockZ).bed();}

    /** What grows on the wall at a block of the pit's air. A tiankeng's wall is a hanging garden: moss and ferns on every
     *  bedding ledge, vines and wall ferns rooted in the face, beards of moss under the overhangs, glow lichen in the
     *  shade of them. It greens downward, because the bottom of a pit is out of the wind and in the spray, and it stops
     *  short of the rim, which the wind and the sun reach, and of the floor, which the biome's own forest takes. */
    Block growth(Column c,int y) {
        var pit=c.pit;
        if(y<=c.floorY+1||y>=pit.rim-2) return Block.KEEP;
        // The upper half of a large fern stands over its own lower half.
        if(plant(c,y-1)==Block.LARGE_FERN_LOWER) return Block.LARGE_FERN_UPPER;
        return plant(c,y);
    }
    private Block plant(Column c,int y) {
        var pit=c.pit;
        if(y<=c.floorY+1||y>=pit.rim-2||!c.air(y)) return Block.KEEP;
        int face=faces(c,y);
        boolean roof=c.rock(y+1),ledge=c.rock(y-1);
        if(face==0&&!roof&&!ledge) return Block.KEEP;
        double wet=Noise.clamp((pit.rim-y)/Math.max(12.,pit.depth*.8),0,1);
        // Patchy, and hard-edged: the wall is limestone with hanging gardens on the wet parts of it, not a lawn. A flat
        // probability over the whole face carpeted it green from floor to rim.
        double patch=Noise.clamp(.62*Noise.value(pit.seed^0x61L,c.lx/13.,y/9.,c.lz/13.)
                +.38*Noise.value(pit.seed^0x63L,c.lx/4.3,y/3.3,c.lz/4.3)+.26,0,1);
        double chance=(.10+.62*wet)*patch*patch;
        double p=SubBiomes.roll(pit.seed,c.x*31+y,c.z,0xD61FL);
        if(roof&&!ledge&&p<chance*.95)
            return c.air(y-1)&&SubBiomes.roll(pit.seed,c.x,c.z*31+y,0xD62FL)<.55?Block.HANGING_MOSS:Block.HANGING_MOSS_TIP;
        if(ledge) {
            if(p>=chance*1.25) return Block.KEEP;
            double kind=SubBiomes.roll(pit.seed,c.x*17+y,c.z,0xD63FL);
            if(kind<.30) return Block.FERN;
            if(kind<.42) return c.air(y+1)?Block.LARGE_FERN_LOWER:Block.FERN;
            if(kind<.62) return Block.MOSS_CARPET;
            if(kind<.74) return Block.BUSH;
            return Block.WALL_FERN;
        }
        if(face>0) {
            if(p<chance*.7) return Block.WALL_FERN;
            if(p<chance*1.3) return Block.VINE;
            if(p<chance*1.3+.05*(1-wet)) return Block.GLOW_LICHEN;
        }
        return Block.KEEP;
    }
    /** The floor's top block: wet leaf mould over the breakdown, moss on what the forest has not rooted on, mud in the
     *  hollows beside the stream, and bare fallen rock where a slab of roof lies proud. */
    Block cover(Column c) {
        var pit=c.pit;
        if(Noise.value(pit.seed^0x71L,c.lx/4.1,0,c.lz/4.1)>.52) return Block.BOULDER;
        double wet=Noise.clamp(1-(c.riverDist-c.riverSide)/14.,0,1);
        double p=SubBiomes.roll(pit.seed,c.x,c.z,0xD71FL);
        if(wet>.55&&p<.34*wet) return Block.MUD;
        double m=.5+.5*Noise.value(pit.seed^0x72L,c.lx/7.7,0,c.lz/7.7);
        if(p<.30+.34*m) return Block.MOSS;
        if(p<.62+.2*m) return Block.GRASS;
        if(p<.86) return Block.PODZOL;
        return Block.SOIL;
    }
}
