package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The pure core of the live atmosphere as a client (and, in P2-8, the server) sees it (phase-2 plan P2-3, section 1
 * options A to C): a store of at most {@link #MAX_FRAMES} held frames, a weather clock, the choice of the bracketing pair,
 * extrapolation for a late frame, the jump hold, and the soft correction. No Minecraft imports; one thread owns an instance
 * (the client tick thread publishes one immutable {@link AtmosphereNow} per tick for everyone else).
 *
 * <h2>Clock</h2>
 * {@code wt = anchor weather tick + (game time - anchor game time)}, estimated by {@link #advance}. The rate field of the
 * packet is ignored (v1 sends 1). An error up to {@link #REANCHOR_TICKS} is slewed away at a rate of 0.5 to 1.5 weather
 * ticks per game tick (never backwards, about {@link #SLEW_TICKS} ticks time constant); a larger error re-anchors.
 *
 * <h2>Pair, extrapolation, hold</h2>
 * The pair is the two held frames with {@code t_a <= wt < t_b}; before the oldest it is the oldest pair at {@code alpha 0};
 * past the newest it is the newest pair with the grid gather advected upwind by the lateness and the cells dead-reckoning,
 * both for at most {@link WeatherSampler#DEAD_RECKON_TICKS} (1,200). A confirmed stale snapshot instead holds at
 * the newest frame once the clock reaches its end. For ordinary lateness beyond the limit or a re-anchor,
 * the view stands still (field, storms and {@link #steeringAt} all read 0 motion) at newest + 1,200 or the pre-jump view
 * until a usable frame arrives. A jump window already in hand starts the blend immediately. The old view fades as a layer
 * (cells, cover and rain glide), {@link #BLEND_TICKS} ticks of the scalar blend run, and {@link #generation()} is bumped.
 *
 * <h2>Correction</h2>
 * Every discontinuity of the inputs (a frame that changes the pair or the extrapolation, a point packet, the start of a hold)
 * adds {@code old - new} to a per-scalar offset that decays with the time constant {@link #TAU}; the displayed scalar is the
 * truth plus the offset, so the player never sees the step. Surface values of the point packet are full strength within
 * {@link #SURFACE_FULL} blocks of where they were sampled and neutral from {@link #SURFACE_NEUTRAL}.
 *
 * <p>The offset decays by at most half of the scalar's per-tick bound ({@link #STEP_BOUND}) per tick. On a dry
 * endpoint the remaining freezing fraction is also limited by the outgoing rain's trace ramp. The values read through
 * {@code sampleAt} and the storm cells do not use the offset: a frame that changes the pair freezes the replaced pair at that
 * tick (with the lateness it had) and shows {@code new(t) + (1 - u) * D}, {@code D = old - new} at the change and {@code u} a
 * linear ramp over {@code R = clamp(max |D_f| / bound_f, 40, 200)} ticks, chosen once per change. The old pair's slope is never
 * carried forward; a late pair is held at its frame's end plus the sampler's own upwind extrapolation.
 *
 * <p>The sampler is deterministic: the same frames, clock and probes give the same output on every machine.
 */
public final class AtmosphereTimeline {
    /** Frames held at once, by step. */
    public static final int MAX_FRAMES = 4;
    /** Clock error above which the clock re-anchors, weather ticks. */
    public static final long REANCHOR_TICKS = 600;
    /** A jump in lateness (a re-anchor-sized gap); a lateness hold needs {@link WeatherSampler#DEAD_RECKON_TICKS}, not this. */
    public static final long JUMP_TICKS = 200;
    /** Length of the one blend after a hold ends. */
    public static final long BLEND_TICKS = 100;
    /** Precipitation and darkness ramp in over this many ticks after the first frame. */
    public static final long INTRO_TICKS = 200;
    /** Precipitation fades out over this many stale ticks. */
    public static final long STALE_FADE_TICKS = 1_200;
    /** Time constant of the correction, ticks. */
    public static final double TAU = 20;
    public static final double SLEW_MIN = 0.5, SLEW_MAX = 1.5, SLEW_TICKS = 100;
    /** The surface values fade from full to neutral between these distances (blocks) from the point packet's position. */
    public static final double SURFACE_FULL = 128, SURFACE_NEUTRAL = 256;
    /** Cells and flashes are listed within this many blocks of the camera (26 km). */
    public static final double CELL_RADIUS = 26_000;
    /** The wind is capped at this speed, m/s (2.25 blocks per tick). */
    public static final double MAX_WIND_MS = 45;
    /** Shortest and longest cross-fade from the replaced pair to the new one (ticks): the length is chosen once per change. */
    public static final double VIEW_BLEND_TICKS = 40, VIEW_BLEND_MAX_TICKS = 200;
    /**
     * The per-tick step each player scalar is held to (the smoothness contract, design 2), by index of {@link AtmosphereNow.Player}
     * (wind in blocks per tick: 0.1 m/s). The correction offset never decays faster than half of it.
     */
    static final double[] STEP_BOUND = {0.004, 0.004, 0.02, 0.005, 0.005, 0.0015, 0.0015, 0.0015, 0.0015, 0.0015, 0.004, 0.004, 0.0015,
            0.0015, 0.004, 0.004, 0.004, 0.004};
    /** The bounds the cross-fade length is chosen against: rain, wind (m/s), a cloud cover, air temperature (C), a cell (blocks). */
    static final double RAIN_BOUND = 0.004, WIND_BOUND = 0.1, CLOUD_BOUND = 0.0015, AIR_BOUND = 0.0025, CELL_BOUND = 1.3;
    /**
     * Layers from one burst of frames telescope (D1 + D2 + D3 = old minus new), so dropping the oldest while it still carries a
     * share would step the view: the cap is high, and layers leave only by the {@code base < 1e-3} prune or the fade-length clear.
     * Each layer costs two sampler reads per sample.
     */
    private static final int MAX_LAYERS = 8;
    /** Length of the eased fade from the old surface values to a new point packet's. */
    public static final double SURFACE_BLEND_TICKS = 40;
    private static final int MAX_RETAINED = 4;
    /** Frames more than this many ticks older than the newest are dropped (an old clock's frames after a jump). */
    private static final long PRUNE_TICKS = 4L * AtmosState.STEP_TICKS;

    /** A point the scalars are sampled at: block position and the caller's ground height there (NaN: the frame's mean). */
    public record Probe(double x, double y, double z, double groundY) {}

    /** The held pair and the position between the two frames ({@code alpha > 1} cannot happen: extrapolation is reported apart). */
    public record Pair(WeatherFrame a, WeatherFrame b, double alpha) {}

    /**
     * The far window between the pair's frames, advected by the near window's mean wind: the value at block {@code P}
     * is {@code (1 - alpha)·A(P - shiftA) + alpha·B(P - shiftB)}, shifts in blocks; either window may be null (none held).
     */
    public record FarView(FarWindow a, FarWindow b, double alpha, double shiftAX, double shiftAZ, double shiftBX,
                          double shiftBZ) {}

    private static final class Held {
        final WeatherFrame frame;
        final FarWindow far;
        final WindowCodec.Clock clock; // null for frames offered directly, without a packet
        /** Mean wind of the near window, m/s. */
        final double windX, windZ;

        Held(WeatherFrame frame, FarWindow far, WindowCodec.Clock clock) {
            this.frame = frame;
            this.far = far;
            this.clock = clock;
            double sx = 0, sz = 0;
            int n = Math.max(1, frame.cellCount());
            if (frame.grid.length >= frame.cellCount() * WeatherFrame.CELL_BYTES) {
                for (int i = 0; i < frame.cellCount(); i++) {
                    sx += frame.grid[i * WeatherFrame.CELL_BYTES + 6] * FrameQuantizer.WIND_STEP;
                    sz += frame.grid[i * WeatherFrame.CELL_BYTES + 7] * FrameQuantizer.WIND_STEP;
                }
            }
            this.windX = sx / n;
            this.windZ = sz / n;
        }
    }

    /** The chosen pair, the tick to sample at and the extrapolation. */
    private static final class Sel {
        WeatherFrame a, b;
        double tick, extrap;
        boolean hold;
    }

    /** The surface of the last point packet, faded to neutral with distance from where it was sampled. */
    private static final class FadeSurface implements WeatherSampler.Surface {
        final double px, pz, windFactor, moisture, water, sky, waterNeutral, sideX, sideZ;

        FadeSurface(WindowCodec.Point p, double waterNeutral, WeatherFrame frame) {
            double width = wrapWidth(frame);
            sideX = width * frame.globalCellsX;
            sideZ = width * frame.globalCellsZ;
            px = p.blockX();
            pz = p.blockZ();
            windFactor = p.windFactor();
            moisture = p.groundMoisture();
            water = p.nearbyWater();
            sky = p.skyView();
            this.waterNeutral = waterNeutral;
        }

        double weight(double x, double z) {
            double dx = x - px, dz = z - pz;
            if (sideX > 0) {
                dx -= sideX * Math.rint(dx / sideX);
                dz -= sideZ * Math.rint(dz / sideZ);
            }
            double d = StrictMath.hypot(dx, dz);
            return AtmosMath.clamp((SURFACE_NEUTRAL - d) / (SURFACE_NEUTRAL - SURFACE_FULL), 0, 1);
        }

        @Override
        public double windFactor(double x, double z, double headingRad, double groundY) {
            return 1 + weight(x, z) * (windFactor - 1);
        }

        @Override
        public double groundMoisture(double x, double z) {
            return 0.5 + weight(x, z) * (moisture - 0.5);
        }

        @Override
        public double nearbyWater(double x, double z) {
            return waterNeutral + weight(x, z) * (water - waterNeutral);
        }

        @Override
        public double skyView(double x, double z) {
            return 1 + weight(x, z) * (sky - 1);
        }
    }

    /**
     * A pair a frame has just replaced, frozen at the change: the old pair read at weather tick {@code tick} with the lateness
     * {@code fext} it had then, and the new pair read at the same tick. Shown: the pair of the moment plus
     * {@code (1 - u) * base * (F - N)}, so the old pair's own slope is never carried forward and a frozen pair does not drift.
     */
    private static final class Layer {
        final WeatherFrame fa, fb, na, nb;
        final double tick, ftick, fext, next;
        double base = 1;

        Layer(WeatherFrame fa, WeatherFrame fb, double fext, WeatherFrame na, WeatherFrame nb, double next, double tick) {
            this(fa, fb, tick, fext, na, nb, next, tick);
        }

        /** The old selection is read at {@code ftick}, the new one at {@code tick} (they differ when a hold ends). */
        Layer(WeatherFrame fa, WeatherFrame fb, double ftick, double fext, WeatherFrame na, WeatherFrame nb, double next, double tick) {
            this.ftick = ftick;
            this.fa = fa;
            this.fb = fb;
            this.fext = fext;
            this.na = na;
            this.nb = nb;
            this.next = next;
            this.tick = tick;
        }
    }

    /** The surface fading from the previous point packet's values to the newest one's (null on either side is neutral). */
    private final class BlendSurface implements WeatherSampler.Surface {
        WeatherSampler.Surface from;
        final FadeSurface to;
        final double start, waterNeutral;

        BlendSurface(WeatherSampler.Surface from, FadeSurface to, double start, double waterNeutral) {
            this.from = from;
            this.to = to;
            this.start = start;
            this.waterNeutral = waterNeutral;
        }

        double w() {
            double t = AtmosMath.clamp((lastGame - start) / SURFACE_BLEND_TICKS, 0, 1);
            return t * t * (3 - 2 * t);
        }

        /** Keep only blends that can still affect the surface at the given game time. */
        WeatherSampler.Surface settled(double gameTime) {
            if (gameTime - start >= SURFACE_BLEND_TICKS) return to;
            if (from instanceof BlendSurface b) from = b.settled(gameTime);
            return this;
        }

        @Override
        public double windFactor(double x, double z, double headingRad, double groundY) {
            double w = w();
            return (1 - w) * (from == null ? 1 : from.windFactor(x, z, headingRad, groundY))
                    + w * (to == null ? 1 : to.windFactor(x, z, headingRad, groundY));
        }

        @Override
        public double groundMoisture(double x, double z) {
            double w = w();
            return (1 - w) * (from == null ? 0.5 : from.groundMoisture(x, z)) + w * (to == null ? 0.5 : to.groundMoisture(x, z));
        }

        @Override
        public double nearbyWater(double x, double z) {
            double w = w();
            return (1 - w) * (from == null ? waterNeutral : from.nearbyWater(x, z))
                    + w * (to == null ? waterNeutral : to.nearbyWater(x, z));
        }

        @Override
        public double skyView(double x, double z) {
            double w = w();
            return (1 - w) * (from == null ? 1 : from.skyView(x, z)) + w * (to == null ? 1 : to.skyView(x, z));
        }
    }

    private static final int N = AtmosphereNow.Player.SIZE;

    private final ArrayList<Held> held = new ArrayList<>();
    private long generation;
    // Only compare timestamps from the same source, within the current connection.
    private record DepartedWindow(long sourceId, long serverGameTime) {}
    private DepartedWindow departed;

    // clock
    private boolean anchored, clockInit;
    private long anchorGame, anchorWT;
    private double est, lastGame, lastRate = 1;
    private boolean reanchorHold;
    private long reanchorBracket;
    private boolean holding;
    /** The selection frozen at hold entry and shown until the one exit blend (frames that arrive meanwhile are only stored). */
    private final Sel heldSel = new Sel();
    private Held heldHa, heldHb;
    private boolean heldValid;
    private double blendStartGame = Double.NEGATIVE_INFINITY;
    private double introStartGame = Double.NaN;
    private long lastFlashTick = Long.MIN_VALUE;

    // point packet
    private WeatherSampler.Surface surface;
    private final ArrayList<Layer> layers = new ArrayList<>();
    /** Start (game time) and length of the fade of the layers, and the largest cell displacement they hold at its start. */
    private double fadeStart, fadeLen = VIEW_BLEND_TICKS, fadeCellD;
    private final Sel selF = new Sel(), selN = new Sel();
    private final WeatherSample mixF = new WeatherSample(), mixN = new WeatherSample(), probe0 = new WeatherSample(),
            probe1 = new WeatherSample();
    private final List<CellView> cellsF = new ArrayList<>(), cellsN = new ArrayList<>(), cellsP = new ArrayList<>();
    private final List<CellView> jumpCells = new ArrayList<>();
    // WindowCodec.Point health 3 fades precipitation only. The client health fade
    // already scales the entire cell for terminal codes 4 and 5.
    private static final int PAUSED_CODE = 3;
    private int pointStale;
    private double pointGame;
    private WindowCodec.Point lastPoint;
    // A healthy point can precede the first post-pause window. Once precipitation
    // has fully faded, neither the held pair nor its outgoing layer can restore it.
    private long expiredThrough = Long.MIN_VALUE;
    private long recoveryWaitStart = Long.MIN_VALUE;

    // display state
    private Probe camProbe, feetProbe;
    private double camLoss, feetLoss;
    private final float[] offCam = new float[N], offFeet = new float[N];
    private final float[] shownCam = new float[N], shownFeet = new float[N];
    private final float[] fromCam = new float[N], fromFeet = new float[N];
    private boolean shownValid;
    private AtmosphereNow now = AtmosphereNow.EMPTY;

    private final Sel sel = new Sel(), sel2 = new Sel();
    private final WeatherSample tmp = new WeatherSample();
    private final float[] vecA = new float[N], vecB = new float[N], vecC = new float[N], vecD = new float[N];
    private final List<CellView> cellBuf = new ArrayList<>();
    private final List<FlashEvent> flashBuf = new ArrayList<>();

    // ============================================================================================ inputs

    /** True once a frame and a clock anchor are held. */
    public boolean ready() {
        return anchored && !held.isEmpty();
    }

    /** The source id of the held frames, 0 before the first. */
    public long sourceId() {
        return held.isEmpty() ? 0 : held.get(held.size() - 1).frame.sourceId;
    }

    /** Bumped on forget, a new source, a distant window change and every jump (a hold that ends). */
    public long generation() {
        return generation;
    }

    /** The newest {@link AtmosphereNow}. */
    public AtmosphereNow now() {
        return now;
    }

    /** Drops every frame, the clock, the surface and the display state; the generation moves on. */
    public void forget() {
        discardView();
        departed = null;
        anchored = false;
        surface = null;
        pointStale = 0;
        lastPoint = null;
        introStartGame = Double.NaN;
        camProbe = feetProbe = null;
    }

    /** A long move invalidates the old location's frames and corrections, but the clock
     *  anchor, current probes, distance-weighted surface and join ramp still belong to this world. */
    private void discardView() {
        held.clear();
        clockInit = reanchorHold = holding = heldValid = false;
        expiredThrough = Long.MIN_VALUE;
        est = lastGame = 0;
        lastRate = 1;
        heldHa = heldHb = null;
        heldSel.a = heldSel.b = sel.a = sel.b = sel2.a = sel2.b = null;
        selF.a = selF.b = selN.a = selN.b = null;
        discardCorrections();
        now = AtmosphereNow.EMPTY;
    }

    private void discardCorrections() {
        shownValid = false;
        camLoss = feetLoss = 0;
        layers.clear();
        blendStartGame = Double.NEGATIVE_INFINITY;
        lastFlashTick = Long.MIN_VALUE;
        java.util.Arrays.fill(offCam, 0);
        java.util.Arrays.fill(offFeet, 0);
        generation++;
    }

    /** A delayed window can fill a missing step without rewinding the clock or replacing a newer copy of that step. */
    public void offerWindow(long gameTime, WindowCodec.Window w) {
        tryOfferWindow(gameTime, w);
    }

    /** A rejected window cannot count as a new packet for the client health fade. */
    public boolean tryOfferWindow(long gameTime, WindowCodec.Window w) {
        return offerFrame(gameTime, w.near(), w.far(), w.clock());
    }

    /** A decoded point packet: the clock anchor, the surface values and the stale age. A foreign source is dropped. */
    public void offerPoint(long gameTime, WindowCodec.Point p) {
        tryOfferPoint(gameTime, p);
    }

    /** Only accepted points may update the client health and freshness indicators. */
    public boolean tryOfferPoint(long gameTime, WindowCodec.Point p) {
        if (!held.isEmpty() && (int) held.get(held.size() - 1).frame.sourceId != p.sourceIdLow()) return false;
        // Points and windows have different cadences. Order the surface and stale age against the last point.
        if (lastPoint != null && lastPoint.sourceIdLow() != p.sourceIdLow()) forget();
        // Replaying an identical stale point must not restart its age at receipt time.
        if (lastPoint != null && (p.clock().serverGameTime() < lastPoint.clock().serverGameTime()
                || p.equals(lastPoint))) return false;
        lastPoint = p;
        offerClock(p.clock());
        // A point can precede its first window. Wait for the topology and the
        // neutral water value instead of treating the map as bounded and dry.
        if (held.isEmpty()) {
            pointStale = p.staleTicks();
            pointGame = gameTime;
            return true;
        }
        double waterNeutral = waterNeutral();
        FadeSurface next = p.surfaceValid() ? new FadeSurface(p, waterNeutral, held.getLast().frame) : null;
        int stale = p.staleTicks();
        // A client can drain the final stale points and the first healthy one before
        // its next advance. Remember the confirmed expiry of the outgoing hold.
        if (holding && stale >= STALE_FADE_TICKS && (heldHb == null || heldHb.clock == null
                || p.clock().serverGameTime() >= heldHb.clock.serverGameTime())) {
            expiredThrough = heldSel.b.tick;
        }
        correcting(() -> {
            // A paused tick can receive a backlog. Only its final target can have
            // positive weight. Keep at most one blend per tick of the fade window.
            // The very first surface has no blend. Before the first tick it is
            // provisional too, even if the window arrived between two points.
            if (!clockInit && pointGame == gameTime && surface instanceof FadeSurface) surface = null;
            while (surface instanceof BlendSurface b && b.start >= gameTime) surface = b.from;
            if (surface instanceof BlendSurface b) surface = b.settled(gameTime);
            surface = surface == null ? next : new BlendSurface(surface, next, gameTime, waterNeutral);
            pointStale = stale;
            pointGame = gameTime;
        });
        return true;
    }

    /** Order anchors by server game time. The target weather tick itself can jump. */
    public void offerClock(WindowCodec.Clock c) {
        if (anchored && c.serverGameTime() < anchorGame) return;
        anchored = true;
        anchorGame = c.serverGameTime();
        anchorWT = c.targetWeatherTick();
        if (!clockInit && !held.isEmpty()) est = anchorWT + (lastGame - anchorGame);
    }

    /**
     * Takes a frame (and its far window, which may be null). Keyed by step, replacing an equal step; at most
     * {@link #MAX_FRAMES} are held (the lowest step goes); frames far older than the newest are dropped. A frame that changes
     * the pair at the current weather tick adds the difference to the correction offsets.
     */
    public void offerFrame(long gameTime, WeatherFrame frame, FarWindow far) {
        offerFrame(gameTime, frame, far, null);
    }

    private boolean offerFrame(long gameTime, WeatherFrame frame, FarWindow far, WindowCodec.Clock clock) {
        if (frame == null) return false;
        if (!held.isEmpty() && sourceId() != frame.sourceId) {
            // A replay of the source we just left is not a new dimension change.
            if (clock != null && departed != null && departed.sourceId == frame.sourceId
                    && clock.serverGameTime() <= departed.serverGameTime) return false;
            WindowCodec.Clock latest = null;
            for (Held h : held) {
                if (h.clock != null && (latest == null || h.clock.serverGameTime() > latest.serverGameTime())) {
                    latest = h.clock;
                }
            }
            long previous = sourceId();
            forget();
            if (latest != null) departed = new DepartedWindow(previous, latest.serverGameTime());
        }
        // A point may arrive before the first frame. Its provisional source must match as well.
        if (lastPoint != null && lastPoint.sourceIdLow() != (int) frame.sourceId) forget();
        boolean first = held.isEmpty();
        if (clock != null) {
            Held latest = null;
            for (Held h : held) {
                if (h.clock == null) continue;
                if (h.frame.step == frame.step && clock.serverGameTime() < h.clock.serverGameTime()) return false;
                if (latest == null || h.clock.serverGameTime() >= latest.clock.serverGameTime()) latest = h;
            }
            // Outside a near window the sampler clamps to its edge. Blending that value
            // into a distant destination makes rain follow the player across the map.
            if (latest != null && !coversCentre(latest.frame, frame)) {
                if (clock.serverGameTime() < latest.clock.serverGameTime()) return false;
                discardView();
            }
        }
        // A pre-sleep replay can be too old to keep even with free slots. Reject it before
        // updating the clock or reporting fresh weather to the client's silence fade.
        if (!held.isEmpty() && frame.tick < held.getLast().frame.tick - PRUNE_TICKS) return false;
        if (held.size() >= MAX_FRAMES && frame.step < held.getFirst().frame.step) return false;
        if (clock != null) offerClock(clock);
        correcting(() -> insert(frame, far, clock));
        // A render read can occur as soon as the first frame and clock are present,
        // before advance initializes the tick state. Use this world's time for that read.
        if (!clockInit) {
            rebaseFades(gameTime);
            lastGame = gameTime;
            if (anchored) est = anchorWT + (lastGame - anchorGame);
        }
        if (first && !held.isEmpty()) {
            introStartGame = gameTime;
            if (lastPoint != null && lastPoint.surfaceValid()) {
                surface = new FadeSurface(lastPoint, waterNeutral(), frame);
            }
        }
        return true;
    }

    private static boolean coversCentre(WeatherFrame old, WeatherFrame next) {
        int dx = next.originX + next.cellsX / 2 - old.originX;
        int dz = next.originZ + next.cellsZ / 2 - old.originZ;
        if (old.topology == PlanetConfig.Topology.WRAPPED) {
            dx = Math.floorMod(dx, old.globalCellsX);
            dz = Math.floorMod(dz, old.globalCellsZ);
        }
        return dx >= 0 && dx < old.cellsX && dz >= 0 && dz < old.cellsZ;
    }

    private void insert(WeatherFrame frame, FarWindow far, WindowCodec.Clock clock) {
        Held h = new Held(frame, far, clock);
        int at = 0;
        boolean replaced = false;
        for (; at < held.size(); at++) {
            long s = held.get(at).frame.step;
            if (s == frame.step) {
                held.set(at, h);
                replaced = true;
                break;
            }
            if (s > frame.step) break;
        }
        if (!replaced) held.add(at, h);
        while (held.size() > MAX_FRAMES) held.remove(0);
        long newest = held.get(held.size() - 1).frame.tick;
        while (held.size() > 1 && held.get(0).frame.tick < newest - PRUNE_TICKS) held.remove(0);
    }

    // ============================================================================================ the clock and the tick

    /**
     * One game tick: moves the clock, decides hold or blend, picks the pair and builds the {@link AtmosphereNow}.
     * {@code camera} and {@code feet} are the two probes; null probes keep the previous ones.
     */
    public AtmosphereNow advance(long gameTime, Probe camera, Probe feet) {
        // The destination can still be inside the same near window. Its frame
        // pair and clock remain usable, but the outgoing player's adjustments
        // and any in-progress sleep blend belong to the previous location.
        Probe previousCam = camProbe, previousFeet = feetProbe;
        boolean movedCell = false;
        if (shownValid && camera != null && camProbe != null && !held.isEmpty()) {
            WeatherFrame frame = held.getLast().frame;
            double width = wrapWidth(frame);
            if (WindowSchedule.teleported(camera.x() - camProbe.x(), camera.z() - camProbe.z(),
                    width * frame.globalCellsX, width * frame.globalCellsZ)) discardCorrections();
            else if (!layers.isEmpty() || offCam[5] != 0 || offFeet[5] != 0
                    || precipitationOffset(offCam) || precipitationOffset(offFeet)) {
                double dx = WeatherSampler.fold(camera.x() - camProbe.x(), width * frame.globalCellsX);
                double dz = WeatherSampler.fold(camera.z() - camProbe.z(), width * frame.globalCellsZ);
                double cell = WeatherSampler.cellWidth(frame);
                movedCell = dx * dx + dz * dz >= cell * cell;
            }
        }
        if (camera != null) camProbe = camera;
        if (feetProbe == null || feet != null) feetProbe = feet != null ? feet : camProbe;
        double g = gameTime;
        rebaseFades(g);
        if (!ready() || camProbe == null) {
            lastGame = g;
            now = AtmosphereNow.EMPTY;
            return now;
        }
        double dg = clockInit ? Math.max(0, g - lastGame) : 0;
        double target = anchorWT + (g - anchorGame);
        if (!clockInit) {
            est = target;
            clockInit = true;
            lastRate = 1;
            lastFlashTick = (long) Math.floor(est);
        } else {
            double err = target - (est + dg);
            if (Math.abs(err) > REANCHOR_TICKS) {
                est = target;
                lastRate = 1;
                reanchorHold = true;
                // A delayed window may always trail the running clock by a full step. Wait for the
                // original jump's bracket, then allow normal bounded extrapolation.
                reanchorBracket = AtmosphereScheduler.bracketStart(anchorWT);
            } else {
                lastRate = AtmosMath.clamp(1 + err / SLEW_TICKS, SLEW_MIN, SLEW_MAX);
                est += dg * lastRate;
            }
        }
        lastGame = g;
        double wt = est;
        double decay = dg == 0 ? 1 : ONE_TICK_DECAY;
        for (int i = 0; i < N; i++) {
            offCam[i] = decayed(i, afterGap(i, offCam[i], dg), decay);
            offFeet[i] = decayed(i, afterGap(i, offFeet[i], dg), decay);
        }

        if (surface instanceof BlendSurface bs) surface = bs.settled(g);
        camLoss = easedLoss(camProbe, camLoss, dg);
        feetLoss = feetProbe == camProbe ? camLoss : easedLoss(feetProbe, feetLoss, dg);
        if (!layers.isEmpty() && g - fadeStart >= fadeLen) layers.clear();
        Held newest = held.get(held.size() - 1);
        // A positive stale age means the server has stopped advancing the field. Keep
        // interpolating through its published bracket, then hold at the same endpoint.
        // A stale point sent before a newer window cannot certify that window as paused.
        boolean staleEnd = pointStale > 0 && wt >= newest.frame.tick
                && (newest.clock == null || lastPoint.clock().serverGameTime() >= newest.clock.serverGameTime());
        boolean late = staleEnd || wt - newest.frame.tick > WeatherSampler.DEAD_RECKON_TICKS;
        // A pause can first be reported after the ordinary extrapolation hold began.
        boolean entering = holding
                ? staleEnd && !reanchorHold && (heldSel.extrap > 0 || newest.frame.tick > heldSel.b.tick)
                : reanchorHold || late;
        if (entering) {
            recoveryWaitStart = Long.MIN_VALUE;
            holding = true;
            layers.clear();
            blendStartGame = Double.NEGATIVE_INFINITY;
            heldValid = false;
            if (reanchorHold && now.ready()) {
                // A window carries its own clock. Inserting it may have pruned the entire pre-sleep pair
                // before this tick. Freeze the pair that actually reached the player.
                layerSel(heldSel, now.frameA(), now.frameB(), now.weatherTick(), now.extrapolateTicks());
            } else if (shownValid && !staleEnd) {
                select(newest.frame.tick + WeatherSampler.DEAD_RECKON_TICKS, false, heldSel);
            } else {
                select(wt, true, heldSel);
            }
            heldSel.hold = true;
            heldHa = find(heldSel.a);
            heldHb = find(heldSel.b);
            heldValid = true;
            truth(camProbe, heldSel, g, vecA);
            truth(feetProbe, heldSel, g, vecB);
            if (shownValid) {
                for (int i = 0; i < N; i++) {
                    offCam[i] = shownCam[i] - vecA[i];
                    offFeet[i] = shownFeet[i] - vecB[i];
                }
            }
        }

        if (holding && staleFactor(g) == 0) expiredThrough = heldSel.b.tick;

        // A clock alone must not release into skipped time. If the bracket came with it, waiting for
        // another packet would freeze the new view for an extra publishing interval.
        boolean resume = holding && !late && newest.frame.tick > heldSel.b.tick
                && (!reanchorHold || newest.frame.tick >= reanchorBracket);
        // After a fully faded pause, a usable window can beat its healthy point.
        // Starting the blend while the stale factor is zero would fade the
        // incoming shower twice when the healthy point arrives.
        // Allow one point interval from the first usable window, even on resends.
        if (resume && pointStale > 0 && heldSel.b.tick <= expiredThrough) {
            if (recoveryWaitStart == Long.MIN_VALUE) recoveryWaitStart = gameTime;
            resume = gameTime < recoveryWaitStart || g - recoveryWaitStart >= WindowSchedule.POINT_TICKS;
        }
        // A sleep clock or its first usable window can arrive after a stall. The
        // jump blend starts from the outgoing view, not the new pair's offsets.
        // Age that view through the missed game ticks only, never the skipped night.
        if (dg > 1 && shownValid && (entering || resume) && heldSel.b.tick > expiredThrough) {
            if (!entering) {
                truth(camProbe, heldSel, g, vecA);
                truth(feetProbe, heldSel, g, vecB);
            }
            ageHeld(shownCam, vecA, offCam, dg);
            ageHeld(shownFeet, vecB, offFeet, dg);
        }
        if (resume) {
            holding = heldValid = reanchorHold = false;
            heldHa = heldHb = null;
            blendStartGame = shownValid ? g : Double.NEGATIVE_INFINITY;
            System.arraycopy(shownCam, 0, fromCam, 0, N);
            System.arraycopy(shownFeet, 0, fromFeet, 0, N);
            if (heldSel.b.tick <= expiredThrough) {
                clearPrecipitation(fromCam);
                clearPrecipitation(fromFeet);
            }
            java.util.Arrays.fill(offCam, 0);
            java.util.Arrays.fill(offFeet, 0);
            if (shownValid) generation++; // a simultaneous teleport already invalidated the view
            lastFlashTick = (long) Math.floor(wt);
        }
        select(wt, holding, sel);
        if (resume) {
            if (shownValid)
                freeze(new Layer(heldSel.a, heldSel.b, heldSel.tick, heldSel.extrap, sel.a, sel.b, sel.extrap, sel.tick), g);
            heldSel.a = heldSel.b = null;
        }
        truth(camProbe, sel, g, vecA);
        truth(feetProbe, sel, g, vecB);
        double blend = blendProgress(g);
        if (!holding && blend >= 1 && !layers.isEmpty()) {
            checkLocalFade(previousCam, camProbe, vecA, offCam, g, movedCell);
            checkLocalFade(previousFeet, feetProbe, vecB, offFeet, g, movedCell);
        } else if (movedCell && !holding && blend >= 1) {
            checkSettledMove(previousCam, shownCam, vecA, offCam);
            checkSettledMove(previousFeet, shownFeet, vecB, offFeet);
        }
        double mix = blend >= 1 ? 1 : blend * blend * (3 - 2 * blend);
        for (int i = 0; i < N; i++) {
            // A late wet frame can leave a negative correction larger than the
            // remaining shower. Discard only the excess already hidden by the
            // zero clamp, or it can cancel the next shower after a dry interval.
            // Keep the full correction while mixing in a held view.
            if (blend >= 1 && (i == 0 || i == 1 || i == 2 || i == 14 || i == 15)) { // rain/snow intensity and rate, hail diameter
                if (offCam[i] < -vecA[i]) offCam[i] = -vecA[i];
                if (offFeet[i] < -vecB[i]) offFeet[i] = -vecB[i];
            }
            float c = vecA[i] + offCam[i], f = vecB[i] + offFeet[i];
            if (blend < 1) {
                c = (float) (fromCam[i] + (c - fromCam[i]) * mix);
                f = (float) (fromFeet[i] + (f - fromFeet[i]) * mix);
            }
            shownCam[i] = limit(i, c);
            shownFeet[i] = limit(i, f);
        }
        if (blend >= 1) {
            fadeDryPhase(vecA, shownCam, offCam);
            fadeDryPhase(vecB, shownFeet, offFeet);
        }
        shownValid = true;
        if (sel.b.tick <= expiredThrough) {
            // A stalled client can skip the fade and still carry a positive offset.
            clearPrecipitation(shownCam);
            clearPrecipitation(shownFeet);
        }

        cellBuf.clear();
        cellsMixed(sel, g, cellBuf);
        flashBuf.clear();
        long to = (long) Math.floor(wt);
        if (!holding) {
            if (lastFlashTick != Long.MIN_VALUE && to > lastFlashTick && to - lastFlashTick <= 4 * AtmosState.STEP_TICKS) {
                WeatherSampler.flashes(sel.a, sel.b, camProbe.x(), camProbe.z(), CELL_RADIUS, lastFlashTick, to, flashBuf);
            }
            lastFlashTick = Math.max(lastFlashTick, to);
        } else {
            lastFlashTick = to;
        }

        double span = sel.b != null && sel.a != null && sel.b.tick > sel.a.tick ? sel.b.tick - sel.a.tick : AtmosState.STEP_TICKS;
        double alpha = sel.a == null || sel.a == sel.b ? 0 : AtmosMath.clamp((sel.tick - sel.a.tick) / span, 0, 1);
        now = new AtmosphereNow(true, newest.frame.sourceId, generation, gameTime, wt, 1 - blend, introRamp(g),
                staleFactor(g), holding, sel.a, sel.b, alpha, holding ? 0 : sel.extrap, AtmosphereNow.Player.of(shownCam.clone()),
                AtmosphereNow.Player.of(shownFeet.clone()), List.copyOf(cellBuf), List.copyOf(flashBuf));
        return now;
    }

    // ============================================================================================ live reads

    /** The weather tick of a render frame: the clock estimate at the last tick plus the partial tick at the clock's rate. */
    public double weatherTick(double partial) {
        return est + partial * lastRate;
    }

    /** The weight of the held pre-jump state, 1 to 0 over {@link #BLEND_TICKS}; 0 when no blend runs. */
    public double jumpBlend() {
        return 1 - blendProgress(lastGame);
    }

    /** Frame {@code A}, frame {@code B} and the position between them at the last tick (null frames before the first). */
    public Pair pair() {
        if (!ready()) return new Pair(null, null, 0);
        Sel s = new Sel();
        select(est, holding, s);
        double span = s.b.tick > s.a.tick ? s.b.tick - s.a.tick : AtmosState.STEP_TICKS;
        return new Pair(s.a, s.b, s.a == s.b ? 0 : AtmosMath.clamp((s.tick - s.a.tick) / span, 0, 1));
    }

    /**
     * The live sample at any point and render-frame time, with the surface fade, the intro ramp and the stale fade but
     * no correction. Each call counts against the caller's cost budget.
     */
    public WeatherSample sampleAt(double x, double y, double z, double groundY, double partial, WeatherSample out) {
        WeatherSample s = out == null ? new WeatherSample() : out;
        if (!ready()) {
            WeatherSampler.sample(null, null, x, y, z, groundY, 0, null, s);
            return s;
        }
        select(weatherTick(partial), holding, sel2);
        read(sel2, x, y, z, groundY, s);
        mixInto(sel2, x, y, z, groundY, lastGame + partial, s);
        scale(s, staleFactor(lastGame) * introRamp(lastGame), introRamp(lastGame));
        return s;
    }

    /** The advecting grid wind at a point and render-frame time ({@link WeatherSampler#gridWind}); no terrain factor, no gust rings. */
    public void steeringAt(double x, double z, double partial, double[] outXZ) {
        if (!ready()) {
            outXZ[0] = outXZ[1] = 0;
            return;
        }
        if (holding) {
            outXZ[0] = outXZ[1] = 0;
            return;
        }
        select(weatherTick(partial), holding, sel2);
        WeatherSampler.gridWind(sel2.a, sel2.b, x, z, sel2.tick, sel2.extrap, outXZ);
    }

    /** {@link #sampleAt(double, double, double, double, double, WeatherSample)} with the frame's mean surface as ground. */
    public WeatherSample sampleAt(double x, double y, double z, double partial, WeatherSample out) {
        return sampleAt(x, y, z, Double.NaN, partial, out);
    }

    /** Calls {@code each} with the interpolated cells within {@link #CELL_RADIUS} of the camera at a render-frame time. */
    public void forEachCell(double partial, Consumer<CellView> each) {
        if (!ready() || camProbe == null) return;
        select(weatherTick(partial), holding, sel2);
        List<CellView> out = new ArrayList<>();
        cellsMixed(sel2, lastGame + partial, out);
        for (CellView c : out) each.accept(c);
    }

    /** The synoptic systems within {@code radius} blocks of the camera at a render-frame time, into {@code out}. */
    public void systems(double partial, double radius, List<SystemView> out) {
        out.clear();
        if (!ready() || camProbe == null) return;
        select(weatherTick(partial), holding, sel2);
        WeatherSampler.systems(sel2.a, sel2.b, camProbe.x(), camProbe.z(), radius, sel2.tick, out);
    }

    /** The far window between the pair's frames at a render-frame time (see {@link FarView}). */
    public FarView far(double partial) {
        if (!ready()) return new FarView(null, null, 0, 0, 0, 0, 0);
        double wt = weatherTick(partial);
        select(wt, holding, sel2);
        boolean frozen = holding && heldValid;
        Held ha = frozen ? heldHa : find(sel2.a), hb = frozen ? heldHb : find(sel2.b);
        Held wind = hb != null ? hb : held.get(held.size() - 1);
        FarWindow fa = ha != null && ha.far != null ? ha.far : hb != null ? hb.far : null;
        FarWindow fb = hb != null && hb.far != null ? hb.far : fa;
        if (fa == null) fa = fb;
        double span = sel2.b.tick > sel2.a.tick ? sel2.b.tick - sel2.a.tick : AtmosState.STEP_TICKS;
        double alpha = sel2.a == sel2.b ? 0 : AtmosMath.clamp((sel2.tick - sel2.a.tick) / span, 0, 1);
        double motion = sel2.b.motionScale;
        double vx = wind.windX / WeatherSampler.TICKS_PER_SECOND * motion, vz = wind.windZ / WeatherSampler.TICKS_PER_SECOND * motion;
        double ta = sel2.tick - sel2.a.tick, tb = sel2.tick - sel2.b.tick;
        return new FarView(fa, fb, alpha, vx * ta, vz * ta, vx * tb, vz * tb);
    }

    /**
     * The flashes with a tick in {@code [fromTick, toTick)} within {@link #CELL_RADIUS} of the camera, from the pair held at
     * the last tick (for P2-9 and P2-10), into {@code out}.
     */
    public void flashes(long fromTick, long toTick, List<FlashEvent> out) {
        out.clear();
        if (!ready() || camProbe == null || holding) return;
        select(est, false, sel2);
        WeatherSampler.flashes(sel2.a, sel2.b, camProbe.x(), camProbe.z(), CELL_RADIUS, fromTick, toTick, out);
    }

    // ============================================================================================ internals

    private Held find(WeatherFrame f) {
        for (Held h : held) if (h.frame == f) return h;
        return null;
    }

    /** The mean-surface water proxy of the sampler at the centre cell of the newest frame (the surface's neutral). */
    private double waterNeutral() {
        if (held.isEmpty()) return 0;
        WeatherFrame f = held.get(held.size() - 1).frame;
        int c = f.cellCount() / 2;
        double hm = f.cellCount() > 0 && f.grid.length >= f.cellCount() * WeatherFrame.CELL_BYTES
                ? f.value(c, WeatherFrame.Field.H_MEAN_Y) : 63;
        return AtmosMath.smooth((CloudGeometry.SEA_Y + 4 - hm) / 8);
    }

    private void select(double wt, boolean hold, Sel s) {
        int n = held.size();
        if (hold && heldValid && s != heldSel) {
            s.a = heldSel.a;
            s.b = heldSel.b;
            s.tick = heldSel.tick;
            s.extrap = heldSel.extrap;
            s.hold = true;
            return;
        }
        s.hold = hold;
        s.extrap = 0;
        if (n == 0) {
            s.a = s.b = null;
            s.tick = wt;
            return;
        }
        WeatherFrame newest = held.get(n - 1).frame;
        if (n == 1) {
            s.a = s.b = newest;
        } else if (hold || wt >= newest.tick) {
            s.a = held.get(n - 2).frame;
            s.b = newest;
        } else {
            int i = 0;
            while (i < n - 2 && held.get(i + 1).frame.tick <= wt) i++;
            s.a = held.get(i).frame;
            s.b = held.get(i + 1).frame;
        }
        if (hold) {
            s.tick = newest.tick;
        } else {
            s.tick = wt;
            if (wt > newest.tick) s.extrap = Math.min(wt - newest.tick, WeatherSampler.DEAD_RECKON_TICKS);
        }
    }

    // Identical resends must not retime active fades or evict a real correction from the
    // bounded layer list. A different bracket is equivalent only for an unchanged still field.
    private static boolean sameWeather(WeatherFrame a, WeatherFrame b, Sel next) {
        if (!a.sameFields(next.a) || !b.sameFields(next.b)) return false;
        if (a.tick == next.a.tick && b.tick == next.b.tick) return true;
        return a.sameFields(b) && a.stationary();
    }

    /** Runs {@code change}; when the displayed truth at the current weather tick differs, adds the difference to the offsets. */
    private void correcting(Runnable change) {
        boolean can = shownValid && ready() && camProbe != null && !holding;
        if (!can) {
            change.run();
            return;
        }
        double wt = est;
        double g = lastGame;
        select(wt, holding, sel2);
        truth(camProbe, sel2, g, vecC);
        truth(feetProbe, sel2, g, vecD);
        WeatherFrame oldA = sel2.a, oldB = sel2.b;
        double oldExtrap = sel2.extrap;
        change.run();
        select(wt, holding, sel);
        if (oldA != null && (sel.a != oldA || sel.b != oldB) && !sameWeather(oldA, oldB, sel)) {
            // freeze the old pair as it was shown at this tick and ease its difference to the new pair out, so the sampled
            // scalars and the cells never step and the old slope is never carried on
            freeze(new Layer(oldA, oldB, oldExtrap, sel.a, sel.b, sel.extrap, wt), g);
        }
        truth(camProbe, sel, g, vecA);
        truth(feetProbe, sel, g, vecB);
        for (int i = 0; i < N; i++) {
            offCam[i] += vecC[i] - vecA[i];
            offFeet[i] += vecD[i] - vecB[i];
        }
    }

    /** One read of the sampler at a selection (a late pair is held at its frame's end: the sampler's own extrapolation only). */
    private void read(Sel s, double x, double y, double z, double groundY, WeatherSample out) {
        WeatherSampler.sample(s.a, s.b, x, y, z, groundY, s.tick, surface, out, s.extrap);
        if (s.b.tick <= expiredThrough) scale(out, 0, 1);
    }

    private static boolean precipitationOffset(float[] v) {
        return v[0] != 0 || v[1] != 0 || v[2] != 0 || v[11] != 0 || v[17] != 0;
    }

    // Once the spatial fade is over, its slower scalar tail belongs to the old probe.
    // A whole-cell jump must start with the destination's precipitation and associated sky.
    private void checkSettledMove(Probe previous, float[] shown, float[] local, float[] offset) {
        if (precipitationOffset(offset)) {
            boolean amounts = offset[0] != 0 || offset[1] != 0;
            clearPrecipitation(offset);
            if (!amounts) return;
        } else {
            // Sky alone: keep the fade for a front arriving at both sites.
            if (previous == null || offset[5] == 0 || shown[0] > 0 || shown[1] > 0
                    || (local[0] == 0 && local[1] == 0)) return;
            read(sel, previous.x(), previous.y(), previous.z(), previous.groundY(), tmp);
            if (tmp.rainIntensity > 0 || tmp.snowIntensity > 0) return;
        }
        java.util.Arrays.fill(offset, 5, 10, 0);
        offset[12] = offset[13] = 0;
    }

    // A one-tick move of a cell or more can stay inside the packet window. A late front at
    // departure can change sky and fog even without a precipitation correction. Keep
    // the normal fade if any retained replacement changed that weather at the destination.
    private void checkLocalFade(Probe previous, Probe probe, float[] local, float[] offset, double g, boolean movedCell) {
        boolean amounts = offset[0] != 0 || offset[1] != 0;
        if (!amounts && (!movedCell || (!precipitationOffset(offset) && offset[5] == 0 && offset[6] == 0
                && offset[7] == 0 && offset[8] == 0 && offset[9] == 0 && offset[12] == 0 && offset[13] == 0))) return;
        // A loaded heightmap can replace the regional mean even at unchanged X/Z.
        // Recheck a carried rain/snow swap only on new ground with a pure local phase.
        boolean phaseMove = previous != null && Double.isFinite(probe.groundY()) && probe.groundY() != previous.groundY()
                && ((local[0] == 0) != (local[1] == 0))
                && ((offset[0] > 0 && offset[1] < 0) || (offset[1] > 0 && offset[0] < 0));
        if (!movedCell && !phaseMove) return;
        boolean sameSky = true, sameFog = true, sameSun = true, sameHazards = true, sameSleet = true;
        for (Layer l : layers) {
            layerSel(selF, l.fa, l.fb, l.ftick, l.fext);
            layerSel(selN, l.na, l.nb, l.tick, l.next);
            truth(probe, selF, g, vecC);
            truth(probe, selN, g, vecD);
            if (vecC[0] != vecD[0] || vecC[1] != vecD[1] || vecC[14] != vecD[14] || vecC[15] != vecD[15]) return;
            sameSleet &= vecC[17] == vecD[17];
            sameHazards &= vecC[2] == vecD[2] && vecC[11] == vecD[11] && vecC[16] == vecD[16] && sameSleet;
            if (!sameHazards && !phaseMove) return;
            // Only remove companion darkness and cover if they were also unchanged here.
            sameSky &= java.util.Arrays.equals(vecC, 5, 10, vecD, 5, 10);
            sameFog &= vecC[12] == vecD[12];
            sameSun &= vecC[13] == vecD[13];
        }
        if (movedCell && sameHazards) {
            if (sameSky) java.util.Arrays.fill(offset, 5, 10, 0);
            if (sameFog) offset[12] = 0;
            if (sameSun) offset[13] = 0;
            // Hail diameter can change even with unchanged rain and snow rates.
            clearPrecipitation(offset);
            return;
        }
        // Pellets can replace flakes without changing the solid budget. Retire an
        // unchanged destination's pellet correction independently of the other fades.
        if (sameSleet) offset[17] = 0;
        // A real change in pellets can coexist with identical liquid and solid budgets.
        if (amounts) offset[0] = offset[1] = offset[14] = offset[15] = 0;
    }

    private static void fadeDryPhase(float[] truth, float[] shown, float[] offset) {
        // Pellets are part of the solid intensity. Player.of clips them for display,
        // but a hidden correction of either sign can reclassify the next snowfall.
        // Once the incoming solid channel is dry, keep only the visible outgoing part.
        if (truth[1] == 0 && offset[17] != 0) {
            shown[17] = offset[17] = Math.min(shown[17], shown[1]);
        }
        // A late front can leave a full signed freezing fraction even for a weak
        // shower. With no incoming liquid, fade it with the outgoing intensity
        // down to the last rain step. Invert the sampler's intensity curve since
        // the displayed rate can decay much faster. Retire the offset too so it
        // cannot promote or suppress a different shower after a dry interval.
        if (truth[14] != 0 || offset[11] == 0) return;
        double intensity = Math.max(0, shown[0] - RAIN_BOUND);
        double rate = -WeatherSampler.P0 * StrictMath.log1p(-intensity);
        shown[11] = offset[11] = Math.min(shown[11], (float) WeatherSampler.smoothRain(rate));
    }

    private static void clearPrecipitation(float[] v) {
        // AtmosphereNow.Player order, matching the precipitation fields in scale().
        v[0] = v[1] = v[2] = v[11] = v[14] = v[15] = v[16] = v[17] = 0;
    }

    /** The fraction of the fade still to run at game time {@code g}, linear (the lowest peak rate for a given length). */
    private double remaining(double g) {
        return layers.isEmpty() ? 0 : 1 - AtmosMath.clamp((g - fadeStart) / fadeLen, 0, 1);
    }

    /**
     * Adds a layer at game time {@code g}: what is still shown of the earlier layers is kept by scaling them (the new layer
     * holds the old pair as shown now), a layer under 1e-3 of its share is pruned (the oldest drops only past {@link #MAX_LAYERS}), and the length is chosen once.
     */
    private void freeze(Layer layer, double g) {
        double keep = remaining(g);
        for (Layer l : layers) l.base *= keep;
        layers.removeIf(l -> l.base < 1e-3);
        while (layers.size() >= MAX_LAYERS) layers.remove(0);
        layers.add(layer);
        fadeStart = g;
        fadeLen = VIEW_BLEND_TICKS;
        fadeCellD = 0;
        if (camProbe == null) return;
        // |D| at the camera against the bound of each field, once: R = clamp(max |D_f| / bound_f, 40, 200)
        double x = camProbe.x(), y = camProbe.y(), z = camProbe.z(), gy = camProbe.groundY();
        read(sel, x, y, z, gy, probe0);
        read(sel, x, y, z, gy, probe1);
        applyLayers(probe1, 1, x, y, z, gy);
        double r = Math.abs(probe1.rainIntensity - probe0.rainIntensity) / RAIN_BOUND;
        r = Math.max(r, Math.max(Math.abs(probe1.windX - probe0.windX), Math.abs(probe1.windZ - probe0.windZ)) / WIND_BOUND);
        r = Math.max(r, Math.abs(probe1.cloudLow - probe0.cloudLow) / CLOUD_BOUND);
        r = Math.max(r, Math.abs(probe1.cloudMid - probe0.cloudMid) / CLOUD_BOUND);
        r = Math.max(r, Math.abs(probe1.cloudHigh - probe0.cloudHigh) / CLOUD_BOUND);
        r = Math.max(r, Math.abs(probe1.airC - probe0.airC) / AIR_BOUND);
        WeatherSampler.cells(sel.a, sel.b, camProbe.x(), camProbe.z(), CELL_RADIUS, sel.tick, cellsP);
        double[][] at = new double[cellsP.size()][];
        for (int i = 0; i < at.length; i++) at[i] = new double[] {cellsP.get(i).id, cellsP.get(i).x, cellsP.get(i).z};
        applyCellLayers(cellsP, 1, false);
        double width = wrapWidth(sel.b);
        for (int i = 0; i < at.length; i++) {
            fadeCellD = Math.max(fadeCellD, StrictMath.hypot(
                    WeatherSampler.fold(cellsP.get(i).x - at[i][1], width * sel.b.globalCellsX),
                    WeatherSampler.fold(cellsP.get(i).z - at[i][2], width * sel.b.globalCellsZ)));
        }
        r = Math.max(r, fadeCellD / CELL_BOUND);
        fadeLen = AtmosMath.clamp(Double.isFinite(r) ? r : VIEW_BLEND_MAX_TICKS, VIEW_BLEND_TICKS, VIEW_BLEND_MAX_TICKS);
    }

    /** The largest per-tick displacement the running fade still adds to a listed cell, blocks (0 when none runs). */
    double cellFadeRate(double g) {
        return remaining(g) > 0 ? fadeCellD / fadeLen : 0;
    }

    /** The game time the running fade started at. */
    double fadeStartGame() {
        return fadeStart;
    }

    /** The length chosen for the running fade, ticks (0 when none runs). */
    double fadeLength() {
        return layers.isEmpty() ? 0 : fadeLen;
    }

    private void layerSel(Sel s, WeatherFrame a, WeatherFrame b, double tick, double extrap) {
        s.a = a;
        s.b = b;
        s.tick = tick;
        s.extrap = extrap;
        s.hold = false;
    }

    /** Height scratch for one deck. Missing layers have base = top = ground and contribute no altitude. */
    private static final class DeckFade {
        double base, top, weight;
        float ground;

        void reset(float fallback) {
            base = top = weight = 0;
            ground = fallback;
        }

        void add(double share, float lo, float hi) {
            if (hi <= lo) {
                ground = lo;
                return;
            }
            base += share * lo;
            top += share * hi;
            weight += share;
        }

        float base(float cover) { return weight > 0 && cover > 0 ? (float) (base / weight) : ground; }
        float top(float cover) { return weight > 0 && cover > 0 ? (float) (top / weight) : ground; }
    }

    private final DeckFade low = new DeckFade(), mid = new DeckFade(), high = new DeckFade(), overhead = new DeckFade();

    private void addDecks(WeatherSample s, double share) {
        low.add(share, s.lowBaseY, s.lowTopY);
        mid.add(share, s.midBaseY, s.midTopY);
        high.add(share, s.highBaseY, s.highTopY);
        overhead.add(share, s.cloudBaseY, s.cloudTopY);
    }

    /** Adds {@code coef * base * (F - N)} of every layer to a read of the new pair. */
    private void applyLayers(WeatherSample s, double coef, double x, double y, double z, double groundY) {
        float ground = Double.isFinite(groundY)
                ? WeatherSampler.heightFloat(AtmosMath.clamp(groundY, CloudGeometry.MIN_Y, CloudGeometry.TOP_Y))
                : s.fogTopY;
        low.reset(ground);
        mid.reset(ground);
        high.reset(ground);
        overhead.reset(ground);
        double previous = 0;
        // A clear sample stores ground in fogTopY. Like the deck sentinels,
        // that height must not collapse a fog layer that is still fading out.
        boolean incomingFog = s.fogDensity > 0;
        boolean outgoingFogLayer = false;
        double fogHeight = 0, fogWeight = 0;
        // In the sampler, reciprocal visibility is linear in rain, snow, fog and inCloud.
        double extinction = 1.0 / s.visibilityBlocks;
        // Correct the amount of drizzle alongside the other rates. Blending shares
        // directly would turn the last drops into ordinary rain on a fade to clear.
        double drizzle = drizzleRate(s);
        for (Layer l : layers) {
            float c = (float) (coef * l.base);
            if (c <= 1e-6f) continue;
            layerSel(selF, l.fa, l.fb, l.ftick, l.fext);
            layerSel(selN, l.na, l.nb, l.tick, l.next);
            // CL-9: the two reads differ by what the correction moves, so they carry the caller's textureless request too.
            mixF.textureless = mixN.textureless = s.textureless;
            read(selF, x, y, z, groundY, mixF);
            read(selN, x, y, z, groundY, mixN);
            // The layers run oldest to newest with nondecreasing coefficients. Each pose keeps the
            // share left after the older one, even for several replacements received in a single tick.
            addDecks(mixF, c - previous);
            if (mixF.fogDensity > 0 && c > previous) {
                fogHeight += (c - previous) * mixF.fogTopY;
                fogWeight += c - previous;
                outgoingFogLayer |= mixF.lowType == AtmosMicrophysics.LowType.FOG.ordinal();
            } else if (mixF.fogDensity == 0 && !Double.isFinite(groundY)) {
                ground = mixF.fogTopY;
            }
            previous = c;
            extinction += c * (1.0 / mixF.visibilityBlocks - 1.0 / mixN.visibilityBlocks);
            drizzle += c * (drizzleRate(mixF) - drizzleRate(mixN));
            addDiff(s, mixF, mixN, c);
        }
        if (previous > 0) {
            addDecks(s, 1 - previous);
            s.visibilityBlocks = (float) (1.0 / AtmosMath.clamp(extinction, 1.0 / WeatherSampler.CLEAR_VISIBILITY, 1));
            clampSample(s);
            if (incomingFog) {
                fogHeight += (1 - previous) * s.fogTopY;
                fogWeight += 1 - previous;
            }
            if (s.fogDensity == 0) {
                s.fogTopY = ground;
            } else if (fogWeight > 0) {
                s.fogTopY = (float) (fogHeight / fogWeight);
                if (outgoingFogLayer && s.lowType == AtmosMicrophysics.LowType.NONE.ordinal())
                    s.lowType = (byte) AtmosMicrophysics.LowType.FOG.ordinal();
            }
            double total = s.rainMmPerTick + s.snowMmPerTick;
            s.drizzle = total > 0 ? (float) Math.clamp(drizzle / total, 0, 1) : 0;
        }
    }

    private static double drizzleRate(WeatherSample s) {
        return (s.rainMmPerTick + s.snowMmPerTick) * (double) s.drizzle;
    }

    /** Eases {@code s} (the new pair's read) with the frozen differences of the pairs it replaced: {@code g} is the game time of the read. */
    private void mixInto(Sel at, double x, double y, double z, double groundY, double g, WeatherSample s) {
        if (layers.isEmpty()) return;
        double c = remaining(g);
        if (c <= 0) return;
        applyLayers(s, c, x, y, z, groundY);
    }

    private static final double ONE_TICK_DECAY = StrictMath.exp(-1 / TAU);

    private static void ageHeld(float[] shown, float[] truth, float[] offset, double elapsed) {
        for (int i = 0; i < N; i++) {
            offset[i] = afterGap(i, shown[i] - truth[i], elapsed);
            shown[i] = limit(i, truth[i] + offset[i]);
        }
    }

    /** Apply the skipped ticks before the current one. Large corrections lose a fixed amount
     * per tick until the exponential tail fits under the cap. Never loop over elapsed time. */
    private static float afterGap(int i, float off, double elapsed) {
        if (elapsed <= 1 || off == 0) return off;
        double ticks = elapsed - 1;
        double magnitude = Math.abs(off), cap = .5 * STEP_BOUND[i];
        double threshold = cap / (1 - ONE_TICK_DECAY);
        double capped = Math.clamp(Math.ceil((magnitude - threshold) / cap), 0, ticks);
        double next = (magnitude - capped * cap) * StrictMath.exp(-(ticks - capped) / TAU);
        return (float) Math.copySign(next, off);
    }

    /** The correction offset after one tick: {@code off * decay}, but never faster than half the scalar's bound per tick. */
    static float decayed(int i, float off, double decay) {
        float next = off * (float) decay;
        double cap = 0.5 * STEP_BOUND[i];
        float step = off - next;
        if (Math.abs(step) > cap) next = off - (float) Math.copySign(cap, step);
        return next;
    }

    private void clampSample(WeatherSample s) {
        s.rainIntensity = Math.clamp(s.rainIntensity, 0f, 1f);
        s.snowIntensity = Math.clamp(s.snowIntensity, 0f, 1f);
        s.sleet = Math.clamp(s.sleet, 0f, Math.max(0, s.snowIntensity));
        s.freezingRain = Math.clamp(s.freezingRain, 0f, 1f);
        s.virga = Math.clamp(s.virga, 0f, 1f);
        s.marineAir = Math.clamp(s.marineAir, 0f, 1f);
        s.cloudLow = Math.clamp(s.cloudLow, 0f, 1f);
        s.cloudMid = Math.clamp(s.cloudMid, 0f, 1f);
        s.cloudHigh = Math.clamp(s.cloudHigh, 0f, 1f);
        s.cloudConvective = Math.clamp(s.cloudConvective, 0f, 1f);
        s.lowBaseY = low.base(s.cloudLow);
        s.lowTopY = low.top(s.cloudLow);
        s.midBaseY = mid.base(s.cloudMid);
        s.midTopY = mid.top(s.cloudMid);
        s.highBaseY = high.base(s.cloudHigh);
        s.highTopY = high.top(s.cloudHigh);
        // A low deck giving way to a high one can leave both visible during the fade.
        // Include the sampled envelope for towers, which have no separate heights on WeatherSample.
        float base = s.cloudConvective > 0 ? overhead.base(s.cloudConvective) : Float.POSITIVE_INFINITY;
        float top = s.cloudConvective > 0 ? overhead.top(s.cloudConvective) : Float.NEGATIVE_INFINITY;
        if (s.cloudLow > 0) {
            base = Math.min(base, s.lowBaseY);
            top = Math.max(top, s.lowTopY);
        }
        if (s.cloudMid > 0) {
            base = Math.min(base, s.midBaseY);
            top = Math.max(top, s.midTopY);
        }
        if (s.cloudHigh > 0) {
            base = Math.min(base, s.highBaseY);
            top = Math.max(top, s.highTopY);
        }
        s.cloudBaseY = Float.isFinite(base) ? base : overhead.ground;
        s.cloudTopY = Float.isFinite(top) ? top : overhead.ground;
        s.inCloud = Math.clamp(s.inCloud, 0f, 1f);
        s.skyDarkness = Math.clamp(s.skyDarkness, 0f, 1f);
        s.sunOcclusion = Math.clamp(s.sunOcclusion, 0f, 1f);
        s.fogDensity = Math.clamp(s.fogDensity, 0f, 1f);
        s.rh = Math.clamp(s.rh, 0f, 1f);
        s.lightningPotential = Math.max(0f, s.lightningPotential);
        s.rainMmPerTick = Math.max(0f, s.rainMmPerTick);
        s.snowMmPerTick = Math.max(0f, s.snowMmPerTick);
        s.hailMm = Math.max(0f, s.hailMm);
        s.gust = Math.max(0f, s.gust);
        s.cape = Math.max(0f, s.cape);
        s.coldPool = Math.max(0f, s.coldPool);
    }

    private static void addDiff(WeatherSample d, WeatherSample f, WeatherSample n, float t) {
        d.airC += (f.airC - n.airC) * t;
        d.surfaceC += (f.surfaceC - n.surfaceC) * t;
        d.rh += (f.rh - n.rh) * t;
        d.dewpointC += (f.dewpointC - n.dewpointC) * t;
        d.pressureHpa += (f.pressureHpa - n.pressureHpa) * t;
        d.tendencyHpaPerMin += (f.tendencyHpaPerMin - n.tendencyHpaPerMin) * t;
        d.windX += (f.windX - n.windX) * t;
        d.windZ += (f.windZ - n.windZ) * t;
        d.gust += (f.gust - n.gust) * t;
        d.rainMmPerTick += (f.rainMmPerTick - n.rainMmPerTick) * t;
        d.snowMmPerTick += (f.snowMmPerTick - n.snowMmPerTick) * t;
        d.rainIntensity += (f.rainIntensity - n.rainIntensity) * t;
        d.snowIntensity += (f.snowIntensity - n.snowIntensity) * t;
        d.sleet += (f.sleet - n.sleet) * t;
        d.freezingRain += (f.freezingRain - n.freezingRain) * t;
        d.hailMm += (f.hailMm - n.hailMm) * t;
        d.virga += (f.virga - n.virga) * t;
        d.marineAir += (f.marineAir - n.marineAir) * t;
        d.cloudLow += (f.cloudLow - n.cloudLow) * t;
        d.cloudMid += (f.cloudMid - n.cloudMid) * t;
        d.cloudHigh += (f.cloudHigh - n.cloudHigh) * t;
        d.cloudConvective += (f.cloudConvective - n.cloudConvective) * t;
        d.inCloud += (f.inCloud - n.inCloud) * t;
        d.skyDarkness += (f.skyDarkness - n.skyDarkness) * t;
        d.sunOcclusion += (f.sunOcclusion - n.sunOcclusion) * t;
        d.fogDensity += (f.fogDensity - n.fogDensity) * t;
        d.lightningPotential += (f.lightningPotential - n.lightningPotential) * t;
        d.cape += (f.cape - n.cape) * t;
        d.buoyancy += (f.buoyancy - n.buoyancy) * t;
        d.coldPool += (f.coldPool - n.coldPool) * t;
    }

    /** The cells of a selection, each one's position and size shifted by the frozen differences of the pairs it replaced. */
    private void cellsMixed(Sel at, double g, List<CellView> out) {
        readCells(at.a, at.b, at.tick, out);
        if (!layers.isEmpty() && (!out.isEmpty() || layers.getFirst().ftick != layers.getFirst().tick)) {
            double c = remaining(g);
            if (c > 0) applyCellLayers(out, c, true);
        }
        boolean paused = pointStale > 0 && lastPoint.health() == PAUSED_CODE;
        if (holding || paused) {
            float rain = paused ? (float) staleFactor(lastGame) : 1;
            for (CellView cv : out) {
                if (holding) cv.vx = cv.vz = 0;
                cv.coreRate *= rain;
            }
        }
    }

    // Match read() for both the live cell and the outgoing side of a resume.
    // A healthy point alone cannot bring rain back to an expired tower.
    private void readCells(WeatherFrame a, WeatherFrame b, double tick, List<CellView> out) {
        WeatherSampler.cells(a, b, camProbe.x(), camProbe.z(), CELL_RADIUS, tick, out);
        if (b.tick <= expiredThrough) for (CellView c : out) c.coreRate = 0;
    }

    /** Match by id. Only the presentation pass can add or remove towers, never the displacement measurement. */
    private void applyCellLayers(List<CellView> out, double coef, boolean present) {
        for (Layer l : layers) {
            float t = (float) (coef * l.base);
            if (t <= 1e-6f) continue;
            readCells(l.fa, l.fb, l.ftick, cellsF);
            readCells(l.na, l.nb, l.tick, cellsN);
            double width = wrapWidth(l.nb);
            int jf = 0, jn = 0;
            for (CellView cv : out) {
                while (jf < cellsF.size() && cellsF.get(jf).id < cv.id) jf++;
                while (jn < cellsN.size() && cellsN.get(jn).id < cv.id) jn++;
                if (jf < cellsF.size() && cellsF.get(jf).id == cv.id && jn < cellsN.size() && cellsN.get(jn).id == cv.id) {
                    addCellDiff(cv, cellsF.get(jf), cellsN.get(jn), t, width * l.nb.globalCellsX, width * l.nb.globalCellsZ);
                    cv.r = Math.max(0, cv.r);
                    cv.a = Math.max(0, cv.a);
                    cv.w = Math.max(0, cv.w);
                    cv.ringRadius = Math.max(0, cv.ringRadius);
                    cv.ringStrength = Math.max(0, cv.ringStrength);
                    cv.anvilRadius = Math.max(0, cv.anvilRadius);
                    cv.coolN = Math.max(0, cv.coolN);
                }
            }
            if (present && l.ftick != l.tick) blendJumpCells(out, t);
        }
    }

    // A sleep can replace every storm id. Merge the two sorted view lists for this fade only.
    // No stale tower participates in the simulation, flash generator or the next packet.
    private void blendJumpCells(List<CellView> out, float oldWeight) {
        int i = 0, j = 0;
        while (i < cellsF.size() || j < out.size()) {
            CellView old = i < cellsF.size() ? cellsF.get(i) : null;
            CellView live = j < out.size() ? out.get(j) : null;
            if (live == null || old != null && old.id < live.id) {
                old.vx = old.vz = old.flashPerMin = old.hailMm = 0;
                scaleTower(old, oldWeight);
                jumpCells.add(old);
                i++;
            } else if (old == null || live.id < old.id) {
                if (oldWeight < 1) {
                    scaleTower(live, 1 - oldWeight);
                    jumpCells.add(live);
                }
                j++;
            } else {
                jumpCells.add(live);
                i++;
                j++;
            }
        }
        out.clear();
        out.addAll(jumpCells);
        jumpCells.clear();
    }

    private static void scaleTower(CellView v, float weight) {
        v.r *= weight;
        v.anvilRadius *= weight;
        v.w *= weight;
        v.ringRadius *= weight;
        v.ringStrength *= weight;
        v.coreRate *= weight;
        v.coolN *= weight;
    }

    private static double wrapWidth(WeatherFrame f) {
        return f.topology == PlanetConfig.Topology.WRAPPED ? WeatherSampler.cellWidth(f) : 0;
    }

    // A correction between opposite edges on a torus takes the same short path as the sampler.
    private static float shifted(float pos, float delta, float t, double side) {
        if (side == 0) return pos + delta * t;
        return (float) WeatherSampler.fold(pos + WeatherSampler.fold(delta, side) * t, side);
    }

    private static void addCellDiff(CellView d, CellView f, CellView n, float t, double sideX, double sideZ) {
        d.x = shifted(d.x, f.x - n.x, t, sideX);
        d.z = shifted(d.z, f.z - n.z, t, sideZ);
        d.vx += (f.vx - n.vx) * t;
        d.vz += (f.vz - n.vz) * t;
        d.r += (f.r - n.r) * t;
        d.a += (f.a - n.a) * t;
        d.w += (f.w - n.w) * t;
        d.coreRate += (f.coreRate - n.coreRate) * t;
        d.baseY += (f.baseY - n.baseY) * t;
        d.topY += (f.topY - n.topY) * t;
        d.anvilBaseY += (f.anvilBaseY - n.anvilBaseY) * t;
        d.anvilTopY += (f.anvilTopY - n.anvilTopY) * t;
        d.anvilRadius += (f.anvilRadius - n.anvilRadius) * t;
        d.ringX = shifted(d.ringX, f.ringX - n.ringX, t, sideX);
        d.ringZ = shifted(d.ringZ, f.ringZ - n.ringZ, t, sideZ);
        d.ringRadius += (f.ringRadius - n.ringRadius) * t;
        d.ringStrength += (f.ringStrength - n.ringStrength) * t;
        d.coolN += (f.coolN - n.coolN) * t;
        d.surfaceY += (f.surfaceY - n.surfaceY) * t;
    }

    // A vanilla time confirmation can rewind local prediction during join or
    // catch-up. Preserve elapsed presentation time without changing the weather
    // clock, packet order, or the stale age reported by the server.
    private void rebaseFades(double game) {
        if (game >= lastGame) return;
        double correction = game - lastGame;
        introStartGame += correction;
        blendStartGame += correction;
        if (!layers.isEmpty()) fadeStart += correction;
    }

    private double blendProgress(double g) {
        if (blendStartGame == Double.NEGATIVE_INFINITY) return 1;
        return AtmosMath.clamp((g - blendStartGame) / BLEND_TICKS, 0, 1);
    }

    private double introRamp(double g) {
        if (Double.isNaN(introStartGame)) return 1;
        double t = AtmosMath.clamp((g - introStartGame) / INTRO_TICKS, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private double staleFactor(double g) {
        if (pointStale <= 0) return 1;
        double stale = pointStale + Math.max(0, g - pointGame);
        return 1 - Math.min(1, stale / STALE_FADE_TICKS);
    }

    // The 40-tick skin blend alone can change rain much faster than RAIN_BOUND. Ease
    // just the local multiplier k, never a previous storm's rate. For any warm grid
    // rate r in units of P0 the intensity slope in log(k) is at most k*r*exp(-k*r)
    // <= 1/e. A new view starts at its own target without inheriting the old climate.
    private double easedLoss(Probe p, double previous, double dt) {
        double target = surface == null ? 0 : WeatherSampler.dryLandLoss(
                surface.groundMoisture(p.x(), p.z()), surface.nearbyWater(p.x(), p.z()));
        if (!shownValid || target == previous) return target;
        // Beyond the full dry-to-damp ratio, even a long pause can settle in one update.
        double step = dt * Math.E * RAIN_BOUND;
        if (step >= -StrictMath.log(AtmosStatics.DOWNSCALE_FLOOR)) return target;
        double factor = StrictMath.exp(step);
        return Math.clamp(target, 1 - (1 - previous) * factor, 1 - (1 - previous) / factor);
    }

    /** Samples one probe at a selection into a scalar vector (truth: surface, stale and intro applied, no correction). */
    private void truth(Probe p, Sel s, double g, float[] out) {
        WeatherSampler.sample(s.a, s.b, p.x(), p.y(), p.z(), p.groundY(), s.tick, surface, tmp, null,
                s.extrap, p == camProbe ? camLoss : feetLoss);
        scale(tmp, staleFactor(g) * introRamp(g), introRamp(g));
        double wx = tmp.windX, wz = tmp.windZ;
        double speed = StrictMath.hypot(wx, wz);
        if (speed > MAX_WIND_MS) {
            wx *= MAX_WIND_MS / speed;
            wz *= MAX_WIND_MS / speed;
        }
        double perTick = 1 / WeatherSampler.TICKS_PER_SECOND;
        out[0] = tmp.rainIntensity;
        out[1] = tmp.snowIntensity;
        out[2] = tmp.hailMm;
        out[3] = (float) (wx * perTick);
        out[4] = (float) (wz * perTick);
        out[5] = tmp.skyDarkness;
        out[6] = tmp.cloudLow;
        out[7] = tmp.cloudMid;
        out[8] = tmp.cloudHigh;
        out[9] = tmp.cloudConvective;
        out[10] = tmp.lightningPotential;
        out[11] = tmp.freezingRain;
        out[12] = tmp.fogDensity;
        out[13] = tmp.sunOcclusion;
        out[14] = tmp.rainMmPerTick;
        out[15] = tmp.snowMmPerTick;
        out[16] = tmp.virga;
        out[17] = tmp.sleet;
    }

    /** Scales the precipitation fields by {@code precip} and the darkening fields by {@code dark}. */
    private static void scale(WeatherSample s, double precip, double dark) {
        float p = (float) precip, d = (float) dark;
        if (p < 1 && (s.rainIntensity > 0 || s.snowIntensity > 0)) {
            // Fade precipitation out of visibility as well. Preserve the independently
            // blended fog and cloud extinction, including the observer's altitude.
            double clear = 1 / WeatherSampler.CLEAR_VISIBILITY;
            double wet = s.rainIntensity / 220.0 + s.snowIntensity / 70.0;
            double background = s.fogDensity > 0 || s.inCloud > 0 ? Math.max(clear, 1.0 / s.visibilityBlocks - wet) : clear;
            s.visibilityBlocks = (float) (1 / (background + p * wet));
        }
        s.rainIntensity *= p;
        s.snowIntensity *= p;
        s.rainMmPerTick *= p;
        s.snowMmPerTick *= p;
        if (s.rainMmPerTick == 0 && s.snowMmPerTick == 0) s.drizzle = 0;
        s.hailMm *= p;
        s.sleet *= p;
        s.freezingRain *= p;
        s.virga *= p;
        s.skyDarkness *= d;
        s.sunOcclusion *= d;
        s.lightningPotential *= d;
    }

    private static float limit(int i, float v) {
        if (!Float.isFinite(v)) return 0;
        return switch (i) {
            case 3, 4 -> v;
            case 2, 14, 15 -> Math.max(0, v);
            default -> Math.clamp(v, 0f, 1f);
        };
    }
}
