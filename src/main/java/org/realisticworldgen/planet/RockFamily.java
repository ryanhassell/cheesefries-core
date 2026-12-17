package org.realisticworldgen.planet;

import java.util.Locale;

/** Optional material interpretation of the existing beds; does not change terrain or sediment routing. */
public enum RockFamily {
    GRANITE(false), DIORITE(false), ANDESITE(false), BASALT(false), TUFF(false),
    DEEPSLATE(false), CALCITE(false), LIMESTONE(true), MARBLE(true), SLATE(true),
    SHALE(true), GNEISS(true), DOLERITE(true), BRECCIA(true);

    public final boolean newRock;
    RockFamily(boolean newRock) {this.newRock=newRock;}
    public String id() {return name().toLowerCase(Locale.ROOT);}

    /** Whether a bed takes its unit's named rock or the original vanilla stone. R246: by the district's facies, bed by
     *  bed, and by climate for mudstone (terracotta only where it is oxidised), rather than alternating every whole
     *  package, which doubled the stripes on every face; both blocks still stand as a regional bedrock somewhere. */
    public static boolean expandedBed(Lithology.Profile profile,double y) {
        return profile.expanded(y);
    }
    public static RockFamily original(Lithology.Unit unit) {
        return switch(unit) {
            case LIMESTONE,KARST->CALCITE;
            case DOLERITE,BRECCIA->BASALT;
            case GNEISS,MUDSTONE,SANDSTONE,RED_SANDSTONE,CINNABAR,GREYWACKE,SERPENTINITE,PERIDOTITE,GYPSUM,ANHYDRITE,HALITE,DOLOMITE->null;
            default->of(unit,Geology.Province.CRATON);
        };
    }

    /** Marble and slate occupy ordered interbeds in the deformed belt, not random surface patches. */
    public static RockFamily of(Lithology.Unit unit,Geology.Province province) {
        return switch(unit) {
            case GRANITE->GRANITE;
            case DIORITE->province==Geology.Province.METAMORPHIC?MARBLE:DIORITE;
            case ANDESITE->ANDESITE;
            case GNEISS->GNEISS;
            case DEEPSLATE->province==Geology.Province.METAMORPHIC?SLATE:DEEPSLATE;
            case BASALT->BASALT;
            case DOLERITE->DOLERITE;
            case TUFF->TUFF;
            case BRECCIA->BRECCIA;
            case LIMESTONE->LIMESTONE;
            case KARST->CALCITE;
            case MUDSTONE->SHALE;
            // Mixed detritus and mercury districts retain ordinary gravel, not valuable mineral gravel.
            case SANDSTONE,RED_SANDSTONE,CINNABAR,GREYWACKE->null;
            // R393. An ophiolite's two rocks are already blocks of their own: there is no second, expanded serpentinite
            // to alternate with, and an ultramafic body has no family to have a facies of.
            case SERPENTINITE,PERIDOTITE->null;
            // pkg/rock. The evaporites and dolomite already use natural geological blocks (gypsum, halite and limestone): one
            // block for each material interpretation, so no second expanded rock to alternate with.
            case GYPSUM,ANHYDRITE,HALITE,DOLOMITE->null;
        };
    }
}
