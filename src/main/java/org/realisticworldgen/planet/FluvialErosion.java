package org.realisticworldgen.planet;

/** Landscape evolution on the coarse height field: stream-power incision solved to EQUILIBRIUM against tectonic uplift,
 *  in rock of varying strength and under the rain the climate gives it; slopes steeper than their rock can hold fail
 *  onto their foot; hillslopes relax by nonlinear creep; and what is stripped travels down the network and is laid down
 *  where the flow can no longer carry it. R405, R406, R408, R409, R410.
 *
 *  WHY THIS EXISTS. Every height field this model had before was a sum of smooth fields -- plate potential, fold waves,
 *  octaves of value noise -- and no amount of tuning makes that family of shapes read as ground. A summed field is
 *  symmetric: its hollows are its humps upside down, so it prints as broad swells and saddles, which is exactly what a
 *  player calls "wave functions in 3D" (R168). Erosion is not symmetric. Water collects, so incision grows with the
 *  water draining through a point, which cuts NARROW valleys and leaves BROAD ridges between them; run over a whole
 *  continent the same operator produces a branching network, concave long profiles, sharp interfluves and filled
 *  basins, none of which a noise sum can make.
 *
 *  R405, THE EQUILIBRIUM. Detachment-limited stream power, dh/dt = U - K Q^m S with n = 1. For a fixed receiver graph
 *  its steady state needs no time stepping at all: dh/dt = 0 gives the slope to the receiver, S = U / (K Q^m), so in
 *  ONE walk from the outlets upstream (the ordering of Braun and Willett 2013)
 *  <pre>    h_i = h_receiver + l_i * U_i / (K_i * Q_i^m)</pre>
 *  which is the dt-to-infinity limit of the implicit update this class used to take ten small steps of -- the approach
 *  of Cordonnier et al. 2016, "Large scale terrain generation from tectonic uplift and fluvial erosion". The graph
 *  depends on the heights, so the planet is re-routed and re-solved until the heights stop moving (a handful of routes;
 *  see ROUTES). Each cell's water is shared between all its lower neighbours rather than sent down one (FLOW_EXPONENT),
 *  so its graded height is a drop above the flow-weighted mean of its receivers. The ten-pass transient this replaced was a shape set by how long the loop ran: its
 *  own notes said equilibrium would take hundreds of passes, and at 58-90 ms a pass on LARGE that was minutes.
 *
 *  THE BUILT SURFACE IS THE UPLIFT BUDGET. The tectonic surface this receives -- massif bodies (R240), belts over their
 *  forelands, the continental pedestal -- is the rock the plates have raised to date, and the equilibrium above is the
 *  profile erosion would bring it down to. So each cell ends at the LOWER of the two: min(built, graded). Where the
 *  graded profile stands under the built ground, the river has cut the ground down to grade (valleys in a range, a
 *  dissected upland); where it stands above it, uplift has not raised that ground to its graded height yet and nothing
 *  erodes it (a coastal plain, a plateau behind a knickpoint, a foreland basin). That is what keeps relief set by the
 *  tectonics -- no peak can rise above the height its plates gave it, and a belt keeps standing over its foreland
 *  because the belt's graded channels are steep and the foreland's gentle -- and it is why nothing here needs the
 *  isostatic rebound and divide uplift the transient carried: those existed to stop ten passes planing the belts down,
 *  and an equilibrium bounded by the built ground cannot plane anything below its own grade.
 *
 *  U / K, IN METRES. With drainage counted in CELLS of runoff and length in cells, U/K is a length: the drop per cell of
 *  a channel draining one cell ({@link #STEEPNESS}). The area exponent is one half, and that is not a free choice: real
 *  drainage area in square metres is the cell count times w^2, so a channel's drop over one cell of width w is
 *  (U/K) w^(1-2m) / Q^m -- independent of the cell width exactly when m = 1/2. The same constants therefore carve the
 *  same landscape shape at every preset from 64 m cells to 1,024 m ones, which is the scale invariance the transient
 *  had, arrived at honestly; and one half is the middle of the measured concavity indices of real rivers (0.4-0.6).
 *
 *  R409, RAIN. The water in Q is RUNOFF, not area: each cell contributes the rain that falls on it less what evaporates,
 *  read from a climate derived on the uneroded ground by the same method that derives the climate after it
 *  ({@link PlanetModel}'s deriveClimate). A windward flank, which the orographic term makes wet, carries more water
 *  per cell of catchment and grades lower -- cut deeper -- than its rain shadow, and a desert's channels carry almost
 *  nothing, grade steep, and leave its relief as the tectonics built it. Creep is slowed where it is dry, so a desert's
 *  crests also stay sharper.
 *
 *  R408, ROCK. K is the rock's erodibility ({@link RockStrength#erodibility}): a channel crossing a hard bed or a pluton
 *  grades six times steeper than one in shale, so the hard rock stands as ridges, hogbacks and inselbergs and the weak
 *  is stripped into strike valleys and lowland. The slope-failure threshold reads the same strength.
 *
 *  R410, THRESHOLD SLOPES. A cell standing more than its rock's critical angle ({@link RockStrength#criticalSlope}, read
 *  in true metres over the distance between cell centres) above a neighbour fails, and the excess goes to the foot.
 *  What lands on a channel is carried off by it and joins the sediment, what lands on the shore is taken by the waves,
 *  and what lands on hillslope ground stays, and is counted in the TALUS field.
 *
 *  R405, NONLINEAR CREEP. Hillslope flux q = D S / (1 - (S/Sc)^2) (Roering et al. 1999): linear on gentle ground, rising
 *  without bound as the slope approaches the critical one, so crests round while midslopes straighten towards the
 *  limit. Explicit, sub-stepped, bounded by construction, and carried a physical distance (see CREEP_METRES).
 *
 *  R406, DEPOSITION. The material removed is routed down the same network. Each reach can carry a flux proportional to
 *  its water and its slope; where more arrives than it can carry it deposits until its slope carries the rest, and a
 *  closed basin takes what reaches it up to a share of its depth. The deposit then spreads to its neighbours down to a
 *  low depositional angle, so a load does not lie as a one-cell line along the flow path but as a fan, an apron, a
 *  valley fill. What reaches the sea is delivered to it: the sea bed is OceanFloor's and nothing here touches it.
 *
 *  DETERMINISM. No random state: flow is routed by a priority flood ordered on (height, cell index), and every pass is
 *  a walk over that ordering or a Jacobi sweep in index order. Same seed and settings give the same landscape, on any
 *  thread. */
