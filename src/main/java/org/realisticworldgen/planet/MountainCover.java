package org.realisticworldgen.planet;

/** Terrain-supported mountain substrate and retention of cover supplied by existing snow/ice owners.
 * The thresholds are surface-description controls, not an additional snow or vegetation simulation. */
public final class MountainCover {
    private MountainCover() {}
    public enum Kind {GRASS,STONY,ROCK,SNOW,ICE}
    public record Result(Kind ground,int soilBlocks,boolean snowSupported) {}

    /** Ordinary dry mountain ground only. River margins, sand bodies and low-relief plains retain their owners. */
    public static boolean eligible(double height,double sea,double relief,double water,double channelDistance,double sand) {
        return Double.isFinite(height)&&Double.isFinite(relief)&&water==Double.NEGATIVE_INFINITY
                &&height>=sea+Glaciers.SOURCE_ABOVE&&relief>=Glaciers.SOURCE_RELIEF
                &&channelDistance>=RiverNetwork.BANK_REACH&&sand<=0;
    }

    /** Gradient magnitude from the existing samples four metres either side of the column. */
    public static double slope(double west,double east,double north,double south) {
        if(!Double.isFinite(west)||!Double.isFinite(east)||!Double.isFinite(north)||!Double.isFinite(south))
            throw new IllegalArgumentException("invalid mountain slope samples");
        return StrictMath.hypot(east-west,south-north)/8;
    }

    /** Slopes are rise/run; concavities are the four-neighbor mean at 4m/8m minus the centre height.
     * Talus and deposit are the existing transported-material fields, in metres. No seed or noise is used. */
    public static Result evaluate(double temperature,double moisture,double uplift,double slope,
                                  double concave4,double concave8,double talus,double deposit) {
        if(!Double.isFinite(temperature)||!Double.isFinite(moisture)||!Double.isFinite(uplift)
                ||!Double.isFinite(slope)||slope<0||!Double.isFinite(concave4)||!Double.isFinite(concave8)
                ||!Double.isFinite(talus)||!Double.isFinite(deposit))throw new IllegalArgumentException("invalid mountain cover inputs");
        // Reuse the surface pass's crest/apron scales. Sheltered benches can retain existing snow;
        // a steep convex face cannot. This never creates snow or converts a cold patch into a glacier.
        boolean crest=slope>.7&&concave4<0&&concave8< -1.6;
        boolean snow=temperature<=Glaciers.ELA+Glaciers.MELT_SPAN&&moisture>Glaciers.SNOW_GONE
                &&slope<.9&&!crest;
        double hold=Soil.holdingSlope(temperature,moisture,uplift);
        if(slope>=hold||crest)return new Result(Kind.ROCK,0,snow);
        double apron=Math.max(0,talus)/4*Math.max(0,concave8)/1.2;
        if(slope<.9&&apron>=1)return new Result(Kind.STONY,0,snow);
        int depth=Math.max(1,(int)Math.round(Soil.depth(slope,temperature,moisture,uplift)));
        if(concave8>1&&slope>.12&&slope<.7)depth=Math.max(depth,3);
        if(deposit>1&&slope<.2)depth=Math.max(depth,4);
        // Rooted humid flanks keep their soil above the loose-grit angle; the stony margin
        // follows the same climate-dependent holding limit as the rock exposure above.
        boolean stony=temperature<=Glaciers.ELA||moisture<.28||slope>=hold-.15||apron>.4;
        return new Result(stony?Kind.STONY:Kind.GRASS,stony?Math.min(depth,2):depth,snow);
    }

    /** Existing glacier cover is authoritative, including advected ice below the local snowline.
     * Other frozen cover must already exist and have terrain support; this method supplies no amount. */
    public static Kind visible(Result substrate,Kind existingCover,boolean glacierOwned) {
        if((existingCover==Kind.SNOW||existingCover==Kind.ICE)&&(glacierOwned||substrate.snowSupported()))return existingCover;
        return substrate.ground();
    }
}
