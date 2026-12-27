package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.realisticworldgen.planet.WeatherEventClassifier;

/** Regional pressure centres and moving, water-limited convective cores. All memory lives in the save. */
final class RegionalStorms {
    // Owned by one single-writer RegionalAtmosphere. No static reachability into a discarded planet.
    private HazardGrid buffers;
    private static final double MAX_CORE_RATE = .002;

    // 20 ticks/s. Reserve the longer part of the range for unstable air
    // without restarting a cell's age if it intensifies during its life.
    static long naturalLife(double cape, double draw) {
        double organized = AtmosMath.smooth((cape - 500) / 1100);
        return 12000 + (long) (12000 * (draw + .63 * organized * (1 - draw)));
    }

    private static final double THUNDER_SPEED = 5.6, SUPERCELL_SPEED = 3.6;

    static double propagation(ConvectiveCell.Kind kind, double x, double z) {
        if (kind != ConvectiveCell.Kind.SUPERCELL && kind != ConvectiveCell.Kind.THUNDER) return 1;
        return speedScale(x, z, kind == ConvectiveCell.Kind.SUPERCELL ? SUPERCELL_SPEED : THUNDER_SPEED);
    }

    private static double speedScale(double x, double z, double limit) {
        double speed = StrictMath.hypot(x, z);
        return speed <= limit ? 1 : limit / speed;
    }

    private static double power(AtmosDiagnostics d, int i) {
        return Math.min(50, .46 * StrictMath.sqrt(2 * Math.max(0, d.cape[i])))
                * AtmosMath.smooth((d.rh[i] - .45) / .32);
    }

    private static double updraft(double w, double power, double growth, double fade, int dt) {
        return w + (power * growth * fade - w) * (1 - StrictMath.exp(-dt / 500.0));
    }

    private static boolean canRotate(AtmosDiagnostics d, int i, double age) {
        return age < .6 && d.cape[i] > 1600
                && StrictMath.hypot(d.steerX[i] - d.windX[i], d.steerZ[i] - d.windZ[i]) > 12;
    }

    // Steering only limits the target. A core can still carry the faster momentum of its
    // shower phase, including across a reload. Ease down along its heading as the updraft
    // builds in the departure column. Only evolve() at the destination can promote it.
    private static double momentumScale(ConvectiveCell c, AtmosDiagnostics d, int i, int span) {
        boolean shower = c.kind == ConvectiveCell.Kind.SHOWER;
        if (!shower && c.kind != ConvectiveCell.Kind.THUNDER) return propagation(c.kind, c.vx, c.vz);
        double age = (double) (c.age + span) / c.life;
        boolean rotating = canRotate(d, i, age);
        if (!shower && !rotating) return propagation(c.kind, c.vx, c.vz);
        double power = power(d, i);
        double w = updraft(c.w, power, AtmosMath.smooth(age / .2), AtmosMath.smooth((1 - age) / .4), span);
        double limit = THUNDER_SPEED;
        if (shower && w < 10) {
            if (power <= 10 || w <= 4 || w < c.w) return 1;
            double excess = Math.max(0, StrictMath.hypot(d.steerX[i], d.steerZ[i]) - THUNDER_SPEED);
            limit += excess * AtmosMath.smooth((10 - w) / 6);
        } else if (rotating && (power > 18 || w > 18)) {
            limit -= (THUNDER_SPEED - SUPERCELL_SPEED) * AtmosMath.smooth((w - 10) / 8);
        }
        return speedScale(c.vx, c.vz, limit);
    }

