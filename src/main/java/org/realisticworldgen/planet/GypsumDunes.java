package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** R272. White gypsum dunes: White Sands, New Mexico. Brilliant white dunes of gypsum sand blown off the floor of a
 *  dried evaporite basin, cool rather than hot underfoot, with interdune flats of damp crusted gypsum, plants standing
 *  on pedestals of sand their roots have held together, and the whole field marching DOWNWIND of the playa that feeds it.
 *
 *  A DUNE FIELD IS NOT A CLIMATE, IT IS A PLUME. Quartz sand is everywhere, so R170's dune seas are gated on climate
 *  and supply and can stand anywhere dry. Gypsum is not: it is soluble, it survives no journey, and every gypsum dune
 *  field on Earth lies immediately downwind of the one evaporite pan that is still making it. So this is sited from the
 *  SOURCE outward and never by a field over a region:
 *
 *  <ol>
 *  <li>THE PLAYA. Connected runs of the model's own arid closed-basin floor -- the evaporite sediment class, warm
 *      enough not to freeze and dry enough to take its water back, which is the salt flat's own gate
 *      ({@link SubBiomes#aridBasin}) read on the coarse cells. Each run past {@link #PLAYA_MIN} square kilometres is a
 *      source; a puddle makes no dune field.</li>
 *  <li>THE WIND. {@link Winds#heading} at the source, and {@link Winds#steadiness} past {@link #STEADY_LOW}: a wind
 *      that blows from everywhere over a year piles its gypsum straight back onto the pan it came from.</li>
 *  <li>THE HEAD. From the source's middle the walk goes DOWNWIND across the pan until it runs off the evaporite. That
 *      edge is where the field begins, which is why a player standing on the playa and looking downwind is looking
 *      along the dunes and why looking upwind from the dunes finds the pan.</li>
 *  <li>THE PLUME. A lobe downwind of the head, as long and as wide as the source is big ({@link #LENGTH_PER_RADIUS}),
 *      narrow at the head and spreading as it goes, with the dunes small where the sand first lands, tallest in the
 *      middle of the run and dying out at the far end as the supply gives out. Cells that cannot hold sand -- under
 *      water, in a lake, on steep ground, under the sea -- take none, so a field stops at a range instead of climbing it.</li>
 *  </ol>
 *  Nothing anywhere else can produce one: outside every plume the per-cell field is zero and the sampler pays one
 *  array lookup.
 *
 *  THE DUNES THEMSELVES run ACROSS the wind, as a transverse and barchanoid field does under a wind out of one quarter,
 *  built on {@link Winds}'s fixed axes weighted towards the across-wind direction so the crests take their bearing from
 *  the wind rather than from an axis of the world. The profile is asymmetric by construction rather than by decoration:
 *  the side of a crest a step downwind moves TOWARDS is the long gentle stoss slope, and the side it moves away from is
 *  the short steep slip face, so the lee always faces downwind and the whole field reads as one wind.
 *
 *  THE MATERIAL is {@code realistic_worldgen:gypsum_sand}, and it is a different block from quartz sand on purpose
 *  (R272 asks for it and R225 allows it): gypsum is calcium sulfate, it is whiter than the whitest quartz sand the
 *  provenance model can make, and it does not heat in the sun. The interdune flats are R249's gypsum, the damp crust
 *  the water table holds hard, which is a block the mod already has and which R225 says to reuse. */
public final class GypsumDunes {
    /** Least area of a source playa, in square kilometres, before it can feed a dune field. */
    public static final double PLAYA_MIN=.018;
    /** Steadiness the wind must reach over the source. */
    public static final double STEADY_LOW=.2,STEADY_FULL=.55;
    /** The plume's length and width as multiples of the source playa's own radius, and the bounds on each in blocks. */
    public static final double LENGTH_PER_RADIUS=3.4,WIDTH_PER_RADIUS=1.7;
    public static final double LENGTH_MIN=180,LENGTH_MAX=1500,WIDTH_MIN=120,WIDTH_MAX=900;
    /** How far downwind the walk will go looking for the pan's edge, in source radii, before it gives up. */
    static final double HEAD_SEARCH=2.5;
    /** The share of the run at which the dunes are fully grown, and the share past which the supply gives out. */
    static final double GROW=.14,FADE_FROM=.52;
    /** The plume's half width as a share of its full width at the head, and how quickly it opens out. */
    static final double MOUTH=.30,OPEN=.35;
    /** Relief, as a multiple of the planet's mean relief over land, at which ground stops holding a dune field. Blown
     *  sand lies on a plain: at .7 and 1.6 the first MEDIUM field climbed a whole hillside as a one-block sheet. */
    static final double FLAT_FROM=.65,FLAT_GONE=1.3;
    /** The ecoregion's own climate reading ({@link Ecoregions#aridity}) past which the country downwind of a pan is
     *  grassland rather than desert. Blown gypsum does reach a little way into vegetated ground, so this fades rather
     *  than cuts, but a white dune field marching across a meadow would be a statement about the wind that is not true. */
    static final double DESERT_FULL=.20,DESERT_GONE=.42;
    /** Of the 63 lattice points over a lobe, how many must stand on ground that can hold sand. */
    static final int GROUND_MIN=7;
    /** The mask's edge and the wider band the sand itself comes in over. */
    static final double EDGE=.22,EDGE_BAND=.30,REACH_FROM=.06,REACH_BAND=.55;
    /** Field strength at which the biome claims, and the metres of sand a column needs for it. */
    public static final double CLAIM=.35,CLAIM_SAND=1.2;
    /** The most the mask is warped, in blocks. */
    static final double WARP_MOST=150;

    /** Dune wavelengths in blocks: the spacing along the wind, how far a crest stays coherent across it, how much of
     *  the noise's range a dune body takes, and the share of that width the steep lee face gets.
     *
     *  A SECOND octave at {@link #SPACING_FINE} of the spacing, and a BOW that pushes the crest line back and forth
     *  along the wind as it runs across it. Both are here because of what the first renders showed: one octave and a
     *  260-block coherence drew a field of dead-straight, evenly spaced lines the whole width of a hillside -- the
     *  corduroy R168 names outright. The bow is what makes a transverse dune field BARCHANOID, which is what a real
     *  one is: a train of crescents joined end to end, each bulging downwind, not a ruled line. */
    static final double SPACING=150,SPACING_FINE=.42,FINE_SHARE=.5,CREST=300,BODY=.38,SLIP=.75;
    /** How far the crest line bows along the wind, in blocks, and over what length of crest it bows. */
    static final double BOW=44,BOW_LENGTH=230;
    /** Tallest a dune gets, in metres, and the slow field that varies it across a plume.
     *
     *  The height and the SPACING are one decision, not two, and the first pass got it wrong: 22 m of dune every 48 m
     *  cannot stand, because the lee face has nowhere to fall. Sand holds at about 34 degrees, so a 17 m dune needs
     *  25 m of slip face behind it and the crests have to be far enough apart to leave room for one; on the first LARGE
     *  eye view the faces came out near vertical and read as a wall of detached slabs. White Sands' own transverse
     *  dunes stand 10 to 15 m and lie 150 to 300 m apart, which is what these do now. */
    public static final double HEIGHT=17;
    static final double VARIETY=620,VARIETY_FLOOR=.55;
    /** How sharply the dune body is drawn in towards its crest. High, deliberately: a low exponent spreads a few metres
     *  of sand evenly over the whole plume, and a few metres of sand spread evenly is not a dune field -- rounded to
     *  whole blocks it draws the CONTOURS of that sheet, which came out of the first renders as a flight of identical
     *  one-block terraces running the width of the view. Sand concentrated on the crests leaves real flats between them. */
    static final double SHARPNESS=1.9;
    /** Roughness on the sand surface, in metres, and the wavelength it is laid at, in blocks. A dune surface slumps
     *  and ripples, and without this the integer contours of a smooth surface are clean curves -- the same trap the
     *  sediment cover met, and the same half-block answer to it.
     *
     *  ONE wavelength, and not a short one. A second octave at two and a half blocks was tried, and half a metre of
     *  roughness at that wavelength does not roughen a contour, it makes neighbouring columns alternate between one
     *  block and the next: on a LARGE oblique the whole field came out as a lattice of identical one-block pins
     *  stretching to the horizon. The wavelength has to be long enough that a contour WANDERS across it rather than
     *  dissolving into a checker. */
    static final double RIPPLE=.8,RIPPLE_LONG=15;
    /** Metres of sand at which a column is a DUNE rather than an interdune flat. */
    public static final double DUNE_BAR=1.0;
    /** How much of the ordinary quartz dune sand survives inside a plume: a gypsum field is one material, and quartz
     *  ridges drawn through it would say the wind had two sources. */
    public static final double QUARTZ_SURVIVES=.1;
    /** The pedestals: how far apart their lattice cells are in blocks, the share of cells that hold one, and their
     *  height bounds. A pedestal is sand a plant's roots held while the wind took the rest away, so it stands where
     *  the field is thinning -- in the interdunes and towards the far end of the run -- and never on a dune crest. */
    public static final double PEDESTAL_CELL=29,PEDESTAL_SHARE=.07;
    public static final int PEDESTAL_MIN=1,PEDESTAL_MAX=3;
    private static final long SALT=0x9E75_0D5EL;

    /** One plume: the source playa it is fed by, where that playa's middle and its downwind edge are, the wind that
     *  carries the sand, and how far the field runs. Distances are in blocks, {@code bearing} in radians. */
    public record Field(int id,int face,double playaX,double playaZ,double playaArea,double playaRadius,
                        double headX,double headZ,double bearing,double steadiness,double length,double width,
                        int cells,double strength) {
        /** How far the field's head lies from the middle of the pan that feeds it. */
        public double sourceDistance() {return Math.hypot(headX-playaX,headZ-playaZ);}
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell, 0..1: whether the GROUND there can hold blown sand at all. Read from stored cell fields and
     *  interpolated at the column, because the plume's own shape is measured in blocks and the ground's is not. A
     *  plume is 200 to 1,500 blocks long and a coarse cell is up to two kilometres across, so a plume laid out on the
     *  cell grid was ONE CELL wide on LARGE whatever its length said, and its shape -- which is the whole of the
     *  requirement -- did not survive the grid. The lobe is evaluated in BLOCK space against the field list below;
     *  only the question the coarse grid can actually answer is asked of it. */
    private final float[] hold;
    /** Per cell, whether any plume reaches it, with a ring round each so the mask's edge comes in over the cells beside
     *  the lobe: the one lookup a column outside every plume pays. */
    private final java.util.BitSet touched;
    private List<Field> fields;
    private final String census;

    public static GypsumDunes of(PlanetModel model) {return model.gypsumDunes();}

    GypsumDunes(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        int sea=config.seaLevel();double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        hold=new float[grid.count];
        for(int i=0;i<grid.count;i++) hold[i]=(float)hold(model,i,sea);
        boolean[] playa=new boolean[grid.count];
        int playaCells=0;
        for(int i=0;i<grid.count;i++) {
            if(model.sediment(i)!=Sediment.EVAPORITE.ordinal()||model.height(i)<=sea+1) continue;
            if(model.temperature(i)<=SubBiomes.SALT_FROST||model.moisture(i)>=SubBiomes.ARID) continue;
            playa[i]=true;playaCells++;
        }
        int[] basin=new int[grid.count];Arrays.fill(basin,-1);int[] queue=new int[grid.count];
        var found=new ArrayList<Field>();
        int sources=0,tooSmall=0,unsteady=0,noGround=0;
        for(int i=0;i<grid.count;i++) {
            if(!playa[i]||basin[i]>=0) continue;
            int head=0,tail=0;queue[tail++]=i;basin[i]=i;int middle=i;double lowest=model.height(i);
            while(head<tail) {
                int at=queue[head++];
                // The pan's middle is its lowest cell: the last ground the water stood on, and the part of a pan that
                // is still bringing sulfate up to the surface.
                if(model.height(at)<lowest) {lowest=model.height(at);middle=at;}
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&playa[to]&&basin[to]<0) {basin[to]=i;queue[tail++]=to;}
                }
            }
            double area=tail*cellArea;
            if(area<PLAYA_MIN) {tooSmall++;continue;}
            sources++;
            double steady=Noise.smooth(Noise.clamp((Winds.steadinessAt(model,middle)-STEADY_LOW)/(STEADY_FULL-STEADY_LOW),0,1));
            if(steady<=0) {unsteady++;continue;}
            double bearing=Winds.headingAt(model,middle);
            double cos=Math.cos(bearing),sin=Math.sin(bearing);
            double radius=Math.sqrt(area*1e6/Math.PI);
            // The pan's downwind edge: step out from the middle a cell at a time until the ground stops being playa.
            int steps=(int)Math.ceil(HEAD_SEARCH*radius/cw)+1,edge=0;
            for(int k=1;k<=steps;k++) {
                int at=grid.neighbor(middle,(int)Math.round(cos*k),(int)Math.round(sin*k));
                if(!playa[at]||basin[at]!=i) break;
                edge=k;
            }
            // A pan whose lowest cell is already at its downwind margin has an edge of zero steps, and that is not a
            // reason to refuse it: the head is simply the first cell off the evaporite, which is the next one along.
            // Refusing it cost SMALL both of its two sources and so its whole biome.
            int headCell=grid.neighbor(middle,(int)Math.round(cos*(edge+1)),(int)Math.round(sin*(edge+1)));
            double length=Noise.clamp(LENGTH_PER_RADIUS*radius,LENGTH_MIN,LENGTH_MAX)*(.75+.5*Noise.unit(Noise.mix(seed^SALT^middle)));
            double width=Noise.clamp(WIDTH_PER_RADIUS*radius,WIDTH_MIN,WIDTH_MAX);
            // How much of the lobe lies on ground that can hold sand, sampled on a lattice over it, so a plume that runs
            // straight into a range or out to sea is dropped instead of being laid across water.
            double lengthCells=length/cw,widthCells=width/cw;
            int laid=0;
            for(int j=0;j<9;j++) for(int k=0;k<7;k++) {
                double share=(j+.5)/9,t=(k+.5)/7*2-1;
                double half=widthCells*.5*mouth(share);
                double along=share*lengthCells,across=t*half;
                int at=grid.neighbor(headCell,(int)Math.round(along*cos-across*sin),(int)Math.round(along*sin+across*cos));
                if(hold[at]>0) laid++;
            }
            if(laid<GROUND_MIN) {noGround++;continue;}
            double[] pm=grid.block(grid.face(middle),grid.x(middle),grid.z(middle));
            double[] ph=grid.block(grid.face(headCell),grid.x(headCell),grid.z(headCell));
            found.add(new Field(found.size(),grid.face(headCell),Math.floor(pm[0])+.5,Math.floor(pm[1])+.5,area,radius,
                    Math.floor(ph[0])+.5,Math.floor(ph[1])+.5,bearing,Winds.steadinessAt(model,middle),length,width,laid,
                    // The steadiness gated the plume into existence; it leans on how strong the field is rather than
                    // deciding it again, or a plume that only just qualified would be invisible on the ground.
                    .62+.38*steady));
        }
        // Everything sited, the reach is laid out and each plume is then asked the only question that matters: does it
        // put sand on the ground? A lobe whose mask never crosses its own bar lays none, and a field that exists in the
        // list and generates nothing is exactly what R202 was written about -- three of VERY_LARGE's fifteen and the
        // whole of WRAPPED's one were that, measured before this pass existed. They are dropped here, and the reach is
        // laid out again round the ones that are left.
        fields=List.copyOf(found);
        touched=new java.util.BitSet(grid.count);
        reach(fields,cw);
        var real=new ArrayList<Field>();
        for(var f:fields) if(lays(f)) real.add(new Field(real.size(),f.face(),f.playaX(),f.playaZ(),f.playaArea(),f.playaRadius(),
                f.headX(),f.headZ(),f.bearing(),f.steadiness(),f.length(),f.width(),f.cells(),f.strength()));
        int barren=fields.size()-real.size();
        fields=List.copyOf(real);
        touched.clear();
        reach(fields,cw);
        census=String.format(Locale.ROOT,"%d gypsum dune fields from %d evaporite basin cells in %d source playas; %d runs too small to feed one, "
                        +"%d under a wind too unsteady to carry it off the pan, %d whose plume found no ground to lie on, %d whose plume laid no sand",
                fields.size(),playaCells,sources,tooSmall,unsteady,noGround,barren);
    }

    /** The cells a set of plumes reaches, with a ring round each: the fast reject every column outside one pays. */
    private void reach(List<Field> of,double cw) {
        for(var f:of) {
            int cell=grid.cellAt(f.headX(),f.headZ());
            int ring=(int)Math.ceil((f.length()+f.width())/cw)+2;
            for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) touched.set(grid.neighbor(cell,dx,dz));
        }
    }
    /** Whether a plume actually puts sand on the ground anywhere down its run, on a lattice over its lobe. */
    private boolean lays(Field f) {
        double cos=Math.cos(f.bearing()),sin=Math.sin(f.bearing());
        for(int j=1;j<26;j++) for(int i=-7;i<=7;i++) {
            double s=j/26.0,half=f.width()*.5*mouth(s);
            double along=s*f.length(),across=i/7.0*half;
            double bx=f.headX()+along*cos-across*sin,bz=f.headZ()+along*sin+across*cos;
            // The same two tests the biome claim makes, not just the sand: a lobe whose mask never reaches the claim
            // bar lays sand nowhere the game will ever call a gypsum dune field.
            if(strength(bx,bz)>=CLAIM&&sand(bx,bz)>=CLAIM_SAND) return true;
        }
        return false;
    }
    /** How wide the plume is at a share {@code s} of its run, as a share of its full width: narrow where the sand
     *  first leaves the pan and spreading as it goes, then drawing in again as the last of it runs out. */
    static double mouth(double s) {
        return (MOUTH+(1-MOUTH)*Noise.smooth(Noise.clamp(s/OPEN,0,1)))*(1-.22*s);
    }
    /** How much sand the field carries at a share {@code s} of its run: coppice mounds where it lands, the tall dunes
     *  through the middle, and nothing at the far end, where the supply has given out. */
    static double run(double s) {
        return Noise.smooth(Noise.clamp(s/GROW,0,1))*(1-Noise.smooth(Noise.clamp((s-FADE_FROM)/(1-FADE_FROM),0,1)));
    }
    /** How much sand lies at a share {@code t} of the way out to the plume's edge: full through the middle, gone at
     *  the margin, so a field interfingers with the desert beside it instead of ending on a line. */
    static double flank(double t) {
        return 1-Noise.smooth(Noise.clamp((Math.abs(t)-.45)/.55,0,1));
    }
    /** Whether a cell can hold blown sand at all, 0 to 1: dry land above the sea on gentle ground, never a lake. */
    static double hold(PlanetModel model,int cell,int sea) {
        if(model.height(cell)<=sea+1||model.lakes.lake(cell)>=0) return 0;
        var grid=model.grid;var eco=model.ecoregions();
        double dry=Noise.smooth(Noise.clamp((DESERT_GONE-eco.aridity(grid.face(cell),grid.u(cell),grid.v(cell),
                model.moisture(cell),model.continental(cell)))/(DESERT_GONE-DESERT_FULL),0,1));
        if(dry<=0) return 0;
        return dry*(1-Noise.smooth(Noise.clamp((model.relief(cell)/model.typicalRelief-FLAT_FROM)/(FLAT_GONE-FLAT_FROM),0,1)));
    }

    public List<Field> fields() {return fields;}
    public String census() {return census;}
    /** Whether the ground of a coarse cell can hold blown sand, 0 to 1. */
    public double cellHold(int cell) {return hold[cell];}
    public boolean nearCell(int cell) {return touched.get(cell);}

    // ---------------------------------------------------------------- the mask
    public double strength(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return strength(p.face(),p.u(),p.v());
    }
    public double strength(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-EDGE)/EDGE_BAND,0,1));
    }
    /** How far the sand reaches, 0 to 1: the same field through a wider band, so a plume thins to a sand sheet and
     *  then to nothing rather than stopping at an outline. */
    public double reach(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-REACH_FROM)/REACH_BAND,0,1));
    }
    /** The plume at face coordinates: the strongest lobe reaching this column, times the ground's own ability to hold
     *  sand, plus a warped and roughened edge so an outline is lobed and interfingered rather than the clean ellipse
     *  the geometry alone would draw. Zero at once where no plume is near. */
    private double field(int face,double u,double v) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        if(!touched.get(cell)) return 0;
        double[] at=grid.block(face,gx,gz);
        // The outline is read at a WARPED point, in blocks, so the lobe bends and bulges instead of tapering evenly.
        double warp=Math.min(.45*config.cellWidth(),WARP_MOST),wave=Math.clamp(1.6*config.cellWidth(),150,4*WARP_MOST);
        double wx=at[0]+RegionalTerrain.field(seed^SALT^0x11,config,face,u,v,wave)*warp;
        double wz=at[1]+RegionalTerrain.field(seed^SALT^0x13,config,face,u,v,wave)*warp;
        double base=lobe(wx,wz);
        if(base<=0) return 0;
        double ground=Noise.clamp(grid.interpolate(hold,face,u,v),0,1);
        if(ground<=0) return 0;
        double edge=.10*RegionalTerrain.field(seed^SALT^0x17,config,face,u,v,Math.clamp(1.1*config.cellWidth(),120,3*WARP_MOST))
                +.055*RegionalTerrain.field(seed^SALT^0x19,config,face,u,v,52);
        return base*ground+edge*Noise.smooth(Noise.clamp(base*4,0,1));
    }
    /** The strongest plume over a block column, 0 to 1, from the field list: how far along its run the column stands
     *  and how far out across it, read in the plane from the field's head along the bearing the wind had there. */
    double lobe(double blockX,double blockZ) {
        double best=0;
        for(var f:fields) {
            double dx=blockX-f.headX(),dz=blockZ-f.headZ();
            if(config.topology()==PlanetConfig.Topology.WRAPPED) {
                int side=config.side();
                dx-=side*Math.rint(dx/side);dz-=side*Math.rint(dz/side);
            }
            double span=f.length()+f.width();
            if(Math.abs(dx)>span||Math.abs(dz)>span) continue;
            double cos=Math.cos(f.bearing()),sin=Math.sin(f.bearing());
            double along=dx*cos+dz*sin,across=-dx*sin+dz*cos;
            if(along<0||along>f.length()) continue;
            double s=along/f.length(),half=f.width()*.5*mouth(s);
            if(half<=0||Math.abs(across)>half) continue;
            double v=f.strength()*run(s)*flank(across/half);
            if(v>best) best=v;
        }
        return best;
    }

    // ---------------------------------------------------------------- the dunes
    /** The dune form at face coordinates, 0 to about 1, before the amplitude. The caller has checked {@link #reach}. */
    public double form(int face,double u,double v) {
        double heading=Winds.heading(model,face,u,v);
        double[] fr=Winds.frame(config,face,u,v);
        double fade=Winds.seamFade(config,fr[0],fr[2]);
        if(fade<=0) return 0;
        // A transverse dune's crest runs ACROSS the wind, so the axes are weighted towards the quarter turn of it.
        double[] crestWay=Winds.direction(config,face,u,v,heading,true);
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
            // Which way downwind runs across this axis, so the slip face can be put on the lee side of every crest.
            double windB=wind[0]*b[0]+wind[1]*b[1]+wind[2]*b[2];
            double windC=wind[0]*c[0]+wind[1]*c[1]+wind[2]*c[2];
            long salt=seed^SALT^(long)(a[0]*1000)*31^(long)(a[2]*1000)*17^(long)(a[1]*1000)*7;
            sum+=w*transverse(salt,pa,pb,pc,windB,windC);
        }
        return total>0?fade*sum/total:0;
    }
    /** One axis's dunes: sinuous crests running along the axis, each with a long stoss slope facing the wind and a
     *  short slip face behind it.
     *
     *  The crest line is the zero contour of a noise that varies quickly ACROSS the axis (which sets the dune spacing)
     *  and slowly along it (which is why a crest is a long sinuous ridge and not a row of blobs). The asymmetry falls
     *  out of the one measurement a silhouette cannot fake: taking one step DOWNWIND and asking whether that step goes
     *  towards the crest or away from it. Towards is the stoss side, and the profile is given the full width there;
     *  away is the lee, and it is given {@link #SLIP} of it, so the drop is as steep as the angle of repose allows. */
    private static double transverse(long salt,double pa,double pb,double pc,double windB,double windC) {
        // The bow: the crest line is pushed back and forth ALONG the wind as it runs across it, so a dune is a crescent
        // joined to the next crescent rather than a ruled line, and two neighbouring crests are never parallel.
        double bow=BOW*Noise.value(salt^0x71L,pa/BOW_LENGTH,pc/BOW_LENGTH,0);
        double n=field(salt,pb+bow,pc,pa);
        double step=6;
        double ahead=field(salt,pb+windB*step+bow,pc+windC*step,pa);
        // Moving downwind takes |n| towards zero on the stoss side and away from it on the lee.
        boolean stoss=Math.abs(ahead)<Math.abs(n);
        double width=BODY*(stoss?1:SLIP);
        double body=Math.max(0,1-Math.abs(n)/width);
        // The tent raised to a power, NOT a smoothstep of it. A smoothstep has zero slope at both ends, so every dune
        // came out with a plateau on its crest and a plateau at its toe, and rounded to whole blocks those plateaux
        // drew a staircase of wide flat terraces up every flank -- the flat-plane-from-a-clamp artefact R168 names.
        // A power keeps the feathered toe and gives the crest a real slope right up to the top.
        return Math.pow(body,SHARPNESS);
    }
    /** Two octaves of the crest field: the dune train, and a finer one across it that makes one gap wider than the next
     *  and breaks a long crest into two shorter ones. */
    private static double field(long salt,double pb,double pc,double pa) {
        return Noise.value(salt,pb/SPACING,pc/SPACING,pa/CREST)
                +FINE_SHARE*Noise.value(salt^0x37L,pb/(SPACING*SPACING_FINE),pc/(SPACING*SPACING_FINE),pa/(CREST*.6));
    }
    /** Metres of gypsum sand standing on the ground at face coordinates: zero outside every plume. */
    public double sand(int face,double u,double v) {
        double reach=reach(face,u,v);
        if(reach<=0) return 0;
        double variety=VARIETY_FLOOR+(1-VARIETY_FLOOR)*.5*(1+RegionalTerrain.field(seed^SALT^0x21,config,face,u,v,VARIETY));
        double deep=HEIGHT*reach*variety*form(face,u,v);
        if(deep<=0) return 0;
        var fr=Winds.frame(config,face,u,v);
        double ripple=RIPPLE*Noise.value(seed^SALT^0x41L,fr[0]/RIPPLE_LONG,fr[1]/RIPPLE_LONG,fr[2]/RIPPLE_LONG);
        return Math.max(0,deep+ripple*Noise.smooth(Noise.clamp(deep/1.5,0,1)));
    }
    /** The dune form at a block column, for the census and the renders. */
    public double form(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return reach(p.face(),p.u(),p.v())<=0?0:form(p.face(),p.u(),p.v());
    }
    /** Metres of sand at a block column. */
    public double sand(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return sand(p.face(),p.u(),p.v());
    }
    /** The sampler's surface: raise-only, because a dune is sand piled ON the ground and the interdune flat IS the
     *  basin floor the sand has not covered. */
    double surface(int face,double u,double v,double h) {return h+sand(face,u,v);}
    /** How much of the quartz dune seas' sand survives inside a plume. */
    public double quartzSurviving(int face,double u,double v) {
        double reach=reach(face,u,v);
        return reach<=0?1:Noise.lerp(1,QUARTZ_SURVIVES,reach);
    }

    // ---------------------------------------------------------------- the ground
    public enum Cover {
        /** The dune body: loose gypsum sand, deep enough to walk up. */
        DUNE,
        /** The interdune flat: gypsum crust, damp and hard because the water table is a metre under it. */
        FLAT
    }
    /** The cover at a block column, or null where no plume claims it. */
    public Cover cover(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        if(strength(p.face(),p.u(),p.v())<CLAIM) return null;
        return sand(p.face(),p.u(),p.v())>=DUNE_BAR?Cover.DUNE:Cover.FLAT;
    }
    /** How tall a pedestal of root-bound sand stands at a block column, in blocks, or zero where there is none.
     *
     *  Sited on a jittered lattice, so no two are the same distance apart, and only where the field is thinning: on an
     *  interdune flat or the margin of a plume, never on a dune body, because a pedestal is what is LEFT when the sand
     *  round a plant's roots has gone and there is nothing to leave on a crest that is still growing. */
    public int pedestal(double blockX,double blockZ) {
        double cell=PEDESTAL_CELL;
        int cx=(int)Math.floor(blockX/cell),cz=(int)Math.floor(blockZ/cell);
        long h=Noise.mix(seed^SALT^0x9ED^((long)cx*0x9E3779B97F4A7C15L)^((long)cz*0xC2B2AE3D27D4EB4FL));
        if(Noise.unit(h)>PEDESTAL_SHARE) return 0;
        double ox=(cx+.18+.64*Noise.unit(h^1))*cell,oz=(cz+.18+.64*Noise.unit(h^2))*cell;
        if(Math.floor(ox)!=Math.floor(blockX)||Math.floor(oz)!=Math.floor(blockZ)) return 0;
        var p=grid.facePoint(blockX,blockZ);
        if(strength(p.face(),p.u(),p.v())<CLAIM) return 0;
        if(sand(p.face(),p.u(),p.v())>=DUNE_BAR*2) return 0;
        return PEDESTAL_MIN+(int)(Noise.unit(h^3)*(PEDESTAL_MAX-PEDESTAL_MIN+1));
    }

    // ---------------------------------------------------------------- the biome
    /** Whether the quart at block (x, y, z) is a gypsum dune field's surface: dry land off channels and wetlands,
     *  from a little under the ground to the air over the tallest dune, inside a plume that has laid real sand there. */
    public boolean claims(int x,int y,int z) {
        // The field is zero outside its coarse mask. Reject the entire vertical
        // column there before a biome lookup can start fine erosion.
        if(fields.isEmpty()||!nearCell(grid.cellAt(x,z))) return false;
        var s=model.column(x,z);
        if(y<s.height()-8||y>s.height()+HEIGHT+12) return false;
        if(Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return false;
        var p=grid.facePoint(x,z);
        return strength(p.face(),p.u(),p.v())>=CLAIM&&sand(p.face(),p.u(),p.v())>=CLAIM_SAND;
    }
}
