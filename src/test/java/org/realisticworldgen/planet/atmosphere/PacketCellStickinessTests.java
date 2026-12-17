package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WindowCodecTests.*;

class PacketCellStickinessTests {
    private static final int C = 20;
    private static final double X = bx(C);

    private static WeatherFrame field(double last, boolean extra) {
        CellRec[] cells = new CellRec[extra ? 130 : 128];
        Arrays.setAll(cells, i -> cell(i - 64, X + i * 100, X));
        cells[127] = cell(63, X + last, X);
        if (extra) {
            cells[128] = cell(64, X + 20100, X);
            cells[129] = cell(65, X + 20000, X);
        }
        return frame(PlanetConfig.Topology.BOUNDED, 1, cells, new SysRec[0]);
    }

    private static WindowSchedule.State join() {
        var state = new WindowSchedule.State();
        assertTrue(WindowSchedule.plan(state, "a", 1, 1, 0, 0, X, X).resend());
        state.sentWindow(state.packetWindow(field(20500, false), C, C));
        return state;
    }

    private static int lastId(WeatherFrame near) {
        assertEquals(128, near.cells.length);
        return near.cells[127].idLow();
    }

    @Test
    void retainTheMovingStormUntilItLeavesRangeThenFillTheSlotByDistance() {
        var state = join();
        var plan = WindowSchedule.plan(state, "a", 1, 2, 100, 0, X + W, X);
        assertTrue(plan.send() && !plan.resend());
        WeatherFrame moved = field(26000 + W, true);
        WeatherFrame near = state.packetWindow(moved, C + 1, C);
        assertEquals(63, lastId(near));
        assertEquals(X + 26000 + W, near.cells[127].x());
        assertArrayEquals(near.cells, WindowCodec.decode(WindowCodec.encode(near, null, CLOCK)).near().cells());
        state.sentWindow(near);
        WeatherFrame next = state.packetWindow(field(26001 + W, true), C + 1, C);
        assertEquals(65, lastId(next));
        state.sentWindow(next);
        assertEquals(65, lastId(state.packetWindow(field(19000, true), C + 1, C)));
    }

    @Test
    void unsentWindowsCannotChangeTheSelectionOrLeakIntoAnotherPlayer() {
        var state = join();
        state.packetWindow(field(27000, true), C, C);
        var crowded = field(22000, true);
        assertEquals(63, lastId(state.packetWindow(crowded, C, C)));
        assertEquals(65, lastId(new WindowSchedule.State().packetWindow(crowded, C, C)));
        WindowSchedule.reset(state);
        assertEquals(65, lastId(state.packetWindow(crowded, C, C)));
    }

    @Test
    void teleportsAndChangesOfSourceOrDimensionStartFresh() {
        for (int i = 0; i < 3; i++) {
            var state = join();
            var plan = WindowSchedule.plan(state, i == 0 ? "b" : "a", i == 1 ? 2 : 1, 2, 100, 0,
                    i == 2 ? X + WindowSchedule.TELEPORT_BLOCKS + 1 : X, X);
            assertTrue(plan.resend());
            assertEquals(65, lastId(state.packetWindow(field(22000, true), C, C)));
        }
    }

    @Test
    void aDeadStormCannotBeResurrectedByAStoredId() {
        var state = join();
        var crowded = field(22000, true);
        var remaining = Arrays.stream(crowded.cells()).filter(c -> c.idLow() != 63).toArray(CellRec[]::new);
        var next = frame(PlanetConfig.Topology.BOUNDED, 2, remaining, new SysRec[0]);
        WeatherFrame near = state.packetWindow(next, C, C);
        assertEquals(65, lastId(near));
        assertFalse(Arrays.stream(near.cells()).anyMatch(c -> c.idLow() == 63));
    }
}
