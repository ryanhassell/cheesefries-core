package org.realisticworldgen.planet.season;

import java.util.Locale;

/**
 * SN-3b: flower phenology of SEASONS 4.5 (dormancy, buds, the bloom wave, seed heads). Pure.
 *
 * <p>Windows use {@code tau'} of 4.1 (normalised by the cell's own reference) plus a per-position shift
 * {@code 0.08 (h - 0.5)}, so a meadow opens over a day or two. States: BUD for {@code [start - 0.06, start)}, BLOOM for
 * {@code [start, end)}, SEED for {@code [end, end + 0.15)}; DORMANT otherwise, after {@code frostKilled}, and for the
 * spring-ephemeral and early groups while {@code nip}. A BUD or SEED state with no installed sprite renders DORMANT
 * (never a vanilla bloom early or late). TROPICAL and ASEASONAL cells follow {@code wetRatio} and never frost.
 */
public final class FlowerPhenology {
    private FlowerPhenology() {}

    public static final double BUD_LEAD = 0.06, SEED_SPAN = 0.15, HASH_SHIFT = 0.08;
    /** No bud shows below this displayed tau (SN-3c): the winter floor of the quantised tau is .02, plus the hash shift. */
    public static final double BUD_MIN_TAU = 0.05;
    /** Tropical wetness: BLOOM from 0.7 (rising), BUD from 0.55 (rising), closes below 0.35 (falling). */
    public static final double WET_BLOOM = 0.70, WET_BUD = 0.55, WET_CLOSE = 0.35;
    /** Spread of the wetness thresholds per position, so a meadow does not flip at once. */
    public static final double WET_JITTER = 0.06;

    /** The display state of a flower. */
    public enum State { DORMANT, BUD, BLOOM, SEED }

    /** The flower groups of the 4.5 table. */
    public enum Group { SPRING_EPHEMERAL, EARLY, MID, SUMMER, LATE, FLOWERBED, EXEMPT }

    /** The dormant sprite family (the SN-4a1 sprites). */
    public enum Dormant { NONE, ROSETTE, BULB, STALKS, SHRUB, STALK_TALL, PETALS_LEAVES, WILDFLOWERS_LEAVES }

    /** The seed sprite family (the SN-4a1 / SN-10 sprites); NONE where the table has none. */
    public enum Seed { NONE, DANDELION_PUFF, GOLDEN_DANDELION_PUFF, ALLIUM_GLOBE, POPPY_POD, SUNFLOWER_HEAD }

