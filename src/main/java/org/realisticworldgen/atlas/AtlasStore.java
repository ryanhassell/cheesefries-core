package org.realisticworldgen.atlas;

import java.io.*;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/** Sparse disk quadtree, confined to one IO worker. Memory and viewport work are capped.
 *
 *  LOD 0 tiles and the {@link AtlasJournal} are the recorded observations; every coarser level is derived
 *  from LOD 0 and can therefore be thrown away and recomputed, which is what {@link #rebuild()} does. */
public final class AtlasStore implements AutoCloseable {
    public static final int FORMAT=2, MAGIC=0x52574154, MAX_TILES=128, MAX_POINTS=4096, MAX_TILE_BYTES=32768;
    /** Oldest tile format this reader upgrades in place. Anything outside [MIN_READABLE_FORMAT, FORMAT] is preserved and ignored. */
    public static final int MIN_READABLE_FORMAT=1;
    public record Cell(AtlasSample sample,long explored) {}
    public record RebuildReport(long journalRecords,long restoredCells,long lodTiles,long journalCompacted,int quarantinedFiles,long explored,boolean tornJournal) {}
    private record Key(int level,int x,int z) {}
    private static final class Tile { final Cell[] cells=new Cell[64];boolean dirty; }
    private final Path root;
    private final Path pendingRepair;
    private final Consumer<String> warning;
    private final LinkedHashMap<Key,Tile> cache=new LinkedHashMap<>(128,.75f,true);
    private final AtlasJournal journal;
    public final int sideChunks,levels;
    private int migratedTiles,quarantinedFiles;
    private boolean marked,repairDue;
    public AtlasStore(Path root,int sideBlocks,Consumer<String> warning) throws IOException {
        if(sideBlocks<4096||sideBlocks>1048576||sideBlocks%16!=0) throw new IllegalArgumentException("Invalid atlas size");
        this.root=root;this.sideChunks=((sideBlocks+31)/32)*2;this.warning=warning;
        levels=32-Integer.numberOfLeadingZeros(sideChunks-1);
        journal=new AtlasJournal(root.resolve("journal.rwj"),sideChunks);
        pendingRepair=root.resolve("repair.pending");
        marked=repairDue=Files.isRegularFile(pendingRepair);
        // A store written before the journal existed has observations only in its tiles. Seed the journal
        // from them once, so the first corruption after an upgrade is as recoverable as any later one.
        if(!journal.exists()&&Files.isDirectory(root.resolve("lod0"))) journal.rewrite(lod0Samples());
        // The journal only grows when an observation changes, but a long-lived world still accumulates
        // superseded records. Past a generous multiple of what the explored chunks need, compact on open.
        else {
            long count=explored(); // Reading the root may itself quarantine a tile.
            // During recovery LOD 0 can be missing observations that only the journal still holds.
            // Replay before replacing an oversized log. A crash may have left the newest observations
            // only in the log, or reading the detail tiles for the first time may reveal corruption.
            if(!repairDue&&journal.size()>Math.max(JOURNAL_SLACK_BYTES,count*JOURNAL_BYTES_PER_CHUNK)) rebuild();
        }
    }
    public static final long JOURNAL_SLACK_BYTES=8L<<20, JOURNAL_BYTES_PER_CHUNK=512;
    /** Chunk-index origin of the 64x64 cell window a view at this centre reads. Shared with clients so they can key caches identically. */
    public static int[] viewOrigin(int sideChunks,int centerBlockX,int centerBlockZ,int level) {
        int size=1<<level,n=(sideChunks+size-1)/size;
        int cx=Math.clamp(Math.floorDiv(centerBlockX,16)+sideChunks/2,0,sideChunks-1)/size;
        int cz=Math.clamp(Math.floorDiv(centerBlockZ,16)+sideChunks/2,0,sideChunks-1)/size;
        return new int[]{Math.clamp(cx-32,0,Math.max(0,n-64)),Math.clamp(cz-32,0,Math.max(0,n-64))};
    }
    public static int[] viewOrigin(int sideChunks,int centerBlockX,int centerBlockZ,int level,boolean wrapped) {
        if(!wrapped) return viewOrigin(sideChunks,centerBlockX,centerBlockZ,level);
        int size=1<<level,n=(sideChunks+size-1)/size;
        if(n<=64) return new int[]{0,0};
        return new int[]{wrappedStart(centerBlockX,sideChunks,size,n),wrappedStart(centerBlockZ,sideChunks,size,n)};
    }
    private static int wrappedStart(int block,int chunks,int size,int n) {
        int offset=Math.floorMod((long)block+chunks*8,chunks*16);
        int start=offset/(16*size)-32;
        // A full-width view can intersect 65 cells. At a seam keep the larger
        // of its two partial edge cells. Leave interior windows unchanged.
        if((start<0||start>=n-64)&&offset%(16*size)>=8*size) start++;
        return Math.floorMod(start,n);
    }

