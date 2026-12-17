package org.realisticworldgen.planet;

import java.util.*;

/** SURFACE-1, wave 1, no. 2. Block fields: felsenmeer, the sea of angular, frost-shattered boulders that lies over the high bare
 *  plateaus of the Scandes, the Urals and the Appalachian summits -- a floor you cross by hopping from block to block, with no
 *  soil in it anywhere.
 *
 *  THE CAUSE. A block field is the end of a long argument between rock and frost. Water gets into a joint, freezes, and
 *  wedges it open a little, and over thousands of freeze-thaw cycles a massive rock is split along every joint into blocks the
 *  size of a table that frost then heaves clear of each other, while the fine part is washed or blown away and nothing
 *  grows to hold the ground. Each of those is a field the model already holds, and they are MULTIPLIED, so no clause can
 *  carry a cell alone:
 *  <ul>
 *  <li>ABOVE THE TREES ({@link #ABOVE_FULL} metres over the treeline {@link Ecoregions#treeline}, fading in over the first
 *      {@link #ABOVE_FADE}): a block field is a thing of the bare alpine ground. Where roots hold the ground the blocks are
 *      buried under soil and the shattered rock is a talus and not a field. It fades out again over the nival belt at
 *      {@link #NIVAL_LOW} to {@link #NIVAL_GONE} metres, where the ice is permanent and a glacier is the ground
 *      (the biome source asks the glaciers first).</li>
 *  <li>HARD ROCK THAT SHATTERS ({@link #RESIST_LOW} to {@link #RESIST_FULL} on {@link RockStrength#resistance}, and the
 *      cell's own surface bed one of {@link #SHATTERS}): a jointed massive rock -- granite, gneiss, diorite, basalt, dolerite,
 *      the old basement, quartz sandstone -- breaks into blocks. A weak rock (shale, mudstone, tuff) breaks into chips and
 *      mud, and limestone dissolves along its joints and is the karst's, which the model has elsewhere.</li>
 *  <li>A PLATEAU, not a peak ({@link #RELIEF_FLAT} to {@link #RELIEF_GONE} metres of coarse relief): the blocks lie where the
 *      slope is gentle enough to keep them. On a steep face they fall away and make a scree, which is a different thing.</li>
 *  <li>FROST WITH LITTLE SNOW: the snow that lies over a surface insulates it from the cold, so deep snow keeps the rock from
 *      the freeze-thaw cycling and a block field forms where snow is thin -- low precipitation, or a wind that strips the ground
 *      bare ({@link Winds#speed}, which is the pressure field's). Moisture and wind are read as ONE quantity, the snow that
 *      stays: {@link #SNOW_LOW} to {@link #SNOW_FULL} of moisture, less the share the wind takes off a plateau.</li>
 *  </ul>
 *  Read at a column from the coarse potential field at a point warped by up to {@link #WARP} blocks and broken along its edge
 *  by a fine field that MULTIPLIES it, so nothing the cause gives nothing can hold a block and the outline is neither a contour
 *  between cell centres nor the line where one clause ends (R168).
 *
 *  Not terrain in the sampler's sense: the sampler never reads it. The biome source names the ground ({@link #claims}), the
 *  generator lays the rubble floor and the boulders after the surface pass, and the report reads the same answers. Built once per
 *  planet from stored cell fields, held beside it. */
