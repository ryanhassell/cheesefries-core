package org.realisticworldgen.planet.riverform;

public final class ValleyFloorLaw {
    private ValleyFloorLaw() {}

    // ---- constants of 3.2 ---------------------------------------------------------------------------------------------

    /** The lateral-to-vertical planation ratio: 0 = no defensible source (see the class comment); {@code L_inc} is then 0. */
    public static final double R_LV = 0;
    /** Procedural bank-work horizon in full channel widths, not a measured lateral/vertical erosion ratio.
     * A graded river can work a modest belt beyond today's inundation band, paying the same rock-volume budget
     * and respecting every wall, divide and neighboring-water stop. Without this term one raised bank sample
     * ends the floor even when years of lateral migration could erode it. Small streams and steep reaches fade
     * out below, so this is neither a fixed-width trench nor permission to level the surrounding hills. */
    public static final double MIGRATION_WIDTHS = 2;
    /** Deposit depth in metres that counts as the floodplain the coarse erosion laid. Provisional until RT-1's deposit line;
     *  frozen by RT-1's freeze commit. */
    public static final double DEP_MIN = 1;
    /** FineErosion's flood rise, metres: the ground held level with a river (design 3.2 {@code FLOOD_RISE}). */
    public static final double FLOOD_RISE = MeanderLaw.FLOOD_RISE;
    /** The bankfull band {@code E_BANK = clamp(D + 1, E_BANK_MIN, FLOOD_RISE)}: lower bound, metres. */
    public static final double E_BANK_MIN = 2;
    /** The REACH look limit: no type uses more room than a braidplain of {@code REACH_W} channel widths (blocks per block of W). */
    public static final double REACH_W = 20;
    /** The walk step {@code clamp(round(W / 2), STEP_MIN, STEP_MAX)} blocks out to {@code h + STEP_FAR_W W}, then {@code STEP_MAX}. */
    public static final double STEP_MIN = 2, STEP_MAX = 8, STEP_FAR_W = 24;
    /** A divide: the ground rose above {@code held + DIVIDE_MARGIN} and then fell below {@code held - DIVIDE_MARGIN}, metres. */
    public static final double DIVIDE_MARGIN = 2;
    /** The catchment test of the divide stop is {@code 8} downstream hops; the caller's {@link Section#drains} owns it. */
    public static final int DIVIDE_HOPS = 8;
    /** Smoothing along stations: the largest change of F per block of station spacing (the kernel is 1-2-3-2-1). */
    public static final double SMOOTH_SLOPE = .5;
    private static final double[] KERNEL = {1, 2, 3, 2, 1};

    // ---- T12 terrace treads (VF-5, design 4.1 T12) -------------------------------------------------------------------------

    /** The reach's {@code terrace()} reading from which a tread tier is laid (design 2: {@code terrace >= .4}). */
    public static final double TERRACE_MIN = .4;
    /** The height of a tread over the held plain, metres: clamped to 3-8 m; a reach whose incision stayed under {@code Z_MIN} left none. */
    public static final double Z_MIN = 3, Z_MAX = 8;
    /**
     * PROVISIONAL (ESTIMATE, uncited; the design leaves {@code t_floor} to VF-1 step 1 and VF-1 found no source for {@code R_LV}, so none for
     * {@code t_floor} either): metres of tread height per unit of the stored uplift, the {@code t_floor} of {@code min(I, uplift x t_floor)}.
     * The uplift is on the scale of {@code S5(uplift/70)} (see {@link #lam}), so 70 units of uplift stand for the 7 m of a mid-range
     * tread. A look constant of this tier only; it gates nothing but how high the tread stands.
     */
    public static final double T_FLOOR = .1;

