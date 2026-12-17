package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.RankineProfile;
import org.realisticworldgen.planet.atmosphere.VortexParams;

/**
 * The pure rules of storm block damage (SEVERE-VORTICES-V2 4.1 and 4.4, V1 2.3): the local tornado wind per column, which
 * columns a tornado evaluates (stateless, uniform in area), the grass scour table, the keeper columns, the budgets, and the
 * destructive-break rules of levels 2 and 3. No Minecraft types, so qcheck tests every number.
 *
 * <p>Every decision is a hash of the tornado id and the block (or column), so a revisit gives the same answer (idempotent) and a
 * stronger wind never gives a lighter result for the same block.
 */
public final class StormDamagePolicy {
    private StormDamagePolicy() {}

    // ---------------------------------------------------------------------------------------------------- constants

    /** Below this local wind (m/s) a tornado changes nothing (the EF0 floor). */
    public static final double DAMAGE_FROM = 33;
    /** The wind (m/s) from which every scoured-grass column goes (the table below), and the EF3 floor. */
    public static final double ALL_SCOURED_FROM = 50, EF3_FROM = 61;
    /** Regrowable changes per tornado per tick. */
    public static final int PER_TORNADO_TICK = 60;
    /** Default of the per-level nature budget (the {@code storm_nature_budget} rule). */
    public static final int NATURE_BUDGET_DEFAULT = 120;
    /** A tornado within this many blocks of a player damages (regrowable level). */
    public static final double PLAYER_RANGE = 384;
    /** Column samples per tornado per tick: {@code K = clamp(3 r_dmg, 128, 512)}. */
    public static final int K_MIN = 128, K_MAX = 512;
    /** Destructive break samples per tornado per tick, and how far below the surface a column is searched. */
    public static final int BREAK_SAMPLES = 48, BREAK_DEPTH = 6;
    /** Chance that a block about to break survives one pass (V1: a 0.25 random survival). */
    public static final double BREAK_SURVIVAL = 0.25;
    /** Item drops per second per level. */
    public static final int DROPS_PER_SECOND = 8;
    /** Chance that a destructive break drops its item. */
    public static final double DROP_CHANCE = 0.10;
    /** V1 2.3 caps kept by V2 4.4: at most this many destructive breaks per tick per level, and this many in a tornado's life. */
    public static final int BREAKS_PER_TICK = 2, BREAKS_PER_TORNADO = 600;
    /** Destructive breaks happen only within this many blocks of a player (V1's entity-ticking range, not the 384 funnel range). */
    public static final double BREAK_RANGE = 128;
    /** A tornado that has not been seen for this many ticks is forgotten by the lifetime break counter. */
    public static final long BREAK_COUNTER_FORGET_TICKS = 1200;

    /** True when a block at this horizontal offset from a player may be broken (square distance, no sqrt). */
    public static boolean inBreakRange(double dx, double dz) {
        return dx * dx + dz * dz <= BREAK_RANGE * BREAK_RANGE;
    }


    private static final long SALT_COL = 0x70AD0C0151DEL, SALT_SAMPLE = 0x3C6EF372FE94F82BL,
            SALT_KEEP = 0x1D8E4E27C47D124FL, SALT_NOISE = 0x2545F4914F6CDD1DL, SALT_BREAK = 0x7A5C0DE5B7EAC5L;

    // ---------------------------------------------------------------------------------------------------- hashing

    /** SplitMix64 finaliser. */
    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** A uniform value in [0,1) from a hash. */
    public static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** One position as a hash input (collision-free for |x|, |z| under 2^25 and y in 12 bits). */
    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    // ---------------------------------------------------------------------------------------------------- wind

