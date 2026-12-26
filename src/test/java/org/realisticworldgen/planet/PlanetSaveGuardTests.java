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

    @Test void upgradingV1KeepsTheExplicitBedChoiceSeparateFromTheFileFormat() throws Exception {
        legacy();
        var upgraded=PlanetSnapshot.loadOrCreate(manifest(),847,CONFIG,s->{},true);
        assertFalse(upgraded.restored);
        assertTrue(upgraded.alpineLakeBeds());
        assertEquals(MODEL.fingerprint(),upgraded.fingerprint());
        assertFalse(load().alpineLakeBeds());
    }

    @Test void replacementMustBeCompleteAndMatchTheStagedWriter() throws Exception {
        byte[] legacy=legacy();
        long expected=ByteBuffer.wrap(legacy).getLong(legacy.length-8);
        byte[] original=Files.readAllBytes(snapshot()),settings=Files.readAllBytes(manifest());
        Path staged=dir.resolve("staged.tmp");
        PlanetSnapshot.write(staged,MODEL);
        byte[] compressed=Files.readAllBytes(staged),raw;
        try(var in=new InflaterInputStream(new ByteArrayInputStream(compressed))) {raw=in.readAllBytes();}
        long written=ByteBuffer.wrap(raw).getLong(raw.length-8);
        PlanetSnapshot.verifyUpgrade(snapshot(),staged,MODEL,expected,written);

        byte[] badChecksum=raw.clone();
        badChecksum[raw.length-1]^=1;
        for(byte[] broken:new byte[][]{
                java.util.Arrays.copyOf(compressed,compressed.length-1),
                java.util.Arrays.copyOf(compressed,compressed.length+1),
                compress(java.util.Arrays.copyOf(raw,raw.length-8)),
                compress(badChecksum)}) {
            Files.write(staged,broken);
            assertThrows(IOException.class,()->PlanetSnapshot.verifyUpgrade(snapshot(),staged,MODEL,expected,written));
        }

        // The legacy comparison skips RT-3 load and carry. Even a readable replacement
        // with its own valid checksum must still agree with the writer for this upgrade.
        int load=24+54*CONFIG.cells();
        var fields=ByteBuffer.wrap(raw);
        fields.putFloat(load,fields.getFloat(load)==0?25:0);
        check(raw);
        Files.write(staged,compress(raw));
        assertEquals(MODEL.fingerprint(),PlanetSnapshot.read(staged,847,CONFIG).fingerprint());
        assertThrows(IOException.class,()->PlanetSnapshot.verifyUpgrade(snapshot(),staged,MODEL,expected,written));
        assertArrayEquals(original,Files.readAllBytes(snapshot()));
        assertArrayEquals(settings,Files.readAllBytes(manifest()));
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

    @Test void validChecksumDoesNotAuthorizeReplacingDifferentLegacyFields() throws Exception {
        byte[] old=legacy();
        byte[] manifest=Files.readAllBytes(manifest());
        // Temperature is not covered by the manifest fingerprint. The alternate
        // value is legal and the stream checksum is correct.
        int temperature=24+4*CONFIG.cells();
        ByteBuffer.wrap(old).putFloat(temperature,MODEL.temperature(0)>0?-.25f:.25f);
        check(old);
        preserve(compress(old));
        assertArrayEquals(manifest,Files.readAllBytes(manifest()));
        try(var entries=Files.list(dir)) {assertFalse(entries.anyMatch(p->p.toString().endsWith(".tmp")));}
    }

    @Test void legacyCensusWordingMayChangeButExtraRecordsAreRefused() throws Exception {
        byte[] old=legacy();
        int census=24+75*CONFIG.cells()+8+45*MODEL.wonders.size()+141*MODEL.volcanoes.edifices().size();
        var bytes=new ByteArrayOutputStream();
        bytes.write(old,0,census);
        try(var out=new DataOutputStream(bytes)) {out.writeUTF("older diagnostic text");out.writeLong(0);}
        byte[] text=bytes.toByteArray();
        byte[] extended=java.util.Arrays.copyOf(text,text.length+1);
        check(extended);
        preserve(compress(extended));
        check(text);
        Files.write(snapshot(),compress(text));
        assertFalse(load().restored);
        assertTrue(load().restored);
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
        var messages=new java.util.ArrayList<String>();
        assertFalse(PlanetSnapshot.loadOrCreate(manifest(),847,CONFIG,messages::add).restored);
        assertTrue(messages.getFirst().contains("missing"));
        assertArrayEquals(before,Files.readAllBytes(snapshot()));
        assertTrue(load().restored);
    }
}
