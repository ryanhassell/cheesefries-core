package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RoomStats;
import org.realisticworldgen.planet.riverform.ValleyFloorLaw.Stop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * VF-0 (RIVER-TYPES-V2 3.5): the room numbers that need the valley floor TABLES (VF-2a/2b): STOP by width class, FLOOR_LAND with
 * the unlowered flood-band room beside it, MERGE, CUT and ISOL. READ ONLY: it reads a finished {@link PlanetModel} built with
 * {@code RiverFormOptions.PRODUCTION_WITH_FLOORS}; nothing in generation calls it, so no terrain can move. The counting rules are
 * in the pure {@link RoomStats}.
 *
 * <p>What is measured and what is a stand-in (printed with the numbers):
 * <ul>
 * <li>STOP, MERGE and the floor AREA come from the stored tables for every reach; area is {@code (F - h) x station spacing} per
 *     side, summed (floors that overlap are counted once per reach, which is what MERGE measures).</li>
 * <li>PLANED / CUT need the planed profile of 3.3, which VF-3 realises later. Here the profile is taken as {@code P = held} (the
 *     levee, the fall to the backswamp and the deposit relief are a few metres either way and are ignored), and a column counts as
 *     lowered by {@code u(x) - held} only inside the allowance {@code eMax + 3} (a knoll above it stays, as in 3.3). The columns
 *     are REAL: the UNCARVED reader of the tables, sampled on every {@code k}-th reach, every second station, up to 24 columns
 *     out to F per side.</li>
 * <li>ISOL (cells of the floor not 8-connected to the channel through floor cells) needs the planed 2-D tile. Along the walk
 *     normal a floor is connected by construction; the 2-D flood is VF-3's, so it is printed as NOT MEASURED.</li>
 * </ul>
 */
public final class RoomCensus {
    private RoomCensus() {}

    private static final int SAMPLE_REACHES = 1500, COLUMNS = 24;
    private static final double LINK_BLOCKS = 1000, BUCKET = 64;

