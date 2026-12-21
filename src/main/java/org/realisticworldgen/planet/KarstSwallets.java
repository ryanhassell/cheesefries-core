package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-11a: the swallets the karst authority COMMITTED, placed on the river network. Each committed transfer
 * ({@link KarstTransferAuthority}: a physically connected path, a river discharge, no later owner of the water path, and a ledger
 * that can pay for it) becomes one record on the reach whose coarse cell is the sink cell, at the station nearest the swallet. That
 * is the {@code swallet} input of the type law (2.2): {@code RiverTypeStations} sets it on the station, so KARST_SINK fires exactly
 * where the solver put a swallow hole and nowhere else.
 *
 * <p>Pure and deterministic: a function of the finished planet (the cave solver, the drainage, the reach geometry), all of which a
 * snapshot restores, so a fresh planet and a reloaded one hold equal records. Lazy for the reason {@link RiverTypes} is lazy: the
 * solver reads finished columns. Nothing here changes terrain, water or blocks; the dry valley below a swallet is RT-11b's.</p>
 */
public final class KarstSwallets {
    /** One committed swallet. {@code station} is the nearest of the 17 stations of the reach ({@code t = station / 16}). */
    public record Swallet(long transferId, int systemId, int sinkCell, int receiverCell, int reachCell, double t, int station,
                          double x, double z, double distance, double capturedM3PerYear, double preLossM3PerYear,
                          double remainingRatio) {}

    private final List<Swallet> swallets;
    private final KarstWaterBudget budget;
    private final int refusedOffReach;
    private final int[] cellsSorted;
    private final int[] stationMask;

    /** The committed swallets of a planet (built once, held beside it). */
    public static KarstSwallets of(PlanetModel model) {
        return model.deriveOnce(KarstSwallets.class, () -> build(model));
    }

    /** Builds the records afresh from the authority's accepted transfers (tests compare this to the held ones). */
    public static KarstSwallets build(PlanetModel model) {
        var authority = KarstTransferAuthority.of(model);
        // The authority's immutable ledger already accounts for the committed captures.
        // Rejected sources affect neither transfers() nor the flow arrays.
        return place(model, CaveSolver.of(model), authority.ledger());
    }

    /**
     * The records for a given set of transfer sources: the ledger is built over the planet's own drainage and natural runoff, the
     * ledger's transfers are placed on their reaches at the cave solver's swallets, and the budget is taken.
     * Tests can pass independent sources and install the result with {@link PlanetModel#derive} before the first read
     * to exercise placement, the type law and the budget on a planet that has committed swallets.
     */
    public static KarstSwallets fromSources(PlanetModel model, List<KarstTransfers.Source> sources) {
        return place(model, CaveSolver.of(model), KarstTransfers.build(model, sources));
    }

    private static KarstSwallets place(PlanetModel model, CaveSolver solver, KarstTransfers.Ledger ledger) {
        var rivers = model.rivers;
        var found = new ArrayList<Swallet>();
        var committedSources = new ArrayList<KarstTransfers.Source>();
        int off = 0;
        for (var transfer : ledger.transfers()) {
            var source = transfer.source();
            committedSources.add(source);
            CaveSolver.Swallet solved = null;
            for (var network : solver.systems()) if (network.id == source.systemId()) {
                for (var s : network.swallets) if (s.cell() == source.sinkCell()) solved = s;
            }
            int cell = source.sinkCell();
            if (solved == null || !rivers.contains(cell)) { off++; continue; }
            // the station nearest the swallet, on a fine parameter grid so the pick does not depend on the 1/16 spacing
            double bestT = 0, bestD = Double.MAX_VALUE;
            for (int i = 0; i <= 64; i++) {
                double t = i / 64.0;
                var p = rivers.point(cell, t);
                double[] at = model.grid.block(model.grid.face(cell), p.x(), p.z()); // the frame the solver placed the swallet in
                double d = Math.hypot(at[0] - solved.x(), at[1] - solved.z());
                if (d < bestD) { bestD = d; bestT = t; }
            }
            int station = (int) Math.round(bestT * 16);
            double eff = ledger.effectiveFlowM3PerYear(cell);
            double remaining = eff > 0 ? ledger.outgoingFlowM3PerYear(cell) / eff : 0;
            found.add(new Swallet(source.id(), source.systemId(), cell, source.receiverCell(), cell, bestT, station, solved.x(), solved.z(),
                    bestD, source.capturedM3PerYear(), source.preLossM3PerYear(), remaining));
        }
        found.sort(Comparator.comparingLong(Swallet::transferId));
        return new KarstSwallets(found, KarstWaterBudget.of(model, ledger, committedSources, solver), off);
    }

    private KarstSwallets(List<Swallet> swallets, KarstWaterBudget budget, int refusedOffReach) {
        this.swallets = List.copyOf(swallets);
        this.budget = budget;
        this.refusedOffReach = refusedOffReach;
        int[] cells = swallets.stream().mapToInt(Swallet::reachCell).distinct().sorted().toArray();
        int[] mask = new int[cells.length];
        for (var s : swallets) mask[Arrays.binarySearch(cells, s.reachCell())] |= 1 << s.station();
        cellsSorted = cells;
        stationMask = mask;
    }

    /** Every committed swallet, ordered by transfer id. */
    public List<Swallet> committed() { return swallets; }

    public int count() { return swallets.size(); }

    /** Accepted transfers whose sink cell holds no reach of the network (not placed; expected zero). */
    public int offReach() { return refusedOffReach; }

    /** The water budget of the committed transfers. */
    public KarstWaterBudget budget() { return budget; }

    /** Whether station {@code k} (0..16) of the reach at {@code cell} is a committed swallet's station. */
    public boolean at(int cell, int k) {
        int i = Arrays.binarySearch(cellsSorted, cell);
        return i >= 0 && (stationMask[i] >> k & 1) != 0;
    }

    /** Whether any committed swallet lies on the reach. */
    public boolean onReach(int cell) { return Arrays.binarySearch(cellsSorted, cell) >= 0; }

    /** A digest of the records: the reach, station and flows of each, for the deterministic and fresh-equals-reloaded tests. */
    public long hash() {
        long h = 0xCBF29CE484222325L;
        for (var s : swallets) {
            h = mix(h, s.transferId());
            h = mix(h, s.reachCell());
            h = mix(h, s.station());
            h = mix(h, Double.doubleToLongBits(s.capturedM3PerYear()));
            h = mix(h, Double.doubleToLongBits(s.remainingRatio()));
        }
        return h;
    }

    private static long mix(long h, long v) {
        h ^= v;
        h *= 0x100000001B3L;
        return h ^ (h >>> 29);
    }
}
