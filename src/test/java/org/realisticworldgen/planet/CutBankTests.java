package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CutBankTests {
    private static RiverMargins.Reach reach(double bend,boolean fall,boolean near) {
        return new RiverMargins.Reach(4,.3,bend,.01,.5,0,1,0,fall,near);
    }
    @Test void onlyOuterBendsAwayFromFallsExposeClay() {
        assertTrue(RiverMargins.clayBank(reach(.08,false,false),.7,.8));
        assertFalse(RiverMargins.clayBank(null,.7,.8));
        assertFalse(RiverMargins.clayBank(reach(-.4,false,false),.7,.8));
        assertFalse(RiverMargins.clayBank(reach(.079,false,false),.7,.8));
        assertFalse(RiverMargins.clayBank(reach(.4,true,false),.7,.8));
        assertFalse(RiverMargins.clayBank(reach(.4,false,true),.7,.8));
    }
    @Test void weatheringNeedsBothHeatAndMoisture() {
        var bank=reach(.45,false,false);
        assertFalse(RiverMargins.clayBank(bank,.2,.9));
        assertFalse(RiverMargins.clayBank(bank,.9,.35));
        assertTrue(RiverMargins.clayBank(bank,.65,.8));
    }
}
