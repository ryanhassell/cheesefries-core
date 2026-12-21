package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.HydraulicLaw;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverPlanform;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.RiverTypeCensus;
import org.realisticworldgen.planet.riverform.RiverTypeLaw;
import org.realisticworldgen.planet.riverform.RiverTypeRuns;
import org.realisticworldgen.planet.riverform.RoomStats;
import org.realisticworldgen.planet.riverform.ValleyFloorLaw;
import org.realisticworldgen.planet.riverform.StemParams;
import org.realisticworldgen.planet.riverform.StationMath;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RT-1: reads the stations of every river stem of a finished {@link PlanetModel}, builds the {@link RiverTypeLaw.Inputs} of each
 * station from the model's own read-only accessors, classifies them (RT-0: the rules, then the run pass) and feeds the pure
 * {@link RiverTypeCensus}. The full station walk also supplies {@link RiverTypes}. The braid plan uses the walk
 * without heat fields to avoid reading columns during their own construction.
 *
 * <p>Width: the design (2.2) takes {@code W_k} from {@code width(from, t, 0)}, which is the stored HALF width of the channel (the
 * same number {@code FineErosion} calls "the half-width of a reach's own channel"; {@code RiverPlanform} hands the meander law
 * twice of it). The default here is the design's literal reading ({@code W = width}); {@code -Drwg.census.fullWidth=true} uses
 * {@code 2 width} everywhere ({@code W}, {@code rho}) and the report says which one it ran.
 */
public final class RiverTypeStations {
    private RiverTypeStations() {}

    static final boolean FULL_WIDTH = Boolean.getBoolean("rwg.census.fullWidth");
    private static final int SALT_AN = 0x0A7;

    /** The finished census: the pure aggregator and the text. */
    public record Result(RiverTypeCensus census, String text) {}

    /**
     * RT-4: one stem's stations as the classifier reads them, handed to a {@link StemSink} as each stem is built. {@code cells[j]} is
     * the coarse cell of reach {@code j} of the stem; station {@code p} is node {@code k} of reach {@code j} with
     * {@code p = k} for the first reach and {@code p = 16 j + k} (k 1..16) after it, so the shared node counts once.
     */
    @FunctionalInterface
    interface StemSink {
        void accept(int stem, int[] cells, double[] arc, RiverTypeLaw.Inputs[] stations);
    }

    /** RT-23: the ice accumulation (at MAXIMUM_COOLING) at or over which a reach counts as lying in a glacial trough: twice {@link Glaciation#ICE_BAR}, so only
     *  strongly glaciated ground counts (at the bar itself MEDIUM 847 typed 3.4 % of its stations UNDERFIT against the design's 0.5-1.5 %). ESTIMATE. */
    static final double TROUGH_ACCUMULATION = 2 * Glaciation.ICE_BAR;

    /** The aridity of a reach from its moisture (2.2): 0 at moisture .38 and above, 1 at .12 and below. */
    static double aridOf(double moisture) {
        return Noise.smooth(Noise.clamp((.38 - moisture) / .26, 0, 1));
    }

    /** The stations of every stem of a finished model, for {@link RiverTypes}: nothing census-only is computed. */
    static void walk(PlanetModel model, StemSink sink) {
        run(model, null, RiverPlanform.buildStations(model), sink, true);
    }

    static void walk(PlanetModel model, RiverPlanform rp, StemSink sink) {
        run(model, null, rp.stations(), sink, true);
    }

    /** RT-19: the walk WITHOUT the heat and geyser fields. Those are built from finished columns, and the sampler (which reads the
     *  braid plan) is what builds columns, so a plan that read them would wait on itself. Every other input is the same. */
    static void walkWithoutHeat(PlanetModel model, StemSink sink) {
        run(model, null, RiverPlanform.buildStations(model), sink, false);
    }

    static void walkWithoutHeat(PlanetModel model, RiverPlanform rp, StemSink sink) {
        run(model, null, rp.stations(), sink, false);
    }

    /** WP1-E: the peat input is on. A package-private switch so a test can flip it and see wave 0's count come back. */
    static boolean PEAT_INPUT = true;

    /** Shortlist the three site sets once per full walk. Preserve list order,
     * world-block coordinates and the original face and radial tests, even on a torus.
     * Generated radii are below 256 blocks including the geyser margin, so each site
     * touches at most two 512-block strips. Nothing is retained on the model. */
    static final class StationFields {
        private static final double GEYSER_MARGIN = 96;
        private final java.util.Map<Integer, Band> bands = new java.util.HashMap<>();

