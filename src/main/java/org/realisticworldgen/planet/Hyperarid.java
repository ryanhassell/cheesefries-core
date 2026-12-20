package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/** R387. The hyperarid desert: the Atacama. Ground where it effectively never rains and nothing lives on it -- no grass,
 *  no scrub, no soil, just salt-cemented crust, stone pavement and wind-cut rock under the clearest sky in the world.
 *
 *  THE CAUSE, and it is the same cause that makes R388's lomas on the same coast, which is why the two were built
 *  together. A desert this dry is not made by being far from the sea; the Atacama is ON the sea. It is made by two
 *  things at once, and the model computes both:
 *  <ul>
 *  <li>A COLD UPWELLING COAST. The ocean model solves its gyres, takes the divergence of the Ekman transport to find
 *      where deep water rises ({@link OceanCirculation#upwelling}), and carries the resulting thermal anomaly ashore
 *      ({@link OceanCirculation#warmth}, negative over a cold current). {@link PlanetModel} then spends that anomaly
 *      twice -- it cools the land and it cuts the rain the onshore wind delivers -- with the comment that says exactly
 *      what this biome is: "a cold current beside a shore is how a coastal desert happens". Air over cold water holds
 *      little vapour and is stably stratified, so it arrives saturated, lies down as fog (R377, and R388 lives off it),
 *      and rains nothing. Read here as the anomaly itself, and as the RISING WATER that makes it -- the upwelling
 *      field carried off the sea onto the land the same way, normalised against this planet's own coasts by
 *      {@link KelpForests#upwellingScale} so that the kelp forests offshore and the desert ashore are reading ONE
 *      statement about the same water.</li>
 *  <li>A RAIN SHADOW. {@link PlanetModel#orographicLift} negative: air descending the lee of a barrier, warming as it
 *      comes down and taking up water instead of dropping it. Averaged over a fixed physical distance
 *      ({@link #SHADOW_METRES}, through {@link Yardangs#rings}) so the clause reads the COUNTRY'S lee and not one
 *      cell's, and so it asks the same question on a 64 m grid and on a kilometre one.</li>
 *  </ul>
 *  Neither alone is the Atacama: a rain shadow with a warm sea beside it is a dry basin, and a cold coast with no
 *  barrier behind it is a foggy heath. The two multiplied, with the DRYNESS they jointly produce read back off the
 *  model's own moisture field ({@link #DRY_LOW} to {@link #DRY_FULL}, far under the dune seas' {@link Dunes#WET}),
 *  is what makes ground where it does not rain at all. The stored moisture already carries both terms, so reading it
 *  as well is reading the RESULT beside the two causes, which is what stops a cell that is merely cold-coasted or
 *  merely leeward from qualifying. It is read as RAINFALL ({@link #rainfall}): the part of the onshore delivery that
 *  on a cold coast arrives as fog is taken back out, because fog is not rain, and the band it does water is R388.
 *
 *  Three more clauses, each refusing a place this would otherwise take:
 *  <ul>
 *  <li>STABLE GROUND ({@link #FLAT_FROM} to {@link #FLAT_GONE} of the planet's own mean relief): a pavement and a crust
 *      are surfaces left alone for ten thousand years, and a slope that sheds its own debris is never left alone. The
 *      Atacama's ground is the pampa between two ranges, not the ranges.</li>
 *  <li>NOT FROZEN ({@link SubBiomes#SALT_FROST} with {@link Yardangs#FROST_BAND}): a polar desert is dry because it is
 *      cold, and it is a different place with different ground. The Atacama is a cool desert, not an ice one.</li>
 *  <li>NOT A PAN. An evaporite cell is a closed basin the model has already given to the salt flats, the salars, the
 *      soda lakes and the gypsum dunes, and this rule refuses every one of them outright, so those biomes keep their
 *      floors and this one takes the ground BETWEEN them -- which is what the Atacama's pampa actually is.</li>
 *  </ul>
 *
 *  WHAT IT IS MADE OF is decided here too, so the surface pass, the census and the renders read one answer
 *  ({@link #cover}): stone pavement where the wind has swept the fines away and left a close-packed mosaic of varnished
 *  clasts; salt-cemented crust in the hollows where what little moisture there is comes up and evaporates; and bare
 *  rock where neither has formed. The WIND-CUT ROCK is {@link #rib}: low ventifact ribs of the country's own rock,
 *  lying ALONG the wind -- the same {@link Winds} heading R271's yardangs are cut along, so the two agree about the
 *  wind that made them and never contradict each other. A yardang is a ridge carved out of soft lake beds in a closed
 *  basin; a ventifact is a hard rock the same wind has faceted and fluted where it stands, on ground that is not a
 *  basin at all, and the rules are disjoint by the lake beds a yardang field needs ({@link Yardangs#potential}).
 *
 *  Built once per planet from stored cell fields alone and held beside the planet, as {@link Paramos} is. */
