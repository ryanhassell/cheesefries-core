package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.RankineProfile;
import org.realisticworldgen.planet.atmosphere.VortexRec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * What a tornado may lift and how it carries it (SEVERE-VORTICES-V2 section 5, task SV-6). Pure: no Minecraft imports, so
 * every rule is a plain unit test. The server adapter ({@code fabric/VortexEntityEffects}) reads the world, builds the
 * inputs and applies the velocities this class returns.
 *
 * <p>Vector convention as {@link RankineProfile}: x east, z south, a sense of +1 turns counter-clockwise on the map.
 */
public final class TornadoLiftPolicy {
    private TornadoLiftPolicy() {}

    // ------------------------------------------------------------------------------------------------ lift classes (5.1)

    /** Lift class by bounding-box volume. {@code NEVER} is too big or immune. */
    public enum LiftClass { ITEM, SMALL, MEDIUM, LARGE, NEVER }

    /** The {@code Vbb} class limits, m3: below 0.4 small, below 1.6 medium, below 6.0 large, else never. */
    public static final double SMALL_MAX_VBB = 0.4, MEDIUM_MAX_VBB = 1.6, LARGE_MAX_VBB = 6.0;
    /** Local wind that captures each class, m/s. Players are medium by size but keep V1's 45. */
    public static final double ITEM_WIND = 29, SMALL_WIND = 33, MEDIUM_WIND = 40, PLAYER_WIND = 45, LARGE_WIND = 55;
    /** Capture radius in core radii (V1 had 1.2). */
    public static final double CAPTURE_RADIUS_RC = 1.5;
    /** The landspout kind (the V2 record kind 4); it lifts items and small mobs only. */
    public static final int KIND_LANDSPOUT = 4;

    /** {@code width^2 x height}, m3. */
    public static double volume(double width, double height) {
        return width * width * height;
    }

    /** The lift class of an item entity or of a mob of the given bounding box. */
    public static LiftClass classify(boolean item, double width, double height) {
        if (item) return LiftClass.ITEM;
        double v = volume(width, height);
        if (!(v >= 0)) return LiftClass.NEVER;
        if (v < SMALL_MAX_VBB) return LiftClass.SMALL;
        if (v < MEDIUM_MAX_VBB) return LiftClass.MEDIUM;
        if (v < LARGE_MAX_VBB) return LiftClass.LARGE;
        return LiftClass.NEVER;
    }

    /** Wind that captures the class, m/s (infinity for NEVER). */
    public static double threshold(LiftClass cls, boolean player) {
        if (player) return PLAYER_WIND;
        return switch (cls) {
            case ITEM -> ITEM_WIND;
            case SMALL -> SMALL_WIND;
            case MEDIUM -> MEDIUM_WIND;
            case LARGE -> LARGE_WIND;
            case NEVER -> Double.POSITIVE_INFINITY;
        };
    }

    /** Whether a vortex of this record kind may lift this class (cyclones never; landspouts items and small mobs). */
    public static boolean kindAllows(int kind, LiftClass cls, boolean player) {
        if (cls == LiftClass.NEVER) return false;
        return switch (kind) {
            case VortexRec.KIND_TORNADO, VortexRec.KIND_WATERSPOUT, VortexRec.KIND_BAND_TORNADO -> true;
            case KIND_LANDSPOUT -> !player && (cls == LiftClass.ITEM || cls == LiftClass.SMALL);
            default -> false;
        };
    }

    /** The highest orbit height above the ground, blocks: 30, a waterspout 4, a player 10. */
    public static double maxHeight(int kind, boolean player) {
        double h = 30;
        if (kind == VortexRec.KIND_WATERSPOUT) h = Math.min(h, 4);
        if (player) h = Math.min(h, 10);
        return h;
    }

    /** {@code 8 + 0.4 (V - 33)} blocks above ground (V the vortex peak wind), at most {@link #maxHeight}. */
    public static double heightTarget(double vPeak, int kind, boolean player) {
        double h = 8 + 0.4 * (vPeak - 33);
        return Math.clamp(h, 0, maxHeight(kind, player));
    }

    // ------------------------------------------------------------------------------------------------ capture (5.1, 5.4)

    /** The facts that exclude an entity from ever being lifted (V1 2.3 and V2 5.4). */
    public record Traits(boolean player, boolean tamed, boolean named, boolean leashed, boolean armourStand, boolean hanging,
                         boolean ownedItem, boolean experienceOrb, boolean projectile, boolean immuneTag, boolean waterAnimalInWater,
                         boolean creative, boolean spectator, boolean flying, boolean sleeping, boolean hasRiders,
                         boolean isRider) {
        /** A plain mob: nothing excludes it. */
        public static final Traits PLAIN = new Traits(false, false, false, false, false, false, false, false, false, false,
                false, false, false, false, false, false, false);
    }