public final class FluvialErosion {
    private FluvialErosion() {}
    /** Routes at most. Each is a priority flood and an equilibrium walk (about a hundred milliseconds on LARGE). The
     *  graded surface of one route drains almost exactly as the surface it was solved on, so the solution settles fast:
     *  measured on SMALL, the mean change per route fell 9.4, 2.5, 1.5, 1.1, .79, .65 m against a mean lowering of 8.5 m,
     *  and twelve routes (with the single-receiver form) left the mean lowering 0.2 m from six. */
    private static final int ROUTES=6;
    /** Stop early once a route moves the land by less than this, in metres on average. The receivers never quite stop
     *  moving -- on a filled flat two outlets a millimetre apart trade cells from one route to the next, a few hundred
     *  per route on SMALL -- so the test is on the heights. */
    private static final double SETTLED=.15;
    private static final boolean DEBUG=Boolean.getBoolean("rwg.erosion.debug");
    /** U / K: the drop, in metres, over one cell of a channel carrying one cell of runoff, in middling rock with no
     *  active uplift. A lowland river carrying ten thousand cells of runoff then falls 12 cm a cell, and a divide stands
     *  about this far above the channel beside it. It decides how far below the built ground the network is graded, and
     *  was set on the measured lowering and relief (seed 847): at 8 the lowland was graded nearly flat -- 256 m windows
     *  under 20 m of relief went from 10.2% of MEDIUM's land to 18.3% and the mean lowering was 13-17 m -- and at 24 the
     *  equilibrium removed 2.0-2.8 m on average, less than the ten-pass transient it replaced (4.8 m). At 12 it removes
     *  7-9 m, belts cut 18-25 m where they are wet and the lowland keeps its hills. */
    static final double STEEPNESS=12;
    /** How much steeper tectonic uplift makes the graded profile at a full belt: U grows with the uplift field, so a
     *  collision belt's channels grade UPLIFT_GAIN + 1 times steeper than a passive lowland's. The share of the uplift
     *  counted uses the same saturation the pedestal's swell uses (90 model metres), so the steepness follows the ground
     *  the belt was built as. Set on MEDIUM's high ground, which the built surface puts at 8.5 / 3.0 / 0.7% of land at
     *  200-300 / 300-400 / 400+ m above the sea: a gain of 6 left 3.6 / 1.0 / 0.2% (the massifs graded away, R240), 30
     *  left dry belts untouched, 10 leaves 8.1 / 2.3 / 0.3% with valleys cut through the ranges. */
    static final double UPLIFT_GAIN=10,UPLIFT_SATURATION=90;
    /** The least runoff a cell's catchment is taken to carry, in cells, so a desert divide's drop stays finite. */
    private static final double RUNOFF_FLOOR=.05;
    /** R409. Runoff from precipitation: rain less evaporation, the evaporation growing with warmth. On the climate's
     *  own scale (moisture .04 to 1, mean near .52) this gives a temperate cell about .4 of a cell of runoff, a wet
     *  windward one .85 and a hot desert essentially none. */
    static double runoff(double precipitation,double temperature) {
        double warm=Noise.clamp((temperature+1)*.5,0,1),evaporation=.12+.18*warm;
        return Math.max(RUNOFF_FLOOR,(precipitation-evaporation)/(1-evaporation));
    }
    /** Runoff, in cells, at which a cell is a CHANNEL: what failure and creep deliver to it is carried away rather than
     *  left, and it is held at its grade. Twelve cells of temperate runoff is about thirty cells of catchment -- the
     *  divide area the transient used. */
    private static final double CHANNEL_RUNOFF=12;
    /** R410. Passes of slope failure, and the rate: the share of each drop to a lower neighbour that a failing cell sheds
     *  in a pass, per unit of excess steepness over the critical (so a cell a tenth over its angle sheds at the cap),
     *  capped so the sum over its eight neighbours -- the sides counted whole and the diagonals at DIAGONAL, the
     *  isotropic nine-point Laplacian's weight -- stays under the explicit limit of a half.
     *
     *  Relaxed by diffusion rather than pair by pair. The textbook thermal-erosion step sheds each over-steep drop to
     *  exactly the critical one, and repeated it converges on the lowest surface every pair of which stands at most the
     *  critical drop apart along the grid's eight directions: a cone over the grid's own chamfer metric, octagonal, with
     *  planar faces meeting in straight lines. A diffusion that runs only where the ground is over-steep stops as soon
     *  as it is not, at whatever smooth shape it reached. After the first pass only cells round the ones that moved are
     *  looked at again, which is the same answer at a small fraction of the cost. */
    private static final int FAILURE_PASSES=40;
    private static final double FAILURE_RATE=1,FAILURE_CAP=.1,DIAGONAL=.25;
    /** R405. Nonlinear creep: how far it carries ground, in METRES; the most diffusivity one sub-step may take (D dt / w^2);
     *  the ceiling on S/Sc; and how much slower creep is in the driest country than the wettest.
     *
     *  In metres, unlike the stream power, because creep is a hillslope process with a length of its own and no reason to
     *  follow the grid: what it does to a coarse field is (L / w)^2, a rounding of divides on SMALL's 64 m cells and next to
     *  nothing on the kilometre cells of VERY_LARGE, whose hillslopes are wholly sub-grid (R413's lane). Carried in cell
     *  units at .096 on every preset, it planed LARGE at the kilometre scale: measured with the sampler (MountainReportMain,
     *  seed 847), 1 km windows under 60 m of relief were 32.2% of LARGE's land under the transient, 41.5% with that creep
     *  and 37.0% with none. Thirty metres gives SMALL .22, MEDIUM .055, LARGE .008. Kept small for the transient's reason
     *  too: this is the term that SMOOTHS.
     *
     *  Stability: the sum over a cell's eight neighbours of the per-step diffusivity times the nonlinear factor at the
     *  ceiling, 5 x .012 x 5.3 = .32, stays under the explicit limit of one half, and each pair's flux is also capped at a
     *  quarter of the step between them, so no sub-step can invert a slope. */
    static final double CREEP_METRES=30;
    private static final double CREEP_STEP=.012,CREEP_RATIO_CAP=.9,CREEP_DRY=.35;
    /** R406. Transport capacity per cell of runoff and per metre-per-cell of slope, in the same units as the load
     *  (metres over one cell of area). A mountain channel falling metres a cell carries everything; a lowland reach
     *  falling centimetres carries what its water can, and a range front, where the slope breaks, is where the load
     *  first exceeds it. The share of the load laid down on land is steep in this number, and it was set on that share
     *  and on where the deposit lies (seed 847, SMALL): at 12, 4% was laid down and the rest reached the sea; at 2, 34%,
     *  with a median deposit of 13 m sheeting whole plains; at .3, 70%. At 5 it is 10% on SMALL and 19% on MEDIUM, as
     *  valley fills, fans below the ranges and basin plains. */
    static final double TRANSPORT=5;
    /** R406. The share of a closed basin's depth, under its spill, that sediment may fill. The rest stays a hollow for
     *  the lake model: the tectonic basins that make lakes are subsiding as they fill, and one filled to its spill is no
     *  longer a basin at all. A quarter, from a measurement: at .55 the transform troughs filled until the drainage no
     *  longer ran along them (TectonicCausalityTests: .362 of the rivers in a transform zone along its strike against
     *  .355 elsewhere, where the trace must deflect three points more); at .25, .384 against .352. */
    static final double FILL_SHARE=.25;
    /** R406. The share of its depth a basin kept CLOSED may fill to (closedBasins): more than an open one, because what
     *  keeps it closed is either subsidence deeper than any fill or a climate that dries its lake to a playa, and a
     *  playa is a basin filled to its floor. At the open basins' quarter, a fifth of MEDIUM's whole sediment load reached
     *  basins already full to their share and was not laid anywhere. A tectonic basin is never filled shallower than
     *  TECTONIC_DEPTH (see closedBasins): measured with this share alone, LARGE came out with 189 lake records where the
     *  transient left 206 and SMALL with 17 against 29, 7 of them dry; with the floor, 189 (63 dry) and 27 (6 dry). */
    static final double KEPT_FILL=.6;
    /** R406. Metres under its spill a hollow must lie before it is a basin whose fill is capped. Shallower hollows are the
     *  roughness of the ground, and a load fills them like any other low ground: capped, every centimetre-deep pit in a
     *  plain held its neighbour's deposit back, and the load lay as one-cell lines down the flow paths (a synthetic cliff
     *  shed 53 m of fill onto its foot and none of it one cell further out). */
    static final double BASIN_DEPTH=2;
    /** R406. The angle a deposit spreads down to, degrees: a floodplain's and a basin plain's surface, which is under a
     *  degree (a fan's steeper surface is built by the transport rule above, not by the spread). Read in true metres,
     *  like the failure threshold: at 2.5 degrees nothing spread, because a 128 m cell must then stand 5.6 m over its
     *  neighbour first, and the deposit lay as one-cell lines down the flow paths. */
    static final double DEPOSIT_ANGLE=.4;
    private static final int SPREAD_PASSES=6;
    /** R406. Metres a channel carrying {@link #CHANNEL_RUNOFF} floods over its bed; see 4b. */
    static final double FLOOD_STAGE=1.5;
    /** R252. How far above the sea a cell the erosion lowered is held, in metres: half a metre, so the cell is land, and a
     *  ninth of the height of the highest ground round it on top. The sampler reads this field through a Catmull-Rom
     *  cubic, which between two adjacent low cells undershoots by up to an eighth of the step to the walls beside them,
     *  so a floor must stand a ninth of that step clear of the sea for the cubic to keep it dry: restored to half a metre
     *  between 50 m walls, a coastal valley sampled metres under the sea either side of its river and drew a pair of
     *  crescent pools flanking the channel. Capped, so the lift stays a detail of the coastal flat. The equilibrium grades
     *  a river's last cells to within centimetres of the sea, so this now applies to every lowered cell, not only to the
     *  cells round a restored one. */
    private static final double BASE_LEVEL=.5,BASE_CAP=9;
    /** Metres under its spill at which a cell counts as lying in a closed basin, for the report. */
    private static final double CLOSED=.5;
    private static double baseLevel(PlanetGrid grid,float[] height,int cell,int sea) {
        double rim=sea;
        for(int k=0;k<8;k++) {int j=grid.neighbor(cell,DX[k],DZ[k]);if(j!=cell) rim=Math.max(rim,height[j]);}
        return Math.min(BASE_CAP,BASE_LEVEL+(rim-sea)/9);
    }

