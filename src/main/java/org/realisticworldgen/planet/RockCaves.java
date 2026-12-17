package org.realisticworldgen.planet;

/** PLAN-subsurface 11b, step 1: HOW OPEN THE ROCK LETS THE REGULAR CAVES BE.
 *
 *  The regular caves a player meets are vanilla's: the noise caves {@code PlanetCaves} hangs off the planet's surface and the
 *  carvers ({@code cave}, {@code cave_extra_underground}, {@code canyon}) the biome files list. Neither asks the rock, so a granite
 *  country had caves as freely as a limestone one and they overlapped the solver's. This is the one number, per coarse cell and
 *  interpolated between cells, that both read: 1 where the rock gives vanilla's caves as vanilla has them, 0 where it gives none.
 *
 *  <h2>What it is made of (all of it read from the model, nothing painted)</h2>
 *  <ul>
 *  <li><b>The column's rocks.</b> {@link Lithology#sequence} is the stratigraphic column the cell carries; each unit has a cave
 *      proneness ({@link #prone}: how readily that rock holds an open void by itself, with no stream in it) and the cell takes the mean
 *      over the column. Massive crystalline rock (granite, gneiss, deepslate, peridotite) is a few hundredths, basalt a tenth (a lava
 *      flow's cave is a tube, and {@code LavaTubes} makes those), ash and breccia and sandstone the middling rocks, limestone and karst
 *      modest (a conduit karst is the SOLVER's, below), mudstone low (it squeezes shut).</li>
 *  <li><b>The conductivity.</b> {@link SolubleBeds#conductivity} (the mean over the cell's top eighty blocks, alluvium fill included),
 *      or the column's mean of {@link SolubleBeds#conductivity(Lithology.Unit)} where the cell is not land: rock that passes water
 *      passes it through voids, so a tight mass is moved down and an open one up, between 0.7 and 1.3 times.</li>
 *  <li><b>Fracture.</b> Uplift and the plate boundary: rock a mountain belt has folded, or a transform has sheared, is cracked, and
 *      cracks are where hard rock opens. It moves every rock between 0.6 and 1.4 times, and gives massive rock its only openness
 *      (a thin sprinkle, {@link #CRACK_SHARE} of the full fracture), which is crevice and boulder caves in nature and what is left
 *      of vanilla's here, until the hard-rock cave types (PLAN E3, E4) are built.</li>
 *  <li><b>Plutons.</b> {@link RockStrength#intrusion}: a granite stock standing in sedimentary country is massive rock in it.</li>
 *  <li><b>The solver.</b> A passage of {@link CaveSolver} within {@link #SOLVER_REACH} of the cell takes the noise caves down to
 *      {@link #SOLVER_LEFT} of what they were: the solver and the cave rivers carry the caves there, and vanilla's must not be laid on
 *      top of them.</li></ul>
 *
 *  <h2>Smoothness</h2>
 *  Every term is a per-cell float, and the field is read by bilinear interpolation of the cells (64 blocks on SMALL, 128 on MEDIUM),
 *  as {@link PlanetModel#hardnessAt} is read: a province edge is a ramp one cell wide, never a cliff in cave density. It is a pure
 *  function of the planet (no chunk, no order), held on it ({@link #of}), built once on the thread that asks.
 *
 *  <h2>What reads it</h2>
 *  {@code PlanetDensity} (the noise caves: {@link #closure}), {@code PlanetChunkGenerator.applyCarvers} (the carvers:
 *  {@link #keep}, {@link #permits}, {@link #canyonKeep}). {@code -Drealistic_worldgen.rockcaves.off=true} gives every column 1 and
 *  every carver its start: the baseline, byte for byte. */
