package org.realisticworldgen.planet;

/** Coordinate hashing and smooth value noise. No shared random state. */
public final class Noise {
    private Noise() {}
    public static long mix(long v) {
        v=(v^(v>>>30))*0xbf58476d1ce4e5b9L;
        v=(v^(v>>>27))*0x94d049bb133111ebL;
        return v^(v>>>31);
    }
    public static double unit(long seed) { return (mix(seed)>>>11)*0x1.0p-53; }
    private static double corner(long seed,int x,int y,int z) {
        return unit(seed ^ (x*0x9e3779b97f4a7c15L) ^ (y*0x632be59bd9b4e019L) ^ (z*0x85157af5d66d8415L))*2-1;
    }
    public static double smooth(double t) { return t*t*t*(t*(t*6-15)+10); }
    public static double lerp(double a,double b,double t) { return a+(b-a)*t; }
    public static double clamp(double x,double min,double max) { return Math.max(min,Math.min(max,x)); }
    /** C1 polynomial smooth maximum; k is the blend width. Continuous everywhere, so it cannot print a seam. */
    public static double smoothMax(double a,double b,double k) {
        double t=clamp(.5+.5*(a-b)/k,0,1);return lerp(b,a,t)+k*t*(1-t);
    }
    /** The slope and curvature of {@code value(seed,x,0,z)} in its own coordinates, added times {@code weight} into
     *  {@code out}: {d/dx, d/dz, d2/dx2, d2/dxdz, d2/dz2}. The same corners and fade as {@link #value}, differentiated. */
    public static void derivatives(long seed,double x,double z,double weight,double[] out) {
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);double fx=x-ix,fz=z-iz;
        double a=corner(seed,ix,0,iz),b=corner(seed,ix+1,0,iz),c=corner(seed,ix,0,iz+1),d=corner(seed,ix+1,0,iz+1);
        double u=smooth(fx),w=smooth(fz),du=30*fx*fx*(fx-1)*(fx-1),dw=30*fz*fz*(fz-1)*(fz-1);
        double ddu=60*fx*(fx-1)*(2*fx-1),ddw=60*fz*(fz-1)*(2*fz-1);
        double across=(b-a)+((d-c)-(b-a))*w,rise=(c+(d-c)*u)-(a+(b-a)*u);
        out[0]+=weight*across*du;out[1]+=weight*rise*dw;
        out[2]+=weight*across*ddu;out[3]+=weight*((d-c)-(b-a))*du*dw;out[4]+=weight*rise*ddw;
    }
    /** Exact y=0 slice of value for regional terrain. The y fade is zero, so the
     * four corners on the next plane cannot contribute. Keep x before z. */
    static double plane(long seed,double x,double z) {
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);
        double u=smooth(x-ix),w=smooth(z-iz);
        return lerp(lerp(corner(seed,ix,0,iz),corner(seed,ix+1,0,iz),u),
                    lerp(corner(seed,ix,0,iz+1),corner(seed,ix+1,0,iz+1),u),w);
    }
    public static double value(long seed,double x,double y,double z) {
        int ix=(int)Math.floor(x), iy=(int)Math.floor(y), iz=(int)Math.floor(z);
        double u=smooth(x-ix),v=smooth(y-iy),w=smooth(z-iz);
        return lerp(lerp(lerp(corner(seed,ix,iy,iz),corner(seed,ix+1,iy,iz),u),
                         lerp(corner(seed,ix,iy+1,iz),corner(seed,ix+1,iy+1,iz),u),v),
                    lerp(lerp(corner(seed,ix,iy,iz+1),corner(seed,ix+1,iy,iz+1),u),
                         lerp(corner(seed,ix,iy+1,iz+1),corner(seed,ix+1,iy+1,iz+1),u),v),w);
    }
}
