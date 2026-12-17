package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

/** A connectivity question answered by walking a lattice of columns: is the ground (or water) a column stands on joined,
 *  through ground of the same kind, to a place of a given kind? R204 asks it twice, of the sea's water ({@link SeaFlood})
 *  and of a sabkha tract's ground.
 *
 *  The walk is best-first, toward whatever the subclass says is nearer its goal, so ground that is joined is answered
 *  along a narrow corridor, and ground that is not is walked to its last column. Every column a walk visits is labelled
 *  with the answer, and the label is exact for all of them: a walk that reached its goal visited only ground joined to its
 *  start, and a walk that ran out visited the whole of its ground. So the answer never depends on which column was asked
 *  first, or on which thread, and the next column of the same ground is answered from its label. Labels live in tiles of
 *  the lattice and are dropped wholesale past a bound; they are recomputed identically. A walk that visits more than
 *  {@code cap} lattice columns gives up and answers no without labelling anything. */
abstract class LatticeWalk {
    private static final int TILE=32,TILES=1<<14;
    /** A walk's answers: joined, apart, and (never a label) given up past the cap. */
    static final byte JOINED=1,APART=2,VAST=0;
    /** Blocks between lattice columns, and the lattice's offset from zero. */
    final int step,offset;
    private final int cap;
    private final ConcurrentHashMap<Long,byte[]> labels=new ConcurrentHashMap<>();
    LatticeWalk(int step,int offset,int cap) {this.step=step;this.offset=offset;this.cap=cap;}

    /** Whether a lattice column is ground the walk may cross. */
    abstract boolean passable(int x,int z);
    /** Whether the walk may step between two neighbouring lattice columns, both passable. */
    abstract boolean crossing(int x0,int z0,int x1,int z1);
    /** Whether a passable lattice column is the goal. */
    abstract boolean goal(int x,int z);
    /** How far the goal is thought to be, for the order of the walk only. */
    abstract double distance(int x,int z);

    /** The lattice column at or below-left of a block, on each axis. */
    final int floor(int v) {return Math.floorDiv(v-offset,step)*step+offset;}
    /** Whether the passable lattice column (x, z) is joined to the goal. */
    final boolean joined(int x0,int z0) {return walk(x0,z0)==JOINED;}
    /** The walk from the passable lattice column (x, z): {@link #JOINED}, {@link #APART}, or {@link #VAST} where it gave up
     *  past its cap, which {@link #joined} reads as no. */
    final byte walk(int x0,int z0) {
        byte held=label(x0,z0);
        if(held!=0) return held;
        var seen=new LongSet();var visited=new LongList();
        var queue=new PriorityQueue<Node>((a,b)->Double.compare(a.priority(),b.priority()));
        queue.add(new Node(distance(x0,z0),x0,z0));seen.add(key(x0,z0));
        while(!queue.isEmpty()) {
            var at=queue.poll();
            visited.add(key(at.x(),at.z()));
            if(visited.size>cap) return VAST;
            byte label=label(at.x(),at.z());
            if(label!=0) {mark(visited,label);return label;}
            if(goal(at.x(),at.z())) {mark(visited,JOINED);return JOINED;}
            for(int k=0;k<4;k++) {
                int nx=at.x()+DX[k]*step,nz=at.z()+DZ[k]*step;
                if(seen.contains(key(nx,nz))||!passable(nx,nz)||!crossing(at.x(),at.z(),nx,nz)) continue;
                seen.add(key(nx,nz));
                queue.add(new Node(distance(nx,nz),nx,nz));
            }
        }
        mark(visited,APART);
        return APART;
    }
    private record Node(double priority,int x,int z) {}
    private static final int[] DX={1,-1,0,0},DZ={0,0,1,-1};
    static long key(int x,int z) {return (long)x<<32^(z&0xFFFFFFFFL);}
    private byte label(int x,int z) {
        int px=Math.floorDiv(x-offset,step),pz=Math.floorDiv(z-offset,step);
        byte[] tile=labels.get(key(Math.floorDiv(px,TILE),Math.floorDiv(pz,TILE)));
        return tile==null?0:tile[Math.floorMod(pz,TILE)*TILE+Math.floorMod(px,TILE)];
    }
    private void mark(LongList visited,byte label) {
        if(labels.size()>TILES) labels.clear();
        for(int i=0;i<visited.size;i++) {
            long k=visited.items[i];int x=(int)(k>>32),z=(int)k;
            int px=Math.floorDiv(x-offset,step),pz=Math.floorDiv(z-offset,step);
            byte[] tile=labels.computeIfAbsent(key(Math.floorDiv(px,TILE),Math.floorDiv(pz,TILE)),t->new byte[TILE*TILE]);
            tile[Math.floorMod(pz,TILE)*TILE+Math.floorMod(px,TILE)]=label;
        }
    }

    /** Open-addressed set of lattice keys, so a walk across a large lake does not box a Long per column. */
    private static final class LongSet {
        private long[] keys=new long[1<<10];private boolean[] used=new boolean[1<<10];private int size;
        boolean contains(long k) {
            int mask=keys.length-1;
            for(int i=(int)(Noise.mix(k)&mask);used[i];i=(i+1)&mask) if(keys[i]==k) return true;
            return false;
        }
        void add(long k) {
            if(size*2>=keys.length) grow();
            int mask=keys.length-1;
            for(int i=(int)(Noise.mix(k)&mask);;i=(i+1)&mask) {
                if(!used[i]) {used[i]=true;keys[i]=k;size++;return;}
                if(keys[i]==k) return;
            }
        }
        private void grow() {
            long[] oldKeys=keys;boolean[] oldUsed=used;
            keys=new long[oldKeys.length*2];used=new boolean[oldKeys.length*2];size=0;
            for(int i=0;i<oldKeys.length;i++) if(oldUsed[i]) add(oldKeys[i]);
        }
    }
    private static final class LongList {
        long[] items=new long[256];int size;
        void add(long k) {if(size==items.length) items=Arrays.copyOf(items,size*2);items[size++]=k;}
    }
}