    /**
     * {@code Z_t}: how far above the held plain the older floor stands, metres. {@code min(I, uplift x T_FLOOR)} (the reach cannot have left a
     * terrace higher than it incised, nor one that its uplift did not drive), clamped to {@link #Z_MAX}; below {@link #Z_MIN} the reach has
     * no tread at all (0). A pure function of the two stored fields: never of a hash, so it changes with the uplift and not with the reach.
     *
     * @param uplift   the reach cell's uplift on the scale of the design's {@code S5(uplift/70)} (0 for subsidence)
     * @param incision {@code I}, the reach's incised depth in metres
     */
    public static double treadRise(double uplift, double incision) {
        double z = Math.min(Math.max(0, incision), Math.max(0, uplift) * T_FLOOR);
        return z < Z_MIN ? 0 : Math.min(z, Z_MAX);
    }

    // ---- vocabulary ---------------------------------------------------------------------------------------------------

    /** Why a walk ended on a side at a station (design 3.2, 3.5 STOP histogram). */
    public enum Stop {
        /** The bank-volume budget {@code V} ran out: the ground got too tall or too hard to cut. */
        COST,
        /** The room {@code h + max(L_inc, L_dep)} that the erosion made was used up. */
        LMAX,
        /** The safety cap {@code LF_CAP} bound: room the cap, not the ground, set (the census bar is at most 5 %). */
        CAP,
        /** {@code L_bank} reached {@code h + 20 W}: the ground stayed inside the bankfull band all the way (counts as room). */
        REACH,
        /** A bank taller than {@code E_MAX}: a wall stays a wall. */
        WALL,
        /** Another reach's channel or a lake. */
        NEIGHBOUR,
        /** The sea. */
        SEA,
        /** A divide: the ground fell away after a rise, or the coarse cell under the point does not drain into this stem. */
        DIVIDE
    }

    /** What lies at a point of the walk besides plain land. */
    public enum Cover { LAND, NEIGHBOUR, SEA }

    /**
     * The ground along one side's normal at one station. {@code x} is the distance from the reach line in blocks (it starts at the
     * half width {@code h}). The caller (VF-2a) reads {@code riverTerrain()} and the stored fields; the law only walks. All the
     * defaults describe plain, uniform, undeposited, draining land.
     */
    public interface Section {
        /** The ground height {@code u(x)}, metres. */
        double ground(double x);

        /** The rock's erodibility at the point (absolute; the law divides by its value at the bank). */
        default double erodibility(double x) {
            return 1;
        }

        /** The coarse deposit depth {@code deposit(x)} in metres (R406). */
        default double deposit(double x) {
            return 0;
        }

        /** Another reach's channel or a lake, the sea, or plain land at the point. */
        default Cover cover(double x) {
            return Cover.LAND;
        }

        /** Whether the coarse cell under the point drains into this reach's stem within {@link #DIVIDE_HOPS} downstream hops. */
        default boolean drains(double x) {
            return true;
        }
    }

    /**
     * The inputs of one station (design 3.2, per reach and {@code t = k/16}).
     *
     * @param width     channel width {@code W} in blocks (the wetted width; only sets the walk step and the REACH limit)
     * @param halfWidth channel half width {@code h} in blocks ({@code FineErosion.channel})
     * @param depth     channel depth {@code D} in metres (only {@code E_BANK = clamp(D + 1, 2, 6)})
     * @param held      the bankfull plain {@code grade(r,t) + 1}, metres
     * @param slope     reach slope {@code S}, metres per block
     * @param phi       sediment supply ratio {@code Phi} (RT-3)
     * @param uplift    uplift on the scale of the design's {@code S5(uplift/70)}
     * @param order     stream order (maturity term)
     * @param incision  the incised depth {@code I} of the reach in metres; see the class comment: NOT {@code reliefKeep}
     */
    public record Station(double width, double halfWidth, double depth, double held, double slope, double phi, double uplift,
            double order, double incision) {
        public Station {
            if (!(width > 0) || !(halfWidth > 0) || !(depth >= 0) || !Double.isFinite(held) || !(slope >= 0) || !(phi >= 0)
                    || !(uplift >= 0) || !(order >= 0) || !(incision >= 0) || Double.isInfinite(width) || Double.isInfinite(halfWidth)
                    || Double.isInfinite(depth) || Double.isInfinite(slope) || Double.isInfinite(phi) || Double.isInfinite(uplift)
                    || Double.isInfinite(order) || Double.isInfinite(incision))
                throw new IllegalArgumentException("invalid valley-floor station: " + width + " " + halfWidth + " " + depth + " " + held + " "
                        + slope + " " + phi + " " + uplift + " " + order + " " + incision);
        }
    }

