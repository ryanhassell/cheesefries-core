package org.realisticworldgen.planet;

import java.io.*;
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
        PlanetStore.Manifest saved=null;
        if(Files.exists(manifest)) {
            saved=PlanetStore.read(manifest);
            if(saved.seed()!=seed||!saved.config().equals(config)||saved.algorithm()!=PlanetModel.ALGORITHM_VERSION)
                throw new IOException("Saved planet settings/algorithm mismatch: "+manifest+". Restore the original generator before loading.");
        }
        // RT-3: a snapshot written by an older FORMAT lacks fields this build keeps. It is refused, not read: the planet is
        // rebuilt from its seed (the same algorithm version makes the same planet, which the fingerprint check proves) and the
        // snapshot written again. No reader for the old layout exists.
        if(Files.exists(snapshot)&&saved!=null&&olderFormat(snapshot)) {
            progress.accept("Planet snapshot is an older format; rebuilding the planet once");
            PlanetModel model=new PlanetModel(seed,config,progress);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Rebuilt planet fingerprint differs from the world manifest");
            write(snapshot,model);model.bearDenSidecar(denCache);return model;
        }
        if(Files.exists(snapshot)) {
            if(saved==null) throw new IOException("Planet snapshot has no generation manifest: "+manifest);
            progress.accept("Loading persisted planet fields");
            PlanetModel model=read(snapshot,seed,config);
            if(model.fingerprint()!=saved.fingerprint()) throw new IOException("Snapshot fingerprint differs from the world manifest");
            progress.accept("Persisted planet loaded in "+Math.round(model.creationNanos/1e6)+" ms");
            model.bearDenSidecar(denCache);return model;
        }
        PlanetModel model=new PlanetModel(seed,config,progress);
        PlanetStore.verifyOrCreate(manifest,model);
        write(snapshot,model);model.bearDenSidecar(denCache);return model;
    }
    /** True when the file is a snapshot of this mod whose FORMAT is lower than the current one (header only). */
    static boolean olderFormat(Path path) {
        try(var raw=Files.newInputStream(path);var in=new DataInputStream(new InflaterInputStream(new BufferedInputStream(raw)))) {
            return in.readInt()==MAGIC&&in.readInt()<FORMAT;
        } catch(IOException e) {return false;}
    }
    public static PlanetModel read(Path path,long seed,PlanetConfig config) throws IOException {
        return read(path,seed,config,org.realisticworldgen.planet.riverform.RiverFormOptions.PRODUCTION);
    }
    /** VF-2a: a test or tool reads a snapshot with other river-form options (the valley-floor tables built, say). */
    public static PlanetModel read(Path path,long seed,PlanetConfig config,org.realisticworldgen.planet.riverform.RiverFormOptions riverForm) throws IOException {
        if(Files.size(path)>64L*1024*1024) throw new IOException("Planet snapshot exceeds 64 MiB bound");
        try(var raw=Files.newInputStream(path);var compressed=new InflaterInputStream(new BufferedInputStream(raw));
            var checked=new CheckedInputStream(compressed,new CRC32());var in=new DataInputStream(checked)) {
            if(in.readInt()!=MAGIC||in.readInt()!=FORMAT) throw new IOException("Unknown planet snapshot format");
            if(in.readInt()!=PlanetModel.ALGORITHM_VERSION||in.readLong()!=seed) throw new IOException("Planet snapshot seed/algorithm mismatch");
            PlanetModel model=new PlanetModel(in,seed,config,riverForm);
            long checksum=checked.getChecksum().getValue();
            if(in.readLong()!=checksum||in.read()!=-1) throw new IOException("Planet snapshot checksum or trailing data error");
            return model;
        }
    }
    public static void write(Path path,PlanetModel model) throws IOException {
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
            Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(temporary);}
    }
}
