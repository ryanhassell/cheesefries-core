package org.realisticworldgen.planet;

import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;

/** The bounded, lock-free cache of sampled columns that every reader of one planet shares: density, biomes,
 *  surface, carvers, decoration, spawn search and the atlas.
 *
 *  Two entries per set, keyed by the exact block column (its canonical copy on a wrapped map), so an entry is either the column asked for or it is
 *  ignored — eviction can cost a re-sample, never a different answer. Entries are immutable and written
 *  whole, so a reader racing a writer on another thread sees an old entry or a new one and checks its key
 *  either way; there is no lock to contend on and nothing to tear.
 *
 *  SIZE is a runtime choice, not a world setting, because it cannot change the terrain: set it with
 *  {@code -Drealistic_worldgen.columnCache=<entries>}. It is rounded up to a power of two and clamped to
 *  [{@value #MIN_SIZE}, {@value #MAX_SIZE}], so no value can make it unbounded; an entry holds one Sample
 *  of roughly 180 bytes, so the default is about 12 MiB and the ceiling about 190 MiB. Something that is not
 *  a number is refused outright rather than quietly replaced with the default, because a mistyped tuning
 *  flag that silently does nothing is worse than a server that says why it will not start.
 *
 *  {@code -Drealistic_worldgen.columnCacheStats=true} counts hits and misses. Off by default: the counters
 *  are shared across every worker thread, and the flag is a static final so the JIT removes them entirely. */
public final class ColumnCache {
    public static final String SIZE_PROPERTY="realistic_worldgen.columnCache";
    public static final String STATS_PROPERTY="realistic_worldgen.columnCacheStats";
    public static final int MIN_SIZE=1<<10,MAX_SIZE=1<<20;
    /** 65,536, raised from 8,192 on the in-game hit rate (docs/PERFORMANCE.md). Fifteen worker threads generate
     *  different chunks at once, each reading hundreds of columns and their neighbours, and at 8,192 slots
     *  their keys collided often enough to leave 352,471 misses over the cost fixture's 256 chunks — every
     *  one a full re-sample. 65,536 cut that to 196,942, close to the floor of columns never sampled before,
     *  for roughly 12 MiB when full. */
    public static final int DEFAULT_SIZE=1<<16;
    private static final boolean STATS=Boolean.getBoolean(STATS_PROPERTY);
    /** RR-11a (hunk "RR-11 entries"): the THIRD FIELD is the column's owner slot, the channel entry that won the scan (or
     *  {@code ChannelLayer.NO_OWNER}), written by {@code sampleFace} beside the sample so nothing reruns the scan to learn it. */
    static sealed class Entry {
        final long key,owner;
        final PlanetModel.Sample sample;
        Entry(long key,PlanetModel.Sample sample,long owner) {
            this.key=key;this.sample=sample;this.owner=owner;
        }
        double sealHeight() {return sample.height();}
    }
    // Only a raised bed needs to retain its original rock height. Publish the two together,
    // so an eviction or a racing worker cannot pair a neighbouring cone with the wrong bed.
    private static final class RaisedBed extends Entry {
        private final double rock;
        RaisedBed(long key,PlanetModel.Sample sample,long owner,double rock) {
            super(key,sample,owner);
            this.rock=rock;
        }
        @Override double sealHeight() {return rock;}
    }
    private final AtomicReferenceArray<Entry> slots;
    private final int mask;
    private final LongAdder hits=new LongAdder(),misses=new LongAdder();
    ColumnCache(int size) {
        int capacity=capacity(size);
        slots=new AtomicReferenceArray<>(capacity);mask=capacity-1;
    }
    /** The configured size, read when a planet is built. */
    static int configuredSize() {
        String value=System.getProperty(SIZE_PROPERTY);
        if(value==null||value.isBlank()) return DEFAULT_SIZE;
        try {return capacity(Integer.parseInt(value.trim()));}
        catch(NumberFormatException e) {
            throw new IllegalArgumentException("-D"+SIZE_PROPERTY+" must be a whole number of entries, got '"+value+"'",e);
        }
    }
    /** Clamped into range and rounded UP to a power of two, so the slot mask is exact. */
    static int capacity(int requested) {
        int clamped=Math.clamp(requested,MIN_SIZE,MAX_SIZE);
        return Integer.bitCount(clamped)==1?clamped:Integer.highestOneBit(clamped)<<1;
    }
    PlanetModel.Sample get(int x,int z,PlanetModel model) {
        return lookup(x,z,model).sample;
    }
    /** The owner slot of the column (the winning channel entry or {@code ChannelLayer.NO_OWNER}), sampling it if it is not cached. */
    long owner(int x,int z,PlanetModel model) {
        return lookup(x,z,model).owner;
    }
    Entry lookup(int x,int z,PlanetModel model) {
        // Use the same copy for the key and the fill, whichever side of the seam was read first.
        x=model.grid.wrapBlock(x);z=model.grid.wrapBlock(z);
        long key=((long)x<<32)^(z&0xffffffffL);int slot=(int)Noise.mix(key)&(mask-1);
        Entry old=slots.get(slot);
        // Keep the most recent fill first. Repeated neighbours often share a set during
        // the biome, density and surface passes. Hits never move entries or take a lock.
        if(old!=null&&old.key!=key) old=slots.get(slot+1);
        if(old!=null&&old.key==key) {
            if(STATS) hits.increment();
            return old;
        }
        if(STATS) misses.increment();
        return fill(slot,key,x,z,model);
    }
    private Entry fill(int slot,long key,int x,int z,PlanetModel model) {
        long[] info=new long[model.alpineLakeBeds()?2:1];
        var sample=model.sample(x,z,info);
        double rock=info.length==2?Double.longBitsToDouble(info[1]):sample.height();
        Entry made=rock<sample.height()?new RaisedBed(key,sample,info[0],rock):new Entry(key,sample,info[0]);
        // Publish only after sampling succeeds. A racing fill can displace a backup,
        // but both slots always contain whole, independently key-checked entries.
        Entry displaced=slots.getAndSet(slot,made);
        if(displaced!=null&&displaced.key!=key) slots.lazySet(slot+1,displaced);
        return made;
    }
    public int size() {return mask+1;}
    public static boolean statsEnabled() {return STATS;}
    public long hits() {return hits.sum();}
    public long misses() {return misses.sum();}
}
