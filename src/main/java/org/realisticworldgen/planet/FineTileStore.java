package org.realisticworldgen.planet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/** A disk cache of fine-erosion tiles, shared by every JVM and every worktree on the host (docs/TESTING.md). OFF unless
 *  {@code -Drwg.tileCache=<directory>} names one: the game never reads or writes it, and the test and smoke tasks switch it on.
 *
 *  WHY IT IS EXACT. A tile is a pure function of the planet that computes it and its position ({@link FineErosion}: "every tile is a
 *  pure function of its position"), so a tile stored by one JVM is, bit for bit, the tile another would compute -- PROVIDED both mean
 *  the same planet and the same code. Everything a tile can depend on is in the key of the directory it lives in:
 *  <ul><li>the algorithm version, the seed, the whole {@link PlanetConfig}, and {@link PlanetModel#fingerprint} -- a hash of the coarse height,
 *  drainage and moisture of the model actually built, so even a model that differs for a reason nobody thought of (a restored snapshot)
 *  has a directory of its own;</li>
 *  <li>every erosion constant and every {@code rwg.*} system property, which is how the project's own measurements change the
 *  generator;</li>
 *  <li>a SHA-256 over the bytes of every class file of the planet package (594 of them, 4.8 MB), computed once per JVM. The package imports
 *  nothing else of the mod, so any edit to anything a tile reads gives a different key and a stale tile can never be served.</li></ul>
 *  A tile file holds the raw bits of the tile's three grids and a CRC-32 of them; a file that fails any check, or cannot be read, is simply
 *  a miss and the tile is computed as it always was. Files are written to a temporary name and moved into place atomically, so two JVMs
 *  racing to store one tile both leave a whole file (they hold the same bytes).
 *
 *  SIZE. {@code -Drwg.tileCache.maxMb} (default 5120) caps the whole cache. Once per JVM, when no sweep has run for ten minutes, the oldest
 *  planets' verified tile files are removed down to four fifths of the cap. Shared directories and other files stay intact. */
final class FineTileStore {
    private static final int MAGIC=0x52575446,FORMAT=2;
    private static final String PROPERTY="rwg.tileCache";
    private final Path dir;
    final AtomicLong hits=new AtomicLong(),misses=new AtomicLong(),stored=new AtomicLong(),rejected=new AtomicLong();
    private FineTileStore(Path dir) {this.dir=dir;}

    /** The store for this planet, or null where the cache is off. */
    static FineTileStore of(PlanetModel model) {
        String root=System.getProperty(PROPERTY);
        if(root==null||root.isBlank()||root.equals("off")) return null;
        try {
            Path base=Path.of(root).toAbsolutePath().normalize();
            if(!plainPath(base,true)) return null;
            Path dir=base.resolve(key(model));
            try {
                Files.createDirectory(dir);
                writeStamp(dir.resolve(".used"),true);
            } catch(java.nio.file.FileAlreadyExistsException exists) {
                if(!directory(dir)||stamp(dir.resolve(".used"))<=0) return null;
                writeStamp(dir.resolve(".used"),false);
            }
            sweep(base,dir);
            return new FineTileStore(dir);
        } catch(IOException|RuntimeException e) {
            System.err.println("[tileCache] disabled: "+e);
            return null;
        }
    }

