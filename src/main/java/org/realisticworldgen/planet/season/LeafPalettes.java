package org.realisticworldgen.planet.season;

import java.util.Locale;

public final class LeafPalettes {
    private LeafPalettes() {}

    public static final Palette ACTIVE = Palette.D;

    /**
     * The texture a leaf shows in an autumn step. {@code BASE} is the species' own vanilla greyscale leaf (palettes A, B,
     * C). The others replace the model's texture while the leaf is in an autumn step; the tint (index 0) still multiplies.
     * {@code meanRgb} is the mean texel colour of the opaque texels (measured from the 26.3 jar and the committed PNG;
     * the tests pin it), the base the palette D tints are derived from.
     */
    public enum LeafTexture {
        BASE(null, 0x909090),
        /** The vanilla yellow poplar leaf (mean 215, 134, 40): referenced by the model json, no copy of the pixels. */
        POPLAR_YELLOW("minecraft:block/yellow_poplar_leaves", 0xD78528),
        /** The lifted greyscale birch leaf (mean 188): {@code art/_tools/season_leaf_lit.py}, a derived 16 x 16 PNG. */
        BIRCH_LIT("realistic_worldgen:block/season_leaf_birch_lit", 0xBCBCBC),
        /**
         * SN-fix: the BROWN (dead leaves clinging) step of an oak or dark oak: the yellow poplar leaf with clusters of texels cut
         * away, about 45% opaque instead of 71% ({@code art/_tools/season_leaf_dead.py}, a derived 16 x 16 PNG). Same texel colours,
         * so the mean (213, 132, 40) is within two units of the poplar's and the palette's dead-brown tint stays valid.
         */
        DEAD_POPLAR("realistic_worldgen:block/season_leaf_dead_poplar", 0xD58428);

        /** The texture id a model json names, or null for BASE (keep the block's own model). */
        public final String textureId;
        public final int meanRgb;

        LeafTexture(String textureId, int meanRgb) {
            this.textureId = textureId;
            this.meanRgb = meanRgb;
        }

        /** The tint that makes a texture of mean {@code meanRgb} show {@code shownRgb}: per channel {@code shown / mean}, at most 255. */
        public static int tintFor(int shownRgb, int meanRgb) {
            int out = 0;
            for (int sh = 16; sh >= 0; sh -= 8) {
                int m = (meanRgb >> sh) & 0xFF, s = (shownRgb >> sh) & 0xFF;
                out = (out << 8) | Math.min(255, (int) Math.round(255.0 * s / Math.max(1, m)));
            }
            return out;
        }

        /** What a texture times a tint shows on average: {@code mean x tint / 255} per channel. */
        public static int shownFor(int tintRgb, int meanRgb) {
            int out = 0;
            for (int sh = 16; sh >= 0; sh -= 8)
                out = (out << 8) | Math.round((float) (((meanRgb >> sh) & 0xFF) * ((tintRgb >> sh) & 0xFF)) / 255f);
            return out;
        }
    }

    /** The birch base colour (vanilla's birch leaf constant), the base the steps replace. */
    public static final int BIRCH_BASE_RGB = 0x80A755;
    /** The spring flush colour, mixed 40% into the base while the leaves push out. */
    public static final int FLUSH_RGB = 0x8FD14F;
    /** The share of {@link #FLUSH_RGB} in the flush step. */
    public static final double FLUSH_MIX = 0.40;

    /** What a species does through the year. */
    public enum Kind {
        /** Oak, dark oak, birch: yellow/red or crimson or gold steps, brown (the dead leaves hold on through winter). */
        DECIDUOUS,
        /** The three vanilla poplar leaves: summer green, then their own texture from {@code S >= 0.25}, bare from 1.0. */
        POPLAR,
        /** Acacia: dry-season khaki only. */
        DRY_SEASON,
        /** Cherry: bare from 1.0, no colour change. */
        CHERRY,
        /** Spruce, jungle, mangrove, pale oak, azaleas: never change. */
        EVERGREEN
    }

    /** The palette row of a deciduous species and route. */
    public enum Row { OAK_YELLOW, OAK_RED, DARK_OAK, BIRCH, ACACIA }

    /** Species table: offset to {@code S_tree} and the kind. */
    public enum Species {
        OAK(0.0, Kind.DECIDUOUS),
        DARK_OAK(-0.03, Kind.DECIDUOUS),
        BIRCH(0.08, Kind.DECIDUOUS),
        POPLAR(0.04, Kind.POPLAR),
        ACACIA(0.0, Kind.DRY_SEASON),
        CHERRY(0.0, Kind.CHERRY),
        SPRUCE(0.0, Kind.EVERGREEN),
        JUNGLE(0.0, Kind.EVERGREEN),
        MANGROVE(0.0, Kind.EVERGREEN),
        PALE_OAK(0.0, Kind.EVERGREEN),
        AZALEA(0.0, Kind.EVERGREEN),
        FLOWERING_AZALEA(0.0, Kind.EVERGREEN);

        public final double offset;
        public final Kind kind;

        Species(double offset, Kind kind) {
            this.offset = offset;
            this.kind = kind;
        }

        /** Whether the species ever changes with the season. */
        public boolean seasonal() { return kind != Kind.EVERGREEN; }
    }

