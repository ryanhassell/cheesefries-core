package org.realisticworldgen.planet;

/** Pure ownership and hysteresis policy for transient weather surface frost. */
public final class SurfaceFrostLifecycle {
    private SurfaceFrostLifecycle() {}
    public static final double GROW_AT=.68,MELT_BELOW=.18;
    public enum Action {NONE,GROW,KEEP,MELT}

    /**
     * Decides only the weather system's own state. {@code ownedFrost=false} can never return MELT, which is the mutation
     * boundary preventing weather from removing cave hoar frost, snow, vegetation, or player blocks.
     */
    public static Action decide(boolean ownedFrost,double frostPotential) {
        frostPotential=Noise.clamp(frostPotential,0,1);
        if(ownedFrost)return frostPotential<MELT_BELOW?Action.MELT:Action.KEEP;
        return frostPotential>=GROW_AT?Action.GROW:Action.NONE;
    }

    /** Complete mutation gate for growth: loaded target, exact air, sturdy allowed support, and physical threshold. */
    public static boolean mayPlace(boolean loaded,boolean air,boolean suitableSupport,double frostPotential) {
        return loaded&&air&&suitableSupport&&decide(false,frostPotential)==Action.GROW;
    }
}