    // Emit the wrapped prefix first so sparse pages retain the canonical
    // row-major order used by binary search, without sorting or extra reads.
    static int viewIndex(int start,int n,int index) {
        int prefix=n<=64?0:Math.max(0,start+64-n);
        return index<prefix?index:start+index-prefix;
    }
    public void record(AtlasSample sample) throws IOException {
        int x=sample.chunkX()+sideChunks/2,z=sample.chunkZ()+sideChunks/2;
        if(x<0||z<0||x>=sideChunks||z>=sideChunks) return;
        var old=get(0,x,z);
        // The service may record a visit before its next repair pass. A stale detail tile
        // would let this visit supersede a newer depth survey still held only in the log.
        if(repairDue) {rebuild();old=get(0,x,z);}
        sample=sample.retainKnownDepth(old==null?null:old.sample);
        if(old!=null&&old.sample.equals(sample)) return;
        journal.append(sample);
        try {
            // Keep visiting every ancestor, even when a parent is unchanged. A higher
            // tile may still need migration or repair. Each step just read its source.
            var source=set(0,x,z,new Cell(sample,1));
            for(int level=1;level<=levels;level++) {x>>=1;z>>=1;source=aggregate(level,x,z,source);}
        } catch(IOException e) {
            // A later successful flush cannot finish a parent chain abandoned on eviction.
            repairDue=true;
            throw e;
        }
        if(journal.pendingRecords()>=4096) flush();
    }
    // Rebuild scans whole tiles, including padding outside the final row and column.
    private void aggregate(int level,int x,int z) throws IOException {
        int n=(sideChunks+(1<<level)-1)>>level;
        if(x<0||z<0||x>=n||z>=n) return;
        aggregate(level,x,z,tile(new Key(level-1,x>>2,z>>2)));
    }
    /** Parents are built only from recorded observations, never interpolated unseen terrain.
     *
     *  A partly explored parent keeps one actual visited child, and the map draws only that child's own chunk. A fully
     *  explored parent is drawn over its whole footprint, so one arbitrary child would misdescribe it: its sample
     *  instead summarises the children, still placed at a visited chunk. Water or land is the majority state; height
     *  and floor are the mean of the children in that state; a river or lake anywhere inside is kept, so coastlines
     *  and rivers survive at coarse zoom. Only observations of the water itself vote on ice cover.
     *  Depth is known only if every water child knew it. */
    private Tile aggregate(int level,int x,int z,Tile source) throws IOException {
        // A 2x2 sibling group is aligned inside one 8x8 tile. Both load and record
        // reject out-of-bounds samples, so unused slots along the edge stay null.
        int start=((z&3)*8+(x&3))*2;
        var children=new ArrayList<Cell>(4);long count=0;
        for(int dz=0;dz<2;dz++) for(int dx=0;dx<2;dx++) {
            var child=source.cells[start+dz*8+dx];
            if(child!=null) {children.add(child);count+=child.explored;}
        }
        Cell value=null;
        if(!children.isEmpty()) {
            double cx=(x+.5)*(1<<level)-sideChunks/2.0,cz=(z+.5)*(1<<level)-sideChunks/2.0;
            if(count==1L<<(2*level)) {
                long water=children.stream().filter(c->c.sample.has(AtlasSample.WATER)).count();
                boolean wet=water*2>children.size()||water*2==children.size()&&nearest(children,cx,cz,null).sample.has(AtlasSample.WATER);
                value=new Cell(summary(nearest(children,cx,cz,wet).sample,children,wet),count);
            } else value=new Cell(nearest(children,cx,cz,null).sample,count);
        }
        var parent=tile(new Key(level,x>>3,z>>3));
        int index=(z&7)*8+(x&7);
        if(!Objects.equals(parent.cells[index],value)) {parent.cells[index]=value;parent.dirty=true;}
        return parent;
    }
    private static Cell nearest(List<Cell> children,double cx,double cz,Boolean water) {
        Cell best=null;double nearest=Double.POSITIVE_INFINITY;
        for(var child:children) {
            if(water!=null&&child.sample.has(AtlasSample.WATER)!=water) continue;
            double distance=Math.pow(child.sample.chunkX()+.5-cx,2)+Math.pow(child.sample.chunkZ()+.5-cz,2);
            if(distance<nearest) {nearest=distance;best=child;}
        }
        return best;
    }
    static AtlasSample summary(AtlasSample base,List<Cell> children,boolean wet) {
        long height=0,floor=0;int same=0,depth=0,snow=0,waterVotes=0,iceVotes=0;boolean river=false,lake=false;
        for(var child:children) {
            var s=child.sample;river|=s.has(AtlasSample.RIVER);lake|=s.has(AtlasSample.LAKE);if(s.has(AtlasSample.SNOW)) snow++;
            if(wet?s.has(AtlasSample.WATER):s.has(AtlasSample.RIVER|AtlasSample.LAKE)) {
                waterVotes++;
                if(s.has(AtlasSample.SNOW)) iceVotes++;
            }
            if(s.has(AtlasSample.WATER)==wet) {height+=s.height();floor+=s.floor();same++;if(s.has(AtlasSample.DEPTH_KNOWN)) depth++;}
        }
        boolean snowy=waterVotes>0?iceVotes*2>=waterVotes:snow*2>=children.size();
        int flags=(wet?AtlasSample.WATER:0)|(wet&&depth==same?AtlasSample.DEPTH_KNOWN:0)|(snowy?AtlasSample.SNOW:0)|
                (river?AtlasSample.RIVER:0)|(lake?AtlasSample.LAKE:0);
        return new AtlasSample(base.chunkX(),base.chunkZ(),(int)Math.round(height/(double)same),(int)Math.round(floor/(double)same),base.color(),base.biomeColor(),base.biome(),
                base.temperature(),base.precipitation(),base.age(),base.uplift(),base.flow(),base.basin(),base.plate(),base.sediment(),
                base.currentX(),base.currentZ(),base.province(),base.boundary(),flags);
    }
    public AtlasSample known(int chunkX,int chunkZ) throws IOException {
        var cell=get(0,chunkX+sideChunks/2,chunkZ+sideChunks/2);return cell==null?null:cell.sample;
    }
    public long explored() throws IOException {var root=get(levels,0,0);return root==null?0:root.explored;}
    public List<Cell> view(int centerBlockX,int centerBlockZ,int level) throws IOException {
        return view(centerBlockX,centerBlockZ,level,false);
    }
    public List<Cell> view(int centerBlockX,int centerBlockZ,int level,boolean wrapped) throws IOException {
        return view(centerBlockX,centerBlockZ,level,wrapped,null);
    }
    /** With an idle helper, overlap two adjacent file reads. The caller still owns all store state. */
    public List<Cell> view(int centerBlockX,int centerBlockZ,int level,boolean wrapped,ForkJoinPool helper) throws IOException {
        if(level<0||level>levels) throw new IllegalArgumentException("Invalid atlas LOD");
        int size=1<<level,n=(sideChunks+size-1)/size,width=Math.min(64,n);
        int[] origin=viewOrigin(sideChunks,centerBlockX,centerBlockZ,level,wrapped);
        var result=new ArrayList<Cell>();
        for(int row=0;row<width;row++) {
            int z=viewIndex(origin[1],n,row);
            for(int col=0;col<width;) {
                int tx=viewIndex(origin[0],n,col)>>3,end=col+1;
                while(end<width&&(viewIndex(origin[0],n,end)>>3)==tx) end++;
                // At a seam the prefix ends mid-tile. Look up the next visible tile, never assume tx+1.
                int nextX=end<width?viewIndex(origin[0],n,end)>>3:-1;
                var tile=tile(new Key(level,tx,z>>3),helper,nextX,null);
                for(;col<end;col++) {
                    int x=viewIndex(origin[0],n,col);
                    var cell=tile.cells[(z&7)*8+(x&7)];if(cell!=null) result.add(cell);
                }
            }
        }
        return List.copyOf(result);
    }
    private Cell get(int level,int x,int z) throws IOException {
        int n=(sideChunks+(1<<level)-1)>>level;
        if(x<0||z<0||x>=n||z>=n) return null;
        return tile(new Key(level,x>>3,z>>3)).cells[(z&7)*8+(x&7)];
    }
    private Tile set(int level,int x,int z,Cell value) throws IOException {
        var tile=tile(new Key(level,x>>3,z>>3));tile.cells[(z&7)*8+(x&7)]=value;tile.dirty=true;
        return tile;
    }
    private Path directory(int level) {return root.resolve("lod"+level);}
    private Path path(Key key) {return directory(key.level).resolve(key.x+"_"+key.z+".rwa");}
    // Only bytes cross threads. Do not let a helper read an unflushed resident tile.
    private FutureTask<byte[]> readAhead(Key next,ForkJoinPool helper) {
        if(cache.containsKey(next)||helper.isShutdown()||helper.hasQueuedSubmissions()) return null;
        var file=path(next);
        var pending=new FutureTask<>(()->Files.exists(file)?readBytes(file):null);
        try {helper.execute(pending);return pending;}
        catch(RejectedExecutionException shuttingDown) {return null;}
    }

