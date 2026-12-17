package org.realisticworldgen.planet;

/**
 * Conserved surface snow-water-equivalent (SWE) storage for one planet cell.
 *
 * <p>All water depths are millimetres over the coarse cell. The caller supplies precipitation from the shared physical
 * forcing and a mean surface temperature in degrees Celsius from the surface microclimate. Melt uses a bounded
 * temperature-index law: {@code max(0, surfaceCelsius - meltThresholdCelsius) * meltMmPerCelsiusDay}. This is a compact
 * surface energy proxy, not a humidity measurement. Melt is capped by owned ledger storage and is returned as water;
 * this class neither places nor removes blocks.</p>
 */
public final class SurfaceSnowBudget {
    private static final long VERSION=0x53555246534e4f57L;
    public static final double FRESH_SNOW_DENSITY_KG_M3=100,MAX_SNOW_DENSITY_KG_M3=600,
            ICE_HEAT_CAPACITY_MJ_PER_KG_C=.0021,LATENT_HEAT_MJ_PER_KG=.334;
    private static final double MAX_COLD_DEFICIT_C=100,GROUND_HEAT_W_M2=.1,COMPACTION_PER_DAY=.02;
    private static final double SECONDS_PER_DAY=86_400;

    public record Policy(double meltThresholdCelsius,double meltMmPerCelsiusDay) {
        public Policy {
            if(!Double.isFinite(meltThresholdCelsius)||!finiteNonnegative(meltMmPerCelsiusDay))
                throw new IllegalArgumentException("invalid surface snow policy");
        }
        public static Policy temperate(){return new Policy(0,3.0);}
        public long id(){return Noise.mix(VERSION^Double.doubleToLongBits(meltThresholdCelsius)
                ^Long.rotateLeft(Double.doubleToLongBits(meltMmPerCelsiusDay),23));}
    }

    /** Persistable ownership state. Source identity binds model, forcing, cell and policy. */
    public record State(long sourceIdentity,long nextWeatherTick,double storedSweMm,
                        double cumulativeSnowfallSweMm,double cumulativeMeltMm,
                        double bulkDensityKgM3,double coldContentMJPerM2,
                        double cumulativeTransportInMm,double cumulativeTransportOutMm) {
        public State(long sourceIdentity,long nextWeatherTick,double storedSweMm,double cumulativeSnowfallSweMm,
                     double cumulativeMeltMm,double bulkDensityKgM3,double coldContentMJPerM2) {
            this(sourceIdentity,nextWeatherTick,storedSweMm,cumulativeSnowfallSweMm,cumulativeMeltMm,
                    bulkDensityKgM3,coldContentMJPerM2,0,0);
        }
        public State {
            if(nextWeatherTick<0||!finiteNonnegative(storedSweMm)||!finiteNonnegative(cumulativeSnowfallSweMm)
                    ||!finiteNonnegative(cumulativeMeltMm)||!finitePositive(bulkDensityKgM3)
                    ||bulkDensityKgM3>MAX_SNOW_DENSITY_KG_M3
                    ||!finiteNonnegative(coldContentMJPerM2)||!finiteNonnegative(cumulativeTransportInMm)
                    ||!finiteNonnegative(cumulativeTransportOutMm))throw new IllegalArgumentException("invalid surface snow state");
            double maximumCold=storedSweMm*ICE_HEAT_CAPACITY_MJ_PER_KG_C*MAX_COLD_DEFICIT_C;
            // Checkpoints intentionally store cold content as float. One float ULP is representation error, not
            // physically impossible energy, especially after a conservative donor/receiver mixture at the exact cap.
            float storedMaximum=(float)maximumCold;
            double representationTolerance=Float.isFinite(storedMaximum)?Math.ulp(storedMaximum):Math.ulp(maximumCold);
            double coldTolerance=Math.max(tolerance(storedSweMm),representationTolerance);
            if(coldContentMJPerM2>maximumCold+coldTolerance)
                throw new IllegalArgumentException("surface snow cold content exceeds stored snow");
            double owned=cumulativeSnowfallSweMm+cumulativeTransportInMm;
            if(Math.abs(storedSweMm+cumulativeMeltMm+cumulativeTransportOutMm-owned)>tolerance(owned))
                throw new IllegalArgumentException("surface snow state does not conserve owned snowfall");
        }
    }

