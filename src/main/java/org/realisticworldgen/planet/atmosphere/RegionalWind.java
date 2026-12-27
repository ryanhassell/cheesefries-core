package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Year;

/** Travelling air masses. A slowly evolving pressure field bends their shared
 * boundaries. All three fields translate in world space and join on the torus.
 * The model can be evaluated at any simulation tick, including after a reload. */
final class RegionalWind {
    private RegionalWind() {}

    private static final double TURN = 2 * StrictMath.PI;
    private static final long MASS = 0x52454757494E4401L;
    private static final long LOW = 0x71abac49d588ce23L;
    private static final long SHEAR = 0xb50a972108f574a3L;

    private static double field(long key, double x, double z, int count) {
        return 2 * RegionalSky.texture(key, x * count, z * count, count) - 1;
    }

    // A small planet only samples a handful of control points. Centre the
    // sampled field so a one-sided seed cannot suppress an entire air mass.
    private static double mean(long stream, int size) {
        double sum = 0;
        for (int y = 0; y < size; ++y)
            for (int x = 0; x < size; ++x)
                sum += RegionalSky.noise(stream, x, y) * 2 - 1;
        return sum / (size * size);
    }

    // Fixed-point displacement, in millionths of a block. Reduce the clock before
    // multiplying so even a negative or very distant tick retains sub-block motion.
    private static double travel(long tick, int side, double blocksPerTick, double speed) {
        long circumference = 1_000_000L * side;
        long delta = Math.round(1_000_000 * blocksPerTick * speed);
        return (Math.floorMod(tick, circumference) * delta % circumference) / (double) circumference;
    }

    static void sample(AtmosStatics terrain, long seed, long tick, long sunTick,
                       AtmosState previous, AtmosDiagnostics d) {
        sample(terrain, seed, tick, sunTick, previous, d, tick);
    }

