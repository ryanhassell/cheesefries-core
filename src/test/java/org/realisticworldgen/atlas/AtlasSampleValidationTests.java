package org.realisticworldgen.atlas;

import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtlasSampleValidationTests {
    private static AtlasSample sample(String biome,float... f) {
        return new AtlasSample(-11,6,76,41,1,2,biome,f[0],f[1],f[2],f[3],f[4],3,4,5,f[5],f[6],2,1,AtlasSample.WATER);
    }

    @Test void keepTheOriginalBiomeAlphabetAndSeparatorRules() {
        var legacy=Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
        float[] fields=new float[7];
        for(int c=0;c<=127;c++) {
            for(String id:List.of("a"+(char)c+"b:c","a:b"+(char)c+"c")) {
                if(legacy.matcher(id).matches()) assertEquals(id,sample(id,fields).biome());
                else assertThrows(IllegalArgumentException.class,()->sample(id,fields),id);
            }
        }
        for(String id:List.of("",":","a",":path","ns:","a::b","a:b:c","a/b:c","x:é","ä:x","a:b\n","a:"+"x".repeat(127)))
            assertThrows(IllegalArgumentException.class,()->sample(id,fields),id);
        for(String id:List.of("a:/","0:a","a.b-c_1:foo/bar.baz-2","x:"+"a".repeat(126)))
            assertEquals(id,sample(id,fields).publicView().biome());
    }

    @Test void rejectEachNonFiniteFieldOnItsOwn() {
        float[] fields={-0f,Float.MIN_VALUE,-Float.MAX_VALUE,0,1,Float.MAX_VALUE,-1};
        assertEquals(41,sample("a:b",fields).floor());
        for(int i=0;i<fields.length;i++) {
            float old=fields[i];
            for(float value:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY}) {
                fields[i]=value;
                assertThrows(IllegalArgumentException.class,()->sample("a:b",fields));
            }
            fields[i]=old;
        }
    }
}
