package org.realisticworldgen.planet;

/**
 * Immutable effective runoff supplied to the surface-river graph for one half-open clock interval.
 *
 * <p>Rates are block volumes per game tick for every planet cell, after interception, infiltration, storage and phase
 * changes. Those losses belong to the hydrology adapter, not the river router. The complete array makes a dry cell an
 * explicit zero instead of treating missing weather data as dry. The flow model assigns each cell to the first
 * represented channel reach downstream and sums the rates without creating or discarding represented runoff.</p>
 */
public record SurfaceRiverRunoffForcing(long fromTickInclusive,long toTickExclusive,double[] cellRates) {
    public static final double MAX_CELL_RATE=1_000_000;

    public SurfaceRiverRunoffForcing {
        if(fromTickInclusive<0||toTickExclusive<=fromTickInclusive
                ||fromTickInclusive%RiverVolumeRouter.STEP_TICKS!=0
                ||toTickExclusive%RiverVolumeRouter.STEP_TICKS!=0||cellRates==null)
            throw new IllegalArgumentException("invalid surface-runoff interval");
        cellRates=cellRates.clone();
        for(double rate:cellRates)if(!Double.isFinite(rate)||rate<0||rate>MAX_CELL_RATE)
            throw new IllegalArgumentException("invalid effective surface-runoff rate");
    }

    @Override public double[] cellRates(){return cellRates.clone();}
    public int cellCount(){return cellRates.length;}
    public double rate(int cell){return cellRates[cell];}
}
