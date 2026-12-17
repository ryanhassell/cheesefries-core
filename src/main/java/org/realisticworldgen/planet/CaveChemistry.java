package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** L6 host and deep-source availability, expressed as dimensionless potentials, not aqueous concentrations. */
public final class CaveChemistry {
    public record Availability(double carbonate,double sulfate,double chloride,double silica,double iron,double acidSource) {}
    private static final int SOURCE_REACH=384;
    private final PlanetModel model;
    private final Map<Long,List<DeepCaveSources.Source>> sourceBins=new HashMap<>();

    public static CaveChemistry of(PlanetModel model) {
        var held=model.derived(CaveChemistry.class);
        return held!=null?held:model.derive(CaveChemistry.class,new CaveChemistry(model));
    }

    private CaveChemistry(PlanetModel model) {
        this.model=model;
        for(var source:DeepCaveSources.of(model).sources()) {
            int x=(int)Math.floor(source.x()/SOURCE_REACH),z=(int)Math.floor(source.z()/SOURCE_REACH);
            sourceBins.computeIfAbsent(key(x,z),unused->new ArrayList<>()).add(source);
        }
    }

    public Availability at(double x,double axisY,double z,double roofY,double groundY) {
        var profile=model.lithology.profile(x,z);
        int samples=0,carbonate=0,sulfate=0,salt=0,silica=0,iron=0;
        double top=Math.min(groundY,roofY+48);
        // Recharge acquires minerals from rock above the roof, not from the modeled void beneath it.
        for(double y=roofY+1;y<=top;y+=3) {
            samples++;
            var unit=profile.at(y);
            var species=SolubleBeds.species(unit);
            if(species==SolubleBeds.Species.CARBONATE) carbonate++;
            if(species==SolubleBeds.Species.SULFATE) sulfate++;
            if(species==SolubleBeds.Species.SALT) salt++;
            if(unit==Lithology.Unit.SANDSTONE||unit==Lithology.Unit.RED_SANDSTONE
                    ||unit==Lithology.Unit.GREYWACKE||unit==Lithology.Unit.GRANITE) silica++;
            // A host potential only. Actual ore-fed formations still require an independently modeled deposit.
            if(unit==Lithology.Unit.BASALT||unit==Lithology.Unit.DOLERITE||unit==Lithology.Unit.BRECCIA) iron++;
        }
        double divisor=Math.max(1,samples),acid=0;
        int bx=(int)Math.floor(x/SOURCE_REACH),bz=(int)Math.floor(z/SOURCE_REACH);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            var nearby=sourceBins.get(key(bx+dx,bz+dz));
            if(nearby==null) continue;
            for(var source:nearby) {
                double horizontal=Math.hypot(x-source.x(),z-source.z());
                double distance=Math.hypot(horizontal,(axisY-source.y())*.35);
                acid=Math.max(acid,source.dissolutionPotential()*Noise.clamp(1-distance/SOURCE_REACH,0,1));
            }
        }
        return new Availability(carbonate/divisor,sulfate/divisor,salt/divisor,silica/divisor,iron/divisor,acid);
    }

    private static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
}
