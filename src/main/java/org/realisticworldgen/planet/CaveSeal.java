package org.realisticworldgen.planet;

/** R244: where the planet's caves are closed so that water above them stays where it is.
 *
 *  Caves are hung from the surface (PlanetCaves) and so reach it wherever vanilla's would, which on dry land is the
 *  point. Under water it is not: the noise fill has no idea of the planet's rivers and lakes, which the surface-water
 *  pass lays afterwards, so a cave opening under a river or a lake standing above the sea is a hole the water pours
 *  through, and a mouth on the low coast is a pit the block-level flood rule fills with water walls. So every column
 *  carries a FLOOR: caves are closed above it and free below it.
 *
 *  <ul><li>Under water the floor is the bed less a skin: {@link #DEEP} blocks under water standing above the sea,
 *      {@link #SHALLOW} under the sea and water at its level, which the aquifer floods as vanilla's does anyway.</li>
 *  <li>Dry ground within {@link #RING} blocks of water takes the floor of the water beside it, rising
 *      {@link #SLOPE} blocks per block of distance and fading out before the ring's edge, so a bank is sealed near the
 *      water and less so away from it, and the seal ends as a slope rather than as a wall at a radius.</li>
 *  <li>Low coast, dry ground under {@link #LOW_COAST} blocks above the sea, is sealed as the sea is.</li></ul>
 *
 *  The floor is not a plane parallel to anything. It is the minimum of cones over the water around a column, and caves
 *  close across a {@link #FADE}-block ramp beneath it whose position wobbles {@link #WOBBLE} blocks in three
 *  dimensions, so a cave rising toward water narrows and ends under a roof of its own shape (R168) rather than against
 *  a sheet a fixed depth under the bed. */
public final class CaveSeal {
    private CaveSeal() {}
    public static final double DEEP=14,SHALLOW=8,FADE=6,WOBBLE=4,RING=12,SLOPE=2.5;
    /** R385. Blocks of ground under a column's wind-blown sand closed with it: the wobble's reach, so the ground the sand
     *  rests on is closed however the ramp wanders. */
    public static final double SAND_SKIN=WOBBLE+2;
    /** Dry ground this close above the sea is sealed like the sea: PlanetChunkGenerator's block-level flood rule reads
     *  columns up to this height, and floods any mouth it finds reaching below the waterline. */
    public static final int LOW_COAST=8;
    /** Density added at full closure: more than the deepest a cave density goes, so a closed block is never a cave. */
    public static final double CLOSED=1.2;
    /** The Y above which caves are closed in this column; positive infinity where nothing closes them. The ring is read
     *  on a four-block lattice, so neighbouring columns share its samples through the column cache. */
    public static double floor(PlanetModel model,int x,int z,PlanetModel.Sample s) {
        int sea=model.config.seaLevel();
        double h=s.height(),floor=Double.POSITIVE_INFINITY;
        // Keep the seal under the original rock, including cones projected beneath dry shores.
        var cache=model.columnCache();
        if(model.alpineLakeBeds()&&s.water()>sea+PlanetModel.PEDESTAL) {
            var here=cache.lookup(x,z,model);
            if(here.sample==s||here.sample.equals(s)) h=here.sealHeight();
        }
        if(Double.isFinite(s.water())) floor=h-skin(sea,s.water());
        else if(h<sea+LOW_COAST) floor=Math.min(h,sea)-SHALLOW;
        // R385. The wind's sand: a cave opening into a dune is a void under loose sand, which falls into it the first time
        // anything touches it. Closed through the whole aeolian layer and a skin of the ground under it.
        if(s.sand()>0) floor=Math.min(floor,h-s.sand()-SAND_SKIN);
        // A narrow channel can fall between the lattice points below, so a column inside a channel's envelope is sealed
        // from its own river: to DEEP under the lower of its ground and the river's water.
        if(s.channelDistance()<ChannelCarve.CORE+ChannelCarve.SWELL)
            floor=Math.min(floor,(Double.isFinite(s.riverWater())?Math.min(h,s.riverWater()):h)-DEEP);
        int reach=(int)RING;
        for(int pz=Math.ceilDiv(z-reach,4)*4;pz<=z+reach;pz+=4) for(int px=Math.ceilDiv(x-reach,4)*4;px<=x+reach;px+=4) {
            double d=Math.sqrt((double)(px-x)*(px-x)+(double)(pz-z)*(pz-z));
            if(d>RING) continue;
            var entry=cache.lookup(px,pz,model);
            var q=entry.sample;
            if(!Double.isFinite(q.water())) continue;
            // Faded out over the ring's last four blocks: the contribution climbs away before the ring ends, so no column
            // just inside it is sealed while the one just outside is not.
            double edge=Math.max(0,(d-(RING-4))/4);
            floor=Math.min(floor,entry.sealHeight()-skin(sea,q.water())+SLOPE*d+400*edge*edge);
        }
        return floor;
    }
    private static double skin(int sea,double water) {return water>sea+.5?DEEP:SHALLOW;}
    /** How closed a block is, zero (caves as vanilla has them) to one (closed), under a column with this floor. */
    public static double closure(long seed,int x,int y,int z,double floor) {
        double lift=y-floor;
        if(lift>=WOBBLE) return 1;
        if(lift<=-FADE-WOBBLE) return 0;
        double wobble=WOBBLE*Noise.value(seed^0x5EA1C0FFEE0B1E55L,x/17.0,y/9.0,z/17.0);
        return Noise.clamp((lift+wobble+FADE)/FADE,0,1);
    }
}
