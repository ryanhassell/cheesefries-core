package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** R479. THE PATH A LIGHTNING STRIKE LEFT IN A DUNE: a branching, root-like tube of fused sand that runs DOWN from the point of the
 *  strike, forking as it goes, found by digging. {@link Thunderstorms} says where a bolt came down on a stormy dune margin; this
 *  says what the sand kept of it.
 *
 *  A real fulgurite is a path and not a post. The current enters at the surface and follows the damp and the grain down, forks where
 *  the sand is wetter on one side, and spreads out along the sand's own layers as it meets bedrock; the tube it melts is a finger
 *  thick, crusted with half-melted grains. Most of it is buried. Where the wind has taken the sand off, a limb shows.
 *
 *  THE NETWORK IS A PURE FUNCTION of the strike column, the planet model and the seed: no randomness from generation order, and not
 *  one block read. Every chunk that a network reaches into asks for the networks of the strikes round it
 *  ({@link #REACH} blocks either way), builds each from the model, and lays the cells that fall in its own columns -- so two chunks
 *  agree on one network without either seeing the other's blocks, which is the rule {@code DryColdView} holds the passes to.
 *
 *  THE SHAPE (nothing here is a fan of equal arms). A trunk goes down from the strike a few blocks, bending as it goes. Limbs leave
 *  it, each in its own horizontal direction, each with its own curvature, so they ARC; they rise or sink as they go within the
 *  sand's own depth ({@link #DEPTH}), and each may fork once, shorter. The whole is {@link #MIN_PATH} to
 *  {@link #MAX_PATH} blocks of path; the end of every limb is a single block, open. A limb that comes up under the surface may
 *  break it for a block or two, and the trunk's first block is always the surface's own: the crust a player sees. */
public final class Fulgurites {
    private Fulgurites() {}
    /** The path's length in blocks, all limbs together. */
    public static final int MIN_PATH=6,MAX_PATH=14;
    /** The farthest, in blocks, that any cell lies from the strike's column: the trunk and the longest limb. A chunk asks for the strikes
     *  this near its border. */
    public static final int REACH=MAX_PATH;
    /** The layers of sand a path may run through, counted down from a column's top block. The model's own aeolian layer
     *  ({@code Sample.sand}) is zero over the sand a desert biome's surface rule lays (measured: four blocks of sand over sandstone at
     *  seed 847's stormiest margin, {@code Sample.sand} = 0 there), so the depth is the surface rule's own, a constant; whether a
     *  cell is really sand is the chunk's own block, asked where it is laid. */
    public static final int DEPTH=4;

    /** Whether a bolt comes down at this column: the storm rate on dry land above the sea. (Whether the column is sand is not the model's to
     *  say -- see {@link #DEPTH} -- and is asked of the biome and of the block by the pass that lays the path.) */
    public static boolean strikes(PlanetModel model,int x,int z) {
        double roll=SubBiomes.roll(model.seed,x,z,0xF0162L);
        // The cheapest refusal first: the index is at most one, so a roll over the rate can never fuse one.
        if(roll>=1/Thunderstorms.ONE_IN) return false;
        var s=model.column(x,z);
        if(s.height()<=model.config.seaLevel()+2||Double.isFinite(s.water())) return false;
        return Thunderstorms.fulgurite(Thunderstorms.sandSea(s.moisture())*Thunderstorms.index(model,s,x,z),roll);
    }

    /** A cell of a network: block coordinates. */
    public record Cell(int x,int y,int z) {}

    /** The network a strike at (sx, sz) leaves, as the cells it fills, The
     *  first cell is the trunk's: the surface block at the strike. Pure: the same answer whenever and wherever it is asked. */
    public static List<Cell> network(PlanetModel model,int sx,int sz) {
        var seedColumn=model.column(sx,sz);
        int sea=model.config.seaLevel();
        var rng=new Rng(model.seed,sx,sz);
        var cells=new ArrayList<Cell>();var held=new HashSet<Long>();
        int target=MIN_PATH+(int)Math.floor(rng.next()*(MAX_PATH-MIN_PATH+1));
        var builder=new Builder(model,sea,sx,sz,cells,held,rng,target);
        int top=seedColumn.top(sea);
        builder.add(sx,top,sz);
        // THE TRUNK: down from the surface, 2 to 4 blocks, bending as it goes.
        int trunk=2+(int)Math.floor(rng.next()*3);
        int x=sx,y=top,z=sz;
        double theta=rng.next()*Math.PI*2;
        var trunkCells=new ArrayList<int[]>();trunkCells.add(new int[]{x,y,z});
        for(int i=0;i<trunk&&cells.size()<target;i++) {
            theta+=(rng.next()-.5)*1.2;
            // Mostly down; now and then a block aside, where the grain led it.
            int[] next=builder.step(x,y,z,Math.cos(theta)*.55,-1,Math.sin(theta)*.55,false);
            if(next==null) break;
            x=next[0];y=next[1];z=next[2];trunkCells.add(next);
        }
        // THE LIMBS: out of the trunk, one from its foot and one or two from higher up, each with its own heading and curvature.
        int limbs=2+(rng.next()<.45?1:0);
        for(int l=0;l<limbs&&cells.size()<target;l++) {
            int[] from=l==0?trunkCells.get(trunkCells.size()-1):trunkCells.get(Math.min(trunkCells.size()-1,1+(int)Math.floor(rng.next()*trunkCells.size())));
            builder.limb(from[0],from[1],from[2],rng.next()*Math.PI*2,3+(int)Math.floor(rng.next()*4),true);
        }
        return cells;
    }

    /** Adds cells to a network under the rules of the sand: inside its layers, never twice, never past the target. */
    private static final class Builder {
        final PlanetModel model;final int sea,sx,sz,target;final List<Cell> cells;final Set<Long> held;final Rng rng;
        Builder(PlanetModel model,int sea,int sx,int sz,List<Cell> cells,Set<Long> held,Rng rng,int target) {
            this.model=model;this.sea=sea;this.sx=sx;this.sz=sz;this.cells=cells;this.held=held;this.rng=rng;this.target=target;
        }
        static long key(int x,int y,int z) {return ((long)x&0x3FFFFFF)<<38|((long)z&0x3FFFFFF)<<12|((long)y&0xFFF);}
        void add(int x,int y,int z) {if(held.add(key(x,y,z))) cells.add(new Cell(x,y,z));}
        /** May a tube stand at this cell: within the model's sand at its column (under the surface, or ON it where a breach is allowed). */
        boolean allowed(int x,int y,int z,boolean breach) {
            if(Math.abs(x-sx)>REACH||Math.abs(z-sz)>REACH) return false;
            var s=model.column(x,z);
            if(Double.isFinite(s.water())) return false;
            int top=s.top(sea);
            return y<=(breach?top:top-1)&&y>top-DEPTH&&!held.contains(key(x,y,z));
        }
        /** The face neighbour of (x, y, z) that best follows the heading (hx, hy, hz) among those the sand allows, with a little noise so
         *  a path is not a staircase: or null where there is none. */
        int[] step(int x,int y,int z,double hx,double hy,double hz,boolean breach) {
            int[][] dirs={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
            double best=-9;int[] pick=null;
            for(int[] d:dirs) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(!allowed(nx,ny,nz,breach)) continue;
                double score=d[0]*hx+d[1]*hy+d[2]*hz+(rng.next()-.5)*.5;
                if(score>best) {best=score;pick=new int[]{nx,ny,nz};}
            }
            if(pick==null||best<-.2) return null;
            add(pick[0],pick[1],pick[2]);
            return pick;
        }
        /** A limb of up to {@code length} blocks from (x, y, z) heading {@code theta}, turning as it goes (its curvature drawn once, so it arcs),
         *  rising or sinking within the sand; it may break the surface for its last blocks; and it may fork once, shorter. */
        void limb(int x,int y,int z,double theta,int length,boolean mayFork) {
            // Radians a block, never nearly straight (a limb of the lattice's four directions that turns only now and then is a ramrod):
            // the sign says which way it arcs, the size how tightly.
            double kappa=(rng.next()<.5?-1:1)*(.3+rng.next()*.5);
            double rise=(rng.next()-.6)*.8;                  // sinks a little more often than it climbs, and some limbs run steeply
            boolean breach=rng.next()<.4;
            int forkAt=mayFork&&rng.next()<.55?1+(int)Math.floor(rng.next()*Math.max(1,length-1)):-1;
            for(int i=0;i<length&&cells.size()<target;i++) {
                theta+=kappa+(rng.next()-.5)*.6;
                // A limb only breaks the surface in its second half, and once the sand over it is the last layer.
                int[] next=step(x,y,z,Math.cos(theta),rise+(rng.next()-.5)*.5,Math.sin(theta),breach&&i>=length/2);
                if(next==null) return;
                x=next[0];y=next[1];z=next[2];
                if(i==forkAt&&cells.size()<target-1) limb(x,y,z,theta+(rng.next()<.5?-1:1)*(.6+rng.next()*.8),2+(int)Math.floor(rng.next()*3),false);
            }
        }
    }

    /** A splitmix64 stream seeded from the strike, so a network is the same every time it is asked for. */
    static final class Rng {
        private long state;
        Rng(long seed,int x,int z) {state=seed^((long)x*0x9E3779B97F4A7C15L)^((long)z*0xC2B2AE3D27D4EB4FL)^0xF0A7F01DL;next();next();}
        double next() {
            state+=0x9E3779B97F4A7C15L;
            long v=state;v=(v^(v>>>30))*0xBF58476D1CE4E5B9L;v=(v^(v>>>27))*0x94D049BB133111EBL;v^=v>>>31;
            return (v>>>11)*(1.0/(1L<<53));
        }
    }
}