    /** True when the traits keep the entity out of every lift ({@code playersAllowed} is the game rule). */
    public static boolean excluded(Traits t, boolean playersAllowed) {
        if (t.tamed() || t.named() || t.leashed() || t.armourStand() || t.hanging() || t.ownedItem() || t.experienceOrb()
                || t.projectile() || t.immuneTag() || t.waterAnimalInWater() || t.hasRiders() || t.isRider()) return true;
        if (t.player()) return !playersAllowed || t.creative() || t.spectator() || t.flying() || t.sleeping();
        return false;
    }

    /**
     * One candidate for capture. {@code exposed} is the sky-open test on the {@code MOTION_BLOCKING_NO_LEAVES} heightmap
     * (a roof shelters, a tree does not); {@code holeProtected} is the crouch-in-a-hole rule.
     */
    public record Candidate(LiftClass cls, boolean player, boolean excluded, boolean exposed, boolean holeProtected,
                            boolean coolingDown, int kind, double distance, double rc, double localWind) {}

    /** Whether the candidate is captured: in radius, wind at the class threshold, exposed, allowed, not excluded. */
    public static boolean captured(Candidate c) {
        if (c.excluded() || c.coolingDown() || !c.exposed()) return false;
        if (c.player() && c.holeProtected()) return false;
        if (!kindAllows(c.kind(), c.cls(), c.player())) return false;
        if (!(c.rc() > 0) || !(c.distance() <= CAPTURE_RADIUS_RC * c.rc())) return false;
        return c.localWind() >= threshold(c.cls(), c.player());
    }

    // ------------------------------------------------------------------------------------------------ episode (5.2, 5.3)

    /** Most ticks of orbit: mobs 100, items 60, players 30 (inside V1's 40-tick lift). */
    public static int maxOrbitTicks(LiftClass cls, boolean player) {
        if (player) return PLAYER_ORBIT_TICKS;
        return cls == LiftClass.ITEM ? ITEM_ORBIT_TICKS : MOB_ORBIT_TICKS;
    }

    public static final int MOB_ORBIT_TICKS = 100, ITEM_ORBIT_TICKS = 60, PLAYER_ORBIT_TICKS = 30,
            PLAYER_LIFT_TICKS = 40, PLAYER_AIRBORNE_TICKS = 60, THROWN_TRACK_TICKS = 200;
    /** After a throw the entity cannot be captured again for this long (so a player's airborne counter resets). */
    public static final int COOLDOWN_TICKS = 100, PLAYER_COOLDOWN_TICKS = 200;

    /** Why a captured entity is set free. THROW kinds get the throw impulse; LOST ones are simply let go. */
    public enum Release { NONE, EPISODE_OVER, LEFT_RADIUS, WIND_DROPPED, AIRBORNE_CAP, LOST }

    public static boolean throwsOnRelease(Release r) {
        return r == Release.EPISODE_OVER || r == Release.LEFT_RADIUS || r == Release.WIND_DROPPED || r == Release.AIRBORNE_CAP;
    }

    /**
     * The release rule for one captured entity this tick: episode over, left {@code 1.5 rc}, wind under its threshold, or
     * (players) the V1 lift time of 40 airborne ticks reached.
     */
    public static Release release(LiftClass cls, boolean player, int orbitTicks, int airborneTicks, double distance, double rc,
                                  double localWind) {
        if (orbitTicks >= maxOrbitTicks(cls, player)) return Release.EPISODE_OVER;
        if (player && airborneTicks >= PLAYER_LIFT_TICKS) return Release.AIRBORNE_CAP;
        if (!(distance <= CAPTURE_RADIUS_RC * rc)) return Release.LEFT_RADIUS;
        if (localWind < threshold(cls, player)) return Release.WIND_DROPPED;
        return Release.NONE;
    }

    // ------------------------------------------------------------------------------------------------ orbit and throw (5.2)

    /** A velocity, blocks per tick. */
    public record Velocity(double x, double y, double z) {
        public double horizontal() {
            return Math.hypot(x, z);
        }
    }

    /** The most horizontal speed of an orbit or a throw, blocks per tick (V1); items are thrown at 1.5 times. */
    public static final double MAX_SPEED = 1.2, ITEM_THROW_FACTOR = 1.5, THROW_OUTWARD = 0.4;
    /** Orbit vertical speed cap and gain: {@code min(0.5, 0.04 (target - y))}. */
    public static final double MAX_CLIMB = 0.5, CLIMB_GAIN = 0.04, RADIAL_GAIN = 0.1;

