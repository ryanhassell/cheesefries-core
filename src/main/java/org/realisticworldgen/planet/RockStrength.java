package org.realisticworldgen.planet;

/** R408. How hard the rock is, known BEFORE anything erodes it, so erosion can find the hard rock and leave it standing.
 *
 *  WHY IT EXISTS. {@link Geology} decides a cell's province from its elevation as well as its crust -- an alluvial plain
 *  is low ground, a carbonate platform is low and quiet -- so it can only be built after the landscape evolution has
 *  set the elevations, and anything the erosion wanted to know about rock had to be guessed. With every rock eroding
 *  alike, relief is decided by uplift and water alone and nothing stands because it is hard: no hogback along the
 *  outcrop of a sandstone, no inselberg over a granite, no strike valley stripped out of a shale. This field is the
 *  rock as the erosion meets it, and Geology and Lithology read the same field afterwards (see {@link #anomaly},
 *  {@link #intrusion}, {@link #bedding}), so a ridge that stands because it is hard is painted as the hard rock.
 *
 *  WHAT IT IS MADE OF. Three parts, each from fields a restored planet rebuilds exactly (continentality, crustal age,
 *  tectonic uplift, the boundary class and the seed -- nothing after the plate model writes any of them), so it is
 *  derived on both construction paths rather than stored:
 *  <ol>
 *  <li>the CRUST: the province Geology would choose with the elevation clauses left out, as a resistance, blurred over
 *      two cells so a contact is a gradient in erodibility over a cell or two rather than a cliff at a cell wall;</li>
 *  <li>INTRUSIONS: plutons, the granite and diorite bodies that arcs, collision belts and old shields are shot through
 *      with. Much harder than the rock round them, which is how a shield's inselbergs and a belt's granite massifs
 *      come to stand;</li>
 *  <li>BEDDING: in layered country, bands of hard and weak beds where a folded sequence meets the surface. The band
 *      pattern is the contours of a smooth structural surface, so it runs in nested, elongated outcrops round the
 *      fold cores with closures where the folds plunge, never in straight stripes; which bands are hard is a draw per
 *      bed rather than an alternation, so no two outcrops repeat.</li>
 *  </ol>
 *  All three are in [0,1] resistance, 1 the hardest. {@link #erodibility} and {@link #criticalSlope} turn it into what
 *  the erosion stage uses. */
