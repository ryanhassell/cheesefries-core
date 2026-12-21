package org.realisticworldgen.planet;

/** Which vegetation formation stands on a column, how mature the stand is, and where one formation gives way
 *  to the next. The biome source turns a zone into a Minecraft biome; everything that decides WHICH zone is
 *  here, in pure Java, so it can be measured over a whole planet without starting a game.
 *
 *  The model this replaces handed six climate parameters to vanilla's multi-noise table and took whatever
 *  came out. Measured over three presets at seed 847 that produced a mosaic and not a landscape. The tract a
 *  land column stood inside had a median area of 80,100 m^2 on SMALL and 3.73 km^2 on LARGE - a square 280 m
 *  and 1.9 km on a side - the MEDIAN patch was one lattice sample across whatever the lattice was, and the
 *  planet carried 41 distinct biomes meeting each other in 343 to 526 distinct pairs, mangrove swamp against
 *  savanna among them at 1.53% of all contacts. That is the complaint from play.
 *
 *  Three ideas carry the whole class.
 *
 *  1. ONE CONTINUUM PER AXIS. A column's formation is read off a thermal coordinate and a habitability
 *     coordinate, each continuous, each thresholded ONCE into five bands. Because a formation is a rank on a
 *     continuum rather than a cell in a six-dimensional table, two formations can only ever meet if they are
 *     neighbours on that continuum: old-growth taiga cannot touch plains without crossing closed taiga, open
 *     taiga and cold steppe on the way. That is R180 enforced by construction rather than hoped for, and
 *     {@link #permitted} states the rule in one place so a test can measure it.
 *
 *  2. SPECTRUM, NOT WAVELENGTH. Every term in the two coordinates is sized either as a FRACTION OF THE PLANET
 *     or in METRES, deliberately, and the planet-sized terms dominate. The old field's only large-scale
 *     content was the climate; its shaping noise ran at 1/1000 blocks, a wavelength that is a landscape on
 *     SMALL and a footnote on LARGE, which is why its largest tracts grew only 69-fold between the two when
 *     the planet grew 256-fold in area. Planet-relative terms make a tract scale with the preset - the same
 *     measurement gives 188-fold now (R178); the metre-sized terms are small in amplitude and only ruffle a
 *     margin (R181).
 *
 *  3. THE CORE IS GROUND, NOT GEOMETRY. Where a forest is oldest is decided by shelter, water and how long
 *     the ground has been left alone - the same coordinate that decides the formation, pushed further. No
 *     term anywhere reads a distance to a patch centre, so a core cannot come out as a ring (R179, R168).
 *     A disturbance mosaic sized in metres punches younger stands through it, which is what a fire regime
 *     does to a boreal forest and what stops the gradient reading as a target.
 */
public final class Ecoregions {
    static final int MONTANE=-1,CORRIDOR=-2,LITHOLOGY=-3,FLOODED=-4,WETLAND=-5;
    /** A thermal band, coldest first, and within it a position on the moisture-and-shelter continuum, driest
     *  and harshest first. A lattice zone's identity IS its (band,pos): that is what makes the adjacency rule
     *  a statement about the continuum rather than a hand-written list of pairs.
     *
     *  The four zones after the lattice are series of their own. MONTANE_* is the treeline sequence (R183) and
     *  runs woodland, scrub, snow, rock; it is entered from the lowlands only at its first step, so no lowland
     *  ever touches bare alpine rock. RIPARIAN is a corridor (R182) and borders whatever it threads through.
     *  BADLANDS is placed from lithology (R169) and borders only dry country. MARSH and MANGROVE are placed
     *  from the terrain's own wetland field (R191, R192) and sit at the waterline, so they border the sea and
     *  whatever lowland runs down to it, and never anything above the treeline. */
    public enum Zone {
        POLAR_FROST(0,0),POLAR_BARREN(0,1),POLAR_TUNDRA(0,2),POLAR_SHRUB(0,3),POLAR_MIRE(0,4),
        BOREAL_STEPPE(1,0),BOREAL_OPEN(1,1),BOREAL_TAIGA(1,2),BOREAL_CLOSED(1,3),BOREAL_OLD_GROWTH(1,4),
        COOL_STEPPE(2,0),COOL_PLAINS(2,1),COOL_WOODLAND(2,2),COOL_FOREST(2,3),COOL_OLD_GROWTH(2,4),
        WARM_DESERT(3,0),WARM_SCRUB(3,1),WARM_SAVANNA(3,2),WARM_FOREST(3,3),WARM_SWAMP(3,4),
        HOT_DESERT(4,0),HOT_THORN(4,1),HOT_SAVANNA(4,2),HOT_FOREST(4,3),HOT_RAINFOREST(4,4),
        MONTANE_WOODLAND(MONTANE,0),MONTANE_SCRUB(MONTANE,1),MONTANE_SNOW(MONTANE,2),MONTANE_ROCK(MONTANE,3),
        RIPARIAN(CORRIDOR,0),BADLANDS(LITHOLOGY,0),MARSH(WETLAND,0),MANGROVE(WETLAND,1),WATER(FLOODED,0);
        public final int band,pos;
        Zone(int band,int pos) {this.band=band;this.pos=pos;}
        public boolean lattice() {return band>=0;}
        /** Closed tree cover. Position 2 is open woodland or savanna - trees, but not a forest to be inside
         *  of - so a forest starts at position 3, and the polar band never has one. */
        public boolean forest() {return lattice()&&band>=1&&pos>=3||this==RIPARIAN;}
    }
    public static final int BANDS=5,POSITIONS=5;
    private static final Zone[] LATTICE=new Zone[BANDS*POSITIONS];
    static { for(Zone z:Zone.values()) if(z.lattice()) LATTICE[z.band*POSITIONS+z.pos]=z; }
    public static Zone lattice(int band,int pos) {return LATTICE[Math.clamp(band,0,BANDS-1)*POSITIONS+Math.clamp(pos,0,POSITIONS-1)];}

