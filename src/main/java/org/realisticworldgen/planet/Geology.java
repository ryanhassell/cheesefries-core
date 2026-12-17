package org.realisticworldgen.planet;

/** Rock provinces inferred from crust, deformation and depositional position. All fields are static. */
public final class Geology {
    public enum Province {
        CRATON(.88,.12,.22), METAMORPHIC(.94,.08,.18), VOLCANIC(.78,.32,.42),
        CARBONATE(.52,.85,.72), SANDSTONE(.65,.58,.55), SEDIMENTARY(.38,.22,.82), ALLUVIUM(.20,.66,.94),
        /** Silica-carbonate rock over a mercury district: hard where the fluid cemented it, and permeable only
         *  along the fractures that carried the fluid in, so it is tight for its hardness. The sulfide itself
         *  oxidises readily, which is why it weathers faster than the metamorphic rock it usually replaces.
         *
         *  Appended, and it must stay appended: a province ordinal is what several per-cell byte arrays hold. */
        CINNABAR(.80,.30,.36),
        /** R393. Ultramafic rock -- mantle peridotite and the serpentinite it alters to -- brought to the surface as an
         *  ophiolite: a slice of ocean floor and the mantle under it, scraped off a closing ocean and shoved up over the
         *  continental margin it collided with. Hard, because peridotite is one of the hardest common rocks and the
         *  bodies stand out of the belts they sit in as ridges; tight, because the serpentinite that fills the shear
         *  zones between them is impermeable, which is why springs break out along an ophiolite's contacts and not
         *  through it; and only moderately weatherable, because what weathering there is takes the magnesium and the
         *  iron out and leaves a starved, metal-rich grit rather than a soil.
         *
         *  Appended, and it must stay appended: a province ordinal is what several per-cell byte arrays hold. */
        ULTRAMAFIC(.86,.16,.30);
        public final double hardness,permeability,weatherability;
        Province(double hardness,double permeability,double weatherability) {this.hardness=hardness;this.permeability=permeability;this.weatherability=weatherability;}
        public String id() {return name().toLowerCase(java.util.Locale.ROOT);}
    }
    private static final Province[] PROVINCES=Province.values();
    private final byte[] province;
    /** R393. The province under an ophiolite nappe -- what {@link #classify} gives the cell -- and the province itself
     *  everywhere else. The nappe is a skin tens of blocks thick lying on its margin, so the LANDFORM, which is shaped
     *  over hundreds of blocks, is the basement's: hardness, weathering and permeability are read from this, and a
     *  planet with ophiolites on it erodes, routes its sediment and steps its benches exactly as one without. Giving the
     *  ultramafic province physics of its own would move terrain far downstream of any body through the sediment
     *  routing, which no ophiolite a few tens of blocks thick could do. */
    private final byte[] basement;
    private final float[] weathering,springs,hardness,groundwater;
    private final PlanetGrid grid;
    private final long seed;
    /** R440. Per cell, the edifice rock a volcano stands on it in (see {@link Volcanoes#rock}), or all zero. */
    private final byte[] edifice;
    /** pkg/rock. Three per-cell rock fields {@link Lithology} reads to place the evaporite and dolomite units: the evaporite basin's
     *  thickness fraction (0 to 1, see {@link #evaporite}), the depth in blocks to which anhydrite has hydrated to gypsum
     *  ({@link #hydration}), and how fully the carbonate is dolomitised ({@link #dolomitisation}). All zero under {@link #LEGACY_ROCK}. */
    private final float[] evaporite,hydration,dolomitisation;
    /** pkg/rock. The A/B switch the census and the digests use: with {@code -Drwg.rock.legacy=true} the province pass that raises
     *  carbonate platforms, the evaporite units and the dolomite units are all off, and every province, column and unit is exactly
     *  what algorithm 166 had. It is how a change to the rock model proves it moved nothing it was not meant to (cave rivers on a
     *  planet whose carbonate did not change). Never set in play. */
    public static final boolean LEGACY_ROCK=Boolean.getBoolean("rwg.rock.legacy");
    public Geology(long seed,PlanetGrid grid,float[] height,float[] continental,float[] age,float[] uplift,byte[] boundary,float[] moisture,float[] temperature,Drainage drainage,RockStrength strength) {
        this(seed,grid,height,continental,age,uplift,boundary,moisture,temperature,drainage,strength,null);
    }
    public Geology(long seed,PlanetGrid grid,float[] height,float[] continental,float[] age,float[] uplift,byte[] boundary,float[] moisture,float[] temperature,Drainage drainage,RockStrength strength,Volcanoes volcanoes) {
        this.grid=grid;this.seed=seed;province=new byte[grid.count];basement=new byte[grid.count];weathering=new float[grid.count];springs=new float[grid.count];
        groundwater=new float[grid.count];
        hardness=new float[grid.count];edifice=new byte[grid.count];
        boolean[] plain=new boolean[grid.count];
        for(int i=0;i<grid.count;i++) {
            Province p=classify(height[i]-grid.config.seaLevel(),continental[i],age[i],uplift[i],boundary[i]),under=p;
            plain[i]=true;
            // R440. A volcano is made of what it erupted, whatever crust it was built on: the edifice's own ground is
            // volcanic rock, and nothing else here (a mercury district or an ophiolite) can claim it.
            int built=volcanoes==null?0:volcanoes.rock(i);
            edifice[i]=(byte)built;
            if(built>0) {p=Province.VOLCANIC;under=p;plain[i]=false;}
            else if(hydrothermal(height[i]-grid.config.seaLevel(),continental[i],age[i],uplift[i],boundary[i],
                    PlanetModel.fieldNoise(grid.config,seed^0x4D3C1B9AL,grid.face(i),grid.u(i),grid.v(i),grid.n*.5/DISTRICT_CELLS)))
                {p=Province.CINNABAR;under=p;plain[i]=false;}
            // R393. An ophiolite body on the suture, tested only where no mercury district already stands, so every
            // cinnabar cell the model had before keeps its rock. (The two do overlap in nature -- the largest mercury belts
            // sit in serpentinite -- but the district is the rarer and older claim, and it keeps its ground.)
            else if(ophiolite(height[i]-grid.config.seaLevel(),continental[i],uplift[i],boundary[i],
                    PlanetModel.fieldNoise(grid.config,seed^0x5E27A1C4L,grid.face(i),grid.u(i),grid.v(i),grid.n*.5/BODY_CELLS)))
                {p=Province.ULTRAMAFIC;plain[i]=false;}
            province[i]=(byte)p.ordinal();
            basement[i]=(byte)under.ordinal();
        }
        // pkg/rock. Carbonate platforms RAISED by the uplift field: the one rule that gives carbonate ground above the shelf.
        if(!LEGACY_ROCK) raisePlatforms(height,continental,age,uplift,plain);
        evaporite=new float[grid.count];hydration=new float[grid.count];dolomitisation=new float[grid.count];
        if(!LEGACY_ROCK) evaporiteBasins(height,age,moisture,temperature,drainage);
        for(int i=0;i<grid.count;i++) {
            Province under=basement(i);
            // R408: the province's hardness plus what the plutons and beds the erosion met add to it or take from it, so the
            // hardness the sampler interpolates stands hard where the erosion left ground standing because it was hard.
            hardness[i]=(float)Noise.clamp(under.hardness+strength.anomaly(i),0,1);
            double warm=Noise.clamp((temperature[i]+1)*.5,.1,1);
            weathering[i]=(float)(under.weatherability*(.2+.8*moisture[i])*(.35+.65*warm));
        }
        for(int i=0;i<grid.count;i++) {
            int to=drainage.downstream(i);if(to<0||height[i]<=grid.config.seaLevel())continue;
            double contrast=Math.max(0,basement(i).permeability-basement(to).permeability);
            double routed=Math.log1p(drainage.accumulation(i));
            springs[i]=(float)Noise.clamp(contrast*moisture[i]*routed,0,1);
            // Groundwater able to SURFACE, which is a different thing from a spring and needs a different
            // condition. A spring wants permeable rock over less permeable, and the term above is right
            // for that — but it is rare, because it needs a particular province sitting on another: it
            // left 90 percent of land at exactly zero and reached only 1 percent of dry cells, so an oasis
            // could not occur. What surfaces water in a desert is the water TABLE meeting a low point:
            // permeable ground to hold an aquifer, flow routed in from somewhere wetter, and a hollow for
            // it to come up in. The local-rainfall factor is still absent, which is the point — the water
            // in an oasis did not fall there.
            double around=0;int neighbours=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int at=grid.neighbor(i,dx,dz);if(at==i) continue;
                around+=height[at];neighbours++;
            }
            double hollow=Noise.clamp((around/neighbours-height[i])/9,0,1);
            groundwater[i]=(float)Noise.clamp(basement(i).permeability*routed*hollow*.95,0,1);
        }
    }
    public static Province classify(double elevation,double continental,double age,double uplift,int boundary) {
        if(continental<.3||boundary==PlateSystem.Boundary.DIVERGENT.ordinal()&&age<.48) return Province.VOLCANIC;
        if(uplift>42&&continental>.42) return Province.METAMORPHIC;
        if(elevation<12&&elevation>-12&&continental>.5) return Province.ALLUVIUM;
        if(elevation<48&&uplift<18&&age>.52&&continental>.42) return Province.CARBONATE;
        if(age>.63&&continental>.65) return Province.CRATON;
        if(uplift<8&&continental>.45) return age>.4?Province.SANDSTONE:Province.SEDIMENTARY;
        return elevation>95?Province.CRATON:Province.SEDIMENTARY;
    }
    /** pkg/rock. THE RAISED PLATFORM: where carbonate stands above the shelf, as the Dinaric plateau, the Alps' calcareous belts and
     *  the Guizhou plateau do.
     *
     *  {@link #classify} gives carbonate to low ground only ({@code elevation<48 && uplift<18}), because a carbonate platform is
     *  made in shallow water. That is the origin and the rule must stay, but it is not where limestone is FOUND: a platform is a
     *  sheet hundreds of kilometres across, and what an orogeny does to it is raise it, fold it and thrust it, not strip it. The
     *  shelf limestone of the Adriatic is the same sheet as the karst plateau behind it, two thousand metres up; the Northern
     *  Calcareous Alps are Triassic platform; Guizhou is the platform that Tibet's uplift lifted a kilometre. With the cap at 48
     *  blocks the model had a water table twelve blocks under the ground in its carbonate, karst that could only ever be low and
     *  shallow, and no plateau deep enough to hold a passage above the water.
     *
     *  So the platform CONTINUES under raised ground. Starting from every carbonate cell (the shelf), it spreads through ground that
     *  is old continental crust ({@code age>.52, continental>.42}: the shelf's own conditions), is below the metamorphic core
     *  ({@code uplift<}{@link #PLATFORM_UPLIFT}: fold-and-thrust country, folded but not recrystallised), stands under
     *  {@link #PLATFORM_CEILING} blocks above the sea (a platform raised higher than that has been stripped to its basement), and is
     *  a province the sheet can lie on: the basin sediments ({@link Province#SANDSTONE}, {@link Province#SEDIMENTARY}), and the shield
     *  only where it has been RAISED ({@code uplift>=}{@link #SHIELD_UPLIFT}), never the quiet shield interior whose basement is
     *  exposed because nothing was ever laid on it (the shield is the host of the diamond deposits and keeps its ground). How far it
     *  spreads is a REACH of {@link #PLATFORM_REACH} blocks, in steps of cells, that wanders with a district field of
     *  {@link #PLATFORM_WAVELENGTH} blocks (so the edge is not a ring round the shelf), that grows with the height of the ground (a
     *  raised sheet is a plateau and is kept, where the same sheet on the plain was covered), and that is a little over a third as
     *  far over the shield. Measured shares, before and after, are in docs/rock/census-table.txt.
     *
     *  Nothing else about a cell changes: an ophiolite, a mercury district or a volcano's edifice keeps its ground ({@code plain}), and
     *  ground the first pass called METAMORPHIC or ALLUVIUM is never touched. Not mirrored in {@link RockStrength#crust}: the sheet
     *  spreads by connection, which an elevation-free per-cell test cannot say, and the erosion keeps the resistance it had. */
    static final double PLATFORM_CEILING=380,PLATFORM_UPLIFT=42,SHIELD_UPLIFT=18,SHIELD_REACH=.35,PLATFORM_FACIES=.5,PLATFORM_REACH=2400,
            PLATFORM_WAVELENGTH=4000,PLATFORM_LIFT=150;
    private void raisePlatforms(float[] height,float[] continental,float[] age,float[] uplift,boolean[] plain) {
        int n=grid.count,sea=grid.config.seaLevel();
        int reach=(int)Math.clamp(Math.round(PLATFORM_REACH/grid.config.cellWidth()),2,60),budget=reach*2;
        double frequency=grid.config.side()/(2*Math.max(PLATFORM_WAVELENGTH,4*grid.config.cellWidth()));
        int[] dist=new int[n],queue=new int[n];java.util.Arrays.fill(dist,-1);
        int head=0,tail=0;
        for(int i=0;i<n;i++) if(province[i]==Province.CARBONATE.ordinal()&&height[i]>sea) {dist[i]=0;queue[tail++]=i;}
        byte carbonate=(byte)Province.CARBONATE.ordinal();
        while(head<tail) {
            int c=queue[head++];if(dist[c]>=budget) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int j=grid.neighbor(c,dx,dz);if(dist[j]>=0) continue;
                double elevation=height[j]-sea;
                if(!plain[j]||height[j]<=sea||continental[j]<=.42||age[j]<=.52||uplift[j]>=PLATFORM_UPLIFT||elevation>PLATFORM_CEILING) continue;
                var p=PROVINCES[province[j]];
                boolean shield=p==Province.CRATON;
                if(p!=Province.SANDSTONE&&p!=Province.SEDIMENTARY&&!(shield&&uplift[j]>=SHIELD_UPLIFT)) continue;
                dist[j]=dist[c]+1;
                // The facies: a platform is carbonate where the sea was clear and clastic where a river came in, and a district field
                // (a few kilometres across) says which. Without it every sandstone cell beside the shelf would be raised carbonate, and
                // the province split that elevation alone used to make (sandstone over 48 blocks) would become no split at all.
                double facies=(PlanetModel.fieldNoise(grid.config,seed^0x4A7C15B3L,grid.face(j),grid.u(j),grid.v(j),frequency)+1)*.5;
                if(facies<PLATFORM_FACIES) continue;
                double allowed=reach*(.5+Math.min(1.5,Math.max(0,elevation)/PLATFORM_LIFT))*(shield?SHIELD_REACH:1);
                if(dist[j]>allowed) continue;
                province[j]=carbonate;basement[j]=carbonate;queue[tail++]=j;
            }
        }
    }
    /** pkg/rock. How far the thickest evaporite is spread under the ground round a basin, in blocks; and how far dolomitising brine
     *  refluxes down into the carbonate beside it. */
    static final double EVAPORITE_MARGIN=160,REFLUX_REACH=1500;
    /** pkg/rock. The depth, in blocks, to which anhydrite has taken up water and become gypsum in a basin of average dryness, and the
     *  stored moisture at which none has: ground water is what hydrates it, so the driest basins keep anhydrite to the surface. */
    static final double HYDRATION_DEEPEST=130,HYDRATION_DRY=.06,HYDRATION_WET=.30;
    /** pkg/rock. How old the crust must be for its carbonate to have begun to dolomitise, and how much older it is fully so: dolomite
     *  is mostly an old rock (Paleozoic and older platforms are mostly dolomite, Cenozoic ones almost all limestone) because the
     *  magnesium is exchanged slowly. */
    static final double DOLOMITE_FROM=.52,DOLOMITE_FULL=.80;
    /** pkg/rock. A sabkha's rise over the sea and the warmth it needs, and the thickness fraction its thin beds are given. */
    static final double SABKHA_RISE=8,SABKHA_WARM=.3,SABKHA_THICKNESS=.30;
    /** pkg/rock. THE EVAPORITE BASINS, from the model's own closed basins and arid coasts, and the dolomite their brine makes.
     *
     *  Evaporite rock is what a basin whose water evaporates faster than it arrives leaves behind, so its thickness is how much water
     *  has been taken out of it: the depth of the hollow (a basin 200 blocks deep under its spill point has evaporated a great deal more
     *  than one that is a puddle) in air dry enough to do it. The clauses are exactly {@link SedimentTransport}'s EVAPORITE class (ground
     *  that ponds, {@code spill-height>.1}, in air drier than {@link SubBiomes#ARID} and not frozen), so the rock under the salt flats
     *  and salars is the same ground the surface calls evaporite, plus the coast: a sabkha is the same imbalance at the sea's edge, ground
     *  barely above the waterline in hot dry air, and its beds are thin. A basin's beds run under its margin as well as its floor
     *  ({@link #EVAPORITE_MARGIN}, a cone), which is also where the thick halite is not: the middle of a basin is salt, its margin gypsum
     *  and anhydrite, the way an evaporite bull's-eye is.
     *
     *  Two more fields come with it. HYDRATION: gypsum is what anhydrite becomes where ground water reaches it, so the unit is gypsum
     *  above a depth that grows with the stored moisture and anhydrite below ({@link #HYDRATION_DEEPEST} at the wet bar, none at the
     *  dry one). DOLOMITISATION: carbonate that is old is dolomite, and carbonate within {@link #REFLUX_REACH} of an evaporite basin is
     *  dolomite whatever its age, fully at the basin and less with distance, because the brine that sank out of the basin, rich in
     *  magnesium, is what dolomitises the limestone under and beside it (reflux). {@link Lithology} draws its dolomite terranes against this degree. */
    private void evaporiteBasins(float[] height,float[] age,float[] moisture,float[] temperature,Drainage drainage) {
        int n=grid.count,sea=grid.config.seaLevel();double cw=grid.config.cellWidth();
        float[] core=new float[n];
        for(int i=0;i<n;i++) {
            if(height[i]<=sea) continue;
            double pond=drainage.spill(i)-height[i];
            if(pond>.1&&moisture[i]<SubBiomes.ARID&&temperature[i]>SubBiomes.SALT_FROST) {
                // A puddle's beds are thin and a deep basin's are not; the dry side of the arid bar thickens it as well.
                double dryness=Noise.clamp((SubBiomes.ARID-moisture[i])/.18,0,1);
                core[i]=(float)Noise.clamp((.3+.7*Noise.clamp(pond/60,0,1))*(.6+.4*dryness),0,1);
            } else if(height[i]-sea<=SABKHA_RISE&&moisture[i]<SubBiomes.ARID&&temperature[i]>SABKHA_WARM) {
                boolean coast=false;
                for(int dz=-1;dz<=1&&!coast;dz++) for(int dx=-1;dx<=1&&!coast;dx++) if(height[grid.neighbor(i,dx,dz)]<=sea) coast=true;
                if(coast) core[i]=(float)SABKHA_THICKNESS;
            }
        }
        int margin=(int)Math.clamp(Math.round(EVAPORITE_MARGIN/cw),1,2);
        for(int i=0;i<n;i++) {
            if(height[i]<=sea) continue;
            double best=core[i];
            if(best<1) for(int dz=-margin;dz<=margin;dz++) for(int dx=-margin;dx<=margin;dx++) {
                if(dx==0&&dz==0) continue;
                double d=Math.hypot(dx,dz);if(d>margin+.5) continue;
                int at=i;
                for(int s=0;s<Math.abs(dx);s++) at=grid.neighbor(at,Integer.signum(dx),0);
                for(int s=0;s<Math.abs(dz);s++) at=grid.neighbor(at,0,Integer.signum(dz));
                if(core[at]<=0) continue;
                best=Math.max(best,core[at]*Math.pow(1-d/(margin+1),2));
            }
            evaporite[i]=(float)best;
            hydration[i]=(float)(HYDRATION_DEEPEST*Noise.clamp((moisture[i]-HYDRATION_DRY)/(HYDRATION_WET-HYDRATION_DRY),0,1));
        }
        // Reflux: carbonate near a basin is dolomite. Breadth-first from the basin cells over land.
        int reach=(int)Math.clamp(Math.round(REFLUX_REACH/cw),2,12);
        int[] dist=new int[n],queue=new int[n];java.util.Arrays.fill(dist,-1);int head=0,tail=0;
        for(int i=0;i<n;i++) if(core[i]>0) {dist[i]=0;queue[tail++]=i;}
        while(head<tail) {
            int c=queue[head++];if(dist[c]>=reach) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int j=grid.neighbor(c,dx,dz);if(dist[j]>=0||height[j]<=sea) continue;
                dist[j]=dist[c]+1;queue[tail++]=j;
            }
        }
        for(int i=0;i<n;i++) {
            double byAge=Noise.clamp((age[i]-DOLOMITE_FROM)/(DOLOMITE_FULL-DOLOMITE_FROM),0,1);
            dolomitisation[i]=(float)Math.max(byAge,dist[i]>=0?1-(double)dist[i]/(reach+1):0);
        }
    }
    /** How wide a mercury district is, in coarse cells. Districts, not belts: see {@link #hydrothermal}. */
    private static final double DISTRICT_CELLS=4.5;
    /** How much of the qualifying ground carries a district. Set from the measured distribution rather than
     *  guessed — the fault-and-arc test alone selects several percent of land, which for a mercury province
     *  is absurdly generous, so the district field cuts that down to a few tenths of a percent. */
    private static final double DISTRICT_BAR=.55;
    /** Cinnabar: a mercury district, which is a HYDROTHERMAL feature rather than a crustal one.
     *
     *  Mercury is not a bulk constituent of any rock; it arrives dissolved in hot water and precipitates where
     *  that water cools near the surface. So the province needs two things that classify() cannot express on
     *  its own: a fault to carry the fluid up, and a heat engine to drive it. Both live at a plate boundary —
     *  a transform gives the plumbing (the world's largest mercury belt sits along the San Andreas system) and
     *  a convergent margin gives the arc magmatism (Idrija, Monte Amiata). Crust old and cold enough to have
     *  stopped circulating is excluded, and so is the deep metamorphic core of an orogen, where the fluid was
     *  never near enough to the surface to deposit anything.
     *
     *  The district field is what keeps it a province rather than a stripe: a belt-shaped test applied to a
     *  boundary produces a continuous ribbon thousands of kilometres long, which is not what a mineral
     *  district looks like from the air. Scattered patches a few cells across are. */
    static boolean hydrothermal(double elevation,double continental,double age,double uplift,int boundary,double district) {
        if(continental<.45||elevation<=0) return false;
        if(boundary!=PlateSystem.Boundary.TRANSFORM.ordinal()&&boundary!=PlateSystem.Boundary.CONVERGENT.ordinal()) return false;
        if(age>.55||uplift<6||uplift>60) return false;
        return district>DISTRICT_BAR;
    }
    /** R393. How wide an ophiolite body is, in coarse cells. Bodies, not a belt: an ophiolite is a string of separate
     *  massifs along a suture -- Troodos, the Semail nappe, the Coast Range bodies of California -- because the sheet
     *  that was thrust over the margin was broken up by the same collision that put it there, and a continuous green
     *  ribbon a thousand kilometres long is not what one looks like from the air. Smaller than a mercury district
     *  ({@link #DISTRICT_CELLS}) would be, but not by much: at three cells the measured bodies on SMALL were a hundred
     *  and eighty metres across, which is a boulder field rather than a massif, and the CONTACT is the whole of R393 --
     *  a body has to be big enough to walk the edge of. */
    private static final double BODY_CELLS=4.5;
    /** How much of the suture carries a body. The suture test alone selects the whole of every collision belt, which is
     *  far too much ground for mantle rock; the body field cuts it to a string of massifs along it. */
    private static final double BODY_BAR=.60;
    /** R393. Ultramafic: an OPHIOLITE, which is the one way mantle rock reaches the surface in any quantity.
     *
     *  Peridotite is the rock of the mantle and serpentinite is peridotite that has met water. Neither is made in the
     *  crust, so neither can be placed by asking what kind of crust this is -- which is why {@link #classify} cannot
     *  express it and this test exists beside it, as the mercury districts' does. What puts mantle rock on a continent
     *  is OBDUCTION: two plates close an ocean between them, and instead of the whole ocean floor going down the
     *  subduction zone a slice of it -- lavas, sheeted dykes, gabbro and the mantle peridotite under them -- is scraped
     *  off and thrust up over the edge of the continent it collided with. What is left when the mountains have worn
     *  down is a line of ultramafic massifs along the SUTURE: the join where the two continents are welded together.
     *
     *  So the clauses are the geometry of that event and nothing else: a CONVERGENT boundary (the closing ocean), crust
     *  that is continental on this side of it (the margin the sheet was thrust ONTO -- an ophiolite obducted onto ocean
     *  floor is still on the sea bed and nobody walks on it), the UPLIFT of a real collision rather than a passing arc,
     *  and dry land, because a barren is a place a player stands. {@code body} is what makes it massifs rather than a
     *  ribbon. Nothing here reads a biome, a climate or a height field: R393's whole point is that the ROCK is the
     *  cause, so the rock is placed by tectonics and the vegetation reads it afterwards. */
    static boolean ophiolite(double elevation,double continental,double uplift,int boundary,double body) {
        if(continental<.55||elevation<=0) return false;
        if(boundary!=PlateSystem.Boundary.CONVERGENT.ordinal()) return false;
        // The collision, not an arc: a margin that is merely converging builds andesite, and it takes the full
        // continent-on-continent squeeze to drive a mantle slice up over the top of one.
        if(uplift<26) return false;
        return body>BODY_BAR;
    }
    public Province province(int cell) {return PROVINCES[province[cell]];}
    /** R440. 0, or the edifice rock a volcano stands on this cell in: 1 silicic, 2 basaltic. */
    public int edifice(int cell) {return edifice[cell];}
    /** R393. The province a cell's landform is made of: under an ophiolite, the margin the nappe lies on. */
    public Province basement(int cell) {return PROVINCES[basement[cell]];}
    /** The province at a block column. Not the rounded cell: see {@link MaterialBoundary} — a rounded lookup
     *  puts every rock contact on a cell edge, which is what the square patches of coastline material were. */
    public Province at(double blockX,double blockZ) {
        return province(MaterialBoundary.cell(grid,seed,blockX,blockZ));
    }
    public float weathering(int cell) {return weathering[cell];}
    /** Rock hardness as a smoothly interpolable field. The per-cell province is a discrete class, so anything
     *  that SHAPES terrain from it steps at the cell boundary and prints a seam; sample this instead and let
     *  the grid interpolate. Province stays the right answer for choosing a block, which may change abruptly. */
    public float[] hardnessField() {return hardness;}
    public float springPotential(int cell) {return springs[cell];}
    /** Water reaching this cell from elsewhere and able to surface here, independent of local rainfall. */
    public float groundwater(int cell) {return groundwater[cell];}
    public float[] groundwaterField() {return groundwater;}
    /** pkg/rock. How thick the evaporite beds under this cell are, as a fraction of the thickest the model lays, 0 to 1: 0 outside any
     *  evaporite basin, a thin film under a sabkha, 1 at the middle of the deepest dry closed basin. See {@link #evaporiteBasins}. */
    public float evaporite(int cell) {return evaporite[cell];}
    public float[] evaporiteField() {return evaporite;}
    /** pkg/rock. The depth in blocks under the ground to which anhydrite here has hydrated to gypsum. */
    public float hydration(int cell) {return hydration[cell];}
    public float[] hydrationField() {return hydration;}
    /** pkg/rock. How fully the carbonate here is dolomite, 0 (limestone) to 1: old crust, and everything within reach of an evaporite basin. */
    public float dolomitisation(int cell) {return dolomitisation[cell];}
    public float[] dolomitisationField() {return dolomitisation;}
}