    private static volatile String codeHash;
    /** SHA-256 over every class file of the planet package, in name order, once per JVM. Where the classes are not in a directory (a jar)
     *  the jar's own bytes are hashed, which is as strict. */
    static String codeHash() {
        String known=codeHash;
        if(known!=null) return known;
        synchronized(FineTileStore.class) {
            if(codeHash!=null) return codeHash;
            try {
                var location=Path.of(FineErosion.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                var digest=MessageDigest.getInstance("SHA-256");
                if(Files.isDirectory(location)) {
                    Path planet=location.resolve("org/realisticworldgen/planet");
                    var files=new TreeMap<String,Path>();
                    try(var walk=Files.walk(planet)) {
                        walk.filter(p->p.toString().endsWith(".class")).forEach(p->files.put(planet.relativize(p).toString().replace('\\','/'),p));
                    }
                    for(var e:files.entrySet()) {
                        digest.update(e.getKey().getBytes(StandardCharsets.UTF_8));digest.update((byte)0);
                        digest.update(Files.readAllBytes(e.getValue()));
                    }
                } else digest.update(Files.readAllBytes(location));
                return codeHash=hex(digest.digest());
            } catch(Exception e) {
                throw new IllegalStateException("cannot hash the planet package: "+e,e);
            }
        }
    }
    private static String hex(byte[] bytes) {
        var sb=new StringBuilder();
        for(byte b:bytes) sb.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return sb.toString();
    }
    private static String key(PlanetModel model) {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            var text=new StringBuilder();
            if(model.coastalKarst()) text.append("coastal karst\n");
            text.append("format ").append(FORMAT).append('\n')
                    .append("algorithm ").append(PlanetModel.ALGORITHM_VERSION).append('\n')
                    .append("seed ").append(model.seed).append('\n')
                    .append("config ").append(model.config).append('\n')
                    .append("fingerprint ").append(model.fingerprint()).append('\n')
                    .append("restored ").append(model.restored).append('\n')
                    .append("riverForm ").append(model.riverForm).append('\n')
                    .append("erosion ").append(FineErosion.CELL).append(' ').append(FineErosion.TILE).append(' ').append(FineErosion.MARGIN).append(' ')
                    .append(FineErosion.BLEND).append(' ').append(FineErosion.PASSES).append(' ').append(FineErosion.STREAM).append(' ')
                    .append(FineErosion.CREEP).append(' ').append(FineErosion.HEAD_AREA).append(' ').append(FineErosion.CLIFF).append(' ')
                    .append(FineErosion.NO_THRESHOLD).append(' ').append(FineErosion.VOLCANO_HOLD).append('\n');
            var properties=new TreeMap<String,String>();
            for(String name:System.getProperties().stringPropertyNames())
                if(name.startsWith("rwg.")&&!name.startsWith("rwg.tileCache")&&!name.startsWith("rwg.forkBudget")&&!name.startsWith("rwg.forkMinFreeMb")&&!name.startsWith("rwg.forkDir"))
                    properties.put(name,System.getProperty(name));
            for(var e:properties.entrySet()) text.append("property ").append(e.getKey()).append('=').append(e.getValue()).append('\n');
            text.append("code ").append(codeHash()).append('\n');
            digest.update(text.toString().getBytes(StandardCharsets.UTF_8));
            String label=model.config.side()+"x"+model.config.resolution()+"-"+model.seed;
            return label+"-"+hex(digest.digest()).substring(0,20);
        } catch(Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Tiles are kept in subdirectories of 32 by 32 tiles, never in one flat directory: a LARGE planet walked end to end is 262,144 tiles, and one directory
     *  of that many files made every open (a hit, a miss, a write) crawl -- a test thread spent its whole life in CreateFile. A shard holds at most 1,024. */
    private static final int SHARD=32;
    private Path shard(int face,int tx,int tz) {return dir.resolve("f"+face+"_"+Math.floorDiv(tx,SHARD)+"_"+Math.floorDiv(tz,SHARD));}
    private Path file(int face,int tx,int tz) {return shard(face,tx,tz).resolve("t"+tx+"_"+tz+".bin");}
    /** Most tiles one JVM will store for one planet (default 40,000: about 1.5 GB). A census that touches every tile of a LARGE planet would otherwise
     *  write ten gigabytes and push everything else out of the cache; past the cap tiles are still READ from it and still computed, just not stored. */
    private static final long STORE_CAP=Long.getLong("rwg.tileCache.maxTiles",40_000L);

    /** The stored tile, or null on a miss, a damaged file, or any trouble reading it. */
    FineErosion.Tile load(int face,int tx,int tz) {
        Path file=file(face,tx,tz);
        byte[] bytes;
        try {
            if(!plainPath(file.getParent().toAbsolutePath().normalize(),false)) {
                misses.incrementAndGet();return null;
            }
            bytes=FineTileFiles.read(file);
        } catch(IOException|RuntimeException e) {misses.incrementAndGet();return null;}
        try {
            if(bytes==null||bytes.length<29) throw new IOException("not a tile");
            var crc=new CRC32();crc.update(bytes,0,bytes.length-8);
            var in=new DataInputStream(new ByteArrayInputStream(bytes));
            if(in.readInt()!=MAGIC||in.readInt()!=FORMAT||in.readInt()!=face||in.readInt()!=tx) throw new IOException("header");
            if(in.readInt()!=tz) throw new IOException("header");
            int flags=in.readUnsignedByte();
            if(flags>15) throw new IOException("tile flags");
            float[] change=null;FineErosion.Sparse deposit=null,talus=null,planed=null;
            if((flags&1)!=0) {
                int n=in.readInt();if(n!=FineErosion.SIDE*FineErosion.SIDE) throw new IOException("size");
                change=new float[n];for(int i=0;i<n;i++) change[i]=Float.intBitsToFloat(in.readInt());
            }
            if((flags&2)!=0) deposit=FineErosion.Sparse.read(in);
            if((flags&4)!=0) talus=FineErosion.Sparse.read(in);
            if((flags&8)!=0) planed=FineErosion.Sparse.read(in);
            long stamp=in.readLong();
            if(in.available()!=0||stamp!=crc.getValue()) throw new IOException("checksum");
            hits.incrementAndGet();
            return new FineErosion.Tile(change,deposit,talus,planed);
        } catch(IOException|RuntimeException e) {
            // A failed decode does not establish ownership. Only a verified rebuild may replace it.
            rejected.incrementAndGet();
            return null;
        }
    }

    void save(int face,int tx,int tz,FineErosion.Tile tile) {
        if(stored.get()>=STORE_CAP) return;
        try {
            var bytes=new ByteArrayOutputStream(40_000);
            try(var out=new DataOutputStream(bytes)) {
                out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeInt(face);out.writeInt(tx);out.writeInt(tz);
                out.writeByte((tile.change()!=null?1:0)|(tile.deposit()!=null?2:0)|(tile.talus()!=null?4:0)|(tile.planed()!=null?8:0));
                if(tile.change()!=null) {
                    out.writeInt(tile.change().length);
                    for(float v:tile.change()) out.writeInt(Float.floatToRawIntBits(v));
                }
                if(tile.deposit()!=null) tile.deposit().write(out);
                if(tile.talus()!=null) tile.talus().write(out);
                if(tile.planed()!=null) tile.planed().write(out);
            }
            byte[] body=bytes.toByteArray();
            var crc=new CRC32();crc.update(body,0,body.length);
            var whole=new ByteArrayOutputStream(body.length+8);
            whole.write(body);
            try(var out=new DataOutputStream(whole)) {out.writeLong(crc.getValue());}
            Path target=file(face,tx,tz);
            // A long-lived store may have had a directory replaced since it was opened.
            if(!plainPath(dir.toAbsolutePath().normalize(),false)) return;
            Path home=target.getParent();
            if(Files.notExists(home,LinkOption.NOFOLLOW_LINKS)) {
                try {Files.createDirectory(home);}
                catch(java.nio.file.FileAlreadyExistsException raced) { /* check the winner below */ }
            }
            if(directory(home)&&FineTileFiles.publish(target,whole.toByteArray())) stored.incrementAndGet();
        } catch(IOException|RuntimeException e) {
            // A full disk or a directory swept from under us costs only the saving; the tile itself is already in hand.
        }
    }

    // ------------------------------------------------------------------ the size cap

    private static final java.util.regex.Pattern PLANET=java.util.regex.Pattern.compile(
            "([1-9][0-9]{3,6})x([1-9][0-9]{1,3})-(0|-?[1-9][0-9]{0,18})-[0-9a-f]{20}");
    private static final java.util.regex.Pattern SHARD_NAME=java.util.regex.Pattern.compile("f[0-5]_-?[0-9]{1,10}_-?[0-9]{1,10}");
    private static final java.util.regex.Pattern TILE_NAME=java.util.regex.Pattern.compile("t-?[0-9]{1,10}_-?[0-9]{1,10}\\.bin");

    private static boolean planetName(String name) {
        var match=PLANET.matcher(name);
        if(!match.matches()) return false;
        try {
            int side=Integer.parseInt(match.group(1)),n=Integer.parseInt(match.group(2));
            Long.parseLong(match.group(3));
            return side>=4096&&side<=1_048_576&&side%16==0&&n>=32&&n<=1024;
        } catch(NumberFormatException malformed) {return false;}
    }

    private static boolean directory(Path path) throws IOException {
        var a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        // Windows junctions can be both directories and "other".
        return a.isDirectory()&&!a.isOther()&&!a.isSymbolicLink();
    }

    /** Check each component before descending. NOFOLLOW_LINKS alone only protects the last component. */
    private static boolean plainPath(Path path,boolean create) throws IOException {
        Path part=path.getRoot();
        if(part==null||path.getNameCount()==0) return false;
        for(Path name:path) {
            part=part.resolve(name);
            if(create&&Files.notExists(part,LinkOption.NOFOLLOW_LINKS)) {
                try {Files.createDirectory(part);}
                catch(java.nio.file.FileAlreadyExistsException raced) { /* check the winner below */ }
            }
            if(!directory(part)) return false;
        }
        return true;
    }

    private static long stamp(Path path) throws IOException {
        var a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isOther()||a.size()<1||a.size()>19) return -1;
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            var value=new String(in.readNBytes(20),StandardCharsets.US_ASCII);
            if(!value.matches("[1-9][0-9]{0,18}")) return -1;
            return Long.parseLong(value);
        } catch(NumberFormatException malformed) {return -1;}
    }