    /** The permitted sequences, stated once. Two zones may share a boundary only if they are neighbours on a
     *  continuum: at most one thermal band and one moisture position apart inside the lattice, at most one
     *  step apart inside the montane series, and - the rule that does the work R180 asks for - never the two
     *  ends of a series with the middle missing. Everything measured against this is a real contact between
     *  two quarts four blocks apart, not a pair of coarse samples with a kilometre of unseen ground between
     *  them, because only the former is a thing a player can stand on. */
    public static boolean permitted(Zone a,Zone b) {
        if(a==b) return true;
        if(a.band==FLOODED||b.band==FLOODED) return true;
        // A gallery forest along a desert river borders the desert, the scrub and the river alike: that is
        // what a corridor IS, and excluding any of those pairs would be excluding the requirement.
        if(a.band==CORRIDOR||b.band==CORRIDOR) return true;
        if(a.band==LITHOLOGY||b.band==LITHOLOGY) {
            Zone other=a.band==LITHOLOGY?b:a;
            return other.band==LITHOLOGY||other.band==MONTANE&&other.pos<=1||other.band>=0&&other.pos<=2;
        }
        // A wetland sits AT the waterline, so it borders the sea, the river that feeds it, and whatever
        // lowland runs down to it - which in practice is anything that is not up a mountain. The one pair it
        // may not make is with the alpine series, because nothing is both at sea level and above a treeline.
        if(a.band==WETLAND||b.band==WETLAND) {
            Zone other=a.band==WETLAND?b:a;
            return other.band!=MONTANE||other.pos==0;
        }
        if(a.band==MONTANE&&b.band==MONTANE) return Math.abs(a.pos-b.pos)<=1;
        if(a.band==MONTANE||b.band==MONTANE) return (a.band==MONTANE?a:b).pos==0;
        return Math.abs(a.band-b.band)<=1&&Math.abs(a.pos-b.pos)<=1;
    }

    /** What the biome source needs to choose a biome, and what the tests need to measure one.
     *
     *  {@code maturity} is the stand gradient R179 asks for, continuous across the whole forest rather than
     *  banded with it, so a test can ask whether it correlates with distance from the patch centre (it must
     *  not) separately from asking which biome came out. {@code treeline} is metres above the local treeline,
     *  negative below it. {@code aspect} is +1 on ground facing the sun and -1 on ground facing away.
     *  {@code autumn} is R266's coordinate: how hard a real autumn falls on this ground. See {@link #autumn}. */
    public record Region(Zone zone,int band,double maturity,double aspect,double treeline,double corridor,double flavour,
                         double autumn) {}

    private final PlanetModel planet;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell, and interpolated at every read. Both are inputs to a field the player sees as a continuous
     *  gradient, so reading either at a rounded cell would print the coarse grid along every forest margin -
     *  a 64 m straight edge on SMALL and a 341 m one on LARGE. */
    private final float[] shelter,stability;

    /** How wide the shelter stencil reaches, in coarse cells: a fixed fraction of the planet rather than a
     *  fixed number of cells, so "is this a big sheltered basin" asks the same question of every preset and a
     *  core scales with the world like a tract does (R178). At resolution/34 that is 7 cells on SMALL, 22 on
     *  LARGE and 30 on VERY_LARGE - 480 m, 7.7 km and 31 km of country either side. */
    private static int stencil(PlanetGrid grid) {return Math.max(2,grid.n/34);}

