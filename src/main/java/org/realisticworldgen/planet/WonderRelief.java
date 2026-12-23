package org.realisticworldgen.planet;

import org.realisticworldgen.planet.Wonders.Kind;
import org.realisticworldgen.planet.Wonders.Wonder;

/** Relief is cut into the coarse field before erosion and drainage. The final bearing and dimensions
 *  carry the site choice, so the same offsets can also be sampled without touching the terrain. */
final class WonderRelief {
    private WonderRelief() {}

    /** Fit the axis to the original ground. The amphitheatre opens downhill, the plateau follows a
     *  resistant spine, and a long trough follows a low between two shoulders. Coastal axes already
     *  point toward or away from the nearest open water. Equal scores keep the site's seeded bearing. */
    static Wonder align(Wonder w,PlanetGrid grid,float[] height) {
        if(w.kind()==Kind.FJORD||w.kind()==Kind.INLAND_SEA) return w;
        double bearing=w.bearing(),best=Double.NEGATIVE_INFINITY;
        int samples=w.kind()==Kind.AMPHITHEATER?16:8;
        for(int i=0;i<samples;i++) {
            double angle=w.bearing()+i*Math.PI/8,cos=Math.cos(angle),sin=Math.sin(angle),score=0;
            for(double fraction:new double[]{.45,.8}) {
                double length=w.halfLength()*fraction,width=w.halfWidth()*fraction;
                double front=ground(w,grid,height,cos*length,sin*length);
                double back=ground(w,grid,height,-cos*length,-sin*length);
                double sides=ground(w,grid,height,-sin*width,cos*width)+ground(w,grid,height,sin*width,-cos*width);
                score+=switch(w.kind()) {
                    case AMPHITHEATER -> back-front;
                    case TEPUI -> front+back-sides;
                    default -> sides-front-back;
                };
            }
            if(score>best) {best=score;bearing=angle;}
        }
        if(bearing==w.bearing()) return w;
        return new Wonder(w.kind(),w.cell(),w.halfLength(),w.halfWidth(),bearing,w.drop(),w.rise());
    }

    private static float ground(Wonder w,PlanetGrid grid,float[] height,double x,double z) {
        return height[grid.neighbor(w.cell(),(int)Math.round(x),(int)Math.round(z))];
    }

    static double displacement(Wonder w,double along,double across) {
        long seed=Noise.mix(w.cell()^Double.doubleToLongBits(w.bearing())^w.kind().ordinal()*104729L);
        return switch(w.kind()) {
            case RIFT_VALLEY -> rift(w,seed,along,across);
            case FJORD -> fjord(w,seed,along,across);
            case RING_BASIN -> basin(w,seed,along,across);
            case TEPUI -> tepui(w,seed,along,across);
            case AMPHITHEATER -> amphitheatre(w,seed,along,across);
            case INLAND_SEA -> throw new IllegalArgumentException("The inland sea has a separate strait profile");
        };
    }

    private static double fade(double position,double start,double end) {
        return 1-Noise.smooth(Noise.clamp((position-start)/(end-start),0,1));
    }

    /** Linked fault segments. Their throws vary independently, alternating high scarps and low
     *  shoulders. Shallow saddles across the floor separate the deeper parts of the graben. */
    private static double rift(Wonder w,long seed,double x,double z) {
        if(Math.abs(x)>=1||Math.abs(z)>=2.5) return 0;
        double slip=.36*Noise.plane(seed,2.4*x+.27,.18)+.12*Noise.plane(seed+1,4.3*x,.52);
        double axis=slip*(1-fade(Math.abs(x),0,.28));
        double width=.91+.16*Noise.plane(seed+2,2.9*x+.4,.21);
        double side=Math.abs(z-axis)/width;
        double segments=Noise.plane(seed+3,3.6*x+.54,0);
        double depth=1-(1-fade(Math.abs(x),0,.21))*(.16+.15*segments);
        double floor=fade(side,.38,.99);
        double scarp=fade(Math.abs(side-1.37),0,.96)*(1-floor);
        double throwScale=.63+.37*Noise.plane(seed+4,4.1*x+.14,z*.68);
        double tip=.91+.09*Noise.plane(seed+5,1.3*x,.47*z);
        return fade(Math.abs(x),.53,tip)*fade(Math.abs(z),1.84,2.5)
                *(w.rise()*throwScale*scarp-w.drop()*depth*floor);
    }

