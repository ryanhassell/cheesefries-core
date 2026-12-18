package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CaveRiverBackwaterOwnershipTests {
    @Test void completeLayersPartitionDeterministicallyWithoutInventingHeadroom(){var b=body();var a=authority(b);var state=state(a,3);
        assertEquals(Set.of(new CaveRiverStages.Cell(15,10,0)),CaveRiverBackwaterOwnership.footprint(b,state,0,0));
        assertEquals(Set.of(new CaveRiverStages.Cell(16,10,0),new CaveRiverStages.Cell(17,10,0)),CaveRiverBackwaterOwnership.footprint(b,state,1,0));
        assertTrue(CaveRiverBackwaterOwnership.footprint(b,state(a,4.9),1,0).stream().noneMatch(c->c.y()==11),"a fractional next layer became source blocks");}

    @Test void reconciliationTouchesOnlyOwnedSourceAndPlayerMutationPreventsRefill(){var b=body();var a=authority(b);var held=CaveRiverBackwaterOwnership.empty(b,a);var desired=state(a,3);
        var c15=new CaveRiverStages.Cell(15,10,0);var c16=new CaveRiverStages.Cell(16,10,0);var c17=new CaveRiverStages.Cell(17,10,0);
        var first=CaveRiverBackwaterOwnership.reconcile(b,desired,held,1,0,Map.of(c16,CaveRiverBackwaterOwnership.Observed.AIR,c17,CaveRiverBackwaterOwnership.Observed.OTHER));
        assertEquals(List.of(new CaveRiverBackwaterOwnership.Action(CaveRiverBackwaterOwnership.Operation.PLACE_GENERATED_SOURCE,c16)),first.actions());assertEquals(1,first.withheldPlayerCells());
        var changed=CaveRiverBackwaterOwnership.playerModified(b,first.next(),c16);var rise=CaveRiverBackwaterOwnership.reconcile(b,desired,changed,1,0,Map.of());assertTrue(rise.actions().isEmpty());assertEquals(2,rise.withheldPlayerCells());
        var owned=CaveRiverBackwaterOwnership.reconcile(b,desired,held,0,0,Map.of(c15,CaveRiverBackwaterOwnership.Observed.AIR)).next();
        var recession=CaveRiverBackwaterOwnership.reconcile(b,state(a,0),owned,0,0,Map.of(c15,CaveRiverBackwaterOwnership.Observed.SOURCE_WATER));
        assertEquals(List.of(new CaveRiverBackwaterOwnership.Action(CaveRiverBackwaterOwnership.Operation.REMOVE_GENERATED_SOURCE,c15)),recession.actions());}

    @Test void mismatchRelinquishesOwnershipAndSaveReloadKeepsTombstones(){var b=body();var a=authority(b);var c15=new CaveRiverStages.Cell(15,10,0);var held=new CaveRiverBackwaterOwnership.Snapshot(a,Set.of(c15),Set.of());
        var mismatch=CaveRiverBackwaterOwnership.reconcile(b,state(a,3),held,0,0,Map.of(c15,CaveRiverBackwaterOwnership.Observed.OTHER));assertTrue(mismatch.actions().isEmpty());assertTrue(mismatch.next().playerModified().contains(c15));
        var restored=CaveRiverBackwaterOwnership.restore(b,a,CaveRiverBackwaterOwnership.save(mismatch.next()));assertEquals(mismatch.next(),restored);
        var wrong=new CaveRiverBackwaterState.Authority(2,b.id(),a.geometryFingerprint(),a.clockId());assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterOwnership.restore(b,wrong,CaveRiverBackwaterOwnership.save(restored)));}

    @Test void directSnapshotsAndIncompleteObservationsFailClosed(){var b=body();var a=authority(b);var outside=new CaveRiverStages.Cell(99,99,99);var forged=new CaveRiverBackwaterOwnership.Snapshot(a,Set.of(outside),Set.of());
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterOwnership.reconcile(b,state(a,3),forged,6,6,Map.of(outside,CaveRiverBackwaterOwnership.Observed.SOURCE_WATER)));
        var empty=CaveRiverBackwaterOwnership.empty(b,a);assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterOwnership.reconcile(b,state(a,3),empty,1,0,Map.of()));}

    private static CaveRiverStages.Body body(){var s1=List.of(new CaveRiverStages.Cell(17,10,0),new CaveRiverStages.Cell(15,10,0),new CaveRiverStages.Cell(16,10,0));var s2=List.of(new CaveRiverStages.Cell(15,11,0),new CaveRiverStages.Cell(16,11,0));return new CaveRiverStages.Body(11,12,13,20,7,.3,0,2,List.of(new CaveRiverStages.Stage(10,s1,1),new CaveRiverStages.Stage(11,s2,1)),Set.of(0L,1L));}
    private static CaveRiverBackwaterState.Authority authority(CaveRiverStages.Body b){return new CaveRiverBackwaterState.Authority(1,b.id(),CaveRiverBackwaterState.geometryFingerprint(b),3);}
    private static CaveRiverBackwaterState.State state(CaveRiverBackwaterState.Authority a,double storage){return new CaveRiverBackwaterState.State(a,10,storage,storage,0,0);}
}
