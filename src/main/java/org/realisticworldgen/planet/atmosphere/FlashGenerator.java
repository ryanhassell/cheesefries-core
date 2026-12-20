package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Noise;

import java.util.List;

/**
 * The one lightning generator of every side (ATMOSPHERE-DESIGN 4.6, task T22). It reads only the <b>quantised</b> cell
 * records of a frame pair, the bucket index and the seed (the frame's {@code sourceId}), so the server, every client and
 * the map compute the same flashes and nothing outside a qualifying cell ever flashes (decision 3).
 *
 * <p>Time is cut into buckets of {@link #BUCKET_TICKS} ticks. For bucket {@code n} every cell is interpolated to tick
 * {@code 4n} exactly as the sampler does (matched by id, newborns from {@code r = 0}, removed cells shrinking to 0, see
 * {@link WeatherSampler}); a cell whose interpolated {@code flashPerMin} is positive draws
 * {@code count = poissonInverse(flashPerMin · BUCKET_TICKS / 1,200, unit(seed, FLASH, n, idLow32))} flashes. Each flash
 * gets a tick inside the bucket, a kind (cloud-to-ground with probability {@link #CG_SHARE}, {@link #CG_SHARE_SNOW} for a
 * SNOW_SQUALL) and a position: Gaussian about the rain core with {@code σ = 0.5·r}, except that {@link #AHEAD_SHARE} of
 * the cloud-to-ground strikes land 0.5 to 1.5 {@code r} ahead of the cell under the anvil.
 *
 * <p>Rate note (deviation from the text of 4.6, recorded in the T22 report): 4.6 writes the bucket mean as
 * {@code flashPerMin / 15}, which is the mean of a 4-<em>second</em> bucket (80 ticks). With 4-tick buckets that would
 * give 20 times the published rate, so the mean here is {@code flashPerMin · 4 / 1,200 = flashPerMin / 300}: a cell
 * publishing 6 flashes per minute flashes 6 times per minute.
 *
 * <p>Every query is a pure function of the two frames and its arguments: a bucket's flashes do not depend on the range
 * that asked for them, so querying {@code [t0, t2)} gives exactly the flashes of {@code [t0, t1)} followed by those of
 * {@code [t1, t2)}. A request is limited to {@link #MAX_BUCKETS} buckets (24,000 ticks) from {@code fromTick}; the rest
 * is not generated. An instance keeps a pairing cache and is not thread-safe; two instances fed the same frames produce
 * identical lists.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}; every transcendental call uses
 * {@link StrictMath}. Nothing throws on a numeric value.
 */
public final class FlashGenerator {
    /** Ticks per bucket (4.6). */
    public static final int BUCKET_TICKS = 4;

    /** Ticks per minute: {@code flashPerMin} is a rate per real minute. */
    public static final double TICKS_PER_MINUTE = 1_200.0;

    /** Cloud-to-ground share of the flashes of a cell (2.8 item 15). */
    public static final double CG_SHARE = 0.3;

    /** Cloud-to-ground share of a SNOW_SQUALL (thundersnow is rare). */
    public static final double CG_SHARE_SNOW = 0.15;

    /** Share of the cloud-to-ground strikes placed ahead of the core under the anvil. */
    public static final double AHEAD_SHARE = 0.1;

    /** Standard deviation of a flash position about the core, in core radii. */
    public static final double SIGMA_R = 0.5;

    /** Largest number of buckets one request generates (24,000 ticks, one day). */
    public static final long MAX_BUCKETS = 6_000;

    private final WeatherSampler.Pairing pairing = new WeatherSampler.Pairing();
    private final WeatherSampler.Live scratch = new WeatherSampler.Live();

    /**
     * Appends to {@code out} (cleared first) every flash with a tick in {@code [fromTick, toTick)} whose position lies
     * within {@code radius} blocks of {@code (x, z)} (minimum image on a torus), in bucket order, then cell id order, then
     * draw order. {@code b} may be null (then {@code a} is used for both); with both null nothing is produced. A
     * non-finite or negative radius selects nothing; an infinite one selects every flash.
     */
    public void generate(WeatherFrame a, WeatherFrame b, double x, double z, double radius, long fromTick, long toTick,
                         List<FlashEvent> out) {
        // A consumer may request another flash list while receiving this one.
        if (pairing.a != null) {
            new FlashGenerator().generate(a, b, x, z, radius, fromTick, toTick, out);
            return;
        }
        out.clear();
        if (a == null && b == null) return;
        if (a == null) a = b;
        if (b == null) b = a;
        if (!(radius >= 0) || toTick <= fromTick) return;
        try (pairing) {
            pairing.pair(a, b);
            if (pairing.cellA.length != 0) emit(a.sourceId, x, z, radius, fromTick, toTick, out);
        }
    }

