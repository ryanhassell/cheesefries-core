package org.realisticworldgen.planet;

import java.io.*;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RiverChunkRoundTripTests {
    @Test void dryChunksKeepTheirOwnIdentity() {
        var first=RiverFlowChunk.empty(3,-8,1);
        var other=RiverFlowChunk.of(-2,1,2,new RiverCurrents.Flow[256]);
        assertEquals(3,first.chunkX());
        assertEquals(-8,first.chunkZ());
        assertEquals(1,first.identity());
        assertEquals(2,other.identity());
        for(var chunk:new RiverFlowChunk[]{first,other}) {
            assertTrue(chunk.isEmpty());
            assertEquals(0,chunk.scaleCount());
            for(int i=0;i<256;i++)assertNull(chunk.sample(i,1));
        }
    }

    @Test void fullSparseAndTruncatedChunksPreserveEverySample() throws IOException {
        for(int keys:new int[]{1,32,33})for(int stride:new int[]{1,3}) {
            var flows=new RiverCurrents.Flow[256];
            for(int i=0;i<256;i+=stride)
                flows[i]=new RiverCurrents.Flow(i,(i/stride)%keys,0,.6,-.8,.25,.75,1,.12,54,64);
            var chunk=RiverFlowChunk.of(-8,3,42,flows);
            Arrays.fill(flows,null);
            int total=255/stride+1;
            // After the 33rd key, columns that reuse the first 32 still fit.
            assertEquals(keys==33?total-total/keys:total,chunk.columnCount());
            var bytes=new ByteArrayOutputStream();
            chunk.write(new DataOutputStream(bytes));
            assertEquals(chunk.encodedSize(),bytes.size());
            var copy=RiverFlowChunk.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),42);
            for(int i=0;i<256;i++) {
                assertEquals(i%stride==0&&(i/stride)%keys<32,copy.present(i));
                assertEquals(chunk.sample(i,.7),copy.sample(i,.7));
            }
        }
    }
}
