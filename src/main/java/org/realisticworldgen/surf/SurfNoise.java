package org.realisticworldgen.surf;

/** R379. Two-dimensional value noise in float, for the part of the surf that is read every frame.
 *
 *  The planet model's {@link org.realisticworldgen.planet.Noise#value} is the right noise for terrain and the wrong
 *  one here. It interpolates eight corners for a field that only ever has two dimensions, and it does it in double,
 *  through a sixty-four bit mix and a long-to-double conversion per corner -- and the drawing pass asks for it ten
 *  thousand times a frame. This is the same idea over four corners with a thirty-two bit integer hash, which measured
 *  better than twice as fast in the surf's own loop. It is not a second kind of noise in the project; it is the same
 *  noise with the third dimension and the spare precision taken out. */
final class SurfNoise {
    private SurfNoise() {}
    private static float corner(long seed,int x,int z) {
        int h=(int)seed^(int)(seed>>>32)^x*0x27D4EB2D^z*0x165667B1;
        h^=h>>>15;h*=0x2C1B3C6D;h^=h>>>13;h*=0x297A2D39;h^=h>>>16;
        return (h>>>8)*(2F/0x1000000)-1F;
    }
    /** Value noise on a unit lattice, in -1..1. */
    static float value(long seed,float x,float z) {
        int ix=(int)x,iz=(int)z;
        if(x<ix) ix--;
        if(z<iz) iz--;
        float u=smooth(x-ix),v=smooth(z-iz);
        float a=corner(seed,ix,iz),b=corner(seed,ix+1,iz),c=corner(seed,ix,iz+1),d=corner(seed,ix+1,iz+1);
        float lo=a+(b-a)*u;
        return lo+((c+(d-c)*u)-lo)*v;
    }
    static float smooth(float t) {return t*t*t*(t*(t*6-15)+10);}
}
