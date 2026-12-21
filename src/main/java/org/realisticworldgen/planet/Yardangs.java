package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** R271. Yardangs: the Qaidam Basin and the Lut Desert. Parallel streamlined ridges of soft rock left standing where
 *  centuries of wind out of one quarter have blown the beds between them away, all lying ALONG the wind, with scoured
 *  corridors of coarse lag gravel between them, a blunt prow facing the wind and a long tapered tail behind.
 *
 *  THE CAUSE, one clause each from fields the model already has, multiplied so no clause can carry it alone:
 *  <ul>
 *  <li>THE MARGIN OF AN ARID CLOSED BASIN. Inside the skirt of old lake beds round a cell the model has classed as a
 *      dry evaporite pan ({@link SubBiomes#aridBasin} read on the coarse cells, walked out from in {@link #panMargin}
 *      with a reach that is that pan's own size) -- but never ON one. This is the clause
 *      that makes the place a desert, and it is the model's OWN statement that a basin is arid: a cell is evaporite
 *      because what reaches it evaporates instead of draining. It is also what Qaidam and Lut actually are. The
 *      yardangs are not cut into the salt; they are cut into the lake beds the basin laid down when it held water,
 *      which now stand round and above the pan. Reading a climate field directly instead put the first MEDIUM fields
 *      on green hillsides beside a river, twice, with every aridity clause reading as satisfied.</li>
 *  <li>SOFT BEDS. The cell's stratigraphic column ({@link Lithology#sequence}) is mostly mudstone, sandstone and tuff
 *      -- the weak units -- and holds real mudstone, which is the unit a wind can actually abrade. Granite does not
 *      make yardangs; the lake silts of Qaidam and the mudstones of Lut do.</li>
 *  <li>A DRY FLOOR. {@link Dunes#aridity} at the cell with its slope term left out, past {@link #ARID_LOW}: the pan
 *      next door says the BASIN is arid and this says the ground itself is, so a damp margin fed by a stream off the
 *      range behind it does not qualify.</li>
 *  <li>FLAT AND UNFOLDED. Local relief low for this planet ({@link PlanetModel#typicalRelief}), and uplift under
 *      {@link RainbowMountains#UPLIFT_LOW}, where R218's folded red beds begin, so the two provinces are disjoint by
 *      construction and a fold belt keeps its hills.</li>
 *  <li>A STEADY WIND. {@link Winds#steadiness}, the dune seas' own regime field: a bimodal wind draws seifs and a wind
 *      from every quarter heaps star dunes, and neither carves a parallel ridge field. Only the one-dominant-wind band
 *      does, which is the band the model already builds transverse dunes in.</li>
 *  </ul>
 *  Never an evaporite cell itself (that floor is somebody else's: R203's soda lake, R205's sulfur flat, the salt flat
 *  and R272's gypsum source all stand on it), never a lake, never beside a landmark. So a yardang field and a gypsum
 *  plume are two different things the same pan and the same wind make; and where they would meet, on the pan's
 *  downwind side, the ridges give way to the sand ({@link #deposit}), because a wind cannot strip ground it is
 *  burying.
 *
 *  THE FORM. Connected runs of the potential are FIELDS, kept past {@link #MIN_AREA} square kilometres, and the mask
 *  is warped and roughened so a field's outline is lobed rather than a contour of the coarse grid. Inside it, the
 *  ridges are built on {@link Winds}'s fixed axes, each axis weighted by how closely it follows the LOCAL wind, so the
 *  bearing is the wind's and no coordinate is ever rotated about a distant origin (the trap {@link Winds} documents).
 *  Along each axis the ridge line is the zero contour of a noise stretched hundreds of metres along the wind and tens
 *  across, so ridges are long, parallel, and spaced the way the noise wanders rather than at a pitch; a second, slower
 *  noise breaks each line into segments, so a ridge has a beginning and an end and its neighbour's are somewhere else.
 *
 *  THE PROW AND THE TAIL come from the one thing a ridge alignment alone cannot give: direction. The height at a point
 *  is the largest of the body upwind of it, faded over {@link #TAIL} metres downwind -- a running maximum taken with
 *  the wind. Where the body begins, the ground steps up at once: that is the blunt prow, and it faces the wind because
 *  nothing has smeared into it from upwind. Where the body ends, the height decays away over the tail length: that is
 *  the tapered tail, and it lies downwind because that is the only way the smear runs. The same expression gives both,
 *  and it is the erosion itself rather than a silhouette drawn to look like one.
 *
 *  Mean-free, and cut no deeper than {@link #CUT_MAX}: the ridges stand over the basin floor and the corridors between
 *  them are scoured a few metres into it, so a field sits at the height of its own country instead of being a slab
 *  laid on top of it. Read by the sampler, so everything here is derived from stored cell fields alone and a restored
 *  planet rebuilds it identically. */
public final class Yardangs {
    /** Least share of the cell's column that is mudstone, sandstone, red sandstone or tuff. */
    public static final double SOFT=.8;
    /** Least share of it that is mudstone proper: the unit that actually yields to the wind. */
    public static final double MUDSTONE=.2;
    /** Aridity at which a field starts and is fully developed: {@link Dunes#aridity} with its slope term left out. */
    public static final double ARID_LOW=.22,ARID_FULL=.55;
    /** How far the old lake beds round a dry pan reach: {@code PAN_BASE} metres plus {@link #PAN_PER_RADIUS} of the
     *  pan's own radius, bounded, with the clause full over the inner {@link #PAN_NEAR_SHARE} of that and fading to
     *  nothing at the far end.
     *
     *  Tied to the PAN'S SIZE rather than fixed, because the beds round a basin are the beds that basin laid down and
     *  a big basin laid down more of them: Qaidam's yardang fields run tens of kilometres out from its salt, and a
     *  hundred-metre pan on a small planet has a hundred-metre skirt. A fixed 1,500 m read as three cells on CUBE's
     *  64 m grid and one and a half on VERY_LARGE's kilometre grid, which put 0.23% of CUBE's land under yardangs and
     *  0.0002% of VERY_LARGE's -- the same rule meaning two different things, which is what the physical distance was
     *  supposed to prevent and did not, because the PANS scale with the grid too. */
    public static final double PAN_BASE=400,PAN_PER_RADIUS=1.6,PAN_MIN=500,PAN_MAX=6000,PAN_NEAR_SHARE=.3;
    /** Local relief, as a multiple of the planet's mean relief over land, at which a floor stops being flat. A basin
     *  floor is flatter than the planet's average ground, not merely as flat: at .55 and 1.25 the fields sat on open
     *  hillsides on MEDIUM. */
    public static final double FLAT_FROM=.45,FLAT_GONE=1.0;
    /** How far the flatness is averaged over, IN METRES rather than in cells. A coarse cell is 64 m across on SMALL and
     *  a kilometre on VERY_LARGE, so a clause written in cells asks a different question on each: measured on seed 847,
     *  a per-cell flatness clause left SMALL with 94 candidate cells scattered into runs of three and no field at all,
     *  because at 64 m the local relief is block-scale roughness and not the shape of a basin. Read over a fixed
     *  physical distance and rounded to whole cells, so a small planet reads a wider ring and a large one a narrower. */
    static final double FLAT_METRES=260;
    /** Uplift under which the beds are flat-lying beyond argument. Above it the clause fades out, and it is gone at
     *  {@link RainbowMountains#UPLIFT_LOW}, where R218's folded red beds begin. Fading from zero instead made every
     *  cell with any uplift at all half a candidate, which is most of the dry basins there are: measured on MEDIUM,
     *  the whole funnel passed and the strongest cell of the only surviving run still read 0.45. */
    static final double UNFOLDED_FULL=2.5;
    /** Steadiness at which the wind is steady enough to carve, and fully so. */
    public static final double STEADY_LOW=.25,STEADY_FULL=.65;
    /** Potential a cell needs to join a field. */
    static final double JOIN=.45;
    /** The mask's edge: where the interpolated potential crosses into a field, over what band, and the wider band the
     *  ridges themselves come in over, so a field fades out along its margin rather than ending at a wall. */
    static final double EDGE=.50,EDGE_BAND=.22,REACH_FROM=.44,REACH_BAND=.26;
    /** The biome claims where the mask is this strong, and how far a block-scale dither moves that line. The dither is
     *  R168's: the contact between bare ridge country and whatever grows beside it is a zone a few metres wide that
     *  interfingers, never the smooth contour of a mask. */
    public static final double CLAIM=.5,CLAIM_DITHER=.13;
    /** The most the mask is warped, in blocks, whatever the cell width. */
    static final double WARP_MOST=170;

    /** Ridge line wavelengths in blocks: across the wind (which sets the SPACING), along it (which sets how far a line
     *  stays coherent), and how wide a share of the noise's range a ridge body takes. A SECOND octave is laid across
     *  the first at {@link #SPACING_FINE} of its scale: one octave alone gives a field of broad swells at one pitch,
     *  which measured as a periodicity of 0.62 and looked like it -- two crossings of the section in four hundred
     *  metres, each ninety metres wide. The second octave adds crossings between the first octave's, so the ridges are
     *  narrower, there are more of them, and no two gaps are the same. */
    static final double SPACING=56,SPACING_FINE=.40,FINE_SHARE=.55,LENGTH=520,WIDTH=.32;
    /** How hard the ridge body is pressed towards a flat top with steep flanks. A yardang is not a swell: it is a
     *  remnant with a hard cap and near-vertical sides, so the tent the contour gives is squared off. */
    static final double SHOULDER=1.7;
    /** Least potential-weighted area of a field, in square kilometres. Derived rather than chosen: a field has to hold
     *  several ridges to read as a field at all, the ridges are {@link #SPACING} apart, so three spacings square is the
     *  smallest thing that is one rather than a hummock -- about 0.035 km2. Written against the spacing so that
     *  retuning the spacing cannot leave the bar describing the old one. */
    public static final double MIN_AREA=(3.2*SPACING)*(3.2*SPACING)/1e6;
    /** The slower envelope that breaks a ridge line into segments: across the wind, along it, and where it opens. */
    static final double SEGMENT_ACROSS=155,SEGMENT_LENGTH=260,SEGMENT_BAR=-.16,SEGMENT_BAND=.52;
    /** The tail length in blocks: how far downwind a ridge's mass is smeared, and the taps the running maximum takes.
     *  Five, geometrically spaced, because an exponential decay is carried by its first fifth. */
    static final double TAIL=84;
    static final double[] TAPS={0,.10,.24,.46,.80,1.30,2.00};
    /** Tallest a ridge gets, in metres, and the share of the form subtracted so the field is mean-free. */
    public static final double HEIGHT=27,MEAN=.17;
    /** The deepest the corridors may be scoured below the floor they were cut into, in metres. */
    public static final double CUT_MAX=8;
    /** Wavelength over which the ridge height varies across a field, in blocks, and the floor it never falls below:
     *  one stretch of a field carries tall ridges and another low ones, as the beds harden and soften. */
    static final double MATURITY=1450;
    static final double YOUNG=.38;
    /** The form value at which a column is a RIDGE rather than a corridor, for the materials and the census. */
    public static final double RIDGE_BAR=.16;
    /** How much of the ordinary dune sand survives inside a field at full strength. A yardang field IS a deflation
     *  surface: the wind is taking material away from it, which is why the corridors are bare lag gravel. Sand piled
     *  on top of one would be the same wind depositing where it is scouring. */
    public static final double DUNE_SURVIVES=.15;
    private static final long SALT=0x7A1D_A496L;

    /** One field: the connected run of potential, its centre on the face grid and in blocks, its potential-weighted
     *  area in square kilometres, the cells it holds, and the wind that carved it, read at its centre. */
    public record Field(int id,int face,double gx,double gz,double x,double z,double area,int cells,
                        double heading,double steadiness,double aridity,double level) {}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell, 0..1, zero outside every kept field. */
    private final float[] potential;
    /** Per cell, whether any kept field lies within reach of the mask's warp and interpolation. */
    private final boolean[] near;
    private final List<Field> fields;
    private final double area;
    private final String census;

    public static Yardangs of(PlanetModel model) {return model.yardangs();}

    Yardangs(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        float[] raw=new float[grid.count];
        int[] stage=new int[7];// land, soft beds, beside a dry pan, arid, flat, unfolded, under a steady wind
        float[] margin=panMargin(model);
        for(int i=0;i<grid.count;i++) raw[i]=(float)potential(model,i,margin,stage);
        int[] district=new int[grid.count];Arrays.fill(district,-1);int[] queue=new int[grid.count];
        potential=new float[grid.count];
        var found=new ArrayList<Field>();int small=0;double keptArea=0;
        for(int i=0;i<grid.count;i++) {
            if(raw[i]<JOIN||district[i]>=0) continue;
            int head=0,tail=0;queue[tail++]=i;district[i]=i;double weight=0;int centre=i;
            while(head<tail) {
                int at=queue[head++];weight+=raw[at]*cellArea;
                // The strongest cell is the field's centre. A centroid would be wrong on a cube, where a run can cross
                // a face edge and the two halves' grid coordinates mean different things.
                if(raw[at]>raw[centre]) centre=at;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&raw[to]>=JOIN&&district[to]<0) {district[to]=i;queue[tail++]=to;}
                }
            }
            if(weight<MIN_AREA) {small++;continue;}
            keptArea+=weight;
            for(int k=0;k<tail;k++) {
                int c=queue[k];potential[c]=raw[c];
                // The ground just round the run too, so the mask's edge comes in over the cells beside it.
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {int to=grid.neighbor(c,dx,dz);potential[to]=Math.max(potential[to],raw[to]);}
            }
            double gx=grid.x(centre),gz=grid.z(centre);
            double[] at=grid.block(grid.face(centre),gx,gz);
            found.add(new Field(found.size(),grid.face(centre),gx,gz,Math.floor(at[0])+.5,Math.floor(at[1])+.5,weight,tail,
                    Winds.headingAt(model,centre),Winds.steadinessAt(model,centre),
                    dryWarm(model,centre),model.height(centre)));
        }
        fields=List.copyOf(found);
        near=new boolean[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0) continue;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) near[grid.neighbor(i,dx,dz)]=true;
        }
        area=keptArea;
        census=String.format(Locale.ROOT,"%d yardang fields from %d land cells, %d on soft beds, %d beside a dry pan, %d arid, %d flat, "
                        +"%d unfolded, %d under a steady wind; %d runs too small, %.3f km2 of potential kept",
                fields.size(),stage[0],stage[1],stage[2],stage[3],stage[4],stage[5],stage[6],small,keptArea);
    }

    /** How dry and warm the cell is: the dune seas' own gate ({@link Dunes#aridity}) with its SLOPE term left out,
     *  because that term is a grade in metres per metre and a grade does not mean the same thing on two presets --
     *  the same basin floor reads 0.12 on SMALL, where a coarse cell is 128 m across, and 0.03 on VERY_LARGE, where it
     *  is two kilometres. Measured: with the grade in, SMALL held 21 arid cells of 4,737 on soft beds and no field at
     *  all, which is the calibrated-against-an-imagined-planet failure {@link Dunes#WET} was written about. The ground
     *  still has to be flat, and the FLAT clause below asks that against the planet's own mean relief instead.
     *
     *  And WITHOUT the dune seas' warmth term either, which is the other half of the same mistake. A dune sea needs
     *  heat because it needs loose dry sand; a yardang needs only that nothing grows on the beds and that the ground
     *  is not frozen. The highest and best yardang field on Earth is Qaidam, a cold desert at 2,800 m, and the warmth
     *  term refused exactly that: it left SMALL with 138 arid cells of the 1,024 standing beside its own dry pans. So
     *  the gate is the dune seas' own DRYNESS with a frost guard on it -- and the pan next door has already said the
     *  basin is warm enough not to hold ice, because that is why the model called it evaporite. */
    static final double FROST_BAND=.25;
    public static double dryWarm(PlanetModel model,int cell) {
        double dry=Noise.clamp((Dunes.WET-model.moisture(cell))/(Dunes.WET*.6),0,1);
        double unfrozen=Noise.smooth(Noise.clamp((model.temperature(cell)-SubBiomes.SALT_FROST)/FROST_BAND,0,1));
        return dry*unfrozen;
    }
    /** Cells to a distance in metres, at least one and at most six: a clause read over a fixed physical distance. */
    static int rings(PlanetModel model,double metres) {
        return (int)Math.clamp(Math.round(metres/model.config.cellWidth()),1,6);
    }
    /** The local relief averaged over {@link #FLAT_METRES} round the cell, in metres: how broken the COUNTRY is rather
     *  than how broken one cell of it is. */
    public static double smoothRelief(PlanetModel model,int cell) {
        var grid=model.grid;int r=rings(model,FLAT_METRES);
        double sum=0;int n=0;
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {sum+=model.relief(grid.neighbor(cell,dx,dz));n++;}
        return sum/n;
    }

    /** How strongly a coarse cell is yardang country, 0..1. {@code stages} counts the cells passing each clause in turn.
     *  {@code toPan} is the distance in metres from each cell to the nearest dry evaporite pan, or infinity. */
    static double potential(PlanetModel model,int cell,float[] margin,int[] stages) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+2) return 0;
        stages[0]++;
        var sequence=model.lithology.sequence(cell);
        if(softShare(sequence)<SOFT||share(sequence,Lithology.Unit.MUDSTONE)<MUDSTONE) return 0;
        stages[1]++;
        // A playa floor is somebody else's; the beds ROUND it are what a wind cuts yardangs into.
        if(model.sediment(cell)==Sediment.EVAPORITE.ordinal()||model.lakes.lake(cell)>=0) return 0;
        double beside=margin[cell];
        if(beside<=0) return 0;
        stages[2]++;
        double arid=Noise.smooth(Noise.clamp((dryWarm(model,cell)-ARID_LOW)/(ARID_FULL-ARID_LOW),0,1));
        if(arid<=0) return 0;
        stages[3]++;
        double flat=1-Noise.smooth(Noise.clamp((smoothRelief(model,cell)/model.typicalRelief-FLAT_FROM)/(FLAT_GONE-FLAT_FROM),0,1));
        if(flat<=0) return 0;
        stages[4]++;
        double unfolded=1-Noise.smooth(Noise.clamp((model.uplift(cell)-UNFOLDED_FULL)/(RainbowMountains.UPLIFT_LOW-UNFOLDED_FULL),0,1));
        if(unfolded<=0) return 0;
        stages[5]++;
        double steady=Noise.smooth(Noise.clamp((Winds.steadinessAt(model,cell)-STEADY_LOW)/(STEADY_FULL-STEADY_LOW),0,1));
        if(steady<=0) return 0;
        stages[6]++;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(model.landmarks.site(model.grid.neighbor(cell,dx,dz))!=null) return 0;
        // The GEOMETRIC MEAN of the clauses, not their product. Every clause still has a veto -- one zero is still
        // zero, which is what "multiplied so that no clause carries it alone" means -- but the product of five is not
        // a reading of how good the ground is, it is a reading of how many clauses there are: five clauses each three
        // quarters satisfied multiply to a quarter, and a quarter is under the bar a run must reach to be a field at
        // all. Measured twice: the plain product gave no field anywhere on MEDIUM with every clause reading as passed,
        // and its square root still gave none on SMALL. The mean of the five says what it means, and the bars below
        // are set against it.
        return Math.pow(beside*arid*flat*unfolded*steady,1/5.0);
    }
    /** How far into a dry pan's own old lake beds every cell stands, 0 to 1: one on the ground just off the pan, zero
     *  past the reach that pan's size earns it. Connected runs of dry evaporite floor are the pans; each is walked out
     *  from with its own reach, and a cell takes the best answer any pan gives it, so a cell between two basins belongs
     *  to whichever laid the beds under it. Bounded, so nothing far from a pan is ever visited. */
    static float[] panMargin(PlanetModel model) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth(),cellArea=cw*cw/1e6;
        float[] out=new float[grid.count];
        boolean[] pan=new boolean[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(model.sediment(i)!=Sediment.EVAPORITE.ordinal()||model.height(i)<=sea+1) continue;
            if(model.temperature(i)<=SubBiomes.SALT_FROST||model.moisture(i)>=SubBiomes.ARID) continue;
            pan[i]=true;
        }
        int[] basin=new int[grid.count];Arrays.fill(basin,-1);
        int[] run=new int[grid.count];int[] queue=new int[Math.max(64,grid.count/8)];
        float[] distance=new float[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(!pan[i]||basin[i]>=0) continue;
            int head=0,tail=0;run[tail++]=i;basin[i]=i;
            while(head<tail) {
                int at=run[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&pan[to]&&basin[to]<0) {basin[to]=i;run[tail++]=to;}
                }
            }
            double radius=Math.sqrt(tail*cellArea*1e6/Math.PI);
            double reach=Noise.clamp(PAN_BASE+PAN_PER_RADIUS*radius,PAN_MIN,PAN_MAX),near=reach*PAN_NEAR_SHARE;
            // A bounded walk out from this pan, in metres, with diagonal steps costing what they are.
            int qh=0,qt=0;
            for(int k=0;k<tail;k++) {int at=run[k];distance[at]=0;if(qt==queue.length) queue=Arrays.copyOf(queue,queue.length*2);queue[qt++]=at;}
            while(qh<qt) {
                int at=queue[qh++];double here=distance[at];
                if(here>=reach) continue;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if(dx==0&&dz==0) continue;
                    int to=grid.neighbor(at,dx,dz);
                    if(to==at||pan[to]) continue;
                    float step=(float)(here+cw*Math.hypot(dx,dz));
                    if(step>reach) continue;
                    // Visited already at no greater cost by this same walk: distance is reset for every pan below.
                    if(distance[to]>0&&distance[to]<=step) continue;
                    distance[to]=step;
                    double beside=1-Noise.smooth(Noise.clamp((step-near)/(reach-near),0,1));
                    if(beside>out[to]) out[to]=(float)beside;
                    if(qt==queue.length) queue=Arrays.copyOf(queue,queue.length*2);
                    queue[qt++]=to;
                }
            }
            // Clear this pan's walk so the next pan starts from nothing; only the cells it touched are reset.
            for(int k=0;k<qt;k++) distance[queue[k]]=0;
        }
        return out;
    }
    /** Whether a unit yields to wind abrasion on the scale a yardang is cut at. */
    public static boolean soft(Lithology.Unit unit) {
        return unit==Lithology.Unit.MUDSTONE||unit==Lithology.Unit.SANDSTONE||unit==Lithology.Unit.RED_SANDSTONE||unit==Lithology.Unit.TUFF;
    }
    static double softShare(Lithology.Unit[] sequence) {
        int n=0;for(var unit:sequence) if(soft(unit)) n++;
        return (double)n/sequence.length;
    }
    public static double share(Lithology.Unit[] sequence,Lithology.Unit unit) {
        int n=0;for(var u:sequence) if(u==unit) n++;
        return (double)n/sequence.length;
    }

    public List<Field> fields() {return fields;}
    /** Potential-weighted area of the kept fields, in square kilometres. */
    public double area() {return area;}
    public String census() {return census;}
    public double cellPotential(int cell) {return potential[cell];}
    /** Whether any kept field is within reach of this cell: the one array lookup a column outside every field pays. */
    public boolean nearCell(int cell) {return near[cell];}

    // ---------------------------------------------------------------- the mask
    /** How strongly this ground is a yardang field, 0 to 1, at a block column. */
    public double strength(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return strength(p.face(),p.u(),p.v());
    }
    public double strength(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-EDGE)/EDGE_BAND,0,1))*(1-deposit(face,u,v));
    }
    /** How much of this ground R272's gypsum plume has buried, 0 to 1, and why the yardangs give way to it.
     *
     *  The two live on the same ground -- the skirt of the same dry pan -- and read the same wind, so they meet on its
     *  downwind side, which is exactly where a plume starts. Thirty-two columns of MEDIUM were claimed by both before
     *  this. They cannot both be right: a yardang field is ground the wind is stripping and a dune field is ground the
     *  same wind is burying, and a wind does not do both in one place. The sand wins, because it is on top. */
    private double deposit(int face,double u,double v) {
        return Noise.clamp(GypsumDunes.of(model).reach(face,u,v),0,1);
    }
    /** How far the ridges reach, 0 to 1: the same field through a wider band, so the country beside a field carries a
     *  low ridge or two rather than stopping at the outline. */
    public double reach(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-REACH_FROM)/REACH_BAND,0,1))*(1-deposit(face,u,v));
    }
    /** The potential read cubically at a warped point plus a two-octave edge field, so an outline is lobed and ragged
     *  rather than a contour of the coarse grid; zero at once where no field is near. */
    private double field(int face,double u,double v) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        if(!near[grid.index(face,(int)Math.round(gx),(int)Math.round(gz))]) return 0;
        double cw=config.cellWidth(),toU=2.0/config.side();
        double reach=Math.min(.55*cw,WARP_MOST),wave=Math.clamp(2.2*cw,160,4*WARP_MOST);
        double wu=u+RegionalTerrain.field(seed^SALT^0x11,config,face,u,v,wave)*reach*toU;
        double wv=v+RegionalTerrain.field(seed^SALT^0x13,config,face,u,v,wave)*reach*toU;
        double base=grid.interpolateCubic(potential,face,wu,wv);
        if(base<=0) return 0;
        // The ragged edge is a perturbation OF the field and not an addition TO it: added unconditionally it reached
        // over the reach bar wherever the near ring was set, which printed a kilometre of faint corrugations across
        // the hills and the river valley beside the first MEDIUM field. It is scaled by the field it is roughening,
        // so it roughens an outline and cannot invent one.
        double edge=.13*RegionalTerrain.field(seed^SALT^0x17,config,face,u,v,Math.clamp(1.4*cw,130,3*WARP_MOST))
                +.07*RegionalTerrain.field(seed^SALT^0x19,config,face,u,v,58);
        return base+edge*Noise.smooth(Noise.clamp(base*3.5,0,1));
    }

    // ---------------------------------------------------------------- the ridges
    /** The ridge form at face coordinates, 0 to about 1: how much of a ridge stands over the corridor floor here. The
     *  caller has checked {@link #reach} is over zero. */
    public double ridge(int face,double u,double v) {
        double heading=Winds.heading(model,face,u,v);
        double[] fr=Winds.frame(config,face,u,v);
        double fade=Winds.seamFade(config,fr[0],fr[2]);
        if(fade<=0) return 0;
        double[] wind=Winds.direction(config,face,u,v,heading,false);
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        double total=0,sum=0;
        for(double[][] axis:Winds.axesOf(config)) {
            double[] a=axis[0];
            double tx=a[0],ty=a[1],tz=a[2];
            if(cube) {double dot=tx*fr[3]+ty*fr[4]+tz*fr[5];tx-=dot*fr[3];ty-=dot*fr[4];tz-=dot*fr[5];}
            double t2=tx*tx+ty*ty+tz*tz;
            if(t2<.05) continue;
            double along=wind[0]*tx+wind[1]*ty+wind[2]*tz;
            double w=t2*Math.pow(along*along/t2,Winds.ALIGN);
            total+=w;
            if(w<1e-3) continue;
            double[] b=axis[1],c=axis[2];
            // Downwind-positive along this axis, so the running maximum below always smears with the wind however the
            // axis happens to be signed.
            double sign=along>=0?1:-1;
            double pa=sign*(fr[0]*a[0]+fr[1]*a[1]+fr[2]*a[2]);
            double pb=fr[0]*b[0]+fr[1]*b[1]+fr[2]*b[2],pc=fr[0]*c[0]+fr[1]*c[1]+fr[2]*c[2];
            long salt=seed^SALT^(long)(a[0]*1000)*31^(long)(a[2]*1000)*17^(long)(a[1]*1000)*7;
            sum+=w*streamlined(salt,pa,pb,pc);
        }
        return total>0?fade*sum/total:0;
    }
    /** The ridge form at a block column, for the census and the renders. */
    public double ridge(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return reach(p.face(),p.u(),p.v())<=0?0:ridge(p.face(),p.u(),p.v());
    }
    /** The metres the field adds at a block column, signed: a ridge over the floor, a corridor scoured into it. For the
     *  census, which has to measure the form the sampler actually lays rather than a second copy of it. */
    public double lift(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        double reach=reach(p.face(),p.u(),p.v());
        if(reach<=0) return 0;
        double a=amplitude(p.face(),p.u(),p.v())*taper(reach);
        double lift=a*(ridge(p.face(),p.u(),p.v())-MEAN);
        return lift<0?-CUT_MAX*Noise.smooth(Noise.clamp(-lift/CUT_MAX,0,1)):lift;
    }
    /** One axis's ridges: the running maximum, taken downwind, of the body left standing.
     *
     *  {@code body} is the ridge line -- the zero contour of a noise stretched along this axis -- times the segment
     *  envelope that decides where along the line there is a ridge at all. The maximum over upwind offsets, each faded
     *  by how far downwind it has been carried, is what gives a prow and a tail: at the body's upwind edge nothing has
     *  been carried into the column and the ground steps up, and past its downwind edge the last of it fades out over
     *  {@link #TAIL} metres. */
    private static double streamlined(long salt,double pa,double pb,double pc) {
        double best=0;
        for(double tap:TAPS) {
            double back=TAIL*tap,q=pa-back;
            double n=Noise.value(salt,pb/SPACING,pc/SPACING,q/LENGTH)
                    +FINE_SHARE*Noise.value(salt^0x33L,pb/(SPACING*SPACING_FINE),pc/(SPACING*SPACING_FINE),q/(LENGTH*.5));
            double core=Math.max(0,1-Math.abs(n)/WIDTH);
            if(core<=0) continue;
            core=Noise.smooth(Math.min(1,core*SHOULDER));
            double envelope=Noise.value(salt^0x5C0E5L,pb/SEGMENT_ACROSS,pc/SEGMENT_ACROSS,q/SEGMENT_LENGTH);
            double segment=Noise.smooth(Noise.clamp((envelope-SEGMENT_BAR)/SEGMENT_BAND,0,1));
            if(segment<=0) continue;
            double mass=core*segment*Math.exp(-back/TAIL);
            if(mass>best) best=mass;
        }
        return best;
    }
    /** The ridge amplitude at face coordinates, in metres before the mask: a slow field across the field so one stretch
     *  of it carries tall ridges and another low ones, as the beds harden and soften. */
    private double amplitude(int face,double u,double v) {
        return HEIGHT*(YOUNG+(1-YOUNG)*.5*(1+RegionalTerrain.field(seed^SALT^0x21,config,face,u,v,MATURITY)));
    }
    /** How much of the amplitude the margin carries: the SQUARE of the reach, so the last ridges of a field die away
     *  over its outer margin instead of standing a third as tall over the country outside it. */
    private static double taper(double reach) {return reach*reach;}
    /** The sampler's surface: {@code h} with the field's ridges standing over it and its corridors scoured into it.
     *  Mean-free over the ridge form, so a field sits at the height of its own basin floor rather than as a slab laid
     *  on it, and the cut is bounded so a corridor is a scoured lane and never a trench. */
    double surface(int face,double u,double v,double h,int sea,double reach) {
        double a=amplitude(face,u,v)*taper(reach);
        if(a<=.05) return h;
        double form=ridge(face,u,v);
        double lift=a*(form-MEAN);
        if(lift<0) lift=-CUT_MAX*Noise.smooth(Noise.clamp(-lift/CUT_MAX,0,1));
        return Noise.smoothMax(h+lift,sea+3,2);
    }
    /** How much of the dune seas' own sand survives here: a field is a deflation surface, so the sand thins to a
     *  fifteenth of itself where the ridges are fully developed and is untouched outside. */
    public double sandSurviving(int face,double u,double v) {
        double reach=reach(face,u,v);
        return reach<=0?1:Noise.lerp(1,DUNE_SURVIVES,reach);
    }

    // ---------------------------------------------------------------- the ground
    /** What a column of a field is made of. */
    public enum Cover {
        /** The streamlined ridge itself: bare soft rock, no soil, the beds the wind is cutting into. */
        RIDGE,
        /** The scoured corridor between two ridges: the coarse lag the wind cannot lift, left behind as the fines went. */
        CORRIDOR
    }
    /** The cover at a block column, or null where no field claims it. The ridge bar is read on the FORM rather than on
     *  a height, so a low stretch of a field still reads as ridge and lane and not as flat gravel. */
    public Cover cover(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        double base=strength(p.face(),p.u(),p.v());
        if(base==0) return null; // Even 1.5 * CLAIM_DITHER falls short of CLAIM.
        double strength=base
                +CLAIM_DITHER*Noise.value(seed^SALT^0xD17L,blockX/7.0,0,blockZ/7.0)
                +.5*CLAIM_DITHER*Noise.value(seed^SALT^0xD19L,blockX/2.6,0,blockZ/2.6);
        if(strength<CLAIM) return null;
        return ridge(p.face(),p.u(),p.v())>=RIDGE_BAR?Cover.RIDGE:Cover.CORRIDOR;
    }

    // ---------------------------------------------------------------- the biome
    /** Whether the quart at block (x, y, z) is a yardang field's surface: dry land off channels and wetlands, from a
     *  little under the ground to the air over the tallest ridge, where the mask is strong enough to claim. */
    public boolean claims(int x,int y,int z) {
        // The field is zero outside its coarse mask. Reject the entire vertical
        // column there before a biome lookup can start fine erosion.
        if(fields.isEmpty()||!nearCell(grid.cellAt(x,z))) return false;
        var s=model.column(x,z);
        if(y<s.height()-8||y>s.height()+HEIGHT+12) return false;
        if(Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return false;
        if(s.sediment()==Sediment.EVAPORITE) return false;
        return strength(x,z)>=CLAIM;
    }
}