        static final class Band {
            private final List<GeyserBasins.Field> geysers = new ArrayList<>();
            private final List<PeatBogs.Bog> bogs = new ArrayList<>();

            private final List<SulfurFlats.Field> sulfur = new ArrayList<>();

            double heat(int face, double x, double z) {
                double heat = 0;
                for (var f : sulfur) if (f.face() == face && Math.hypot(x - f.x(), z - f.z()) <= f.radius())
                    heat = Math.max(heat, f.heat());
                return heat;
            }

            boolean basin(int face, double x, double z) {
                for (var f : geysers) if (f.face() == face
                        && Math.hypot(x - f.x(), z - f.z()) - f.radius() <= GEYSER_MARGIN) return true;
                return false;
            }

            boolean peat(int face, double x, double z) {
                for (var b : bogs) if (b.face() == face
                        && Math.hypot(x - b.x(), z - b.z()) <= b.radius()) return true;
                return false;
            }
        }

        private static int strip(double x) { return (int) Math.floor(x / 512); }

        StationFields(List<GeyserBasins.Field> geysers, List<PeatBogs.Bog> bogs) {
            this(geysers, bogs, List.of());
        }

        StationFields(List<GeyserBasins.Field> geysers, List<PeatBogs.Bog> bogs, List<SulfurFlats.Field> sulfur) {
            // Pad the shortlist by a block so rounding at a strip edge cannot discard a hit.
            for (var f : sulfur) {
                double r = f.radius() + 1;
                for (int i = strip(f.x() - r); i <= strip(f.x() + r); i++)
                    bands.computeIfAbsent(i, k -> new Band()).sulfur.add(f);
            }
            for (var f : geysers) {
                double r = f.radius() + GEYSER_MARGIN + 1;
                for (int i = strip(f.x() - r); i <= strip(f.x() + r); i++)
                    bands.computeIfAbsent(i, k -> new Band()).geysers.add(f);
            }
            for (var b : bogs) {
                double r = b.radius() + 1;
                for (int i = strip(b.x() - r); i <= strip(b.x() + r); i++)
                    bands.computeIfAbsent(i, k -> new Band()).bogs.add(b);
            }
        }

        Band at(double x) { return bands.get(strip(x)); }
    }

    record LakeVisit(double arc, int id) {}

    /** Each stem's stations and reach midpoints are in downstream order. Count distinct
     * lakes within 1500 m either way, including both endpoints. Keep the subtraction
     * on arc distances so rounding at the boundary matches the full scan. */
    static int[] lakeCounts(double[] arc, List<LakeVisit> visits, int[] active) {
        if (visits.isEmpty()) return null;
        int[] counts = new int[arc.length];
        int first = 0, end = 0, distinct = 0;
        for (int i = 0; i < arc.length; i++) {
            while (end < visits.size() && visits.get(end).arc - arc[i] <= 1500) {
                int lake = visits.get(end++).id;
                if (++active[lake] == 1) distinct++;
            }
            while (first < end && arc[i] - visits.get(first).arc > 1500) {
                int lake = visits.get(first++).id;
                if (--active[lake] == 0) distinct--;
            }
            counts[i] = distinct;
        }
        // Only the last window can still have entries. The scratch belongs to this walk.
        while (first < end) active[visits.get(first++).id] = 0;
        return counts;
    }

    public static Result run(PlanetModel model, String preset) {
        return run(model, preset, RiverPlanform.buildStations(model), null, true);
    }

