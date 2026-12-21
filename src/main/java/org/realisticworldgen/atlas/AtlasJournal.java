package org.realisticworldgen.atlas;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/** Append-only record of every explored-chunk observation, independent of the quadtree tiles.
 *
 *  The tiles are the fast read path; this is what makes them rebuildable. Each record is framed by its length
 *  and its own CRC, so a crash that tears the last write loses that one record rather than poisoning the file,
 *  and a replay stops at the first frame that does not verify. Records are flushed before the tiles that
 *  contain them, so a tile can never hold an observation the journal lacks. It only ever stores samples the
 *  server measured in visited chunks: replaying it cannot reveal anything a player did not explore. */
public final class AtlasJournal {
    public static final int MAGIC=0x52574A4C, FORMAT=1, HEADER_BYTES=12, MAX_RECORD=1024;
    public record Replay(long records,long validBytes,long totalBytes,boolean headerValid) {
        public boolean torn() {return validBytes<totalBytes;}
    }
    private final Path file;
    private final int sideChunks;
    private final ByteArrayOutputStream pending=new ByteArrayOutputStream();
    private int pendingRecords;
    private long verifiedSize=-1;
    public AtlasJournal(Path file,int sideChunks) {this.file=file;this.sideChunks=sideChunks;}
    public Path file() {return file;}
    public boolean exists() throws IOException {return Files.exists(file)&&Files.size(file)>=HEADER_BYTES;}
    public long size() throws IOException {return Files.exists(file)?Files.size(file):0;}
    public int pendingRecords() {return pendingRecords;}
    public void append(AtlasSample sample) throws IOException {
        byte[] payload=encode(sample);var out=new DataOutputStream(pending);
        out.writeInt(payload.length);out.write(payload);out.writeInt(crc(payload));pendingRecords++;
    }
    /** Writes buffered records. A missing or foreign header starts a fresh journal after preserving the old file. */
    public void flush(Consumer<String> warning) throws IOException {
        if(pendingRecords==0) return;
        Files.createDirectories(file.getParent());
        if(!Files.notExists(file,LinkOption.NOFOLLOW_LINKS)) {
            if(!headerMatches()) {
                var quarantine=preserveUnreadable();
                warning.accept("Preserved unreadable atlas journal as "+quarantine+"; a new journal was started.");
            } else {
                // Replay stops at the first torn record. Appending after it would hide every new visit
                // and let a later rebuild overwrite newer tile data with the pre-crash observations.
                long size=Files.size(file);
                if(size!=verifiedSize&&!completeTail(size)) replay(sample->{},warning);
            }
        }
        try(var channel=FileChannel.open(file,StandardOpenOption.CREATE,StandardOpenOption.WRITE,StandardOpenOption.APPEND)) {
            if(channel.size()==0) write(channel,header());
            write(channel,pending.toByteArray());channel.force(false);
            verifiedSize=channel.size();
        }
        pending.reset();pendingRecords=0;
    }
    /** A healthy reopen needs just the last frame, even on a large atlas. Only a failed check
     *  calls the forward reader, which alone determines the safe truncation offset. */
    private boolean completeTail(long size) throws IOException {
        if(size==HEADER_BYTES) return true;
        int n=(int)Math.min(size-HEADER_BYTES,MAX_RECORD+8);
        var tail=ByteBuffer.allocate(n);
        try(var channel=FileChannel.open(file,StandardOpenOption.READ)) {
            channel.position(size-n);
            while(tail.hasRemaining()) if(channel.read(tail)<0) throw new EOFException("Atlas journal changed during tail check");
        }
        for(int start=0;start+8<n;start++) {
            int length=n-start-8;
            if(tail.getInt(start)!=length) continue;
            var crc=new CRC32();
            crc.update(tail.array(),start+4,length);
            if((int)crc.getValue()!=tail.getInt(n-4)) continue;
            try {decode(tail.array(),start+4,length);return true;}
            catch(IOException ignored) {} // A matching length inside a payload need not be a frame.
        }
        return false;
    }
    /** Replays verified records in write order and truncates a torn tail so later appends stay readable. */
    public Replay replay(Consumer<AtlasSample> sink,Consumer<String> warning) throws IOException {
        if(!Files.exists(file)) return new Replay(0,0,0,false);
        long total=Files.size(file);
        if(!headerMatches()) {warning.accept("Atlas journal "+file+" has an unreadable header; its records were not replayed.");return new Replay(0,0,total,false);}
        long valid=HEADER_BYTES,records=0;
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            in.skipNBytes(HEADER_BYTES);
            while(valid+8<=total) {
                int length=in.readInt();
                if(length<1||length>MAX_RECORD||valid+8+length>total) break;
                byte[] payload=in.readNBytes(length);int stored=in.readInt();
                if(payload.length!=length||stored!=crc(payload)) break;
                AtlasSample sample;
                try {sample=decode(payload,0,length);}
                catch(IOException e) {break;}
                sink.accept(sample);records++;valid+=8+length;
            }
        } catch(EOFException ignored) {}
        if(valid<total) {
            try(var channel=FileChannel.open(file,StandardOpenOption.WRITE)) {channel.truncate(valid);channel.force(false);}
            warning.accept("Atlas journal "+file+" ended in "+(total-valid)+" unreadable bytes after "+records+" records; the torn tail was truncated.");
        }
        return new Replay(records,valid,total,true);
    }
    /** Compacts or seeds a journal. Keep an incompatible original just as the append path does. */
    public long rewrite(Iterable<AtlasSample> samples) throws IOException {
        Files.createDirectories(file.getParent());
        // The old fixed .tmp path may still contain a recoverable journal from an interrupted save.
        Path temporary=Files.createTempFile(file.getParent(),"atlas-journal-",".tmp");
        try {
            long records=stage(temporary,samples);
            // Finish and force the scan before moving anything out of the way.
            if(!Files.notExists(file,LinkOption.NOFOLLOW_LINKS)&&!headerMatches()) {
                var original=preserveUnreadable();
                try {Files.move(temporary,file);}
                catch(IOException e) {
                    try {Files.move(original,file);}
                    catch(IOException restore) {e.addSuppressed(restore);}
                    throw e;
                }
            } else {
                try {Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
                catch(AtomicMoveNotSupportedException e) {Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
            }
            pending.reset();pendingRecords=0;verifiedSize=-1;
            return records;
        } catch(IOException|RuntimeException|Error e) {
            try {Files.deleteIfExists(temporary);}
            catch(IOException cleanup) {e.addSuppressed(cleanup);}
            throw e;
        }
    }
    private long stage(Path temporary,Iterable<AtlasSample> samples) throws IOException {
        long records=0;
        try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
            write(channel,header());var block=new ByteArrayOutputStream();var out=new DataOutputStream(block);
            for(var sample:samples) {
                byte[] payload=encode(sample);out.writeInt(payload.length);out.write(payload);out.writeInt(crc(payload));records++;
                if(block.size()>65536) {write(channel,block.toByteArray());block.reset();}
            }
            write(channel,block.toByteArray());channel.force(true);
        }
        return records;
    }
    private Path preserveUnreadable() throws IOException {
        return Files.move(file,file.resolveSibling(file.getFileName()+".corrupt-"+java.util.UUID.randomUUID()));
    }
    private boolean headerMatches() throws IOException {
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Expected a regular atlas journal at "+file);
        if(Files.size(file)<HEADER_BYTES) return false;
        try(var in=new DataInputStream(Files.newInputStream(file))) {return in.readInt()==MAGIC&&in.readInt()==FORMAT&&in.readInt()==sideChunks;}
    }
    private byte[] header() {return ByteBuffer.allocate(HEADER_BYTES).putInt(MAGIC).putInt(FORMAT).putInt(sideChunks).array();}
    private static AtlasSample decode(byte[] bytes,int offset,int length) throws IOException {
        try(var record=new DataInputStream(new ByteArrayInputStream(bytes,offset,length))) {
            var sample=AtlasSample.read(record);
            if(record.available()!=0) throw new IOException("Trailing atlas sample bytes");
            return sample;
        }
    }
    private static byte[] encode(AtlasSample sample) throws IOException {
        var bytes=new ByteArrayOutputStream(96);sample.write(new DataOutputStream(bytes));return bytes.toByteArray();
    }
    private static int crc(byte[] payload) {var crc=new CRC32();crc.update(payload);return (int)crc.getValue();}
    private static void write(FileChannel channel,byte[] bytes) throws IOException {
        var buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining()) channel.write(buffer);
    }
}
