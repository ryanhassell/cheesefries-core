package org.realisticworldgen.surf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RapidExposureTests {
    enum Scene { RAPID, FROZEN, HALF_FROZEN, LAKE, LAKE_EDGE, ICE_EDGE }

    // Columns like LevelSurfSampler. Ice replaces the top water block, leaving water under a roof.
    private static SurfField build(Scene scene, int sign) {
        return SurfField.build(new SurfSampler() {
            boolean ice(int x, int z) {
                return scene == Scene.FROZEN || scene == Scene.HALF_FROZEN && z >= 0
                        || scene == Scene.ICE_EDGE && sign * x >= 0;
            }
            boolean missing(int x) { return scene == Scene.LAKE_EDGE && sign * x >= 0; }
            public int waterTop(int x, int z) {
                if (missing(x) || Math.abs(z) > 10) return NONE;
                if (Math.abs(z) % 6 == 3 && Math.abs(x) % 11 == 4) return NONE;
                int drop = switch (scene) {
                    case RAPID, FROZEN, HALF_FROZEN -> Math.clamp(Math.floorDiv(sign * x + 15, 5), 0, 6);
                    default -> 0;
                };
                return 70 - drop - (ice(x, z) ? 1 : 0);
            }
            public int floorTop(int x, int z) {
                int top = waterTop(x, z);
                return missing(x) ? NONE : top == NONE ? 71 : top - 2 + (ice(x, z) ? 1 : 0);
            }
            public int flags(int x, int z) {
                return missing(x) ? UNLOADED : ROCKY | (ice(x, z) && waterTop(x, z) != NONE ? COVERED : 0);
            }
        }, -48, -48, 96, 63, 1, 0, 0);
    }

    @Test void noSprayFromWaterUnderIceOrLakeBesideMissingOrFrozenColumns() {
        for (int sign : new int[]{1, -1}) {
            for (var scene : new Scene[]{Scene.FROZEN, Scene.LAKE, Scene.LAKE_EDGE, Scene.ICE_EDGE}) {
                var field = build(scene, sign);
                assertTrue(RapidSprayModel.plan(field).isEmpty(), scene.name());
            }
        }
    }

    @Test void mixedIceDoesNotReassignBlockedSlotsToOpenWater() {
        var field = build(Scene.HALF_FROZEN, 1);
        var plan = RapidSprayModel.plan(field);
        assertFalse(plan.isEmpty());
        assertNotNull(plan.blocked());
        for (int k = 0; k < plan.emitters().size(); k++) {
            if (plan.emitters().get(k).z() >= 0) assertTrue(plan.blocked()[k]);
        }
        var raw = new RapidSprayModel.Plan(plan.emitters(), plan.gain());
        var before = draws(raw);
        var after = draws(plan);
        assertFalse(after.isEmpty());
        assertTrue(after.size() < before.size());
        int cursor = 0;
        for (var drop : after) {
            while (cursor < before.size() && !drop.equals(before.get(cursor))) cursor++;
            assertTrue(cursor++ < before.size(), "masked output must be an ordered subset");
        }
        assertEquals(0, new RapidSprayModel().want(plan, .5, 71, .5, false,
                RapidSprayModel.Live.FIELD, (x,y,z) -> z > 1, 0));
    }

    private record Drop(int tick, RapidSprayModel.Kind kind, double x, double y, double z,
                        double dx, double dy, double dz) {}

    private static ArrayList<Drop> draws(RapidSprayModel.Plan plan) {
        var model = new RapidSprayModel();
        var result = new ArrayList<Drop>();
        var rng = new Random(612);
        for (int t = 0; t < 20; t++) {
            int tick = t, start = result.size();
            var want = model.want(plan, .5, 71, .5, false, RapidSprayModel.Live.FIELD,
                    (x,y,z) -> true, tick);
            int spawned = model.emit(Math.min(want, 40), rng::nextDouble, (kind,x,y,z,dx,dy,dz) ->
                    result.add(new Drop(tick, kind, x, y, z, dx, dy, dz)));
            assertEquals(result.size() - start, spawned);
        }
        return result;
    }

    @Test void diagonalLipCannotJitterIntoIceAndUsesVanillaDirectionalSplash() {
        for (int sign : new int[]{1, -1}) {
            var f = SurfField.build(new SurfSampler() {
                public int waterTop(int x, int z) {
                    if (Math.abs(z + .5) > 10) return NONE;
                    return 70 - (sign * (x + .5) > 0 ? 1 : 0) - (z >= 0 ? 1 : 0);
                }
                public int floorTop(int x, int z) {
                    return waterTop(x,z) == NONE ? 71 : waterTop(x,z) - 2 + (z >= 0 ? 1 : 0);
                }
                public int flags(int x, int z) {
                    return ROCKY | (z >= 0 && waterTop(x,z) != NONE ? COVERED : 0);
                }
            }, -48, -48, 96, 63, 1, 0, 0);
            var plan = RapidSprayModel.plan(f);
            var model = new RapidSprayModel();
            int tested = 0;
            for (int k = 0; k < plan.emitters().size(); k++) {
                var e = plan.emitters().get(k);
                if (e.type() != RapidEmitters.Type.LIP || plan.blocked() != null && plan.blocked()[k]) continue;
                for (double edge : new double[]{0, Math.nextDown(1.0)}) {
                    model.draw(e, 1, () -> edge, (kind,x,y,z,dx,dy,dz) -> {
                        assertEquals(RapidSprayModel.Kind.SPLASH, kind);
                        assertTrue(z < 0 && z >= -10);
                        assertTrue(dx * sign > 0);
                        assertEquals(0, dy);
                        assertEquals(70 + SurfField.WATER_TOP + .05, y);
                    }, 2);
                    tested++;
                }
            }
            assertTrue(tested > 0);
        }
    }

    @Test void realDropsInEitherDirectionKeepAllThreeRecipesWaterHeightAndBudget() {
        for (int sign : new int[]{1, -1}) {
            var f = build(Scene.RAPID, sign);
            var plan = RapidSprayModel.plan(f);
            // Four LIP draws are aimed straight at islands. Keep the ROCK draws on the wet side.
            int blocked = 0;
            for (int i = 0; i < plan.emitters().size(); i++) {
                var e = plan.emitters().get(i);
                boolean facesIsland = e.type() == RapidEmitters.Type.LIP
                        && !f.water(f.index(e.x() + sign, e.z()));
                assertEquals(facesIsland, plan.blocked() != null && plan.blocked()[i]);
                if (facesIsland) blocked++;
            }
            assertEquals(4, blocked);
            assertEquals(RapidEmitters.of(f), plan.emitters());
            assertEquals(3, plan.emitters().stream().map(RapidEmitters.Emitter::type).distinct().count());
            for (var e : plan.emitters()) {
                assertTrue(e.flowX() * sign > 0);
                assertEquals(f.surface[f.index(e.x(), e.z())], e.py());
            }
            var model = new RapidSprayModel();
            var random = new Random(612);
            int[] counts = new int[2];
            for (int tick = 0; tick < 20; tick++) {
                double want = model.want(plan, .5, 71, .5, false, RapidSprayModel.Live.FIELD,
                        (x,y,z) -> true, tick);
                assertTrue(want > 0);
                int spent = model.emit(Math.min(want, 40), random::nextDouble,
                        (kind,x,y,z,dx,dy,dz) -> counts[kind.ordinal()]++);
                assertTrue(spent <= RapidSprayModel.CAP);
            }
            assertTrue(counts[0] > 0 && counts[1] > 0);
            assertEquals(0, model.want(plan, .5, 71, .5, true, RapidSprayModel.Live.FIELD,
                    (x,y,z) -> true, 20));
        }
    }
}
