package org.realisticworldgen.planet.riverform;

/**
 * Design section 4.2: the half-bend templates. One bend, from inflection ({@code u = 0}) through apex ({@code u = .5}) to
 * inflection ({@code u = 1}), has heading relative to the axis
 *
 * <pre>phi(u) = omega cos(pi u) + omega^3 Js sin(3 pi u) + omega^3 Jf (cos(3 pi u) - cos(pi u))</pre>
 *
 * The skew and flatness terms vanish at both ends, so end headings are exactly +-omega.
 *
 * <p>Conventions (FROZEN): angles {@code omega} are RADIANS (the table steps are 2 degrees); {@code Js} (skew) and {@code Jf}
 * (flatness) are dimensionless; template coordinates are in units of the bend's AXIAL LENGTH {@code ell} (axial length
 * normalised to 1, so a vertex {@code (x, y)} lands at {@code ell x} along the axis and {@code ell y} across it); {@code u} is the
 * arc fraction of the unclosed curve; {@code kappa} is signed curvature in 1 / ell, positive counter-clockwise (the bend with its
 * apex at +y turns clockwise, so its kappa is negative; a mirrored bend flips y and kappa). Each template is integrated at 256
 * steps (midpoint rule), closed with {@code y -= y(1) (3u^2 - 2u^3)} (zero slope at both ends, so end headings stay exact) and
 * resampled to {@link #VERTICES} vertices (every 8th step). Tables: omega 0 to 120 degrees in 2-degree steps x 5 skews over
 * [-.06, .06] x 3 flatness values {-.15, 0, .15}, built at class initialisation. StrictMath only.
 *
 * <p>The WORST-NECK table ({@link #worstNeckW}) and {@link #omegaMax} are built lazily on first use.
 */
public final class MeanderTemplates {
    private MeanderTemplates() {}

    public static final int OMEGA_COUNT = 61, SKEW_COUNT = 5, FLAT_COUNT = 3, VERTICES = 33, STEPS = 256;
    /** Radians per degree, and the table angle step (2 degrees), in radians. */
    public static final double DEG = StrictMath.PI / 180;
    public static final double OMEGA_STEP = 2 * DEG, OMEGA_TABLE_MAX = 120 * DEG;
    public static final double SKEW_MAX = .06, FLAT_MAX = .15;
    public static final double SKEW_STEP = SKEW_MAX / 2, FLAT_STEP = FLAT_MAX;
    /** The inside of a curve is compressed by up to 30% by the smoothed-axis frame (4.2): the neck table assumes the worst. */
    public static final double INSIDE_COMPRESSION = .7;
    /** Bend length jitter range (4.2): a bend is .5 to 1.5 of the base length. */
    public static final double SHORTEST_BEND = .5, LONGEST_BEND = 1.5;
    /** Rc-law wavelength jitter: rho x (.9 + .2 unit): the worst case is the .9 end. */
    public static final double RHO_JITTER_LOW = .9;

    /** First table index (50 degrees) at which the neck search is run. */
    private static final int NECK_FROM = 25;
    private static final int TEMPLATES =OMEGA_COUNT * SKEW_COUNT * FLAT_COUNT;
    private static final float[] X = new float[TEMPLATES * VERTICES], Y = new float[TEMPLATES * VERTICES],
            KAPPA = new float[TEMPLATES * VERTICES];
    private static final double[] K = new double[TEMPLATES], H = new double[TEMPLATES], XMIN = new double[TEMPLATES],
            XMAX = new double[TEMPLATES], RMIN = new double[TEMPLATES];

    /** One template as plain data (a copy; the tables are not exposed). Coordinates in units of the axial length. */
    public record Template(double omega, double skew, double flat, float[] x, float[] y, float[] kappa,
                           double K, double H, double xmin, double xmax, double leastRadius) {}