    /** A stable number in [0, 1) hashed from an entity id: the orbit radius and phase of that entity. */
    public static double hash01(int id) {
        int h = id * 0x9E3779B1;
        h ^= h >>> 15;
        h *= 0x85EBCA77;
        h ^= h >>> 13;
        h *= 0xC2B2AE3D;
        h ^= h >>> 16;
        return (h >>> 8) / (double) (1 << 24);
    }

    /** {@code r_o = rc (0.7 + 0.2 h)}: 0.7 rc to 0.9 rc. */
    public static double orbitRadius(double rc, double h) {
        return rc * (0.7 + 0.2 * h);
    }

    /** {@code u_t = min(1, 0.5 Vt(r_o) / 20)} blocks per tick. */
    public static double orbitTangential(double vPeak, double rc, double h) {
        double vt = RankineProfile.tangential(orbitRadius(rc, h), vPeak, rc);
        return Math.min(1.0, 0.5 * vt / 20.0);
    }

    /** The local tornado wind magnitude at an offset from the wobbled centre (without the translation), m/s. */
    public static double localWind(double dx, double dz, double vPeak, double rc, int sense) {
        double[] w = RankineProfile.surfaceWind(dx, dz, vPeak, rc, sense, 0, 0);
        return Math.hypot(w[0], w[1]);
    }

    /**
     * The velocity of an orbiting entity at offset {@code (dx, dz)} from the wobbled centre and {@code yRel} blocks above the
     * ground: tangential {@code u_t} in the vortex sense, radial correction {@code 0.1 (r_o - r)} toward the orbit circle,
     * climb {@code min(0.5, 0.04 (h_target - y))}. Horizontal speed at most {@link #MAX_SPEED}.
     */
    public static Velocity orbit(double dx, double dz, double yRel, double rc, double vPeak, int sense, double h,
                                 double heightTarget) {
        double r = Math.hypot(dx, dz);
        double rx = r > 1e-9 ? dx / r : 1, rz = r > 1e-9 ? dz / r : 0;
        double ro = orbitRadius(rc, h);
        double ut = orbitTangential(vPeak, rc, h);
        double radial = RADIAL_GAIN * (ro - r);
        double vx = sense * ut * rz + radial * rx, vz = -sense * ut * rx + radial * rz;
        double s = Math.hypot(vx, vz);
        if (s > MAX_SPEED) {
            vx *= MAX_SPEED / s;
            vz *= MAX_SPEED / s;
        }
        double vy = Math.clamp(CLIMB_GAIN * (heightTarget - yRel), -MAX_CLIMB, MAX_CLIMB);
        return new Velocity(vx, vy, vz);
    }

    /**
     * The throw: tangential {@code u_t} plus {@link #THROW_OUTWARD} outward, total at most 1.2 blocks per tick (items 1.5
     * times that); the vertical speed is carried over.
     */
    public static Velocity thrown(double dx, double dz, double rc, double vPeak, int sense, double h, double vy, boolean item) {
        double r = Math.hypot(dx, dz);
        double rx = r > 1e-9 ? dx / r : 1, rz = r > 1e-9 ? dz / r : 0;
        double ut = orbitTangential(vPeak, rc, h);
        double vx = sense * ut * rz + THROW_OUTWARD * rx, vz = -sense * ut * rx + THROW_OUTWARD * rz;
        double cap = MAX_SPEED * (item ? ITEM_THROW_FACTOR : 1.0);
        double s = Math.hypot(vx, vz);
        if (s > cap) {
            vx *= cap / s;
            vz *= cap / s;
        }
        return new Velocity(vx, vy, vz);
    }

    // ------------------------------------------------------------------------------------------------ world border (5.2)

    /** Blocks kept between an entity and the border. */
    public static final double BORDER_MARGIN = 2.0;

    /** Clamps a point into the border box less the margin (a box thinner than twice the margin collapses to its middle). */
    public static double[] clampPoint(double x, double z, double minX, double maxX, double minZ, double maxZ) {
        return new double[] {clampAxis(x, minX, maxX), clampAxis(z, minZ, maxZ)};
    }

    private static double clampAxis(double v, double lo, double hi) {
        double a = lo + BORDER_MARGIN, b = hi - BORDER_MARGIN;
        if (a > b) return 0.5 * (lo + hi);
        return Math.clamp(v, a, b);
    }

    /**
     * Clips a velocity so {@code pos + vel} stays inside the border less the margin, per axis. An entity already outside is
     * pulled to the nearest allowed point (the service releases such entities instead of capturing them).
     */
    public static Velocity clipToBorder(double x, double z, Velocity v, double minX, double maxX, double minZ, double maxZ) {
        double[] p = clampPoint(x + v.x(), z + v.z(), minX, maxX, minZ, maxZ);
        return new Velocity(p[0] - x, v.y(), p[1] - z);
    }

