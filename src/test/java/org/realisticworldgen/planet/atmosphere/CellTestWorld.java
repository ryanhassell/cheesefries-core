package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A uniform synthetic environment for the convective-cell tests (T12): a MEDIUM-sized plane (64 x 64 atmos cells of
 * 1,024 blocks) with fixed ground height, surface and upper air, humidity, CAPE, instability, day temperature and winds.
 * No planet model is built: the cells read only the {@link AtmosCells.Env} arrays and the state. {@link #restore()}
 * puts the state's vapour and temperatures back to the fixed environment after a step (the supply the column physics
 * and advection would give), so a test can hold the environment fixed while a cell lives.
 */
final class CellTestWorld {
    static final long SEED = 847L;

    static final PlanetConfig WRAPPED =
            new PlanetConfig(65_536, 512, 48, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true);
    static final PlanetConfig BOUNDED =
            new PlanetConfig(65_536, 512, 48, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true);

    final AtmosTopology topo;
    final AtmosCells.Env env;
    final AtmosState state;
    final AtmosCells.Params params;
    final WaterBudget budget = new WaterBudget();
    final AtmosCells.Report report = new AtmosCells.Report();
    final List<PrecipStamp> stamps = new ArrayList<>();
    private final float[] q0, ts0, ta0;
    long step;

    /**
     * A uniform world. {@code ts}, {@code ta} in °C, {@code rh} the surface relative humidity (sets {@code Q}), CAPE in
     * J/kg with {@code Bu = CAPE/180}, {@code tDay} the day-mean temperature, {@code (vx, vz)} both the low and the
     * steering wind. No lift: {@code w = wh = 0}, cap {@code wcin = 0.15}, so nothing is born unless a test changes it.
     */
    CellTestWorld(PlanetConfig config, double groundY, double ts, double ta, double rh, double cape, double tDay,
                  double vx, double vz) {
        AtmosGrid grid = AtmosGrid.of(config);
        topo = AtmosTopology.of(grid, config);
        env = new AtmosCells.Env(topo);
        int n = grid.count();
        state = new AtmosState(0, AtmosState.STEP_TICKS, n);
        Arrays.fill(env.surfaceY, groundY);
        Arrays.fill(env.rh, rh);
        Arrays.fill(env.cape, cape);
        Arrays.fill(env.bu, cape / 180.0);
        Arrays.fill(env.tDay, tDay);
        Arrays.fill(env.wcin, 0.15);
        Arrays.fill(env.north, 0.5);
        Arrays.fill(env.lowX, vx);
        Arrays.fill(env.lowZ, vz);
        Arrays.fill(env.steerX, vx);
        Arrays.fill(env.steerZ, vz);
        Arrays.fill(state.ts, (float) ts);
        Arrays.fill(state.ta, (float) ta);
        Arrays.fill(state.q, (float) (rh * AtmosMath.qs(ts)));
        q0 = state.q.clone();
        ts0 = state.ts.clone();
        ta0 = state.ta.clone();
        params = AtmosCells.Params.of(grid);
    }

    double area() {
        return topo.grid().areaBlocks2();
    }

    /** One cell step at span 100 with the budget opened and closed round it; returns the relative closure error. */
    double step() {
        stamps.clear();
        budget.begin(WaterBudget.store(state, area()));
        AtmosCells.step(state, env, SEED, step, AtmosState.STEP_TICKS, params, budget, stamps, null, report);
        budget.end(WaterBudget.store(state, area()));
        state.step = ++step;
        return budget.relativeClosureError();
    }

    /** Puts vapour and temperatures back to the fixed environment. */
    void restore() {
        System.arraycopy(q0, 0, state.q, 0, q0.length);
        System.arraycopy(ts0, 0, state.ts, 0, ts0.length);
        System.arraycopy(ta0, 0, state.ta, 0, ta0.length);
    }

    /** Sets the air temperature aloft of every grid cell from its grid x, and makes it the field {@link #restore()} restores. */
    void fixTa(java.util.function.IntToDoubleFunction byGridX) {
        AtmosGrid grid = topo.grid();
        for (int i = 0; i < ta0.length; i++) ta0[i] = (float) byGridX.applyAsDouble(grid.x(i));
        System.arraycopy(ta0, 0, state.ta, 0, ta0.length);
    }

    ConvectiveCell find(long id) {
        for (ConvectiveCell c : state.cells) if (c.id == id) return c;
        return null;
    }

    /** Adds a fresh cell at a point with the environment's CAPE and the wind as its motion. */
    ConvectiveCell add(long id, double x, double z) {
        ConvectiveCell c = AtmosCells.newCell(SEED, id, x, z, env.cape[0], state.ts[0], env.steerX[0], env.steerZ[0]);
        state.cells.add(c);
        state.sortById();
        return c;
    }
}
