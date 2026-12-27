package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosMicrophysics.LowType;

/** Regional cloud decks and fallout. All water amounts are per column in ledger mm. */
final class RegionalSky {
    private RegionalSky() {}

    /** rainMm is total fallout over span, including drizzleMm. The ledger resolves phase at local terrain height. */
    static void diagnose(AtmosStatics terrain, long seed, long tick, long sunTick, int span,
                         AtmosState next, AtmosDiagnostics d, double[] rainMm, double[] drizzleMm) {
        diagnose(terrain, seed, tick, sunTick, span, next, d, rainMm, drizzleMm, tick);
    }

    static void diagnose(AtmosStatics terrain, long seed, long tick, long sunTick, int span,
                         AtmosState next, AtmosDiagnostics d, double[] rainMm, double[] drizzleMm, long seasonTick) {
        int n = terrain.grid().n();
        boolean wrap = terrain.topology().wrapped();
        int bands = Math.max(2, n / 5);
        double scale = (double) bands / n;
        double sun = Math.max(0, StrictMath.sin(2 * Math.PI * Math.floorMod(sunTick, Year.TICKS_A_DAY) / Year.TICKS_A_DAY));
        double season = StrictMath.cos(2 * Math.PI * (Math.floorMod(seasonTick, Year.TICKS) / (double) Year.TICKS - Year.SUMMER));
        // Translate a smooth field continuously. Across a wrapped seam its period is exactly the grid side.
        double shift = tick / 15800.0;
        for (int i = 0; i < terrain.count(); i++) {
            double x = (i % n + .5) * scale - shift;
            double z = (i / n + .5) * scale + shift * .37;
            double patch = texture(seed, x, z, wrap ? bands : 0);
            double summer = season * Math.clamp(terrain.latC(i) * 3, -1, 1);
            double rise = d.windX[i] * terrain.gradSx(i) + d.windZ[i] * terrain.gradSz(i);
            double mountain = ramp(d.hMeanY[i] - terrain.seaLevel(), 100, 330);
            column(i, span, next, d, rainMm, drizzleMm, terrain.pAnn(i), terrain.waterFrac(i),
                    mountain, rise, sun, summer, patch);
        }
    }

