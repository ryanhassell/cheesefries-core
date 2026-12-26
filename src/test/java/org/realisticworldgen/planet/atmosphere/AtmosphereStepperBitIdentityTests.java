package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.HistoricalAtmosphereTerrain;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The performance work of task T29p changes speed only, never a result: the stepper's outputs after a spin-up and a run
 * of normal steps hash to exactly the SHA-256 the unoptimised stepper produced on its base commit ({@code atmos/p1} at
 * {@code 24cb2573a}), for one band and for three.
 *
 * <p>The run is the 8-day spin-up of 3.5 (480 fast steps) followed by 150 normal steps with the {@link StepperRuns}
 * commands (a commanded storm, a rain low and a wind anomaly) and the {@link StepperRuns#lively} cell calibration, so
 * every grid loop, the wind diagnosis with systems, cold pools and perturbation winds, the objects, the controller and the
 * ledger all take part. The hash covers, after every step: the state digest (every grid field and object), the
 * delivered rain per atmos cell, the diagnosed winds, pressure anomaly and precipitation of the frame, the closure error
 * and the sanitised count; and at the end every cumulative budget term.
 *
 * <p>The expected values were first printed by this test on the base commit before any T29p change. A mismatch means the
 * optimisation changed a bit somewhere; the fix is in the optimisation, never in these constants.
 *
 * <p>WX-4 (2026-10-27, fewer and heavier rain events: drizzle and Psh thresholds and clocks, rain bands on the lifted condensation,
 * Pls at 300 ticks) moved every digest on purpose; the goldens below are the digests it printed (previous: spin bounded
 * {@code 2f5a8c05...}, wrapped {@code 09fb12d0...}; run bounded {@code ba61074a...}, wrapped {@code 8244c3ed...}).
 *
 * <p>Golden history. The original goldens came from {@code 24cb2573a} (spin bounded {@code b6e73b21...}, wrapped
 * {@code 8c6edaae...}; run bounded {@code ace68f9b...}, wrapped {@code b1b408e3...}); the T29p branch matched them with
 * one band and three. Task T29a then changed the storm-object physics on purpose (lightning predicate, gust ring
 * ramp and fade, fading remnants, lobe phase, merged re-cap, sea-ice SST floor), so the stepper's outputs on
 * {@code atmos/p1} legitimately differ from {@code 24cb2573a}. The goldens below are therefore the digests of the
 * UNOPTIMISED stepper on T29a's own head {@code 05b44471f} (base stepper plus T29a physics, printed by this test run
 * in that worktree), and the integrated optimised stepper reproduces them exactly with one band and three: the T29p
 * bit-identity promise still holds, only against the new physics.
 *
 * <p>Task T29d changed the rain physics on purpose (the moisture climatology {@code RHclim(m)}, the land nudge that
 * imports and removes at {@code τ_Q} below the moisture lift's pivot and keeps the wet country's vapour above it, the
 * {@code gRef}-normalised convergence and frontal lift, and the static lift of the moisture field; fix round 1 changed
 * the climatology's shape and the nudge, and left the deep autoconversion at the design's 1,200 ticks), so every digest
 * below moved again. The T29a-head goldens were: spin bounded
 * {@code 906b12d7...}, wrapped {@code 2c7d2f11...}; run bounded {@code b342705a...}, wrapped {@code d7d1812b...}. The
 * T29d branch's own goldens (head {@code ce7e59b14}, identical with one band and three, and reproduced by the wave-13
 * integrator in that worktree) were: spin bounded {@code 07710e14...}, wrapped {@code 5c7e88c3...}; run bounded
 * {@code b3b52897...}, wrapped {@code 81edbe6f...}.
 *
 * <p>Task T29e2 changed the convective cells on purpose (a dead cell moves with the steering wind alone and takes no
 * commanded hold; an absorbed record glides onto its survivor; the rain time scale blends over {@code RAIN_BLEND} of a
 * life past a = 0.6; dry remnants are bounded by the cap). The goldens before T29e2 were: spin bounded
 * {@code 1628d2154f...}, wrapped {@code e9b2c637...}; run bounded {@code 1e501d34...}, wrapped {@code a1c34355...}.
 *
 * <p>Task T29e3 changed the convective cells on purpose (a merged record glides at one block per tick and is settled on
 * arrival, and it is named by {@code parentId} while it glides; gliding records count against the cap; a live cell's
 * velocity relaxes with {@code RADIUS_TICKS} in calm steering). The goldens before T29e3 (the wave-14 merge) were: spin
 * bounded {@code 7b87e462...}, wrapped {@code 1bd01c63...}; run bounded {@code 3b6ef115...}, wrapped {@code d346a85e...}.
 *
 * <p>Wave-13 integration. Task T29e changed the convective cells on purpose ({@code AtmosCells}: cells are spaced at
 * their target radii, and an organised gap needs a live low), so on {@code atmos/p1} with T29m2, T29s2, T29e and T29d
 * merged every digest moved once more; T29m2 and T29s2 touch no stepper code. The goldens below are the digests of that
 * merged optimised stepper, printed by this test in the integration worktree, and identical with one band and three:
 * the T29p promise (band count never changes a bit) holds against the combined physics.
 *
 * <p>Task T29f added the large-scale moisture exchange on purpose ({@code AtmosColumn.exchange}: vapour leaves sinking
 * air and enters rising air, zero-sum each step, booked as the new {@link WaterBudget.Term#EXCHANGE}), so every digest moved
 * again, and the run digest also covers the new term's cumulative bookings. The wave-13 goldens were: spin bounded
 * {@code 1628d215...}, wrapped {@code e9b2c637...}; run bounded {@code 1e501d34...}, wrapped {@code a1c34355...}. The goldens
 * below are the digests of the T29f branch, printed by this test in its worktree and identical with one band and three.
 *
 * <p>T29e2's own branch goldens (wave-13 base plus T29e2 cells, identical with one band and three) were: spin bounded
 * {@code 061ebac5...}, wrapped {@code 4b236f76...}; run bounded {@code 9a5c8895...}, wrapped {@code e9e532ba...}.
 *
 * <p>Wave-14 integration. With both T29f (moisture exchange) and T29e2 (felt cell glitches) merged on {@code atmos/p1},
 * both changes act together, so every digest moved once more. The T29f-branch goldens were: spin bounded
 * {@code d524fd60...}, wrapped {@code 6ff1d8b9...}; run bounded {@code 604585d1...}, wrapped {@code ad2a86cc...}. The
 * goldens below are the digests of the merged optimised stepper, printed by this test in the integration worktree and
 * identical with one band and three.
 *
 * <p>Task T29b1 changed the rain physics on purpose (the climatological wind's convergence left the forced lift, the
 * stepper now passes {@code Vclim} to the column physics; the land nudge became import-only; the deep autoconversion,
 * condensation, critical humidity, evapotranspiration and moisture-lift constants were calibrated), so every digest moved
 * again. The wave-14 goldens were: spin bounded {@code 7b87e462...}, wrapped {@code 1bd01c63...}; run bounded
 * {@code 3b6ef115...}, wrapped {@code d346a85e...}. The goldens below are the digests of the T29b1 branch, printed by this
 * test in its worktree and identical with one band and three.
 *
 * <p>Wave-15 integration. With both T29b1 (forced-lift alignment and water amount) and T29e3 (merged glide, calm-cell
 * heading relaxation) merged on {@code atmos/p1}, both changes act together, so every digest moved once more. The
 * T29b1-branch goldens were: spin bounded {@code 8a28a587...}, wrapped {@code b23b8b4e...}; run bounded
 * {@code ccd19fe1...}, wrapped {@code d6646321...}. T29e3's own branch goldens (wave-14 base plus T29e3 cells) were: spin
 * bounded {@code 6a20e3fd...}, wrapped {@code 49b5763c...}; run bounded {@code d7e4e91a...}, wrapped {@code c8b79391...}.
 * The goldens below are the digests of the merged optimised stepper, printed by this test in the integration worktree
 * and identical with one band and three.
 *
 * <p>WX weather rain fix: re-recorded once, at WX-4d, for three on-purpose changes in this order: the WX-4 fix round
 * ({@code cff627115}, {@code AtmosColumn} and {@code AtmosCells}), WX-4c (band drift units, 40 blocks a step whatever the span,
 * and a dead cell under {@code MIN_CORE_RATE} dried) and WX-4d (the band clock: {@code BAND_STEPS}, {@code BAND_SOFT},
 * {@code BAND_DUTY_WET}, {@code DEEP_TICKS}, {@code BAND_MOISTURE_FULL}). The digests before it (the wave-15 merge) were stale
 * since {@code cff627115}: spin bounded {@code 8667d0b4...}, wrapped {@code bed9a4b4...}; run bounded {@code c596b424...},
 * wrapped {@code 009d4963...}. The goldens above are the digests printed by this test in the WX-4d worktree, identical with one
 * band and three and from run to run (two separate JVMs).
 *
 * <p>WX-4e re-recorded once more, on purpose: the cloud holds its water while the rain band is closed ({@code AtmosColumn.condense}
 * multiplies {@code Pls} and {@code Psh} by the band's release gate, {@code Column.releaseGate} and {@code releaseTicks}, set per
 * cell by the stepper), with {@code BAND_STEPS} 3 to 10 and {@code BAND_DUTY_WET} .30 to .27. The WX-4d digests were: spin bounded
 * {@code 21ebea4e...}, wrapped {@code 50ea3f1f...}; run bounded {@code 58a9053d...}, wrapped {@code 1af631eb...}. The goldens above
 * are the digests printed by this test in the WX-4e worktree, identical with one band and three and from run to run (two separate
 * JVMs). Only {@code AtmosColumn.java} changed under src/main since the WX-4d merge. Recorded twice inside WX-4e: the first
 * digests (spin bounded {@code 721effa7...}, wrapped {@code 1ce86a9b...}; run bounded {@code fbaf6f04...}, wrapped
 * {@code fbeab2e5...}) did not yet hold the drizzle with the release gate, which the first rain-time probe showed was the leak of
 * the calm winter deck; the WX-4e baselines include it ({@code showerRate}, {@code ticks * gate} into {@code AtmosMicrophysics.drizzle}).
 *
 * <p>WX-5 diagnoses lift for the low cloud that damps the daily temperature swing. Before that change, the current
 * planet fixtures on Core 0.2.1 already differed from WX-4e. The published jar and the combined source agreed
 * (spin bounded {@code ae0555b9}, wrapped {@code 269b8cc8}, run bounded {@code b1d48574}, wrapped {@code 2f7f0c2b}).
 * Recomputed both fixtures with one and three bands after WX-5 and checked the results in a separate JVM.
 *
 * <p>WX-7 eases rain out of a growing storm from age fraction 0.15 to 0.20. The Core 0.4.0
 * jar reproduced the previous bounded and wrapped digests (spin 78dcd234 and d0ea928b,
 * run a4640809 and e9256be5). Both updated runs matched across one and three bands.
 *
 * <p>C1 changes cloud release, commanded rain over dry regions and the grid contribution to sampled rain.
 * The release jar for Core 0.13.0 reproduced the WX-7 digests with one and three bands (spin 900b503e
 * and caee749a, run 451dfa84 and df84fb6c). The new physics also matched across both band counts.
 *
 * <p>The coastal soil correction feeds only deposits on land to the bucket. This changes subsequent ET
 * and weather. Core 0.14.20 reproduced the prior spin (12e7f0de, cd1303ba) and run (55e72293, d9d60fa7)
 * before the change. CoastalSoilRainTests checks against the independent model-cell sum.
 *
 * <p>Coastal snowline correction retargets the lapse to the air boundary. Both spin digests
 * and all 150 state digests per topology stayed identical to 0.14.23. Adding the new phase
 * split back together rounds some delivered means differently (at most 8.89e-16 mm here).
 * Previous run digests began ee85abd5 and 86b6ff2d. CoastalSnowlineTests checks the phase.
 */
class AtmosphereStepperBitIdentityTests {
    private static final int STEPS = 150;

    /** SHA-256 of the spin-up state after the coastal soil correction. */
    private static final String SPIN_BOUNDED = "85f42cf5426b92ee92b9653019ea7c576a62156016bb0bf862cfbef9f6e6b795";
    private static final String SPIN_WRAPPED = "37e2076bd1184418e9e208e68532a99b6b73902b4fb980476461e14ab8b17831";
    /** SHA-256 over the whole run after the coastal snowline correction. */
    private static final String RUN_BOUNDED = "e59c4af09ba7b9bf7c04f45b797a6a54cc70722569d9cbcceb4c1a1d9b8517db";
    private static final String RUN_WRAPPED = "45883c7231ed24b5254081c0795135413327b31f5d4b1932996c901d49970bc2";

    // Reference runs captured from the published 0.14.83 jar. Both one and
    // three bands agreed, and the pre-r97 terrain reproduced the constants above.
    private static final String SHELF_SPIN_BOUNDED = "a00a31850cd333f5c9e421769491d8d8d5479dbf80bbdddc5de12e2b1924bee2";
    private static final String SHELF_SPIN_WRAPPED = "e30d1773f27199ede14aec1eea1a93aad0c5c9fd2fcd11bc58676615d45226b5";
    private static final String SHELF_RUN_BOUNDED = "06c5a5323d75865c93a53330f0554242ca5d4979f424decb360f5c6975b7d560";
    private static final String SHELF_RUN_WRAPPED = "322f419309808d839b7f2174822de04d6b4846ba0458ccafaa5d5717ab2ab08c";

    private record Outcome(String spin, String run, int maxCells, int maxSystems, int maxPerts, double rain) {}

    private static AtmosphereStepper historicalStepper(boolean wrapped, int threads) {
        var planet = HistoricalAtmosphereTerrain.beforeShelves(StepperRuns.SEED,
                wrapped ? AtmosTestPlanets.WRAPPED_CONFIG : AtmosTestPlanets.BOUNDED_CONFIG);
        var statics = AtmosStatics.of(planet, wrapped ? AtmosTestPlanets.wrappedGrid() : AtmosTestPlanets.boundedGrid(),
                wrapped ? AtmosTestPlanets.wrappedTopology() : AtmosTestPlanets.boundedTopology());
        return new AtmosphereStepper(planet, statics, StepperRuns.SEED, threads, StepperRuns.lively(statics),
                AtmosSystems.Params.DEFAULT, LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
    }

    private static Outcome run(AtmosphereStepper stepper) throws Exception {
        AtmosphereStepper.SpinUp sp = stepper.spinUp(StepperRuns.SUMMER_NOON, StepperRuns::sun);
        assertEquals(0, sp.rejected(), "no spin-up step is rejected");
        AtmosState s = sp.state();
        String spin = HexFormat.of().formatHex(s.digest());
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(s.digest());
        long first = s.step;
        int cells = 0, systems = 0, perts = 0;
        double rain = 0;
        for (int i = 0; i < STEPS; i++) {
            StepResult r = stepper.step(s, StepperRuns.input(s, first));
            assertFalse(r.rejected(), "step " + i + " rejected: " + stepper.lastRejection());
            s = r.next();
            md.update(s.digest());
            AtmosDiagnostics d = r.diag();
            int n = d.count;
            ByteBuffer b = ByteBuffer.allocate(8 * n + 4 * 6 * n + 16);
            for (double v : r.precip().deliveredMm()) b.putDouble(v);
            for (int a = 0; a < n; a++) {
                b.putFloat(d.windX[a]).putFloat(d.windZ[a]).putFloat(d.steerX[a]).putFloat(d.steerZ[a])
                        .putFloat(d.pPrime[a]).putFloat(d.precip[a]);
            }
            b.putDouble(r.closureError()).putLong(r.sanitized());
            md.update(b.array());
            cells = Math.max(cells, s.cells.size());
            systems = Math.max(systems, s.systems.size());
            perts = Math.max(perts, s.perturbations.size());
            rain += r.precip().deliveredVolume();
        }
        WaterBudget.Term[] terms = WaterBudget.Term.values();
        ByteBuffer b = ByteBuffer.allocate(16 * terms.length + 8);
        for (WaterBudget.Term t : terms) {
            b.putDouble(stepper.budget().cumulative(t)).putDouble(stepper.budget().cumulativeAbsolute(t));
        }
        b.putDouble(stepper.budget().cumulativeClosureError());
        md.update(b.array());
        return new Outcome(spin, HexFormat.of().formatHex(md.digest()), cells, systems, perts, rain);
    }

    private static void check(boolean wrapped, boolean legacy, String spin, String all) throws Exception {
        String name = (wrapped ? "WRAPPED" : "BOUNDED") + (legacy ? " pre-r97" : " shelf");
        for (int threads : new int[] {1, 3}) {
            Outcome o = run(legacy ? historicalStepper(wrapped, threads) : StepperRuns.stepper(wrapped, threads));
            System.out.printf("AtmosphereStepperBitIdentityTests %s threads %d: spin %s run %s (cells %d, systems %d,"
                    + " perturbations %d, rain %.6g)%n", name, threads, o.spin(), o.run(), o.maxCells(), o.maxSystems(),
                    o.maxPerts(), o.rain());
            assertTrue(o.maxCells() > 0, "convective cells took part");
            assertTrue(o.maxSystems() > 0, "a synoptic system took part");
            assertTrue(o.maxPerts() >= 3, "the three commands took part");
            assertTrue(o.rain() > 0, "the ledger received rain");
            assertEquals(spin, o.spin(), name + " spin-up digest with " + threads + " band(s) equals the base commit's");
            assertEquals(all, o.run(), name + " run digest with " + threads + " band(s) equals the base commit's");
        }
    }

    @Test
    void boundedRunIsBitIdenticalToTheBaseCommit() throws Exception {
        check(false, true, SPIN_BOUNDED, RUN_BOUNDED);
    }

    @Test
    void wrappedRunIsBitIdenticalToTheBaseCommit() throws Exception {
        check(true, true, SPIN_WRAPPED, RUN_WRAPPED);
    }

    @Test
    void boundedShelfRunMatchesPublishedPlanet() throws Exception {
        check(false, false, SHELF_SPIN_BOUNDED, SHELF_RUN_BOUNDED);
    }

    @Test
    void wrappedShelfRunMatchesPublishedPlanet() throws Exception {
        check(true, false, SHELF_SPIN_WRAPPED, SHELF_RUN_WRAPPED);
    }
}
