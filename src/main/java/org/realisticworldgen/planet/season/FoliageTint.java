package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.season.LeafPalettes.Kind;
import org.realisticworldgen.planet.season.LeafPalettes.Palette;
import org.realisticworldgen.planet.season.LeafPalettes.Species;

/**
 * SN-3b: the pure leaf display and tint function of SEASONS 4.4. The client tint source and model wrapper (SN-8,
 * SN-9) call {@link #display} and {@link #tint}; nothing here knows Minecraft.
 *
 * <p>Display is a discrete step, never a smooth ramp (hard-edged clusters per the art standard). Flushed trees (days
 * lengthening, {@code flushed} set) depend ONLY on flush progress, never on {@code S_tree}, so no autumn-route colour
 * can appear in spring.
 */
public final class FoliageTint {
    private FoliageTint() {}

    /** {@code S_tree} edges between the steps (4.4). */
    public static final double STEP1 = 0.15, STEP2 = 0.35, STEP3 = 0.60, BROWN = 0.85, END_OF_COLOUR = 1.00;
    /** The route is red above this anthocyanin mix. */
    public static final double RED_ROUTE = 0.55;
    /**
     * {@code tau'} below which a flushed crown still shows the flush colour. SN-3c (user retune 2026-10-15): .45 to .25,
     * because the flush now starts at tau .06 (was .18), so the yellow-green stage stays about as long as before: short but
     * visible, and the crown is plain green sooner.
     */
    public static final double FLUSH_UNTIL_TAU = 0.25;
    /** {@code tau'} from which an unflushed crown of SPRING shows the budding colour (the flush colour), before the flush bit sets at {@link SeasonLaws#LEAF_OUT_TAU}. */
    public static final double BUD_TAU = 0.02;
    /** The poplar leaves show their own texture from this {@code S_tree}. */
    public static final double POPLAR_OWN_FROM = 0.25;
    /** Per-tree spread of {@code S_tree}: {@code 0.08 (h1 - 0.5)}. */
    public static final double TREE_SPREAD = 0.08;

    /** The discrete display step of a leaf. */
    public enum LeafStep {
        /** The vanilla colour (foliage or the birch constant). */
        BASE,
        STEP1, STEP2, STEP3,
        /** Dead brown (the winter crown: dead leaves hold on, a crown is never bare). */
        BROWN,
        /** Spring flush: the base mixed 40% with the flush colour. */
        FLUSH,
        /** Poplar: its own vanilla texture (no tint). */
        OWN_TEXTURE;

        /** True for the autumn-route colours (steps 1..3 and the dead brown). */
        public boolean autumnColour() {
            return this == STEP1 || this == STEP2 || this == STEP3 || this == BROWN;
        }
    }

    /** A leaf display: the step and, for oak, the route. */
    public record LeafDisplay(LeafStep step, boolean red) {}

    private static final LeafDisplay BASE_DISPLAY = new LeafDisplay(LeafStep.BASE, false);

    /** The anthocyanin mix of a tree: {@code 0.7 h2 + 0.3 anthCell}. */
    public static double anth(long treeId, double anthCell) {
        return 0.7 * TreeId.h(treeId, 2) + 0.3 * anthCell;
    }

    /** {@code S_tree = s' + offset + 0.08 (h1 - 0.5)}. */
    public static double sTree(Species sp, double sLocal, long treeId) {
        return sLocal + sp.offset + TREE_SPREAD * (TreeId.h(treeId, 1) - 0.5);
    }


    /** SN-26: the leaf-fall rate of a crown that is past its colour but still holds its dead leaves (the marcescent stage). */
    public static final double LATE_FALL = 0.1;

    /**
     * SN-26: the pure leaf-fall hump of a tree's colour progress, 0..1. Zero while the crown is plain green (below the colour
     * onset {@link #STEP1}), a smooth rise to 1 at full colour ({@link #STEP3}), a fall to {@link #LATE_FALL} by the dead brown
     * ({@link #BROWN}) and that rate from then on: oaks keep their brown leaves, so a crown never goes bare (the rate never
     * returns to zero once colour has begun). A non-finite input is plain green.
     */
    public static double leafFall(double sTree) {
        if (!(sTree > STEP1)) return 0;
        if (sTree < STEP3) {
            double x = (sTree - STEP1) / (STEP3 - STEP1);
            return x * x * (3 - 2 * x);
        }
        if (sTree >= BROWN) return LATE_FALL;
        double x = (sTree - STEP3) / (BROWN - STEP3);
        return 1 - (1 - LATE_FALL) * x;
    }

