package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverPlanform;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.RiverTypeLaw;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RiverStationCoordinatesTests {
    private static final class Fixture {
        static final PlanetModel MODEL = new PlanetModel(847, new PlanetConfig(
                8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
        static final RiverPlanform PLAN = RiverPlanform.build(MODEL);
    }

    private record Station(int stem, double x, double z) {}

    private static Station station(int stem, int cell, int node) {
        var m = Fixture.MODEL;
        var p = m.rivers.point(cell, node / 16.0);
        var block = m.grid.block(m.grid.face(cell), p.x(), p.z());
        return new Station(stem, block[0], block[1]);
    }

    @Test
    void geothermalInputsMatchTheActualFieldCentersInWorldBlocks() {
        var m = Fixture.MODEL;
        var basins = m.geyserBasins().fields();
        var sulfur = m.sulfurFlats().fields();
        int[] hits = {0};
        RiverTypeStations.walk(m, Fixture.PLAN, (stem, cells, arc, inputs) -> {
            for (int i = 0; i < inputs.length; i++) {
                // The shared station at a reach boundary belongs to the upstream reach.
                int reach = i == 0 ? 0 : (i - 1) / 16;
                var at = station(stem, cells[reach], i - 16 * reach);
                int face = m.grid.face(cells[reach]);
                boolean near = false;
                for (var f : basins) {
                    if (face == f.face() && Math.hypot(at.x - f.x(), at.z - f.z()) <= f.radius() + 96) near = true;
                }
                double heat = 0;
                for (var f : sulfur) {
                    if (face == f.face() && Math.hypot(at.x - f.x(), at.z - f.z()) <= f.radius()) {
                        heat = Math.max(heat, f.heat());
                    }
                }
                if (near) hits[0]++;
                assertEquals(near, inputs[i].geyserBasin(), at::toString);
                assertEquals(heat, inputs[i].heat(), at::toString);
            }
        });
        assertTrue(hits[0] > 0, "fixture must include a real basin encounter");
    }

    @Test
    void bothStationWalksReadTheStoredTreadForEachReach() {
        var m = Fixture.MODEL;
        var floors = m.valleyFloors;
        assertNotNull(floors);
        for (boolean full : new boolean[]{true, false}) {
            int[] present = {0}, absent = {0}, threshold = {0};
            RiverTypeStations.StemSink check = (stem, cells, arc, inputs) -> {
                for (int i = 0; i < inputs.length; i++) {
                    int reach = i == 0 ? 0 : (i - 1) / 16;
                    int slot = floors.slotOf(cells[reach]);
                    boolean tier = slot >= 0 && floors.tread(slot) > 0;
                    assertEquals(tier, inputs[i].hasTread());
                    if (tier) present[0]++;
                    else absent[0]++;
                    // Hold all other real inputs fixed and probe the independent score gate.
                    var edge = inputs[i].toBuilder().terrace(.4).build();
                    if (RiverTypeLaw.type(edge) == RiverType.TERRACED) {
                        assertTrue(tier);
                        assertNotEquals(RiverType.TERRACED, RiverTypeLaw.type(edge.toBuilder()
                                .terrace(Math.nextDown(.4)).build()));
                        threshold[0]++;
                    }
                }
            };
            if (full) RiverTypeStations.walk(m, Fixture.PLAN, check);
            else RiverTypeStations.walkWithoutHeat(m, Fixture.PLAN, check);
            assertTrue(present[0] > 0 && absent[0] > 0 && threshold[0] > 0);
        }
    }

    @Test
    void drownedMouthsKeepTheirChannelWithoutClaimingADeltaPlain() {
        var m = Fixture.MODEL;
        Set<Integer> drowned = new HashSet<>(), plains = new HashSet<>();
        for (var delta : m.deltas.deltas()) {
            if (delta.inland()) continue;
            (delta.starved() ? drowned : plains).add(delta.mouth());
        }
        int[] plainStations = {0}, drownedStations = {0}, estuaries = {0};
        RiverTypeStations.walk(m, Fixture.PLAN, (stem, cells, arc, inputs) -> {
            for (int i = 0; i < inputs.length; i++) {
                var in = inputs[i];
                if (!in.mouth()) continue;
                int cell = cells[i == 0 ? 0 : (i - 1) / 16];
                if (drowned.contains(cell)) {
                    assertFalse(in.delta());
                    assertNotEquals(RiverType.DELTA, RiverTypeLaw.type(in));
                    if (RiverTypeLaw.type(in) == RiverType.ESTUARY) {
                        assertTrue(in.slope() < .0005 && in.phi() < .3);
                        estuaries[0]++;
                    }
                    drownedStations[0]++;
                } else if (plains.contains(cell)) {
                    assertTrue(in.delta());
                    plainStations[0]++;
                }
            }
        });
        assertTrue(drownedStations[0] > 0 && plainStations[0] > 0);
        assertTrue(estuaries[0] > 0 && estuaries[0] < drownedStations[0]);
    }

    @Test
    void lakeCountsForgetLakesOutsideTheMovingStationWindow() {
        var m = Fixture.MODEL;
        var plan = Fixture.PLAN;
        int[] counts = new int[2];
        RiverTypeStations.walkWithoutHeat(m, plan, (stem, cells, arc, inputs) -> {
            int previous = 0;
            for (int i = 0; i < arc.length; i++) {
                Set<Integer> expected = new HashSet<>();
                for (int cell : cells) {
                    int lake = m.lakes.lake(cell);
                    if (lake < 0) continue;
                    double center = plan.stationOf(cell) + .5 * plan.reachLength(cell);
                    if (Math.abs(arc[i] - center) <= 1500) expected.add(lake);
                }
                assertEquals(expected.size(), inputs[i].lakes3km());
                if (!expected.isEmpty()) counts[0]++;
                if (previous > expected.size()) counts[1]++;
                previous = expected.size();
            }
        });
        assertTrue(counts[0] > 0 && counts[1] > 0, "fixture must include a lake leaving the window");
    }

    @Test
    void eachCensusPickIsAWorldPositionOnItsOwnStem() {
        Set<Station> stations = new HashSet<>();
        for (int stem = 0; stem < Fixture.PLAN.stemCount(); stem++) {
            int[] cells = Fixture.PLAN.reachCells(stem);
            for (int j = 0; j < cells.length; j++) {
                for (int node = j == 0 ? 0 : 1; node <= 16; node++) stations.add(station(stem, cells[j], node));
            }
        }
        var census = RiverTypeStations.run(Fixture.MODEL, "fixture").census();
        int seen = 0;
        for (var type : RiverType.values()) {
            for (var pick : census.picksOf(type)) {
                assertTrue(stations.contains(new Station(pick.stem(), pick.x(), pick.z())), pick::toString);
                seen++;
            }
        }
        assertTrue(seen > 0);
    }
}
