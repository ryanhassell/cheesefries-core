package org.realisticworldgen.planet;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class PlanetOrphanTests {
    private static PlanetConfig settings(double density) {
        return new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true,density,0);
    }
    private static final PlanetModel ORIGINAL=new PlanetModel(847,settings(.25));
    @TempDir Path dir;

    private Path manifest() {return dir.resolve("test.rwp");}
    private Path snapshot() {return dir.resolve("test.rwp.model");}
    private PlanetModel load() throws IOException {
        return PlanetSnapshot.loadOrCreate(manifest(),847,ORIGINAL.config,s->{});
    }

    @Test void materialIdentityAloneRequiresTheOriginalManifest() throws IOException {
        Path marker=dir.resolve("test.rwp.materials");
        String signature="RWGM1\n"+"a7".repeat(32)+"\n";
        Files.writeString(marker,signature);
        var progress=new java.util.ArrayList<String>();
        assertThrows(IOException.class,()->PlanetSnapshot.loadOrCreate(manifest(),847,settings(4),progress::add));
        assertTrue(progress.isEmpty());
        assertThrows(IOException.class,()->PlanetStore.verifyOrCreate(manifest(),ORIGINAL));
        assertTrue(Files.notExists(manifest()));
        assertTrue(Files.notExists(snapshot()));
        assertEquals(signature,Files.readString(marker));

        Path backup=dir.resolve("backup.rwp");
        PlanetStore.verifyOrCreate(backup,ORIGINAL);
        Files.copy(backup,manifest());
        assertFalse(load().restored);
        var restored=load();
        assertTrue(restored.restored);
        assertEquals(ORIGINAL.rivers.reachCount(),restored.rivers.reachCount());
        assertEquals(-1L,Files.mismatch(backup,manifest()));
        assertEquals(signature,Files.readString(marker));
    }

    @Test void recheckForPartialRestoreBeforePublishing() throws IOException {
        Path marker=dir.resolve("test.rwp.materials");
        var once=new java.util.concurrent.atomic.AtomicBoolean();
        assertThrows(IOException.class,()->PlanetSnapshot.loadOrCreate(manifest(),847,ORIGINAL.config,s->{
            if(once.compareAndSet(false,true)) {
                try {Files.createFile(marker);}
                catch(IOException e) {throw new UncheckedIOException(e);}
            }
        }));
        assertTrue(once.get());
        assertEquals(0,Files.size(marker));
        try(var entries=Files.list(dir)) {assertEquals(java.util.List.of(marker),entries.toList());}
    }

    @Test void materialIdentityOfAnotherDimensionDoesNotBlockCreation() throws IOException {
        Path other=Files.writeString(dir.resolve("other.rwp.materials"),"unrelated");
        assertFalse(load().restored);
        assertTrue(load().restored);
        assertEquals("unrelated",Files.readString(other));
    }

    @Test void neitherStartupStageMayGuessTheMissingManifest() throws IOException {
        PlanetSnapshot.write(snapshot(),ORIGINAL);
        byte[] bytes=Files.readAllBytes(snapshot());
        var other=PlanetSnapshot.read(snapshot(),847,settings(4));
        assertEquals(ORIGINAL.fingerprint(),other.fingerprint());
        assertNotEquals(ORIGINAL.rivers.reachCount(),other.rivers.reachCount());
        assertThrows(IOException.class,this::load);
        for(var model:new PlanetModel[]{other,ORIGINAL}) {
            assertThrows(IOException.class,()->PlanetStore.verifyOrCreate(manifest(),model));
            assertTrue(Files.notExists(manifest()));
            assertArrayEquals(bytes,Files.readAllBytes(snapshot()));
        }

        // An actual matching backup restores the pair without writing a new model.
        Path backup=dir.resolve("backup");
        PlanetStore.verifyOrCreate(backup,ORIGINAL);
        Files.copy(backup,manifest());
        var restored=load();
        assertTrue(restored.restored);
        assertEquals(ORIGINAL.rivers.reachCount(),restored.rivers.reachCount());
        assertArrayEquals(bytes,Files.readAllBytes(snapshot()));
    }

    @Test void changedSnapshotCannotBeAcceptedAfterDecoding() throws IOException {
        PlanetStore.verifyOrCreate(manifest(),ORIGINAL);
        byte[] before=Files.readAllBytes(manifest());
        for(boolean removed:new boolean[]{false,true}) {
            PlanetSnapshot.write(snapshot(),ORIGINAL);
            assertThrows(IOException.class,()->PlanetSnapshot.loadOrCreate(manifest(),847,ORIGINAL.config,msg->{
                if(msg.startsWith("Persisted planet loaded")) {
                    try {
                        if(removed) Files.delete(snapshot());
                        else Files.writeString(snapshot(),"replacement");
                    } catch(IOException e) {throw new UncheckedIOException(e);}
                }
            }));
            assertArrayEquals(before,Files.readAllBytes(manifest()));
            if(removed) assertTrue(Files.notExists(snapshot()));
            else assertEquals("replacement",Files.readString(snapshot()));
        }
    }

    @Test void interruptedFirstPublicationWithManifestCanRecover() throws IOException {
        PlanetStore.verifyOrCreate(manifest(),ORIGINAL);
        byte[] before=Files.readAllBytes(manifest());
        Path unrelated=Files.writeString(dir.resolve("planet-fields-other.tmp"),"other writer");
        assertFalse(load().restored);
        assertTrue(load().restored);
        assertArrayEquals(before,Files.readAllBytes(manifest()));
        assertEquals("other writer",Files.readString(unrelated));
    }
}
