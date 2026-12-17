package org.realisticworldgen.planet;

/** A tiny canopy bucket: rain fills leaf storage before delayed throughfall reaches the understory. */
public final class CanopyInterception {
    private CanopyInterception() {}
    public record State(double storage,double throughfall,double released) {}

    /** Advance one tick. Rain is the authoritative local intensity when available; cover is sampled actual leaves. */
    public static State step(double previous,double rain,double cover) {
        cover=Math.clamp(cover,0,1);rain=Math.clamp(rain,0,1);
        if(cover<=0) return new State(0,0,0);
        double storage=Math.clamp(previous,0,1);
        double supplied=rain*.0040;
        double filled=storage+supplied;
        double overflow=Math.max(0,filled-1);
        filled=Math.min(1,filled);
        // A saturated crown drains quickly; its last held water leaves slowly, producing the sparse post-rain tail.
        double drain=Math.min(filled,.00035+.00465*filled*filled*filled);
        storage=filled-drain;
        double released=drain+overflow;
        double throughfall=cover*Math.clamp(released/.0050,0,1);
        return new State(storage,throughfall,released);
    }

    /** Whether rain reaches a surface column: local authority uses actual roof exposure; fallback keeps vanilla. */
    public static boolean reachesSurface(boolean localWeather,double localRain,boolean vanillaRaining,
                                         int blockingTop,int surfaceTop) {
        return localWeather?localRain>.04&&blockingTop<=surfaceTop:vanillaRaining;
    }
}
