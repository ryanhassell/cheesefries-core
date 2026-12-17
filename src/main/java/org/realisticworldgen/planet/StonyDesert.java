package org.realisticworldgen.planet;

import java.util.*;

/** SURFACE-1, wave 1, no. 3. The stony desert: reg, hamada and gibber plain -- a flat country paved with dark, polished stones over
 *  pale ground, cut by dry washes and strewn with wind-faceted boulders. It is the commonest desert on Earth (the Sahara is a fifth sand
 *  and the rest this), and this mod removed its sand seas without putting it back.
 *
 *  THE CAUSE. A stony desert is what is left when the wind has taken the fine part of a hard, dry ground away. Every clause is a
 *  field the model already holds and they are MULTIPLIED, so no one carries a cell alone:
 *  <ul>
 *  <li>DESERT COUNTRY ({@link DesertDunes#cellField}): the same arid, warm, unfrozen, gentle ground, off every channel, lake and evaporite
 *      pan, that the dune seas are drawn from. It is read from the dunes' own field and not from a copy of its clauses, so the two
 *      cannot drift apart.</li>
 *  <li>NOT THE SAND ({@link DesertDunes#cover}): the dunes' own sand cover decides which parts of a desert are dune fields, and
 *      the stony desert is its complement, the bare floor between them. At a column it is also refused wherever the sampler has
 *      laid any wind-blown sand ({@link PlanetModel.Sample#sand}), so a column is dune sand or stony floor and never both.</li>
 *  <li>HARD ROCK ({@link #RESIST_LOW} to {@link #RESIST_FULL} on {@link RockStrength#resistance}, and the cell's own surface bed one of
 *      {@link #LAG}): only a hard, jointed rock sheds the cobbles and gravel a pavement is made of, and a plain of them is what the wind
 *      is left with once it has taken the sand and the dust. A soft bed breaks to sand and becomes dunes or a yardang field, which have
 *      their own rules, and the sandstones belong to the slot canyons and the red-bed hills.</li>
 *  <li>THE WIND ({@link Winds#speed}, the pressure field's own): {@link #WIND_LOW} to {@link #WIND_FULL} metres a second. Deflation is
 *      the wind lifting what can be lifted, and a calm desert keeps its fines and its soil. Read with the heading
 *      ({@link Winds#heading}) for the wind-faceted boulders, which lie with their long axis along it and are planed on the windward side.</li>
 *  </ul>
 *  and three refusals, so that it never takes ground another rule has: the hyperarid desert's ({@link Hyperarid}, whose coast is dead
 *  ground with its own pavement), an oasis's pond and green ({@link Oases}), and the shore.
 *
 *  Read at a column from the coarse potential at a point warped by up to {@link #WARP} blocks and broken along its edge by a fine field
 *  that MULTIPLIES it, so nothing the cause gives nothing can hold a stone and the outline is neither a contour between cell centres nor
 *  the line where one clause ends (R168).
 *
 *  Not terrain in the sampler's sense: the sampler never reads it. The biome source names the ground ({@link #claims}), the generator lays
 *  the pavement, the washes and the boulders after the surface pass, and the report reads the same answers. Built once per planet. */
public final class StonyDesert {
    /** Rock resistance at which a rock is hard enough to shed a pavement's clasts, and at which it is wholly so. */
    public static final double RESIST_LOW=.46,RESIST_FULL=.62;
    /** Wind speed in metres a second at which deflation begins to keep the fines off the ground, and at which it takes them all. */
    public static final double WIND_LOW=3.0,WIND_FULL=7.0;
    /** How far the potential is read from, in blocks, and the least value at which a column is stony desert. */
    public static final double WARP=60,BAR=.22;
    /** The grade (rise over run, three blocks each way) at which a plain's stones begin to creep downhill, and at which none stay. */
    public static final double SLOPE_LOW=.10,SLOPE_GONE=.34;
    public static final int SLOPE_REACH=3;
    /** The beds that shed a pavement: massive, jointed (including the union's dolomite), and not a sandstone. */
    public static final EnumSet<Lithology.Unit> LAG=EnumSet.of(Lithology.Unit.GRANITE,Lithology.Unit.DIORITE,Lithology.Unit.ANDESITE,
            Lithology.Unit.GNEISS,Lithology.Unit.DEEPSLATE,Lithology.Unit.BASALT,Lithology.Unit.DOLERITE,Lithology.Unit.LIMESTONE,
            Lithology.Unit.BRECCIA,Lithology.Unit.DOLOMITE);
    /** Blocks over the sea under which a column is the shore's, never a desert's. */
    public static final int SHORE_CLEAR=14;
    /** What a column is: a dark polished stone, the pale ground between the stones, or the floor of a dry wash. */
    public enum Cover {STONE,PALE,WASH}
    private static final long SALT=0x57_0A_DE5L;