public final class Hyperarid {
    /** The ocean's thermal anomaly carried ashore at which a coast starts to count as cold, and at which the clause is
     *  whole. Measured on seed 847 over land cells: the median coastal cell reads -0.012 to -0.033 and the coldest
     *  five per cent -0.09 to -0.23, so a line at -0.10 is a genuinely cold coast on every preset and not a fifth of
     *  them. Negative is cold, so the ramp runs downwards. */
    public static final double COLD_LOW=-.02,COLD_FULL=-.10;
    /** Rising water off the coast, as a share of {@link KelpForests#upwellingScale}, at which the clause starts and is
     *  whole: the same field and the same scale R215's kelp forests read, so the garden in the water and the desert on
     *  the shore are one statement. Carried ashore by {@link #ashore}. */
    public static final double LIFT_LOW=.10,LIFT_FULL=.45;
    /** Descent in the lee at which the rain shadow starts and is whole, averaged over {@link #SHADOW_METRES}. Land runs
     *  a median lift of about +0.01 and a lower quartile of -0.05 to -0.11, so -0.02 is the lee and -0.16 is well
     *  inside it. Negative is descending, so this ramp runs downwards too. */
    public static final double SHADOW_LOW=-.02,SHADOW_FULL=-.16;
    /** How far the lee is averaged over, IN METRES rather than in cells, for {@link Yardangs#FLAT_METRES}'s reason: a
     *  clause written in cells asks a different question of a 64 m grid and a kilometre one. */
    static final double SHADOW_METRES=420;
    /** Moisture at which the ground starts to be hyperarid and at which it fully is. {@link Dunes#WET} is .42, which is
     *  where wind rather than water becomes the agent shaping the ground -- an ordinary hot desert. This is far under
     *  it, because R387 is not a desert, it is the driest ground there is: measured on seed 847, land moisture runs a
     *  median of .53 to .65 and a fifth percentile of .10 to .21, so .28 is the dry tail and .14 is its end. */
    public static final double DRY_LOW=.28,DRY_FULL=.14;
    /** Potential at which the biome claims a column, and how far a block-scale dither moves that line. The dither is
     *  R168's: the contact between dead ground and whatever grows beside it interfingers over a few metres rather than
     *  following the smooth contour of a field.
     *
     *  Set by what R388 needs of it rather than by an area target. At .38 the desert claimed a third of the land within
     *  160 blocks of the average lomas column and a fifth more came up GREEN -- ordinary zoned plains, meadow and
     *  scrub -- and the census said why: seven or eight parts in ten of that green stood INSIDE this rule's own cause,
     *  on the fade of a district the claim had stopped short of. A lomas is only the only green in sight if the
     *  desert takes its own district, so the line is drawn further out along that fade. */
    public static final double CLAIM=.26,CLAIM_DITHER=.11;
    /** Blocks the coarse fields are read off a column, at most, so no edge is a contour between cell centres. */
    public static final double WARP=26;
    /** Cells the maritime factor is allowed to decay to before a cell stops being a COAST's desert at all. The anomaly
     *  is already multiplied by it ({@link OceanCirculation}), so this only stops a far interior cell that inherited a
     *  trace of one from reading as an Atacama. */
    public static final double MARITIME_FLOOR=.06;
    /** Local relief round the cell, as a multiple of the planet's mean relief over land, at which the country stops
     *  being stable ground and at which the clause is gone. Read over {@link Yardangs#FLAT_METRES} through
     *  {@link Yardangs#smoothRelief}, so it asks the same question of a 64 m grid and a kilometre one.
     *
     *  A clause about the GROUND rather than the air, and it belongs here for a physical reason: a stone pavement and a
     *  salt crust are what a surface becomes when it has been left alone for ten thousand years, and a slope steep
     *  enough to shed its own debris is never left alone. Bare mountainside in the same air is bare for a different
     *  reason and is already whatever the mountain is. Added after the first eye-level render, which was taken on a
     *  ridge crest with half the frame empty air, because nothing in the rule preferred a plain -- and the Atacama's
     *  own ground is the pampa between two ranges, not the ranges. */
    public static final double FLAT_FROM=.55,FLAT_GONE=1.35;
    /** How much of its neighbours' mean potential a hyperarid-dry cell inside the district takes where its own clauses
     *  gave it less. See the district fill in the constructor. */
    static final double FILL=.9;

