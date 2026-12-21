package org.realisticworldgen.planet;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.zip.CRC32;

/** Versioned, checked generation manifest. Reject changes instead of silently moving terrain. */
public final class PlanetStore {
    private static final int MAGIC=0x5257504C,FORMAT=2,MAX_BYTES=4096;
    private PlanetStore() {}
    public record Manifest(long seed,PlanetConfig config,int algorithm,long fingerprint) {}
    static Manifest readForStartup(Path path) throws IOException {
        if(present(path)) return read(path);
        // Worldgen records the material identity after creating the planet. Its tag
        // digest can survive a partial restore but cannot identify the original settings.
        if(present(path.resolveSibling(path.getFileName()+".materials")))
            throw new IOException("Planet material identity has no generation manifest. Restore the matching backup: "+path);
        return null;
    }
    public static void verifyOrCreate(Path path,PlanetModel model) throws IOException {
        Manifest expected=new Manifest(model.seed,model.config,PlanetModel.ALGORITHM_VERSION,model.fingerprint());
        Manifest saved=readForStartup(path);
        if(saved!=null) {
            if(!saved.equals(expected)) throw new IOException("Planet settings or algorithm mismatch at "+path+". Save is read-only until its original generator is restored.");
        } else {
            // Level-load verification must enforce the same rule as loadOrCreate.
            // The model contains no river density and cannot prove all settings.
            if(present(path.resolveSibling(path.getFileName()+".model")))
                throw new IOException("Planet snapshot has no generation manifest. Restore the matching manifest: "+path);
            write(path,expected,false);
        }
    }
    /** Only absence permits creation. In particular, a dangling link is an occupied save entry. */
    static boolean present(Path path) throws IOException {
        try {
            attributes(path);
            return true;
        } catch(NoSuchFileException absent) {return false;}
    }
    static BasicFileAttributes attributes(Path path) throws IOException {
        var a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isSymbolicLink()||a.isOther()) throw new IOException("Expected regular planet file: "+path);
        return a;
    }
    public static Manifest read(Path path) throws IOException {
        if(!present(path)) throw new NoSuchFileException(path.toString());
        byte[] bytes;
        try(var file=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {bytes=file.readNBytes(MAX_BYTES+1);}
        if(bytes.length<20||bytes.length>MAX_BYTES) throw new IOException("Invalid planet manifest length: "+path);
        int payloadLength=bytes.length-8;
        var crc=new CRC32();crc.update(bytes,0,payloadLength);
        try(var check=new DataInputStream(new ByteArrayInputStream(bytes,payloadLength,8))) {
            if(check.readLong()!=crc.getValue()) throw new IOException("Planet manifest checksum failed: "+path);
        }
        try(var in=new DataInputStream(new ByteArrayInputStream(bytes,0,payloadLength))) {
            if(in.readInt()!=MAGIC) throw new IOException("Not a planet manifest");
            int version=in.readInt();if(version<1||version>FORMAT) throw new IOException("Unsupported planet manifest version "+version);
            int algorithm=in.readInt();long seed=in.readLong();
            PlanetConfig config;
            try {
                config=new PlanetConfig(in.readInt(),in.readInt(),in.readInt(),in.readDouble(),in.readDouble(),in.readDouble(),
                        in.readInt(),PlanetConfig.Topology.valueOf(in.readUTF()),in.readBoolean(),version>=2?in.readDouble():1,version>=2?in.readDouble():0);
            } catch(IllegalArgumentException e) { throw new IOException("Invalid stored planet configuration",e); }
            long fingerprint=in.readLong();
            if(in.available()!=0) throw new IOException("Trailing planet manifest data");
            return new Manifest(seed,config,algorithm,fingerprint);
        }
    }
    public static void write(Path path,Manifest manifest) throws IOException {
        write(path,manifest,present(path));
    }
    private static void write(Path path,Manifest manifest,boolean replace) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeInt(manifest.algorithm);out.writeLong(manifest.seed);
            PlanetConfig c=manifest.config;
            out.writeInt(c.side());out.writeInt(c.resolution());out.writeInt(c.plates());out.writeDouble(c.oceanFraction());
            out.writeDouble(c.relief());out.writeDouble(c.erosion());out.writeInt(c.seaLevel());out.writeUTF(c.topology().name());
            out.writeBoolean(c.latitude());out.writeDouble(c.riverDensity());out.writeDouble(c.lakeFrequency());out.writeLong(manifest.fingerprint);
            var crc=new CRC32();crc.update(bytes.toByteArray());out.writeLong(crc.getValue());
        }
        Files.createDirectories(path.toAbsolutePath().getParent());
        Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),"planet-",".tmp");
        try {
            try(var file=FileChannelWriter.open(temporary)) { file.write(bytes.toByteArray()); }
            if(replace) Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary,path); // ATOMIC_MOVE may replace an entry even without REPLACE_EXISTING
        } finally { Files.deleteIfExists(temporary); }
    }
    private static final class FileChannelWriter implements AutoCloseable {
        private final java.nio.channels.FileChannel channel;
        private FileChannelWriter(Path path) throws IOException {channel=java.nio.channels.FileChannel.open(path,StandardOpenOption.WRITE);}
        static FileChannelWriter open(Path path) throws IOException { return new FileChannelWriter(path); }
        void write(byte[] bytes) throws IOException {
            var buffer=java.nio.ByteBuffer.wrap(bytes);while(buffer.hasRemaining()) channel.write(buffer);channel.force(true);
        }
        public void close() throws IOException {channel.close();}
    }
}
