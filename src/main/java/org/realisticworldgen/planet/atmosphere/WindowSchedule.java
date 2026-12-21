package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

/**
 * When a player is sent an atmosphere window and point packet (phase-2 plan P2-2, section 1). Pure: no Minecraft imports;
 * {@code fabric/AtmospherePackets} feeds it the game tick, the newest committed step and the player's position.
 *
 * <p>The rules:
 * <ul>
 *   <li>A frame is sent for each player {@link #stagger} ticks after the server first saw it committed, so the players do
 *       not all receive their windows on one tick. The stagger is {@code floorMod(uuid.hashCode(), 40)}, in [0, 40). The
 *       worker commits frame {@code k + 2} no later than {@code t_k} plus about 5 ticks, so the frame reaches a client at
 *       most 5 + {@link #STAGGER_TICKS} - 1 ticks after {@code t_k}: at least {@link #MIN_LEAD_TICKS} ticks before
 *       {@code t_(k+1)} when the worker keeps up (with a 60-tick stagger the real margin was only 35 to 39).</li>
 *   <li>A player who has not been sent this source (join, respawn, a new dimension, a new source id after a re-spin, an
 *       authority flip) or who moved more than {@link #TELEPORT_BLOCKS} blocks since the last window gets the whole
 *       published triple {@code k, k + 1, k + 2} at once, each with its far window; there is no stagger.</li>
 *   <li>Otherwise only frames newer than the last sent step go out, and the far window rides on every
 *       {@link #FAR_EVERY}th window (1: every window, so the distant clouds never jump).</li>
 *   <li>At least {@link #MIN_GAP_TICKS} ticks separate two staggered sends to one player, so a long catch-up (a step per
 *       worker turn) cannot flood a connection.</li>
 *   <li>The point packet goes every {@link #POINT_TICKS} ticks, staggered by the same hash.</li>
 * </ul>
 */
public final class WindowSchedule {
    public static final int STAGGER_TICKS = 40;
    public static final int MIN_LEAD_TICKS = 50;
    public static final double TELEPORT_BLOCKS = 2_048.0;
    public static final int FAR_EVERY = 1;
    public static final int POINT_TICKS = 20;
    public static final int MIN_GAP_TICKS = 20;

    private WindowSchedule() {}

    /** The stagger of a player, in [0, {@link #STAGGER_TICKS}). */
    public static int stagger(int uuidHash) {
        return Math.floorMod(uuidHash, STAGGER_TICKS);
    }

    /** Shared by server window resends and client view changes. Wrapped copies are neighbours. */
    static boolean teleported(double dx, double dz, double wrapX, double wrapZ) {
        if (wrapX > 0) dx -= wrapX * Math.rint(dx / wrapX);
        if (wrapZ > 0) dz -= wrapZ * Math.rint(dz / wrapZ);
        return dx * dx + dz * dz > TELEPORT_BLOCKS * TELEPORT_BLOCKS;
    }

    /** One player's send state. Server thread only. */
    public static final class State {
        String dimension;
        long sourceId;
        long sentStep = Long.MIN_VALUE;
        long seenAt = Long.MIN_VALUE;
        long lastSendTick = Long.MIN_VALUE;
        double lastX, lastZ;
        boolean hasPosition;
        int windows;
        private int[] previousCells;
        private double wrapX, wrapZ;
        private boolean retry;

        /** Build a packet using this player's last successful send, including earlier frames of a join triple. */
        public WeatherFrame packetWindow(WeatherFrame frame, int centreX, int centreZ) {
            return WeatherFrame.packetWindow(frame, centreX, centreZ, VortexParams.enabled(), previousCells);
        }

        /** Keep only ids and the map periods, never the grid or the (now stale) storm positions. */
        public void sentWindow(WeatherFrame near) {
            boolean wrapped = near.topology == PlanetConfig.Topology.WRAPPED;
            wrapX = wrapped ? near.globalCellsX * near.cellWidth : 0;
            wrapZ = wrapped ? near.globalCellsZ * near.cellWidth : 0;
            previousCells = new int[near.cells.length];
            for (int i = 0; i < previousCells.length; i++) previousCells[i] = near.cells[i].idLow();
        }

        /** The last window covers nearby copies across a seam. Only a real jump needs a fresh triple. */
        private boolean teleported(double x, double z) {
            return WindowSchedule.teleported(x - lastX, z - lastZ, wrapX, wrapZ);
        }

