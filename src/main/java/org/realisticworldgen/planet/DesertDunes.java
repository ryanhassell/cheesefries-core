package org.realisticworldgen.planet;

import java.util.Locale;

/** R385 (removed) and what replaces it: DUNES INSIDE REAL DESERT COUNTRY, and nowhere else.
 *
 *  The sand sea this class replaces was a planet-scale body: sand gathered from every fluvial source and every beach,
 *  walked downwind for forty kilometres, filled to a datum of its own and stood star dunes a hundred and sixty blocks
 *  tall on it. It went wherever the transport put it, laid its own biome over whatever was under it, and reached the
 *  user on 2026-09-22 as "a giant glob of sand in the middle of a forest". Two things were wrong with it and only one
 *  of them was the size: a landform that decides its own ground independently of the biome field will disagree with the
 *  biome field, and the ground a player stands on is the one that wins the argument.
 *
 *  So this is built the other way round. The dunes are a property OF THE DESERT, read from the two coordinates the
 *  desert biome is itself chosen by ({@link Ecoregions#aridity} and {@link Ecoregions#thermal}), inside a margin of
 *  those coordinates' own cuts, and a column that carries a dune is claimed as desert by the biome source
 *  ({@code PlanetBiomeSource}) so the two can never differ. No sand is laid anywhere the model does not already call
 *  desert, and no dune stands taller than {@link #HEIGHT_LINEAR} blocks.
 *
 *  <ol>
 *  <li>THE COUNTRY. Per coarse cell: dry enough that {@link Ecoregions#position} would call the column desert with
 *      {@link #POSITION_MARGIN} to spare, warm enough that {@link Ecoregions#band} would call it warm or hot with
 *      {@link #BAND_MARGIN} to spare, unfrozen, over the shore's berm, off every evaporite pan (a salt flat's ground is
 *      the salt flat's), two cells clear of every traced channel and lake, and on a PLAIN read against this planet's own
 *      relief -- blown sand does not lie on a hillside. Multiplied, never added, and blurred once so no field edge is a
 *      cell wall.</li>
 *  <li>THE SAND COVER. Only about a fifth of the Sahara is sand; the rest is reg and hamada. So a second, regional
 *      field decides which parts of a desert have a dune field on them and which are the bare stony floor between,
 *      which is what keeps this from paving every desert on the planet with the uniform sheet the biome skill's first
 *      failure mode names.</li>
 *  <li>THE FORM is {@link Winds}'s, on the fixed axes every aeolian landform in this model is built on, with the same
 *      asymmetry the gypsum dunes are built with: a crest line that bows, a long windward stoss slope, and a short lee
 *      slip face found by asking whether one step DOWNWIND goes towards the crest or away from it. Where the wind blows
 *      out of one quarter the crests run ACROSS it (transverse and barchanoid); where it is bimodal they run ALONG it
 *      (linear seifs); where it comes from all round over a year the two are blended, which is a field of mounds.</li>
 *  </ol>
 *
 *  THE SIZE IS THE REQUIREMENT. Sand holds at about 33 degrees, so a dune's spacing and its height are one decision:
 *  {@link #SPACING} is set to {@link #HEIGHT}'s own multiple of it, the ratio the gypsum dunes were measured at, so the
 *  lee faces stand at repose instead of as a wall of slabs. */
public final class DesertDunes {
    /** Sand's angle of repose, and the long windward slope of a dune's back. Kept because the oasis and the footfalls
     *  both read them. */
    public static final double REPOSE=Math.toRadians(33),TAN_REPOSE=Math.tan(REPOSE);
    public static final double STOSS=Math.toRadians(11),TAN_STOSS=Math.tan(STOSS);