    /**
     * SN-26: the leaf-fall rate of a crown of a species at a local state, the mean tree of its species (no per-tree spread:
     * the client rate is a survey average). It follows what {@link #display} shows, so a crown sheds only while it wears
     * an autumn colour or the dead brown, never in spring, in the tropics or while it is green.
     */
    public static double leafFall(Species sp, SeasonLocal.Local l) {
        if (l == null || !sp.seasonal()) return 0;
        if (sp.kind != Kind.DECIDUOUS && sp.kind != Kind.POPLAR) return 0;
        byte mode = l.mode();
        if (mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL) return 0;
        if (l.flushed() && !l.shortening()) return 0;
        if (l.spring() && !l.flushed()) return 0;
        double st = l.s() + sp.offset;
        // days lengthening and not yet flushed: a coloured crown holds its dead leaves, a green one stays green
        if (!l.shortening()) return st >= STEP3 ? LATE_FALL : 0;
        return leafFall(st);
    }

    /**
     * SN-26: {@link #leafFall(Species, SeasonLocal.Local)} behind the Seasonal Leaf Colors option: with the option off (the
     * default) every crown stays green for the eye, so nothing sheds an autumn colour and the rate is flat 0 all year.
     */
    public static double leafFall(boolean leafColors, Species sp, SeasonLocal.Local l) {
        return leafColors ? leafFall(sp, l) : 0;
    }

    /** SN-26: the largest {@link #leafFall(Species, SeasonLocal.Local)} over the deciduous species: whether any crown here sheds. */
    public static double leafFallAny(SeasonLocal.Local l) {
        double best = 0;
        for (Species sp : Species.values()) best = Math.max(best, leafFall(sp, l));
        return best;
    }

    /** The display of a natural leaf of a species at a position's local state. Persistent (player) leaves keep vanilla. */
    public static LeafDisplay display(Species sp, SeasonLocal.Local l, long treeId, boolean persistent) {
        if (persistent || l == null || !sp.seasonal()) return BASE_DISPLAY;
        byte mode = l.mode();
        if (sp.kind == Kind.DRY_SEASON) {
            double drought = SeasonLocal.clamp((0.5 - l.wetRatio()) / 0.35, 0, 1);
            if (drought < 0.15) return BASE_DISPLAY;
            return new LeafDisplay(drought <= 0.5 ? LeafStep.STEP1 : LeafStep.STEP2, false);
        }
        if (mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL) return BASE_DISPLAY;
        // the flush law applies while the days lengthen; the flag stays set through the summer and autumn
        if (l.flushed() && !l.shortening()) {
            return l.tau() < FLUSH_UNTIL_TAU ? new LeafDisplay(LeafStep.FLUSH, false) : BASE_DISPLAY;
        }
        double st = sTree(sp, l.s(), treeId);
        // SN-spring-trees: in SPRING a crown that has not flushed yet (the thaw is late here) is plain green; a living crown
        // never reads as dead in spring (user pick 2026-10-15: greener year), never an autumn colour, never bare.
        // The crown BUDS early: from the first degree-days of warmth (BUD_TAU, before the flush bit sets at LEAF_OUT_TAU) it
        // shows the yellow-green budding colour; before that, the plain base green.
        if (l.spring() && !l.flushed()) {
            if (l.tau() >= BUD_TAU) return new LeafDisplay(LeafStep.FLUSH, false);
            return BASE_DISPLAY;
        }
        boolean red = anth(treeId, l.anth()) > RED_ROUTE;
        if (sp.kind == Kind.CHERRY) {
            return BASE_DISPLAY;
        }
        if (sp.kind == Kind.POPLAR) {
            // the poplars keep their own autumn colour through winter (no bare crown)
            return st >= POPLAR_OWN_FROM ? new LeafDisplay(LeafStep.OWN_TEXTURE, false) : BASE_DISPLAY;
        }
        LeafStep step;
        if (st < STEP1) step = LeafStep.BASE;
        else if (st < STEP2) step = LeafStep.STEP1;
        else if (st < STEP3) step = LeafStep.STEP2;
        else if (st < BROWN) step = LeafStep.STEP3;
        else step = LeafStep.BROWN;
        // SN-birch: the autumn colours belong to the shortening days. A crown that has not flushed yet while the days
        // lengthen (the reset left it part way, or a season jump did) shows plain green or the dead brown of the winter
        // hold, never yellow, orange or red.
        if (!l.shortening() && (step == LeafStep.STEP1 || step == LeafStep.STEP2 || step == LeafStep.STEP3)) {
            return st < STEP3 ? BASE_DISPLAY : new LeafDisplay(LeafStep.BROWN, red);
        }
        return new LeafDisplay(step, red);
    }

