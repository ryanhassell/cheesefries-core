package org.realisticworldgen.planet;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;

/** File operations for a single tile inside a checked planet and shard. */
final class FineTileFiles {
    private FineTileFiles() {}

    // Header and checksum, one dense grid and up to three fully populated sparse grids.
    private static final long CELLS=(long)FineErosion.SIDE*FineErosion.SIDE;
    private static final long MAX_BYTES=29+4+4*CELLS+3*(8+8*((CELLS+63)/64)+4*CELLS);

    /** Null means an occupied path that cannot be a tile. A missing path still throws. */
    static byte[] read(Path file) throws IOException {
        var a=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isOther()||a.isSymbolicLink()||a.size()>MAX_BYTES) return null;
        try(var in=new DataInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS))) {
            byte[] data=new byte[Math.toIntExact(a.size())];
            in.readFully(data);
            return in.read()==-1?data:null;
        }
    }

    /** Compare against the deterministic encoding, including its checksum. A damaged header
     *  can be recognized by its intact payload and checksum. For a truncated tile require
     *  the full identity (magic, version, face and coordinates) and an exact prefix.
     *  Ambiguous occupants and identical tiles are left untouched. */
    private static boolean replaceable(Path file,byte[] data) throws IOException {
        byte[] old;
        try {old=read(file);}
        catch(NoSuchFileException absent) {return true;}
        if(old==null||old.length<20||Arrays.equals(old,data)) return false;
        if(old.length<data.length) return Arrays.equals(old,0,old.length,data,0,old.length);
        if(old.length!=data.length) return false;
        int body=data.length-8;
        return Arrays.equals(old,0,body,data,0,body)
                ||Arrays.equals(old,20,data.length,data,20,data.length)
                ||(Arrays.equals(old,0,20,data,0,20)&&Arrays.equals(old,body,data.length,data,body,data.length));
    }

    static boolean publish(Path file,byte[] data) throws IOException {
        Path temporary=file.resolveSibling("w"+Long.toHexString(System.nanoTime())+"_"+ProcessHandle.current().pid()+".tmp");
        boolean created=false;
        try {
            // Never truncate a pre-existing temporary name, even if another writer chose it.
            try(var out=Files.newOutputStream(temporary,StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
                created=true;
                out.write(data);
            }
            if(!replaceable(file,data)) return false;
            Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            created=false;
            return true;
        } finally {
            if(created) Files.deleteIfExists(temporary);
        }
    }
}
