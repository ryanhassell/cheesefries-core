package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverRoutedReachesTests {
    @Test
    void boundedSourcesEitherRejectHonestlyOrExposeExactMonotoneGeometry() {
        var model = FloodTestPlanet.SMALL;
        var source = CaveRiverRoutedReaches.of(model);
        var reaches = source.inTiles(0, 4, 4, 11, 11);

        assertTrue(!reaches.isEmpty() || !source.diagnostics().isEmpty());
        for (var evidence : reaches) {
            assertTrue(evidence.headCell() >= 0);
            assertEquals(evidence.layers().size() + 1, evidence.control().throatArea().size());
            for (int i = 1; i < evidence.control().throatArea().size(); i++) {
                assertTrue(evidence.control().throatArea().get(i) >= evidence.control().throatArea().get(i - 1));
            }
            assertEquals(evidence.layers().stream().mapToInt(List::size).sum(), evidence.routing().capacity());
            assertTrue(evidence.routing().upstreamArc() > evidence.routing().downstreamArc());
        }
    }

    @Test
    void knownHeadStepRetainsExactSupportedStorageAndReceiverRating() {
        checkHeadStep(FloodTestPlanet.SMALL, 194770837548436795L, 18, 52820,
                List.of(177, 194, 176), List.of(2, 10, 20, 29), 547);
    }

    @Test
    void preShelfHeadStepRetainsExactSupportedStorageAndReceiverRating() {
        checkHeadStep(FloodTestPlanet.PreShelf.SMALL, 4893142150237550943L, 32, 53336,
                List.of(148, 146, 135), List.of(2, 9, 16, 22), 429);
    }

    private static void checkHeadStep(PlanetModel model, long river, int vertex, int head,
                                      List<Integer> volumes, List<Integer> throat, int capacity) {
        var rivers = model.caveRivers();
        var evidence = CaveRiverRoutedReaches.of(model).inspect(0, 0, 8, 7, 15, river, vertex);

        assertNotNull(evidence);
        assertEquals(volumes, evidence.layers().stream().map(List::size).toList());
        assertEquals(throat, evidence.control().throatArea());
        assertEquals(capacity, evidence.routing().capacity());
        assertEquals(head, evidence.headCell());
        assertEquals(0, evidence.routing().lagTicks());
        assertEquals(evidence.layers().size() + 1, evidence.outlets().size());

        int cumulative = 0;
        for (int i = 0; i < evidence.outlets().size(); i++) {
            cumulative += evidence.outlets().get(i).size();
            assertEquals(evidence.control().throatArea().get(i), cumulative);
            for (var outlet : evidence.outlets().get(i)) {
                var path = outlet.receiverPath();
                assertFalse(path.isEmpty());
                var first = path.getFirst();
                assertEquals(outlet.upstream().x() + outlet.dx(), first.x());
                assertEquals(outlet.upstream().z() + outlet.dz(), first.z());
                for (int j = 1; j < path.size(); j++) {
                    var a = path.get(j - 1);
                    var b = path.get(j);
                    assertTrue(b.y() <= a.y());
                    assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()));
                }
                var end = path.getLast();
                var endCode = rivers.column(end.x(), end.z()).at(end.y());
                assertTrue(endCode == CaveRivers.Block.WATER || endCode == CaveRivers.Block.FALLING);
            }
        }

        Set<String> prior = Set.of();
        for (var layer : evidence.layers()) {
            var current = new HashSet<String>();
            for (var cell : layer) {
                var column = rivers.column(cell.x(), cell.z());
                assertEquals(CaveRivers.Block.AIR, column.at(cell.y()));
                assertTrue(solid(column.at(cell.y() - 1)) || prior.contains(key(cell.x(), cell.y() - 1, cell.z())));
                current.add(key(cell.x(), cell.y(), cell.z()));
            }
            prior = current;
        }

        var result = CaveRiverFloodRouting.advance(
            evidence.routing(),
            new CaveRiverFloodRouting.State(0),
            0,
            evidence.routing().lagTicks() + 12000,
            0,
            10000,
            2
        );
        assertEquals(0, result.balanceError(), 1e-8);
        assertTrue(result.storage() >= 0 && result.storage() <= evidence.routing().capacity());
    }

    @Test
    void runtimeLookupReadsOnlyGeometryPreparedByTheGenerationPath() {
        checkPreparation(FloodTestPlanet.SMALL, -2816, 5040, 194770837548436795L, 18);
    }

    @Test
    void preShelfRuntimeLookupAlsoRequiresPreparation() {
        checkPreparation(FloodTestPlanet.PreShelf.SMALL, -2528, 5104, 4893142150237550943L, 32);
    }

    private static void checkPreparation(PlanetModel model, int minX, int minZ, long river, int vertex) {
        var source = CaveRiverRoutedReaches.of(model);

        assertFalse(source.prepared(minX, minZ));
        assertTrue(source.cachedNearChunk(minX, minZ).isEmpty());
        var prepared = source.prepareChunk(minX, minZ);
        assertTrue(source.prepared(minX, minZ));
        assertTrue(prepared.stream().anyMatch(e -> e.riverId() == river && e.upperVertex() == vertex));
        assertEquals(prepared, source.cachedNearChunk(minX, minZ));
    }

    private static boolean solid(CaveRivers.Block block) {
        return block == CaveRivers.Block.WALL
            || block == CaveRivers.Block.SEAL
            || block == CaveRivers.Block.GRAVEL
            || block == CaveRivers.Block.CLAY
            || block == CaveRivers.Block.RIM
            || block == CaveRivers.Block.WATER
            || block == CaveRivers.Block.FALLING;
    }

    private static String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }
}