    public Ecoregions(PlanetModel planet) {
        this.planet=planet;grid=planet.grid;config=planet.config;seed=planet.seed;
        shelter=new float[grid.count];stability=new float[grid.count];
        int reach=stencil(grid);
        float[] range=new float[grid.count];double mean=0;int land=0;
        for(int i=0;i<grid.count;i++) {
            float low=Float.MAX_VALUE,high=-Float.MAX_VALUE;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
                float h=planet.height(grid.neighbor(i,dx*reach/2,dz*reach/2));
                low=Math.min(low,h);high=Math.max(high,h);
            }
            range[i]=high-low;
            if(planet.height(i)>config.seaLevel()) {mean+=range[i];land++;}
        }
        // Ruggedness and shelter are judged against THIS PLANET rather than against a number of metres,
        // because relief does not scale with the preset the way distance does: a range stands 200-400 m on
        // every planet, but on SMALL it is a few kilometres across and on VERY_LARGE tens of kilometres, so
        // the mean grade across the stencil differs by more than an order of magnitude. A fixed metre
        // denominator was tried first and it pinned roughness at 1 across almost all of SMALL, which took
        // that preset's habitability median down to 0.26 against 0.34 on LARGE and left SMALL with 3.5% of
        // its land in closed forest. Self-normalising makes the same question mean the same thing on each.
        double typical=land>0?mean/land:1;
        for(int i=0;i<grid.count;i++) {
            // Shelter is a HOLLOW plus calm country: a basin among higher ground collects cold air and water
            // and keeps the wind off it, and a ridge does neither. Read over a LANDSCAPE rather than over the
            // neighbouring cells, which is the difference between "this is a sheltered basin" and "this cell
            // is one metre lower than the next one". The second is cell-scale noise, and putting cell-scale
            // noise into a formation boundary is what draws the coarse grid across a forest margin.
            double around=0;int taken=0;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
                if(dx==0&&dz==0) continue;
                around+=planet.height(grid.neighbor(i,dx*reach/2,dz*reach/2));taken++;
            }
            double hollow=Noise.clamp((around/taken-planet.height(i))/(18+.42*typical),-1,1);
            double rough=Noise.clamp(range[i]/(1.9*typical),0,1);
            shelter[i]=(float)Noise.clamp(.5+.45*hollow-.4*rough,0,1);
            // How long the ground has been left alone: quiet tectonics, old crust, and country gentle enough
            // that the hillsides are not still shedding themselves. Those are the three things the model
            // actually knows about the age of a surface, and an old-growth core wants all three.
            double quiet=1-Noise.clamp(planet.uplift(i)/40,0,1);
            double old=Noise.clamp((planet.age(i)-.25)/.6,0,1);
            stability[i]=(float)Noise.clamp(.12+.52*quiet+.36*old-.28*rough,0,1);
        }
    }

    // ---- The two coordinates ----
    /** Planet-relative noise: {@code cycles} is cycles across a half-planet, so a feature stays the same
     *  FRACTION of the world on every preset and a tract grows with the world (R178). */
    private double planetary(long salt,int face,double u,double v,double cycles) {
        return PlanetModel.fieldNoise(config,seed^salt,face,u,v,cycles);
    }
    /** Noise of a given wavelength in BLOCKS, seamless across cube faces and wrapped edges. Sized in metres
     *  so the raggedness of a margin looks the same at eye level whatever the preset - the same reasoning as
     *  MaterialBoundary's fine octave, and the same construction, because a second one would put a straight
     *  seam back along every face edge. */
    private double metres(long salt,int face,double u,double v,double wavelength) {
        return PlanetModel.fieldNoise(config,seed^salt,face,u,v,config.side()/2.0/wavelength);
    }

    /** Thermal band coordinate. Built on the PLANETARY temperature - the climate at sea level - and not on
     *  the sampled one, because the sampled value carries an elevation lapse that follows every hill: 0.0045
     *  per metre is a whole band across 23 m of rise, so a formation keyed on it changes on the side of any
     *  hummock. Elevation reaches the biome field through the treeline instead (R183), which is where a
     *  player reads it, and a thermal band is left to be the continent-sized thing it is.
     *
     *  The three terms on top are what stop a band boundary being a clean isotherm. The planet-sized one is
     *  much the largest; the two metre-sized ones are small enough that they only matter within about a tenth
     *  of a band of a threshold, which is exactly the margin where interlocking is wanted (R181). */
    public double thermal(int face,double u,double v,double height) {
        return planet.regionalTemperature(face,u,v)-ELEVATION_COOLING*Math.max(0,height-config.seaLevel())
                +.115*planetary(0x7A31D1L,face,u,v,2.6)
                +.040*metres(0x51C09BL,face,u,v,3100)+.018*metres(0x2E6B47L,face,u,v,760);
    }
    /** Per metre of elevation, for the BAND only. A quarter of the real lapse rate: the physical 0.0045
     *  crosses a whole band in 55 m of rise, so a formation keyed on it changes on the side of every
     *  hummock, and that is what fragments a tract into a mosaic. At 0.0013 a band is 200 m of climb, so
     *  high country trends colder the way a player expects while a twenty-metre rise is worth a tenth of a
     *  band and changes nothing. The rest of the elevation response is the treeline, which is where R183
     *  puts it and where a player actually reads it. */
    private static final double ELEVATION_COOLING=.0013;
    /** Band thresholds on {@link #thermal}, quantile-matched to the measured land distribution at seed 847
     *  rather than set to round numbers. The temperature field is noise about a non-zero mean, so it is
     *  neither uniform nor centred, and evenly spaced cuts left 2.6% of land in the tropical band. These put
     *  16/21/24/24/9 percent of land in the five bands on SMALL and 9/20/26/26/15 on LARGE, the balance being
     *  the treeline series, the corridors and the badlands, which sit outside the lattice. They are
     *  thresholds on a CONTINUUM, so where they fall changes how much land each formation covers and never
     *  whether two formations may touch. */
    private static final double[] BAND_EDGE={-.40,-.13,.13,.40};
    public static int band(double thermal) {
        for(int i=0;i<BAND_EDGE.length;i++) if(thermal<=BAND_EDGE[i]) return i;
        return BANDS-1;
    }
    /** The thermal value at which band {@code i} gives way to band {@code i+1}. Exposed because anything placed in
     *  one of the bands has to say which band in the units the bands are actually cut in, and a class that wrote the
     *  number out again would go stale the next time the cuts were re-matched to a measured distribution. */
    public static double bandEdge(int i) {return BAND_EDGE[Math.clamp(i,0,BAND_EDGE.length-1)];}

    /** The habitability continuum: how much standing biomass this ground can carry and hold. Wet, sheltered,
     *  stable, gentle ground scores high and grows an old-growth core; dry, exposed, freshly uplifted, storm-
     *  raked ground scores low and grows steppe. One coordinate, so the formations along it are a graded
     *  series by construction and a core is placed by ground rather than by geometry (R179, R180).
     *
     *  The amplitude budget matters more than any single constant. Moisture and the planet-sized tract term
     *  together are about 0.74 of the range and decide WHICH TRACT you are in; shelter and stability are 0.30
     *  and decide where inside it the core sits; the metre-sized fringe is 0.052 and decides only the shape of
     *  a margin. Raise the fringe and the world goes back to being a mosaic; drop it and every boundary
     *  becomes a clean contour of the climate field. */
    public double habitability(int face,double u,double v,PlanetModel.Sample s,double aspect) {
        double fringe=.030*metres(0x6C11A9L,face,u,v,1450)+.014*metres(0x3D82F0L,face,u,v,470)
                +.008*metres(0x0E57C3L,face,u,v,155);
        // A fire and windthrow mosaic. Sized in metres because a burn is a fixed physical size, and gated so
        // it only ever takes ground DOWN the series: a stand-replacing fire makes young forest out of old,
        // never the other way round. This is also what keeps a core from reading as a ring under R168.
        double burn=Noise.smooth(Noise.clamp((metres(0x59D4E1L,face,u,v,2400)+.62*metres(0x77B3C8L,face,u,v,820)-.46)/.30,0,1));
        // Same terms in the same order as when this was one expression, so no formation moved by a rounding.
        return Noise.clamp(settled(face,u,v,s.moisture(),s.continental())-.030*aspect+tract(face,u,v)+fringe-.085*burn,0,1);
    }
    /** R246. The climate half of {@link #habitability}: rainfall, shelter, stability, exposure and the tract, without
     *  the slope's aspect, the margin's fringe or the burn mosaic, which are what grows on the ground and not what
     *  the country is. Read per coarse cell from the stored moisture by {@link Lithology}, so its desert rock is
     *  confined to the same dry country the deserts, scrub and thorn stand on. */
    public double aridity(int face,double u,double v,double moisture,double continental) {
        return Noise.clamp(settled(face,u,v,moisture,continental)+tract(face,u,v),0,1);
    }
    private double tract(int face,double u,double v) {
        return .255*planetary(0x1B9E77L,face,u,v,2.1)+.115*planetary(0x4F2A05L,face,u,v,7.4)
                +.055*planetary(0x22D6E4L,face,u,v,19);
    }
    private double settled(int face,double u,double v,double moisture,double continental) {
        double shelterHere=grid.interpolate(shelter,face,u,v),stabilityHere=grid.interpolate(stability,face,u,v);
        // Regional rainfall carries the formation; the LOCAL departure from it - a rain shadow, an oasis, a
        // floodplain - only modifies it. That split is the single most important line in the class. The
        // orographic term inside the stored moisture field swings by up to 1.1 of the field range between one
        // coarse cell and the next, so weighting the stored value the way this weights the regional one flips
        // the formation on every ridge: measured at seed 847 it left the MEDIAN patch one lattice sample
        // across on all three presets, which is the mosaic the player reported. At 0.14 the departure is
        // worth at most three quarters of one position, so a rain shadow moves country one step down the
        // series and never clear across it.
        double regional=planet.regionalMoisture(face,u,v,continental);
        double local=Noise.clamp(moisture-regional,-.55,.55);
        // Continental interiors and exposed coasts are both harder ground to hold forest on than a sheltered
        // temperate margin, but only the coast is a DISTURBANCE - salt, storm and a moving shoreline - so
        // only the coast is subtracted here. Interior dryness is already in the rainfall.
        double exposed=1-Noise.clamp((continental-.28)/.34,0,1);
        return .02+.545*regional+.14*local+.215*shelterHere+.155*stabilityHere-.125*exposed;
    }
    /** Where a stand stops being mature and starts being old growth: the LARGEST, OLDEST trees, the densest
     *  canopy, the most deadwood (R179). Deliberately a bar on maturity and not the top position on the
     *  continuum, because those are two different questions - a formation is what grows here and a stand is
     *  how long it has been growing - and tying them together made half of every wet tract old growth, which
     *  is not what an old-growth core is. At 0.62 it is about a fifth of closed forest.
     *
     *  Nothing anywhere reads a distance to a patch centre, so the core is wherever the ground is best:
     *  sheltered, well watered and long undisturbed. What breaks it out of any resemblance to a ring is the
     *  burn mosaic, which is why that term exists at all. */
    public static final double CORE_MATURITY=.42;
    /** Position thresholds on {@link #habitability}, quantile-matched the same way: 23/14/25/24/9 percent of
     *  land on SMALL and 18/19/23/19/17 on LARGE. The top position is the perhumid end of each band - the
     *  closed forest of a taiga, the rainforest of the tropics - and it has to be a fifth of the land rather
     *  than a twentieth, or a tract has no interior to be inside of. */
    private static final double[] POSITION_EDGE={.16,.255,.365,.475};
    public static int position(double habitability) {
        for(int i=0;i<POSITION_EDGE.length;i++) if(habitability<=POSITION_EDGE[i]) return i;
        return POSITIONS-1;
    }
    /** The habitability at which position {@code i} gives way to position {@code i+1}: the desert/scrub edge at 0,
     *  the scrub/savanna edge at 1, the savanna/forest edge at 2 and the forest/perhumid edge at 3. Exposed for the
     *  same reason as {@link #bandEdge}: R274's termite mounds live between two of these cuts, and writing the two
     *  numbers out again in that class would silently stop meaning the savanna the day the cuts moved. */
    public static double positionEdge(int i) {return POSITION_EDGE[Math.clamp(i,0,POSITION_EDGE.length-1)];}

    // ---- Aspect, treeline and the montane series (R183) ----
    /** Geometric latitude, continuous in (u,v). PlanetGrid.latitude answers per CELL, which is the one thing
     *  a field a player sees a gradient of may not be read from. */
    public double latitude(int face,double u,double v) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return v;
        return Math.asin(CubeProjection.direction(face,u,v).y())/(Math.PI/2);
    }
    /** How far either side a column has to look to read a slope's aspect. Eight blocks is two quarts, so the
     *  four samples are columns the quarts either side ask for anyway and come back from the shared column
     *  cache; a tighter stencil would read block-scale roughness rather than the slope of the hill. */
    private static final int ASPECT_REACH=8;
    /** +1 where the slope faces the sun, -1 where it faces away, 0 on flat ground or where the slope runs
     *  along a parallel. Equatorward is the sunny side in both hemispheres, so the sign of the latitude is the
     *  hemisphere and the direction of steepest descent is what the slope faces.
     *
     *  Latitude is taken from the planet's geometry rather than from the climate, because a preset with
     *  latitude climate switched off still has poles - the sun still comes from one side - and R183 wants the
     *  aspect difference on every preset, not only on the two that band their temperature.
     *
     *  Both gates ramp rather than switch. An aspect term that appeared abruptly at some elevation or grade
     *  would draw that contour across every hillside, which is the machine-made edge R168 forbids. */
    public double aspect(int face,double u,double v,double blockX,double blockZ,double height) {
        double weight=Noise.smooth(Noise.clamp((height-config.seaLevel()-25)/45,0,1));
        if(weight<=0) return 0;
        int bx=(int)Math.round(blockX),bz=(int)Math.round(blockZ);
        double hx=planet.column(bx+ASPECT_REACH,bz).height()-planet.column(bx-ASPECT_REACH,bz).height();
        double hz=planet.column(bx,bz+ASPECT_REACH).height()-planet.column(bx,bz-ASPECT_REACH).height();
        double slope=Math.hypot(hx,hz);
        if(slope<1e-6) return 0;
        // Equatorward in block space is the direction latitude DECREASES in, which on a cube is not -z and
        // has to be measured. One expression covers every topology.
        double step=2.0/grid.n;
        double lx=latitude(face,u+step,v)-latitude(face,u-step,v),lz=latitude(face,u,v+step)-latitude(face,u,v-step);
        double gradient=Math.hypot(lx,lz);
        if(gradient<1e-9) return 0;
        // Wrap only the hemisphere. Differencing wrapped latitudes above would
        // reverse the slope's aspect where the stencil straddles a polar seam.
        double sign=planet.climateLatitude(face,u,v)>=0?1:-1;
        // dot(downslope, equatorward): downslope is -grad(h) and equatorward is -sign*grad(lat), so the two
        // minus signs cancel and what is left is the sign of the hemisphere.
        double facing=sign*(hx*lx+hz*lz)/(slope*gradient);
        // Only a real slope has an aspect. A one-in-eleven grade over sixteen blocks is about where the
        // difference between a sunny and a shaded face starts to be something a player can see.
        return Noise.clamp(facing,-1,1)*weight*Noise.smooth(Noise.clamp(slope/(2*ASPECT_REACH*.09),0,1));
    }
    /** Metres of treeline per unit of thermal coordinate, how far it climbs into a warm dry interior, and how
     *  far the sunny side of a hill drops it. */
    private static final double TREELINE_BASE=286,TREELINE_THERMAL=205,TREELINE_INTERIOR=104,TREELINE_ASPECT=46;
    /** Metres of climb per step of the montane series. Four steps, so a treeline is a transition through open
     *  woodland and alpine scrub before anything bare, never a hard edge (R183). */
    private static final double MONTANE_STEP=52;
    /** The elevation above which trees give out here. Falls with the thermal coordinate - which is what
     *  latitude drives when a preset bands its climate - and climbs in warm dry continental interiors, where
     *  the limit is water rather than cold. The aspect term is signed the way R183 states it: the shaded side
     *  holds forest higher because the sunny side dries out first.
     *
     *  The two noise terms are not decoration. A treeline computed from smooth inputs alone is a CONTOUR of
     *  the height field, and a contour drawn across a mountainside at a constant elevation is exactly the
     *  machine-made edge R168 forbids; sixty metres of ragged variation at two wavelengths is what turns it
     *  into a limit that follows gullies up and spurs down. */
    public double treeline(int face,double u,double v,PlanetModel.Sample s,double thermal,double aspect) {
        double interior=Noise.clamp((s.continental()-.42)/.36,0,1)*Noise.clamp((.52-s.moisture())/.34,0,1);
        return config.seaLevel()+TREELINE_BASE+TREELINE_THERMAL*thermal+TREELINE_INTERIOR*interior
                -TREELINE_ASPECT*aspect+42*metres(0x2B77E5L,face,u,v,2600)+22*metres(0x64A1D9L,face,u,v,640);
    }

    // ---- The autumn coordinate (R266) ----
    /** How hard an autumn falls on a column, 0 to 1. 26.3 ships the Dappled Forest — a wood of red, orange and yellow
     *  poplars — and vanilla's own climate table drops it wherever six noise parameters happen to land. R266 asks for it
     *  to be placed the way every other forest in this model is placed: by the ground's own climate, in the country where
     *  the thing the biome depicts ACTUALLY HAPPENS.
     *
     *  What has to happen is a deciduous canopy turning colour and dropping, and that is not a property of being cool. It
     *  is a property of a cool climate with a SEASON in it. A maritime cool-temperate margin — Cornwall, the Oregon
     *  coast, southern Chile — is the same mean temperature and its woods barely turn: the ocean holds the year flat, and
     *  what grows is evergreen and mixed. The colour comes from the CONTINENTAL interior of the same band, where the
     *  annual range is wide, the first frosts are early and hard, and the poplars, aspens and birches that carry the
     *  colour are the trees that can stand it. So the clauses, multiplied rather than added so none of them can carry the
     *  biome alone:
     *  <ul>
     *  <li>COOL, AT THE COLD EDGE OF THE BAND ({@link #AUTUMN_COLD_FULL} to {@link #AUTUMN_COLD_GONE} on {@link #thermal},
     *      which crosses {@code BAND_EDGE[1]}, the boreal line, inside its own fade). This is the whole of "bordering
     *      colder biomes" in R266, and it is stated as a cause rather than measured as a result: a column is dappled
     *      forest BECAUSE it is at the cold end of the temperate band, so the taiga on the other side of that line is its
     *      neighbour by construction and the census can only confirm it.</li>
     *  <li>CONTINENTAL ({@link #AUTUMN_INTERIOR_LOW} to {@link #AUTUMN_INTERIOR_FULL} on the stored continentalness, the
     *      same field {@link #settled} reads as exposure with the sign the other way up). This is the season: the
     *      interior of a landmass swings through the year and its coast does not.</li>
     *  <li>MOIST ({@link #AUTUMN_WET_LOW} to {@link #AUTUMN_WET_FULL} on the column's own moisture). A poplar is a
     *      water-hungry tree and a dry continental interior at this latitude is steppe, not forest. The zone this splits
     *      is already a forested one, so this clause only decides which HALF of the cool forest turns.</li>
     *  <li>WELL UNDER THE TREELINE ({@link #AUTUMN_BELOW_FULL} metres, fading to nothing at the line). A deciduous wood
     *      is lowland and foothill country; the last few score metres under a treeline are the conifers and the krummholz
     *      the montane series already draws, and without this clause the dappled forest ran straight up into them.</li>
     *  </ul>
     *  The product is then MULTIPLIED by a two-octave field sized in metres, so the edge of the tract is ragged at the
     *  scale a player walks and the biome's outline is never a contour of the climate (R168). Nothing here reads a biome
     *  name, a distance to a centre or a patch of noise over a region: every term is a field the planet already carries.
     *
     *  The answer is a CONTINUUM, like every other coordinate in this class, and {@link #AUTUMN_BAR} is where it is read
     *  as a forest that turns. */
    public static final double AUTUMN_COLD_FULL=-.095,AUTUMN_COLD_GONE=-.005;
    public static final double AUTUMN_INTERIOR_LOW=.58,AUTUMN_INTERIOR_FULL=.86;
    public static final double AUTUMN_WET_LOW=.42,AUTUMN_WET_FULL=.56;
    public static final double AUTUMN_BELOW_FULL=70;
    /** Where the coordinate is read as a wood that turns. A bar on a continuum, so it decides how much of the cool
     *  forest is dappled and never whether the dappled forest may touch anything: the ZONE is unchanged either side of
     *  it, so R180's adjacency rule is untouched by this split. */
    public static final double AUTUMN_BAR=.45;
    /** Blocks the climate is read off the column, at most, and why there is a warp here at all. The first LARGE render
     *  showed this biome meeting the forest beside it along a STRAIGHT DIAGONAL most of a kilometre long, which R168
     *  names outright. The cause was in the inputs: a column's stored moisture is BILINEAR over the coarse grid, so
     *  inside one cell — 341 m on LARGE — its isolines are straight lines, and a bar on a product of it inherits them.
     *  Two answers, together: the clauses that CAN be read analytically are read at a warped point rather than at the
     *  column, and the one that cannot (the column's own moisture, which carries the orographic lift) is replaced by the
     *  REGIONAL moisture, which is field noise and has no lattice in it at all — and is the honest input anyway, since
     *  what decides whether a region grows poplar is its rainfall and not one ridge's rain shadow. */
    public static final double AUTUMN_WARP=52;
    public double autumn(int face,double u,double v,double blockX,double blockZ,PlanetModel.Sample s,double aboveTreeline) {
        // Every clause is read at the same warped point, so the whole outline wanders together instead of each factor
        // wandering separately and the product speckling.
        double wx=AUTUMN_WARP*metres(0x0C7A21L,face,u,v,720),wz=AUTUMN_WARP*metres(0x0C7A22L,face,u,v,720);
        var p=grid.facePoint(blockX+wx,blockZ+wz);
        int wf=p.face();double wu=p.u(),wv=p.v();
        double cold=Noise.clamp((AUTUMN_COLD_GONE-thermal(wf,wu,wv,s.height()))/(AUTUMN_COLD_GONE-AUTUMN_COLD_FULL),0,1);
        if(cold<=0) return 0;
        double interior=Noise.clamp((s.continental()-AUTUMN_INTERIOR_LOW)/(AUTUMN_INTERIOR_FULL-AUTUMN_INTERIOR_LOW),0,1);
        if(interior<=0) return 0;
        double wet=Noise.clamp((planet.regionalMoisture(wf,wu,wv,s.continental())-AUTUMN_WET_LOW)
                /(AUTUMN_WET_FULL-AUTUMN_WET_LOW),0,1);
        if(wet<=0) return 0;
        double below=Noise.clamp(-aboveTreeline/AUTUMN_BELOW_FULL,0,1);
        if(below<=0) return 0;
        double edge=1+.36*metres(0x0C7A11L,wf,wu,wv,1350)+.26*metres(0x0C7A12L,wf,wu,wv,430)
                +.14*metres(0x0C7A13L,wf,wu,wv,140);
        return Noise.clamp(Noise.smooth(cold)*interior*wet*below*edge,0,1);
    }
    /** The same arithmetic with its working shown — {cold, interior, wet, below, edge, the product} — for the report's
     *  section and the test. It is NOT on the biome path, which is why {@link #autumn} does not call it; a test asserts
     *  that the two agree at every column it measures, so the duplication cannot drift. */
    public double[] autumnParts(int face,double u,double v,double blockX,double blockZ,PlanetModel.Sample s,double aboveTreeline) {
        double wx=AUTUMN_WARP*metres(0x0C7A21L,face,u,v,720),wz=AUTUMN_WARP*metres(0x0C7A22L,face,u,v,720);
        var p=grid.facePoint(blockX+wx,blockZ+wz);
        int wf=p.face();double wu=p.u(),wv=p.v();
        double cold=Noise.clamp((AUTUMN_COLD_GONE-thermal(wf,wu,wv,s.height()))/(AUTUMN_COLD_GONE-AUTUMN_COLD_FULL),0,1);
        double interior=Noise.clamp((s.continental()-AUTUMN_INTERIOR_LOW)/(AUTUMN_INTERIOR_FULL-AUTUMN_INTERIOR_LOW),0,1);
        double wet=Noise.clamp((planet.regionalMoisture(wf,wu,wv,s.continental())-AUTUMN_WET_LOW)
                /(AUTUMN_WET_FULL-AUTUMN_WET_LOW),0,1);
        double below=Noise.clamp(-aboveTreeline/AUTUMN_BELOW_FULL,0,1);
        double edge=1+.36*metres(0x0C7A11L,wf,wu,wv,1350)+.26*metres(0x0C7A12L,wf,wu,wv,430)
                +.14*metres(0x0C7A13L,wf,wu,wv,140);
        return new double[]{Noise.smooth(cold),interior,wet,below,edge,
                Noise.clamp(Noise.smooth(cold)*interior*wet*below*edge,0,1)};
    }

    // ---- Lithology (R169) ----
    /** How strongly the ground here is stepped into benches and risers, 0 to 1, straight from the field the
     *  terrain half builds the steps with. Nothing is recomputed and nothing is approximated: the biome mask
     *  and the terrain form are the SAME field read at the same threshold, which is what R169 means by the
     *  two masks agreeing, and it is why the agreement comes out at 100% rather than at some calibrated
     *  number. The height is passed through because the caller has just sampled this column and the
     *  height-less form of the accessor would sample it a second time. */
    public double beddingStrength(double blockX,double blockZ,double height) {
        return planet.beddingStrength(blockX,blockZ,height);
    }
    /** The bar for "mesa country" on the bedding field, which is the terrain half's own threshold, and how
     *  dry the country has to be on top of it. Badlands are an ARID landform - bedding this strong under wet
     *  country weathers to soil and grows forest on the benches - so the biome mask is a subset of the
     *  bedding mask by design. R169 asks for agreement in the direction that matters: every mesa column must
     *  carry bedding, not every bedded column must be a mesa. */
    public static final double MESA_BEDDING=.50;
    private static final double BADLANDS_DRYNESS=.26;
    /** R246. The coolest thermal band badlands may stand in: the warm band, where the deserts start. Badlands are
     *  the one biome vanilla paints in terracotta bands, and at band 1 they put that desert rock across boreal
     *  country: measured at seed 847 the badlands median sat at thermal -0.21 on SMALL and LARGE, in the boreal
     *  band, and badlands terracotta was 26% of all the exposed rock on LARGE. Dry bedded ground in cooler
     *  country is steppe on its benches instead, over the region's ordinary rock. */
    static final int BADLANDS_BAND=3;

    /** A corridor is measured in CHANNEL WIDTHS, not in blocks, which is most of what "width scaling with
     *  discharge" means here: the sampler already reports distance to the nearest channel as a multiple of
     *  that channel's width, and the channel's width is a power law in accumulated flow, so a fixed ratio is
     *  already a corridor several times wider on a river carrying a hundred times the water.
     *
     *  The ratio has to grow as well, and steeply, because the channel width does NOT grow without bound: it
     *  is capped at just over half a coarse cell, which on SMALL is 33 m, so on that preset a trunk stream
     *  and a middling one have almost the same channel to be a multiple of. Measured with a shallow ratio the
     *  corridor came out 44 m across on the smallest rivers that carry one and 46 m on the largest, which is
     *  not a corridor that tracks discharge. This traverses nearly the whole permitted range of ratios over
     *  the discharge range instead: zero under about forty units of flow, 1.6 widths at two hundred, and at
     *  the cap on the trunk streams. */
    private static final double CORRIDOR_MAX=3.4;

    /** The formation standing on this column. */
    public Region at(double blockX,double blockZ,PlanetModel.Sample s) {
        var p=grid.facePoint(blockX,blockZ);
        return at(p.face(),p.u(),p.v(),blockX,blockZ,s);
    }
    public Region at(int face,double u,double v,double blockX,double blockZ,PlanetModel.Sample s) {
        // Wetland first, and BEFORE the waterline test, because a wetland is not a kind of land: half of a
        // marsh is under water and a mask that started at the shoreline would put swamp on the tussocks and
        // open ocean in the pools between them, which is R191's "a pond at its edge". The number comes off
        // the sample, which is where the TERRAIN put it; nothing here decides it and nothing here moves a
        // metre of ground to earn it (R192).
        if(s.wetland()>=Wetlands.BIOME_BAR) {
            double surface=Math.max(s.height(),Double.isFinite(s.water())?s.water():s.height());
            double warmth=Wetlands.coastalMangroveShare(s.temperature(),config.seaLevel(),surface);
            return new Region(warmth>=.5?Zone.MANGROVE:Zone.MARSH,band(thermal(face,u,v,s.height())),
                    Math.max(.5,s.wetland()),0,-1,0,warmth,0);
        }
        if(s.height()<=config.seaLevel()) return new Region(Zone.WATER,2,0,0,0,0,0,0);
        double aspect=aspect(face,u,v,blockX,blockZ,s.height());
        double thermal=thermal(face,u,v,s.height());
        double habitability=habitability(face,u,v,s,aspect);
        int band=band(thermal),pos=position(habitability);
        // Stand maturity across the WHOLE continuum rather than only inside the top band, because R179 asks
        // for a gradient and a gradient that only exists where the biome already changed is not one.
        double maturity=Noise.clamp((habitability-POSITION_EDGE[0])/(1-POSITION_EDGE[0]),0,1);
        // A tract-scale flavour: which conifer a taiga is made of, whether a temperate forest is birch or
        // oak. Planet-relative, so a whole tract shares one answer instead of the forest being speckled with
        // both - the mosaic this class exists to remove would come straight back through this term.
        double flavour=planetary(0x35C8B1L,face,u,v,3.3);
        double above=s.height()-treeline(face,u,v,s,thermal,aspect);
        // A gallery forest, and only through country dry enough for it to be a different strip: in wet
        // country the river already runs through forest and a corridor would be invisible. Ragged-edged,
        // because an offset curve at a constant number of channel widths is a machine-made edge.
        if(pos<=2&&above<0&&Double.isFinite(s.riverWater())&&s.flow()>0) {
            // The offset is what makes this "large rivers" rather than "any water": a headwater creek in a
            // steppe carries no corridor at all. The cap stays inside RiverNetwork.OUTER, the distance at
            // which the sampler declares channel influence finished, so a corridor can never reach past the
            // reach scan and terminate on the scan window instead of on the ground.
            double widths=Noise.clamp(.92*Math.log1p(s.flow())-3.3,0,CORRIDOR_MAX)*(1+.34*metres(0x18F2A6L,face,u,v,240));
            if(widths>0&&s.channelDistance()<widths)
                return new Region(Zone.RIPARIAN,band,Math.max(maturity,.55),aspect,above,1-s.channelDistance()/widths,flavour,0);
        }
        // Badlands are placed FROM the bedding field, so the biome mask and the stepped terrain are the same
        // mask by construction rather than two independent guesses that have to be reconciled (R169).
        if(above<0&&band>=BADLANDS_BAND&&habitability<=BADLANDS_DRYNESS&&beddingStrength(blockX,blockZ,s.height())>=MESA_BEDDING)
            return new Region(Zone.BADLANDS,band,maturity,aspect,above,0,flavour,0);
        if(above>0) {
            int step=Math.min(3,(int)(above/MONTANE_STEP));
            return new Region(Zone.values()[Zone.MONTANE_WOODLAND.ordinal()+step],band,maturity,aspect,above,0,flavour,0);
        }
        return new Region(lattice(band,pos),band,maturity,aspect,above,0,flavour,
                autumn(face,u,v,blockX,blockZ,s,above));
    }
}