    private void emit(long seed, double x, double z, double radius, long fromTick, long toTick, List<FlashEvent> out) {
        double px = WeatherSampler.fin(x), pz = WeatherSampler.fin(z);
        long first = Math.floorDiv(fromTick, BUCKET_TICKS);
        long last = Math.floorDiv(toTick - 1, BUCKET_TICKS);
        if (last - first >= MAX_BUCKETS) last = first + MAX_BUCKETS - 1;
        for (long n = first; n <= last; n++) {
            long bucketTick = n * BUCKET_TICKS;
            double alpha = pairing.alpha(bucketTick);
            double extra = pairing.extra(bucketTick);
            for (int i = 0; i < pairing.cellA.length; i++) {
                WeatherSampler.Live l = scratch;
                pairing.cellAt(i, alpha, extra, l);
                if (!(l.flash > 0) || !(l.r > 0)) continue;
                double mean = l.flash * BUCKET_TICKS / TICKS_PER_MINUTE;
                int count = AtmosMath.poissonInverse(mean, AtmosMath.unit(seed, AtmosMath.FLASH, n, l.id));
                for (int j = 0; j < count; j++) {
                    FlashEvent e = flash(seed, n, j, l);
                    if (e.tick() < fromTick || e.tick() >= toTick) continue;
                    if (pairing.distance(px, pz, e.x(), e.z()) > radius) continue;
                    out.add(e);
                }
            }
        }
    }

    /** Flash {@code j} of bucket {@code n} of the cell {@code l} (already interpolated to the bucket's tick). */
    private FlashEvent flash(long seed, long n, int j, WeatherSampler.Live l) {
        long h = AtmosMath.mixId(seed, AtmosMath.FLASH ^ ((j + 1L) * 0x632BE59BD9B4E019L), n, l.id);
        double uTick = Noise.unit(h ^ 0x1L);
        double uKind = Noise.unit(h ^ 0x2L);
        double uAhead = Noise.unit(h ^ 0x3L);
        double uDist = Noise.unit(h ^ 0x4L);
        double u1 = Noise.unit(h ^ 0x5L);
        double u2 = Noise.unit(h ^ 0x6L);
        double uHeight = Noise.unit(h ^ 0x7L);

        long tick = n * BUCKET_TICKS + Math.min(BUCKET_TICKS - 1, (long) (uTick * BUCKET_TICKS));
        boolean snow = l.kind == ConvectiveCell.Kind.SNOW_SQUALL.ordinal();
        boolean cg = uKind < (snow ? CG_SHARE_SNOW : CG_SHARE);
        boolean ahead = cg && uAhead < AHEAD_SHARE;

        // Box-Muller with StrictMath: two independent unit normals.
        double rad = StrictMath.sqrt(-2 * StrictMath.log(Math.max(1e-12, u1)));
        double g1 = rad * StrictMath.cos(2 * StrictMath.PI * u2);
        double g2 = rad * StrictMath.sin(2 * StrictMath.PI * u2);
        double fx, fz;
        if (ahead) {
            // 0.5 to 1.5 r ahead of the updraft along the motion, under the anvil, with a narrow sideways spread.
            double dist = (0.5 + uDist) * l.r;
            double side = 0.25 * l.r * g1;
            fx = l.x + dist * l.ux - side * l.uz;
            fz = l.z + dist * l.uz + side * l.ux;
        } else {
            double sigma = SIGMA_R * l.r;
            fx = l.shaftX + sigma * g1;
            fz = l.shaftZ + sigma * g2;
        }
        if (pairing.wrapped) {
            fx = WeatherSampler.fold(fx, pairing.sideX);
            fz = WeatherSampler.fold(fz, pairing.sideZ);
        }
        double base = Double.isFinite(l.base) ? l.base : CloudGeometry.SEA_Y;
        double top = Double.isFinite(l.top) ? Math.max(base, l.top) : base;
        double y = cg ? base : base + (0.35 + 0.5 * uHeight) * (top - base);
        return new FlashEvent(tick, fx, y, fz, cg, ahead, l.id);
    }
}
