package org.realisticworldgen.planet;

/**
 * Natural surface runoff in cubic metres per year, before any cave capture. The field is shared by cave growth
 * and karst transfer accounting. It is independent of Drainage's dimensionless channel-shaping accumulation.
 * The existing cave solver's precipitation, evaporation, recharge and closed-cell rules are preserved exactly.
 */
public final class SurfaceRunoff {
    private final double[] flow;

    private SurfaceRunoff(PlanetModel model) {
        var beds=SolubleBeds.of(model);var table=WaterTable.of(model);
        int n=model.grid.count;flow=new double[n];
        double width=model.config.cellWidth(),area=width*width;
        for(int i=0;i<n;i++) {
            if(!beds.land(i))continue;
            double rain=WaterTable.rain(model.moisture(i));
            double pet=WaterTable.potentialEvaporation(model.temperature(i));
            double evaporated=rain<=0?0:rain*pet/Math.sqrt(rain*rain+pet*pet);
            flow[i]=Math.max(0,rain-evaporated-table.recharge(i))*.001*area;
        }
        int[] downstreamFirst=model.drainage.floodOrder();
        for(int k=n-1;k>=0;k--) {
            int cell=downstreamFirst[k],to=model.drainage.downstream(cell);
            if(to>=0&&!model.drainage.closed(cell))flow[to]+=flow[cell];
        }
    }

    public static SurfaceRunoff of(PlanetModel model) {
        var held=model.derived(SurfaceRunoff.class);
        return held!=null?held:model.derive(SurfaceRunoff.class,new SurfaceRunoff(model));
    }

    public double flowM3PerYear(int cell){return flow[cell];}
    /** Owned copy for whole-forest immutable accounting; no consumer can mutate the source authority. */
    public double[] copyFlowM3PerYear(){return flow.clone();}
    public int cellCount(){return flow.length;}
    public long bytes(){return 8L*flow.length;}
}