    void advance(AtmosStatics terrain, long seed, StepInput input, AtmosState next,
                 AtmosDiagnostics d, List<PrecipStamp> stamps) {
        AtmosTopology topo = terrain.topology();
        AtmosGrid grid = terrain.grid();
        d.cells = new AtmosCells.Report();
        d.systems = new AtmosSystems.Report();
        systems(next, d, topo, input, seed);
        VortexStepContext hazards = null;
        if (input.naturalGenesis() || !next.cyclones.isEmpty() || !next.tornadoes.isEmpty()) {
            hazards = hazards(terrain, seed, input, next, d, stamps);
            AtmosTropical.step(hazards);
            d.tropical = hazards.report;
        } else {
            d.tropical = new AtmosTropical.Report();
        }
        boolean[] blocked = null;
        if (!next.perturbations.isEmpty() || !next.cyclones.isEmpty()) {
            blocked = Perturbations.birthBlockMask(next, topo);
            AtmosTropical.markBirthBlock(next, topo, blocked);
        }
        var holds = Perturbations.holds(next, seed, topo, input.step() * 100L + input.span() / 2);
        next.sortById();
        var heights = new CloudGeometry.CellHeights();
        var it = next.cells.iterator();
        while (it.hasNext()) {
            ConvectiveCell c = it.next();
            int i = nearest(topo, c.x, c.z);
            double blend = 1 - StrictMath.exp(-input.span() / 850.0);
            // Organized cores regenerate on their inflow flank. Carry the
            // centre more slowly than the cirrus and outflow aloft. Store
            // actual velocity so packet extrapolation and the map agree.
            double follow = propagation(c.kind, d.steerX[i], d.steerZ[i]);
            c.vx += blend * (follow * d.steerX[i] - c.vx);
            c.vz += blend * (follow * d.steerZ[i] - c.vz);
            double momentum = momentumScale(c, d, i, input.span());
            c.vx *= momentum;
            c.vz *= momentum;
            double travel = input.span() * input.motionScale() / 20;
            double[] p = topo.wrap(c.x + c.vx * travel, c.z + c.vz * travel);
            c.x = p[0];
            c.z = p[1];
            c.age += input.span();
            i = nearest(topo, c.x, c.z);
            // A bounded-map command can start 6 km upwind of the player, beyond the playable edge.
            boolean outsideHalo = !topo.inHalo(c.x, c.z);
            if (c.age >= c.life || outsideHalo || c.stage == ConvectiveCell.Stage.MERGED
                    || expiredSandstorm(next, seed, c)) {
                double rest = Math.max(0, c.water);
                // Steering clamps to the edge even in the halo. Only a column under the
                // departing core can receive its water. Wrapped positions are folded above.
                if (topo.onMap(c.x, c.z)) {
                    float before = next.h[i];
                    next.h[i] += (float) (rest / grid.areaBlocks2());
                    d.cells.remainder += rest;
                    d.cells.rounding += ((double) next.h[i] - before) * grid.areaBlocks2() - rest;
                } else {
                    d.cells.outflow += rest;
                }
                d.cells.removed++;
                if (outsideHalo) d.cells.removedOffMap++;
                it.remove();
                continue;
            }
            evolve(c, i, next, d, input.span(), terrain, holds.get(c.id), heights, stamps, seed);
        }

        // A moist unstable air mass can trigger anywhere. Lift concentrates births on the moving fronts.
        int limit = Math.max(8, Math.min(4096, (int) Math.ceil(grid.areaKm2() * grid.count() / 24)));
        for (int i = 0; i < d.count && next.cells.size() < limit; i++) {
            if ((blocked != null && blocked[i]) || d.rh[i] < .6 || d.cape[i] < 300 || next.q[i] <= 0) continue;
            // RegionalWind gives a unit front strength and a pressure anomaly in hPa.
            // Match the onset and saturation of the front and depression in RegionalSky.
            double lift = AtmosMath.smooth((d.frontal[i] - .22) / .70)
                    + AtmosMath.smooth((-d.pPrime[i] - 1) / 10);
            double chance = grid.areaKm2() * input.span() * .000002 * (.2 + lift)
                    * AtmosMath.smooth((d.rh[i] - .6) / .25) * AtmosMath.smooth((d.cape[i] - 300) / 1400);
            if (AtmosMath.unit(seed, AtmosMath.CAND, input.step(), i) >= chance) continue;
            d.cells.candidates++;
            long id = AtmosMath.mixId(seed, AtmosMath.CELL, input.step(), i);
            double x = topo.blockX(grid.x(i) + AtmosMath.unit(seed, AtmosMath.CELL, id, 1) - .5);
            double z = topo.blockZ(grid.z(i) + AtmosMath.unit(seed, AtmosMath.CELL, id, 2) - .5);
            if (occupied(next, topo, x, z)) {
                d.cells.gapSkipped++;
                continue;
            }
            ConvectiveCell c = new ConvectiveCell();
            c.x = x;
            c.z = z;
            c.vx = d.steerX[i];
            c.vz = d.steerZ[i];
            c.id = id;
            c.birthStep = input.step();
            double longevity = AtmosMath.unit(seed, AtmosMath.LIFE, id, i);
            c.life = naturalLife(d.cape[i], longevity);
            c.rTarget = 650 + 1050 * AtmosMath.smooth(d.cape[i] / 2800);
            c.lobePhase = 2 * Math.PI * AtmosMath.unit(seed, AtmosMath.LOBE, id, i);
            c.kind = next.ts[i] < 0 ? ConvectiveCell.Kind.SNOW_SQUALL : ConvectiveCell.Kind.SHOWER;
            evolve(c, i, next, d, 0, terrain, null, heights, stamps, seed);
            next.cells.add(c);
            d.cells.births++;
        }
        next.sortById();
        if (hazards != null) AtmosTornadoes.step(hazards);
    }