public final class RockStrength {
    /** Crust resistances, per elevation-free province. Set against each other, not against Province.hardness, because
     *  the question here is how fast rock yields to running water and to slope failure at the scale of a coarse cell,
     *  which is not how hard a hand specimen is: a shield's basement is hard rock under tens of metres of saprolite, so
     *  it yields readily everywhere except where an unweathered pluton stands up through the mantle; belt cores are
     *  hard but sheared; oceanic and rift basalt is resistant; a platform carbonate is middling; shale-led basins are
     *  the weakest ground on a continent. */
    static final double VOLCANIC=.70,METAMORPHIC=.72,CRATON=.55,CARBONATE=.50,SANDSTONE=.46,SEDIMENTARY=.30;
    /** Resistance of an intrusion at full membership: fresh granite and diorite. */
    static final double PLUTON=.95;
    /** How far a hard bed lifts the resistance of its layered country, and a weak bed lowers it. */
    static final double BED_CONTRAST=.20;
    /** R408. Pluton size, a physical size with a cell floor and cap (a fraction of the grid needs both: cells span 64 m
     *  to 1,024 m). Real plutons are two to twenty kilometres; 3.5 km is a mid-sized stock. The floor of six cells keeps a
     *  body resolved on VERY_LARGE, where 3.5 km is three cells and the erosion could not tell a pluton from a speckle;
     *  the cap of sixteen keeps SMALL's sixteen-kilometre planet from carrying three plutons in all. */
    static final double PLUTON_METRES=3500,PLUTON_MIN_CELLS=6,PLUTON_MAX_CELLS=16;
    /** Where the two-octave body field becomes a pluton, and over how much of it the contact comes in. Set from the
     *  measured distribution so plutons are a minority of the ground that can carry them. */
    static final double PLUTON_BAR=.62,PLUTON_BAND=.22;
    /** The structural surface's wavelength, with the same kind of floor and cap: folds of five kilometres, never under
     *  ten cells (so a band is never thinner than the grid can draw) and never over twenty-four. */
    static final double FOLD_METRES=5000,FOLD_MIN_CELLS=10,FOLD_MAX_CELLS=24;
    /** Beds per unit of structural surface. With the surface's amplitude of about three units over its wavelength this
     *  puts a bed and its interbed five to ten cells apart where the beds dip, wider across a fold's crest. */
    static final double BEDS_PER_UNIT=1.2;
    /** Model metres of uplift per unit of structural surface: the beds of a fold-and-thrust belt are tilted up towards
     *  its core, so their outcrops run along it, one band for every thirty-two metres the uplift climbs. */
    static final double UPLIFT_PER_UNIT=16;
    /** A band thinner than this many cells is faded out rather than drawn: sampled once per cell, a finer band aliases
     *  into a moire of the grid, which is a lattice (R168). */
    static final double BAND_MIN_CELLS=3.2;
    /** Share of beds that are hard: sandstone and limestone among shale is the minority. */
    static final double HARD_SHARE=.42;
    private static final double LN_RANGE=Math.log(6);
    private final PlanetGrid grid;
    private final float[] resistance;
    /** What the painter reads, a byte a cell each rather than a float: every planet carries these, and a LARGE one already
     *  retains about 660 bytes a cell (measured, seed 847, after a sampling pass). Quantised the same way on both
     *  construction paths, so a restored planet paints exactly what a fresh one does. */
    private final byte[] intrusionCode,beddingCode,anomalyCode;
    public RockStrength(long seed,PlanetGrid grid,float[] continental,float[] age,float[] uplift,byte[] boundary) {
        this.grid=grid;int count=grid.count;var config=grid.config;
        float[] base=new float[count],intrusion=new float[count],bedding=new float[count];resistance=new float[count];
        float[] layered=new float[count];
        for(int i=0;i<count;i++) {
            base[i]=(float)crust(continental[i],age[i],uplift[i],boundary[i]);
            layered[i]=(float)layeredCountry(continental[i],age[i],uplift[i],boundary[i]);
        }
        // Two 3x3 means: the province is a class, and a class is a step at every cell wall it changes on. Erodibility
        // stepping from one cell to the next is a knickpoint along a straight grid edge wherever a contact runs along a
        // row, so the contact is spread over a cell or two either side, which is still a contact at landscape scale.
        blur(grid,base,2);blur(grid,layered,2);
        double cell=config.cellWidth();
        double plutonCells=Noise.clamp(PLUTON_METRES/cell,PLUTON_MIN_CELLS,PLUTON_MAX_CELLS);
        double foldCells=Noise.clamp(FOLD_METRES/cell,FOLD_MIN_CELLS,FOLD_MAX_CELLS);
        double plutonFrequency=grid.n*.5/plutonCells,foldFrequency=grid.n*.5/foldCells;
        float[] level=new float[count];
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            // The beds are turned up against the uplift -- which is what puts a range front's hogbacks parallel to the
            // range -- and warped into domes and basins where nothing has pushed them.
            level[i]=(float)(Math.max(0,uplift[i])/UPLIFT_PER_UNIT+2*PlanetModel.fieldNoise(config,seed^0x2B7E1516L,face,u,v,foldFrequency)
                    +.6*PlanetModel.fieldNoise(config,seed^0x28AED2A6L,face,u,v,foldFrequency*2.3));
        }
        float[] spacings=new float[count];int debugCount=0;double districts=0;
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            // Plutons: where the crust is continental and the setting can make one -- an arc or a collision (uplift), or an
            // old shield whose plutons are all that is left standing (age).
            double setting=Noise.smooth(Noise.clamp((continental[i]-.40)/.2,0,1))
                    *Math.max(Noise.smooth(Noise.clamp((uplift[i]-8)/25,0,1)),Noise.smooth(Noise.clamp((age[i]-.5)/.2,0,1)));
            double body=PlanetModel.fieldNoise(config,seed^0x3243F6A8L,face,u,v,plutonFrequency)
                    +.35*PlanetModel.fieldNoise(config,seed^0x885A308DL,face,u,v,plutonFrequency*2.2);
            intrusion[i]=(float)(setting*Noise.smooth(Noise.clamp((body-PLUTON_BAR)/PLUTON_BAND,0,1)));
            // Bedding: the band the structural surface puts at this cell, faded where the bands crowd under the grid.
            double s=level[i]*BEDS_PER_UNIT;
            double gx=(level[grid.neighbor(i,1,0)]-level[grid.neighbor(i,-1,0)])*.5*BEDS_PER_UNIT;
            double gz=(level[grid.neighbor(i,0,1)]-level[grid.neighbor(i,0,-1)])*.5*BEDS_PER_UNIT;
            double spacing=1/Math.max(1e-6,Math.hypot(gx,gz));// cells per bed
            double resolved=Noise.smooth(Noise.clamp((spacing-BAND_MIN_CELLS)/2,0,1));
            double district=Noise.smooth(Noise.clamp(PlanetModel.fieldNoise(config,seed^0x13198A2EL,face,u,v,foldFrequency*.45)*1.8+.35,0,1));
            bedding[i]=(float)(band(seed,s)*resolved*district*layered[i]);
            if(DEBUG&&layered[i]>.5) {spacings[debugCount++]=(float)spacing;districts+=district;}
            double r=base[i]+BED_CONTRAST*bedding[i];
            r=Noise.lerp(r,Math.max(r,PLUTON),intrusion[i]);
            resistance[i]=(float)Noise.clamp(r,0,1);
        }
        intrusionCode=new byte[count];beddingCode=new byte[count];anomalyCode=new byte[count];
        for(int i=0;i<count;i++) {
            intrusionCode[i]=(byte)Math.round(Noise.clamp(intrusion[i],0,1)*255);
            beddingCode[i]=(byte)Math.round((Noise.clamp(bedding[i],-1,1)+1)*127);
            anomalyCode[i]=(byte)Math.round(Noise.clamp((resistance[i]-base[i]-ANOMALY_LOW)/ANOMALY_STEP,0,255));
        }
        if(DEBUG&&debugCount>0) {
            float[] sp=java.util.Arrays.copyOf(spacings,debugCount);java.util.Arrays.sort(sp);
            System.out.printf(java.util.Locale.ROOT,"STRENGTH layered cells %d, bed spacing cells p10 %.1f p25 %.1f p50 %.1f p75 %.1f p90 %.1f, mean district %.2f%n",
                    debugCount,sp[debugCount/10],sp[debugCount/4],sp[debugCount/2],sp[debugCount*3/4],sp[debugCount*9/10],districts/debugCount);
        }
    }
    static final boolean DEBUG=Boolean.getBoolean("rwg.strength.debug");
    /** The elevation-free half of {@link Geology#classify}: the same crust clauses in the same order, as a resistance. */
    static double crust(double continental,double age,double uplift,int boundary) {
        if(continental<.3||boundary==PlateSystem.Boundary.DIVERGENT.ordinal()&&age<.48) return VOLCANIC;
        if(uplift>42&&continental>.42) return METAMORPHIC;
        if(age>.63&&continental>.65) return CRATON;
        if(uplift<18&&age>.52&&continental>.42) return CARBONATE;
        if(uplift<8&&continental>.45) return age>.4?SANDSTONE:SEDIMENTARY;
        return SEDIMENTARY;
    }
    /** How strongly this is layered country: continental crust that is a sedimentary basin or a fold-and-thrust belt
     *  in front of one, 0 on shields, belt cores and ocean crust, whose rock has no beds the erosion could pick out. */
    static double layeredCountry(double continental,double age,double uplift,int boundary) {
        if(continental<.42||boundary==PlateSystem.Boundary.DIVERGENT.ordinal()&&age<.48) return 0;
        if(uplift>42) return 0;// the metamorphic core
        if(age>.63&&continental>.65) return 0;// the shield
        return 1;
    }
    /** -1 in a weak bed, +1 in a hard one, smooth across each contact. Which beds are hard, and how much of its bed
     *  a hard bed fills, is drawn per bed index, so the sequence never repeats. */
    private static double band(long seed,double s) {
        long k=(long)Math.floor(s);double f=s-k;
        long h=Noise.mix(seed^0x9E3779B97F4A7C15L*(k+0x51L));
        boolean hard=(h>>>40&0xFFFF)/65536.0<HARD_SHARE;
        if(!hard) return -1;
        double width=.32+.3*((h>>>20&0xFFFF)/65536.0),centre=.5+(1-width)*(((h&0xFFFF)/65536.0)-.5)*.8;
        double edge=Math.abs(f-centre)-width*.5;// negative inside the bed
        return 1-2*Noise.smooth(Noise.clamp(edge/.12+.5,0,1));
    }
    private static void blur(PlanetGrid grid,float[] field,int passes) {
        float[] next=new float[field.length];
        for(int p=0;p<passes;p++) {
            for(int i=0;i<field.length;i++) {
                double sum=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) sum+=field[grid.neighbor(i,dx,dz)];
                next[i]=(float)(sum/9);
            }
            System.arraycopy(next,0,field,0,field.length);
        }
    }
    /** Resistance per cell, 0 to 1. */
    public float[] field() {return resistance;}
    public float resistance(int cell) {return resistance[cell];}
    /** 0 outside an intrusion, 1 inside a pluton. Lithology paints a pluton's cells as the plutonic column. */
    public float intrusion(int cell) {return (intrusionCode[cell]&0xFF)/255f;}
    /** -1 in a weak bed, +1 in a hard bed, 0 where the country is massive. Lithology paints a hard bed's cells in the
     *  district's resistant rock. */
    public float bedding(int cell) {return (beddingCode[cell]&0xFF)/127f-1;}
    /** How much harder (or softer) than its crust the intrusions and beds make this cell: what Geology adds to the
     *  province hardness, so the hardness the sampler interpolates carries the same plutons and beds. */
    public float anomaly(int cell) {return (float)(ANOMALY_LOW+(anomalyCode[cell]&0xFF)*ANOMALY_STEP);}
    /** The anomaly's stored range: a weak bed takes BED_CONTRAST off and a pluton adds up to PLUTON less the weakest crust. */
    private static final double ANOMALY_LOW=-.25,ANOMALY_STEP=.9/255;
    /** Stream-power erodibility relative to middling rock: 2.45 at resistance 0, 1 at .5, 0.41 at 1. A factor of six
     *  across the whole range, which is inside what the field measurements give between shale and granite, and enough
     *  for a graded channel to steepen visibly where it crosses a hard bed. */
    public static double erodibility(double resistance) {return Math.exp(LN_RANGE*(.5-resistance));}
    /** R410. The steepest slope, rise over run, the rock holds at the scale of a coarse cell: 30 degrees in the weakest
     *  ground and 44 in the hardest. Read against the true gradient between cell centres in metres. Thirty degrees is
     *  the limiting angle of threshold hillslopes in weak rock (the slopes of rapidly uplifting ranges cluster at 30-35
     *  degrees over kilometre windows whatever the uplift rate, because steeper ground fails); granite faces stand
     *  much steeper over a few hundred metres, and 44 degrees over a whole coarse cell is already a wall. */
    public static double criticalSlope(double resistance) {return Math.tan(Math.toRadians(30+14*Noise.clamp(resistance,0,1)));}
}