    /**
     * The tint colour (0xRRGGBB) of a display. {@code baseRgb} is the vanilla colour at the position (the biome foliage
     * colour, or {@link LeafPalettes#BIRCH_BASE_RGB} for birch). OWN_TEXTURE returns white: the
     * the poplar texture carry their own colour and must not be tinted.
     */
    public static int tint(Palette p, Species sp, LeafDisplay d, int baseRgb) {
        return switch (d.step()) {
            case BASE -> baseRgb;
            case FLUSH -> mix(baseRgb, LeafPalettes.FLUSH_RGB, LeafPalettes.FLUSH_MIX);
            case OWN_TEXTURE -> 0xFFFFFF;
            case STEP1 -> p.colour(LeafPalettes.rowOf(sp, d.red()), 1);
            case STEP2 -> p.colour(LeafPalettes.rowOf(sp, d.red()), 2);
            case STEP3 -> p.colour(LeafPalettes.rowOf(sp, d.red()), 3);
            case BROWN -> p.colour(LeafPalettes.rowOf(sp, d.red()), 4);
        };
    }

    /**
     * SN-5b: the texture the display's tint multiplies. {@link LeafPalettes.LeafTexture#BASE} (keep the block's own model)
     * for every step but the four autumn colours of a palette that draws them from another texture (palette D); the
     * model wrapper (SN-9) swaps to that texture's model, and the tint source (SN-8) still returns {@link #tint}.
     */
    public static LeafPalettes.LeafTexture texture(Palette p, Species sp, LeafDisplay d) {
        if (!d.step().autumnColour()) return LeafPalettes.LeafTexture.BASE;
        LeafPalettes.LeafTexture t = p.texture(LeafPalettes.rowOf(sp, d.red()));
        // SN-fix: the dead leaves that cling through winter are a loose scatter, not a solid mass
        if (d.step() == LeafStep.BROWN && t == LeafPalettes.LeafTexture.POPLAR_YELLOW) return LeafPalettes.LeafTexture.DEAD_POPLAR;
        return t;
    }

    /**
     * SN-5b: the colour a display SHOWS on average (texture mean times tint), for falling leaf particles and the map.
     * Equals {@link #tint} times the base texture for the BASE texture; OWN_TEXTURE returns -1 (no own colour).
     */
    public static int shown(Palette p, Species sp, LeafDisplay d, int baseRgb) {
        return switch (d.step()) {
            case BASE -> baseRgb;
            case FLUSH -> tint(p, sp, d, baseRgb);
            case OWN_TEXTURE -> -1;
            case STEP1 -> p.shown(LeafPalettes.rowOf(sp, d.red()), 1);
            case STEP2 -> p.shown(LeafPalettes.rowOf(sp, d.red()), 2);
            case STEP3 -> p.shown(LeafPalettes.rowOf(sp, d.red()), 3);
            case BROWN -> p.shown(LeafPalettes.rowOf(sp, d.red()), 4);
        };
    }

    /** The base colour of a species where it is a constant, or {@code fallbackRgb} (the biome foliage colour). */
    public static int baseRgb(Species sp, int fallbackRgb) {
        return sp == Species.BIRCH ? LeafPalettes.BIRCH_BASE_RGB : fallbackRgb;
    }

    /** Linear mix of two 0xRRGGBB colours: {@code a (1 - w) + b w}. */
    public static int mix(int a, int b, double w) {
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - w) + ((b >> 16) & 0xFF) * w);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - w) + ((b >> 8) & 0xFF) * w);
        int bl = (int) Math.round((a & 0xFF) * (1 - w) + (b & 0xFF) * w);
        return (r << 16) | (g << 8) | bl;
    }
}
