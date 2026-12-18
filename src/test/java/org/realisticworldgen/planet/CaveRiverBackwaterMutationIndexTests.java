package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class CaveRiverBackwaterMutationIndexTests {
    @Test void exactCellsNotifyEveryOwnerAndIgnoreNeighbours(){var index=new CaveRiverBackwaterMutationIndex();var a=new CaveRiverStages.Cell(1,20,3);var b=new CaveRiverStages.Cell(2,20,3);var first=new AtomicInteger();var second=new AtomicInteger();var one=index.watch(List.of(a,a),c->first.incrementAndGet());var two=index.watch(List.of(a,b),c->second.incrementAndGet());assertEquals(2,index.watchedCells());index.changed(new CaveRiverStages.Cell(1,21,3));assertEquals(0,first.get());index.changed(a);assertEquals(1,first.get());assertEquals(1,second.get());one.close();index.changed(a);assertEquals(1,first.get());assertEquals(2,second.get());two.close();assertEquals(0,index.watchedCells());}
    @Test void callbackMayCloseItselfWithoutDeadlockOrSkippingSnapshotPeers(){var index=new CaveRiverBackwaterMutationIndex();var cell=new CaveRiverStages.Cell(4,5,6);var calls=new ArrayList<Integer>();var held=new CaveRiverBackwaterMutationIndex.Registration[1];held[0]=index.watch(List.of(cell),c->{calls.add(1);held[0].close();});index.watch(List.of(cell),c->calls.add(2));index.changed(cell);assertEquals(List.of(1,2),calls);index.changed(cell);assertEquals(List.of(1,2,2),calls);}
}
