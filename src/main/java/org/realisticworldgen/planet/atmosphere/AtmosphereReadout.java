package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The {@code /planet atmosphere} readout (ATMOSPHERE-DESIGN 11, task T26): plain text lines describing the shadow run
 * for one player, built from the run's vitals, the sample at the player, the convective cells and synoptic systems near
 * the player, the controller at the player's atmos cell, the last complete day's water and the newest closed ledger
 * slice.
 *
 * <p>Read-only and never throws. Every number goes through {@link #num}, which prints {@code n/a} for a value that is not
 * finite; a null record prints its own "not available" line; a null list counts as empty. Units: heights are absolute Y
 * in blocks, distances and wind speeds are blocks and m/s (1 block is 1 m horizontally, so 1 m/s is 1 block/s), rain and
 * snow are ledger mm per hour of weather time ({@link #TICKS_PER_HOUR} ticks), pressure hPa.
 *
 * <p>Pure: imports only {@code java.*}.
 */
public final class AtmosphereReadout {

    private AtmosphereReadout() {}

    /** Ticks per hour of weather time: the Minecraft hour, as {@code Pressure.TICKS_PER_HOUR}. */
    public static final double TICKS_PER_HOUR = 1_000.0;
    /** Ticks per second of game time. */
    static final double TICKS_PER_SECOND = 20.0;
    /** Wind speeds below this (m/s) read as calm. */
    static final double CALM_MPS = 0.3;
    /** Reach of the nearest-cell and nearest-system search (the sampler's reach), in blocks. */
    public static final double REACH_BLOCKS = WeatherSampler.NEAREST_REACH;

    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /**
     * The run's vitals, from the service's snapshot.
     *
     * @param health            the health name ({@code RUNNING}, {@code CATCHING_UP}, ...)
     * @param reason            why the run is not healthy ("" when it is)
     * @param committedStep     the newest committed step {@code k} (frame tick {@code 100·k})
     * @param targetWeatherTick the clock target the worker last saw
     * @param steps             steps committed since the run started
     * @param failures          failed steps
     * @param pauses            pauses taken (3.9)
     * @param timingSamples     how many of the last steps the timing statistics cover
     * @param medianStepMs      median step time over those steps, ms
     * @param maxStepMs         slowest of those steps, ms
     */
    public record Vitals(String health, String reason, long committedStep, long targetWeatherTick, long steps,
                         long failures, long pauses, int timingSamples, double medianStepMs, double maxStepMs) {}

    /** The controller at the player's atmos cell (2.10): the delivered-water multiplier and the deficit in years of rain. */
    public record Controller(double multiplier, double deficitYears) {}

    /**
     * The last complete weather day's water (soak criterion 2): the nudge and controller shares and the worst closure
     * error of its steps.
     */
    public record Day(long weatherDay, int steps, double nudgeShare, double controllerShare, double worstClosure) {}

    /** The newest closed ledger slice (5.1): its ticks, the model cells that received water and the totals in ledger mm. */
    public record Slice(long startTick, long endTick, int wetModelCells, double liquidMm, double solidMm) {}

    /**
     * The line printed when the run has no snapshot: {@code atmosphere not running: <reason>}. Never null.
     */
    public static List<String> notRunning(String reason) {
        return List.of("atmosphere not running: " + (reason == null ? "no reason given" : reason));
    }

    /**
     * The readout for one player.
     *
     * @param vitals     the run's vitals, or null (then the line says the run is not running)
     * @param controller the controller at the player's cell, or null when the run has no grid
     * @param day        the last complete day, or null before the first one
     * @param slice      the newest closed slice, or null before the first one
     * @param sample     the sample at the player, or null
     * @param cells      the convective cells near the player (any order; the nearest is chosen here), or null
     * @param systems    the synoptic systems near the player, or null
     * @param x          the player's block x
     * @param z          the player's block z
     * @param wrapSide   the planet side in blocks on a WRAPPED map (distances use the minimum image), otherwise 0 or less
     */
    public static List<String> format(Vitals vitals, Controller controller, Day day, Slice slice, WeatherSample sample,
                                      List<CellView> cells, List<SystemView> systems,
                                      double x, double z, double wrapSide) {
        return format(vitals, controller, day, slice, sample, cells, systems, null, x, z, wrapSide, 0);
    }

    /**
     * {@link #format} with the severe vortices (SV-12): one line per cyclone, tornado or waterspout, nearest first, after the
     * nearest-system line. A null or empty list adds nothing, so the readout is exactly the phase-1 one.
     */
    public static List<String> format(Vitals vitals, Controller controller, Day day, Slice slice, WeatherSample sample,
                                      List<CellView> cells, List<SystemView> systems, List<VortexView> vortices,
                                      double x, double z, double wrapSide) {
        return format(vitals, controller, day, slice, sample, cells, systems, vortices, x, z, wrapSide, 0);
    }

    /**
     * {@link #format} with the ticks the snapshot has been stale (0 when it is fresh, and then no line is added): a stale
     * atmosphere fades its sample to calm, so the query says so instead of showing a calm that is not the weather.
     */
    public static List<String> format(Vitals vitals, Controller controller, Day day, Slice slice, WeatherSample sample,
                                      List<CellView> cells, List<SystemView> systems,
                                      double x, double z, double wrapSide, int staleTicks) {
        return format(vitals, controller, day, slice, sample, cells, systems, null, x, z, wrapSide, staleTicks);
    }

    /** The full readout: the severe vortices (SV-12, null for none) and the stale ticks (LW, 0 when fresh). */
    public static List<String> format(Vitals vitals, Controller controller, Day day, Slice slice, WeatherSample sample,
                                      List<CellView> cells, List<SystemView> systems, List<VortexView> vortices,
                                      double x, double z, double wrapSide, int staleTicks) {
        if (vitals == null) return notRunning("no snapshot");
        List<String> out = new ArrayList<>();
        out.add(vitalsLine(vitals));
        if (staleTicks > 0) out.add(staleLine(staleTicks));
        out.add(timingLine(vitals));
        if (sample == null) {
            out.add("Sample at you: not available.");
        } else {
            out.add(airLine(sample));
            out.add(windLine(sample));
            out.add(cloudLine(sample));
            out.add(fogLine(sample));
        }
        out.add(cellLine(sample, cells, x, z, wrapSide));
        out.add(systemLine(systems, x, z, wrapSide));
        out.addAll(vortexLines(vortices, x, z, wrapSide));
        out.add(controllerLine(controller));
        out.add(dayLine(day));
        out.add(sliceLine(slice));
        return out;
    }

    // ---- lines ----------------------------------------------------------------------------------------------------------

    static String vitalsLine(Vitals v) {
        long frameTick = 100L * v.committedStep();
        long backlog = Math.max(0, v.targetWeatherTick() - frameTick);
        String reason = v.reason() == null || v.reason().isEmpty() ? "" : " (" + v.reason() + ")";
        return String.format(Locale.ROOT,
                "Atmosphere %s%s: committed step %d (frame tick %d), target tick %d, backlog %d ticks; "
                        + "%d steps, %d failures, %d pauses.",
                v.health(), reason, v.committedStep(), frameTick, v.targetWeatherTick(), backlog,
                v.steps(), v.failures(), v.pauses());
    }

    static String staleLine(int staleTicks) {
        return String.format(Locale.ROOT, "Stale: the atmosphere has not advanced for %d ticks (%.1f s); the sample below fades toward calm.",
                staleTicks, staleTicks / TICKS_PER_SECOND);
    }

    static String timingLine(Vitals v) {
        if (v.timingSamples() <= 0) return "Step time: no timed steps yet.";
        return String.format(Locale.ROOT, "Step time over the last %d steps: median %s ms, max %s ms.",
                v.timingSamples(), num(v.medianStepMs(), "%.2f"), num(v.maxStepMs(), "%.2f"));
    }

    static String airLine(WeatherSample s) {
        return String.format(Locale.ROOT,
                "Air %s C, ground %s C, RH %s, dew point %s C, pressure %s hPa (%s hPa/min).",
                num(s.airC, "%.1f"), num(s.surfaceC, "%.1f"), pct(s.rh), num(s.dewpointC, "%.1f"),
                num(s.pressureHpa, "%.1f"), num(s.tendencyHpaPerMin, "%+.3f"));
    }

    static String windLine(WeatherSample s) {
        double speed = StrictMath.hypot(s.windX, s.windZ);
        String toward = Double.isFinite(speed) && speed >= CALM_MPS ? "toward " + compassToward(s.windX, s.windZ) : "calm";
        return String.format(Locale.ROOT,
                "Wind %s m/s %s (gust %s m/s); rain %s mm/h, snow %s mm/h, drizzle %s, marine air %s.",
                num(speed, "%.1f"), toward, num(s.gust, "%.1f"),
                num(s.rainMmPerTick * TICKS_PER_HOUR, "%.2f"), num(s.snowMmPerTick * TICKS_PER_HOUR, "%.2f"),
                pct(s.drizzle), pct(s.marineAir));
    }

    static String cloudLine(WeatherSample s) {
        return String.format(Locale.ROOT,
                "Clouds: low %s (Y %s to %s, %s), mid %s (Y %s to %s), high %s (Y %s to %s); "
                        + "convective %s, overhead base Y %s, top Y %s; lifting condensation level Y %s, "
                        + "equilibrium level Y %s.",
                pct(s.cloudLow), num(s.lowBaseY, "%.0f"), num(s.lowTopY, "%.0f"), lowType(s.lowType),
                pct(s.cloudMid), num(s.midBaseY, "%.0f"), num(s.midTopY, "%.0f"),
                pct(s.cloudHigh), num(s.highBaseY, "%.0f"), num(s.highTopY, "%.0f"),
                pct(s.cloudConvective), num(s.cloudBaseY, "%.0f"), num(s.cloudTopY, "%.0f"),
                num(s.lclY, "%.0f"), num(s.elY, "%.0f"));
    }

    static String fogLine(WeatherSample s) {
        return String.format(Locale.ROOT,
                "Fog %s (top Y %s), visibility %s blocks; lightning potential %s.",
                pct(s.fogDensity), num(s.fogTopY, "%.0f"), num(s.visibilityBlocks, "%.0f"),
                pct(s.lightningPotential));
    }

    static String cellLine(WeatherSample s, List<CellView> cells, double x, double z, double wrapSide) {
        if (s == null || !(s.nearestCoreBlocks < WeatherSampler.NO_CELL_BLOCKS)) {
            return "Nearest cell: none within " + num(REACH_BLOCKS, "%.0f") + " blocks.";
        }
        CellView c = findCell(s.nearestCellId, cells, x, z, wrapSide);
        String bearing = Double.isFinite(s.nearestCoreBearingDeg) ? compassDegrees(s.nearestCoreBearingDeg) : "n/a";
        String eta = !Double.isFinite(s.nearestCoreEtaTicks) || s.nearestCoreEtaTicks < 0
                ? "not approaching" : String.format(Locale.ROOT, "ETA %.0f s", s.nearestCoreEtaTicks / TICKS_PER_SECOND);
        String edge = String.format(Locale.ROOT, "core edge %s blocks %s, %s",
                num(s.nearestCoreBlocks, "%.0f"), bearing, eta);
        if (c == null) return "Nearest cell: " + edge + "; cell details unavailable.";
        double centre = distance(c.x, c.z, x, z, wrapSide);
        return String.format(Locale.ROOT,
                "Nearest cell %d (%s, %s): %s; centre %s blocks away, moving %s at %s m/s; base Y %s, top Y %s, "
                        + "flashes %s/min.",
                c.id & 0xFFFF_FFFFL, enumName(ConvectiveCell.Kind.values(), c.kind), enumName(ConvectiveCell.Stage.values(), c.stage),
                edge, num(centre, "%.0f"), compassToward(c.vx, c.vz), num(StrictMath.hypot(c.vx, c.vz), "%.1f"),
                num(c.baseY, "%.0f"), num(c.topY, "%.0f"), num(c.flashPerMin, "%.1f"));
    }

    static String systemLine(List<SystemView> systems, double x, double z, double wrapSide) {
        SystemView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        if (systems != null) {
            for (SystemView v : systems) {
                if (v == null) continue;
                double d = distance(v.x, v.z, x, z, wrapSide);
                if (d < bestD) {
                    bestD = d;
                    best = v;
                }
            }
        }
        if (best == null) return "Nearest system: none within " + num(REACH_BLOCKS, "%.0f") + " blocks.";
        return String.format(Locale.ROOT,
                "Nearest system: %s, depth %s hPa (envelope %s hPa), %s blocks away, moving %s at %s m/s.",
                best.high ? "high" : "low", num(Math.abs(best.dp), "%.1f"), num(best.dp, "%+.1f"),
                num(bestD, "%.0f"), compassToward(best.vx, best.vz), num(StrictMath.hypot(best.vx, best.vz), "%.1f"));
    }

    // ---- severe vortices (SV-12) ----------------------------------------------------------------------------------------

    /** Name of a hurricane's strength: depression under 17 m/s, storm under 33, then Category 1 to 5 (Saffir-Simpson in m/s). */
    public static String cycloneClass(double vmax) {
        if (!(vmax >= 17.0)) return "Tropical depression";
        if (vmax < 33.0) return "Tropical storm";
        return "Hurricane";
    }

    /** The category 1 to 5 of a wind of 33 m/s or more; 0 below. */
    public static int category(double vmax) {
        if (!(vmax >= 33.0)) return 0;
        if (vmax < 43.0) return 1;
        if (vmax < 50.0) return 2;
        if (vmax < 58.0) return 3;
        if (vmax < 70.0) return 4;
        return 5;
    }

    /**
     * The vortex lines for the player at {@code (x, z)}, nearest first (empty for none). A cyclone reads "Hurricane (Cat 3, 52
     * m/s, 960 hPa) eye 18.2 km SE moving NW 6 m/s, eye arrives in about 49 min, gales from about 33 min"; a tornado or
     * waterspout "Tornado EF2 1.8 km WSW moving ENE 13 m/s, closest 300 blocks in about 2 min". The times use the vortex's
     * velocity as it is now; a vortex that is not closing reads "not approaching". Vortices still fading in or out (presence
     * under 0.5) are left out.
     */
    public static List<String> vortexLines(List<VortexView> vortices, double x, double z, double wrapSide) {
        return vortexLines(vortices, x, z, wrapSide, false);
    }

    /** {@link #vortexLines(List, double, double, double)}, each line led by the vortex id ({@code #123456}) when {@code ids}. */
    public static List<String> vortexLines(List<VortexView> vortices, double x, double z, double wrapSide, boolean ids) {
        List<String> out = new ArrayList<>();
        if (vortices == null || vortices.isEmpty()) return out;
        List<VortexView> sorted = new ArrayList<>();
        for (VortexView v : vortices) if (v != null && v.presence >= 0.5f) sorted.add(v);
        sorted.sort(java.util.Comparator.comparingDouble((VortexView v) -> distance(cx(v), cz(v), x, z, wrapSide))
                .thenComparingLong(v -> v.id));
        for (VortexView v : sorted) out.add((ids ? "#" + (v.id & 0xFFFF_FFFFL) + " " : "") + vortexLine(v, x, z, wrapSide));
        return out;
    }

    private static double cx(VortexView v) {
        return v.isCyclone() ? v.x : v.cx;
    }

    private static double cz(VortexView v) {
        return v.isCyclone() ? v.z : v.cz;
    }

    static String vortexLine(VortexView v, double x, double z, double wrapSide) {
        double vx = cx(v), vz = cz(v);
        double dx = vx - x, dz = vz - z;
        if (wrapSide > 0 && Double.isFinite(wrapSide)) {
            dx -= wrapSide * Math.rint(dx / wrapSide);
            dz -= wrapSide * Math.rint(dz / wrapSide);
        }
        double d = StrictMath.hypot(dx, dz);
        double speed = StrictMath.hypot(v.vx, v.vz);
        String where = compass16(dx, dz);
        String moving = compass16(v.vx, v.vz);
        // The closing speed along the line to the player, m/s (1 block is 1 m).
        double closing = d > 1e-6 ? -(dx * v.vx + dz * v.vz) / d : 0.0;
        if (v.isCyclone()) {
            int cat = category(v.vmax);
            String head = cat > 0 ? String.format(Locale.ROOT, "%s (Cat %d, %s m/s, %s hPa)", cycloneClass(v.vmax), cat,
                    num(v.vmax, "%.0f"), num(1013.0 - v.deficitHpa, "%.0f"))
                    : String.format(Locale.ROOT, "%s (%s m/s, %s hPa)", cycloneClass(v.vmax), num(v.vmax, "%.0f"),
                    num(1013.0 - v.deficitHpa, "%.0f"));
            String point = v.eyeRadius > 0 ? "eye" : "center";
            String position = d < 1 ? "here" : trackDistance(d) + " " + where;
            String motion = speed < 0.3 ? "stationary"
                    : "moving " + moving + " " + num(speed, speed < 1 ? "%.1f" : "%.0f") + " m/s";
            String track = head + " " + point + " " + position + ", " + motion;
            if (v.eyeRadius > 0 && d <= v.eyeRadius) return track + ", eye over you.";
            boolean insideGales = v.r17 > 0 && d <= v.r17;
            if (speed < 0.3 || closing < 0.3) {
                return track + (insideGales ? ", inside gale radius" : "") + ", not approaching.";
            }

            // Intersect the straight track of the nearest image with each real radius separately.
            double along = -(dx * v.vx + dz * v.vz) / speed;
            double miss = Math.abs(dx * v.vz - dz * v.vx) / speed;
            String approach = v.eyeRadius > 0 && miss <= v.eyeRadius
                    ? "eye arrives in about " + minutes(entrySeconds(along, miss, speed, v.eyeRadius))
                    : "closest " + trackDistance(miss) + " in about " + minutes(along / speed);
            String gale = insideGales ? ", inside gale radius"
                    : v.r17 > 0 && miss <= v.r17 ? ", gales from about " + minutes(entrySeconds(along, miss, speed, v.r17)) : "";
            return track + ", " + approach + gale + ".";
        }
        String name = switch (v.kind) {
            case VortexRec.KIND_WATERSPOUT -> "Waterspout";
            case VortexRec.KIND_LANDSPOUT -> "Landspout " + efName(v.vmax);
            case VortexRec.KIND_BAND_TORNADO -> "Band tornado " + efName(v.vmax);
            default -> "Tornado " + efName(v.vmax);
        };
        String position = String.format(Locale.ROOT, "%s %s %s", name,
                d >= 1000 ? num(d / 1000.0, "%.1f") + " km" : num(d, "%.0f") + " blocks", where);
        if (speed < 0.3) return position + ", stationary.";
        String head = position + " moving " + moving + " " + num(speed, speed < 1 ? "%.1f" : "%.0f") + " m/s";
        // Closest approach of a straight track: time of the minimum distance, then the distance there.
        double t = -(dx * v.vx + dz * v.vz) / (speed * speed);
        if (t <= 0) return head + ", moving away.";
        double cdx = dx + v.vx * t, cdz = dz + v.vz * t;
        return head + String.format(Locale.ROOT, ", closest %s blocks in about %s.", num(StrictMath.hypot(cdx, cdz), "%.0f"),
                minutes(t));
    }

    private static String trackDistance(double blocks) {
        return blocks < 1000 ? num(blocks, "%.0f") + " m" : num(blocks / 1000, "%.1f") + " km";
    }

    /** First contact with a circle on an approaching track that intersects it. */
    private static double entrySeconds(double along, double miss, double speed, double radius) {
        return Math.max(0, along - StrictMath.sqrt((radius - miss) * (radius + miss))) / speed;
    }

    private static final String[] COMPASS16 = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W",
            "WNW", "NW", "NNW"};

    /** The 16-point name of the direction a vector points to (x east, z south), as the vortex lines use ("WSW", "ENE"). */
    static String compass16(double dx, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz)) return "n/a";
        if (dx == 0 && dz == 0) return "still";
        double d = ((StrictMath.toDegrees(StrictMath.atan2(dx, -dz)) % 360) + 360) % 360;
        return COMPASS16[(int) Math.floor((d + 11.25) / 22.5) % 16];
    }

    private static String efName(double v) {
        int ef = AtmosTornadoes.efRating(v);
        return ef < 0 ? "EF0" : "EF" + ef;
    }

    /** "N min" from seconds, "N s" under 90 s. */
    static String minutes(double seconds) {
        if (!Double.isFinite(seconds)) return "n/a";
        return seconds < 90.0 ? String.format(Locale.ROOT, "%.0f s", seconds)
                : String.format(Locale.ROOT, "%.0f min", seconds / 60.0);
    }

    static String controllerLine(Controller c) {
        if (c == null) return "Controller at you: not available (no grid).";
        return String.format(Locale.ROOT,
                "Controller at you: delivered-water multiplier %s, deficit %s years of rain.",
                num(c.multiplier(), "%.3f"), num(c.deficitYears(), "%.3f"));
    }

    static String dayLine(Day d) {
        if (d == null) return "Last weather day: none closed yet.";
        return String.format(Locale.ROOT,
                "Last weather day %d (%d steps): nudge share %s, controller share %s, worst closure error %s.",
                d.weatherDay(), d.steps(), pct(d.nudgeShare()), pct(d.controllerShare()),
                num(d.worstClosure(), "%.2e"));
    }

    static String sliceLine(Slice s) {
        if (s == null) return "Last closed slice: none yet.";
        return String.format(Locale.ROOT,
                "Last closed slice: ticks [%d, %d), %d wet model cells, %s mm liquid and %s mm solid ledger water.",
                s.startTick(), s.endTick(), s.wetModelCells(), num(s.liquidMm(), "%.4f"), num(s.solidMm(), "%.4f"));
    }

    // ---- helpers --------------------------------------------------------------------------------------------------------

    /** The cell the sampler named (by the low 32 bits of its id), else the nearest cell of the list; null when none. */
    static CellView findCell(long nearestId, List<CellView> cells, double x, double z, double wrapSide) {
        if (cells == null) return null;
        long low = nearestId & 0xFFFF_FFFFL;
        CellView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (CellView c : cells) {
            if (c == null) continue;
            if ((c.id & 0xFFFF_FFFFL) == low) return c;
            double d = distance(c.x, c.z, x, z, wrapSide);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /** Distance between two block positions, by the minimum image when the map wraps; NaN when a value is not finite. */
    static double distance(double ax, double az, double bx, double bz, double wrapSide) {
        double dx = bx - ax, dz = bz - az;
        if (wrapSide > 0 && Double.isFinite(wrapSide)) {
            dx -= wrapSide * Math.rint(dx / wrapSide);
            dz -= wrapSide * Math.rint(dz / wrapSide);
        }
        return StrictMath.hypot(dx, dz);
    }

    /**
     * The 8-point compass name of the direction a vector points to (x east, z south; north is −z, as the sampler's
     * bearings). {@code "n/a"} for a vector that is not finite; a zero vector reads as {@code "still"}.
     */
    static String compassToward(double dx, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz)) return "n/a";
        if (dx == 0 && dz == 0) return "still";
        return compassDegrees(StrictMath.toDegrees(StrictMath.atan2(dx, -dz)));
    }

    /** The 8-point name of a compass bearing in degrees (0 north, 90 east), e.g. {@code "NE"}. */
    static String compassDegrees(double deg) {
        if (!Double.isFinite(deg)) return "n/a";
        double d = ((deg % 360) + 360) % 360;
        return COMPASS[(int) Math.floor((d + 22.5) / 45) % 8];
    }

    private static String enumName(Enum<?>[] values, byte ordinal) {
        return ordinal >= 0 && ordinal < values.length ? values[ordinal].name().toLowerCase(Locale.ROOT) : "unknown";
    }

    private static String lowType(byte ordinal) {
        AtmosMicrophysics.LowType[] values = AtmosMicrophysics.LowType.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal].name().toLowerCase(Locale.ROOT) : "unknown";
    }

    /** A number in the given format, or {@code n/a} when it is not finite. */
    static String num(double v, String fmt) {
        return Double.isFinite(v) ? String.format(Locale.ROOT, fmt, v) : "n/a";
    }

    /** A 0..1 share as a whole percentage, or {@code n/a}. */
    static String pct(double share) {
        return Double.isFinite(share) ? String.format(Locale.ROOT, "%.0f%%", 100.0 * share) : "n/a";
    }
}
