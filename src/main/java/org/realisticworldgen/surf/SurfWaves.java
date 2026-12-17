package org.realisticworldgen.surf;

/** R379. Linear wave theory, the small part of it a coastline needs.
 *
 *  Everything the surf does that is not decoration comes out of one equation and its consequences. A wave of period T
 *  in water of depth d has length L solving L = (gT^2/2pi) tanh(2pi d / L): in deep water L is the deep-water length and
 *  the wave runs fast, and as the bottom comes up L shortens and the wave slows. Three things follow, and they are the
 *  three things a player actually sees at a coast:
 *
 *  - REFRACTION. The part of a crest in shallow water lags the part still in deep water, so the crest swings until it is
 *    nearly parallel with the depth contours -- which is why waves arrive along the beach rather than across it, and why
 *    they wrap round a headland instead of crossing it. {@link SurfField} gets this by propagating phase at the local
 *    celerity rather than by rotating anything.
 *  - SHOALING. Energy flux c_g H^2 is conserved as the wave slows, so H rises as the group speed falls.
 *  - BREAKING. A wave cannot stand higher than about 0.78 of the water it stands in, so it breaks where H/d reaches that
 *    -- over a bar first, then again at the beach, because between them the water deepens and the line re-forms.
 *
 *  Gravity is the real one. Wave PERIODS are not: an ocean swell of ten seconds is a hundred and fifty metres from crest
 *  to crest, which at a block a metre would put one crest per chunk and read as nothing at all. The periods here are
 *  chosen so the surf zone holds three or four crests at once, the scale a player sees from a beach. */
public final class SurfWaves {
    private SurfWaves() {}
    /** Blocks per second squared. A block is a metre, so this is the real one. */
    public static final float G=9.8F;
    /** A wave breaks when its height reaches this fraction of the depth (McCowan's criterion, the usual 0.78). */
    public static final float BREAKER_INDEX=.78F;
    /** Below this depth in blocks the water is treated as dry: the arithmetic of a wave in a centimetre of water is
     *  meaningless and the swash owns that ground instead. */
    public static final float MIN_DEPTH=.05F;

    /** Deep-water length of a wave of this period, in blocks: gT^2/2pi. */
    public static float deepLength(float period) {return G*period*period/(2*(float)Math.PI);}

    /** Relative depth kd, solving kd tanh(kd) = omega^2 d / g.
     *
     *  The obvious iteration -- L = L0 tanh(2pi d / L) from L0 -- does not converge, it OSCILLATES, and it does so
     *  worst in exactly the water a beach is made of: at two metres under a four-second wave six rounds of it wander
     *  between eleven and twenty-six metres and stop wherever the loop ended. The first surf field built on it had
     *  breakers that stepped along the bathymetry in bands, one per round-off. Guo's explicit solution gets within a
     *  percent in one expression and one Newton step finishes it, for good. */
    public static float relativeDepth(float period,float depth) {
        float omega=2*(float)Math.PI/period,alpha=omega*omega*Math.max(depth,MIN_DEPTH)/G;
        float y=alpha/(float)Math.sqrt(Math.tanh(alpha));
        for(int i=0;i<2;i++) {
            float t=(float)Math.tanh(y);
            y-=(y*t-alpha)/(t+y*(1-t*t));
        }
        return y;
    }

    /** Length in blocks of a wave of this period standing in this depth. */
    public static float length(float period,float depth) {
        return 2*(float)Math.PI*Math.max(depth,MIN_DEPTH)/relativeDepth(period,depth);
    }

    /** Group speed in blocks per second: the speed the energy travels, which is what shoaling is written in. */
    public static float groupSpeed(float period,float depth) {
        float kd=relativeDepth(period,depth),c=length(period,depth)/period;
        // n = 1/2 (1 + 2kd/sinh 2kd). sinh overflows in deep water long before the term matters, so cut it there.
        float n=kd>10?.5F:.5F*(1+2*kd/(float)Math.sinh(2*kd));
        return n*c;
    }

    /** Shoaling coefficient: how much taller the wave stands here than it did in deep water, from energy flux. */
    public static float shoaling(float period,float depth) {
        return (float)Math.sqrt(.5F*deepLength(period)/period/groupSpeed(period,depth));
    }

    /** Wavenumber in radians per block. */
    public static float wavenumber(float period,float depth) {return relativeDepth(period,depth)/Math.max(depth,MIN_DEPTH);}

    // ---------------------------------------------------------------- the sea the wind raises

    /** Significant height in metres of the sea a wind of {@code u} metres a second raises over {@code fetch} metres of
     *  open water: JONSWAP's fetch-limited growth, g Hs / U^2 = 1.6e-3 (g F / U^2)^(1/2), never past the fully developed
     *  sea of Pierson and Moskowitz, g Hs / U^2 = 0.243. A pond in a gale is ripples and an ocean in a breeze is a sea,
     *  and neither is written down anywhere: both are this one line. */
    public static float windSeaHeight(float u,float fetch) {
        if(u<.3F||fetch<=0) return 0;
        double uu=(double)u*u,grow=1.6e-3*Math.sqrt(G*fetch/uu)*uu/G,full=.243*uu/G;
        return (float)Math.min(grow,full);
    }
    /** Peak period in seconds of the same sea: g Tp / U = 0.286 (g F / U^2)^(1/3), never past the developed 8.13. */
    public static float windSeaPeriod(float u,float fetch) {
        if(u<.3F||fetch<=0) return 0;
        double grow=.286*Math.cbrt(G*fetch/((double)u*u))*u/G,full=8.13*u/G;
        return (float)Math.min(grow,full);
    }
    /** The share of a sea's ENERGY that falls in a band of period {@code period} when the sea peaks at {@code peak}:
     *  the Pierson-Moskowitz shape, f^-5 exp(-5/4 (fp/f)^4), unnormalised. The caller normalises over its own bands. */
    public static float spectrum(float period,float peak) {
        if(peak<=0) return 0;
        double r=peak/(double)period,r4=r*r*r*r;
        return (float)(Math.pow(r,-5)*Math.exp(-1.25/r4));
    }
    /** Sine, to the same accuracy as {@link #cos}. */
    public static float sin(float a) {return cos(a-(float)(Math.PI/2));}

    /** A bell one unit wide, in place of a Gaussian: zero at and beyond |q| = 1, one at zero, smooth between. The
     *  drawing pass wants a soft-edged band ten thousand times a frame, and Math.exp is thirty nanoseconds of that. */
    public static float bell(float q) {
        float t=1-q*q;
        return t<=0?0:t*t;
    }
    /** Cosine, to about a thousandth, from a quartic on the folded quarter cycle. Same reason. */
    public static float cos(float a) {
        float x=a*(1/(2*(float)Math.PI));
        x-=(float)Math.floor(x+.5F);
        float q=Math.abs(x)*4-1;
        float s=q*(1.5707288F-.6459F*q*q);
        return 1-2*s*s;
    }

    /** Smoothstep, used everywhere below for a band with soft edges rather than a switch. */
    public static float step(float edge0,float edge1,float x) {
        float t=(x-edge0)/(edge1-edge0);
        t=t<0?0:t>1?1:t;
        return t*t*(3-2*t);
    }
}
