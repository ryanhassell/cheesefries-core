package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.season.FlowerPhenology.Flower;
import org.realisticworldgen.planet.season.FlowerPhenology.Group;
import org.realisticworldgen.planet.season.FlowerPhenology.State;

import java.util.ArrayList;
import java.util.List;

/**
 * SN-11a: which block MODEL a small flower shows for a display state (SEASONS 4.5, 4.4), the pure side of the client model
 * wrapper ({@code client/season/SeasonalPlantModels}). Pure: no Minecraft import, so the mapping, the resources it names and the
 * wrapper's coverage are testable without a client.
 *
 * <p>The small flowers are the cross-model flowers: not exempt, not tall (SN-11b: lilac, peony, rose bush, sunflower) and not a
 * flowerbed (SN-11b: pink petals, wildflowers). For them the wrapper emits, per position, the quads of the model this class
 * names for {@link FlowerPhenology#state}: {@code realistic_worldgen:block/season/<flower>_dormant}, {@code _bud} or
 * {@code _seed}; BLOOM names no model (the block's own vanilla quads show, never a swapped one).
 */
public final class FlowerModelChoice {
    private FlowerModelChoice() {}

    private static final String NS = "realistic_worldgen:block/season/";

    /** One extra model the wrapper loads: a small flower in a non-bloom state. */
    public record Model(Flower flower, State state) {
        /** The model id, e.g. {@code realistic_worldgen:block/season/poppy_bud}. */
        public String id() { return modelId(flower, state); }
        /** The resource-relative model path under {@code models/}, e.g. {@code block/season/poppy_bud.json}. */
        public String resource() { return "block/season/" + flower.blockId + "_" + state.name().toLowerCase(java.util.Locale.ROOT) + ".json"; }
        /** The texture the model draws, e.g. {@code realistic_worldgen:block/bud_poppy}. */
        public String textureId() { return FlowerModelChoice.textureId(flower, state); }
        /** A stable name for the model-manager key. */
        public String keyName() { return "season_flower_" + flower.blockId + "_" + state.name().toLowerCase(java.util.Locale.ROOT); }
    }

    /** A cross-model flower this task wraps: not exempt, not tall, not a flowerbed. */
    public static boolean small(Flower f) {
        return f != null && !f.exempt() && !f.tall && f.group != Group.FLOWERBED;
    }

    /** A tall flower this task wraps (SN-11b): lilac, peony, rose bush, sunflower; each half has its own model. */
    public static boolean tallPlant(Flower f) {
        return f != null && !f.exempt() && f.tall;
    }

    /** A flowerbed this task wraps (SN-11b): pink petals and wildflowers, one model per cluster and facing. */
    public static boolean bed(Flower f) {
        return f != null && f.group == Group.FLOWERBED;
    }

    /** Whether the wrapper ever replaces the model of this flower (SN-11b: the small, tall and flowerbed flowers). */
    public static boolean wrapped(Flower f) {
        return small(f) || tallPlant(f) || bed(f);
    }

