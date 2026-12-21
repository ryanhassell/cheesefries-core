package org.realisticworldgen.planet.season;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * SN-3b: the per-block season state of SEASONS 4.1 ({@code SeasonLocal}). Pure: no Minecraft import, no world access.
 *
 * <p>The display is a PURE FUNCTION of a window of {@link Cell}s, and a {@link Cell} holds only the QUANTISED values of
 * the remesh key of 4.10 (never a raw float and never an integer season day): {@code floor(s 20)}, {@code floor(tau 25)},
 * {@code floor(dtau/dT 200)}, {@code floor(tWeek)}, {@code floor(wetRatio 10)}, the anthocyanin step ({@code x 10}), the
 * nip, frost, flushed and frost-killed bits and the photoperiod bucket. Everything the block reads is evaluated from the
 * BUCKET CENTRES of those, so two windows with equal keys give identical output at every position and height.
 *
 * <p>{@link #sample} blends the four nearest cells bilinearly (tent weights). Each cell is first corrected to the block
 * height {@code y} with {@code dT = G (hCell - y)}: {@code tWeek' = tWeek + dT}, {@code tau' = max(0, tau + dtau/dT dT)}
 * (the cell's own reference, so upslope blocks lag) and, while days shorten in a TEMPERATE or POLAR cell,
 * {@code s' = clamp(s + S*(tWeek') - S*(tWeek), 0, 1.25)}.
 */
public final class SeasonLocal {
    private SeasonLocal() {}

    /** Lapse rate between a block and its model cell's mean height, C per block (ATMOSPHERE-DESIGN 1.1). */
    public static final double LAPSE_C_PER_BLOCK = 0.09;

    /** Key quantisation (4.10): buckets per unit. */
    public static final int S_Q = 20, TAU_Q = 25, DTAU_Q = 200, WET_Q = 10, ANTH_Q = 10;
    /** Photoperiod buckets over the shortening half-year (about one per two game days). */
    public static final int PHOTO_BUCKETS = 8;
    /** {@code frost} counts as a bit above this value. */
    public static final double FROST_BIT = 0.5;

    // ---- the key cell

    /**
     * One field cell as the display sees it: the quantised remesh key plus the cell statics (mode, signed season
     * latitude, mean height), which are fixed per cell and so never change a key.
     *
     * @param shortening the days are shortening (local phase in [.375, .875)): a bit that flips twice a year; it tells the
     *                   flushed crown of autumn (the flush law only applies while the days lengthen) from spring's
     * @param spring the local phase is in [0, .375): the days lengthen after the turn of spring, up to the longest day. A
     *               bit that flips twice a year; it tells a crown that has not flushed in SPRING (bare twigs: the dead
     *               leaves of the winter hold are shed by then) from the same crown in midwinter
     * @param photo 0, or 1..{@link #PHOTO_BUCKETS}: the photoperiod bucket, set ONLY while it matters (days shortening,
     *              TEMPERATE or POLAR, {@code s < 1}); everywhere else 0, so a game day without a field change changes no key
     */
    public record Cell(int sQ, int tauQ, int dtauQ, int tWeekQ, int wetQ, int anthQ, boolean nip, boolean frost,
                       boolean flushed, boolean frostKilled, boolean shortening, boolean spring, int photo, byte mode, double lat,
                       double hCell) {
        public Cell {
            if (photo < 0 || photo > PHOTO_BUCKETS) throw new IllegalArgumentException("photo bucket " + photo);
        }

        /** A cell outside spring (midwinter, summer or autumn): the key as it was before the spring bit. */
        public Cell(int sQ, int tauQ, int dtauQ, int tWeekQ, int wetQ, int anthQ, boolean nip, boolean frost,
                    boolean flushed, boolean frostKilled, boolean shortening, int photo, byte mode, double lat, double hCell) {
            this(sQ, tauQ, dtauQ, tWeekQ, wetQ, anthQ, nip, frost, flushed, frostKilled, shortening, false, photo, mode, lat, hCell);
        }

        /** Bucket centres: the only values the display ever reads. */
        public double s() { return Math.min(SeasonLaws.S_MAX, (sQ + 0.5) / S_Q); }
        public double tau() { return Math.max(0, (tauQ + 0.5) / TAU_Q); }
        public double dtauPerC() { return (dtauQ + 0.5) / DTAU_Q; }
        public double tWeek() { return tWeekQ + 0.5; }
        public double wetRatio() { return (wetQ + 0.5) / WET_Q; }
        public double anth() { return Math.min(1, (anthQ + 0.5) / ANTH_Q); }
    }