    /** The species of a leaf block id ({@code minecraft:oak_leaves}, ...), or null for a block that is not tracked. */
    public static Species ofBlockId(String id) {
        String p = id.toLowerCase(Locale.ROOT);
        int c = p.indexOf(':');
        if (c >= 0) p = p.substring(c + 1);
        return switch (p) {
            case "oak_leaves" -> Species.OAK;
            case "dark_oak_leaves" -> Species.DARK_OAK;
            case "birch_leaves" -> Species.BIRCH;
            case "yellow_poplar_leaves", "orange_poplar_leaves", "red_poplar_leaves" -> Species.POPLAR;
            case "acacia_leaves" -> Species.ACACIA;
            case "cherry_leaves" -> Species.CHERRY;
            case "spruce_leaves" -> Species.SPRUCE;
            case "jungle_leaves" -> Species.JUNGLE;
            case "mangrove_leaves" -> Species.MANGROVE;
            case "pale_oak_leaves" -> Species.PALE_OAK;
            case "azalea_leaves" -> Species.AZALEA;
            case "flowering_azalea_leaves" -> Species.FLOWERING_AZALEA;
            default -> null;
        };
    }

    /**
     * The three candidate palettes. Each row has the tint colours of steps 1, 2 and 3 and the dead brown (index 0..3);
     * the acacia row has the two dry-season steps (index 0..1).
     */
    public enum Palette {
        /** "Rich natural". */
        A(new int[][] {
                {0xA9A63B, 0xD08A2C, 0xB5652A, 0x8A5A33},   // oak, yellow
                {0xB8902F, 0xC8502A, 0x9E2F22, 0x7E4A2E},   // oak, red
                {0x9C6A2A, 0xA8381F, 0x7F2018, 0x6B4026},   // dark oak
                {0xC9C24A, 0xE5C02E, 0xD9A21F, 0xA8844A},   // birch
                {0x9DA04A, 0xA8964E}}),                     // acacia dry season
        /** "Muted". */
        B(new int[][] {
                {0xA39445, 0xA8742E, 0x956036, 0x7A5638},
                {0xA86A30, 0xA04530, 0x84382A, 0x6E4A33},
                {0x8E5A2E, 0x8A3A26, 0x6E2E22, 0x5E3E28},
                {0xBDB35A, 0xCDAE3E, 0xC2964A, 0x9C845A},
                {0x958F55, 0x9A8C5A}}),
        /** "Vivid". */
        C(new int[][] {
                {0xC4B02A, 0xF08A1C, 0xD2551E, 0x9A5A2C},
                {0xD99A1E, 0xE8481E, 0xB81E1A, 0x8A3A22},
                {0xC0501E, 0xB01E1A, 0x8E1A2A, 0x6E3022},
                {0xE6D82E, 0xF7C61A, 0xF0A818, 0xB88E40},
                {0xB0A846, 0xBCA44A}}),

        D(new int[][] {
                {0xC09628, 0xD78628, 0x924216, 0x7A4E28},   // oak, yellow route: olive-gold, poplar gold, russet, dead brown
                {0xD48226, 0xBA561A, 0x962A26, 0x6C3E2A},   // oak, red route: amber, orange, red, dead brown
                {0xB45418, 0x9E3224, 0x7A2228, 0x5C382A},   // dark oak: orange, crimson, deep crimson, dead brown
                {0xCEBA34, 0xE2B226, 0xBA681A, 0x96723C},   // birch: yellow, gold, amber, dead tan
                {0x9DA04A, 0xA8964E}},                      // acacia dry season (unchanged from A)
                new LeafTexture[] {LeafTexture.POPLAR_YELLOW, LeafTexture.POPLAR_YELLOW, LeafTexture.POPLAR_YELLOW,
                        LeafTexture.BIRCH_LIT, LeafTexture.BASE});

        private final int[][] rows;
        private final LeafTexture[] textures;

        Palette(int[][] rows) {
            this.rows = rows;
            this.textures = new LeafTexture[rows.length];
            java.util.Arrays.fill(textures, LeafTexture.BASE);
        }

        /** A palette given as the colours its steps SHOW; the tints are derived per row texture. */
        Palette(int[][] shown, LeafTexture[] textures) {
            this.textures = textures;
            this.rows = new int[shown.length][];
            for (int r = 0; r < shown.length; r++) {
                rows[r] = new int[shown[r].length];
                for (int i = 0; i < shown[r].length; i++)
                    rows[r][i] = textures[r] == LeafTexture.BASE ? shown[r][i] : LeafTexture.tintFor(shown[r][i], textures[r].meanRgb);
            }
        }

        /** The texture the row's tint multiplies in an autumn step. */
        public LeafTexture texture(Row row) { return textures[row.ordinal()]; }

        /**
         * The colour the leaf SHOWS on average (texture mean times tint): what falling leaf particles and the map should
         * use, because for D the tint colour itself is not the look (a red leaf's tint is a pink-purple).
         */
        public int shown(Row row, int step) { return LeafTexture.shownFor(colour(row, step), texture(row).meanRgb); }

        /** The tint colour (0xRRGGBB) of a row at a step: 1..3 the colour steps, 4 the dead brown (acacia: 1..2). */
        public int colour(Row row, int step) {
            int[] r = rows[row.ordinal()];
            if (step < 1 || step > r.length) throw new IllegalArgumentException("step " + step + " of " + row);
            return r[step - 1];
        }

        public int steps(Row row) { return rows[row.ordinal()].length; }
    }

    /** The row a deciduous species shows on a route; {@code red} chooses the oak route (the others have one). */
    public static Row rowOf(Species sp, boolean red) {
        return switch (sp) {
            case OAK -> red ? Row.OAK_RED : Row.OAK_YELLOW;
            case DARK_OAK -> Row.DARK_OAK;
            case BIRCH -> Row.BIRCH;
            case ACACIA -> Row.ACACIA;
            default -> throw new IllegalArgumentException(sp + " has no palette row");
        };
    }
}
