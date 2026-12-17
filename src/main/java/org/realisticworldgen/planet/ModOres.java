package org.realisticworldgen.planet;

/** NO-3 (NEW-ORES 3.1): the mod ores of {@link Deposits.Ore}, tin to anthracite, as pure data. Their behaviour (the vanilla stone
 *  ore a block copies, experience, light, tool tier) is the importer's generated {@link HostOreTable#MOD_ORES}; this class keys it
 *  by {@link Deposits.Ore} and says what a mod ore is NOT: it has no stone or deepslate block, no promoted fallback and no
 *  guaranteed body ({@link HostOres#id} reads the table alone). Lignite and anthracite have no row until NO-6. */
public final class ModOres {
    private ModOres() {}

    /** The mod ores, in enum order. */
    public static java.util.List<Deposits.Ore> all() {
        var l=new java.util.ArrayList<Deposits.Ore>();
        for(var o:Deposits.Ore.values()) if(!o.isOriginal()) l.add(o);
        return l;
    }

    /** The behaviour row of a mod ore, or null for an original ore and for an ore (lignite, anthracite) whose pairs a later card adds. */
    public static HostOreTable.ModOre of(Deposits.Ore ore) {
        for(var m:HostOreTable.MOD_ORES) if(m.ore().equals(ore.id())) return m;
        return null;
    }

    /** The vanilla ore whose block properties and loot shape the mod ore copies: iron for metals, diamond for gems. */
    public static String parent(Deposits.Ore ore) {var m=of(ore);return m==null?null:m.parent();}
    /** Block light of the ore (fluorite 3, uranium 5), 0 for the rest. */
    public static int light(Deposits.Ore ore) {var m=of(ore);return m==null?0:m.light();}
}