    /**
     * The model a state shows, or null when the block's own model stays (BLOOM, a flower the wrapper does not own, or a state
     * with no installed sprite: {@link FlowerPhenology#state} never returns one, so null there is a defensive answer).
     */
    public static String modelId(Flower f, State s) {
        if (!small(f) || s == State.BLOOM) return null;
        if (s == State.BUD && !FlowerPhenology.INSTALLED.hasBud(f)) return null;
        if (s == State.SEED && (f.seed == FlowerPhenology.Seed.NONE || !FlowerPhenology.INSTALLED.hasSeed(f))) return null;
        return NS + f.blockId + "_" + s.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The texture id a state is drawn from; BLOOM is the vanilla flower sprite {@code minecraft:block/<id>}. */
    public static String textureId(Flower f, State s) {
        return switch (s) {
            case BLOOM -> "minecraft:block/" + f.blockId;
            case DORMANT -> "realistic_worldgen:block/" + switch (f.dormant) {
                case ROSETTE -> "dormant_rosette";
                case BULB -> "dormant_bulb";
                case STALKS -> "dormant_stalks";
                default -> throw new IllegalArgumentException(f + " has no small dormant sprite");
            };
            case BUD -> "realistic_worldgen:block/bud_" + f.blockId;
            case SEED -> "realistic_worldgen:block/seed_" + f.blockId;
        };
    }

    /** Every extra model the wrapper loads, in a fixed order: a dormant model per small flower, plus its installed bud and seed. */
    public static List<Model> models() {
        List<Model> out = new ArrayList<>();
        for (Flower f : Flower.values()) {
            if (!small(f)) continue;
            out.add(new Model(f, State.DORMANT));
            if (FlowerPhenology.INSTALLED.hasBud(f)) out.add(new Model(f, State.BUD));
            if (f.seed != FlowerPhenology.Seed.NONE && FlowerPhenology.INSTALLED.hasSeed(f)) out.add(new Model(f, State.SEED));
        }
        return out;
    }

    /**
     * The display state of a small flower at a position's local state: exactly {@link FlowerPhenology#state} with the installed
     * sprites, so the model and the remesh key agree (a null local, a client with no season window, keeps the vanilla bloom).
     */
    public static State choose(Flower f, SeasonLocal.Local l, double hash) {
        if (!wrapped(f) || l == null) return State.BLOOM;
        return FlowerPhenology.state(f, l, hash);
    }

    /** The model of a position, or null for the block's own: the whole display-to-model mapping in one pure call. */
    public static String modelAt(Flower f, SeasonLocal.Local l, int x, int y, int z) {
        return modelId(f, choose(f, l, FlowerPhenology.hash(x, y, z)));
    }

    /**
     * The geometry key of a wrapped flower: always null. The model varies with the position (its state comes from the field at
     * the block), so the renderer must never share one cached mesh per block state (SEASONS 4.4, advisor edit 13).
     */
    public static Object geometryKey() {
        return null;
    }

    // ---- SN-11b: tall plants, flowerbeds, snowlogged plant parts

    /** A model placed with a rotation about Y in degrees (0, 90, 180 or 270): what a flowerbed cluster needs. */
    public record Part(String id, int yaw) {
        /** The model-manager key name, unique per id and rotation. */
        public String keyName() { return "season_part_" + id.substring(id.lastIndexOf('/') + 1) + "_r" + yaw; }
        /** The resource-relative model path under {@code models/}, e.g. {@code block/season/lilac_dormant_top.json}. */
        public String resource() { return id.substring(id.indexOf(':') + 1) + ".json"; }
    }

    /** The rotation a facing needs, like vanilla's blockstate {@code y}: north 0, east 90, south 180, west 270. */
    public static int yawOf(String facing) {
        return switch (facing) {
            case "north" -> 0;
            case "east" -> 90;
            case "south" -> 180;
            case "west" -> 270;
            default -> throw new IllegalArgumentException("not a horizontal facing: " + facing);
        };
    }

    /** The four rotations a flowerbed cluster is loaded with. */
    public static final int[] YAWS = {0, 90, 180, 270};

    /** The id of a tall plant's half model in a state, or null when that half keeps the block's own (a bud or seed only changes the head). */
    public static String tallModelId(Flower f, State s, boolean upper) {
        if (!tallPlant(f) || s == State.BLOOM) return null;
        String half = upper ? "top" : "bottom";
        return switch (s) {
            case DORMANT -> NS + f.blockId + "_dormant_" + half;
            case BUD -> upper && FlowerPhenology.INSTALLED.hasBud(f) ? NS + f.blockId + "_bud_top" : null;
            case SEED -> upper && f.seed != FlowerPhenology.Seed.NONE && FlowerPhenology.INSTALLED.hasSeed(f) ? NS + f.blockId + "_seed_top" : null;
            case BLOOM -> null;
        };
    }

    /** The texture a tall half model draws; BLOOM is the vanilla half sprite. */
    public static String tallTextureId(Flower f, State s, boolean upper) {
        String half = upper ? "top" : "bottom";
        return switch (s) {
            case BLOOM -> "minecraft:block/" + f.blockId + "_" + half;
            case DORMANT -> "realistic_worldgen:block/" + (f.dormant == FlowerPhenology.Dormant.SHRUB ? "dormant_shrub_" : "dormant_stalk_tall_") + half;
            case BUD -> "realistic_worldgen:block/bud_" + f.blockId + "_top";
            case SEED -> "realistic_worldgen:block/seed_" + f.blockId + "_top";
        };
    }

    /** The id of one flowerbed cluster in the dormant state, e.g. {@code realistic_worldgen:block/season/pink_petals_dormant_2}. */
    public static String bedModelId(Flower f, int cluster) {
        if (!bed(f)) return null;
        if (cluster < 1 || cluster > 4) throw new IllegalArgumentException("cluster " + cluster);
        return NS + f.blockId + "_dormant_" + cluster;
    }

    /** The dormant leaves texture of a flowerbed. */
    public static String bedTextureId(Flower f) {
        return "realistic_worldgen:block/" + (f.dormant == FlowerPhenology.Dormant.PETALS_LEAVES ? "dormant_petals_leaves" : "dormant_wildflowers_leaves");
    }

    /**
     * Every model part the SN-11b wrappers can emit, in a fixed order: the tall halves in every non-bloom state that changes
     * them, and the four clusters of each flowerbed in each of the four rotations.
     */
    public static List<Part> parts() {
        List<Part> out = new ArrayList<>();
        for (Flower f : Flower.values()) {
            if (tallPlant(f)) {
                for (State s : State.values()) {
                    for (boolean upper : new boolean[] {false, true}) {
                        String id = tallModelId(f, s, upper);
                        if (id != null) out.add(new Part(id, 0));
                    }
                }
            } else if (bed(f)) {
                for (int c = 1; c <= 4; c++) for (int yaw : YAWS) out.add(new Part(bedModelId(f, c), yaw));
            }
        }
        return out;
    }

    /**
     * What a wrapped plant block emits in a display state, as model parts: empty when the block keeps its own model (BLOOM, or
     * a tall half the state does not change), one part for a small flower or a tall half, and the clusters 1 to {@code amount}
     * of a flowerbed, each rotated to the block's facing (vanilla's blockstate shows cluster n for every amount of n or more).
     * {@code upper} is the half of a tall plant; {@code amount} and {@code facing} are those of a flowerbed.
     */
    public static List<Part> plantParts(Flower f, State s, boolean upper, int amount, String facing) {
        if (f == null || s == State.BLOOM) return List.of();
        if (small(f)) {
            String id = modelId(f, s);
            return id == null ? List.of() : List.of(new Part(id, 0));
        }
        if (tallPlant(f)) {
            String id = tallModelId(f, s, upper);
            return id == null ? List.of() : List.of(new Part(id, 0));
        }
        if (bed(f)) {
            if (s != State.DORMANT) return List.of();   // a flowerbed has no bud or seed sprite
            List<Part> out = new ArrayList<>();
            int yaw = yawOf(facing);
            for (int c = 1; c <= Math.max(1, Math.min(4, amount)); c++) out.add(new Part(bedModelId(f, c), yaw));
            return out;
        }
        return List.of();
    }

    /** The model of the snow part of a snowlogged block: vanilla's snow heights, or the mod's powder heights (its blockstate). */
    public static String snowModelId(boolean powder, int layers) {
        if (layers < 1 || layers > (powder ? 16 : 8)) throw new IllegalArgumentException("layers " + layers);
        if (!powder) return layers == 8 ? "minecraft:block/snow_block" : "minecraft:block/snow_height" + 2 * layers;
        return "realistic_worldgen:block/powder_snow_height" + Math.min(16, 2 * layers);
    }

    /**
     * The snow part a snowlogged half draws, or null when it draws none: the lower half draws {@link #snowModelId}; the upper
     * half of a tall pair draws only the powder above the lower half's 8 layers (layers 9 to 16: height {@code 2 (layers - 8)}).
     */
    public static String snowPartId(boolean powder, int layers, boolean upper) {
        if (!upper) return snowModelId(powder, layers);
        if (!powder || layers <= 8) return null;
        return snowModelId(true, layers - 8);
    }

    /** Every distinct snow-part model of {@link #snowModelId}. */
    public static List<String> snowModels() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (int l = 1; l <= 8; l++) out.add(snowModelId(false, l));
        for (int l = 1; l <= 16; l++) out.add(snowModelId(true, l));
        return new ArrayList<>(out);
    }
}
