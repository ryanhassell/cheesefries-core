package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar.Part;
import org.realisticworldgen.planet.season.SeasonCalendar.Season;

import java.util.Locale;

/** Hemisphere LABELS for `/season` (SEASONS.md 3.4, advisor edit 1): the compass name of a side, mapped to the season sign.
 *
 *  <p>The season sign is KEPT: {@code seasonLatitude == PlanetGrid.latitude} (positive {@code +v} on BOUNDED and WRAPPED, the
 *  direction's y on CUBE), and a cell with a negative season latitude reads the calendar phase half a year later
 *  ({@link SeasonCalendar#localPhaseExact}). Minecraft's compass and {@code WindField.northness} say -z is north, and on the
 *  planes -z is the NEGATIVE season-latitude side; on CUBE the two conventions agree. So this class only names things:
 *  <ul>
 *  <li>BOUNDED and WRAPPED: compass north = {@code seasonLatitude < 0}, south = {@code >= 0};</li>
 *  <li>CUBE: compass north = {@code seasonLatitude > 0}, south = {@code <= 0}.</li>
 *  </ul>
 *  Nothing here changes a season reader; no atmosphere code, golden, {@code latC} builder or generated block depends on it.
 *  (On CUBE a cell at exactly 0 is labelled south but reads the calendar phase as it is, like the north: the equator is
 *  aseasonal and a measure-zero line; {@link Target} keeps the executor's real latitude for `here` so its phase is exact.) */
public final class SeasonHemisphere {
    private SeasonHemisphere() {}

    /** A season latitude of the full-swing magnitude (0.45 maps to 40.5 degrees, 3.5); only its sign is ever used. */
    public static final double REPRESENTATIVE_LATITUDE = 0.45;

    /** The compass hemisphere. */
    public enum Side {
        NORTH("north"), SOUTH("south");

        public final String label;

        Side(String label) {
            this.label = label;
        }

        public Side other() {
            return this == NORTH ? SOUTH : NORTH;
        }
    }

    /** What the player typed after `/season set <season> [<part>]`: `north`, `south` or `here` (the default). */
    public enum Request {
        NORTH, SOUTH, HERE;

        /** Parses the command word (case-insensitive); null when it is none of the three. */
        public static Request parse(String word) {
            if (word == null) return null;
            return switch (word.toLowerCase(Locale.ROOT)) {
                case "north" -> NORTH;
                case "south" -> SOUTH;
                case "here" -> HERE;
                default -> null;
            };
        }
    }

    /** BOUNDED and WRAPPED are planes: their compass north is the negative season-latitude side. */
    public static boolean planes(Topology topology) {
        return topology != Topology.CUBE;
    }

    /** The compass name of the side a cell at {@code seasonLat} (= {@code PlanetGrid.latitude}) lies on. */
    public static Side compassSide(Topology topology, double seasonLat) {
        return (planes(topology) ? seasonLat < 0 : seasonLat > 0) ? Side.NORTH : Side.SOUTH;
    }

    /** A season latitude on {@code side} (sign only matters): the negative one for compass north on the planes, else positive. */
    public static double seasonLatitudeOf(Topology topology, Side side) {
        boolean negative = (side == Side.NORTH) == planes(topology);
        return negative ? -REPRESENTATIVE_LATITUDE : REPRESENTATIVE_LATITUDE;
    }

    /** Where a command aims: the request, the side it resolved to and the season latitude whose phase is read. */
    public record Target(Request request, Side side, double seasonLat) {
        /** Resolves {@code request}. `here` uses {@code hereSeasonLat}, the executor's own season latitude, or north when it is
         *  NaN (the executor does not stand on a planet level). */
        public static Target of(Topology topology, Request request, double hereSeasonLat) {
            switch (request) {
                case NORTH: return new Target(request, Side.NORTH, seasonLatitudeOf(topology, Side.NORTH));
                case SOUTH: return new Target(request, Side.SOUTH, seasonLatitudeOf(topology, Side.SOUTH));
                default:
                    if (Double.isNaN(hereSeasonLat)) {
                        return new Target(request, Side.NORTH, seasonLatitudeOf(topology, Side.NORTH));
                    }
                    return new Target(request, compassSide(topology, hereSeasonLat), hereSeasonLat);
            }
        }

        /** The local phase this target reads at {@code weatherTick}. */
        public double localPhase(SeasonCalendar calendar, long weatherTick) {
            return calendar.localPhaseExact(weatherTick, seasonLat);
        }

        /** The reply wording: " here (north)" for `here`, " in the north" for a named side. */
        public String suffix() {
            return request == Request.HERE ? " here (" + side.label + ")" : " in the " + side.label;
        }
    }

    /** The compass-north local phase for a calendar phase: half a year later on the planes, as it is on CUBE.
     *  This is also its own inverse, so it maps a compass-north phase to the calendar phase. */
    public static double northPhase(Topology topology, double calendarPhase) {
        return planes(topology) ? SeasonCalendar.wrap(calendarPhase + 0.5) : SeasonCalendar.wrap(calendarPhase);
    }

    /** The calendar phase at which the compass north reads local phase {@code northPhase}: {@code (p + .5) mod 1} on the planes. */
    public static double calendarPhaseOfNorth(Topology topology, double northPhase) {
        return northPhase(topology, northPhase);
    }

    /** The phase a side reads: compass north {@link #northPhase}, compass south half a year from it. */
    public static double sidePhase(Topology topology, double calendarPhase, Side side) {
        double north = northPhase(topology, calendarPhase);
        return side == Side.NORTH ? north : SeasonCalendar.wrap(north + 0.5);
    }

    /** The day of the compass-north year, 1..32, counted from 1 at the turn of the compass-north spring. */
    public static int northDay(Topology topology, double calendarPhase) {
        return dayOfPhase(northPhase(topology, calendarPhase));
    }

    /** The compass-north phase of day {@code day} (1..32): {@code (day - 1) / 32}. */
    public static double northPhaseOfDay(int day) {
        if (day < 1 || day > Year.DAYS) throw new IllegalArgumentException("day must be 1.." + Year.DAYS + ": " + day);
        return (day - 1) / (double) Year.DAYS;
    }

    /** The calendar phase `/season set day <d>` aims at. */
    public static double calendarPhaseOfNorthDay(Topology topology, int day) {
        return calendarPhaseOfNorth(topology, northPhaseOfDay(day));
    }

    static int dayOfPhase(double phase) {
        int d = (int) Math.floor(SeasonCalendar.wrap(phase) * Year.DAYS + 1e-9);
        return Math.min(d, Year.DAYS - 1) + 1;
    }

    /** "mid-autumn" for a local phase (the part of the season it lies in, then the season). */
    public static String phrase(double localPhase) {
        Season season = Season.ofPhase(localPhase);
        Part part = Part.ofPhase(season, localPhase);
        return (part == null ? "" : part.label + "-") + season.label;
    }

    /** The `query` line: "mid-autumn here (north); the south is in mid-spring", or without `here`
     *  "mid-autumn in the north; the south is in mid-spring". */
    public static String queryLine(Topology topology, double calendarPhase, Target here) {
        Side first = here == null ? Side.NORTH : here.side();
        String mine = phrase(sidePhase(topology, calendarPhase, first));
        String theirs = phrase(sidePhase(topology, calendarPhase, first.other()));
        String where = here == null ? " in the " + first.label : here.suffix();
        return mine + where + "; the " + first.other().label + " is in " + theirs;
    }
}