public final class RockCaves {
    /** The baseline switch: caves as before this class, and the instrument that measures them. */
    public static final boolean OFF=Boolean.getBoolean("realistic_worldgen.rockcaves.off");
    /** CALIBRATION ONLY: a closure (0 to 1) laid on every column in place of the rock's, to measure how much cave a given closure leaves. */
    private static final double FIXED=Double.parseDouble(System.getProperty("realistic_worldgen.rockcaves.closure","-1"));
    /** Cave proneness per unit: the share of vanilla's cave volume the rock keeps, before conductivity, fracture and pluton. A SWITCH OVER THE
     *  UNIT with no default, so a unit added to {@link Lithology.Unit} does not compile until it has a value here (the positional array this
     *  replaced threw ArrayIndexOutOfBounds when pkg/rock appended four units). Why each value:
     *  massive crystalline rock (granite, diorite, gneiss, deepslate, peridotite, serpentinite) holds no void of its own, a few hundredths;
     *  basalt and andesite flows are massive with a few vesicular voids, a tenth (the tube is another system's), dolerite a dyke, less;
     *  tuff and breccia are soft or rubbly and open readily; limestone modest, karst more (the solver carries a conduit karst, which the
     *  solver zone takes down separately); sandstone and greywacke are weak, porous and hold a roof, the most open; mudstone squeezes shut;
     *  cinnabar is a tight silica-carbonate.
     *  GYPSUM .80: soft, weak and the most soluble of the common rocks after salt, it dissolves into voids readily (and collapses into them).
     *  ANHYDRITE .55: the same rock without its water, harder and slower to dissolve, so less than gypsum and about limestone.
     *  HALITE .25: the most soluble of all but it creeps plastically, closing a void within years, and salt caves are {@code SaltCaves}' own system.
     *  DOLOMITE .35: a tight, hard carbonate, less soluble and more brittle than the limestone it is made of, so it holds a void less readily. */
    static double prone(Lithology.Unit unit) {
        return switch(unit) {
            case GRANITE->.03;case DIORITE->.04;case ANDESITE->.08;case GNEISS->.04;case DEEPSLATE->.03;case BASALT->.08;case DOLERITE->.05;
            case TUFF->.45;case BRECCIA->.35;case LIMESTONE->.55;case KARST->.70;case SANDSTONE->.90;case RED_SANDSTONE->.90;case MUDSTONE->.40;
            case CINNABAR->.20;case GREYWACKE->.75;case SERPENTINITE->.06;case PERIDOTITE->.03;
            case GYPSUM->.80;case ANHYDRITE->.55;case HALITE->.25;case DOLOMITE->.35;
        };
    }
    /** How much of a sheared mountain belt's or a transform's fracture a massive rock turns into caves. */
    public static final double CRACK_SHARE=.035;
    /** What a volcanic province keeps of its units' proneness besides: basalt flows hold their voids as tubes, which are another system's. */
    public static final double VOLCANIC_SHARE=.55;
    /** Plan distance from a solver passage inside which the noise caves are taken down, plus three quarters of a cell so the cell values,
     *  which are interpolated, are low AT the passage and not only at the cell centre beside it; and what is left of them there. */
    public static final double SOLVER_REACH=64,SOLVER_LEFT=.06;
    /** Below this a carver does not cut a cell of the column at all (massive, unfractured rock); above it a carver that started in the
     *  rock cuts as it would. */
    public static final double CELL_FLOOR=.05;
    /** The factor at which a carver is certain to start: a start chunk keeps its carver with probability {@code factor / KEEP_FULL}. */
    public static final double KEEP_FULL=.8;
    public static RockCaves of(PlanetModel model) {
        var held=model.derived(RockCaves.class);
        return held!=null?held:model.derive(RockCaves.class,new RockCaves(model));
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    /** Per cell: the rock's own openness (no solver), the share of the noise caves the solver takes, and the product. */
    private final float[] open,solver,factor;
    public final long buildNanos;

    private RockCaves(PlanetModel model) {
        long t0=System.nanoTime();
        this.model=model;grid=model.grid;int n=grid.count;
        open=new float[n];solver=new float[n];factor=new float[n];
        var units=Lithology.Unit.values();
        var beds=SolubleBeds.of(model);
        for(int i=0;i<n;i++) {
            var seq=model.lithology.sequence(i);
            double prone=0,k=0;
            for(var u:seq) {prone+=prone(u);k+=SolubleBeds.conductivity(u);}
            prone/=seq.length;k/=seq.length;
            // Land cells carry the measured conductivity of their top eighty blocks (alluvium fill, the cover); the sea's and the
            // sea floor's are the column's.
            double cond=beds.land(i)?beds.conductivity(i):k;
            double tight=Noise.clamp((Math.log10(Math.max(cond,1e-4))+2.7)/3.5,0,1);
            double fracture=fracture(i);
            double o=prone*(.7+.6*tight)*(.6+.8*fracture);
            // Massive rock has no openness of its own and keeps a crack sprinkle where it is sheared.
            double massive=Noise.clamp((.12-prone)/.08,0,1);
            o+=massive*CRACK_SHARE*fracture*fracture;
            o*=1-.7*model.rockStrength().intrusion(i);
            // The edifice a volcano stands on is a lava pile.
            if(model.geology.edifice(i)>0) o*=.6;
            // A lava pile's cave is its tube (LavaTubes); the flows' own voids are few.
            if(model.geology.province(i)==Geology.Province.VOLCANIC) o*=VOLCANIC_SHARE;
            open[i]=(float)Noise.clamp(o,0,1);
        }
        var solverShare=solverShare(model);
        for(int i=0;i<n;i++) {
            solver[i]=solverShare[i];
            factor[i]=(float)(open[i]*(1-(1-SOLVER_LEFT)*solverShare[i]));
        }
        buildNanos=System.nanoTime()-t0;
    }

    /** 0 to 1, how cracked the rock of a cell is: folded by a mountain belt or sheared at a plate boundary. */
    private double fracture(int i) {
        double uplift=Noise.clamp(model.uplift(i)/50.0,0,1);
        double edge=switch(PlateSystem.Boundary.values()[model.boundary(i)]) {
            case CONVERGENT,TRANSFORM->1;case DIVERGENT->.9;case PASSIVE->.55;
        };
        return Noise.clamp(uplift*edge+.15*(1-uplift)*edge,0,1);
    }

    private static float[] solverShare(PlanetModel model) {
        var grid=model.grid;float[] share=new float[grid.count];
        var solver=CaveSolver.of(model);
        if(solver.segmentCount()==0) return share;
        double reach=SOLVER_REACH+.75*model.config.cellWidth(),ramp=reach*.5;
        double w=model.config.cellWidth();
        for(int s=0;s<solver.segmentCount();s++) {
            int a=solver.vertexA(s),b=solver.vertexB(s);
            double ax=solver.vx(a),az=solver.vz(a),bx=solver.vx(b),bz=solver.vz(b);
            double x0=Math.min(ax,bx)-reach,x1=Math.max(ax,bx)+reach,z0=Math.min(az,bz)-reach,z1=Math.max(az,bz)+reach;
            // Every cell whose centre lies in the segment's box, found through the cell under each corner and the cells between.
            for(double pz=z0;pz<=z1+w;pz+=w) for(double px=x0;px<=x1+w;px+=w) {
                int cell=grid.cellAt(Math.min(px,x1),Math.min(pz,z1));
                double[] c=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
                double d=segmentDistance(c[0],c[1],ax,az,bx,bz);
                if(d>=reach) continue;
                float v=(float)Noise.clamp((reach-d)/ramp,0,1);
                if(v>share[cell]) share[cell]=v;
            }
        }
        return share;
    }
    private static double segmentDistance(double px,double pz,double ax,double az,double bx,double bz) {
        double ex=bx-ax,ez=bz-az,l2=ex*ex+ez*ez;
        double q=l2<1e-9?0:Noise.clamp(((px-ax)*ex+(pz-az)*ez)/l2,0,1);
        return Math.hypot(px-(ax+ex*q),pz-(az+ez*q));
    }

    // ------------------------------------------------------------------------------------------------ reads
    private double interpolate(float[] field,double x,double z) {
        var p=grid.facePoint(x,z);
        return grid.interpolate(field,p.face(),p.u(),p.v());
    }
    /** The share of vanilla's caves this ground keeps, 0 to 1, smooth in x and z. */
    public double at(double x,double z) {return OFF?1:interpolate(factor,x,z);}
    /** The rock's own openness without the solver (for maps). */
    public double rock(double x,double z) {return interpolate(open,x,z);}
    /** The share of the noise caves the solver takes at this ground, 0 to 1 (for maps). */
    public double solver(double x,double z) {return interpolate(solver,x,z);}
    public double cell(int cell) {return OFF?1:factor[cell];}
    public double rockCell(int cell) {return open[cell];}
    public double solverCell(int cell) {return solver[cell];}

    /** How closed the NOISE caves are in this column, 0 (as vanilla's) to 1 (shut): the density's closure share, which
     *  {@code PlanetDensity} lays on {@link CaveSeal#closure} with a maximum. */
    public double closure(double x,double z) {
        if(OFF) return 0;
        if(FIXED>=0) return FIXED;
        return closureOf(at(x,z));
    }
    /** The volume the noise caves keep under a uniform closure, MEASURED (docs/noisecaves/closure-curve.txt): on real saved chunks of fifteen
     *  squares of SMALL seed 847, the share of the air the noise caves made at closure 0 that is left at each closure, with the carvers' air
     *  (a constant 1.9 percent of the cells) taken out. The noise caves' density is very steep around zero: an offset of .01 (closure .008)
     *  removes two fifths of their volume and an offset of .12 (closure .1) all but two percent, so the closure that keeps a SHARE of the
     *  volume is this table's inverse and not a line. Pairs of (share kept, closure), share ascending. */
    static final double[][] KEPT={{.010,.17},{.017,.10},{.046,.075},{.138,.05},{.249,.035},{.421,.02},{.61,.01},{.814,.004},{1,0}};
    /** Below this share the caves are shut outright (a closure of 1): what is left is a hundredth of vanilla's, and the density is not asked for. */
    public static final double SHUT_BELOW=KEPT[0][0];
    /** The closure that keeps this share of vanilla's noise-cave volume. */
    public static double closureOf(double factor) {
        double f=Noise.clamp(factor,0,1);
        if(f<SHUT_BELOW) return 1;
        for(int i=1;i<KEPT.length;i++) {
            if(f<=KEPT[i][0]) {
                double t=(f-KEPT[i-1][0])/(KEPT[i][0]-KEPT[i-1][0]);
                return KEPT[i-1][1]+(KEPT[i][1]-KEPT[i-1][1])*t;
            }
        }
        return 0;
    }

    /** The probability that a carver of the caves starts from a start chunk centred here. */
    public double keep(double x,double z) {
        if(OFF||FIXED>=0) return 1;
        return Noise.clamp(at(x,z)/KEEP_FULL,0,1);
    }
    /** Whether a carver of the caves may cut a cell of this column. */
    public boolean permits(double x,double z) {
        if(OFF||FIXED>=0) return true;
        return at(x,z)>=CELL_FLOOR;
    }
    /** The probability that the canyon carver starts from a start chunk centred here: the ravines the terrain itself cuts there, since a
     *  canyon is a surface form, a gorge, and the terrain model already knows where the country cuts gorges ({@link
     *  PlanetModel#hillslope}'s ravine depth, metres). A fifth of canyons survive on ground without ravines, and all of them where the
     *  ravines are {@link #RAVINE_FULL} metres deep. */
    public double canyonKeep(double x,double z) {
        if(OFF||FIXED>=0) return 1;
        double depth=Math.abs(model.hillslope(x,z).ravineDepth());
        return .2+.8*Noise.clamp(depth/RAVINE_FULL,0,1);
    }
    public static final double RAVINE_FULL=2.5;

    public long bytes() {return 3L*4*grid.count;}
}
