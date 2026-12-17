package org.realisticworldgen.planet;

/**
 * Pure owner for water infiltrated out of {@link SurfaceWetnessBudget}. The surface budget is recomputed here, so its
 * infiltration cannot be forged. Soil receives only that flux, and soil evaporation receives only atmospheric demand
 * left after surface evaporation. The returned drainage has no groundwater or river receiver here; a separate durable
 * owner must account for that transfer before any downstream system can credit it.
 */
public final class SoilWaterRetentionLedger {
    public static final long POLICY_ID=0x534f494c57415432L;
    public record Policy(double capacityMm,double fieldCapacityMm,double maxDrainageFractionPerDay) {
        public Policy {if(!Double.isFinite(capacityMm)||capacityMm<=0||capacityMm>1_000
                ||!Double.isFinite(fieldCapacityMm)||fieldCapacityMm<0||fieldCapacityMm>capacityMm
                ||!Double.isFinite(maxDrainageFractionPerDay)||maxDrainageFractionPerDay<0||maxDrainageFractionPerDay>=1)
            throw new IllegalArgumentException("invalid soil-water policy");}
        public static Policy shallowRootZone(){return new Policy(120,72,.12);}
        public long id(){long h=Noise.mix(POLICY_ID^Double.doubleToLongBits(capacityMm));h=Noise.mix(h^Double.doubleToLongBits(fieldCapacityMm));h=Noise.mix(h^Double.doubleToLongBits(maxDrainageFractionPerDay));return h==0?POLICY_ID:h;}
    }
    public record State(String sourceId,long policyId,long endSecond,double storageMm) {
        public State {if(sourceId==null||sourceId.isBlank()||policyId==0||endSecond<0||!Double.isFinite(storageMm)||storageMm<0)throw new IllegalArgumentException("invalid soil-water state");}
    }
    public record Result(State state,SurfaceWetnessBudget.Result surface,double infiltrationReceivedMm,
                         double soilEvaporationMm,double drainageMm,double unmetEvaporationDemandMm,
                         double soilClosureErrorMm,double combinedClosureErrorMm) {}
    private SoilWaterRetentionLedger() {}

    public static State initial(String sourceId,Policy policy,long endSecond,double storageMm) {
        if(policy==null||storageMm>policy.capacityMm())throw new IllegalArgumentException("initial soil water exceeds policy");
        return new State(sourceId,policy.id(),endSecond,storageMm);
    }

    public static Result advance(Policy policy,State soil,SurfaceWetnessBudget.State surfaceBefore,
                                 SurfaceWetnessBudget.Forcing surfaceForcing) {
        if(policy==null||soil==null||surfaceBefore==null||surfaceForcing==null||soil.policyId()!=policy.id()
                ||!soil.sourceId().equals(surfaceBefore.sourceId())||!soil.sourceId().equals(surfaceForcing.sourceId())
                ||soil.endSecond()!=surfaceBefore.endSecond())
            throw new IllegalArgumentException("soil, surface, source and interval must match exactly");
        if(soil.storageMm()>policy.capacityMm())throw new IllegalArgumentException("soil state exceeds policy capacity");
        var surface=SurfaceWetnessBudget.step(surfaceBefore,surfaceForcing);
        double incoming=surface.infiltrationMm(),available=soil.storageMm()+incoming;
        double remainingDemand=Math.max(0,SurfaceWetnessBudget.potentialEvaporationMm(surfaceForcing)-surface.evaporationMm());
        double soilEvaporation=Math.min(available,remainingDemand),afterEvaporation=available-soilEvaporation;
        double capacityOverflow=Math.max(0,afterEvaporation-policy.capacityMm());
        double boundedStorage=afterEvaporation-capacityOverflow;
        double drainable=Math.max(0,boundedStorage-policy.fieldCapacityMm());
        double intervalDays=surfaceForcing.durationSeconds()/86_400.0;
        // Drain only gravitational water above field capacity. Compound the retained share so subdividing an interval
        // does not manufacture extra drainage, and never expose this diagnostic flux as a river credit here.
        double drainedFraction=1-Math.pow(1-policy.maxDrainageFractionPerDay(),intervalDays);
        double gravityDrainage=drainable*drainedFraction;
        double drainage=capacityOverflow+gravityDrainage,stored=afterEvaporation-drainage;
        var next=new State(soil.sourceId(),soil.policyId(),surface.state().endSecond(),stored);
        double soilClosure=soil.storageMm()+incoming-soilEvaporation-drainage-stored;
        double combined=surface.closureErrorMm()+soilClosure;
        return new Result(next,surface,incoming,soilEvaporation,drainage,
            Math.max(0,remainingDemand-soilEvaporation),soilClosure,combined);
    }
}