    public record Step(State initial,State state,CellPrecipitation precipitation,double meanSurfaceCelsius,
                       double snowfallSweMm,double liquidRainMm,double meltMm,double balanceErrorMm) {
        public Step {
            if(initial==null||state==null||precipitation==null||state.sourceIdentity()!=initial.sourceIdentity()
                    ||state.nextWeatherTick()<=initial.nextWeatherTick()||!Double.isFinite(meanSurfaceCelsius)
                    ||!finiteNonnegative(snowfallSweMm)||!finiteNonnegative(liquidRainMm)
                    ||!finiteNonnegative(meltMm)||!Double.isFinite(balanceErrorMm))
                throw new IllegalArgumentException("invalid surface snow step");
            double scale=initial.storedSweMm()+snowfallSweMm;
            if(Math.abs(initial.storedSweMm()+snowfallSweMm-meltMm-state.storedSweMm()-balanceErrorMm)>tolerance(scale)
                    ||Math.abs(balanceErrorMm)>tolerance(scale))
                throw new IllegalArgumentException("surface snow step does not conserve SWE");
        }
    }

    private SurfaceSnowBudget() {}

    public static State initial(long modelFingerprint,long forcingPolicyId,int cell,Policy policy,long weatherTick) {
        if(cell<0||policy==null||weatherTick<0)throw new IllegalArgumentException("invalid surface snow source");
        return new State(sourceIdentity(modelFingerprint,forcingPolicyId,cell,policy.id()),weatherTick,0,0,0,FRESH_SNOW_DENSITY_KG_M3,0);
    }

    public static long sourceIdentity(long modelFingerprint,long forcingPolicyId,int cell,long policyId) {
        if(cell<0)throw new IllegalArgumentException("invalid surface snow cell");
        return Noise.mix(VERSION^modelFingerprint^Long.rotateLeft(forcingPolicyId,17)^cell^policyId);
    }

    /** Advances exactly one contiguous half-open weather interval. Snowfall is credited before same-interval melt. */
    public static Step advance(Policy policy,State initial,long toWeatherTick,
                               CellPrecipitation precipitation,double meanSurfaceCelsius) {
        if(policy==null||initial==null||precipitation==null||toWeatherTick<=initial.nextWeatherTick()
                ||!Double.isFinite(meanSurfaceCelsius))throw new IllegalArgumentException("invalid surface snow advance");
        double snowfall=precipitation.snowWaterEquivalentMm(),rain=precipitation.liquidMm();
        double available=initial.storedSweMm()+snowfall;
        double elapsedDays=(toWeatherTick-initial.nextWeatherTick())/(double)Year.TICKS_A_DAY;
        double cold=initial.coldContentMJPerM2()+snowfall*ICE_HEAT_CAPACITY_MJ_PER_KG_C
                *Noise.clamp(-meanSurfaceCelsius,0,MAX_COLD_DEFICIT_C);
        double degreeMelt=Math.max(0,meanSurfaceCelsius-policy.meltThresholdCelsius())
                *policy.meltMmPerCelsiusDay()*elapsedDays;
        double energy=degreeMelt*LATENT_HEAT_MJ_PER_KG
                +GROUND_HEAT_W_M2*elapsedDays*SECONDS_PER_DAY/1_000_000.0;
        double warming=Math.min(cold,energy);cold-=warming;
        double melt=Math.min(available,(energy-warming)/LATENT_HEAT_MJ_PER_KG),stored=available-melt;
        double density=mixedDensity(initial.storedSweMm(),initial.bulkDensityKgM3(),snowfall);
        double compact=1-Math.exp(-COMPACTION_PER_DAY*elapsedDays
                *(1+Noise.clamp((meanSurfaceCelsius+10)/20,0,2)));
        density+=Math.max(0,MAX_SNOW_DENSITY_KG_M3-density)*compact;
        if(stored<=tolerance(available)){stored=0;cold=0;density=FRESH_SNOW_DENSITY_KG_M3;}
        var state=new State(initial.sourceIdentity(),toWeatherTick,stored,
                initial.cumulativeSnowfallSweMm()+snowfall,initial.cumulativeMeltMm()+melt,
                density,cold,initial.cumulativeTransportInMm(),initial.cumulativeTransportOutMm());
        double error=initial.storedSweMm()+snowfall-melt-stored;
        return new Step(initial,state,precipitation,meanSurfaceCelsius,snowfall,rain,melt,error);
    }

    private static boolean finiteNonnegative(double value){return Double.isFinite(value)&&value>=0;}
    private static boolean finitePositive(double value){return Double.isFinite(value)&&value>0;}
    private static double tolerance(double value){return Math.max(1e-10,Math.abs(value)*1e-12);}
    private static double mixedDensity(double oldSwe,double oldDensity,double snowfall) {
        double total=oldSwe+snowfall;if(total==0)return FRESH_SNOW_DENSITY_KG_M3;
        return total/(oldSwe/oldDensity+snowfall/FRESH_SNOW_DENSITY_KG_M3);
    }
}