    // Claim the task here if it hasn't started, including during shutdown. Read failures
    // retry on the owner so migration and corruption recovery follow the usual code path.
    private static byte[] finish(FutureTask<byte[]> pending) {
        pending.run();
        boolean interrupted=false;
        try {
            for(;;) {
                try {return pending.get();}
                catch(InterruptedException e) {interrupted=true;}
                catch(CancellationException e) {return null;}
                catch(ExecutionException e) {
                    if(e.getCause() instanceof Error fatal) throw fatal;
                    return null;
                }
            }
        } finally {if(interrupted) Thread.currentThread().interrupt();}
    }

    private static byte[] readBytes(Path file) throws IOException {
        try(var in=FileChannel.open(file)) {
            long count=in.size();
            if(count>MAX_TILE_BYTES) throw new IOException("Oversized atlas tile");
            if(count<32) throw new IOException("Truncated atlas tile");
            var data=ByteBuffer.allocate((int)count);
            while(data.hasRemaining()) if(in.read(data)<=0) throw new IOException("Truncated atlas tile");
            if(in.size()!=count) throw new IOException("Atlas tile changed size");
            return data.array();
        }
    }

    private Tile tile(Key key) throws IOException {return tile(key,null,-1,null);}
    private Tile tile(Key key,ForkJoinPool helper,int nextX,byte[] ready) throws IOException {
        var tile=cache.get(key);if(tile!=null) return tile;
        if(cache.size()>=MAX_TILES) {var oldest=cache.entrySet().iterator();var entry=oldest.next();write(entry.getKey(),entry.getValue());oldest.remove();}
        Path file=path(key);
        if(ready==null&&!Files.exists(file)) {
            tile=new Tile();cache.put(key,tile);return tile;
        }
        Key next=helper!=null&&nextX>=0?new Key(key.level,nextX,key.z):null;
        var pending=next==null?null:readAhead(next,helper);
        byte[] bytes;
        try {tile=load(key,file,ready);}
        finally {bytes=pending==null?null:finish(pending);}
        cache.put(key,tile);
        if(bytes!=null) tile(next,null,-1,bytes);
        return tile;
    }
    /** Version-dispatching reader. A format this build understands is upgraded in memory and rewritten as the
     *  current format on the next flush; a damaged or newer file is moved aside, never overwritten or guessed at. */
    private Tile load(Key key,Path file,byte[] ready) throws IOException {
        var tile=new Tile();
        try {
            byte[] bytes=ready==null?readBytes(file):ready;
            var crc=new CRC32();crc.update(bytes,0,bytes.length-8);
            try(var in=new DataInputStream(new ByteArrayInputStream(bytes))) {
                if(in.readInt()!=MAGIC) throw new IOException("Not an atlas tile");
                int format=in.readInt();
                if(format<MIN_READABLE_FORMAT||format>FORMAT) {
                    quarantine(file,".unsupported-","uses atlas format "+format+", which this build cannot read; it was preserved for a build that can");
                    return new Tile();
                }
                if(in.readInt()!=sideChunks||in.readInt()!=key.level||in.readInt()!=key.x||in.readInt()!=key.z) throw new IOException("Atlas identity mismatch");
                for(int i=0;i<64;i++) if(in.readBoolean()) {
                    long count=in.readLong();var sample=AtlasSample.read(in,format==1?AtlasSample.WIRE_V1:AtlasSample.WIRE_V2);
                    int sx=sample.chunkX()+sideChunks/2,sz=sample.chunkZ()+sideChunks/2;
                    if(count<1||count>(1L<<(key.level*2))||sx<0||sz<0||sx>=sideChunks||sz>=sideChunks||
                            (sx>>key.level)!=key.x*8+i%8||(sz>>key.level)!=key.z*8+i/8)
                        throw new IOException("Invalid atlas coverage");
                    tile.cells[i]=new Cell(sample,count);
                }
                if(in.readLong()!=crc.getValue()||in.available()!=0) throw new IOException("Atlas checksum mismatch");
                if(format<FORMAT) {tile.dirty=true;migratedTiles++;}
            }
        } catch(IOException|RuntimeException e) {
            quarantine(file,".corrupt-",e.getMessage()+". Its cells stay unknown until rebuilt from the journal or revisited");
            return new Tile();
        }
        return tile;
    }
    // The service can evict this store or shut down before its next repair pass. Mark it before
    // moving a tile or rebuilding in place, so reopening the store also retries interrupted repairs.
    private void requestRepair() throws IOException {
        markPending();
        repairDue=true;
    }
    private void markPending() throws IOException {
        if(marked) return;
        Files.createDirectories(root);
        Files.createFile(pendingRepair);
        marked=true;
    }
    private void flushJournal() throws IOException {
        // An eviction can publish the journal well before flush writes the last dirty tile.
        // On a clean batch only a restart should see a repair request.
        if(journal.pendingRecords()==0) return;
        markPending();
        journal.flush(warning);
    }
    private void quarantine(Path file,String suffix,String reason) throws IOException {
        Path moved=file.resolveSibling(file.getFileName()+suffix+UUID.randomUUID());
        // Losing a parent only loses derived data, and losing LOD 0 leaves stale parents; either way the
        // coarse levels no longer describe LOD 0 and must be recomputed rather than trusted.
        requestRepair();
        Files.move(file,moved);quarantinedFiles++;
        warning.accept("Quarantined atlas tile "+file+" as "+moved.getFileName()+": "+reason+".");
    }
    private void write(Key key,Tile tile) throws IOException {
        if(!tile.dirty) return;
        flushJournal();
        Path destination=path(key);
        if(Arrays.stream(tile.cells).allMatch(Objects::isNull)) {Files.deleteIfExists(destination);tile.dirty=false;return;}
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeInt(sideChunks);out.writeInt(key.level);out.writeInt(key.x);out.writeInt(key.z);
            for(var cell:tile.cells) {out.writeBoolean(cell!=null);if(cell!=null) {out.writeLong(cell.explored);cell.sample.write(out);}}
            var crc=new CRC32();crc.update(bytes.toByteArray());out.writeLong(crc.getValue());
        }
        Files.createDirectories(destination.getParent());
        Path temporary=destination.resolveSibling(destination.getFileName()+".tmp");
        try(var channel=FileChannel.open(temporary,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)) {
            var buffer=ByteBuffer.wrap(bytes.toByteArray());while(buffer.hasRemaining()) channel.write(buffer);channel.force(true);
        }
        try {Files.move(temporary,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException e) {Files.move(temporary,destination,StandardCopyOption.REPLACE_EXISTING);}
        tile.dirty=false;
    }
    /** Reconstructs the whole store from what was recorded, never from terrain.
     *
     *  1. Replays the journal into LOD 0, so observations in a lost or corrupt LOD 0 tile come back.
     *  2. Discards every coarser level and recomputes it from LOD 0 alone, tile by tile, which repairs
     *     quarantined parents and stale explored counts with memory bounded by one level's tile keys.
     *  3. Compacts the journal to one record per explored chunk.
     *  Nothing here can add a chunk that was not recorded as visited. */
    public RebuildReport rebuild() throws IOException {
        int quarantinedBefore=quarantinedFiles;
        requestRepair();
        flush();
        long[] restored={0};
        var replay=journal.replay(sample->{
            int x=sample.chunkX()+sideChunks/2,z=sample.chunkZ()+sideChunks/2;
            if(x<0||z<0||x>=sideChunks||z>=sideChunks) return;
            try {
                var old=get(0,x,z);
                if(old==null||!old.sample.equals(sample)) {set(0,x,z,new Cell(sample,1));restored[0]++;}
            } catch(IOException e) {throw new UncheckedIOException(e);}
        },warning);
        flush();cache.clear();
        long lodTiles=0;
        for(int level=1;level<=levels;level++) {
            deleteTiles(level);
            var parents=new TreeSet<Long>();
            for(long child:tileKeys(level-1)) parents.add(pack((int)(child>>32)>>1,(int)child>>1));
            for(long parent:parents) {
                int tx=(int)(parent>>32),tz=(int)parent;
                for(int cz=0;cz<8;cz++) for(int cx=0;cx<8;cx++) aggregate(level,tx*8+cx,tz*8+cz);
                lodTiles++;
            }
            flush();cache.clear();
        }
        long compacted=journal.rewrite(lod0Samples());
        long count=explored();
        Files.deleteIfExists(pendingRepair);
        marked=repairDue=false;
        return new RebuildReport(replay.records(),restored[0],lodTiles,compacted,quarantinedFiles-quarantinedBefore,count,replay.torn());
    }
    private static long pack(int x,int z) {return ((long)x<<32)|(z&0xffffffffL);}
    private List<Long> tileKeys(int level) throws IOException {
        Path directory=directory(level);if(!Files.isDirectory(directory)) return List.of();
        var keys=new ArrayList<Long>();
        try(var files=Files.list(directory)) {
            for(var file:(Iterable<Path>)files::iterator) {
                String name=file.getFileName().toString();
                if(!name.matches("-?\\d+_-?\\d+\\.rwa")) continue;
                String[] parts=name.substring(0,name.length()-4).split("_");
                keys.add(pack(Integer.parseInt(parts[0]),Integer.parseInt(parts[1])));
            }
        }
        return keys;
    }
    private void deleteTiles(int level) throws IOException {
        Path directory=directory(level);if(!Files.isDirectory(directory)) return;
        try(var files=Files.list(directory)) {
            for(var file:(Iterable<Path>)files::iterator) {
                String name=file.getFileName().toString();
                // Derived tiles only. Quarantined files stay for inspection.
                if(name.endsWith(".rwa")||name.endsWith(".rwa.tmp")) Files.delete(file);
            }
        }
    }
    /** Streams every readable LOD 0 observation, tile by tile, through the ordinary validating reader. */
    private Iterable<AtlasSample> lod0Samples() throws IOException {
        flush();
        var keys=tileKeys(0);
        return ()->new Iterator<>() {
            private int tileIndex=-1,cell=64;private Tile current;private AtlasSample next=advance();
            private AtlasSample advance() {
                try {
                    while(true) {
                        while(current!=null&&cell<64) {var value=current.cells[cell++];if(value!=null) return value.sample;}
                        if(++tileIndex>=keys.size()) return null;
                        long key=keys.get(tileIndex);current=tile(new Key(0,(int)(key>>32),(int)key));cell=0;
                    }
                } catch(IOException e) {throw new UncheckedIOException(e);}
            }
            @Override public boolean hasNext() {return next!=null;}
            @Override public AtlasSample next() {if(next==null) throw new NoSuchElementException();var value=next;next=advance();return value;}
        };
    }
    public int cachedTiles() {return cache.size();}
    public int migratedTiles() {return migratedTiles;}
    public int quarantinedFiles() {return quarantinedFiles;}
    /** True across reopens after quarantine, an interrupted flush or an interrupted rebuild. */
    public boolean repairDue() {return repairDue;}
    public long journalBytes() throws IOException {return journal.size();}
    public void flush() throws IOException {
        flushJournal();
        for(var entry:cache.entrySet()) write(entry.getKey(),entry.getValue());
        if(marked&&!repairDue) {
            Files.deleteIfExists(pendingRepair);
            marked=false;
        }
    }
    @Override public void close() throws IOException {flush();cache.clear();}
}
