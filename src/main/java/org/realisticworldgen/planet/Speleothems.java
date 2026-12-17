package org.realisticworldgen.planet;

import java.util.Locale;

/** pkg/speleo. WHICH MINERAL A CAVE'S DRIP LAYS DOWN, from the rock the water went through (docs/NOTES-speleo.md section 3 has the table and the physics).
 *
 *  A speleothem is not a property of a cave but of the water in it: calcite from water that has dissolved limestone, gypsum from water that has dissolved
 *  an evaporite, opal from water that has dissolved a little sandstone, and, where the water went through an ore body, the oxide or carbonate of the
 *  ore. A granite, a gneiss, a deepslate, a basalt, a mudstone, a serpentinite gives water almost nothing to lay down, so its caves have no drip
 *  formations at all (they are carved by other means, and this model's solution caves are not in them). Vanilla's pointed dripstone is the dripstone
 *  cave biome's, and sulfur has its own formations: neither is laid here.
 *
 *  Pure functions of a lithology unit or a deposit type; the block that draws each family is the fabric side's ({@code SpeleoContent}). */
public final class Speleothems {
    private Speleothems() {}

    /** The families of drip formation. The ordinal is not stored anywhere. */
    public enum Family {
        /** Calcium carbonate: limestone, karst and dolomite hosts; white to cream, with amber banding. Soda straws, stalactites, stalagmites, columns. */
        CALCITE(true),
        /** Calcium sulfate: gypsum and anhydrite hosts (anhydrite hydrates to gypsum wherever water reaches it); white, cool, fibrous. */
        GYPSUM(true),
        /** Salt: halite hosts; the mod's pointed halite. */
        HALITE(false),
        /** Silica: sandstone and red sandstone hosts; small, thin, milky. */
        OPAL(false),
        /** Hydrated iron oxide: inside an iron deposit; rust-brown, chunky. */
        LIMONITE(true),
        /** Copper carbonate: inside a copper deposit; banded green knobs with azurite. */
        MALACHITE(false);
        /** Whether a column grows in this family (a stalactite and stalagmite that meet fuse): needs a lot of water over a long time. */
        public final boolean column;
        Family(boolean column) {this.column=column;}
        public String id() {return name().toLowerCase(Locale.ROOT);}
        /** The share of the usual chance of a formation in a column of this family (CaveDecorDials). */
        public double density() {
            return switch(this) {
                case CALCITE->CaveDecorDials.DENSITY_CALCITE;case GYPSUM->CaveDecorDials.DENSITY_GYPSUM;case HALITE->CaveDecorDials.DENSITY_HALITE;
                case OPAL->CaveDecorDials.DENSITY_OPAL;case LIMONITE->CaveDecorDials.DENSITY_LIMONITE;case MALACHITE->CaveDecorDials.DENSITY_MALACHITE;
            };
        }
        /** The share of the usual longest formation. */
        public double length() {
            return switch(this) {
                case CALCITE->CaveDecorDials.LENGTH_CALCITE;case GYPSUM->CaveDecorDials.LENGTH_GYPSUM;case HALITE->CaveDecorDials.LENGTH_HALITE;
                case OPAL->CaveDecorDials.LENGTH_OPAL;case LIMONITE->CaveDecorDials.LENGTH_LIMONITE;case MALACHITE->CaveDecorDials.LENGTH_MALACHITE;
            };
        }
        /** How much mineral the water of a passage carries for this family, 0 to 1, from the share of the rock over its roof that dissolves
         *  ({@code CaveEnvironment.Seg#carbonate}: every soluble unit counts) and whether the cell is in an ore body. */
        public double supply(double soluble) {
            return switch(this) {
                case CALCITE,GYPSUM,HALITE->soluble;
                // silica dissolves orders of magnitude slower than lime: only where the water has had no lime to dissolve first
                case OPAL->(1-soluble)*CaveDecorDials.SILICA_SUPPLY;
                case LIMONITE,MALACHITE->CaveDecorDials.ORE_SUPPLY;
            };
        }
    }

    /** The family of the rock at a cell, or null: the rock does not give its water anything to lay down. */
    public static Family of(Lithology.Unit unit) {
        return switch(unit) {
            case LIMESTONE,KARST,DOLOMITE->Family.CALCITE;
            case GYPSUM,ANHYDRITE->Family.GYPSUM;
            case HALITE->Family.HALITE;
            case SANDSTONE,RED_SANDSTONE->Family.OPAL;
            case GRANITE,DIORITE,ANDESITE,GNEISS,DEEPSLATE,BASALT,DOLERITE,TUFF,BRECCIA,MUDSTONE,CINNABAR,GREYWACKE,SERPENTINITE,PERIDOTITE->null;
        };
    }

    /** A cell of a body that is rock-and-ore (NO-4: AMBER, a resin in a gap of a coal seam, is a gap here as it always was). */
    private static boolean present(Deposits.Part p) {return p!=Deposits.Part.NONE&&p!=Deposits.Part.AMBER;}

    /** THE MINERAL OF A COLUMN'S DRIP, from the planet model alone: the ore body the roof is in (a part of a copper or iron deposit within {@link CaveDecorDials#ORE_REACH} blocks over
     *  the roof), else the rock at the roof; and where the roof rock gives the water nothing (a mudstone or granite parting, which is no source of lime) or only a little silica (a sandstone),
     *  the first SOLUBLE bed over it, up to {@code capY}: the water that drips through a sandstone or a shale roof came down through the limestone, gypsum or salt over it, and it lays that
     *  down, so a limestone cave capped by a shale bed is a calcite cave and a granite cave under no soluble rock is bare. {@code ores} are the deposits that reach the chunk (or null). */
    public static Family at(Lithology.Profile profile,java.util.List<Deposit> ores,int x,int z,int roofY,int capY) {
        if(ores!=null) for(var d:ores) for(int dy=0;dy<=CaveDecorDials.ORE_REACH;dy++)
            if(present(d.part(x,roofY+dy,z))) {var f=of(d.type);if(f!=null) return f;}
        var f=of(profile.at(roofY));
        if(f!=null&&f!=Family.OPAL) return f;
        for(int y=roofY+1;y<=capY;y+=3) {
            var u=profile.at(y);
            if(SolubleBeds.soluble(u)) return of(u);
        }
        return f;
    }

    /** The family of the ore body a cell is in: copper's oxidised carbonates, iron's hydrated oxide. Null for the other ores, which make no drip formation here. */
    public static Family of(Deposits.Type type) {
        if(type.ore==null) return null;
        return switch(type.ore) {
            case COPPER->Family.MALACHITE;
            case IRON->Family.LIMONITE;
            default->null;
        };
    }
}