    /**
     * The local tornado wind magnitude (m/s) at offset {@code (dx, dz)} from the wobbled centre, exactly the sampler's
     * (vortex field {@code tornado}): Rankine tangential plus inflow of {@code vPeak = vmax * presence}, plus the travel
     * wind {@code (tx, tz)} the storm drags along (m/s, already scaled by {@code 1 / AtmosMotion.scale()}) times presence and the
     * taper {@code carry}, plus the base wind {@code (bx, bz)}, scaled down to at most the wind cap.
     */
    public static double tornadoWind(double dx, double dz, double vPeak, double rc, int sense, double presence,
                                     double tx, double tz, double bx, double bz) {
        double[] w = RankineProfile.surfaceWind(dx, dz, vPeak, rc, sense, 0, 0);
        double r = StrictMath.sqrt(dx * dx + dz * dz);
        double carry = 1 - AtmosMath.smooth(r / (RankineProfile.TAPER_END_RC * rc));
        double wx = w[0] + tx * presence * carry + bx, wz = w[1] + tz * presence * carry + bz;
        double m = Math.hypot(wx, wz);
        return m > VortexParams.WIND_CAP ? VortexParams.WIND_CAP : m;
    }

    /** The radius within which a tornado of peak wind {@code vPeak} reaches {@link #DAMAGE_FROM}: {@code rc (v/33)^(1/0.6)}, held to the 12 rc taper. */
    public static double damageRadius(double vPeak, double rc) {
        if (!(vPeak > DAMAGE_FROM) || !(rc > 0)) return 0;
        return Math.min(RankineProfile.damagingRadius(vPeak, rc, DAMAGE_FROM), RankineProfile.TAPER_END_RC * rc);
    }

    /** {@code K = clamp(3 r_dmg, 128, 512)} column samples per tornado per tick. */
    public static int samples(double rDmg) {
        return (int) Math.clamp(Math.round(3 * rDmg), K_MIN, K_MAX);
    }

    /**
     * Sample {@code i} of a tornado at a tick, stateless and UNIFORM in area: {@code r = r_dmg sqrt(u)}, {@code theta} uniform.
     * Writes {@code {dx, dz, r}} into {@code out} (length 3).
     */
    public static void sampleOffset(long tornadoId, long tick, int i, double rDmg, double[] out) {
        long h = mix(tornadoId * 0x9E3779B97F4A7C15L + tick * 0xC2B2AE3D27D4EB4FL + i * 0x165667B19E3779F9L + SALT_SAMPLE);
        double u1 = unit(h), u2 = unit(mix(h ^ 0xD6E8FEB86659FD93L));
        double r = rDmg * Math.sqrt(u1), th = 2 * Math.PI * u2;
        out[0] = r * Math.cos(th);
        out[1] = r * Math.sin(th);
        out[2] = r;
    }

    // ---------------------------------------------------------------------------------------------------- leaves and grass