    /** Quantises raw state into a cell key. {@code localPhase} only decides the photo bucket and is not kept. */
    public static Cell quantise(double s, double tau, double dtauPerC, double tWeek, double wetRatio, double anthCell,
                                boolean nip, boolean frost, boolean flushed, boolean frostKilled, double localPhase,
                                byte mode, double lat, double hCell) {
        int photo = photoBucket(localPhase, mode, s);
        return new Cell(q(s, S_Q), q(tau, TAU_Q), q(dtauPerC, DTAU_Q), (int) Math.floor(tWeek), q(wetRatio, WET_Q),
                q(anthCell, ANTH_Q), nip, frost, flushed, frostKilled, SeasonLaws.shortening(localPhase), SeasonLaws.spring(localPhase), photo, mode, lat, hCell);
    }

    /** The key of field cell {@code i} at a season tick. */
    public static Cell of(SeasonField f, int i, long seasonTick, double hCell) {
        double lat = f.seasonLatitude(i);
        double ph = SeasonLaws.localPhase(seasonTick, lat);
        return quantise(f.s(i), f.tau(i), f.ng(i) / f.gRefCell(i), f.tWeek(i), f.wetRatio(i), f.anthCell(i),
                f.nip(i) > 0, f.frost(i) > FROST_BIT, f.flushed(i), f.frostKilled(i), ph, f.mode(i), lat, hCell);
    }

    private static int q(double v, int per) {
        return (int) Math.max(0, Math.floor(v * per + 1e-9));
    }

    /**
     * The photoperiod bucket: 1..8 over local phase [.375, .875) while days shorten in a TEMPERATE or POLAR cell whose
     * {@code s} is below 1 (not yet bare); else 0.
     */
    public static int photoBucket(double localPhase, byte mode, double cellS) {
        if (!SeasonLaws.shortening(localPhase)) return 0;
        if (mode != SeasonLaws.TEMPERATE && mode != SeasonLaws.POLAR) return 0;
        if (cellS >= 1) return 0;
        double u = (localPhase - SeasonLaws.SHORTEN_FROM) / (SeasonLaws.RESET_PHASE - SeasonLaws.SHORTEN_FROM);
        return 1 + Math.min(PHOTO_BUCKETS - 1, (int) Math.floor(u * PHOTO_BUCKETS));
    }

    // Local photo already accounts for hemisphere and latDeg uses absolute latitude.
    // No world or clock state belongs here. Fill only the combinations a mesh needs.
    private static final AtomicReferenceArray<Double> PACKET_PD = new AtomicReferenceArray<>(PHOTO_BUCKETS * 128);

    /** {@code pd} at the centre of a photo bucket for a cell at the signed season latitude. */
    public static double pdAtBucket(int photo, double lat) {
        // A mesh asks this at up to four corners per tinted block. SeasonFieldPackets
        // decodes latitude as a signed byte divided by 127. Only use exact matches:
        // other callers may supply a full precision latitude on either side of a bucket.
        double magnitude = Math.abs(lat);
        if (photo >= 1 && photo <= PHOTO_BUCKETS && magnitude <= 1) {
            int row = (int) Math.round(magnitude * 127);
            if (magnitude == row / 127.0) {
                int key = (photo - 1) * 128 + row;
                Double cached = PACKET_PD.get(key);
                if (cached != null) return cached;
                double value = computePd(photo, lat);
                PACKET_PD.set(key, value); // Racing first samples publish identical values.
                return value;
            }
        }
        return computePd(photo, lat);
    }

    private static double computePd(int photo, double lat) {
        double centre = SeasonLaws.SHORTEN_FROM
                + (photo - 0.5) / PHOTO_BUCKETS * (SeasonLaws.RESET_PHASE - SeasonLaws.SHORTEN_FROM);
        double latDeg = SeasonLaws.latDeg(lat);
        double d = SeasonLaws.dayLengthHoursAtPhase(latDeg, centre);
        return SeasonLaws.photoperiodPd(SeasonLaws.wSeas(latDeg), d);
    }

    // ---- the corrected value of one cell at a block height

    /** One cell's values at a block height (before blending). */
    public record Corrected(double s, double tau, double tWeek) {}

    /** Corrects a cell's bucket-centre values to the block height {@code y}. */
    public static Corrected correct(Cell c, double y) {
        double dT = temperatureOffset(c, y);
        double tWeek = c.tWeek() + dT;
        return new Corrected(correctedS(c, tWeek), correctedTau(c, dT), tWeek);
    }

    private static double temperatureOffset(Cell c, double y) {
        return LAPSE_C_PER_BLOCK * (c.hCell() - y);
    }

    private static double correctedTau(Cell c, double dT) {
        return Math.max(0, c.tau() + c.dtauPerC() * dT);
    }

    private static double correctedS(Cell c, double tWeek) {
        double s = c.s();
        if (c.photo() > 0) {
            double pd = pdAtBucket(c.photo(), c.lat());
            s = clamp(s + SeasonLaws.senescenceTarget(pd, tWeek) - SeasonLaws.senescenceTarget(pd, c.tWeek()),
                    0, SeasonLaws.S_MAX);
        }
        return s;
    }

    // ---- the window and the sample

