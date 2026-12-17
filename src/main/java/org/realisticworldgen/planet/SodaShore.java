package org.realisticworldgen.planet;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** R229. The shore of a soda lake: the band of ground its water has left, which the soda lake biome takes along with
 *  the water so the lake has a coast and not a grassland running to the waterline.
 *
 *  A closed lake in an arid basin stands below the level it once reached, and the ground between today's water and
 *  that high stand is exposed lakebed: pale carbonate mud crusted with salt, sand where the shore is sandy, and the
 *  tufa that grew under the old water. So a column is shore when it is dry, within the lake's recession above the
 *  water ({@link SodaLakes#recession}), and within a width of the water that is sized to the lake. The two clauses
 *  are what give the band its shape from the lake's own ground: on a steep shore the height clause binds and the
 *  band is a narrow strip along a contour, on a flat one the width binds and the band runs out as far as the lake
 *  allows, and the width itself wanders around the lake at a scale of its own. Never a ring at one radius.
 *
 *  Distance is measured in blocks, to the water the world actually holds, on an eight-block lattice: a coarse cell is
 *  64 to 1,024 blocks across, so a distance to a lake cell could not tell a shore from a plain. The lattice is
 *  world-aligned and its search window reaches past the widest band, so a node's distance is the same whichever
 *  tile computes it and a column reads the same answer from either side of a chunk or tile border. Tiles are built
 *  on demand and only where a column has already passed the cheap gates: dry, off-channel, above the sea, and low
 *  enough over a soda lake within reach (a per-cell bound {@link SodaLakes} records). */
public final class SodaShore {
    /** The band's width bounds, in blocks, before its edge is roughened. */
    public static final double WIDTH_MIN=12,WIDTH_MAX=48;
    /** The most the ragged edge carries the band past its width, as a factor. */
    static final double RAGGED=1.2;
    /** Share of the lake's own radius the band runs out to where the ground is flat enough to let it. */
    static final double WIDTH_SHARE=.35;
    /** Lattice spacing and tile side, blocks. */
    static final int STEP=8,TILE=64;
    private static final int NODES=TILE/STEP,MARGIN=(int)Math.ceil((WIDTH_MAX*RAGGED+STEP)/STEP);
    private static final long SALT=0x5057A5E0L;
    /** How the column relates to its lake. {@code distance} is blocks to the water, {@code above} the ground's height
     *  over the lake's surface, {@code width} and {@code stand} the band's limits here. {@code sandy} shore is where
     *  the lake's sediment is sand rather than carbonate mud. */
    public record Place(int lake,double level,double distance,double above,double width,double stand,boolean sandy) {}
    private record Tile(float[] distance,int[] lake) {}
    private static final float FAR=Float.MAX_VALUE;
    private final PlanetModel model;
    private final SodaLakes lakes;
    private final Map<Long,Tile> tiles=new ConcurrentHashMap<>();
    SodaShore(PlanetModel model,SodaLakes lakes) {this.model=model;this.lakes=lakes;}

    /** The shore place at this column, or null where the column is not a soda lake's shore. */
    public Place at(PlanetModel.Sample s,double x,double z) {
        if(lakes.count()==0) return null;
        int sea=model.config.seaLevel();
        if(Double.isFinite(s.water())&&s.water()>s.height()||s.channelDistance()<=1.3||s.height()<=sea+1) return null;
        float gate=lakes.shoreLevel(model.grid.cellAt(x,z));
        if(!(s.height()-gate<=SodaLakes.RECESSION_MAX+STAND_WANDER)) return null;
        var place=reach(x,z);
        if(place==null) return null;
        int lake=(int)place[1];double level=model.lakes.lakes().get(lake).level();
        double distance=place[0],above=s.height()-level;
        double width=width(lake,x,z),stand=lakes.recession(lake)+STAND_WANDER*Noise.value(model.seed^SALT^0x57AL,x/23,0,z/23);
        if(distance>width||above>stand||above<-2) return null;
        return new Place(lake,level,distance,above,width,stand,sandy(s));
    }
    /** How far the band may run from the water here, roughened at a few blocks so its edge is ragged. */
    double width(int lake,double x,double z) {
        double base=Noise.clamp(WIDTH_SHARE*lakes.extent(lake),WIDTH_MIN,WIDTH_MAX);
        double around=.55+.45*(.5+.5*Noise.value(model.seed^SALT,x/150,0,z/150));
        return base*around*(1+(RAGGED-1)*Noise.value(model.seed^SALT^0x2AL,x/11,0,z/11));
    }
    /** The most the band's upper edge wanders above or below the lake's recession, in blocks. */
    static final double STAND_WANDER=1.5;
    /** Sandy shore: sand is what the transport model put here. The shore's other ground is the basin's own
     *  carbonate and evaporite mud. */
    static boolean sandy(PlanetModel.Sample s) {return s.sediment()==Sediment.SAND;}

    /** Blocks to the nearest soda-lake water and that water's lake, or null beyond the widest band. Bilinear
     *  between the four lattice nodes around the column, so the distance is continuous. */
    double[] reach(double x,double z) {
        int tx=Math.floorDiv((int)Math.floor(x),TILE),tz=Math.floorDiv((int)Math.floor(z),TILE);
        var tile=tile(tx,tz);
        double fx=(x-tx*TILE)/STEP,fz=(z-tz*TILE)/STEP;
        int ix=Math.clamp((int)Math.floor(fx),0,NODES-1),iz=Math.clamp((int)Math.floor(fz),0,NODES-1);
        double ax=fx-ix,az=fz-iz;
        int w=NODES+1;
        float d00=tile.distance[iz*w+ix],d10=tile.distance[iz*w+ix+1],d01=tile.distance[(iz+1)*w+ix],d11=tile.distance[(iz+1)*w+ix+1];
        float least=Math.min(Math.min(d00,d10),Math.min(d01,d11));
        if(least==FAR) return null;
        double far=(MARGIN-1)*STEP;
        double d=Noise.lerp(Noise.lerp(Math.min(d00,far),Math.min(d10,far),ax),Noise.lerp(Math.min(d01,far),Math.min(d11,far),ax),az);
        int lake=least==d00?tile.lake[iz*w+ix]:least==d10?tile.lake[iz*w+ix+1]:least==d01?tile.lake[(iz+1)*w+ix]:tile.lake[(iz+1)*w+ix+1];
        return new double[]{d,lake};
    }
    private Tile tile(int tx,int tz) {
        long key=((long)tx<<32)^(tz&0xFFFFFFFFL);
        var held=tiles.get(key);
        if(held!=null) return held;
        // A race builds a tile twice, identically; either copy may be kept.
        var built=build(tx,tz);tiles.put(key,built);return built;
    }
    private Tile build(int tx,int tz) {
        int span=NODES+1+2*MARGIN;
        int[] wet=new int[span*span];
        int x0=tx*TILE-MARGIN*STEP,z0=tz*TILE-MARGIN*STEP,wetCount=0;
        for(int j=0;j<span;j++) for(int i=0;i<span;i++) {
            int x=x0+i*STEP,z=z0+j*STEP;
            wet[j*span+i]=-1;
            if(!lakes.near(x,z,2)) continue;
            var s=model.column(x,z);
            if(lakes.water(s,x,z)) {wet[j*span+i]=lakes.lake(s,x,z);wetCount++;}
        }
        int w=NODES+1;float[] distance=new float[w*w];int[] lake=new int[w*w];
        java.util.Arrays.fill(distance,FAR);java.util.Arrays.fill(lake,-1);
        if(wetCount==0) return new Tile(distance,lake);
        for(int j=0;j<w;j++) for(int i=0;i<w;i++) {
            int ci=i+MARGIN,cj=j+MARGIN;double best=Double.POSITIVE_INFINITY;int id=-1;
            for(int dj=-MARGIN;dj<=MARGIN;dj++) for(int di=-MARGIN;di<=MARGIN;di++) {
                int at=wet[(cj+dj)*span+ci+di];
                if(at<0) continue;
                double d=di*di+dj*dj;
                if(d<best) {best=d;id=at;}
            }
            if(id<0||Math.sqrt(best)>MARGIN) continue;
            // The node's own water sits at distance zero; a dry node's water edge lies about half a step short of
            // the wet node's centre.
            distance[j*w+i]=(float)Math.max(0,Math.sqrt(best)*STEP-STEP*.5);lake[j*w+i]=id;
        }
        return new Tile(distance,lake);
    }
}