    public static String report(PlanetModel model, String preset) {
        ValleyFloors tables = model.valleyFloors;
        if (tables == null) throw new IllegalStateException("the model was built without valley floor tables (RiverFormOptions.PRODUCTION_WITH_FLOORS)");
        var in = model.valleyFloorInputs();
        RiverNetwork rivers = model.rivers;
        PlanetGrid grid = model.grid;
        Drainage dr = model.drainage;
        double cw = grid.config.cellWidth();
        int n = tables.reachCount(), stations = ValleyFloors.STATIONS;
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "%nVF-0 ROOM BLOCK (3.5), %s, floor tables of VF-2a/2b (reader %s), %d reaches%n", preset, ValleyFloors.READER, n));

        // ---- STOP by width class, floor area, the planet's land area -------------------------------------------------------
        long[][] stop = new long[3][Stop.values().length];
        double floorArea = 0;
        double[] classLen = new double[3];
        double[] spacingOf = new double[n];
        for (int s = 0; s < n; s++) {
            int c = tables.cell(s);
            double spacing = rivers.reachLength(c) / (stations - 1);
            spacingOf[s] = spacing;
            for (int k = 0; k < stations; k++) {
                double h = Math.max(.72 * FineErosion.CELL, rivers.channelWidth(c, k / 16., 0));
                int cls = RoomStats.widthClass(censusWidth(rivers.width(c, k / 16., 0)));
                classLen[cls] += spacing;
                for (int side = 0; side < 2; side++) {
                    stop[cls][tables.stop(s, k, side).ordinal()]++;
                    floorArea += Math.max(0, tables.f(s, k, side) - h) * spacing;
                }
            }
        }
        b.append("STOP WIDTH DEFINITION: the class W is the census W (the WIDTH line above, the candidate tests and rho): "
                + (RiverTypeStations.FULL_WIDTH ? "2 x width(from, t, 0), the full channel" : "width(from, t, 0), the stored half width (design literal)")
                + ". rho = (F+ + F-) / that W, so with the half width it is twice the rho the card's wetted (full) width gives: the room misses of ROOM_M and ROOM_S are larger than printed.\n");
        long all[] = new long[Stop.values().length];
        for (int cls = 0; cls < 3; cls++) {
            long tot = 0;
            for (long v : stop[cls]) tot += v;
            StringBuilder line = new StringBuilder();
            for (Stop st : Stop.values()) line.append(String.format(Locale.ROOT, " %s %.1f%%", st, tot == 0 ? 0 : 100. * stop[cls][st.ordinal()] / tot));
            b.append(String.format(Locale.ROOT, "STOP %s: %,d station-sides over %.0f blocks of river:%s   (CAP %.1f %%, bar at most %.0f %%)%n",
                    RoomStats.CLASS_NAMES[cls], tot, classLen[cls], line, 100 * RoomStats.capShare(stop[cls]), 100 * RoomStats.CAP_BAR));
            for (int i = 0; i < all.length; i++) all[i] += stop[cls][i];
        }
        StringBuilder allLine = new StringBuilder();
        long allTot = 0;
        for (long v : all) allTot += v;
        for (Stop st : Stop.values()) allLine.append(String.format(Locale.ROOT, " %s %.1f%%", st, allTot == 0 ? 0 : 100. * all[st.ordinal()] / allTot));
        b.append(String.format(Locale.ROOT, "STOP ALL: %,d station-sides:%s   CAP_SHARE %.4f (%s)%n", allTot, allLine, RoomStats.capShare(all),
                RoomStats.capShare(all) <= RoomStats.CAP_BAR ? "within the 5 % bar" : "ABOVE the 5 % bar: the gate is VOID"));

        double landArea = 0;
        float[] height = in.height();
        for (int cell = 0; cell < grid.count; cell++) if (height[cell] >= grid.config.seaLevel()) landArea += cw * cw;
        b.append(String.format(Locale.ROOT, "FLOOR_AREA %.3e blocks^2 inside the floors (sum over reaches of (F-h) x spacing, both sides), land %.3e blocks^2: floors are %.2f %% of land%n",
                floorArea, landArea, 100 * floorArea / landArea));

        // ---- MERGE: floors of reaches that touch without a confluence within 1 km ---------------------------------------
        Map<Long, List<int[]>> hash = new HashMap<>(); // bucket -> {slot, station}
        for (int s = 0; s < n; s++) for (int k = 0; k < stations; k += 2) {
            var p = rivers.point(tables.cell(s), k / 16.);
            var xz = grid.block(grid.face(tables.cell(s)), p.x(), p.z());
            hash.computeIfAbsent(key(grid.face(tables.cell(s)), (int) Math.floor(xz[0] / BUCKET), (int) Math.floor(xz[1] / BUCKET)), q -> new ArrayList<>()).add(new int[] {s, k});
        }
        int[][] chain = new int[n][];
        double[] mergeArea = new double[1], neighbourArea = new double[1], lakeArea = new double[1];
        int[] pairs = new int[1];
        IntStream.range(0, n).parallel().forEach(s -> chain[s] = downChain(dr, rivers, tables.cell(s)));
        for (int s = 0; s < n; s++) {
            int c = tables.cell(s), face = grid.face(c);
            for (int k = 0; k < stations; k += 2) {
                for (int side = 0; side < 2; side++) {
                    if (tables.stop(s, k, side) != Stop.NEIGHBOUR) continue;
                    double h = Math.max(.72 * FineErosion.CELL, rivers.channelWidth(c, k / 16., 0));
                    double reach = tables.f(s, k, side) + 8;
                    double area = Math.max(0, tables.f(s, k, side) - h) * spacingOf[s] * 2; // every second station stands for two
                    neighbourArea[0] += area;
                    var p = rivers.point(c, k / 16.);
                    var xz = grid.block(face, p.x(), p.z());
                    double best = Double.MAX_VALUE;
                    int other = -1;
                    int radius = searchBuckets(reach);
                    for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++) {
                        var list = hash.get(key(face, (int) Math.floor(xz[0] / BUCKET) + dx, (int) Math.floor(xz[1] / BUCKET) + dz));
                        if (list == null) continue;
                        for (int[] q : list) {
                            if (q[0] == s) continue;
                            var p2 = rivers.point(tables.cell(q[0]), q[1] / 16.);
                            var xz2 = grid.block(face, p2.x(), p2.z());
                            double d = Math.hypot(xz[0] - xz2[0], xz[1] - xz2[1]);
                            if (d < best) {best = d; other = q[0];}
                        }
                    }
                    if (other < 0 || best > reach + 2 * BUCKET) {lakeArea[0] += area; continue;}
                    if (!RoomStats.linked(s, other, chain[s], chain[other])) {
                        mergeArea[0] += area;
                        pairs[0]++;
                    }
                }
            }
        }
        b.append(String.format(Locale.ROOT, "MERGE %.3f %% of floor area (%.3e blocks^2, %d station-sides) touches another reach's floor with no confluence within 1 km (bar at most %.0f %%); "
                        + "NEIGHBOUR stops are %.1f %% of floor area, of which %.1f %% found no river within reach (a lake or a seam, not counted); same-face neighbours only, every second station%n",
                100 * mergeArea[0] / floorArea, mergeArea[0], pairs[0], 100 * RoomStats.MERGE_BAR, 100 * neighbourArea[0] / floorArea,
                neighbourArea[0] == 0 ? 0 : 100 * lakeArea[0] / neighbourArea[0]));

        // ---- planed share and CUT from REAL columns -------------------------------------------------------------------------
        var lowering = new RoomStats.Lowering();
        double flood = 0, floodArea = 0;
        int stride = Math.max(1, n / SAMPLE_REACHES), sampled = 0;
        for (int s = 0; s < n; s += stride) {
            sampled++;
            int c = tables.cell(s), face = grid.face(c);
            double tx = 1, tz = 0;
            for (int k = 0; k < stations; k += 2) {
                double t = k / (double) (stations - 1);
                double h = Math.max(.72 * FineErosion.CELL, rivers.channelWidth(c, t, 0));
                var at = grid.block(face, rivers.point(c, t).x(), rivers.point(c, t).z());
                var a = grid.block(face, rivers.point(c, Math.max(0, t - .5 / (stations - 1))).x(), rivers.point(c, Math.max(0, t - .5 / (stations - 1))).z());
                var e = grid.block(face, rivers.point(c, Math.min(1, t + .5 / (stations - 1))).x(), rivers.point(c, Math.min(1, t + .5 / (stations - 1))).z());
                double dx = e[0] - a[0], dz = e[1] - a[1], len = Math.hypot(dx, dz);
                if (len > 1e-9) {tx = dx / len; tz = dz / len;}
                double held = rivers.grade(c, t) + 1;
                for (int side = 0; side < 2; side++) {
                    double nx = side == 0 ? -tz : tz, nz = side == 0 ? tx : -tx;
                    var sec = ValleyFloors.section(in, c, at[0], at[1], nx, nz);
                    double f = tables.f(s, k, side), allow = tables.eMax(s, k, side) + 3;
                    if (f <= h + 1e-6) continue;
                    double step = (f - h) / COLUMNS;
                    for (int q = 0; q < COLUMNS; q++) {
                        double x = h + (q + .5) * step;
                        double u = sec.ground(x) - held;
                        double lowered = u > 0 && u <= allow ? u : 0;
                        double area = step * spacingOf[s] * 2;
                        lowering.add(lowered, area);
                        if (lowered <= RoomStats.PLANED_MIN) floodArea += area;
                    }
                }
            }
        }
        double planed = lowering.shareOver(RoomStats.PLANED_MIN);
        b.append(String.format(Locale.ROOT, "FLOOR_LAND planed (lowered more than 1 m, profile P = held) %.2f %% of land = %.1f %% of floor area x floors %.2f %% of land (bar at most %d %% SMALL, %d %% MEDIUM and LARGE); "
                        + "flood-band room NOT lowered (printed beside, not counted) %.2f %% of land; %d reaches sampled of %d, %,d columns%n",
                100 * planed * floorArea / landArea, 100 * planed, 100 * floorArea / landArea, (int) (100 * RoomStats.FLOOR_LAND_BAR_SMALL),
                (int) (100 * RoomStats.FLOOR_LAND_BAR_BIG), 100 * (1 - planed) * floorArea / landArea, sampled, n, lowering.samples()));
        b.append(String.format(Locale.ROOT, "CUT (planned lowering, same columns): among planed columns p50 %.1f m, p95 %.1f m (bar p95 at most %.0f m); %.1f %% of floor columns lowered more than %.0f m (bar at most %.0f %%)%n",
                lowering.quantileAmong(RoomStats.PLANED_MIN, .5), lowering.quantileAmong(RoomStats.PLANED_MIN, .95), RoomStats.CUT_P95_BAR,
                100 * lowering.shareOver(RoomStats.CUT_DEEP), RoomStats.CUT_DEEP, 100 * RoomStats.CUT_SHARE_BAR));
        b.append("ISOL NOT MEASURED: the 2-D flood (floor cells 8-connected to the channel through floor cells, bar at most 2 %) needs the planed tile of VF-3 (RRF item 6); "
                + "along each walk normal the floor is connected by construction.\n");
        b.append("M_fp', M_fp'[guard off SURROGATE]: printed by BendSweepProbe (-Drwg.terrain=vf -Drwg.floorFit=true [-Drwg.curvatureGuard=off]), see docs/river-types/vf0-probe-*.txt; "
                + "the guard-off run only lifts the deviation cap by 3 B, it does not switch the curvature guard off, so M_fp'[guard off] of the card is NOT exactly measured; "
                + "the GO / NO-GO reading is RoomStats.verdict over ROOM_M, M_fp' and CAP_SHARE.\n");
        return b.toString();
    }

    /** The W of the census: the stored half width, or twice it when {@code -Drwg.census.fullWidth=true} (as {@link RiverTypeStations}). */
    static double censusWidth(double halfWidth) {
        return RiverTypeStations.FULL_WIDTH ? 2 * halfWidth : halfWidth;
    }

    /**
     * Buckets to search each way for a neighbour that is accepted out to {@code reach + 2 BUCKET}: {@code ceil((reach + 2 BUCKET) / BUCKET)}
     * (a fixed 3 x 3 missed every neighbour of a floor wider than one bucket, which counted a wide NEIGHBOUR side as "no river").
     */
    static int searchBuckets(double reach) {
        return (int) Math.ceil((reach + 2 * BUCKET) / BUCKET);
    }

    private static long key(int face, int bx, int bz) {
        return ((long) face << 56) ^ ((long) (bx & 0xFFFFFFF) << 28) ^ (bz & 0xFFFFFFF);
    }

    /** The cells reached within {@link #LINK_BLOCKS} of river downstream of {@code cell}, including it. */
    private static int[] downChain(Drainage dr, RiverNetwork rivers, int cell) {
        int[] out = new int[16];
        int m = 0;
        double run = 0;
        int c = cell;
        while (c >= 0 && m < out.length) {
            out[m++] = c;
            if (!rivers.contains(c)) break;
            run += rivers.reachLength(c);
            if (run > LINK_BLOCKS) break;
            c = dr.downstream(c);
        }
        return java.util.Arrays.copyOf(out, m);
    }
}
