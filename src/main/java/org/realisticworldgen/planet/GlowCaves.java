package org.realisticworldgen.planet;

/** Luminescent Caves: the glow-worm habitat along a carved cave river (R198, R200).
 *
 *  This used to be a noise REGION that carved nothing -- a biome laid along the low contours of a warped noise,
 *  with a decoration pass that filled the floor of every cave void inside it with water. That is what was
 *  reported from play as a floor of water across the whole cave. The habitat now follows the passages
 *  {@link CaveRivers} actually cuts, so there is no Luminescent Cave without the river that made it, and no
 *  water in it but that river's own.
 *
 *  Pure Java: the generator's decoration and the offline report read the same rule. */
public final class GlowCaves {
    private GlowCaves() {}
    /** Glow-worms want humid, temperate air: never frozen, never baked, never dry. */
    public static boolean climate(double surface,double temperature,double moisture,int sea) {
        return surface>=sea-4&&temperature>-.45&&temperature<.9&&moisture>=.35;
    }
    /** R200. The chance that an open ceiling block at (x,y,z) over this column carries a colony.
     *
     *  A glow-worm hangs its threads where its prey rises, and its prey is the insects hatching off still water, so
     *  the density is highest directly over the river and falls off across the bank. It shuns daylight, so it thins
     *  toward the mouth, a shaft or a cenote over the first fifty blocks of arc. And a real grotto is not an even
     *  coat: colonies bunch where the air is stillest, so a block-scale cluster field breaks the ceiling into dense
     *  galaxies and dark gaps, which is also what keeps the passage dark enough for the glow to BE the light rather
     *  than a lamp. Nothing hangs within three blocks of the water, so there is headroom to see the ceiling. */
    public static double colony(CaveRivers.Column column,long seed,int x,int y,int z) {
        if(column==null||y-column.level<3) return 0;
        double daylight=Noise.smooth(Noise.clamp((column.entrance-10)/50,0,1));
        double cluster=Noise.smooth(Noise.clamp(.45+1.3*Noise.value(seed^0x610A11C0L,x/23.,y/17.,z/23.),0,1));
        return .34*column.overWater()*daylight*cluster;
    }

    /** A colony under the exact roof of a sheltered, humid river-lake chamber. No water is added by decoration. */
    public static double lakeColony(PlanetModel model,RiverCaveFeatures features,int x,int y,int z) {
        if(features.code(x,y,z)!=RiverCaveFeatures.Block.AIR
                ||features.code(x,y+1,z)!=RiverCaveFeatures.Block.SHELL||!features.glowHabitat(x,y+1,z)) return 0;
        var body=features.bodyAt(x,y,z);
        if(body==null||body.type()!=RiverCaveFeatures.Type.LAKE_CHAMBER||y-body.head()<4) return 0;
        var sample=model.column(x,z);
        if(!climate(sample.height(),sample.temperature(),sample.moisture(),model.config.seaLevel())) return 0;
        double cluster=Noise.smooth(Noise.clamp(.45+1.3*Noise.value(model.seed^0x610A11C0L,x/23.,y/17.,z/23.),0,1));
        double overWater=features.code(x,body.head(),z)==RiverCaveFeatures.Block.WATER?1:.35;
        return .28*overWater*cluster;
    }
}
