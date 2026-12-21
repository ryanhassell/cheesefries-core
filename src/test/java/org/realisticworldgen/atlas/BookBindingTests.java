package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BookBindingTests {
    @Test void asymmetricPagesMeetWithoutOverdraw() {
        for(int[] b:new int[][]{{304,216,152,1},{285,220,155,1},{604,416,410,2}}) {
            boolean[] pixels=new boolean[b[0]*b[1]];
            BookBinding.spread((x,y,w,h,u,v,sw,sh)->{
                assertTrue(w>0&&h>0&&u>=0&&v>=0&&u+sw<=64&&v+sh<=40);
                if(u==21) assertEquals(b[2],x+w/2);
                for(int j=y;j<y+h;j++) for(int i=x;i<x+w;i++) {
                    int p=j*b[0]+i;
                    assertFalse(pixels[p]);
                    pixels[p]=true;
                }
            },0,0,b[2],b[0],b[1],b[3]);
            for(boolean covered:pixels) assertTrue(covered);
        }
    }
}
