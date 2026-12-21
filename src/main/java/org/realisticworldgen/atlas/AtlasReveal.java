package org.realisticworldgen.atlas;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/** R248. What an atlas has been granted beyond what its owner explored: the whole planet, or a few rectangles of chunks.
 *
 *  Only the grant is recorded, never terrain. A revealed view is answered from the planet model on demand
 *  (RevealedTerrain on the server) and nothing it draws enters the tiles or the journal, so revealing a VERY_LARGE planet
 *  writes one short file, and taking the reveal back ({@link #clear}) returns the atlas to exactly what was explored.
 *
 *  Regions are inclusive chunk rectangles in the atlas's signed chunk coordinates. A region wholly inside another is
 *  dropped, and one that swallows others replaces them, so repeated reveals around a player stay a handful of entries;
 *  the set is capped at {@link #MAX_REGIONS}, and a reveal past the cap is refused rather than widened, because widening
 *  would show ground nobody granted. File: {@code reveal.properties} beside the owner's tiles, {@code format=1},
 *  {@code all=true|false}, and one {@code region.N=minX,minZ,maxX,maxZ} per region. */
public final class AtlasReveal {
    public static final int FORMAT=1, MAX_REGIONS=64;
    public static final String FILE="reveal.properties";
    public record Region(int minX,int minZ,int maxX,int maxZ) {
        public Region {if(minX>maxX||minZ>maxZ) throw new IllegalArgumentException("Empty reveal region");}
        public boolean contains(int x,int z) {return x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ;}
        public boolean contains(Region other) {return other.minX>=minX&&other.maxX<=maxX&&other.minZ>=minZ&&other.maxZ<=maxZ;}
        public long area() {return ((long)maxX-minX+1)*((long)maxZ-minZ+1);}
        /** The overlap with another rectangle, or null. */
        public Region clip(Region other) {
            int x0=Math.max(minX,other.minX),z0=Math.max(minZ,other.minZ),x1=Math.min(maxX,other.maxX),z1=Math.min(maxZ,other.maxZ);
            return x0>x1||z0>z1?null:new Region(x0,z0,x1,z1);
        }
    }
    private boolean all;
    private final List<Region> regions=new ArrayList<>();

