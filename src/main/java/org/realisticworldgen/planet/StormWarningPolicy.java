package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * When a player is warned about a storm and what the action-bar line says (SEVERE-SNOW-NEXT section 4, task SX-2, was SV-11).
 * Pure: {@code java.*} only, so every rule is a plain unit test. The server adapter {@code fabric/StormWarningService} reads the
 * world, builds one {@link Threat} per vortex with {@link #assess}, picks the {@link #nearest}, and runs {@link #decide} per
 * player every 20 ticks.
 *
 * <p>Issue rules: a tornado, band tornado or landspout within {@value #TORNADO_RANGE} blocks that is APPROACHING (its straight
 * track reaches the closest point in 0 to {@value #APPROACH_MAX_SECONDS} s, under {@value #CLOSEST_MAX} blocks away); a
 * waterspout within {@value #WATERSPOUT_RANGE} blocks (no approach test); a cyclone of {@value #CYCLONE_MIN_WIND} m/s or more
 * with its centre within {@value #CYCLONE_RANGE} blocks ("Tropical storm" under 33 m/s, "Hurricane, Category N" from 33). The
 * nearest threat wins.
 *
 * <p>Pacing: at most one line per {@value #LINE_INTERVAL_TICKS} ticks per player; a new line only when the kind, the EF or
 * category or the 8-point sector changes; the chime only with the first line of a warning; one "clear" line once the threat has
 * been gone for {@value #CLEAR_GRACE_TICKS} ticks (a storm wobbling over a range border neither clears nor re-chimes).
 *
 * <p>Vector convention: x east, z south, velocities in blocks per second (1 block is 1 m).
 */
public final class StormWarningPolicy {
    private StormWarningPolicy() {}

    public static final double TORNADO_RANGE = 3_000, CLOSEST_MAX = 600, APPROACH_MAX_SECONDS = 300;
    public static final double WATERSPOUT_RANGE = 800;
    public static final double CYCLONE_RANGE = 25_000, CYCLONE_MIN_WIND = 17, HURRICANE_MIN_WIND = 33;
    /** Below this speed (m/s) a vortex counts as standing still. */
    public static final double STILL_SPEED = 0.3;
    public static final long LINE_INTERVAL_TICKS = 100, CLEAR_GRACE_TICKS = 200;

    /** The vortex kinds as the sampler numbers them ({@code VortexRec.KIND_*}; 4 is the landspout of SX-3). */
    public static final int KIND_CYCLONE = 0, KIND_TORNADO = 1, KIND_WATERSPOUT = 2, KIND_BAND_TORNADO = 3, KIND_LANDSPOUT = 4;

    public enum Kind { TORNADO, LANDSPOUT, WATERSPOUT, TROPICAL_STORM, HURRICANE }

    /** The text of every message, with its lang key; {@code english} is also the server-side fallback for clients without the mod. */
    public enum Template {
        TORNADO("message.realistic_worldgen.storm_warning.tornado", "Tornado warning: EF%s, %s %s, moving %s %s m/s, about %s"),
        TORNADO_STILL("message.realistic_worldgen.storm_warning.tornado.still", "Tornado warning: EF%s, %s %s, stationary"),
        LANDSPOUT("message.realistic_worldgen.storm_warning.landspout", "Landspout nearby: %s %s"),
        WATERSPOUT("message.realistic_worldgen.storm_warning.waterspout", "Waterspout offshore: %s %s"),
        HURRICANE("message.realistic_worldgen.storm_warning.hurricane",
                "Hurricane warning: Category %s, eye %s %s, moving %s %s m/s, closest in about %s"),
        HURRICANE_MOVING("message.realistic_worldgen.storm_warning.hurricane.moving",
                "Hurricane warning: Category %s, eye %s %s, moving %s %s m/s"),
        HURRICANE_STILL("message.realistic_worldgen.storm_warning.hurricane.still", "Hurricane warning: Category %s, eye %s %s, stationary"),
        TROPICAL_STORM("message.realistic_worldgen.storm_warning.tropical_storm",
                "Tropical storm warning: center %s %s, moving %s %s m/s, closest in about %s"),
        TROPICAL_STORM_MOVING("message.realistic_worldgen.storm_warning.tropical_storm.moving",
                "Tropical storm warning: center %s %s, moving %s %s m/s"),
        TROPICAL_STORM_STILL("message.realistic_worldgen.storm_warning.tropical_storm.still", "Tropical storm warning: center %s %s, stationary"),
        CLEAR("message.realistic_worldgen.storm_warning.clear", "Storm warning ended. Check local conditions.");

        public final String key, english;

        Template(String key, String english) {
            this.key = key;
            this.english = english;
        }
    }

    /** A rendered line: the template and its arguments, all plain text. */
    public record Message(Template template, List<String> args) {
        public Message {
            args = List.copyOf(args);
        }

        public String english() {
            return String.format(Locale.ROOT, template.english, args.toArray());
        }
    }

    /**
     * One storm that earned a warning. {@code level} is the EF of a tornado, the category of a hurricane, else 0.
     * {@code etaSeconds} is time to closest approach, NaN when there is none (a spout, a still storm, a cyclone that is not closing).
     */
    public record Threat(Kind kind, int level, double distance, double dx, double dz, double vx, double vz, double etaSeconds) {
        /** A change of any of these re-issues the line: the kind, the EF or category, and the 8-point sector. */
        public Key key() {
            return new Key(kind, level, sector8(dx, dz));
        }

        public double speed() {
            return Math.hypot(vx, vz);
        }

        public Message message() {
            return render(this);
        }
    }

    public record Key(Kind kind, int level, int sector) {}

    // --------------------------------------------------------------------------------------------------------- assess

    /**
     * The threat a vortex makes for a player, or {@code null} when it earns no warning.
     *
     * @param vortexKind the sampler's kind (0 cyclone, 1 tornado, 2 waterspout, 3 band tornado, 4 landspout)
     * @param vmax       a cyclone's maximum wind or a tornado's current wind, m/s
     * @param dx         the vortex's position minus the player's (torus-corrected), blocks
     * @param vx         the vortex's velocity, blocks per second
     */
    public static Threat assess(int vortexKind, double vmax, double dx, double dz, double vx, double vz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || !Double.isFinite(vx) || !Double.isFinite(vz) || !Double.isFinite(vmax))
            return null;
        double d = Math.hypot(dx, dz), speed = Math.hypot(vx, vz);
        switch (vortexKind) {
            case KIND_WATERSPOUT:
                return d <= WATERSPOUT_RANGE ? new Threat(Kind.WATERSPOUT, 0, d, dx, dz, vx, vz, Double.NaN) : null;
            case KIND_TORNADO:
            case KIND_BAND_TORNADO:
            case KIND_LANDSPOUT: {
                if (d > TORNADO_RANGE) return null;
                // time of the closest point of a straight track, then the distance there (a still vortex is where it is)
                double t, closest;
                if (speed < STILL_SPEED) {
                    t = 0;
                    closest = d;
                } else {
                    t = -(dx * vx + dz * vz) / (speed * speed);
                    closest = Math.hypot(dx + vx * t, dz + vz * t);
                }
                if (!(t >= 0 && t <= APPROACH_MAX_SECONDS && closest < CLOSEST_MAX)) return null;
                boolean landspout = vortexKind == KIND_LANDSPOUT;
                return new Threat(landspout ? Kind.LANDSPOUT : Kind.TORNADO, landspout ? 0 : Math.max(0, efRating(vmax)), d, dx, dz,
                        vx, vz, speed < STILL_SPEED ? Double.NaN : t);
            }
            case KIND_CYCLONE: {
                if (!(vmax >= CYCLONE_MIN_WIND) || d > CYCLONE_RANGE) return null;
                double closing = d > 1e-6 ? -(dx * vx + dz * vz) / d : 0;
                // Project onto the current track. Radial closing speed is not constant on a passing track.
                double eta = speed >= STILL_SPEED && closing >= STILL_SPEED
                        ? -(dx * vx + dz * vz) / (speed * speed) : Double.NaN;
                boolean hurricane = vmax >= HURRICANE_MIN_WIND;
                return new Threat(hurricane ? Kind.HURRICANE : Kind.TROPICAL_STORM, hurricane ? category(vmax) : 0, d, dx, dz, vx,
                        vz, eta);
            }
            default:
                return null;
        }
    }

    /** The nearest of the threats (ties: the earlier in the list), or {@code null} for none. */
    public static Threat nearest(List<Threat> threats) {
        Threat best = null;
        for (Threat t : threats) if (t != null && (best == null || t.distance() < best.distance())) best = t;
        return best;
    }

    /** The EF rating of a wind in m/s, -1 below 29. Mirrors {@code AtmosTornadoes.efRating} (a test compares them). */
    public static int efRating(double v) {
        if (v >= 90) return 5;
        if (v >= 74) return 4;
        if (v >= 61) return 3;
        if (v >= 50) return 2;
        if (v >= 38) return 1;
        return v >= 29 ? 0 : -1;
    }

    /** The Saffir-Simpson style category 1 to 5 of a wind of 33 m/s or more, 0 below. Mirrors {@code AtmosphereReadout.category}. */
    public static int category(double v) {
        if (!(v >= HURRICANE_MIN_WIND)) return 0;
        if (v < 43) return 1;
        if (v < 50) return 2;
        if (v < 58) return 3;
        if (v < 70) return 4;
        return 5;
    }

    // ------------------------------------------------------------------------------------------------------------ pacing

    /** What one player's warning state remembers between checks. */
    public static final class PlayerState {
        private boolean active;
        private Key key;
        private long lastLineTick = Long.MIN_VALUE / 2;
        private long absentSince = -1;

        public boolean active() {
            return active;
        }
    }

    public enum Action { NONE, ISSUE, CLEAR }

    /** What to do now: {@code message} is null for NONE; {@code chime} only on the first line of a warning. */
    public record Decision(Action action, Message message, boolean chime) {
        static final Decision NONE = new Decision(Action.NONE, null, false);
    }

    /**
     * One check for one player. {@code enabled} is the {@code storm_warnings} rule AND a running atmosphere: when false nothing
     * is said, not even a clear line, and the state is forgotten. {@code threat} is the nearest threat or {@code null}.
     */
    public static Decision decide(PlayerState st, boolean enabled, Threat threat, long tick) {
        return decide(st, enabled, threat, tick, false);
    }

    /** Current contact can veto a due clear, never start a warning or restart the grace period. */
    public static Decision decide(PlayerState st, boolean enabled, Threat threat, long tick, boolean inContact) {
        if (!enabled) {
            st.active = false;
            st.key = null;
            st.absentSince = -1;
            return Decision.NONE;
        }
        boolean throttled = tick - st.lastLineTick < LINE_INTERVAL_TICKS;
        if (threat != null) {
            st.absentSince = -1;
            Key key = threat.key();
            if (st.active && key.equals(st.key)) return Decision.NONE;
            if (throttled) return Decision.NONE; // the change stays pending and is tried again at the next check
            boolean first = !st.active;
            st.active = true;
            st.key = key;
            st.lastLineTick = tick;
            return new Decision(Action.ISSUE, threat.message(), first);
        }
        if (!st.active) return Decision.NONE;
        if (st.absentSince < 0) st.absentSince = tick;
        if (tick - st.absentSince < CLEAR_GRACE_TICKS || throttled || inContact) return Decision.NONE;
        st.active = false;
        st.key = null;
        st.absentSince = -1;
        st.lastLineTick = tick;
        return new Decision(Action.CLEAR, new Message(Template.CLEAR, List.of()), false);
    }

    // ----------------------------------------------------------------------------------------------------------- text

    private static final String[] COMPASS16 = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W",
            "WNW", "NW", "NNW"};

    /** The 16-point name of the direction a vector points to (x east, z south). */
    public static String compass16(double dx, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || (dx == 0 && dz == 0)) return "here";
        double d = ((Math.toDegrees(Math.atan2(dx, -dz)) % 360) + 360) % 360;
        return COMPASS16[(int) Math.floor((d + 11.25) / 22.5) % 16];
    }

    /** The 8-point sector 0 (north) to 7 of a direction, clockwise. */
    public static int sector8(double dx, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || (dx == 0 && dz == 0)) return 0;
        double d = ((Math.toDegrees(Math.atan2(dx, -dz)) % 360) + 360) % 360;
        return (int) Math.floor((d + 22.5) / 45) % 8;
    }

    /** "900 m", "1.8 km", "18 km". */
    public static String distanceText(double blocks) {
        if (blocks < 1_000) return String.format(Locale.ROOT, "%.0f m", Math.max(0, blocks));
        if (blocks < 10_000) return String.format(Locale.ROOT, "%.1f km", blocks / 1_000);
        return String.format(Locale.ROOT, "%.0f km", blocks / 1_000);
    }

    /** "40 s" under 90 s, "2 min" under 90 min, else "2.5 h". */
    public static String etaText(double seconds) {
        if (seconds < 90) return String.format(Locale.ROOT, "%.0f s", Math.max(0, seconds));
        if (seconds < 5_400) return String.format(Locale.ROOT, "%.0f min", seconds / 60);
        return String.format(Locale.ROOT, "%.1f h", seconds / 3_600);
    }

    private static Message render(Threat t) {
        String dist = distanceText(t.distance()), where = compass16(t.dx(), t.dz());
        String moving = compass16(t.vx(), t.vz()), speed = String.format(Locale.ROOT, t.speed() < 1 ? "%.1f" : "%.0f", t.speed());
        boolean still = t.speed() < STILL_SPEED, eta = !Double.isNaN(t.etaSeconds());
        String etaStr = eta ? etaText(t.etaSeconds()) : "";
        String level = Integer.toString(t.level());
        switch (t.kind()) {
            case LANDSPOUT:
                return new Message(Template.LANDSPOUT, List.of(dist, where));
            case WATERSPOUT:
                return new Message(Template.WATERSPOUT, List.of(dist, where));
            case TORNADO:
                return still || !eta ? new Message(Template.TORNADO_STILL, List.of(level, dist, where))
                        : new Message(Template.TORNADO, List.of(level, dist, where, moving, speed, etaStr));
            case HURRICANE: {
                if (still) return new Message(Template.HURRICANE_STILL, List.of(level, dist, where));
                List<String> a = new ArrayList<>(List.of(level, dist, where, moving, speed));
                if (!eta) return new Message(Template.HURRICANE_MOVING, a);
                a.add(etaStr);
                return new Message(Template.HURRICANE, a);
            }
            default: {
                if (still) return new Message(Template.TROPICAL_STORM_STILL, List.of(dist, where));
                List<String> a = new ArrayList<>(List.of(dist, where, moving, speed));
                if (!eta) return new Message(Template.TROPICAL_STORM_MOVING, a);
                a.add(etaStr);
                return new Message(Template.TROPICAL_STORM, a);
            }
        }
    }
}
