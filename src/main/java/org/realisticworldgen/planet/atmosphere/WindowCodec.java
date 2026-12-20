package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The wire format of the atmosphere window and point packets (phase-2 plan P2-2; ATMOSPHERE-DESIGN 4.3). Pure: no
 * Minecraft imports; the packet classes only carry the bytes.
 *
 * <p>Window packet, big-endian: the {@link #HEADER_BYTES}-byte header, the near window of {@link #NEAR_SIZE} x
 * {@link #NEAR_SIZE} cells at {@link WeatherFrame#CELL_BYTES} bytes ({@link #NEAR_BYTES}), the {@link FarWindow} (only when
 * the far flag is set, {@link FarWindow#BYTES} bytes), the cell records ({@link CellRec#BYTES} each, at most 128, nearest to
 * the window centre first), the system records ({@link SysRec#BYTES} each, at most 8, nearest first) and the vortex records
 * ({@link VortexRec#BYTES} each: at most 4 cyclones then at most 12 tornadoes and waterspouts, each group nearest first;
 * SEVERE-VORTICES 4). Header:
 * <pre>
 *    0 u8 version   1 u8 flags (bit 0: far window follows)   2 u8 health   3 u8 topology ordinal
 *    4 u8 cell count   5 u8 system count   6 i64 sourceId   14 i64 step (the frame tick is 100 * step)
 *   22 i32 originX  26 i32 originZ  30 u16 global cells x  32 u16 global cells z  34 f64 cell width
 *   42 f32 season phase  46 f32 sun fraction  50 i64 serverGameTime  58 i64 targetWeatherTick  66 f32 clockRate
 *   70 u8 vortex count (0 while {@link VortexParams#ENABLED} is off)   71 u8 reserved (zero)
 * </pre>
 * {@code (serverGameTime, targetWeatherTick, clockRate)} is the clock anchor: the server's level game time paired with the
 * weather tick it maps to, and the weather ticks the clock advances per game tick (1 normally; sleep, {@code /time add} and
 * catch-up make it differ), so the client can estimate "now" in weather ticks.
 *
 * <p>Nothing non-finite or out of range is ever written: non-finite floats of the header are written as 0 (sun fraction
 * clamped to 0..1, clock rate to 0..{@link #MAX_RATE}), a record whose position is not finite is dropped, and a frame that
 * does not fit the wire (a window that is not 17 x 17, a global grid over 65,535 cells, a far window off the near centre)
 * is refused with an {@link IllegalArgumentException}. {@link #decode} validates everything it reads and throws
 * {@link IllegalArgumentException} on a malformed packet, which the receiver drops.
 *
 * <p>Point packet, {@link #POINT_BYTES} bytes, big-endian (see {@link Point}):
 * <pre>
 *    0 u8 version   1 u8 flags (bit 0: surface valid, bit 1: sample valid)   2 u8 ground moisture   3 u8 nearby water
 *    4 u8 sky view  5 u8 health (the snapshot's, not the frame's)   6 u16 staleTicks (0 when not stale)
 *    8 i64 serverGameTime  16 i64 targetWeatherTick  24 f32 clockRate (1 in v1)  28 f32 wind factor
 *   32 f32 rain  36 f32 wind x  40 f32 wind z  44 i32 source id (low 32 bits)  48 i32 blockX  52 i32 blockZ
 * </pre>
 * {@code (blockX, blockZ)} is where the surface values were sampled, so the client can fade them to neutral with distance.
 *
 * <p><b>Compatibility rule:</b> any layout change of either packet bumps the channel name ({@code _v2}), so
 * {@code ServerPlayNetworking.canSend} shields old clients; the in-packet version byte only guards corruption.
 *
 * <p>The clock rate is always 1 in v1: the client ignores it, and jumps (sleep, {@code /time add}, catch-up) travel only
 * through the anchor pair.
 */
public final class WindowCodec {
    public static final int VERSION = 1;
    public static final int HEADER_BYTES = 72;
    /** Header offset of the vortex count (u8); the byte after it stays reserved and zero. */
    public static final int VORTEX_COUNT_OFFSET = 70;
    public static final int NEAR_SIZE = 2 * WeatherFrame.NEAR_RADIUS + 1;
    public static final int NEAR_BYTES = NEAR_SIZE * NEAR_SIZE * WeatherFrame.CELL_BYTES;
    public static final int FAR_BYTES = FarWindow.BYTES;
    public static final int POINT_BYTES = 56;
    /** The largest stale age a point packet carries, in ticks (u16). */
    public static final int MAX_STALE_TICKS = 0xFFFF;
    public static final int FLAG_FAR = 1;
    public static final float MAX_RATE = 1000f;
    private static final int MAX_GLOBAL = 0xFFFF;

    private WindowCodec() {}

    /** The clock anchor of a packet: see the class comment. */
    public record Clock(long serverGameTime, long targetWeatherTick, float clockRate) {}

    /** A decoded window packet: the near window frame, the far window (null when absent) and the clock anchor. */
    public record Window(WeatherFrame near, FarWindow far, Clock clock) {}

    /**
     * The point packet: the clock anchor, the {@code Surface} values at the player (ground moisture, nearby water and sky
     * view as u8 codes, the wind factor as a float; neutral when {@code surfaceValid} is false) and the server's sample at
     * the player (rain intensity, wind x and z) at {@code clock.targetWeatherTick()}, for the client's drift check.
     * {@code health} is the snapshot's health code; {@code staleTicks} the ticks since the snapshot went stale (0 when it
     * is not), clamped to {@link #MAX_STALE_TICKS}; {@code (blockX, blockZ)} where the surface values were sampled.
     */
    public record Point(int sourceIdLow, int health, int staleTicks, Clock clock, boolean surfaceValid, float windFactor,
                        float groundMoisture, float nearbyWater, float skyView, boolean sampleValid,
                        float rainIntensity, float windX, float windZ, int blockX, int blockZ) {}

    // ---- window ----

    public static byte[] encode(WeatherFrame near, FarWindow far, Clock clock) {
        return encode(near, far, clock, null);
    }

    /**
     * For peers supporting precise wind. Returns null for an ordinary window or when only
     * quantised records are available, so callers can use the existing packet unchanged.
     * The original bytes are followed by two doubles per selected vortex in decoded order
     * (signed id then kind), up to 256 bytes. No ids or coordinates are duplicated.
     */
    public static byte[] encodeWind(WeatherFrame full, WeatherFrame near, FarWindow far, Clock clock) {
        if (full == null || near == null || full.sourceId != near.sourceId || full.step != near.step
                || full.motionScale != near.motionScale) throw new IllegalArgumentException("mismatched weather frames");
        if (!full.hasPhysicalVortexVelocities() || near.vortices.length == 0) return null;
        return encode(near, far, clock, full);
    }

    private static final Comparator<VortexRec> VORTEX_ORDER =
            Comparator.comparingInt(VortexRec::idLow).thenComparingInt(VortexRec::kind);

    private static boolean validWind(double component) {
        // Includes the entire legacy range even when interpreting a velocity byte at 5%.
        return Math.abs(component) <= 640;
    }

    private static byte[] encode(WeatherFrame near, FarWindow far, Clock clock, WeatherFrame full) {
        if (near == null || clock == null) throw new IllegalArgumentException("frame and clock required");
        if (near.cellsX != NEAR_SIZE || near.cellsZ != NEAR_SIZE) {
            throw new IllegalArgumentException("a packet window is " + NEAR_SIZE + " x " + NEAR_SIZE + " cells");
        }
        if (near.globalCellsX > MAX_GLOBAL || near.globalCellsZ > MAX_GLOBAL) {
            throw new IllegalArgumentException("global grid too large for the wire");
        }
        int cx = near.originX + WeatherFrame.NEAR_RADIUS, cz = near.originZ + WeatherFrame.NEAR_RADIUS;
        if (far != null && (far.centreX() != cx || far.centreZ() != cz)) {
            throw new IllegalArgumentException("the far window must share the near window's centre");
        }
        double centreX = near.blockX(cx), centreZ = near.blockZ(cz);
        List<CellRec> cells = new ArrayList<>();
        for (CellRec c : near.cells) if (Float.isFinite(c.x()) && Float.isFinite(c.z())) cells.add(c);
        cells.sort(Comparator.comparingDouble((CellRec c) -> d2(c.x(), c.z(), centreX, centreZ))
                .thenComparingInt(CellRec::idLow));
        if (cells.size() > WeatherFrame.PACKET_MAX_CELLS) cells = cells.subList(0, WeatherFrame.PACKET_MAX_CELLS);
        List<SysRec> systems = new ArrayList<>();
        for (SysRec s : near.systems) if (Float.isFinite(s.x()) && Float.isFinite(s.z())) systems.add(s);
        systems.sort(Comparator.comparingDouble((SysRec s) -> d2(s.x(), s.z(), centreX, centreZ))
                .thenComparingInt(SysRec::idLow));
        if (systems.size() > WeatherFrame.PACKET_MAX_SYSTEMS) systems = systems.subList(0, WeatherFrame.PACKET_MAX_SYSTEMS);

        List<VortexRec> vortices = chooseVortices(near.vortices, centreX, centreZ);

        int bytes = size(far != null, cells.size(), systems.size(), vortices.size());
        double[] wind = null;
        if (full != null) {
            if (vortices.isEmpty()) return null;
            VortexRec[] picked = vortices.toArray(new VortexRec[0]);
            Arrays.sort(picked, VORTEX_ORDER);
            wind = full.physicalVortexVelocities(picked);
            if (wind == null) return null;
            for (double component : wind) if (!validWind(component)) return null;
            bytes += Double.BYTES * wind.length;
        }
        ByteBuffer b = ByteBuffer.allocate(bytes);
        b.put((byte) VERSION).put((byte) (far != null ? FLAG_FAR : 0)).put((byte) Math.clamp(near.health, 0, 255))
                .put((byte) near.topology.ordinal()).put((byte) cells.size()).put((byte) systems.size());
        b.putLong(near.sourceId).putLong(near.step).putInt(near.originX).putInt(near.originZ)
                .putShort((short) near.globalCellsX).putShort((short) near.globalCellsZ).putDouble(near.cellWidth);
        b.putFloat(finite(near.seasonPhase, 0f)).putFloat(clamp01(near.sunFrac));
        b.putLong(clock.serverGameTime()).putLong(clock.targetWeatherTick()).putFloat(rate(clock.clockRate()));
        b.put((byte) vortices.size()).put((byte) 0);
        b.put(near.grid);
        if (far != null) b.put(far.data());
        for (CellRec c : cells) c.write(b);
        for (SysRec s : systems) s.write(b);
        for (VortexRec v : vortices) v.write(b);
        if (wind != null) for (double component : wind) b.putDouble(component);
        return b.array();
    }

    /**
     * The vortex records a packet carries: the finite ones, cyclones (at most 4) then tornadoes and waterspouts (at most 12),
     * each group nearest to the window centre first, ties by id.
     */
    private static List<VortexRec> chooseVortices(VortexRec[] all, double cx, double cz) {
        List<VortexRec> cyclones = new ArrayList<>(), tornadoes = new ArrayList<>();
        for (VortexRec v : all) {
            if (!Float.isFinite(v.x()) || !Float.isFinite(v.z())) continue;
            (v.isCyclone() ? cyclones : tornadoes).add(v);
        }
        Comparator<VortexRec> byDistance = Comparator.comparingDouble((VortexRec v) -> d2(v.x(), v.z(), cx, cz))
                .thenComparingInt(VortexRec::idLow);
        cyclones.sort(byDistance);
        tornadoes.sort(byDistance);
        List<VortexRec> out = new ArrayList<>(cyclones.subList(0, Math.min(cyclones.size(), WeatherFrame.PACKET_MAX_CYCLONES)));
        out.addAll(tornadoes.subList(0, Math.min(tornadoes.size(), WeatherFrame.PACKET_MAX_TORNADOES)));
        return out;
    }

    /** The encoded size of a window packet with the given parts and no vortex record. */
    public static int size(boolean far, int cells, int systems) {
        return size(far, cells, systems, 0);
    }

    /** The encoded size of a window packet with the given parts, vortex records included. */
    public static int size(boolean far, int cells, int systems, int vortices) {
        return HEADER_BYTES + NEAR_BYTES + (far ? FAR_BYTES : 0) + cells * CellRec.BYTES + systems * SysRec.BYTES
                + vortices * VortexRec.BYTES;
    }

    private static double d2(double x, double z, double cx, double cz) {
        return (x - cx) * (x - cx) + (z - cz) * (z - cz);
    }

    public static Window decode(byte[] data) {
        return decode(data, AtmosMotion.scale());
    }

    /** Decode the original packet bytes with the generating frame's scale when the transport supplies it. */
    public static Window decode(byte[] data, double motionScale) {
        return decode(data, motionScale, false);
    }

    /** Decode only a negotiated wind window. The ordinary decoder rejects the extra bytes. */
    public static Window decodeWind(byte[] data, double motionScale) {
        return decode(data, motionScale, true);
    }

    private static Window decode(byte[] data, double motionScale, boolean precise) {
        if (data == null || data.length < HEADER_BYTES + NEAR_BYTES) throw new IllegalArgumentException("short window packet");
        ByteBuffer b = ByteBuffer.wrap(data);
        int version = b.get() & 0xFF, flags = b.get() & 0xFF, health = b.get() & 0xFF, topo = b.get() & 0xFF;
        int nCells = b.get() & 0xFF, nSystems = b.get() & 0xFF;
        int nVortices = data.length > VORTEX_COUNT_OFFSET ? data[VORTEX_COUNT_OFFSET] & 0xFF : 0;
        if (version != VERSION) throw new IllegalArgumentException("window packet version " + version);
        if ((flags & ~FLAG_FAR) != 0) throw new IllegalArgumentException("unknown window flags " + flags);
        if (topo >= PlanetConfig.Topology.values().length) throw new IllegalArgumentException("bad topology " + topo);
        if (nCells > WeatherFrame.PACKET_MAX_CELLS || nSystems > WeatherFrame.PACKET_MAX_SYSTEMS) {
            throw new IllegalArgumentException("too many records");
        }
        boolean far = (flags & FLAG_FAR) != 0;
        if (nVortices > WeatherFrame.PACKET_MAX_VORTICES) throw new IllegalArgumentException("too many vortex records");
        if (precise && nVortices == 0) throw new IllegalArgumentException("empty wind extension");
        int extra = precise ? 2 * Double.BYTES * nVortices : 0;
        if (data.length != size(far, nCells, nSystems, nVortices) + extra) {
            throw new IllegalArgumentException("window packet length");
        }
        long sourceId = b.getLong(), step = b.getLong();
        int ox = b.getInt(), oz = b.getInt(), gx = b.getShort() & 0xFFFF, gz = b.getShort() & 0xFFFF;
        double cellWidth = b.getDouble();
        float season = b.getFloat(), sun = b.getFloat();
        long game = b.getLong(), target = b.getLong();
        float clockRate = b.getFloat();
        b.get();    // the vortex count, read above by offset
        if (b.get() != 0) throw new IllegalArgumentException("reserved bits set");
        if (gx < 1 || gz < 1 || !(cellWidth > 0) || !Double.isFinite(cellWidth) || step < 0) {
            throw new IllegalArgumentException("bad window geometry");
        }
        if (!Float.isFinite(season) || !(sun >= 0 && sun <= 1) || !(clockRate >= 0 && clockRate <= MAX_RATE)) {
            throw new IllegalArgumentException("bad window scalars");
        }
        byte[] grid = new byte[NEAR_BYTES];
        b.get(grid);
        FarWindow farWindow = null;
        if (far) {
            byte[] f = new byte[FAR_BYTES];
            b.get(f);
            farWindow = new FarWindow(ox + WeatherFrame.NEAR_RADIUS, oz + WeatherFrame.NEAR_RADIUS, f);
        }
        CellRec[] cells = new CellRec[nCells];
        for (int i = 0; i < nCells; i++) {
            cells[i] = CellRec.read(b);
            if (!Float.isFinite(cells[i].x()) || !Float.isFinite(cells[i].z())) throw new IllegalArgumentException("bad cell");
        }
        SysRec[] systems = new SysRec[nSystems];
        for (int i = 0; i < nSystems; i++) {
            systems[i] = SysRec.read(b);
            if (!Float.isFinite(systems[i].x()) || !Float.isFinite(systems[i].z())) {
                throw new IllegalArgumentException("bad system");
            }
        }
        VortexRec[] vortices = new VortexRec[nVortices];
        int nCyclones = 0;
        for (int i = 0; i < nVortices; i++) {
            vortices[i] = VortexRec.read(b);
            if (!Float.isFinite(vortices[i].x()) || !Float.isFinite(vortices[i].z())) {
                throw new IllegalArgumentException("bad vortex");
            }
            if (vortices[i].isCyclone()) nCyclones++;
        }
        if (nCyclones > WeatherFrame.PACKET_MAX_CYCLONES || nVortices - nCyclones > WeatherFrame.PACKET_MAX_TORNADOES) {
            throw new IllegalArgumentException("too many vortex records of one class");
        }
        Arrays.sort(cells, Comparator.comparingInt(CellRec::idLow));
        Arrays.sort(systems, Comparator.comparingInt(SysRec::idLow));
        Arrays.sort(vortices, VORTEX_ORDER);
        double[] wind = null;
        if (precise) {
            wind = new double[2 * nVortices];
            for (int i = 0; i < nVortices; ++i) {
                if (i > 0 && VORTEX_ORDER.compare(vortices[i - 1], vortices[i]) == 0) {
                    throw new IllegalArgumentException("duplicate vortex key");
                }
                wind[2 * i] = b.getDouble();
                wind[2 * i + 1] = b.getDouble();
                if (!validWind(wind[2 * i]) || !validWind(wind[2 * i + 1])) {
                    throw new IllegalArgumentException("bad physical wind");
                }
            }
        }
        WeatherFrame frame = new WeatherFrame(step, step * AtmosState.STEP_TICKS, sourceId, ox, oz, NEAR_SIZE, NEAR_SIZE,
                gx, gz, cellWidth, PlanetConfig.Topology.values()[topo], health, season, sun, grid, cells, systems,
                vortices, 0, motionScale, wind);
        return new Window(frame, farWindow, new Clock(game, target, clockRate));
    }

    // ---- point ----

    public static byte[] encodePoint(Point p) {
        ByteBuffer b = ByteBuffer.allocate(POINT_BYTES);
        int flags = (p.surfaceValid() ? 1 : 0) | (p.sampleValid() ? 2 : 0);
        b.put((byte) VERSION).put((byte) flags).put((byte) code(p.groundMoisture())).put((byte) code(p.nearbyWater()))
                .put((byte) code(p.skyView())).put((byte) Math.clamp(p.health(), 0, 255))
                .putShort((short) Math.clamp(p.staleTicks(), 0, MAX_STALE_TICKS));
        b.putLong(p.clock().serverGameTime()).putLong(p.clock().targetWeatherTick()).putFloat(rate(p.clock().clockRate()));
        b.putFloat(finite(p.windFactor(), 1f)).putFloat(finite(p.rainIntensity(), 0f)).putFloat(finite(p.windX(), 0f))
                .putFloat(finite(p.windZ(), 0f)).putInt(p.sourceIdLow()).putInt(p.blockX())
                .putInt(p.blockZ());
        return b.array();
    }

    public static Point decodePoint(byte[] data) {
        if (data == null || data.length != POINT_BYTES) throw new IllegalArgumentException("point packet length");
        ByteBuffer b = ByteBuffer.wrap(data);
        int version = b.get() & 0xFF, flags = b.get() & 0xFF;
        if (version != VERSION || (flags & ~3) != 0) throw new IllegalArgumentException("point packet version or flags");
        int moisture = b.get() & 0xFF, water = b.get() & 0xFF, sky = b.get() & 0xFF, health = b.get() & 0xFF;
        int stale = b.getShort() & 0xFFFF;
        long game = b.getLong(), target = b.getLong();
        float rate = b.getFloat(), wf = b.getFloat(), rain = b.getFloat(), wx = b.getFloat(), wz = b.getFloat();
        int source = b.getInt(), blockX = b.getInt(), blockZ = b.getInt();
        if (!(rate >= 0 && rate <= MAX_RATE) || !Float.isFinite(wf) || !Float.isFinite(rain) || !Float.isFinite(wx)
                || !Float.isFinite(wz)) {
            throw new IllegalArgumentException("bad point scalars");
        }
        return new Point(source, health, stale, new Clock(game, target, rate), (flags & 1) != 0, wf, moisture / 255f,
                water / 255f, sky / 255f, (flags & 2) != 0, rain, wx, wz, blockX, blockZ);
    }

    private static int code(float v) {
        return Float.isFinite(v) ? Math.round(Math.clamp(v, 0f, 1f) * 255f) : 0;
    }

    private static float finite(float v, float fallback) {
        return Float.isFinite(v) ? v : fallback;
    }

    private static float clamp01(float v) {
        return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 0f;
    }

    private static float rate(float v) {
        return Float.isFinite(v) ? Math.clamp(v, 0f, MAX_RATE) : 1f;
    }
}
