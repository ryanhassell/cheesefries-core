package org.realisticworldgen.planet;

/** R211, and R220 after it: which way lava runs over the model's ground, and the course a flow takes from its vent.
 *
 *  One idea of flow direction for every volcanic feature that follows a flow. A lava tube is the drained core of a
 *  pahoehoe flow, and an obsidian flow's lobes and ridges run the way its lava moved, so both must read the same
 *  downhill: the fall of the finished ground ({@link PlanetModel#column}) smoothed over two rings, one a flow's own width
 *  and one a few widths out, so a hummock a few blocks across does not throw a flow sideways while a valley side still
 *  steers it. Rings of eight and twenty-eight blocks were tried first: at that reach the ground's fall turned through half
 *  a circle every twenty blocks of a MEDIUM flank, and a course pulled toward it ran along the contour for five hundred
 *  blocks while the flank as a whole fell away square to it.
 *
 *  THE COURSE. Lava is heavy and slow to turn: a flow keeps the heading it has and is pulled round toward the fall line,
 *  harder the steeper the ground, rather than snapping to the steepest descent at every step the way a raindrop would.
 *  On low gradients it wanders, bending one way and then the other as its own levees and crust deflect it, which is why a
 *  pahoehoe flow and the tubes inside it meander. That wandering is a curvature drawn from two non-periodic noises along
 *  the arc, never a sine about a straight line, so a course neither runs straight nor repeats a bend (R168). The turn per
 *  block is capped, so the tightest bend has a radius of {@link #MIN_RADIUS} blocks. Pure: the same vent and seed trace
 *  the same course whichever caller asks. */
public final class LavaFlow {
    private LavaFlow() {}
    /** Blocks between the vertices of a traced course. */
    public static final double STEP=4;
    /** The radii of the two rings the ground's fall is read over, and their weights. */
    static final double NEAR=20,FAR=56,NEAR_WEIGHT=.4;
    /** How hard a flow turns toward the fall line, in radians per block per radian off it, on ground at least
     *  {@link #STEEP} steep; a quarter of that on the flattest ground that still steers it. */
    static final double PULL=.03,STEEP=.04;
    /** How far off the fall line the wander sets the bearing a flow is pulled toward at its full swing, and the most. */
    static final double OFF_FALL=1.1,MAX_OFF=.8;
    /** A slope under which the ground no longer steers a flow at all: it keeps its heading and wanders. */
    public static final double FLAT=.004;
    /** The tightest bend a flow takes, in blocks of radius. */
    public static final double MIN_RADIUS=17;
    /** Blocks of arc over which a course's alternating bends are laid out: past any course's length. */
    static final double BENDS_TO=4096;
    /** Blocks of flat ground after which a flow has ponded and stops. */
    static final double PONDED=90;
    /** Why a course stopped: its drawn length, ponded on flat ground, run back into its own flow, or a caller's own reason
     *  (from 4 up). */
    public static final int LENGTH=1,POND=2,SELF=3;
    /** How near a course may come to its own earlier vertices, more than {@link #SELF_ARC} blocks of arc back, before it has
     *  run into its own flow: lava cannot cross the flow it came down, it banks up against it and stops. */
    static final double SELF_NEAR=22,SELF_ARC=60;

    /** {dx, dz, slope}: the unit direction the ground falls toward at a block position, and how steeply, in blocks per
     *  block; {0, 0, 0} on dead flat ground. */
    public static double[] downslope(PlanetModel model,double x,double z) {
        double gx=0,gz=0;
        for(int ring=0;ring<2;ring++) {
            double r=ring==0?NEAR:FAR,w=ring==0?NEAR_WEIGHT:1-NEAR_WEIGHT,sx=0,sz=0;
            for(int k=0;k<8;k++) {
                // The outer ring turned half a spoke, so the two never sample the same bearing.
                double a=(k+ring*.5)*Math.PI/4,c=Math.cos(a),s=Math.sin(a);
                double h=model.column((int)Math.floor(x+r*c),(int)Math.floor(z+r*s)).height();
                sx+=h*c;sz+=h*s;
            }
            // Least squares over eight spokes: the sum of cos^2 is four.
            gx+=w*sx/(4*r);gz+=w*sz/(4*r);
        }
        double slope=Math.hypot(gx,gz);
        return slope<1e-9?new double[]{0,0,0}:new double[]{-gx/slope,-gz/slope,slope};
    }