    /** What the ground at a column is made of. */
    public enum Cover {
        /** The stone pavement: one layer of close-packed, wind-sorted, varnished clasts over the rock. */
        PAVEMENT,
        /** The salt-cemented crust: halite and gypsum grown through the fines in a hollow. */
        CRUST,
        /** Bare rock, swept clean, which is what the ribs stand out of. */
        ROCK,
        /** The dune field's own sand, where the model has piled one on this ground: a moving dune is sand and never a
         *  pavement, which is the one surface in the world that has NOT moved for ten thousand years. */
        SAND
    }
    /** Metres of dune the sampler has piled on a column at which the ground is the dune field's sand rather than this desert's
     *  pavement, crust or rock. The first VERY_LARGE render stood a lomas on the flanks of a transverse dune field and
     *  painted every crest as varnished pavement and bare rock, which is a dune that has been standing still since the
     *  last ice age. */
    public static final double DUNE_SAND=1.2;
    /** Wavelengths, in blocks, of the two fields that decide between pavement, crust and bare rock: one that says where
     *  the fines have been swept off, one that says where the salts have come up. Two octaves each, turned off the
     *  block axes, so no contact is a straight line or a lattice (R168). */
    static final double SWEEP=74,SWEEP_FINE=17,SALT=58,SALT_FINE=13;
    /** How much of the ground the crust takes at its commonest, and how much the pavement. Read as bars on the two
     *  fields rather than as shares, so the two vary from district to district instead of paving everything evenly. */
    static final double CRUST_BAR=.55,PAVEMENT_BAR=-.70;
    /** The gradient, rise over run, above which neither a pavement nor a crust forms at all and the ground is the bare
     *  rock of the face. Both are surfaces that take ten thousand years of being LEFT ALONE, and a slope steep enough
     *  to shed its own debris is never left alone -- which is R187's own argument for why soil thins on a hillside,
     *  read here for the two surfaces that replace it.
     *
     *  The oblique render of the first district is what asked for this: on a face steep enough that every column steps
     *  down from the last, the one block of pavement on each column stood alone in grey rock, and four hundred of them
     *  read as brown cubes scattered on a lattice, which is exactly what R168 forbids. On a face the answer is that
     *  there is no pavement there, and that is also the truth. */
    public static final double PAVED_SLOPE=.75;
    /** Inside a crust, how much of it is halite rather than the gypsum it grew out of. The first eye-level render of
     *  this ground was a WHITE SHEET from the lens to the skyline: the crust was halite to the top everywhere it held,
     *  and an Atacama crust is not a salt pan -- it is gypsum and dirty nitrate with chloride growing through it in
     *  streaks, and the pans that ARE white have their own two biomes (R229, R384). So the top block is halite only
     *  where a fine field is strong, and gypsum everywhere else. */
    static final double HALITE_BAR=.34,HALITE_SCALE=11;
    /** The ventifact ribs: the cell a rib is drawn in, how far it may spill past that cell (so no rib sits on the
     *  lattice), and the shortest and longest one, in blocks. A rib is a hard rock the wind has cut back to a keel, so
     *  it is a few blocks of a low wall, not a landform. */
    public static final int RIB_CELL=11,RIB_SPILL=6,RIB_MIN=4,RIB_MAX=12;
    /** Tallest a rib stands out of the pavement, in blocks. */
    public static final int RIB_TALL=4;
    /** How much of the wind's own bearing a rib keeps: a field of ventifacts scatters about the wind rather than lying
     *  exactly along it, because each one is a rock that was already lying some way when the wind found it. */
    static final double RIB_SCATTER=.42;
    /** The outcrop field the ribs stand in: its wavelength in blocks, and the bar over which the ground is an outcrop.
     *  Set so roughly a quarter to a third of the dead ground is outcrop country and the rest open pavement. */
    static final double OUTCROP=150,OUTCROP_BAR=.18;
    private static final long SALT_SEED=0xA7ACA3A_1L;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    /** Per coarse cell: the five clauses' geometric mean (cold coast, rising water, rain shadow, dry, stable ground)
     *  under the frost guard, zero everywhere the ground could not be this desert at all. */
    private final float[] potential;
    /** Normalised upwelling carried inland, also read by the fog belt on this planet. */
    private final float[] lift;
    /** Per cell, whether any cell within the reach of the mask's warp and its cubic read carries potential. */
    private final boolean[] near;
    private final double area;
    private final String census;
    /** Coarse cells whose potential clears the biome's own bar: the count the siting funnel is measured against. */
    private final int strong;

    public static Hyperarid of(PlanetModel planet) {
        var built=planet.derived(Hyperarid.class);
        if(built!=null) return built;
        return planet.deriveOnce(Hyperarid.class,()->new Hyperarid(planet));
    }