    private final PlanetModel model;
    private final float[] potential;
    private final int cells;
    private final String census;

    public static StonyDesert of(PlanetModel model) {
        var built=model.derived(StonyDesert.class);
        if(built!=null) return built;
        return model.derive(StonyDesert.class,new StonyDesert(model));
    }

    StonyDesert(PlanetModel model) {
        this.model=model;var grid=model.grid;
        potential=new float[grid.count];
        var dunes=DesertDunes.of(model);
        int country=0,hard=0,windy=0,any=0;
        for(int i=0;i<grid.count;i++) {
            double c=dunes.cellField(i);
            if(c<=DesertDunes.FLOOR) continue;
            // The dunes' field is blurred over the coast; a cell under the sea or in the shore's margin holds none of this.
            if(model.height(i)<=model.config.seaLevel()+SHORE_CLEAR) continue;
            country++;
            double bare=bare(model,i);
            if(bare<=0) continue;
            hard++;
            double wind=wind(model,i);
            if(wind<=0) continue;
            windy++;
            double p=Math.min(1,c*3)*bare*wind;
            potential[i]=(float)p;
            if(p>BAR) any++;
        }
        cells=any;
        census=String.format(Locale.ROOT,"%d cells in stony desert country (%d cells of desert country, %d on hard shedding rock, %d under a deflating wind)",any,country,hard,windy);
    }

    /** Hard rock that sheds a pavement: the resistance ramp times whether the cell's own surface bed is one that does. */
    public static double bare(PlanetModel model,int cell) {
        double hard=Noise.smooth(Noise.clamp((model.rockStrength().resistance(cell)-RESIST_LOW)/(RESIST_FULL-RESIST_LOW),0,1));
        if(hard<=0) return 0;
        var grid=model.grid;
        var unit=model.lithology.profile(cell,grid.face(cell),grid.u(cell),grid.v(cell)).at(model.height(cell)-6);
        return LAG.contains(unit)?hard:0;
    }
    /** The wind's deflating power at a cell, 0 to 1. */
    public static double wind(PlanetModel model,int cell) {
        var grid=model.grid;
        return Noise.smooth(Noise.clamp((Winds.speed(model,grid.face(cell),grid.u(cell),grid.v(cell))-WIND_LOW)/(WIND_FULL-WIND_LOW),0,1));
    }
    public double cellPotential(int cell) {return potential[cell];}
    public int cells() {return cells;}
    public String census() {return census;}