    /**
     * One side of one station.
     *
     * @param f     {@code F}: the floor's half width from the reach line, blocks (at least the half width)
     * @param eMax  the tallest bank the floor took in, metres (0 when the walk ended at the bank)
     * @param swale the deepest ground below the plain inside the floor, metres ({@code max(0, held - min u)})
     * @param stop  why the walk ended
     */
    public record Side(double f, double eMax, double swale, Stop stop) {}

    /** Both sides of one station and the aggradation share. */
    public record StationFloor(Side left, Side right, double phiShare) {}

    /** A whole reach: per station, both sides, raw ({@link #stations}) or smoothed along the stations ({@link #reach}). */
    public record ReachFloor(double[] fLeft, double[] fRight, double[] eMaxLeft, double[] eMaxRight, double[] swaleLeft,
            double[] swaleRight, Stop[] stopLeft, Stop[] stopRight, double[] phiShare) {}

    // ---- the terms ----------------------------------------------------------------------------------------------------

    /** {@code Lam}: graded reaches spend sideways, steep ones down; supply covers the bed; uplift keeps a reach incising. */
    public static double lam(double slope, double phi, double uplift, double order) {
        return (1 - RiverMath.smooth((slope - .002) / .018)) * (.35 + .65 * RiverMath.smooth(phi / .5))
                * (1 - .6 * RiverMath.smooth(uplift / 70)) * RiverMath.clamp(.7 + .1 * order, .8, 1.15);
    }

    /** A bounded calibration of accumulated bank work, in blocks. Source geometry still decides the realised width. */
    public static double migrationRoom(Station st) {
        double established=RiverMath.smooth((st.width()-8)/24);
        return MIGRATION_WIDTHS*st.width()*established*lam(st.slope(),st.phi(),st.uplift(),st.order());
    }

    /** {@code E_BANK = clamp(D + 1, 2, FLOOD_RISE)}: the bankfull flood band, metres. */
    public static double eBank(double depth) {
        return RiverMath.clamp(depth + 1, E_BANK_MIN, FLOOD_RISE);
    }

    /** The walk step at distance {@code x}: {@code clamp(round(W / 2), 2, 8)} out to {@code h + 24 W}, then 8 blocks. */
    public static double step(double width, double halfWidth, double x) {
        if (x >= halfWidth + STEP_FAR_W * width) return STEP_MAX;
        return RiverMath.clamp(Math.round(width / 2), STEP_MIN, STEP_MAX);
    }

    /** The aggradation share {@code clamp((Phi - .3)/.5, 0, 1)}: high-supply reaches fill their floor, never flat (3.3). */
    public static double phiShare(double phi) {
        return RiverMath.clamp((phi - .3) / .5, 0, 1);
    }

    // ---- the walk -----------------------------------------------------------------------------------------------------

    /** One side of one station with the production {@code R_LV}. */
    public static Side walk(Station st, Section section, ValleyFloorOptions opt) {
        return walk(st, section, opt, R_LV);
    }

