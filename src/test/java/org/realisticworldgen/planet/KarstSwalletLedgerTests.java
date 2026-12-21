package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KarstSwalletLedgerTests {
    @Test void refusedCandidatesDoNotChangeCommittedFlow() {
        // 0 and 1 join at 2. Both transfer to 3, and 2 and 3 drain into 4.
        var topology = new KarstTransfers.Topology() {
            final int[] next = {2, 2, 4, 4, -1};
            public int count() { return next.length; }
            public int downstream(int i) { return next[i]; }
            public int basin(int i) { return 4; }
            public boolean closed(int i) { return false; }
        };
        double[] flow = {10, 20, 30, 10, 40};
        var inputs = List.of(
                new KarstTransfers.Source(5, 3, 2, 3, 1, 29), // pre-loss exceeds remaining water
                new KarstTransfers.Source(3, 2, 1, 3, 4, 15),
                new KarstTransfers.Source(2, 1, 0, 3, 9, 9),  // exceeds the remainder after ID 1
                new KarstTransfers.Source(1, 1, 0, 3, 3, 10),
                new KarstTransfers.Source(4, 3, 2, 0, 2, 4),  // would recirculate
                new KarstTransfers.Source(6, 3, 2, 3, 1, 23));
        var authority = KarstTransfers.build(topology, flow, inputs);
        var committed = authority.transfers().stream().map(KarstTransfers.Transfer::source).toList();
        assertEquals(List.of(1L, 3L, 6L), committed.stream().map(KarstTransfers.Source::id).toList());
        assertEquals(3, authority.rejected().size());
        var replay = KarstTransfers.build(topology, flow, committed);
        assertEquals(replay.transfers(), authority.transfers());
        for (int cell = 0; cell < topology.count(); cell++) {
            assertEquals(replay.baseFlowM3PerYear(cell), authority.baseFlowM3PerYear(cell));
            assertEquals(replay.capturedFlowM3PerYear(cell), authority.capturedFlowM3PerYear(cell));
            assertEquals(replay.lostFlowM3PerYear(cell), authority.lostFlowM3PerYear(cell));
            assertEquals(replay.gainedFlowM3PerYear(cell), authority.gainedFlowM3PerYear(cell));
            assertEquals(replay.effectiveFlowM3PerYear(cell), authority.effectiveFlowM3PerYear(cell));
            assertEquals(replay.outgoingFlowM3PerYear(cell), authority.outgoingFlowM3PerYear(cell));
        }
    }

    @Test void authorityPlacementMatchesReplayAndIndependentSourcesStillUseTheirOwnLedger() {
        var m = new PlanetModel(847, new PlanetConfig(8192, 96, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
        var held = m.karstSwallets();
        var authority = KarstTransferAuthority.of(m);
        var replay = KarstSwallets.fromSources(m, authority.entries().stream().map(KarstTransferAuthority.Entry::source).toList());
        assertEquals(replay.committed(), held.committed());
        assertEquals(replay.offReach(), held.offReach());
        assertEquals(replay.budget().systems(), held.budget().systems());
        assertEquals(replay.budget().terminalResidualM3PerYear(), held.budget().terminalResidualM3PerYear());

        // This solver swallet is not committed. Give it a separate, payable transfer for the test.
        var network = CaveSolver.of(m).systems().stream().filter(n -> !n.swallets.isEmpty()).findFirst().orElseThrow();
        int sink = network.swallets.getFirst().cell();
        double amount = authority.ledger().baseFlowM3PerYear(sink) * .0001;
        var extra = new KarstTransfers.Source(1000, network.id, sink, m.drainage.downstream(sink), amount, amount);
        var custom = KarstSwallets.fromSources(m, List.of(extra));
        assertEquals(1, custom.count());
        assertTrue(custom.onReach(sink));
        assertEquals(amount, custom.budget().lostM3PerYear());
        assertFalse(held.onReach(sink));
        assertSame(held, m.karstSwallets());
    }
}
