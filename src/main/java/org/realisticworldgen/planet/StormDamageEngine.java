package org.realisticworldgen.planet;

import java.util.Arrays;

/**
 * One tornado's regrowable damage pass for one tick (SEVERE-VORTICES-V2 4.1 and 4.4), pure over a world facade. The server
 * adapter ({@code fabric/StormBlockDamageService}) supplies the world and applies the changes; every rule lives here so a unit
 * test runs the same code the game does.
 *
 * <p>A tornado samples {@link StormDamagePolicy#samples} columns of its damage disc statelessly and uniformly in area, sorts
 * them by radius so the change budget is spent core first, and for each column with a local wind of at least 33 m/s
 * scours the grass the column walk found, and (level 2 and up) removes the tufts on a scoured column. No
 * block is ever removed at level 1.
 */
public final class StormDamageEngine {
    private StormDamageEngine() {}

    /** A column the engine can damage: the walk facade plus the attachment hosts. */
    public interface DamageColumn extends StormColumnWalk.Column {

        /** Whether the block at {@code y} hosts a weather cover, surface coating or icicle root (tearing it would drop that entry): skipped. */
        boolean hostsAttachment(int y);
    }

    /** The world: a column at block {@code (x, z)}, or null where its chunk is not loaded. */
    public interface World {
        DamageColumn column(int x, int z);
    }

    /** What a change is. */
    public enum Type { SCOUR, TUFT }

    /** Applies one change and answers whether it took effect (a refusal costs no budget). {@code value} is unused (0). */
    public interface Sink {
        boolean apply(Type type, int x, int y, int z, int value);
    }

    /** One tornado for one pass: peak wind with presence applied, its geometry and motion, and the level's keeper seed. */
    public record Shot(long id, double cx, double cz, double vPeak, double rc, int sense, double presence, double tx, double tz,
                       double bx, double bz, long seed, StormDamagePolicy.Keeper keeper) {
        public double wind(double dx, double dz) {
            return StormDamagePolicy.tornadoWind(dx, dz, vPeak, rc, sense, presence, tx, tz, bx, bz);
        }
    }

    /** Reusable buffers: one per service, not shared between threads. */
    public static final class Scratch {
        final double[] off = new double[3];
        final double[] dx = new double[StormDamagePolicy.K_MAX], dz = new double[StormDamagePolicy.K_MAX];
        final long[] order = new long[StormDamagePolicy.K_MAX];
        final StormColumnWalk.Result walk = new StormColumnWalk.Result();
        /** Columns evaluated in the last pass (a meter for tests and the cost gate). */
        public int evaluated;
    }

    /**
     * Runs one pass. {@code damageLevel} is the {@code storm_block_damage} rule (1 or more), {@code maxChanges} the room left in
     * the tornado's and the level's change budget. Returns the number of changes applied.
     */
    public static int run(World world, Shot s, long tick, int damageLevel, int maxChanges, Sink sink, Scratch sc) {
        sc.evaluated = 0;
        if (damageLevel < 1 || maxChanges <= 0) return 0;
        double rDmg = StormDamagePolicy.damageRadius(s.vPeak(), s.rc());
        if (!(rDmg > 0)) return 0;
        int k = StormDamagePolicy.samples(rDmg);
        for (int i = 0; i < k; i++) {
            StormDamagePolicy.sampleOffset(s.id(), tick, i, rDmg, sc.off);
            sc.dx[i] = sc.off[0];
            sc.dz[i] = sc.off[1];
            sc.order[i] = ((long) (sc.off[2] * 1024.0) << 16) | i;
        }
        Arrays.sort(sc.order, 0, k);
        int applied = 0;
        for (int n = 0; n < k && applied < maxChanges; n++) {
            int i = (int) (sc.order[n] & 0xFFFF);
            double dx = sc.dx[i], dz = sc.dz[i];
            double wind = s.wind(dx, dz);
            if (wind < StormDamagePolicy.DAMAGE_FROM) continue;
            int x = (int) Math.floor(s.cx() + dx), z = (int) Math.floor(s.cz() + dz);
            DamageColumn col = world.column(x, z);
            if (col == null) continue;
            sc.evaluated++;
            applied += column(col, s, x, z, wind, damageLevel, maxChanges - applied, sink, sc.walk);
        }
        return applied;
    }

    /** One column at a known wind: scour, tufts. Public so tests can evaluate a single column. */
    public static int column(DamageColumn col, Shot s, int x, int z, double wind, int damageLevel, int room, Sink sink,
                             StormColumnWalk.Result walk) {
        StormColumnWalk.walk(col, walk);
        int applied = 0;
        if (applied < room && walk.hasGrass() && !col.hostsAttachment(walk.grassY)) {
            boolean keeper = StormDamagePolicy.keeper(s.keeper(), s.seed(), x, z);
            if (StormDamagePolicy.scours(wind, StormDamagePolicy.columnU(s.id(), x, z), keeper, walk.canopy)
                    && sink.apply(Type.SCOUR, x, walk.grassY, z, 0)) {
                applied++;
                if (StormDamagePolicy.level2(damageLevel)) {
                    for (int y = walk.grassY + 1; applied < room && y <= walk.grassY + 2; y++) {
                        if (col.kindAt(y) != StormColumnWalk.Kind.TUFT) break;
                        if (sink.apply(Type.TUFT, x, y, z, 0)) applied++;
                    }
                }
            }
        }
        return applied;
    }
}