    // ------------------------------------------------------------------------------------------------ fall (5.2)

    /** Vanilla fall damage for a fall distance with the default safe distance of 3 (before armour and effects). */
    public static double fallDamage(double fallDistance) {
        return Math.max(0, Math.ceil(fallDistance - 3.0));
    }

    /** The most fall distance a passive mob may carry into a landing: {@code 3 + 0.5 maxHealth}, so the landing costs half. */
    public static double passiveFallCap(double maxHealth) {
        return 3.0 + 0.5 * Math.max(0, maxHealth);
    }

    /**
     * The fall distance a passive thrown mob keeps at the end of a tick: the cap less the next tick's drop {@code max(0, -vy)},
     * so the landing tick cannot add its way past it. Never raises the value.
     */
    public static double clampFallDistance(double fallDistance, double maxHealth, double vy) {
        double limit = passiveFallCap(maxHealth) - Math.max(0, -vy) - 0.01;
        return Math.min(fallDistance, Math.max(0, limit));
    }

    // ------------------------------------------------------------------------------------------------ caps and sounds (5.5, 5.6)

    public static final int NEW_PER_TORNADO_TICK = 32, ACTIVE_PER_TORNADO = 48, NEW_PER_LEVEL_TICK = 64, ACTIVE_PER_LEVEL = 96,
            SOUND_TORNADO_INTERVAL_TICKS = 10, SOUND_PER_LEVEL_TICK = 4, FALL_MARKS_PER_LEVEL = 128;

    /** The per-level counters of captures, sounds and fall marks. One per level; the service calls it on the server thread. */
    public static final class Ledger {
        private final Map<Long, Integer> activeByTornado = new HashMap<>(), newByTornado = new HashMap<>();
        private final Map<Long, Long> lastSound = new HashMap<>();
        private final LinkedHashSet<Object> marks = new LinkedHashSet<>();
        private int activeLevel, newLevel, soundsThisTick;
        private long tick = Long.MIN_VALUE;

        /** Starts a tick: the per-tick counters reset. */
        public void beginTick(long gameTick) {
            if (gameTick == tick) return;
            tick = gameTick;
            newByTornado.clear();
            newLevel = 0;
            soundsThisTick = 0;
        }

        /** Takes one capture slot for the tornado, or returns false when a cap is reached (32 and 48 per tornado, 64 and 96 per level). */
        public boolean tryCapture(long tornado) {
            int nt = newByTornado.getOrDefault(tornado, 0), at = activeByTornado.getOrDefault(tornado, 0);
            if (nt >= NEW_PER_TORNADO_TICK || at >= ACTIVE_PER_TORNADO || newLevel >= NEW_PER_LEVEL_TICK
                    || activeLevel >= ACTIVE_PER_LEVEL) return false;
            newByTornado.put(tornado, nt + 1);
            activeByTornado.put(tornado, at + 1);
            newLevel++;
            activeLevel++;
            return true;
        }

        /** Gives a capture slot back (the entity was released or is gone). */
        public void release(long tornado) {
            activeByTornado.merge(tornado, -1, (a, b) -> Math.max(0, a + b));
            if (activeByTornado.getOrDefault(tornado, 0) == 0) activeByTornado.remove(tornado);
            activeLevel = Math.max(0, activeLevel - 1);
        }

        /** Whether a capture sound may play now: 1 per tornado per 10 ticks and 4 per level per tick. */
        public boolean trySound(long tornado) {
            if (soundsThisTick >= SOUND_PER_LEVEL_TICK) return false;
            Long last = lastSound.get(tornado);
            if (last != null && tick - last < SOUND_TORNADO_INTERVAL_TICKS) return false;
            lastSound.put(tornado, tick);
            soundsThisTick++;
            return true;
        }

        public int active() {
            return activeLevel;
        }

        public int active(long tornado) {
            return activeByTornado.getOrDefault(tornado, 0);
        }

        /** Marks a passive thrown mob; returns the oldest marks evicted to stay within 128 (usually none). */
        public List<Object> mark(Object key) {
            marks.remove(key);
            marks.add(key);
            List<Object> out = new ArrayList<>();
            while (marks.size() > FALL_MARKS_PER_LEVEL) {
                Object oldest = marks.iterator().next();
                marks.remove(oldest);
                out.add(oldest);
            }
            return out;
        }

        public void unmark(Object key) {
            marks.remove(key);
        }

        public int marks() {
            return marks.size();
        }

        /** Forgets everything (the level's lift was switched off). */
        public void clear() {
            activeByTornado.clear();
            newByTornado.clear();
            lastSound.clear();
            marks.clear();
            activeLevel = 0;
            newLevel = 0;
            soundsThisTick = 0;
        }
    }
}