    static {
        for (int iw = 0; iw < OMEGA_COUNT; iw++)
            for (int is = 0; is < SKEW_COUNT; is++)
                for (int ifl = 0; ifl < FLAT_COUNT; ifl++)
                    integrate(index(iw, is, ifl), iw * OMEGA_STEP, -SKEW_MAX + is * SKEW_STEP, -FLAT_MAX + ifl * FLAT_STEP);
    }

    public static int index(int iOmega, int iSkew, int iFlat) {
        if (iOmega < 0 || iOmega >= OMEGA_COUNT || iSkew < 0 || iSkew >= SKEW_COUNT || iFlat < 0 || iFlat >= FLAT_COUNT)
            throw new IllegalArgumentException("template index out of range");
        return (iOmega * SKEW_COUNT + iSkew) * FLAT_COUNT + iFlat;
    }

    /** The heading {@code phi(u)} of the half-bend template. */
    public static double heading(double omega, double js, double jf, double u) {
        double w3 = omega * omega * omega, pu = StrictMath.PI * u, p3 = 3 * pu;
        return omega * StrictMath.cos(pu) + w3 * js * StrictMath.sin(p3) + w3 * jf * (StrictMath.cos(p3) - StrictMath.cos(pu));
    }

    /** The heading (radians, relative to the axis) of the CLOSED template curve at arc fraction {@code u}: {@code phi(u)} bent by
     *  the closure {@code y -= y(1) (3u^2 - 2u^3)}. At {@code u = 0} it is exactly {@code +omega} and at {@code u = 1} exactly
     *  {@code -omega}, for every skew and flatness, because the closure has zero slope at both ends. */
    public static double tangentAngle(double omega, double js, double jf, double u) {
        double y1 = 0;
        for (int i = 0; i < STEPS; i++) y1 += StrictMath.sin(heading(omega, js, jf, (i + .5) / STEPS)) / STEPS;
        double phi = heading(omega, js, jf, u);
        return StrictMath.atan2(StrictMath.sin(phi) - y1 * (6 * u - 6 * u * u), StrictMath.cos(phi));
    }

    /** {@code d phi / d u}. */
    private static double headingRate(double omega, double js, double jf, double u) {
        double w3 = omega * omega * omega, pu = StrictMath.PI * u, p3 = 3 * pu;
        return -omega * StrictMath.PI * StrictMath.sin(pu) + 3 * StrictMath.PI * w3 * js * StrictMath.cos(p3)
                + w3 * jf * StrictMath.PI * (-3 * StrictMath.sin(p3) + StrictMath.sin(pu));
    }

    private static void integrate(int t, double omega, double js, double jf) {
        double[] px = new double[STEPS + 1], py = new double[STEPS + 1];
        for (int i = 0; i < STEPS; i++) {
            double phi = heading(omega, js, jf, (i + .5) / STEPS);
            px[i + 1] = px[i] + StrictMath.cos(phi) / STEPS;
            py[i + 1] = py[i] + StrictMath.sin(phi) / STEPS;
        }
        double axial = px[STEPS], y1 = py[STEPS];
        double xmin = Double.POSITIVE_INFINITY, xmax = Double.NEGATIVE_INFINITY, hmax = 0, kmax = 0, arc = 0;
        double lastX = 0, lastY = 0;
        for (int i = 0; i <= STEPS; i++) {
            double u = (double) i / STEPS, c = 3 * u * u - 2 * u * u * u;
            double x = px[i] / axial, y = (py[i] - y1 * c) / axial;
            xmin = Math.min(xmin, x);
            xmax = Math.max(xmax, x);
            hmax = Math.max(hmax, Math.abs(y));
            if (i > 0) arc += StrictMath.sqrt((x - lastX) * (x - lastX) + (y - lastY) * (y - lastY));
            lastX = x;
            lastY = y;
            // analytic curvature of the closed curve at the node
            double phi = heading(omega, js, jf, u), dphi = headingRate(omega, js, jf, u);
            double cs = StrictMath.cos(phi), sn = StrictMath.sin(phi);
            double dx = cs / axial, dy = (sn - y1 * (6 * u - 6 * u * u)) / axial;
            double ddx = -sn * dphi / axial, ddy = (cs * dphi - y1 * (6 - 12 * u)) / axial;
            double speed2 = dx * dx + dy * dy;
            double kappa = (dx * ddy - dy * ddx) / (speed2 * StrictMath.sqrt(speed2));
            kmax = Math.max(kmax, Math.abs(kappa));
            if (i % 8 == 0) {
                int v = t * VERTICES + i / 8;
                X[v] = (float) x;
                Y[v] = (float) y;
                KAPPA[v] = (float) kappa;
            }
        }
        K[t] = arc;
        H[t] = hmax;
        XMIN[t] = xmin;
        XMAX[t] = xmax;
        RMIN[t] = kmax > 0 ? 1 / kmax : Double.POSITIVE_INFINITY;
    }

