package org.realisticworldgen.planet;

import java.util.HashMap;
import java.util.Map;

/**
 * Passive animals run from a tornado that is closing on them (SEVERE-VORTICES-V2 5.5, task SV-6c). Pure: the server adapter
 * ({@code fabric/StormAnimalFlee}) reads the animals and starts the path.
 *
 * <p>An animal within {@code 4 rc + 24} blocks of the axis of a tornado that is closing on it runs to a point 16 blocks
 * farther from the axis at speed 1.4; at most 8 path searches per tick per level; one mob re-plans at most every 40 ticks.
 */
public final class StormAnimalFleePolicy {
    private StormAnimalFleePolicy() {}

    public static final double EXTRA_DISTANCE = 16, SPEED = 1.4;
    public static final int SEARCHES_PER_LEVEL_TICK = 8, REPLAN_TICKS = 40;

    /** The flee range from the axis: {@code 4 rc + 24} blocks. */
    public static double range(double rc) {
        return 4 * rc + 24;
    }

    /**
     * Whether the animal flees: inside the range and the tornado is closing on it (its velocity has a positive component
     * toward the animal). {@code (dx, dz)} is animal minus axis; {@code (vx, vz)} the tornado's velocity.
     */
    public static boolean flees(double dx, double dz, double vx, double vz, double rc) {
        double r = Math.hypot(dx, dz);
        if (!(rc > 0) || r > range(rc)) return false;
        if (r < 1e-6) return true;
        return (vx * dx + vz * dz) / r > 0;
    }

    /** The point 16 blocks farther from the axis along the ray from the axis through the animal ({@code {x, z}}, world). */
    public static double[] target(double ax, double az, double cx, double cz) {
        double dx = ax - cx, dz = az - cz, r = Math.hypot(dx, dz);
        double ux = r > 1e-6 ? dx / r : 1, uz = r > 1e-6 ? dz / r : 0;
        return new double[] {ax + ux * EXTRA_DISTANCE, az + uz * EXTRA_DISTANCE};
    }

    /** Per-level path-search budget and per-mob re-plan timers. */
    public static final class Budget {
        private final Map<Object, Long> lastPlan = new HashMap<>();
        private int searches;
        private long tick = Long.MIN_VALUE;

        public void beginTick(long gameTick) {
            if (gameTick == tick) return;
            tick = gameTick;
            searches = 0;
            lastPlan.values().removeIf(t -> gameTick - t > 4L * REPLAN_TICKS);
        }

        /** Takes one search for this mob, or false when it re-planned under 40 ticks ago or the level has used its 8. */
        public boolean trySearch(Object mob) {
            if (searches >= SEARCHES_PER_LEVEL_TICK) return false;
            Long last = lastPlan.get(mob);
            if (last != null && tick - last < REPLAN_TICKS) return false;
            lastPlan.put(mob, tick);
            searches++;
            return true;
        }

        public void clear() {
            lastPlan.clear();
            searches = 0;
        }
    }
}
