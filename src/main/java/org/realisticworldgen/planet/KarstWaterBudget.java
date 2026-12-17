package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * RIVER-TYPES-V2 RT-11a: the water budget of the committed swallets. The discharge a swallet takes out of its river must come back
 * at the resurgence of the same cave system, less a stated loss, and the surface field must lose and gain the same amount of water.
 *
 * <p>The ledger ({@link KarstTransfers}) credits the whole capture to the receiver cell, so the loss it states is zero
 * ({@link #STATED_LOSS_FRACTION}); the budget does not trust that by construction. It re-derives, from the ledger's own per-cell
 * arrays and the drainage topology, what each receiver was credited directly (its gain minus what upstream receivers passed down
 * to it), and sets that against what the system's accepted swallets captured. Three closures are checked, each within
 * {@link #TOLERANCE} of the water involved:</p>
 * <ul>
 *   <li>per cave system, {@code lost = returned + stated loss};</li>
 *   <li>per cave system, the returned water does not exceed what the cave carries to its outlet
 *       ({@link CaveSolver.Network#outletFlowM3PerYear}, which is the groundwater recharge plus every retained capture);</li>
 *   <li>over the whole surface field, the flow that leaves at the terminal cells (the sea, a closed basin) equals the natural flow
 *       that would have left there: transfers move water between basins and never make or destroy any.</li>
 * </ul>
 * Swallets the authority refused keep their water in the surface river: they are neither lost nor returned and are only reported
 * ({@link SystemBudget#refusedCaptureM3PerYear}).
 */
public final class KarstWaterBudget {
    /** The share of a capture the ledger does not hand back at the resurgence. Zero: the ledger credits the whole capture. */
    public static final double STATED_LOSS_FRACTION = 0;
    /** Relative closure bar of the card (1e-3 of the water involved). */
    public static final double TOLERANCE = 1e-3;

    /** One cave system. Flows are m3 a year. */
    public record SystemBudget(int systemId, int swallets, double lostM3PerYear, double returnedM3PerYear, double statedLossM3PerYear,
                               double outletM3PerYear, double refusedCaptureM3PerYear) {
        /** {@code lost - returned - stated loss}, which closes at zero. */
        public double residualM3PerYear() { return lostM3PerYear - returnedM3PerYear - statedLossM3PerYear; }

        public boolean closes() {
            return Math.abs(residualM3PerYear()) <= TOLERANCE * Math.max(lostM3PerYear, 1e-9)
                    && returnedM3PerYear <= outletM3PerYear * (1 + TOLERANCE) + 1e-9;
        }
    }

    private final List<SystemBudget> systems;
    private final double lost, returned, statedLoss, terminalResidual;

    private KarstWaterBudget(List<SystemBudget> systems, double terminalResidual) {
        this.systems = List.copyOf(systems);
        double l = 0, r = 0, s = 0;
        for (var b : systems) { l += b.lostM3PerYear(); r += b.returnedM3PerYear(); s += b.statedLossM3PerYear(); }
        lost = l; returned = r; statedLoss = s;
        this.terminalResidual = terminalResidual;
    }

    /** The budget of a planet's committed transfers: {@code sources} are the transfers the ledger was built from (the authority's
     *  accepted ones), {@code solver} supplies each cave system's outlet flow and the captures of the swallets that were not committed. */
    public static KarstWaterBudget of(PlanetModel model, KarstTransfers.Ledger ledger, List<KarstTransfers.Source> sources, CaveSolver solver) {
        Map<Integer, Double> outlets = new HashMap<>();
        for (var network : solver.systems()) outlets.put(network.id, network.outletFlowM3PerYear());
        Map<Integer, Double> refused = new HashMap<>();
        var committed = new java.util.HashSet<Long>();
        for (var source : sources) committed.add(source.id());
        for (var network : solver.systems()) for (var s : network.swallets) {
            long id = ((long) network.id << 32) ^ (s.cell() & 0xffffffffL);
            if (!committed.contains(id) && s.capturedFlowM3PerYear() > 0) refused.merge(network.id, s.capturedFlowM3PerYear(), Double::sum);
        }
        return of(new PlanetModelTopology(model), ledger, sources, outlets, refused);
    }

    /** The topology a budget needs: the drainage graph of the ledger. */
    private record PlanetModelTopology(PlanetModel model) implements KarstTransfers.Topology {
        public int count() { return model.grid.count; }
        public int downstream(int cell) { return model.drainage.downstream(cell); }
        public int basin(int cell) { return model.drainage.basin(cell); }
        public boolean closed(int cell) { return model.drainage.closed(cell); }
    }

    /** The budget of a ledger over any topology (synthetic ones included). {@code sources} are the transfers the ledger was asked to
     *  carry; a source the ledger rejected, or that it never saw, shows up as water lost and not returned. */
    public static KarstWaterBudget of(KarstTransfers.Topology topology, KarstTransfers.Ledger ledger, List<KarstTransfers.Source> sources,
                                      Map<Integer, Double> outletBySystem, Map<Integer, Double> refusedBySystem) {
        int n = topology.count();
        if (ledger.cellCount() != n) throw new IllegalArgumentException("ledger and topology disagree on the cell count");
        // what each receiver was credited directly: its gain minus the gain passed down to it by receivers upstream of it
        double[] passedDown = new double[n];
        for (int cell = 0; cell < n; cell++) {
            int down = topology.downstream(cell);
            if (down >= 0 && !topology.closed(cell)) passedDown[down] += ledger.gainedFlowM3PerYear(cell);
        }
        Map<Integer, Double> expectedAtReceiver = new HashMap<>();
        for (var s : sources) expectedAtReceiver.merge(s.receiverCell(), s.capturedM3PerYear(), Double::sum);
        Map<Integer, double[]> perSystem = new TreeMap<>(); // {swallets, lost, returned}
        for (var s : sources) {
            double expected = expectedAtReceiver.get(s.receiverCell());
            double direct = Math.max(0, ledger.gainedFlowM3PerYear(s.receiverCell()) - passedDown[s.receiverCell()]);
            // a receiver shared by several systems hands each the share of its direct credit that it captured
            double share = expected > 0 ? s.capturedM3PerYear() / expected : 0;
            double[] row = perSystem.computeIfAbsent(s.systemId(), k -> new double[3]);
            row[0]++;
            row[1] += s.capturedM3PerYear();
            row[2] += direct * share;
        }
        var out = new ArrayList<SystemBudget>();
        for (var e : perSystem.entrySet()) {
            int id = e.getKey();
            double[] row = e.getValue();
            out.add(new SystemBudget(id, (int) row[0], row[1], row[2], STATED_LOSS_FRACTION * row[1],
                    outletBySystem.getOrDefault(id, 0.0), refusedBySystem.getOrDefault(id, 0.0)));
        }
        out.sort(Comparator.comparingInt(SystemBudget::systemId));
        // the surface field: what leaves at the terminals (outgoing, after a swallet at the terminal itself) against the natural flow
        double terminal = 0;
        for (int cell = 0; cell < n; cell++) {
            int down = topology.downstream(cell);
            if (down >= 0 && !topology.closed(cell)) continue;
            terminal += ledger.outgoingFlowM3PerYear(cell) - ledger.baseFlowM3PerYear(cell);
        }
        return new KarstWaterBudget(out, terminal);
    }

    public List<SystemBudget> systems() { return systems; }
    public double lostM3PerYear() { return lost; }
    public double returnedM3PerYear() { return returned; }
    public double statedLossM3PerYear() { return statedLoss; }
    /** The terminal flow the transfers added to the natural flow; closes at zero. */
    public double terminalResidualM3PerYear() { return terminalResidual; }

    public boolean surfaceCloses() { return Math.abs(terminalResidual) <= TOLERANCE * Math.max(lost, 1e-9); }

    /** True when every system and the surface field close. */
    public boolean closes() {
        if (!surfaceCloses()) return false;
        for (var b : systems) if (!b.closes()) return false;
        return true;
    }

    /** The first system that does not close, for a failure message; empty when all close. */
    public String firstOpen() {
        for (var b : systems) if (!b.closes()) return "system " + b.systemId() + " lost " + b.lostM3PerYear() + " returned " + b.returnedM3PerYear()
                + " stated " + b.statedLossM3PerYear() + " outlet " + b.outletM3PerYear();
        return surfaceCloses() ? "" : "surface terminal residual " + terminalResidual + " of " + lost;
    }
}
