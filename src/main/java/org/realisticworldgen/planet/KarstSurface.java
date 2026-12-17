package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/**
 * Committed karst-transfer paths and resurgence sites, retained for cave mouths and spring-pool geometry.
 * Surface river drying is retired: this class produces no dry mask and never removes surface water.
 * The receiver's node 8 identifies its spring pool. The surface river between sink and receiver stays wet.
 * Pure and deterministic from the committed swallets, drainage and reach network; lazy like {@link KarstSwallets}.
 */
public final class KarstSurface {
    /** The longest chain (reaches) from swallet to resurgence that is walked: the authority's own cell cap. */
    public static final int CHAIN_CAP = KarstRiverSections.CELL_CAP;

    /** One transfer path: the swallet, the cells of the chain (sink first) and its receiver. This does not dry the valley. */
    public record Valley(long transferId, int sinkCell, int station, List<Integer> cells, int receiverCell, double remainingRatio) {
        public Valley { cells = List.copyOf(cells); }
    }

    /** The node of the receiver's reach where the water returns (the head of the resurgence pool). */
    public static final int HEAD_NODE = 8;

    /** A resurgence: the reach whose node {@link #HEAD_NODE} is the head of the pool, and the swallet it returns the water of. */
    public record Resurgence(int cell, long transferId) {}

    private final List<Valley> valleys;
    private final List<Resurgence> resurgences;
    private final int unwalkable;

    public static KarstSurface of(PlanetModel model) {
        return model.deriveOnce(KarstSurface.class, () -> build(model, KarstSwallets.of(model)));
    }

    /** Builds from given swallets (tests pass their own set). */
    public static KarstSurface build(PlanetModel model, KarstSwallets swallets) {
        var rivers = model.rivers;
        List<Valley> valleys = new ArrayList<>();
        List<Resurgence> resurgences = new ArrayList<>();
        int unwalkable = 0;
        for (var s : swallets.committed()) {
            // the chain of reaches from the sink down to (not including) the receiver
            List<Integer> chain = new ArrayList<>();
            int cell = s.reachCell(), receiver = s.receiverCell();
            boolean ok = false;
            for (int i = 0; i < 2 * CHAIN_CAP && chain.size() <= CHAIN_CAP && cell >= 0; i++) {
                if (cell == receiver) { ok = !chain.isEmpty(); break; }
                if (rivers.contains(cell)) chain.add(cell); // a cell with no reach (a lake between two reaches) is passed without a mark: its water stays
                if (model.drainage.closed(cell)) break;
                cell = model.drainage.downstream(cell);
            }
            if (!ok || !rivers.contains(receiver)) { unwalkable++; continue; }
            valleys.add(new Valley(s.transferId(), s.reachCell(), s.station(), chain, receiver, s.remainingRatio()));
            if (resurgences.stream().noneMatch(r -> r.cell() == receiver)) resurgences.add(new Resurgence(receiver, s.transferId()));
        }
        return new KarstSurface(valleys, resurgences, unwalkable);
    }

    private KarstSurface(List<Valley> valleys, List<Resurgence> resurgences, int unwalkable) {
        this.valleys = List.copyOf(valleys);
        this.resurgences = List.copyOf(resurgences);
        this.unwalkable = unwalkable;
    }

    /** The transfer paths, in transfer-id order. */
    public List<Valley> valleys() { return valleys; }

    /** The resurgences (one per receiver cell), in transfer-id order. */
    public List<Resurgence> resurgences() { return resurgences; }

    /** Committed swallets whose chain to the receiver could not be walked on the reach network (not dried; expected zero). */
    public int unwalkable() { return unwalkable; }

    public boolean any() { return !valleys.isEmpty(); }

    /** A digest of transfer paths and resurgence sites. */
    public long hash() {
        long h = 0xCBF29CE484222325L;
        for(var v:valleys) {h=mix(h,v.transferId());h=mix(h,v.sinkCell());h=mix(h,v.station());for(int c:v.cells())h=mix(h,c);}
        for (var r : resurgences) { h = mix(h, r.cell()); h = mix(h, r.transferId()); }
        return h;
    }

    private static long mix(long h, long v) {
        h ^= v;
        h *= 0x100000001B3L;
        return h ^ (h >>> 29);
    }
}