    // A haboob shares COMMANDED with wet storms. Once its dry hold ends, retire only its
    // own outflow before the wet updraft floor can turn it into a thunderstorm. The journal
    // survives expiry for a day, including across a save or a step that crossed the end.
    private static boolean expiredSandstorm(AtmosState state, long seed, ConvectiveCell cell) {
        if (cell.kind != ConvectiveCell.Kind.COMMANDED || cell.id == 0) return false;
        for (Perturbation p : state.perturbations) {
            if (p.kind == Perturbation.Kind.SANDSTORM && state.step >= p.endStep
                    && Perturbations.spawnedCellId(state, seed, p.id) == cell.id) return true;
        }
        return false;
    }

    private static boolean occupied(AtmosState s, AtmosTopology t, double x, double z) {
        for (ConvectiveCell c : s.cells) {
            double dx = Math.abs(c.x - x), dz = Math.abs(c.z - z);
            if (t.wrapped()) {
                dx = Math.min(dx, t.grid().side() - dx);
                dz = Math.min(dz, t.grid().side() - dz);
            }
            if (dx * dx + dz * dz < 6_250_000) return true;
        }
        return false;
    }

    private static int nearest(AtmosTopology t, double x, double z) {
        int n = t.grid().n();
        return t.grid().index(0, Math.clamp(Math.round(t.gridX(x)), 0, n - 1),
                Math.clamp(Math.round(t.gridZ(z)), 0, n - 1));
    }

    // Commands arrive after the storm step. Publish the diagnosed column immediately,
    // without advancing age, moving the storm or debiting any water a second time.
    static void commandHeights(AtmosStatics terrain, AtmosDiagnostics d, AtmosState state, int first, int firstVortex) {
        var heights = new CloudGeometry.CellHeights();
        for (int k = first; k < state.cells.size(); k++) {
            ConvectiveCell c = state.cells.get(k);
            int i = nearest(terrain.topology(), c.x, c.z);
            column(c, i, terrain, d, (double) c.age / c.life, heights);
            for (int v = firstVortex; v < state.tornadoes.size(); v++) {
                Tornado vortex = state.tornadoes.get(v);
                if (vortex.parentId == c.id) vortex.baseY = c.baseY;
            }
        }
    }

    private static void column(ConvectiveCell c, int i, AtmosStatics terrain, AtmosDiagnostics d, double age,
                               CloudGeometry.CellHeights heights) {
        // The LCL and equilibrium level start at the air interface. hMeanY includes seafloor.
        CloudGeometry.cellColumn(terrain.surfaceY(i), d.lcl[i], d.el[i], c.stage.ordinal(), age, c.w, heights);
        c.baseY = heights.baseY;
        c.topY = heights.topY;
        c.elY = heights.elY;
    }

