package org.realisticworldgen.planet;

/** Pure annual deciduous-canopy state. Block ownership and loaded-chunk projection are separate concerns. */
public final class SeasonalCanopyPhenology {
    public enum Appearance {ORIGINAL,YELLOW,ORANGE,RED,BARE}
    private SeasonalCanopyPhenology() {}

    public static Appearance appearance(float localSeason,double deciduousness) {
        if(!Float.isFinite(localSeason)||!Double.isFinite(deciduousness))
            throw new IllegalArgumentException("invalid seasonal canopy input");
        double strength=Math.clamp(deciduousness,0,1);
        if(strength<.2)return Appearance.ORIGINAL;
        float autumn=Year.autumn(localSeason),winter=Year.winter(localSeason);
        if(winter>.55F&&strength>.45)return Appearance.BARE;
        double turn=autumn*strength;
        if(turn>.68)return Appearance.RED;
        if(turn>.42)return Appearance.ORANGE;
        if(turn>.25)return Appearance.YELLOW;
        return Appearance.ORIGINAL;
    }
}