    private static double smooth(double x) {
        double t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Probability that a non-keeper open grass column is scoured at a local wind (4.1 table): 0 below 33, 0.15 to 0.50 to 49.9, 0.85 EF2, 1.0 from 61. */
    public static double scourProbability(double wind) {
        if (!(wind >= DAMAGE_FROM)) return 0;
        if (wind >= EF3_FROM) return 1.0;
        if (wind >= ALL_SCOURED_FROM) return 0.85;
        return 0.15 + 0.35 * smooth((wind - DAMAGE_FROM) / 17);
    }


    /** The hashed uniform of a grass column for one tornado. */
    public static double columnU(long tornadoId, int x, int z) {
        return unit(mix(tornadoId * 0x9E3779B97F4A7C15L ^ mix(key(x, 0, z) ^ SALT_COL)));
    }


    /** Whether a column is scoured: not a keeper, not under a canopy, and the hashed draw is under the table's probability. */
    public static boolean scours(double wind, double u, boolean keeper, boolean canopy) {
        return !keeper && !canopy && u < scourProbability(wind);
    }





    // ---------------------------------------------------------------------------------------------------- keepers

    /** Which keeper rule spares grass. */
    public enum Keeper {
        /** One hashed column per aligned 2x2 cell (25% kept, a fine even speckle). */
        A,
        /** Clumped: every column where a 7-block value noise is in its top 20% by area, PLUS the A keepers (about 40% kept; the default, section 10). */
        B
    }

    /** The default keeper rule (section 10: B, because the even one-in-four speckle at EF3 is the look this user rejects). */
    public static final Keeper DEFAULT_KEEPER = Keeper.B;
    /** The 7-block noise value above which a column is kept by rule B (set so about 20% of columns pass). */
    public static final double B_NOISE_THRESHOLD = 0.70;
    /** The B noise lattice spacing in blocks. */
    public static final int B_SCALE = 7;

    /** The A keeper: the one column of each aligned 2x2 cell that no storm ever scours. */
    public static boolean keeperA(long seed, int x, int z) {
        long h = mix(seed ^ SALT_KEEP ^ ((x >> 1) * 0x9E3779B97F4A7C15L) ^ (z >> 1));
        return (h & 3) == ((x & 1) | ((z & 1) << 1));
    }

    /** The smooth 7-block value noise in [0,1] that rule B thresholds. */
    public static double keeperNoise(long seed, int x, int z) {
        int gx = Math.floorDiv(x, B_SCALE), gz = Math.floorDiv(z, B_SCALE);
        double fx = (x - gx * (double) B_SCALE) / B_SCALE, fz = (z - gz * (double) B_SCALE) / B_SCALE;
        double sx = fx * fx * (3 - 2 * fx), sz = fz * fz * (3 - 2 * fz);
        double a = lattice(seed, gx, gz), b = lattice(seed, gx + 1, gz), c = lattice(seed, gx, gz + 1), d = lattice(seed, gx + 1, gz + 1);
        return (a + (b - a) * sx) * (1 - sz) + (c + (d - c) * sx) * sz;
    }

    private static double lattice(long seed, int gx, int gz) {
        return unit(mix(seed ^ SALT_NOISE ^ ((long) gx * 0x9E3779B97F4A7C15L) ^ ((long) gz * 0xC2B2AE3D27D4EB4FL)));
    }

    /** Whether the column is a keeper under the rule: never scoured by any storm (independent of the tornado). */
    public static boolean keeper(Keeper rule, long seed, int x, int z) {
        if (keeperA(seed, x, z)) return true;
        return rule == Keeper.B && keeperNoise(seed, x, z) > B_NOISE_THRESHOLD;
    }

    // ---------------------------------------------------------------------------------------------------- levels 2 and 3

    /** What a destructive candidate is. */
    public enum BreakClass {
        /** Not breakable at any level. */
        NONE,
        /** Crops and saplings (level 2). */
        CROP_SAPLING,
        /** Glass, panes, wool, carpet, fences, torches, lanterns, flower pots (level 2). */
        LIGHT_SET,
        /** The {@code tornado_breakable} tag (level 3). */
        TAGGED
    }

    /** The first damage level at which a class may break. */
    public static int minLevel(BreakClass c) {
        return switch (c) {
            case NONE -> Integer.MAX_VALUE;
            case CROP_SAPLING, LIGHT_SET -> 2;
            case TAGGED -> 3;
        };
    }

    /** V1's {@code Vbreak = 29 + 14 hardness}, m/s: leaves and glass break from 33, wool from 40, planks and logs from 57. */
    public static double vbreak(double hardness) {
        return 29 + 14 * hardness;
    }

    /** The deny rule that is code, not data: a block entity, or a hardness under 0 (unbreakable) or over 5, never breaks. */
    public static boolean breakDenied(double hardness, boolean blockEntity) {
        return blockEntity || hardness < 0 || hardness > 5;
    }

    /**
     * Whether a destructive candidate breaks: the class is allowed at this level, it is not denied, the wind is at its
     * {@code Vbreak}, and it does not draw the one-in-four survival.
     */
    public static boolean breaks(BreakClass cls, int level, double hardness, boolean blockEntity, double wind, double survivalU) {
        if (level < minLevel(cls) || breakDenied(hardness, blockEntity)) return false;
        return wind >= vbreak(hardness) && survivalU >= BREAK_SURVIVAL;
    }

    /** The hashed draw of one candidate block for the survival test. */
    public static double breakU(long tornadoId, int x, int y, int z) {
        return unit(mix(tornadoId * 0x9E3779B97F4A7C15L ^ mix(key(x, y, z) ^ SALT_BREAK)));
    }

    /** Whether a position is inside the overworld's spawn protection square (the dedicated server's radius; 0 or less means none). */
    public static boolean inSpawnProtection(int x, int z, int spawnX, int spawnZ, int radius) {
        return radius > 0 && Math.max(Math.abs(x - spawnX), Math.abs(z - spawnZ)) <= radius;
    }

    /** Whether the damage level reaches the second tier: persistent-leaf tearing and tuft removal (behind griefing and spawn protection). */
    public static boolean level2(int level) {
        return level >= 2;
    }
}