    private static void evolve(ConvectiveCell c, int i, AtmosState s, AtmosDiagnostics d, int dt,
                               AtmosStatics terrain, AtmosCells.Hold hold, CloudGeometry.CellHeights heights,
                               List<PrecipStamp> stamps, long seed) {
        double age = (double) c.age / c.life;
        double growth = AtmosMath.smooth(age / .2);
        double fade = AtmosMath.smooth((1 - age) / .4);
        c.stage = age < .2 ? ConvectiveCell.Stage.TOWERING
                : age < .6 ? ConvectiveCell.Stage.MATURE : ConvectiveCell.Stage.DISSIPATING;
        double power = power(d, i);
        if (c.kind == ConvectiveCell.Kind.COMMANDED) power = Math.max(15, power);
        boolean dry = hold != null && hold.ringStrength() > 0;
        c.w = updraft(c.w, power, growth, fade, dt);
        if (hold != null) {
            c.w = Math.max(c.w, hold.w());
            if (hold.hailMm() > 0) c.w = Math.max(c.w, Perturbations.solveHailUpdraft(hold.hailMm(), s.ts[i], d.rh[i]));
        }
        if (dry) c.w = 0;
        if (c.kind == ConvectiveCell.Kind.SHOWER && c.w > 10) {
            c.kind = ConvectiveCell.Kind.THUNDER;
            d.cells.upgrades++;
        }
        if (c.kind == ConvectiveCell.Kind.THUNDER && c.w > 18 && canRotate(d, i, age)) {
            c.kind = ConvectiveCell.Kind.SUPERCELL;
            d.cells.upgrades++;
        }
        c.r = Math.max(1, (500 + (Math.max(500, c.rTarget) - 500) * growth) * fade);
        c.lobePhase += dt * .0005;
        c.flashPerMin = Math.min(30, Math.max(0, c.w - 9) * .32 * fade);
        c.hailMm = WeatherEventClassifier.hailDiameterMm(c.w, s.ts[i], d.rh[i]);
        c.ro = Math.max(dry ? hold.ringRadius() : 0, c.r * (1 + age));
        c.ringStrength = Math.max(dry ? hold.ringStrength() : 0, c.w * .4 * growth * fade);
        c.cpool = Math.min(6, c.ringStrength * .28);
        column(c, i, terrain, d, age, heights);
        if (dt == 0) return;
        AtmosGrid grid = terrain.grid();

        // A storm beyond the edge still travels and ages. Until even the outermost rain lobe
        // could reach the grid, do not draw vapour from a distant, clamped edge column.
        double reach = c.r * (PrecipitationLedger.FOOTPRINT_REACH + CellShape.SHAFT_FRACTION);
        if (Math.max(Math.abs(c.x), Math.abs(c.z)) > .5 * grid.side() + reach) return;

        // Debit the actual representable vapour change. Reservoir drainage feeds the same stamp and local rate.
        double area = grid.areaBlocks2();
        double footprint = CellShape.A_EFF_FACTOR * c.r * c.r;
        float q = s.q[i];
        // A 15 m/s storm otherwise feeds only .000255 mm/tick, below even the wet phase threshold.
        // In moist air let an explicit storm approach the existing drainage cap, still spending real vapour.
        double uptake = dt * .000017 * c.w;
        if (!dry && c.kind == ConvectiveCell.Kind.COMMANDED && terrain.moisture(i) > AtmosColumn.BAND_MOISTURE_ON) {
            double wet = AtmosMath.smooth((terrain.moisture(i) - AtmosColumn.BAND_MOISTURE_ON)
                    / (AtmosColumn.BAND_MOISTURE_FULL - AtmosColumn.BAND_MOISTURE_ON));
            double feed = Perturbations.stormFeed(s, seed, terrain.topology(), c, s.step * AtmosState.STEP_TICKS + dt / 2);
            uptake = Math.max(uptake, dt * MAX_CORE_RATE * Math.min(1, c.w / 15) * wet * feed);
        }
        double draw = Math.min(Math.max(0, q) * .04, uptake * fade * footprint / area);
        s.q[i] = (float) (q - draw);
        double gained = (q - (double) s.q[i]) * area;
        d.cells.inflow += gained;
        c.water += gained;
        c.peakWater = Math.max(c.peakWater, c.water);
        double rain = Math.min(c.water * (1 - StrictMath.exp(-dt / 900.0)), footprint * dt * MAX_CORE_RATE * fade);
        if (rain > 0 && !dry) {
            c.water -= rain;
            d.cells.deposits += rain;
            d.cells.stamps++;
            stamps.add(new PrecipStamp(c.id, 0, c.x, c.z, c.r, c.lobePhase, c.vx, c.vz, rain));
            d.setCoreRate(c.id, rain / (footprint * dt));
        }
    }

