package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** NO-13, NEW-ORES 5.4: the radiation of the uranium bodies. Pure and cheap, in the shape of {@link VolcanicGas}: one small object per
 *  chunk in a bounded two-generation cache, holding the uranium bodies that can reach the chunk. Nothing is scanned a tick, nothing is
 *  flood filled and NO BLOCK IS READ: this class holds no level, no block getter and no chunk, only the bodies a planet's
 *  {@link Deposits} lists ({@link Bodies}). A chunk no uranium body reaches is a hash lookup, and its answer is the shared {@link #EMPTY}.
 *
 *  <p>The FIELD is {@code 1 / (1 + (d/6)^2)} at distance {@code d} from the body's CORE, out to {@link #REACH} blocks and nothing beyond,
 *  capped at 1. The core is the oriented box that holds a lode's veins (strike half-length, the stack of veins across, the depth), so a
 *  dug-out vein still reads until the player leaves (a small lie, stated); between the veins of the core the field is 1, which is also a
 *  small lie. Radon (the cave's pools) is NO-15b2's and is not here: {@link #radonAt} answers 0 until it lands.
 *
 *  <p>The DOSE is a number per player. Each second it gains {@code (field * FIELD_RATE + carried * CARRY_RATE) * (1 - shield)} and then
 *  loses half every {@link #HALF_LIFE_SECONDS} seconds ({@link #step}). {@link #tier} turns it into sickness 0 to 3, and
 *  {@link #sicknessDamage} is the slow damage of tier 3, which never takes the last heart. All the numbers are proposals. */
public final class Radiation {
    /** Blocks beyond which a body gives no field. */
    public static final double REACH=24;
    /** The distance at which the field has fallen to a half. */
    public static final double SCALE=6;
    /** Dose per second at field 1, and per carried uranium stack (a raw uranium or an ore block, one stack each, however many it holds). */
    public static final double FIELD_RATE=1.0,CARRY_RATE=.15;
    /** The carried stacks beyond which another adds nothing. */
    public static final int CARRY_CAP=8;
    /** The dose halves every five minutes. */
    public static final double HALF_LIFE_SECONDS=300;
    /** The dose at which each sickness tier begins: 1 hunger, 2 weakness, 3 slow damage. A full field settles at about 433 (tier 2); four
     *  lead pieces cut that to 87 (clean); carrying the cap in a full field settles at about 952 (tier 3). */
    public static final double TIER_1=100,TIER_2=250,TIER_3=450;
    /** Tier 3 hurts this much a second and leaves this much health standing: one heart. */
    public static final float SICK_DAMAGE=1F,HEALTH_FLOOR=2F;
    /** The Geiger counter's clicks per half second: a background that is never zero, and a rise with the field. */
    public static final double CLICK_BACKGROUND=.04,CLICK_PER_FIELD=3.5;
    public static final int CLICK_CAP=5;

    /** The source of the bodies near a block rectangle: {@code Deposits::near}, or a test's list. */
    @FunctionalInterface public interface Bodies {List<Deposit> near(int minX,int minZ,int maxX,int maxZ);}

    /** A chunk's radiation: the uranium bodies that can reach it, in the order {@link Bodies} gave them. */
    public record RadChunk(List<Deposit> bodies) {
        public boolean isEmpty() {return bodies.isEmpty();}
    }
    public static final RadChunk EMPTY=new RadChunk(List.of());

    /** The planet's radiation, one per model, built on first use. */
    public static Radiation of(PlanetModel model) {
        var built=model.derived(Radiation.class);
        if(built!=null) return built;
        return model.derive(Radiation.class,new Radiation(Deposits.of(model)::near));
    }

    private final Bodies source;
    public Radiation(Bodies source) {this.source=source;}

    // ------------------------------------------------------------------------------------------------------------ chunks

    /** The chunks the cache holds at most (two generations of half each), a few tens of kilobytes. */
    static final int MAX_CHUNKS=4096;
    private record Generations(ConcurrentHashMap<Long,RadChunk> young,ConcurrentHashMap<Long,RadChunk> old) {}
    private final AtomicReference<Generations> cache=new AtomicReference<>(new Generations(new ConcurrentHashMap<>(),new ConcurrentHashMap<>()));
    /** Entries held now, for tests. */
    public int cached() {var g=cache.get();return g.young().size()+g.old().size();}
    private static long key(int a,int b) {return ((long)a<<32)^(b&0xFFFFFFFFL);}

    /** Whether a body is a uranium body: its ore, or the second ore it carries. */
    public static boolean isUranium(Deposit d) {
        return d.type.ore==Deposits.Ore.URANIUM||d.type.second==Deposits.Ore.URANIUM;
    }

    /** The radiation of one chunk, from the cache or built by one {@link Bodies} call; the same answer whoever asks and in whatever order. */
    public RadChunk chunk(int cx,int cz) {
        long k=key(cx,cz);
        var g=cache.get();
        RadChunk found=g.young().get(k);
        if(found!=null) return found;
        found=g.old().get(k);
        if(found==null) {
            RadChunk built=build(cx,cz);
            found=g.young().putIfAbsent(k,built);
            if(found==null) found=built;
        } else g.young().putIfAbsent(k,found);
        if(g.young().size()>=MAX_CHUNKS/2) cache.compareAndSet(g,new Generations(new ConcurrentHashMap<>(),g.young()));
        return found;
    }

    private RadChunk build(int cx,int cz) {
        int reach=(int)Math.ceil(REACH);
        int x0=cx*16,z0=cz*16;
        List<Deposit> mine=null;
        for(var d:source.near(x0-reach,z0-reach,x0+15+reach,z0+15+reach)) {
            if(!isUranium(d)) continue;
            if(mine==null) mine=new ArrayList<>(2);
            mine.add(d);
        }
        return mine==null?EMPTY:new RadChunk(List.copyOf(mine));
    }

    // ------------------------------------------------------------------------------------------------------------ the field

    /** The field at a distance from a body's core: 1 inside, {@code 1/(1+(d/6)^2)} out to {@link #REACH}, 0 beyond. Monotone falling. */
    public static double field(double d) {
        if(d<=0) return 1;
        if(d>REACH) return 0;
        double u=d/SCALE;
        return Math.min(1,1/(1+u*u));
    }

    /** The distance from a point to the core of a body: the oriented box round the veins of a lode (strike {@code +-a}, the stack of veins
     *  across it, the depth {@code b} below the datum and 2 above), and for any other shape the box {@code +-max(a,b)} wide and {@code +-c}
     *  high round the centre. Zero inside. */
    public static double coreDistance(Deposit d,double px,double py,double pz) {
        return offset(d,px,py,pz).distance();
    }

    // Signed vector to the closest point, in the body's strike, cross-strike and vertical axes.
    private record Offset(double u,double v,double y) {
        double distance() {return Math.sqrt(u*u+v*v+y*y);}
    }

    private static Offset offset(Deposit d,double px,double py,double pz) {
        double dx=px-d.x,dz=pz-d.z;
        double u=dx*d.cos+dz*d.sin,v=-dx*d.sin+dz*d.cos;
        double hu,hv,lo,hi;
        switch(d.type) {
            case GRANITE_URANIUM->{
                hu=d.a;hv=(Math.max(1,d.p0)-1)*.5*Math.abs(d.p1)+d.c+Math.abs(d.p2)*d.b;lo=d.y-d.b;hi=d.y+2;
            }
            default->{hu=Math.max(d.a,d.b);hv=hu;lo=d.y-d.c;hi=d.y+d.c;}
        }
        double eu=Math.max(0,Math.abs(u)-hu),ev=Math.max(0,Math.abs(v)-hv),ey=py<lo?lo-py:Math.max(0,py-hi);
        return new Offset(Math.copySign(eu,-u),Math.copySign(ev,-v),py<lo?ey:-ey);
    }

    /** The field at a point: the strongest of the uranium bodies in the point's chunk list (each chunk lists every body within
     *  {@link #REACH} of any of its blocks). Reads the chunk cache, never a block. */
    public double fieldAt(double x,double y,double z) {
        var c=chunk(Math.floorDiv((int)Math.floor(x),16),Math.floorDiv((int)Math.floor(z),16));
        double best=0;
        for(var d:c.bodies()) best=Math.max(best,field(coreDistance(d,x,y,z)));
        return best;
    }

    /** MU-49. Fraction transmitted from the closest point on the strongest core back to the player. */
    @FunctionalInterface public interface Transmission {
        double through(double targetX, double targetY, double targetZ);
    }

    /** Shield only one body, preserving the existing maximum across all other sources.
     *  A zero field, a tie or a player inside the core never needs a wall query. */
    public double shieldedFieldAt(double x, double y, double z, Transmission wall) {
        var nearby = chunk(Math.floorDiv((int)Math.floor(x),16), Math.floorDiv((int)Math.floor(z),16));
        double peak = 0, other = 0;
        Deposit body = null;
        Offset delta = null;
        for (var d : nearby.bodies()) {
            var next = offset(d, x, y, z);
            double value = field(next.distance());
            if (value > peak) {
                other = peak;
                peak = value;
                body = d;
                delta = next;
            } else other = Math.max(other, value);
        }
        if (peak == other || peak == 1) return peak;
        double fraction = wall.through(x + delta.u * body.cos - delta.v * body.sin, y + delta.y,
                z + delta.u * body.sin + delta.v * body.cos);
        return Math.max(other, peak * Math.clamp(fraction, 0.0, 1.0));
    }

    /** The radon of the cave's pools at a point. NO-15b2 lays the pools; until then there are none. */
    public double radonAt(double x,double y,double z) {return 0;}

    // ------------------------------------------------------------------------------------------------------------ dose and sickness

    /** The dose gained in one second. {@code carried} is the uranium stacks carried ({@link #CARRY_CAP} at most count), {@code shield} the
     *  share of the dose the player's lead cuts, 0 to 1. */
    public static double rate(double field,double radon,int carried,double shield) {
        double raw=Math.min(1,field+radon)*FIELD_RATE+Math.max(0,Math.min(CARRY_CAP,carried))*CARRY_RATE;
        return raw*(1-Math.max(0,Math.min(1,shield)));
    }

    /** One second of dose: the old dose decays by half every five minutes, then gains {@code rate}. Never negative. */
    public static double step(double dose,double rate) {
        return Math.max(0,dose*Math.pow(.5,1/HALF_LIFE_SECONDS)+rate);
    }

    /** The sickness tier of a dose: 0 none, 1 hunger, 2 weakness, 3 slow damage. */
    public static int tier(double dose) {
        return dose>=TIER_3?3:dose>=TIER_2?2:dose>=TIER_1?1:0;
    }

    /** The damage tier 3 deals now to a creature with {@code health}: {@link #SICK_DAMAGE}, less where that would leave under
     *  {@link #HEALTH_FLOOR} (one heart), and never negative. Sickness cannot kill. */
    public static float sicknessDamage(int tier,float health) {
        if(tier<3) return 0;
        return Math.max(0,Math.min(SICK_DAMAGE,health-HEALTH_FLOOR));
    }

    // ------------------------------------------------------------------------------------------------------------ the Geiger counter

    /** The mean clicks in half a second at this field (and radon). */
    public static double clickMean(double field) {return CLICK_BACKGROUND+CLICK_PER_FIELD*Math.max(0,Math.min(1,field));}

    /** A Poisson draw of clicks for one half second: the inverse of the cumulative distribution at {@code u} in [0,1), capped at {@link #CLICK_CAP}. */
    public static int clicks(double field,double u) {
        double mean=clickMean(field),p=Math.exp(-mean),cum=p;
        int k=0;
        while(u>=cum&&k<CLICK_CAP) {k++;p*=mean/k;cum+=p;}
        return k;
    }
}