    /**
     * Every vanilla flower block the table names, with its window in {@code tau}.
     *
     * <p>SN-3c (user retune 2026-10-15, "flowers bloom early-mid spring so it does not look dead"): the starts moved to the
     * first degree-days after the thaw (the clock and the gRef reference are unchanged, so a cold spring, the nip and the
     * Hopkins upslope delay still act): spring ephemeral and early .10-.16, mid .18-.20, summer .26-.30, late .75 (they were
     * .10-.45, .15-.70, .55-.65, .60-.80, 1.00). The summer ends moved out (1.30/1.40 to 1.50/1.60) so the meadow carries
     * flowers until the frost; the other ends are as before. The tau of a winter cell shows as .02 (the quantisation floor)
     * and the hash shifts it by up to .04, so with starts this early a bud could show in midwinter: {@link #BUD_MIN_TAU}
     * keeps every bud closed until a cell has some thermal time.
     */
    public enum Flower {
        AZURE_BLUET("azure_bluet", Group.SPRING_EPHEMERAL, 0.10, 0.45, Dormant.ROSETTE, Seed.NONE, false),
        LILY_OF_THE_VALLEY("lily_of_the_valley", Group.SPRING_EPHEMERAL, 0.14, 0.65, Dormant.BULB, Seed.NONE, false),
        DANDELION("dandelion", Group.EARLY, 0.10, 0.70, Dormant.ROSETTE, Seed.DANDELION_PUFF, false),
        GOLDEN_DANDELION("golden_dandelion", Group.EARLY, 0.10, 0.70, Dormant.ROSETTE, Seed.GOLDEN_DANDELION_PUFF, false),
        RED_TULIP("red_tulip", Group.EARLY, 0.14, 0.65, Dormant.BULB, Seed.NONE, false),
        ORANGE_TULIP("orange_tulip", Group.EARLY, 0.14, 0.65, Dormant.BULB, Seed.NONE, false),
        WHITE_TULIP("white_tulip", Group.EARLY, 0.14, 0.65, Dormant.BULB, Seed.NONE, false),
        PINK_TULIP("pink_tulip", Group.EARLY, 0.14, 0.65, Dormant.BULB, Seed.NONE, false),
        LILAC("lilac", Group.EARLY, 0.16, 0.70, Dormant.SHRUB, Seed.NONE, true),
        ALLIUM("allium", Group.MID, 0.18, 0.85, Dormant.BULB, Seed.ALLIUM_GLOBE, false),
        PEONY("peony", Group.MID, 0.18, 0.85, Dormant.STALK_TALL, Seed.NONE, true),
        POPPY("poppy", Group.MID, 0.20, 1.00, Dormant.ROSETTE, Seed.POPPY_POD, false),
        OXEYE_DAISY("oxeye_daisy", Group.SUMMER, 0.30, 1.50, Dormant.ROSETTE, Seed.NONE, false),
        CORNFLOWER("cornflower", Group.SUMMER, 0.30, 1.50, Dormant.ROSETTE, Seed.NONE, false),
        ROSE_BUSH("rose_bush", Group.SUMMER, 0.28, 1.60, Dormant.SHRUB, Seed.NONE, true),
        BLUE_ORCHID("blue_orchid", Group.SUMMER, 0.26, 1.50, Dormant.STALKS, Seed.NONE, false),
        SUNFLOWER("sunflower", Group.LATE, 0.75, 1.70, Dormant.STALK_TALL, Seed.SUNFLOWER_HEAD, true),
        PINK_PETALS("pink_petals", Group.FLOWERBED, 0.12, 0.70, Dormant.PETALS_LEAVES, Seed.NONE, false),
        WILDFLOWERS("wildflowers", Group.FLOWERBED, 0.20, 1.00, Dormant.WILDFLOWERS_LEAVES, Seed.NONE, false),
        TORCHFLOWER("torchflower", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        PITCHER_PLANT("pitcher_plant", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, true),
        WITHER_ROSE("wither_rose", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        CLOSED_EYEBLOSSOM("closed_eyeblossom", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        OPEN_EYEBLOSSOM("open_eyeblossom", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        CACTUS_FLOWER("cactus_flower", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        FLOWERING_AZALEA("flowering_azalea", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false),
        SPORE_BLOSSOM("spore_blossom", Group.EXEMPT, 0, 0, Dormant.NONE, Seed.NONE, false);

        public final String blockId;
        public final Group group;
        public final double start, end;
        public final Dormant dormant;
        public final Seed seed;
        /** Tall plant: both halves must use the hash of the LOWER half so they agree. */
        public final boolean tall;

        Flower(String id, Group group, double start, double end, Dormant dormant, Seed seed, boolean tall) {
            this.blockId = id;
            this.group = group;
            this.start = start;
            this.end = end;
            this.dormant = dormant;
            this.seed = seed;
            this.tall = tall;
        }

        public boolean exempt() { return group == Group.EXEMPT; }
        /** The spring-ephemeral and early groups close on a spring frost nip. */
        public boolean nipSensitive() { return group == Group.SPRING_EPHEMERAL || group == Group.EARLY; }
    }

    /** The flower of a block id ({@code minecraft:poppy}, ...), or null. */
    public static Flower ofBlockId(String id) {
        String p = id.toLowerCase(Locale.ROOT);
        int c = p.indexOf(':');
        if (c >= 0) p = p.substring(c + 1);
        for (Flower f : Flower.values()) if (f.blockId.equals(p)) return f;
        return null;
    }

    /** Which bud and seed sprites are installed; a state with no sprite falls back to DORMANT. */
    public interface Sprites {
        boolean hasBud(Flower f);
        boolean hasSeed(Flower f);

        Sprites NONE = new Sprites() {
            @Override public boolean hasBud(Flower f) { return false; }
            @Override public boolean hasSeed(Flower f) { return false; }
        };
        /** The MUST sprites of 4.5: {@code bud_poppy} and {@code seed_dandelion}. */
        Sprites MUST_ONLY = new Sprites() {
            @Override public boolean hasBud(Flower f) { return f == Flower.POPPY; }
            @Override public boolean hasSeed(Flower f) { return f == Flower.DANDELION; }
        };
        /** Every bud and seed sprite of the design (the table's seeds, a bud for every non-exempt flower). */
        Sprites ALL = new Sprites() {
            @Override public boolean hasBud(Flower f) { return !f.exempt() && f.group != Group.FLOWERBED; }
            @Override public boolean hasSeed(Flower f) { return f.seed != Seed.NONE; }
        };
    }

    /**
     * The sprites installed now: SN-10 installed every bud and seed sprite of the design (17 buds, 5 seeds; the picked
     * dormant look B, SN-4b's bud and seed sprites), so the display uses the full set. {@link FlowerModelChoice} names the
     * model of each reachable state and its test proves every one exists.
     */
    public static final Sprites INSTALLED = Sprites.ALL;

    /** The per-position hash in [0, 1) (tall plants pass their lower half's position). */
    public static double hash(int x, int y, int z) {
        long h = TreeId.hash(x, z, 0x3C6EF372FE94F82BL + y);
        return TreeId.unit(h);
    }

    /** The display state of a flower at a position's local state with the {@link #INSTALLED} sprites. */
    public static State state(Flower f, SeasonLocal.Local l, double h) {
        return state(f, l, h, INSTALLED);
    }

    public static State state(Flower f, SeasonLocal.Local l, double h, Sprites sprites) {
        if (f.exempt() || l == null) return State.BLOOM;
        byte mode = l.mode();
        if (mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL) {
            return fallback(f, tropical(l.wetRatio(), h, null), sprites);
        }
        if (l.frostKilled()) return State.DORMANT;
        double x = l.tau() + HASH_SHIFT * (h - 0.5);
        State raw;
        if (x >= f.start && x < f.end) raw = State.BLOOM;
        else if (x >= f.start - BUD_LEAD && x < f.start && l.tau() >= BUD_MIN_TAU) raw = State.BUD;
        else if (x >= f.end && x < f.end + SEED_SPAN) raw = State.SEED;
        else raw = State.DORMANT;
        if (l.nip() && f.nipSensitive() && (raw == State.BUD || raw == State.BLOOM)) raw = State.DORMANT;
        return fallback(f, raw, sprites);
    }

    /**
     * Tropical and aseasonal state from {@code wetRatio} with the hysteresis of 3.6. With {@code previous == null}
     * (the display, which is a pure function of the key and has no history) the zone {@code [0.35, 0.7)} is BLOOM: a
     * flower already open stays open through a dry week ({@code exp(-7/8) = 0.42}), and the never-seen ones open a
     * little early. A stateful caller passes the previous state to get the full hysteresis (rising: DORMANT until
     * 0.55, BUD to 0.7, then BLOOM; falling: BLOOM until 0.35).
     */
    public static State tropical(double wetRatio, double h, State previous) {
        double j = WET_JITTER * (h - 0.5);
        double bloom = WET_BLOOM + j, bud = WET_BUD + j, close = WET_CLOSE + j;
        if (wetRatio >= bloom) return State.BLOOM;
        if (wetRatio < close) return State.DORMANT;
        if (previous == null) return State.BLOOM;
        if (previous == State.BLOOM) return State.BLOOM;
        return wetRatio >= bud ? State.BUD : State.DORMANT;
    }

    private static State fallback(Flower f, State s, Sprites sprites) {
        if (s == State.BUD && !sprites.hasBud(f)) return State.DORMANT;
        if (s == State.SEED && (f.seed == Seed.NONE || !sprites.hasSeed(f))) return State.DORMANT;
        return s;
    }
}