    /** A copy of one table template. */
    public static Template template(int iOmega, int iSkew, int iFlat) {
        int t = index(iOmega, iSkew, iFlat), o = t * VERTICES;
        float[] x = new float[VERTICES], y = new float[VERTICES], k = new float[VERTICES];
        System.arraycopy(X, o, x, 0, VERTICES);
        System.arraycopy(Y, o, y, 0, VERTICES);
        System.arraycopy(KAPPA, o, k, 0, VERTICES);
        return new Template(iOmega * OMEGA_STEP, -SKEW_MAX + iSkew * SKEW_STEP, -FLAT_MAX + iFlat * FLAT_STEP, x, y, k,
                K[t], H[t], XMIN[t], XMAX[t], RMIN[t]);
    }

    // ---- trilinear interpolation between table templates --------------------------------------------------------------

    /** Table cell and fractions for (omega, skew, flat); inputs are clamped to the table range. */
    private static final class Cell {
        int iw, is, ifl;
        double fw, fs, ff;

        Cell(double omega, double skew, double flat) {
            double a = RiverMath.clamp(omega, 0, OMEGA_TABLE_MAX) / OMEGA_STEP;
            iw = Math.min((int) a, OMEGA_COUNT - 2);
            fw = a - iw;
            double b = (RiverMath.clamp(skew, -SKEW_MAX, SKEW_MAX) + SKEW_MAX) / SKEW_STEP;
            is = Math.min((int) b, SKEW_COUNT - 2);
            fs = b - is;
            double c = (RiverMath.clamp(flat, -FLAT_MAX, FLAT_MAX) + FLAT_MAX) / FLAT_STEP;
            ifl = Math.min((int) c, FLAT_COUNT - 2);
            ff = c - ifl;
        }

        double weight(int dw, int ds, int df) {
            return (dw == 0 ? 1 - fw : fw) * (ds == 0 ? 1 - fs : fs) * (df == 0 ? 1 - ff : ff);
        }
    }

    private static double interpolate(double[] table, Cell c) {
        double sum = 0;
        for (int dw = 0; dw < 2; dw++)
            for (int ds = 0; ds < 2; ds++)
                for (int df = 0; df < 2; df++) {
                    double w = c.weight(dw, ds, df);
                    if (w != 0) sum += w * table[index(c.iw + dw, c.is + ds, c.ifl + df)];
                }
        return sum;
    }

    /** The vertices of the template at an arbitrary (omega radians, skew, flat), trilinear between table templates. Each output
     *  array must hold {@link #VERTICES} values. */
    public static void sample(double omega, double skew, double flat, double[] x, double[] y, double[] kappa) {
        Cell c = new Cell(omega, skew, flat);
        for (int v = 0; v < VERTICES; v++) {
            double sx = 0, sy = 0, sk = 0;
            for (int dw = 0; dw < 2; dw++)
                for (int ds = 0; ds < 2; ds++)
                    for (int df = 0; df < 2; df++) {
                        double w = c.weight(dw, ds, df);
                        if (w == 0) continue;
                        int o = index(c.iw + dw, c.is + ds, c.ifl + df) * VERTICES + v;
                        sx += w * X[o];
                        sy += w * Y[o];
                        sk += w * KAPPA[o];
                    }
            x[v] = sx;
            y[v] = sy;
            kappa[v] = sk;
        }
    }

