package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pure contracts for the continuous hydrostatic projection of routed event storage. */
class CaveRiverFloodStageTests {
    private static final int BASE=50;
    private static final List<List<CaveRiverRoutedReaches.Cell>> LAYERS=List.of(
            List.of(cell(0,51,0),cell(1,51,0)),
            List.of(cell(0,52,0),cell(1,52,0),cell(2,52,0)));

    @Test void partialLayerIsUniformAndEveryPriorLayerIsFull() {
        var stage=CaveRiverFloodStage.of(BASE,LAYERS,new CaveRiverFloodRouting.State(3.5));
        assertEquals(3.5,stage.representedVolume());assertEquals(5,stage.capacity());
        assertEquals(52.5,stage.surfaceY());assertEquals(1,stage.fullLayers());assertEquals(1,stage.partialLayer());
        for(var c:LAYERS.getFirst())assertEquals(1,stage.depthAt(c.x(),c.y(),c.z()));
        for(var c:LAYERS.get(1))assertEquals(.5,stage.depthAt(c.x(),c.y(),c.z()));
        assertEquals(stage.representedVolume(),stage.cells().stream().mapToDouble(CaveRiverFloodStage.WetCell::depth).sum());
    }

    @Test void emptyAndFullStorageHaveExactBaselineAndTopSurfaces() {
        var empty=CaveRiverFloodStage.of(BASE,LAYERS,new CaveRiverFloodRouting.State(0));
        assertEquals(BASE+1,empty.surfaceY());assertEquals(0,empty.fullLayers());assertEquals(-1,empty.partialLayer());
        assertTrue(empty.cells().isEmpty());
        var full=CaveRiverFloodStage.of(BASE,LAYERS,new CaveRiverFloodRouting.State(5));
        assertEquals(BASE+3,full.surfaceY());assertEquals(2,full.fullLayers());assertEquals(-1,full.partialLayer());
        assertEquals(5,full.cells().size());assertTrue(full.cells().stream().allMatch(c->c.depth()==1));
    }

    @Test void routedEvidenceUsesItsControlLevelAndChangingLayerFootprints() {
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,3,BASE,4,7,false,
                List.of(1,2,3));
        var reach=new CaveRiverFloodRouting.Reach(9,7,11,20,40,3,0,List.of(2,3),control);
        var evidence=new CaveRiverRoutedReaches.Evidence(7,5,1,2,11,control,LAYERS,List.of(List.of(),List.of(),List.of()),reach);
        var stage=CaveRiverFloodStage.of(evidence,new CaveRiverFloodRouting.State(2.75));
        assertEquals(52.25,stage.surfaceY());assertEquals(.25,stage.depthAt(2,52,0));
        assertEquals(0,stage.depthAt(2,51,0),"a wider upper footprint must not invent a lower-layer cell");
    }

    @Test void invalidStorageAndMalformedLayerGeometryFailClosed() {
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.State(-1));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.State(Double.NaN));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodStage.of(BASE,LAYERS,new CaveRiverFloodRouting.State(5.01)));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodStage.of(BASE,List.of(),new CaveRiverFloodRouting.State(0)));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodStage.of(BASE,List.of(List.of()),new CaveRiverFloodRouting.State(0)));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodStage.of(BASE,List.of(List.of(cell(0,53,0))),new CaveRiverFloodRouting.State(0)));
        var duplicate=new CaveRiverRoutedReaches.Cell(0,51,0);
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodStage.of(BASE,List.of(List.of(duplicate,duplicate)),new CaveRiverFloodRouting.State(0)));
    }

    @Test void snapshotsAndEvidenceInputsAreDefensivelyCopied() {
        var mutable=new ArrayList<>(List.of(cell(0,51,0)));
        var outer=new ArrayList<List<CaveRiverRoutedReaches.Cell>>();outer.add(mutable);
        var stage=CaveRiverFloodStage.of(BASE,outer,new CaveRiverFloodRouting.State(.5));
        mutable.clear();outer.clear();
        assertEquals(1,stage.cells().size());assertThrows(UnsupportedOperationException.class,()->stage.cells().clear());
    }

    private static CaveRiverRoutedReaches.Cell cell(int x,int y,int z){return new CaveRiverRoutedReaches.Cell(x,y,z);}
}