    /** A caller's reason to stop a course at a point, given the heading it arrived on: 0 to go on. */
    public interface Stop {int test(double x,double z,double heading);}
    /** A traced course: vertices {@link #STEP} blocks apart, the heading at each, the ground's slope under each, and why it
     *  stopped. */
    public record Course(double[] x,double[] z,double[] heading,double[] slope,int reason) {
        public int vertices() {return x.length;}
        public double length() {return (x.length-1)*STEP;}
    }

    /** The course of a flow from (x, z) on an initial heading, at most {@code length} blocks, wandering by {@code wander}
     *  (radians of turn per block at the noise's full swing), until the length runs out, it ponds, or {@code stop} says so;
     *  the vertex that stopped it is not kept. */
    public static Course trace(PlanetModel model,double x,double z,double heading,long seed,double length,double wander,Stop stop) {
        int n=Math.max(1,(int)Math.floor(length/STEP));
        double[] xs=new double[n+1],zs=new double[n+1],hs=new double[n+1],ss=new double[n+1];
        double h=heading,base=heading;int flat=0,reason=LENGTH,kept=n;
        var bend=new Bend(seed,wander);
        var seen=new java.util.HashMap<Long,java.util.List<Integer>>();
        var g=downslope(model,x,z);
        xs[0]=x;zs[0]=z;hs[0]=h;ss[0]=g[2];
        for(int i=1;i<=n;i++) {
            double s=i*STEP;
            // The flow's mean bearing: held by its weight and pulled round toward the fall line, harder the steeper the ground;
            // on flat ground it drifts on a slow noise of its own.
            double err=g[2]<FLAT?0:wrap(Math.atan2(g[1],g[0])-base);
            double pull=PULL*Noise.clamp(g[2]/STEEP,.35,1);
            base=wrap(base+Noise.clamp(pull*err*STEP+bend.drift(s)*STEP*(1-Noise.clamp(g[2]/STEEP,0,1)),-STEP/MIN_RADIUS,STEP/MIN_RADIUS));
            // The course meanders about that bearing, turning toward it plus the bend, at most as tightly as MIN_RADIUS.
            h=wrap(h+Noise.clamp(wrap(base+bend.at(s,Noise.clamp(g[2]/STEEP,0,1))-h),-STEP/MIN_RADIUS,STEP/MIN_RADIUS));
            x+=STEP*Math.cos(h);z+=STEP*Math.sin(h);
            g=downslope(model,x,z);
            flat=g[2]<FLAT?flat+1:0;
            if(flat*STEP>PONDED) {reason=POND;kept=i-1;break;}
            if(near(seen,xs,zs,x,z,i)) {reason=SELF;kept=i-1;break;}
            int r=stop.test(x,z,h);
            if(r!=0) {reason=r;kept=i-1;break;}
            xs[i]=x;zs[i]=z;hs[i]=h;ss[i]=g[2];
            seen.computeIfAbsent(bin(x,z),k->new java.util.ArrayList<>()).add(i);
        }
        return new Course(java.util.Arrays.copyOf(xs,kept+1),java.util.Arrays.copyOf(zs,kept+1),java.util.Arrays.copyOf(hs,kept+1),
                java.util.Arrays.copyOf(ss,kept+1),reason);
    }
    private static long bin(double x,double z) {return (long)Math.floor(x/SELF_NEAR)<<32^((long)Math.floor(z/SELF_NEAR)&0xFFFFFFFFL);}
    /** Whether (x, z) lies within SELF_NEAR of a vertex of this course more than SELF_ARC blocks of arc behind vertex i. */
    private static boolean near(java.util.Map<Long,java.util.List<Integer>> seen,double[] xs,double[] zs,double x,double z,int i) {
        long bx=(long)Math.floor(x/SELF_NEAR),bz=(long)Math.floor(z/SELF_NEAR);
        for(long dz=-1;dz<=1;dz++) for(long dx=-1;dx<=1;dx++) {
            var list=seen.get((bx+dx)<<32^((bz+dz)&0xFFFFFFFFL));
            if(list==null) continue;
            for(int j:list) if((i-j)*STEP>SELF_ARC&&Math.hypot(xs[j]-x,zs[j]-z)<SELF_NEAR) return true;
        }
        return false;
    }
    /** A flow's meander along its arc: the bearing off its mean course, from three gradient noises at unrelated wavelengths
     *  (a bend's own, a quarter of it, and a few bends' worth), the first's strength itself drifting, so a stretch of gentle
     *  bends gives way to a stretch of tight ones and no bend repeats. Set as a bearing about the mean course rather than as
     *  a turn the fall line then pulls back out: on an even slope that pull straightened every course into a ruled line
     *  however much it wandered. */
    public static final class Bend {
        final long seed;final double wander,o1,o2,o3,o4,w1,w2,w3;
        /** The alternating bends under the noises: where each starts, in blocks of arc, and how far it swings. */
        private final double[] joins;private final float[] swings;
        public Bend(long seed,double wander) {
            this.seed=seed;this.wander=wander;
            o1=Noise.unit(seed^0x1A7AL)*97;o2=Noise.unit(seed^0x2B8BL)*97;o3=Noise.unit(seed^0x3C9CL)*97;o4=Noise.unit(seed^0x9D0DL)*97;
            w1=52+36*Noise.unit(seed^0x4D0DL);w2=19+9*Noise.unit(seed^0x5E1EL);w3=130+80*Noise.unit(seed^0x6F1FL);
            double bend=28+18*Noise.unit(seed^0x7F2FL),at=-bend*Noise.unit(seed^0x7F3FL);
            var starts=new java.util.ArrayList<Double>();var sizes=new java.util.ArrayList<Float>();
            for(int k=0;at<=BENDS_TO;k++) {
                starts.add(at);
                sizes.add((float)(.15+.2*Noise.unit(Noise.mix(seed^0x7F4FL^k*0x9E3779B97F4A7C15L))));
                at+=bend*(.6+.8*Noise.unit(Noise.mix(seed^0x7F5FL^k*0xC2B2AE3D27D4EB4FL)));
            }
            starts.add(at);
            joins=starts.stream().mapToDouble(Double::doubleValue).toArray();
            swings=new float[sizes.size()];for(int k=0;k<swings.length;k++) swings[k]=sizes.get(k);
        }
        /** The bearing off the mean course at arc length s, in radians, where the ground does not steer the flow. */
        public double at(double s) {return at(s,0);}
        /** The bearing off the mean course at arc length s, where the fall line steers the flow by {@code steer} (0 on flat
         *  ground, 1 on ground {@link #STEEP} steep). The three noises can all lie near zero together for a hundred blocks, and
         *  a course held to the fall line down an even slope (a shield's flank, where the fall line is a radius) then ran ruled
         *  straight; so under them, as far as the ground steers, lies a run of bends alternately left and right, each of its
         *  own length and swing. On flat ground the course already wanders on its own drift and is left as it was. */
        public double at(double s,double steer) {
            double swing=.7+.3*Noise.value(seed^0x6F2FL,s/310+o3,0,0);
            return Noise.clamp(OFF_FALL*(swing*gradient(seed^0x7A3AL,s/w1+o1)+.5*gradient(seed^0x8B4BL,s/w2+o2)+.6*gradient(seed^0xC1C1L,s/w3+o3)
                    +steer*train(s)),-MAX_OFF,MAX_OFF);
        }
        private double train(double s) {
            if(s<joins[0]||s>=joins[joins.length-1]) return 0;
            int k=java.util.Arrays.binarySearch(joins,s);if(k<0) k=-k-2;
            double u=(s-joins[k])/(joins[k+1]-joins[k]);
            return ((k&1)==0?1:-1)*swings[k]*4*u*(1-u);
        }
        /** The mean course's own slow turn per block, felt where the ground no longer steers it. */
        double drift(double s) {return wander*.3*Noise.value(seed^0xAE1EL,s/170+o4,0,0);}
    }
    /** One-dimensional gradient noise, about -1 to 1: zero at each lattice point with a random slope through it, so unlike
     *  value noise it never lingers on a plateau for a whole wavelength, and a bearing drawn from it keeps sweeping. */
    static double gradient(long seed,double x) {
        long i=(long)Math.floor(x);double t=x-i;
        double g0=Noise.unit(seed^i*0x9E3779B97F4A7C15L)*2-1,g1=Noise.unit(seed^(i+1)*0x9E3779B97F4A7C15L)*2-1;
        return 2*Noise.lerp(g0*t,g1*(t-1),Noise.smooth(t));
    }
    static double wrap(double a) {return a-2*Math.PI*Math.floor((a+Math.PI)/(2*Math.PI));}
}
