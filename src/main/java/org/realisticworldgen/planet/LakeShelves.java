package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;

/** Deposit sediment in exceptionally broad inland lakes before the final drainage pass.
 * Only the coarse terrain changes. The finished banks, channels and maps all read that same field. */
final class LakeShelves {
    private LakeShelves() {}

    static void shape(PlanetGrid grid, float[] height, float[] moisture, float[] temperature) {
        int sea = grid.config.seaLevel();
        var routes = new Drainage(grid, height, moisture, sea, true);
        var graph = new LakeGraph(grid, height, routes, sea);
        // One resolved hollow on a large preset can already span several hundred metres.
        // Require a broad basin in both cells and blocks, well above the sea.
        int minimum = Math.max(80, (int)Math.ceil(320_000 / Math.pow(grid.config.cellWidth(), 2)));
        if (graph.lakes().stream().noneMatch(l -> l.area() > minimum && l.level() >= sea + 8)) return;
        ClosedBasins.close(grid, routes, graph, height, moisture, temperature, sea);
        int[][] basins = new int[graph.lakes().size()][];
        int[] count = new int[basins.length];
        for (int i = 0; i < grid.count; i++) {
            int id = graph.lake(i);
            if (id < 0 || routes.closed(i)) continue;
            var lake = graph.lakes().get(id);
            if (lake.area() <= minimum || lake.level() < sea + 8 || height[i] >= lake.level()) continue;
            if (basins[id] == null) basins[id] = new int[lake.area()];
            basins[id][count[id]++] = i;
        }
        // Keep the original floor as a lower bound, even at fractional shallows by the outlet.
        int[] mark = new int[grid.count];
        float[] shelf = height.clone();
        for (int id = 0; id < basins.length; id++) {
            if (basins[id] == null) continue;
            float level = graph.lakes().get(id).level();
            int[] cells = basins[id];
            // Ease into the change. At four times the limit the deepest 30% remain open water.
            double strength = Noise.smooth(Math.min(1, (cells.length - minimum) / (3.0 * minimum)));
            if (strength * cells.length < 1) continue;
            fill(grid, shelf, routes, level, cells, mark, strength);
            for (int i : cells) height[i] = Math.max(height[i], shelf[i]);
        }
    }

    private static void fill(PlanetGrid grid, float[] height, Drainage routes, float level,
                             int[] cells, int[] mark, double strength) {
        int[] order = new int[cells.length];
        shoreDistance(grid, cells, mark, order);
        reshape(grid, height, level, cells, mark, strength);
        spillways(grid, height, routes, level, cells, mark, order);
    }

    // The distance from the old shore breaks depth ties on basins clipped at minimum terrain Y.
    // Zero always means outside this basin, including when we reuse the array for spillways.
    private static void shoreDistance(PlanetGrid grid, int[] cells, int[] mark, int[] order) {
        int n = 0;
        for (int i : cells) mark[i] = -1;
        for (int i : cells) {
            for (int dz = -1; dz <= 1 && mark[i] < 0; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (mark[grid.neighbor(i, dx, dz)] != 0) continue;
                mark[i] = 1;
                order[n++] = i;
                break;
            }
        }
        for (int k = 0; k < n; k++) {
            int i = order[k];
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int j = grid.neighbor(i, dx, dz);
                if (mark[j] != -1) continue;
                mark[j] = mark[i] + 1;
                order[n++] = j;
            }
        }
    }

    private static void reshape(PlanetGrid grid, float[] height, float level, int[] cells,
                                int[] mark, double strength) {
        float[] depths = new float[cells.length];
        for (int k = 0; k < cells.length; k++) depths[k] = level - height[cells[k]] + mark[cells[k]];
        Arrays.sort(depths);
        double threshold = depths[(int)(.70 * strength * cells.length)];
        double rise = Math.min(12, grid.config.cellWidth() * .15);
        double low = depths[0], high = depths[depths.length - 1];
        // Follow the old contours above water. Preserve deep receiving pools so a downstream
        // river grade below the nominal spill level cannot dry the entire lake.
        for (int i : cells) {
            double depth = level - height[i] + mark[i];
            double offset = depth < threshold ? rise * (threshold - depth) / (threshold - low)
                    : -Math.max(.5, high * (depth - threshold) / Math.max(1, high - threshold));
            height[i] = Math.max(height[i], (float)(level + offset));
            mark[i] = -1;
        }

        // Limit steep banks inward from the high ground. Extracted cells have reached their
        // highest possible bound, so each one visits its neighbours only once.
        float step = (float)(grid.config.cellWidth() * .45);
        var edge = new PriorityQueue<Grade>(Comparator.comparingDouble(Grade::height).reversed());
        for (int i : cells) edge.add(new Grade(i, height[i]));
        while (!edge.isEmpty()) {
            Grade top = edge.remove();
            if (top.height < height[top.cell]) continue;
            float bound = top.height - step;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int j = grid.neighbor(top.cell, dx, dz);
                if (mark[j] == -1 && height[j] < bound) {
                    height[j] = bound;
                    edge.add(new Grade(j, bound));
                }
            }
        }
    }

    private record Grade(int cell, float height) {}

    // Grow a tree from each original spillway through the lowest saddles. A reverse walk
    // then cuts only the passes needed to drain the new banks and link the remaining pools.
    private static void spillways(PlanetGrid grid, float[] height, Drainage routes, float level,
                                  int[] cells, int[] mark, int[] order) {
        var queue = new PriorityQueue<Integer>(Comparator.<Integer>comparingDouble(i -> height[i])
                .thenComparingInt(i -> i));
        for (int i : cells) {
            if (mark[routes.downstream(i)] == 0) {
                mark[i] = i + 1; // Parent cell plus one, root points to itself.
                height[i] = Math.min(height[i], level - .5f);
            }
            // Leave a downhill path from every stream that used to enter the lake.
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int j = grid.neighbor(i, dx, dz);
                if (mark[j] == 0 && routes.downstream(j) == i)
                    height[i] = Math.min(height[i], Math.max(level - .5f, routes.spill(j) - .2f));
            }
            if (mark[i] > 0) queue.add(i);
        }
        int n = 0;
        while (!queue.isEmpty()) {
            int i = queue.remove();
            order[n++] = i;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int j = grid.neighbor(i, dx, dz);
                if (mark[j] != -1) continue;
                mark[j] = i + 1;
                queue.add(j);
            }
        }
        while (n > 0) {
            int i = order[--n], parent = mark[i] - 1;
            if (parent != i) height[parent] = Math.min(height[parent], Math.max(level - .5f, height[i] - .2f));
            mark[i] = 0;
        }
    }
}