    /** A bend between boundary angles {@code omegaA} (at u = 0) and {@code omegaB} (at u = 1): {@code T(omegaA)} and
     *  {@code T(omegaB)} blended with weight {@code smoothstep(u)}, so both end tangents stay exact. */
    public static void blend(double omegaA, double omegaB, double skew, double flat, double[] x, double[] y, double[] kappa) {
        double[] xa = new double[VERTICES], ya = new double[VERTICES], ka = new double[VERTICES];
        sample(omegaA, skew, flat, xa, ya, ka);
        sample(omegaB, skew, flat, x, y, kappa);
        for (int v = 0; v < VERTICES; v++) {
            double w = RiverMath.smooth((double) v / (VERTICES - 1));
            x[v] = RiverMath.lerp(xa[v], x[v], w);
            y[v] = RiverMath.lerp(ya[v], y[v], w);
            kappa[v] = RiverMath.lerp(ka[v], kappa[v], w);
        }
    }

    /** Sinuosity {@code K} (arc over axial length) of the template at (omega, skew, flat). */
    public static double sinuosity(double omega, double skew, double flat) {
        return interpolate(K, new Cell(omega, skew, flat));
    }

    /** Half amplitude {@code H = max |y|} in units of the axial length. */
    public static double halfAmplitude(double omega, double skew, double flat) {
        return interpolate(H, new Cell(omega, skew, flat));
    }

    /** Axial extent of the template: the bend occupies {@code [s + ell xmin, s + ell xmax]} along the axis. */
    public static double xmin(double omega, double skew, double flat) {
        return interpolate(XMIN, new Cell(omega, skew, flat));
    }

    public static double xmax(double omega, double skew, double flat) {
        return interpolate(XMAX, new Cell(omega, skew, flat));
    }

    /** Least radius of curvature in units of the axial length ({@code +infinity} for omega 0). */
    public static double leastRadius(double omega, double skew, double flat) {
        Cell c = new Cell(omega, skew, flat);
        double r = Double.POSITIVE_INFINITY;
        // radius, not curvature, is interpolated only where finite: take the smaller of the corners' blend of curvatures
        double kap = 0;
        for (int dw = 0; dw < 2; dw++)
            for (int ds = 0; ds < 2; ds++)
                for (int df = 0; df < 2; df++) {
                    double w = c.weight(dw, ds, df);
                    if (w == 0) continue;
                    double rr = RMIN[index(c.iw + dw, c.is + ds, c.ifl + df)];
                    kap += w * (rr == Double.POSITIVE_INFINITY ? 0 : 1 / rr);
                }
        return kap > 0 ? 1 / kap : r;
    }

    /** Nominal (zero skew, zero flatness) sinuosity and half amplitude, the {@code K(omega)} and {@code H(omega)} of the law. */
    public static double nominalK(double omega) {
        return sinuosity(omega, 0, 0);
    }

    public static double nominalH(double omega) {
        return halfAmplitude(omega, 0, 0);
    }

    // ---- worst-neck table and omega_max(W) ----------------------------------------------------------------------------

    /** Lazy holder: the neck table is only built when {@link #omegaMax} or {@link #worstNeckW} is first asked. */
    private static final class Necks {
        static final double[] UNITS = new double[OMEGA_COUNT], W = new double[OMEGA_COUNT];