    /**
     * One side of one station with an explicit lateral-to-vertical ratio (tests and tools; production code uses
     * {@link #walk(Station, Section, ValleyFloorOptions)}, which is the frozen {@link #R_LV}).
     */
    public static Side walk(Station st, Section section, ValleyFloorOptions opt, double rLv) {
        if (!(rLv >= 0) || Double.isInfinite(rLv)) throw new IllegalArgumentException("rLv must be finite and >= 0: " + rLv);
        double h = st.halfWidth(), held = st.held(), w = st.width();
        double lam = lam(st.slope(), st.phi(), st.uplift(), st.order());
        double lInc = rLv * lam * st.incision();
        var room = new RoomScan(st, opt, lInc);
        double bankErod = Math.max(section.erodibility(h), 1e-9);
        double cost = 0, eMax = 0, minU = Double.POSITIVE_INFINITY;
        boolean risen = false;
        double x = h;
        Stop stop;
        while (true) {
            if (x >= room.limit) room.ensure(section, x, cost);
            double u = section.ground(x), e = Math.max(0, u - held);
            Cover cover = section.cover(x);
            if (cover == Cover.SEA) {stop = Stop.SEA; break;}
            if (cover == Cover.NEIGHBOUR) {stop = Stop.NEIGHBOUR; break;}
            if (e > opt.eMax()) {stop = Stop.WALL; break;}
            if (u > held + DIVIDE_MARGIN) risen = true;
            if ((risen && u < held - DIVIDE_MARGIN) || !section.drains(x)) {stop = Stop.DIVIDE; break;}
            if (x >= room.limit) {stop = room.reason(); break;}
            double stp = step(w, h, x);
            double b = Math.max(section.erodibility(x) / bankErod, 1e-3);
            cost += stp * e / b;
            if (cost > room.limit * opt.hRef()) {
                room.ensure(section, x, cost);
                if (cost > room.limit * opt.hRef()) {stop = Stop.COST; break;}
            }
            eMax = Math.max(eMax, e);
            minU = Math.min(minU, u);
            x += stp;
        }
        double swale = Double.isInfinite(minU) ? 0 : Math.max(0, held - minU);
        return new Side(Math.min(x, room.limit), eMax, swale, stop);
    }

    /**
     * Deposit and bank room can only increase as their scans advance. A partial limit
     * therefore suffices while the point is strictly inside it and the work fits its
     * budget. Resume on either boundary, including ties in extent so the final stop
     * reason is known. If a wall, divide or water ends the walk first, the unvisited
     * tail cannot affect either the clipped width or any earlier cost decision.
     */
    private static final class RoomScan {
        private final ValleyFloorOptions opt;
        private final double h, w, held, eBank, lMigration, lInc;
        private double next, lDep, lBank, limit;
        private boolean depEnded, bankEnded, bankReach;

        RoomScan(Station st, ValleyFloorOptions opt, double lInc) {
            this.opt = opt;
            h = st.halfWidth();
            w = st.width();
            held = st.held();
            eBank = eBank(st.depth());
            lMigration = migrationRoom(st);
            this.lInc = lInc;
            next = h;
            updateLimit();
        }

        private double room() {
            return Math.max(lMigration, Math.max(lInc, Math.max(lDep, lBank)));
        }

        private void updateLimit() {
            limit = Math.max(h, Math.min(opt.lfCap(), h + room()));
        }

        // Keep the original x += step sequence, even when the walk skips ahead of this scan.
        void ensure(Section section, double x, double cost) {
            while ((x >= limit || cost > limit * opt.hRef()) && next - h < opt.lfCap() && (!depEnded || !bankEnded)) {
                double stp = step(w, h, next);
                if (!depEnded) {
                    if (section.deposit(next) >= DEP_MIN) lDep = next - h + stp;
                    else depEnded = true;
                }
                if (!bankEnded) {
                    if (next - h >= REACH_W * w) {bankEnded = true; bankReach = true;}
                    else if (Math.max(0, section.ground(next) - held) > eBank) bankEnded = true;
                    else lBank = Math.min(next - h + stp, REACH_W * w);
                }
                next += stp;
                updateLimit();
            }
        }

        Stop reason() {
            if (opt.lfCap() < h + room()) return Stop.CAP;
            if (bankReach && lBank >= Math.max(lMigration, Math.max(lInc, lDep))) return Stop.REACH;
            return Stop.LMAX;
        }
    }

