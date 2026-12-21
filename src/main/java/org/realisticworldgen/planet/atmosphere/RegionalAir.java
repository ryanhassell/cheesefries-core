package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Year;

/** Two moving air layers. Only the seven atmospheric stores and the thermal diagnostics belong to this pass. */
final class RegionalAir {
    private RegionalAir() {}

    static void advance(AtmosStatics terrain, long seed, long tick, long sunTick, int span,
                        AtmosState old, AtmosState next, AtmosDiagnostics d) {
        var grid = terrain.grid();
        var topology = terrain.topology();
        double travel = span / (20 * grid.cellWidth());
        double steer = travel * AtmosMotion.clamp(d.motionScale);
        double surface = response(span, 1250), upper = response(span, 3600);
        double ocean = response(span, 72000), exchange = response(span, 4700);
        double condense = response(span, 420), evaporate = response(span, 1100);
        double loft = response(span, 1900);
        double daily = cosine(Math.floorMod(sunTick, Year.TICKS_A_DAY) / (double) Year.TICKS_A_DAY - .32);
        double year = Math.floorMod(tick, Year.TICKS) / (double) Year.TICKS;
        double summer = cosine(year - Year.SUMMER), winter = cosine(year - Year.WINTER);
        double rowClimate = 0;
        for (int i = 0; i < grid.count(); i++) {
            int x = grid.x(i), z = grid.z(i);
            double land = unit(terrain.landFrac(i)), water = 1 - land;
            double moisture = unit(terrain.moisture(i));
            if (x == 0 || terrain.latC(i) != terrain.latC(i - 1)) {
                double lat = terrain.latC(i);
                double seasonal = SeasonalTemperature.swing(lat, SeasonalTemperature.FULL_SWING_MODEL_UNITS);
                rowClimate = AtmosClimatology.TEMP_OFFSET_C + SeasonalTemperature.CELSIUS_PER_MODEL_UNIT *
                        (SeasonalTemperature.baseline(0, lat) + seasonal * (lat >= 0 ? summer : winter));
            }
            double day = Math.clamp(rowClimate + SeasonalTemperature.CELSIUS_PER_MODEL_UNIT * terrain.tModel(i),
                    -64, 63.5);
            // The moist flank follows poleward flow in either hemisphere. Use the same
            // equatorial taper as RegionalTemperature, keeping the pressure term independent.
            double poleward = Math.clamp(terrain.latC(i) * 3, -1, 1) * finite(d.steerZ[i], 0);
            double sector = Math.clamp(.16 * poleward - .025 * finite(d.pPrime[i], 0), -1, 1);
            double front = unit(d.frontal[i]);
            double low = Math.clamp(-finite(d.pPrime[i], 0) / 14, -1, 1);

            // Upwind donors always come from the previous state. Limit the combined displacement
            // so even 400 ticks of diagonal wind leave a convex mixture. Map edges keep local air.
            double u = finite(d.windX[i], 0), v = finite(d.windZ[i], 0);
            int ix = topology.cellOrMinusOne(x + (u < 0 ? 1 : -1), z);
            int iz = topology.cellOrMinusOne(x, z + (v < 0 ? 1 : -1));
            if (ix < 0) ix = i;
            if (iz < 0) iz = i;
            double dt = travel / Math.max(1, travel * (Math.abs(u) + Math.abs(v)));
            double wx = dt * Math.abs(u), wz = dt * Math.abs(v);
            double ts = carryTemperature(old.ts, i, ix, iz, wx, wz, day, terrain, summer, winter);
            double q = Math.clamp(carry(old.q, i, ix, iz, wx, wz, 0), 0, 150);
            double marine = unit(carry(old.air, i, ix, iz, wx, wz, water));
            double wet = unit(terrain.waterFrac(i));
            double coast = wet + (1 - wet) * 900 / (900 + Math.max(0, terrain.dOcean(i)));
            marine += (coast - marine) * (exchange + water * (surface - exchange));

            double sx = finite(d.steerX[i], 0), sz = finite(d.steerZ[i], 0);
            ix = topology.cellOrMinusOne(x + (sx < 0 ? 1 : -1), z);
            iz = topology.cellOrMinusOne(x, z + (sz < 0 ? 1 : -1));
            if (ix < 0) ix = i;
            if (iz < 0) iz = i;
            dt = steer / Math.max(1, steer * (Math.abs(sx) + Math.abs(sz)));
            wx = dt * Math.abs(sx);
            wz = dt * Math.abs(sz);
            double ta = carryTemperature(old.ta, i, ix, iz, wx, wz, day - 16, terrain, summer, winter);
            double c = Math.clamp(carry(old.c, i, ix, iz, wx, wz, 0), 0, 24);
            double h = Math.clamp(carry(old.h, i, ix, iz, wx, wz, 0), 0, 16);

            // Land responds within an afternoon. The sea remembers several days of heat.
            double soil = unit(finite(old.soil[i], 0) / 150);
            double shade = (c + h * .4) / (1.5 + c + h * .4);
            double anomaly = RegionalTemperature.anomaly(terrain.latC(i), v, low, front, land, shade, soil, summer);
            // Blocking highs and persistent troughs survive individual fronts.
            double regime = d.blocking[i] * (1.0 + 4.45 * land);
            anomaly += regime * (1 - .55 * front);
            double sea = finite(old.sst[i], day + 1.5);
            sea = Math.clamp(sea + ocean * (day + 1.5 + .4 * daily + anomaly - sea), -1.8, 45);
            double cycle = daily * (.8 + land * (5.6 - 1.8 * marine)) * (1 - .65 * shade);
            double marineHeat = water * .55 * Math.clamp(sea - 1.5 - day, -4, 4);
            double target = day + cycle + marineHeat + anomaly;
            ts = day + Math.clamp(ts + surface * (target - ts) - day, -24, 24);
            ta += upper * (day - 16 + .75 * regime + 2.6 * RegionalTemperature.poleward(terrain.latC(i), sz) - 3.8 * front - 2.4 * low - ta);
            ta = Math.clamp(ta, day - 34, day + 2);

            // Exchange with the regional moisture reservoir. Cooling, upslope flow and low
            // pressure lift the moist layer. The surface bucket is read only, in ledger mm.
            double slope = Math.clamp((u * terrain.gradSx(i) + v * terrain.gradSz(i)) * 3, -.8, .8);
            double lift = unit(front + .35 * low + slope);
            double humidity = .25 + .51 * moisture + .10 * marine + .12 * wet + .09 * soil
                    + .06 * sector + .10 * low + .32 * front + .12 * slope - .018 * (ts - day);
            double cap = AtmosMath.qs(ts);
            double supply = cap * Math.clamp(humidity, .16, 1.18);
            q += (supply - q - c - h) * (exchange + lift * (surface - exchange));
            q = Math.max(0, q);

            // Exchange vapour and condensate without creating a second water source. Lift
            // permits condensation in a partly saturated grid cell. Steered high ice lingers.
            double stock = c + h;
            double change = q - cap * (.97 - .12 * lift);
            change *= change > 0 ? condense : evaporate;
            change = Math.clamp(Math.max(change, q - cap), -stock, Math.min(q, 24 - stock));
            q = Math.min(150, q - change);
            double retained = stock + change;
            double iceShare = .06 + .29 * lift + .20 * unit(-ta / 20);
            h = Math.clamp(h + loft * (retained * iceShare - h), 0, retained);
            c = retained - h;

            double rh = unit(q / cap);
            double warmth = unit((ts + 5) / 28);
            double buoyancy = ts - ta - 15.5 + 4 * (rh - .7) + 3.8 * lift + .8 * low;
            double cape = Math.clamp(205 * buoyancy * warmth * unit((rh - .38) / .43), 0, 4800);
            next.ts[i] = (float) ts;
            next.ta[i] = (float) ta;
            next.sst[i] = (float) sea;
            next.air[i] = (float) marine;
            next.q[i] = (float) q;
            next.c[i] = (float) c;
            next.h[i] = (float) h;
            d.tDay[i] = (float) day;
            d.hMeanY[i] = terrain.hMeanY(i);
            d.rh[i] = (float) rh;
            d.cape[i] = (float) cape;
            d.lcl[i] = (float) CloudGeometry.lclBlocks(ts, rh);
            d.el[i] = (float) CloudGeometry.equilibriumLevel(cape / 180, day);
        }
    }

