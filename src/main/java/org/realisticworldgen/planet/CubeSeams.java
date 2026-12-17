package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** R226: the one mapping every engine system shares on a seamless CUBE planet — which REAL chunk and block a
 *  position in Minecraft's block plane is, and how its horizontal frame is turned.
 *
 *  The six face tiles of {@link CubeAtlas}'s net are the only chunks that exist. A position inside a tile is
 *  itself. A position outside the net is the real chunk the cube surface continues onto, reached through the
 *  seam that {@link CubeAtlas#fold} crosses — rotated as well as translated, since six of the seven seams turn
 *  the frame. There is never a second copy: generation, saving, ticking and lighting only ever see the tiles,
 *  and everything past an edge is resolved to them.
 *
 *  RESOLUTION IS PER CHUNK. A whole chunk outside the net takes the transform of its centre, so a raw chunk is
 *  always exactly one real chunk turned by a whole number of quarter turns. That keeps a chunk copy a pure
 *  rotation and makes block, chunk, light and tick resolution agree with one another by construction. It
 *  matters only at the eight cube corners: there two tiles claim the ground past both their edges, and the
 *  nearer-tile rule of {@link CubeAtlas#fold} splits that quarter along the diagonal out of the corner. Per
 *  chunk, that split is a staircase along chunk borders — the deliberate phase-1 corner (docs/SEAMLESS_CUBE.md).
 *
 *  Chunks stay on the chunk grid only if every tile edge is a chunk border, which is why a seamless cube needs a
 *  side that is a multiple of 32: rotations are about tile corners at multiples of side/2.
 *
 *  Pure Java, no Minecraft types: unit tested at every seam and corner (CubeSeamsTests). */
public final class CubeSeams {
    /** Block side of one face tile, and chunks along it. */
    public final int side,chunks;
    /** Where a raw chunk or block resolves: canonical coordinates and the quarter turns (0..3) that carry a
     *  horizontal vector from the raw frame into the canonical one — {@link CubeAtlas#rotate} with these turns. */
    public record Alias(int x,int z,int turns) {
        public boolean identity(int rawX,int rawZ) {return turns==0&&x==rawX&&z==rawZ;}
    }
    public CubeSeams(int side) {
        if(side<=0||side%32!=0) throw new IllegalArgumentException("A seamless cube needs a side that is a multiple of 32: "+side);
        this.side=side;this.chunks=side/16;
    }
    /** Tile column of a chunk coordinate: tiles start at col*side-side/2, which in chunks is col*chunks-chunks/2. */
    private int tile(int chunk) {return Math.floorDiv(chunk+chunks/2,chunks);}
    /** True when a chunk lies inside one of the six tiles — the only chunks that exist. */
    public boolean onNetChunk(int chunkX,int chunkZ) {
        int col=tile(chunkX),row=tile(chunkZ);
        return row==0?col>=-1&&col<=2:col==0&&(row==-1||row==1);
    }
    public boolean onNetBlock(int blockX,int blockZ) {return onNetChunk(blockX>>4,blockZ>>4);}
    /** The face whose tile holds a chunk, or -1 outside the net. */
    public int faceOfChunk(int chunkX,int chunkZ) {return CubeAtlas.faceAt(side,chunkX*16+8,chunkZ*16+8);}
    /** The real chunk a raw chunk is. Identity inside the net. */
    public Alias chunk(int chunkX,int chunkZ) {
        if(onNetChunk(chunkX,chunkZ)) return new Alias(chunkX,chunkZ,0);
        var p=CubeAtlas.fold(side,chunkX*16+8,chunkZ*16+8);
        return new Alias(Math.floorDiv((int)Math.floor(p.x()),16),Math.floorDiv((int)Math.floor(p.z()),16),p.turns());
    }
    /** The real block a raw block is: its chunk's transform, applied about the chunk's centre. */
    public Alias block(int blockX,int blockZ) {
        int cx=blockX>>4,cz=blockZ>>4;
        if(onNetChunk(cx,cz)) return new Alias(blockX,blockZ,0);
        var c=chunk(cx,cz);
        int lx=blockX&15,lz=blockZ&15;
        return new Alias(c.x*16+localX(lx,lz,c.turns),c.z*16+localZ(lx,lz,c.turns),c.turns);
    }
    /** A block's local x after its chunk turns: cells rotate about the chunk centre, matching CubeAtlas.rotate on
     *  their centres (one turn takes (dx,dz) to (-dz,dx)). {@code size} is 16 for blocks, 4 for biome quarts. */
    public static int localX(int lx,int lz,int turns) {return localX(lx,lz,turns,16);}
    public static int localZ(int lx,int lz,int turns) {return localZ(lx,lz,turns,16);}
    public static int localX(int lx,int lz,int turns,int size) {
        return switch(turns&3) {case 0->lx;case 1->size-1-lz;case 2->size-1-lx;default->lz;};
    }
    public static int localZ(int lx,int lz,int turns,int size) {
        return switch(turns&3) {case 0->lz;case 1->lx;case 2->size-1-lz;default->size-1-lx;};
    }
    /** Every raw chunk other than the chunk itself that resolves to this real chunk, with that raw chunk's turns.
     *  Empty for chunks away from the seams. A position resolves by at most two seam crossings (past a corner the
     *  further edge is crossed first, and the landing is then past at most one edge), so every image is one or
     *  two inverse crossings from the real chunk — each candidate is confirmed by resolving it forward. */
    public List<Alias> images(int chunkX,int chunkZ) {
        List<Alias> out=new ArrayList<>(2);
        int face=faceOfChunk(chunkX,chunkZ);
        if(face<0) return out;
        double x=chunkX*16+8,z=chunkZ*16+8;
        // Seamless net edges are crossed too: a point past a corner can cross a seam and then a net edge, whose
        // inverse starts by re-expressing this chunk in the neighbouring tile's frame.
        for(int s=0;s<4;s++) {
            var e=CubeAtlas.edge(face,s);
            double[] q=step(e,x,z);
            consider(out,q,chunkX,chunkZ);
            for(int s2=0;s2<4;s2++) {
                var e2=CubeAtlas.edge(e.neighbour(),s2);
                consider(out,step(e2,q[0],q[1]),chunkX,chunkZ);
            }
        }
        return out;
    }
    private void consider(List<Alias> out,double[] p,int chunkX,int chunkZ) {
        int rx=Math.floorDiv((int)Math.floor(p[0]),16),rz=Math.floorDiv((int)Math.floor(p[1]),16);
        if(onNetChunk(rx,rz)) return;
        // Only raw ground a player or a generation step can reach counts. Fold also resolves points far out in the
        // empty plane (whole belts away, or across two empty slots), and those are real images in its sense — but a
        // neighbour link through one would join chunks on opposite sides of the planet, spreading tickets everywhere.
        if(!withinReach(rx,rz)) return;
        var back=chunk(rx,rz);
        if(back.x!=chunkX||back.z!=chunkZ) return;
        for(var a:out) if(a.x==rx&&a.z==rz) return;
        out.add(new Alias(rx,rz,back.turns));
    }
    /** One seam crossing as a rigid motion of the whole plane: the formula CubeAtlas.fold applies to a point past
     *  a side, extended to any point. Applied to a point inside the far face it gives the unfolded position past
     *  the near face — the inverse crossing. */
    private double[] step(CubeAtlas.Edge e,double x,double z) {
        double lx=x-CubeAtlas.originX(side,e.face()),lz=z-CubeAtlas.originZ(side,e.face()),depth,along;
        switch(e.side()) {
            case CubeAtlas.WEST->{depth=-lx;along=lz;}
            case CubeAtlas.EAST->{depth=lx-side;along=lz;}
            case CubeAtlas.NORTH->{depth=-lz;along=lx;}
            default->{depth=lz-side;along=lx;}
        }
        if(e.flipped()) along=side-along;
        switch(e.neighbourSide()) {
            case CubeAtlas.WEST->{lx=depth;lz=along;}
            case CubeAtlas.EAST->{lx=side-depth;lz=along;}
            case CubeAtlas.NORTH->{lz=depth;lx=along;}
            default->{lz=side-depth;lx=along;}
        }
        return new double[]{CubeAtlas.originX(side,e.neighbour())+lx,CubeAtlas.originZ(side,e.neighbour())+lz};
    }
    /** True for a raw chunk on the net or within IMAGE_REACH chunks of it: the raw ground the engine ever touches. */
    public boolean withinReach(int chunkX,int chunkZ) {
        if(onNetChunk(chunkX,chunkZ)) return true;
        double cx=chunkX*16+8,cz=chunkZ*16+8;
        return CubeAtlas.excess(side,CubeAtlas.nearestFace(side,cx,cz),cx,cz)<=IMAGE_REACH*16;
    }
    /** How far past an edge, in chunks, an image can matter to the engine: a player stands at most a few blocks
     *  past the net and sees at most 32 chunks, and generation reaches 11 chunks further. */
    public static final int IMAGE_REACH=48;
    private final java.util.concurrent.ConcurrentHashMap<Long,List<Alias>> imageCache=new java.util.concurrent.ConcurrentHashMap<>();
    /** {@link #images}, limited to real chunks within {@link #IMAGE_REACH} of their tile's edge and cached: this is
     *  what the chunk sender and change broadcast ask on every chunk they handle. */
    public List<Alias> nearImages(int chunkX,int chunkZ) {
        int lx=Math.floorMod(chunkX+chunks/2,chunks),lz=Math.floorMod(chunkZ+chunks/2,chunks);
        if(Math.min(Math.min(lx,chunks-1-lx),Math.min(lz,chunks-1-lz))>IMAGE_REACH) return List.of();
        long key=pack(chunkX,chunkZ);
        var cached=imageCache.get(key);
        if(cached!=null) return cached;
        if(imageCache.size()>65_536) imageCache.clear();
        var computed=List.copyOf(images(chunkX,chunkZ));
        imageCache.put(key,computed);
        return computed;
    }
    /** How far, in chunks, the corner-aware neighbourhood reaches from a tile corner. Past it a chunk's neighbours
     *  are only ever its own eight or their single-seam continuations. */
    public static final int CORNER_REACH=64;
    /** True where a real chunk's neighbours on the cube are not simply its eight raw neighbours: within a chunk of
     *  a tile edge, or near a tile corner where a flat neighbourhood folds round the vertex. */
    public boolean irregular(int chunkX,int chunkZ) {
        int lx=Math.floorMod(chunkX+chunks/2,chunks),lz=Math.floorMod(chunkZ+chunks/2,chunks);
        boolean edgeX=lx<=0||lx>=chunks-1,edgeZ=lz<=0||lz>=chunks-1;
        if(edgeX||edgeZ) return true;
        boolean cornerX=lx<CORNER_REACH||lx>=chunks-CORNER_REACH,cornerZ=lz<CORNER_REACH||lz>=chunks-CORNER_REACH;
        return cornerX&&cornerZ;
    }
    /** The real chunks adjacent to a real chunk on the cube, as packed {@code (x,z)} longs in Minecraft's
     *  ChunkPos packing. Symmetric by construction: B is a neighbour of A exactly when some raw position of A (the
     *  chunk itself or one of its images) is raw-adjacent to some raw position of B. That is what lets chunk tickets
     *  propagate across a seam with the same distances they have anywhere else. */
    public long[] neighbours(int chunkX,int chunkZ) {
        var raws=new ArrayList<Alias>(images(chunkX,chunkZ));
        raws.add(new Alias(chunkX,chunkZ,0));
        long self=pack(chunkX,chunkZ);
        var seen=new java.util.LinkedHashSet<Long>();
        for(var r:raws) for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            if(dx==0&&dz==0) continue;
            // Both raw places must be reachable ground, or a link at the edge of reach would be one-sided.
            if(!withinReach(r.x+dx,r.z+dz)) continue;
            var a=chunk(r.x+dx,r.z+dz);
            long key=pack(a.x,a.z);
            if(key!=self) seen.add(key);
        }
        long[] out=new long[seen.size()];int i=0;
        for(long key:seen) out[i++]=key;
        return out;
    }
    /** Minecraft's ChunkPos.pack, restated so this class stays free of Minecraft types. */
    public static long pack(int x,int z) {return x&0xFFFFFFFFL|(z&0xFFFFFFFFL)<<32;}
    public static int unpackX(long packed) {return (int)(packed&0xFFFFFFFFL);}
    public static int unpackZ(long packed) {return (int)(packed>>>32&0xFFFFFFFFL);}
}