    /** Curvature skewness is the measurement that says whether incision did its job. A sum of smooth fields has a
     *  symmetric Laplacian -- its hollows and its humps are the same shape -- so its skew sits near zero; incision cuts
     *  narrow concave valleys between broad convex ridges and drives it negative. */
    public record Report(int cells,int routes,int lastMoved,double meanLowering,double maxIncision,double landBefore,double landAfter,
                         double skewBefore,double skewAfter,double failed,double talus,double supplied,double deposited,double delivered,
                         double wetBelt,double dryBelt,double wetLand,double dryLand,int closedBefore,int closedAfter,int keptBasins,double toBasins,double steepBefore,double steepAfter,
                         int opened,long routeMillis,long slopeMillis,long depositMillis,long millis) {
        /** What a planet that did not run the stage reports: a restored one, whose erosion is in its stored height. */
        public static Report none(int cells) {return new Report(cells,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0);}
        public String summary() {
            return String.format(java.util.Locale.ROOT,
                    "Eroding to equilibrium: %d cells, %d routes (%d receivers moved at the last), mean %.1f m removed, deepest %.0f m, "
                    +"land %.3f->%.3f, coarse curvature skew %.2f->%.2f, %.2f m/cell of land failed (%.2f left as talus), "
                    +"%.2f m/cell supplied, %.0f%% deposited, %.0f%% to the sea, lowering on belts wet %.1f m / dry %.1f m, on land "
                    +"wet %.1f m / dry %.1f m, closed-basin cells %d->%d (%d basins kept closed, %.0f%% of the load settled in them), land over its critical angle %.4f->%.4f, %d one-cell-wide drowned cells opened, %d ms (routing %d, slopes %d, deposition %d)",
                    cells,routes,lastMoved,meanLowering,maxIncision,landBefore,landAfter,skewBefore,skewAfter,failed,talus,
                    supplied,100*deposited/Math.max(1e-9,supplied),100*delivered/Math.max(1e-9,supplied),wetBelt,dryBelt,wetLand,dryLand,
                    closedBefore,closedAfter,keptBasins,100*toBasins/Math.max(1e-9,supplied),steepBefore,steepAfter,opened,millis,routeMillis,slopeMillis,depositMillis);
        }
    }
    /** What the stage leaves for the stages after it. {@code deposit} and {@code talus} are per-cell thicknesses in
     *  metres: sediment laid down by the rivers (R406), and failed rock resting at the foot of a slope (R410).
     *  RT-3: {@code load} and {@code carry} are the R406 transport as the routing met it, kept for the river types
     *  (nothing in the erosion reads them): per cell, {@code load} is the sediment that ARRIVED at the reach (what the
     *  catchment upstream passed down plus what this cell supplied, in metres of lowered ground summed over cells, before
     *  the reach laid any of it), and {@code carry} is the load the reach could pass on at its own drop (the water's
     *  transport {@link #TRANSPORT} x runoff, times the lower neighbours' flow weights, times the drop to their
     *  flow-weighted mean height, floored at zero). Both are 0 on a planet the stage did not run (no ocean); on the sea
     *  {@code load} is what was delivered there and {@code carry} is 0, and {@code carry} is 0 on a basin floor (nothing
     *  leaves it). See {@link #saturation}. */
    public record Result(float[] deposit,float[] talus,float[] load,float[] carry,Report report) {}
    /** RT-3. {@code Phi}, the saturation of a reach: the load that arrived over the load its drop could carry, 0 to
     *  {@link #SATURATION_MAX}. Under 1 the reach carries all of it on (and may cut); over 1 it lays the rest down (a fan, a
     *  braidplain, a delta). A reach that received nothing is 0; one that received load and has no capacity (a flat reach, a
     *  basin floor) is {@code SATURATION_MAX}. */
    public static double saturation(double load,double carry) {
        if(!(load>0)) return 0;
        if(!(carry>0)) return SATURATION_MAX;
        return Math.min(SATURATION_MAX,load/carry);
    }
    /** RT-3: the ceiling of {@link #saturation}. */
    public static final double SATURATION_MAX=50;

