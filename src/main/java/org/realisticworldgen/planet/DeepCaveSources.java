package org.realisticworldgen.planet;

import java.util.*;

/** Deep, fault-fed hot fluid capable of dissolving carbonate without a surface-stream sink. */
public final class DeepCaveSources {
    /**
     * dissolutionPotential combines the modeled heat and vent district into a geomorphic siting proxy. It is not a
     * simulated pH, dissolved-gas concentration, or claim about a particular acid's chemistry.
     */
    public record Source(long id,int cell,int edge,double x,double z,double y,double head,double heat,double district,
                         double dissolutionPotential,
                         SulfurFlats.Source heatSource,double axisX,double axisZ,Lithology.Unit host) {}
    private static final long SALT=0xA10A11DEEFL;
    private final List<Source> sources;
    public static DeepCaveSources of(PlanetModel model) {return model.deriveOnce(DeepCaveSources.class,()->new DeepCaveSources(model));}
    private DeepCaveSources(PlanetModel model) {
        var candidates=new ArrayList<Source>();var heatCache=new HashMap<Integer,double[]>();var table=WaterTable.of(model);var beds=SolubleBeds.of(model);
        var structure=Structure.of(model);
        for(int cell=0;cell<model.grid.count;cell++) {
            if(model.height(cell)<=model.config.seaLevel()) continue;
            var fabric=structure.faultAtCell(cell);if(!fabric.faulted()) continue;
            int edge=fabric.faultEdge();
            double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
            double[] hot=SulfurFlats.heat(model,cell,heatCache);double district=model.fumaroles.district(model.grid.face(cell),model.grid.u(cell),model.grid.v(cell));
            if(hot[0]<SulfurFlats.HEAT_BAR||district<SulfurFlats.DISTRICT_BAR) continue;
            double head=table.headAt(p[0],p[1]);
            if(!Double.isFinite(head)) continue;
            double ground=model.height(cell),target=Math.max(PlanetModel.MIN_TERRAIN_Y+12,Math.min(ground-38,head-10));
            int chosen=-1;double y=0,best=Double.POSITIVE_INFINITY;
            for(int k=0;k<beds.packages(cell);k++) if(beds.packageSpecies(cell,k)==SolubleBeds.Species.CARBONATE&&beds.packageHigh(cell,k)-beds.packageLow(cell,k)>=18) {
                double q=Math.clamp(target,beds.packageLow(cell,k)+5.,beds.packageHigh(cell,k)-5.),d=Math.abs(q-target);if(d<best){best=d;chosen=k;y=q;}
            }
            if(chosen<0||y>ground-30)continue;var host=beds.packageUnit(cell,chosen);
            double ax=fabric.faultX(),az=fabric.faultZ();
            double dissolutionPotential=hot[0]*Noise.clamp(.55+.45*district,0,1);
            if(dissolutionPotential<.35)continue;
            long id=Noise.mix(model.seed^SALT^(long)cell*0x9E3779B97F4A7C15L);
            candidates.add(new Source(id,cell,edge,p[0],p[1],y,head,hot[0],district,dissolutionPotential,
                    SulfurFlats.Source.values()[(int)hot[1]],ax,az,host));
        }
        candidates.sort(Comparator.comparingDouble((Source s)->-(s.heat*(s.district+.5))).thenComparingInt(Source::cell));
        var kept=new ArrayList<Source>();
        for(var s:candidates) {boolean near=false;for(var q:kept) if(Math.hypot(s.x-q.x,s.z-q.z)<480) {near=true;break;}if(!near&&Noise.unit(s.id)<.32) kept.add(s);}
        sources=List.copyOf(kept);
    }
    public List<Source> sources() {return sources;}
}
