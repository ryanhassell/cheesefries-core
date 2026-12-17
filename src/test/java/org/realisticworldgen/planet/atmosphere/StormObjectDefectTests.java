package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards of task T29a (storm-object defects): the lightning predicate on the cell top, the gust ring's ramp-in and fade,
 * the stamp lobe across the SUPERCELL upgrade, the taper of a dying cell before it is removed, the merged cell's re-cap,
 * and the sea-surface freezing floor with sea ice. Each test reads only behaviour that the code before T29a also had
 * (cells stepped by {@link AtmosCells#step}, the column's {@link AtmosColumn#sources}, {@link AtmosClimatology#sstClim}),
 * so each one runs against that code and fails there.
 */
class StormObjectDefectTests {
    private static final long ID = 42L;
    private static final int MAX_STEPS = 3_000;

    /** One step's view of the watched cell. */
    private record Snap(int step, ConvectiveCell cell, List<PrecipStamp> stamps) {}

    /** Steps the world until cell {@link #ID} is gone, restoring the environment after every step when asked. */
    private static List<Snap> life(CellTestWorld w, boolean restore) {
        List<Snap> out = new ArrayList<>();
        for (int k = 0; k < MAX_STEPS; k++) {
            if (w.find(ID) == null) break;
            w.step();
            if (restore) w.restore();
            ConvectiveCell c = w.find(ID);
            List<PrecipStamp> mine = new ArrayList<>();
            for (PrecipStamp s : w.stamps) if (s.cellId() == ID) mine.add(s);
            out.add(new Snap(k, c == null ? null : c.copy(), mine));
        }
        return out;
    }

    private static boolean flashKind(ConvectiveCell.Kind k) {
        return k == ConvectiveCell.Kind.THUNDER || k == ConvectiveCell.Kind.SUPERCELL || k == ConvectiveCell.Kind.SNOW_SQUALL
                || k == ConvectiveCell.Kind.COMMANDED;
    }

    private static double maxFlash(List<Snap> life) {
        double best = 0;
        for (Snap s : life) if (s.cell() != null) best = Math.max(best, s.cell().flashPerMin);
        return best;
    }

    // ---- the lightning predicate -------------------------------------------------------------------------------------

    @Test
    void aWarmTropicalDeepTowerIsAThunderstormAndFlashes() {
        // Tday 28 °C, Ta 12 °C aloft (Taclim), CAPE 1,800: the tower reaches the warmest tropopause (533 blocks) and its top
        // is near −19 °C. The old gate (Ta < −4 at the cell) left every warm-climate storm dark.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 30, 12, 0.8, 1_800, 28, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        boolean thunder = false;
        for (Snap s : life) thunder |= s.cell() != null && s.cell().kind == ConvectiveCell.Kind.THUNDER;
        assertTrue(thunder, "the deep tropical tower becomes THUNDER");
        assertTrue(maxFlash(life) > 1.0, "it flashes, at most " + maxFlash(life) + " per minute");
    }

    @Test
    void aWarmShallowShowerNeverFlashes() {
        // A shallow shower (CAPE 300 J/kg: Bu 1.7, top about 250 blocks above the ground) with a strong updraft (12 m/s) in
        // air at −6 °C aloft: its top is near −9 °C, warmer than −10, so it has no charge separation. The old gate made
        // it a thunderstorm because Ta < −4.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 20, -6, 0.8, 300, 20, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        double wMax = 0;
        for (Snap s : life) {
            if (s.cell() == null) continue;
            wMax = Math.max(wMax, s.cell().w);
            assertEquals(ConvectiveCell.Kind.SHOWER, s.cell().kind, "step " + s.step() + ": still a shower");
            assertEquals(0.0, s.cell().flashPerMin, 0.0, "step " + s.step() + ": no flashes");
        }
        assertTrue(wMax > 11, "the scenario has a strong updraft, " + wMax + " m/s");
    }

    @Test
    void aColdToppedCellFlashesInMildAirAloft() {
        // Ta −3 °C at the cell (above the old −4 °C gate), CAPE 1,200, Tday 15: the tower top near Y h̄ + 488 is at about
        // −27 °C, fully electrified.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 18, -3, 0.8, 1_200, 15, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        assertTrue(maxFlash(life) > 1.0, "the cold-topped cell flashes, at most " + maxFlash(life));

        // And a cold-climate snow squall (Tday −5, Ts 0, Ta −16) flashes too: thundersnow (not a guard, a check that the
        // new predicate keeps the cold storms the old gate had).
        CellTestWorld cold = new CellTestWorld(CellTestWorld.WRAPPED, 70, 0, -16, 0.85, 600, -5, 8, 3);
        cold.add(ID, 0, 0);
        List<Snap> squall = life(cold, true);
        assertEquals(ConvectiveCell.Kind.SNOW_SQUALL, squall.get(0).cell().kind);
        assertTrue(maxFlash(squall) > 0.5, "thundersnow flashes, at most " + maxFlash(squall));
    }

    @Test
    void aCommandedStormOnAWarmPlanetFlashes() {
        // The cell a /weather storm command spawns (Perturbations.spawn: the T12 constructor at COMMANDED_CAPE, kind
        // COMMANDED, born at a = 0.15) in warm air cooled aloft by the command's 4i (i = 1): Tday 28, Ta 12 − 4 = 8 °C.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 30, 8, 0.8, 1_500, 28, 8, 3);
        ConvectiveCell c = AtmosCells.newCell(CellTestWorld.SEED, ID, 0, 0, Perturbations.COMMANDED_CAPE, 30, 8, 3);
        c.kind = ConvectiveCell.Kind.COMMANDED;
        c.age = Math.round(Perturbations.BIRTH_AGE_FRACTION * c.life);
        w.state.cells.add(c);
        List<Snap> life = life(w, true);
        assertTrue(maxFlash(life) > 1.0, "the commanded storm flashes, at most " + maxFlash(life));
    }

    @Test
    void aCommandedStormThroughTheWholeStepperFlashesOnTheWarmTestPlanet() {
        // The same through every step of 2 (column, wind, perturbations, cells) on the small test planet at midsummer noon:
        // a storm of intensity 1 placed here. Its three cells stand in different air; only the ones under air aloft warmer
        // than −2 °C count (the old −4 °C gate could never light them).
        AtmosphereStepper stepper = StepperRuns.stepper(false, 1);
        AtmosTopology topo = AtmosTestPlanets.boundedTopology();
        AtmosState s = StepperRuns.start(stepper, StepperRuns.SUMMER_NOON);
        Perturbation storm = Perturbations.command(Perturbation.Kind.STORM, 0x29AL, s.step, 0, 0, 1.0, 12_000, true);
        double best = 0;
        int warmCommanded = 0;
        for (int k = 0; k < 140; k++) {
            List<Perturbation> cmds = k == 0 ? List.of(storm) : List.of();
            StepResult r = stepper.step(s, new StepInput(s.step, 100, StepperRuns.sun(s.step * 100), cmds));
            assertFalse(r.rejected());
            s = r.next();
            for (ConvectiveCell c : s.cells) {
                if (c.kind != ConvectiveCell.Kind.COMMANDED) continue;
                if (!(AtmosSystems.bilinear(s.ta, topo, c.x, c.z) > -2.0)) continue;
                warmCommanded++;
                best = Math.max(best, c.flashPerMin);
            }
        }
        assertTrue(warmCommanded > 0, "commanded cells lived under warm air aloft");
        assertTrue(best > 0.5, "a commanded storm cell under warm air aloft flashed (best " + best + " per minute)");
    }

    @Test
    void theFlashRateIsContinuousThroughTheWarmingAloftAndTheGustRingHandover() {
        // The CAPE 1,200 cell of T12 (Ta −5 °C): the 0.4 °C per mm of item 8 warms the air above its own rain within a
        // step, which pushed Ta past the old −4 °C gate at the start of maturity and cut the lightning to zero while the
        // updraft stayed above 20 m/s (the dropout in t12-cell-lifecycle-synthetic.png at about 7 minutes).
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_200, 25, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        double prev = Double.NaN, worst = 0, maxRate = 0;
        boolean ringSeen = false;
        for (Snap s : life) {
            ConvectiveCell c = s.cell();
            if (c == null) break;
            maxRate = Math.max(maxRate, c.flashPerMin);
            ringSeen |= c.ro > 0;
            if (flashKind(c.kind) && c.w > 11) {
                assertTrue(c.flashPerMin > 0, "step " + s.step() + ": no lightning dropout at w " + c.w + " (ring "
                        + c.ringStrength + " m/s)");
            }
            if (!Double.isNaN(prev)) worst = Math.max(worst, Math.abs(c.flashPerMin - prev));
            prev = c.flashPerMin;
        }
        assertTrue(ringSeen && maxRate > 5, "the scenario matured with a ring and flashed (max " + maxRate + ")");
        // The rate follows the updraft (relaxing over 600 ticks) and the top: no step changes it by more than a fifth of
        // its maximum.
        assertTrue(worst <= 0.2 * maxRate, "largest step change " + worst + " of a maximum " + maxRate + " per minute");
    }

    // ---- the gust ring -----------------------------------------------------------------------------------------------

    @Test
    void theGustRingRampsInFromZero() {
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_200, 25, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        double prev = 0, firstRing = -1, worstRise = 0, peak = 0;
        for (Snap s : life) {
            ConvectiveCell c = s.cell();
            if (c == null) break;
            if (firstRing < 0 && c.ringStrength > 0) firstRing = c.ringStrength;
            worstRise = Math.max(worstRise, c.ringStrength - prev);
            peak = Math.max(peak, c.ringStrength);
            prev = c.ringStrength;
        }
        assertTrue(peak >= GustRing.STRENGTH_BASE, "the ring reached " + peak + " m/s");
        assertTrue(firstRing > 0 && firstRing <= 2.0, "the ring starts weak: " + firstRing + " m/s");
        assertTrue(worstRise <= 0.25 * peak, "it grows over several steps: largest rise " + worstRise + " of " + peak);
    }

    @Test
    void theGustRingFadesAfterTheCellDiesAndIsContinuousAcrossItsRemoval() {
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_200, 25, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        Snap last = life.get(life.size() - 1);
        assertTrue(last.cell() == null, "the cell is removed in the end");
        ConvectiveCell before = life.get(life.size() - 2).cell();
        double peak = 0, worstChange = 0, prev = 0;
        boolean prevDead = false;
        int deadSteps = 0;
        for (Snap s : life) {
            ConvectiveCell c = s.cell();
            double ring = c == null ? 0 : c.ringStrength;
            peak = Math.max(peak, ring);
            if (c != null) worstChange = Math.max(worstChange, Math.abs(ring - prev));
            boolean dead = c != null && c.age >= c.life;
            if (dead && prevDead && prev > 0) {
                deadSteps++;
                // After death the ring weakens with τ 7,200 ticks: a factor exp(−100/7,200) a step.
                assertEquals(StrictMath.exp(-100 / 7_200.0), ring / prev, 2e-3, "step " + s.step() + " after death");
            }
            prev = ring;
            prevDead = dead;
        }
        assertTrue(peak >= GustRing.STRENGTH_BASE, "the ring was a gust front: " + peak + " m/s");
        assertTrue(deadSteps > 50, "the ring outlives its cell: " + deadSteps + " steps of fade");
        assertTrue(before.ringStrength <= 0.05 * peak, "removed with " + before.ringStrength + " m/s of a " + peak
                + " m/s ring");
        assertTrue(before.ringStrength <= worstChange, "the drop at removal (" + before.ringStrength
                + ") is no larger than the ring's own largest step change (" + worstChange + ")");
        double cooling = GustRing.cooling(before, GustRing.centre(before).x(), GustRing.centre(before).z());
        assertTrue(cooling <= 0.25, "the cold pool behind it has faded too: " + cooling + " °C");
    }

    // ---- the supercell lobe ------------------------------------------------------------------------------------------

    @Test
    void theStampShapeIsContinuousAcrossTheSupercellUpgrade() {
        // A strong cell (CAPE 2,000) without shear rains as a thunderstorm; once it rains, a 14 m/s shear appears and it
        // becomes a SUPERCELL, whose age is rescaled with its life (× 2.5). The stamp's lobe phase must not jump.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 2_000, 25, 8, 3);
        w.add(ID, 0, 0);
        List<double[]> phases = new ArrayList<>(); // {step, subStep, phase, r}
        int upgradeStep = -1;
        boolean sheared = false;
        for (int k = 0; k < 400 && w.find(ID) != null; k++) {
            ConvectiveCell c = w.find(ID);
            if (!sheared && c.age > 0.2 * c.life) {
                Arrays.fill(w.env.steerX, 8 + 14);
                sheared = true;
            }
            ConvectiveCell.Kind before = c.kind;
            w.step();
            w.restore();
            for (PrecipStamp s : w.stamps) {
                if (s.cellId() == ID) phases.add(new double[] {k, s.subStep(), s.lobePhase(), s.r()});
            }
            ConvectiveCell after = w.find(ID);
            if (after != null && before != ConvectiveCell.Kind.SUPERCELL && after.kind == ConvectiveCell.Kind.SUPERCELL) {
                upgradeStep = k;
            }
        }
        assertTrue(upgradeStep >= 0, "the cell became a supercell");
        boolean rainedBefore = false, rainedAfter = false;
        double worst = 0, worstShape = 0;
        for (int i = 1; i < phases.size(); i++) {
            double[] a = phases.get(i - 1), b = phases.get(i);
            rainedBefore |= a[0] < upgradeStep;
            rainedAfter |= b[0] > upgradeStep;
            double d = b[2] - a[2];
            d -= 2 * Math.PI * Math.rint(d / (2 * Math.PI));
            worst = Math.max(worst, Math.abs(d));
            // The footprint itself: weights on a ring of points at 0.8 r, before and after.
            for (int j = 0; j < 72; j++) {
                double ang = j * Math.PI / 36;
                double x = 0.8 * a[3] * Math.cos(ang), z = 0.8 * a[3] * Math.sin(ang);
                worstShape = Math.max(worstShape,
                        Math.abs(CellShape.weight(x, z, a[3], a[2]) - CellShape.weight(x, z, a[3], b[2])));
            }
        }
        assertTrue(rainedBefore && rainedAfter, "stamps on both sides of the upgrade (step " + upgradeStep + ")");
        assertTrue(worst <= 0.05, "the lobe phase turns at most " + worst + " rad between sub-steps");
        assertTrue(worstShape <= 0.05, "the footprint changes by at most " + worstShape + " between sub-steps");
    }

    // ---- the taper before removal ------------------------------------------------------------------------------------

    @Test
    void aStarvingCellThatStillRainsTapersItsRainAndShapeBeforeRemoval() {
        // A dissipating cell holding all its water, in air with no CAPE (it starves and ages twice as fast). The old age
        // guard removed it at a = 2 while it still rained about 1% of its first rate, at its full radius.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 0, 25, 8, 3);
        ConvectiveCell c = AtmosCells.newCell(CellTestWorld.SEED, ID, 0, 0, 0, 25, 8, 3);
        c.life = AtmosCells.LIFE_MIN;
        c.age = Math.round(0.6 * c.life);
        c.r = c.rTarget = 1_200;
        c.water = c.peakWater = 4e9;
        w.state.cells.add(c);
        List<Snap> life = life(w, true);
        assertTrue(life.get(life.size() - 1).cell() == null, "removed in the end");
        double firstRain = 0, lastRain = 0;
        for (Snap s : life) {
            double v = 0;
            for (PrecipStamp p : s.stamps()) v += p.volume();
            if (v > 0 && firstRain == 0) firstRain = v;
            if (v > 0) lastRain = v;
        }
        ConvectiveCell before = life.get(life.size() - 2).cell();
        assertTrue(firstRain > 0, "it rained");
        assertTrue(lastRain <= 0.008 * firstRain, "its last rain is " + lastRain / firstRain + " of its first");
        assertEquals(0, before.water, 0.0, "it holds no water when it goes");
        assertTrue(before.r <= 2.0, "its cloud has shrunk to " + before.r + " blocks when it goes");
    }

    // ---- the merged cell's top ---------------------------------------------------------------------------------------

    @Test
    void aMergedCellTakesItsTopFromItsOwnSurface() {
        // Two strong cells 2,048 blocks apart (radius 2,000: they merge at once). The younger stands on a plateau at Y 600,
        // the older (the survivor) on a lowland at Y 70; the absorbed cell slides onto the lowland and must not keep its
        // plateau tower (carry D.1: tops 16 to 37 blocks over h̄ + 563.3).
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_800, 25, 0, 0);
        AtmosGrid g = w.topo.grid();
        int gxLow = 30, gxHigh = 32, gz = 32;
        for (int i = 0; i < g.count(); i++) w.env.surfaceY[i] = g.x(i) >= gxHigh ? 600 : 70;
        ConvectiveCell low = AtmosCells.newCell(CellTestWorld.SEED, 1, w.topo.blockX(gxLow), w.topo.blockZ(gz), 1_800, 25, 0, 0);
        ConvectiveCell high = AtmosCells.newCell(CellTestWorld.SEED, 2, w.topo.blockX(gxHigh), w.topo.blockZ(gz), 1_800, 25, 0,
                0);
        for (ConvectiveCell c : new ConvectiveCell[] {low, high}) {
            c.r = c.rTarget = 2_000;
            c.w = 25;
            c.age = Math.round(0.3 * c.life);
            c.stage = ConvectiveCell.Stage.MATURE;
        }
        low.birthStep = 0;
        high.birthStep = 1;
        w.state.cells.add(low);
        w.state.cells.add(high);
        w.state.sortById();
        w.step();
        ConvectiveCell merged = w.find(2);
        assertNotNull(merged);
        assertEquals(ConvectiveCell.Stage.MERGED, merged.stage, "the plateau cell was absorbed");
        // T29e2: the absorbed record glides down to the lowland over the step, so it still stands over the surface it has
        // reached: its top is bounded by the surface under its own position, not by the survivor's lowland.
        double ground = surfaceAt(w, merged.x, merged.z);
        assertTrue(merged.topY <= ground + 563.3 + 1e-9, "the absorbed top " + merged.topY + " is over h̄ + 563.3 = "
                + (ground + 563.3));
        assertTrue(merged.baseY >= ground && merged.elY <= ground + 563.3 + 1e-9, "base " + merged.baseY + ", el " + merged.elY);
    }

    /** The mean surface under a block position, bilinear as the cell's own column reads it ({@link AtmosCells.Ctx#stencil}). */
    private static double surfaceAt(CellTestWorld w, double x, double z) {
        AtmosCells.Ctx ctx = new AtmosCells.Ctx(w.state, w.env, CellTestWorld.SEED, w.step, AtmosState.STEP_TICKS, w.params,
                w.budget, new ArrayList<>(), new AtmosCells.Report());
        return ctx.stencil(x, z).of(w.env.surfaceY);
    }

    /** Two mature cells with full gust rings 2,048 blocks apart, not yet stepped: they merge in the first sub-step. */
    private static CellTestWorld mergeWorld() {
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_800, 25, 0, 0);
        ConvectiveCell first = AtmosCells.newCell(CellTestWorld.SEED, 1, w.topo.blockX(30), w.topo.blockZ(32), 1_800, 25, 0, 0);
        ConvectiveCell second = AtmosCells.newCell(CellTestWorld.SEED, 2, w.topo.blockX(32), w.topo.blockZ(32), 1_800, 25, 0,
                0);
        for (ConvectiveCell c : new ConvectiveCell[] {first, second}) {
            c.r = c.rTarget = 2_000;
            c.w = 25;
            c.age = Math.round(0.4 * c.life);
            c.stage = ConvectiveCell.Stage.MATURE;
            c.cpool = 6;
            c.ro = 3_000;
            c.ringStrength = GustRing.strength(1);
        }
        first.birthStep = 0;
        second.birthStep = 1;
        w.state.cells.add(first);
        w.state.cells.add(second);
        w.state.sortById();
        return w;
    }

    @Test
    void anAbsorbedCellsGustRingFadesInsteadOfVanishingWithTheMerge() {
        // Two mature cells with full gust rings (cold pool 6 °C, ring 3,000 blocks out) 2,048 blocks apart: they merge in
        // the first sub-step. Before the fix the absorbed cell, and its 22 m/s ring, went at the start of the next step.
        CellTestWorld w = mergeWorld();
        w.step();
        w.restore();
        ConvectiveCell merged = w.find(2);
        assertNotNull(merged);
        assertEquals(ConvectiveCell.Stage.MERGED, merged.stage, "the younger cell was absorbed");
        assertTrue(merged.ringStrength >= GustRing.STRENGTH_BASE, "its ring is a gust front: " + merged.ringStrength + " m/s");

        double factor = StrictMath.exp(-100 / 7_200.0);
        double prev = merged.ringStrength;
        int fadeSteps = 0;
        for (int k = 0; k < MAX_STEPS; k++) {
            w.step();
            w.restore();
            ConvectiveCell c = w.find(2);
            if (c == null) break;
            // T29e3: the absorbed cell glides to its survivor (2,048 blocks at 1 block per tick, about 21 steps) and is a dry
            // remnant once it arrives; its ring fades with the same τ 7,200 ticks while it glides, as it does as a remnant.
            assertTrue(c.stage == ConvectiveCell.Stage.MERGED || AtmosCells.isRemnant(c),
                    "step " + k + ": the absorbed cell is gliding or a dry remnant");
            assertEquals(factor, c.ringStrength / prev, 2e-3, "step " + k + ": its ring weakens with τ 7,200 ticks");
            prev = c.ringStrength;
            fadeSteps++;
        }
        assertTrue(w.find(2) == null, "the absorbed cell is removed in the end");
        assertTrue(fadeSteps > 50, "its ring outlives the merge: " + fadeSteps + " steps of fade");
        assertTrue(prev * factor <= AtmosCells.RING_GONE + 1e-3, "it goes with a ring of " + prev * factor + " m/s");
    }

    /** The sampler skips a record whose frame radius code is 0, so a cell with a ring must keep a code of at least 1. */
    private static void assertRingCellStaysInTheFrame(ConvectiveCell c, String where) {
        if (c == null || c.ringStrength <= AtmosCells.RING_GONE) return;
        int r = FrameQuantizer.cellRecord(c, 0, new FrameQuantizer.Tally()).r();
        assertTrue(r >= 1, where + ": the ring (" + c.ringStrength + " m/s) is still a gust front but the frame radius is "
                + r);
    }

    @Test
    void anAbsorbedCellStaysInTheFrameForAsLongAsItsRingIsAGustFront() {
        CellTestWorld w = mergeWorld();
        for (int k = 0; k < MAX_STEPS; k++) {
            w.step();
            w.restore();
            ConvectiveCell c = w.find(2);
            if (c == null) break;
            assertRingCellStaysInTheFrame(c, "merge scenario step " + k);
        }
        assertTrue(w.find(2) == null, "the absorbed cell is removed in the end");
    }

    @Test
    void aDeadCellStaysInTheFrameForAsLongAsItsRingIsAGustFront() {
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_200, 25, 8, 3);
        w.add(ID, 0, 0);
        for (Snap s : life(w, true)) assertRingCellStaysInTheFrame(s.cell(), "CAPE 1,200 life step " + s.step());
    }

    @Test
    void theSamplerSeesTheRemnantsRingFadeSmoothlyUntilTheRecordGoes() {
        // The same life as above, through the frame and the sampler: one fixed point inside the ring, sampled every tick
        // from the first remnant step to the step after its removal. Wind and temperature change by no more than the
        // criterion 9 smoothness bounds (0.1 m/s and 0.0025 degC per tick) anywhere, the removal tick included.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 25, -5, 0.8, 1_200, 25, 8, 3);
        w.add(ID, 0, 0);
        List<Snap> life = life(w, true);
        int first = -1;
        for (int k = 0; k < life.size() && first < 0; k++) {
            ConvectiveCell c = life.get(k).cell();
            if (c != null && AtmosCells.isRemnant(c) && c.ringStrength > AtmosCells.RING_GONE) first = k;
        }
        assertTrue(first >= 0, "the cell becomes a remnant with a ring");
        ConvectiveCell start = life.get(first).cell();
        AtmosMath.Vec2 centre = GustRing.centre(start);
        double px = centre.x() + 0.5 * start.ro, pz = centre.z();
        List<WeatherFrame> frames = new ArrayList<>();
        for (int k = first; k < life.size(); k++) {
            SamplerTestFrames.Grid g = new SamplerTestFrames.Grid(12, 1_024);
            if (life.get(k).cell() != null) g.cell(life.get(k).cell(), 0);
            frames.add(g.frame(k, 77));
        }
        frames.add(new SamplerTestFrames.Grid(12, 1_024).frame(life.size(), 77));
        WeatherSample prev = null;
        double worstWind = 0, worstTemp = 0, firstWind = -1, lastWind = 0;
        for (int i = 0; i + 1 < frames.size(); i++) {
            for (int t = 0; t < AtmosState.STEP_TICKS; t++) {
                WeatherSample s = WeatherSampler.sample(frames.get(i), frames.get(i + 1), px, 70, pz, Double.NaN,
                        (first + i) * (double) AtmosState.STEP_TICKS + t, new WeatherSample());
                double wind = Math.hypot(s.windX, s.windZ);
                if (prev != null) {
                    worstWind = Math.max(worstWind, Math.hypot(s.windX - prev.windX, s.windZ - prev.windZ));
                    worstTemp = Math.max(worstTemp, Math.abs(s.airC - prev.airC));
                }
                if (firstWind < 0) firstWind = wind;
                lastWind = wind;
                prev = s;
            }
        }
        System.out.printf("remnant ring through the sampler: first %.3f m/s, last %.3f m/s, worst tick wind %.5f, temp %.6f%n",
                firstWind, lastWind, worstWind, worstTemp);
        assertTrue(worstWind <= 0.1, "wind per tick " + worstWind + " m/s");
        assertTrue(worstTemp <= 0.0025, "temperature per tick " + worstTemp + " degC");
    }

    @Test
    void aHeldThundersnowRemnantNeitherFlashesNorHails() {
        // A /weather thundersnow cell (SNOW_SQUALL, held at 12 m/s for longer than it lives) in cold air: once it has
        // rained out, the hold no longer reaches it, so a shrinking, rainless remnant gives no lightning and no hail.
        CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 0, -16, 0.85, 600, -5, 8, 3);
        ConvectiveCell c = w.add(ID, 0, 0);
        c.kind = ConvectiveCell.Kind.SNOW_SQUALL;
        c.w = Perturbations.THUNDERSNOW_W;
        w.env.holds.put(ID, new AtmosCells.Hold(Perturbations.THUNDERSNOW_W, 0, 0, 0));
        List<Snap> life = life(w, true);
        assertTrue(life.get(life.size() - 1).cell() == null, "removed in the end");
        int remnantSteps = 0;
        double liveFlash = 0;
        for (Snap s : life) {
            ConvectiveCell x = s.cell();
            if (x == null) continue;
            if (!AtmosCells.isRemnant(x)) {
                liveFlash = Math.max(liveFlash, x.flashPerMin);
                continue;
            }
            remnantSteps++;
            assertEquals(0.0, x.flashPerMin, 0.0, "step " + s.step() + ": a remnant does not flash");
            assertEquals(0.0, x.hailMm, 0.0, "step " + s.step() + ": a remnant publishes no hail");
        }
        assertTrue(liveFlash > 0, "the held squall flashed while it lived (" + liveFlash + " per minute)");
        assertTrue(remnantSteps > 10, "it lived on as a remnant for " + remnantSteps + " steps");
    }

    // ---- the sea surface ---------------------------------------------------------------------------------------------

    @Test
    void theSeaSurfaceClimatologyNeverAsksForASeaColderThanFreezing() {
        // A polar winter: Tday −25.5 °C. The design's Tday + 1.5 gave −24 °C.
        assertEquals(-1.8, AtmosClimatology.sstClim(-25.5), 1e-12);
        for (double t = -60; t <= 40; t += 0.5) {
            assertTrue(AtmosClimatology.sstClim(t) >= -1.8 - 1e-12, "SSTclim at Tday " + t);
        }
    }

    /** An open-water column in dry polar air, with the sea at {@code sst} and its climatology at the floor. */
    private static AtmosColumn.Column polarSea(double sst, double wind) {
        AtmosColumn.Column col = new AtmosColumn.Column();
        col.ts = -20;
        col.ta = -36;
        col.q = 0.1 * AtmosMath.qs(-20);
        col.sst = sst;
        col.land = 0;
        col.water = 1;
        col.hMeanY = 63;
        col.tDay = -20;
        col.tclimS = -20;
        col.taClim = -36;
        col.qClim = col.q;
        col.sstClim = AtmosClimatology.sstClim(-20);
        col.air = 0.5;
        col.wind = wind;
        return col;
    }

    @Test
    void seaIceTurnsTheOceanEvaporationOff() {
        // The state stores SST as a float: a sea held at the floor reads back as (float) −1.8.
        AtmosColumn.Column ice = polarSea((float) -1.8, 5);
        AtmosColumn.sources(ice, 100, true);
        assertEquals(0.0, ice.oceanEvaporation, 0.0, "no evaporation through sea ice");
        AtmosColumn.Column open = polarSea(-1.0, 5);
        AtmosColumn.sources(open, 100, true);
        assertTrue(open.oceanEvaporation > 0, "open water just above freezing still evaporates");
    }

    @Test
    void windMixingNeverCoolsTheSeaBelowFreezing() {
        AtmosColumn.Column col = polarSea(-1.75, 40);
        for (int k = 0; k < 2_000; k++) {
            AtmosColumn.sources(col, 100, k % 240 < 120);
            assertTrue(col.sst >= -1.8, "step " + k + ": SST " + col.sst);
        }
        assertEquals(-1.8, col.sst, 1e-9, "a storm-mixed polar sea sits at freezing");
    }
}
