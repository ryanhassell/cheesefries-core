package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.List;

/** Bathymetric provinces as a monotone remap of the column's own macro depth.
 *
 * The unstructured model reached the full 111 m budget everywhere (measured median 45-89 m, p95 105 m), so this
 * redistributes that range rather than deepening it: shelves and slopes are cut down from the shore while the
 * over-deep plains are raised, leaving headroom for ridges and trenches. Because every stage is rooted at the
 * macro depth, the whole model is identically zero at the waterline, so beaches and river marine outlets are
 * untouched without a separate coast taper. Structural terms read smoothly interpolated cell fields rather than
 * a nearest-boundary winner, because a lowering term keyed to an argmin prints the flip as a cliff.
 *
 * The named forms each come from the process that makes them, not from a noise field that happens to peak:
 * a rift valley is the medial axis of young spreading crust, a fracture zone the axis of an oceanic transform,
 * a submarine canyon the path a big river's turbidity currents take down the slope, a fan what they drop at the
 * slope's foot, an oceanic plateau the head of a hotspot plume, and a bank the shelf where warm, clear water
 * lets carbonate build. Only the OUTLINE of a bank is a patch field; where banks may occur at all is not. */
public final class OceanFloor {
    // Datums in metres below sea level. The abyssal plain sits well below the knee so only trenches approach it,
    // otherwise most of the ocean saturates at the asymptote and reads as one flat sheet.
    private static final double SHELF=18,SLOPE=24,ABYSS=16,AGE_DEEPENING=8,TRENCH=20,RIDGE=28,KNEE=88,KNEE_RANGE=12;
    /** Macro-depth widths of the slope and of the rise past the shelf break, and where structure may begin. */
    private static final double SLOPE_BAND=26,RISE_BAND=40,GATE_DEPTH=20,GATE_RANGE=25;
    // ---- THE MARGIN'S PROFILE, IN BLOCKS ----
    /** How far out, IN BLOCKS, the shelf runs before it breaks, at a fully active margin and at a fully passive one.
     *
     *  This is the whole of the fix R395's bathymetry report asked for. The profile used to be driven by the MACRO DEPTH
     *  -- the shelf was "shallower than {@link #breadth}", the slope the next 26 metres of it -- and the macro field's
     *  horizontal scale is the plate spacing, which is a share of the planet: (side/2)*sqrt(4/plates), 2896 blocks on
     *  SMALL and 107020 on VERY_LARGE. So the same profile in depth was stretched thirty-seven fold in the blocks a
     *  player, a kelp bed or an ice shelf actually lives in, and the median water five hundred blocks off a coast ran
     *  32 blocks deep on SMALL against 4 on VERY_LARGE. The progress through the profile is a DISTANCE now, measured in
     *  blocks, so the same margin is the same width whichever world size was chosen.
     *
     *  NOT ONE NUMBER EVERYWHERE, which would only be a contour drawn round every coast. Real margins vary by tens of
     *  kilometres and the reason is tectonic: a trailing passive margin carries a wide shelf (the Grand Banks, Patagonia,
     *  the Arctic), an active subducting one has almost none because the trench is right there (Chile, Sumatra). The
     *  {@link #passive} field already knows which is which and already sets the depth the shelf breaks at; it sets the
     *  WIDTH as well now. The invariance is on the block scale and not on the number: a passive margin is about as wide
     *  in blocks on VERY_LARGE as on SMALL, and the spread between passive and active is wide on both. */
    private static final double ACTIVE_RUN=120,PASSIVE_RUN=1100;
    /** THE THIRD MARGIN, and the one the plates know nothing about. A carbonate platform is not a passive margin with
     *  reefs on it: it is its own regime, and it BUILDS THE SHALLOW WATER IT STANDS IN. The factory grows upward about as
     *  fast as the floor beneath it subsides, so the Bahama Banks, the Belize shelf and the Yucatan platform are wide,
     *  flat and shallow whatever the plate under them is doing -- Yucatan sits on a passive margin and Belize beside an
     *  active one, and the two look alike because the carbonate made them and not the tectonics.
     *
     *  The code already knew this and the geometry had not caught up: reefWater is keyed to warm, nutrient-poor water and
     *  not to the passive field at all, which is why the BANK province was being cut out from under the banks when the
     *  margin narrowed and SMALL stopped holding any blue hole. Where the water suits the factory the margin runs WIDE
     *  and breaks SHALLOW, in proportion to how well it suits it, over whatever the plate would otherwise have given. */
    private static final double CARBONATE_RUN=1400,CARBONATE_BREAK=12;
    /** How far from the equator a carbonate platform may stand, in the grid's own latitude (1 is the pole), and how
     *  quickly it fades out past that. About thirty degrees, which is where the real ones stop. */
    private static final double TROPIC_EDGE=.34,TROPIC_FADE=.10;
    /** How far past the break the slope falls, and the rise below it, in blocks. */
    private static final double SLOPE_RUN=450,RISE_RUN=1150;
    /** How much deeper the water gets across the slope and across the rise, in blocks of depth. With a break at
     *  {@link #breadth} (14 active to 40 passive) this puts the foot of the slope near 70 and the basin near 95 at a
     *  median margin, which is the profile a world whose whole ocean column is about 127 blocks can carry. */
    private static final double SLOPE_RISE=43,RISE_RISE=20;
    /** DIAGNOSTIC CONSTANTS. The distance offshore is read off a signed distance field (see {@link #offshore}) and nothing in the rule
     *  searches for the waterline any more. These belong to the legacy search that {@link #offshoreParts} still MIRRORS so that the
     *  report tools can set the field against it and against the truth: the step the macro gradient was measured over, the gentlest
     *  gradient it took a direction from, how far from land and in how many bisection steps it looked for the waterline, and how many
     *  samples {@link #crossing} scans along the ray. */
    private static final double GRAD_STEP=320,FLATTEST=1/4000.;
    private static final double REFINE_RANGE=1400;
    private static final int REFINE_STEPS=8,SCAN_STEPS=8;
    /** Every province term above is a smoothstep, so past its rise the whole remap saturates and the floor
     *  forgets the macro field it was built from — which drew the abyssal plain as one dead-flat sheet at a
     *  single Y. The plain keeps a fraction of whatever depth lay beyond that point, and abyssal hills ride
     *  on top: the real sea floor between a spreading centre and a trench is corrugated, not a table. */
    private static final double PLAIN_GRADE=.22;
    /** Relief of the structural forms in metres. The rift is a notch INSIDE the ridge swell (28 m up, 12 m back
     *  down at the axis), which is the shape of a slow-spreading ridge. The linear forms stand clear of the 16 m
     *  of abyssal hills around them: at 7 m a rift measured deeper than its flanks but could not be seen in a
     *  render. A canyon is cut to about the depth
     *  of the slope it crosses; the plateau and bank tops are depths the floor is flattened toward. */
    private static final double RIFT=12,FRACTURE=12,CANYON=22,FAN=10,PLATEAU_TOP=38;
    /** THE TOP OF A CARBONATE PLATFORM, in metres of water: {@code BANK_TOP} plus or minus {@code BANK_TOP_SWING} over a patch
     *  {@code BANK_TOP_WAVELENGTH} blocks across, because a platform top is a few metres of water and not one plane. Deep
     *  enough that the least water a blue hole will accept ({@link BlueHoles#WATER_MIN}, 2.5) stands over the top with the
     *  finer relief laid on it. Over {@code BANK_EDGE} -- the bank weight at which the platform begins and the weight at
     *  which it is whole -- the platform comes up from the shelf's own profile. */
    private static final double BANK_TOP=6.5,BANK_TOP_SWING=1.5,BANK_TOP_WAVELENGTH=420;
    private static final double[] BANK_EDGE={.05,.25};
    /** The bank weight above which a cell IS a bank, as a province and as a zone. */
    private static final double BANK_PROVINCE=.35;
    /** The old model deepened the whole convergent belt by the full trench depth, which measured 14% of a SMALL
     *  ocean as "trench". The belt now only sags and the depth is kept for the axis. */
    private static final double TRENCH_BELT=6;
    /** Discharge an outlet needs before its turbidity currents cut a canyon; well above a delta's 45, because a
     *  canyon is the mark of a river big enough to keep a conduit open across the whole shelf. */
    private static final double CANYON_FLOW=160;
    /** Wavelength of the patch field that breaks the reef-capable shelf into discrete banks. */
    private static final double BANK_WAVELENGTH=5200;
    public enum Province {LAND,SHELF,SLOPE,RISE,ABYSSAL_PLAIN,RIDGE,RIFT_VALLEY,FRACTURE_ZONE,TRENCH,PLATEAU,BANK,CANYON,FAN}
    private static final Province[] PROVINCES=Province.values();
    /** A canyon traced from a river mouth, and whether it reached the base of the slope to build a fan there. */
    public record Canyon(int outlet,int apex,int cells,boolean fan) {}
    private final long seed;
    private final PlanetGrid grid;
    private final float[] passive,age,structure,plateau,bank,enclosed,coarse,marine,regional;
    /** Per cell: how well the water suits a carbonate factory, reefWater with no patch breakup on it. The BANK field is
     *  this times a patch field, which is right for where a bank stands but wrong for the margin SHAPE: a carbonate
     *  platform is a margin style, not a bump on somebody else's margin. */
    private final float[] carbonate;
    /** Blocks from the macro surface's own waterline, per cell: positive over the sea, negative over the land. See {@link #signedShoreDistance}. */
    private final float[] shoreField;
    /** R216. The spreading axis before widening: 1 on the medial axis of a spreading belt, times the belt's youth. */
    private final float[] spreadingAxis;
    private final byte[] province,zone;
    private final List<Canyon> canyons=new ArrayList<>();
    public OceanFloor(long seed,PlanetGrid grid,PlateSystem tectonics,float[] height,float[] continental,float[] age,byte[] boundary,
                      float[] temperature,OceanCirculation circulation,Drainage drainage,RiverNetwork rivers,float[] regionalHeight) {
        this.seed=seed;this.grid=grid;this.age=age;this.coarse=height;this.regional=regionalHeight;
        int count=grid.count,sea=grid.config.seaLevel();
        // FIRST, because the canyon trace asks the margin how far out the foot of its slope is and the margin's width now
        // depends on this. It needs only the water, which is already in hand, so there is nothing to wait for.
        var rawCarbonate=new float[count];
        for(int i=0;i<count;i++) {
            // SEA ONLY. reefWater reads the circulation's PRODUCTIVITY, which is a statement about a water column and has
            // no meaning over ground, and smooth() then carried whatever a land cell happened to return onto the sea
            // beside it. A hot arid coast reads as ideal reef water -- warm and nutrient-poor -- so the places this was
            // quietly seeding platforms from are the very places real platforms are, which is why it never looked wrong.
            if(height[i]>sea) continue;
            double reef=reefWater(temperature[i],circulation.productivity(i));
            // A MARGIN IS RARER THAN THE HABITAT IT HOSTS. reefWater asks whether a bank or a reef could stand somewhere
            // on a shelf, which is a far weaker question than whether a whole margin is a carbonate platform, and asked
            // as the second it said yes to thirty per cent of every preset's sea. Belize and the Bahamas are a per cent
            // or two of the world's coastline. Two clauses sharpen it, both of them things a platform actually needs:
            // SQUARED, because a platform needs water that is very good and not merely good enough to grow coral on; and
            // TROPICAL, because carbonate platforms do not occur at high latitude at all, whatever the local water is
            // doing -- latitude read from the grid's own expression, which is the one the climate and the circulation use.
            double lat=Math.abs(grid.latitude(i));
            double tropics=Noise.smooth(Noise.clamp((TROPIC_EDGE-lat)/TROPIC_FADE,0,1));
            rawCarbonate[i]=(float)(reef*reef*tropics);
        }
        carbonate=smooth(grid,rawCarbonate);
        // MARINE: is this water the OPEN SEA, as against a hollow behind the coast that happens to lie under sea level?
        // A sea cell with real ocean -- deeper than OCEAN_BAND -- within two cells of it is a margin; a shallow inland
        // basin has none anywhere near it. Only the question of KIND is asked here, and deliberately at cell resolution:
        // the ramp from nothing to a full ocean floor is the profile's own business and happens at the waterline, where
        // the target depth goes to nought regardless.
        var rawMarine=new float[count];
        for(int i=0;i<count;i++) {
            if(height[i]>=sea) continue;
            boolean deep=false;
            for(int dz=-2;dz<=2&&!deep;dz++) for(int dx=-2;dx<=2&&!deep;dx++)
                if(sea-height[grid.neighbor(i,dx,dz)]>OCEAN_BAND) deep=true;
            if(deep) rawMarine[i]=1;
        }
        marine=smooth(grid,smooth(grid,rawMarine));
        shoreField=signedShoreDistance(height,sea);
        double cellWidth=grid.config.cellWidth();
        var rawRidge=new float[count];var rawTrench=new float[count];var rawPassive=new float[count];
        boolean[] spreading=new boolean[count],shearing=new boolean[count];
        int divergent=PlateSystem.Boundary.DIVERGENT.ordinal(),convergent=PlateSystem.Boundary.CONVERGENT.ordinal();
        int transform=PlateSystem.Boundary.TRANSFORM.ordinal();
        for(int i=0;i<count;i++) {
            if(height[i]>grid.config.seaLevel()||continental[i]>.42f) {rawPassive[i]=1;continue;}
            // Young crust rides high at spreading centres; old oceanic crust founders at subduction zones.
            if(boundary[i]==divergent) {rawRidge[i]=(float)Noise.clamp(1-age[i]*1.8,0,1);spreading[i]=rawRidge[i]>.15f;}
            if(boundary[i]==convergent) rawTrench[i]=(float)Noise.clamp((age[i]-.25)/.4,0,1);
            shearing[i]=boundary[i]==transform;
            rawPassive[i]=boundary[i]==PlateSystem.Boundary.PASSIVE.ordinal()?1:0;
        }
        // One neighbourhood pass widens the belts past a single cell and softens their edges before interpolation.
        var ridge=smooth(grid,rawRidge);var trench=smooth(grid,rawTrench);passive=smooth(grid,rawPassive);
        // The axis of a spreading belt is where the crust is youngest and the plates are pulling apart; the
        // medial axis of the belt finds it without a nearest-boundary lookup. Weighted by youth, so an old,
        // barely-active belt has no valley. The same axis of a subducting belt is where the slab bends down,
        // which is the trench proper: a narrow linear low, where the whole belt only sags.
        boolean[] subducting=new boolean[count];
        for(int i=0;i<count;i++) subducting[i]=rawTrench[i]>.15f;
        float[] rawRift=medialAxis(grid,spreading),trenchAxis=medialAxis(grid,subducting);
        for(int i=0;i<count;i++) {rawRift[i]*=rawRidge[i];trenchAxis[i]*=rawTrench[i];}
        spreadingAxis=rawRift.clone();
        // Lines are widened, not averaged: a 3x3 mean leaves a one-cell line at a third of its weight, which
        // measured a 7 m rift as barely 2 m deep.
        var rift=widen(grid,rawRift);var fracture=widen(grid,medialAxis(grid,shearing));trenchAxis=widen(grid,trenchAxis);
        var rawCanyon=new float[count];var rawFan=new float[count];
        traceCanyons(height,drainage,rivers,rawCanyon,rawFan);
        var canyon=widen(grid,rawCanyon);var fan=smooth(grid,rawFan);
        var rawPlateau=new float[count];var rawBank=new float[count];
        int[] offshore=shoreDistance(grid,height,sea,64);
        int clear=(int)Math.max(1,Math.round(500/cellWidth));
        for(int i=0;i<count;i++) {
            if(height[i]>sea) continue;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i),depth=sea-height[i];
            if(continental[i]<=.42f) rawPlateau[i]=(float)Noise.smooth(Noise.clamp((tectonics.plumeHead(face,u,v)-.3)/.35,0,1));
            // THE SAME BREAK DEPTH THE FLOOR WILL ACTUALLY GIVE THIS CELL, and not the siliciclastic one. This gate read
            // breadth(passive) -- up to 40 blocks on a trailing margin -- while the floor under a carbonate margin breaks
            // at CARBONATE_BREAK, which is 12. So a bank could be seeded in water the floor was never going to keep
            // shallow. Two expressions of one quantity that disagreed, and worth closing on its own terms.
            //
            // The weight built here only says WHERE a platform is: the floor over it is brought to platform depth by relief(), which
            // lets the weight decide the extent (saturating over BANK_EDGE) and not the height. Before that, the floor was lifted in
            // proportion to this field's smoothed value, which runs .25 to .4 where banks actually stand, so the lift was partial,
            // and then put straight back to the shelf profile by relief's own guard -- the reason SMALL, MEDIUM and LARGE held no
            // blue hole at all. Tightening this gate would only have removed contributing cells.
            if(depth<5||depth>marginBreak(passive[i],carbonate[i])||offshore[i]<clear) continue;
            double reef=reefWater(temperature[i],circulation.productivity(i));
            if(reef<=0) continue;
            double patch=RegionalTerrain.field(seed+971,grid.config,face,u,v,BANK_WAVELENGTH);
            rawBank[i]=(float)(reef*Noise.smooth(Noise.clamp((patch-.16)/.2,0,1)));
        }
        plateau=smooth(grid,rawPlateau);bank=smooth(grid,rawBank);
        // Channel water keeps its own depth. The shelf remap is a statement about an OPEN margin, and applied to
        // a fjord or a drowned valley it squeezed a 15 m coarse floor to 5 m and a 6 m ria mouth to under a
        // metre, which read as a lake behind a bar. A channel is water with land on BOTH sides of it within two
        // cells along some axis — a strait, an inlet, the mouth of a drowned valley — which a cell on an open
        // coast, with land on one side only, never has. Measured from the stored height alone, so a restored
        // planet derives exactly the same field.
        var rawEnclosed=new float[count];
        int[][] axes={{1,0},{0,1},{1,1},{1,-1}};
        for(int i=0;i<count;i++) {
            if(height[i]>sea) continue;
            int walled=0;
            for(int[] axis:axes) {
                boolean ahead=false,behind=false;
                for(int step=1;step<=2;step++) {
                    ahead|=height[grid.neighbor(i,axis[0]*step,axis[1]*step)]>sea;
                    behind|=height[grid.neighbor(i,-axis[0]*step,-axis[1]*step)]>sea;
                }
                if(ahead&&behind) walled++;
            }
            // One walled axis is enough: along its own length a channel is water both ways.
            rawEnclosed[i]=walled>0?1:0;
        }
        enclosed=smooth(grid,rawEnclosed);
        structure=new float[count];province=new byte[count];zone=new byte[count];
        for(int i=0;i<count;i++) {
            structure[i]=(float)(TRENCH_BELT*trench[i]+TRENCH*trenchAxis[i]-RIDGE*ridge[i]+RIFT*rift[i]+FRACTURE*fracture[i]+CANYON*canyon[i]-FAN*fan[i]);
            // FROM THE SAME QUANTITY THE FLOOR IS BUILT FROM. The provinces used to be cut from the coarse macro DEPTH
            // while the floor under them is now built from the DISTANCE offshore, so a cell could be named shelf while
            // standing in slope water or the reverse -- and everything keyed to province (canyons, trenches, whale falls,
            // brine pools, kelp, shoals) would then place by one truth onto another. Both read offshore() now, with the
            // same runs, so they cannot disagree.
            double out=height[i]>=sea?0:offshore(grid.face(i),grid.u(i),grid.v(i));
            double carb=carbonate[i];
            // A PLATFORM IS SHELF WATER WHEREVER IT STANDS. relief() brings the floor over a bank to platform depth whatever the
            // margin's profile says, so a bank standing past the margin's own run -- an isolated Bahama-style bank out of deep water
            // -- is a few metres of water, and naming its zone SLOPE, RISE or ABYSSAL_PLAIN from the distance made the sediment
            // chain (which reads the zone before the province) lay abyssal ooze on a six metre carbonate top: on LARGE 3 of 991
            // bank cells came out carbonate.
            zone[i]=(byte)(bank[i]>BANK_PROVINCE&&height[i]<=sea?Province.SHELF
                    :classify(height[i],sea,passive[i],carb,out,0,0,0,0,0,0,0,0)).ordinal();
            province[i]=(byte)classify(height[i],sea,passive[i],carb,out,trenchAxis[i],ridge[i],rift[i],fracture[i],plateau[i],bank[i],canyon[i],fan[i]).ordinal();
        }
    }
    private static double breadth(double passive) {return Noise.lerp(14,40,passive);}
    /** How far out the shelf runs before it breaks, in blocks: the plate's own answer carried toward the carbonate
     *  platform's by how well the water suits the factory. ONE definition, read by relief and by classify alike. */
    private static double marginRun(double passive,double carbonate) {
        return Noise.lerp(Noise.lerp(ACTIVE_RUN,PASSIVE_RUN,passive),CARBONATE_RUN,Noise.clamp(carbonate,0,1));
    }
    /** The depth it breaks at, the same way: a carbonate platform stands shallow because the factory keeps it there. */
    private static double marginBreak(double passive,double carbonate) {
        return Noise.lerp(breadth(passive),CARBONATE_BREAK,Noise.clamp(carbonate,0,1));
    }
    /** How well the water overhead suits a carbonate factory: warm, and NUTRIENT-POOR. Fertility is a
     *  disqualifier rather than a help, because reefs do not grow in an upwelling zone — which is why the
     *  productive coasts of a real ocean are fisheries and the barren ones are reefs. The one definition the
     *  banks, the atolls and the carbonate sediment class all read. */
    public static double reefWater(double temperature,double productivity) {
        return Noise.smooth(Noise.clamp((temperature-.2)/.15,0,1))*Noise.smooth(Noise.clamp((.45-productivity)/.12,0,1));
    }
    private static Province classify(float height,int sea,float passive,double carbonate,double out,float trench,float ridge,float rift,float fracture,
                                     float plateau,float bank,float canyon,float fan) {
        if(height>sea) return Province.LAND;
        double depth=sea-height,run=marginRun(passive,carbonate);
        Province p=out<run?Province.SHELF:out<run+SLOPE_RUN?Province.SLOPE
                :out<run+SLOPE_RUN+RISE_RUN?Province.RISE:Province.ABYSSAL_PLAIN;
        // A BANK IS WHEREVER THE PLATFORM STANDS, and the platform makes its own shallow water: relief() brings the floor over
        // the bank weight to platform depth whatever the margin's profile would otherwise have said, so the cell is a bank
        // whether or not the distance field calls it shelf. This was `p==SHELF&&bank>.35`, which asked the MARGIN whether the cell
        // was inside its run -- and the run is in blocks from shore while the bank is a field on coarse cells kept at least five
        // hundred blocks offshore, so on LARGE (341-block cells) the province held ONE cell and on VERY_LARGE none, and every
        // reader of it (Sands, SedimentTransport, BlueHoles' own platform test) lost the platform. Isolated banks standing out
        // of deep water -- the Bahamas are exactly that -- are banks too.
        // MEASURED AND NOT USED, kept so it is not tried again: requiring the carbonate MARGIN here as well as the habitat patch
        // is empty, because the margin is reefWater SQUARED and tropical and the weight is reefWater plain, so a .35 bar on their
        // intersection took BANK from 350 cells to 0 on SMALL and 53 to 0 on MEDIUM.
        if(bank>BANK_PROVINCE) return Province.BANK;
        if(depth<=GATE_DEPTH) return p;
        if(canyon>.6) return Province.CANYON;
        if(fan>.35) return Province.FAN;
        if(trench>.4) return Province.TRENCH;
        if(rift>.4) return Province.RIFT_VALLEY;
        if(ridge>.5) return Province.RIDGE;
        if(fracture>.4) return Province.FRACTURE_ZONE;
        if(plateau>.5) return Province.PLATEAU;
        return p;
    }
    /** Cells on the medial axis of a belt: those at least as far from its edge as every neighbour in the belt.
     *  A belt one or two cells wide is all axis, which is right — there is no flank to leave standing. */
    private static float[] medialAxis(PlanetGrid grid,boolean[] belt) {
        int count=grid.count;int[] distance=new int[count],queue=new int[count];int head=0,tail=0;
        for(int i=0;i<count;i++) {
            if(!belt[i]) continue;
            distance[i]=-1;
            for(int dz=-1;dz<=1&&distance[i]<0;dz++) for(int dx=-1;dx<=1;dx++)
                if(!belt[grid.neighbor(i,dx,dz)]) {distance[i]=1;queue[tail++]=i;break;}
        }
        while(head<tail) {
            int at=queue[head++];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(at,dx,dz);
                if(belt[to]&&distance[to]<0) {distance[to]=distance[at]+1;queue[tail++]=to;}
            }
        }
        float[] axis=new float[count];
        for(int i=0;i<count;i++) {
            if(!belt[i]||distance[i]<0) continue;
            boolean crest=true;
            for(int dz=-1;dz<=1&&crest;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(i,dx,dz);
                if(belt[to]&&distance[to]>distance[i]) {crest=false;break;}
            }
            if(crest) axis[i]=1;
        }
        return axis;
    }
    /** Chebyshev cell distance from the nearest land cell, capped. */
    static int[] shoreDistance(PlanetGrid grid,float[] height,int sea,int cap) {
        int count=grid.count;int[] distance=new int[count],queue=new int[count];int head=0,tail=0;
        for(int i=0;i<count;i++) {if(height[i]>sea) queue[tail++]=i;else distance[i]=cap;}
        while(head<tail) {
            int at=queue[head++];if(distance[at]+1>=cap) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(at,dx,dz);
                if(distance[to]>distance[at]+1) {distance[to]=distance[at]+1;queue[tail++]=to;}
            }
        }
        return distance;
    }
    /** Follows each big river's sediment down the steepest coarse descent from its mouth to the foot of the
     *  slope. The path is the canyon; where it arrives at rise depth the flow spreads and stops, and that lobe
     *  is the fan. A path that never reaches the rise — a river emptying onto a shelf that is still shallow
     *  when the descent runs out — cuts a canyon but builds no fan, because nothing reached deep water. */
    /** Whether a cell lies past the foot of its own slope -- where a turbidity current spreads and drops its fan. The
     *  same distance the floor and the provinces are built from, so the canyon ends where the slope ends. */
    private boolean pastSlope(float[] height,int cell,int sea,float trailing) {
        if(height[cell]>=sea) return false;
        double out=offshore(grid.face(cell),grid.u(cell),grid.v(cell));
        return out>=marginRun(trailing,carbonate[cell])+SLOPE_RUN;
    }
    private void traceCanyons(float[] height,Drainage drainage,RiverNetwork rivers,float[] rawCanyon,float[] rawFan) {
        int count=grid.count,sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        int maxSteps=(int)Math.ceil(Math.min(240,90000/cellWidth));
        var path=new ArrayList<Integer>();
        for(int from=0;from<count;from++) {
            if(height[from]<=sea||!rivers.contains(from)) continue;
            int to=drainage.downstream(from);
            if(to<0||height[to]>sea||drainage.accumulation(from)<CANYON_FLOW/grid.config.riverDensity()) continue;
            path.clear();path.add(to);int at=to;
            // Read off offshore() directly and NOT off zone[], which is not filled until after the canyons are traced.
            for(int step=0;step<maxSteps&&!pastSlope(height,at,sea,passive[at]);step++) {
                int next=-1;double steepest=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int j=grid.neighbor(at,dx,dz);if(j==at) continue;
                    double drop=(height[at]-height[j])/Math.hypot(dx,dz);
                    if(drop>steepest) {steepest=drop;next=j;}
                }
                if(next<0) break;
                at=next;path.add(at);
            }
            boolean fan=pastSlope(height,at,sea,passive[at])&&path.size()>=2;
            for(int cell:path) rawCanyon[cell]=1;
            if(fan) {
                int previous=path.get(path.size()-2);
                double dx=grid.x(at)-grid.x(previous),dz=grid.z(at)-grid.z(previous),length=Math.hypot(dx,dz);
                // A step of more than one cell is a seam or wrap crossing; the fan is then drawn round.
                if(length>1.5||grid.face(at)!=grid.face(previous)) {dx=0;dz=0;length=1;}
                dx/=length;dz/=length;
                double radius=Noise.clamp(Math.sqrt(drainage.accumulation(from))*cellWidth*.1,1500,9000)/cellWidth;
                int span=(int)Math.ceil(radius*1.5)+1;
                for(int oz=-span;oz<=span;oz++) for(int ox=-span;ox<=span;ox++) {
                    // The lobe opens DOWNSLOPE of the apex, the way a fan spreads away from its feeder channel.
                    double along=ox*dx+oz*dz-radius*.45,across=-ox*dz+oz*dx;
                    double r=Math.hypot(along/1.2,across/.8)/radius;
                    if(r>=1) continue;
                    int cell=grid.index(grid.face(at),grid.x(at)+ox,grid.z(at)+oz);
                    if(height[cell]>sea) continue;
                    rawFan[cell]=(float)Math.max(rawFan[cell],1-Noise.smooth(r));
                }
            }
            canyons.add(new Canyon(from,at,path.size(),fan));
        }
    }
    /** A one-cell line widened to a trough that keeps its full weight on the line: half weight on the cells
     *  beside it, a third on the diagonals, so bilinear interpolation between two diagonal line cells still
     *  reads three quarters rather than dipping to a bead. */
    static float[] widen(PlanetGrid grid,float[] line) {
        float[] result=line.clone();
        for(int i=0;i<line.length;i++) {
            if(line[i]<=0) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(i,dx,dz);
                result[to]=Math.max(result[to],line[i]*(dx!=0&&dz!=0?.33f:.5f));
            }
        }
        return result;
    }
    private static float[] smooth(PlanetGrid grid,float[] field) {
        float[] result=new float[field.length];
        for(int i=0;i<field.length;i++) {
            float sum=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) sum+=field[grid.neighbor(i,dx,dz)];
            result[i]=sum/9;
        }
        return result;
    }
    /** How much of this column is sea floor rather than land: 1 over open water, 0 over ground, judged on the
     *  COARSE field, which is what every land/ocean decision in the model already reads. The remap below does
     *  not correct a surface, it REPLACES it -- a column under the waterline becomes seaLevel-target(depth), and
     *  target vanishes as depth does. That is the right model for the sea floor and the wrong one for a hollow
     *  the regional relief cut into land, which it planed off to nothing: measured on LARGE, land columns dipping
     *  below the waterline were cut to a median 3.90 m and only .15 m of that survived, 88% of them ending
     *  shallower than half a block. Flooded, that is a dead-flat pan of water one block deep at exactly Y63,
     *  which is what a lake looked like in game. Gated, an inland hollow keeps the depth the relief gave it and
     *  fills as a pond, while the sea keeps its floor: the coarse ocean is deep (median 88 m on LARGE, 50 m on
     *  SMALL) and only 2.1% and 7.1% of ocean cells respectively lie within the band at all -- the shallow rim
     *  where this remap's own contribution is a metre or so, because target goes to zero there too. */
    private static final double OCEAN_BAND=8;
    /** How far offshore, IN BLOCKS, the remap fades in where the water IS the open sea. */
    private static final double OCEAN_OPEN=40;
    /** Signed correction to the macro surface; zero on land and exactly zero at the waterline. */
    public double relief(int face,double u,double v,double macro) {
        int seaLevel=grid.config.seaLevel();
        if(macro>=seaLevel) return 0;
        // The gate used to fade in over OCEAN_BAND (8) blocks of DEPTH, which is fifty blocks offshore on SMALL and some
        // seven hundred on VERY_LARGE -- so on the big presets the whole nearshore was gated off and kept the flat macro
        // however good the profile above it was. Over water the marine field says is open sea the gate opens as soon as
        // there is water to speak of; over an inland hollow, which has no ocean within two cells, the old depth band
        // still guards it. The waterline stays exactly where it is either way, because the target depth is nought there.
        double coarseHere=grid.interpolate(coarse,face,u,v);
        double depth=seaLevel-macro;
        double out=offshore(face,u,v);
        double ocean=Noise.smooth(Noise.clamp((seaLevel-coarseHere)/OCEAN_BAND,0,1));
        // Over open sea the gate is a DISTANCE and not a depth. Fading it in over eight blocks of depth meant fifty
        // blocks offshore on SMALL and seven hundred on VERY_LARGE, so on a large planet the entire nearshore was gated
        // off and kept the flat macro however right the profile over it was -- the same world-relative mistake one level
        // up. Over an inland hollow, which has no ocean within two cells of it, the old depth band still guards it.
        ocean=Math.max(ocean,grid.interpolate(marine,face,u,v)*Noise.smooth(Noise.clamp(out/OCEAN_OPEN,0,1)));
        if(ocean<=0) return 0;
        // A passive margin carries its shelf much further out than an active one -- in DEPTH, which is where it breaks,
        // and in DISTANCE, which is how far out that is. Both from the same field, so they cannot disagree.
        double trailing=grid.interpolate(passive,face,u,v);
        double carb=grid.interpolate(carbonate,face,u,v);
        double breadth=marginBreak(trailing,carb);
        double run=marginRun(trailing,carb);
        double crust=Noise.clamp(grid.interpolate(age,face,u,v),0,1);
        double target=breadth*Noise.smooth(Noise.clamp(out/run,0,1))
                +SLOPE_RISE*Noise.smooth(Noise.clamp((out-run)/SLOPE_RUN,0,1))
                +(RISE_RISE+AGE_DEEPENING*Math.sqrt(crust))*Noise.smooth(Noise.clamp((out-run-SLOPE_RUN)/RISE_RUN,0,1));
        double inlet=grid.interpolate(enclosed,face,u,v);
        if(inlet>0) target=Noise.lerp(target,depth,inlet);
        // Structure only past the shelf break, so nothing disturbs the surf zone. Trenches, ridges, rift valleys,
        // fracture zones, canyons and fans are all linear in their fields under one gate, so they are summed into
        // one field at creation and cost the sampler a single interpolation.
        double gate=Noise.smooth(Noise.clamp((depth-GATE_DEPTH)/GATE_RANGE,0,1));
        target+=gate*grid.interpolate(structure,face,u,v);
        // Past the province rises the remap has saturated, so carry a share of the remaining macro depth and
        // add abyssal hills. Both are gated past the shelf break and both vanish as depth goes to zero, so
        // the model stays exactly zero at the waterline and the surf zone is untouched.
        target+=PLAIN_GRADE*Math.max(0,depth-breadth-SLOPE_BAND-RISE_BAND);
        // Never shallower than the macro already was where the macro is the shallower of the two: the remap may deepen a
        // margin but it must not raise a sea bed out from under a shoal or a bank that was placed on the old floor.
        // HELD ON THE SHELF, GIVEN UP ACROSS THE SLOPE -- NOT SWITCHED OFF AT {@code run}. The guard stops the structure terms raising the
        // floor out of the shelf profile. It used to end at a hard {@code out<=run}, so at that one distance a structure that raised the
        // floor (a fan, a ridge: -12.5 m of target in the measured case) was suddenly allowed in whole, and the surface stepped by
        // all of it between two samples a metre apart (18.5 m of target to 5.9, an 12.7 m wall of macro surface at LARGE delta 1037).
        // The guard now lets go over the slope's own run.
        double held=1-Noise.smooth(Noise.clamp((out-run)/SLOPE_RUN,0,1));
        if(held>0) target=Noise.lerp(target,Math.max(target,Math.min(depth,breadth*Noise.smooth(Noise.clamp(out/run,0,1)))),held);
        // A CARBONATE PLATFORM IS AN EXTENT, NOT A HEIGHT. The factory that builds it lives in the shallow sunlit water and
        // builds up to the light and stops, so the top of a platform stands in a few metres of water across the WHOLE of its
        // area and drops away at the rim: the Great Bahama Bank is a plateau with a wall, not a dome whose crest depends on
        // how strongly some field fired at its middle. The bank weight therefore decides WHERE the platform is -- it saturates
        // over {@link #BANK_EDGE}, so a cell that is a bank reaches platform depth outright instead of averaging its way
        // towards it -- and the soft edge at the rim is what is left of the weight. This used to lift the floor in PROPORTION to
        // the smoothed weight (target -= weight*(target-BANK_TOP)), which a half-strength cell answered with a half-height
        // platform; and it ran BEFORE the line above, which put the floor straight back to the shelf profile wherever the
        // macro was deeper, so no weight ever lifted a floor past that line's answer at all.
        //
        // After the line above on purpose: this is the one term that may stand the floor SHALLOWER than the macro, and the
        // line above is the guard that forbids exactly that. The shallow gate vanishes as depth goes to zero, so the surf zone
        // and the waterline are untouched; it only ever lifts (min), so a shoal that is already shallower than the platform
        // depth is left alone.
        double banked=grid.interpolate(bank,face,u,v);
        if(banked>0) {
            double extent=Noise.smooth(Noise.clamp((banked-BANK_EDGE[0])/(BANK_EDGE[1]-BANK_EDGE[0]),0,1));
            double top=BANK_TOP+BANK_TOP_SWING*RegionalTerrain.field(seed+977,grid.config,face,u,v,BANK_TOP_WAVELENGTH);
            target=Noise.lerp(target,Math.min(target,top),extent*Noise.smooth(Noise.clamp((depth-2)/6,0,1)));
        }
        // A plateau is a flat-topped high, not a bump: the floor is pulled toward a fixed depth, so the deeper
        // the surrounding plain the taller its margins stand, and the hills below still roughen its top.
        double raised=grid.interpolate(plateau,face,u,v);
        if(raised>0) target-=gate*raised*Math.max(0,target-PLATEAU_TOP);
        // Four scales, not two. The long wavelengths alone gave the plain a gentle regional swell that a
        // player standing on it cannot perceive: measured relief was under 5 m across a 256 m window over
        // four fifths of the deep floor, which still reads as a table. The short terms are what make the
        // floor feel like ground.
        double shortRelief=RegionalTerrain.field(seed+349,grid.config,face,u,v,78);
        target+=gate*(RegionalTerrain.field(seed+331,grid.config,face,u,v,1500)*7
                +RegionalTerrain.field(seed+337,grid.config,face,u,v,520)*4
                +RegionalTerrain.field(seed+347,grid.config,face,u,v,190)*3.5
                +shortRelief*1.8);
        // The final hills and ridges can consume the entire shelf profile, even where the original
        // seafloor lies over 100 blocks down. Clamping that result to zero makes an exposed plain of
        // seabed material. Keep some of the local depth after every uplift term, tending to zero at
        // the waterline and always below the shallowest carbonate platform depth (5 m). Bars, islands,
        // deltas and intertidal mudflats still build on this floor in the later coastal passes.
        // Reuse the finer relief to vary the width of the shoaling zone along the coast, rather
        // than trading the exposed flats for a uniform underwater ledge. Half-depth at 10-30 m.
        target=Math.max(5*depth/(depth+20-10*shortRelief),target);
        // A soft knee keeps the deepest floor clear of the world clamp without printing a flat cut-off plane.
        if(target>KNEE) target=KNEE+KNEE_RANGE*Math.tanh((target-KNEE)/KNEE_RANGE);
        return ocean*(seaLevel-target-macro);
    }
    /** HOW FAR OUT FROM THE WATERLINE a column stands, in blocks, without a distance field to carry.
     *
     *  Near a coast the macro surface is close to a plane, so the distance from the waterline along the steepest descent
     *  is simply the depth divided by the macro field's own gradient -- and that gradient is measured in BLOCKS, which is
     *  what makes the answer preset-invariant however wide the cells are. A coarse cell is 64 blocks on SMALL and 1024 on
     *  VERY_LARGE, so a six-hundred-block shelf is nine cells on one and half a cell on the other; there is no way to
     *  express it on the coarse grid at all, and it has to be derived per column here.
     *
     *  Where the floor flattens out the gradient goes to nothing and the distance would go to infinity, so it is held at
     *  {@link #FLATTEST}: past that the column is basin floor, and how far it is from a shore is not a number the profile
     *  needs. Exactly at the waterline the depth is nought and so is this, which is what keeps the coast where it was. */
    /** HOW FAR EVERY CELL IS FROM THE WATERLINE, in blocks and SIGNED: positive over the sea, negative over the land, and zero where the
     *  macro surface crosses sea level.
     *
     *  A multi-source Dijkstra, eight-connected, each step weighted by the cell's own width so the answer is in BLOCKS on every preset. It
     *  walks through {@link PlanetGrid#neighbor}, which already folds a step across a cube face's edge or round a wrapped seam onto the cell
     *  it physically touches, so the field does not stop at a face edge -- on CUBE the sea continues onto the next face along most of the
     *  coastline.
     *
     *  WHERE IT IS SEEDED IS THE WHOLE POINT. The coast is not halfway between a land cell's centre and a sea cell's. It is where the macro
     *  surface really crosses sea level on the line between the two, found here by bisection, so a sea cell beside land starts at its true
     *  distance from the waterline and the land cell beside it at minus its own. The field is then {@code interpolate}d, and a linear
     *  interpolation of a signed field is ZERO AT THE COAST: the old unsigned field carried nought on land and half a cell on the first sea
     *  cell, so it read a quarter of a cell (16 blocks on SMALL, 256 on VERY_LARGE) at the waterline itself, and a floor built from it
     *  needed a per-column bisection up the macro's gradient to get back to zero -- the search that put walls of tens of metres in the sea
     *  floor (see {@link #offshore}). Where the macro does not cross between the two centres the seed falls back to the nearer centre, which
     *  keeps it continuous rather than halfway.
     *
     *  Only the land cells that touch the sea carry a value (the sea cell's interpolation never reads another). Once, for the whole planet,
     *  and NOT lazily behind a lock: it is built eagerly in the constructor and is a plain float array afterwards. */
    private float[] signedShoreDistance(float[] height,int sea) {
        int count=grid.count;double cw=grid.config.cellWidth();double du=2.0/grid.n;
        float[] d=new float[count];Arrays.fill(d,Float.POSITIVE_INFINITY);
        float[] land=new float[count];
        var queue=new PriorityQueue<double[]>(Comparator.comparingDouble(a->a[0]));
        for(int i=0;i<count;i++) {
            if(height[i]>sea) continue;
            double best=Double.POSITIVE_INFINITY;
            int face=grid.face(i);double u0=grid.u(i),v0=grid.v(i);
            for(int[] sd:SIDES8) {
                int j=grid.neighbor(i,sd[0],sd[1]);
                if(height[j]<=sea) continue;
                double len=cw*(sd[0]!=0&&sd[1]!=0?1.41421356:1);
                double g0=sampleCoarse(face,u0,v0)-sea,g1=sampleCoarse(face,u0+sd[0]*du,v0+sd[1]*du)-sea;
                double t;
                if(g0>=0) t=0; else if(g1<=0) t=1;
                else {
                    double lo=0,hi=1;
                    for(int k=0;k<10;k++) {
                        double mid=(lo+hi)*.5;
                        if(sampleCoarse(face,u0+sd[0]*mid*du,v0+sd[1]*mid*du)-sea>0) hi=mid; else lo=mid;
                    }
                    t=(lo+hi)*.5;
                }
                best=Math.min(best,t*len);
                float inland=(float)((1-t)*len);
                if(land[j]==0||inland<-land[j]) land[j]=-Math.max(inland,1e-3f);
            }
            // Queue the stored distance, just as for later relaxations. If the float rounded down,
            // the unrounded seed would fail the stale-entry check and never reach its neighbours.
            if(best<Double.POSITIVE_INFINITY) {d[i]=(float)best;queue.add(new double[]{d[i],i});}
        }
        var done=new boolean[count];
        while(!queue.isEmpty()) {
            double[] top=queue.poll();int at=(int)top[1];
            if(done[at]||top[0]>d[at]) continue;
            done[at]=true;
            for(int[] sd:SIDES16) {
                int to=grid.neighbor(at,sd[0],sd[1]);
                if(done[to]||height[to]>sea) continue;
                float next=(float)(d[at]+cw*Math.hypot(sd[0],sd[1]));
                if(next<d[to]) {d[to]=next;queue.add(new double[]{next,to});}
            }
        }
        for(int i=0;i<count;i++) {
            if(height[i]>sea) d[i]=land[i];
            else if(!Float.isFinite(d[i])) d[i]=(float)(cw*grid.n);
        }
        return d;
    }
    /** The eight neighbours and the eight knight's moves: a path of these is within 2% of straight, where eight neighbours alone
     *  are within 8% and draw the distance's contours as octagons. */
    private static final int[][] SIDES16={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1},{2,1},{2,-1},{-2,1},{-2,-1},{1,2},{1,-2},{-1,2},{-1,-2}};
    private static final int[][] SIDES8={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
    /** How far from the waterline this column stands, in blocks. For the report tools and the shore tests, and the one number the floor is built from. */
    public double offshoreBlocks(int face,double u,double v) {return offshore(face,u,v);}
    /** DIAGNOSTIC ONLY, read by {@code BathymetryReportMain}; nothing in the mod reads it. Returns, in order: the signed field (negative
     *  over land); the distance offshore the floor is built from; the LEGACY scanned crossing ({@link #crossing}); the macro gradient's
     *  length; the legacy probe's height above sea level at {@link #REFINE_RANGE}; zero (the legacy blend weight, gone); the distance
     *  offshore again; the legacy crossing again; and last the legacy UNBOUNDED bisection up the macro's gradient, which is what the
     *  rule was built from until the signed field replaced it. The last two are there so a report can set the field against what it
     *  replaced and against {@link #waterlineDistance}. */
    public double[] offshoreParts(int face,double u,double v) {
        double field=grid.interpolate(shoreField,face,u,v),out=Math.max(0,field);
        double step=2*GRAD_STEP/grid.config.side();
        double hx=(sampleCoarse(face,u+step,v)-sampleCoarse(face,u-step,v))/(2*GRAD_STEP);
        double hz=(sampleCoarse(face,u,v+step)-sampleCoarse(face,u,v-step))/(2*GRAD_STEP);
        double len=Math.hypot(hx,hz);
        double side=grid.config.side(),sea=grid.config.seaLevel();
        double raw=Double.NaN,always=Double.NaN,reach=Double.NaN;
        if(len>0) {
            double dx=hx/len,dz=hz/len;
            reach=macroAt(face,u,v,dx,dz,REFINE_RANGE,side)-sea;
            always=crossing(face,u,v,dx,dz,side,sea);
            raw=out;
            if(len>FLATTEST&&reach>0) {
                double lo=0,hi=REFINE_RANGE;
                for(int i=0;i<REFINE_STEPS;i++) {
                    double mid=(lo+hi)*.5;
                    if(macroAt(face,u,v,dx,dz,mid,side)>sea) hi=mid; else lo=mid;
                }
                raw=(lo+hi)*.5;
            }
        }
        return new double[]{field,out,always,len,reach,0,out,always,raw};
    }
    /** DIAGNOSTIC ONLY, read by {@code BathymetryReportMain}'s {@code agree} mode; nothing in the mod reads it. The distance
     *  from a column to the NEAREST point where the macro surface crosses sea level, in blocks, capped at
     *  {@link #REFINE_RANGE}: the truth that both {@code far} and {@code near} are estimates of, found directly. Seventy-two
     *  rays, each marched in eight-block steps to the first crossing and bisected there, keeping the shortest. It is not a
     *  runtime tool -- thirteen thousand macro samples a column -- and it can miss a feature narrower than the gap between
     *  rays far out, which is why it is only asked of columns the report samples. It reads the SAME surface the bisection
     *  does, so the two cannot disagree about where the waterline is. */
    public double waterlineDistance(int face,double u,double v) {
        double side=grid.config.side(),sea=grid.config.seaLevel(),best=REFINE_RANGE;
        for(int k=0;k<72;k++) {
            double a=k*Math.PI/36,dx=Math.cos(a),dz=Math.sin(a);
            for(double d=8;d<best;d+=8) {
                if(macroAt(face,u,v,dx,dz,d,side)>sea) {
                    double lo=d-8,hi=d;
                    for(int i=0;i<4;i++) {
                        double mid=(lo+hi)*.5;
                        if(macroAt(face,u,v,dx,dz,mid,side)>sea) hi=mid; else lo=mid;
                    }
                    best=Math.min(best,(lo+hi)*.5);
                    break;
                }
            }
        }
        return best;
    }
    /** The gentlest macro gradient the refinement will still take a direction from, for the diagnostic above. */
    public static double flattest() {return FLATTEST;}
    /** How far from land, in blocks, the refinement runs at all, for the diagnostic above. */
    public static double refineRange() {return REFINE_RANGE;}
    /** HOW FAR OUT FROM THE WATERLINE a column stands, in blocks: a read of the signed distance field ({@link #signedShoreDistance}),
     *  and nothing else.
     *
     *  Takes no DEPTH, and does no SEARCH. It used to find the waterline per column by bisecting up the macro's own gradient and blending
     *  the answer with the field's; that search is a hard-decision function of position (a ray that crosses a bay hits one waterline or
     *  another, and which one flips between neighbouring blocks) and the floor is built from the distance, so the flip was a wall. A
     *  bound on how far the search could stand from the field (384 blocks) removed most of them and left a tail: a distance may be
     *  believed up to the bound and still step by the bound between two blocks. Measured at the sources (NOTES-ocean-margin.md, "THE
     *  SHORE WALLS"): at the worst SMALL coast the bisection read 473 blocks at one block and 1222 at the next, against a field that read 73
     *  and 74, and the bound's fade turned that into a 45 m step in the sea floor.
     *
     *  A distance to a set cannot change by more than the ground covered, so the rule is now a distance. The field is seeded where the macro
     *  really crosses sea level, which is what the search was there to recover, so the waterline is where the macro puts it and no
     *  per-column work is needed. Clamped at nought, because just seaward of the macro's waterline the interpolation can read a block or
     *  two on the land side of its own zero. */
    private double offshore(int face,double u,double v) {
        return Math.max(0,grid.interpolate(shoreField,face,u,v));
    }
    /** How far up the macro's own gradient its surface crosses sea level, in blocks, capped at {@link #REFINE_RANGE}.
     *
     *  NOT READ BY THE RULE. This is the replacement for the two hard gates in {@link #offshore}, built and measured
     *  and then NOT adopted, for the reason written out there: it halves the terrace at the shore and costs SMALL its
     *  ice shelf. {@link #offshoreParts} reports it beside the field, so it stays rather than being deleted and rebuilt by whoever
     *  picks the item up.
     *
     *  SCANNED and then bisected, rather than bisected on the assumption that the ray is monotone. The ray is not: the
     *  macro can rise over sea level and dip back under it inside the range, so testing one far sample both misses
     *  nearer land and flickers with the dips. Scanning out for the first interval that brackets the waterline finds
     *  the NEAREST crossing, needs no precondition at all, and returns REFINE_RANGE when there is no crossing -- which
     *  is the continuous limit of a crossing leaving the range, so the answer does not step as land moves away. */
    private double crossing(int face,double u,double v,double dx,double dz,double side,double sea) {
        double lo=0,hi=REFINE_RANGE;boolean bracketed=false;
        for(int i=1;i<=SCAN_STEPS;i++) {
            double to=REFINE_RANGE*i/(double)SCAN_STEPS;
            if(macroAt(face,u,v,dx,dz,to,side)>sea) {hi=to;bracketed=true;break;}
            lo=to;
        }
        if(!bracketed) return REFINE_RANGE;
        for(int i=0;i<REFINE_STEPS;i++) {
            double mid=(lo+hi)*.5;
            if(macroAt(face,u,v,dx,dz,mid,side)>sea) hi=mid; else lo=mid;
        }
        return (lo+hi)*.5;
    }
    /** The coarse surface a given number of blocks along a direction from a column. */
    private double macroAt(int face,double u,double v,double dx,double dz,double blocks,double side) {
        return sampleCoarse(face,u+2*dx*blocks/side,v+2*dz*blocks/side);
    }
    /** The coarse surface a little either side of a column, kept inside the face so a gradient taken at the very edge of
     *  a cube face reads that face rather than falling off it. */
    private double sampleCoarse(int face,double u,double v) {
        // THE SAME SURFACE THE MACRO IS DRAWN FROM, which is not the same thing as the coarse height. PlanetModel hands
        // relief interpolateCubic(height) LESS interpolateCubic(regionalHeight); this read a plain interpolate of height
        // alone, so the waterline it bisected for belonged to a different field from the depth it was measuring -- a coast
        // that does not exist. The waterline the world actually has is the sampler's, which is what Shores.at reads and so
        // what every beach and coastal biome is placed off; PlanetModel's own note on macroSurface says THIS surface finds
        // the same water as the full one, because RegionalTerrain calms the coast band to nearly nothing. So this is the
        // sampler's waterline without calling back into the sampler, which would be a cycle: relief is part of it.
        // AND NOT CLAMPED TO THE FACE. u and v were held inside [-1,1] here, which is what BOUNDED wants -- PlanetGrid.index
        // clamps x and z for that topology anyway -- but WRAPPED folds with floorMod and CUBE unfolds with CubeAtlas.fold,
        // and clamping pinned every probe at the seam instead of letting the grid carry it across. So on exactly the two
        // topologies whose shelves are still wrong, the gradient probe and the bisection below stopped dead at a face
        // edge. Passed through, index() does the right thing on all three, and the overshoot is bounded: the furthest
        // either ever reaches is REFINE_RANGE, which is a sixth of a face even on SMALL.
        return grid.interpolateCubic(coarse,face,u,v)-grid.interpolateCubic(regional,face,u,v);
    }
    /** The bed under a proposed coastal deposit, on the same macro surface used to site deltas. */
    double bed(int face,double u,double v) {
        double macro=sampleCoarse(face,u,v);
        return macro+relief(face,u,v,macro);
    }
    /** The bathymetric province of a coarse cell, for the systems downstream that deposit, grow or live on it. */
    public Province province(int cell) {return PROVINCES[province[cell]];}
    /** The depth zone alone — land, shelf, slope, rise or abyssal plain — before any structure is laid over it. */
    public Province zone(int cell) {return PROVINCES[zone[cell]];}
    /** Bank weight under a cell, 0..1; the carbonate factory's footprint. */
    public float bank(int cell) {return bank[cell];}
    /** R216. How much a cell is the axis of a spreading ridge, 0..1: the one-cell medial line of young oceanic crust at a
     *  divergent boundary, weighted by that crust's youth, so a young, fast ridge reads near 1 and an old, barely active belt
     *  fades out. The rift valley is this line widened; the hydrothermal vent fields sit on the line itself. */
    public float spreadingAxis(int cell) {return spreadingAxis[cell];}
    public float passiveMargin(int cell) {return passive[cell];}
    /** How well a cell's water suits a carbonate factory, 0..1: reefWater with no patch breakup, which is what decides
     *  whether the MARGIN is a carbonate platform rather than merely whether a bank could stand on it. */
    public float carbonateMargin(int cell) {return carbonate[cell];}
    /** How far out this cell's margin runs before it breaks, in blocks: the width the shelf actually has here, which
     *  is tectonic (active about {@link #ACTIVE_RUN}, passive {@link #PASSIVE_RUN}) and wider again over a carbonate
     *  platform. Exposed because a per-coast assertion has to ask how wide the margin IS before it can ask what the
     *  water does inside it -- a fixed distance would be the preset-relative mistake all over again. */
    public double marginRunAt(int cell) {return marginRun(passive[cell],carbonate[cell]);}
    /** The depth this cell's margin breaks at, in blocks, for the same reason. */
    public double marginBreakAt(int cell) {return marginBreak(passive[cell],carbonate[cell]);}
    /** How much a water cell is a channel between two shores, 0..1. */
    public float channel(int cell) {return enclosed[cell];}
    public List<Canyon> canyons() {return List.copyOf(canyons);}
}