public final class BlockFields {
    /** Metres over the treeline at which the ground is wholly bare, and over which it fades in. */
    public static final double ABOVE_FULL=185,ABOVE_FADE=80;
    /** Metres over the treeline at which the nival belt begins and at which the field is gone. */
    public static final double NIVAL_LOW=520,NIVAL_GONE=720;
    /** Rock resistance at which a rock is hard enough to shatter into blocks and not into chips, and at which it is wholly so. */
    public static final double RESIST_LOW=.52,RESIST_FULL=.66;
    /** Coarse relief, in metres, under which the ground is a plateau and over which it is a face that sheds its blocks. */
    public static final double RELIEF_FLAT=70,RELIEF_GONE=200;
    /** Moisture at which snow begins to lie deep enough to insulate the rock, and at which it is whole. */
    public static final double SNOW_LOW=.42,SNOW_FULL=.88;
    /** Wind speed in metres a second at which a plateau begins to be stripped of its snow, and at which most is gone, and the
     *  most of the snow cover a gale takes off. */
    public static final double WIND_LOW=4,WIND_FULL=10,WIND_TAKES=.8;
    /** How far the potential is read from, in blocks, and the least value at which a column is a block field. */
    public static final double WARP=70,BAR=.30;
    /** The grade (rise over run, over {@link #SLOPE_REACH} blocks each way) at which a column's blocks begin to slide, and at which none stay. */
    public static final double SLOPE_LOW=.20,SLOPE_GONE=.52;
    public static final int SLOPE_REACH=3;
    private static final long SALT=0xB10C_F1E1L;
    /** The beds that frost splits into blocks. */
    public static final EnumSet<Lithology.Unit> SHATTERS=EnumSet.of(Lithology.Unit.GRANITE,Lithology.Unit.DIORITE,Lithology.Unit.ANDESITE,
            Lithology.Unit.GNEISS,Lithology.Unit.DEEPSLATE,Lithology.Unit.BASALT,Lithology.Unit.DOLERITE,Lithology.Unit.SANDSTONE,
            Lithology.Unit.RED_SANDSTONE,Lithology.Unit.GREYWACKE);

    private final PlanetModel model;
    private final float[] potential;
    private final int cells;
    private final String census;

    public static BlockFields of(PlanetModel model) {
        var built=model.derived(BlockFields.class);
        if(built!=null) return built;
        return model.derive(BlockFields.class,new BlockFields(model));
    }

