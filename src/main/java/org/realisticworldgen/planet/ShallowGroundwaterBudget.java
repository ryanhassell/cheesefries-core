package org.realisticworldgen.planet;

/**
 * Pure ownership budget for the shallow groundwater receiving root-zone drainage.
 *
 * <p>All quantities are millimetres over one coarse cell. Capillary return is supplied only to an explicit root-zone
 * deficit; water beyond the finite shallow capacity becomes deep recharge. Neither output is a river credit.</p>
 */
public final class ShallowGroundwaterBudget {
    public static final long MAX_INTERVAL_SECONDS=86_400;
    private static final long VERSION=0x5348414c4c4f5731L;

    public record Policy(double capacityMm,double maxCapillaryReturnMmPerDay) {
        public Policy {
            if(!positive(capacityMm)||capacityMm>10_000||!nonnegative(maxCapillaryReturnMmPerDay)
                    ||maxCapillaryReturnMmPerDay>capacityMm)
                throw new IllegalArgumentException("invalid shallow-groundwater policy");
        }
        public static Policy shallow(){return new Policy(250,2);}
        public long id() {
            long id=Noise.mix(VERSION^Double.doubleToLongBits(capacityMm)
                    ^Long.rotateLeft(Double.doubleToLongBits(maxCapillaryReturnMmPerDay),29));
            return id==0?VERSION:id;
        }
    }

    /** Cumulative input includes the opening balance supplied to {@link #initial}. */
    public record State(String sourceId,long policyId,long endSecond,double storageMm,
                        double cumulativeDrainageInMm,double cumulativeCapillaryReturnMm,
                        double cumulativeDeepRechargeMm) {
        public State {
            requireSource(sourceId);
            if(policyId==0||endSecond<0||!nonnegative(storageMm)||!nonnegative(cumulativeDrainageInMm)
                    ||!nonnegative(cumulativeCapillaryReturnMm)||!nonnegative(cumulativeDeepRechargeMm))
                throw new IllegalArgumentException("invalid shallow-groundwater state");
            double owned=storageMm+cumulativeCapillaryReturnMm+cumulativeDeepRechargeMm;
            if(Math.abs(cumulativeDrainageInMm-owned)>tolerance(cumulativeDrainageInMm))
                throw new IllegalArgumentException("shallow-groundwater state does not conserve owned drainage");
        }
    }

    public record Step(State initial,State state,double drainageInMm,double capillaryDemandMm,
                       double returnedMm,double deepRechargeMm,double balanceErrorMm) {
        public Step {
            if(initial==null||state==null||!initial.sourceId().equals(state.sourceId())
                    ||initial.policyId()!=state.policyId()||state.endSecond()<=initial.endSecond()
                    ||!nonnegative(drainageInMm)||!nonnegative(capillaryDemandMm)||!nonnegative(returnedMm)
                    ||!nonnegative(deepRechargeMm)||!Double.isFinite(balanceErrorMm)
                    ||returnedMm>capillaryDemandMm+tolerance(capillaryDemandMm)
                    ||Math.abs(state.cumulativeDrainageInMm()-initial.cumulativeDrainageInMm()-drainageInMm)
                        >tolerance(state.cumulativeDrainageInMm())
                    ||Math.abs(state.cumulativeCapillaryReturnMm()-initial.cumulativeCapillaryReturnMm()-returnedMm)
                        >tolerance(state.cumulativeCapillaryReturnMm())
                    ||Math.abs(state.cumulativeDeepRechargeMm()-initial.cumulativeDeepRechargeMm()-deepRechargeMm)
                        >tolerance(state.cumulativeDeepRechargeMm())
                    ||Math.abs(initial.storageMm()+drainageInMm-returnedMm-deepRechargeMm-state.storageMm()
                        -balanceErrorMm)>tolerance(initial.storageMm()+drainageInMm))
                throw new IllegalArgumentException("invalid shallow-groundwater step");
        }
    }

    private ShallowGroundwaterBudget() {}

    public static State initial(String sourceId,Policy policy,long endSecond,double storageMm) {
        if(policy==null||!nonnegative(storageMm)||storageMm>policy.capacityMm())
            throw new IllegalArgumentException("initial shallow groundwater exceeds policy capacity");
        return new State(sourceId,policy.id(),endSecond,storageMm,storageMm,0,0);
    }

    /** Advances one exact contiguous soil-water interval. */
    public static Step advance(Policy policy,String expectedSourceId,State initial,long fromSecond,long toSecond,
                               double drainageInMm,double capillaryDemandMm) {
        if(policy==null||initial==null||expectedSourceId==null||!expectedSourceId.equals(initial.sourceId())
                ||initial.policyId()!=policy.id()||fromSecond!=initial.endSecond()||toSecond<=fromSecond
                ||toSecond-fromSecond>MAX_INTERVAL_SECONDS||initial.storageMm()>policy.capacityMm()
                ||!nonnegative(drainageInMm)||!nonnegative(capillaryDemandMm))
            throw new IllegalArgumentException("groundwater source, policy and interval must match exactly");
        double available=initial.storageMm()+drainageInMm;
        if(!Double.isFinite(available))throw new IllegalArgumentException("shallow-groundwater input overflows");
        double intervalDays=(toSecond-fromSecond)/86_400.0;
        double returned=Math.min(Math.min(available,capillaryDemandMm),policy.maxCapillaryReturnMmPerDay()*intervalDays);
        double afterReturn=available-returned,deepRecharge=Math.max(0,afterReturn-policy.capacityMm());
        double stored=afterReturn-deepRecharge;
        double error=initial.storageMm()+drainageInMm-returned-deepRecharge-stored;
        var state=new State(initial.sourceId(),initial.policyId(),toSecond,stored,
                initial.cumulativeDrainageInMm()+drainageInMm,
                initial.cumulativeCapillaryReturnMm()+returned,
                initial.cumulativeDeepRechargeMm()+deepRecharge);
        return new Step(initial,state,drainageInMm,capillaryDemandMm,returned,deepRecharge,error);
    }

    private static void requireSource(String sourceId) {
        if(sourceId==null||sourceId.isBlank())throw new IllegalArgumentException("sourceId must be nonblank");
    }
    private static boolean nonnegative(double value){return Double.isFinite(value)&&value>=0;}
    private static boolean positive(double value){return Double.isFinite(value)&&value>0;}
    private static double tolerance(double value){return Math.max(1e-10,Math.abs(value)*1e-12);}
}
