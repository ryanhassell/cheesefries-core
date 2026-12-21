package org.realisticworldgen.planet.riverform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.riverform.ValleyFloorLaw.*;

class ValleyRoomScanTests {
    private static final Station ST = new Station(4, 2, 2, 60, 0, 0, 0, 1, 0);
    private static final ValleyFloorOptions DEFAULT = ValleyFloorOptions.DEFAULT;

    @Test void shortWalkDoesNotSurveyDistantGround() {
        var section = new Section() {
            double furthest;
            public double ground(double x) { furthest = Math.max(furthest, x); return 59; }
            public Cover cover(double x) { return x >= 6 ? Cover.NEIGHBOUR : Cover.LAND; }
        };
        assertEquals(new Side(6, 0, 1, Stop.NEIGHBOUR), walk(ST, section, DEFAULT));
        assertEquals(6, section.furthest);
    }

    @Test void volumeUsesAllAvailableRoomBeforeStopping() {
        // The bank stays level for 80 blocks. The final budget is 82 * 1.5 = 123.
        // Each 2-block step costs 6, so the first 20 fit including the early provisional ties.
        assertEquals(new Side(42, 3, 0, Stop.COST), walk(ST, x -> 63, DEFAULT.withHRef(1.5)));
        assertEquals(new Side(82, 3, 0, Stop.REACH), walk(ST, x -> 63, DEFAULT));
        assertEquals(new Side(22, 3, 0, Stop.COST), walk(ST, x -> 63, DEFAULT.withHRef(1.5).withLfCap(40)));
    }

    @Test void tiedLimitsAndCapKeepOriginalReasons() {
        var tie = new Section() {
            public double ground(double x) { return 60; }
            public double deposit(double x) { return x <= 80 ? DEP_MIN : 0; }
        };
        assertEquals(new Side(82, 0, 0, Stop.REACH), walk(ST, tie, DEFAULT.withLfCap(82)));
        assertEquals(new Side(81, 0, 0, Stop.CAP), walk(ST, tie, DEFAULT.withLfCap(81)));
        var farther = new Section() {
            public double ground(double x) { return 60; }
            public double deposit(double x) { return x <= 82 ? DEP_MIN : 0; }
        };
        assertEquals(new Side(84, 0, 0, Stop.LMAX), walk(ST, farther, DEFAULT));
    }

    @Test void physicalStopWinsAtClippedExtent() {
        var shore = new Section() {
            public double ground(double x) { return 60; }
            public Cover cover(double x) { return x >= 8 ? Cover.SEA : Cover.LAND; }
        };
        assertEquals(new Side(7.5, 0, 0, Stop.SEA), walk(ST, shore, DEFAULT.withLfCap(7.5)));
        assertEquals(new Side(2, 0, 0, Stop.WALL), walk(ST, x -> 86, DEFAULT));
    }
}