    /** {@code sink != null} is the RT-4 walk (no census, no report: returns null); {@code sink == null} is the census. */
    private static Result run(PlanetModel model, String preset, RiverPlanform.Stations rp, StemSink sink, boolean heatFields) {
        final boolean forCensus = sink == null;
        RiverNetwork rivers = model.rivers;
        Drainage dr = model.drainage;
        PlanetGrid grid = model.grid;
        double cw = grid.config.cellWidth();
        long seed = model.seed;
        // VF-0: when the model carries the valley floor tables, rho is the FLOOR's room (F+ + F-) / W and the stop reasons feed the
        // ROOM rules (the "with room" column of the VARIETY block); otherwise it is the coarse belt of RT-1, unchanged.
        final ValleyFloors floors = model.valleyFloors;
        int n = rp.reachCount();
        double bar = HydraulicLaw.bar(grid.config.riverDensity());

        // ---- springUp: propagated down the network once (2.2) ------------------------------------------------------------
        int[] down = new int[n];
        double[] len = new double[n];
        boolean[] head = new boolean[n], hasFeeder = new boolean[n];
        Integer[] order = new Integer[n];
        for (int r = 0; r < n; r++) {
            int c = rp.cell(r), to = dr.downstream(c);
            down[r] = to >= 0 && rp.has(to) ? rp.index(to) : -1;
            len[r] = rp.reachLength(c);
            order[r] = r;
        }
        for (int r = 0; r < n; r++) if (down[r] >= 0) hasFeeder[down[r]] = true;
        for (int r = 0; r < n; r++) head[r] = !hasFeeder[r] && rivers.source(rp.cell(r)) == RiverNetwork.Source.SPRING;
        Arrays.sort(order, (a, b) -> Integer.compare(dr.distanceToOutlet(rp.cell(b)), dr.distanceToOutlet(rp.cell(a))));
        int[] upstreamFirst = new int[n];
        for (int i = 0; i < n; i++) upstreamFirst[i] = order[i];
        double[] springStart = StationMath.springUpStart(down, len, head, upstreamFirst);

        int springHeads = 0;
        for (boolean h : head) if (h) springHeads++;

        // ---- heat and geyser fields (same face as the station) ------------------------------------------------------------
        java.util.List<SulfurFlats.Field> sulfur = heatFields ? model.sulfurFlats().fields() : java.util.List.of();
        java.util.List<GeyserBasins.Field> geyser = heatFields ? model.geyserBasins().fields() : java.util.List.of();
        // RT-11a: the committed swallets (the swallet input of 2.2). Like the heat fields they are read only by the full walk: building them
        // samples river columns, which build the RT-19 braid plan, whose walk (walkWithoutHeat) would then wait on the swallets it is
        // inside the construction of. The braid plan therefore plans without the swallet input (a swallet station can be planned braided).
        final KarstSwallets karst = heatFields ? model.karstSwallets() : null;
        // WP1-E: the peat input (blackwater). Like the heat fields and the swallets, read only by the full walk: the bogs are built from
        // finished columns, which the braid plan (walkWithoutHeat) is inside the construction of. The stand-in is the one wave 0
        // measured: the station stands inside a bog's radius on the same face.
        java.util.List<PeatBogs.Bog> peatBogs = heatFields && PEAT_INPUT ? model.peatBogs().bogs() : java.util.List.of();
        StationFields sites = geyser.isEmpty() && peatBogs.isEmpty() && sulfur.isEmpty()
                ? null : new StationFields(geyser, peatBogs, sulfur);
        Set<Integer> deltaMouths = new HashSet<>();
        // Deltas also records drowned mouths to route their channels through the coast.
        // A starved mouth builds no plain. Keep the slope and supply tests in RiverTypeLaw.
        for (var d : model.deltas.deltas()) if (!d.starved()) deltaMouths.add(d.mouth());

        // ---- the stems -----------------------------------------------------------------------------------------------------
        RiverTypeCensus census = forCensus ? new RiverTypeCensus(preset, grid.config.side()).seed(seed) : null;
        List<Double> gap = new ArrayList<>(), deposit = new ArrayList<>(), depositBeside = new ArrayList<>();
        int gapStride = Math.max(1, n / 20000);
        long stationsTotal = 0, tufaSites = 0;
        // One builder per walk, never shared with another model or a nested walk.
        // build() snapshots the primitives in a fresh immutable Inputs for each station.
        var input = RiverTypeLaw.Inputs.builder().bar(bar).shiftRR(RiverPlanform.ANCHOR_SHIFT_LOG10);
        int[] activeLakes = new int[model.lakes.lakes().size()];
        for (int s = 0; s < rp.stemCount(); s++) {
            int[] cells = rp.reachCells(s);
            int m = cells.length;
            int total = 17 + 16 * (m - 1);
            int[] cellOf = new int[total], kOf = new int[total], posOf = new int[total];
            double[] t = new double[total], arc = new double[total], water = new double[total];
            int p = 0;
            for (int j = 0; j < m; j++) {
                int c = cells[j];
                for (int k = j == 0 ? 0 : 1; k <= 16; k++) {
                    cellOf[p] = c;
                    posOf[p] = j;
                    kOf[p] = k;
                    t[p] = k / 16.0;
                    arc[p] = rp.stationOf(c) + t[p] * rp.reachLength(c);
                    water[p] = rivers.grade(c, t[p]);
                    p++;
                }
            }
            // falls and lakes of the stem, as arc positions
            List<double[]> falls = new ArrayList<>(); // {arc, glacial 0/1, hanging 0/1}
            List<LakeVisit> lakeAt = new ArrayList<>();
            for (int j = 0; j < m; j++) {
                int c = cells[j];
                var fall = rivers.waterfall(c);
                double base = rp.stationOf(c), l = rp.reachLength(c);
                if (fall != null) {
                    falls.add(new double[] {base + fall.parameter() * l, fall.cause() == RiverNetwork.Cause.GLACIAL ? 1 : 0,
                            fall.cause() == RiverNetwork.Cause.HANGING_VALLEY ? 1 : 0, j});
                }
                int lake = model.lakes.lake(c);
                if (lake >= 0) lakeAt.add(new LakeVisit(base + .5 * l, lake));
            }
            boolean marine = rp.stem(s).endKind() == StemParams.EndKind.MARINE;
            RiverTypeLaw.Inputs[] st = new RiverTypeLaw.Inputs[total];
            // Terrain walks every stem to build the braid plan. Only the census retains
            // a second classification, station lengths and report columns.
            RiverTypeLaw.Inputs[] stNo = forCensus ? new RiverTypeLaw.Inputs[total] : null;
            double[] W = forCensus ? new double[total] : null;
            double[] bx = forCensus ? new double[total] : null, bz = forCensus ? new double[total] : null;
            int[] flags = forCensus ? new int[total] : null, reachIdx = forCensus ? new int[total] : null;
            double hardSum = 0, aridSum = 0, lenSum = 0;
            double[] ownLen = forCensus ? RiverTypeRuns.stationLengths(arc) : null;
            int[] nearbyLakes = lakeCounts(arc, lakeAt, activeLakes);
            double arid = 0;
            int slot = -1;
            boolean volcanic = false;
            for (int i = 0; i < total; i++) {
                int c = cellOf[i];
                double tt = t[i];
                int j = rp.index(c);
                // Stations of a reach are consecutive. Refresh every reach-wide input together,
                // including the first station of each stem and the first after a shared node.
                if (i == 0 || c != cellOf[i - 1]) {
                    slot = floors == null ? -1 : floors.slotOf(c);
                    volcanic = model.volcanoes != null && model.volcanoes.reaches(c);
                    double moisture = rivers.moisture(c), temperature = model.temperature(c);
                    arid = aridOf(moisture);
                    var prov = model.geology.province(c);
                    double carb = Math.max(prov == Geology.Province.CARBONATE ? 1 : 0, model.geology.dolomitisation(c));
                    boolean trough = Glaciation.accumulation(temperature, moisture, Glaciation.MAXIMUM_COOLING) >= TROUGH_ACCUMULATION;
                    input.D(rivers.depthLimit(c)).phi(model.saturation(c)).coarse(rivers.grain(c)).hard(rivers.hardness(c)).carb(carb)
                            .relief(rivers.relief(c)).moisture(moisture).temperature(temperature).arid(arid)
                            .braid(rivers.braid(c)).anast(rivers.anastomosis(c)).label(rp.label(c))
                            .unitReach(RiverMath.unit(seed, c, 0, 0x6D3E)).unitAn(RiverMath.unit(seed, c, 7, SALT_AN))
                            .u(RiverMath.unit(seed, c, 11, 0x7E1)).u2(RiverMath.unit(seed, c, 12, 0x7E2))
                            .frozen(Freezing.freezesMovingWater(temperature)).trough(trough).hasTread(slot >= 0 && floors.tread(slot) > 0);
                }
                double halfWidth = rivers.width(c, tt, 0);
                double Wi = FULL_WIDTH ? 2 * halfWidth : halfWidth;
                double rho;
                ValleyFloorLaw.Stop stopL = null, stopR = null;
                if (slot >= 0) {
                    rho = floors.rho(slot, kOf[i], Wi);
                    if (forCensus) {
                        stopL = floors.stop(slot, kOf[i], ValleyFloors.LEFT);
                        stopR = floors.stop(slot, kOf[i], ValleyFloors.RIGHT);
                    }
                } else {
                    double belt = FineErosion.belt(rivers, c, tt);
                    rho = FULL_WIDTH ? 2 * belt / Math.max(.5, 2 * halfWidth) : RiverTypeLaw.rhoFromBelt(belt, halfWidth);
                }
                double spacing = i == 0 ? arc[1] - arc[0] : i == total - 1 ? arc[i] - arc[i - 1] : (arc[i + 1] - arc[i - 1]) / 2;
                double S = StationMath.windowSlope(arc, water, i, StationMath.windowBlocks(spacing, Wi));
                double acc = dr.accumulation(c);
                double springUp = springStart[j] + tt * rp.reachLength(c);
                // Fields and census picks use world blocks. Face-local distances start at a
                // different origin and are only appropriate for uncarvedLocal below.
                int face = grid.face(c);
                double x = 0, z = 0;
                if (heatFields || volcanic || forCensus) {
                    var pt = rivers.point(c, tt);
                    double[] block = grid.block(face, pt.x(), pt.z());
                    x = block[0];
                    z = block[1];
                }
                // RT-23: the two inputs that were NEUTRAL until the rare valley forms. LAVA: the station stands in a Volcanoes lava lobe or lava field
                // (the flow the channel cuts through, T26). TROUGH: a PROXY, because Glaciation stores no per-cell trough mask: the reach lies where the
                // ice of the coldest climate the planet went through accumulated (Glaciation.accumulation at MAXIMUM_COOLING, the recipe R391 reads),
                // and the floor is the VF floor table's width (F+ + F-, T25); both are pure functions of stored fields.
                boolean lava = false;
                if (volcanic) {
                    var place = model.volcanoes.place(x, z);
                    lava = place != null && (place.part() == Volcanoes.Part.LOBE || place.part() == Volcanoes.Part.FIELD);
                }
                double floorWidth = slot >= 0 ? rho * Wi : Double.NaN;
                var band = sites == null ? null : sites.at(x);
                double heat = band == null ? 0 : band.heat(face, x, z);
                boolean basin = band != null && band.basin(face, x, z);
                double peat = band != null && band.peat(face, x, z) ? 1 : 0;
                int falls1 = 0, lakes3 = nearbyLakes == null ? 0 : nearbyLakes[i];
                boolean glacialBetween = false, hanging = false;
                for (double[] f : falls) {
                    double d = Math.abs(f[0] - arc[i]);
                    if (d <= 500) falls1++;
                    if (d <= 1500 && f[1] > 0) glacialBetween = true;
                    if (f[2] > 0 && (int) f[3] == posOf[i]) hanging = true;
                }
                boolean mouth = rivers.estuary(c) > 0 || (marine && j == rp.index(cells[m - 1]) && kOf[i] >= 12);
                double discharge = rivers.discharge(c, tt, acc);
                boolean swallet = karst != null && (karst.at(c, kOf[i]) || (kOf[i] == 16 && posOf[i] + 1 < m && karst.at(cells[posOf[i] + 1], 0))); // RT-11a: a committed swallet (node 0 of a later reach is this reach's node 16)
                var in = input.slope(S).acc(discharge).swallet(swallet).W(Wi).rho(rho).springUp(springUp)
                        .heat(heat).geyserBasin(basin).falls1km(falls1).lakes3km(lakes3).glacialFallBetween(glacialBetween)
                        .hangingFall(hanging).terrace(rivers.terrace(c, tt))
                        .mouth(mouth).delta(mouth && deltaMouths.contains(c))
                        .canyon(rivers.canyon(c, tt)).slot(rivers.slot(c, tt))
                        .peat(peat).lava(lava).floorWidth(floorWidth).build();
                st[i] = in;
                if (!forCensus) continue;
                reachIdx[i] = j;
                W[i] = Wi;
                bx[i] = x;
                bz[i] = z;
                stNo[i] = in.withU(.5);
                hardSum += ownLen[i] * rivers.hardness(c);
                aridSum += ownLen[i] * arid;
                lenSum += ownLen[i];
                // room flags
                var terms = RiverTypeLaw.terms(in);
                int f = 0;
                double kt = rp.kt(c);
                if (kt >= 1.3 && rp.alluvial(c) >= RiverPlanform.ALLUVIAL_MIN && Wi > 6) {
                    f |= RiverTypeCensus.CAND_M;
                    if (stopL != null ? RoomStats.roomM(rho, kt, stopL, stopR) : rho >= RiverTypeLaw.rhoNeed(kt) + 2) f |= RiverTypeCensus.ROOM_M;
                }
                if (Wi <= 6 && terms.Ks() >= 1.3 && S < terms.sC()) {
                    f |= RiverTypeCensus.CAND_S;
                    if (stopL != null ? RoomStats.roomS(rho, terms.Ks(), stopL, stopR) : rho >= RiverTypeLaw.rhoNeed(terms.Ks()) + 2) f |= RiverTypeCensus.ROOM_S;
                }
                if (Wi <= 6) {
                    int wm;
                    if (terms.Ks() < 1.3) wm = terms.c() < .5 ? RiverTypeCensus.M_KS_LOOSE : RiverTypeCensus.M_KS_COHESIVE;
                    else if (S >= terms.sC()) wm = RiverTypeCensus.M_SLOPE;
                    else if (rho < RiverTypeLaw.rhoNeed(terms.Ks()) + 2) wm = RiverTypeCensus.M_ROOM;
                    else wm = RiverTypeCensus.M_OUTRANKED;
                    int wb = terms.braidS() < .35 ? RiverTypeCensus.B_TERM : rho < 8 ? RiverTypeCensus.B_ROOM : RiverTypeCensus.B_OUTRANKED;
                    f |= wm << RiverTypeCensus.WHY_M_SHIFT | wb << RiverTypeCensus.WHY_B_SHIFT;
                }
                if (Wi <= 6 && RiverTypeLaw.rhoNeed(Math.max(1.3, terms.Ks())) * Wi / 2 <= RiverNetwork.MEANDER_CAP * cw) f |= RiverTypeCensus.BELT_FITS;
                flags[i] = f;
            }
            if (!forCensus) {
                sink.accept(s, cells, arc, st);
                continue;
            }
            RiverType[] type = RiverTypeRuns.apply(st, arc);
            RiverType[] noHash = RiverTypeRuns.apply(stNo, arc);
            // OLD: the revision 2 style per-reach type of the reach's mid station, the scale-free terms read at W = 20
            RiverType[] old = new RiverType[total];
            RiverType[] midOld = new RiverType[m];
            for (int i = 0; i < total; i++) if (kOf[i] == 8) midOld[posOf[i]] = RiverTypeLaw.type(st[i], RiverTypeLaw.terms(st[i], 20), 0L);
            for (int i = 0; i < total; i++) old[i] = midOld[posOf[i]];
            census.add(new RiverTypeCensus.Stem(s, type, noHash, old, ownLen, W, reachIdx, bx, bz, flags, grid.face(cells[m - 1]),
                    lenSum > 0 ? hardSum / lenSum : 0, lenSum > 0 ? aridSum / lenSum : 0, bx[total - 1], bz[total - 1]));
            stationsTotal += total;
            for (RiverType ty : type) if (ty == RiverType.TUFA) tufaSites++;

            // GAP and deposit samples (stride over reaches)
            for (int j = 0; j < m; j++) {
                int c = cells[j];
                deposit.add((double) model.deposit(c));
                if (j % gapStride != 0 && gapStride > 1) continue;
                for (int k = 0; k <= 16; k += 4) {
                    double tt = k / 16.0;
                    var a = rivers.point(c, Math.max(0, tt - 1 / 16.0)); var b = rivers.point(c, Math.min(1, tt + 1 / 16.0));
                    double tx = b.x() - a.x(), tz = b.z() - a.z(), tl = Math.hypot(tx, tz);
                    if (tl < 1e-9) continue;
                    tx /= tl; tz /= tl;
                    var pt = rivers.point(c, tt);
                    double belt = FineErosion.belt(rivers, c, tt), held = rivers.grade(c, tt) + 1;
                    double x = (pt.x() + .5) * cw, z = (pt.z() + .5) * cw;
                    int face = grid.face(c);
                    gap.add(model.uncarvedLocal(face, x, z) - held);
                    gap.add(model.uncarvedLocal(face, x - tz * belt, z + tx * belt) - held);
                    gap.add(model.uncarvedLocal(face, x + tz * belt, z - tx * belt) - held);
                }
            }
        }
        if (!forCensus) return null;
        // deposit beside the rivers: the eight neighbours of every river cell that is not itself a river cell
        for (int r = 0; r < n; r++) {
            int c = rp.cell(r);
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int nb = grid.neighbor(c, dx, dz);
                if (nb != c && !rp.has(nb)) depositBeside.add((double) model.deposit(nb));
            }
        }