    /** {@link Ecoregions#aridity} under which the country is desert, and over which it is not. The desert/scrub cut is
     *  {@code Ecoregions.positionEdge(0)}; these stand {@link #POSITION_MARGIN} inside it, because the column's own
     *  habitability carries a slope aspect, a margin fringe and a burn mosaic that the cell's aridity does not, and
     *  those three can move a column up to about five hundredths the wrong way. A dune standing on the wrong side of
     *  that is the sand in the forest all over again. */
    public static final double POSITION_MARGIN=.02;
    public static final double DESERT_FULL=Ecoregions.positionEdge(0)-POSITION_MARGIN-.05;
    public static final double DESERT_GONE=Ecoregions.positionEdge(0)-POSITION_MARGIN;
    /** {@link Ecoregions#thermal} over which the country is in the warm or hot band. Same reasoning, same margin: a cold
     *  desert's biome is a plains, and a dune field in a plains is the same complaint in a different colour. */
    public static final double BAND_MARGIN=.03;
    public static final double WARM_GONE=Ecoregions.bandEdge(2)+BAND_MARGIN;
    public static final double WARM_FULL=WARM_GONE+.09;
    /** Local relief, as a share of the planet's mean over land, at which ground stops holding blown sand and at which it
     *  holds none. The gypsum dunes' own numbers: sand lies on a plain. */
    static final double FLAT_FROM=.55,FLAT_GONE=1.20;
    /** THE GRADE, in rise per block, at which the ground stops holding sand and at which it holds none. An ABSOLUTE
     *  number and not a planet-relative one, and both are needed: relief against the planet's own mean says whether this
     *  is rough COUNTRY, and it answered "flat enough" for a hillside on SMALL that climbs 130 blocks in 620 -- because a
     *  16 km planet has all its relief in a sixteenth of the room and its mean is correspondingly steep. What a grain of
     *  sand answers to is the actual slope under it, which is the same number on every preset. The bar is a dune's own
     *  windward slope: past that the sand is running downhill rather than piling, and what the first renders showed there
     *  was a one-block skin of dust drawn as a zigzag over a hillside, which is R168's lattice however honestly caused. */
    static final double GRADE_FROM=.035,GRADE_GONE=TAN_STOSS;
    /** Cells of clearance a traced channel or a lake keeps round itself, at least, and in metres. */
    static final double CHANNEL_METRES=150;
    /** Wavelengths, IN BLOCKS, of the two fields that decide which parts of a desert are sand and which are bare reg,
     *  and the cut and band the cover fades in over. About a fifth to a third of the desert ends up with dunes on it,
     *  which is the share the Sahara carries.
     *
     *  In blocks because that is what {@link RegionalTerrain#field} takes, and the first version divided the planet's
     *  side by them first -- which turned a 2,600-block field into a fifty-block one. Thresholded, a fifty-block value
     *  noise leaves its own LATTICE CELLS behind as the shape of the bare ground, and LARGE's plan of the aeolian layer
     *  alone came out as a sheet of sand with rounded rectangles punched in it, each about one cell across and each with
     *  two sides on the world's own axes. Blurring the country field three times over and warping the crest field's own
     *  coordinates each moved them by nothing at all, because neither was where they came from. */
    static final double COVER_LONG=2600,COVER_SHORT=780;
    static final double COVER_FROM=.0,COVER_BAND=.45;
    /** How far the country field's lookup is warped, and at what wavelengths, AS SHARES OF A COARSE CELL.
     *
     *  Two things go wrong without this and both are R168's. The field is interpolated bilinearly, which is continuous
     *  but KINKED at every cell edge, and a kink in the amplitude of a relief term draws a straight line in the
     *  hillshade: the first MEDIUM oblique had one running the whole height of the picture. And a cell the gate refuses
     *  among cells it allows comes through that interpolation as a ROUNDED RECTANGLE aligned to the grid -- LARGE's plan
     *  of the aeolian layer alone was a sheet of sand with half a dozen such holes punched in it, each about a cell
     *  across, each with two straight sides.
     *
     *  In SHARES OF A CELL and not in blocks, because that is the thing being hidden: 42 blocks against LARGE's
     *  170-metre cells moved the grid by a third of itself and left every rectangle legible. */
    static final double WARP=.55,WARP_LONG=2.2,WARP_SHORT=.7;
    /** How the field is read as an amplitude: a power under one, so a dune field grows quickly at its edge and is at
     *  full height over most of its area instead of being a dome. */
    static final double AMPLITUDE_POWER=.5;