        static {
            double ellRef = ellOverW(Math.max(MeanderTemplates.OMEGA_STEP, omegaOfKNominal(1.1)));
            // below NECK_FROM (50 degrees) the limbs never run across the axis and the neck is just the shortest bend: the
            // NECK_FROM value is kept as the (safe) bound for those angles
            for (int i = NECK_FROM; i < OMEGA_COUNT; i++) UNITS[i] = worstNeckUnits(i * OMEGA_STEP);
            for (int i = 0; i < NECK_FROM; i++) UNITS[i] = UNITS[NECK_FROM];
            for (int i = 0; i < OMEGA_COUNT; i++) {
                double omega = i * OMEGA_STEP;
                // Rc-law wavelength at the table angle; below the K = 1.1 angle the wavelength is held at its K = 1.1 value
                // (a reach with K_t < 1.1 carries no overlay bends, 4.2) so the table is defined and monotone at small angles
                double ellW = omega < omegaOfKNominal(1.1) ? ellRef : ellOverW(omega);
                W[i] = UNITS[i] * ellW;
            }
            for (int i = 1; i < OMEGA_COUNT; i++) W[i] = Math.min(W[i], W[i - 1]); // non-increasing: the cap is well defined
        }
    }

    /** Nominal inverse of {@link #nominalK} by bisection on the template tables (K is increasing in omega). */
    static double omegaOfKNominal(double k) {
        double lo = 0, hi = OMEGA_TABLE_MAX;
        if (k >= nominalK(hi)) return hi;
        for (int i = 0; i < 60; i++) {
            double mid = .5 * (lo + hi);
            if (nominalK(mid) < k) lo = mid;
            else hi = mid;
        }
        return .5 * (lo + hi);
    }

    /** {@code ell0 / W} of the Rc-law wavelength at the worst-case (low) jitter: {@code pi omega rho / K}. */
    private static double ellOverW(double omega) {
        double k = nominalK(omega);
        return StrictMath.PI * omega * rhoLaw(k) * RHO_JITTER_LOW / k;
    }

    /** The Rc-law bend radius over W: {@code clamp(2.3 + 1.5 max(0, 1.3 - K) / .3, 2.0, 3.6)} (before the .9 to 1.1 jitter). */
    static double rhoLaw(double k) {
        return RiverMath.clamp(2.3 + 1.5 * Math.max(0, 1.3 - k) / .3, 2.0, 3.6);
    }

    private static final double[][] LENGTH_PATTERNS = {
            {1, 1, SHORTEST_BEND, 1, 1}, {1, LONGEST_BEND, SHORTEST_BEND, LONGEST_BEND, 1},
            {LONGEST_BEND, SHORTEST_BEND, LONGEST_BEND, SHORTEST_BEND, LONGEST_BEND}, {1, 1, 1, 1, 1}};
    private static final double[] SKEW_SET = {-SKEW_MAX, 0, SKEW_MAX}, FLAT_SET = {-FLAT_MAX, 0, FLAT_MAX};

    /** The worst neck at one table angle in units of the base bend axial length: the least distance between non-adjacent parts of
     *  a train of five alternating bends (a bend lies between them), minimised over skew and flatness in their ranges, over
     *  alternating-skew trains, over the shortest jittered bend lengths and over the {@link #INSIDE_COMPRESSION} of either side. */
    private static double worstNeckUnits(double omega) {
        return neckUnits(omega, SKEW_SET, FLAT_SET, true, LENGTH_PATTERNS, INSIDE_COMPRESSION);
    }

