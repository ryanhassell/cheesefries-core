package org.realisticworldgen.planet.season;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * SN-7b: the field lines of {@code /season query} (SEASONS 3.2): what the season display reads at a position, in words. Pure:
 * it takes the blended {@link SeasonLocal.Local} of a window, so the lines show exactly what a client draws there.
 */
public final class SeasonFieldReport {
    private SeasonFieldReport() {}

    /** A neutral tree for the report: the hash terms of tree id 0 (a real crown differs by a few percent of {@code S_tree}). */
    private static final long REPORT_TREE = 0L;
    /** The report's flowers are shown at the middle of their per-plant spread. */
    private static final double REPORT_HASH = 0.5;
    /** A tropical cell counts as in its wet season from this {@code wetRatio} (the flowers' BUD level, 4.5). */
    public static final double WET_SEASON_FROM = 0.55;

    public static String modeWord(byte mode) {
        return switch (mode) {
            case SeasonLaws.TROPICAL -> "tropical";
            case SeasonLaws.ASEASONAL -> "steady climate";
            case SeasonLaws.POLAR -> "polar";
            default -> "temperate";
        };
    }

    /** Leaf state of an oak at the position: green, flushing, colouring N%, or brown (holding). */
    public static String leafState(SeasonLocal.Local l) {
        var d = FoliageTint.display(LeafPalettes.Species.OAK, l, REPORT_TREE, false);
        return switch (d.step()) {
            case BASE, OWN_TEXTURE -> "green";
            case FLUSH -> "flushing";
            case STEP1, STEP2, STEP3 -> {
                double st = FoliageTint.sTree(LeafPalettes.Species.OAK, l.s(), REPORT_TREE);
                int pct = (int) Math.round(100 * Math.max(0, Math.min(1, st / FoliageTint.END_OF_COLOUR)));
                yield "colouring " + pct + "%" + (d.red() ? " (red route)" : "");
            }
            case BROWN -> "brown, holding on";
        };
    }

    /** The word for a flower stage. */
    public static String flowerWord(FlowerPhenology.State s) {
        return switch (s) {
            case DORMANT -> "dormant";
            case BUD -> "budding";
            case BLOOM -> "blooming";
            case SEED -> "seeding";
        };
    }

    /**
     * The lines for a position: mode and temperatures, leaves, flowers and ground. {@code l} is null over the sea or off the
     * window (one line says so); {@code iceCm} and {@code hoar} come from the nearest cell.
     */
    public static List<String> lines(SeasonLocal.Local l, int iceCm, boolean hoar) {
        var out = new ArrayList<String>();
        if (l == null) {
            out.add("Season field: no land cell within reach here (open sea or outside the window), so the looks stay vanilla.");
            return out;
        }
        out.add(String.format(Locale.ROOT, "Season field (%s): week mean %.1f C at this height, spring warmth %d%% of the cell's reference.",
                modeWord(l.mode()), l.tWeek(), Math.round(l.tau() * 100)));
        if (l.mode() == SeasonLaws.TROPICAL || l.mode() == SeasonLaws.ASEASONAL) {
            out.add(String.format(Locale.ROOT, "Rain: %s season (rain %d%% of the cell's mean).",
                    l.wetRatio() >= WET_SEASON_FROM ? "wet" : "dry", Math.round(l.wetRatio() * 100)));
        }
        out.add("Leaves (oak): " + leafState(l) + ".");
        var dandelion = FlowerPhenology.state(FlowerPhenology.Flower.DANDELION, l, REPORT_HASH);
        var poppy = FlowerPhenology.state(FlowerPhenology.Flower.POPPY, l, REPORT_HASH);
        out.add("Flowers: dandelion " + flowerWord(dandelion) + ", poppy " + flowerWord(poppy) + (l.frostKilled() ? " (killed by frost)." : "."));
        out.add(String.format(Locale.ROOT, "Ground: lake ice %d cm; frost %s%s.", iceCm, hoar ? "yes" : "no", l.nip() ? "; spring frost nip" : ""));
        return out;
    }
}
