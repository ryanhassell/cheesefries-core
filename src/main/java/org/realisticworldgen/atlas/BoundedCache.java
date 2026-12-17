package org.realisticworldgen.atlas;

import java.util.*;
import java.util.function.ToLongFunction;

/** Least-recently-used cache bounded by entry count and total weight. The map keeps recent views in one so
 *  zooming back to a place redraws at once while a fresh copy is requested, without letting memory grow with
 *  how much of the planet has been looked at. */
public final class BoundedCache<K,V> {
    private final int maxEntries;
    private final long maxWeight;
    private final ToLongFunction<V> weigher;
    private final LinkedHashMap<K,V> entries=new LinkedHashMap<>(16,.75f,true);
    private long weight;
    public BoundedCache(int maxEntries,long maxWeight,ToLongFunction<V> weigher) {
        if(maxEntries<1||maxWeight<1) throw new IllegalArgumentException("Cache bounds must be positive");
        this.maxEntries=maxEntries;this.maxWeight=maxWeight;this.weigher=weigher;
    }
    public synchronized V get(K key) {return entries.get(key);}
    /** Stores a value, evicting the least recently used until both bounds hold. A value heavier than the whole budget is not stored. */
    public synchronized boolean put(K key,V value) {
        long w=weigher.applyAsLong(value);
        var old=entries.remove(key);if(old!=null) weight-=weigher.applyAsLong(old);
        if(w>maxWeight) return false;
        entries.put(key,value);weight+=w;
        var iterator=entries.entrySet().iterator();
        while((entries.size()>maxEntries||weight>maxWeight)&&iterator.hasNext()) {
            var eldest=iterator.next();if(eldest.getKey().equals(key)) continue;
            weight-=weigher.applyAsLong(eldest.getValue());iterator.remove();
        }
        return true;
    }
    public synchronized void clear() {entries.clear();weight=0;}
    public synchronized int size() {return entries.size();}
    public synchronized long weight() {return weight;}
}
