package org.realisticworldgen.planet;

/**
 * The column walk of the storm damage (SEVERE-VORTICES-V2 4.1), pure over a block facade: from the top of a column down at
 * most {@link #MAX_DEPTH} blocks it collects the tearable leaves and finds the grass block a tornado may scour.
 *
 * <p>Passed through: air, natural logs ({@link Kind#LOG}), tufts and flowers. Leaves are candidates (and canopy). Anything else
 * (a roof, stone, a slab, a stripped log, snow, water) STOPS the walk. The first grass block reached is the scour candidate only
 * if the block above it is air or a tuft AND the walk passed no leaf and no log: vanilla grass spread needs light 9 above the
 * source and every leaf dampens light by 1, so ground scoured under a canopy could never regrow.
 */
public final class StormColumnWalk {
    private StormColumnWalk() {}

    /** The most blocks the walk descends from the start. */
    public static final int MAX_DEPTH = 40;

    /** What a block is, for the walk. */
    public enum Kind {
        AIR,
        /** A natural (non-persistent) leaf in the tearable tag. */
        LEAF,
        /** A player-placed (persistent) leaf in the tearable tag. */
        LEAF_PERSISTENT,
        /** Any other leaf block (the seasonal bare marker, a palm frond): canopy, never torn. */
        LEAF_OTHER,
        /** A natural, non-stripped log: passed through, and it shades like a canopy. */
        LOG,
        /** Grass tufts, ferns, dry grass, bush, leaf litter. */
        TUFT,
        /** Flowers, wildflowers, firefly bush, dead bush: passed through, never touched at level 1. */
        FLOWER,
        /** An unsnowy {@code minecraft:grass_block}. */
        GRASS,
        /** Everything else: stops the walk. */
        OTHER
    }

    /** One block column, read-only. */
    public interface Column {
        /** The first y to read (the top block of the column: the world-surface height minus one). */
        int topY();

        /** The lowest y that exists. */
        int minY();

        Kind kindAt(int y);
    }

    /** What the walk found. {@code leafY[0..leaves)} are the leaf y values, top first. */
    public static final class Result {
        public final int[] leafY = new int[MAX_DEPTH + 1];
        public int leaves;
        /** The grass block's y, or {@link Integer#MIN_VALUE} when there is no scour candidate. */
        public int grassY = Integer.MIN_VALUE;
        /** The walk passed a leaf or a log. */
        public boolean canopy;

        void clear() {
            leaves = 0;
            grassY = Integer.MIN_VALUE;
            canopy = false;
        }

        public boolean hasGrass() {
            return grassY != Integer.MIN_VALUE;
        }
    }

    /** Walks one column into {@code out} (cleared first). */
    public static Result walk(Column column, Result out) {
        out.clear();
        int top = column.topY(), bottom = Math.max(column.minY(), top - MAX_DEPTH);
        for (int y = top; y >= bottom; y--) {
            Kind k = column.kindAt(y);
            switch (k) {
                case AIR, TUFT, FLOWER -> { }
                case LOG -> out.canopy = true;
                case LEAF, LEAF_PERSISTENT, LEAF_OTHER -> {
                    out.canopy = true;
                    if (k != Kind.LEAF_OTHER) out.leafY[out.leaves++] = y;
                }
                case GRASS -> {
                    if (!out.canopy) {
                        Kind above = y == top ? Kind.AIR : column.kindAt(y + 1);
                        if (above == Kind.AIR || above == Kind.TUFT) out.grassY = y;
                    }
                    return out;
                }
                case OTHER -> {
                    return out;
                }
            }
        }
        return out;
    }

    /** As {@link #walk(Column, Result)} into a fresh result. */
    public static Result walk(Column column) {
        return walk(column, new Result());
    }
}