    /** The worst neck of trains built from the given skew set (every value used by all bends, plus two alternating-skew trains when
     *  {@code alternating}), the flatness values (each on ONE bend of the train, at every position, the others plain: flatness is
     *  on 15% of bends only), the length patterns and the inside compression factor (1 = none), in units of the base axial length. */
    public static double neckUnits(double omega, double[] skewSet, double[] flatSet, boolean alternating, double[][] patterns,
                                   double compression) {
        double best = Double.POSITIVE_INFINITY;
        double[] x = new double[VERTICES], y = new double[VERTICES], k = new double[VERTICES];
        int skewCombos = skewSet.length + (alternating ? 2 : 0);
        for (int sc = 0; sc < skewCombos; sc++)
            for (double[] lens : patterns) {
                int n = lens.length;
                for (int fc = 0; fc < 1 + flatSet.length * n; fc++) {
                    double flatValue = fc == 0 ? 0 : flatSet[(fc - 1) / n];
                    int flatBend = fc == 0 ? -1 : (fc - 1) % n;
                    if (fc > 0 && flatValue == 0) continue;
                    for (int side = 0; side < (compression == 1 ? 1 : 2); side++) {
                        int stride = 2, per = (VERTICES - 1) / stride + 1;
                        double[] px = new double[n * per], py = new double[n * per];
                        double origin = 0;
                        for (int j = 0; j < n; j++) {
                            double js = sc < skewSet.length ? skewSet[sc]
                                    : (sc == skewSet.length ? 1 : -1) * ((j & 1) == 0 ? SKEW_MAX : -SKEW_MAX);
                            sample(omega, js, j == flatBend ? flatValue : 0, x, y, k);
                            double sigma = (j & 1) == 0 ? 1 : -1;
                            for (int v = 0, o = 0; v < VERTICES; v += stride, o++) {
                                double yy = sigma * y[v];
                                if ((side == 0 && yy > 0) || (side == 1 && yy < 0)) yy *= compression;
                                px[j * per + o] = origin + lens[j] * x[v];
                                py[j * per + o] = lens[j] * yy;
                            }
                            origin += lens[j];
                        }
                        for (int m = 1; m < n - 1; m++) {
                            best = Math.min(best, separation(px, py, per, 0, m, m + 1, n));
                            best = Math.min(best, separation(px, py, per, m + 1, n, 0, m));
                        }
                    }
                }
            }
        return best;
    }

    /** Least distance from a vertex of bends [a0, a1) to a segment of the polyline of bends [b0, b1). */
    private static double separation(double[] px, double[] py, int per, int a0, int a1, int b0, int b1) {
        double best = Double.POSITIVE_INFINITY;
        for (int i = a0 * per; i < a1 * per; i++)
            for (int b = b0; b < b1; b++)
                for (int s = b * per; s < (b + 1) * per - 1; s++) {
                    double ax = px[s], ay = py[s], dx = px[s + 1] - ax, dy = py[s + 1] - ay;
                    double len2 = dx * dx + dy * dy;
                    double t = len2 > 0 ? RiverMath.clamp(((px[i] - ax) * dx + (py[i] - ay) * dy) / len2, 0, 1) : 0;
                    double ex = ax + t * dx - px[i], ey = ay + t * dy - py[i];
                    best = Math.min(best, ex * ex + ey * ey);
                }
        return StrictMath.sqrt(best);
    }

    /** The worst neck at table angle {@code iOmega} (2-degree steps), in units of the wetted width W: the worst-case neck of the
     *  Rc-law train at that angle, made non-increasing in omega. The non-adjacent clearance {@code W + max(3 blocks, .5 W)} is
     *  compared against it. */
    public static double worstNeckW(int iOmega) {
        if (iOmega < 0 || iOmega >= OMEGA_COUNT) throw new IllegalArgumentException("table angle out of range");
        return Necks.W[iOmega];
    }

    /** The same neck in units of the bend's own axial length (before the Rc-law wavelength). */
    public static double worstNeckUnitsOf(int iOmega) {
        if (iOmega < 0 || iOmega >= OMEGA_COUNT) throw new IllegalArgumentException("table angle out of range");
        return Necks.UNITS[iOmega];
    }

    /** {@code omega_max(W)} in RADIANS: the largest 2-degree table angle whose worst neck is at least the non-adjacent clearance
     *  {@code W + max(3 blocks, .5 W)} (W is the wetted width in blocks). Never below 0. */
    public static double omegaMax(double widthBlocks) {
        double w = Math.max(widthBlocks, 1);
        double clearanceW = (w + Math.max(3, .5 * w)) / w;
        int best = 0;
        for (int i = 0; i < OMEGA_COUNT; i++) if (Necks.W[i] >= clearanceW) best = i;
        return best * OMEGA_STEP;
    }
}
