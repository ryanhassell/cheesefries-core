package org.realisticworldgen.planet;

/** Value noise on a flat torus: the field a WRAPPED planet needs, repeating across both seams with matching
 *  value and slope and with no preferred axis or mirror anywhere else.
 *
 *  Each planet axis is a circle, embedded as its own (cos, sin) pair, and the two pairs together form the
 *  Clifford torus in four dimensions. That torus is FLAT — distance along u and along v is preserved at every
 *  point — so a feature keeps one size and shape wherever it sits on the planet.
 *
 *  It replaced a sum of two three-dimensional noises that each saw one axis as a full circle and the other only
 *  through its cosine. Cosine is even, so each term was blind to the sign of one coordinate: one half of every
 *  wrapped field was mirror-symmetric about u=0 and the other half about v=0, and the planet carried a
 *  half-strength reflection of itself across its own middle. Three dimensions cannot hold a flat torus at all —
 *  the familiar donut stretches its outer equator to three times its inner one, and features with it — which
 *  is why the fix is a fourth dimension rather than a cleverer three-dimensional embedding. */
public final class PeriodicNoise {
    private PeriodicNoise() {}
    /** Noise at planet coordinates u,v in [-1,1), periodic with period 2 in both. The frequency is in lattice
     *  cells per unit of u, the same meaning the bounded plane's {@code Noise.value(seed,u*f,0,v*f)} gives it,
     *  so a wrapped planet keeps the feature scale of a bounded one of the same size: a circuit of 2 in u is
     *  2f lattice cells, which a circle of radius f/pi supplies. */
    public static double torus(long seed,double u,double v,double frequency) {
        double r=frequency/Math.PI,a=u*Math.PI,b=v*Math.PI;
        return value(seed,Math.cos(a)*r,Math.sin(a)*r,Math.cos(b)*r,Math.sin(b)*r);
    }
    /** Quadrilinear value noise with the same quintic fade and hashed corner values as {@link Noise#value}. */
    static double value(long seed,double x,double y,double z,double w) {
        int ix=(int)Math.floor(x),iy=(int)Math.floor(y),iz=(int)Math.floor(z),iw=(int)Math.floor(w);
        double fx=Noise.smooth(x-ix),fy=Noise.smooth(y-iy),fz=Noise.smooth(z-iz),fw=Noise.smooth(w-iw);
        return Noise.lerp(cube(seed,ix,iy,iz,iw,fx,fy,fz),cube(seed,ix,iy,iz,iw+1,fx,fy,fz),fw);
    }
    private static double cube(long seed,int x,int y,int z,int w,double fx,double fy,double fz) {
        return Noise.lerp(Noise.lerp(Noise.lerp(corner(seed,x,y,z,w),corner(seed,x+1,y,z,w),fx),
                        Noise.lerp(corner(seed,x,y+1,z,w),corner(seed,x+1,y+1,z,w),fx),fy),
                Noise.lerp(Noise.lerp(corner(seed,x,y,z+1,w),corner(seed,x+1,y,z+1,w),fx),
                        Noise.lerp(corner(seed,x,y+1,z+1,w),corner(seed,x+1,y+1,z+1,w),fx),fy),fz);
    }
    private static double corner(long seed,int x,int y,int z,int w) {
        return Noise.unit(seed^(x*0x9e3779b97f4a7c15L)^(y*0x632be59bd9b4e019L)^(z*0x85157af5d66d8415L)^(w*0xd1b54a32d192ed03L))*2-1;
    }
}