        /**
         * Enqueue a planned set of frames. A synchronous failure may have queued only
         * part of it. Discard the provisional step and cell selection so the next
         * attempt sends a complete, coherent triple, even if no new step arrived.
         */
        public void deliver(Runnable send) {
            try {
                send.run();
            } catch (RuntimeException failure) {
                retry = true;
                sentStep = Long.MIN_VALUE;
                previousCells = null;
                throw failure;
            }
        }

        /** The newest step this player was sent, or {@link Long#MIN_VALUE}. */
        public long sentStep() {
            return sentStep;
        }
    }

    /**
     * What to send now. {@code send} false means nothing; otherwise every published frame with a step of at least
     * {@code minStep} is sent (oldest first), each with a far window when {@code far} is set. {@code resend} marks the
     * join/teleport case.
     */
    public record Plan(boolean send, boolean resend, boolean far, long minStep) {
        static final Plan NONE = new Plan(false, false, false, Long.MAX_VALUE);
    }

    /**
     * Advances one player's state at game tick {@code gameTick}. {@code newestStep} is the newest committed step of the
     * level's snapshot (its {@code frameAhead}); {@code stagger} the player's {@link #stagger}; {@code (x, z)} the player's
     * block position.
     */
    public static Plan plan(State s, String dimension, long sourceId, long newestStep, long gameTick, int stagger,
                            double x, double z) {
        boolean fresh = s.dimension == null || !s.dimension.equals(dimension) || s.sourceId != sourceId;
        boolean teleported = s.hasPosition && !fresh && s.teleported(x, z);
        // Bound repeated failures on one connection. A new source, dimension or
        // rewound server clock must not wait for an old deadline.
        if (s.retry && !fresh && gameTick >= s.lastSendTick && gameTick - s.lastSendTick < MIN_GAP_TICKS) {
            return Plan.NONE;
        }
        if (fresh || teleported || s.retry) {
            s.retry = false;
            s.previousCells = null;
            s.wrapX = s.wrapZ = 0;
            s.dimension = dimension;
            s.sourceId = sourceId;
            s.sentStep = newestStep;
            s.seenAt = Long.MIN_VALUE;
            s.lastSendTick = gameTick;
            s.lastX = x;
            s.lastZ = z;
            s.hasPosition = true;
            s.windows = 0;
            return new Plan(true, true, true, Long.MIN_VALUE);
        }
        if (newestStep <= s.sentStep) return Plan.NONE;
        if (s.seenAt == Long.MIN_VALUE) s.seenAt = gameTick;
        if (gameTick - s.seenAt < stagger) return Plan.NONE;
        if (s.lastSendTick != Long.MIN_VALUE && gameTick - s.lastSendTick < MIN_GAP_TICKS) return Plan.NONE;
        long min = s.sentStep + 1;
        s.sentStep = newestStep;
        s.seenAt = Long.MIN_VALUE;
        s.lastSendTick = gameTick;
        s.lastX = x;
        s.lastZ = z;
        s.windows++;
        return new Plan(true, false, s.windows % FAR_EVERY == 0, min);
    }

    /** Whether the point packet is due for a player with this stagger at this game tick. */
    public static boolean pointDue(long gameTick, int uuidHash) {
        return Math.floorMod(gameTick + uuidHash, (long) POINT_TICKS) == 0;
    }

    /**
     * Drops the send state of every listed player when the level is not served by the atmosphere (a dimension round trip
     * or an authority flip), so coming back sends the join triple again. Pure: the caller passes the ids.
     *
     * @return how many states were dropped
     */
    public static int dropUnserved(java.util.Map<java.util.UUID, State> players, Iterable<java.util.UUID> ids,
            boolean atmosphereAuthority) {
        if (atmosphereAuthority || players.isEmpty()) return 0;
        int dropped = 0;
        for (java.util.UUID id : ids) {
            if (players.remove(id) != null) dropped++;
        }
        return dropped;
    }

    /** Forgets a player (disconnect), so the next join sends the triple. */
    public static void reset(State s) {
        s.previousCells = null;
        s.wrapX = s.wrapZ = 0;
        s.dimension = null;
        s.sentStep = Long.MIN_VALUE;
        s.seenAt = Long.MIN_VALUE;
        s.lastSendTick = Long.MIN_VALUE;
        s.hasPosition = false;
        s.retry = false;
        s.windows = 0;
    }
}
