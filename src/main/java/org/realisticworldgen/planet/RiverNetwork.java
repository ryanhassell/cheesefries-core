package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.BraidReach;
import java.util.*;

import org.realisticworldgen.planet.riverform.BedRhythmLaw;
import org.realisticworldgen.planet.riverform.HydraulicLaw;
import org.realisticworldgen.planet.riverform.RiverMath;

/** Shared curved reaches and downhill hydraulic grades, refined against actual regional terrain. */
public final class RiverNetwork {
    public static final int STEPS=8;
    private static final BraidReach.Mode[] BRAID_MODES=BraidReach.Mode.values();
    @FunctionalInterface public interface Terrain {
        double height(int face,double u,double v);
        /** R240, second pass: where a head's traced curve begins, in grid coordinates, given its cell's centre and the unit
         *  direction the water leaves in. By default a fixed way back up the cell. */
        default double[] headStart(int cell,double gx,double gz,double tx,double tz) {return new double[]{gx-tx*HEAD_BACK,gz-tz*HEAD_BACK};}
    }
    public record Point(double x,double z,double water) {}
    public enum FallClass { SMALL, MEDIUM, LARGE }
    public enum Cause { RESISTANT, FAULT_SCARP, HANGING_VALLEY, DAM, GLACIAL, PLATEAU_RIM }
    public enum RapidClass { RIFFLE, RAPID, CATARACT }
    public record Rapid(int from,double startParameter,double endParameter,int top,int bottom,double intensity,
                        double boulders,double reachLength,RapidClass kind) {
        /** The rapid's mean water slope, drop over length (dimensionless); 0 for a degenerate window. Read by the speed law. */
        public double slope() {
            double length=(endParameter-startParameter)*reachLength;
            return length>1e-9?Math.max(0,top-bottom)/length:0;
        }
    }
    public record Drop(int step,double parameter,int top,int bottom) {public int height() {return top-bottom;}}
    public record Waterfall(int from,int step,double parameter,double x,double z,int top,int bottom,double discharge,FallClass kind,double reachLength,List<Drop> tiers,Cause cause) {
        public Waterfall {tiers=List.copyOf(tiers);}
        public int drop() {return top-bottom;}
    }
    private record FallCandidate(int from,int step,int end,int top,int bottom,double score,double length,Cause cause) {}
    private record Node(int cell,int grade) {}
    /** Where a channel head gets its water. Classification only: the head is the same channel either way. */
    /** Where a channel head's water comes from. APPENDED values (ordinals are stored as bytes): RR-9 adds the glacier, karst, break-spring,
     *  seep and dry-gully kinds (RIVER-REALISM 3.2); they are only ever assigned with the headwaters switch on. */
    public enum Source { LAKE, SNOWMELT, SPRING, WETLAND, RUNOFF_UPLAND, GLACIER, KARST_SPRING, BREAK_SPRING, SEEP, DRY_GULLY }
    /** Widest channel allowed under the 5x5 reach scan, and under the stamped 7x7 scan. See the completeness bound in PlanetModel.sampleFace. */
    public static final double NEAR_CAP=.25,WIDE_CAP=.52,OUTER=3.5,MEANDER_CAP=.18;
    /** R171 bars, in hydraulic fall per metre. Below PLATEAU_GRADE a reach is flowing on a flat upland; above
     *  RIM_GRADE it is going over the edge of one. Calibrated against the printed gradient distribution: the
     *  median active reach falls about 0.004 per metre, and the steepest tenth is above 0.03. */
    static final double PLATEAU_GRADE=.004,RIM_GRADE=.03;
    /** How far a plateau planform is carried downstream: per reach, and how many reaches the rim is read ahead. */
    static final double CARRY_DECAY=.86;
    static final int RIM_LOOK=8;
    /** Meander swing of a plateau stream, as a fraction of MEANDER_CAP. Under one so the scan bound holds. */
    static final double PLATEAU_SWING=.8;
    private final int[] offset;
    // RR accessors (RR-2): read-only copies of build-time inputs for riverform.PatternClassifier and RiverPlanform. Never read by any sampler path.
    private final float[] hardnessBy,characterBy,moistureBy,reliefBy,alluvialBy;
    private final float[] x,z,water,nodeGrade;
    /** Length of each traced polyline segment, {@code segLength[base+j]} for segment j of the reach at base;
     *  the last slot of every reach's stride is unused so the index matches x and z exactly.
     *
     *  A reach's polyline never moves after it is traced, so these are constants of the network — but
     *  {@link #project} recomputed three of them and {@link #point} one, with Math.hypot, for every column
     *  the sampler touched. Flight Recorder measured Math.hypot at HALF the whole column sampler (3.91% of
     *  all planet generation, 49.8% of PlanetModel.sampleFace), and project's share of that was the largest
     *  single piece. This is memoisation and not a cheaper formula: the same Math.hypot over the same float
     *  subtraction, so every value is bit-identical to the one it replaces and no terrain can move. Math.sqrt
     *  is left where it is — it is one hardware instruction, and it is a DIFFERENT value from hypot here. */
    private final double[] segLength;
    private final float[] chWidth,chDepth,chFlood,reachMeters,amp,phase,braidStrength,downstreamWidth,estuary,coarseness;
    /** Valley character at the two ends of each reach, averaged over every reach meeting at that node, so the
     *  envelope changes shape along a reach and never at a join. Index 2*reach is the upstream end. */
    private final float[] canyonEnds,slotEnds,terraceEnds,treadEnds;
    private final float[] anastomosis,sectionGate;
    /** Metres of fade-in at a reach's upstream end, zero for a reach something flows into. */
    private final float[] headRun;
    /** RR-7 ramp (RIVER-REALISM 3.5), all null when the headwaters switch is off so every path below is today's bit for bit.
     *  Per cell: {@code emergent} the share of a head's discharge that is already present at its first block (defaults to the
     *  runoff share), {@code accBy} the reach's accumulation, {@code fEnd} the wetted fraction of the reach
     *  half width at its own end (1 on a trunk and on a fall reach), {@code rampScale} {@code reachMeters / ramp metres} on a
     *  head (1 unless a fall cuts the ramp short of its lip) and 0 on every other reach. */
    private final boolean headwaters;
    private final float[] emergent,accBy,fEnd,rampScale;
    private final int[] downCell;
    /** R171. gradient: the reach's own hydraulic fall per metre. plateauField: how much this reach is a stream
     *  on a low-gradient upland. entrench: how much it is a stream that WAS on one and is now cutting down. */
    private final float[] gradient,plateauField,entrench;
    /** The physical reason this reach's lip holds, as an ordinal plus one, or zero for none. Settled ONCE,
     *  before the grade is filled, because the grade solver now shapes a knickpoint where there is a cause and
     *  the fall selector then finds it: if the two recomputed it independently they could disagree about which
     *  reaches have one, and the selector would search a profile that was never shaped. */
    private final byte[] lipCause;
    private final byte[] waves,source;
    private final boolean[] wideScan;
    /** R252. Whether a cell's reach empties into the sea. */
    private final boolean[] marine;
    /** CONFLUENCE. For a reach that is a non-major inflow of a traced reach, the two reaches that make up the river it runs
     *  into: {@code trunk[2*from]} the receiving reach (the one that starts at the junction node) and {@code trunk[2*from+1]}
     *  the major inflow (the main stem that ends at it, {@code -1} when there is none); both {@code -1} on every other reach. */
    private final int[] trunk;
    /** RT-R10. The stem links of the active reaches, by reach slot: the stem follows the major inflow (the same stems as
     *  {@code riverform.RiverPlanform}). {@code stemNext[r]} is the slot of the reach the water goes on into when this reach is its
     *  major inflow, {@code stemPrev[r]} the major inflow that ends here; -1 where the stem begins or ends. {@code slotCell[r]} is the
     *  cell of slot r. {@code rhythmBySlot[r]} is the lazily built bed rhythm of r's whole stem (see {@link StemRhythm}). */
    private final int[] stemNext,stemPrev,slotCell;
    /** RT-25a. Channels running into each cell (capped at 2): a cell with two is a confluence, a fixed node of a small-meander segment. */
    private final byte[] feeders;
    /** RT-25a. The per-segment L1 cache of small-stream meanders; null (the legacy swing everywhere) until {@link #enableSmallMeanders}. */
    private volatile SmallMeanders small;
    /** Full, terrain-constrained polylines for large alluvial rivers. Published before the finished model is sampled. */
    private volatile BigMeanders big;
    private final java.util.concurrent.atomic.AtomicReferenceArray<StemRhythm> rhythmBySlot;
    private final double[] arcStartBySlot;
    private final Object rhythmLock=new Object();
    private final long seed;
    private final int gradeSteps;
    private final PlanetGrid grid;
    private final Waterfall[] fallByCell;
    /** R242. The fall cell whose held level governs each reach's valley, or -1; and the cells near a fall's reach. */
    private final int[] fallLink;
    private final boolean[] nearFall;
    private final List<Waterfall> waterfalls;
    private final Rapid[] rapidByCell;
    private final List<Rapid> rapids;
    /** R407, R415-R417: every reach's valley character, and how each reach's valley begins and ends. */
    private final ValleyForm form;
    public RiverNetwork(long seed,PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology,float[] temperature,float[] moisture,float[] uplift,float[] age,byte[] boundary,Terrain terrain) {
        this(seed,grid,drainage,lakes,geology,temperature,moisture,uplift,age,boundary,terrain,false);
    }
    public RiverNetwork(long seed,PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology,float[] temperature,float[] moisture,float[] uplift,float[] age,byte[] boundary,Terrain terrain,boolean headwaters) {
        this(seed,grid,drainage,lakes,geology,temperature,moisture,uplift,age,boundary,terrain,headwaters,false);
    }
    public RiverNetwork(long seed,PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology,float[] temperature,float[] moisture,float[] uplift,float[] age,byte[] boundary,Terrain terrain,boolean headwaters,boolean confluence) {
        this.headwaters=headwaters;
        emergent=headwaters?new float[grid.count]:null;accBy=headwaters?new float[grid.count]:null;
        fEnd=headwaters?new float[grid.count]:null;rampScale=headwaters?new float[grid.count]:null;downCell=headwaters?new int[grid.count]:null;
        this.grid=grid;gradeSteps=Math.clamp((int)Math.ceil(grid.config.cellWidth()*Math.sqrt(2)/8),8,8192);
        int count=grid.count,active=0;offset=new int[count];Arrays.fill(offset,-1);fallByCell=new Waterfall[count];rapidByCell=new Rapid[count];
        int[] upstream=new int[count];Arrays.fill(upstream,-1);
        boolean[] channel=channels(grid,drainage,lakes,geology);
        for(int i=0;i<count;i++) {
            int to=drainage.downstream(i);
            if(to>=0&&(upstream[to]<0||drainage.accumulation(i)>drainage.accumulation(upstream[to]))) upstream[to]=i;
            if(channel[i]) offset[i]=active++*(STEPS+1);
        }
        // R252. Reaches that end in the sea: Drainage leaves an ocean cell with no downstream of its own.
        marine=new boolean[count];
        for(int from=0;from<count;from++) {
            if(offset[from]<0) continue;
            int to=drainage.downstream(from);
            marine[from]=to>=0&&drainage.downstream(to)<0;
        }
        // CONFLUENCE switch: with it off no reach has a trunk, so neither the chord end tangent nor the ownership yield applies.
        trunk=new int[2*count];Arrays.fill(trunk,-1);
        for(int from=0;confluence&&from<count;from++) {
            if(offset[from]<0) continue;
            int to=drainage.downstream(from);
            if(to<0||to==from||offset[to]<0) continue;
            int main=upstream[to];
            if(main==from) continue;// the main stem is the river itself, not a tributary of it
            trunk[2*from]=to;trunk[2*from+1]=main>=0&&offset[main]>=0?main:-1;
        }
        stemNext=new int[active];stemPrev=new int[active];slotCell=new int[active];rhythmBySlot=new java.util.concurrent.atomic.AtomicReferenceArray<>(active);arcStartBySlot=new double[active];
        Arrays.fill(stemNext,-1);Arrays.fill(stemPrev,-1);feeders=new byte[count];
        for(int from=0;from<count;from++) {
            if(offset[from]<0) continue;
            int r=offset[from]/(STEPS+1),to=drainage.downstream(from);
            slotCell[r]=from;
            if(to>=0&&to!=from&&offset[to]>=0&&feeders[to]<2) feeders[to]++;
            if(to>=0&&to!=from&&offset[to]>=0&&upstream[to]==from) {stemNext[r]=offset[to]/(STEPS+1);stemPrev[offset[to]/(STEPS+1)]=r;}
        }
        x=new float[active*(STEPS+1)];z=new float[x.length];segLength=new double[x.length];water=new float[active*(gradeSteps+1)];nodeGrade=new float[count];
        this.seed=seed;
        chWidth=new float[count];chDepth=new float[count];chFlood=new float[count];reachMeters=new float[count];downstreamWidth=new float[count];
        estuary=new float[count];coarseness=new float[count];source=new byte[count];Arrays.fill(source,(byte)-1);
        amp=new float[active];phase=new float[active];braidStrength=new float[active];waves=new byte[active];wideScan=new boolean[count];
        canyonEnds=new float[2*active];slotEnds=new float[2*active];terraceEnds=new float[2*active];treadEnds=new float[2*active];
        anastomosis=new float[active];sectionGate=new float[active];headRun=new float[count];
        gradient=new float[count];plateauField=new float[count];entrench=new float[count];lipCause=new byte[count];
        hardnessBy=new float[count];characterBy=new float[count];alluvialBy=new float[active];moistureBy=moisture.clone();
        // Planform is settled before the channel is traced: grades must be solved under the displaced centreline.
        for(int i=0;i<count;i++) if(offset[i]>=0) {
            int to=drainage.downstream(i),r=offset[i]/(STEPS+1);
            double chord=Math.hypot(step(grid,grid.x(i),grid.x(to)),step(grid,grid.z(i),grid.z(to)))*grid.config.cellWidth();
            reachMeters[i]=(float)chord;
            double slope=Math.max(0,(drainage.spill(i)-drainage.spill(to))/Math.max(8,chord));
            double hard=geology.province(i).hardness,acc=drainage.accumulation(i);
            double load=Noise.clamp((drainage.sediment(i)/Math.max(1,acc)-.22)/.25,0,1);
            // Arid channels carry flashy, sediment-choked floods over sparse vegetation, which is what spreads a
            // wash into a braided sheet; a humid bank held by roots stays single-thread. Applied to the braid
            // gate rather than as a separate term so the humid case is unchanged.
            double arid=Noise.smooth(Noise.clamp((.38-moisture[i])/.26,0,1));
            double braid=Noise.smooth(Noise.clamp((slope-.004*(1-.5*arid))/.010,0,1))*Math.min(1,load+.35*arid)
                    *(1-Noise.smooth(Noise.clamp((hard-.3)/.45,0,1)))*Noise.smooth(Noise.clamp((acc-8)/24,0,1));
            // Anastomosing channels are the other multi-thread river: stable, vegetated islands between low-energy
            // threads, where a braided river has bare shifting bars between high-energy ones. They need what
            // braiding cannot tolerate — almost no gradient, a wet climate, fine cohesive load and soft banks —
            // so the two gates exclude each other by construction rather than by a rule.
            anastomosis[r]=(float)((1-Noise.smooth(Noise.clamp(slope/.0016,0,1)))*Noise.smooth(Noise.clamp((moisture[i]-.58)/.2,0,1))
                    *(1-Noise.smooth(Noise.clamp((hard-.35)/.3,0,1)))*Noise.smooth(Noise.clamp((acc-30)/60,0,1))*(1-braid));
            // Free meandering needs an erodible floodplain — low gradient, soft rock, real discharge — which is
            // what this term measures.
            double alluvial=(1-Noise.smooth(Noise.clamp(slope/.012,0,1)))*Noise.clamp((.72-hard)/.5,0,1)
                    *Noise.smooth(Noise.clamp((acc-5)/40,0,1))*(1-braid);
            alluvialBy[r]=(float)alluvial;hardnessBy[i]=(float)hard;
            double guide=Math.min(grid.config.cellWidth()*.16,2+Math.sqrt(acc)*1.2);
            // One application of the gate, not two. Multiplying a guide-scaled amplitude by `alluvial` and
            // then capping it applied the gate twice, so even favourable floodplain conditions produced a
            // small swing and the confined floor below decided almost every reach — which erased the
            // difference between a bedrock channel and a lowland river. Discharge is already inside
            // `alluvial`, so a headwater creek cannot reach the cap this way.
            double a=grid.config.cellWidth()*MEANDER_CAP*Noise.smooth(alluvial);
            // A CONFINED channel is not straight either. It inherits the curve of the valley it occupies and
            // follows joints and faults through bedrock, at a smaller amplitude than a free meander. Without
            // this floor every mountain reach was traced as a ruler-straight chord between cell centres,
            // because BOTH alluvial gates vanish there: steep grade kills the first, and every mountain
            // province — craton .88, metamorphic .94, volcanic .78 — sits above the .72 hardness gate, so
            // the product was identically zero across whole ranges. Bounded well inside MEANDER_CAP, which
            // is what the reach-scan completeness bound assumes.
            // A confined channel wanders across the floor of the VALLEY it occupies, and a valley's width is
            // set by the terrain rather than by the channel, so this scales with the cell and not with
            // discharge. Tying it to the channel-width guide made the wander too small to see.
            // Deliberately NOT scaled by (1-braid). Braiding suppresses single-thread meandering, which is why
            // the alluvial term above carries that factor — but a braided channel BELT still follows the valley
            // it occupies. Zeroing this for braided reaches drew them as rulers: 101 of the 121 remaining
            // dead-straight reaches on LARGE were braided, which is the defect visible in the regional maps.
            // The discharge ramp is deliberately short. A creek wanders across its valley floor as readily as
            // a river does — more so relative to its own width — so gating this on large accumulation left
            // every headwater stream with an amplitude below the snap-to-zero threshold and drew it as a
            // ruler. Reaching full strength by about eight units of flow matches where the valley envelope
            // itself reaches full strength.
            // Kept well under the alluvial term's own ceiling so it is a FLOOR and not a replacement: a
            // confined bedrock channel must still read as tighter than a lowland river free to swing across
            // its floodplain. Raised to parity, the two became indistinguishable and the planform lost the
            // very variation the channel model exists to produce.
            double confined=grid.config.cellWidth()*MEANDER_CAP*.32
                    *Noise.smooth(Noise.clamp((acc-1.5)/6,0,1));
            a=Math.max(a,confined);
            // Drop only sub-block swings. The old threshold scaled with `guide`, so a LARGER stream faced a
            // HIGHER bar and snapped to a dead-straight chord — an inversion that left 165 straight reaches
            // carrying real discharge on the small preset.
            amp[r]=(float)(a<1.5?0:a/grid.config.cellWidth());
            // Meander wavelength runs about eleven to fourteen channel widths in nature, and `guide` is a
            // width proxy. Packing more waves than that into a reach produced a sawtooth rather than a
            // meander, because the amplitude stayed while the wavelength collapsed.
            waves[r]=(byte)Math.clamp(Math.round(chord/(14*guide)),1,3);
            phase[r]=(float)(2*Math.PI*Noise.unit(seed^i*0x9E3779B97F4A7C15L));
            braidStrength[r]=(float)braid;
            // R171. A plateau stream is defined by what it is flowing ON: a low hydraulic gradient, high above
            // the sea. Rock hardness is deliberately NOT in it — that is the whole point. The free-meander term
            // above is gated on soft rock, and a plateau is usually hard rock, so on a craton top every gate
            // vanished and the confined floor drew the reach as a near-ruler. A river on a flat upland winds
            // across its own alluvial cover whatever is underneath it.
            gradient[i]=(float)slope;
            plateauField[i]=(float)(Noise.smooth(Noise.clamp((PLATEAU_GRADE-slope)/PLATEAU_GRADE,0,1))
                    *Noise.smooth(Noise.clamp((drainage.spill(i)-grid.config.seaLevel()-40)/70,0,1)));
        }
        // R171, the second half: an INCISED meander is a planform inherited from a surface the river no longer
        // flows on. The plateau character is therefore carried DOWNSTREAM, decaying by reach, and where a
        // carried plateau meets a steep gradient — at the rim — the reach both keeps its wandering planform and
        // cuts a gorge into it. Straightening a river out as it steepens, which is what the local slope gate
        // alone did, is exactly the defect: it produces a stream running dead down the fall line.
        //
        // Distance to the outlet is a topological order on a flow tree, so one pass in decreasing distance
        // visits every reach before the reach it feeds.
        int[] downstreamOrder=java.util.stream.IntStream.range(0,count).filter(i->offset[i]>=0).boxed()
                .sorted((a,b)->Integer.compare(drainage.distanceToOutlet(b),drainage.distanceToOutlet(a)))
                .mapToInt(Integer::intValue).toArray();
        float[] carried=new float[count];
        for(int i:downstreamOrder) {
            carried[i]=Math.max(carried[i],plateauField[i]);
            int to=drainage.downstream(i);
            if(to>=0&&offset[to]>=0) carried[to]=Math.max(carried[to],(float)(carried[i]*CARRY_DECAY));
        }
        for(int i:downstreamOrder) {
            // The rim is read AHEAD as well as underfoot, so the gorge opens before the lip rather than at it.
            double ahead=0;int walk=i;
            for(int k=0;k<RIM_LOOK;k++) {
                if(offset[walk]<0)break;
                ahead=Math.max(ahead,gradient[walk]*(1-.09*k));
                int to=drainage.downstream(walk);if(to<0)break;walk=to;
            }
            double steep=Noise.smooth(Noise.clamp((gradient[i]-PLATEAU_GRADE)/(RIM_GRADE-PLATEAU_GRADE),0,1));
            double approach=Noise.smooth(Noise.clamp((ahead-PLATEAU_GRADE)/(RIM_GRADE-PLATEAU_GRADE),0,1));
            entrench[i]=(float)(carried[i]*Math.max(steep,.7*approach));
            // The wandering planform: full on the plateau, KEPT through the entrenchment. Bounded under
            // MEANDER_CAP, which the reach-scan completeness bound assumes, and raise-only against the terms
            // above so no reach that already meandered freely is narrowed.
            double wind=Math.max(plateauField[i],carried[i]);
            double a=grid.config.cellWidth()*MEANDER_CAP*PLATEAU_SWING*wind
                    *Noise.smooth(Noise.clamp((drainage.accumulation(i)-1.5)/6,0,1));
            int r=offset[i]/(STEPS+1);
            if(a<1.5)continue;
            amp[r]=(float)Math.max(amp[r],a/grid.config.cellWidth());
            // Sinuosity is bend COUNT as much as bend size, and the swing itself is capped by MEANDER_CAP,
            // which the reach-scan completeness bound fixes. A winding stream is therefore given the tightest
            // wavelength nature actually uses — about eleven channel widths, the bottom of the eleven-to-
            // fourteen band the term below is built on — rather than the fourteen a straighter reach gets.
            // Below eleven the amplitude stops fitting the wavelength and the curve reads as a sawtooth.
            double guide=Math.min(grid.config.cellWidth()*.16,2+Math.sqrt(drainage.accumulation(i))*1.2);
            waves[r]=(byte)Math.max(waves[r],Math.clamp(Math.round(reachMeters[i]/(11*guide)),1,3));
        }
        int[] waterLake=new int[water.length];Arrays.fill(waterLake,-1);
        var lakeExits=new ArrayList<List<Integer>>();for(int i=0;i<lakes.lakes().size();i++)lakeExits.add(new ArrayList<>());
        for(int i=0;i<count;i++) nodeGrade[i]=lakes.grade(i);
        // Curve tracing, meander phase selection and the regional-surface samples along every reach are pure
        // functions of position writing into slots owned by that reach alone, so they run in parallel and the
        // result is identical to sequential order. Only the lake and grade reduction below depends on
        // visitation order, and that stays sequential. This split is the fix for a real regression: profiling
        // put 37.6 of 41.5 seconds of VERY_LARGE construction in this one loop, where 79,543 reaches times 182
        // grade samples is 14.5 million regional-surface evaluations, each of which is a couple of dozen noise
        // lookups. Nothing here mutates shared state, so determinism is unaffected.
        int[] activeReaches=java.util.stream.IntStream.range(0,count).filter(i->offset[i]>=0).toArray();
        float[] gradeHeight=new float[water.length],shoulder=new float[active];
        double shoulderReach=Math.min(640,grid.config.cellWidth()*.85)*.5/grid.config.cellWidth();
        boolean[] fedByChannel=new boolean[count];
        for(int i:activeReaches) fedByChannel[drainage.downstream(i)]=true;
        java.util.Arrays.stream(activeReaches).parallel().forEach(i->{
            int to=drainage.downstream(i),base=offset[i];
            // The far end is placed the short way round, so a reach crossing a WRAPPED seam is traced as the
            // one-cell step it is rather than a line back across the whole planet.
            double ax=grid.x(i),az=grid.z(i),bx=ax+step(grid,grid.x(i),grid.x(to)),bz=az+step(grid,grid.z(i),grid.z(to)),dx=bx-ax,dz=bz-az,length=Math.hypot(dx,dz);
            double[] a=tangent(i,drainage,upstream),b=tangent(to,drainage,upstream);
            if(a[0]*dx+a[1]*dz<length*.1) {a[0]=dx/length;a[1]=dz/length;}
            if(b[0]*dx+b[1]*dz<length*.1) {b[0]=dx/length;b[1]=dz/length;}
            // CONFLUENCE. A tributary comes in at its own heading. The river it runs into passes the node in its own direction, and
            // ending the tributary on that direction made its last third swing round to run ALONG the river's centreline, inside
            // the river's channel (and its rim, a block above the water, stand up as a spit pointing down the river); where two
            // inflows met, two parallel channels ran side by side with a strip of bank between them. The main stem keeps the
            // river's direction; a non-major inflow ends on its own chord.
            if(trunk[2*i]>=0) {b[0]=dx/length;b[1]=dz/length;}
            // R240, second pass: a head rises back up its own cell towards the ground that feeds it, so a stream on a
            // coarse grid begins up the flank rather than at the cell's centre, a third of a kilometre lower on
            // VERY_LARGE. Inside its own cell, so the reach-scan completeness bound is unchanged.
            if(!fedByChannel[i]) {double[] s=terrain.headStart(i,ax,az,a[0],a[1]);ax=s[0];az=s[1];dx=bx-ax;dz=bz-az;length=Math.hypot(dx,dz);}
            double cx=ax+a[0]*length*.3,cz=az+a[1]*length*.3,ex=bx-b[0]*length*.3,ez=bz-b[1]*length*.3;
            for(int j=0;j<=STEPS;j++) {
                double t=(double)j/STEPS,r=1-t;
                double px=r*r*r*ax+3*r*r*t*cx+3*r*t*t*ex+t*t*t*bx;
                double pz=r*r*r*az+3*r*r*t*cz+3*r*t*t*ez+t*t*t*bz;
                x[base+j]=(float)px;z[base+j]=(float)pz;
            }
            // Segment lengths are settled here, before anything reads the curve: choosePhase and gradePoint
            // below are the first callers. The subtraction is left in FLOAT, as every call site wrote it, so
            // the argument Math.hypot sees is the same bit pattern it saw before.
            for(int j=0;j<STEPS;j++) segLength[base+j]=Math.hypot(x[base+j+1]-x[base+j],z[base+j+1]-z[base+j]);
            int reach=base/(STEPS+1);
            choosePhase(reach,base,i,terrain);
            int waterBase=reach*(gradeSteps+1);
            for(int j=0;j<=gradeSteps;j++) {
                var point=gradePoint(base,reach,j);
                gradeHeight[waterBase+j]=(float)terrain(terrain,grid.face(i),point[0],point[1]);
            }
            // The valley walls either side of the midpoint, half an envelope radius out. The LOWER of the two is
            // what a canyon can be cut into: one high wall over an open plain is a bluff, not a gorge.
            //
            // Read at the UNDISPLACED midpoint of the traced curve, not at the meander-displaced channel
            // position. A valley's walls do not move when the channel swings within it, and sampling from the
            // swung position coupled every width, depth and canyon term to the meander amplitude through
            // `confine`: raising the plateau swing alone widened hard-rock reaches enough to put the
            // depth-to-width contrast between hard and soft rock under its bar (measured .1277 against a
            // .1317 requirement, on a quantity the swing has no business touching).
            double mx=x[base+STEPS/2],mz=z[base+STEPS/2];
            double nx=-dz/length,nz=dx/length;
            shoulder[reach]=(float)Math.min(terrain(terrain,grid.face(i),mx+nx*shoulderReach,mz+nz*shoulderReach),
                    terrain(terrain,grid.face(i),mx-nx*shoulderReach,mz-nz*shoulderReach));
        });
        for(int i=0;i<count;i++) if(offset[i]>=0) {
            int to=drainage.downstream(i),base=offset[i];
            int reach=base/(STEPS+1);
            // Put the channel in the lowest ground it can reach without leaving its own displacement budget.
            // The traced curve follows the coarse drainage graph, but that graph is built on a height field
            // carrying only `resolved` of the regional displacement — about 40% at LARGE and none at all at
            // the largest preset — so the fold ridges the sampler later draws are partly invisible to routing,
            // and a centreline whose meander phase came from a hash crosses them instead of following the
            // valley between them. Choosing the phase against the real regional surface costs a fixed handful
            // of evaluations per reach at construction, leaves the sampler's hot path untouched, and cannot
            // move the centreline past MEANDER_CAP, so the reach-scan completeness bound is unchanged.
            int waterBase=reach*(gradeSteps+1);double minimum=nodeGrade[to];int previousLake=-1;
            for(int j=0;j<=gradeSteps;j++) {
                var point=gradePoint(base,reach,j);
                double px=point[0],pz=point[1];
                // Evaluated in the parallel pass above; re-deriving it here is what made construction slow.
                double h=gradeHeight[waterBase+j];
                int lake=j==0?lakes.lake(i):j==gradeSteps?lakes.lake(to):lakes.lakeAt(grid,grid.face(i),px,pz,h);
                // The cap is the raw fine ground, one block down, and deliberately NOT floored on anything coarser.
                //
                // Two floors were tried against sea-level water standing far inland and both are gone. Drainage's
                // priority-flooded `spill` looked like the surface a river fills a hollow to, but away from a coarse
                // depression it is only the coarse cell's height, which can stand twenty metres off this ground:
                // on seed 90210 MEDIUM, reach 119029, it held water at Y72 over fine ground falling from 67 m to
                // 53 m. Its apparent gain on LARGE (1886 far sea-level reaches to 1043) was that same suspension
                // over ground the geometry probe exempts. Filling only genuine dips from the reach's own profile,
                // lips on both sides within four steps and never more than three metres deep, recovered 7 of 1886.
                // Traced on seed 847 LARGE, the 185 far-inland nodes at sea level have 14 ORIGINS, thirteen of them on
                // fine ground at 63.8 to 64.9 m, and the other 171 inherit it because water does not rise downstream.
                // Rendered, those origins lie in narrow valleys cut into hills more than 27 m up, whose floors run
                // 18 to 27 km to the coast at a median 64.5 to 65.7 m and undulate: pockets within two metres of the
                // sea strung between rises of two to four. The lowest pocket sets the level for everything below it,
                // and a channel a block under a 64.8 m floor IS at sea level. What would lift it is a valley floor
                // that descends, which is the regional terrain's to give, not this cap's to invent.
                double cap=lake>=0?lakes.lakes().get(lake).level():Math.floor(h)-1;
                waterLake[waterBase+j]=lake;
                if(lake>=0&&lake!=previousLake)lakeExits.get(lake).add(to);previousLake=lake;
                water[waterBase+j]=(float)Math.max(grid.config.seaLevel(),cap);minimum=Math.min(minimum,water[waterBase+j]);
            }
            // R240, second pass: a head's node belongs to its own reach alone, so it starts at the ground where the head
            // begins rather than under the coarse cell's spill. Capped by the spill, a head placed on a massif's flank
            // was cut down to the coarse height and its stream began at the bottom of a notch.
            nodeGrade[i]=!fedByChannel[i]&&lakes.lake(i)<0?water[waterBase]:Math.min(nodeGrade[i],water[waterBase]);
            nodeGrade[to]=(float)minimum;
        }
        // Minimum propagation solves downstream inequalities and common lake planes together.
        // Lake equality introduces cycles, so a priority queue replaces assumptions about coarse visitation order.
        var members=new ArrayList<List<Integer>>();for(int i=0;i<lakes.lakes().size();i++) members.add(new ArrayList<>());
        for(int i=0;i<count;i++) if(lakes.lake(i)>=0) members.get(lakes.lake(i)).add(i);
        boolean[] settledLake=new boolean[members.size()];float[] lakeGrades=new float[members.size()];
        var queue=new PriorityQueue<Node>(Comparator.comparingInt(Node::grade).thenComparingInt(Node::cell));
        for(int i=0;i<count;i++) queue.add(new Node(i,(int)nodeGrade[i]));
        while(!queue.isEmpty()) {
            Node node=queue.remove();int i=node.cell;if(node.grade!=nodeGrade[i]) continue;
            int lake=lakes.lake(i);
            if(lake>=0&&!settledLake[lake]) {
                settledLake[lake]=true;
                lakeGrades[lake]=node.grade;
                for(int member:members.get(lake)) if(nodeGrade[member]>node.grade) {nodeGrade[member]=node.grade;queue.add(new Node(member,node.grade));}
                for(int exit:lakeExits.get(lake)) if(nodeGrade[exit]>node.grade) {nodeGrade[exit]=node.grade;queue.add(new Node(exit,node.grade));}
            }
            int to=drainage.downstream(i);
            if(to>=0&&nodeGrade[to]>node.grade) {nodeGrade[to]=node.grade;queue.add(new Node(to,node.grade));}
        }
        // Reaches are filled UPSTREAM FIRST, and each one starts no higher than its upstream reaches ended.
        //
        // Within a reach the surface is a running minimum, so a low terrain cap part way along pulls the water
        // down; without inheritance the next reach restarted from its own node grade, which could be higher, and
        // the river stepped UP a block at the junction — measured on seed 847 at 3744,-2208, where the upstream
        // reach ended at 99 and the downstream reach began at 100. Water flowing uphill across a cell boundary is
        // what a player sees as a river that breaks off or a floating step, so the inherited level is carried
        // across every junction. Distance to the outlet is a topological order on a flow tree: every cell drains
        // to one downstream cell, so ordering by decreasing distance visits a reach before the reach it feeds.
        for(int i=0;i<count;i++) if(offset[i]>=0) {
            var reason=cause(i,drainage.downstream(i),drainage,geology,temperature,uplift,age,boundary);
            lipCause[i]=(byte)(reason==null?0:reason.ordinal()+1);
        }
        // Thin the knickpoints to one per neighbourhood BEFORE any of them is shaped, and let the thinning
        // CLEAR the cause on the losers so the fall selection never sees them either.
        //
        // Shaping every caused lip and letting the selection thin the result afterwards left the losers behind
        // as bare bed steps: the reach keeps the concentrated fall the solver built into it but gets no sheet,
        // no plunge pool and no escarpment. Measured at 79 m on LARGE and 73 m on MEDIUM, on craton and volcanic
        // rock carrying real discharge — shaped lips, not natural terrain. Running the same radius twice was not
        // enough on its own, because this pass bins a reach at its MIDPOINT and the selection bins it at the
        // fall's own parameter, which on a long reach is most of a thinning radius away, so the two could keep
        // different sets. One thinning, one set: what survives here is exactly what can become a fall, and
        // because the survivors are already a radius apart the selection's own thinning is then a no-op on them.
        double lipSpacing=fallSpacing();
        var lipBins=new HashMap<Long,List<double[]>>();
        int[] lipOrder=java.util.stream.IntStream.range(0,count)
                .filter(i->offset[i]>=0&&lipCause[i]!=0&&drainage.accumulation(i)>=FALL_FLOW).boxed()
                .sorted((a,b)->Double.compare(
                        (nodeGrade[b]-nodeGrade[drainage.downstream(b)])*Math.log1p(drainage.accumulation(b)),
                        (nodeGrade[a]-nodeGrade[drainage.downstream(a)])*Math.log1p(drainage.accumulation(a))))
                .mapToInt(Integer::intValue).toArray();
        var keptLip=new boolean[count];
        for(int i:lipOrder) {
            int base=offset[i],face=grid.face(i);
            double px=x[base+STEPS/2],pz=z[base+STEPS/2];
            if(crowded(lipBins,face,px,pz,lipSpacing))continue;
            keptLip[i]=true;
            lipBins.computeIfAbsent(bin(face,(int)Math.floor(px*grid.config.cellWidth()/lipSpacing),
                    (int)Math.floor(pz*grid.config.cellWidth()/lipSpacing)),k->new ArrayList<>()).add(new double[]{px,pz});
        }
        for(int i=0;i<count;i++) if(lipCause[i]!=0&&!keptLip[i]) lipCause[i]=0;
        float[] inherited=new float[count];Arrays.fill(inherited,Float.MAX_VALUE);
        // R241: the grade step each shaped knickpoint drops at, and by how much, so the graded-descent pass below
        // leaves the lip standing for the fall selection to find rather than grading it away.
        int[] lipStep=new int[count];float[] lipDrop=new float[count];Arrays.fill(lipStep,-1);
        int[] byDistance=java.util.stream.IntStream.range(0,count).filter(i->offset[i]>=0).boxed()
                .sorted((a,b)->Integer.compare(drainage.distanceToOutlet(b),drainage.distanceToOutlet(a)))
                .mapToInt(Integer::intValue).toArray();
        for(int i:byDistance) {
            int to=drainage.downstream(i),base=offset[i]/(STEPS+1)*(gradeSteps+1);
            double level=Math.min(nodeGrade[i],inherited[i]);
            // R185. A waterfall is a fall CONCENTRATED at a lip, and until now the model could only inherit one
            // from a cliff in the coarse height: inside a reach the target profile was a straight line between
            // the two node grades, clipped to the terrain. Algorithm 38's fluvial erosion pass grades exactly
            // the profile a knickpoint needs to be un-graded, and it removed them. Measured on seed 847: the
            // tallest single step the hydraulic grade takes anywhere off a fall reach fell to 17 m on SMALL and
            // 15 m on MEDIUM, with a 99th percentile of three to four metres, and the tallest fall on MEDIUM was
            // 30 m against 370 m of relief available. Reach falls of fifty and sixty metres were still there —
            // they had simply become planar thirty-degree slopes.
            //
            // So the knickpoint is BUILT where the physics already says one is, rather than waited for. On a
            // reach whose lip has a cause — resistant rock, a fault scarp, a hanging valley, a volcanic dam, a
            // glacial step or a plateau rim — the reach's own fall is redistributed: graded to the lip above it,
            // dropped at the lip, graded to the outlet below it. Both node grades are untouched, so nothing
            // propagates outside the reach, the surface is non-increasing by construction, and the whole profile
            // still passes through the running minimum against the terrain, so it can never stand above ground.
            // Where the terrain will not support the raised bench the minimum clips it and the reach keeps the
            // profile it had, which is the old behaviour rather than a new failure.
            // Shaped under exactly the bars the fall selector opens with. A knickpoint the selector will never
            // look at is a step in the bed with no sheet, no plunge pool and no escarpment behind it, and the
            // first version of this left them on low-flow reaches: the measured supply of un-selected bed steps
            // reached 79 m on LARGE. What survives is the reach the selector thins away in favour of a better
            // fall nearby, which is a second cascade in the same gorge rather than a bare cliff.
            int lip=-1;double lipTop=0,lipBottom=0;
            if(keptLip[i]&&nodeGrade[i]-nodeGrade[to]>=FALL_NODE_DROP
                    &&nodeGrade[i]>grid.config.seaLevel()+2+MIN_DROP) {
                // The lip sits where the ground itself already falls fastest, so the step lands on real terrain
                // rather than at an arbitrary parameter. Kept clear of both ends: a lip at the very start or end
                // of a reach has no bench above it or no pool below it.
                double steepest=-1;boolean lake=false;
                for(int j=1;j<=gradeSteps;j++) {
                    if(waterLake[base+j]>=0)lake=true;
                    if(j<2||j>gradeSteps-2)continue;
                    double step=water[base+j-1]-water[base+j];
                    if(step>steepest) {steepest=step;lip=j;}
                }
                // A lake reach keeps its level plane; concentrating a fall inside one is meaningless.
                if(lake)lip=-1;
                else {
                    double fall=nodeGrade[i]-nodeGrade[to];
                    // How much of the reach's fall the lip holds. Varied per reach so a hundred escarpments are
                    // not a hundred identical steps (R168); bounded so a lip never takes the whole fall and
                    // leaves two dead-flat halves either side of it.
                    double share=Noise.clamp(KNICK_SHARE*(.75+.5*Noise.unit(seed^i*0x5F1CE9A73BD1L)),.35,.85);
                    double drop=fall*share,above=(fall-drop)*((double)lip/gradeSteps);
                    lipTop=nodeGrade[i]-above;lipBottom=lipTop-drop;
                    if(drop<MIN_DROP||lipBottom<=grid.config.seaLevel()+2)lip=-1;
                }
            }
            if(lip>=0) {lipStep[i]=lip;lipDrop[i]=(float)(lipTop-lipBottom);}
            for(int j=0;j<=gradeSteps;j++) {
                int lake=waterLake[base+j];if(lake>=0)water[base+j]=Math.min(water[base+j],lakeGrades[lake]);
                double target=lip<0?Noise.lerp(nodeGrade[i],nodeGrade[to],(double)j/gradeSteps)
                        :j<lip?Noise.lerp(nodeGrade[i],lipTop,(double)j/lip)
                        :j==lip?lipTop
                        :Noise.lerp(lipBottom,nodeGrade[to],(double)(j-lip-1)/Math.max(1,gradeSteps-lip-1));
                level=Math.min(level,Math.min(water[base+j],target));
                // STORED as whole blocks, because that is what the surface actually is: the sampler draws water
                // in block steps and floors this value. Floored per sample instead, a junction where the
                // continuous grade crosses an integer turned a float wobble into a whole block of rise — 99.9996
                // upstream against 100.0 downstream at 3744,-2208 on seed 847 printed as a river running uphill.
                // Quantising here, and carrying the quantised level across the junction, makes the surface a
                // non-increasing step function by construction rather than by luck.
                water[base+j]=(float)Math.floor(level);
            }
            if(to>=0) inherited[to]=(float)Math.min(inherited[to],Math.floor(level));
        }
        // Hydraulic geometry is settled once per reach; sampleFace only reads it. Grades and waterfall
        // selection never depend on width, so the fall population is independent of the channel spectrum.
        float[] nodeSum=new float[4*count];byte[] nodeCount=new byte[count];
        for(int i=0;i<count;i++) if(offset[i]>=0) {
            int to=drainage.downstream(i),r=offset[i]/(STEPS+1);
            double acc=drainage.accumulation(i),hard=geology.province(i).hardness,length=reachMeters[i];
            double slope=Noise.smooth(Noise.clamp((nodeGrade[i]-nodeGrade[to])/Math.max(8,length)/.045,0,1));
            double load=load(drainage,i);
            // Confinement is MEASURED: how far the valley walls either side stand above the water. Uplift was the
            // stand-in, and it called a river crossing an old uplifted plateau confined even where its floor was
            // kilometres wide. Uplift is kept as a minor term because young ranges have narrow floors the
            // half-radius shoulder sample can straddle.
            double relief=shoulder[r]-(nodeGrade[i]+nodeGrade[to])*.5;
            double confine=Math.max(Noise.clamp(relief/90,0,1),.6*Noise.clamp(uplift[i]/70,0,1));
            double arid=Noise.smooth(Noise.clamp((.38-moisture[i])/.26,0,1));
            // Bed grain from what the reach can move and what the rock yields: hard rock and stream power leave
            // cobbles and gravel, soft rock under a gentle grade leaves sand, silt and clay.
            double coarse=Noise.clamp(.45*hard+.55*slope,0,1);
            // Downstream hydraulic geometry w~Q^.54, modulated by rock, gradient, load, confinement, climate and a
            // per-reach draw. An arid wash is wider for its discharge than a humid channel because its banks carry
            // no roots and its floods are flashy.
            double character=(1.30-.62*hard)*(1.30-.55*slope)*(1+.30*load)*(1-.25*confine)*(1+.25*arid)*(.82+.36*Noise.unit(seed^i*8117L));
            // The width the river's discharge ASKS for, before the scan-completeness cap. Kept separately because
            // that cap is a bound on how far a reach may reach sideways for the sampler's scan to stay complete —
            // an engine limit on PLANFORM, not a fact about the river — and the depth below is derived from width.
            double hydraulicWidth=2.4+1.15*Math.pow(acc,.54)*character;
            chWidth[i]=(float)Noise.clamp(hydraulicWidth,2.4,grid.config.cellWidth()*WIDE_CAP);characterBy[i]=(float)character;
            // Bedrock confinement gives a deep narrow box; open alluvium spreads into a wide shallow sheet. Gravel
            // banks have no cohesion and slump into a wide shallow bed, fine cohesive load holds steep banks and
            // narrows the section, and arid washes spread shallow.
            double aspect=(4.5+24*(1-hard)*(1-.5*confine))*(1+.45*coarse)*(1-.3*(1-coarse)*load)*(1+.8*arid);
            // Depth follows the HYDRAULIC width, not the capped one. Derived from the capped width, depth saturated
            // wherever width did: on SMALL, where the cap is 33 m, 116 reaches sat at it carrying discharge up to
            // 1,289 and none was deeper than 4.78 m, while LARGE rivers carrying three times that were 11 m deep
            // under a cap five times wider. A trunk river is deep because of the water it carries, whatever the
            // engine lets it spread to, and the depth spectrum on SMALL stood at 1.74 to 3.34 m, a creek and a
            // trunk within two metres of each other. Width stays capped; only its saturation stops reaching depth.
            chDepth[i]=(float)Noise.clamp((1.15+hydraulicWidth/aspect)*(1+.9*hard*slope),1.2,22);
            // A floodplain is built over time by a network that has matured around it: at equal width a
            // higher-order trunk has had more confluences deliver overbank load than a long single stream.
            double maturity=Noise.clamp(.7+.1*drainage.order(i),.8,1.15);
            chFlood[i]=(float)Math.min(1,(1-slope)*Noise.clamp(.25+.75*load+.5*(1-hard),0,1)*Noise.clamp((chWidth[i]-6)/18,0,1)*maturity*(1-.35*confine));
            coarseness[i]=(float)coarse;
            // Canyons are cut where a river holds its grade through hard, high-standing rock that weathers too
            // slowly to lay the walls back; dry climates keep them steep. A slot is the small-stream end of the
            // same process in arid hard rock, where flash floods deepen a crack faster than anything widens it.
            double canyon=Noise.smooth(Noise.clamp((hard-.45)/.3,0,1))*Noise.smooth(Noise.clamp((relief-15)/50,0,1))
                    *(1-chFlood[i])*(.6+.4*arid);
            // R171: an entrenched plateau stream cuts a gorge whatever the rock, because the lever is the fall
            // to the new base level rather than the strength of the wall. Raise-only against the rock term.
            canyon=Math.max(canyon,entrench[i]*(1-chFlood[i]));
            double slot=canyon*Noise.smooth(Noise.clamp((.45-moisture[i])/.25,0,1))*(1-Noise.smooth(Noise.clamp((acc-8)/28,0,1)));
            // Terraces are abandoned floodplains: a reach that built one and then incised below it. So they need a
            // floodplain-building reach AND walls standing above it, and not every such valley keeps them.
            double terrace=Noise.smooth(Noise.clamp((chFlood[i]-.12)/.3,0,1))*Noise.smooth(Noise.clamp((relief-6)/24,0,1))
                    *Noise.smooth(Noise.clamp((Noise.unit(seed^i*0x7E77ACEL)-.3)/.2,0,1));
            double tread=3+4*Noise.unit(seed^i*0x3D1C5L);
            for(int node:new int[]{i,to}) {
                nodeSum[4*node]+=(float)canyon;nodeSum[4*node+1]+=(float)slot;nodeSum[4*node+2]+=(float)terrace;nodeSum[4*node+3]+=(float)tread;
                nodeCount[node]=(byte)Math.min(127,nodeCount[node]+1);
            }
        }
        // A channel must not appear out of dry ground at full size. A head is a reach nothing traced flows
        // into, and measured on seed 847 more than half of them — 251 of 446 on SMALL, 1789 of 4244 on LARGE —
        // opened with two metres or more of standing water one channel width from ground with none, which is
        // exactly the "rivers abruptly end" the player reports when walking upstream. The section is therefore
        // faded in over the reach's first stretch, so a stream emerges as a sub-block trickle and widens and
        // deepens into a channel. The fade is a length in METRES, not a fraction of the reach, so the same
        // stream head looks the same on every preset; it is bounded well inside the reach so the taper is
        // finished long before the first confluence, and a fall reach keeps its exact geometry.
        for(int i=0;i<count;i++) {
            if(offset[i]<0)continue;
            boolean fed=false;
            for(int dz=-1;dz<=1&&!fed;dz++)for(int dx=-1;dx<=1;dx++) {
                int n=grid.neighbor(i,dx,dz);
                if(n!=i&&drainage.downstream(n)==i&&offset[n]>=0) {fed=true;break;}
            }
            if(!fed) headRun[i]=(float)Math.min(reachMeters[i]*.8,Math.max(40,6*chWidth[i]));
        }
        // RR-7 ramp: settled HERE, before anything below reads channelWidth (the grade solver and the falls do), from the same head test as headRun.
        if(headwaters) settleHeadLaw(drainage);
        for(int i=0;i<count;i++) if(offset[i]>=0) {
            int to=drainage.downstream(i),r=offset[i]/(STEPS+1);
            downstreamWidth[i]=to>=0&&offset[to]>=0?chWidth[to]:0;
            // Bars and cut banks need a bend the channel can actually go round. The tightest radius of the
            // two-harmonic centreline is 1/(A k^2 (1+.38*2.3^2)/1.38); where that radius falls inside the channel
            // the curve folds over itself within the wetted section, the projection parameter jumps across the
            // fold, and any section keyed to the bend jumps with it — measured as a 4 m step across a single
            // quarter-metre of bed. So the asymmetry fades out until the bend radius clears the channel.
            double k=2*Math.PI*Math.max(1,waves[r])/Math.max(1,reachMeters[i]);
            double tightest=amp[r]*grid.config.cellWidth()*k*k*(1+.38*2.3*2.3)/1.38;
            double halfWidth=chWidth[i]*(1+.9*braidStrength[r]),bendRadius=tightest>0?1/tightest:Double.POSITIVE_INFINITY;
            sectionGate[r]=(float)(Noise.smooth(Noise.clamp((amp[r]*grid.config.cellWidth()/Math.max(2.4,chWidth[i])-.4)/1.2,0,1))
                    *Noise.smooth(Noise.clamp(bendRadius/halfWidth-1.2,0,1)));
            for(int end=0;end<2;end++) {
                int node=end==0?i:to;float n=Math.max(1,nodeCount[node]);
                canyonEnds[2*r+end]=nodeSum[4*node]/n;slotEnds[2*r+end]=nodeSum[4*node+1]/n;
                terraceEnds[2*r+end]=nodeSum[4*node+2]/n;treadEnds[2*r+end]=nodeSum[4*node+3]/n;
            }
        }
        classifySources(drainage,lakes,geology,temperature,moisture,upstream);
        // R407, R415-R417: every reach's valley character, settled before the grade solver below first reads a valley.
        int[] reachOf=new int[count];
        for(int i=0;i<count;i++) reachOf[i]=offset[i]<0?-1:offset[i]/(STEPS+1);
        float[] relief=new float[active];
        for(int i=0;i<count;i++) if(offset[i]>=0) relief[reachOf[i]]=(float)(shoulder[reachOf[i]]-(nodeGrade[i]+nodeGrade[drainage.downstream(i)])*.5);
        reliefBy=relief.clone();
        form=new ValleyForm(seed,grid,drainage,geology,moisture,uplift,this,reachOf,relief,upstream,fedByChannel,valleyRadius(),
                Math.min(WIDE_VALLEY_CAP,WIDE_VALLEY*grid.config.cellWidth()));
        // Stamp on the braided envelope, not the bare width: braiding is what pushes a reach past the 5x5 bound.
        // Falls are not built yet, so braidStrength is read directly; over-stamping only widens a scan, never breaks it.
        for(int i=0;i<count;i++) if(offset[i]>=0
                &&Math.max(chWidth[i],downstreamWidth[i])*spread(offset[i]/(STEPS+1),braidStrength[offset[i]/(STEPS+1)])>grid.config.cellWidth()*NEAR_CAP)
            stampWide(i);
        Runnable settle=gradeDescent(drainage,lakes,lakeGrades,gradeHeight,waterLake,lipStep,lipDrop);
        waterfalls=buildWaterfalls(seed,drainage,geology,waterLake,temperature,uplift,age,boundary);
        form.markFalls(grid,drainage,reachOf,this);
        settle.run();
        // A head that carries a fall keeps the fade, but it has to be FINISHED before the lip: every plunge,
        // gorge, sheet and spray formula is written against the reach's full section, and the loosened selection
        // bars put falls on plenty of headwater reaches. Cut to just over half the run down to the first tier,
        // and dropped entirely where that leaves no room to fade in at all.
        for(var fall:waterfalls) {
            double toLip=.55*fall.tiers().getFirst().parameter()*reachMeters[fall.from()];
            headRun[fall.from()]=(float)(toLip<2?0:Math.min(headRun[fall.from()],toLip));
        }
        if(headwaters) cutHeadRampAtLips(); // RR-7 ramp
        rapids=buildRapids(seed,drainage,geology,waterLake);
        // Escarpment and gorge support reach up to 96 m, which exceeds the radius-2 bound on small cells, so
        // fall neighbourhoods join the widened scan regardless of channel width.
        for(var fall:waterfalls)
            for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++)
                wideScan[grid.index(grid.face(fall.from()),grid.x(fall.from())+dx,grid.z(fall.from())+dz)]=true;
        // R242. A fall's held valley governs its own reach and the one it flows into, whose valley would otherwise cut
        // under the lip from below; the taller fall wins where two reaches above feed one.
        fallLink=new int[count];Arrays.fill(fallLink,-1);nearFall=new boolean[count];
        for(var fall:waterfalls) {
            int f=fall.from(),to=drainage.downstream(f);fallLink[f]=f;
            if(to>=0&&offset[to]>=0&&fallByCell[to]==null&&(fallLink[to]<0||fallByCell[fallLink[to]].drop()<fall.drop())) fallLink[to]=f;
            for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++) nearFall[grid.index(grid.face(f),grid.x(f)+dx,grid.z(f)+dz)]=true;
        }
    }
    /** R241: the steepest the water surface may rise, in blocks per metre of reach, walking upstream from where a
     *  channel meets the water below it, anywhere but at a shaped knickpoint. The rise is taken in whole blocks per
     *  grade sample, and samples lie 5.3 to 8 m apart, so a reach running along the grid rises one block per sample
     *  and a diagonal one two: a one block lip every four to five blocks along the flow. At .4 or .5 the straight
     *  reaches take two as well, and the confluence census
     *  on seed 847 doubled — SMALL 44 to 116 wall columns, CUBE 518 to 1037 and its worst wall 3 to 5 blocks —
     *  because where a channel bends or two cores overlap the surface is read at parameters that crowd together. */
    static final double DESCENT=.3;
    /** Metres past a settled fall's gorge run kept as the selection wrote them, beyond the pool and gorge themselves. */
    static final double FALL_KEEP_METRES=40;
    /** Blocks of slack past two channels' summed core widths inside which two reaches count as one body of water
     *  and their surfaces must agree to the block. Two metres: past their cores the sampler blends the two. */
    static final double OVERLAP=2;
    /** The steepest a surface may fall below water held in place (a lake's level, a settled fall's pool), in blocks
     *  per metre. It is a limit on how far the sweep may CUT under held water in one grade sample, not a slope the
     *  reach takes: a lake outlet on a steep flank was cut 39 blocks under the lake it leaves one sample past the
     *  lake's keep, and stood as a wall twelve blocks high where it met its river (MEDIUM, X-17866 Z-15292). Read
     *  down from .75 it changes nothing (LARGE, seed 847, identical at .35); read further down to .15 the surface
     *  is held up over ground the cap has already cut away and the census worsens, 121 wall columns to 203. */
    static final double STEEP=.75;
    /** How near a connected lake's basin, in cells beyond the reach's own banks, a sample keeps the lake's level: the
     *  lake's footprint (LakeGraph.lakeAt, 1.15 cells) and a little more. Two cells covered a whole reach on MEDIUM
     *  and held the far end of an outlet twenty-two blocks over the confluence it runs into.*/
    static final double LAKE_KEEP=1.3;
    /** At most this many rounds of caps and descent. Each round moves about a third as many reaches as the one before
     *  (SMALL, seed 847: 1695, 589, 291, 139, 61, 28, 14, 6, 3, 1), so the tail is a handful of reaches. */
    static final int ROUNDS=24;
    /** R241. A tributary reaches its river at the river's level, and no channel's water stands higher than the
     *  ground a larger river has carved beside it.
     *
     *  The grade solver caps each reach's water one block under the REGIONAL surface along its own traced line.
     *  That is the ground before any valley is cut, and the sampler then cuts every reach's valley envelope into it
     *  and takes the lowest. So a tributary running down the side of a larger river's valley was graded against a
     *  hillside the larger river had already carved away: its surface stood up to twenty blocks over the carved
     *  ground beside it, and where its line entered the larger river's wetted core the two surfaces, one body of
     *  water, differed by the same twenty blocks. Measured on seed 847 SMALL at X1579 Z3119: a tributary graded
     *  at 89.7 inside the core of a braided river at 68, the shared surface standing at 80 over a bed at 78.5, a
     *  wall of water eight blocks high. Separately, a reach whose regional surface fell faster than a block per
     *  column carried that fall straight into its water, a staircase of two to twelve block steps.
     *
     *  Both are settled here, after the channel geometry is known and before the falls are chosen:
     *  <ul><li>each sample of a reach is capped one block under the valley floor every LARGER reach within the
     *  sampler's scan cuts there ({@link ValleyFloor#cut} over {@link #valley}, or for a waterfall reach
     *  {@link ValleyFloor#floor} over {@link #legacyEnvelope}: the sampler's own term), which is
     *  that river's water inside its core and its valley wall beyond;</li>
     *  <li>where a sample lies inside another reach's core, within {@link #OVERLAP} of the two summed core widths,
     *  the two are one body of water and this one is capped at that reach's surface exactly, whichever is larger:
     *  cut to the valley floor alone a tributary still ran a block or two over the river it was entering, because
     *  the floor is the BED and the surface stands on it. It reads every size because a tributary's last stretch as
     *  often runs beside a reach no bigger than itself. Seed 847: capping to the block rather than to a block above
     *  took MEDIUM from 31 joins with a wall to 26, CUBE from 107 to 93 and CUBE's one-block lips from 212k to 187k;
     *  and</li>
     *  <li>walking upstream from the reach's end, the surface may rise no faster than {@link #DESCENT}, except by
     *  the drop of a knickpoint the solver shaped, which the fall selection then turns into a waterfall.</li></ul>
     *  Both only lower water, and the reach's end is pinned to the start of the reach below, so the surface stays a
     *  non-increasing whole-block step function and every node's grade is still shared by all the reaches meeting
     *  there. Where the ground falls faster than the water may, the channel is cut into it: a tributary grades into
     *  its river through a ravine it has incised rather than down a staircase standing on the hillside. Lake samples
     *  keep their level. Reaches are visited largest first — a reach's accumulation always exceeds that of every
     *  reach feeding it — so each cap is read from grades that are already final, and the caps are re-read for
     *  reaches beside anything that moved until nothing does. */
    private Runnable gradeDescent(Drainage drainage,LakeGraph lakes,float[] lakeGrades,float[] gradeHeight,int[] waterLake,int[] lipStep,float[] lipDrop) {
        int count=grid.count;
        int[] distance=new int[count];
        for(int i=0;i<count;i++) if(offset[i]>=0) distance[i]=drainage.distanceToOutlet(i);
        int[] order=java.util.stream.IntStream.range(0,count).filter(i->offset[i]>=0).boxed()
                .sorted((a,b)->{
                    int c=Float.compare(drainage.accumulation(b),drainage.accumulation(a));
                    if(c==0) c=Integer.compare(distance[a],distance[b]);
                    return c!=0?c:Integer.compare(a,b);
                }).mapToInt(Integer::intValue).toArray();
        int[] rank=new int[count];Arrays.fill(rank,Integer.MAX_VALUE);
        for(int k=0;k<order.length;k++) rank[order[k]]=k;
        float[] cap=new float[water.length];Arrays.fill(cap,Float.POSITIVE_INFINITY);
        // The lowest this pass may take each sample: its own grade, or the level of a lake the reach runs through,
        // leaves or enters, wherever that lake's basin lies within the reach's valley and banks, whichever is
        // lower. A reach leaving a lake stood at the lake's level beside it; cut below it, its valley walls opened
        // the lake's shore and left the lake standing twenty blocks over the carved ground (seed 847 SMALL, X-7331
        // Z-2372). Only a lake the reach is connected to: holding a tributary at the level of an unrelated lake
        // three hundred metres off kept it nine blocks above the river it joins (MEDIUM, X23023 Z-18870).
        float[] keep=new float[water.length];long tk=System.nanoTime();
        java.util.Arrays.stream(order).parallel().forEach(r->{
            int base=offset[r],reach=base/(STEPS+1),waterBase=reach*(gradeSteps+1),face=grid.face(r),to=drainage.downstream(r);
            var connected=new java.util.TreeSet<Integer>();
            for(int j=0;j<=gradeSteps;j++) if(waterLake[waterBase+j]>=0) connected.add(waterLake[waterBase+j]);
            if(lakes.lake(r)>=0) connected.add(lakes.lake(r));
            if(to>=0&&lakes.lake(to)>=0) connected.add(lakes.lake(to));
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int n=grid.neighbor(r,dx,dz);
                if(n!=r&&drainage.downstream(n)==r&&lakes.lake(n)>=0) connected.add(lakes.lake(n));
            }
            double cells=LAKE_KEEP+2.5*chWidth[r]/grid.config.cellWidth();
            for(int j=0;j<=gradeSteps;j++) {
                double level=Double.NEGATIVE_INFINITY;
                if(!connected.isEmpty()) {
                    var point=gradePoint(base,reach,j);
                    for(int lake:connected) if(lakes.within(grid,face,point[0],point[1],cells,lake)) level=Math.max(level,lakeGrades[lake]);
                }
                keep[waterBase+j]=(float)Math.min(water[waterBase+j],level);
            }
        });
        if(Boolean.getBoolean("rwg.time")) System.out.printf("DESCENT keep %.2fs%n",(System.nanoTime()-tk)/1e9);
        boolean[] dirty=new boolean[count];
        for(int i:order) dirty[i]=true;
        rounds(drainage,order,rank,cap,keep,gradeHeight,waterLake,lipStep,lipDrop,dirty,false);
        // After the falls are chosen: every cap is current, so the first round only regrades, and the caps are
        // re-read beside whatever that moved.
        return ()->rounds(drainage,order,rank,cap,keep,gradeHeight,waterLake,lipStep,lipDrop,new boolean[count],true);
    }
    /** Caps re-read for the dirty reaches, a descent over all of them, and again beside anything that moved, until
     *  nothing does or {@link #ROUNDS} is reached. */
    private void rounds(Drainage drainage,int[] order,int[] rank,float[] cap,float[] keep,float[] gradeHeight,int[] waterLake,int[] lipStep,float[] lipDrop,boolean[] dirty,boolean settled) {
        int count=grid.count,sea=grid.config.seaLevel();
        boolean[] moved=new boolean[count];
        for(int round=0;round<ROUNDS;round++) {
            long t0=System.nanoTime();
            java.util.Arrays.stream(order).parallel().filter(r->dirty[r]).forEach(r->{
                int base=offset[r],reach=base/(STEPS+1),waterBase=reach*(gradeSteps+1),face=grid.face(r),to=drainage.downstream(r);
                for(int j=0;j<gradeSteps;j++) {
                    double h=gradeHeight[waterBase+j],limit=Double.POSITIVE_INFINITY;
                    var point=gradePoint(base,reach,j);double px=point[0],pz=point[1];
                    int cx=(int)Math.round(px),cz=(int)Math.round(pz);
                    int scan=wideScan(grid.index(face,cx,cz))?3:2;
                    double own=effectiveWidth(r,channelWidth(r,(double)j/gradeSteps,0,true,false));
                    for(int dz=-scan;dz<=scan;dz++) for(int dx=-scan;dx<=scan;dx++) {
                        int k=grid.index(face,cx+dx,cz+dz);
                        if(offset[k]<0||k==r||grid.face(k)!=face) continue;
                        // R407: not under the valley of the reach this one runs straight on into. That valley's round join
                        // behind its start lies in this reach's own valley, and a reach below a lake outlet, gentler than
                        // the outlet, capped the outlet's water down to its own floor a hundred metres upstream of the node:
                        // the outlet then fell a hundred metres in one grade step, a wall of water 46 blocks high (CUBE,
                        // X34818 Z-5648). A tributary is still capped by the river below the confluence, whose valley it
                        // runs down beside.
                        boolean larger=rank[k]<rank[r]&&h>sea&&!(k==to&&form.inflow[offset[k]/(STEPS+1)]==r);
                        // Beside a reach this one neither flows into nor is fed by, the overlap bound reads every size.
                        boolean touching=k!=to&&drainage.downstream(k)!=r;
                        if(!larger&&!touching) continue;
                        long projection=project(k,px,pz);
                        double metres=Math.sqrt(distanceSquared(projection))*grid.config.cellWidth();
                        double t=parameter(projection);
                        double width=effectiveWidth(k,channelWidth(k,t,metres,true,false));
                        if(touching&&metres<width+own+OVERLAP) limit=Math.min(limit,Math.floor(grade(k,t)));
                        if(!larger||metres>=valleyRadius(k)) continue;
                        // The sampler's own term, read the way the sampler reads it: a waterfall reach's legacy envelope
                        // under the legacy blend, every other reach's fitted valley graded by discharge.
                        double floor;
                        if(legacyValley(k)) {
                            double envelope=legacyEnvelope(k,px,pz,h,width,Double.NEGATIVE_INFINITY);
                            if(!Double.isFinite(envelope)) continue;
                            floor=ValleyFloor.floor(h,envelope,ValleyFloor.weight(drainage.accumulation(k),h,envelope),sea);
                        } else {
                            double surface=valley(k,px,pz,h,width);
                            if(!Double.isFinite(surface)) continue;
                            floor=ValleyFloor.cut(h,surface,ValleyFloor.weight(drainage.accumulation(k),h,surface));
                        }
                        limit=Math.min(limit,Math.floor(floor)-1);
                    }
                    cap[waterBase+j]=(float)limit;
                }
            });
            long tc=System.nanoTime();
            boolean any=descend(drainage,order,cap,keep,waterLake,lipStep,lipDrop,moved,settled);
            if(Boolean.getBoolean("rwg.time")) {int d=0,m=0;for(int i=0;i<count;i++){if(dirty[i])d++;if(moved[i])m++;}System.out.printf("DESCENT settled=%b round %d dirty %d moved %d caps %.2fs descend %.2fs%n",settled,round,d,m,(tc-t0)/1e9,(System.nanoTime()-tc)/1e9);}
            if(!any) break;
            // Only a reach beside something that moved can have a different cap next round.
            Arrays.fill(dirty,false);boolean again=false;
            for(int k:order) if(moved[k]) for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++) {
                int n=grid.neighbor(k,dx,dz);if(offset[n]>=0&&n!=k) {dirty[n]=true;again=true;}
            }
            if(!again) break;
        }
    }
    /** One pass of the graded descent over every reach, largest first: pin the reach's end to the start of the
     *  reach below, then walk upstream lowering each sample to its cap and to the rise the slope allows, never
     *  under a lake it keeps and never under the sample below it. Returns whether anything moved.
     *
     *  Before the falls are chosen a shaped knickpoint may keep its drop. Once they are chosen ({@code settled}),
     *  a fall reach is left exactly as the selection wrote it, bar its end, and a knickpoint the selection did not
     *  turn into a fall is graded like any other reach: left standing, it was a bare step with no sheet, pool or
     *  gorge, and where its reach met a river a wall of water up to twenty blocks high (CUBE, seed 847). */
    private boolean descend(Drainage drainage,int[] order,float[] cap,float[] keep,int[] waterLake,int[] lipStep,float[] lipDrop,boolean[] moved,boolean settled) {
        Arrays.fill(moved,false);boolean any=false;float[] bound=new float[gradeSteps],floorAbove=new float[gradeSteps+1],ceiling=new float[gradeSteps+1];
        for(int r:order) {
            int to=drainage.downstream(r),reach=offset[r]/(STEPS+1),base=reach*(gradeSteps+1);
            double stepLength=reachMeters[r]/gradeSteps;boolean change=false;
            if(to>=0&&offset[to]>=0&&water[base+gradeSteps]>nodeGrade[to]) {water[base+gradeSteps]=nodeGrade[to];change=true;}
            // A cap binds everything downstream of it too, because the surface does not rise again: a tributary that
            // crosses a larger river's valley floor and climbs out of it on the far side stays at that floor. Read as
            // the running minimum from the reach's head, or the sweep below stops at the first sample past the
            // crossing whose own cap is high and leaves the crossing standing four blocks over the floor (LARGE,
            // X-79978 Z94711, where two traced lines cross).
            float capped=Float.POSITIVE_INFINITY;
            for(int j=0;j<gradeSteps;j++) {capped=Math.min(capped,cap[base+j]);bound[j]=capped;}
            // R240, second pass: a settled fall reach keeps its lips and the pools below them exactly as selected, but
            // the run from there on to its end is graded like any other: frozen whole, a tributary with a cirque fall
            // near its head kept the water it held under that fall at 478 to within a grade step of a river at 451,
            // and stood it there as a wall 27 blocks high (LARGE, X26104 Z71506).
            // R241. And the keep never runs to the reach's end: on the small-celled presets a reach is 64 to 91 m
            // long and a fall's gorge run alone is 24 to 120, so the whole reach was frozen at the pool's level and
            // the entire remaining drop fell in the last grade interval, at the junction -- a tributary held at 118
            // against a river at 115 for eighty metres (CUBE, X12512 Z-2528), and one at 238 beside a river at 233
            // (CUBE, X-6752 Z12320). The keep is walked back until the sample it ends on can still grade down to the
            // water below at the rate {@link #DESCENT} allows, but never past the plunge pool and the stretch of
            // gorge whose ground {@link #heldLevel} still holds, which the fall's own sheet and pool are written
            // against.
            int keepTo=-1;
            if(settled&&fallByCell[r]!=null) {
                var fall=fallByCell[r];int lastTier=-1;
                for(var tier:fall.tiers) lastTier=Math.max(lastTier,tier.step);
                int hold=Math.min(gradeSteps-1,lastTier+(int)Math.ceil(Math.max(poolLength(fall,fall.tiers.size()-1),.6*gorgeRun(fall))/Math.max(1e-6,stepLength)));
                keepTo=Math.min(gradeSteps-1,lastTier+(int)Math.ceil((gorgeRun(fall)+FALL_KEEP_METRES)/Math.max(1e-6,stepLength)));
                // The surface this reach would take with no keep at all: its cap, and never further over the sample
                // below it than the descent allows. The keep may only end on a sample that envelope already reaches,
                // or the whole remaining drop falls in the step after it -- 91 held one step above a river at 83
                // (LARGE, X-111787 Z98475).
                ceiling[gradeSteps]=water[base+gradeSteps];
                for(int j=gradeSteps-1;j>=0;j--) ceiling[j]=(float)Math.min(bound[j],Math.floor(ceiling[j+1]+DESCENT*stepLength));
                while(keepTo>hold&&water[base+keepTo]>ceiling[keepTo]) keepTo--;
            }
            // Below water held in place (a lake's level near its basin, a lake sample, a settled fall's lip, pool and
            // gorge run) the surface falls at most STEEP per metre however far the slope limit would cut it: walking
            // up from the reach's end alone, a lake outlet on a steep flank was cut 39 blocks under the lake it leaves
            // one grade step past the lake's keep, a wall of water twelve blocks high where it met its river (MEDIUM,
            // X-17866 Z-15292). Read from the held values and this round's bounds, both of which only fall.
            double drop=Math.max(1,Math.floor(STEEP*stepLength)),carried=Double.NEGATIVE_INFINITY;
            for(int j=0;j<=gradeSteps;j++) {
                boolean held=waterLake[base+j]>=0||keep[base+j]>Float.NEGATIVE_INFINITY||j<=keepTo;
                if(held) {carried=Math.max(water[base+j],keep[base+j]);floorAbove[j]=Float.NEGATIVE_INFINITY;}
                else floorAbove[j]=(float)(carried=Math.min(carried-drop,Math.min(water[base+j],j<gradeSteps?bound[j]:water[base+j])));
            }
            if(!settled||fallByCell[r]==null||keepTo<gradeSteps-1) for(int j=gradeSteps-1;j>Math.max(-1,keepTo);j--) {
                if(waterLake[base+j]>=0) continue;
                double below=water[base+j+1],allow=DESCENT*stepLength+(!settled&&j==lipStep[r]?lipDrop[r]:0);
                // A lake's keep holds the surface, but no steeper over the sample below than the chute above allows,
                // and never over the floor a larger or overlapping river has already carved there.
                double held=Math.min(keep[base+j],Math.min(below+drop,Math.max(below,bound[j])));
                double level=Math.max(Math.max(Math.max(below,held),floorAbove[j]),Math.min(water[base+j],Math.min(bound[j],Math.floor(below+allow))));
                if(level<water[base+j]) {water[base+j]=(float)level;change=true;}
            }
            nodeGrade[r]=water[base];
            if(change) {moved[r]=true;any=true;}
        }
        return any;
    }
    /** Stepped white-water runs between calm reaches: a 2-5 m concentrated drop over ~24-72 m,
     * never inside a fall window, its plunge/gorge run, or a lake. */
    private List<Rapid> buildRapids(long seed,Drainage drainage,Geology geology,int[] lakeAtGrade) {
        var selected=new ArrayList<Rapid>();
        for(int from=0;from<offset.length;from++) {
            if(!contains(from))continue;
            int base=offset[from]/(STEPS+1)*(gradeSteps+1);
            double discharge=drainage.accumulation(from);
            double length=reachMeters[from];
            double stepLength=length/gradeSteps;
            int window=Math.clamp((int)Math.ceil((24+48*Noise.unit(seed^from*541L))/stepLength),2,gradeSteps-2);
            var fall=fallByCell[from];int forbidLow=Integer.MAX_VALUE,forbidHigh=Integer.MIN_VALUE;
            if(fall!=null) {
                var lip=fall.tiers().getLast();
                double run=Math.min(Noise.clamp(24+fall.drop()*1.2,24,120),(1-lip.parameter())*fall.reachLength());
                // 44 m clears the plunge decay and the waterfall test probe corridor.
                forbidLow=fall.tiers().getFirst().step()-(int)Math.ceil(12/stepLength);
                forbidHigh=lip.step()+(int)Math.ceil(Math.max(44,run)/stepLength);
            }
            double hardness=geology.province(from).hardness;Rapid best=null;double bestScore=0;
            for(int j=1;j+window<gradeSteps;j++) {
                if(j+window>=forbidLow&&j<=forbidHigh)continue;
                int top=(int)water[base+j],bottom=(int)water[base+j+window],drop=top-bottom;
                if(drop<2||drop>5||bottom<=grid.config.seaLevel()+1)continue;
                boolean lake=false;for(int k=j;k<=j+window;k++)if(lakeAtGrade[base+k]>=0) {lake=true;break;}
                if(lake)continue;
                double score=drop*Math.log1p(discharge)*(.6+.4*hardness)*(.85+.3*Noise.unit(seed+from*1409L+j));
                if(score>bestScore) {
                    bestScore=score;
                    double intensity=(.25+.75*(drop-2)/3.0)*(.55+.45*Noise.clamp(Math.log1p(discharge)/6,0,1));
                    double boulders=hardness>=.52?(.2+.6*(hardness-.52)/.42)*intensity:0;
                    RapidClass kind=drop<=2||discharge<24?RapidClass.RIFFLE
                            :drop>=4&&discharge>=120?RapidClass.CATARACT:RapidClass.RAPID;
                    best=new Rapid(from,(double)j/gradeSteps,(double)(j+window)/gradeSteps,top,bottom,intensity,boulders,length,kind);
                }
            }
            if(best!=null) {rapidByCell[from]=best;selected.add(best);}
        }
        return List.copyOf(selected);
    }
    public Rapid rapid(int from) {return rapidByCell[from];}
    public List<Rapid> rapids() {return rapids;}
    /** Windowed intensity with smooth entry/exit ramps; zero outside the detected window. */
    public double rapidIntensity(int from,double t) {
        var r=rapidByCell[from];if(r==null)return 0;
        double span=r.endParameter()-r.startParameter(),edge=Math.min(t-r.startParameter(),r.endParameter()-t);
        return edge<=0?0:r.intensity()*Noise.smooth(Noise.clamp(edge/(span*.2),0,1));
    }
    /** White-water crest one block above the lower tread just past each grade step; the hydraulic grade stays the tread. */
    public double rapidFace(int from,double t) {
        var r=rapidByCell[from];if(r==null||t<=r.startParameter()||t>=r.endParameter())return Double.NEGATIVE_INFINITY;
        double g=grade(from,t);int base=offset[from]/(STEPS+1)*(gradeSteps+1),j=Math.min(gradeSteps-1,(int)(t*gradeSteps));
        double slope=Math.max(1e-4,(water[base+j]-water[base+j+1])/(r.reachLength()/gradeSteps));
        double past=(1-(g-Math.floor(g)))/slope;
        return past>0&&past<=1.75&&Math.floor(g)+1<=r.top()?Math.floor(g)+1:Double.NEGATIVE_INFINITY;
    }
    /** R396. The rock a rapid breaks over: -1 none, 0 awash, 1 emergent, 2 stacked, on a paired-block lattice.
     *
     *  Placed by what the river can and cannot MOVE, which is the only thing that decides where a boulder is. A
     *  river carries away everything it is strong enough to carry; what is left standing in it is what it is not,
     *  so the rock in a rapid is a record of the water's own strength rather than a scatter over its bed. Four
     *  consequences, and they are the whole of the placement:
     *
     *  - SUPPLY. There is no boulder where there is no boulder to be had: {@link Rapid#boulders} is already the
     *    reach's hardness against its intensity, and soft country gives none.
     *  - COMPETENCE. The stones that STAY are the ones too big to shift, so the stronger the water the bigger the
     *    rock standing in it -- and the FEWER, because the same water has taken everything smaller away. A cataract
     *    is a few enormous blocks; a riffle is a lot of cobbles.
     *  - THE THALWEG. The fastest, deepest line down a rapid is the line that is swept hardest, so it is the line
     *    that is clear, and the big rock is ranked along its edges. That clear thread is also what the flow draws
     *    itself into at a lip, which is where a tongue comes from; and it is what guarantees a rapid never dams
     *    its own river, which a bed of rock placed by a flat hash can do.
     *  - BARS. Rock arrives in loads -- off a bank, out of a bed, down a side stream -- so it lies in clusters of
     *    a few metres and not one stone at a time.
     *
     *  The previous version was the opposite of all four: a flat hash at one density over the whole window, sizes
     *  by a coin toss, and the channel CORE excluded, so the middle of every rapid was swept clean and the rock
     *  stood in two tidy ranks along the sides of it. */
    public int boulderLift(long seed,int from,double t,double ratio,int bx,int bz) {
        var r=rapidByCell[from];
        if(r==null||r.boulders()<=0)return -1;
        return boulderAt(seed,r.boulders(),rapidIntensity(from,t),ratio,bx,bz);
    }
    /** The rule itself, with nothing of the network in it: how much rock this country can supply, how hard the
     *  water is working here, how far across the channel this is, and which paired-block site it is. Pure, so it can
     *  be drawn and counted without building a planet to ask. */
    public static int boulderAt(long seed,double supply,double power,double ratio,int bx,int bz) {
        // The thread the river keeps for itself, and the last twentieth of the width, which is bank.
        if(supply<=0||power<=0||ratio<THALWEG||ratio>BOULDER_EDGE)return -1;
        double bar=Noise.clamp(.45+.8*Noise.value(seed^0x5B0C1EA5L,bx/4.,bz/4.,0),0,1);
        // Fewer where the water is strongest. A LITTLE more toward the margins, which the flow cannot sweep as
        // hard -- but only a little: leaning on that made the rock line the banks in shelves and left a clear lane
        // down the middle, which is a canal and not a rapid. What a rapid is is rock IN the river.
        double density=supply*bar*(1-.45*power)*(.86+.22*ratio);
        long site=Noise.mix(seed^0xB07D5EA1L^(((long)(bx>>1))<<32)^((bz>>1)&0xffffffffL));
        if(Noise.unit(site)>=density*1.6)return -1;
        // And bigger where it is strongest, and next to the thread rather than out at the side of it.
        double size=power*(1.3-.85*ratio)*(.6+.75*Noise.unit(site^0x9E3779B9L));
        return size>.86?2:size>.44?1:0;
    }
    /** The band of a rapid's half-width that can hold a boulder: clear of the thread the river keeps down its own
     *  fastest line, and clear of the bank. Public because two terrain tests have to exempt a boulder's edge from
     *  their seam checks -- a boulder standing out of a bed IS a step in the surface, on purpose -- and they used to
     *  restate the band as two literals, which went quietly wrong the first time the rule moved.
     *
     *  <p>R478: the constant said .90 while {@link #boulderAt} cut at a literal .94, so a boulder in the last .04 of the
     *  band was lifted by the rule and not exempted by the tests. It stayed hidden until the crust change moved a river
     *  onto SMALL's probe grid at seed 847, where a rapid column at .926 stepped 3.02 m across a chunk border. The rule
     *  now reads this constant, so the two cannot differ; the number is the rule's own and no terrain moves. */
    public static final double THALWEG=.24,BOULDER_EDGE=.94;
    /** Sub-cell meander displacement along the segment normal; zero at both ends keeps reach junctions continuous.
     * The harmonic sum is normalised so |lateral| never exceeds amp, which the scan-completeness bound assumes. */
    /** The grade sample point at step j, including the meander displacement. Shared by the parallel pass that
     *  evaluates terrain there and the sequential pass that resolves lakes and grades, so the two cannot drift
     *  apart and quietly sample different places. */
    private double[] gradePoint(int base,int reach,int j) {
        double t=(double)j/gradeSteps*STEPS;int low=Math.min(STEPS-1,(int)t);
        double px=Noise.lerp(x[base+low],x[base+low+1],t-low),pz=Noise.lerp(z[base+low],z[base+low+1],t-low);
        double offset=lateral(reach,(double)j/gradeSteps);
        if(offset!=0) {
            double vx=x[base+low+1]-x[base+low],vz=z[base+low+1]-z[base+low],len=segLength[base+low];
            px-=vz/len*offset;pz+=vx/len*offset;
        }
        return new double[]{px,pz};
    }
    /** Picks the meander phase that puts the channel in the lowest ground within its own displacement budget.
     *  Writes only this reach's phase slot, so it is safe to run for many reaches at once. */
    private void choosePhase(int reach,int base,int cell,Terrain terrain) {
        if(amp[reach]<=0) return;
        double hashPhase=phase[reach],best=Double.POSITIVE_INFINITY,chosen=hashPhase;
        for(int candidate=0;candidate<4;candidate++) {
            phase[reach]=(float)(hashPhase+candidate*Math.PI*.5);double sum=0;
            for(int s=1;s<5;s++) {
                double t=s/5.0,along=t*STEPS;int low=Math.min(STEPS-1,(int)along);
                double px=Noise.lerp(x[base+low],x[base+low+1],along-low);
                double pz=Noise.lerp(z[base+low],z[base+low+1],along-low);
                double offset=lateral(reach,t);
                if(offset!=0) {
                    double vx=x[base+low+1]-x[base+low],vz=z[base+low+1]-z[base+low],len=segLength[base+low];
                    px-=vz/len*offset;pz+=vx/len*offset;
                }
                sum+=terrain(terrain,grid.face(cell),px,pz);
            }
            if(sum<best) {best=sum;chosen=phase[reach];}
        }
        phase[reach]=(float)chosen;
    }
    private double lateral(int reach,double t) {
        var e=smallEntry(reach);
        return e!=null?e.lateral(t):legacyLateral(reach,t);
    }
    /** RT-25a. The small-meander entry of a reach slot, or null where the reach keeps the legacy swing. */
    private SmallMeanders.Entry smallEntry(int reach) {
        if(big!=null&&big.curve(reach)!=null)return null;
        var sm=small;
        if(sm==null) return null;
        var e=sm.entry(reach);
        return e==SmallMeanders.NONE?null:e;
    }
    /** RT-R11. The width law of the L1 run as a factor on the wetted width (1 on a reach the cache does not serve, and without the rounded mode). */
    private double smallWidthFactor(int from,double t) {
        var e=smallEntry(offset[from]/(STEPS+1));
        return e==null?1:e.widthFactor(Noise.clamp(t,0,1));
    }
    /** RT-25a. The section gate of a slot: the legacy one, or the share of the reach whose bends the L1 cache serves. */
    private double gateOf(int r) {
        if(bigCurve(slotCell[r])!=null)return Math.max(sectionGate[r],.75);
        var e=smallEntry(r);
        return e==null?sectionGate[r]:Math.max(sectionGate[r],e.meanGate);
    }
    /** The legacy two-sine swing of a reach (grid units), whatever the small-meander cache serves. */
    double legacyLateral(int reach,double t) {
        double a=amp[reach];if(a==0)return 0;
        double w=2*Math.PI*waves[reach]*t;
        return a*Noise.smooth(Math.min(1,4*Math.min(t,1-t)))
                *(Math.sin(w+phase[reach])+.38*Math.sin(2.3*w+1.7*phase[reach]))/1.38;
    }
    // ------------------------------------------------------------------------------------------------ RT-25a: small-stream meanders
    /** RT-25a. Turns the per-segment L1 cache on (called by the model after the valley-floor tables are built, in both constructors). */
    void enableSmallMeanders(SmallMeanders.Bank bank,SmallMeanders.Floors floors) {
        if(grid.config.topology()==PlanetConfig.Topology.CUBE) return;
        if(headwaters&&BigMeanders.supportsCellWidth(grid.config.cellWidth()))big=new BigMeanders(this,bank,floors);
        // COST GATE (measured, lane report): the L1 run costs about nodes x 400 steps x 40 kernel taps with nodes every W/2, so it grows with river
        // length over width. SMALL (cell 64) builds all its segments in 0.4 s; a LARGE build (cell 341) ran past ten minutes in the law. Until
        // the cost is bounded (lazy per-chunk build or coarser nodes, a wave-2 follow-up), only cells of at most 160 blocks are served.
        if(grid.config.cellWidth()>160) return;
        cacheVertexNormals();
        small=new SmallMeanders(this,bank,floors,org.realisticworldgen.planet.riverform.MeanderGrowthOptions.DEFAULT);
    }
    SmallMeanders smallMeanders() {return small;}
    /** TEST SEAM (the legacy side of before and after): drops the cache, every reach serves the legacy swing again. */
    void clearSmallMeanders() {small=null;big=null;}
    /** TEST SEAM (revert proofs): serves this cache. */
    void installSmallMeanders(SmallMeanders cache) {small=cache;}
    /** RT-25a. The pin stations per reach: 16 x m, m=1 for a reach on the legacy swing; a reach whose bends the L1 cache serves is
     *  pinned at least every channel width (up to 8 x 16), so every apex, inflection and 4th L1 node of a bend is within a pin. */
    public int pinCount(int from) {
        var grown=bigCurve(from);
        if(grown!=null)return grown.t.length-1;
        int r=offset[from]/(STEPS+1);
        if(smallEntry(r)==null) return 16;
        double w=Math.max(1.5,2*channelWidth(from,.5,0));
        // RT-R11: with the rounded mode a pin every 2.5 widths (a bend is 11 widths long: four pins to a bend, the design's floor); one a width cost the sampler 1.9 x
        double every=small!=null&&small.rounded?2.5:1;
        return 16*Math.clamp((int)Math.ceil(reachMeters[from]/(16*w*every)),1,8);
    }
    /** Exact hydraulic station of a terrain pin. Migrated curves have nonuniform stations, including after cutoffs. */
    public double pinParameter(int from,int pin) {
        var grown=bigCurve(from);
        return grown==null?pin/(double)pinCount(from):grown.t[Math.clamp(pin,0,grown.t.length-1)];
    }
    double smCellWidth() {return grid.config.cellWidth();}
    PlanetGrid smGrid() {return grid;}
    long smSeed() {return seed;}
    int smSlots() {return stemNext.length;}
    int smStemNext(int r) {return stemNext[r];}
    int smStemPrev(int r) {return stemPrev[r];}
    int smCell(int r) {return slotCell[r];}
    int smFeeders(int cell) {return feeders[cell];}
    /** Immutable, uncapped drainage inputs; Big is installed only with headwaters enabled. */
    int smDownstreamSlot(int slot) {int cell=slotCell[slot],to=downCell==null?-1:downCell[cell];return to<0?-1:offset[to]/(STEPS+1);}
    double smAccumulation(int slot) {return accBy==null?0:accBy[slotCell[slot]];}
    boolean smReservedAttachment(int slot) {return big!=null&&big.attachment(slot);}
    boolean smFall(int r) {return fallByCell[slotCell[r]]!=null;}
    /** Actual hydraulic fall adjacency; nearFall is only a broad spatial search stamp. */
    boolean smFallConstrained(int r) {return smFall(r)||form.legacyStart[r]||form.legacyEnd[r];}
    double smEstuary(int cell) {return estuary[cell];}
    double smBraid(int r) {return braidStrength[r];}
    double smAnastomosis(int r) {return anastomosis[r];}
    double smSlope(int cell) {return gradient[cell];}
    double smHardness(int cell) {return hardnessBy[cell];}
    double smReachMeters(int cell) {return reachMeters[cell];}
    double smX(int r,int j) {return x[r*(STEPS+1)+j];}
    double smZ(int r,int j) {return z[r*(STEPS+1)+j];}
    double smLegacyLateral(int r,double t) {return legacyLateral(r,t);}
    BigMeanders bigMeanders() {return big;}
    private BigMeanders.Curve bigCurve(int from) {
        var cache=big;return cache==null||!contains(from)?null:cache.curve(offset[from]/(STEPS+1));
    }
    /** Whether this reach actually serves a migrated polyline, for erosion and geometry diagnostics. */
    public boolean migrated(int from) {return bigCurve(from)!=null;}
    /** Whether conservative migration envelopes were installed; the candidate index must then be rebuilt. */
    public boolean hasMigrationCandidates() {return big!=null&&big.segmentCount()>0;}
    /** Distance in metres from the pre-migration axis at the same hydraulic station, useful for floodplain occupancy. */
    public double migrationDistance(int from,double t) {
        var grown=bigCurve(from);if(grown==null)return 0;
        var old=legacyPoint(from,t);
        return StrictMath.hypot(grown.x(t)-unwrap(grid,old.x(),grown.x(t)),grown.z(t)-unwrap(grid,old.z(),grown.z(t)))*grid.config.cellWidth();
    }
    /** A bound known without building any migration. Tile collection must include this many coarse neighbours. */
    public int maximumChannelScanRadius() {return big==null?3:big.maxScanRadius();}
    /** Complete channel candidate radius, including the known migration envelopes. */
    public int channelScanRadius(int cell) {return Math.max(channelScanWide(cell)?3:2,big==null?0:big.scanRadius(cell));}
    double[] smNormal(int r,int j,double c) {return smoothNormal(r*(STEPS+1),j,c);}
    /** RT-25a. The left normal of a reach's base polyline at fraction {@code c} of segment {@code j}, continuous across the vertices:
     *  the vertex normal is the bisector of the two segment normals (a reach end keeps its own segment's), blended linearly along the
     *  segment. The per-segment normal of the legacy swing jumps at every vertex, which is a gap of lateral x turn angle in the line;
     *  with a lateral of 10 blocks that is a dog-leg, so the served lateral is laid along this one. */
    private double[] smoothNormal(int base,int j,double c) {
        double[] a=vertexNormal(base,j),b=vertexNormal(base,j+1);
        double nx=a[0]+(b[0]-a[0])*c,nz=a[1]+(b[1]-a[1])*c,len=Math.hypot(nx,nz);
        return len<1e-12?a:new double[]{nx/len,nz/len};
    }
    /** RT-R11. The vertex normals of every reach, filled once when the small-meander cache is enabled (the sampler asked for two per segment per
     *  projection, each with square roots and the stem lookups); null before, where {@link #vertexNormal} computes. */
    private double[] vertexNx,vertexNz;
    private void cacheVertexNormals() {
        int n=x.length;
        double[] nx=new double[n],nz=new double[n];
        for(int b=0;b+STEPS<n;b+=STEPS+1) for(int j=0;j<=STEPS;j++) {double[] v=computeVertexNormal(b,j);nx[b+j]=v[0];nz[b+j]=v[1];}
        vertexNx=nx;vertexNz=nz;
    }
    private double[] vertexNormal(int base,int j) {
        var cx=vertexNx;
        return cx==null?computeVertexNormal(base,j):new double[]{cx[base+j],vertexNz[base+j]};
    }
    private double[] computeVertexNormal(int base,int j) {
        double sx=0,sz=0;
        for(int k=Math.max(0,j-1);k<=Math.min(STEPS-1,j);k++) {
            double vx=x[base+k+1]-x[base+k],vz=z[base+k+1]-z[base+k],len=Math.max(1e-12,Math.hypot(vx,vz));
            sx-=vz/len;sz+=vx/len;
        }
        // RT-R11: a reach end shares its normal with the segment of the neighbouring reach of the stem, so a lateral that runs through the join
        // (the L1 run does) moves both ends to the same point; with the own segment's alone the line breaks by lateral x turn angle (5 blocks at 11)
        int r=base/(STEPS+1);
        if(j==0&&stemPrev[r]>=0) {
            int b=stemPrev[r]*(STEPS+1)+STEPS-1;
            double vx=x[b+1]-x[b],vz=z[b+1]-z[b],len=Math.max(1e-12,Math.hypot(vx,vz));sx-=vz/len;sz+=vx/len;
        } else if(j==STEPS&&stemNext[r]>=0) {
            int b=stemNext[r]*(STEPS+1);
            double vx=x[b+1]-x[b],vz=z[b+1]-z[b],len=Math.max(1e-12,Math.hypot(vx,vz));sx-=vz/len;sz+=vx/len;
        }
        double len=Math.max(1e-12,Math.hypot(sx,sz));
        return new double[]{sx/len,sz/len};
    }
    double smLegacyCurvature(int r,double t) {return legacyCurvature(r,slotCell[r],t);}
    public double width(int from) {return chWidth[from];}
    /** Width grades into the receiving reach so joins do not step the bank line. Beyond the containment band the
     * projection parameter is ambiguous (it jumps across the medial axis), so the taper fades out before then. */
    public double width(int from,double t,double distance) {
        double base=chWidth[from],next=downstreamWidth[from];
        if(estuary[from]>0) {
            // A drowned mouth widens toward the sea; the same fade keeps the flare inside the band where t is
            // unambiguous, measured against the FLARED width or the funnel would be clipped to the river's own.
            double flared=Math.min(grid.config.cellWidth()*WIDE_CAP,base*(1+estuary[from]*Noise.smooth(Noise.clamp((t-.25)/.75,0,1))));
            return Noise.lerp(base,flared,1-Noise.smooth(Noise.clamp((distance-flared*1.05)/(flared*.3),0,1)));
        }
        if(next<=0)return base;
        double tapered=Noise.lerp(base,next,Noise.smooth(Noise.clamp(t,0,1)));
        return Noise.lerp(base,tapered,1-Noise.smooth(Noise.clamp((distance-base*1.05)/(base*.3),0,1)));
    }
    /** The wetted width the sampler cuts at t: the tapered width, pinched through a rapid, faded in at a head.
     *  Waterfall, gorge and spray geometry read this one, never the braided envelope. */
    public double channelWidth(int from,double t,double distance) {return channelWidth(from,t,distance,false,true);}
    /** RT-R11. The wetted width without the L1 width law: the width the run itself is built against (reading the served one would recurse). */
    double legacyChannelWidth(int from,double t,double distance) {return channelWidth(from,t,distance,false,false);}
    /** {@code solver}: the grade solver bounds the overlap of two touching reaches by their wetted bodies. It keeps today's wetted width
     *  whatever the headwaters switch says (RR-7), so the narrower creeks never move a grade, a fall or a rapid: a superset body only
     *  ever asks for more agreement between two surfaces, never less. */
    private double channelWidth(int from,double t,double distance,boolean solver,boolean served) {
        if(served&&!solver) {
            var grown=bigCurve(from);
            // This is already the physical wetted width, including the legacy hydraulic/rapid
            // factors and terrain fitting. Exact projection needs no far-distance ambiguity fade.
            if(grown!=null)return .5*grown.width(Noise.clamp(t,0,1));
        }
        boolean law=headwaters&&!solver;
        double width=width(from,t,distance)*(law?widthFactor(from,t)*(served?smallWidthFactor(from,t):1):Noise.lerp(HEAD_WIDTH,1,headFade(from,t))),rapid=rapidIntensity(from,t);
        // R242: a plunge pool is wider than the river that falls into it.
        var fall=fallByCell[from];
        if(fall!=null) width=Math.max(width,poolCore(fall,t));
        if(law) return rapid>0?HydraulicLaw.rapidPinch(width,rapid):width; // RR-7 ramp: a pinch never widens a narrow creek
        return rapid>0?Math.max(2.2,width*(1-.28*rapid)):width;
    }
    /** What fraction of the tapered half width is wet at t: today's fade in at a head, or with the headwaters switch on the
     *  hydraulic law of 3.5 ({@code f(r,t)}: the discharge ramp on a head, the creek law on every reach below 3 bar). */
    private double wetFraction(int from,double t) {
        if(!headwaters) return Noise.lerp(HEAD_WIDTH,1,headFade(from,t));
        return widthFactor(from,t);
    }
    /** RR-7 ramp. {@code f(r,t) = lerp(f_start(r,t), f_end(down(r)), smooth(t))}; 1 with the switch off. */
    public double widthFactor(int from,double t) {
        if(!headwaters) return 1;
        double tt=Noise.clamp(t,0,1),fStart=rampScale[from]>0?startFactor(from,tt):fEnd[from];
        int to=downCell[from];
        return HydraulicLaw.factor(fStart,to>=0?fEnd[to]:fEnd[from],tt);
    }
    private double startFactor(int from,double t) {
        double acc=accBy[from],q=HydraulicLaw.headDischarge(Math.min(1,t*rampScale[from]),acc,emergent[from]);
        return factorAt(from,q);
    }
    private double factorAt(int from,double q) {
        double bar=HydraulicLaw.bar(grid.config.riverDensity());
        return q>=HydraulicLaw.Q_FULL_BARS*bar?1:HydraulicLaw.widthFactor(q,chWidth[from],characterBy[from],bar);
    }
    /** RR-7 ramp. {@code Q_r(t)} on a head reach (3.5), {@code acc} on every other reach and with the switch off. This is the one
     *  discharge: {@code Sample.flow} reports it and the depth law reads it. */
    public double discharge(int from,double t,double acc) {
        if(!headwaters||rampScale[from]<=0) return acc;
        return HydraulicLaw.headDischarge(Math.min(1,Noise.clamp(t,0,1)*rampScale[from]),acc,emergent[from]);
    }
    /** RR-7 depth. The depth multiplier at t of a head reach, {@code max(HEAD_DEPTH / depth, (Q_r(t)/acc)^.4)}, never above 1; 1 on
     *  every other reach and with the switch off (the caller then keeps today's {@code headFade} lerp). */
    public double headDepthFactor(int from,double t,double depth) {
        if(!headwaters||rampScale[from]<=0) return 1;
        double acc=accBy[from];
        return Math.min(1,HydraulicLaw.headDepthFactor(depth,discharge(from,t,acc),acc));
    }
    public boolean headwaters() {return headwaters;}
    /** RR-7 ramp. Whether the reach is a head (no traced channel flows into it) under the headwaters switch; always false with it off. */
    public boolean headReach(int from) {return headwaters&&rampScale[from]>0;}
    /** RR-7 ramp. The share of a head's discharge present at its first block ({@code e}); the runoff share unless a source kind sets it. */
    public double emergentShare(int cell) {return headwaters?emergent[cell]:1;}
    private void settleHeadLaw(Drainage drainage) {
        double bar=HydraulicLaw.bar(grid.config.riverDensity());
        for(int i=0;i<grid.count;i++) {
            if(offset[i]<0) continue;
            double acc=drainage.accumulation(i);
            int to=drainage.downstream(i);
            accBy[i]=(float)acc;downCell[i]=to>=0&&offset[to]>=0?to:-1;
            fEnd[i]=(float)factorAt(i,acc);
            if(headRun[i]>0) { // a head: no traced channel flows into it
                rampScale[i]=1;
                emergent[i]=(float)HydraulicLaw.runoffShare(acc,bar);// the card's default; RR-8 sets the spring, seep and lake shares per source kind
            }
        }
    }
    /** RR-7 ramp. On a fall reach the ramp completes before the lip, {@code t' = min(1, t reachMeters / max(2, toLip))} (3.5, the same
     *  {@code toLip} that cuts {@code headRun}), so every plunge, gorge and spray formula sees the discharge it was written against. */
    private void cutHeadRampAtLips() {
        for(var fall:waterfalls) {
            int f=fall.from();
            if(rampScale[f]<=0) continue;
            double toLip=.55*fall.tiers().getFirst().parameter()*reachMeters[f];
            rampScale[f]=(float)(reachMeters[f]/Math.max(2,toLip));
        }
    }
    /** How fully a reach's channel has formed at t: it grows from a trickle at a head, and is one everywhere else.
     *
     *  Kept strictly positive so the sampler's distance/width ratio stays finite, and so the traced centreline is
     *  still inside its own channel at t=0 -- a head fading to literally nothing would leave the reach's first
     *  sample dry, and "the core of a traced channel is wet" is an invariant the whole hydrology rests on. What
     *  it removes is the two to three metres of standing water that used to appear at a head one channel width
     *  from ground with none. Fall reaches are excluded so every plunge, gorge and spray formula keeps seeing the
     *  geometry it was written against. */
    public double headFade(int from,double t) {
        double run=headRun[from];
        if(run<=0)return 1;
        return Noise.smooth(Noise.clamp(Noise.clamp(t,0,1)*reachMeters[from]/run,0,1));
    }
    /** What a head keeps where the fade is narrowest: a quarter width, and one block of water over the bed. */
    public static final double HEAD_WIDTH=.25,HEAD_DEPTH=1.05;
    /** The bed envelope: braiding spreads it and anastomosing threads split it around islands, bounded by the
     *  stamped-scan cap. One definition, read by the sampler and by the scan-completeness test. */
    public double effectiveWidth(int from,double channelWidth) {
        int r=offset[from]/(STEPS+1);
        return Math.min(grid.config.cellWidth()*WIDE_CAP,channelWidth*spread(r,braid(from)));
    }
    private double spread(int reach,double braid) {return 1+.9*braid+1.1*anastomosis[reach];}
    private boolean wideScanFrozen;
    /** RR-1: no writer of {@code wideScan} may run after the network, its falls and the mouths {@link Deltas} flares; the
     *  candidate index of {@code ChannelLayer} is built from it, so a later stamp would silently miss reaches. */
    public void freezeWideScan() {wideScanFrozen=true;}
    private void stampWide(int cell) {
        if(wideScanFrozen) throw new IllegalStateException("wideScan is frozen: the reach index has been built from it");
        for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++) wideScan[grid.index(grid.face(cell),grid.x(cell)+dx,grid.z(cell)+dz)]=true;
    }
    /** Anastomosing strength of a reach: stable vegetated islands between low-energy threads. */
    public double anastomosis(int from) {return fallByCell[from]!=null?0:anastomosis[offset[from]/(STEPS+1)];}
    /** How fully a reach's bends carry point bars and cut banks: meander freedom times bend resolvability. */
    public double pointBarGate(int from) {return fallByCell[from]!=null||braid(from)>=.35?0:gateOf(offset[from]/(STEPS+1));}
    /** Bed grain, 0 for silt and sand under a gentle soft-rock reach to 1 for cobbles under a steep hard one. */
    public double grain(int from) {return coarseness[from];}
    /** What the bed of this cell's channel is made of. Braiding needs coarse bedload — sand and silt do not hold
     *  a bar long enough to split a channel — so braided and coarse-grained reaches lay gravel; elsewhere the
     *  transported class the sediment model assigned stands. */
    public Sediment bedSediment(int cell,Sediment ambient) {
        if(!contains(cell)) return ambient;
        return braid(cell)>=.35||coarseness[cell]>=.55?Sediment.GRAVEL:ambient;
    }
    /** Funnel flare of a drowned river mouth, 0 where the river keeps its own width to the sea. */
    public double estuary(int from) {return estuary[from];}
    /** R252. The share of its width a reach that empties into the sea keeps past its own end: one up to the end, falling
     *  to .15 a width and a fifth beyond it. The reach stops at the receiving ocean cell's centre, and past that point its
     *  channel was a round cap as wide as the channel: at a flared estuary a perfect circle of water three river-widths
     *  across, where the delta's own channel carries the water on. Closed down past the end, the river runs out into the
     *  channel that continues it instead of ending in a disc. Continuous: every column short of the end, and beside it
     *  rather than past it, keeps the full width. */
    public double mouthTip(int from,long projection,double gx,double gz,double width) {
        if(!marine[from]||parameter(projection)<1) return 1;
        double past=pastMouth(from,gx,gz);
        return past<=0?1:1-.85*Noise.smooth(Noise.clamp(past/(1.2*Math.max(1e-6,width)),0,1));
    }
    /** R252. How far, in metres, a column lies beyond the end of a reach that empties into the sea, along the reach's
     *  heading at its end; zero short of the end, beside it, and on every other reach. The end of a marine reach is the
     *  centre of the ocean cell it drains to, and everything the sampler draws round a reach is measured to its nearest
     *  point, so past that end each term closes round it in a circle. */
    public double pastMouth(int from,double gx,double gz) {
        if(!marine[from]) return 0;
        int base=offset[from];
        double ex=x[base+STEPS],ez=z[base+STEPS],tx=ex-x[base+STEPS-1],tz=ez-z[base+STEPS-1],tl=Math.hypot(tx,tz);
        if(tl<1e-12) return 0;
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        return Math.max(0,((gx-ex)*tx+(gz-ez)*tz)/tl*grid.config.cellWidth());
    }
    /** Metres a column lies upstream of a channel HEAD's first vertex, along the head reach's own first segment;
     *  zero for a reach fed by another traced reach, and for every column beside or below its start. */
    public double pastHead(int from,double gx,double gz) {
        // source[] is set for traced channel heads and for nothing else (classifySources).
        if(source[from]<0) return 0;
        int base=offset[from];
        double sx=x[base],sz=z[base],fx=x[base+1]-sx,fz=z[base+1]-sz,fl=Math.hypot(fx,fz);
        if(fl<1e-12) return 0;
        gx=unwrap(grid,gx,sx);gz=unwrap(grid,gz,sz);
        return Math.max(0,-((gx-sx)*fx+(gz-sz)*fz)/fl*grid.config.cellWidth());
    }
    /** Marks a marine outlet as an estuary. Called once by {@link Deltas}, which is where the receiving water is
     *  judged; a flared mouth can pass the near-scan cap, so the neighbourhood joins the widened scan. */
    void flareMouth(int from,double flare) {
        estuary[from]=(float)flare;
        if(chWidth[from]*(1+flare)*spread(offset[from]/(STEPS+1),braid(from))>grid.config.cellWidth()*NEAR_CAP) stampWide(from);
    }
    /** Where this channel head gets its water, or null when the cell is not the head of a traced channel. */
    public Source source(int cell) {return source[cell]<0?null:Source.values()[source[cell]];}
    /** Signed position across the channel relative to the local bend: positive toward the outside of the bend,
     *  where the flow is thrown against the cut bank, negative toward the inside, where the point bar grows,
     *  and scaled by how sharply the centreline curves there.
     *
     *  Curvature, not displacement. The meander is a sum of two harmonics and the second, at 2.3 times the
     *  wavenumber, carries 2.3^2 = 5.3 times the curvature per unit amplitude, so it decides which way the
     *  channel is actually turning at most points. Keying the bar to the sign of the displacement put it on
     *  the outside of half the bends. The product is continuous: the sign flips only at the centreline or at
     *  an inflection, where the magnitude is already zero or the section is symmetric anyway. */
    public double bendSide(int from,long projection,double gx,double gz) {
        int r=offset[from]/(STEPS+1);
        if(bigCurve(from)!=null)return bendSideAt(from,projection,softParameter(from,projection,gx,gz));
        if((amp[r]==0||sectionGate[r]==0)&&smallEntry(r)==null)return 0;
        return bendSideAt(from,projection,softParameter(from,projection,gx,gz));
    }
    /** {@link #bendSide} at a non-jumping parameter the caller has already found. */
    public double bendSideAt(int from,long projection,double t) {
        var grown=bigCurve(from);
        if(grown!=null)return side(projection)*grown.bend(Noise.clamp(t,0,1));
        int r=offset[from]/(STEPS+1);
        var served=smallEntry(r);
        if(served!=null) return side(projection)*served.curvature(Noise.clamp(t,0,1));
        if(amp[r]==0||sectionGate[r]==0)return 0;
        return side(projection)*legacyCurvature(r,from,t);
    }
    /** The legacy bend curvature of a reach slot at {@code t}: the two harmonics averaged over a channel width, -1 to 1. */
    double legacyCurvature(int r,int from,double t) {
        if(amp[r]==0||sectionGate[r]==0)return 0;
        double w=2*Math.PI*waves[r]*t;
        // Curvature averaged over one channel half-width either side, which for a sine is the sine times
        // sinc(k*window). A channel does not build a bar against a wiggle shorter than itself, and the average
        // is what keeps the section continuous: on the concave side of a polyline vertex the projection
        // parameter jumps by a few hundredths across a wide river, and the raw second harmonic turned that into
        // a 3 m ledge in the bed. Negative sinc lobes are clipped: a window longer than the wave means nothing.
        double window=2*Math.PI*waves[r]*chWidth[from]*(1+.9*braidStrength[r])/Math.max(1,reachMeters[from]);
        return Noise.smooth(Math.min(1,4*Math.min(t,1-t)))*(Math.sin(w+phase[r])*sinc(window)
                +2.01*Math.sin(2.3*w+1.7*phase[r])*sinc(2.3*window))/3.01;
    }
    private static double sinc(double x) {return x<1e-6?1:Math.max(0,Math.sin(x)/x);}
    /** Position along a reach read so that it cannot jump: every segment foot within a quarter channel width of
     *  the nearest one contributes, weighted by how nearly it ties.
     *
     *  The hard argmin jumps where two segment feet tie — at a polyline vertex the displaced feet sit a
     *  tangential gap apart, measured at 12 m along a 53 m-wide reach — and on the concave side of a bend two
     *  ADJACENT block columns snap to different vertices. Measured on seed 847 at 2733/2734,-2296: the same
     *  reach reported t=0.125 under one column and t=0.250 under the next, and since the hydraulic grade is
     *  stored per grade step, the water plane jumped two whole blocks between them with nothing between the two
     *  to hold the upper one in. That is the same defect a bend read at a jumping parameter printed as a 3 m
     *  ledge across the bed, so it gets the same cure. */
    public double softParameter(int from,long projection,double gx,double gz) {
        int base=offset[from],r=base/(STEPS+1);
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        var grown=bigCurve(from);
        if(grown!=null)return grown.softParameter(projection,gx,gz,Math.max(.5,chWidth[from]*.15)/grid.config.cellWidth());
        double band=Math.max(.5,chWidth[from]*spread(r,braidStrength[r])*.25)/grid.config.cellWidth();
        double nearest=Math.sqrt(distanceSquared(projection)),sum=0,weights=0;
        var served=smallEntry(r);
        // A segment a full band further away than the nearest one weighs exactly zero, and zero adds nothing
        // to either sum, so the same squared-distance rejection as valley() applies — with the same one part
        // in a million of margin, so nothing borderline is rejected without being measured properly.
        double radius=(nearest+band)*1.000001,reject=radius*radius;
        // A unit normal moves the foot by at most the largest interpolated knot or the
        // legacy swing (the two sine weights sum to one). Pad as in project() for rounding.
        double swing=served!=null?served.maxLat:Math.abs(amp[r]);
        double reach=radius+swing*1.01+1e-6,limit=reach*reach;
        for(int j=0;j<STEPS;j++) {
            double ax=x[base+j],az=z[base+j],vx=x[base+j+1]-ax,vz=z[base+j+1]-az;
            double s=Noise.clamp(((gx-ax)*vx+(gz-az)*vz)/(vx*vx+vz*vz),0,1);
            double fx=ax+vx*s,fz=az+vz*s;
            if(swing!=0) {
                double ex=gx-fx,ez=gz-fz;
                if(ex*ex+ez*ez>limit)continue;
                double lateral=served!=null?served.lateral((j+s)/STEPS):legacyLateral(r,(j+s)/STEPS);
                if(lateral!=0) {
                    if(served!=null) {double[] n=smoothNormal(base,j,s);fx+=n[0]*lateral;fz+=n[1]*lateral;}
                    else {double len=Math.sqrt(vx*vx+vz*vz);fx-=vz/len*lateral;fz+=vx/len*lateral;}
                }
            }
            double dx=gx-fx,dz=gz-fz;
            if(dx*dx+dz*dz>=reject) continue;
            double weight=1-Noise.clamp((Math.hypot(dx,dz)-nearest)/band,0,1);
            weight*=weight;sum+=weight*(j+s)/STEPS;weights+=weight;
        }
        return Noise.clamp(weights>0?sum/weights:parameter(projection),0,1);
    }
    /** The hydraulic grade under a column, read at the non-jumping parameter above. A fall reach keeps the hard
     *  parameter: its grade steps by the whole drop at the lip on purpose, and the plunge, gorge, sheet and
     *  spray formulas are all written against that exact step. */
    public double gradeAt(int from,long projection,double gx,double gz) {
        return grade(from,fallByCell[from]!=null?fallParameter(from,projection):softParameter(from,projection,gx,gz));
    }
    /** The channel bed under a column at `nearest` half-widths from the centreline.
     *
     *  A straight reach keeps the symmetric section: hard rock boxy, soft rock parabolic. On a bend the deepest
     *  line moves toward the outer bank, compressing the outer half into a steeper cut-bank wall and stretching
     *  the inner half into a gentle slope, and a point bar is laid on that inner slope, rising to emerge at the
     *  waterline. The bar is raise-only against the shifted section and never reaches the centreline, so every
     *  invariant that keeps the core below the water plane still holds. Both edges keep their exact value, so
     *  the bank blend outside is untouched. Braided reaches already carry their own bars; falls keep the plain
     *  section every plunge-pool formula was written against. */
    public double bed(int from,double side,double nearest,double water,double depth,double hardness) {
        double exponent=1.6+3.4*hardness;int r=offset[from]/(STEPS+1);
        double strength=fallByCell[from]!=null||braidStrength[r]>=.35?0:Math.abs(side)*gateOf(r);
        if(strength<=0)return water-depth*(1-Math.pow(nearest,exponent));
        double shift=.32*strength,position=Math.signum(side)*nearest;
        double q=position>=shift?(position-shift)/(1-shift):(shift-position)/(1+shift);
        double bed=water-depth*(1-Math.pow(Math.min(1,q),exponent));
        if(side<0) {
            double bar=Noise.smooth(Noise.clamp((strength-.2)/.5,0,1));
            double top=water+.9-(depth+.9)*(1-Noise.smooth(Noise.clamp((nearest-.12)/.55,0,1)));
            bed=Math.max(bed,Noise.lerp(bed,top,bar));
        }
        return bed;
    }
    /** R414. The section with the thalweg moved: {@code sigma} is the column's side of the centreline (+1 on the left
     *  normal, {@link #side}), {@code thalweg} how far the deepest line has wandered towards the left bank, in half-widths
     *  ({@link #thalweg}). On a bend the deepest line is still thrown towards the cut bank and the point bar still stands
     *  on the inside; between bends, where the bend's own shift fades, the thalweg's wander takes over, so a straight
     *  reach is no longer a symmetric bowl. Both edges keep their exact value, so the bank blend outside is untouched,
     *  and with no wander this is {@link #bed(int,double,double,double,double,double)} to the bit. */
    public double bed(int from,double side,double sigma,double nearest,double water,double depth,double hardness,double thalweg) {
        if(thalweg==0) return bed(from,side,nearest,water,depth,hardness);
        double exponent=1.6+3.4*hardness;int r=offset[from]/(STEPS+1);
        double strength=fallByCell[from]!=null||braidStrength[r]>=.35?0:Math.abs(side)*gateOf(r);
        // The deepest line, in half-widths along the left normal. The bend's shift is .32 of the width towards the cut
        // bank, whose side is the sign of the curvature, and the same construction as the bend's below maps both edges to
        // themselves; the wander is bounded well inside the width so the far half keeps depth under the water.
        double c=Noise.clamp(.32*strength*(side==0?0:Math.signum(side)*sigma)+thalweg*(1-strength),-.45,.45);
        double position=sigma*nearest,q=position>=c?(position-c)/(1-c):(c-position)/(1+c);
        double bed=water-depth*(1-Math.pow(Math.min(1,q),exponent));
        if(side<0&&strength>0) {
            double bar=Noise.smooth(Noise.clamp((strength-.2)/.5,0,1));
            double top=water+.9-(depth+.9)*(1-Noise.smooth(Noise.clamp((nearest-.12)/.55,0,1)));
            bed=Math.max(bed,Noise.lerp(bed,top,bar));
        }
        return bed;
    }
    /** Diagnostic baseline (channel-belt experiment): {@link #bed(int,double,double,double,double,double,double,double)} with the
     *  inner-bend point-bar raise left out and everything else the same (the deepest line is still thrown to the cut bank, the
     *  thalweg still wanders). Pure, read only by {@link ChannelBeltProbe}; the sampler never calls it, so it moves no terrain.
     *  It is a deliberate copy rather than a flag on {@code bed}, so the production arithmetic stays untouched. */
    double bedWithoutBar(int from,double side,double sigma,double nearest,double water,double depth,double hardness,double thalweg) {
        double exponent=1.6+3.4*hardness;int r=offset[from]/(STEPS+1);
        double strength=fallByCell[from]!=null||braidStrength[r]>=.35?0:Math.abs(side)*gateOf(r);
        if(thalweg==0) {
            if(strength<=0)return water-depth*(1-Math.pow(nearest,exponent));
            double shift=.32*strength,position=Math.signum(side)*nearest;
            double q=position>=shift?(position-shift)/(1-shift):(shift-position)/(1+shift);
            return water-depth*(1-Math.pow(Math.min(1,q),exponent));
        }
        double c=Noise.clamp(.32*strength*(side==0?0:Math.signum(side)*sigma)+thalweg*(1-strength),-.45,.45);
        double position=sigma*nearest,q=position>=c?(position-c)/(1-c):(c-position)/(1+c);
        return water-depth*(1-Math.pow(Math.min(1,q),exponent));
    }
    /** R414, RT-R10. Pools and riffles as a depth factor in the legacy range (a riffle about .6, a pool towards 1.6), read at the
     *  non-jumping parameter. Since RT-R10 the sites come from {@link BedRhythmLaw} (design 4.0 L4) drawn once per STEM
     *  and read at the stem arc, so they run across the reach joins: bend pools at the curvature maxima of the centreline, forced
     *  pools, and in the straight runs a renewal process (lognormal spacing, mean 6 W, CV .4), one riffle between each pair, each
     *  with its own size. It replaces the {@code sin^2} cycle at a fixed spacing per reach. Pools lie where the thalweg
     *  ({@link #thalweg}) is hard against a bank, on alternate sides (the alternate-bar physics). The caller tapers it out only
     *  where the stem begins or ends ({@link #rhythmJoin}). */
    public double poolRiffle(int from,double t) {
        return rhythm(from).poolRiffle(stemArc(from,t));
    }
    /** R414, RT-R10. How far the deepest line wanders towards the left bank at t, in half-widths: up to a quarter of the width, on
     *  the side of the nearest pool and crossing at the riffle between two pools on opposite banks (the sites of
     *  {@link #poolRiffle}), tapered to nothing only where the stem begins or ends, so two reaches of one stem meeting at a
     *  node agree about the bed. None on a fall reach or a braided one, which keep their sections. */
    public double thalweg(int from,double t) {
        if(fallByCell[from]!=null||braid(from)>=.35) return 0;
        return StemRhythm.THALWEG*rhythmJoin(from,t)*rapidCalm(from,t)*rhythm(from).side(stemArc(from,t));
    }
    /** R414. One away from a rapid, falling to zero at the edge of its window and staying there through it. A rapid is
     *  its own bed -- white water over a shallowed channel with its boulders on a block lattice (R396), each standing on
     *  the bed it is given -- so pools, steps and the wandering thalweg leave it as it was. They fade out over the twelve
     *  metres before the window rather than at it, so the bed does not step at the window's edge. Without this a pool
     *  one and a half times deep ran under the awash boulders at a window's first metre, a five metre step in the bed
     *  (LARGE, X65528 Z-10752). */
    public double rapidCalm(int from,double t) {
        var r=rapidByCell[from];if(r==null) return 1;
        double along=Noise.clamp(t,0,1)*reachMeters[from],first=r.startParameter()*reachMeters[from],last=r.endParameter()*reachMeters[from];
        double outside=along<first?first-along:along>last?along-last:0;
        return Noise.smooth(Noise.clamp(outside/12,0,1));
    }
    /** RT-R10. The bed rhythm of the stem that reach {@code from} belongs to, built on first use (a stem is a few thousand
     *  blocks of stations and a few hundred sites). A pure function of the network's stored fields, so a fresh and a reloaded planet,
     *  and any two chunks, read the same sites. */
    StemRhythm rhythm(int from) {
        int r=offset[from]/(STEPS+1);
        var cached=rhythmBySlot.get(r);
        if(cached!=null) return cached;
        synchronized(rhythmLock) {
            cached=rhythmBySlot.get(r);
            if(cached!=null) return cached;
            int head=r;
            while(stemPrev[head]>=0) head=stemPrev[head];
            // buildRhythm writes arcStartBySlot for every slot of the stem BEFORE the volatile sets below publish the rhythm, and a
            // reader reaches arcStartBySlot only after a volatile get of a non-null rhythm (stemArc), so the arc starts are safely visible.
            var built=buildRhythm(head);
            for(int cur=head;cur>=0;cur=stemNext[cur]) rhythmBySlot.set(cur,built);
            return built;
        }
    }
    /** RT-R10. Arc position (blocks) of {@code t} on reach {@code from}, measured along its stem from the head. */
    public double stemArc(int from,double t) {
        int r=offset[from]/(STEPS+1);
        rhythm(from);return arcStartBySlot[r]+Noise.clamp(t,0,1)*reachMeters[from];
    }
    /** RT-R10. One inside a stem, falling to zero over the first and last 8 percent of a reach only where the stem begins or ends
     *  (or the neighbour in the stem is a fall reach, which keeps its own section): the legacy taper at EVERY reach end broke the
     *  rhythm into one cycle per reach. */
    public double rhythmJoin(int from,double t) {
        int r=offset[from]/(STEPS+1);
        double tt=Noise.clamp(t,0,1),j=1;
        int prev=stemPrev[r],next=stemNext[r];
        if(prev<0||fallByCell[slotCell[prev]]!=null) j=Math.min(j,Noise.smooth(Noise.clamp(tt/.08,0,1)));
        else j=Math.min(j,confluenceEase(from,slotCell[prev],tt/.15));
        if(next<0||fallByCell[slotCell[next]]!=null) j=Math.min(j,Noise.smooth(Noise.clamp((1-tt)/.08,0,1)));
        else j=Math.min(j,confluenceEase(from,slotCell[next],(1-tt)/.15));
        return j;
    }
    /** RT-R10. The rhythm's weight at a reach join inside a stem, easing back to 1 from {@code u} = 0 (the join) to 1: where the reach
     *  that receives the stem has a different {@link #depthLimit} (a confluence: the stem's depth steps there), a pool of factor
     *  {@code F} would step the bed by {@code (F-1)} times the difference, so the rhythm is held down at the join by
     *  {@code w = 1 / (1 + (6 dD)^2)} ({@code dD} the depth difference in blocks): the extra step it adds is at most about
     *  {@code .05} block (at {@code dD = 1/6}) and falls off both ways. Symmetric in the two reaches, so both sides agree. */
    private double confluenceEase(int from,int other,double u) {
        double dD=Math.abs(chDepth[from]-chDepth[other]);
        double w=1/(1+36*dD*dD);
        return Noise.lerp(w,1,Noise.smooth(Noise.clamp(u,0,1)));
    }
    /** RT-R10. The bed rhythm of one stem: stations every sixteenth of each reach, the centreline curvature, width and water
     *  slope read at them, the law's sites on those. */
    private StemRhythm buildRhythm(int head) {
        int m=0;
        for(int cur=head;cur>=0;cur=stemNext[cur]) m++;
        int total=17+16*(m-1);
        double cw=grid.config.cellWidth();
        double[] arc=new double[total],px=new double[total],pz=new double[total],w=new double[total],zw=new double[total],gateIn=new double[total];
        int p=0,idx=0;double base=0;
        for(int cur=head;cur>=0;cur=stemNext[cur],idx++) {
            int c=slotCell[cur];arcStartBySlot[cur]=base;
            double len=reachMeters[c],width=2*chWidth[c]*spread(cur,braidStrength[cur]);
            boolean fall=fallByCell[c]!=null;
            double brake=1-Noise.smooth(Noise.clamp((braid(c)-.2)/.3,0,1));
            for(int k=idx==0?0:1;k<=16;k++) {
                double t=k/16.0;var pt=point(c,t);
                arc[p]=base+t*len;px[p]=pt.x()*cw;pz[p]=pt.z()*cw;w[p]=Math.max(2,width);zw[p]=pt.water();
                gateIn[p]=fall?-1:brake;
                p++;
            }
            base+=len;
        }
        // Curvature: heading change over the mean of the two segments, smoothed over five stations; a jump (a face seam) reads as straight.
        double[] h=new double[total-1],d=new double[total-1],raw=new double[total],kappa=new double[total];
        for(int i=0;i+1<total;i++) {
            double dx=px[i+1]-px[i],dz=pz[i+1]-pz[i];d[i]=Math.hypot(dx,dz);h[i]=Math.atan2(dz,dx);
        }
        for(int i=1;i+1<total;i++) {
            if(d[i-1]<1e-6||d[i]<1e-6||d[i-1]>2*cw||d[i]>2*cw) continue;
            double turn=h[i]-h[i-1];
            while(turn>Math.PI) turn-=2*Math.PI;
            while(turn<-Math.PI) turn+=2*Math.PI;
            raw[i]=turn/(.5*(d[i-1]+d[i]));
        }
        for(int i=0;i<total;i++) {
            double sum=0;int n=0;
            for(int j=Math.max(0,i-2);j<=Math.min(total-1,i+2);j++) {sum+=raw[j];n++;}
            kappa[i]=sum/n;
        }
        // Grade (blocks per block, positive down): the water slope over a window of about 2 W either side, zero on a fall reach.
        double[] grade=new double[total],gate=new double[total];
        int lo=0,hi=0;
        for(int i=0;i<total;i++) {
            double hw=Math.max(8,2*w[i]);
            while(lo<i&&arc[lo]<arc[i]-hw) lo++;
            if(hi<i) hi=i;
            while(hi<total-1&&arc[hi]<arc[i]+hw) hi++;
            double run=arc[hi]-arc[lo];
            grade[i]=gateIn[i]<0||run<=1e-6?0:Math.max(0,(zw[lo]-zw[hi])/run);
            double steep=Noise.smooth(Noise.clamp((grade[i]-.025)/.05,0,1));
            gate[i]=gateIn[i]<0?0:steep*gateIn[i];
        }
        long key=slotCell[head];
        var sites=BedRhythmLaw.pools(seed,key,arc,kappa,w,BedRhythmLaw.Boulders.NONE);
        var steps=BedRhythmLaw.steps(seed,key,arc,grade,w,BedRhythmLaw.Boulders.NONE);
        return new StemRhythm(key,sites,steps,arc,gate,arc[total-1]);
    }
    /** R414, RT-R10. Boulder steps and plunge pools on a steep reach: the crests are the law's ({@link BedRhythmLaw#steps}:
     *  height 1-2 blocks lognormal, spacing {@code H / (c S)} with {@code c} drawn in 1-2, never a fixed period), each crest shallow
     *  (.55 of the depth) and a plunge pool (up to 1.5) scoured just below it, shoaling back up to the next crest. A depth factor, one on
     *  a gentle reach. The drop into each pool is a smoothstep over at least a metre and a fifth, so it is steep but never
     *  a jump by refinement; the minimum depth the caller keeps is below every crest, so the core stays wet. */
    public double stepPool(int from,double t) {
        if(fallByCell[from]!=null) return 1;
        return rhythm(from).stepFactor(stemArc(from,t));
    }
    /** RT-5. The step crests that fall on reach {@code from}, in REACH arc coordinates (blocks from the reach's start, as
     *  {@code t x reachLength}): the very crests of {@link #stepPool}'s depth factor (RT-R10's {@link BedRhythmLaw#steps}, drawn once per
     *  stem), each with its height, the keystone-less sill index, its {@code H / (L S)} and the crest line the law drew across the channel
     *  (so a line of boulders on it curves). None on a fall reach. A pure function of the stored fields, as the rhythm is. */
    public java.util.List<BedRhythmLaw.Step> stepCrests(int from) {
        if(fallByCell[from]!=null) return java.util.List.of();
        var r=rhythm(from);
        double a=stemArc(from,0),b=stemArc(from,1);
        var out=new java.util.ArrayList<BedRhythmLaw.Step>();
        for(var st:r.steps) {
            if(st.s()<a) continue;
            if(st.s()>=b) break;
            out.add(new BedRhythmLaw.Step(st.s()-a,st.height(),st.keystone(),st.line(),st.ratio(),st.windowLo()-a,st.windowHi()-a));
        }
        return out;
    }
    /** Ground beyond the channel edge: the containment bank, and on floodplain reaches a natural levee.
     *
     *  The bank is the sampler's old raise-only blend, moved here unchanged. The levee is what overbank floods
     *  build: the flow leaves the channel, slows at once and drops its coarsest suspended load right at the
     *  bank, so a ridge stands highest beside the channel and slopes away to the backswamp behind it. Driven by
     *  the interpolated floodplain field and ending exactly where the bank blend ends, so it is continuous at
     *  the channel edge, at the far edge, and across a nearest-reach flip. */
    public static double bank(double h,double nearest,double flood,double bankWater,int seaLevel) {return bank(h,nearest,flood,bankWater,seaLevel,h);}
    /** @param ground the higher of the sampled ground and the coarse field under it: where both are under the sea the
     *  column is the sea's, not a hollow beside the river (R252). */
    public static double bank(double h,double nearest,double flood,double bankWater,int seaLevel,double ground) {
        return bank(h,nearest,flood,bankWater,seaLevel,ground,1);
    }
    /** The production bank with a continuous sediment/alluvium/confinement support weight.
     * Only the depositional levee changes; containment keeps its exact historical profile. */
    public static double bank(double h,double nearest,double flood,double bankWater,int seaLevel,double ground,double overbankSupport) {
        // R196. A bank holds a river IN. Where the river's own surface has come down to the level of the water
        // it is flowing into, there is nothing left to hold — the two are one body and the ground between them
        // is supposed to be the way through. Raising it to bankWater+1 regardless builds a one block lip around
        // the river's own outlet: the last reach ends at the mouth and project() clamps the parameter there, so
        // every column past the end still takes the bank and the lip closes round the end of the river in a
        // horseshoe. Measured on seed 847 SMALL, this is what sealed the one marine mouth of twelve whose water
        // never joined the sea: a ridge at Y64 with the sea at Y63, sixty-six blocks from open water.
        //
        // Only where the grade IS the receiving level, which for a whole-block grade means a one block ramp.
        // Three blocks was tried first and it reaches too far inland: a lowland floodplain sits within three
        // blocks of the sea for tens of kilometres, and thinning its containment there cost 134 of 276 probed
        // reaches their levee ridge. The levee itself is deliberately NOT scaled by this for the same reason.
        double contain=Noise.smooth(Noise.clamp(bankWater-seaLevel,0,1));
        double bank=Noise.smooth(Noise.clamp((nearest-1.3)/(1.2+.95*flood),0,1));
        // R252. Nor does a bank or a levee stand up out of the sea. Ground already under the water the river has run
        // into is the sea floor, and the river's water is the sea's there: raised to a bank round the last reach, the
        // envelope drew a ring of land round the reach's end in the open water off every mouth, and a levee strip
        // following the channel out across a shallow shelf. Faded over the metre and a half below the waterline, so
        // the ground at the shore keeps its bank and nothing steps; and judged on the coarse field (bilinear, which
        // cannot undershoot its cells) as well as the sampled ground, because a hollow the regional relief dips under
        // sea level beside an inland river is not sea, and unbanked it opened as a pair of crescent pools either side
        // of the channel.
        double dry=Noise.smooth(Noise.clamp((Math.max(h,ground)-seaLevel+1.5)/1.5,0,1));
        double result=Noise.lerp(h,Noise.lerp(Noise.lerp(h,Math.max(h,bankWater+1),contain),h,bank),dry);
        double crest=leveeCrest(flood)*(Double.isFinite(overbankSupport)?Noise.clamp(overbankSupport,0,1):0);
        if(crest<=0||dry<=0)return result;
        double rise=Noise.smooth(Noise.clamp((nearest-1)/.25,0,1)),fall=1-Noise.smooth(Noise.clamp((nearest-1.4)/(1.1+.95*flood),0,1));
        // A tapered bank or a sea outlet can be lower than bankfull. A trace of
        // sediment must not fill that entire gap when the supply crosses zero.
        // Scale only missing fill with the supported fraction of a full crest.
        double full=bankWater+1;
        double base=result<full?Noise.lerp(result,full,crest/MAX_LEVEE_CREST):full;
        double levee=base+crest*(1-.6*Noise.smooth(Noise.clamp((nearest-1.25)/(1.25+.95*flood),0,1)));
        return Noise.lerp(result,Math.max(result,levee),rise*fall*dry);
    }
    /** R407. The containment part of {@link #bank} alone, for a reach that is not the nearest: the ground raised to hold
     *  the reach's water a block over it inside the bank band and faded out by {@link #BANK_REACH}, with the same
     *  exceptions where the river has reached the sea and where the ground is the sea's. Raise-only. */
    public static double bankHold(double h,double nearest,double bankWater,int seaLevel,double ground) {
        double contain=Noise.smooth(Noise.clamp(bankWater-seaLevel,0,1));
        double hold=1-Noise.smooth(Noise.clamp((nearest-1.3)/(BANK_REACH-1.3),0,1));
        double dry=Noise.smooth(Noise.clamp((Math.max(h,ground)-seaLevel+1.5)/1.5,0,1));
        return Noise.lerp(h,Math.max(h,bankWater+1),contain*hold*dry);
    }
    /** Where a reach's bank lets go of the ground, in half-widths: the bank blend's own end with no floodplain. */
    public static final double BANK_REACH=2.5;
    private static final double MAX_LEVEE_CREST=2.6;
    /** Levee crest above the bankfull plain, metres; zero off floodplain reaches. The floodplain field is
     *  bilinear over cells of which only the channel cells carry a value, so at a floodplain reach it reads
     *  about half the reach's own floodiness; the ramp is set against the field, not the reach value. */
    public static double leveeCrest(double flood) {return MAX_LEVEE_CREST*Noise.smooth(Noise.clamp((flood-.08)/.3,0,1));}
    /** Support for an overbank ridge from stored transport, existing alluvium and usable valley floor.
     * This bounded procedural weight is not a sediment-volume budget. A bare rock corridor, a fully
     * confined channel or a reach receiving no sediment cannot acquire a fresh ridge merely because
     * its discharge is large. DEP_MIN is the existing floodplain deposit-depth reference, in metres.
     * The caller interpolates this cell field before sampling, never a nearest-reach value. */
    static double leveeSupport(double load,double carry,double deposit,double openFraction) {
        if(!(load>0)||!(deposit>0)||!Double.isFinite(load)||!Double.isFinite(carry)
                ||!Double.isFinite(deposit)||!Double.isFinite(openFraction))return 0;
        double supplied=1/(1+Math.max(0,carry)/load);
        double alluvium=deposit/(deposit+org.realisticworldgen.planet.riverform.ValleyFloorLaw.DEP_MIN);
        return supplied*alluvium*Noise.clamp(openFraction,0,1);
    }
    /** Existing hydraulic-geometry confinement, retained as a pre-landform support proxy.
     * Relief is the measured valley shoulder height above river stage; uplift is the smaller
     * young-range correction already used when deriving channel width and depth. */
    static double leveeOpenFraction(double relief,double uplift) {
        if(!Double.isFinite(relief)||!Double.isFinite(uplift))return 0;
        return 1-Math.max(Noise.clamp(relief/90,0,1),.6*Noise.clamp(uplift/70,0,1));
    }
    /** Routed sediment per unit discharge, 0 for a clear stream to 1 for a load-choked one. */
    public static double load(Drainage drainage,int cell) {
        return Noise.clamp((drainage.sediment(cell)/Math.max(.05,drainage.accumulation(cell))-.15)/.85,0,1);
    }
    private static double volume(Waterfall fall) {return Noise.clamp(Math.log1p(fall.discharge())/6,0,1);}
    /** Heads are reaches no traced channel flows into. The order of the tests is the order of confidence: a
     *  lake outlet is certain, snow at the head is a climate fact, a spring needs the aquifer model to say the
     *  water table meets the surface, a wetland needs standing wet ground, and anything left is fed by runoff. */
    private void classifySources(Drainage drainage,LakeGraph lakes,Geology geology,float[] temperature,float[] moisture,int[] upstream) {
        // hunk "RR-9 sources": the headwaters law has the full taxonomy of 3.2; with the switch off the five legacy kinds, bit for bit.
        if(headwaters) headSlope=new float[grid.count];
        double bar=headwaters?HydraulicLaw.bar(grid.config.riverDensity()):0;
        for(int i=0;i<grid.count;i++) {
            if(offset[i]<0||upstream[i]>=0&&offset[upstream[i]]>=0)continue;
            boolean lakeFed=lakeFed(grid,drainage,lakes,i);
            int to=drainage.downstream(i);
            double slope=Math.max(0,drainage.spill(i)-drainage.spill(to))/Math.max(8,reachMeters[i]);
            Source kind;
            if(!headwaters) {
                kind=lakeFed?Source.LAKE
                    :temperature[i]<=SNOWLINE?Source.SNOWMELT
                    :geology.springPotential(i)>=SPRING?Source.SPRING
                    :moisture[i]>=WETLAND&&slope<.01?Source.WETLAND
                    :Source.RUNOFF_UPLAND;
            } else {
                int up=upstream[i];
                double sUp=up<0?slope:Math.max(0,drainage.spill(up)-drainage.spill(i))/Math.max(8,grid.config.cellWidth());
                double gw=geology.groundwater(i),sp=geology.springPotential(i),perm=geology.province(i).permeability;
                boolean carbonate=geology.province(i)==Geology.Province.CARBONATE||geology.dolomitisation(i)>=.5;
                double arid=Noise.smooth(Noise.clamp((.38-moisture[i])/.26,0,1));
                double runoff=HydraulicLaw.runoffShare(drainage.accumulation(i),bar),share=runoff;
                if(lakeFed) {kind=Source.LAKE;share=1;}
                else if(temperature[i]<=GLACIER_LINE) {kind=Source.GLACIER;share=.5;}
                else if(temperature[i]<=SNOWLINE) kind=Source.SNOWMELT;
                else if(carbonate&&(gw>=KARST_GROUNDWATER||sp>=.3)&&RiverMath.unit(seed,i,0,0x4B)<.4) {kind=Source.KARST_SPRING;share=Math.min(.9,.6+.3*gw);}
                else if(sp>=SPRING_HW) {kind=Source.SPRING;share=.25+.5*perm;}
                else if(sUp/Math.max(slope,1e-4)>=3&&gw>=.2) {kind=Source.BREAK_SPRING;share=.2+.4*perm;}
                else if(moisture[i]>=WETLAND&&slope<.01) {kind=Source.WETLAND;share=.15;}
                else if(moisture[i]>=.6&&gw>=SEEP_GROUNDWATER&&slope<.015) {kind=Source.SEEP;share=.10;}
                else if(arid>=.5) kind=Source.DRY_GULLY;
                else kind=Source.RUNOFF_UPLAND;
                headSlope[i]=(float)sUp;
                if(rampScale[i]>0) emergent[i]=(float)Math.max(runoff,Math.min(1,share));
            }
            source[i]=(byte)kind.ordinal();
        }
    }
    /** RR-9. Whether the ground under a head climbs at {@code S_up >= .05}: where a spring or karst head is an amphitheatre against a slope
     *  rather than a flat seep. Always true with the headwaters switch off (the legacy spring is an amphitheatre). */
    public boolean headOnSlope(int cell) {return !headwaters||headSlope[cell]>=.05;}
    /** RR-9. {@code S_up} of a head (the fall of the spill surface over the link from its largest inflow cell), 0 with the switch off. */
    public double headUphillSlope(int cell) {return headwaters?headSlope[cell]:0;}
    private float[] headSlope;
    /** Source thresholds, calibrated against the distributions printed by ChannelSourceTests. A seasonal snowpack
     *  that dominates a stream's water lies well below the line where glaciers survive (Glaciation's -.28);
     *  springPotential is zero at nine heads in ten, so any clearly positive value marks a real spring. */
    static final double SNOWLINE=-.2,SPRING=.5,WETLAND=.72,GLACIER_LINE=-.28,
        /** RR-9 calibration (3.2 allows ONE step of .05 once): karst groundwater .35 -> .30, contact spring .5 -> .45 (headwaters branch only; SPRING stays for the legacy law), seep groundwater .25 -> .20. */
        KARST_GROUNDWATER=.30,SPRING_HW=.45,SEEP_GROUNDWATER=.20;
    public double depthLimit(int from) {return chDepth[from];}
    /** The next reach of this stem, excluding tributary mouths and breaks in the network. */
    int stemSuccessor(int from) {
        int slot=offset[from];
        if(slot<0) return -1;
        int next=stemNext[slot/(STEPS+1)];
        return next<0?-1:slotCell[next];
    }
    public double floodiness(int from) {return chFlood[from];}
    public double reachLength(int from) {var grown=bigCurve(from);return grown==null?reachMeters[from]:grown.length*grid.config.cellWidth();}
    public boolean wideScan(int cell) {return wideScan[cell]||wideValleys();}
    /** R418. Whether the sampler's reach scan at a cell must reach three cells rather than two now that no valley term is
     *  read there: only what the channel itself reaches -- its core, bank band and escarpment support -- which the stamp
     *  alone covers (wide reaches and the neighbourhoods of falls), not the valley radius the whole preset once needed. */
    public boolean channelScanWide(int cell) {return wideScan[cell];}
    /** R418. Whether a reach's upstream end is a head (nothing traced feeds it), and whether its downstream end runs on into
     *  nothing traced (the sea, a lake, the ground): where the ground held round it must end square past the end rather
     *  than round it in a disc, which drew every head and terminal end as a capsule. */
    public boolean headStart(int from) {return form.start[offset[from]/(STEPS+1)]!=ValleyForm.FED;}
    public boolean openEnd(int from) {byte end=form.end[offset[from]/(STEPS+1)];return end==ValleyForm.SEA||end==ValleyForm.TERMINAL;}
    /** R171. The reach's hydraulic fall per metre. */
    public double gradient(int from) {return gradient[from];}
    /** R171. How much this reach is a stream on a low-gradient upland, zero to one. */
    public double plateau(int from) {return plateauField[from];}
    /** R171. How much this reach is a plateau stream now cutting down into its own meanders, zero to one. */
    public double entrenchment(int from) {return entrench[from];}
    /** Traced channel length over the straight-line distance between its two nodes: one for a ruler, more for a
     *  winding river. Measured on the displaced centreline the sampler actually cuts, not on the polyline. */
    public double sinuosity(int from) {
        int base=offset[from];double length=0,px=0,pz=0;
        int steps=8*STEPS;
        for(int j=0;j<=steps;j++) {
            var p=point(from,(double)j/steps);
            if(j>0)length+=Math.hypot(p.x()-px,p.z()-pz);
            px=p.x();pz=p.z();
        }
        double chord=Math.hypot(x[base+STEPS]-x[base],z[base+STEPS]-z[base]);
        return chord<1e-9?1:length/chord;
    }
    /** Braiding is suppressed on fall reaches so every waterfall, gorge and spray formula sees unchanged geometry. */
    public double braid(int from) {return fallByCell[from]!=null?0:braidStrength[offset[from]/(STEPS+1)];}
    public double bend(int from,double t) {
        var grown=bigCurve(from);if(grown!=null)return Math.abs(grown.bend(t));
        int r=offset[from]/(STEPS+1);
        var e=smallEntry(r);
        if(e!=null) return Math.min(1,Math.abs(e.lateral(Noise.clamp(t,0,1)))/Math.max(MEANDER_CAP*.35,amp[r]));
        return amp[r]==0?0:Math.abs(legacyLateral(r,Noise.clamp(t,0,1)))/amp[r];
    }
    /** The bar and island lift under a column, read at the non-jumping parameter.
     *
     *  Both lenses are keyed on distance along the reach, and the hard projection parameter jumps at a polyline
     *  vertex by up to a segment — sixty metres on a LARGE reach. Against an island wavelength of a few hundred
     *  metres that is a fifth of a cycle, so a whole island appeared or vanished between two adjacent columns:
     *  measured as a lift of 0.93 at one-metre spacing that did NOT fall at a quarter of a metre (0.95), which is a
     *  jump and not a slope. It had been doing so unseen, because the probe that walks it only runs on reaches
     *  that reach full anastomosing strength and until now the test found none. The same cure as gradeAt, for the
     *  same reason; fall reaches carry no bars or islands, so they keep the plain parameter. */
    public double barLiftAt(int from,long projection,double gx,double gz,double distance,double widthEff) {
        return barLift(from,fallByCell[from]!=null?parameter(projection):softParameter(from,projection,gx,gz),distance,widthEff);
    }
    /** Emergent gravel bars inside a widened braided envelope; never on fall reaches, never at the wetted margins. */
    public double barLift(int from,double t,double distance,double widthEff) {
        int r=offset[from]/(STEPS+1);
        if(fallByCell[from]!=null)return 0;
        return Math.max(braidBar(from,r,t,distance,widthEff),island(from,r,t,distance,widthEff));
    }
    /** RT-19. {@link #barLift(int,double,double,double)} with the side of the centreline the column lies on ({@code +1} or {@code -1}):
     *  on a BRAIDED station of the {@link BraidPlan} the bars are the L2 point process of {@link BraidReach} laid on the plan's
     *  envelope (a bar belongs to one bank or the other, so the side matters); elsewhere, and where the plan tapers out, the legacy
     *  lens and island. {@code side == 0} is the legacy answer. */
    public double barLift(int from,double t,double distance,double widthEff,double side) {
        double legacy=barLift(from,t,distance,widthEff);
        if(side==0||fallByCell[from]!=null)return legacy;
        var plan=braidPlan();
        if(plan==null||!(plan.any()||plan.anyMulti()))return legacy;
        int r=offset[from]/(STEPS+1),base=r*RiverTypes.STATIONS;
        double lift=0,keep=1;
        for(var mode:BRAID_MODES) {
            float[] stations=planStations(plan,mode);
            double station=BraidReach.stationHalf(stations,base,t);
            if(station<BraidReach.MIN_HALF) continue;
            var reach=multiReach(mode).computeIfAbsent(from,f->BraidReach.build(seed,f,stations,base,reachMeters[f],chWidth[f],plan.phi[r],mode,
                    bigCurve(f)==null?null:s->optionalBraidEnvelope(f,stations,base,s/reachMeters[f])));
            lift=Math.max(lift,reach.lift(t*reachMeters[from],side*distance));
            // where the run tapers out the legacy lens fades in, so a reach never loses its bars at a type change
            keep=Math.min(keep,1-Noise.smooth(Noise.clamp(station/(2*BraidReach.MIN_HALF),0,1)));
        }
        return Math.max(lift,legacy*keep);
    }
    /** RT-25b. The plan's station envelopes of a field: braid bars (RT-19), the islands of ANASTOMOSING stations, the mid bars of WANDERING ones. */
    private static float[] planStations(BraidPlan plan,BraidReach.Mode mode) {
        return switch(mode) {case BRAID->plan.half;case ARMS->plan.armHalf;case WANDER->plan.wanderHalf;};
    }
    private java.util.concurrent.ConcurrentHashMap<Integer,BraidReach> multiReach(BraidReach.Mode mode) {
        return switch(mode) {case BRAID->braidReaches;case ARMS->armReaches;case WANDER->wanderReaches;};
    }
    /** RT-19, RT-25b. The envelope the sampler cuts the bed for: the legacy braid spread, widened on a BRAIDED, ANASTOMOSING or WANDERING
     *  station of the plan to the plan's half-envelope (type and valley-floor room, varying along the reach), never above the scan's
     *  completeness cap. */
    public double sampledEnvelope(int from,double t,double channelWidth) {
        double legacy=effectiveWidth(from,channelWidth);
        if(fallByCell[from]!=null)return legacy;
        var plan=braidPlan();
        if(plan==null||!(plan.any()||plan.anyMulti()))return migrationEnvelope(from,t,channelWidth,legacy);
        int r=offset[from]/(STEPS+1),base=r*RiverTypes.STATIONS;
        double best=legacy;
        for(var mode:BRAID_MODES) {
            float[] stations=planStations(plan,mode);
            if(BraidReach.stationHalf(stations,base,t)<=0) continue;
            double e=optionalBraidEnvelope(from,stations,base,t);
            best=Math.max(best,Math.min(braidCap(from),e));
        }
        return migrationEnvelope(from,t,channelWidth,best);
    }
    /** Side channels follow the same migrated axis and may use only its remaining tested floor room. */
    private double migrationEnvelope(int from,double t,double channelWidth,double envelope) {
        var grown=bigCurve(from);
        return grown==null?envelope:Math.max(channelWidth,Math.min(envelope,.9*grown.room(t)));
    }
    /** The same constrained optional envelope feeds both terrain ownership and actual bar/island patterns. */
    double optionalBraidEnvelope(int from,float[] stations,int base,double t) {
        double raw=BraidReach.envelope(seed,from,stations,base,reachMeters[from],Noise.clamp(t,0,1)*reachMeters[from]);
        var grown=bigCurve(from);
        return grown==null?raw:Math.min(raw,Math.min(grown.optionalEnvelopeCap,.9*grown.room(t)));
    }
    /** RT-19. The most a braided envelope may reach on this reach: the scan's completeness bound, {@code WIDE_CAP} cells where the
     *  build stamped the reach wide (the legacy envelope already past {@code NEAR_CAP}) and {@code NEAR_CAP} cells elsewhere. */
    public double braidCap(int from) {
        var grown=bigCurve(from);if(grown!=null)return grown.optionalEnvelopeCap;
        int r=offset[from]/(STEPS+1);
        double cw=grid.config.cellWidth(),legacy=Math.max(chWidth[from],downstreamWidth[from])*spread(r,braidStrength[r]);
        return cw*(legacy>cw*NEAR_CAP||wideValleys()?WIDE_CAP:NEAR_CAP);
    }
    private java.util.function.Supplier<BraidPlan> braidSource;
    private volatile BraidPlan braidPlan;
    private final java.util.concurrent.ConcurrentHashMap<Integer,BraidReach> braidReaches=new java.util.concurrent.ConcurrentHashMap<>(),
            armReaches=new java.util.concurrent.ConcurrentHashMap<>(),wanderReaches=new java.util.concurrent.ConcurrentHashMap<>();
    /** RT-19. The model hands the network the way to build its braid plan once the planet is finished; before that (and in a bare
     *  network) every braid answer is the legacy one. */
    public void attachBraid(java.util.function.Supplier<BraidPlan> source) {braidSource=source;braidPlan=null;braidReaches.clear();armReaches.clear();wanderReaches.clear();}
    /** The braid plan, built on first use (once, under the lock), or null when none is attached. */
    public BraidPlan braidPlan() {
        var plan=braidPlan;
        if(plan!=null||braidSource==null)return plan;
        synchronized(this) {
            if(braidPlan==null)braidPlan=braidSource.get();
            return braidPlan;
        }
    }
    /** Anastomosing islands: long, stable, vegetated ground standing a block proud of the water between a kept
     *  centre thread and the outer threads. Unlike a braid bar the island is the SAME ground for many channel
     *  widths — a braided river rebuilds its bars every flood, an anastomosing one keeps its islands for
     *  centuries because roots and cohesive mud hold them — so the cycle is several times longer and the lens
     *  fills most of it. The band keeps clear of the centreline for the same reason bars do. */
    private double island(int from,int r,double t,double distance,double widthEff) {
        double a=anastomosis[r];
        if(a<.3)return 0;
        double lambda=Noise.clamp(widthEff*9,80,1400),cycle=t*reachMeters[from]/lambda+1.3*phase[r]/(2*Math.PI);
        double lens=Noise.smooth(Noise.clamp((.5+.5*Math.sin(2*Math.PI*cycle)-.12)/.3,0,1));
        if(lens<=0)return 0;
        double stretched=.46+(distance/widthEff-.46)/lens;
        double band=Noise.smooth(Noise.clamp((stretched-.3)/.1,0,1))*(1-Noise.smooth(Noise.clamp((stretched-.58)/.1,0,1)));
        return Noise.clamp((a-.3)/.4,0,1)*lens*band;
    }
    private double braidBar(int from,int r,double t,double distance,double widthEff) {
        double b=braidStrength[r];
        if(b<.35)return 0;
        double lambda=Noise.clamp(widthEff*3,24,220),along=t*reachMeters[from]/lambda;
        // Advance the bar cycle by the phase so one whole bar occupies one unit interval of `cycle`.
        double cycle=along+2.1*phase[r]/(2*Math.PI);
        // One crest height per bar, and the index has to change where the bar VANISHES. Keyed on
        // floor(along) it stepped in the middle of a bar and printed a hard line straight across it; the
        // quarter-turn offset puts the change at the along-channel minimum, where the lens is already zero.
        double crest=.72+.28*Noise.unit(seed*0x51AF3B4E9D21C6F5L^((long)from<<20)^(long)Math.floor(cycle+.25));
        // Bars occupy a flanking band only: the thalweg stays fully cut so the main thread is always
        // navigable and every centreline invariant keeps height below the water plane.
        double rel=distance/widthEff;
        // A bar is lenticular — widest at its midpoint, tapering to a point at both ends. That shape needs
        // the cross-channel extent COUPLED to the along-channel profile. The former band(rel)*profile(along)
        // was a separable tensor product, which draws a rectangle with straight axis-parallel edges by
        // construction, and that is exactly how they read on the maps. Stretching the cross-channel
        // coordinate about the band's centre by the along-channel profile narrows the bar toward each end
        // and leaves a full bar bit-identical to the old one, so it is never wider or taller than before and
        // every containment invariant that held for the old band still holds.
        double lens=Noise.smooth(Noise.clamp((.5+.5*Math.sin(2*Math.PI*cycle)-.35)/.4,0,1));
        if(lens<=0)return 0;
        double stretched=.435+(rel-.435)/lens;
        double band=Noise.smooth(Noise.clamp((stretched-.25)/.15,0,1))
                *(1-Noise.smooth(Noise.clamp((stretched-.62)/.16,0,1)));
        return Noise.clamp((b-.35)/.65,0,1)*lens*band*crest;
    }
    /** Most specific physical trigger labels the knickpoint; unconsolidated ALLUVIUM never holds a lip.
     * The drop window search must stay cause-independent: relabeled hard-rock cells must keep identical geometry. */
    private Cause cause(int from,int to,Drainage drainage,Geology geology,float[] temperature,float[] uplift,float[] age,byte[] boundary) {
        var rock=geology.province(from);
        if(rock==Geology.Province.ALLUVIUM)return null;
        if(drainage.accumulation(to)>=6*drainage.accumulation(from)&&nodeGrade[from]-nodeGrade[to]>=15&&temperature[from]<=0)return Cause.HANGING_VALLEY;
        if(boundary[from]!=PlateSystem.Boundary.PASSIVE.ordinal()&&Math.abs(uplift[from]-uplift[to])>=25)return Cause.FAULT_SCARP;
        if(geology.province(to)==Geology.Province.VOLCANIC&&age[to]<.35||uplift[from]>=30&&age[from]<.35&&boundary[from]==PlateSystem.Boundary.PASSIVE.ordinal())return Cause.DAM;
        if(temperature[from]<=-.15)return Cause.GLACIAL;
        if(rock.hardness>=LIP_HARDNESS)return Cause.RESISTANT;
        // R171/R185: the edge of a plateau holds a lip because the stream above it is graded to the plateau and
        // the one below is graded to the lowland, whatever the rock is made of. Tested LAST so it only ever
        // ADDS falls and never relabels one the tests above already explained.
        return entrench[from]>=RIM_LIP?Cause.PLATEAU_RIM:null;
    }
    /** Waterfall selection bars. Deliberately generous: falls are meant to be common and the tall ones are meant
     *  to be the landmark of the region they stand in.
     *
     *  FALL_FLOW was 8 and FALL_NODE_DROP 6, which between them threw away the steep headwater streams that carry
     *  most real falls, and MAX_DROP was 80, which truncated exactly the drops worth walking to. MIN_DROP stays
     *  above the two to five metre band buildRapids owns, so the two populations never compete for one
     *  knickpoint. LIP_HARDNESS is the rock bar for a RESISTANT lip: limestone at .52 holds one in nature, every
     *  travertine cascade is one, and the old .65 bar excluded it; unconsolidated ALLUVIUM is still refused
     *  outright by cause(). */
    static final double FALL_FLOW=4,FALL_NODE_DROP=4,LIP_HARDNESS=.5;
    /** How entrenched a reach must be before the plateau rim itself is accepted as the thing holding the lip. */
    static final double RIM_LIP=.4;
    static final int MIN_DROP=6;
    /** How much of a candidate window's fall has to happen in the steepest half of its grade steps.
     *
     *  A waterfall is a CONCENTRATED drop, not an accumulated one, and nothing in the search said so. The old
     *  fixed forty metre window hid that by being too short to accumulate much; searching an eighty-four metre
     *  window as well exposed it, because a reach descending a uniform six metres per grade step accumulates
     *  forty-eight metres across that window and is a thirty-three degree slope, not a sheet. Measured on seed
     *  847 SMALL at cell 51005: a reach falling 131 m to 80 m in nine even steps, which the window search would
     *  happily have called a forty metre fall. A single step and a tiered cascade both clear this bar; a planar
     *  slope cannot, because its steepest half is half of it. */
    private static final double CONCENTRATION=.75;
    /** Mean share of a reach's own fall that a physically caused lip concentrates at the knickpoint. */
    private static final double KNICK_SHARE=.7;
    /** Drop windows searched at every reach, in metres. One fixed 40 m window found only knickpoints whose whole
     *  drop happened to be concentrated at that scale; a short, a medium and a long window find the tight bedrock
     *  step and the long escarpment plunge with the same code. */
    private static final int[] FALL_WINDOWS={18,40,84};
    private List<Waterfall> buildWaterfalls(long seed,Drainage drainage,Geology geology,int[] lakeAtGrade,float[] temperature,float[] uplift,float[] age,byte[] boundary) {
        var candidates=new ArrayList<FallCandidate>();
        int maxDrop=PlanetModel.MAX_TERRAIN_Y-grid.config.seaLevel();
        for(int from=0;from<offset.length;from++) {
            if(!contains(from)||drainage.accumulation(from)<FALL_FLOW)continue;
            // The reach only has to have room for a fall SOMEWHERE along it. Testing its downstream NODE against
            // the waterline, which is what this did, threw away exactly the reaches that fall furthest: on a
            // small planet a river drops from a hundred and thirty metres to the sea inside one reach, and five
            // of the fourteen largest node drops on seed 847 SMALL carried no fall at all for this reason, with
            // nothing wrong with them above the coast. What actually has to stand above the waterline is the
            // plunge pool, which is the candidate's own BOTTOM, and that is where the test now is.
            int to=drainage.downstream(from);
            if(nodeGrade[from]-nodeGrade[to]<FALL_NODE_DROP||nodeGrade[from]<=grid.config.seaLevel()+2+MIN_DROP)continue;
            Cause cause=lipCause[from]==0?null:Cause.values()[lipCause[from]-1];if(cause==null)continue;
            int base=offset[from]/(STEPS+1)*(gradeSteps+1);boolean lake=false;
            for(int j=0;j<=gradeSteps;j++)if(lakeAtGrade[base+j]>=0) {lake=true;break;}
            if(lake)continue;
            double length=reachMeters[from];
            double hardness=geology.province(from).hardness;
            double[] stepDrops=new double[gradeSteps];
            // Soft-rock causes cap below the .65 hardness floor so they never outrank a resistant lip of
            // equal drop and discharge; relabeled hard-rock lips keep their resistant score so the
            // pre-existing population ranks identically.
            double strength=switch(cause) {
                case RESISTANT->hardness;
                case FAULT_SCARP->.5+.12*Noise.clamp(Math.abs(uplift[from]-uplift[to])/120,0,1);
                case HANGING_VALLEY->.5+.12*Noise.clamp((drainage.accumulation(to)/drainage.accumulation(from)-4)/32,0,1);
                case DAM->.56;
                case GLACIAL->.5+.12*Noise.clamp(-temperature[from],0,1);
                case PLATEAU_RIM->.5+.12*Noise.clamp((entrench[from]-RIM_LIP)/(1-RIM_LIP),0,1);
            };
            if(hardness>=LIP_HARDNESS)strength=Math.max(strength,hardness);
            FallCandidate best=null;
            for(int metres:FALL_WINDOWS) {
                // One step of slack at each end rather than three at the tail: on a coarse grade grid — twelve
                // steps on SMALL against sixty-one on LARGE — the old bound cost a fifth of every reach, and it
                // is the small presets that most need the whole of one.
                int window=Math.clamp((int)Math.ceil(metres/(length/gradeSteps)),2,gradeSteps-3);
                for(int j=1;j+window<=gradeSteps-1;j++) {
                    int top=(int)Math.floor(water[base+j]),bottom=(int)Math.floor(water[base+j+window]),drop=top-bottom;
                    if(bottom<=grid.config.seaLevel()+2)continue;
                    // R185: no constant ceiling. The only bound is the playable column, and what actually
                    // limits a fall is the relief the reach falls through — the drop is read out of the reach's
                    // own solved grade, which cannot exceed the ground it descends. The old MAX_DROP of 80 m
                    // truncated exactly the falls worth walking to.
                    if(drop<MIN_DROP||drop>maxDrop||!concentrated(base,j,window,drop,stepDrops))continue;
                    // Superlinear in the drop, so where two candidates compete for the same stretch of river the
                    // TALLER one wins rather than the one that merely carries more water. The thinning below keeps
                    // one fall per neighbourhood and this is what decides which one that is.
                    double score=Math.pow(drop,1.35)*Math.log1p(drainage.accumulation(from))*strength*(.85+.3*Noise.unit(seed+from*937L));
                    if(best==null||score>best.score)best=new FallCandidate(from,j,j+window,top,bottom,score,length,cause);
                }
            }
            if(best!=null)candidates.add(best);
        }
        candidates.sort(Comparator.comparingDouble(FallCandidate::score).reversed().thenComparingInt(FallCandidate::from));
        var selected=new ArrayList<Waterfall>();var bins=new HashMap<Long,List<Waterfall>>();
        double spacing=fallSpacing();
        for(var c:candidates) {
            double t=(double)c.step/gradeSteps;var p=point(c.from,t);int face=grid.face(c.from);
            int bx=(int)Math.floor(p.x*grid.config.cellWidth()/spacing),bz=(int)Math.floor(p.z*grid.config.cellWidth()/spacing);boolean near=false;
            for(int dz=-1;dz<=1&&!near;dz++)for(int dx=-1;dx<=1;dx++) {
                var prior=bins.get(bin(face,bx+dx,bz+dz));if(prior==null)continue;
                for(var fall:prior)if(Math.hypot(p.x-fall.x,p.z-fall.z)*grid.config.cellWidth()<spacing) {near=true;break;}
            }
            if(near)continue;
            int drop=c.top-c.bottom,base=offset[c.from]/(STEPS+1)*(gradeSteps+1);
            var tiers=new ArrayList<Drop>();
            // RT-R10. A tall drop breaks into tiers by the law's stick-breaking partition (BedRhythmLaw.splitFall, design 4.0 L4: the heights
            // sum to the drop, every tier clears MIN_DROP, no two successive tiers are equal and the gaps are a stick-breaking partition
            // of the run), replacing the equal thirds and halves taken at fixed fractions of the window. The tiers' lips are whole grade
            // steps; a tier the rounding would leave on the same step as its neighbour is merged into it.
            var cut=BedRhythmLaw.splitFall(seed,c.from*193L+311,c.step,c.end-c.step,drop,MIN_DROP);
            int lastStep=c.step;int level=c.top;
            for(int k=0;k<cut.size();k++) {
                var tier=cut.get(k);
                int tierStep=k==0?c.step:(int)Math.round(tier.s());
                if(k>0&&(tierStep<=lastStep||tierStep>=c.end)) continue;
                int bottomLevel=level-tier.drop();
                tiers.add(new Drop(tierStep,(double)tierStep/gradeSteps,level,bottomLevel));
                level=bottomLevel;lastStep=tierStep;
            }
            // Merge: a skipped tier's drop is added to the tier above it, so the tiers still end at c.bottom.
            if(level!=c.bottom) {
                var lastTier=tiers.removeLast();
                tiers.add(new Drop(lastTier.step(),lastTier.parameter(),lastTier.top(),c.bottom));
            }
            var fall=new Waterfall(c.from,c.step,t,p.x,p.z,c.top,c.bottom,drainage.accumulation(c.from),
                    drop<12?FallClass.SMALL:drop<28?FallClass.MEDIUM:FallClass.LARGE,c.length,tiers,c.cause);
            for(int k=0;k<tiers.size();k++) {
                var tier=tiers.get(k);int end=k+1<tiers.size()?tiers.get(k+1).step:c.end;
                water[base+tier.step]=tier.top;
                for(int j=tier.step+1;j<=end;j++)water[base+j]=tier.bottom;
            }
            for(int j=c.end+1;j<=gradeSteps;j++)water[base+j]=Math.min(water[base+j],water[base+j-1]);
            fallByCell[c.from]=fall;selected.add(fall);bins.computeIfAbsent(bin(face,bx,bz),k->new ArrayList<>()).add(fall);
        }
        return List.copyOf(selected);
    }
    /** Whether a candidate window's fall happens in steps rather than as a uniform descent. The scratch array
     *  is the caller's, reused across every candidate on a reach: the window is a length in METRES and so stays
     *  around a dozen grade steps on every preset, but the search visits it once per step of the reach. */
    private boolean concentrated(int base,int j,int window,int drop,double[] scratch) {
        for(int k=0;k<window;k++) scratch[k]=Math.floor(water[base+j+k])-Math.floor(water[base+j+k+1]);
        java.util.Arrays.sort(scratch,0,window);
        double steepest=0;
        for(int k=window-1,take=(window+1)/2;k>=0&&take>0;k--,take--) steepest+=scratch[k];
        return steepest>=CONCENTRATION*drop;
    }
    /** One fall per neighbourhood, and the neighbourhood was far too large: at 192 m on SMALL and 768 m on the
     *  biggest presets a single knickpoint suppressed every other fall for most of a kilometre, which is why
     *  whole ranges carried three or four. Halved and re-scaled; what survives is still spaced far enough apart
     *  that two falls never share a plunge pool or a gorge run. Read by the knickpoint shaping as well as by the
     *  selection, so the two cannot thin to different sets. */
    private double fallSpacing() {return Math.max(96,Math.min(320,grid.config.side()/160.0));}
    /** Whether a position is within the thinning radius of one already kept in `bins`. */
    private boolean crowded(Map<Long,List<double[]>> bins,int face,double px,double pz,double spacing) {
        int bx=(int)Math.floor(px*grid.config.cellWidth()/spacing),bz=(int)Math.floor(pz*grid.config.cellWidth()/spacing);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            var prior=bins.get(bin(face,bx+dx,bz+dz));if(prior==null)continue;
            for(var kept:prior)if(Math.hypot(px-kept[0],pz-kept[1])*grid.config.cellWidth()<spacing)return true;
        }
        return false;
    }
    private static long bin(int face,int x,int z) {return ((long)face<<48)^((long)x<<24)^(z&0xffffffL);}
    public List<Waterfall> waterfalls() {return waterfalls;}
    public Waterfall waterfall(int from) {return fallByCell[from];}
    // ---------------------------------------------------------------- R242: the form of a fall
    //
    // Every formula below reads the along-reach position through fallParameter, which moves the lip by lipOffset:
    // so the lip, the sheet, the pool and the gorge all bend together and no two of them can disagree about where
    // the edge of the rock is.

    /** Metres of full-height sheet past the lip, before the nappe starts to dip. */
    public static final double SHEET=2.25;
    /** The nappe's throw: blocks out from the lip per root metre of fall. Water leaves the lip at the brink velocity
     *  and falls freely, so its front runs x = v sqrt(2z/g); v rises with the discharge from under a metre a second on
     *  a headwater stream to three on a great river. */
    public double nappe(Waterfall fall) {
        return Math.sqrt(2/9.81)*Noise.clamp(.9+.32*Math.log1p(fall.discharge()),.9,3.2);
    }
    /** Where the lip lies along the reach, in metres past the tier parameter, at a signed distance across the channel.
     *  Zero on the centreline. A lip is the edge of the resistant bed, and it is not a ruler line: the flow is deepest
     *  and fastest mid-channel, so the centre retreats furthest and the edge bows into a horseshoe whose sides stand
     *  downstream; and the cap breaks back along its joints, so the edge runs in straight pieces with corners between
     *  them rather than as a smooth curve. Beyond the channel the same line carries on into the rock either side. */
    public double lipOffset(Waterfall fall,double across) {
        double w=Math.max(1,fallWidth(fall)),u=Math.min(Math.abs(across)/w,1.4);
        double horseshoe=horseshoe(fall)*(u<=1?u*u:2*u-1);
        long s=seed*0x2545F4914F6CDD1DL^fall.from*0x9E3779B97F4A7C15L;
        double lambda=Noise.clamp(.7*w,2.5,9);
        return horseshoe+joints(fall)*(joint(s,across/lambda)-joint(s,0));
    }
    /** The half-width of the channel core a fall spans: the reach's width spread over its threads, as the sampler cuts it. */
    private double fallWidth(Waterfall fall) {return effectiveWidth(fall.from,chWidth[fall.from]);}
    /** The half-width of the curtain a fall pours over its lip, in blocks: the channel core {@link #lipOffset} bends. */
    public double curtainHalfWidth(Waterfall fall) {return fallWidth(fall);}
    private double horseshoe(Waterfall fall) {return Noise.clamp(.25*fallWidth(fall),0,5)*Noise.clamp(fall.tiers.getFirst().height()/12.,.35,1);}
    private double joints(Waterfall fall) {return Noise.clamp(.9+.1*fallWidth(fall)+.04*fall.drop(),1,4);}
    /** Joint-block noise: straight runs between random corners, two scales, in [-1,1]. */
    private static double joint(long s,double x) {
        return .7*linear(s,x)+.3*linear(s^0x7F4A7C159E3779B9L,x*2.7+.37);
    }
    private static double linear(long s,double x) {
        long i=(long)Math.floor(x);
        return Noise.lerp(Noise.unit(s^i*0xD1B54A32D192ED03L)*2-1,Noise.unit(s^(i+1)*0xD1B54A32D192ED03L)*2-1,x-i);
    }
    /** The reach parameter a fall's formulas read at a column: the plain projection moved by the lip offset near the fall,
     *  and the plain projection everywhere else. The move fades out over a window wide enough that the parameter still
     *  rises monotonically down the reach, so nothing upstream or downstream of the fall can fold back over it. */
    public double fallParameter(int from,long projection) {
        double t=parameter(projection);var fall=fallByCell[from];
        if(fall==null) return t;
        double L=fall.reachLength,a=t*L,first=fall.tiers.getFirst().parameter*L,last=fall.tiers.getLast().parameter*L;
        double gap=a<first?first-a:a>last?a-last:0;
        double reach=2*(1.8*horseshoe(fall)+2*joints(fall))+2;
        if(gap>=2*reach) return t;
        double across=side(projection)*Math.sqrt(distanceSquared(projection))*grid.config.cellWidth();
        double weight=1-Noise.smooth(Noise.clamp((gap-reach)/reach,0,1));
        return Noise.clamp(t-lipOffset(fall,across)*weight/L,0,1);
    }
    /** The frame the valley round a fall is held in, at a column: like {@link #fallParameter}, but the projection is
     *  averaged over every segment nearly as close as the nearest, with a band that widens away from the river. The hard
     *  projection jumps on the inside of a bend, where two segments are equally near, and out on the valley side that jump
     *  crossed the gorge's exit and printed its walls as a straight cliff; this one cannot jump. Near the channel the band
     *  is a few metres and the frame agrees with the lip's. */
    public double holdParameter(int from,long projection,double gx,double gz) {
        var fall=fallByCell[from];
        if(fall==null) return parameter(projection);
        int base=offset[from],r=base/(STEPS+1);
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        double nearest=Math.sqrt(distanceSquared(projection)),band=Math.max(6/grid.config.cellWidth(),.4*nearest),sum=0,weights=0;
        double reject=(nearest+band)*1.000001;reject*=reject;
        for(int j=0;j<STEPS;j++) {
            double ax=x[base+j],az=z[base+j],vx=x[base+j+1]-ax,vz=z[base+j+1]-az;
            double s=Noise.clamp(((gx-ax)*vx+(gz-az)*vz)/(vx*vx+vz*vz),0,1);
            double fx=ax+vx*s,fz=az+vz*s,lateral=lateral(r,(j+s)/STEPS);
            if(lateral!=0) {double len=Math.sqrt(vx*vx+vz*vz);fx-=vz/len*lateral;fz+=vx/len*lateral;}
            double dx=gx-fx,dz=gz-fz;
            if(dx*dx+dz*dz>=reject) continue;
            double weight=1-Noise.clamp((Math.hypot(dx,dz)-nearest)/band,0,1);
            weight*=weight;sum+=weight*(j+s)/STEPS;weights+=weight;
        }
        double t=Noise.clamp(weights>0?sum/weights:parameter(projection),0,1);
        double L=fall.reachLength,a=t*L,first=fall.tiers.getFirst().parameter*L,last=fall.tiers.getLast().parameter*L;
        double gap=a<first?first-a:a>last?a-last:0,reach=2*(1.8*horseshoe(fall)+2*joints(fall))+2;
        if(gap>=2*reach) return t;
        double across=side(projection)*nearest*grid.config.cellWidth();
        return Noise.clamp(t-lipOffset(fall,across)*(1-Noise.smooth(Noise.clamp((gap-reach)/reach,0,1)))/L,0,1);
    }
    /** Metres from a tier's lip to where the tier after it begins, or to the end of the reach after the last. */
    private static double room(Waterfall fall,int k) {
        return ((k+1<fall.tiers.size()?fall.tiers.get(k+1).parameter:1)-fall.tiers.get(k).parameter)*fall.reachLength;
    }
    /** How far out the nappe lands, in metres past the lip. */
    public double landing(Waterfall fall,int k) {
        return Math.min(room(fall,k)-2,SHEET+nappe(fall)*Math.sqrt(Math.max(0,fall.tiers.get(k).height()-1)));
    }
    /** The top of the falling water at a column, or -infinity off the sheet. Full height for SHEET metres past the lip,
     *  then the nappe's front: at d past that, the water has fallen (d/k)^2 blocks. Only across the channel the river
     *  arrives in; the widened pool below does not grow the curtain. */
    public double fallingSurface(int from,double t,double distance) {
        var fall=fallByCell[from];
        if(fall==null||distance>effectiveWidth(from,width(from,t,distance)*wetFraction(from,t)))return Double.NEGATIVE_INFINITY;
        double k=nappe(fall);
        for(int i=0;i<fall.tiers.size();i++) {
            var tier=fall.tiers.get(i);
            double along=(t-tier.parameter)*fall.reachLength;
            if(along<=0||along>landing(fall,i)) continue;
            double top=along<=SHEET?tier.top:tier.top-Math.floor(Math.pow((along-SHEET)/k,2));
            if(top>tier.bottom) return top;
        }
        return Double.NEGATIVE_INFINITY;
    }
    /** Half-width of the ground a tier has scoured below its lip: the curtain's own slot, flanked by the lip rock; then
     *  the plunge pool, rounded out to its widest where the nappe lands and deeper and wider under a taller fall; then
     *  the gorge the retreating fall has left, narrower than the pool. Nominal, without the ragged wall. */
    public double scourHalfWidth(Waterfall fall,int k,double along) {
        var tier=fall.tiers.get(k);double w=fallWidth(fall),wall=scourWall(tier);
        double slot=Math.max(.5,w-wall),pool=poolHalfWidth(fall,k),gorge=Math.max(3,1.4*w);
        double landing=landing(fall,k),length=poolLength(fall,k);
        double open=Noise.smooth(Noise.clamp((along-SHEET-.5)/Math.max(2,landing+1-SHEET),0,1));
        double close=Noise.smooth(Noise.clamp((along-length*.7)/(length*.5),0,1));
        return slot+(pool-slot)*open-(pool-Math.max(slot,gorge))*close;
    }
    private static double scourWall(Drop tier) {return Noise.clamp(1+.04*tier.height(),1.2,3);}
    public double poolHalfWidth(Waterfall fall,int k) {
        double w=fallWidth(fall);
        return w+Noise.clamp(.25*fall.tiers.get(k).height()+.3*w,2.5,18);
    }
    /** How far past a tier's lip its plunge pool reaches, in metres, before the tail-out: read by R214's frozen pool too. */
    public double poolLength(Waterfall fall,int k) {
        return Math.min(room(fall,k),landing(fall,k)+1.3*poolHalfWidth(fall,k)+2);
    }
    /** How far past the last lip the gorge runs before the valley closes over it again. */
    public double gorgeRun(Waterfall fall) {
        var lip=fall.tiers.getLast();
        return Math.min(Noise.clamp(24+fall.drop()*1.2,24,120),(1-lip.parameter)*fall.reachLength);
    }
    /** The ragged edge of the scour, metres added to its half-width on one side: none beside the curtain, where the lip
     *  rock has to hold the pool above, and up to a few metres round the pool and down the gorge. */
    private double ragged(Waterfall fall,int k,double along,double across) {
        double open=Noise.smooth(Noise.clamp((along-SHEET-.5)/3,0,1));
        long s=seed*0x6A09E667F3BCC909L^fall.from*0x3C6EF372FE94F82BL^(across<0?0x5BE0CD19L:0);
        return open*Noise.clamp(.12*poolHalfWidth(fall,k),.5,2.5)*joint(s,along/6);
    }
    /** R242. The level the valley round a fall is held at, at a column: nowhere below the pool above the first lip, except
     *  inside the ground each tier has scoured, which drops to that tier's pool. So upstream of the lip the valley is the
     *  valley of the river above the fall, the ground either side of the gorge is the valley floor the fall retreated
     *  through, and the gorge and its pool are cut into it -- where the old support stood the ground back up to the
     *  untouched terrain, a plug with a crease round its edge wherever the valley had been cut lower. */
    public double heldLevel(int from,double t,double across) {
        var fall=fallByCell[from];if(fall==null)return Double.NEGATIVE_INFINITY;
        double level=fall.top,distance=Math.abs(across);
        for(int k=0;k<fall.tiers.size();k++) {
            var tier=fall.tiers.get(k);double along=(t-tier.parameter)*fall.reachLength;
            if(along<=0) break;
            double half=scourHalfWidth(fall,k,along)+ragged(fall,k,along,across);
            double inside=1-Noise.smooth(Noise.clamp((distance-half)/scourWall(tier),0,1));
            level=Noise.lerp(level,tier.bottom,Noise.smooth(Noise.clamp(along/1.2,0,1))*inside);
        }
        return level;
    }
    /** How fully the held level applies: everywhere above the last lip and down the gorge, closing over its last 40%. */
    public double holdWeight(int from,double t) {
        var fall=fallByCell[from];if(fall==null)return 0;
        double along=(t-fall.tiers.getLast().parameter)*fall.reachLength,run=gorgeRun(fall);
        return 1-Noise.smooth(Noise.clamp((along-run*.6)/Math.max(1e-6,run*.4),0,1));
    }
    /** The fall whose held level governs a reach's valley: its own, or the one on the reach above it. */
    public int fallLink(int from) {return fallLink[from];}
    /** Whether a cell lies within three cells of a fall's reach: the widest reach scan, so a column whose cell is not near a fall cannot see one. */
    public boolean nearFall(int cell) {return nearFall[cell];}
    /** The pool's widened core: the channel is as wide as the scour, less its wall and the ragged edge. */
    private double poolCore(Waterfall fall,double t) {
        double core=0;
        for(int k=0;k<fall.tiers.size();k++) {
            double along=(t-fall.tiers.get(k).parameter)*fall.reachLength;
            if(along<=SHEET||along>room(fall,k)) continue;
            core=Math.max(core,scourHalfWidth(fall,k,along)-Noise.clamp(.12*poolHalfWidth(fall,k),.5,2.5)-1.8);
        }
        return core;
    }
    public double plungeDepth(int from,double t) {
        var fall=fallByCell[from];if(fall==null)return 0;
        double depth=0,volume=volume(fall);
        for(int k=0;k<fall.tiers.size();k++) {
            var tier=fall.tiers.get(k);
            double distance=(t-tier.parameter)*fall.reachLength;
            if(distance<=0) continue;
            // A pool is scoured by the energy arriving in it, which is drop times discharge: a thin veil off a high lip
            // digs less than a river of equal drop, and a tall fall digs deeper than a short one. Full depth three
            // metres past the lip, held to past where the nappe lands, and shelving up to the channel bed over the
            // rest of the pool's length and beyond -- a tail-out, never a bar standing higher than the bed below it.
            double full=landing(fall,k)+.6*poolHalfWidth(fall,k),fade=Math.max(12,poolLength(fall,k)+10-full);
            if(distance>full+fade) continue;
            depth=Math.max(depth,Math.min(5+5*volume+tier.height()*.08,tier.height()*(.2+.08*volume))*Noise.smooth(Math.min(1,distance/3))
                    *(1-Noise.smooth(Noise.clamp((distance-full)/fade,0,1))));
        }
        return depth;
    }
    /** Where the valley above a fall may not be cut under the lip. Now read only to keep floodplain levees off a fall. */
    public double escarpmentSupport(int from,double t,double distance,double width) {
        var fall=fallByCell[from];if(fall==null||t>fall.tiers.getLast().parameter)return 0;
        double radius=Math.max(24,Math.min(Math.max(96,width*2.2),width*6));
        return 1-Noise.smooth(Noise.clamp((distance-radius*.45)/(radius*.55),0,1));
    }
    /** R242. The overhang: under a lip of resistant cap the weaker rock below is undercut by the spray and backwash of the
     *  pool, so a recess opens behind the curtain. Returns how many metres the recess reaches back under the lip at a
     *  height above the pool, as a share of the fall from the pool (0) to the cap (1), and across the channel; zero where
     *  there is none. Only under falls tall enough to throw spray back, and never at the channel's edges, whose rock holds
     *  the pool above in. */
    public double recessDepth(Waterfall fall,int k,double share,double across) {
        var tier=fall.tiers.get(k);
        if(tier.height()<8||share<=0||share>=1) return 0;
        double w=fallWidth(fall),edge=w-1.5-Math.abs(across);
        if(edge<=0) return 0;
        long s=seed*0x510E527FADE682D1L^fall.from*0x9B05688C2B3E6C1FL^k;
        double reach=Noise.clamp(.09*tier.height(),1,4)*(.55+.45*joint(s,across/4));
        double profile=Math.sin(Math.PI*Math.pow(share,.7));
        return reach*profile*Noise.smooth(Math.min(1,edge/2));
    }
    /** Mist field past each tier lip; drives worldgen accents only, never hydraulics. */
    public double sprayIntensity(int from,double t,double distance,double width) {
        var fall=fallByCell[from];if(fall==null)return 0;
        double spray=0,volume=volume(fall);
        for(var tier:fall.tiers) {
            double along=(t-tier.parameter)*fall.reachLength;
            if(along<=0||along>18)continue;
            double power=Math.min(1,tier.height()/22.0)*(.55+.45*volume),reach=width+4+10*power;
            spray=Math.max(spray,power*(1-Noise.smooth(Noise.clamp((along-4)/14,0,1)))*(1-Noise.smooth(Noise.clamp((distance-width*.6)/(reach-width*.6),0,1))));
        }
        return spray;
    }
    private boolean adjacent(int a,int b) {return adjacent(grid,a,b);}
    /** Whether a drainage link joins two neighbouring cells of one face, taken the short way round a WRAPPED
     *  seam. Raw index arithmetic called the x=n-1 to x=0 link a jump across the planet, so every river
     *  crossing the seam lost its reach there and simply stopped. */
    public static boolean adjacent(PlanetGrid grid,int a,int b) {
        return grid.face(a)==grid.face(b)&&Math.abs(step(grid,grid.x(a),grid.x(b)))<=1&&Math.abs(step(grid,grid.z(a),grid.z(b)))<=1;
    }
    /** The one definition of which drainage links carry a traced channel. PlanetModel's channel field reads it
     *  too, so the regional corridor and the reaches cannot disagree about where a river is.
     *
     *  A link carries a channel where its discharge reaches five units at the configured density. R241: and a
     *  channel HEAD is then carried further up its valley, along the largest inflow at every step, for up to
     *  {@link #HEAD_CELLS} cells while that inflow still brings {@link #HEAD_SHARE} of the threshold. The bar alone
     *  started every stream where its catchment first crossed five units, and on the flank of a larger river's
     *  valley that is one cell from the river: 28.7% of tributaries on SMALL, 30.5% on MEDIUM and 23.9% on LARGE
     *  were a single reach long (seed 847), rising on the valley wall and falling its whole height into the river
     *  within sixty-four metres on the small presets. Extending only heads, and only up the path the water already
     *  takes, lengthens the streams that exist rather than seeding new ones on every hillside: no branch is added,
     *  and a link that carried a channel still does. */
    public static boolean[] channels(PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology) {
        int count=grid.count;double bar=5/grid.config.riverDensity();
        boolean[] channel=new boolean[count];int[] largest=new int[count];Arrays.fill(largest,-1);
        for(int i=0;i<count;i++) {
            int to=drainage.downstream(i);
            if(to<0) continue;
            if(largest[to]<0||drainage.accumulation(i)>drainage.accumulation(largest[to])) largest[to]=i;
            // R440. On a volcano's own rock a channel needs twice the catchment: its cone is steeper than the graded descent
            // lets a river climb (DESCENT), so a stream begun high on it was cut tens of metres into the flank.
            // BASE LEVEL: nothing is traced out of a closed lake's cells, across it or out of it (ClosedBasins): a river that
            // runs in ends at the lake, whose water it is.
            channel[i]=drainage.accumulation(i)>=(geology.edifice(i)>0?bar*EDIFICE_BAR:bar)&&adjacent(grid,i,to)&&!drainage.closed(i);
        }
        // A stream that flows INTO a volcano's own rock goes on. The doubled bar above is what keeps a channel from BEGINNING high on
        // a cone, and it was also stopping one that arrives there: the cell it flows into carries the water it was handed, a
        // catchment between the bar and twice the bar, so it was no channel and the reach before it ended on the flank with water in
        // it (every one of the dry-land endings RiverDefectProbeTests counts, 1 on SMALL to 10 on LARGE at seed 847, and all of them
        // gated by this bar and by nothing else). Water does not stop at a cell's edge: the cell the channel flows into carries it,
        // and so does each cell after, for as long as the bar alone is what stops them. Nothing is begun by this; no cell is
        // traced that is not downstream of one already traced. -Drwg.edificeCarry=false for the rule as it was.
        if(EDIFICE_CARRY) for(int i=0;i<count;i++) if(channel[i]) {
            int c=drainage.downstream(i);
            while(c>=0&&!channel[c]&&geology.edifice(c)>0&&!drainage.closed(c)&&drainage.accumulation(c)>=bar) {
                int next=drainage.downstream(c);
                if(next<0||!adjacent(grid,c,next)) break;
                channel[c]=true;c=next;
            }
        }
        boolean[] head=new boolean[count];
        for(int i=0;i<count;i++) if(channel[i]) {
            head[i]=true;
            for(int dz=-1;dz<=1&&head[i];dz++) for(int dx=-1;dx<=1;dx++) {
                int n=grid.neighbor(i,dx,dz);
                if(n!=i&&drainage.downstream(n)==i&&channel[n]) {head[i]=false;break;}
            }
        }
        for(int i=0;i<count;i++) {
            // A stream that rises at a spring or leaves a lake begins there: nothing above it is carrying its water.
            if(!head[i]||geology.springPotential(i)>=SPRING||lakeFed(grid,drainage,lakes,i)) continue;
            for(int c=i,k=0;k<HEAD_CELLS_STEEP;k++) {
                int u=largest[c];
                // R440: and a head is never carried up onto a cone, for the same reason.
                if(u<0||channel[u]||!adjacent(grid,u,c)||lakes.lake(u)>=0||geology.edifice(u)>0) break;
                // R240, second pass: on steep ground a channel begins from a smaller catchment, as channel heads do
                // (the slope-area threshold: area times the square of the slope), so a mountain stream is carried up
                // its valley towards the ridge it drains instead of stopping where five units first collect, on the
                // lower half of the massif. Gentle ground keeps the rule it had.
                double length=grid.config.cellWidth()*Math.hypot(step(grid,grid.x(u),grid.x(c)),step(grid,grid.z(u),grid.z(c)));
                // A grade read cell to cell is the slope smoothed over the cell, and a kilometre cell reads a mountain
                // flank at a fraction of its steepness: scaled back by the root of the cell over 256 m, on coarse grids
                // only, a VERY_LARGE head climbed to within a cell of its ridge rather than stopping four cells short.
                double slope=Math.max(0,drainage.spill(u)-drainage.spill(c))/Math.max(1,length)*Math.max(1,Math.sqrt(grid.config.cellWidth()/256));
                double area=drainage.accumulation(u)*grid.config.cellWidth()*grid.config.cellWidth()/1e6;
                boolean wet=drainage.accumulation(u)>=bar*HEAD_SHARE&&k<HEAD_CELLS,steep=area*slope*slope>=HEAD_SLOPE_AREA;
                if(!wet&&!steep) break;
                channel[u]=true;c=u;
                if(geology.springPotential(u)>=SPRING) break;
            }
        }
        return channel;
    }
    /** Km2 times slope squared at which steep ground still carries a head up (R240, second pass): about a tenth of a
     *  square kilometre at a slope of .1, and less on a coarse grid (see the slope scaling); and the most cells a head climbs. */
    static final double HEAD_SLOPE_AREA=.001;
    static final int HEAD_CELLS_STEEP=8;
    /** R440. How many times the ordinary catchment a channel needs on a volcano's own rock. */
    static final double EDIFICE_BAR=2;
    /** Whether a channel that flows into a volcano's rock is carried on through the cells the doubled bar alone would stop it at. */
    static final boolean EDIFICE_CARRY=!"false".equals(System.getProperty("rwg.edificeCarry"));
    /** How far, in cells, a head's traced curve begins back up its own cell from the cell's centre. */
    static final double HEAD_BACK=.4;
    /** Whether a cell is in a lake or takes the outflow of one: the LAKE source of {@link #classifySources}. */
    static boolean lakeFed(PlanetGrid grid,Drainage drainage,LakeGraph lakes,int cell) {
        if(lakes.lake(cell)>=0) return true;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int n=grid.neighbor(cell,dx,dz);
            // A closed lake takes no outflow of its own (ClosedBasins): below one, a stream begins where its own water does.
            if(n!=cell&&drainage.downstream(n)==cell&&lakes.lake(n)>=0&&!drainage.closed(n)) return true;
        }
        return false;
    }
    /** How far a channel head is carried up its valley: the share of the channel threshold the inflow must still
     *  bring, and the most cells it may climb. Printed by ConfluenceReportMain's head study: at .4 of the bar the
     *  one-reach tributaries all but vanish on every preset, and past four cells almost no chain is still above it. */
    static final double HEAD_SHARE=.4;
    static final int HEAD_CELLS=4;
    /** Grid step from a to b along one axis, the short way round on a WRAPPED planet. */
    static int step(PlanetGrid grid,int a,int b) {
        int d=b-a;
        return grid.config.topology()==PlanetConfig.Topology.WRAPPED?d-grid.n*(int)Math.round((double)d/grid.n):d;
    }
    /** A grid coordinate moved by whole planet widths to lie nearest a reference, so geometry stored relative to
     *  a reach's own cell measures true distance to a query folded onto the other side of a WRAPPED seam. */
    public static double unwrap(PlanetGrid grid,double g,double reference) {
        return grid.config.topology()==PlanetConfig.Topology.WRAPPED?g-grid.n*Math.round((g-reference)/grid.n):g;
    }
    /** Regional terrain at a grid position that may lie past a WRAPPED seam; folded exactly as the sampler folds. */
    private double terrain(Terrain terrain,int face,double gx,double gz) {
        double u=(gx+.5)*2/grid.n-1,v=(gz+.5)*2/grid.n-1;
        if(grid.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return terrain.height(face,u,v);
    }
    private double[] tangent(int node,Drainage drainage,int[] upstream) {
        int from=upstream[node],to=drainage.downstream(node);double dx=0,dz=0;
        if(from>=0&&adjacent(from,node)) {dx=step(grid,grid.x(from),grid.x(node));dz=step(grid,grid.z(from),grid.z(node));double len=Math.hypot(dx,dz);dx/=len;dz/=len;}
        if(to>=0&&adjacent(node,to)) {double vx=step(grid,grid.x(node),grid.x(to)),vz=step(grid,grid.z(node),grid.z(to)),len=Math.hypot(vx,vz);dx+=vx/len;dz+=vz/len;}
        double len=Math.hypot(dx,dz);return len<1e-9?new double[]{1,0}:new double[]{dx/len,dz/len};
    }
    public boolean contains(int from) {return offset[from]>=0;}
    /** VF-2a. The dense index of a reach among the active ones, in ascending cell order, or -1: the slot of every per-reach table. */
    public int reachSlot(int from) {int o=offset[from];return o<0?-1:o/(STEPS+1);}
    /** VF-2a. How many reaches the network has. */
    public int reachCount() {return x.length/(STEPS+1);}
    public float nodeGrade(int cell) {return nodeGrade[cell];}
    /** Grade samples per reach: the stored water surface lies at parameters j/gradeSteps. */
    public int gradeSteps() {return gradeSteps;}
    float[] nodeGrades() {return nodeGrade;}
    public double grade(int from,double t) {
        double j=Noise.clamp(t,0,1)*gradeSteps;int low=Math.min(gradeSteps-1,(int)j),base=offset[from]/(STEPS+1)*(gradeSteps+1);
        var fall=fallByCell[from];if(fall!=null&&j>low)for(var tier:fall.tiers)if(low==tier.step)return tier.bottom;
        return Noise.lerp(water[base+low],water[base+low+1],j-low);
    }
    public Point point(int from,double t) {
        if(!contains(from)) throw new IllegalArgumentException("Cell has no active local river reach: "+from);
        var grown=bigCurve(from);
        if(grown!=null)return new Point(grown.x(Noise.clamp(t,0,1)),grown.z(Noise.clamp(t,0,1)),grade(from,t));
        double j=Noise.clamp(t,0,1)*STEPS;int low=Math.min(STEPS-1,(int)j),base=offset[from];
        double px=Noise.lerp(x[base+low],x[base+low+1],j-low),pz=Noise.lerp(z[base+low],z[base+low+1],j-low);
        double lateral=lateral(base/(STEPS+1),Noise.clamp(t,0,1));
        if(lateral!=0) {
            if(smallEntry(base/(STEPS+1))!=null) {double[] n=smoothNormal(base,low,j-low);px+=n[0]*lateral;pz+=n[1]*lateral;}
            else {
                double vx=x[base+low+1]-x[base+low],vz=z[base+low+1]-z[base+low],len=segLength[base+low];
                px-=vz/len*lateral;pz+=vx/len*lateral;
            }
        }
        return new Point(px,pz,grade(from,t));
    }
    /** RT-25a. The legacy-swing point of a reach at {@code t}, whatever the small-meander cache serves: the line {@link #point} gave before
     *  {@link #enableSmallMeanders}. The valley-floor tables are built from this, so they do not depend on when they are built. */
    public Point legacyPoint(int from,double t) {
        if(!contains(from)) throw new IllegalArgumentException("Cell has no active local river reach: "+from);
        double j=Noise.clamp(t,0,1)*STEPS;int low=Math.min(STEPS-1,(int)j),base=offset[from];
        double px=Noise.lerp(x[base+low],x[base+low+1],j-low),pz=Noise.lerp(z[base+low],z[base+low+1],j-low);
        double lateral=legacyLateral(base/(STEPS+1),Noise.clamp(t,0,1));
        if(lateral!=0) {
            double vx=x[base+low+1]-x[base+low],vz=z[base+low+1]-z[base+low],len=segLength[base+low];
            px-=vz/len*lateral;pz+=vx/len*lateral;
        }
        return new Point(px,pz,grade(from,t));
    }
    /** RR-3c: the point of the reach's stored curve at {@code t} WITHOUT the legacy two-sine lateral, in grid coordinates. Read-only;
     *  it changes no world. The stored curve is the cubic Bezier sampled at {@code STEPS + 1} points, and {@link #point} joins them
     *  linearly, so its corners show as curvature spikes about four times the Bezier's own when an axis is drawn through 33 samples
     *  of it (RR-3c diagnosis). This returns the uniform Catmull-Rom curve through the same stored points (ends by the second order one-sided extrapolation):
     *  within a fraction of a block of the polyline, curvature continuous. The river-realism planform feeds it to its axis on reaches
     *  that carry bends; the sampler does not use it. */
    public Point chordPoint(int from,double t) {
        if(!contains(from)) throw new IllegalArgumentException("Cell has no active local river reach: "+from);
        double j=Noise.clamp(t,0,1)*STEPS;int low=Math.min(STEPS-1,(int)j),base=offset[from];double u=j-low;
        double px=catmull(x,base,low,u),pz=catmull(z,base,low,u);
        return new Point(px,pz,grade(from,t));
    }
    private static double catmull(float[] v,int base,int low,double u) {
        double p1=v[base+low],p2=v[base+low+1];
        // ends: the parabola through the three end points, so the end tangent is the second order one and the next reach's start tangent agrees
        double p0=low>0?v[base+low-1]:3*p1-3*p2+v[base+2],p3=low+2<=STEPS?v[base+low+2]:3*p2-3*p1+v[base+STEPS-2];
        return .5*(2*p1+(p2-p0)*u+(2*p0-5*p1+4*p2-p3)*u*u+(3*p1-p0-3*p2+p3)*u*u*u);
    }
    /** Packed float distance-squared/t avoids allocating a projection object per candidate per column. */
    public long project(int from,double gx,double gz) {return project(from,gx,gz,false);}
    /** Continuous membership in the validated migrated sections; geometric projection stays independent. */
    public double sectionRatio(int from,double gx,double gz) {
        var grown=bigCurve(from);if(grown==null)return Double.NaN;
        double cw=grid.config.cellWidth();
        gx=unwrap(grid,gx,grown.x[0]);gz=unwrap(grid,gz,grown.z[0]);
        double maximum=Math.max(.5*grown.maxWidth,grown.optionalEnvelopeCap)/cw;
        return RiverSectionEnvelope.ratio(grown.t,grown.x,grown.z,gx,gz,maximum,
                (t,d)->sampledEnvelope(from,t,.5*grown.width(t))/cw);
    }
    /** RT-25a. {@link #project} against the legacy-swing line whatever the small-meander cache serves (see {@link #legacyPoint}). */
    public long legacyProject(int from,double gx,double gz) {return project(from,gx,gz,true);}
    private long project(int from,double gx,double gz,boolean legacy) {
        int base=offset[from],r=base/(STEPS+1);double nearest=Double.POSITIVE_INFINITY,position=0,footX=0,footZ=0,along=0;int segment=0;
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        var grown=legacy?null:bigCurve(from);
        if(grown!=null)return grown.project(gx,gz);
        var served=legacy?null:smallEntry(r);
        double servedPad=served==null?0:served.maxLat*1.01+1e-6;
        // Start near the projection on the reach's chord. The hint only changes visit order:
        // every other segment still gets the same conservative test, even on a tight bend.
        int first=0;
        if(served!=null) {
            double ax=x[base],az=z[base],vx=x[base+STEPS]-ax,vz=z[base+STEPS]-az;
            first=Math.clamp((int)(STEPS*((gx-ax)*vx+(gz-az)*vz)/(vx*vx+vz*vz)),0,STEPS-1);
        }
        double reject=Double.POSITIVE_INFINITY;
        for(int i=0;i<STEPS;i++) {
            int j=i==0?first:i<=first?i-1:i;
            double ax=x[base+j],az=z[base+j],vx=x[base+j+1]-ax,vz=z[base+j+1]-az;
            double t=Noise.clamp(((gx-ax)*vx+(gz-az)*vz)/(vx*vx+vz*vz),0,1);
            double fx=ax+vx*t,fz=az+vz*t;
            // RT-R11: a served foot moves by at most maxLat, so a segment whose undisplaced foot is farther than the best so far plus that cannot win
            if(served!=null) {double ex=gx-fx,ez=gz-fz;if(ex*ex+ez*ez>reject) continue;}
            double lateral=served!=null?served.lateral((j+t)/STEPS):legacyLateral(r,(j+t)/STEPS);
            // Displacing the foot, not the parameter, keeps project() consistent with point() at the same t.
            if(lateral!=0) {
                if(served!=null) {double[] n=smoothNormal(base,j,t);fx+=n[0]*lateral;fz+=n[1]*lateral;}
                else {double len=Math.sqrt(vx*vx+vz*vz);fx-=vz/len*lateral;fz+=vx/len*lateral;}
            }
            double dx=gx-fx,dz=gz-fz,d=dx*dx+dz*dz;
            // A vertex can be equally close on two segments. Preserve the original first
            // segment in a tie, including its foot, because that decides the bank sign.
            if(d<nearest||d==nearest&&j<segment) {
                nearest=d;position=(j+t)/STEPS;footX=fx;footZ=fz;segment=j;along=t;
                if(served!=null) {double limit=Math.sqrt(nearest)+servedPad;reject=limit*limit;}
            }
        }
        // Which side of the centreline, judged against a normal that turns CONTINUOUSLY through each vertex.
        // Each segment displaces its foot along its own normal, so at a vertex the two candidate feet sit a
        // tangential gap apart and a column in that gap was called the left bank by one segment and the right by
        // the other — a sign flip half a channel away from the centreline, measured as a 3 m ledge in the bed.
        // Against the bisector of the two normals both feet give the same answer at the vertex.
        double nx=0,nz=0;
        for(int k=segment-1;k<=segment+1;k++) {
            if(k<0||k>=STEPS) continue;
            double vx=x[base+k+1]-x[base+k],vz=z[base+k+1]-z[base+k],len=Math.max(1e-12,segLength[base+k]);
            double weight=k==segment?1:k<segment?1-along:along;
            nx-=vz/len*weight;nz+=vx/len*weight;
        }
        double sign=(gx-footX)*nx+(gz-footZ)*nz<0?-1:1;
        return ((long)Float.floatToIntBits((float)(sign*nearest))<<32)|(Float.floatToIntBits((float)position)&0xffffffffL);
    }
    // ---------------------------------------------------------------- R407, R415-R417: the valley a reach cuts
    //
    // A reach's valley is its FLOOR, its WALL at the angle the rock and climate hold, and that wall fitted into the ground
    // it is cut into: see ValleyForm for what each part is and why. valley() returns the fitted surface, which stands at or
    // under the ambient ground and equals it outside the reach's own footprint, so the caller only grades it by discharge
    // (ValleyFloor.cut) and takes a plain minimum over reaches. A waterfall reach keeps the legacy envelope under the
    // legacy blend (legacyEnvelope, ValleyFloor.floor), which every plunge, gorge, sheet and spray formula was written
    // against, and the reaches meeting it blend to that form where they meet it (ValleyForm.markFalls).

    /** The valley surface one reach imposes under a column: at or under {@code height}, the ambient ground, and equal to
     *  it past the reach's footprint; infinite where no part of the reach is within the valley radius. */
    public double valley(int from,double gx,double gz,double height,double width) {return valley(from,gx,gz,height,width,Double.NEGATIVE_INFINITY);}
    /** The valley surface with its floor held at no lower than {@code level}: R242's valley round a fall. */
    public double valley(int from,double gx,double gz,double height,double width,double level) {
        if(fallByCell[from]!=null) {
            double envelope=legacyEnvelope(from,gx,gz,height,width,level);
            return Double.isFinite(envelope)?ValleyFloor.floor(height,envelope,1,grid.config.seaLevel()):envelope;
        }
        return formedValley(from,gx,gz,height,width,level,false);
    }
    /** The process envelope alone: the floor, foot, wall, terraces, spurs and bends a reach's valley is made of, before
     *  it is fitted into the ground -- what the wall would be if the upland stood far above it. For probes and renders;
     *  the sampler reads {@link #valley}. A waterfall reach answers with its legacy envelope under an upland far above. */
    public double envelope(int from,double gx,double gz,double width) {
        if(fallByCell[from]!=null) return legacyEnvelope(from,gx,gz,1e5,width,Double.NEGATIVE_INFINITY);
        return formedValley(from,gx,gz,Double.POSITIVE_INFINITY,width,Double.NEGATIVE_INFINITY,true);
    }
    /** Whether a reach's valley is the legacy envelope under the legacy blend: a waterfall reach. The sampler and the grade
     *  solver read {@link #legacyEnvelope} and {@link ValleyFloor#floor} for it, exactly as before, so no fall moves. */
    public boolean legacyValley(int from) {return fallByCell[from]!=null;}
    /** The legacy valley envelope, as pkg/trench left it: a surface of revolution round the displaced centreline whose wall
     *  is steepened to meet the column's own ground four fifths of the way out and whose head closes as a spoon, returning
     *  exactly {@code height+12} at the outer edge of its radius (ValleyFloor's sentinel). Kept for the waterfall reaches,
     *  so a fall's valley is exactly the one that commit measured. */
    public double legacyEnvelope(int from,double gx,double gz,double height,double width,double level) {
        // The envelope radius is bounded so the reach scan stays complete: 1.425 (curve hull) + meander + radius + .5 < scan+1.
        // Past .85 of a cell the radius-2 scan no longer holds it, and wideScan() then answers three for every cell of
        // the preset; widening it past what the scan holds silently makes the sampler depend on scan order.
        int base=offset[from],r=base/(STEPS+1);double radius=valleyRadius(),valley=Double.POSITIVE_INFINITY;
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        // Most of a reach's eight segments are outside the envelope of any one column, and Math.hypot is the
        // expensive way to find that out — it was 1.54% of all planet generation here alone. So a segment is
        // first rejected on its SQUARED distance in cell units, with a margin of one part in a million, which
        // is ten million times the rounding either formula can carry: anything this rejects was certainly
        // past the radius and the old code would have skipped it too. Whatever survives is still measured
        // with the same Math.hypot against the same radius, so d and everything downstream cannot move.
        double reject=radius/grid.config.cellWidth()*1.000001;reject*=reject;
        // R252. A valley ends where its river meets the sea. Measured to the reach's nearest point, the envelope past the
        // end of a marine reach is a bowl as round as the valley is wide, cut into whatever coast lies within it: a
        // round cove at the mouth of every river. It closes over a valley radius past the end instead.
        double past=pastMouth(from,gx,gz),mouth=past<=0?1:1-Noise.smooth(Noise.clamp(past/radius,0,1));
        if(mouth<=0) return valley;
        double head=pastHead(from,gx,gz);
        for(int j=0;j<STEPS;j++) {
            double ax=x[base+j],az=z[base+j],vx=x[base+j+1]-ax,vz=z[base+j+1]-az;
            double t=Noise.clamp(((gx-ax)*vx+(gz-az)*vz)/(vx*vx+vz*vz),0,1);
            double fx=ax+vx*t,fz=az+vz*t,lateral=lateral(r,(j+t)/STEPS);
            if(lateral!=0) {double len=Math.sqrt(vx*vx+vz*vz);fx-=vz/len*lateral;fz+=vx/len*lateral;}
            double dx=gx-fx,dz=gz-fz;
            if(dx*dx+dz*dz>=reject) continue;
            double d=Math.hypot(dx,dz)*grid.config.cellWidth();
            if(d>=radius) continue;
            double fade=mouth*(1-Noise.smooth(Noise.clamp((d-radius*.65)/(radius*.35),0,1)));
            double at=(j+t)/STEPS,slope=legacyWallSlope(r,at),floor=Math.max(grade(from,at),level)+1;
            // R168, R241. Beyond a channel HEAD the valley does not stop in a round cap: its floor climbs out of the
            // ground ahead of it at its own wall slope, between walls measured square to its axis, so the head closes
            // as a spoon the way a hollow ends in a hillside. The radial distance past the end vertex would draw a
            // half-disc as wide as the valley -- the capsule the close plans showed at every head.
            if(head>0&&j==0&&t<=0) {floor+=head*slope;d=Math.sqrt(Math.max(0,d*d-head*head));}
            // THE WALLS MEET THE GROUND inside the footprint, however far below it the grade lies. The fade lerps the
            // envelope toward the sentinel over the outer third of the footprint, and a wall that rose only at its natural
            // slope was still metres under the ground when the fade began: on SMALL, where that third was 19 m, the rest
            // of the climb was taken in one step -- a flat-floored trench of constant width round every river, because
            // the footprint was tied to the cell and the depth is not. So the wall keeps its OWN shape (open, canyon,
            // slot, terraced) and is steepened by exactly the factor that brings it up to THIS column's ground four
            // fifths of the way out, inside the fade, which carries it the rest of the way smoothly. Where the natural
            // wall already gets there -- shallow streams everywhere, and the larger presets -- nothing changes.
            //
            // Four fifths was measured, not chosen: on SMALL at the reported window, the largest share of ground steeper
            // than one in one in any distance band was 38% as it was, 41% with natural walls alone, 32% meeting the ground
            // at the fade's start, 24% at three quarters, 17% at four fifths, 20% at .85 and 33% at the footprint's edge.
            // A cubic blend from the floor into the ground instead, flat at the bank, was worse on SMALL (48%) and on a
            // CUBE massif (81%): it cut a full-depth vee to a mountainside a hundred metres over the grade.
            double depth=Math.max(0,height-floor),room=Math.max(radius*.8-width,Math.min(radius-width,8));
            double have=legacyWallRise(r,at,Math.max(0,room),radius);
            // An ambient height of ENVELOPE_ONLY or more means there is no ground to meet: the bare envelope, which is how
            // the channel-form tests read a valley's own shape (terraces, canyon walls) apart from any country around it.
            double scale=have>=depth||height>=ENVELOPE_ONLY?1:depth/Math.max(1e-3,have);
            double envelope=floor+legacyWallRise(r,at,Math.max(0,d-width),radius)*scale;
            valley=Math.min(valley,Noise.lerp(height+12,envelope,fade));
        }
        return valley;
    }
    /** The widest a shoulder is rounded, metres: the smooth minimum's width, and so the sentinel margin a wall has to
     *  clear at its extent. Sixteen metres rounds the top of a wall a hundred metres high by a sixth of it. */
    static final double SHOULDER_MAX=16;
    /** The fitted valley (or, {@code bare}, the process envelope alone) of a new-form reach: the minimum over its
     *  segments of each segment's section, which is continuous in position because every segment's term is, and the
     *  minimum of continuous terms is. A segment's term is read at the segment's OWN parameter, so nothing here keys on
     *  the projection parameter that jumps at a polyline vertex. */
    private double formedValley(int from,double gx,double gz,double h,double width,double level,boolean bare) {
        int base=offset[from],r=base/(STEPS+1);double radius=valleyRadius(),bound=form.bound[r],cw=grid.config.cellWidth();
        gx=unwrap(grid,gx,x[base]);gz=unwrap(grid,gz,z[base]);
        // The same squared-distance rejection as the legacy envelope, against this reach's radius bound.
        double reject=bound/cw*1.000001;reject*=reject;
        // The bend asymmetry reads the channel's curvature from the same two harmonics the meander is drawn with,
        // averaged over a channel width either side as bendSide does; the averaging windows are constants of the reach.
        double window=2*Math.PI*waves[r]*chWidth[from]*(1+.9*braidStrength[r])/Math.max(1,reachMeters[from]);
        double sinc1=sinc(window),sinc2=sinc(2.3*window),a=amp[r],first=grade(from,0),last=grade(from,1);
        var served=smallEntry(r);
        double servedReach=served==null?0:Math.pow(Math.sqrt(reject)+served.maxLat*1.01+1e-6,2);
        boolean legacy=!bare&&(form.legacyStart[r]||form.legacyEnd[r]);
        double mouth=1;
        if(legacy) {double past=pastMouth(from,gx,gz);mouth=past<=0?1:1-Noise.smooth(Noise.clamp(past/radius,0,1));}
        double valley=Double.POSITIVE_INFINITY;
        for(int j=0;j<STEPS;j++) {
            double ax=x[base+j],az=z[base+j],vx=x[base+j+1]-ax,vz=z[base+j+1]-az,vv=vx*vx+vz*vz;
            double s=((gx-ax)*vx+(gz-az)*vz)/vv,c=Noise.clamp(s,0,1),t=(j+c)/STEPS;
            // RT-R11: the served foot is at most maxLat from the undisplaced one, so a segment farther than the reject radius plus that is skipped (exact)
            if(served!=null) {double ex=gx-(ax+vx*c),ez=gz-(az+vz*c);if(ex*ex+ez*ez>servedReach) continue;}
            // lateral(r,t) and the bend curvature share their two sines.
            double lateral=0,curvature=0;
            if(served!=null) {
                lateral=served.lateral(t);curvature=served.curvature(t);
            } else if(a!=0) {
                double w=2*Math.PI*waves[r]*t,s1=Math.sin(w+phase[r]),s2=Math.sin(2.3*w+1.7*phase[r]);
                double envelope=Noise.smooth(Math.min(1,4*Math.min(t,1-t)));
                lateral=a*envelope*(s1+.38*s2)/1.38;
                curvature=envelope*(s1*sinc1+2.01*s2*sinc2)/3.01;
            }
            double len=Math.sqrt(vv),fx=ax+vx*c,fz=az+vz*c;
            if(lateral!=0) {
                if(served!=null) {double[] n=smoothNormal(base,j,c);fx+=n[0]*lateral;fz+=n[1]*lateral;}
                else {fx-=vz/len*lateral;fz+=vx/len*lateral;}
            }
            double dx=gx-fx,dz=gz-fz;
            if(dx*dx+dz*dz>=reject) continue;
            double d=Math.hypot(dx,dz)*cw;
            if(d>=bound) continue;
            // Signed distance across the segment's line, positive on the left normal; equal in size to d wherever the
            // foot lies inside the segment, and smaller in the wedge past a vertex, where it turns continuously.
            double across=(dz*vx-dx*vz)/len*cw;
            // Metres beyond an end of the reach, along its heading there; zero between its ends.
            double past=j==0&&s<0?-s*len*cw:j==STEPS-1&&s>1?(s-1)*len*cw:0;
            double v=formedSection(from,r,t,d,across,past,j==0,curvature,first,last,gx,gz,h,level,bare);
            if(legacy) {
                double share=legacyShare(from,r,t);
                if(share>0) {
                    // The legacy wall drawn from the width at this segment's own parameter, as the new form is: the
                    // caller's width jumps with the projection parameter at a vertex (a 2 m step on SMALL, reach 22075).
                    double fade=mouth*(1-Noise.smooth(Noise.clamp((d-radius*.65)/(radius*.35),0,1)));
                    double own=effectiveWidth(from,channelWidth(from,t,d));
                    double envelope=Math.max(grade(from,t),level)+1+legacyWallRise(r,t,Math.max(0,d-own),radius);
                    v=Noise.lerp(v,ValleyFloor.floor(h,Noise.lerp(h+12,envelope,fade),1,grid.config.seaLevel()),share);
                }
            }
            valley=Math.min(valley,v);
        }
        return valley;
    }
    /** How much of a reach's valley is drawn in the legacy form at t: all of it within .7 of the valley radius of a node a
     *  waterfall reach meets, which is how far that fall reach's legacy round cap reaches at full strength, and none of
     *  it from 1.4 radii on. */
    private double legacyShare(int from,int r,double t) {
        double radius=valleyRadius(),along=t*reachMeters[from],share=0;
        if(form.legacyStart[r]) share=1-Noise.smooth(Noise.clamp((along-.7*radius)/(.7*radius),0,1));
        if(form.legacyEnd[r]) share=Math.max(share,1-Noise.smooth(Noise.clamp((reachMeters[from]-along-.7*radius)/(.7*radius),0,1)));
        return share;
    }
    /** One segment's section. {@code d} metres from the displaced centreline, {@code across} the same measured across
     *  the segment's line with a sign (+ on the left normal), {@code past} metres beyond an end of the reach,
     *  {@code curvature} the channel's signed bend at t (+ turning right, so that side times curvature is + on the outside,
     *  as in {@link #bendSide}), {@code h} the ambient ground. */
    private double formedSection(int from,int r,double t,double d,double across,double past,boolean upstreamEnd,double curvature,double first,double last,double gx,double gz,
                                 double h,double level,boolean bare) {
        // The channel half-width, read here at the segment's own parameter rather than taken from the caller, who measured
        // it at the projection parameter: that jumps at a polyline vertex, and with it the width through a rapid's pinch or
        // along the taper -- 9.7 m against 13.1 m between columns 5 cm apart on SMALL reach 56399, which moved the floor's
        // edge and the whole wall with it. The caller's width is still what the legacy form is drawn from. (A drowned
        // mouth's narrowing past its end, mouthTip, is the SEA end's own closure here.)
        double width=effectiveWidth(from,channelWidth(from,t,d));
        double s=Noise.smooth(Noise.clamp(t,0,1)),room=ValleyForm.ends(form.room,r,s),bound=form.bound[r];
        // The floor stands a block over the water at the channel, and a channel width out it follows the reach's fall as
        // a straight line between its two nodes rather than the water's whole-block steps. The water is stored in whole
        // blocks and steps down one block over one grade sample; a floor ruled across from it carried every step out to
        // the valley wall as a ramp five to eight metres wide and dead straight, which a wide floor showed as a ladder of
        // lines across the plain (SMALL, X-4040 Z6510). Held to two blocks either way of the water, so a real knickpoint
        // or a lake level still shows in the floor; at both nodes the two agree, so neighbouring reaches meet.
        double water=grade(from,t),floorLevel=Math.max(water,level)+1;
        if(level==Double.NEGATIVE_INFINITY) {
            double line=Noise.lerp(first,last,Noise.clamp(t,0,1));
            floorLevel+=Noise.clamp(line-water,-2,2)*Noise.smooth(Noise.clamp((d-width)/(width+4),0,1));
        }
        double canyon=ValleyForm.ends(canyonEnds,r,s),slot=ValleyForm.ends(slotEnds,r,s);
        double rock=ValleyForm.ends(form.wall,r,s);
        // Canyons and slots stand steeper than the rock's open slope, as the legacy wall did (1.5 at full canyon, and a
        // slot three and a half steeper again), but from the rock's own angle rather than from one number for the planet.
        double slope=rock+(1.5-rock)*canyon+3.5*slot;
        double reach=room*ValleyForm.ends(form.extent,r,s);
        // Which side of the channel, continuously: +/-1 wherever the foot is inside the segment, turning through zero in
        // the wedge past a vertex. Only ever read where the column is past the floor, which starts at least .85 of a
        // channel half-width out, so it is never read at the apex where it is undefined.
        double sigma=d>1e-9?Noise.clamp(across/d,-1,1):0;
        // Bends: + on the outside (the cut bank), where the wall stands steeper and closer; - on the slip-off side. Gated on
        // the swing being a real share of the valley, so a creek's wiggle does not lean a valley wall.
        var served=smallEntry(r);double swing=served==null?amp[r]:Math.max(amp[r],served.maxLat);
        double bend=sigma*curvature*Noise.smooth(Noise.clamp(swing*grid.config.cellWidth()/(.2*reach),0,1));
        // R416. Spurs: the valley's axis swings from one side of the channel to the other along the reach.
        double spurPhase=form.phase[r]+2*Math.PI*t*reachMeters[from]/form.wavelength[r],spurAmp=ValleyForm.ends(form.spur,r,s);
        double spurSin=Math.sin(spurPhase),spurCos=Math.cos(spurPhase),spur=spurAmp*spurSin;
        double shift=sigma*spur*.55*Math.max(0,reach-width);
        // R415. The floor, out to a share of the run so a wall always has room to stand, narrower on the cut-bank side.
        // A terraced valley's terraces ARE its old floodplain, abandoned as the river cut down, so the active floor they step
        // up from is that much narrower.
        double terraced=Noise.smooth(Noise.clamp(ValleyForm.ends(terraceEnds,r,s)*1.6,0,1));
        // At most a third of the way from the channel's edge to the extent, so the wall keeps two thirds of the run: a floor
        // out to half the extent left SMALL's braided rivers bluffs of one in one 30-50 m from the water.
        double floorOut=width+Math.max(0,Math.min(ValleyForm.ends(form.floor,r,s),width+Math.max(0,reach-width)/3)-width)*(1-.4*Math.max(0,bend))*(1-.6*terraced);
        // And the wall is not one plane: a quarter-turn out of step with the spurs it steepens and lays back, a buttress
        // where the spur's nose comes in and a re-entrant between, so a straight reach does not draw two parallel ramps.
        double wallSlope=slope*(1+.5*bend)*(1+.4*spurAmp*sigma*spurCos);
        // A floor is built where the valley has room for it. Where the ground stands higher than the wall could climb from
        // the floor's edge by the extent, the floor gives way to the wall, down to none at all: a big river through high
        // ground runs in a vee or a narrow floor, not on a wide flat hemmed in by bluffs. Read from this column's own
        // ground, so the floor's edge follows the country it is cut into; continuous in it, and never for the bare
        // envelope. Without this SMALL's braided lowland rivers kept 140 m floors under 50 m of hills and the trench probe
        // found 44% of the ground 30-40 m from them steeper than one in one.
        if(!bare&&h>floorLevel) floorOut=Noise.clamp(reach-(h-floorLevel)/Math.max(.05,wallSlope),Math.min(width,floorOut),floorOut);
        double inner=Math.max(.85*width,floorOut-shift);
        double outer=Noise.clamp(reach*(1-.15*bend)-shift,inner+4,room);
        double apron=ValleyForm.ends(form.foot,r,s)*(1-.6*canyon)*(1-.8*Math.min(1,slot));
        double round=ValleyForm.ends(form.shoulder,r,s)*(1-.5*canyon);
        double lateral=d;
        double close=0;
        // A node the main stem runs straight through is an interior vertex of that river, not an end: the valley goes on
        // round it on the radial distance, as round every vertex of a reach, so the wedge on the outside of the turn is
        // covered. Closing both reaches' valleys there left that wedge to neither, and each closed as a wall across the
        // valley floor (SMALL, reach 42151). Behind the start of a reach something feeds, the floor climbs at the reach's
        // own fall, so the round join never sinks below the floor of the steeper reach above it.
        byte kind=past<=0?-1:upstreamEnd?form.start[r]:form.end[r];
        if(kind==ValleyForm.FED&&upstreamEnd) {
            // And at least as high as the floor of the reach it continues, read back up that reach's own water: behind
            // the node the round join lies in the upstream reach's valley, and the grade solver caps a smaller reach under
            // the valley of any larger one, the reach below it included. Climbing at this reach's own fall alone, a gentle
            // reach below a lake outlet held the outlet's water down to its own floor over a hundred metres upstream of the
            // node, and the outlet fell 120 m in forty -- a wall of water 47 blocks high (CUBE, X34825 Z-5668).
            double node=floorLevel;
            floorLevel+=past*Math.max(0,first-last)/Math.max(8,reachMeters[from]);
            // Read at the column's own place along the reach above, found by projecting onto it (at the non-jumping
            // parameter, or the floor stepped with the projection at a vertex): counted back from the node along this
            // reach's heading it undershot wherever the reach above came in at an angle. Climbing from the node's floor
            // no steeper than one in one, since just behind the node a reach above that bends back past the column
            // projects well up its own length: taken whole there the floor stepped 2 m across the node (SMALL, reach
            // 10073).
            int up=form.inflow[r];
            if(up>=0&&level==Double.NEGATIVE_INFINITY)
                floorLevel=Math.max(floorLevel,Math.min(node+past,grade(up,softParameter(up,project(up,gx,gz),gx,gz))+1));
            past=0;
        } else if(kind==ValleyForm.CONTINUES&&!upstreamEnd) past=0;
        if(past>0) {
            // The ends: no round caps. The section runs straight on past the end, measured across the reach's heading,
            // narrowing as it goes and closing into the ground over a length set by what lies beyond (ValleyForm).
            double length,narrow=2;
            if(upstreamEnd) switch(kind) {
                case ValleyForm.SPRAY->{length=form.hollow[r];narrow=1.5;}
                case ValleyForm.AMPHITHEATRE->{length=.8*form.hollow[r];narrow=3;}
                // A lake's outlet opens out of the basin as a shallow broad hollow. Closed over a couple of channel
                // widths, as it first was, its valley walls ended in a straight cliff across the head (LARGE, reach 195320).
                case ValleyForm.OUTLET->length=form.hollow[r];
                case ValleyForm.SEEP->length=form.hollow[r];
                default->length=Math.max(3,.5*width);
            }
            else switch(kind) {
                // A tributary's valley runs on past the node it joins at, narrowing, over the river's half-width and most of
                // its own wall: closed inside the river alone, its outer wall ended along a straight line through the node
                // wherever the river's own valley did not happen to reach round it (LARGE, X-46120 Z-44140).
                case ValleyForm.JOINS->length=Math.max(6,downstreamWidth[from]+.6*Math.max(0,outer-inner));
                case ValleyForm.SEA->length=.8*bound;
                case ValleyForm.TERMINAL->length=.7*bound;
                default->length=Math.max(3,.5*width);
            }
            double x=past/length;
            if(x>=1) return bare?Double.POSITIVE_INFINITY:h;
            lateral=Math.abs(across);
            double share=1-Math.pow(x,narrow);
            if(upstreamEnd&&kind==ValleyForm.SPRAY) {
                // R417. A spray of converging hollows: two or three hollows fanned out upslope from the head, each
                // narrower than the valley they join. At the head itself every hollow's axis passes through the start of
                // the channel, so the fold is continuous with the section below it. The axes curve outward as they climb,
                // as fingers of a hand do, rather than running out as straight rays; and the spur left between two hollows
                // is rounded by a smooth minimum a quarter of a hollow wide, which grows from nothing at the head so the
                // fold still meets the section below it exactly.
                int n=form.branches[r];double fold=Double.POSITIVE_INFINITY,soft=.25*Math.max(0,outer-inner)*Noise.smooth(Math.min(1,x/.15));
                for(int b=0;b<n;b++) {
                    double angle=form.spread[r]*((n==2?b-.5:b-1)+form.skew[r]);
                    double axis=past*Math.tan(angle)*(.55+.9*x),gap=Math.abs(across-axis);
                    fold=b==0?gap:ValleyForm.shoulder(fold,gap,soft);
                }
                // Each hollow narrower than the valley it joins -- two thirds as wide -- but only as they part: at the head
                // they are the valley, or the section would narrow by a third across a single column (LARGE, reach 401549).
                lateral=Math.max(0,fold);share*=1-.35*Noise.smooth(Math.min(1,x/.3));
            }
            outer=inner+Math.max(2,(outer-inner)*share);
            // How far the section has closed: an amphitheatre keeps its depth to a steep headwall; the rest shallow out.
            close=kind==ValleyForm.AMPHITHEATRE&&upstreamEnd?Noise.smooth(Noise.clamp((x-.45)/.55,0,1)):Noise.smooth(x);
        }
        double run=outer-inner,p=lateral-inner;
        double foot=Math.max(1,apron*run);
        // R168: terrace treads that keep one width all along a reach are a staircase cut to a ruler. Their widths swing by
        // a quarter along the reach and differ side to side, so each riser wanders in plan and the number of treads that
        // fit changes as it goes.
        // At twice the spurs' frequency, from their own sine and cosine (the double angle), so it costs no trigonometry.
        double treads=1+.5*spurSin*spurCos+.12*sigma;
        double wall=floorLevel+formedRise(r,s,p,run,wallSlope,foot,treads,terraced);
        if(bare) return wall;
        // Fitted into the ground. Where the wall reaches the upland inside the extent, the rim is simply where it meets
        // the ground. Where it cannot, the shortfall is taken up the wall (ValleyForm.shortfall), so the wall steepens and
        // still meets the ground by the extent -- tangentially, not at a cliff.
        double rise=Math.max(0,h-floorLevel);
        double k=Math.min(SHOULDER_MAX,round*rise),margin=k+1;
        double shortfall=Math.max(0,h+margin-(floorLevel+formedRise(r,s,run,run,wallSlope,foot,treads,terraced)));
        double envelope=wall+shortfall*ValleyForm.shortfall(p/run);
        if(close>0) envelope=Noise.lerp(envelope,Math.max(envelope,h+margin),close);
        // A guard that never binds inside the extent, which is at most ROOM of the radius: past an end, where the section
        // is measured across the heading, the column's own distance to the reach is what the scan bound is kept on.
        double guard=Noise.smooth(Noise.clamp((d-ValleyForm.ROOM*bound)/((1-ValleyForm.ROOM)*bound),0,1));
        if(guard>0) envelope+=guard*Math.max(0,h+margin-envelope);
        return ValleyForm.shoulder(h,envelope,k);
    }
    /** The wall's rise over the floor at p metres past the floor's edge, for a wall run of {@code run} metres to the
     *  valley's extent: the rock's slope entering the floor through the colluvial foot, and on a terraced reach the inner
     *  half of the run replaced by a staircase of treads and short risers, as the legacy wall had it. */
    private double formedRise(int r,double s,double p,double run,double slope,double foot,double treads,double terraced) {
        if(p<=0) return 0;
        double rise=slope*ValleyForm.footed(p,foot);
        // Terraces need room: a belt of treads has to fit inside the wall's run, so they fade in from 24 m of run.
        double terrace=terraced*Noise.smooth(Noise.clamp((run-24)/24,0,1));
        if(terrace<=0) return rise;
        double tread=ValleyForm.ends(treadEnds,r,s),belt=.5*run,levels=3;
        double gentle=levels*tread/belt,u=Math.min(p,belt)*gentle/tread*treads,k=Math.floor(u),f=u-k;
        // Riser steepness from a smoothstep band, never a power taper (trap 7). A terrace scarp is a slope of twenty to
        // thirty-five degrees, not a cliff: the band is over a third of a tread's width and at least five metres, so a
        // three to seven metre riser lays back to about one in one or gentler. At a fifth of a tread and a metre and a
        // half, as the legacy wall had it, every riser was a cliff of two to four, and once the wider valleys of the 64 m
        // presets stopped hiding them the terraces were the wall band the trench probe found 30-50 m out on SMALL (45%
        // of the ground steeper than one in one there, against 3% within 10 m).
        double band=Noise.clamp(5*levels*treads/belt,.35,.6);
        double stepped=tread*(k+Noise.smooth(Noise.clamp((f-(1-band))/band,0,1)))+Math.max(0,p-belt)*slope;
        return Noise.lerp(rise,stepped,terrace);
    }
    /** A valley's footprint, metres. R168: at least {@link #VALLEY_FLOOR_METRES}, because how far a river's grade lies under
     *  the ground beside it is set by the relief the coarse grid cannot see, which does not shrink with the cell. Tied to
     *  the cell alone it was 54 m on the 64 m presets, and a river twenty metres under its banks could not lay its walls
     *  back into that: it stood in a flat-floored trench with a riser at the footprint's edge. Past .85 of a cell the
     *  sampler must scan three cells out to stay complete, so every cell of such a preset scans wide
     *  ({@link #wideScan}); a valley is at most 1.8 cells, which that scan holds (1.425 + MEANDER_CAP + 1.8 + .5 < 4). */
    private double valleyRadius() {
        double cell=grid.config.cellWidth();
        return Math.min(640,Math.max(cell*.85,Math.min(cell*1.8,VALLEY_FLOOR_METRES)));
    }
    /** The narrowest a valley's footprint may be, whatever the cell: just under the 108.8 m the 128 m presets already have,
     *  so it reaches only the 64 m presets (SMALL and CUBE) and no other preset scans wide for it. */
    static final double VALLEY_FLOOR_METRES=108;
    /** An ambient height this high asks {@link #valley} for the bare envelope, with no ground to steepen it toward. */
    public static final double ENVELOPE_ONLY=1e4;
    /** Whether this preset's valleys reach past .85 of a cell, so every column must scan three cells out. */
    private boolean wideValleys() {return valleyRadius()>grid.config.cellWidth()*.85+1e-9;}
    /** The valley radius a reach's term reaches to, and so the radius the reach scan must be complete for. For most
     *  reaches {@link #valleyRadius()}: .85 of a cell, which a radius-2 scan holds (1.425 curve hull + MEANDER_CAP +
     *  radius + .5 < 3 cells), but never under {@link #VALLEY_FLOOR_METRES}, for which the 64 m presets scan radius 3
     *  everywhere. For a reach wide enough to be stamped into the radius-3 scan, {@link #WIDE_VALLEY} cells: the stamp
     *  covers every cell within three of the reach's own, and a column within 1.425 + MEANDER_CAP + 1.75 cells of that
     *  cell's centre rounds to a cell within 3.855, so within three, so it both scans radius 3 and finds the reach. A
     *  waterfall reach keeps the legacy radius with the rest of its legacy valley. */
    double valleyRadius(int from) {return fallByCell[from]!=null?valleyRadius():form.bound[offset[from]/(STEPS+1)];}
    /** R415. Valley radius, in cells and capped in metres, of a reach stamped into the widened scan. On SMALL a trunk
     *  river 66 m wide had 54 m of radius to cut its whole valley in and stood in a trench; a flat floor many channel
     *  widths across needs the room. */
    static final double WIDE_VALLEY=1.75,WIDE_VALLEY_CAP=1280;
    private double ends(float[] values,int reach,double t) {return Noise.lerp(values[2*reach],values[2*reach+1],Noise.smooth(Noise.clamp(t,0,1)));}
    /** Deep-canyon character of a reach at t, zero to one, interpolated from its two nodes. */
    public double canyon(int from,double t) {return ends(canyonEnds,offset[from]/(STEPS+1),t);}
    /** Slot-canyon character: the narrow, near-vertical end of the canyon range. */
    public double slot(int from,double t) {return ends(slotEnds,offset[from]/(STEPS+1),t);}
    /** How strongly abandoned floodplain terraces step the valley floor at t. */
    public double terrace(int from,double t) {return ends(terraceEnds,offset[from]/(STEPS+1),t);}
    /** R415. The valley floor's half-width past the channel edge at t, in channel half-widths, before it is fitted into
     *  the valley's extent: for reports. */
    public double floorRatio(int from,double t) {return ends(form.floor,offset[from]/(STEPS+1),t)/Math.max(1e-9,effectiveWidth(from,width(from)))-1;}
    /** R407. The slope a reach's valley wall stands at, at t, before any bend leans it: the rock's own angle, steepened
     *  by the canyon and slot characters. For reports. */
    public double wallSlope(int from,double t) {
        int r=offset[from]/(STEPS+1);double rock=ends(form.wall,r,t);
        return rock+(1.5-rock)*canyon(from,t)+3.5*slot(from,t);
    }
    /** CONFLUENCE. The k-th (0 receiving reach, 1 major inflow) reach of the river the reach {@code from} runs into as a
     *  non-major inflow, or {@code -1}: the reach is a main stem, drains to the sea or a lake, or has no such river. */
    public int trunkReach(int from,int k) {return trunk[2*from+k];}
    /** R252. Whether a cell's reach empties into the sea. */
    boolean marine(int from) {return marine[from];}
    /** The legacy wall: height of the legacy envelope above its floor at a distance past the channel edge, for the
     *  waterfall reaches and the reaches that blend to them.
     *
     *  Every term is a continuous function of distance and of t, and the sampler takes the minimum over all
     *  reaches, so a per-reach shape here cannot print a nearest-reach flip as a cliff. The character is read
     *  from the reach's two NODES rather than from the reach, so where a canyon reach meets an open one the
     *  walls lay back along the reach instead of stepping at the join.
     *
     *  Canyons steepen the wall: a fixed .20-.42 slope drew every hard-rock gorge as the same open V, which is
     *  what the rendered sections showed. Terraces replace the inner part of the wall with a gentle staircase
     *  of treads and short risers — a staircase over a slope s has treads H/s wide, so wide terraces need a
     *  gentle average slope across the terrace belt, and the ordinary wall resumes beyond it. Riser steepness
     *  comes from a narrow smoothstep band, never from a power taper. */
    /** A reach's natural wall slope at t: open valley, canyon and slot. */
    private double legacyWallSlope(int r,double t) {
        double base=.20+.22*(1-grid.config.erosion());
        return base+(1.5-base)*ends(canyonEnds,r,t)+3.5*ends(slotEnds,r,t);
    }
    private double legacyWallRise(int r,double t,double past,double radius) {
        double slope=legacyWallSlope(r,t);
        double rise=past*slope,terrace=Noise.smooth(Noise.clamp(ends(terraceEnds,r,t)*1.6,0,1));
        if(terrace<=0)return rise;
        double tread=ends(treadEnds,r,t),belt=radius*.5,levels=3;
        double gentle=levels*tread/belt,u=Math.min(past,belt)*gentle/tread,k=Math.floor(u),f=u-k;
        double stepped=tread*(k+Noise.smooth(Noise.clamp((f-.8)/.2,0,1)))+Math.max(0,past-belt)*slope;
        return Noise.lerp(rise,stepped,terrace);
    }
    public static double distanceSquared(long projection) {return Math.abs(Float.intBitsToFloat((int)(projection>>>32)));}
    /** Which side of the centreline the projected column lies on: +1 along the reach's left normal, -1 right. */
    public static double side(long projection) {return Float.intBitsToFloat((int)(projection>>>32))<0?-1:1;}
    public static double parameter(long projection) {return Float.intBitsToFloat((int)projection);}
    // ---- hunk RR accessors (RR-2): additive, read-only. ----
    /** The raw water-surface slope of a reach, {@code (nodeGrade[from] - nodeGrade[to]) / max(8, reachMeters)}, metres per metre; may be
     *  zero or negative on a priority-flood flat. The classifier smooths it along the stem. */
    public double waterSlope(int from,int to) {return (nodeGrade[from]-nodeGrade[to])/Math.max(8,reachMeters[from]);}
    /** Rock hardness of the reach's province, 0 to 1. */
    public double hardness(int from) {return hardnessBy[from];}
    /** The reach's width character, the rock, slope, climate and load factor of the hydraulic width law (about .5 to 1.7). */
    public double character(int from) {return characterBy[from];}
    /** Moisture of the reach's cell as the network was built, 0 to 1. */
    public double moisture(int from) {return moistureBy[from];}
    /** Measured valley relief of the reach: metres the valley shoulder stands above the mean water level. */
    public double relief(int from) {return reliefBy[offset[from]/(STEPS+1)];}
    /** The free-meander gate of the legacy planform (low slope, soft rock, real discharge, not braided), 0 to 1. */
    public double alluvial(int from) {return alluvialBy[offset[from]/(STEPS+1)];}
    // ---- end hunk RR accessors ----
}
