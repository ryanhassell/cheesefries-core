package org.realisticworldgen.planet;

import java.util.Map;
import net.minecraft.util.RandomSource;

/** NO-20. What the five-slot blast furnace makes beside its result, as one pure roll the {@code BlastByproductMixin} calls
 *  one to one (a unit test never runs a mixin, so every decision lives here and the tests read it).
 *
 *  <p>One roll per smelt and at most ONE item from it, because the by-product slot holds one item type: an input with a row
 *  below rolls that row only; an input with no row, with fluorite present, rolls a nugget of the result's metal. On any
 *  ore smelt with fluorite present there is also a {@link #FLUX_SPENT} chance the fluorite is spent. Nothing here ever
 *  stops the furnace: a full slot, or one holding another item, only makes the roll yield nothing (the mixin does not
 *  touch {@code canBurn}). Items are named by their registry id ({@code namespace:path}) so no registry is needed. */
public final class BlastByproducts {
    private BlastByproducts() {}

    public static final String MOD="realistic_worldgen";
    public static final double FLUX_SPENT=0.25;
    public static final double NUGGET_WITH_FLUX=0.50;

    /** A by-product row: the item made, and the chance without and with fluorite. */
    public record Row(String byproduct,double plain,double withFlux) {}
    public static final Row BAUXITE=new Row(MOD+":gallium_nugget",0.25,0.50);
    public static final Row LEAD=new Row(MOD+":silver_nugget",0.10,0.25);
    public static final Row GOLD=new Row(MOD+":silver_nugget",0.10,0.25);
    public static final Row COPPER=new Row(MOD+":silver_nugget",0.03,0.10);

    /** What one smelt adds: {@code byproduct} is an item id or {@code null}; {@code spendFlux} takes one fluorite. */
    public record Outcome(String byproduct,boolean spendFlux) {}
    public static final Outcome NOTHING=new Outcome(null,false);

    /** The result's metal -> its nugget. Gold and copper never reach it (they have rows); the rest do. */
    private static final Map<String,String> NUGGET=Map.of(
            "minecraft:iron_ingot","minecraft:iron_nugget",
            "minecraft:copper_ingot","minecraft:copper_nugget",
            "minecraft:gold_ingot","minecraft:gold_nugget",
            MOD+":tin_ingot",MOD+":tin_nugget",
            MOD+":lead_ingot",MOD+":lead_nugget",
            MOD+":zinc_ingot",MOD+":zinc_nugget",
            MOD+":silver_ingot",MOD+":silver_nugget",
            MOD+":platinum_ingot",MOD+":platinum_nugget");

    /** The path of an id in vanilla's or the mod's namespace, else {@code null} (another mod's item is never touched). */
    static String path(String id) {
        if(id==null) return null;
        int colon=id.indexOf(':');
        var ns=colon<0?"minecraft":id.substring(0,colon);
        var path=colon<0?id:id.substring(colon+1);
        return ns.equals("minecraft")||ns.equals(MOD)?path:null;
    }

    /** The input guard: only a raw ore or an ore block (what a blasting recipe takes) rolls. A smelting-only input that turns
     *  into a nugget (chainmail, an iron tool) is not one. */
    public static boolean isBlastInput(String path) {
        return path!=null&&(path.startsWith("raw_")||path.endsWith("_ore"));
    }

    /** The row of an ore input, or {@code null}. Host-rock ores are named {@code <host>_<metal>_ore}. */
    public static Row rowFor(String path) {
        if(path==null) return null;
        if(path.equals("raw_bauxite")||path.endsWith("bauxite_ore")) return BAUXITE;
        if(path.equals("raw_lead")||path.endsWith("lead_ore")) return LEAD;
        if(path.equals("raw_gold")||path.endsWith("gold_ore")) return GOLD;
        if(path.equals("raw_copper")||path.endsWith("copper_ore")) return COPPER;
        return null;
    }

    /** The nugget of a result's metal, or {@code null} (a gem, coal, scrap). */
    public static String nuggetOf(String resultId) { return resultId==null?null:NUGGET.get(resultId); }

    /** The by-product slot can take {@code id}: empty, or the same item with room. Never a reason to stop smelting. */
    public static boolean roomFor(String id,String slotId,int slotCount,int slotMax) {
        return slotId==null||slotId.isEmpty()||(slotId.equals(id)&&slotCount<slotMax);
    }

    /** One smelt. {@code slotId} is the by-product slot's item ({@code null} or empty when empty). */
    public static Outcome roll(String inputId,String resultId,boolean flux,String slotId,int slotCount,int slotMax,RandomSource random) {
        var path=path(inputId);
        if(!isBlastInput(path)) return NOTHING;
        boolean spend=flux&&random.nextDouble()<FLUX_SPENT;
        var row=rowFor(path);
        String made;double chance;
        if(row!=null) { made=row.byproduct();chance=flux?row.withFlux():row.plain(); }
        else if(flux) { made=nuggetOf(resultId);chance=NUGGET_WITH_FLUX; }
        else return new Outcome(null,false);
        if(made==null||random.nextDouble()>=chance||!roomFor(made,slotId,slotCount,slotMax)) return new Outcome(null,spend);
        return new Outcome(made,spend);
    }
}