    public AtlasReveal() {}
    public boolean all() {return all;}
    public List<Region> regions() {return List.copyOf(regions);}
    public boolean isEmpty() {return !all&&regions.isEmpty();}
    /** Reveals the whole planet. The regions it makes redundant are dropped. */
    public void revealAll() {all=true;regions.clear();}
    /** Back to explored-only. */
    public void clear() {all=false;regions.clear();}
    /** Adds a rectangle. False, with nothing changed, when the set is full and the rectangle is not already covered. */
    public boolean add(Region region) {
        if(all) return true;
        for(var held:regions) if(held.contains(region)) return true;
        var kept=new ArrayList<Region>(regions.size()+1);
        for(var held:regions) if(!region.contains(held)) kept.add(held);
        if(kept.size()>=MAX_REGIONS) return false;
        kept.add(region);
        regions.clear();regions.addAll(kept);
        return true;
    }
    /** Whether one chunk is revealed. */
    public boolean covers(int chunkX,int chunkZ) {
        if(all) return true;
        for(var r:regions) if(r.contains(chunkX,chunkZ)) return true;
        return false;
    }
    /** Chunks of a footprint the reveal covers, counted once however many regions overlap there: coordinate compression over
     *  the clipped regions, at most (2 * MAX_REGIONS)^2 compressed cells. */
    public long covered(Region footprint) {
        if(all) return footprint.area();
        var clipped=new ArrayList<Region>();
        for(var r:regions) {
            // Personal and shared grants can overlap. Once this footprint
            // is covered in full, their union cannot add another chunk.
            if(r.contains(footprint)) return footprint.area();
            var c=r.clip(footprint);if(c!=null) clipped.add(c);
        }
        if(clipped.isEmpty()) return 0;
        if(clipped.size()==1) return clipped.getFirst().area();
        var xs=new TreeSet<Long>();var zs=new TreeSet<Long>();
        for(var c:clipped) {xs.add((long)c.minX);xs.add((long)c.maxX+1);zs.add((long)c.minZ);zs.add((long)c.maxZ+1);}
        long[] x=xs.stream().mapToLong(Long::longValue).toArray(),z=zs.stream().mapToLong(Long::longValue).toArray();
        long total=0;
        for(int i=0;i+1<x.length;i++) for(int j=0;j+1<z.length;j++) {
            for(var c:clipped) if(x[i]>=c.minX&&x[i]<=c.maxX&&z[j]>=c.minZ&&z[j]<=c.maxZ) {total+=(x[i+1]-x[i])*(z[j+1]-z[j]);break;}
        }
        return total;
    }
    /** The revealed chunk of a footprint nearest its centre, as {x, z}, or null when none is revealed.
     *  Break ties by lower z then lower x, matching the whole-planet choice and the store's row order.
     *  Equivalent personal and shared grants can list the same ground in different orders. */
    public int[] representative(Region footprint) {
        double cx=(footprint.minX+footprint.maxX)/2.0,cz=(footprint.minZ+footprint.maxZ)/2.0;
        if(all) return new int[]{(int)Math.floor(cx),(int)Math.floor(cz)};
        int[] best=null;double nearest=Double.POSITIVE_INFINITY;
        for(var r:regions) {
            var c=r.clip(footprint);if(c==null) continue;
            int x=(int)Math.clamp(Math.floor(cx),c.minX,c.maxX),z=(int)Math.clamp(Math.floor(cz),c.minZ,c.maxZ);
            double dx=x-cx,dz=z-cz,d=dx*dx+dz*dz;
            if(best==null||d<nearest||d==nearest&&(z<best[1]||z==best[1]&&x<best[0])) {
                nearest=d;best=new int[]{x,z};
            }
        }
        return best;
    }
    /** What two grants reveal together. */
    public static AtlasReveal union(AtlasReveal a,AtlasReveal b) {
        var out=new AtlasReveal();
        if(a.all||b.all) {out.all=true;return out;}
        out.regions.addAll(a.regions);out.regions.addAll(b.regions);
        return out;
    }
    public static AtlasReveal everything() {var out=new AtlasReveal();out.all=true;return out;}

    /** A revealed chunk's sample, made on demand; see RevealedTerrain on the server. */
    @FunctionalInterface public interface Samples {AtlasSample at(int chunkX,int chunkZ);}
    /** The cells of one view window, the same window {@link AtlasStore#view} reads, with what this grant reveals filled in.
     *
     *  A cell whose whole footprint was explored keeps its recorded sample: observed blocks beat the model's reading. A cell
     *  whose whole footprint is revealed is drawn whole, from a sample at its revealed chunk nearest the centre. A cell only
     *  partly revealed and never explored carries that one revealed chunk, counted as partly explored, which the map draws as
     *  that chunk alone; a partly explored one keeps its recorded sample. A cell with nothing revealed is exactly what the
     *  store holds, so a viewer without a grant sees what they saw before. Samples are made in parallel on the calling
     *  pool. */
    public static List<AtlasStore.Cell> window(List<AtlasStore.Cell> recorded,AtlasReveal grant,int sideChunks,int level,int centerX,int centerZ,Samples samples) {
        return window(recorded,grant,sideChunks,level,centerX,centerZ,false,samples);
    }
    public static List<AtlasStore.Cell> window(List<AtlasStore.Cell> recorded,AtlasReveal grant,int sideChunks,int level,
                                                int centerX,int centerZ,boolean wrapped,Samples samples) {
        if(grant.isEmpty()) return recorded;
        int size=1<<level,n=(sideChunks+size-1)/size,half=sideChunks/2;
        int[] origin=AtlasStore.viewOrigin(sideChunks,centerX,centerZ,level,wrapped);
        int width=Math.min(64,n);
        long full=1L<<(2*level);
        var slots=new AtlasStore.Cell[width*width];
        // Index observations in the output grid itself. The old packed Long
        // keys hashed a 64 x 64 aligned survey into just 64 collision chains.
        for(var cell:recorded) {
            int col=viewSlot((cell.sample().chunkX()+half)>>level,origin[0],n,width);
            int row=viewSlot((cell.sample().chunkZ()+half)>>level,origin[1],n,width);
            if(col>=0&&row>=0) slots[row*width+col]=cell;
        }
        record Want(int slot,int chunkX,int chunkZ,long explored) {}
        var wants=new ArrayList<Want>();
        for(int row=0;row<width;row++) for(int col=0;col<width;col++) {
            int x=AtlasStore.viewIndex(origin[0],n,col),z=AtlasStore.viewIndex(origin[1],n,row);
            int slot=row*width+col;
            var held=slots[slot];
            if(held!=null&&held.explored()==full) continue;
            var footprint=new Region(x*size-half,z*size-half,Math.min((x+1)*size,sideChunks)-1-half,Math.min((z+1)*size,sideChunks)-1-half);
            long covered=grant.covered(footprint);
            if(covered>0&&(covered==footprint.area()||held==null)) {
                int[] at=grant.representative(footprint);
                wants.add(new Want(slot,at[0],at[1],covered==footprint.area()?full:Math.min(covered,full-1)));
            }
        }
        if(!wants.isEmpty()) wants.parallelStream().forEach(w->slots[w.slot()]=new AtlasStore.Cell(samples.at(w.chunkX(),w.chunkZ()),w.explored()));
        var out=new ArrayList<AtlasStore.Cell>(slots.length);
        for(var cell:slots) if(cell!=null) out.add(cell);
        return List.copyOf(out);
    }