    // A Z donor more than one row away crossed the wrapped poles. Rebase just its
    // season: the weather anomaly and differences in terrain temperature still travel.
    // Both layers have the same seasonal swing, since upper air has a fixed -16 C offset.
    private static double carryTemperature(float[] field, int i, int x, int z, double wx, double wz,
                                           double fallback, AtmosStatics terrain, double summer, double winter) {
        double value = carry(field, i, x, z, wx, wz, fallback);
        if (Math.abs(z - i) <= terrain.grid().n() || wz == 0 || !Float.isFinite(field[z])) return value;
        double lat = terrain.latC(z);
        double from = lat >= 0 ? summer : winter;
        double to = terrain.latC(i) >= 0 ? summer : winter;
        double scale = SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        double base = AtmosClimatology.TEMP_OFFSET_C + scale * SeasonalTemperature.baseline(terrain.tModel(z), lat);
        double swing = scale * SeasonalTemperature.swing(lat, SeasonalTemperature.FULL_SWING_MODEL_UNITS);
        double shift = Math.clamp(base + swing * to, -64, 63.5) - Math.clamp(base + swing * from, -64, 63.5);
        return value + wz * shift;
    }

    private static double carry(float[] field, int i, int x, int z, double wx, double wz, double fallback) {
        double local = finite(field[i], fallback);
        return local + wx * (finite(field[x], local) - local) + wz * (finite(field[z], local) - local);
    }

    private static double finite(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    private static double unit(double value) {
        return Math.clamp(finite(value, 0), 0, 1);
    }

    // Fold to +/- pi/4 and evaluate the sine or cosine series there. The first omitted
    // term is below 4e-13. This avoids StrictMath's temporary arrays on JDK 25.
    private static double cosine(double turns) {
        int quadrant = (int) Math.floor(4 * turns + .5);
        double radians = (turns - .25 * quadrant) * (2 * Math.PI);
        double v = radians * radians;
        double value = (quadrant & 1) == 0
                ? 1 - v / 2 * (1 - v / 12 * (1 - v / 30 * (1 - v / 56 * (1 - v / 90 * (1 - v / 132)))))
                : -radians * (1 - v / 6 * (1 - v / 20 * (1 - v / 42 * (1 - v / 72 * (1 - v / 110 * (1 - v / 156))))));
        return (quadrant & 2) == 0 ? value : -value;
    }

    private static double response(int span, double time) {
        return -StrictMath.expm1(-span / time);
    }
}