    BlockFields(PlanetModel model) {
        this.model=model;var grid=model.grid;
        potential=new float[grid.count];
        int sea=model.config.seaLevel(),land=0,high=0,hard=0,flat=0,dry=0,any=0;
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+ABOVE_FULL-ABOVE_FADE) continue;
            land++;
            double over=over(model,i);
            if(over<=0) continue;
            high++;
            double bare=bare(model,i);
            if(bare<=0) continue;
            hard++;
            double plateau=plateau(model,i);
            if(plateau<=0) continue;
            flat++;
            double snowless=snowless(model,i);
            if(snowless<=0) continue;
            dry++;
            double p=over*bare*plateau*snowless;
            potential[i]=(float)p;
            if(p>BAR) any++;
        }
        cells=any;
        census=String.format(Locale.ROOT,"%d cells in block field country (%d land over the treeline band, %d of them hard shattering rock, %d plateau, %d under thin snow)",
                any,high,hard,flat,dry);
    }

    /** The treeline's fade-in times the nival belt's fade-out: 0 under the trees and at the ice, 1 between. */
    public static double over(PlanetModel model,int cell) {
        var grid=model.grid;var eco=model.ecoregions();
        double h=model.height(cell);int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double thermal=eco.thermal(face,u,v,h);
        var s=new PlanetModel.Sample(h,Double.NEGATIVE_INFINITY,model.temperature(cell),model.moisture(cell),model.continental(cell),0,0,0,0,0,null,
                0,0,99,Double.NEGATIVE_INFINITY,0,0,0,0,0,0);
        double over=h-eco.treeline(face,u,v,s,thermal,0);
        double in=Noise.smooth(Noise.clamp((over-(ABOVE_FULL-ABOVE_FADE))/ABOVE_FADE,0,1));
        double out=1-Noise.smooth(Noise.clamp((over-NIVAL_LOW)/(NIVAL_GONE-NIVAL_LOW),0,1));
        return in*out;
    }
    /** Hard, jointed rock at the cell's own surface: the resistance ramp times whether the bed shatters. */
    public static double bare(PlanetModel model,int cell) {
        double hard=Noise.smooth(Noise.clamp((model.rockStrength().resistance(cell)-RESIST_LOW)/(RESIST_FULL-RESIST_LOW),0,1));
        if(hard<=0) return 0;
        var grid=model.grid;
        var unit=model.lithology.profile(cell,grid.face(cell),grid.u(cell),grid.v(cell)).at(model.height(cell)-8);
        return SHATTERS.contains(unit)?hard:0;
    }
    public static double plateau(PlanetModel model,int cell) {
        return 1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FLAT)/(RELIEF_GONE-RELIEF_FLAT),0,1));
    }
    /** How little snow stays: one minus the depth of the cover, which moisture makes and the wind takes back off. */
    public static double snowless(PlanetModel model,int cell) {
        var grid=model.grid;
        double wind=Noise.smooth(Noise.clamp((Winds.speed(model,grid.face(cell),grid.u(cell),grid.v(cell))-WIND_LOW)/(WIND_FULL-WIND_LOW),0,1));
        double snow=Noise.smooth(Noise.clamp((model.moisture(cell)-SNOW_LOW)/(SNOW_FULL-SNOW_LOW),0,1))*(1-WIND_TAKES*wind);
        return 1-snow;
    }
    /** How strongly a coarse cell is block field country, 0..1. */
    public double cellPotential(int cell) {return potential[cell];}
    public int cells() {return cells;}
    public String census() {return census;}

    /** The block field's weight at a column, 0 to 1 (0 under {@link #BAR}): the potential read at a warped point and broken
     *  along its edge by a fine field, on dry land off every channel and lake. */
    public double weight(PlanetModel.Sample s,double blockX,double blockZ) {
        if(cells==0) return 0;
        int sea=model.config.seaLevel();
        if(s.height()<=sea+ABOVE_FULL-ABOVE_FADE||Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return 0;
        // Where the ice is lying the ice is the ground: a glacier's column is never a block field's, so the two cannot meet however the
        // generator orders them, and the nival belt's own fade is not left to do it alone.
        if(Glaciers.of(model).at((int)Math.floor(blockX),(int)Math.floor(blockZ))!=null) return 0;
        var grid=model.grid;
        double wx=blockX+WARP*Noise.value(model.seed^SALT,blockX/310.0,0,blockZ/310.0)+WARP*.35*Noise.value(model.seed^(SALT+1),blockX/97.0,0,blockZ/97.0);
        double wz=blockZ+WARP*Noise.value(model.seed^(SALT+2),blockX/310.0+13,0,blockZ/310.0-7)+WARP*.35*Noise.value(model.seed^(SALT+3),blockX/97.0+5,0,blockZ/97.0+3);
        var p=grid.facePoint(wx,wz);
        double base=grid.interpolate(potential,p.face(),p.u(),p.v());
        if(base<=0) return 0;
        double ragged=.55+.9*(.5+.5*(.6*Noise.value(model.seed^(SALT+4),blockX/53.0,0,blockZ/53.0)+.4*Noise.value(model.seed^(SALT+5),blockX/19.0,0,blockZ/19.0)));
        double w=base*ragged;
        if(w<=BAR) return 0;
        // The ground under THIS column: a block field lies where the slope keeps its blocks, and the coarse relief cannot say that
        // for a spur or a gully on a plateau's edge. Four columns three blocks out, which the chunk reads anyway.
        int bx=(int)Math.floor(blockX),bz=(int)Math.floor(blockZ);
        double gx=(model.column(bx+SLOPE_REACH,bz).height()-model.column(bx-SLOPE_REACH,bz).height())/(2.0*SLOPE_REACH);
        double gz=(model.column(bx,bz+SLOPE_REACH).height()-model.column(bx,bz-SLOPE_REACH).height())/(2.0*SLOPE_REACH);
        double gentle=1-Noise.smooth(Noise.clamp((Math.hypot(gx,gz)-SLOPE_LOW)/(SLOPE_GONE-SLOPE_LOW),0,1));
        w*=gentle;
        return w<=BAR?0:Math.min(1,(w-BAR)/(1-BAR)*1.6);
    }
    /** The biome claim at a block (a quart's centre): from a little under the ground to a little over the tallest block. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(cells==0) return false;
        var s=model.column(blockX,blockZ);
        return y>=s.height()-8&&y<=s.height()+MAX_BOULDER+6&&weight(s,blockX,blockZ)>0;
    }
    /** The tallest a boulder stands over the ground, in blocks. */
    public static final int MAX_BOULDER=5;

    /** The coarse cells the field can reach, for a per-chunk gate: a cell with potential, or within two cells of one. */
    public boolean reaches(double blockX,double blockZ) {
        if(cells==0) return false;
        var grid=model.grid;int c=grid.cellAt(blockX,blockZ);
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) if(potential[grid.neighbor(c,dx,dz)]>0) return true;
        return false;
    }
}