    // Inverse of AtlasStore.viewIndex. The low wrapped prefix precedes the
    // high tail. Never fold out-of-window observations into an unrelated slot.
    private static int viewSlot(int axis,int start,int n,int width) {
        if(axis<0||axis>=n) return -1;
        int prefix=Math.max(0,start+width-n);
        if(axis<prefix) return axis;
        if(axis<start||axis>=start+width) return -1;
        return prefix+axis-start;
    }

    /** Reads a grant; a missing file is an empty grant, and a damaged one is reported and read as empty, which reveals nothing. */
    public static AtlasReveal read(Path file,Consumer<String> warning) {
        var out=new AtlasReveal();
        if(!Files.exists(file)) return out;
        try(var reader=Files.newBufferedReader(file,StandardCharsets.UTF_8)) {
            var props=new Properties();props.load(reader);
            if(!String.valueOf(FORMAT).equals(props.getProperty("format"))) throw new IOException("unsupported reveal format "+props.getProperty("format"));
            out.all=Boolean.parseBoolean(props.getProperty("all","false"));
            var keys=new TreeSet<String>();
            for(var key:props.stringPropertyNames()) if(key.startsWith("region.")) keys.add(key);
            for(var key:keys) {
                String[] parts=props.getProperty(key).split(",");
                if(parts.length!=4) throw new IOException("malformed "+key);
                if(!out.add(new Region(Integer.parseInt(parts[0].trim()),Integer.parseInt(parts[1].trim()),Integer.parseInt(parts[2].trim()),Integer.parseInt(parts[3].trim()))))
                    throw new IOException("more than "+MAX_REGIONS+" regions");
            }
            if(out.all) out.regions.clear();
        } catch(IOException|RuntimeException e) {
            warning.accept("Ignoring unreadable atlas reveal "+file+" ("+e.getMessage()+"); the atlas shows only what was explored.");
            return new AtlasReveal();
        }
        return out;
    }
    /** Writes the grant atomically, or deletes the file when the grant is empty. */
    public void write(Path file) throws IOException {
        if(isEmpty()) {Files.deleteIfExists(file);return;}
        var text=new StringBuilder("format="+FORMAT+"\nall="+all+"\n");
        for(int i=0;i<regions.size();i++) {
            var r=regions.get(i);
            text.append(String.format(Locale.ROOT,"region.%02d=%d,%d,%d,%d%n",i,r.minX,r.minZ,r.maxX,r.maxZ).replace("\r",""));
        }
        Files.createDirectories(file.getParent());
        Path temporary=file.resolveSibling(file.getFileName()+".tmp");
        Files.writeString(temporary,text,StandardCharsets.UTF_8);
        try {Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException e) {Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
    }
}
