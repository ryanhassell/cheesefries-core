package org.realisticworldgen.planet;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PlanetSaveGuardTests {
    private static final PlanetConfig CONFIG=new PlanetConfig(4096,32,8,.9,1,.45,63,
            PlanetConfig.Topology.BOUNDED,true,1,0);
    private static final PlanetModel MODEL=new PlanetModel(847,CONFIG);
    @TempDir Path dir;

    private Path manifest() {return dir.resolve("planet");}
    private Path snapshot() {return dir.resolve("planet.model");}
    private PlanetModel load() throws IOException {
        return PlanetSnapshot.loadOrCreate(manifest(),847,CONFIG,s->{});
    }
    private static void check(byte[] data) {
        var crc=new CRC32();
        crc.update(data,0,data.length-8);
        ByteBuffer.wrap(data).putLong(data.length-8,crc.getValue());
    }
    private static byte[] compress(byte[] data) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DeflaterOutputStream(bytes)) {out.write(data);}
        return bytes.toByteArray();
    }
    /** Reconstruct the pre-RT-3 layout by omitting load and carry, and omit river/lake options in the v1 manifest. */
    private byte[] legacy() throws IOException {
        PlanetStore.verifyOrCreate(manifest(),MODEL);
        byte[] current=Files.readAllBytes(manifest());
        byte[] old=java.util.Arrays.copyOf(current,current.length-16);
        System.arraycopy(current,current.length-16,old,old.length-16,16);
        ByteBuffer.wrap(old).putInt(4,1);
        check(old);
        Files.write(manifest(),old);

        var raw=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(raw)) {
            out.writeInt(0x52575053);out.writeInt(1);out.writeInt(PlanetModel.ALGORITHM_VERSION);out.writeLong(847);
            MODEL.writeFields(out);out.writeLong(0);
        }
        byte[] fields=raw.toByteArray();
        int cut=24+54*CONFIG.cells(),skip=8*CONFIG.cells();
        byte[] result=java.util.Arrays.copyOf(fields,fields.length-skip);
        System.arraycopy(fields,cut+skip,result,cut,result.length-cut);
        check(result);
        Files.write(snapshot(),compress(result));
        return result;
    }

    @Test void validV1RebuildsOnceAndLeavesOriginalManifestAlone() throws Exception {
        legacy();
        byte[] manifest=Files.readAllBytes(manifest());
        var migrated=load();
        assertFalse(migrated.restored);
        assertEquals(MODEL.fingerprint(),migrated.fingerprint());
        var restored=load();
        assertTrue(restored.restored);
        assertEquals(MODEL.fingerprint(),restored.fingerprint());
        assertArrayEquals(manifest,Files.readAllBytes(manifest()));
    }

    @Test void refusesWrongWorldUnsupportedFormatAndDamagedLegacyEntries() throws Exception {
        byte[] good=legacy();
        for(int offset:new int[]{8,12,20}) {
            byte[] changed=good.clone();
            changed[offset]^=1;
            check(changed);
            preserve(compress(changed));
        }
        for(int version:new int[]{-1,0,3}) {
            byte[] changed=good.clone();
            ByteBuffer.wrap(changed).putInt(4,version);
            check(changed);
            preserve(compress(changed));
        }
        byte[] damaged=good.clone();
        damaged[damaged.length-1]^=1;
        preserve(compress(damaged));
        preserve(compress(java.util.Arrays.copyOf(good,24)));
        byte[] compressed=compress(good);
        preserve(java.util.Arrays.copyOf(compressed,compressed.length+1));
    }

    private void preserve(byte[] bytes) throws IOException {
        Files.write(snapshot(),bytes);
        assertThrows(IOException.class,this::load);
        assertArrayEquals(bytes,Files.readAllBytes(snapshot()));
    }

    @Test void occupantAppearingDuringFreshBuildIsNotReplaced() throws Exception {
        interrupt(snapshot());
        assertFalse(Files.exists(manifest()));
    }

    @Test void changedSnapshotDuringUpgradeIsNotReplaced() throws Exception {
        legacy();
        interrupt(snapshot());
    }

    @Test void changedManifestStopsUpgrade() throws Exception {
        legacy();
        byte[] old=Files.readAllBytes(snapshot());
        interrupt(manifest());
        assertArrayEquals(old,Files.readAllBytes(snapshot()));
    }

    private void interrupt(Path target) throws IOException {
        var once=new AtomicBoolean();
        assertThrows(IOException.class,()->PlanetSnapshot.loadOrCreate(manifest(),847,CONFIG,msg->{
            if(once.compareAndSet(false,true)) {
                try {Files.writeString(target,"other file");}
                catch(IOException e) {throw new UncheckedIOException(e);}
            }
        }));
        assertTrue(once.get());
        assertEquals("other file",Files.readString(target));
        try(var entries=Files.list(dir)) {assertFalse(entries.anyMatch(p->p.toString().endsWith(".tmp")));}
    }

    @Test void danglingSaveEntriesCannotTriggerCreation() throws Exception {
        for(Path path:new Path[]{manifest(),snapshot()}) {
            try {Files.createSymbolicLink(path,dir.resolve("missing"));}
            catch(IOException|UnsupportedOperationException e) {assumeTrue(false,"No symbolic links here: "+e);}
            assertThrows(IOException.class,this::load);
            if(path.equals(manifest())) assertThrows(IOException.class,()->PlanetStore.verifyOrCreate(path,MODEL));
            assertTrue(Files.isSymbolicLink(path));
            Files.delete(path);
        }
    }

    @Test void missingManifestDuringRecoveryDoesNotRecreateSave() throws Exception {
        PlanetStore.verifyOrCreate(manifest(),MODEL);
        assertThrows(IOException.class,()->PlanetSnapshot.loadOrCreate(manifest(),847,CONFIG,msg->{
            try {Files.deleteIfExists(manifest());}
            catch(IOException e) {throw new UncheckedIOException(e);}
        }));
        assertFalse(Files.exists(snapshot()));
        assertFalse(Files.exists(manifest()));
    }

    @Test void rejectsBytesBeyondTheCompressedStream() throws Exception {
        load();
        Files.writeString(snapshot(),"extra",StandardOpenOption.APPEND);
        byte[] bytes=Files.readAllBytes(snapshot());
        assertThrows(IOException.class,this::load);
        assertArrayEquals(bytes,Files.readAllBytes(snapshot()));
    }

    @Test void ordinaryNewSaveReloadAndMissingSnapshotRecovery() throws Exception {
        var cold=load();
        assertFalse(cold.restored);
        assertEquals(MODEL.fingerprint(),cold.fingerprint());
        assertTrue(load().restored);
        byte[] before=Files.readAllBytes(snapshot());
        Files.delete(snapshot());
        assertFalse(load().restored);
        assertArrayEquals(before,Files.readAllBytes(snapshot()));
        assertTrue(load().restored);
    }
}
