package org.realisticworldgen.planet;

import java.util.*;

/**
 * Pure eligibility for a visible drop beneath an observed cave ceiling.
 *
 * <p>The cave shape and the loaded block reader remain separate authorities. A caller must first prove that the start
 * cell is final modeled cave air and still air in the loaded world. Direct rain additionally needs an open sky and live
 * rain. A seep needs a full, fluid-free loaded roof and a positive modeled source: {@link CaveEnvironment.Seg#drip()}
 * for Solver passages, or the recharge/conductivity siting proxy in {@link CaveDripSources} for another exact cave
 * family. This class does not turn humidity, a biome, or an arbitrary stone ceiling into water.</p>
 */
public final class CaveCeilingDrips {
    public static final int MIN_DROP=2,MAX_DROP=48;
    public enum Kind {RAIN,SEEP}
    public enum Roof {MODELED_ROOF,MODELED_OPENING}
    /** Exact geometry authority that supplied one candidate. */
    public enum Family {SOLVER,RIVER_PASSAGE,RIVER_LAKE,RIVER_FALL,RIVER_HEAD_PIT,MECHANICAL_TALUS,MECHANICAL_CREVICE,HYPOGENE}
    public enum Refusal {NONE,NOT_MODELED_AIR,NOT_LOADED_AIR,NO_IMPACT,SUBMERGED,DRY_OPENING,NO_SEEP_SOURCE,FROZEN_SOURCE,NO_MODELED_ROOF,NO_SOLID_ROOF}

    /** One coherent loaded observation. Strengths are dimensionless source intensities in [0,1]. */
    public record Observation(boolean modeledAir,boolean loadedAir,boolean startFluid,
                              boolean skyOpen,boolean raining,double rainStrength,
                              boolean modeledRoof,boolean roofSolid,boolean roofFluid,double modeledSeep,boolean sourceFrozen,
                              boolean impactKnown,int drop) {
        public Observation {
            if(!Double.isFinite(rainStrength)||rainStrength<0||rainStrength>1
                    ||!Double.isFinite(modeledSeep)||modeledSeep<0||modeledSeep>1)
                throw new IllegalArgumentException("invalid drip source strength");
        }
    }
    public record Decision(Kind kind,double strength,Refusal refusal) {
        public Decision {
            if(!Double.isFinite(strength)||strength<0||strength>1)throw new IllegalArgumentException("invalid drip strength");
            if((kind==null)!=(refusal!=Refusal.NONE)||kind==null&&strength!=0)
                throw new IllegalArgumentException("drip decision disagrees with refusal");
        }
        public boolean accepted(){return kind!=null;}
    }
    /**
     * Exact final modeled cave-air roof candidate. {@code ownerId} is the family body's stable identity where one is
     * exposed; {@code segment} is meaningful only for {@link Family#SOLVER}. Recharge is millimetres/year and rock
     * conductivity metres/day, retained as source evidence rather than treated as a solved drip flow.
     */
    public record Source(int x,int airY,int z,Family family,long ownerId,int segment,double modeledSeep,double temperature,
                         Roof roof,Lithology.Unit roofUnit,double rechargeMmPerYear,double conductivityMetresPerDay,long rank) {
        public Source {
            Objects.requireNonNull(family);Objects.requireNonNull(roof);
            if((family==Family.SOLVER&&segment<0)||!Double.isFinite(modeledSeep)||modeledSeep<0||modeledSeep>1
                    ||!Double.isFinite(temperature)||roof==Roof.MODELED_ROOF&&roofUnit==null
                    ||Double.isFinite(rechargeMmPerYear)&&rechargeMmPerYear<0
                    ||Double.isFinite(conductivityMetresPerDay)&&conductivityMetresPerDay<0)
                throw new IllegalArgumentException("invalid modeled drip source");
        }
        /** Compatibility constructor for focused decision/native tests; production discovery retains full provenance. */
        public Source(int x,int airY,int z,int segment,double modeledSeep,double temperature,Roof roof,long rank) {
            this(x,airY,z,Family.SOLVER,segment,segment,modeledSeep,temperature,roof,
                roof==Roof.MODELED_ROOF?Lithology.Unit.LIMESTONE:null,Double.NaN,Double.NaN,rank);
        }
        public boolean frozen(){return temperature<=Freezing.MOVING_WATER;}
    }