    static void column(int i, int span, AtmosState next, AtmosDiagnostics d, double[] rainMm, double[] drizzleMm,
                       double annual, double water, double mountain, double rise, double sun, double summer, double patch) {
        double rh = Math.clamp(d.rh[i], 0, 1);
        double front = ramp(d.frontal[i], .22, .92);
        double moisture = Math.max(water, ramp(annual, 45, 1450));
        double cold = 1 - ramp(next.ts[i], -3, 3);
        double alpine = mountain * cold;
        // Windward snow can reach cold high ground where the annual mean is low. Arid lowlands stay dry.
        double supply = Math.max(moisture, .54 * alpine);
        double lift = ramp(rise, .08, .85);
        double instability = ramp(d.cape[i], 100, 1400);
        double depression = ramp(-d.pPrime[i], 1, 11);
        double waterCloud = ramp(next.c[i], .015, .65);
        double humid = ramp(rh, .41, .85);
        double daylight = sun * (1 - .45 * cold);
        double fair = humid * (.06 + .25 * daylight) * (.42 + .58 * patch)
                * (1 + .14 * summer + .15 * instability);
        double saturated = ramp(rh, .70, .96);
        double band = front * (.62 + .38 * patch);
        double upslope = lift * (.32 + .53 * mountain);
        double forcing = Math.max(band, upslope);
        double layer = saturated * (.08 + .23 * waterCloud + .12 * depression + .17 * patch)
                + forcing * ramp(rh, .49, .88) * (.56 + .28 * supply);
        double deck = Math.min(.99, layer * (.48 + .52 * supply));

        // Fair cumulus and even a saturated, calm column cannot by themselves produce stratiform rain.
        double ready = ramp(rh + .06 * waterCloud + .035 * alpine, .77, .98);
        double trigger = ramp(forcing + .12 * depression, .22, .96);
        double strength = ready * trigger * (.42 + .58 * supply);
        double climate = Math.max(water, ramp(annual, 40, 700));
        climate = Math.max(climate, .75 * alpine);
        double seasonScale = 1 + .14 * summer * (1 - 2 * cold);
        double rate = climate * seasonScale * strength * (.002 + .034 * strength * strength);
        double total = rate > .00018 && span > 0 ? withdraw(next, i, rate * span, span) : 0;
        rainMm[i] = total;
        drizzleMm[i] = total * (1 - ramp(strength, .08, .32));
        if (total > 0) deck = Math.max(deck, .54 + .44 * strength);

        double speed2 = d.windX[i] * d.windX[i] + d.windZ[i] * d.windZ[i];
        boolean fog = rh >= .966 && d.lcl[i] < 24 && sun < .22 && speed2 < 9
                && total == 0 && front < .25 && supply > .15;
        double low;
        LowType type;
        if (fog) {
            type = LowType.FOG;
            low = .42 + .46 * ramp(rh, .966, 1);
        } else if (deck > Math.max(.16, fair)) {
            type = d.lcl[i] < 38 ? LowType.STRATUS : LowType.STRATOCUMULUS;
            low = deck;
        } else if (fair > .035) {
            type = LowType.CUMULUS;
            low = Math.min(.34, fair);
        } else {
            type = LowType.NONE;
            low = 0;
        }
        d.lowType[i] = type;
        d.cloudLow[i] = (float) low;
        d.cloudMid[i] = (float) Math.min(.97, .12 * humid * patch + .42 * deck * forcing + .57 * strength);
        // A broad ice shield leads the narrower rain-producing core. Keep
        // the shield visible across small breaks in the low deck.
        double shield = ramp(-d.pPrime[i], .5, 9) * (.62 + .38 * humid);
        d.cloudHigh[i] = (float) Math.min(.88, .10 * patch * humid + .14 * front + .24 * strength + .49 * shield
                + .16 * ramp(next.h[i], .02, .8) + .09 * instability * ramp(d.el[i], 120, 420));
        d.fog[i] = fog;
        // Match the ledger's warm layer above subzero surface air, including for a passing convective core.
        d.freezing[i] = AtmosColumn.freezing(next.ta[i], next.ts[i]);
    }

    /** Draw cloud first, then a limited fraction of vapour. Report actual float storage loss, never requested depth. */
    private static double withdraw(AtmosState s, int i, double request, int span) {
        double cloud = s.c[i], vapour = s.q[i];
        s.c[i] = (float) Math.max(0, cloud - request);
        double removed = cloud - s.c[i];
        if (removed < request && vapour > 0) {
            double condensation = Math.min(request - removed, vapour * Math.min(.32, .0011 * span));
            s.q[i] = (float) (vapour - condensation);
            removed += vapour - s.q[i];
        }
        return removed;
    }

    private static double ramp(double value, double start, double end) {
        double t = Math.clamp((value - start) / (end - start), 0, 1);
        return t * t * (3 - 2 * t);
    }

    static double texture(long seed, double x, double z, int period) {
        long a = (long) Math.floor(x), b = (long) Math.floor(z);
        double u = ramp(x - a, 0, 1), v = ramp(z - b, 0, 1);
        if (period > 0) {
            a = Math.floorMod(a, period);
            b = Math.floorMod(b, period);
        }
        long east = period > 0 && a + 1 == period ? 0 : a + 1;
        long south = period > 0 && b + 1 == period ? 0 : b + 1;
        double top = noise(seed, a, b) * (1 - u) + noise(seed, east, b) * u;
        double bottom = noise(seed, a, south) * (1 - u) + noise(seed, east, south) * u;
        return top * (1 - v) + bottom * v;
    }

    static double noise(long seed, long x, long z) {
        long h = seed ^ (x * 0x9e3779b97f4a7c15L + z * 0xd1b54a32d192ed03L);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return ((h ^ (h >>> 31)) >>> 11) * 0x1.0p-53;
    }
}
