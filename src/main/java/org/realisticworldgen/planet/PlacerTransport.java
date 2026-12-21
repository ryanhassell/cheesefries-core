package org.realisticworldgen.planet;

import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntPredicate;
import org.realisticworldgen.planet.Deposits.Ore;

/** A query follows only incoming drainage edges. The distance is the number of downstream
 *  steps from the supplying cell. No chunk requests and no eager enumeration of ore tiles. */
final class PlacerTransport {
    @FunctionalInterface interface Sources {int grade(Ore ore,int cell);}

    private final PlanetGrid grid;
    private final Drainage drain;
    private final IntPredicate land;
    private final Sources sources;
    private final Cache[] cache=new Cache[Ore.values().length];

    PlacerTransport(PlanetGrid grid,Drainage drain,IntPredicate land,Sources sources) {
        this.grid=grid;
        this.drain=drain;
        this.land=land;
        this.sources=sources;
        for(var ore:Ore.values()) if(limit(ore)>0) cache[ore.ordinal()]=new Cache(grid.count);
    }

    /** Exclusive stop, in drainage cells. Pyrope is evidence from a productive pipe.
     *  It travels beyond the diamond gravel. Schist garnet never seeds that signal. */
    static int limit(Ore ore) {
        return switch(ore) {
            case GOLD,SILVER,DIAMOND -> 48;
            case GARNET -> 96;
            case TIN,PLATINUM,RUBY,SAPPHIRE -> 24;
            default -> 0;
        };
    }

    // Quantize once from the original grade at the full distance. Rounding the previous
    // cell's result at each hop would leave a non-decaying tail in weak streams.
    static int attenuate(Ore ore,int grade,int steps) {
        if(steps<0||steps>=limit(ore)||grade<=0) return 0;
        return (int)Math.round(grade*DECAY[steps*96/limit(ore)]);
    }
    private static final double[] DECAY=new double[96];
    static {for(int i=0;i<DECAY.length;i++) DECAY[i]=StrictMath.exp(-i/36.0);}

    private boolean open(int cell) {return land.test(cell)&&!drain.closed(cell);}

    // Drainage floods outward through exactly this stencil. At clamped edges and cube
    // corners two directions can name one cell. Count that inflow once, including at forks.
    int incoming(int cell,int dir) {
        int up=neighbor(cell,dir);
        if(up==cell||drain.downstream(up)!=cell||!open(up)) return -1;
        int x=grid.x(cell),z=grid.z(cell);
        if(x==0||z==0||x==grid.n-1||z==grid.n-1)
            for(int k=0;k<dir;k++) if(neighbor(cell,k)==up) return -1;
        return up;
    }
    private int neighbor(int cell,int dir) {
        int i=dir<4?dir:dir+1;
        return grid.neighbor(cell,i%3-1,i/3-1);
    }

    // High bits are the strength byte. Low seven bits store distance. A shorter path
    // wins ties, even if its tributary happened to be examined second.
    private static final int SHIFT=7,MASK=127;
    double strength(Ore ore,int cell) {return (read(ore,cell)>>>SHIFT)/255.0;}
    int reach(Ore ore,int cell) {return read(ore,cell)&MASK;}

    private int read(Ore ore,int cell) {
        Cache family=cache[ore.ordinal()];
        if(family==null) return 0;
        var page=family.page(cell);
        int offset=cell&Cache.MASK;
        int saved=page.get(offset)>>>Cache.LOCAL_BITS;
        if(saved!=0) return saved-1;
        int best=open(cell)?visit(ore,cell,0,0):0;
        int value=(best+1)<<Cache.LOCAL_BITS;
        page.getAndUpdate(offset,old->old|value);
        return best;
    }

    private int visit(Ore ore,int cell,int hops,int best) {
        // A previously exhausted reach is also barren for any shorter search.
        // A positive result cannot be reused this way (its winner may time out).
        if(hops>0&&(cache[ore.ordinal()].page(cell).get(cell&Cache.MASK)>>>Cache.LOCAL_BITS)==1) return best;
        int q=attenuate(ore,local(ore,cell),hops);
        int have=best>>>SHIFT;
        if(q>have||(q==have&&q>0&&hops<(best&MASK))) best=(q<<SHIFT)|hops;
        int bound=attenuate(ore,255,hops+1);
        if(bound==0||bound<(best>>>SHIFT)||(bound==(best>>>SHIFT)&&hops+1>=(best&MASK))) return best;
        for(int i=0;i<8;i++) {
            int up=incoming(cell,i);
            if(up>=0) best=visit(ore,up,hops+1,best);
        }
        return best;
    }

    private int local(Ore ore,int cell) {
        if(ore==Ore.GARNET) ore=Ore.DIAMOND;
        var page=cache[ore.ordinal()].page(cell);
        int offset=cell&Cache.MASK;
        int grade=page.get(offset)&Cache.LOCAL_MASK;
        if(grade!=0) return grade-1;
        int found=sources.grade(ore,cell);
        if(found<0||found>255) throw new IllegalArgumentException("Invalid source grade "+found);
        // Competing readers compute identical values. No lock spans a terrain query.
        page.getAndUpdate(offset,old->old|(found+1));
        return found;
    }

    /** Both zeroes mean unknown. Cache negative answers too. A family costs four bytes
     *  per cell in touched pages only, even for a planet with over a million cells. */
    private static final class Cache {
        static final int BITS=8,MASK=(1<<BITS)-1,LOCAL_BITS=9,LOCAL_MASK=(1<<LOCAL_BITS)-1;
        final AtomicReferenceArray<AtomicIntegerArray> pages;
        Cache(int count) {pages=new AtomicReferenceArray<>((count+MASK)>>BITS);}
        AtomicIntegerArray page(int cell) {
            int index=cell>>BITS;
            var page=pages.get(index);
            if(page!=null) return page;
            var created=new AtomicIntegerArray(1<<BITS);
            var prior=pages.compareAndExchange(index,null,created);
            return prior==null?created:prior;
        }
    }

    /** Junction bonus only where incoming rivers actually meet. Previously constructing
     *  Confluences asked for gold at every junction in the world, even for one pan. */
    double junction(int cell,IntPredicate river) {
        return open(cell)&&river.test(cell)?junction(cell,river,0):0;
    }

    private double junction(int cell,IntPredicate river,int depth) {
        int major=-1,count=0;
        double best=0;
        for(int i=0;i<8;i++) {
            int up=incoming(cell,i);
            if(up<0||!river.test(up)) continue;
            count++;
            if(major<0||drain.accumulation(up)>drain.accumulation(major)
                    ||(drain.accumulation(up)==drain.accumulation(major)&&up<major)) major=up;
            if(depth<2) best=Math.max(best,junction(up,river,depth+1));
        }
        if(count<2) return best;
        for(int i=0;i<8;i++) {
            int up=incoming(cell,i);
            if(up<0||up==major||!river.test(up)||drain.accumulation(up)<.20*drain.accumulation(major)) continue;
            double tributary=strength(Ore.GOLD,up);
            if(tributary==0) continue;
            double share=tributary/Math.max(tributary,strength(Ore.GOLD,major));
            best=Math.max(best,share*(depth==0?1:depth==1?.6:.3));
        }
        return best;
    }
}
