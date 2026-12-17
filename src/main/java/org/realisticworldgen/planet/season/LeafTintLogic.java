package org.realisticworldgen.planet.season;

import java.util.List;
import java.util.function.LongSupplier;

import org.realisticworldgen.planet.season.FoliageTint.LeafDisplay;
import org.realisticworldgen.planet.season.LeafPalettes.Palette;
import org.realisticworldgen.planet.season.LeafPalettes.Species;

/**
 * SN-8: the pure side of the client leaf tint ({@code client/season/SeasonalFoliageTint}): which vanilla leaf blocks the
 * tint source replaces, and the ARGB the three questions of the game get for one leaf: the colour in the world, the
 * colour of a falling or broken leaf particle, and the item colour. Pure: no Minecraft import, so the registered
 * blocks and the lazy tree id are testable without a client.
 *
 * <p>The tint source REPLACES vanilla's entry for these blocks (Fabric's {@code BlockColorRegistry.register} is a plain
 * map put), so the vanilla colour has to be rebuilt by the caller: the biome foliage colour for oak, dark oak and
 * acacia, the constant {@link LeafPalettes#BIRCH_BASE_RGB} for birch. Spruce, jungle, mangrove, pale oak, azaleas and
 * cherry are never registered here, so they keep vanilla's own tint; the three poplar leaves are SN-9's.
 */
public final class LeafTintLogic {
    private LeafTintLogic() {}

    /** The vanilla leaf blocks whose tint source this task replaces, in registry id form. */
    public static final List<String> REGISTERED_IDS = List.of(
            "minecraft:oak_leaves", "minecraft:dark_oak_leaves", "minecraft:birch_leaves", "minecraft:acacia_leaves");

    /** The opaque alpha 26.3's tints carry (a tinted cutout quad multiplies by it, so alpha 0 draws nothing). */
    public static final int OPAQUE = 0xFF000000;

    /** Vanilla's inventory colour of a foliage-tinted leaf ({@code BlockTintSources.foliage().color}). */
    public static final int FOLIAGE_ITEM_ARGB = 0xFF48B518;

    /** The species a registered block id shows, or null when this task does not tint the block. */
    public static Species registeredSpecies(String blockId) {
        if (!REGISTERED_IDS.contains(blockId.contains(":") ? blockId : "minecraft:" + blockId)) return null;
        return LeafPalettes.ofBlockId(blockId);
    }

    /** The item colour of a registered leaf: vanilla's, unchanged by the season. */
    public static int itemArgb(Species sp) {
        return sp == Species.BIRCH ? OPAQUE | LeafPalettes.BIRCH_BASE_RGB : FOLIAGE_ITEM_ARGB;
    }

    /**
     * Whether the display of a leaf reads the tree id. When false {@link FoliageTint#display} never looks at it, so the
     * (costly, cached) walk is skipped: acacia (drought only), tropical and aseasonal cells, and the crowns of a flush.
     */
    public static boolean needsTreeId(Species sp, SeasonLocal.Local l) {
        if (l == null || !sp.seasonal()) return false;
        if (sp.kind == LeafPalettes.Kind.DRY_SEASON) return false;
        byte mode = l.mode();
        if (mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL) return false;
        return !(l.flushed() && !l.shortening());
    }

    /** The display of a natural leaf at a position's local state; the tree id is asked for only when it is read. */
    public static LeafDisplay display(Species sp, SeasonLocal.Local l, boolean persistent, LongSupplier treeId) {
        long id = !persistent && needsTreeId(sp, l) ? treeId.getAsLong() : 0L;
        return FoliageTint.display(sp, l, id, persistent);
    }

    /**
     * The ARGB a registered leaf is TINTED with in the world: vanilla's colour for a persistent (player) leaf, a cell with
     * no season window, or an unchanged crown; otherwise {@link FoliageTint#tint} of the display. {@code vanillaFoliageRgb}
     * is the biome foliage colour at the position (birch ignores it).
     */
    public static int worldArgb(Palette p, Species sp, SeasonLocal.Local l, boolean persistent, int vanillaFoliageRgb,
                                LongSupplier treeId) {
        int base = FoliageTint.baseRgb(sp, vanillaFoliageRgb & 0xFFFFFF);
        if (persistent || l == null || !sp.seasonal()) return OPAQUE | base;
        LeafDisplay d = display(sp, l, false, treeId);
        return OPAQUE | FoliageTint.tint(p, sp, d, base);
    }

    /**
     * The ARGB of a leaf particle (a broken or terrain particle): the colour the leaf SHOWS ({@link FoliageTint#shown},
     * texture mean times tint), never the tint colour itself, which for palette D is a pink-purple for a red leaf. A bare
     * crown has no colour of its own, so it falls back to the base colour.
     */
    public static int particleArgb(Palette p, Species sp, SeasonLocal.Local l, boolean persistent, int vanillaFoliageRgb,
                                   LongSupplier treeId) {
        int base = FoliageTint.baseRgb(sp, vanillaFoliageRgb & 0xFFFFFF);
        if (persistent || l == null || !sp.seasonal()) return OPAQUE | base;
        int shown = FoliageTint.shown(p, sp, display(sp, l, false, treeId), base);
        return OPAQUE | (shown < 0 ? base : shown);
    }
}