    private static void systems(AtmosState s, AtmosDiagnostics d, AtmosTopology t, StepInput input, long seed) {
        double travel = input.span() * input.motionScale() / 20;
        var it = s.systems.iterator();
        while (it.hasNext()) {
            SynopticSystem p = it.next();
            p.age += input.span();
            if (p.age >= p.life) {
                d.systems.removedAged++;
                it.remove();
                continue;
            }
            int i = nearest(t, p.x, p.z);
            double turn = 1 - StrictMath.exp(-input.span() / 2400.0);
            p.vx += (d.steerX[i] - p.vx) * turn;
            p.vz += (d.steerZ[i] - p.vz) * turn;
            double[] pos = t.wrap(p.x + p.vx * travel, p.z + p.vz * travel);
            p.x = pos[0];
            p.z = pos[1];
            if (!t.inHalo(p.x, p.z)) {
                it.remove();
                d.systems.removedOutside++;
            }
        }
        // One pressure candidate per step. Prevent repeated seeding in a persistent trough.
        AtmosGrid g = t.grid();
        int limit = Math.clamp(Math.round(g.count() * g.areaKm2() / 1800), 2, 128);
        if (s.systems.size() >= limit) return;
        int i = (int) (AtmosMath.unit(seed, AtmosMath.SYS, input.step(), 0) * g.count());
        double pressure = d.pPrime[i];
        if (Math.abs(pressure) < 2) return;
        double x = t.blockX(g.x(i)), z = t.blockZ(g.z(i));
        for (SynopticSystem p : s.systems) {
            double[] v = t.separation(x, z, p.x, p.z);
            if (StrictMath.hypot(v[0], v[1]) < 2 * p.coreRadius) return;
        }
        SynopticSystem p = new SynopticSystem();
        p.id = AtmosMath.mixId(seed, AtmosMath.SYS, input.step(), i);
        p.sign = pressure < 0 ? SynopticSystem.Sign.LOW : SynopticSystem.Sign.HIGH;
        p.x = x;
        p.z = z;
        p.vx = d.steerX[i];
        p.vz = d.steerZ[i];
        p.coreRadius = pressure < 0 ? 10000 : 15000;
        p.dpPeak = pressure < 0 ? Math.clamp(pressure, -12, -4) : Math.clamp(pressure, 3, 10);
        p.life = 48000 + (long) (48000 * AtmosMath.unit(seed, AtmosMath.LIFE, p.id, 0));
        s.systems.add(p);
    }

    // Reuse only terrain and per-column input arrays. Context, reports and output always belong
    // to the current step, so a later forecast cannot mutate a previously published frame.
    private static final class HazardGrid {
        final AtmosCells.Env env;
        final AtmosColumn.Diagnostics column;
        final AtmosSystems.Terrain surface;
        final double[] sst;

        HazardGrid(AtmosStatics terrain) {
            env = new AtmosCells.Env(terrain.topology());
            env.statics = terrain;
            column = new AtmosColumn.Diagnostics(terrain.count());
            surface = AtmosSystems.Terrain.of(terrain);
            sst = new double[terrain.count()];
            for (int i = 0; i < terrain.count(); i++) {
                env.surfaceY[i] = terrain.surfaceY(i);
                env.land[i] = terrain.landFrac(i);
                env.north[i] = terrain.north(i);
                env.gradX[i] = terrain.gradSx(i);
                env.gradZ[i] = terrain.gradSz(i);
            }
        }

        void fill(AtmosDiagnostics d, double motionScale) {
            env.motionScale = motionScale;
            for (int i = 0; i < d.count; i++) {
                env.lowX[i] = d.windX[i];
                env.lowZ[i] = d.windZ[i];
                env.steerX[i] = d.steerX[i];
                env.steerZ[i] = d.steerZ[i];
                env.cape[i] = column.cape[i] = d.cape[i];
                env.rh[i] = column.rh[i] = d.rh[i];
                sst[i] = AtmosClimatology.sstClim(d.tDay[i]);
            }
        }
    }

    private VortexStepContext hazards(AtmosStatics terrain, long seed, StepInput input, AtmosState next,
                                      AtmosDiagnostics d, List<PrecipStamp> stamps) {
        if (buffers == null || buffers.env.statics != terrain) buffers = new HazardGrid(terrain);
        buffers.fill(d, input.motionScale());
        var env = buffers.env;
        var ctx = new VortexStepContext(next, terrain, terrain.topology(), buffers.surface,
                seed, input.step(), input.span(), env.lowX, env.lowZ, env.steerX, env.steerZ,
                buffers.column, new WaterBudget(), stamps, d, input.naturalGenesis());
        ctx.motionScale = input.motionScale();
        ctx.sstClim = buffers.sst;
        ctx.env = env;
        ctx.cellsReport = d.cells;
        return ctx;
    }
}
