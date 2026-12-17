package org.realisticworldgen.planet.riverform;

import java.util.Arrays;
import java.util.Locale;

/**
 * VF-0 (RIVER-TYPES-V2 3.5): the pure counting rules of the room census. Nothing in generation calls it; the planet-reading half is
 * {@code planet.RoomCensus}, the gate arithmetic is {@link #verdict}. Every rule here is a line of the 3.5 table, so a test pins
 * each one and breaking the rule breaks the test.
 *
 * <p>Width classes are the ones of the STOP row: W at most 6, 6 to 20, more than 20 blocks. A station is "room" for a meander
 * when {@code rho >= rho_need(K) + 2}; a side that stopped on the safety CAP never counts (the cap set the room, not the ground),
 * and a side that stopped on REACH (the ground stayed inside the bankfull band out to 20 W) counts as room.
 */
public final class RoomStats {
    private RoomStats() {}

    /** The STOP row's names, indexed by {@link #widthClass}. */
    public static final String[] CLASS_NAMES = {"W<=6", "W6-20", "W>20"};
    /** 3.5 STOP bar: CAP at most this share of stations, else the gate is void. */
    public static final double CAP_BAR = .05;
    /** 3.5 ROOM_M bar (MEDIUM and LARGE) and the M_fp' bar of the wave-3 GO. */
    public static final double ROOM_M_BAR = .30, MFP_BAR = .25;
    /** 3.5 ROOM_S bar on every preset (RT-25a GO). */
    public static final double ROOM_S_BAR = .30;
    /** 3.5 FLOOR_LAND bar by preset: SMALL, then MEDIUM and LARGE. */
    public static final double FLOOR_LAND_BAR_SMALL = .08, FLOOR_LAND_BAR_BIG = .12;
    /** 3.5 MERGE bar, CUT bars (p95 metres, share of floor cells lowered more than {@link #CUT_DEEP}), ISOL bar. */
    public static final double MERGE_BAR = .01, CUT_P95_BAR = 20, CUT_SHARE_BAR = .15, CUT_DEEP = 10, ISOL_BAR = .02;
    /** A floor cell counts as PLANED when the surface is lowered by more than this, metres (3.3 {@code planed[k]}). */
    public static final double PLANED_MIN = 1;

    /** 0 for W at most 6, 1 for 6 to 20, 2 above. */
    public static int widthClass(double w) {
        return w <= 6 ? 0 : w <= 20 ? 1 : 2;
    }

    private static boolean isCap(ValleyFloorLaw.Stop s) {
        return s == ValleyFloorLaw.Stop.CAP;
    }

    /** ROOM_M: {@code rho >= rho_need(K_t) + 2}, and neither side stopped on CAP. */
    public static boolean roomM(double rho, double kt, ValleyFloorLaw.Stop left, ValleyFloorLaw.Stop right) {
        return !isCap(left) && !isCap(right) && rho >= RiverTypeLaw.rhoNeed(kt) + 2;
    }

    /** ROOM_S: as {@link #roomM} with {@code K_s}; a REACH stop counts as room, a CAP stop never. */
    public static boolean roomS(double rho, double ks, ValleyFloorLaw.Stop left, ValleyFloorLaw.Stop right) {
        if (isCap(left) || isCap(right)) return false;
        return rho >= RiverTypeLaw.rhoNeed(ks) + 2 || left == ValleyFloorLaw.Stop.REACH || right == ValleyFloorLaw.Stop.REACH;
    }

    /** The share of a stop histogram that is CAP (0 for an empty one). */
    public static double capShare(long[] histogram) {
        long total = Arrays.stream(histogram).sum();
        return total == 0 ? 0 : (double) histogram[ValleyFloorLaw.Stop.CAP.ordinal()] / total;
    }

    /** Whether two reaches meet at a confluence within 1 km: their downstream chains (cells reached within 1 km, each including
     *  the reach's own cell) share a cell. Different reaches only. */
    public static boolean linked(int a, int b, int[] chainA, int[] chainB) {
        if (a == b) return false;
        for (int x : chainA) for (int y : chainB) if (x == y) return true;
        return false;
    }

    /** A weighted sample of floor columns: how far each was lowered (metres) and the area it stands for (blocks squared). */
    public static final class Lowering {
        private double[] value = new double[1024], weight = new double[1024];
        private int n;
        private double total;

        public void add(double lowered, double area) {
            if (!(area > 0) || !Double.isFinite(lowered)) return;
            if (n == value.length) {
                value = Arrays.copyOf(value, 2 * n);
                weight = Arrays.copyOf(weight, 2 * n);
            }
            value[n] = Math.max(0, lowered);
            weight[n++] = area;
            total += area;
        }

        public int samples() {
            return n;
        }

        public double area() {
            return total;
        }

        /** Share of the area lowered by more than {@code metres}. */
        public double shareOver(double metres) {
            double a = 0;
            for (int i = 0; i < n; i++) if (value[i] > metres) a += weight[i];
            return total == 0 ? 0 : a / total;
        }

        /** Area weighted quantile of the lowering among the columns lowered by more than {@code over} metres (NaN if none). */
        public double quantileAmong(double over, double q) {
            int m = 0;
            Integer[] idx = new Integer[n];
            for (int i = 0; i < n; i++) if (value[i] > over) idx[m++] = i;
            if (m == 0) return Double.NaN;
            Integer[] sel = Arrays.copyOf(idx, m);
            Arrays.sort(sel, (x, y) -> Double.compare(value[x], value[y]));
            double sum = 0;
            for (Integer i : sel) sum += weight[i];
            double run = 0;
            for (Integer i : sel) {
                run += weight[i];
                if (run >= q * sum) return value[i];
            }
            return value[sel[m - 1]];
        }
    }

    /** Ordinary quantile of an array (unsorted allowed); NaN when empty. */
    public static double quantile(double[] v, double q) {
        if (v.length == 0) return Double.NaN;
        double[] a = v.clone();
        Arrays.sort(a);
        return a[(int) Math.min(a.length - 1, Math.floor(q * a.length))];
    }

    public static String verdict(double roomMMedium, double roomMLarge, double mfpMedium, double mfpLarge, double capMax) {
        if (Double.isNaN(roomMMedium) || Double.isNaN(roomMLarge) || Double.isNaN(mfpMedium) || Double.isNaN(mfpLarge) || Double.isNaN(capMax))
            return "INCOMPLETE (a number was not measured)";
        if (capMax > CAP_BAR) return String.format(Locale.ROOT, "VOID (CAP %.1f %% of stations is above the %.0f %% bar)", 100 * capMax, 100 * CAP_BAR);
        boolean room = roomMMedium >= ROOM_M_BAR && roomMLarge >= ROOM_M_BAR;
        boolean planner = mfpMedium >= MFP_BAR && mfpLarge >= MFP_BAR;
        if (room && planner) return "GO";
        if (room) return "CURVATURE BINDS (ROOM_M passes, M_fp' fails: RT-12 carries the axis re-fit as its first commit)";
        if (planner) return "ROOM FAILS BUT PLANNER PASSES (the two measures disagree: report both)";
        return "Neither threshold met for confined meanders and wandering channels";
    }
}