    /** Erodes {@code height} in place. Sea and everything below it is base level and is never touched: bathymetry belongs
     *  to OceanFloor, and a submarine channel is not cut by rain. {@code resistance} is {@link RockStrength#field}, and
     *  {@code precipitation} and {@code temperature} are the climate derived on the uneroded ground. */
    public static Result carve(PlanetGrid grid,float[] height,float[] uplift,float[] resistance,float[] precipitation,float[] temperature,int sea) {
        long start=System.nanoTime();
        int count=grid.count;double cellWidth=grid.config.cellWidth();
        float[] built=height.clone();
        // Every neighbour lookup below reads this table: grid.neighbor resolves the topology each call, and the stage asks
        // it some forty times a cell a route, which on LARGE was most of the routing's time.
        int[] nb=new int[count<<3];
        for(int i=0;i<count;i++) for(int d=0;d<8;d++) nb[(i<<3)+d]=grid.neighbor(i,DX[d],DZ[d]);
        float[] steepness=new float[count],runoff=new float[count],critical=new float[count],creep=new float[count];
        double creepTotal=(CREEP_METRES/cellWidth)*(CREEP_METRES/cellWidth);
        int creepSteps=(int)Math.ceil(creepTotal/CREEP_STEP);double creepStep=creepTotal/Math.max(1,creepSteps);
        int landBefore=0;
        for(int i=0;i<count;i++) {
            if(built[i]>sea) landBefore++;
            runoff[i]=(float)runoff(precipitation[i],temperature[i]);
            double u=1-Math.exp(-Math.max(0,uplift[i])/UPLIFT_SATURATION);
            steepness[i]=(float)(STEEPNESS*(1+UPLIFT_GAIN*u)/RockStrength.erodibility(resistance[i]));
            critical[i]=(float)(RockStrength.criticalSlope(resistance[i])*cellWidth);// metres of drop per cell of run
            creep[i]=(float)(creepStep*(CREEP_DRY+(1-CREEP_DRY)*Noise.clamp(runoff[i],0,1)));
        }
        var routing=new Routing(count);
        int[] previous=new int[count];java.util.Arrays.fill(previous,-1);
        int routes=0,moved=count,closedBefore=0,closedAfter=0;double change=Double.POSITIVE_INFINITY;
        // 0. Which closed basins of the built ground stay closed (see closedBasins): their lowest cells become base levels
        //    of their own, like the sea, for every route below.
        boolean[] sink=new boolean[count];
        if(!routing.route(grid,nb,height,runoff,sea,sink)) // no ocean: nothing to erode toward
            return new Result(new float[count],new float[count],new float[count],new float[count],Report.none(count));
        float[] spill=routing.filled.clone();
        for(int i=0;i<count;i++) if(built[i]>sea&&spill[i]>built[i]+CLOSED) closedBefore++;
        int[] basin=new int[count];
        float[] top=new float[count];
        int kept=closedBasins(grid,nb,built,spill,routing.water,temperature,sea,sink,basin,top);
        // 1. R405. Route, solve, re-route until the solution settles.
        while(routes<ROUTES&&change>SETTLED) {
            routing.route(grid,nb,height,runoff,sea,sink);
            moved=0;for(int i=0;i<count;i++) if(routing.receiver[i]!=previous[i]) moved++;
            System.arraycopy(routing.receiver,0,previous,0,count);
            change=0;int solved=0;
            for(int k=0;k<routing.ordered;k++) {
                int i=routing.order[k];
                if(built[i]<=sea||sink[i]) {height[i]=built[i];continue;}
                // Multiple receivers: the implicit update with every lower neighbour a receiver in its share of the flow,
                // taken to the steady state, sets the cell a drop above the flow-weighted mean of its receivers, where the
                // drop is the single-receiver one with the length replaced by the harmonic mean of the paths.
                double sum=0,weights=0;
                for(int d=0;d<8;d++) {
                    int j=nb[(i<<3)+d];if(j==i) continue;
                    double w=routing.share(i,j,d);
                    if(w>0) {double c=w/(d<4?1:SQRT2);sum+=c*Math.max(height[j],sea);weights+=c;}
                }
                if(weights<=0) {height[i]=built[i];continue;}
                // The area exponent is one half (see the class note): Math.sqrt is Q^m.
                double drop=steepness[i]/(weights*Math.sqrt(Math.max(routing.water[i],RUNOFF_FLOOR)));
                float graded=(float)Math.min(built[i],sum/weights+drop);
                change+=Math.abs(graded-height[i]);solved++;
                height[i]=graded;
            }
            change/=Math.max(1,solved);
            if(DEBUG) System.out.printf(java.util.Locale.ROOT,"EROSION route %d: %d receivers moved, mean change %.3f m%n",routes,moved,change);
            routes++;
        }
        long routed=System.nanoTime();
        float[] fluvial=new float[count],entrained=new float[count],talus=new float[count],deposit=new float[count];
        for(int i=0;i<count;i++) fluvial[i]=Math.max(0,built[i]-height[i]);
        boolean[] channel=new boolean[count];
        for(int i=0;i<count;i++) channel[i]=height[i]>sea&&routing.water[i]>=CHANNEL_RUNOFF;
        // R410. The shore: land beside the sea, where the waves take away what falls or creeps onto it, as the rivers do in
        // a channel. Without it, the steep coastal ranges of SMALL (300 m over one 64 m cell in the built ground) shed
        // their faces onto every shore cell that was not a river mouth and none onto those that were, so the coast came out
        // as teeth a cell or two apart -- aprons and mouths alternating along a staircase coast, the grid printed in plan.
        boolean[] shore=new boolean[count];
        for(int i=0;i<count;i++) {
            if(height[i]<=sea) continue;
            for(int d=0;d<8;d++) {int j=nb[(i<<3)+d];if(j!=i&&height[j]<=sea) {shore[i]=true;break;}}
        }
        double waves=0;
        // 2. R410. Slope failure. Every pass finds the land steeper than its rock holds, by the gradient over the cell's
        //    whole neighbourhood, and relaxes it towards its neighbours by an isotropic diffusion whose rate grows with
        //    the excess; what leaves a failing cell comes to rest on its foot. See FAILURE_PASSES for why not pairwise.
        double failed=0;
        float[] failing=new float[count],move=new float[count];
        // Only cells whose neighbourhood moved in the last pass can have started or stopped failing, so after the first
        // pass the scan follows them instead of the whole planet: the same answer, a few thousand cells a pass.
        int[] active=new int[count],failures=new int[count],touched=new int[count];boolean[] listed=new boolean[count];
        int actives=0;
        for(int i=0;i<count;i++) if(height[i]>sea&&!channel[i]) active[actives++]=i;
        for(int pass=0;pass<FAILURE_PASSES&&actives>0;pass++) {
            int failingCount=0;
            for(int k=0;k<actives;k++) {
                int i=active[k];listed[i]=false;
                double ratio=steepness(grid,nb,height,i,sea)/(critical[i]/cellWidth);
                if(ratio>1) {failing[i]=(float)Math.min(FAILURE_RATE*(ratio-1),FAILURE_CAP);failures[failingCount++]=i;}
            }
            if(failingCount==0) break;
            int touchedCount=0;
            for(int k=0;k<failingCount;k++) {
                int i=failures[k];
                double room=height[i]-sea-BASE_LEVEL,out=0;
                if(room<=0) continue;
                for(int d=0;d<8;d++) {
                    int j=nb[(i<<3)+d];
                    if(j==i||height[j]<=sea||height[j]>=height[i]) continue;// a sea cliff stands: the sea bed is not this stage's
                    out+=failing[i]*(d<4?1:DIAGONAL)*(height[i]-height[j]);
                }
                double scale=out>room?room/out:1;
                for(int d=0;d<8;d++) {
                    int j=nb[(i<<3)+d];
                    if(j==i||height[j]<=sea||height[j]>=height[i]) continue;
                    double m=scale*failing[i]*(d<4?1:DIAGONAL)*(height[i]-height[j]);
                    if(move[i]==0) touched[touchedCount++]=i;
                    move[i]-=(float)m;
                    if(channel[j]) {entrained[j]+=(float)m;continue;}// the river carries it off
                    if(shore[j]) {waves+=m;continue;}// and the sea
                    if(move[j]==0) touched[touchedCount++]=j;
                    move[j]+=(float)m;
                }
            }
            for(int k=0;k<failingCount;k++) failing[failures[k]]=0;
            actives=0;
            for(int k=0;k<touchedCount;k++) {
                int i=touched[k];float m=move[i];if(m==0) continue;
                move[i]=0;height[i]+=m;
                if(m>0) talus[i]+=m;
                else {talus[i]=Math.max(0,talus[i]+m);failed-=m;}
                for(int d=-1;d<8;d++) {
                    int j=d<0?i:nb[(i<<3)+d];
                    if(!listed[j]&&height[j]>sea&&!channel[j]) {listed[j]=true;active[actives++]=j;}
                }
            }
            java.util.Arrays.sort(active,0,actives);// index order, as the first pass
        }
        // 3. R405. Nonlinear creep, Jacobi sub-steps so the answer does not depend on the order cells are visited in.
        float[] delta=new float[count];
        for(int step=0;step<creepSteps;step++) {
            java.util.Arrays.fill(delta,0);
            for(int i=0;i<count;i++) {
                if(height[i]<=sea) continue;
                // Each pair once: the east, south, south-east and north-east neighbours.
                for(int d:PAIRS) {
                    int j=nb[(i<<3)+d];
                    if(j==i||height[j]<=sea) continue;// no creep into or out of the sea
                    double drop=height[i]-height[j];
                    int donor=drop>0?i:j;
                    if(channel[donor]) continue;// a channel is held at grade by its river
                    double run=d<4?1:SQRT2,limit=.5*(critical[i]+critical[j])*run;
                    double ratio=Math.min(Math.abs(drop)/limit,CREEP_RATIO_CAP);
                    double q=.5*(creep[i]+creep[j])*drop/(run*run)/(1-ratio*ratio);
                    q=Math.signum(q)*Math.min(Math.abs(q),.25*Math.abs(drop));
                    delta[i]-=(float)q;delta[j]+=(float)q;
                }
            }
            for(int i=0;i<count;i++) {
                if(delta[i]==0) continue;
                if(channel[i]) {if(delta[i]>0) entrained[i]+=delta[i];}
                else if(shore[i]&&delta[i]>0) waves+=delta[i];
                else height[i]+=delta[i];
            }
        }
        long sloped=System.nanoTime();
        // 4. R406. Route what was removed and lay it down where the flow can no longer carry it.
        routing.route(grid,nb,height,runoff,sea,sink);
        double supplied=waves,deposited=0,delivered=waves,basins=0;// what the waves took left the land as sediment too
        float[] flux=new float[count],pitLoad=new float[count],loadIn=new float[count],carryOut=new float[count];// RT-3: loadIn, carryOut are kept for the river types
        for(int k=routing.ordered-1;k>=0;k--) {
            int i=routing.order[k];
            double load=flux[i]+fluvial[i]+entrained[i];
            loadIn[i]=(float)load;// RT-3: what arrived, before this reach laid any of it
            supplied+=fluvial[i]+entrained[i];
            if(height[i]<=sea) {delivered+=load;continue;}
            // The load follows the water: shared between the lower neighbours as the flow is, which is what spreads it
            // over a fan where the ground diverges at a range front instead of down one eight-way path.
            double sum=0,weights=0;
            for(int d=0;d<8;d++) {
                int j=nb[(i<<3)+d];if(j==i) continue;
                double w=routing.share(i,j,d);
                if(w>0) {double c=w/(d<4?1:SQRT2);sum+=c*Math.max(height[j],sea);weights+=c;}
            }
            // The floor of a basin kept closed: everything that reaches it is laid out over the lake bed afterwards.
            if(weights<=0) {pitLoad[i]+=(float)load;continue;}
            double carry=TRANSPORT*Math.max(routing.water[i],RUNOFF_FLOOR);
            carryOut[i]=(float)(carry*Math.max(0,weights*height[i]-sum));// RT-3: the load this reach's own drop carries on (room = drop + load / (carry weights))
            // The height at which this reach carries its load. Inside a basin kept closed that is a fan where a stream
            // comes in off its rim, never above the basin's share; in a basin the routing fills (an open one, which
            // spills), the load fills it along the path, part way.
            double room=sum/weights+load/(carry*weights)-height[i];
            double ceiling=basinCeiling(i,routing.filled,spill,top,height,deposit,basin);
            if(basin[i]>=0) room=Math.min(room,ceiling-height[i]);
            else if(ceiling<Double.POSITIVE_INFINITY) room=ceiling-height[i];
            double laid=Noise.clamp(room,0,load);
            if(laid>0) {height[i]+=(float)laid;deposit[i]+=(float)laid;deposited+=laid;load-=laid;}
            if(load<=0) continue;
            for(int d=0;d<8;d++) {
                int j=nb[(i<<3)+d];if(j==i) continue;
                double w=routing.share(i,j,d);if(w>0) flux[j]+=(float)(load*w);
            }
        }
        // 4a. Each basin kept closed fills from the bottom like a lake: its load is laid to one level across the floor, no
        //     higher anywhere than the basin's share of its depth, so the fill is a flat lake bed -- a playa, a salt pan, a
        //     basin plain -- rather than a cone on the lowest cell. What the share cannot hold is counted as settled.
        basins+=lakeFill(count,basin,pitLoad,spill,top,height,deposit);
        deposited+=sumOf(pitLoad)-basins;
        // 4b. The deposit spreads down to the depositional angle, so a load lies as a fan or a fill rather than a one-cell
        //     line along the path it was routed down. Only deposit moves; into a basin only up to the basin's own share.
        double spreadLimit=Math.tan(Math.toRadians(DEPOSIT_ANGLE))*cellWidth;
        float[] excess=new float[8];
        for(int pass=0;pass<SPREAD_PASSES;pass++) {
            for(int k=routing.ordered-1;k>=0;k--) {
                int i=routing.order[k];
                if(deposit[i]<=0||height[i]<=sea) continue;
                // A channel's flood stands above its bed and lays its load on the ground beside it up to that stage: the
                // floodplain. A reach carrying the channel threshold floods a metre and a half over its bed, and every
                // tenfold of water adds as much again (bankfull depth grows as a small power of discharge).
                double rise=routing.water[i]>=CHANNEL_RUNOFF?FLOOD_STAGE*Math.log10(10*routing.water[i]/CHANNEL_RUNOFF):0;
                double total=0,worst=0;
                for(int d=0;d<8;d++) {
                    excess[d]=0;int j=nb[(i<<3)+d];if(j==i) continue;
                    double over=height[i]+rise-Math.max(height[j],sea)-spreadLimit*(d<4?1:SQRT2);
                    if(over>0) {excess[d]=(float)over;total+=over;worst=Math.max(worst,over);}
                }
                if(total<=0) continue;
                double leave=Math.min(deposit[i],.5*worst);
                double left=leave;
                for(int d=0;d<8;d++) {
                    if(excess[d]<=0) continue;
                    int j=nb[(i<<3)+d];double m=leave*excess[d]/total;
                    if(height[j]<=sea) {delivered+=m;deposited-=m;left-=m;continue;}// onto the shelf: delivered, and the sea bed untouched
                    double ceiling=basinCeiling(j,routing.filled,spill,top,height,deposit,basin);
                    if(ceiling<Double.POSITIVE_INFINITY) m=Math.min(m,Math.max(0,ceiling-height[j]));
                    height[j]+=(float)m;deposit[j]+=(float)m;left-=m;
                }
                double gone=leave-Math.max(0,left);
                height[i]-=(float)gone;deposit[i]-=(float)gone;
            }
        }
        long laidDown=System.nanoTime();
        // Closed-basin cells after: under the spill of a basin the routing still fills, or inside a basin kept closed
        // (whose floor the routing drains to rather than fills) and still under its built spill.
        for(int i=0;i<count;i++) {
            if(height[i]<=sea) continue;
            double level=basin[i]>=0?spill[i]:routing.filled[i];
            if(level>height[i]+CLOSED) closedAfter++;
        }
        // 5. R252. No cell the erosion lowered sits so close to the sea that the sampler's cubic draws it under water, and
        //    no one-cell-wide chain of drowned cells survives (the equilibrium cannot drown a cell -- every graded height
        //    stands a positive drop above the sea -- but failure and creep run after it).
        for(int i=0;i<count;i++) {
            if(built[i]<=sea||height[i]>=built[i]) continue;
            double floor=sea+baseLevel(grid,height,i,sea);
            if(height[i]<floor) height[i]=(float)Math.min(built[i],floor);
        }
        int opened=openDrowned(grid,height,built,sea);
        double lowering=0,deepest=0,talusSum=0;int landAfter=0;
        for(int i=0;i<count;i++) {
            if(built[i]>sea) {lowering+=built[i]-height[i];deepest=Math.max(deepest,built[i]-height[i]);talusSum+=talus[i];}
            if(height[i]>sea) landAfter++;
        }
        // R409, measured where it is claimed: the lowering in the wetter and the drier half of the belts (uplift over 30
        // model metres, split at the belts' own median runoff), and over all land in the wettest and driest quarter.
        double[] wetDry=wetAndDry(built,height,uplift,runoff,sea,30,.5),landWetDry=wetAndDry(built,height,uplift,runoff,sea,-1e9,.25);
        double land=Math.max(1,landBefore);
        var report=new Report(count,routes,moved,lowering/land,deepest,landBefore/(double)count,landAfter/(double)count,
                skew(grid,built,sea),skew(grid,height,sea),failed/land,talusSum/land,supplied/land,deposited/land,delivered/land,
                wetDry[0],wetDry[1],landWetDry[0],landWetDry[1],closedBefore,closedAfter,kept,basins/land,overSteep(grid,nb,built,critical,sea),overSteep(grid,nb,height,critical,sea),opened,
                (routed-start)/1_000_000,(sloped-routed)/1_000_000,(laidDown-sloped)/1_000_000,(System.nanoTime()-start)/1_000_000);
        dump(built,height,deposit,talus);
        return new Result(deposit,talus,loadIn,carryOut,report);
    }
    /** Diagnostics only: with {@code -Drwg.erosion.dump=DIR} the built surface, the eroded one and the two thickness fields
     *  are written to {@code DIR/erosion-<cells>.bin} for ErosionReportMain, which draws the erosion's own work from them
     *  -- the finished coarse height also carries the craters, wonders, carves and ice that follow, whose placement moves
     *  whenever the erosion does. */
    private static void dump(float[]... fields) {
        String dir=System.getProperty("rwg.erosion.dump");
        if(dir==null) return;
        var file=java.nio.file.Path.of(dir,"erosion-"+fields[0].length+".bin");
        try(var out=new java.io.DataOutputStream(new java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(file)))) {
            out.writeInt(fields.length);out.writeInt(fields[0].length);
            for(float[] f:fields) for(float v:f) out.writeFloat(v);
        } catch(java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
    }
    /** R405, R409. Which closed basins of the built ground STAY closed. The equilibrium solve, left to itself, grades an
     *  outlet through the rim of every depression and drains it: measured on MEDIUM, 19,243 closed-basin cells in the built
     *  ground came out as 5,124, most of them the lake basins the lake model exists to find. A real basin stays closed for
     *  one of two reasons, and both are the model's own:
     *  <ul>
     *  <li>it is TECTONIC: deeper than any outlet could have been cut while it subsided (rifts, forelands, back-arc basins).
     *      The bar is DrainageBreaching's -- it incises outlets through depressions up to 28 m deep and leaves deeper ones
     *      -- so the same basins are closed before and after it;</li>
     *  <li>it is DRY: the water that reaches it evaporates from its lake before the lake can reach the spill. A lake at its
     *      spill loses its area times the evaporation, and gains the runoff of its whole catchment; if the loss is the
     *      larger it never overflows, which is how the Great Basin, the Altiplano and every playa stay closed however
     *      shallow they are. R409 in the other direction: wet country integrates its drainage and dry country does not.</li>
     *  </ul>
     *  The floor of each basin kept closed becomes a base level of its own for every route: its catchment drains to it,
     *  is graded to it and fills towards it, and nothing flows out over the rim. {@code basin} holds, for every cell of a
     *  basin kept closed, the cell index of its floor, and -1 everywhere else. Returns how many were kept. */
    static final double TECTONIC_DEPTH=30;
    /** Lake evaporation per cell, in the runoff's units: from .6 of a wet cell's runoff in the cold to 1.4 in the heat,
     *  about the two-to-three times the runoff that open water loses over a temperate year. */
    static double evaporation(double temperature) {return .6+.8*Noise.clamp((temperature+1)*.5,0,1);}
    private static int closedBasins(PlanetGrid grid,int[] nb,float[] built,float[] spill,float[] water,float[] temperature,int sea,boolean[] sink,int[] basin,float[] top) {
        int count=grid.count,kept=0;int[] label=new int[count];java.util.Arrays.fill(label,-1);java.util.Arrays.fill(basin,-1);
        int[] queue=new int[count];
        for(int start=0;start<count;start++) {
            if(label[start]>=0||built[start]<=sea||spill[start]<=built[start]+CLOSED) continue;
            int head=0,tail=0;queue[tail++]=start;label[start]=start;
            int pit=start;double depth=0,inflow=0,evaporate=0;
            while(head<tail) {
                int c=queue[head++];
                depth=Math.max(depth,spill[c]-built[c]);inflow=Math.max(inflow,water[c]);evaporate+=evaporation(temperature[c]);
                if(built[c]<built[pit]||built[c]==built[pit]&&c<pit) pit=c;
                for(int d=0;d<8;d++) {
                    int j=nb[(c<<3)+d];
                    if(j==c||label[j]>=0||built[j]<=sea||spill[j]<=built[j]+CLOSED) continue;
                    label[j]=start;queue[tail++]=j;
                }
            }
            if(depth>=TECTONIC_DEPTH||evaporate>=inflow) {
                sink[pit]=true;kept++;
                // A tectonic basin keeps the depth that made it one: filled deeper, it would come out of the erosion
                // shallow enough for DrainageBreaching to cut through, and the lake it holds would be gone (SMALL kept
                // 17 lake records where the transient left 29, 7 of them dry, with KEPT_FILL applied to every basin).
                boolean tectonic=depth>=TECTONIC_DEPTH;
                for(int k=0;k<tail;k++) {int c=queue[k];basin[c]=pit;top[c]=tectonic?(float)(spill[c]-TECTONIC_DEPTH):Float.POSITIVE_INFINITY;}
            }
        }
        return kept;
    }
    /** The height sediment may fill a cell to if it lies in a closed basin: its share of the depth under the spill, of the
     *  basin the routing fills or of the built basin kept closed. Infinite on open ground. */
    private static double basinCeiling(int i,float[] filled,float[] spill,float[] top,float[] height,float[] deposit,int[] basin) {
        double floor=height[i]-deposit[i];
        if(basin[i]>=0) return Math.max(floor,Math.min(top[i],floor+KEPT_FILL*Math.max(0,spill[i]-floor)));
        if(filled[i]-floor>=BASIN_DEPTH) return floor+FILL_SHARE*(filled[i]-floor);
        return Double.POSITIVE_INFINITY;
    }
    /** Lays each closed basin's load out to one level over its floor (see 4a), and returns what no basin could hold. */
    private static double lakeFill(int count,int[] basin,float[] pitLoad,float[] spill,float[] top,float[] height,float[] deposit) {
        var members=new java.util.HashMap<Integer,java.util.ArrayList<Integer>>();
        for(int i=0;i<count;i++) if(basin[i]>=0&&pitLoad[basin[i]]>0) members.computeIfAbsent(basin[i],k->new java.util.ArrayList<>()).add(i);
        double settled=0;
        // Visited in order of the floor's cell index, so the result does not depend on the map's iteration order.
        for(int pit:new java.util.TreeSet<>(members.keySet())) {
            var cells=members.get(pit);double load=pitLoad[pit];
            double[] cap=new double[cells.size()];double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY,room=0;
            for(int k=0;k<cap.length;k++) {
                int i=cells.get(k);double floor=height[i]-deposit[i];
                cap[k]=Math.max(floor,Math.min(top[i],floor+KEPT_FILL*Math.max(0,spill[i]-floor)));
                low=Math.min(low,height[i]);high=Math.max(high,cap[k]);room+=Math.max(0,cap[k]-height[i]);
            }
            double level;
            if(room<=load) {level=high;settled+=load-room;}
            else {
                double a=low,b=high;
                for(int it=0;it<40;it++) {
                    double mid=.5*(a+b),volume=0;
                    for(int k=0;k<cap.length;k++) volume+=Math.max(0,Math.min(mid,cap[k])-height[cells.get(k)]);
                    if(volume<load) a=mid; else b=mid;
                }
                level=.5*(a+b);
            }
            for(int k=0;k<cap.length;k++) {
                int i=cells.get(k);double laid=Math.max(0,Math.min(level,cap[k])-height[i]);
                height[i]+=(float)laid;deposit[i]+=(float)laid;
            }
        }
        return settled;
    }
    /** R410, measured: the share of land cells whose gradient is more than a tenth over their critical one. */
    private static double overSteep(PlanetGrid grid,int[] nb,float[] height,float[] critical,int sea) {
        int land=0,steep=0;double w=grid.config.cellWidth();
        for(int i=0;i<grid.count;i++) {
            if(height[i]<=sea) continue;
            land++;
            if(steepness(grid,nb,height,i,sea)>1.1*critical[i]/w) steep++;
        }
        return steep/(double)Math.max(1,land);
    }
    /** R410. How steep a cell stands, rise over run: its gradient over the whole 3x3 or its steepest drop to a single
     *  neighbour, whichever is the more. The gradient alone is blind to a step one cell wide: a centred difference
     *  reads a 56 m step between two 64 m cells, with level ground either side, as half that, and a failed cliff on the
     *  synthetic test stopped with exactly such a step at its foot, 41 degrees in rock that holds 37. */
    private static double steepness(PlanetGrid grid,int[] nb,float[] height,int i,int sea) {
        double steepest=gradient(grid,nb,height,i,sea),w=grid.config.cellWidth();
        for(int d=0;d<8;d++) {
            int j=nb[(i<<3)+d];
            if(j!=i&&height[j]>sea) steepest=Math.max(steepest,(height[i]-height[j])/(w*(d<4?1:SQRT2)));
        }
        return steepest;
    }
    /** The true gradient at a cell, rise over run, by Scharr's 3x3 stencil. A sea neighbour reads as the cell itself, so a
     *  coast is not a slope this stage can fail: the sea bed is OceanFloor's. */
    private static double gradient(PlanetGrid grid,int[] nb,float[] height,int i,int sea) {
        double h=height[i];
        // In DX/DZ order: east, west, south, north, south-east, north-east, south-west, north-west.
        double e=at(nb,height,i,0,h,sea),wv=at(nb,height,i,1,h,sea),s=at(nb,height,i,2,h,sea),n=at(nb,height,i,3,h,sea);
        double se=at(nb,height,i,4,h,sea),ne=at(nb,height,i,5,h,sea),sw=at(nb,height,i,6,h,sea),nw=at(nb,height,i,7,h,sea);
        double gx=(10*(e-wv)+3*(se-sw)+3*(ne-nw))/32,gz=(10*(s-n)+3*(se-ne)+3*(sw-nw))/32;
        return Math.hypot(gx,gz)/grid.config.cellWidth();
    }
    private static double at(int[] nb,float[] height,int i,int d,double own,int sea) {
        int j=nb[(i<<3)+d];return j==i||height[j]<=sea?own:height[j];
    }
    private static double sumOf(float[] a) {double s=0;for(float v:a) s+=v;return s;}
    /** Mean lowering over land cells with at least {@code minUplift}, in the wettest and the driest {@code share} of them. */
    private static double[] wetAndDry(float[] built,float[] height,float[] uplift,float[] runoff,int sea,double minUplift,double share) {
        int n=0;for(int i=0;i<built.length;i++) if(built[i]>sea&&uplift[i]>=minUplift) n++;
        if(n<4) return new double[]{Double.NaN,Double.NaN};
        float[] sorted=new float[n];n=0;
        for(int i=0;i<built.length;i++) if(built[i]>sea&&uplift[i]>=minUplift) sorted[n++]=runoff[i];
        java.util.Arrays.sort(sorted);
        double dryBar=sorted[(int)((n-1)*share)],wetBar=sorted[(int)((n-1)*(1-share))];
        double wet=0,dry=0;int w=0,d=0;
        for(int i=0;i<built.length;i++) {
            if(built[i]<=sea||uplift[i]<minUplift) continue;
            if(runoff[i]>=wetBar) {wet+=built[i]-height[i];w++;}
            if(runoff[i]<=dryBar) {dry+=built[i]-height[i];d++;}
        }
        return new double[]{wet/Math.max(1,w),dry/Math.max(1,d)};
    }
    /** R405. The exponent on the grade that shares a cell's flow between its lower neighbours (Freeman 1991's multiple
     *  flow direction; 1.1 in his paper for hillslopes, higher to concentrate flow into channels). Two. With a single
     *  receiver per cell (D8) the equilibrium printed the grid into the lowland: the graded height of a cell is the sum
     *  of the drops down ONE eight-way path, so neighbouring cells on different paths stood metres apart along straight
     *  staircase walls, and every path was a straight run with 45-degree bends -- a lattice (R168), measured and seen on
     *  the coarse-field render of MEDIUM. Sharing the flow makes each graded height the flow-weighted mean of several
     *  receivers, which is the average a coarse cell's ground actually is. */
    static final double FLOW_EXPONENT=2;
    /** The flow graph of one height field: a priority flood that fills depressions on a WORKING copy only -- the real
     *  hollows stay in the height field for the lake model -- and pops cells in ascending filled order, which is the
     *  downstream-to-upstream ordering every walk above uses; steepest descent on the filled surface; and the runoff
     *  accumulated down it. */
    private static final class Routing {
        final int[] order,receiver;final float[] filled,length,water,shares;final long[] heap;final boolean[] closed;int ordered;
        Routing(int count) {
            order=new int[count];receiver=new int[count];filled=new float[count];length=new float[count];water=new float[count];shares=new float[count<<3];
            heap=new long[count+1];closed=new boolean[count];
        }
        boolean route(PlanetGrid grid,int[] nb,float[] height,float[] runoff,int sea,boolean[] sink) {
            int count=grid.count,size=0;java.util.Arrays.fill(closed,false);
            for(int i=0;i<count;i++) {
                filled[i]=height[i];
                if(height[i]<=sea||sink[i]) {closed[i]=true;heap[++size]=key(height[i],i);siftUp(heap,size);}
            }
            if(size==0) return false;
            ordered=0;
            while(size>0) {
                long top=heap[1];heap[1]=heap[size--];if(size>0) siftDown(heap,1,size);
                int c=(int)(top&0xFFFFFFFFL);order[ordered++]=c;
                for(int k=0;k<8;k++) {
                    int j=nb[(c<<3)+k];
                    if(j==c||closed[j]) continue;
                    closed[j]=true;
                    // A hair above the outlet, so a filled flat still has a direction to drain in.
                    filled[j]=(float)Math.max(height[j],filled[c]+1e-3);
                    heap[++size]=key(filled[j],j);siftUp(heap,size);
                }
            }
            for(int i=0;i<count;i++) {
                receiver[i]=i;length[i]=1;water[i]=runoff[i];
                if(height[i]<=sea||sink[i]) continue;
                double best=0;
                for(int k=0;k<8;k++) {
                    int j=nb[(i<<3)+k];if(j==i) continue;
                    double l=k<4?1:SQRT2,grade=(filled[i]-filled[j])/l;
                    if(grade>best) {best=grade;receiver[i]=j;length[i]=(float)l;}
                }
            }
            // Runoff, upstream to downstream (the reverse of the flood's pop order), shared between every lower neighbour.
            // The shares are worked out once here and read by every walk over this route.
            double[] w=new double[8];
            for(int k=ordered-1;k>=0;k--) {
                int i=order[k],at=i<<3;
                if(receiver[i]==i) {java.util.Arrays.fill(shares,at,at+8,0f);continue;}
                double total=0;
                for(int d=0;d<8;d++) {int j=nb[at+d];w[d]=j==i?0:weight(i,j,d);total+=w[d];}
                for(int d=0;d<8;d++) {
                    float share=total>0?(float)(w[d]/total):0f;shares[at+d]=share;
                    if(share>0) water[nb[at+d]]+=water[i]*share;
                }
            }
            return true;
        }
        /** The raw multiple-flow weight from i to its neighbour j in direction d: the grade on the filled surface raised to
         *  {@link #FLOW_EXPONENT}, zero uphill. */
        double weight(int i,int j,int d) {
            double grade=(filled[i]-filled[j])/(d<4?1:SQRT2);
            return grade<=0?0:grade*grade;
        }
        /** The share of i's flow that goes to its neighbour in direction d (j, which the table already names). Valid after
         *  {@link #route}. */
        double share(int i,int j,int d) {return shares[(i<<3)+d];}
    }
    /** R252. A MORPHOLOGICAL OPENING of the sea the erosion made: every water body erosion drowned that is one coarse cell
     *  wide is given back to the land, and everything two cells wide or more is kept exactly as it was.
     *
     *  The cause it removes. Relaxed onto a receiver out in the sea, the ten-pass transient pulled a river's last land cell
     *  under the waterline, and the next pass pulled the cell above it after it, leaving a chain of drowned cells one cell
     *  wide climbing a coastal valley. The sampler reads the field through a Catmull-Rom cubic, which turns a chain of that
     *  width into exactly the shapes R252 was reported for: one drowned cell alone becomes a perfect circle, a diagonal run
     *  a straight ditch of constant width across flat ground, a straight run an inlet with parallel sides and a round end.
     *  The equilibrium cannot drown a cell (every graded height stands a positive drop above the sea, and failure never
     *  takes a cell under it), so on a healthy planet this now opens nothing; it stays as the guard that makes the
     *  invariant hold whatever an earlier step does.
     *
     *  Why width, and not company. Restoring a cell only when no SIDE of it joined other sea left every diagonal staircase
     *  in place; restoring every cell outside a two-by-two block of sea took LARGE from two bioluminescent bays to none,
     *  because a cove one cell wide where it meets the ocean is still a real cove. So a drowned cell is kept if it lies in a
     *  two-by-two block of sea, or if a side of it joins water that was sea before erosion ran. Iterated, because opening
     *  one end of a chain can leave the next cell one wide. Only cells erosion lowered move, and only up. */
    private static int openDrowned(PlanetGrid grid,float[] height,float[] before,int sea) {
        int count=grid.count,opened=0;boolean[] restored=new boolean[count];
        for(int round=0;round<8;round++) {
            boolean changed=false;
            for(int i=0;i<count;i++) {
                if(before[i]<=sea||height[i]>sea) continue;
                if(twoWide(grid,height,i,sea)||joinsOldSea(grid,before,i,sea)) continue;
                height[i]=(float)(sea+baseLevel(grid,height,i,sea));changed=true;restored[i]=true;opened++;
            }
            if(!changed) break;
        }
        return opened;
    }
    /** Whether the water at this cell is two cells wide: one of the four two-by-two blocks the cell belongs to is all sea. */
    private static boolean twoWide(PlanetGrid grid,float[] height,int cell,int sea) {
        for(int oz=-1;oz<=0;oz++) for(int ox=-1;ox<=0;ox++) {
            boolean all=true;
            for(int dz=0;dz<2&&all;dz++) for(int dx=0;dx<2;dx++) {
                int j=grid.neighbor(cell,ox+dx,oz+dz);
                if(j!=cell&&height[j]>sea) {all=false;break;}
            }
            if(all) return true;
        }
        return false;
    }
    /** Whether a side of this cell joins water that was sea before erosion ran. */
    private static boolean joinsOldSea(PlanetGrid grid,float[] before,int cell,int sea) {
        for(int k=0;k<4;k++) {int j=grid.neighbor(cell,DX[k],DZ[k]);if(j!=cell&&before[j]<=sea) return true;}
        return false;
    }
    /** Skewness of the four-neighbour Laplacian over land. */
    private static double skew(PlanetGrid grid,float[] field,int sea) {
        double s1=0,s2=0,s3=0;int n=0;
        for(int i=0;i<grid.count;i++) {
            if(field[i]<=sea) continue;
            double lap=field[grid.neighbor(i,1,0)]+field[grid.neighbor(i,-1,0)]
                    +field[grid.neighbor(i,0,1)]+field[grid.neighbor(i,0,-1)]-4*field[i];
            s1+=lap;s2+=lap*lap;s3+=lap*lap*lap;n++;
        }
        if(n==0) return 0;
        double mean=s1/n,var=s2/n-mean*mean;
        return var<=0?0:(s3/n-3*mean*var-mean*mean*mean)/Math.pow(var,1.5);
    }
    private static final double SQRT2=Math.sqrt(2);
    /** The four sides first, then the four diagonals: {@code d<4} is a side everywhere in this class. */
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};
    /** Each neighbour pair once, for the Jacobi creep: east, south, south-east, north-east. */
    private static final int[] PAIRS={0,2,4,5};
    /** Height in the high word, cell index in the low one: one long orders the queue on (height, index), so equal heights
     *  are broken by index and the flood is reproducible to the bit. */
    private static long key(float value,int index) {
        int bits=Float.floatToIntBits(value);
        bits^=(bits>>31)|Integer.MIN_VALUE;// float order as unsigned int order
        return ((long)(bits-Integer.MIN_VALUE)<<32)|(index&0xFFFFFFFFL);
    }
    private static void siftUp(long[] heap,int i) {
        long v=heap[i];
        while(i>1&&heap[i>>1]>v) {heap[i]=heap[i>>1];i>>=1;}
        heap[i]=v;
    }
    private static void siftDown(long[] heap,int i,int size) {
        long v=heap[i];
        for(int child=i<<1;child<=size;i=child,child=i<<1) {
            if(child<size&&heap[child+1]<heap[child]) child++;
            if(heap[child]>=v) break;
            heap[i]=heap[child];
        }
        heap[i]=v;
    }
}