        List<String> preface = new ArrayList<>();
        preface.add(String.format(Locale.ROOT, "GAP (proxy; riverTerrain() is not in the code yet, RR-13a1): uncarved ground at the channel point and one belt either side, minus the held level (water + 1), on %d samples of every %d-th reach: p50 %.2f m, p95 %.2f m  (NOT COMPARABLE to the 3 m bar of VF-2a's reader switch: that bar is riverTerrain() minus uncarved ground and riverTerrain() does not exist yet (RR-13a1); this proxy mostly measures valley walls and cliffs)",
                gap.size(), gapStride, pct(gap, .5), pct(gap, .95)));
        preface.add(String.format(Locale.ROOT, "DEPOSIT metres of river sediment (R406): on river reach cells p50 %.2f p95 %.2f (%d reaches); on the land cells beside them p50 %.2f p95 %.2f (%d cells)  (DEP_MIN is frozen by VF-1 only after this line exists)",
                pct(deposit, .5), pct(deposit, .95), deposit.size(), pct(depositBeside, .5), pct(depositBeside, .95), depositBeside.size()));
        preface.add(String.format(Locale.ROOT, "WIDTH DEFINITION: W = %s (rho = 2 belt / %s); reaches %d, stations %d (first reach 17, each further reach 16: the shared node counts once)",
                FULL_WIDTH ? "2 x width(from, t, 0), the full channel" : "width(from, t, 0), the stored half width (design literal)",
                FULL_WIDTH ? "full channel" : "that W", n, stationsTotal));
        List<String> coverage = new ArrayList<>();
        coverage.add("REAL: S (window max(3 stations, 10 W) along the stem across joins, from grade()), acc/discharge, W, D, Phi (RT-3, per reach), coarse, hard, carb (CARBONATE province or dolomitisation), relief, rho (2 FineErosion.belt / W), moisture, temperature, arid, springUp (" + springHeads + " spring heads), heat (SulfurFlats field containing the station), geyser basin (GeyserBasins within 96 blocks), falls1km/lakes3km/glacialFallBetween/hangingFall (from the stem), canyon, slot, terrace, mouth/delta, braid, anast, label (PatternClassifier), u/u2 (reach hashes), frozen (Freezing.freezesMovingWater), swallet (the karst swallets the authority committed, RT-11a: KarstSwallets).");
        coverage.add("RT-23: lava = the station stands in a Volcanoes LOBE or FIELD place; trough = Glaciation.accumulation at MAXIMUM_COOLING >= 2 x ICE_BAR (PROXY: no trough mask is stored); floorWidth = rho x W from the floor tables.");
        coverage.add("NEUTRAL inputs include glacier (outwash snout) = false, resurgenceUp = false and beaver = false (modifier only).");
        coverage.add(floors == null ? "No floor tables. hasTread is false." : "VF-5 hasTread requires a positive tread height in the reach's floor table.");
        coverage.add(PEAT_INPUT ? "Peat uses the radius of each mapped bog on the same face." : "Peat input is disabled.");
        coverage.add("OLD column: the revision 2 per-reach classifier is not in the code; OLD is an approximation = the same rules at the reach's mid station with the scale-free terms read at W = 20 (RiverTypeLaw.terms(in, 20)), no run pass.");
        coverage.add("Waterfall positions use Waterfall.parameter(); lake counts use LakeGraph.lake(cell) on the stem's reaches.");
        coverage.add("Heat and geyser fields are matched on the same cube face only (BOUNDED presets have one face).");
        if (floors != null) coverage.add("VF-0 FLOOR MODE: rho = (F+ + F-) / W from the valley floor tables (station k of the reach = the census station), a side that stopped on CAP never counts as room, a REACH side counts as room for ROOM_S (RoomStats). The rest of the rules and the stations are RT-1's.");
        String text = census.report(preface, coverage, floors != null);
        if (floors != null) text += RoomCensus.report(model, preset);
        return new Result(census, text);
    }

    private static double pct(List<Double> v, double q) {
        if (v.isEmpty()) return Double.NaN;
        double[] a = v.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return a[(int) Math.min(a.length - 1, Math.floor(q * a.length))];
    }
}
