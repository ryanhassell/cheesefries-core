package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Deposits.*;

class GemBodyTests {
    @Test void allFiveGemsHaveABoundedShapeAndATableRow() {
        for(var type:List.of(Type.MARBLE_RUBY,Type.BASALT_SAPPHIRE,Type.SCHIST_GARNET,
                Type.SERPENTINE_JADE,Type.SANDSTONE_OPAL)) {
            assertEquals(List.of(type),Type.carrying(type.ore));
            assertTrue(HostOreTable.MOD_ROWS.stream().anyMatch(row->row.ore().equals(type.ore.id())));
            int ore=0;
            for(int seed=1;seed<=8;seed++) {
                boolean opal=type==Type.SANDSTONE_OPAL;
                var d=new Deposit(type,seed,-5,4,39,11,7,opal?2.5:4,seed*.724,
                        opal?.031:.28,opal?-.02:0,0,0,false,false);
                var shifted=d.shifted(-8192,8192);
                for(int x=d.minX-2;x<=d.maxX+2;x++) for(int z=d.minZ-2;z<=d.maxZ+2;z++) {
                    int thickness=0;
                    for(int y=d.minY-2;y<=d.maxY+2;y++) {
                        var part=d.part(x,y,z);
                        assertEquals(d.rawPart(x,y,z),part,type.name());
                        assertEquals(part,shifted.part(x-8192,y,z+8192));
                        assertTrue(part==Part.NONE||part==Part.ORE||(!opal&&part==Part.GANGUE));
                        if(part==Part.ORE) {ore++;thickness++;}
                    }
                    if(opal) assertTrue(thickness<=3,"opal has a second bed");
                }
            }
            assertTrue(ore>0,type.name());
        }
    }
}