    /** Ice excavates a winding U-shaped channel with rock sills, a shallower hanging tributary
     *  and broken valley walls. The inlet at the coast is always cut to the full design depth. */
    private static double fjord(Wonder w,long seed,double x,double z) {
        if(x<=-.18||x>=1||Math.abs(z)>=2.2) return 0;
        double inland=1-fade(x,0,.25);
        double bend=inland*(.55*Noise.plane(seed,2.5*x+.35,0)+.16*Noise.plane(seed+1,4*x,.6));
        double width=1+inland*(.16*Noise.plane(seed+2,3*x,.23)-.22*x);
        double side=Math.abs(z-bend)/width;
        double channel=fade(side,.42,1);
        double bed=1-inland*(.12+.11*Noise.plane(seed+3,3.7*x,0));
        double lateral=(Noise.unit(seed+4)<.5?-1:1)*(z-bend);
        double fork=.25+.21*Noise.unit(seed+5)+.16*lateral;
        double inlet=fade(Math.abs(x-fork),.025,.17)*fade(lateral,.7,1.95)*(1-fade(lateral,0,.6));
        double wall=fade(Math.abs(side-1.16),0,1.05)*(.62+.38*Noise.plane(seed+6,4*x,.8*z));
        double cut=bed*channel+.44*inlet*(1-channel);
        double rim=wall*(1-channel)*(1-inlet)*(1-fade(x,.02,.14));
        return (1-fade(x,-.18,-.02))*fade(x,.68,1)*fade(Math.abs(z),1.7,2.2)
                *(w.rise()*rim-w.drop()*cut);
    }

    /** A closed divide with its high ground broken into ridges, lower passes and projecting spurs. */
    private static double basin(Wonder w,long seed,double x,double z) {
        double r=Math.hypot(x,z);
        if(r>=1.16) return 0;
        double spur=Noise.plane(seed,1.7*x+.3,1.7*z-.2);
        double folds=Noise.plane(seed+1,3.5*x,3.5*z);
        double radius=Math.hypot(x,z*(1.10+.21*Noise.unit(seed+2)))*(1+.13*spur+.035*folds);
        double ridge=fade(Math.abs(radius-.78),0,.35);
        double peaks=.64+.28*Noise.plane(seed+3,2.8*x,2.8*z)+.08*folds;
        double skirt=fade(Math.abs(radius-.84),0,.55);
        double rim=.86*ridge*peaks+.14*skirt;
        return fade(r,.96,1.16)*(w.rise()*rim-w.drop()*fade(radius,0,.64));
    }

    /** Two intersecting sets of joints bound the table. Recessed gullies cut its edge and a talus
     *  apron makes the transition into the lowlands gentler than the upper sandstone scarp. */
    private static double tepui(Wonder w,long seed,double x,double z) {
        double r=Math.hypot(x,z);
        if(r>=1.18) return 0;
        double joints=Noise.smoothMax(Math.abs(x+.16*z),Math.abs(z-.12*x)*(1.15+.35*Noise.unit(seed)),.24);
        double bays=Noise.plane(seed+1,1.8*x+.28,1.8*z-.4);
        double gullies=Noise.plane(seed+2,3.1*x,3.1*z);
        double edge=joints*(1.04+.12*bays+.06*gullies);
        double band=Noise.clamp(2.4/w.halfWidth(),.17,.4);
        double cap=fade(edge,.9-band,.90);
        double apron=fade(edge,.56,1.13);
        return w.rise()*fade(r,.93,1.18)*(.81*cap+.19*apron);
    }

    /** A steep, scalloped backwall and two shorter flanking spurs enclose the uphill end of a
     *  cirque. The floor has a gentle runout on the downhill side, with no raised lip across it. */
    private static double amphitheatre(Wonder w,long seed,double x,double z) {
        double r=Math.hypot(x,z);
        if(r>=1.23) return 0;
        double across=z*(1.22-.22*x)+.12*x*Noise.plane(seed,1.5*x+.35,0);
        double flutes=Noise.plane(seed+1,2.7*x+.4,2.7*z-.17);
        double radius=Math.hypot(Math.min(x,0),across)*(1+.11*flutes);
        double rib=.76+.24*Noise.plane(seed+2,3.7*x,3.7*z);
        double wall=fade(Math.abs(radius-.81),0,.38)*fade(x,-.12,.72+.17*flutes);
        double floor=fade(radius,.09,.72)*fade(x,.04,1.03);
        return fade(r,1,1.23)*(w.rise()*rib*wall-w.drop()*floor);
    }
}
