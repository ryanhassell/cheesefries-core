package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.season.FoliageTint.LeafDisplay;
import org.realisticworldgen.planet.season.FoliageTint.LeafStep;
import org.realisticworldgen.planet.season.LeafPalettes.LeafTexture;
import org.realisticworldgen.planet.season.LeafPalettes.Palette;
import org.realisticworldgen.planet.season.LeafPalettes.Species;

/**
 * SN-9: which block MODEL a natural leaf shows for a display (SEASONS 4.4), the pure side of the client model wrapper
 * ({@code client/season/SeasonalPlantModels}). Pure: no Minecraft import, so the choice, the resources it names and the
 * tint-source coverage are testable without a client.
 *
 * <p>The wrapper emits the quads of the model this class names, in place of the block's own model:
 * <ul>

 *   <li>an autumn step of a palette that draws from another texture (palette D) shows that texture's model, still tinted
 *       by {@link FoliageTint#tint};</li>
 *   <li>the poplar leaves, while their display is BASE or FLUSH (summer green), show the OAK leaf model with the foliage
 *       tint, because the poplar's own texture has no tint index and would show yellow or orange all summer; from
 *       {@code S_tree >= 0.25} (OWN_TEXTURE) they show their own vanilla model, untinted;</li>
 *   <li>everything else keeps the block's own model.</li>
 * </ul>
 */
public final class LeafModelChoice {
    private LeafModelChoice() {}

    /** A model the wrapper can emit. {@code tinted} is true when its quads carry tint index 0 (so the block needs a tint source). */
    public enum ModelKind {
        /** The block's own baked model (nothing swapped). */
        OWN(null, false),
        /** Vanilla's oak leaf model, the poplars' summer green. */
        OAK_LEAVES("minecraft:block/oak_leaves", true),
        /** The vanilla yellow poplar texture on the leaf cube (palette D's oak and dark oak autumn). */
        POPLAR_YELLOW("realistic_worldgen:block/season/leaf_poplar_yellow", true),
        /** The lifted birch leaf (palette D's birch autumn). */
        BIRCH_LIT("realistic_worldgen:block/season/leaf_birch_lit", true),
        /** The sparse (about 45% opaque) dead leaves that cling to an oak or dark oak through winter. */
        DEAD_POPLAR("realistic_worldgen:block/season/leaf_dead_poplar", true);

        /** The model id, or null for {@link #OWN}. */
        public final String modelId;
        public final boolean tinted;

        ModelKind(String modelId, boolean tinted) {
            this.modelId = modelId;
            this.tinted = tinted;
        }

        /** The block-texture id the model is drawn from, null for OWN. */
        public String textureId() {
            return switch (this) {
                case OWN -> null;
                case OAK_LEAVES -> "minecraft:block/oak_leaves";
                case POPLAR_YELLOW -> LeafTexture.POPLAR_YELLOW.textureId;
                case BIRCH_LIT -> LeafTexture.BIRCH_LIT.textureId;
                case DEAD_POPLAR -> LeafTexture.DEAD_POPLAR.textureId;
            };
        }
    }

    /** The three vanilla poplar leaf blocks (registry ids): SN-9 registers their tint sources. */
    public static final java.util.List<String> POPLAR_IDS = java.util.List.of(
            "minecraft:yellow_poplar_leaves", "minecraft:orange_poplar_leaves", "minecraft:red_poplar_leaves");

    /** Whether the wrapper ever replaces the model of a species (a swapped autumn texture or the poplar green). */
    public static boolean wrapped(Species sp) {
        return switch (sp) {
            case OAK, DARK_OAK, BIRCH, POPLAR, CHERRY -> true;
            default -> false;
        };
    }


    /** The model a display of a species shows (palette {@code p}). */
    public static ModelKind choose(Palette p, Species sp, LeafDisplay d) {
        if (d == null || !wrapped(sp)) return ModelKind.OWN;
        if (sp.kind == LeafPalettes.Kind.POPLAR) {
            return d.step() == LeafStep.OWN_TEXTURE ? ModelKind.OWN : ModelKind.OAK_LEAVES;
        }
        if (sp.kind == LeafPalettes.Kind.CHERRY) return ModelKind.OWN;
        return switch (FoliageTint.texture(p, sp, d)) {
            case BASE -> ModelKind.OWN;
            case POPLAR_YELLOW -> ModelKind.POPLAR_YELLOW;
            case BIRCH_LIT -> ModelKind.BIRCH_LIT;
            case DEAD_POPLAR -> ModelKind.DEAD_POPLAR;
        };
    }
}