    private static void writeStamp(Path path,boolean fresh) throws IOException {
        String value=Long.toString(System.currentTimeMillis());
        if(fresh) {
            Files.writeString(path,value,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            return;
        }
        // Replace the name rather than truncating an existing inode shared by a hard link.
        Path temporary=Files.createTempFile(path.getParent(),".stamp-",".tmp");
        try {
            Files.writeString(temporary,value,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(temporary);}
    }

    private static volatile boolean swept;
    private static void sweep(Path base,Path mine) {
        if(swept) return;
        swept=true;
        try {
            Path mark=base.resolve(".sweep");
            boolean fresh=Files.notExists(mark,LinkOption.NOFOLLOW_LINKS);
            if(!fresh) {
                long last=stamp(mark);
                if(last<=0||System.currentTimeMillis()-last<10*60_000L) return;
            }
            writeStamp(mark,fresh);
            long mb=Long.getLong("rwg.tileCache.maxMb",5120);
            if(mb>=0&&mb<=(Long.MAX_VALUE>>20)) prune(base,mine,mb<<20);
        } catch(IOException|RuntimeException e) {
            // The sweep is housekeeping. A failure of it must never fail a run.
        }
    }

    /** The configured root can be shared with unrelated data. Never recursively walk or delete a directory. */
    static void prune(Path base,Path mine,long cap) throws IOException {
        if(cap<0||!base.equals(mine.getParent())||!plainPath(base,false)) return;
        record Planet(Path dir,long used) {}
        var planets=new ArrayList<Planet>();
        long estimate=0;
        try(var roots=Files.newDirectoryStream(base)) {
            for(Path dir:roots) {
                if(!planetName(dir.getFileName().toString())) continue;
                try {
                    if(!directory(dir)) continue;
                    long used=stamp(dir.resolve(".used"));
                    if(used<=0) continue;
                    planets.add(new Planet(dir,used));
                    estimate+=tiles(dir,Pass.ESTIMATE);
                } catch(IOException ignored) { /* missing marker or inaccessible directory */ }
            }
        }
        // Only open tile headers under pressure. Lookalikes must not force eviction of real tiles.
        if(estimate<=cap) return;
        long total=0;
        for(var p:planets) total+=tiles(p.dir(),Pass.COUNT);
        if(total<=cap) return;
        planets.sort(Comparator.comparingLong(Planet::used));
        for(var p:planets) {
            if(total<=cap/5*4) break;
            if(p.dir().equals(mine)) continue;
            try {
                if(!plainPath(p.dir(),false)||stamp(p.dir().resolve(".used"))!=p.used()) continue;
                total-=tiles(p.dir(),Pass.REMOVE);
            } catch(IOException ignored) { /* leave changed or inaccessible entries alone */ }
        }
    }

    private enum Pass {ESTIMATE,COUNT,REMOVE}

    private static long tiles(Path planet,Pass pass) throws IOException {
        if(!directory(planet)) return 0;
        long bytes=0;
        try(var dirs=Files.newDirectoryStream(planet)) {
            for(Path shard:dirs) {
                String name=shard.getFileName().toString();
                if(!SHARD_NAME.matcher(name).matches()||!directory(shard)) continue;
                try(var files=Files.newDirectoryStream(shard)) {
                    for(Path file:files) {
                        String leaf=file.getFileName().toString();
                        if(!TILE_NAME.matcher(leaf).matches()) continue;
                        try {
                            var a=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                            if(!a.isRegularFile()||a.isOther()||a.size()<29) continue;
                            if(pass!=Pass.ESTIMATE&&!tileHeader(file,name,leaf)) continue;
                            if(pass!=Pass.REMOVE||Files.deleteIfExists(file)) bytes+=a.size();
                        } catch(IOException ignored) { /* a concurrent writer or sweep can change the file */ }
                    }
                }
            }
        }
        return bytes;
    }

    private static boolean tileHeader(Path file,String shard,String leaf) throws IOException {
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes=in.readNBytes(21);
            if(bytes.length!=21) return false;
            var header=new DataInputStream(new ByteArrayInputStream(bytes));
            if(header.readInt()!=MAGIC||header.readInt()!=FORMAT) return false;
            int face=header.readInt(),x=header.readInt(),z=header.readInt();
            return header.readUnsignedByte()<16&&leaf.equals("t"+x+"_"+z+".bin")
                    &&shard.equals("f"+face+"_"+Math.floorDiv(x,SHARD)+"_"+Math.floorDiv(z,SHARD));
        }
    }
}