    Hyperarid(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        int count=grid.count;
        potential=new float[count];
        lift=ashore(model);
        int rings=Yardangs.rings(model,SHADOW_METRES);
        int[] stage=new int[5];// land, cold coast, rising water, in a rain shadow, hyperarid
        double cellArea=model.config.cellWidth()*model.config.cellWidth()/1e6,kept=0;
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea) continue;
            // A pan is somebody else's: the salt flats, the salars, the soda lakes and the gypsum dunes all stand on
            // an evaporite cell, and this rule takes the ground between them rather than any of their floors.
            if(model.sediment(i)==Sediment.EVAPORITE.ordinal()) continue;
            stage[0]++;
            if(model.circulation.maritime(i)<MARITIME_FLOOR) continue;
            double cold=ramp(-model.circulation.warmth(i),-COLD_LOW,-COLD_FULL);
            if(cold<=0) continue;
            stage[1]++;
            double rising=ramp(lift[i],LIFT_LOW,LIFT_FULL);
            if(rising<=0) continue;
            stage[2]++;
            double shadow=ramp(-lee(model,i,rings),-SHADOW_LOW,-SHADOW_FULL);
            if(shadow<=0) continue;
            stage[3]++;
            double dry=ramp(-rainfall(model,i,cold),-DRY_LOW,-DRY_FULL);
            if(dry<=0) continue;
            double stable=ramp(-Yardangs.smoothRelief(model,i)/Math.max(1e-6,model.typicalRelief),-FLAT_FROM,-FLAT_GONE);
            if(stable<=0) continue;
            double unfrozen=Noise.smooth(Noise.clamp((model.temperature(i)-SubBiomes.SALT_FROST)/Yardangs.FROST_BAND,0,1));
            if(unfrozen<=0) continue;
            stage[4]++;
            // The five clauses as their GEOMETRIC MEAN, which is what R271's yardangs and R383's slot canyons already
            // use and for the same reason: multiplied outright, any one zero is a veto -- which is right -- but four
            // clauses each three-quarters satisfied multiply out to a third, and the first pass of this rule left 47
            // cells of 18,994 over the bar on SMALL when 307 had every clause holding at once. A mean keeps the veto
            // and stops honest yeses reading as a no. The frost guard stays OUTSIDE it, because frozen ground is a
            // different place and not a weaker case of this one.
            potential[i]=(float)(Math.pow(cold*rising*shadow*dry*stable,.2)*unfrozen);
            kept+=potential[i]*cellArea;
        }
        // THE DISTRICT. A hyperarid desert is a country, and a cell inside one that is as DRY as the rest of it is part
        // of it, even where one of the other four clauses dips to nothing -- a windward knoll a cell wide in the lee of
        // a range, or a cell of broken ground in a plain. Multiplied as they stand, those cells were holes, and the
        // census of what a lomas can see said what the holes became: of the ground within 160 blocks of the average
        // band column that would come up green, six to eight parts in ten stood inside this rule's own cause and had
        // been zoned plains, meadow and scrub. So a cell that is itself hyperarid-dry, unfrozen and off every pan takes
        // most of the mean of its neighbours where that is more than its own. Only the DRYNESS is never lent: a cell
        // wetter than the line stays whatever it was, because that is a real edge of the country and not a hole in it.
        float[] filled=potential.clone();
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea||model.sediment(i)==Sediment.EVAPORITE.ordinal()) continue;
            double chill=ramp(-model.circulation.warmth(i),-COLD_LOW,-COLD_FULL);
            if(rainfall(model,i,chill)>DRY_LOW||model.temperature(i)<=SubBiomes.SALT_FROST) continue;
            double sum=0;int n=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int at=grid.neighbor(i,dx,dz);
                if(model.height(at)<=sea) continue;
                sum+=potential[at];n++;
            }
            if(n>0) filled[i]=(float)Math.max(potential[i],FILL*sum/n);
        }
        System.arraycopy(filled,0,potential,0,count);
        kept=0;
        for(int i=0;i<count;i++) kept+=potential[i]*cellArea;
        near=new boolean[count];
        for(int i=0;i<count;i++) {
            if(potential[i]<=0) continue;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) near[grid.neighbor(i,dx,dz)]=true;
        }
        area=kept;
        int strong=0;
        for(int i=0;i<count;i++) if(potential[i]>=CLAIM) strong++;
        census=String.format(Locale.ROOT,
                "%d hyperarid cells from %d land cells off every evaporite pan, %d on a cold coast, "
                        +"%d with cold water rising off them, %d in a rain shadow, %d hyperarid, stable and unfrozen",
                strong,stage[0],stage[1],stage[2],stage[3],stage[4]);
        this.strong=strong;
    }

    /** The rising water off the coast, carried onto the land.
     *
     *  {@link OceanCirculation} already carries its thermal anomaly ashore and says why it must: applied to water only,
     *  a per-cell quantity on one side of the waterline puts a step into the field the sampler then interpolates into
     *  a visible seam. The UPWELLING is not carried ashore there, because nothing on land had asked for it before;
     *  this carries it the same way and for the same reason -- a breadth-first fill from the ocean cells, each land
     *  cell taking the nearest sea's value, multiplied by the model's own {@link OceanCirculation#maritime} so it
     *  decays inland exactly as the anomaly does. Normalised by {@link KelpForests#upwellingScale}, the planet's own
     *  coastal upwelling scale, so this reads against this planet's coasts rather than an absolute divergence. */
    static float[] ashore(PlanetModel model) {
        var grid=model.grid;int count=grid.count,sea=model.config.seaLevel();
        double scale=KelpForests.upwellingScale(model);
        float[] carried=new float[count];int[] queue=new int[count];boolean[] seen=new boolean[count];
        int head=0,tail=0;
        for(int i=0;i<count;i++) if(model.height(i)<=sea) {
            carried[i]=(float)(Math.max(0,model.circulation.upwelling(i))/(scale<=0?1:scale));
            seen[i]=true;queue[tail++]=i;
        }
        while(head<tail) {
            int cell=queue[head++];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(cell,dx,dz);
                if(to==cell||seen[to]) continue;
                seen[to]=true;carried[to]=carried[cell];queue[tail++]=to;
            }
        }
        for(int i=0;i<count;i++) if(model.height(i)>sea) carried[i]*=(float)model.circulation.maritime(i);
        return carried;
    }
    /** The share of the stored moisture that {@link PlanetModel} adds for the onshore wind, and the weights it adds it
     *  with. Copied from its climate pass, where it is one inline expression, and named here so the copy says what it
     *  is a copy of: {@code .16 * maritime * (.55 + .45 * clamp(warmth / .5, -1, 1))}. */
    static final double DELIVERY=.16,DELIVERY_BASE=.55,DELIVERY_WARMTH=.45;
    /** The water a cell actually gets as RAIN: its stored moisture, less the part of the onshore delivery that on a
     *  cold coast arrives as fog.
     *
     *  {@link PlanetModel} gives every coast the moisture its onshore wind delivers, less over a cold current than a
     *  warm one, and says so. On a cold upwelling coast that delivery is exactly R377's fog bank: air saturated over
     *  cold water, stably stratified under an inversion, that lies down on the land and does not rain. The Atacama's
     *  coast is the driest place on Earth while standing in fog most mornings for that reason, and the one strip of it
     *  the fog does water is R388's band. So the delivery is taken back out in proportion to how cold the coast is --
     *  wholly on a fully cold coast, not at all on a warm one -- and what is left is the rain.
     *
     *  Found by the census rather than assumed: after the claim was drawn out and the district's holes filled, a
     *  sixth of the ground a lomas could see still came up green, and most of it was the coastal strip below the band,
     *  wetter than the hyperarid line by about that delivery. */
    static double rainfall(PlanetModel model,int cell,double cold) {
        double delivery=DELIVERY*model.circulation.maritime(cell)
                *(DELIVERY_BASE+DELIVERY_WARMTH*Noise.clamp(model.circulation.warmth(cell)/.5,-1,1));
        return model.moisture(cell)-cold*Math.max(0,delivery);
    }
    /** The orographic lift averaged over {@link #SHADOW_METRES} round a cell: how far the air has been coming DOWN
     *  over the country here, rather than over this one cell. */
    static double lee(PlanetModel model,int cell,int rings) {
        var grid=model.grid;double sum=0;int n=0;
        for(int dz=-rings;dz<=rings;dz++) for(int dx=-rings;dx<=rings;dx++) {sum+=model.orographicLift(grid.neighbor(cell,dx,dz));n++;}
        return sum/n;
    }

    public String census() {return census;}
    /** Coarse cells whose potential clears {@link #CLAIM}. */
    public int strongCells() {return strong;}
    /** Square kilometres of potential kept, weighted: the size of the planet's hyperarid country. */
    public double area() {return area;}
    public double cellPotential(int cell) {return potential[cell];}
    double rising(int cell) {return lift[cell];}
    double rising(CubeProjection.FacePoint point) {
        return grid.interpolateCubic(lift,point.face(),point.u(),point.v());
    }
    public boolean nearCell(int cell) {return near[cell];}

    /** The four clauses at a column, read off the coarse grid at a warped point so no edge is a contour between cell
     *  centres, and broken along its edge by a field that MULTIPLIES it, so nothing the cause gives nothing can be
     *  hyperarid (R168). */
    public double strength(double blockX,double blockZ) {
        var p=warped(blockX,blockZ);
        if(!near[grid.index(p.face(),(int)Math.floor((p.u()+1)*.5*grid.n-.5),(int)Math.floor((p.v()+1)*.5*grid.n-.5))]) return 0;
        double cause=Noise.clamp(grid.interpolateCubic(potential,p.face(),p.u(),p.v()),0,1);
        return cause<=0?0:Math.min(1,cause*edge(blockX,blockZ));
    }
    double edge(double blockX,double blockZ) {
        return 1+.30*field(0xA7AC11L,blockX,blockZ,63,.71)+.15*field(0xA7AC12L,blockX,blockZ,17,2.29);
    }

    /** Whether a column is dry, open ground this desert could be at all: land well above the sea, with no water on it,
     *  off every channel and wetland, and never a salt flat's or a sabkha's column, which are the two places where an
     *  evaporite floor reaches ground this rule would otherwise find.
     *
     *  And never a column whose OWN moisture is past the dune seas' desert line ({@link Dunes#WET}): the claim is drawn
     *  out along the district's fade and filled across its holes, and FogCoastTests caught the result -- a claimed
     *  column wetter than an ordinary desert, on the warped edge of a district over a wetter cell. Whatever the
     *  country round it is, ground that wet is not the driest place on the planet. */
    public boolean candidate(PlanetModel.Sample s) {
        return s.height()>sea+Shores.BERM&&!Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR
                &&s.moisture()<Dunes.WET;
    }
    /** Whether a column is hyperarid desert: the rule the biome source, the surface pass, the census and the renders
     *  all read. The dither is added to the strength rather than to the bar so that a column's answer is one number
     *  everything can print. */
    public boolean desert(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!candidate(s)) return false;
        // The cheap clauses first and the two refusals last: a salt flat's and a sabkha's rules each walk a planet's
        // worth of pans, and almost every column this is asked of has already failed on the mask.
        double cause=strength(blockX,blockZ);
        if(cause<=0||cause+CLAIM_DITHER*field(0xA7AC21L,blockX,blockZ,7,1.07)<CLAIM) return false;
        // R388. The one strip of this coast the fog waters is not dead ground, and that is said HERE rather than left
        // to whichever claim the biome source asks first: the lomas band is refused, so no column is ever both. The
        // band's own rule reads this rule's STRENGTH and never its claim, so there is no circle. Asked before the two
        // evaporite refusals and after the mask, and it costs one height compare on every column over the fog's
        // ceiling, which is nearly all of them ({@link Lomas#candidate}).
        if(Lomas.of(model).lomas(s,blockX,blockZ)) return false;
        return !SubBiomes.saltFlat(model,s,blockX,blockZ)&&!SubBiomes.sabkha(model,s,blockX,blockZ);
    }
    public boolean desert(int blockX,int blockZ) {return desert(model.column(blockX,blockZ),blockX,blockZ);}
    /** The biome's claim at a block: its column is hyperarid and the block is no more than eight under that column's
     *  ground, so a cave beneath keeps the biome the depth parameter or a cave claim gave it. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        // A zero total means no potential anywhere. Checking strongCells instead would miss
        // marginal cells that pass after interpolation, edge noise and dither.
        if(area==0||blockY<=sea+Shores.BERM-8) return false;
        var s=model.column(blockX,blockZ);
        return blockY>=s.height()-8&&desert(s,blockX,blockZ);
    }

    /** What the ground is made of at a column, or null outside the desert. Pavement where the wind has swept the fines
     *  off a stable surface; crust where the ground is a hollow and the salts have come up into it; bare rock where
     *  neither happened. Both fields are two octaves turned off the block axes, so the three cover types interfinger
     *  in patches that wander instead of tiling. */
    public Cover cover(int blockX,int blockZ) {
        var s=model.column(blockX,blockZ);
        return desert(s,blockX,blockZ)?cover(s,blockX,blockZ):null;
    }
    public Cover cover(PlanetModel.Sample s,int blockX,int blockZ) {
        if(dune(s,blockX,blockZ)>=DUNE_SAND) return Cover.SAND;
        if(model.surfaceSlope(blockX,blockZ)>PAVED_SLOPE) return Cover.ROCK;
        // The hollows: how far this column stands below the ground around it, which is where what little water there is
        // goes and where the salt is left when it evaporates. The same four columns the surface pass's slope reads.
        double around=(model.column(blockX+12,blockZ).height()+model.column(blockX-12,blockZ).height()
                +model.column(blockX,blockZ+12).height()+model.column(blockX,blockZ-12).height())/4;
        double salt=.62*field(0xA7AC31L,blockX,blockZ,SALT,.53)+.30*field(0xA7AC32L,blockX,blockZ,SALT_FINE,2.03)
                +Noise.clamp((around-s.height())*.16,-.35,.45);
        if(salt>CRUST_BAR) return Cover.CRUST;
        double sweep=.64*field(0xA7AC41L,blockX,blockZ,SWEEP,1.31)+.28*field(0xA7AC42L,blockX,blockZ,SWEEP_FINE,.19)
                -Noise.clamp(model.surfaceSlope(blockX,blockZ)*1.8,0,.55);
        return sweep>PAVEMENT_BAR?Cover.PAVEMENT:Cover.ROCK;
    }

    /** Metres of wind-blown sand the sampler has laid on a column: R385's aeolian layer, read off the column itself
     *  ({@link PlanetModel.Sample#sand}), so the desert's cover is the ground WITH the dunes on it. Zero off every sand body. */
    public double dune(PlanetModel.Sample s,int blockX,int blockZ) {return s.sand();}
    /** Whether the top of a crust here is halite rather than the gypsum under it: a fine field, so the chloride lies in
     *  streaks and patches through the sulfate instead of sheeting over it. */
    public boolean halite(int blockX,int blockZ) {
        return field(0xA7AC71L,blockX,blockZ,HALITE_SCALE,.97)+.5*field(0xA7AC72L,blockX,blockZ,HALITE_SCALE*.4,2.51)>HALITE_BAR;
    }

    /** One ventifact rib: where it stands, how long, how tall and which way it lies, or null where its cell carries
     *  none. The site is jittered across its own cell and {@link #RIB_SPILL} past it, so neighbouring cells overlap
     *  and two ribs can stand together while a stretch of pavement carries none -- which is what a real ventifact
     *  field does and what a site held inside its cell cannot do (R168). */
    public record Rib(int x,int z,int length,int tall,double heading) {}
    public Rib rib(int cellX,int cellZ) {
        long key=Noise.mix(seed^SALT_SEED^(long)cellX*0x9E3779B97F4A7C15L^(long)cellZ*0xC2B2AE3D27D4EB4FL);
        int span=RIB_CELL+2*RIB_SPILL;
        int x=cellX*RIB_CELL-RIB_SPILL+(int)(Noise.unit(key^1)*span),z=cellZ*RIB_CELL-RIB_SPILL+(int)(Noise.unit(key^2)*span);
        // The outcrop first, because it is two noise reads and it refuses most sites; the desert's own claim reads a
        // column and walks two pans' worth of refusals.
        double outcrop=Noise.smooth(Noise.clamp((.66*field(0xA7AC81L,x,z,OUTCROP,.57)+.34*field(0xA7AC82L,x,z,OUTCROP*.37,2.13)
                -OUTCROP_BAR)/.30,0,1));
        if(outcrop<=0) return null;
        var s=model.column(x,z);
        if(!desert(s,x,z)) return null;
        // A rib is a HARD rock left standing where the wind took the ground round it away, so it stands out of swept
        // ground and never out of the crust, which is soft and growing rather than being cut.
        var under=cover(s,x,z);
        if(under==Cover.CRUST||under==Cover.SAND) return null;
        // And only where the wind is steady enough to have a quarter to cut from: the same field R271 reads, so a
        // district whose wind comes from everywhere carries no aligned rock here either.
        var at=grid.facePoint(x,z);
        double steady=Winds.steadiness(model,at.face(),at.u(),at.v());
        // How many cells carry one: thicker where the desert is strongest, but never scaled off the CLAIM line
        // itself. The first draft drew the density from (strength - CLAIM), and the strength of a claimed column sits
        // just over that line almost everywhere, so the answer was 0.00% of columns -- a feature that existed in the
        // code and generated nowhere, which is exactly what R202 was written about.
        // The wind's steadiness THINS the field rather than gating it, and that is the difference between a ventifact
        // and a yardang: a yardang field needs a year of wind out of one quarter to cut parallel ridges hundreds of
        // metres long, and R271 gates on exactly that. A single stone only needs a wind with a dominant quarter to cut
        // a facet on it, so a district whose wind wanders still carries ribs -- fewer of them, and scattered further
        // off one bearing ({@link #RIB_SCATTER}). Gated on R271's own line instead, the ribs came out at 0.00% of
        // columns on SMALL and 0.29% on MEDIUM: built, and never seen.
        double steadyTerm=.30+.70*Noise.smooth(Noise.clamp((steady-.08)/.32,0,1));
        // And only on an OUTCROP. A ventifact is a hard rock that was already standing proud of the plain when the
        // wind found it, and hard rock breaks the surface in districts -- a ridge of basement, a lava tongue, a bench
        // of cemented conglomerate -- with open pavement between. Strewn evenly at a steady few per cent of the ground,
        // the oblique of MEDIUM's pampa was a plain covered edge to edge in hundreds of pale blocks of one size, which
        // is a stamp and not a landscape. So a slow two-octave field decides where the outcrops are, and a rib is drawn
        // only where it is, thickest in its middle (read at the top of this method).
        double keep=(.45+.40*Noise.clamp((strength(x,z)-CLAIM)/Math.max(1e-6,1-CLAIM),0,1))*steadyTerm*outcrop;
        if(Noise.unit(key^3)>keep) return null;
        int length=RIB_MIN+(int)(Noise.unit(key^4)*(RIB_MAX-RIB_MIN+1));
        // Biased UP the range rather than down it: drawn from the square of a unit draw, five ribs in six stood one
        // block high, and a one-block rib on a flat pavement is a dropped cube rather than a rock the wind has cut.
        int tall=1+(int)(Math.pow(Noise.unit(key^5),.70)*RIB_TALL);
        double heading=Winds.heading(model,x,z)+(Noise.unit(key^6)-.5)*RIB_SCATTER;
        return new Rib(x,z,length,Math.min(tall,RIB_TALL),heading);
    }

    /** How many blocks of wind-cut rock stand on this column, and zero where none.
     *
     *  Asked PER COLUMN rather than laid as a rib at a time, so every block of every rib is put on the ground that
     *  column actually has and none of it can be left standing on air (R168) -- and so a chunk lays exactly the part of
     *  a rib that falls inside it whatever order the chunks are built in. A rib is a KEEL: tallest along its middle and
     *  cut away to nothing at both ends, which is the shape a wind leaves when it has taken the softer rock from
     *  round a hard core, and its width wanders along its length so no two ribs are the same wall. */
    public int ribHeight(int blockX,int blockZ) {
        // A rib sited in cell c can stand anywhere from c*CELL-SPILL to c*CELL+CELL+SPILL and reaches half its length
        // past that, so the cells that could touch this column are the ones this span names. Cutting the scan short
        // loses the far half of every rib that crosses into the next cell, which shows as ribs with their ends bitten
        // off on a chunk boundary.
        int back=RIB_CELL+RIB_SPILL+RIB_MAX,forward=RIB_SPILL+RIB_MAX,best=0;
        for(int cz=Math.floorDiv(blockZ-back,RIB_CELL);cz<=Math.floorDiv(blockZ+forward,RIB_CELL);cz++)
            for(int cx=Math.floorDiv(blockX-back,RIB_CELL);cx<=Math.floorDiv(blockX+forward,RIB_CELL);cx++) {
                var rib=cachedRib(cx,cz);
                if(rib==null) continue;
                double dx=blockX-rib.x(),dz=blockZ-rib.z();
                double cos=Math.cos(rib.heading()),sin=Math.sin(rib.heading());
                double along=dx*cos+dz*sin,across=-dx*sin+dz*cos;
                double half=rib.length()/2.0;
                if(Math.abs(along)>half) continue;
                // Half the rib's width here, which wanders along its length so no rib is a wall of one thickness.
                // Never negative: value noise runs -1 to 1, and the first draft's .55 + .75*noise took the rib away
                // entirely wherever the noise was under -.73.
                double width=1.05+.40*Noise.value(seed^0xA7AC51L,(rib.x()+along)/5.0,0,(rib.z()+along)/5.0);
                if(Math.abs(across)>width) continue;
                // The keel: tallest along the middle and cut down toward both ends, but never to nothing inside its own
                // footprint -- a rib one block tall (which most are) taper-rounded to zero over half its length is a rib
                // half as long as the rule says it is. And LOWER where it is narrow, because a rock cut to a single
                // column four blocks high is a post: the first oblique of the dead ground stood a few of them alone.
                double taper=1-Math.pow(Math.abs(along)/Math.max(1e-6,half),1.7);
                int tall=Math.max(1,(int)Math.round(rib.tall()*taper*Math.min(1,width/1.35)));
                best=Math.max(best,tall);
            }
        return best;
    }
    /** A racy direct-mapped memo of {@link #rib}, because the surface pass asks the same nine cells of every column of
     *  a chunk and a rib's own site costs a column read and two biome refusals. An entry whose key matches IS the
     *  answer; a miss recomputes it, and the answer is deterministic, so a race costs work and nothing else. */
    private record RibHit(long key,Rib rib) {}
    private final RibHit[] ribCache=new RibHit[4096];
    private Rib cachedRib(int cellX,int cellZ) {
        long key=(long)cellX<<32^(cellZ&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0xA7AC61L)&4095);
        RibHit held=ribCache[slot];
        if(held!=null&&held.key()==key) return held.rib();
        Rib made=rib(cellX,cellZ);
        ribCache[slot]=new RibHit(key,made);
        return made;
    }

    private CubeProjection.FacePoint warped(double blockX,double blockZ) {
        double wx=WARP*field(0xA7AC01L,blockX,blockZ,83,.41),wz=WARP*field(0xA7AC02L,blockX,blockZ,83,1.27);
        return grid.facePoint(blockX+wx,blockZ+wz);
    }
    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks, each octave
     *  on its own turn so none shares the lattice's axes or the blocks'. */
    public double field(long salt,double blockX,double blockZ,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^salt,(blockX*c-blockZ*s)/scale,0,(blockX*s+blockZ*c)/scale);
    }
    public PlanetModel model() {return model;}
    public long seed() {return seed;}
    /** The potential field over the coarse grid, for the census, the locate sites and the maps. */
    public float[] potentialField() {return Arrays.copyOf(potential,potential.length);}
    private static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}
}
