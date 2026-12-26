package org.realisticworldgen.atlas;

import java.io.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtlasWaterfallTests {
    private static PlaceDescription inspect(int flags) {
        var sample=new AtlasSample(-1,2,82,71,12,34,"minecraft:river",
                1,2,3,4,5,6,7,8,9,10,3,2,flags);
        return PlaceDescription.of(sample.publicView(),-8,40,63,"River",true,false);
    }

    @Test void aMappedFallIsAnAreaLandmarkEvenOnDryRepresentativeGround() {
        var unmarked=inspect(0);
        var marked=inspect(AtlasSample.WATERFALL);
        assertEquals("dry ground",unmarked.rows().get(1).value());
        assertEquals(unmarked.rows().getFirst(),marked.rows().getFirst());
        assertEquals(2,marked.rows().size());
        assertEquals("Water",marked.rows().get(1).label());
        assertEquals("waterfall in area",marked.rows().get(1).value());
        assertTrue(PlaceDescription.of(null,-8,40,63,"River",false,false).rows().isEmpty());
    }

    @Test void publicInspectionKeepsFrozenRiverAndDepthRules() {
        int flags=AtlasSample.WATER|AtlasSample.RIVER|AtlasSample.SNOW;
        assertEquals("river, frozen over",inspect(flags).rows().get(1).value());
        var marked=inspect(flags|AtlasSample.WATERFALL);
        assertEquals(2,marked.rows().size());
        assertEquals("waterfall in area, frozen river",marked.rows().get(1).value());
        assertTrue(marked.rows().getFirst().value().endsWith("depth unknown"));
        var measured=inspect(flags|AtlasSample.WATERFALL|AtlasSample.DEPTH_KNOWN);
        assertTrue(measured.rows().getFirst().value().endsWith("11 m deep"));
    }

    @Test void aLakeAwayFromTheMeasuredCentreIsNotDryGround() {
        var bank=inspect(AtlasSample.LAKE);
        assertEquals(inspect(0).rows().getFirst(),bank.rows().getFirst());
        assertEquals("lake in area",bank.rows().get(1).value());
        assertEquals("lake in area, snow or ice",inspect(AtlasSample.LAKE|AtlasSample.SNOW).rows().get(1).value());
        assertEquals("waterfall in area, lake",inspect(AtlasSample.WATERFALL|AtlasSample.LAKE).rows().get(1).value());
        assertEquals("lake, frozen over",inspect(AtlasSample.LAKE|AtlasSample.WATER|AtlasSample.SNOW).rows().get(1).value());
        assertEquals("snow or ice on the ground",inspect(AtlasSample.SNOW).rows().get(1).value());
    }

    @Test void oldWaterUsesMeasuredHeightAndKeepsItsRecordedName() throws IOException {
        var recorded=new AtlasSample(-1,2,82,71,12,34,"realistic_worldgen:muddy_river",
                1,2,3,4,5,6,7,8,9,10,AtlasSample.WATER|AtlasSample.DEPTH_KNOWN);
        var bytes=new ByteArrayOutputStream();
        recorded.writeV1(new DataOutputStream(bytes));
        var read=AtlasSample.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),AtlasSample.WIRE_V1);
        assertEquals(recorded,read);
        var inland=PlaceDescription.of(read.publicView(),-8,40,81,"Muddy River",true,false);
        assertEquals("Muddy River",inland.title());
        assertEquals("inland water",inland.rows().get(1).value());
        assertTrue(inland.rows().getFirst().value().endsWith("11 m deep"));
        assertEquals("sea",PlaceDescription.of(read.publicView(),-8,40,82,"Muddy River",true,false).rows().get(1).value());
        assertEquals("inland water, frozen over",inspect(AtlasSample.WATER|AtlasSample.SNOW).rows().get(1).value());
    }

    @Test void snowOnSeaIceAndBareInlandIceCanShareTheSameSurveyHeight() throws IOException {
        int ice=AtlasSample.WATER|AtlasSample.SNOW;
        var top=new AtlasSample(0,0,82,82,12,34,"minecraft:frozen_ocean",
                1,2,3,4,5,6,7,8,9,10,ice);
        var bytes=new ByteArrayOutputStream();
        top.writeV1(new DataOutputStream(bytes));
        var old=AtlasSample.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),AtlasSample.WIRE_V1);
        for(var sample:new AtlasSample[]{old.publicView(),top.publicView()}) {
            var covered=PlaceDescription.of(sample,8,8,81,"Frozen Ocean",true,false);
            assertEquals("Frozen Ocean",covered.title());
            assertEquals("frozen over",covered.rows().get(1).value());
            assertEquals("sea, frozen over",PlaceDescription.of(sample,8,8,82,"Frozen Ocean",true,false).rows().get(1).value());
            assertEquals("inland water, frozen over",PlaceDescription.of(sample,8,8,80,"Frozen Ocean",true,false).rows().get(1).value());
        }
        for(int flag:new int[]{AtlasSample.RIVER,AtlasSample.LAKE,AtlasSample.WATERFALL}) {
            var marked=new AtlasSample(0,0,64,64,12,34,"minecraft:plains",
                    1,2,3,4,5,6,7,8,9,10,ice|flag);
            String expected=flag==AtlasSample.RIVER?"river, frozen over":flag==AtlasSample.LAKE?"lake, frozen over"
                    :"waterfall in area, frozen water";
            assertEquals(expected,PlaceDescription.of(marked,8,8,63,"Plains",true,false).rows().get(1).value());
        }
    }

    @Test void existingObservationsGainOnlyThePublicLandmarkBit() throws IOException {
        var recorded=new AtlasSample(-1,2,82,71,12,34,"minecraft:river",
                1,2,3,4,5,6,7,8,9,10,3,2,AtlasSample.WATER|AtlasSample.RIVER);
        var marked=recorded.withWaterfall();
        assertFalse(recorded.has(AtlasSample.WATERFALL));
        assertEquals(recorded.flags()|32,marked.flags());
        assertSame(marked,marked.withWaterfall());
        assertEquals(recorded.publicView().withWaterfall(),marked.publicView());
        assertEquals(82,marked.publicView().floor());
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        recorded.write(out);
        int size=bytes.size();
        marked.write(out);
        assertEquals(2*size,bytes.size());
        var input=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(recorded,AtlasSample.read(input));
        assertEquals(marked,AtlasSample.read(input));
        assertThrows(IOException.class,()->marked.writeV1(out));
        var bad=bytes.toByteArray();
        bad[size-1]=64;
        assertThrows(IOException.class,()->AtlasSample.read(new DataInputStream(new ByteArrayInputStream(bad))));
    }
}
