package org.realisticworldgen.planet;

/** Tributaries attached to the walls of an existing gully. Cross-valley distance comes from
 * that parent's phase, so a branch mouth cannot drift onto an unrelated parallel wave.
 * Along-valley stations are periodic phasors supplied by Orogens' topology-aware waves. */
final class MountainTributaries {
    private MountainTributaries() {}

    record Branch(double real,double imaginary,double support,double strength,double crossLean) {}
    private static final Branch NONE=new Branch(0,0,0,0,0);

    /** Coherence of the physical slopes that orient the drainage. The triangle inequality makes
     *  {@code contributingSlope} at least the net slope. Aligned walls retain exactly their former
     *  relief, independent of their number or strength; opposing walls lose the unsupported gully
     *  before their normalised residual can spin it into a needle. Squaring before the smooth ramp
     *  also removes the angular singularity's first derivative as the net direction disappears. */
    static double frameSupport(double netSlope,double contributingSlope) {
        if(contributingSlope<=0)return 1;
        double coherence=Noise.clamp(netSlope/contributingSlope,0,1);
        return Noise.smooth(coherence*coherence);
    }

    /** The parent profile's thalweg is at phase +/- pi and its divide at zero. A branch
     * climbs upstream as it leaves that thalweg, then fades out before the divide. The
     * two banks have staggered mouths and unequal reach/strength; the slow control field
     * varies those quantities along a catchment without adding a second height field.
     *
     * Only the phase is rotated. Its harmonic profile therefore retains zero phase mean
     * and the existing amplitude bound. Cancellation regions have no well-defined parent
     * valley; their support is exactly zero before atan2 is used, with a smooth join. */
    static Branch branch(double parentReal,double parentImaginary,double alongReal,double alongImaginary,
                         double parentWavelength,double spacing,double control) {
        double agreement=Math.hypot(parentReal,parentImaginary);
        if(agreement<=.15)return NONE;
        double confidence=Noise.smooth(Noise.clamp((agreement-.15)/.4,0,1));
        double phase=Math.atan2(parentImaginary,parentReal);
        double distance=(Math.PI-Math.abs(phase))*parentWavelength/(2*Math.PI);
        double side=parentImaginary<0?-1:1,c=Noise.clamp(control,-1,1);
        double reach=(.54+.14*c+.10*side)*parentWavelength*.5;
        double foot=Noise.smooth(Noise.clamp(distance/(.035*parentWavelength),0,1));
        double head=1-Noise.smooth(Noise.clamp((distance/reach-.68)/.32,0,1));
        double support=confidence*foot*head;
        if(support<=0)return NONE;
        // 27-40 degree joins to the parent in its local frame, never a contour-parallel cut.
        double lead=1.6+.25*c+.10*side;
        double turn=-2*Math.PI*lead*distance/spacing+side*(.7+.3*c);
        double cos=Math.cos(turn),sin=Math.sin(turn);
        return new Branch(alongReal*cos-alongImaginary*sin,alongReal*sin+alongImaginary*cos,
                support,.72+.18*c-.10*side,side*lead);
    }
}