    /** A rectangle of key cells over the model grid; null cells are not land (ocean). */
    public interface Window {
        int width();
        int height();
        /** Edge of one model cell in blocks; cell (ix, iz) covers [ix cb, (ix + 1) cb) from the window origin. */
        double cellBlocks();
        boolean wrapX();
        boolean wrapZ();
        /** The cell, or null when it is not land (indices are already wrapped or in range). */
        Cell cell(int ix, int iz);
    }

    /** The blended display input at one block. */
    public record Local(double s, double tau, double tWeek, double wetRatio, double anth, boolean nip, boolean frost,
                        boolean flushed, boolean frostKilled, boolean shortening, boolean spring, byte mode) {
        /** A local state outside spring (see {@link Cell#spring}). */
        public Local(double s, double tau, double tWeek, double wetRatio, double anth, boolean nip, boolean frost,
                     boolean flushed, boolean frostKilled, boolean shortening, byte mode) {
            this(s, tau, tWeek, wetRatio, anth, nip, frost, flushed, frostKilled, shortening, false, mode);
        }
    }

    /**
     * Samples the window at a block position ({@code x}, {@code z} in blocks from the window origin, {@code y} the
     * block height). Returns null when no land cell is within reach (the block keeps its vanilla look). Missing
     * (ocean) corner cells drop out and the remaining weights are renormalised.
     */
    public static Local sample(Window w, double x, double z, double y) {
        double cb = w.cellBlocks();
        return sampleGrid(w, x / cb, z / cb, y);
    }

    /** As sample, with horizontal offsets from the window origin already expressed in cells. */
    static Local sampleGrid(Window w, double gx, double gz, double y) {
        double u = gx - 0.5, v = gz - 0.5;
        int ix0 = (int) Math.floor(u), iz0 = (int) Math.floor(v);
        double fx = u - ix0, fz = v - iz0;
        double wsum = 0, s = 0, tau = 0, tw = 0, wet = 0, anth = 0, nip = 0, frost = 0, flushed = 0, killed = 0, shortn = 0, spr = 0;
        double best = -1;
        // SN-birch: s of the cells that have / have not flushed, kept apart (see the end of this method)
        double sFlushed = 0, wFlushed = 0, sUnflushed = 0, wUnflushed = 0;
        byte mode = SeasonLaws.TEMPERATE;
        for (int dz = 0; dz < 2; dz++) {
            for (int dx = 0; dx < 2; dx++) {
                double wt = (dx == 0 ? 1 - fx : fx) * (dz == 0 ? 1 - fz : fz);
                if (wt <= 0) continue;
                int ix = ix0 + dx, iz = iz0 + dz;
                if (w.wrapX()) ix = Math.floorMod(ix, w.width());
                else if (ix < 0 || ix >= w.width()) continue;
                if (w.wrapZ()) iz = Math.floorMod(iz, w.height());
                else if (iz < 0 || iz >= w.height()) continue;
                Cell c = w.cell(ix, iz);
                if (c == null) continue;
                // Blend the three values directly without a temporary record per corner.
                double dT = temperatureOffset(c, y);
                double week = c.tWeek() + dT;
                double progress = correctedS(c, week);
                wsum += wt;
                s += wt * progress;
                tau += wt * correctedTau(c, dT);
                tw += wt * week;
                wet += wt * c.wetRatio();
                anth += wt * c.anth();
                if (c.nip()) nip += wt;
                if (c.frost()) frost += wt;
                if (c.flushed()) { flushed += wt; sFlushed += wt * progress; wFlushed += wt; }
                else { sUnflushed += wt * progress; wUnflushed += wt; }
                if (c.frostKilled()) killed += wt;
                if (c.shortening()) shortn += wt;
                if (c.spring()) spr += wt;
                if (wt > best) { best = wt; mode = c.mode(); }
            }
        }
        if (wsum <= 0) return null;
        double inv = 1 / wsum;
        // Compare before normalising. With ocean corners missing, equal land weights
        // multiplied by the rounded reciprocal can both fall just below one half.
        double half = wsum * 0.5;
        boolean flushedBit = flushed >= half, shorteningBit = shortn >= half;
        double sOut = s * inv;
        // SN-birch: while the days lengthen the display reads the flushed bit FIRST (a flushed crown is green whatever s
        // says) and s only for a crown that has not flushed. Blending s across a flush boundary averaged a flushed cell's
        // 0 with an unflushed cell's winter 1.05 into a mid value (an orange autumn step in spring, near the boundary and
        // layer by layer where the height correction moved s over a step edge). So in spring s comes from the cells that
        // agree with the bit: a flushed crown reads 0, an unflushed one the winter hold. Autumn keeps the plain blend.
        if (!shorteningBit) {
            if (flushedBit && wFlushed > 0) sOut = sFlushed / wFlushed;
            else if (!flushedBit && wUnflushed > 0) sOut = sUnflushed / wUnflushed;
        }
        return new Local(sOut, tau * inv, tw * inv, wet * inv, anth * inv, nip >= half, frost >= half,
                flushedBit, killed >= half, shorteningBit, spr >= half, mode);
    }

    static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