    /** Tallest a dune of each kind gets, in blocks. METRES, not hundreds of blocks: a player reads a dune at this size
     *  and a landform at the old one. A transverse ridge in the Grand Erg Oriental stands ten to twenty metres and a
     *  seif twenty to thirty; these are at the low end of that because the ground they stand on is a Minecraft desert
     *  a few hundred blocks across, not a sand sea a hundred kilometres across. */
    public static final double HEIGHT=11,HEIGHT_LINEAR=14,HEIGHT_SWIRL=8;
    /** The spacing of the crest field in blocks, at {@link #HEIGHT}. Set from the height and not chosen: a dune needs
     *  {@code 1/tan(stoss)+1/tan(repose)} of its own height of room to stand its two slopes in, and the gypsum dunes'
     *  measured ratio of spacing to height (150 to 17) is what this keeps. Half as much again for a seif, which lies
     *  further apart than a transverse ridge does. */
    public static final double SPACING=HEIGHT*150/17.0,SPACING_LINEAR=SPACING*1.6;
    /** How far a crest stays coherent along its own run, how much of the crest field's range a dune body takes, and the
     *  share of that width the steep lee face gets. The gypsum dunes' numbers, scaled with the spacing. */
    static final double CREST=SPACING*2,SPACING_FINE=.42,FINE_SHARE=.5,BODY=.38,SLIP=.75,SHARPNESS=1.9;
    /** How far the crest line bows along the wind, in blocks, and over what length of crest: what makes a transverse
     *  train barchanoid -- a row of crescents joined end to end -- rather than a ruled line (R168). */
    static final double BOW=32,BOW_LENGTH=190;
    /** How far the crest field's own coordinates are warped, as shares of the dune spacing, and over what wavelength. */
    static final double TWIST=.33,TWIST_LONG=.75;
    /** Roughness on the sand, in metres, and the two wavelengths it is laid at: without it the integer contours of a
     *  smooth surface are clean curves up every flank.
     *
     *  TWO wavelengths, and the shorter one small. One octave at fourteen blocks and seven tenths of a metre drew
     *  CORDUROY down the flank of MEDIUM's tallest dune -- ten evenly spaced parallel ridges, the repeated motif R168
     *  names -- because a single wavelength seen along a slope is a grating. A long octave that wanders and a short one
     *  too shallow to cast a line is roughness instead. */
    static final double RIPPLE=.5,RIPPLE_LONG=58,RIPPLE_FINE=.30,RIPPLE_FINE_LONG=17;
    /** How much the dune height varies from one part of a field to the next, and over what wavelength. */
    static final double VARIETY_FLOOR=.60,VARIETY=900;
    /** Field strength under which a column carries no sand worth laying. */
    public static final double FLOOR=.02;
    /** Metres of sand on a column at which the biome source claims it desert, and the blocks over and under the ground
     *  that claim covers.
     *
     *  EXACTLY {@code Surfaces.SAND_MIN}, and that equality is the point rather than a coincidence: the surface pass lays
     *  SAND on a column at half a metre, so half a metre is the depth at which a player standing there is standing on
     *  sand, and the biome must say desert at the same instant the ground becomes sand. A higher bar here would leave a
     *  band of columns whose ground is sand and whose biome is whatever the climate table said -- which is the complaint
     *  this branch exists to answer, in miniature. (Written out rather than imported: this package does not compile
     *  against the fabric one. {@code SurfacesTests} holds the two together.) */
    public static final double BIOME_SAND=.5;
    public static final int CLAIM_UNDER=8,CLAIM_OVER=16;
    private static final long SALT=0x0D5_11E5L;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell: how much dune country this cell is, 0..1. Zero over most of the planet. */
    private final float[] field;
    /** Per cell: whether this cell or any neighbour holds any field at all, so the sampler pays one array read off it. */
    private final boolean[] near;
    private final String census;

    public static DesertDunes of(PlanetModel model) {return model.dunes();}