    static void sample(AtmosStatics terrain, long seed, long tick, long sunTick,
                       AtmosState previous, AtmosDiagnostics d, long seasonTick) {
        // The previous state deliberately has no influence on an analytic query.
        AtmosGrid grid = terrain.grid();
        int n = grid.n(), side = grid.side();
        double speed = AtmosMotion.clamp(d.motionScale);
        double year = StrictMath.cos(TURN * (Math.floorMod(seasonTick, Year.TICKS) / (double) Year.TICKS - Year.SUMMER));
        double sun = StrictMath.cos(TURN * (Year.withinDay(sunTick) - .375));

        int cells = Math.clamp((int) Math.round(side / 17200.0), 2, Math.max(2, n / 15));
        int lows = Math.max(2, (int) Math.round(cells * .67));
        int eddies = Math.max(3, (int) Math.round(cells * 1.41));
        // Two overlapping, slow pressure patterns allow a ridge to stall
        // across several sun cycles and break up as upstream conditions change.
        double epochTime = tick * speed / (1.65 * Year.TICKS_A_DAY);
        long epoch = (long) Math.floor(epochTime);
        long key = seed ^ 0x6865617477617665L;
        double transition = AtmosMath.smooth(epochTime - epoch);
        int belts = Math.max(2, cells / 2);
        double anchor = travel(tick, side, .045, speed);
        double base = mean(seed ^ MASS, cells);
        double shear = mean(seed ^ SHEAR, lows);
        double low = mean(seed ^ LOW, lows);
        double motion = travel(tick, side, .5, speed);
        double drift = travel(tick, side, .416, speed);
        double offset = travel(tick, side, .547, speed);
        double meridian = travel(tick, side, .039, speed);
        double seedOffset = AtmosMath.unit(seed, MASS, 0, 4);
        double warp = (cells <= 2 ? .22 : .51) / cells;
        for (int row = 0; row < grid.count(); row += n) {
            double v = (row / n + .5) / n;
            double stream = TURN * (v * Math.max(1, cells / 4) + meridian + seedOffset);
            double meander = .17 * StrictMath.sin(stream) / cells;
            double lat = terrain.hasLatitude() ? terrain.latC(row) : 0;
            // Signed seasonal and turning terms go to zero at both polar edges.
            double turn = 4 * lat * (1 - Math.abs(lat));
            double winter = -turn * year;
            double jet = 8.5 + 2.4 * Math.abs(turn) + 1.4 * winter;
            for (int i = row; i < row + n; i++) {
                double u = (i - row + .5) / n;
                double x0 = u - motion;
                double prev = field(key + epoch, u - anchor, v, belts);
                double next = field(key + epoch + 1, u - anchor, v, belts);
                double blocking = prev + (next - prev) * transition;
                d.blocking[i] = (float) blocking;
                // Correlated displacements shear the boundary into strands and arcs.
                // Independent translations change the shape as well as its position.
                double bx = Math.clamp(field(seed ^ LOW, u - drift, v + meridian, lows) - low, -1, 1);
                double bz = Math.clamp(field(seed ^ SHEAR, u - offset, v, lows) - shear, -1, 1);
                // Fold the converging air into an advected low. The shear
                // and its slope both vanish before the wrapping boundary.
                double dx = x0 + seedOffset - .02;
                double dz = v + meridian - .5 - .14 * bz;
                dx -= StrictMath.floor(dx + .5);
                dz -= StrictMath.floor(dz + .5);
                double radius = Math.min(.49, 1.42 / cells);
                double falloff = Math.max(0, 1 - (dx * dx + dz * dz) / (radius * radius));
                double curl = 1.38 * falloff * falloff;
                double spin = 2 * curl / (1 + curl * curl);
                double qx = x0 + warp * bz + meander - spin * (dz + curl * dx);
                double qz = v - warp * bx + .25 * bz / cells + spin * (dx - curl * dz);
                double cx = field(seed ^ MASS, qx + .133, qz - .298, cells) - base;
                double cz = field(seed ^ ~MASS, u - offset + warp * bz, qz, eddies);
                // The smallest grid has only two knots per axis. A single
                // broad, sheared air-mass boundary keeps its contrast even
                // when all four knots happen to have similar values.
                double contrast = cells > 2 ? cx + .23 * cz
                        : .62 * StrictMath.sin(TURN * (qx + seedOffset)) + .43 * cx + .19 * cz;
                double across = Math.clamp(2.4 * contrast, -1, 1);
                double trough = 1 - Math.min(2, Math.abs(contrast) * (cells <= 2 ? 1.8 : 3.3));
                double land = terrain.landFrac(i);
                double wet = Math.clamp(terrain.moisture(i), 0, 1);
                double marine = terrain.waterFrac(i);
                double warmth = Math.clamp(terrain.tModel(i), -1, 1);
                // Broaden the band where rotation compresses its cross-section.
                double width = (cells <= 2 ? .244 : .143) * (1 + 2.9 * falloff * (1 - falloff));
                double lift = AtmosMath.smooth(1 - Math.abs(contrast) / width);
                double activity = bz - .52 * bx + .398 + .26 * falloff;
                if (cells == 2) activity += .30 * StrictMath.cos(TURN * (x0 + seedOffset + .3 * bx));
                double active = AtmosMath.smooth(activity / .83);
                double front = lift * active * (.87 + .06 * wet + .04 * marine + .03 * winter);
                d.frontal[i] = (float) Math.clamp(front, 0, 1);
                d.pPrime[i] = (float) (4 * blocking - 4 * trough - 5 * bz + 4 * bx - 4 * front - 4 * falloff
                        - land * (1.2 * sun + warmth - winter));

                // Wind converges on the trough. Flow aloft follows the unblocked
                // current while surface flow slows over land and turns along ridges.
                double east = jet + 2.5 * cz - 2.2 * across + 2 * front;
                double south = 4 * bx - 2.5 * cx + 3.2 * across * turn;
                // An upper jet crosses the warm edge of the frontal zone. The
                // sheltered surface flow below still responds to land drag.
                double jetStreak = (3 + 5 * active) * (.38 + .62 * lift) * (.55 + .45 * Math.abs(turn));
                d.steerX[i] = (float) (east + jetStreak);
                d.steerZ[i] = (float) south;
                double drag = .86 - land * (.22 + .09 * wet) + .06 * marine;
                double x = (east - 2.4 * across) * drag;
                double y = (south - 1.5 * bz) * drag;
                double gx = terrain.gradSx(i), gz = terrain.gradSz(i);
                double slope = gx * gx + gz * gz;
                double block = .78 * (x * gx + y * gz) / (.0004 + slope);
                double thermal = land * (1.6 - .7 * wet) * sun / (.02 + StrictMath.sqrt(slope));
                d.windX[i] = (float) (x + gx * (thermal - block));
                d.windZ[i] = (float) (y + gz * (thermal - block));

            }
        }
    }
}
