package org.realisticworldgen.planet;

/** Fixed 3x3 terrain stencil for a continuous player-near low-fog density field. */
public final class LowFogVolume {
    public static final int SAMPLES=9;
    public record Field(double centerX,double centerZ,double spacing,double[] ground,double wetness,double temperature,
                        double cooling,double windX,double windZ,double displacementX,double displacementZ) {
        public Field {if(!finite(centerX,centerZ,spacing,wetness,temperature,cooling,windX,windZ,displacementX,displacementZ)||spacing<=0||ground==null||ground.length!=SAMPLES)throw new IllegalArgumentException("invalid low fog field");ground=ground.clone();for(double y:ground)if(!Double.isFinite(y))throw new IllegalArgumentException("invalid low fog terrain");}
        @Override public double[] ground(){return ground.clone();}
    }
    private LowFogVolume() {}
    public static double density(Field f,double x,double y,double z){if(f==null||!finite(x,y,z))throw new IllegalArgumentException("invalid fog sample");double gx=Math.clamp((x-f.centerX)/f.spacing+1,0,2),gz=Math.clamp((z-f.centerZ)/f.spacing+1,0,2);int x0=Math.min(1,(int)Math.floor(gx)),z0=Math.min(1,(int)Math.floor(gz));double tx=gx-x0,tz=gz-z0;double floor=lerp(lerp(f.ground[z0*3+x0],f.ground[z0*3+x0+1],tx),lerp(f.ground[(z0+1)*3+x0],f.ground[(z0+1)*3+x0+1],tx),tz);double mean=0;for(double h:f.ground)mean+=h;mean/=9;double hollow=Math.clamp(mean-floor,-8,16),wind=Math.hypot(f.windX,f.windZ);return GroundMist.field(f.wetness,f.temperature,f.cooling,wind,f.displacementX,f.displacementZ,hollow,Math.max(0,y-floor-1),x,z).density();}
    public static double meanCameraDensity(Field f,double x,double y,double z){double sum=0;for(double dy:new double[]{-1,0,1})for(double dz:new double[]{-3,0,3})for(double dx:new double[]{-3,0,3})sum+=density(f,x+dx,y+dy,z+dz);return sum/27;}
    private static double lerp(double a,double b,double t){return a+(b-a)*t;}private static boolean finite(double...v){for(double x:v)if(!Double.isFinite(x))return false;return true;}
}