    /** The stony desert's weight at a column, 0 to 1 (0 under {@link #BAR}). */
    public double weight(PlanetModel.Sample s,double blockX,double blockZ) {
        if(cells==0) return 0;
        int sea=model.config.seaLevel();
        if(s.height()<=sea+SHORE_CLEAR||Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return 0;
        // Never a column the dune seas have put sand on, nor one with any wind-blown sand at all: sand and stony floor are the two
        // halves of one desert and a column is one or the other.
        if(s.sand()>=SAND_FREE) return 0;
        var grid=model.grid;
        double wx=blockX+WARP*Noise.value(model.seed^SALT,blockX/260.0,0,blockZ/260.0)+WARP*.35*Noise.value(model.seed^(SALT+1),blockX/83.0,0,blockZ/83.0);
        double wz=blockZ+WARP*Noise.value(model.seed^(SALT+2),blockX/260.0+9,0,blockZ/260.0-3)+WARP*.35*Noise.value(model.seed^(SALT+3),blockX/83.0+4,0,blockZ/83.0+6);
        var p=grid.facePoint(wx,wz);
        double base=grid.interpolate(potential,p.face(),p.u(),p.v());
        if(base<=0) return 0;
        // The bare floor between the dunes: one minus the sand cover, read at the column.
        var at=grid.facePoint(blockX,blockZ);
        double bareFloor=1-DesertDunes.of(model).cover(at.face(),at.u(),at.v());
        double ragged=.55+.9*(.5+.5*(.6*Noise.value(model.seed^(SALT+4),blockX/47.0,0,blockZ/47.0)+.4*Noise.value(model.seed^(SALT+5),blockX/17.0,0,blockZ/17.0)));
        double w=base*ragged*(.35+.65*bareFloor);
        if(w<=BAR) return 0;
        // A reg and a hamada are FLAT: the grade of the ground under this column, four columns three blocks out.
        int gx0=(int)Math.floor(blockX),gz0=(int)Math.floor(blockZ);
        double sx=(model.column(gx0+SLOPE_REACH,gz0).height()-model.column(gx0-SLOPE_REACH,gz0).height())/(2.0*SLOPE_REACH);
        double sz=(model.column(gx0,gz0+SLOPE_REACH).height()-model.column(gx0,gz0-SLOPE_REACH).height())/(2.0*SLOPE_REACH);
        w*=1-Noise.smooth(Noise.clamp((Math.hypot(sx,sz)-SLOPE_LOW)/(SLOPE_GONE-SLOPE_LOW),0,1));
        if(w<=BAR) return 0;
        // The three refusals, last because they are the dear ones: the hyperarid desert's ground, an oasis's, and the dunes' own claim.
        int bx=(int)Math.floor(blockX),bz=(int)Math.floor(blockZ);
        if(Hyperarid.of(model).strength(blockX,blockZ)>0) return 0;
        if(Oases.of(model).claims(bx,(int)Math.floor(s.height()),bz)) return 0;
        return Math.min(1,(w-BAR)/(1-BAR)*1.5);
    }
    /** The sand a column may carry and still be the stony floor: well under the dune biome's own bar ({@link DesertDunes#BIOME_SAND}). */
    public static final double SAND_FREE=.05;
    /** The biome claim at a block (a quart's centre): from a little under the ground to a little over the tallest boulder. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(cells==0) return false;
        var s=model.column(blockX,blockZ);
        return y>=s.height()-8&&y<=s.height()+MAX_BOULDER+6&&weight(s,blockX,blockZ)>0;
    }
    /** The tallest a wind-faceted boulder stands over the ground, in blocks. */
    public static final int MAX_BOULDER=3;
    /** Whether a coarse cell can reach stony desert: potential in it or within two cells of it. */
    public boolean reaches(double blockX,double blockZ) {
        if(cells==0) return false;
        var grid=model.grid;int c=grid.cellAt(blockX,blockZ);
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) if(potential[grid.neighbor(c,dx,dz)]>0) return true;
        return false;
    }

    // ---- What a column is made of: pure functions of the planet and the column ----
    /** The share of the ground a stone covers at this weight: a thin scatter at the edge of the country and a close pavement in its heart. */
    public static double coverage(double weight) {return .32+.30*Math.min(1,weight);}
    /** A fine two-octave field in [0,1] that decides stone or pale ground, with a patchy longer one so the pavement has bare stretches
     *  and close stretches rather than one even scatter. */
    public double pave(double blockX,double blockZ) {
        double fine=.55*Noise.value(model.seed^(SALT+6),blockX/4.3,0,blockZ/4.3)+.45*Noise.value(model.seed^(SALT+7),blockX/1.9,0,blockZ/1.9);
        double patch=Noise.value(model.seed^(SALT+8),blockX/33.0,0,blockZ/33.0);
        return Noise.clamp(.5+.55*fine+.18*patch,0,1);
    }
    /** The wash network at a column, 0 to 1 (1 on a wash's own centre line): the level lines of two warped noise fields, a main one and a
     *  finer one that branches off it, so the washes wander, join and fork and run no straight. */
    public double wash(double blockX,double blockZ) {
        double wx=blockX+34*Noise.value(model.seed^(SALT+9),blockX/120.0,0,blockZ/120.0),wz=blockZ+34*Noise.value(model.seed^(SALT+10),blockX/120.0+5,0,blockZ/120.0+11);
        double main=1-Math.abs(Noise.value(model.seed^(SALT+11),wx/70.0,0,wz/70.0));
        double fine=1-Math.abs(Noise.value(model.seed^(SALT+12),wx/33.0+3,0,wz/33.0-7));
        return Math.max(Noise.clamp((main-WASH_BAR)/(1-WASH_BAR),0,1),.8*Noise.clamp((fine-WASH_BAR-.008)/(1-WASH_BAR-.008),0,1));
    }
    /** The level at which a ridged field is a wash: a main wash is a few blocks across. */
    public static final double WASH_BAR=.972;
    /** What a column is, given its weight. */
    public Cover cover(double blockX,double blockZ,double weight) {
        if(weight<=0) return null;
        if(wash(blockX,blockZ)>0) return Cover.WASH;
        return pave(blockX,blockZ)<coverage(weight)?Cover.STONE:Cover.PALE;
    }
}
