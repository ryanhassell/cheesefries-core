package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntBinaryOperator;

/** GOLD-PANNING 2.3: the per-column stock of a panned river bed, as pure maths. A bed block is never consumed by a pan, so the gold
 *  a column can still give is a number from 0 to 1 that falls when it is panned and climbs back with time; a sustained downpour over
 *  the spot restocks it at once (a flood brings fresh gravel). Absent means full (1).
 *
 *  <p>The service and the saved data (PAN-3) hold one {@code PanStock} per level; nothing here reads a level, a clock or the weather:
 *  the caller passes the game time and, for a sweep, the rain at a column. Entries are kept in a {@link TreeMap} keyed by the packed
 *  column so that a sweep walks them in one fixed order from a round-robin cursor, the same on any run.
 *
 *  <p>The recovery uses {@link StrictMath#exp}, so it is bit-reproducible. */
public final class PanStock {
    /** The recovery time constant: 2 in-game days. Half back in about 1.4 days, 92 % back after 5. */
    public static final long TAU=48_000L;
    /** The share of the target column's stock one pan takes; each of the four edge neighbours takes half of it. */
    public static final double D=.30;
    /** Rain that counts as a flood, the wet ticks that make a flood, and the ticks one sweep adds or removes. */
    public static final double FLOOD_RAIN=.60;
    public static final int FLOOD_TICKS=1_200,SWEEP_TICKS=200;
    /** The service sweeps when {@code gameTime % SWEEP_PERIOD == SWEEP_PHASE}, up to {@link #SWEEP_BUDGET} entries at a time. */
    public static final int SWEEP_PERIOD=200,SWEEP_PHASE=37,SWEEP_BUDGET=64;
    /** From this recovered stock an entry is dropped (absent means full). */
    public static final double PRUNE_AT=.99;
    /** The most entries held. */
    public static final int CAP=65_536;

    /** One column's record: the stock at {@code lastTick}, and how long a flood has lasted over it. */
    public record Entry(float stock,long lastTick,short wetTicks) {}

    private final TreeMap<Long,Entry> entries=new TreeMap<>();
    private final int cap;
    private long cursor=Long.MIN_VALUE;

    public PanStock() {this(CAP);}
    public PanStock(int cap) {this.cap=cap;}

    public static long key(int x,int z) {return (long)x<<32|z&0xFFFFFFFFL;}
    public static int keyX(long key) {return (int)(key>>32);}
    public static int keyZ(long key) {return (int)key;}

    // ------------------------------------------------------------------------------------------ the maths

    /** {@code 1 - (1 - s0) * exp(-(now - lastTick) / TAU)}, clamped to 0..1; time running backwards counts as no time. */
    public static double recovered(double s0,long lastTick,long now) {
        double dt=Math.max(0,now-lastTick);
        double s=1-(1-s0)*StrictMath.exp(-dt/(double)TAU);
        return s<0?0:Math.min(s,1);
    }

    private static double recovered(Entry e,long now) {return recovered(e.stock(),e.lastTick(),now);}

    /** The stock of a column at {@code now}: 1 when absent. */
    public double stock(int x,int z,long now) {
        var e=entries.get(key(x,z));
        return e==null?1:recovered(e,now);
    }

    /** A pan at (x, z): the column keeps {@code 1 - D} of what it had, each of the four edge neighbours {@code 1 - D / 2}. Returns the
     *  stock the pan SAW (the target's, before it fell), which is what the yield is scaled by. */
    public double pan(int x,int z,long now) {
        double seen=stock(x,z,now);
        deplete(x,z,now,1-D);
        deplete(x+1,z,now,1-D/2);deplete(x-1,z,now,1-D/2);deplete(x,z+1,now,1-D/2);deplete(x,z-1,now,1-D/2);
        evict(now);
        return seen;
    }

    private void deplete(int x,int z,long now,double keep) {
        double s=stock(x,z,now)*keep;
        var old=entries.get(key(x,z));
        // a pan during a flood does not reset the flood's count
        entries.put(key(x,z),new Entry((float)s,now,old==null?0:old.wetTicks()));
    }

    // ------------------------------------------------------------------------------------------ sweep, prune, evict

    /** One service sweep at {@code now}: up to {@code budget} entries from the round-robin cursor, each read against the rain at its
     *  column ({@code rainAt} answers in thousandths, {@code (int)(rain * 1000)}, so a test drives it with integers). A column at or
     *  above {@link #FLOOD_RAIN} gains {@link #SWEEP_TICKS} wet ticks, any other loses them down to 0; at {@link #FLOOD_TICKS} the
     *  column is restocked to 1 and its entry removed. A recovered, dry entry is pruned. Returns how many were restocked. */
    public int sweep(long now,int budget,IntBinaryOperator rainAt) {
        int restocked=0;
        var keys=new ArrayList<Long>(Math.min(budget,entries.size()));
        for(long k:entries.tailMap(cursor,false).keySet()) {if(keys.size()>=budget) break;keys.add(k);}
        if(keys.size()<budget) for(long k:entries.headMap(cursor,true).keySet()) {if(keys.size()>=budget) break;keys.add(k);}
        for(long k:keys) {
            var e=entries.get(k);
            if(e==null) continue;
            cursor=k;
            double rain=rainAt.applyAsInt(keyX(k),keyZ(k))/1000.0;
            int wet=rain>=FLOOD_RAIN?e.wetTicks()+SWEEP_TICKS:Math.max(0,e.wetTicks()-SWEEP_TICKS);
            if(wet>=FLOOD_TICKS) {entries.remove(k);restocked++;continue;}
            if(wet==0&&recovered(e,now)>=PRUNE_AT) {entries.remove(k);continue;}
            if(wet!=e.wetTicks()) entries.put(k,new Entry(e.stock(),e.lastTick(),(short)wet));
        }
        prune(now);
        return restocked;
    }

    /** Drops every entry recovered to {@link #PRUNE_AT} that is not in the middle of a flood. Returns how many. */
    public int prune(long now) {
        int before=entries.size();
        entries.values().removeIf(e->e.wetTicks()==0&&recovered(e,now)>=PRUNE_AT);
        return before-entries.size();
    }

    /** Holds the cap: prunes, then drops the most recovered entries first. Returns how many were evicted (not counting pruned). */
    public int evict(long now) {
        if(entries.size()<=cap) return 0;
        prune(now);
        int over=entries.size()-cap;
        if(over<=0) return 0;
        var order=new ArrayList<Map.Entry<Long,Entry>>(entries.entrySet());
        order.sort((a,b)->{
            int c=Double.compare(recovered(b.getValue(),now),recovered(a.getValue(),now));
            return c!=0?c:Long.compare(a.getKey(),b.getKey());
        });
        for(int i=0;i<over;i++) entries.remove(order.get(i).getKey());
        return over;
    }

    // ------------------------------------------------------------------------------------------ state for the saved data

    /** Last column visited, even when that visit restocked and removed it. */
    public long sweepCursor() {return cursor;}
    /** Restore the exclusive starting key for the next round-robin sweep. */
    public void restoreSweepCursor(long key) {cursor=key;}
    public int size() {return entries.size();}
    public int cap() {return cap;}
    public Entry entry(int x,int z) {return entries.get(key(x,z));}
    /** The entries in key order, for the saved data. */
    public Map<Long,Entry> entries() {return Collections.unmodifiableMap(entries);}
    /** Loads one entry (the saved data's read). Call {@link #evict} after a bulk load to hold the cap. */
    public void put(long key,Entry e) {entries.put(key,e);}
}
