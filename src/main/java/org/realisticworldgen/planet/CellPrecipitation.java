package org.realisticworldgen.planet;

/** Liquid-equivalent precipitation over one explicit weather interval for one planet cell. */
public record CellPrecipitation(double totalMm,double rainFraction) {
    public CellPrecipitation {
        if(!Double.isFinite(totalMm)||totalMm<0||!Double.isFinite(rainFraction)
                ||rainFraction<0||rainFraction>1)
            throw new IllegalArgumentException("invalid cell precipitation");
        // The phase of a dry interval is deliberately canonical rather than carrying stale weather state.
        if(totalMm==0)rainFraction=0;
    }
    public double liquidMm(){return totalMm*rainFraction;}
    public double snowWaterEquivalentMm(){return totalMm-liquidMm();}
}
