package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** R384. The salar: Salar de Uyuni, Salar de Atacama, the Bonneville flats. A salt pan so flat that after rain it holds a
 *  film of water and becomes a MIRROR -- the sky underfoot and the horizon gone -- and dries to a crust of polygonal
 *  plates with ridged seams.
 *
 *  A SALAR IS NOT A SALT FLAT, AND THE DIFFERENCE IS THE FLATNESS. R229's salt flat is any dry evaporite floor: it takes
 *  the country's own grade, it has a metre or two of relief across it, and it is common. A salar is the floor of a LAKE
 *  that evaporated -- Uyuni is the bed of Lake Minchin -- and a lake floor is level because standing water levelled it.
 *  That is the one property the requirement is about, so it is the one the rule is built to produce: inside a salar the
 *  sampler returns ONE height, exactly, for every column, and the census measures that in blocks.
 *
 *  THE CAUSE, each clause a field the model already holds:
 *  <ul>
 *  <li>AN ARID CLOSED BASIN. Connected runs of {@link SubBiomes#aridBasin} read on the coarse cells -- the evaporite
 *      sediment class, warm enough not to freeze and dry enough to take its water back -- which is the model's own
 *      statement that what reaches this ground evaporates instead of draining. The same floor {@link GypsumDunes} takes
 *      its source pans from, read the same way, so the two rules can never disagree about where the evaporite is.</li>
 *  <li>ENCLOSED. The ring of ground just outside the run stands {@link #RIM} metres or more above the run's own floor.
 *      A pan with a way out is a wash, and a wash carries its salt to the sea instead of leaving it.</li>
 *  <li>IN AN ARID HIGHLAND. {@link #HIGH_FROM} metres over the sea and fully qualified at {@link #HIGH_FULL}: a salar is
 *      an ALTIPLANO landform. A closed basin at sea level is a sabkha (R204) or a coastal playa, and the rule that owns
 *      those is already written. The clause also keeps the two apart by construction.</li>
 *  <li>BIG. Past {@link #MIN_AREA} square kilometres of connected floor. This is the clause that separates a salar from
 *      a salt flat, and the bar is physical rather than a count of cells so that it means the same thing on a 64 m grid
 *      as on a kilometre one; on a preset whose cells are too coarse to resolve one, the run simply never reaches the
 *      area and the census says so rather than the rule inventing a salar out of two cells.</li>
 *  <li>LEVEL ALREADY. The country's own relief low against the planet's ({@link PlanetModel#typicalRelief}). A basin
 *      floor that is not already flat is a basin with a fan or a range in it, and planing that would be planing a
 *      hillside.</li>
 *  <li>DRY. No lake still standing in it ({@link LakeGraph}) -- the lake evaporated, which is why there is a salt pan
 *      here rather than a lake.</li>
 *  </ul>
 *
 *  THE PLANE. Every field takes a DATUM: the low quantile of the heights over its own cells, which is the lake floor and
 *  not the fan at its edge. The sampler draws the ground to that datum -- raising the lows and cutting the highs, because
 *  a lake does both -- with the mask full over the floor and feathered over the shore. The edge is the warped, roughened
 *  field the other district rules use, so the shoreline of the pan wanders and is never the contour of a coarse cell.
 *
 *  THE CRUST. The plates are the polygons that a drying, growing salt crust cracks into: a cellular pattern on JITTERED
 *  points read through a warped coordinate, so the polygons are irregular in size and shape and their seams wander,
 *  which is what keeps a field of polygons from being a lattice (R168). The plate tops are {@code halite}; the seams are
 *  {@code gypsum}, the whiter evaporite the brine leaves in a crack it is still growing into; and where the crust is
 *  being pushed hardest against itself the seam stands a block PROUD, which is the pressure ridge a salar actually has.
 *  Only a share of the network stands proud -- a ridge on every seam would be a net of walls.
 *
 *  THE MIRROR. A salar is wet or dry EDGE TO EDGE and never in between, because it is exactly level: water on a floor
 *  with no gradient either covers all of it or drains off it. So the film is a property of the FIELD -- the basins whose
 *  own climate still delivers more water than the driest ones hold a sheet one block deep over the whole floor, standing
 *  on a surface with no slope at all, contained by the basin's own rim and by nothing else. The pressure ridges stand
 *  just out of it as white lines on the water, which is what a wet salar looks like. What the client does with that
 *  sheet is {@code SalarMirror}'s business; what this guarantees is the one thing a mirror cannot do without, which is a
 *  water surface that is a single plane from one side of the basin to the other.
 *
 *  Read by the sampler, so everything here comes from stored cell fields alone and a restored planet rebuilds it
 *  identically. Off every field the sampler pays one array lookup. */
public final class Salars {
    private static final long SALT=0x5A1A_5240L;

    /** Metres the ring outside a run must stand over its floor before the basin counts as closed. */
    public static final double RIM=7;
    /** Metres over the sea at which a basin is an arid highland, and where the clause is whole. Low, and deliberately:
     *  what actually keeps a salar off the coast is {@link #RIM}, the closed rim all round it, and a basin whose floor
     *  stands thirty metres up behind a seven-metre rim is nobody's sabkha (R204's band reaches 2.4 m over the
     *  waterline). The height is a factor in the potential rather than a wall, so the higher the basin the stronger
     *  the pan, which is what an altiplano clause is for. */
    public static final double HIGH_FROM=32,HIGH_FULL=110;
    /** Least connected area of evaporite floor, in square kilometres, before a pan is a salar rather than a salt flat,
     *  and the share of the planet's own land that bar is floored by.
     *
     *  BOTH, and the reason is the mirror image of the one {@link Yardangs#PAN_BASE} documents. A bar in square
     *  kilometres means the same thing everywhere, which is what is wanted -- but the BASINS scale with the planet
     *  too, and measured on seed 847 the whole of SMALL's dry evaporite floor is 0.41 km2 in seventeen runs, so a flat
     *  0.26 km2 bar says "a salar cannot exist here" about a planet that plainly has closed basins, and says it for a
     *  reason that is about the preset and not about the ground. The bar is therefore the physical one OR a share of
     *  the planet's land, whichever is smaller: a big planet is held to the real size of a salar and a small one still
     *  gets the biggest basin it has. */
    public static final double MIN_AREA=.26,MIN_LAND_SHARE=4e-4;
    /** Least cells a run may hold whatever its area says: two cells of a kilometre grid are a reading of the grid and
     *  not of a basin. */
    public static final int MIN_CELLS=5;
    /** Local relief, as a multiple of the planet's mean relief over land, at which a basin floor stops being level. */
    public static final double FLAT_FROM=.34,FLAT_GONE=.92;
    /** The quantile of a run's own heights taken as its datum: the level the fill reached, so most of the basin is
     *  raised to it and only its highest ground is cut back. At the low quantile the first pass used, four fifths of
     *  every floor had to be CUT, which is the opposite of what a basin fill does. */
    static final double DATUM_QUANTILE=.78;
    /** Potential a cell needs to join a run. */
    static final double JOIN=.35;
    /** The mask's edge: where the interpolated potential crosses into the pan and over what band, and the wider band
     *  the planing itself comes in over, so the floor meets its shore on a slope rather than at a wall.
     *
     *  The two are set so that the weakest ground the CRUST claims is already ground the plane has fully levelled.
     *  Set the other way round the first time -- the claim reaching out past full reach -- and the pan's own margin
     *  was crust laid over ground the plane had only partly drawn down, which measured as a whole-pan spread of ten
     *  to nineteen blocks on a surface whose entire point is that it has none. */
    static final double EDGE=.46,EDGE_BAND=.16,REACH_FROM=.16,REACH_BAND=.26;
    /** The biome claims where the mask is this strong, and how far a block-scale dither moves that line. */
    public static final double CLAIM=.55,CLAIM_DITHER=.10;
    /** What the ring of ground just outside a pan carries: enough for the plane's own band to fade out over it and
     *  the shoreline to wander, and not enough for the crust to claim it. */
    static final double RING=.34;
    /** The most the mask is warped, in blocks. */
    static final double WARP_MOST=140;
    /** Metres the plane may FILL a column by, and metres it may CUT one by.
     *
     *  Not the same number, and the asymmetry is the physics. A salar's floor is not a surface something planed flat;
     *  it is a basin that filled -- with lake mud, then with salt -- until the fill reached a level, which is why
     *  Uyuni's crust stands on hundreds of metres of it. So the rule may raise a hollow a long way and may only take
     *  the top off a rise, and the datum below is set at a quantile the fill can actually reach rather than at the
     *  floor of the deepest hole in the basin.
     *
     *  What is left standing above the cut is an ISLAND, and that is the right answer rather than a failure: the fill
     *  buried the basin's floor and the highest ground came through it, which is what Incahuasi is. The first MEDIUM
     *  render, with the datum at the low quantile and fourteen metres of cut, showed the opposite -- a sheet of water
     *  cut into strips by branching ridges the plane could not reach, because four fifths of the floor was above the
     *  datum and had to be cut rather than filled. */
    public static final double FILL_MOST=38,CUT_MOST=14;
    /** Share of a basin's own cells whose height the plane can reach before the basin counts as level enough to be a
     *  salar: the one question the plane needs answered about a floor, asked directly. */
    public static final double LEVEL_SHARE=.85;
    /** Most local relief, IN METRES, a basin's cells may average before the ground inside them is too broken for the
     *  fill to bury. Set under {@link #FILL_MOST} on purpose: a hollow the plane cannot reach is a hole in a salt pan,
     *  and a salt pan with a hole in it is not the thing R384 is about. */
    public static final double RELIEF_MOST=45;

    /** The polygons: how far apart the plate centres are in blocks, how much the points are jittered inside their own
     *  cells, and how wide the seam between two plates is.
     *
     *  Jittered HARD -- nearly the whole cell -- and read through a warped coordinate, because a cellular pattern on a
     *  lattice with a small jitter is a lattice, and a field of identical hexagons a player walks across is the exact
     *  artefact R168 names. Real salt polygons run from three metres across to fifteen, and so do these: the spacing
     *  itself is a slow field. */
    public static final double PLATE=11,JITTER=.92,SEAM=1.6;
    /** How far the polygon coordinate is warped, in blocks, and over what wavelengths: a short warp that bends each
     *  seam and a long one that stretches whole districts of plates, which is where the size variation comes from.
     *
     *  From the WARP and not from a varying spacing, which is what the first pass used and which does not work at all.
     *  A lattice whose spacing is a function of position is not a lattice: the site index grows with distance from the
     *  origin, so a two-percent change in spacing moves a site by two percent of twenty thousand blocks, and the
     *  cellular pattern came apart into a fine mottle with no polygon in it anywhere. A warp is bounded and local, so
     *  it distorts the cells without moving them. */
    static final double PLATE_WARP=2.6,PLATE_WARP_WAVE=24,PLATE_STRETCH=4.6,PLATE_STRETCH_WAVE=90;
    /** Share of the seam network that stands a block proud as a pressure ridge, and the size of the districts that
     *  decide which.
     *
     *  A SMALL share, and the eye view is why. Every seam of a salar really does stand a little proud -- the crust
     *  grows, has nowhere to go and buckles along every crack, which is what the aerial photographs of Uyuni show from
     *  one side to the other -- but a real pressure ridge is ten or twenty centimetres high and the thinnest thing this
     *  world can build is a whole metre. Raised on most of the network, the first eye view down a pan showed a field
     *  of white cubes standing on the skyline in rows: five times too tall, and a lattice a player can see. So the
     *  SEAM is what carries the polygon everywhere -- the whiter gypsum the brine grows into an open crack, a colour
     *  and not a step -- and the ridge proper stands only where the crust is buckling hardest.
     *
     *  Which districts those are comes from the SULFUR FLATS' warped two-octave blob and not from plain value noise,
     *  because a plain value noise's contour is a rounded square: the render before this one drew the ridged ground as
     *  a scatter of circular patches with clean edges (R168, and the trap {@link SubBiomes#saltFlatCalcite} names). */
    public static final double RIDGE_SHARE=.14,RIDGE_WAVE=44;
    /** Blocks of halite under the plates before the basin's own gypsum begins. */
    public static final int CRUST=3,GYPSUM_BED=3;
    /** The film: the basin's own WATER BALANCE, which is what decides whether a salt pan is wet or dry and is not the
     *  same question as whether its air is damp. The supply is the largest drainage accumulation arriving at any of
     *  the run's cells -- the inflow the model itself routes into the basin -- divided by the number of cells the
     *  basin has to evaporate it off. Over {@link #FILM_SUPPLY} the pan holds a sheet; under it the same climate dries
     *  it to crust.
     *
     *  Read on the run's mean MOISTURE first, and it could not tell the two pans of MEDIUM apart at all: .251 and
     *  .253, so any line put both on the same side of itself. Two basins in the same desert have the same air; what
     *  differs is what drains into them. */
    public static final double FILM_SUPPLY=2.0;
    /** How far a column may stand over the datum and still be crust. Above it the ground is an ISLAND -- the rock the
     *  fill never buried, which every real salar has (Uyuni has Incahuasi) -- and it keeps the country's own biome and
     *  the country's own rock. This is what holds the crust itself to one level: the plane is bounded, so a column
     *  standing thirty metres over the basin's floor comes down fourteen and no further, and painting salt up it would
     *  be painting a hill white. */
    public static final double ISLAND=1.0;

    /** One salar: where it is, how big, the level its floor is drawn to, and whether it holds the film. */
    public record Field(int id,int face,double gx,double gz,double x,double z,double area,int cells,
                        double datum,double rim,double moisture,double supply,double relief,boolean wet) {}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell, 0..1, zero outside every kept field, and the datum of the field the cell belongs to. */
    private final float[] potential,level;
    /** Per cell, whether a kept field is within reach of the mask's warp and interpolation, and whether it is wet. */
    private final boolean[] near,film;
    private final List<Field> fields;
    private final double area;
    private final String census;

    public static Salars of(PlanetModel model) {return model.salars();}

    Salars(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        int sea=config.seaLevel();
        long landCells=0;
        for(int i=0;i<grid.count;i++) if(model.height(i)>sea) landCells++;
        double bar=Math.min(MIN_AREA,MIN_LAND_SHARE*landCells*cellArea);
        boolean[] pan=new boolean[grid.count];
        int[] stage=new int[4];// evaporite floor; runs big enough, high enough, level enough
        // The run is found on the BASIN alone -- the dry evaporite floor and nothing else -- and every other clause is
        // then asked of the whole run. Asked per cell first, as the first pass did, the clauses cut a basin into
        // fragments along their own contours and the area bar then rejected the fragments: measured on seed 847,
        // MEDIUM's 1,040 dry evaporite cells came out as 69 runs of which none reached the bar, while the basins
        // themselves run to 378 cells. A basin is one thing; whether it is high, level and closed is a fact about that
        // thing and not about each of its cells.
        for(int i=0;i<grid.count;i++) {
            if(model.sediment(i)!=Sediment.EVAPORITE.ordinal()||model.height(i)<=sea+1) continue;
            if(model.temperature(i)<=SubBiomes.SALT_FROST||model.moisture(i)>=SubBiomes.ARID) continue;
            stage[0]++;
            pan[i]=true;
        }
        potential=new float[grid.count];level=new float[grid.count];film=new boolean[grid.count];
        int[] basin=new int[grid.count];Arrays.fill(basin,-1);
        int[] run=new int[grid.count];int basins=0;
        var found=new ArrayList<Field>();int small=0,open=0,low=0,rough=0;double keptArea=0;
        for(int i=0;i<grid.count;i++) {
            if(!pan[i]||basin[i]>=0) continue;
            basins++;
            int head=0,tail=0;run[tail++]=i;basin[i]=i;
            while(head<tail) {
                int at=run[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&pan[to]&&basin[to]<0) {basin[to]=i;run[tail++]=to;}
                }
            }
            double runArea=tail*cellArea;
            if(tail<MIN_CELLS||runArea<bar) {small++;continue;}
            stage[1]++;
            // The datum: the low quantile of the run's own heights. A minimum would hang the whole pan off one cell
            // that happens to sit in a gully; the quantile is the floor the lake actually stood on.
            float[] heights=new float[tail];
            for(int k=0;k<tail;k++) heights[k]=model.height(run[k]);
            Arrays.sort(heights);
            double datum=heights[Math.clamp((int)Math.round(DATUM_QUANTILE*(tail-1)),0,tail-1)];
            if(datum<sea+HIGH_FROM) {low++;continue;}
            stage[2]++;
            // LEVEL, asked as the one question the plane actually needs answered: can the fill reach this floor? The
            // share of the basin's own cells that lie inside the plane's own bounds about the datum. Asked as local
            // relief instead -- the clause the first pass borrowed from the yardangs -- it measured the RIM round the
            // basin as well as the floor inside it, and on MEDIUM it rejected every one of the ten basins past the
            // area bar while the floors themselves were level to a few metres. Relief is the right question about a
            // bench and the wrong one about a hole.
            int reachable=0;
            for(int k=0;k<tail;k++) if(heights[k]>=datum-FILL_MOST&&heights[k]<=datum+CUT_MOST) reachable++;
            if(reachable<LEVEL_SHARE*tail) {rough++;continue;}
            // AND the ground inside the cells, not only the cells themselves. A cell is a kilometre across on
            // VERY_LARGE and its height is the average of everything in it: a basin of seven such cells can be level
            // to a metre cell to cell and still hold a sixty-metre hollow that the fill cannot reach. The model's own
            // local relief is the only block-scale statement about a cell that a rule the SAMPLER reads may ask for --
            // a rule that sampled columns here would be asking the sampler for the answer it is being built to give --
            // and it is in METRES, so it is compared against what the plane can actually do rather than against the
            // planet's average. The render that found this: VERY_LARGE's dry pan came out as a patch of plates on the
            // lip of a hollow three quarters of a kilometre across.
            // Read on the run's INTERIOR cells -- the ones whose whole neighbourhood is also basin floor -- because
            // model.relief is the spread across a cell's 3x3 neighbourhood, and every EDGE cell of a closed basin has
            // that basin's own rim in its neighbourhood. Measured over the whole run instead, the four qualifying
            // basins of LARGE read 25 to 60 m of relief, which is the height of their rims and says nothing at all
            // about their floors. A run with no interior cell is judged on the whole of itself, which is the strictest
            // reading available and the right one for a run that small.
            double meanRelief=0;int inner=0;
            for(int k=0;k<tail;k++) {
                int at=run[k];boolean interior=true;
                for(int dz=-1;dz<=1&&interior;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&basin[to]!=i) {interior=false;break;}
                }
                if(!interior) continue;
                meanRelief+=model.relief(at);inner++;
            }
            if(inner==0) {for(int k=0;k<tail;k++) meanRelief+=model.relief(run[k]);inner=tail;}
            meanRelief/=inner;
            if(meanRelief>RELIEF_MOST) {rough++;continue;}
            stage[3]++;
            // Enclosed: the mean height of the ring of cells just outside the run, against the datum.
            double ring=0;int ringCount=0;
            for(int k=0;k<tail;k++) {
                int at=run[k];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to==at||basin[to]==i) continue;
                    ring+=model.height(to);ringCount++;
                }
            }
            double lip=ringCount==0?0:ring/ringCount-datum;
            if(lip<RIM) {open++;continue;}
            // How level and how dry each cell is, kept as the per-cell potential so the mask feathers at the shore.
            // Every cell of a KEPT run carries a full mask. The clauses were asked of the run and the run passed them;
            // a per-cell reading of the same clauses would be asking them twice and answering the second time with a
            // number between nought and one, which is what the first pass did -- and a basin thirty metres over the
            // sea scored .45 on its own floor, under the mask's own edge, so the crust claimed only the flattest
            // corner of a pan the plane had levelled in full.
            double moisture=0;
            double meanX=0,meanZ=0;int onFace=0,face0=grid.face(i);
            for(int k=0;k<tail;k++) {
                int at=run[k];
                potential[at]=1;level[at]=(float)datum;
                moisture+=model.moisture(at);
                if(grid.face(at)==face0) {meanX+=grid.x(at);meanZ+=grid.z(at);onFace++;}
            }
            // The MIDDLE of the run, not its flattest cell: a report that centres a picture on the flattest corner of
            // a pan shows a quarter of the pan and three quarters of the desert beside it. Taken over the cells of one
            // face only, because a run that crosses a cube's face edge has two coordinate systems in it.
            meanX/=Math.max(1,onFace);meanZ/=Math.max(1,onFace);
            int centre=i;double bestD=Double.MAX_VALUE;
            for(int k=0;k<tail;k++) {
                int at=run[k];
                if(grid.face(at)!=face0) continue;
                double d=(grid.x(at)-meanX)*(grid.x(at)-meanX)+(grid.z(at)-meanZ)*(grid.z(at)-meanZ);
                if(d<bestD) {bestD=d;centre=at;}
            }
            // One ring of the ground just outside, at a quarter strength: enough that the mask's own edge band has
            // somewhere to fade out over, and not enough to claim it. Set at .55 the first time, and the claimed area
            // on SMALL came out five times the floor the cells actually hold.
            for(int k=0;k<tail;k++) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(run[k],dx,dz);
                if(basin[to]==i) continue;
                if(potential[to]<=0) {potential[to]=(float)RING;level[to]=(float)datum;}
            }
            moisture/=tail;
            // The film: the basin's own water balance -- what drains in, over the floor that has to evaporate it.
            double inflow=0;
            for(int k=0;k<tail;k++) inflow=Math.max(inflow,model.drainage.accumulation(run[k]));
            double supply=inflow/tail;
            boolean wet=supply>=FILM_SUPPLY;
            if(wet) for(int k=0;k<tail;k++) {
                film[run[k]]=true;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) film[grid.neighbor(run[k],dx,dz)]=true;
            }
            keptArea+=runArea;
            double gx=grid.x(centre),gz=grid.z(centre);
            double[] at=grid.block(grid.face(centre),gx,gz);
            found.add(new Field(found.size(),grid.face(centre),gx,gz,Math.floor(at[0])+.5,Math.floor(at[1])+.5,
                    runArea,tail,datum,lip,moisture,supply,meanRelief,wet));
        }
        fields=List.copyOf(found);
        near=new boolean[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0) continue;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) near[grid.neighbor(i,dx,dz)]=true;
        }
        area=keptArea;
        int wetFields=0;for(var f:fields) if(f.wet()) wetFields++;
        // The head of this line is the siting funnel, one whole number a stage and nothing else in it, because
        // /planet locate reads it to tell a player which stage came up empty (PlanetSites.funnel); everything with a
        // decimal point in it goes after the semicolon, where the refusal clauses are.
        census=String.format(Locale.ROOT,"%d salars from %d dry evaporite cells in %d basins, %d past the area bar, "
                        +"%d in highland, %d level, %d closed; rejected %d small, %d low, %d rough, %d open"
                        +" (%d wet, %d dry, %.3f km2 of floor, bar %.3f km2 or %d cells)",
                fields.size(),stage[0],basins,stage[1],stage[2],stage[3],fields.size(),small,low,rough,open,
                wetFields,fields.size()-wetFields,keptArea,bar,MIN_CELLS);
    }

    public List<Field> fields() {return fields;}
    public double area() {return area;}
    public String census() {return census;}
    public boolean nearCell(int cell) {return near[cell];}
    public double cellPotential(int cell) {return potential[cell];}

    // ---------------------------------------------------------------- the mask
    /** The potential read cubically at a warped point with a two-octave edge on it, so a pan's shore is lobed rather
     *  than the contour of the coarse grid; zero at once where no field is near. */
    private double field(int face,double u,double v) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        if(!near[grid.index(face,(int)Math.round(gx),(int)Math.round(gz))]) return 0;
        double cw=config.cellWidth(),toU=2.0/config.side();
        double reach=Math.min(.55*cw,WARP_MOST),wave=Math.clamp(2.0*cw,150,4*WARP_MOST);
        double wu=u+RegionalTerrain.field(seed^SALT^0x11,config,face,u,v,wave)*reach*toU;
        double wv=v+RegionalTerrain.field(seed^SALT^0x13,config,face,u,v,wave)*reach*toU;
        double base=grid.interpolateCubic(potential,face,wu,wv);
        if(base<=0) return 0;
        double edge=.12*RegionalTerrain.field(seed^SALT^0x17,config,face,u,v,Math.clamp(1.3*cw,120,3*WARP_MOST))
                +.06*RegionalTerrain.field(seed^SALT^0x19,config,face,u,v,54);
        return base+edge*Noise.smooth(Noise.clamp(base*3.5,0,1));
    }
    /** How much of the dune seas' own blown sand survives on a pan's floor: almost none.
     *
     *  A salar is a CEMENTED crust, and loose quartz sand does not lie on one -- the wind takes it off, which is
     *  R272's whole subject, and the pan feeds the dunes downwind of it rather than carrying them. Without this the
     *  sampler laid R170's dunes on the pan before the plane read it, and the plane's own bound left them standing
     *  four blocks proud: the first MEDIUM render showed a level white sheet cut into ribbons by brown dune ridges
     *  running diagonally across it. */
    public static final double SAND_SURVIVES=.05;
    public double sandSurviving(int face,double u,double v) {
        double reach=reach(face,u,v);
        return reach<=0?1:Noise.lerp(1,SAND_SURVIVES,reach);
    }
    /** How strongly this ground is a salar's own floor, 0 to 1. */
    public double strength(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-EDGE)/EDGE_BAND,0,1));
    }
    public double strength(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return strength(p.face(),p.u(),p.v());
    }
    /** How far the planing reaches, 0 to 1: the same field through a wider band, so the pan meets its shore on a slope
     *  and not at a step. */
    public double reach(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-REACH_FROM)/REACH_BAND,0,1));
    }
    /** The datum this ground belongs to, in metres: the level of the nearest cell that HAS one.
     *
     *  Nearest and not interpolated, and that is not a shortcut. A datum is one number for a whole pan, so inside a pan
     *  every cell carries the same value and a nearest read has nothing to step over; outside it the field is zero, and
     *  an interpolation reads those zeros and drags the datum down towards the floor of the world as it nears the
     *  shore. Measured on SMALL, that is exactly what happened: the plane cut fourteen metres -- its whole bound -- out
     *  of the pan's own margin, and the pan came out 38 blocks deep from side to side instead of level. */
    public double datum(int face,double u,double v) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cx=(int)Math.round(gx),cz=(int)Math.round(gz);
        double best=0,bestD=Double.MAX_VALUE;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int to=grid.index(face,cx+dx,cz+dz);
            if(level[to]<=0) continue;
            double d=(cx+dx-gx)*(cx+dx-gx)+(cz+dz-gz)*(cz+dz-gz);
            if(d<bestD) {bestD=d;best=level[to];}
        }
        return best;
    }

    /** The sampler's surface: {@code h} drawn to the pan's own datum. Raises AND cuts, because a lake floor is what
     *  standing water left and standing water does both; bounded by {@link #PLANE_MOST} either way so the rule can
     *  never level a hillside. Inside a pan at full reach the answer is the datum exactly, which is the requirement. */
    public double surface(int face,double u,double v,double h,int sea) {
        double reach=reach(face,u,v);
        if(reach<=0) return h;
        double datum=datum(face,u,v);
        if(datum<=sea+2) return h;
        double target=Noise.clamp(datum,h-CUT_MOST,h+FILL_MOST);
        return Noise.lerp(h,target,reach);
    }

    // ---------------------------------------------------------------- the crust
    /** What a column of a salar's floor is made of. */
    public enum Cover {
        /** The inside of a polygonal plate: the halite crust. */
        PLATE,
        /** The seam between two plates: the whiter gypsum the brine is still growing into the crack. */
        SEAM,
        /** A seam being pushed up by the plates either side: the same gypsum, standing a block proud. */
        RIDGE
    }
    /** The cover at a block column, or null where no salar claims it: the crust is the pan's own level floor and
     *  nothing else. {@code groundY} is the column's own surface, which is what puts the islands outside the claim. */
    public Cover cover(double blockX,double blockZ,double groundY) {
        var p=grid.facePoint(blockX,blockZ);
        double base=strength(p.face(),p.u(),p.v());
        if(base==0) return null; // Even 1.5 * CLAIM_DITHER falls short of CLAIM.
        double strength=base
                +CLAIM_DITHER*Noise.value(seed^SALT^0xC17L,blockX/9.0,0,blockZ/9.0)
                +.5*CLAIM_DITHER*Noise.value(seed^SALT^0xC19L,blockX/3.1,0,blockZ/3.1);
        if(strength<CLAIM) return null;
        double datum=datum(p.face(),p.u(),p.v());
        if(datum<=0||groundY>datum+ISLAND||groundY<datum-ISLAND) return null;
        return plate(blockX,blockZ);
    }
    /** The cover at a block column, reading the column's own height for the caller. */
    public Cover cover(double blockX,double blockZ) {
        return cover(blockX,blockZ,model.column((int)Math.floor(blockX),(int)Math.floor(blockZ)).height());
    }
    /** The polygon pattern alone, without the claim: the two nearest jittered plate centres, and how close the column
     *  stands to being equidistant from them, which is the seam. */
    public Cover plate(double blockX,double blockZ) {
        double spacing=PLATE;
        double wx=blockX+PLATE_WARP*Noise.value(seed^SALT^0x23L,blockX/PLATE_WARP_WAVE,0,blockZ/PLATE_WARP_WAVE)
                +PLATE_STRETCH*Noise.value(seed^SALT^0x27L,blockX/PLATE_STRETCH_WAVE,0,blockZ/PLATE_STRETCH_WAVE);
        double wz=blockZ+PLATE_WARP*Noise.value(seed^SALT^0x25L,blockX/PLATE_WARP_WAVE+31.7,0,blockZ/PLATE_WARP_WAVE-17.3)
                +PLATE_STRETCH*Noise.value(seed^SALT^0x29L,blockX/PLATE_STRETCH_WAVE-11.3,0,blockZ/PLATE_STRETCH_WAVE+41.9);
        double gx=wx/spacing,gz=wz/spacing;
        int cx=(int)Math.floor(gx),cz=(int)Math.floor(gz);
        double first=Double.MAX_VALUE,second=Double.MAX_VALUE;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int px=cx+dx,pz=cz+dz;
            long h=Noise.mix(seed^SALT^0x31L^((long)px*0x9E3779B97F4A7C15L)^((long)pz*0x632BE59BD9B4E019L));
            double jx=px+.5+JITTER*(((h>>>11)*0x1.0p-53)-.5);
            double jz=pz+.5+JITTER*(((Noise.mix(h)>>>11)*0x1.0p-53)-.5);
            double d=Math.hypot(gx-jx,gz-jz)*spacing;
            if(d<first) {second=first;first=d;}
            else if(d<second) second=d;
        }
        double edge=second-first;
        if(edge>=SEAM) return Cover.PLATE;
        // Only a share of the network stands proud. A ridge on every seam would be a net of walls a block high, which
        // is the one thing a dead-level pan must not turn into.
        double push=SulfurDressing.blob(seed^SALT^0x37L,(int)Math.floor(blockX),(int)Math.floor(blockZ),RIDGE_WAVE);
        double bar=(1-RIDGE_SHARE)*1.2-.6;
        return push>bar?Cover.RIDGE:Cover.SEAM;
    }
    /** Whether the pan under a block column holds the film: read off the coarse cells, so a whole basin is wet or a
     *  whole basin is dry and no shoreline is ever drawn across a surface with no slope to hold one. */
    public boolean wet(double blockX,double blockZ) {
        return film[grid.cellAt(blockX,blockZ)];
    }

    // ---------------------------------------------------------------- the biome
    /** R384's claim at a block: a salar's own floor, from a little under the crust to a little over the film, dry land
     *  or the pan's own sheet, off every channel. */
    public boolean claims(int x,int y,int z) {
        // The field is zero outside its coarse mask. Reject the entire vertical
        // column there before a biome lookup can start fine erosion.
        if(fields.isEmpty()||!nearCell(grid.cellAt(x,z))) return false;
        var s=model.column(x,z);
        if(y<s.height()-8||y>s.height()+6) return false;
        // No channel clause: the pan is drawn AFTER the channel grades and buries the bed of anything crossing
        // it, so a column whose channel distance is small is a channel the salar has ended, not a river on it.
        if(s.wetland()>=Wetlands.BIOME_BAR) return false;
        if(Double.isFinite(s.water())&&s.water()>s.height()+1.5) return false;
        if(s.sediment()!=Sediment.EVAPORITE) return false;
        return cover(x,z,s.height())!=null;
    }
}