    /** Both sides of one station and the aggradation share, production {@code R_LV}. */
    public static StationFloor station(Station st, Section left, Section right, ValleyFloorOptions opt) {
        return new StationFloor(walk(st, left, opt), walk(st, right, opt), phiShare(st.phi()));
    }

    // ---- along the stations -------------------------------------------------------------------------------------------

    /**
     * Smooths {@code F} along the stations of one reach side: the 1-2-3-2-1 kernel (renormalised at the ends), then
     * {@code |F(k+1) - F(k)| <= SMOOTH_SLOPE * spacing} by lowering the higher neighbour (the smoothing never claims more room than
     * a neighbouring station's ground gave beyond what the slope limit allows), then {@code F >= h}. The slope bound is exact when
     * {@code h} itself changes by less than the limit between stations, which channel widths do.
     *
     * @param spacing the distance between stations in blocks
     */
    public static double[] smoothStations(double[] f, double[] halfWidth, double spacing) {
        int n = f.length;
        if (halfWidth.length != n) throw new IllegalArgumentException("one half width per station");
        if (!(spacing > 0)) throw new IllegalArgumentException("spacing must be > 0: " + spacing);
        double[] out = new double[n];
        for (int k = 0; k < n; k++) {
            double sum = 0, weight = 0;
            for (int j = -2; j <= 2; j++) {
                int i = k + j;
                if (i < 0 || i >= n) continue;
                sum += KERNEL[j + 2] * f[i];
                weight += KERNEL[j + 2];
            }
            out[k] = sum / weight;
        }
        double c = SMOOTH_SLOPE * spacing;
        for (int k = 1; k < n; k++) out[k] = Math.min(out[k], out[k - 1] + c);
        for (int k = n - 2; k >= 0; k--) out[k] = Math.min(out[k], out[k + 1] + c);
        for (int k = 0; k < n; k++) out[k] = Math.max(out[k], halfWidth[k]);
        return out;
    }

    /** The raw walk of every station of a reach (no smoothing). {@code left[k]} and {@code right[k]} belong to {@code st[k]}. */
    public static ReachFloor stations(Station[] st, Section[] left, Section[] right, ValleyFloorOptions opt) {
        int n = st.length;
        if (left.length != n || right.length != n) throw new IllegalArgumentException("one section per station and side");
        var r = new ReachFloor(new double[n], new double[n], new double[n], new double[n], new double[n], new double[n], new Stop[n],
                new Stop[n], new double[n]);
        for (int k = 0; k < n; k++) {
            Side l = walk(st[k], left[k], opt), rr = walk(st[k], right[k], opt);
            r.fLeft()[k] = l.f(); r.fRight()[k] = rr.f();
            r.eMaxLeft()[k] = l.eMax(); r.eMaxRight()[k] = rr.eMax();
            r.swaleLeft()[k] = l.swale(); r.swaleRight()[k] = rr.swale();
            r.stopLeft()[k] = l.stop(); r.stopRight()[k] = rr.stop();
            r.phiShare()[k] = phiShare(st[k].phi());
        }
        return r;
    }

    /** A whole reach: the walk of every station, then {@code F} smoothed along the stations on each side (3.2 last lines). */
    public static ReachFloor reach(Station[] st, Section[] left, Section[] right, double spacing, ValleyFloorOptions opt) {
        ReachFloor raw = stations(st, left, right, opt);
        double[] h = new double[st.length];
        for (int k = 0; k < h.length; k++) h[k] = st[k].halfWidth();
        return new ReachFloor(smoothStations(raw.fLeft(), h, spacing), smoothStations(raw.fRight(), h, spacing), raw.eMaxLeft(),
                raw.eMaxRight(), raw.swaleLeft(), raw.swaleRight(), raw.stopLeft(), raw.stopRight(), raw.phiShare());
    }
}