    private CaveCeilingDrips() {}

    public static Decision decide(Observation at) {
        if(!at.modeledAir())return refused(Refusal.NOT_MODELED_AIR);
        if(!at.loadedAir())return refused(Refusal.NOT_LOADED_AIR);
        if(at.startFluid())return refused(Refusal.SUBMERGED);
        if(!at.impactKnown()||at.drop()<MIN_DROP||at.drop()>MAX_DROP)return refused(Refusal.NO_IMPACT);
        if(at.skyOpen()) {
            if(!at.raining()||at.rainStrength()<=0)return refused(Refusal.DRY_OPENING);
            return new Decision(Kind.RAIN,at.rainStrength(),Refusal.NONE);
        }
        if(at.modeledSeep()<=0)return refused(Refusal.NO_SEEP_SOURCE);
        if(at.sourceFrozen())return refused(Refusal.FROZEN_SOURCE);
        if(!at.modeledRoof())return refused(Refusal.NO_MODELED_ROOF);
        if(!at.roofSolid()||at.roofFluid())return refused(Refusal.NO_SOLID_ROOF);
        return new Decision(Kind.SEEP,at.modeledSeep(),Refusal.NONE);
    }
    /**
     * Deterministic source candidates in one aligned chunk. The cap samples display sites, not physical occurrence: every
     * retained cell is exact final Solver AIR, and lower unsigned ranks win independent of query order.
     */
    public static List<Source> modeled(CaveEnvironment environment,int minX,int minZ,int cap) {
        if(environment==null||cap<1)throw new IllegalArgumentException("invalid drip source query");
        SolverCarve.Volume volume=environment.carve().volume(minX,minZ);
        if(volume==null)return List.of();
        var model=environment.model();var table=WaterTable.of(model);
        var context=environment.context(minX,minZ);var found=new ArrayList<Source>();
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
            int[] spans=volume.spans(x,z);
            for(int k=0;k<spans.length;k+=2) {
                int airY=Integer.MIN_VALUE;
                for(int y=spans[k+1];y>=spans[k];y--)if(volume.code(x,y,z)==SolverCarve.AIR){airY=y;break;}
                if(airY==Integer.MIN_VALUE)continue;
                int owner=context.owner(x,airY,z);if(owner<0)continue;
                var segment=environment.seg(owner);double seep=Math.max(0,Math.min(1,segment.drip()));
                long rank=Noise.mix(environment.seed()^((long)x*0x9e3779b97f4a7c15L)^((long)airY<<32)^(z&0xffffffffL));
                byte above=volume.code(x,airY+1,z);
                boolean roof=above==SolverCarve.ROCK||above==SolverCarve.RIM
                    ||above==SolverCarve.KEEP&&airY+1<=volume.ground(x,z);
                Roof provenance=roof?Roof.MODELED_ROOF:Roof.MODELED_OPENING;
                if(!roof&&above!=SolverCarve.AIR&&airY+1<=volume.ground(x,z))continue;
                if((seep<=0||segment.temperature()<=Freezing.MOVING_WATER)&&provenance!=Roof.MODELED_OPENING)continue;
                Lithology.Unit roofUnit=provenance==Roof.MODELED_ROOF
                    ?model.lithology.profile(x+.5,z+.5).at(airY+1.5):null;
                int cell=model.grid.cellAt(x+.5,z+.5);
                double recharge=cell<0?0:table.recharge(cell);
                double conductivity=roofUnit==null?Double.NaN:SolubleBeds.conductivity(roofUnit);
                found.add(new Source(x,airY,z,Family.SOLVER,owner,owner,seep,segment.temperature(),provenance,
                    roofUnit,recharge,conductivity,rank));
            }
        }
        found.sort((a,b)->Long.compareUnsigned(a.rank,b.rank));
        int roofQuota=(cap+1)/2,openingQuota=cap/2;var sampled=new ArrayList<Source>(cap);
        for(var source:found) {
            if(source.roof==Roof.MODELED_ROOF) {if(roofQuota--<=0)continue;}
            else if(openingQuota--<=0)continue;
            sampled.add(source);if(sampled.size()==cap)break;
        }
        return List.copyOf(sampled);
    }
    private static Decision refused(Refusal reason){return new Decision(null,0,reason);}
}