    DesertDunes(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        int count=grid.count,sea=config.seaLevel();double cw=config.cellWidth();
        var eco=model.ecoregions();
        // Cells to the nearest traced channel or lake, so a dune field never buries the drainage beside it.
        int clear=(int)Math.max(2,Math.ceil(CHANNEL_METRES/cw));
        int[] channel=new int[count];java.util.Arrays.fill(channel,clear+1);
        {
            int[] queue=new int[count];int head=0,tail=0;
            for(int i=0;i<count;i++) if(model.rivers.contains(i)||model.lakes.lake(i)>=0) {channel[i]=0;queue[tail++]=i;}
            while(head<tail) {
                int at=queue[head++];
                if(channel[at]>=clear) continue;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(channel[to]<=channel[at]+1) continue;
                    channel[to]=channel[at]+1;queue[tail++]=to;
                }
            }
        }
        float[] raw=new float[count];
        int[] stage=new int[4];// land, desert country, unfrozen plain, off every channel and pan
        for(int i=0;i<count;i++) {
            double h=model.height(i);
            if(h<=sea+Shores.BERM+2) continue;
            stage[0]++;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            double dry=1-Noise.smooth(Noise.clamp((eco.aridity(face,u,v,model.moisture(i),model.continental(i))-DESERT_FULL)
                    /(DESERT_GONE-DESERT_FULL),0,1));
            if(dry<=0) continue;
            double warm=Noise.smooth(Noise.clamp((eco.thermal(face,u,v,h)-WARM_GONE)/(WARM_FULL-WARM_GONE),0,1));
            if(warm<=0) continue;
            stage[1]++;
            double unfrozen=Noise.smooth(Noise.clamp((model.temperature(i)-SubBiomes.SALT_FROST)/Yardangs.FROST_BAND,0,1));
            double gentle=1-Noise.smooth(Noise.clamp((model.relief(i)/Math.max(1e-6,model.typicalRelief)-FLAT_FROM)
                    /(FLAT_GONE-FLAT_FROM),0,1));
            gentle*=1-Noise.smooth(Noise.clamp((grade(model,i)-GRADE_FROM)/(GRADE_GONE-GRADE_FROM),0,1));
            if(unfrozen*gentle<=0) continue;
            stage[2]++;
            if(channel[i]<clear) continue;
            if(model.sediment(i)==Sediment.EVAPORITE.ordinal()) continue;
            stage[3]++;
            raw[i]=(float)(dry*warm*unfrozen*gentle);
        }
        // THREE blurs over the ring, not one. The country clauses are per cell and each of them is a hard yes or no --
        // a cell is off a channel or it is not -- so one refused cell among allowed ones survives a single blur as a
        // hole, and a hole in a bilinearly interpolated field is a rounded rectangle on the grid's own axes, which is
        // what LARGE's plan of the aeolian layer alone was full of. Three passes spread a single cell's answer over its
        // neighbourhood, so what is left is a gradient and never a stamp. The sand cover below is a block-scale field
        // and is what actually draws the edge of a dune field.
        float[] blurred=raw;
        for(int pass=0;pass<3;pass++) {
            float[] next=new float[count];
            for(int i=0;i<count;i++) {
                double sum=0,weight=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    double w=dx==0&&dz==0?4:dx==0||dz==0?2:1;
                    sum+=w*blurred[grid.neighbor(i,dx,dz)];weight+=w;
                }
                next[i]=(float)(sum/weight);
            }
            blurred=next;
        }
        field=blurred;
        near=new boolean[count];
        for(int i=0;i<count;i++) if(field[i]>0) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) near[grid.neighbor(i,dx,dz)]=true;
        int cells=0;double total=0;for(float f:field) if(f>FLOOR) {cells++;total+=f;}
        census=String.format(Locale.ROOT,"dune country on %d cells (%.3f%% of the planet's cells, %.2f km2 weighted) from "
                        +"%d land cells, %d in the desert's own climate, %d unfrozen and flat, %d off every channel and pan",
                cells,100.0*cells/count,total*cw*cw/1e6,stage[0],stage[1],stage[2],stage[3]);
    }

    /** The coarse ground's own grade at a cell, in rise per block: the steeper of the two axes over the cell's neighbours. */
    static double grade(PlanetModel model,int cell) {
        var grid=model.grid;double w=2*model.config.cellWidth();
        double dx=(model.height(grid.neighbor(cell,1,0))-model.height(grid.neighbor(cell,-1,0)))/w;
        double dz=(model.height(grid.neighbor(cell,0,1))-model.height(grid.neighbor(cell,0,-1)))/w;
        return Math.hypot(dx,dz);
    }

    public String census() {return census;}
    /** Whether any column in a cell can carry a dune: the sampler's one array read. */
    public boolean nearCell(int cell) {return near[cell];}
    /** How much dune country a coarse cell is, 0..1. */
    public float cellField(int cell) {return field[cell];}

    // ================================================================== the field at a column
    /** How much dune country a column stands in, 0..1: the cell field interpolated, times the sand cover that decides
     *  which parts of a desert have dunes on them and which are the bare floor between. */
    public double strength(int face,double u,double v) {
        double country=country(face,u,v);
        if(country<=FLOOR) return 0;
        return country*cover(face,u,v);
    }
    /** How much desert country a column stands in, 0..1: the cell field read at a point warped by up to {@link #WARP} cells, before the
     *  sand cover decides which of it carries dunes. The stony desert reads this and the cover's complement: the bare floor between. */
    public double country(int face,double u,double v) {
        var fr=Winds.frame(config,face,u,v);
        double cw=config.cellWidth(),warp=WARP*cw,wLong=WARP_LONG*cw,wShort=WARP_SHORT*cw;
        double wx=warp*(Noise.value(seed^SALT^0x51L,fr[0]/wLong,fr[1]/wLong,fr[2]/wLong)
                +.4*Noise.value(seed^SALT^0x53L,fr[0]/wShort,fr[1]/wShort,fr[2]/wShort));
        double wz=warp*(Noise.value(seed^SALT^0x57L,fr[0]/wLong+31,fr[1]/wLong,fr[2]/wLong+17)
                +.4*Noise.value(seed^SALT^0x59L,fr[0]/wShort+11,fr[1]/wShort,fr[2]/wShort+7));
        double half=config.side()*.5;
        return grid.interpolate(field,face,shift(u+wx/half),shift(v+wz/half));
    }
    /** The sand cover, 0..1: which parts of a desert are dune fields and which are the bare stony floor between them (a field of
     *  its own, at {@link #COVER_LONG} and {@link #COVER_SHORT} blocks). */
    public double cover(int face,double u,double v) {
        double n=RegionalTerrain.field(seed^SALT,config,face,u,v,COVER_LONG)
                +.45*RegionalTerrain.field(seed^SALT^0x13L,config,face,u,v,COVER_SHORT);
        return Noise.smooth(Noise.clamp((n-COVER_FROM)/COVER_BAND,0,1));
    }
    public double strength(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return strength(p.face(),p.u(),p.v());
    }
    /** A warped face coordinate brought back into range: WRAPPED, so the warp does not draw a seam along the world's own
     *  edge where a clamp would hold the same cell for the width of the warp. On a cube the face's own edge is where the
     *  next face begins and a wrap is as good an answer as any at the fifty-odd blocks this moves. */
    private double shift(double t) {
        double w=(t+1)%2;
        return (w<0?w+2:w)-1;
    }

    // ================================================================== the dunes
    /** Metres of blown sand standing on the ground at face coordinates: zero outside every dune field, and never more
     *  than an oasis leaves room for. */
    public double sand(int face,double u,double v) {
        double s=strength(face,u,v);
        if(s<=FLOOR) return 0;
        double amplitude=Math.pow(s,AMPLITUDE_POWER);
        double regime=Winds.regime(model,face,u,v);
        double lin=1-Noise.smooth(Noise.clamp((regime-(Winds.STEADY_LOW-Winds.STEADY_FADE))/(2*Winds.STEADY_FADE),0,1));
        double swirl=Noise.smooth(Noise.clamp((regime-(Winds.STEADY_HIGH-Winds.STEADY_FADE))/(2*Winds.STEADY_FADE),0,1));
        double one=Math.max(0,1-lin-swirl);
        // ONE set of crests, whose BEARING turns with the regime: across the wind under a steady one, along it under a
        // bimodal one, and half way between where it swings. Two sets summed was the first attempt and it drew a LATTICE
        // -- wherever both weights were near a half the crossing ridges made a field of rounded rectangles, the repeated
        // motif R168 names outright. A real dune field has one grain at a time, and this is how it gets one.
        double turn=(lin+.5*swirl)*Math.PI/2;
        double height=one*HEIGHT+lin*HEIGHT_LINEAR+swirl*HEIGHT_SWIRL;
        double spacing=SPACING+(SPACING_LINEAR-SPACING)*(lin+.5*swirl);
        double variety=VARIETY_FLOOR+(1-VARIETY_FLOOR)*.5*(1+RegionalTerrain.field(seed^SALT^0x21L,config,face,u,v,VARIETY));
        double deep=height*form(face,u,v,turn,spacing)*amplitude*variety;
        if(deep<=0) return 0;
        var fr=Winds.frame(config,face,u,v);
        double ripple=RIPPLE*Noise.value(seed^SALT^0x41L,fr[0]/RIPPLE_LONG,fr[1]/RIPPLE_LONG,fr[2]/RIPPLE_LONG)
                +RIPPLE_FINE*Noise.value(seed^SALT^0x43L,fr[0]/RIPPLE_FINE_LONG,fr[1]/RIPPLE_FINE_LONG,fr[2]/RIPPLE_FINE_LONG);
        return Math.max(0,deep+ripple*Noise.smooth(Noise.clamp(deep/1.5,0,1)));
    }
    public double sand(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return sand(p.face(),p.u(),p.v());
    }

    /** The dune form at face coordinates, 0 to about 1, before the amplitude. {@code turn} is how far the crest lines are
     *  turned off the across-wind bearing: zero for a transverse and barchanoid train, a right angle for a seif. */
    double form(int face,double u,double v,double turn,double spacing) {
        double heading=Winds.heading(model,face,u,v);
        double[] fr=Winds.frame(config,face,u,v);
        double fade=Winds.seamFade(config,fr[0],fr[2]);
        if(fade<=0) return 0;
        double[] crestWay=Winds.direction(config,face,u,v,heading+Math.PI/2-turn,false);
        double[] wind=Winds.direction(config,face,u,v,heading,false);
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        double total=0,sum=0;
        for(double[][] axis:Winds.axesOf(config)) {
            double[] a=axis[0];
            double tx=a[0],ty=a[1],tz=a[2];
            if(cube) {double dot=tx*fr[3]+ty*fr[4]+tz*fr[5];tx-=dot*fr[3];ty-=dot*fr[4];tz-=dot*fr[5];}
            double t2=tx*tx+ty*ty+tz*tz;
            if(t2<.05) continue;
            double along=crestWay[0]*tx+crestWay[1]*ty+crestWay[2]*tz;
            double w=t2*Math.pow(along*along/t2,Winds.ALIGN);
            total+=w;
            if(w<1e-3) continue;
            double[] b=axis[1],c=axis[2];
            double pa=fr[0]*a[0]+fr[1]*a[1]+fr[2]*a[2];
            double pb=fr[0]*b[0]+fr[1]*b[1]+fr[2]*b[2],pc=fr[0]*c[0]+fr[1]*c[1]+fr[2]*c[2];
            double windB=wind[0]*b[0]+wind[1]*b[1]+wind[2]*b[2];
            double windC=wind[0]*c[0]+wind[1]*c[1]+wind[2]*c[2];
            long salt=seed^SALT^(long)(a[0]*1000)*31^(long)(a[2]*1000)*17^(long)(a[1]*1000)*7;
            sum+=w*crest(salt,pa,pb,pc,windB,windC,spacing);
        }
        return total>0?fade*sum/total:0;
    }
    /** One axis's dunes: sinuous crests running along the axis, each with a long stoss slope facing the wind and a short
     *  slip face behind it. The asymmetry falls out of one measurement -- taking a step DOWNWIND and asking whether it
     *  goes towards the crest or away from it -- so the lee always faces downwind and the whole field reads as one wind. */
    private static double crest(long salt,double pa,double pb,double pc,double windB,double windC,double spacing) {
        double bow=BOW*Noise.value(salt^0x71L,pa/BOW_LENGTH,pc/BOW_LENGTH,0);
        // THE TWIST. The crest field is value noise, and value noise thresholded -- which is what {@code 1-|n|/width}
        // does at the toe of a dune -- leaves its own LATTICE CELLS behind as the shape of the gaps: LARGE's plan of
        // the aeolian layer alone came out as a sheet of sand with rounded rectangles punched in it, each about one
        // lattice cell across and each with two sides on the world's axes, which is R168's machine-made edge exactly.
        // Neither blurring the country field nor warping its lookup moved them by a pixel, because they were never the
        // country field's. Both of the crest field's own coordinates are warped here instead, by a third of the dune
        // spacing, so no gap in it can be a cell of it. Read ONCE and used for the downwind step as well, so the step
        // still measures the field and not the warp.
        double tl=spacing*TWIST_LONG;
        double twist=spacing*TWIST*Noise.value(salt^0x91L,pb/tl,pc/tl,pa/tl);
        double sway=spacing*TWIST*Noise.value(salt^0x93L,pb/tl+13,pc/tl,pa/tl+7);
        pa+=twist;pb+=sway;
        double n=field(salt,pb+bow,pc,pa,spacing);
        double step=6;
        double ahead=field(salt,pb+windB*step+bow,pc+windC*step,pa,spacing);
        boolean stoss=Math.abs(ahead)<Math.abs(n);
        double width=BODY*(stoss?1:SLIP);
        double body=Math.max(0,1-Math.abs(n)/width);
        // A power, never a smoothstep: a smoothstep has zero slope at both ends, which puts a plateau on every crest and
        // every toe, and rounded to whole blocks those plateaux are a staircase of terraces up the flank.
        return Math.pow(body,SHARPNESS);
    }
    /** Two octaves of the crest field: the dune train, and a finer one across it that makes one gap wider than the next
     *  and breaks a long crest into two shorter ones. */
    private static double field(long salt,double pb,double pc,double pa,double spacing) {
        double coherence=spacing*(CREST/SPACING);
        return Noise.value(salt,pb/spacing,pc/spacing,pa/coherence)
                +FINE_SHARE*Noise.value(salt^0x37L,pb/(spacing*SPACING_FINE),pc/(spacing*SPACING_FINE),pa/(coherence*.6));
    }

    // ================================================================== what the sampler and the oasis ask
    /** THE GROUND WITH THE DUNES ON IT: the sampler's last additive term, laid on the finished ground. Raise-only, and
     *  held under whatever room an oasis leaves, so the ground falls to an oasis's water as a hollow does and no dune
     *  stands round it as a rampart. */
    public double surface(int face,double u,double v,double ground) {
        double sand=sand(face,u,v);
        if(sand<=0) return ground;
        double room=model.oases().clearance(face,u,v);
        if(room<sand) sand=Math.max(0,room);
        return sand<=0?ground:ground+sand;
    }
    /** The ground under the dunes at face coordinates: the sampler's own height with the aeolian layer left out, which
     *  is what an oasis reads its pond's level off. */
    public double ground(int face,double u,double v) {return model.sampleWithoutSand(face,u,v).height();}

    /** Whether a block column carries enough dune sand for the biome source to name it desert. */
    public boolean duned(int blockX,int blockZ) {return model.column(blockX,blockZ).sand()>=BIOME_SAND;}
    /** The biome's claim at a block: a column the wind has piled sand on is desert, whatever the climate table would
     *  otherwise have said about it, from {@link #CLAIM_UNDER} blocks under the ground to {@link #CLAIM_OVER} over it.
     *
     *  This is the whole answer to "they also do not set a biome??". The old model laid its sand and left the biome to
     *  a separate rule that could and did disagree with it; here the ground and the biome are the same statement. The
     *  gate the sand itself is laid behind already keeps it inside the desert's own climate, so this claim can only
     *  ever fire on ground the model was about to call desert anyway -- it removes the last few columns of daylight
     *  between the two, at the desert's own ragged edge. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        if(!near[grid.cellAt(blockX,blockZ)]) return false;
        var s=model.column(blockX,blockZ);
        if(s.sand()<BIOME_SAND) return false;
        return blockY>=s.height()-CLAIM_UNDER&&blockY<=s.height()+CLAIM_OVER;
    }
}
