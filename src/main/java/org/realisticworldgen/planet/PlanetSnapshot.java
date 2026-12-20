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
        Path snapshot=manifest.resolveSibling(manifest.getFileName()+".model");
        Path denCache=manifest.resolveSibling(manifest.getFileName()+".beardens");
        PlanetStore.Manifest saved=PlanetStore.present(manifest)?PlanetStore.read(manifest):null;
        if(saved!=null&&(saved.seed()!=seed||!saved.config().equals(config)||saved.algorithm()!=PlanetModel.ALGORITHM_VERSION))
            throw new IOException("Saved planet settings/algorithm mismatch: "+manifest+". Restore the original generator before loading.");
        // RT-3: a snapshot written by an older FORMAT lacks fields this build keeps. It is refused, not read: the planet is
        // rebuilt from its seed (the same algorithm version makes the same planet, which the fingerprint check proves) and the
        // snapshot written again. No reader for the old layout exists.
        boolean exists=PlanetStore.present(snapshot);
        if(exists&&saved==null) throw new IOException("Planet snapshot has no generation manifest: "+manifest);
        long legacy=exists?legacyChecksum(snapshot,seed,config):-1;
        if(legacy>=0) {
            progress.accept("Planet snapshot is an older format; rebuilding the planet once");
            PlanetModel model=new PlanetModel(seed,config,progress);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Rebuilt planet fingerprint differs from the world manifest");
            write(snapshot,model,tmp->{
                if(!saved.equals(PlanetStore.read(manifest))||legacyChecksum(snapshot,seed,config)!=legacy)
                    throw new IOException("Planet files changed during snapshot upgrade: "+manifest);
                Files.move(tmp,snapshot,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            });
            model.bearDenSidecar(denCache);return model;
        }
        if(exists) {
            progress.accept("Loading persisted planet fields");
            PlanetModel model=read(snapshot,seed,config);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Snapshot fingerprint differs from the world manifest");
            progress.accept("Persisted planet loaded in "+Math.round(model.creationNanos/1e6)+" ms");
            if(!saved.equals(PlanetStore.read(manifest))) throw new IOException("Planet manifest changed during load: "+manifest);
            model.bearDenSidecar(denCache);return model;
        }
        PlanetModel model=new PlanetModel(seed,config,progress);
        write(snapshot,model,tmp->{
            if(PlanetStore.present(snapshot)) throw new FileAlreadyExistsException(snapshot.toString());
            if(saved==null) PlanetStore.verifyOrCreate(manifest,model);
            else if(saved.fingerprint()!=model.fingerprint()||!saved.equals(PlanetStore.read(manifest)))
                throw new IOException("Rebuilt planet or manifest changed during snapshot recovery: "+manifest);
            Files.move(tmp,snapshot);
        });
        model.bearDenSidecar(denCache);return model;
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
    public static PlanetModel read(Path path,long seed,PlanetConfig config) throws IOException {
        return read(path,seed,config,org.realisticworldgen.planet.riverform.RiverFormOptions.PRODUCTION);
    }
    /** VF-2a: a test or tool reads a snapshot with other river-form options (the valley-floor tables built, say). */
    public static PlanetModel read(Path path,long seed,PlanetConfig config,org.realisticworldgen.planet.riverform.RiverFormOptions riverForm) throws IOException {
        try(var raw=new BufferedInputStream(open(path));var inflater=new Inflater();var compressed=new InflaterInputStream(raw,inflater);
            var checked=new CheckedInputStream(compressed,new CRC32());var in=new DataInputStream(checked)) {
            if(in.readInt()!=MAGIC||in.readInt()!=FORMAT) throw new IOException("Unknown planet snapshot format");
            if(in.readInt()!=PlanetModel.ALGORITHM_VERSION||in.readLong()!=seed) throw new IOException("Planet snapshot seed/algorithm mismatch");
            PlanetModel model=new PlanetModel(in,seed,config,riverForm);
            long checksum=checked.getChecksum().getValue();
            if(in.readLong()!=checksum||in.read()!=-1||!inflater.finished()||inflater.getRemaining()!=0||raw.read()!=-1)
                throw new IOException("Planet snapshot checksum or trailing data error");
            return model;
        }
    }
    public static void write(Path path,PlanetModel model) throws IOException {
        if(PlanetStore.present(path)) write(path,model,tmp->Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING));
        else write(path,model,tmp->Files.move(tmp,path));
    }
    private interface Publish {void move(Path tmp) throws IOException;}
    private static void write(Path path,PlanetModel model,Publish publish) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),"planet-fields-",".tmp");
        try {
            try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE);
                var compressed=new DeflaterOutputStream(Channels.newOutputStream(channel));
                var checked=new CheckedOutputStream(compressed,new CRC32());var out=new DataOutputStream(checked)) {
                out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeInt(PlanetModel.ALGORITHM_VERSION);out.writeLong(model.seed);
                model.writeFields(out);long checksum=checked.getChecksum().getValue();out.writeLong(checksum);
                out.flush();compressed.finish();channel.force(true);
            }
            publish.move(temporary);
        } finally {Files.deleteIfExists(temporary);}
    }
}
