package org.realisticworldgen.planet;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/** THE ONE LOOKUP (ORES-EVERY-ROCK 4.1). Which ore block an ore takes in the rock it replaces, and which ore a block is. Pure
 *  strings over {@link HostOreTable}; the fabric side ({@code HostOreContent}) maps the answers to blocks. Every placer asks
 *  this with the block the ore replaces; none keeps its own stone/deepslate switch.
 *
 *  <p>Stone gives vanilla's {@code minecraft:<ore>_ore}, deepslate {@code minecraft:deepslate_<ore>_ore}, a rock of the table
 *  its host ore, and anything else null (the ore is not laid there). */
public final class HostOres {
    private HostOres() {}
    public static final String STONE="minecraft:stone",DEEPSLATE="minecraft:deepslate";

    private static final Map<Deposits.Ore,Map<String,String>> BY_HOST=new EnumMap<>(Deposits.Ore.class);
    private static final Map<String,Deposits.Ore> ORE_OF=new HashMap<>();
    static {
        for(var ore:Deposits.Ore.values()) {
            BY_HOST.put(ore,new HashMap<>());
            if(ore.isOriginal()) {ORE_OF.put(stoneOre(ore),ore);ORE_OF.put(deepslateOre(ore),ore);}
        }
        for(var row:HostOreTable.ROWS) {
            BY_HOST.get(row.ore()).put(row.hostBlockId(),row.blockId());
            ORE_OF.put(row.blockId(),row.ore());
        }
        // NO-3: a mod ore's pairs, the table alone. The one stone row (garnet, "plain beds of the gneiss unit paint stone") is a table row too.
        for(var row:HostOreTable.MOD_ROWS) {
            var ore=Deposits.Ore.byId(row.ore());
            BY_HOST.get(ore).put(row.hostBlockId(),row.blockId());
            ORE_OF.put(row.blockId(),ore);
        }
    }

    /** {@code minecraft:<ore>_ore}; null for a mod ore, which has no vanilla block (NEW-ORES 3.1). */
    public static String stoneOre(Deposits.Ore ore) {return ore.isOriginal()?"minecraft:"+ore.id()+"_ore":null;}
    /** {@code minecraft:deepslate_<ore>_ore}; null for a mod ore. */
    public static String deepslateOre(Deposits.Ore ore) {return ore.isOriginal()?"minecraft:deepslate_"+ore.id()+"_ore":null;}

    /** The id of the block that holds {@code ore} in the rock {@code hostBlockId}, or null when the pair is not laid. A mod ore reads the
     *  table only: stone and deepslate give null unless the table has a row for them (garnet's stone row). */
    public static String id(Deposits.Ore ore,String hostBlockId) {
        if(hostBlockId==null) return null;
        if(ore.isOriginal()) {
            if(hostBlockId.equals(STONE)) return stoneOre(ore);
            if(hostBlockId.equals(DEEPSLATE)) return deepslateOre(ore);
        }
        return BY_HOST.get(ore).get(hostBlockId);
    }

    /** The ore a block is, for every ore block (vanilla stone and deepslate, and the table's, the mod ores' included), else null. */
    public static Deposits.Ore oreOf(String blockId) {return blockId==null?null:ORE_OF.get(blockId);}

    /** True for the table's host ores (not vanilla's stone and deepslate ores). */
    public static boolean isHostOre(String blockId) {
        var ore=oreOf(blockId);
        return ore!=null&&!blockId.equals(stoneOre(ore))&&!blockId.equals(deepslateOre(ore));
    }
}
