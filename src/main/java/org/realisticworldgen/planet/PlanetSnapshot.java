package org.realisticworldgen.planet;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.function.Consumer;
import java.util.zip.*;

/** Full coarse-model snapshots with bounded decoding, a checksum and atomic durable replacement. */
public final class PlanetSnapshot {
    private static final int MAGIC=0x52575053,FORMAT=2;// 2: the erosion's sediment load and carry (RT-3); an older snapshot is refused and the planet rebuilt
    private PlanetSnapshot() {}
    public static PlanetModel loadOrCreate(Path manifest,long seed,PlanetConfig config,Consumer<String> progress) throws IOException {
        return loadOrCreate(manifest,seed,config,progress,false);
    }
    /** The generator supplies its saved choice on every open, even when rebuilding a missing snapshot. */
    public static PlanetModel loadOrCreate(Path manifest,long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds) throws IOException {
        return loadOrCreate(manifest,seed,config,progress,alpineLakeBeds,false);
    }
    public static PlanetModel loadOrCreate(Path manifest,long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst) throws IOException {
        return loadOrCreate(manifest,seed,config,progress,alpineLakeBeds,coastalKarst,false);
    }
    public static PlanetModel loadOrCreate(Path manifest,long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks) throws IOException {
        return loadOrCreate(manifest,seed,config,progress,alpineLakeBeds,coastalKarst,taperedSeaStacks,false);
    }
    public static PlanetModel loadOrCreate(Path manifest,long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) throws IOException {
        Path snapshot=manifest.resolveSibling(manifest.getFileName()+".model");
        Path denCache=manifest.resolveSibling(manifest.getFileName()+".beardens");
        PlanetStore.Manifest saved=PlanetStore.readForStartup(manifest);
        if(saved!=null&&(saved.seed()!=seed||!saved.config().equals(config)||saved.algorithm()!=PlanetModel.ALGORITHM_VERSION))
            throw new IOException("Saved planet settings/algorithm mismatch: "+manifest+". Restore the original generator before loading.");
        // RT-3: rebuild the missing load and carry from the seed. The manifest fingerprint
        // covers only height, moisture and downstream links, so check the other stored
        // generation fields against the staged rebuild before replacing a legacy snapshot.
        boolean exists=PlanetStore.present(snapshot);
        if(exists&&saved==null) throw new IOException("Planet snapshot has no generation manifest: "+manifest);
        long legacy=exists?legacyChecksum(snapshot,seed,config):-1;
        if(legacy>=0) {
            progress.accept("Planet snapshot is an older format; rebuilding the planet once");
            PlanetModel model=generate(seed,config,progress,saved,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Rebuilt planet fingerprint differs from the world manifest");
            write(snapshot,model,(tmp,checksum)->{
                verifyUpgrade(snapshot,tmp,model,legacy,checksum);
                if(!saved.equals(PlanetStore.read(manifest)))
                    throw new IOException("Planet files changed during snapshot upgrade: "+manifest);
                Files.move(tmp,snapshot,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            });
            model.bearDenSidecar(denCache);return model;
        }
        if(exists) {
            var before=PlanetStore.attributes(snapshot);
            progress.accept("Loading persisted planet fields");
            PlanetModel model=read(snapshot,seed,config,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Snapshot fingerprint differs from the world manifest");
            progress.accept("Persisted planet loaded in "+Math.round(model.creationNanos/1e6)+" ms");
            // Rebuilding derived fields can take time. A valid checksum describes the
            // stream we opened, even if a concurrent restore has replaced its path.
            var after=PlanetStore.attributes(snapshot);
            if(before.size()!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())||
                    !before.creationTime().equals(after.creationTime())||!java.util.Objects.equals(before.fileKey(),after.fileKey()))
                throw new IOException("Planet snapshot changed during load: "+snapshot);
            if(!saved.equals(PlanetStore.read(manifest))) throw new IOException("Planet manifest changed during load: "+manifest);
            model.bearDenSidecar(denCache);return model;
        }
        if(saved!=null) progress.accept("Planet snapshot missing. Rebuilding and checking the saved fingerprint");
        PlanetModel model=generate(seed,config,progress,saved,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
        write(snapshot,model,(tmp,checksum)->{
            if(PlanetStore.present(snapshot)) throw new FileAlreadyExistsException(snapshot.toString());
            if(saved==null) PlanetStore.verifyOrCreate(manifest,model);
            else if(saved.fingerprint()!=model.fingerprint()||!saved.equals(PlanetStore.read(manifest)))
                throw new IOException("Rebuilt planet or manifest changed during snapshot recovery: "+manifest);
            Files.move(tmp,snapshot);
        });
        model.bearDenSidecar(denCache);return model;
    }
    /** Missing or legacy snapshots must still match their original manifest before any write. */
    private static PlanetModel generate(long seed,PlanetConfig config,Consumer<String> progress,PlanetStore.Manifest saved,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) {
        {
            PlanetModel current=new PlanetModel(seed,config,progress,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
            if(saved==null||saved.fingerprint()==current.fingerprint()) return current;
        }
        progress.accept("Checking the original lake basins against the saved planet");
        return new PlanetModel(seed,config,progress,org.realisticworldgen.planet.riverform.RiverFormOptions.PRODUCTION,false,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
    }

    private static InputStream open(Path path) throws IOException {
        if(!PlanetStore.present(path)) throw new NoSuchFileException(path.toString());
        if(Files.size(path)>64L*1024*1024) throw new IOException("Planet snapshot exceeds 64 MiB bound");
        return Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS);
    }
    /** Only a complete format-1 stream for this world is eligible for automatic replacement.
     *  Other versions go through the ordinary reader. The CRC is unsigned, so -1 is unambiguous. */
    private static long legacyChecksum(Path path,long seed,PlanetConfig config) throws IOException {
        try(var raw=new BufferedInputStream(open(path));var inflater=new Inflater();
            var in=new DataInputStream(new InflaterInputStream(raw,inflater))) {
            byte[] block=new byte[8192+Long.BYTES];
            var header=ByteBuffer.wrap(block);
            in.readFully(block,0,24);
            if(header.getInt()!=MAGIC||header.getInt()!=1) return -1;
            if(header.getInt()!=PlanetModel.ALGORITHM_VERSION||header.getLong()!=seed||header.getInt()!=config.cells())
                throw new IOException("Legacy planet snapshot identity mismatch: "+path);
            var crc=new CRC32();
            crc.update(block,0,24);
            // Hold back the final eight bytes (stored CRC), even across a short final read.
            in.readFully(block,0,Long.BYTES);
            long payload=0;
            for(int n;(n=in.readNBytes(block,Long.BYTES,8192))>0;) {
                payload+=n;
                if(payload>256L*1024*1024) throw new IOException("Legacy planet snapshot too large");
                crc.update(block,0,n);
                System.arraycopy(block,n,block,0,Long.BYTES);
            }
            // V1 has 54 bytes of terrain and 21 of drainage per cell, then two record counts.
            if(payload<75L*config.cells()+8||header.getLong(0)!=crc.getValue()||
                    !inflater.finished()||inflater.getRemaining()!=0||raw.read()!=-1)
                throw new IOException("Damaged or extended legacy planet snapshot: "+path);
            return crc.getValue();
        }
    }
    /** Recheck both streams before replacing the original. Shared generation records must
     * match. The RT-3 arrays and diagnostic text must match what the new writer produced. */
    static void verifyUpgrade(Path path,Path staged,PlanetModel model,long expected,long written) throws IOException {
        try(var raw=new BufferedInputStream(open(path));var inflater=new Inflater();
            var checked=new CheckedInputStream(new InflaterInputStream(raw,inflater),new CRC32());
            var old=new DataInputStream(checked);
            var stagedRaw=new BufferedInputStream(open(staged));var stagedInflater=new Inflater();
            var stagedChecked=new CheckedInputStream(new InflaterInputStream(stagedRaw,stagedInflater),new CRC32());
            var next=new DataInputStream(stagedChecked)) {
            if(old.readInt()!=MAGIC||old.readInt()!=1||next.readInt()!=MAGIC||next.readInt()!=FORMAT)
                throw new IOException("Planet snapshot format changed during upgrade: "+path);
            long cells=model.config.cells();
            // Algorithm, seed, cell count and terrain. Then drainage, two counts,
            // 45-byte wonders and 141-byte volcanic edifices. Use only rebuilt sizes.
            compareFields(old,next,16+54*cells,path);
            next.skipNBytes(8*cells); // CheckedInputStream also checksums skipped bytes.
            compareFields(old,next,21*cells+8+45L*model.wonders.size()+141L*model.volcanoes.edifices().size(),path);
            old.readUTF();
            if(checked.getChecksum().getValue()!=expected||old.readLong()!=expected||old.read()!=-1||
                    !inflater.finished()||inflater.getRemaining()!=0||raw.read()!=-1)
                throw new IOException("Changed or extended legacy planet snapshot: "+path);
            next.readUTF();
            if(stagedChecked.getChecksum().getValue()!=written||next.readLong()!=written||next.read()!=-1||
                    !stagedInflater.finished()||stagedInflater.getRemaining()!=0||stagedRaw.read()!=-1)
                throw new IOException("Incomplete or changed upgrade. Original planet snapshot preserved: "+path);
        }
    }

    private static void compareFields(DataInputStream old,DataInputStream next,long bytes,Path path) throws IOException {
        byte[] a=new byte[8192],b=new byte[a.length];
        while(bytes>0) {
            int n=(int)Math.min(bytes,a.length);
            old.readFully(a,0,n);
            next.readFully(b,0,n);
            if(!java.util.Arrays.equals(a,0,n,b,0,n))
                throw new IOException("Saved planet fields differ from the rebuild. Original snapshot preserved: "+path);
            bytes-=n;
        }
    }

    public static PlanetModel read(Path path,long seed,PlanetConfig config) throws IOException {
        return read(path,seed,config,false);
    }
    public static PlanetModel read(Path path,long seed,PlanetConfig config,boolean alpineLakeBeds) throws IOException {
        return read(path,seed,config,alpineLakeBeds,false);
    }
    public static PlanetModel read(Path path,long seed,PlanetConfig config,boolean alpineLakeBeds,boolean coastalKarst) throws IOException {
        return read(path,seed,config,alpineLakeBeds,coastalKarst,false);
    }
    public static PlanetModel read(Path path,long seed,PlanetConfig config,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks) throws IOException {
        return read(path,seed,config,alpineLakeBeds,coastalKarst,taperedSeaStacks,false);
    }
    public static PlanetModel read(Path path,long seed,PlanetConfig config,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) throws IOException {
        return read(path,seed,config,org.realisticworldgen.planet.riverform.RiverFormOptions.PRODUCTION,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
    }
    /** VF-2a: a test or tool reads a snapshot with other river-form options (the valley-floor tables built, say). */
    public static PlanetModel read(Path path,long seed,PlanetConfig config,org.realisticworldgen.planet.riverform.RiverFormOptions riverForm) throws IOException {
        return read(path,seed,config,riverForm,false,false,false,false);
    }
    private static PlanetModel read(Path path,long seed,PlanetConfig config,org.realisticworldgen.planet.riverform.RiverFormOptions riverForm,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) throws IOException {
        try(var raw=new BufferedInputStream(open(path));var inflater=new Inflater();var compressed=new InflaterInputStream(raw,inflater);
            var checked=new CheckedInputStream(compressed,new CRC32());var in=new DataInputStream(checked)) {
            if(in.readInt()!=MAGIC||in.readInt()!=FORMAT) throw new IOException("Unknown planet snapshot format");
            if(in.readInt()!=PlanetModel.ALGORITHM_VERSION||in.readLong()!=seed) throw new IOException("Planet snapshot seed/algorithm mismatch");
            PlanetModel model=new PlanetModel(in,seed,config,riverForm,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
            long checksum=checked.getChecksum().getValue();
            if(in.readLong()!=checksum||in.read()!=-1||!inflater.finished()||inflater.getRemaining()!=0||raw.read()!=-1)
                throw new IOException("Planet snapshot checksum or trailing data error");
            return model;
        }
    }
    public static void write(Path path,PlanetModel model) throws IOException {
        if(PlanetStore.present(path)) write(path,model,(tmp,checksum)->Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING));
        else write(path,model,(tmp,checksum)->Files.move(tmp,path));
    }
    private interface Publish {void move(Path tmp,long checksum) throws IOException;}
    private static void write(Path path,PlanetModel model,Publish publish) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),"planet-fields-",".tmp");
        try {
            long checksum;
            try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE);
                var compressed=new DeflaterOutputStream(Channels.newOutputStream(channel));
                var checked=new CheckedOutputStream(compressed,new CRC32());var out=new DataOutputStream(checked)) {
                out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeInt(PlanetModel.ALGORITHM_VERSION);out.writeLong(model.seed);
                model.writeFields(out);checksum=checked.getChecksum().getValue();out.writeLong(checksum);
                out.flush();compressed.finish();channel.force(true);
            }
            publish.move(temporary,checksum);
        } finally {Files.deleteIfExists(temporary);}
    }
}
