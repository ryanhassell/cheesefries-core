package org.realisticworldgen.atlas;

import java.io.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtlasWaterfallTests {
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
