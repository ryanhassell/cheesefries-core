package org.realisticworldgen.planet.season;

/**
 * The colour of a falling or wind-blown leaf particle. Pure: no Minecraft import.
 *
 * <p>Vanilla's tinted leaf particle ({@code minecraft:tinted_leaves}) draws a GREY sprite and multiplies it by the colour it is
 * given, so a particle given white (or nothing) is grey. The leaf tint sources answer white for a block with no tint source
 * (-1), and the seasonal tint source answers white for the poplar's own-texture look and a tint meant for another texture
 * (a pink-purple for a red palette-D leaf) from {@code colorInWorld}. The particle must take the colour the leaf SHOWS, so the
 * caller asks for the terrain-particle colour and passes the biome foliage colour as the fallback; an uncoloured answer
 * (white or black) is replaced by that fallback.
 */
public final class LeafParticleColor {
    private LeafParticleColor() {}

    /** The opaque alpha 26.3's colour particle options carry. */
    public static final int OPAQUE = 0xFF000000;

    /** The colour of a tinted-leaf particle: the leaf's own colour when it has one, else the fallback foliage colour. */
    public static int resolve(int particleArgb, int fallbackArgb) {
        int rgb = particleArgb & 0xFFFFFF;
        boolean uncoloured = particleArgb == -1 || rgb == 0xFFFFFF || rgb == 0;
        return OPAQUE | (uncoloured ? fallbackArgb & 0xFFFFFF : rgb);
    }

    /**
     * The colour asked of the hook for a position. A leaf block answers {@link #resolve}; anything else (river leaves ask at the
     * WATER block, whose tint source gives water blue; air has no tint source and an unset map colour of black) takes the
     * biome foliage at that spot, so a drifting river leaf is a leaf green, never blue or black.
     */
    public static int forBlock(boolean leaf, int particleArgb, int foliageArgb) {
        return leaf ? resolve(particleArgb, foliageArgb) : OPAQUE | (foliageArgb & 0xFFFFFF);
    }

    /** True when a colour would draw the grey particle sprite as grey (white or black or missing). */
    public static boolean isGrey(int argb) {
        int rgb = argb & 0xFFFFFF;
        return argb == -1 || rgb == 0xFFFFFF || rgb == 0;
    }
}
