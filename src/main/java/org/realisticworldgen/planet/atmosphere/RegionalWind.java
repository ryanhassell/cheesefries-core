package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Year;

/** A travelling pressure trough, bent by a second wave and broken into fronts by a third.
 * Physical winds are m/s. Only translation uses the motion rule. There is no spin-up or
 * mutable phase to restore, so a forecast and a cold start at the same tick agree. */
final class RegionalWind {
    private RegionalWind() {}

    private static final double TURN = 2 * StrictMath.PI;
    private static final long STREAM = 0x52454757494E4401L;

    // Fixed-point displacement, in millionths of a block. Reduce the clock before
    // multiplying so even a negative or very distant tick retains sub-block motion.
    private static double travel(long tick, int side, double blocksPerTick, double speed) {
        long circumference = 1_000_000L * side;
        long delta = Math.round(1_000_000 * blocksPerTick * speed);
        return (Math.floorMod(tick, circumference) * delta % circumference) / (double) circumference;
    }

    static void sample(AtmosStatics terrain, long seed, long tick, long sunTick,
                       AtmosState previous, AtmosDiagnostics d) {
        // The previous state deliberately has no influence on an analytic query.
        AtmosGrid grid = terrain.grid();
        int n = grid.n(), side = grid.side();
        double speed = AtmosMotion.clamp(d.motionScale);
        double year = StrictMath.cos(TURN * (Math.floorMod(tick, Year.TICKS) / (double) Year.TICKS - Year.SUMMER));
        double sun = StrictMath.cos(TURN * (Year.withinDay(sunTick) - .375));

        // Whole turns on both axes close the torus. Keep at least eight samples
        // across a dominant wave on coarse worlds. Cross waves evolve independently.
        int belts = Math.max(1, Math.min(n / 8, (int) Math.round(side / 18_000.0)));
        int bend = Math.max(1, (int) Math.round(.72 * belts));
        int cross = Math.max(1, (int) Math.round(.43 * belts));
        int tilt = (int) Math.round(.24 * belts) * (AtmosMath.unit(seed, STREAM, 0, 3) < .5 ? -1 : 1);
        double a = TURN * (AtmosMath.unit(seed, STREAM, 0, 0) - belts * travel(tick, side, .5, speed));
        double b = TURN * (AtmosMath.unit(seed, STREAM, 0, 1) - bend * travel(tick, side, .117, speed));
        double c = TURN * (AtmosMath.unit(seed, STREAM, 0, 2) - cross * travel(tick, side, .319, speed));
        double dx = TURN * belts / n, db = TURN * tilt / n, dc = TURN * cross / n;
        double ca = StrictMath.cos(dx), sa = StrictMath.sin(dx);
        double cb = StrictMath.cos(db), sb = StrictMath.sin(db);
        double cc = StrictMath.cos(dc), sc = StrictMath.sin(dc);

        // Advance the row origins in z as well. StrictMath range reduction
        // can otherwise allocate scratch arrays on every row on Java 25.
        double dzB = TURN * bend / n, dzC = -TURN * (cross + 1) / n;
        double cbz = StrictMath.cos(dzB), sbz = StrictMath.sin(dzB);
        double ccz = StrictMath.cos(dzC), scz = StrictMath.sin(dzC);
        a += .5 * (dx + db);
        b += .5 * (dzB - db);
        c += .5 * (dc + dzC);
        double aCos = StrictMath.cos(a), aSin = StrictMath.sin(a);
        double bCos = StrictMath.cos(b), bSin = StrictMath.sin(b);
        double cCos = StrictMath.cos(c), cSin = StrictMath.sin(c);
        for (int row = 0; row < grid.count(); row += n) {
            double ax = aCos, az = aSin;
            double bx = bCos, bz = bSin;
            double cx = cCos, cz = cSin;
            aCos = ax * cb - az * sb;
            aSin = az * cb + ax * sb;
            bCos = bx * cbz - bz * sbz;
            bSin = bz * cbz + bx * sbz;
            cCos = cx * ccz - cz * scz;
            cSin = cz * ccz + cx * scz;
            double lat = terrain.hasLatitude() ? terrain.latC(row) : 0;
            // Signed seasonal and turning terms go to zero at both polar edges.
            double turn = 4 * lat * (1 - Math.abs(lat));
            double winter = -turn * year;
            double jet = 8.5 + 2.4 * Math.abs(turn) + 1.4 * winter;
            for (int i = row; i < row + n; i++) {
                // Rotate the trough by 2 atan(h), without per-cell trig.
                double h = .46 * bz, norm = 1 / (1 + h * h);
                double trough = ((1 - h * h) * ax - 2 * h * az) * norm;
                double across = ((1 - h * h) * az + 2 * h * ax) * norm;
                double land = terrain.landFrac(i);
                double wet = Math.clamp(terrain.moisture(i), 0, 1);
                double marine = terrain.waterFrac(i);
                double warmth = Math.clamp(terrain.tModel(i), -1, 1);
                double lift = AtmosMath.smooth((trough - .78) / .22);
                double active = AtmosMath.smooth((cx + .72) / 1.18);
                double front = lift * active * (.87 + .06 * wet + .04 * marine + .03 * winter);
                d.frontal[i] = (float) Math.clamp(front, 0, 1);
                d.pPrime[i] = (float) (-7 * trough - 3 * cx + 2 * bx - 4 * front
                        - land * (1.2 * sun + warmth - winter));

                // Wind converges on the trough. Flow aloft follows the unblocked
                // current while surface flow slows over land and turns along ridges.
                double east = jet + 2.5 * cz - 2.2 * across + 2 * front;
                double south = 4 * bx - 2.5 * cx + 3.2 * across * turn;
                d.steerX[i] = (float) east;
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

                // Rotate each pair by one cell in x. Restart at each row to
                // bound roundoff. No per-cell allocations or random draws.
                double next = ax * ca - az * sa;
                az = az * ca + ax * sa;
                ax = next;
                next = bx * cb + bz * sb;
                bz = bz * cb - bx * sb;
                bx = next;
                next = cx * cc - cz * sc;
                cz = cz * cc + cx * sc;
                cx = next;
            }
        }
    }
}
