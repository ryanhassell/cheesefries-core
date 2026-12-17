package org.realisticworldgen.planet;

/** Pure, bounded conversion from exceptional near-surface wind to horizontal entity motion. */
public final class WeatherWindPolicy {
    /** 28 m/s is about 101 km/h: ordinary breezes and gales never move an entity. */
    public static final double START_METRES_PER_SECOND=28;
    /** LocalWind's physical cap; this is where the gameplay response reaches full strength. */
    public static final double FULL_METRES_PER_SECOND=45;
    /** At the normal one-tick cadence, full wind adds .02 blocks/tick before ground friction. */
    public static final double ACCELERATION_PER_TICK=.02;
    public static final double AIRBORNE_MULTIPLIER=1.75;
    public static final double CROUCHING_MULTIPLIER=.25;
    public static final double MAX_ADDED_VELOCITY=.14;
    public static final double MAX_DOWNWIND_VELOCITY=.18;
    /** Vortex wind reaches 95 m/s. Above {@link #FULL_METRES_PER_SECOND} the strength stays 1 and these caps apply (SV-6). */
    public static final double VORTEX_MAX_ADDED_VELOCITY=.20;
    public static final double VORTEX_MAX_DOWNWIND_VELOCITY=.30;

    private WeatherWindPolicy() {}

    public record Input(double windX,double windZ,double exposure,int elapsedTicks,boolean airborne,
                        boolean crouching,double knockbackResistance,double velocityX,double velocityZ) {
        public Input {
            if(!Double.isFinite(windX)||!Double.isFinite(windZ)||!Double.isFinite(exposure)
                    ||!Double.isFinite(knockbackResistance)||!Double.isFinite(velocityX)||!Double.isFinite(velocityZ)
                    ||exposure<0||exposure>1||knockbackResistance<0||knockbackResistance>1||elapsedTicks<=0)
                throw new IllegalArgumentException("invalid weather wind input");
        }
    }

    public record Motion(double velocityX,double velocityZ,double addedX,double addedZ) {
        public boolean changed(){return addedX!=0||addedZ!=0;}
    }

    public static Motion step(Input input) {
        double speed=Math.hypot(input.windX(),input.windZ());
        if(speed<=START_METRES_PER_SECOND||input.exposure()==0||input.knockbackResistance()==1)
            return unchanged(input);
        double strength=smooth(Math.clamp((speed-START_METRES_PER_SECOND)
                /(FULL_METRES_PER_SECOND-START_METRES_PER_SECOND),0,1));
        double multiplier=input.exposure()*(1-input.knockbackResistance())
                *(input.airborne()?AIRBORNE_MULTIPLIER:1)*(input.crouching()?CROUCHING_MULTIPLIER:1);
        boolean vortex=speed>FULL_METRES_PER_SECOND;
        double added=Math.min(vortex?VORTEX_MAX_ADDED_VELOCITY:MAX_ADDED_VELOCITY,
                ACCELERATION_PER_TICK*input.elapsedTicks()*strength*multiplier);
        double dx=input.windX()/speed,dz=input.windZ()/speed;
        double along=input.velocityX()*dx+input.velocityZ()*dz;
        added=Math.min(added,Math.max(0,(vortex?VORTEX_MAX_DOWNWIND_VELOCITY:MAX_DOWNWIND_VELOCITY)-along));
        if(added<=0)return unchanged(input);
        return new Motion(input.velocityX()+dx*added,input.velocityZ()+dz*added,dx*added,dz*added);
    }

    private static Motion unchanged(Input input){return new Motion(input.velocityX(),input.velocityZ(),0,0);}
    private static double smooth(double value){return value*value*(3-2*value);}
}
