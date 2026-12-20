package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverType;

import static org.junit.jupiter.api.Assertions.*;

class RiverSiteTests {
    @Test
    void aSiteBetweenTwoRunsMustStillMatchTheRequestedType() {
        RiverType[][] rows = new RiverType[6][17];
        for (var row : rows) Arrays.fill(row, RiverType.RIFFLE_POOL);
        // Bounded 847, reach 6218. The midpoint lies in a different type.
        Arrays.fill(rows[0], 0, 7, RiverType.CASCADE);
        Arrays.fill(rows[0], 14, 17, RiverType.CASCADE);
        Arrays.fill(rows[1], 2, 4, RiverType.CASCADE);
        Arrays.fill(rows[1], 10, 16, RiverType.CASCADE);
        rows[2][0] = rows[2][16] = RiverType.CASCADE;
        Arrays.fill(rows[3], 3, 9, RiverType.CASCADE);
        // Split runs whose old midpoint still reads correctly must keep their coordinate.
        Arrays.fill(rows[4], 2, 4, RiverType.CASCADE);
        Arrays.fill(rows[4], 8, 16, RiverType.CASCADE);
        var store = RiverTypes.ofStations(new int[]{6218, 6219, 6220, 6221, 6222, 6223}, rows);
        var sites = store.sites(RiverType.CASCADE);
        assertEquals(5, sites.size());
        for (int i = 0; i < sites.size(); i++) {
            var site = sites.get(i);
            assertEquals(6218 + i, site.cell());
            assertEquals(site.type(), store.at(site.cell(), site.t()));
        }
        assertEquals(3 / 16., sites.get(0).t());
        assertEquals(12.5 / 16., sites.get(1).t());
        assertEquals(0, sites.get(2).t());
        assertEquals(5.5 / 16., sites.get(3).t());
        assertEquals(8.5 / 16., sites.get(4).t());
        assertTrue(store.sites(RiverType.FROZEN).isEmpty());
    }
}
