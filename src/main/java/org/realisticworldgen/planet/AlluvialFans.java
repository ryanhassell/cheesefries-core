package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** Alluvial fans: the cones a confined stream builds where it leaves its mountain front and loses the
 *  gradient that was carrying its load.
 *
 *  The trigger is a SLOPE BREAK, not a place. A fan is what happens when water that has been running down a
 *  steep confined reach suddenly has nowhere to put its sediment: the flow spreads, slows, and drops
 *  everything it was carrying, over and over, until a cone stands at the canyon mouth. So the model looks
 *  for exactly that — a reach that is steep above and gentle below — rather than for mountains or for a
 *  particular rock type.
 *
 *  The profile is concave-up, steep at the apex and flattening outward, which is the shape a fan actually
 *  takes and the opposite of the cone a radial falloff would give. It follows from the deposition: coarse
 *  material drops first and near, fines travel on.
 *
 *  Construction mirrors {@link Deltas} — stamped footprints, raise-only, contribution blended from the
 *  ambient floor so the rim cannot step. That repetition is deliberate rather than something to factor
 *  away: what goes stale dangerously in this model is a duplicated CONSTANT or FORMULA, which fails in
 *  silence, and there are none here. Index plumbing that drifts fails loudly instead. */
public final class AlluvialFans {
    /** A fan is carried as a THICKNESS of sediment, not as a surface of its own.
     *
     *  Writing it as an absolute profile falling from the apex height was wrong, and wrong in a way that
     *  made the whole feature do nothing: a site only qualifies when the downstream slope has released to
     *  at most 0.45 of the confined one, so a fan descending at 0.5 of the confined slope fell away FASTER
     *  than the valley it was supposed to be filling and sat below the ground everywhere. Measured: 1 of 16
     *  fans stood as much as a metre above the valley floor, mean 0.2 m. A deposit is a thickness on top of
     *  what is already there — thickest at the apex where the coarse load drops first, pinching out at the
     *  toe where the fines run out — which is raise-only by construction rather than by hoping. */
    public record Fan(int apex,double x,double z,double dirX,double dirZ,double radius,double discharge,
                      double thickness,double spread) {}
    /** Below this the stream has no load worth spreading, and a fan is not a gravel bar. */
    private static final double MINIMUM_FLOW=18;
    /** The confined reach above must be at least this steep for there to be a break at all. */
    private static final double CONFINED_GRADE=.05;
    /** ...and the reach below no more than this fraction of it, which is what makes the break a break. */
    private static final double RELEASE=.45;
    /** Apexes closer than this many cells are one catchment's fan, not two. Spacing by radius alone (0.8 of the
     *  larger) still kept 2,520 of 3,106 candidates on LARGE, because most fans sit at the 0.7-cell minimum
     *  radius and so could stand a cell apart. */
    private static final double SPACING=2.5;
    private final PlanetGrid grid;
    private final List<Fan> fans=new ArrayList<>();
    private final int[] head,next,fan;
    private double widest;
    public AlluvialFans(PlanetGrid grid,Drainage drainage,RiverNetwork rivers,LakeGraph lakes,float[] height) {
        this.grid=grid;int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        var candidates=new ArrayList<Fan>();var scores=new ArrayList<Double>();
        for(int i=0;i<count;i++) {
            if(height[i]<=sea+4||!rivers.contains(i)) continue;
            double discharge=drainage.accumulation[i];
            if(discharge<MINIMUM_FLOW/grid.config.riverDensity()) continue;
            int to=drainage.downstream(i);
            // A fan spreads over LAND below the mountain front. The test here was inverted — it skipped every
            // break whose downstream cell was land — so fans formed only where a reach drained straight into
            // the sea, which is delta ground, and none formed at the inland range fronts they belong to: 21 on
            // LARGE and 4 on SMALL, all on coasts. Standing water below the break takes a delta instead.
            if(to<0||height[to]<=sea||lakes.lake(to)>=0||lakes.lake(i)>=0) continue;
            int dx=RiverNetwork.step(grid,grid.x(i),grid.x(to)),dz=RiverNetwork.step(grid,grid.z(i),grid.z(to));
            if((dx==0&&dz==0)||Math.abs(dx)>1||Math.abs(dz)>1) continue;// cube-face seam
            // The steepest reach flowing INTO this cell is the confined one that was doing the carrying.
            int feeder=-1;double steepest=0;
            for(int oz=-1;oz<=1;oz++) for(int ox=-1;ox<=1;ox++) {
                int up=grid.neighbor(i,ox,oz);
                if(up==i||drainage.downstream(up)!=i) continue;
                double grade=(height[up]-height[i])/(Math.hypot(ox,oz)*cellWidth);
                if(grade>steepest) {steepest=grade;feeder=up;}
            }
            if(feeder<0||steepest<CONFINED_GRADE) continue;
            double below=(height[i]-height[to])/(Math.hypot(dx,dz)*cellWidth);
            if(below>steepest*RELEASE) continue;// still confined; the break has not happened yet
            double length=Math.hypot(dx,dz);
            // A fan is fed by what the confined reach delivers, so its size follows discharge the same way
            // a delta's does, and the drop across it follows the gradient the stream just lost.
            double radius=Noise.clamp(Math.sqrt(discharge)*cellWidth*.16,cellWidth*.7,cellWidth*3.2);
            // How much the reach was carrying, standing in for how much it drops when it can no longer
            // carry it: steeper confinement above and more water both mean a thicker deposit.
            // The routed load decides how much of that capacity is actually delivered: a clear stream off
            // resistant rock builds a thin fan, a load-choked one off weathered slopes a thick one.
            double thickness=Noise.clamp(radius*steepest*.30*(.6+.8*RiverNetwork.load(drainage,i)),2.5,42);
            long key=Noise.mix(0x5D1B3A7F2C9E4611L^i);
            // Cell centre is gx = x in the sampler's grid coordinates, not x+.5; see Deltas.
            candidates.add(new Fan(i,grid.x(i),grid.z(i),dx/length,dz/length,radius,discharge,thickness,
                    .70+.45*Noise.unit(key)));
            scores.add(thickness*radius);
        }
        // Once the inverted outlet test was fixed, every slope break on a range front qualified: 3,106 fans on
        // LARGE, most of them a cell apart, burying whole piedmonts under stacked cones. A range front does
        // build a bajada of coalescing fans, but each one is fed by its own catchment, and a catchment is
        // wider than the fan it builds. So the biggest deposits are placed first and a smaller one is kept only
        // where its apex clears the fans already standing, which leaves overlapping toes and no stacked apexes.
        Integer[] order=new Integer[candidates.size()];
        for(int k=0;k<order.length;k++) order[k]=k;
        java.util.Arrays.sort(order,(a,b)->scores.get(a).equals(scores.get(b))?Integer.compare(candidates.get(a).apex(),candidates.get(b).apex())
                :Double.compare(scores.get(b),scores.get(a)));
        var bins=new java.util.HashMap<Long,List<Fan>>();double bin=cellWidth*3.9;// >= the widest separation, 1.2 x 3.2 cells
        for(int k:order) {
            var f=candidates.get(k);
            long bx=(long)Math.floor(f.x()*cellWidth/bin),bz=(long)Math.floor(f.z()*cellWidth/bin);
            boolean clear=true;
            for(long ox=-1;ox<=1&&clear;ox++) for(long oz=-1;oz<=1&&clear;oz++) {
                var near=bins.get(((bx+ox)<<32)^((bz+oz)&0xffffffffL));
                if(near==null) continue;
                for(var other:near) {
                    double gap=Math.hypot(RiverNetwork.unwrap(grid,f.x(),other.x())-other.x(),RiverNetwork.unwrap(grid,f.z(),other.z())-other.z())*cellWidth;
                    if(grid.face(other.apex())==grid.face(f.apex())&&gap<Math.max(SPACING*cellWidth,1.2*Math.max(f.radius(),other.radius()))) {clear=false;break;}
                }
            }
            if(!clear) continue;
            fans.add(f);bins.computeIfAbsent((bx<<32)^(bz&0xffffffffL),key->new ArrayList<>()).add(f);
            widest=Math.max(widest,f.radius());
        }
        head=new int[count];java.util.Arrays.fill(head,-1);
        var entries=new ArrayList<int[]>();
        for(int i=0;i<fans.size();i++) {
            var f=fans.get(i);
            // Radius plus the half-diagonal a position loses to cell rounding, plus ceil slack.
            int span=(int)Math.ceil(f.radius()/cellWidth+Math.sqrt(2)/2)+1;
            int apex=f.apex(),face=grid.face(apex);
            for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
                int cell=grid.index(face,grid.x(apex)+dx,grid.z(apex)+dz);
                entries.add(new int[]{i,head[cell]});head[cell]=entries.size()-1;
            }
        }
        next=new int[entries.size()];fan=new int[entries.size()];
        for(int e=0;e<entries.size();e++) {fan[e]=entries.get(e)[0];next[e]=entries.get(e)[1];}
    }
    /** The surface a fan builds under this column, never below what is already there. */
    public double surface(int face,double gx,double gz,double h) {
        if(fans.isEmpty()) return h;
        double raised=h;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        for(int e=head[cell];e>=0;e=next[e]) {
            double target=cone(fans.get(fan[e]),gx,gz,h);
            if(target>raised) raised=target;
        }
        return raised;
    }
    private double cone(Fan f,double gx,double gz,double h) {
        double cellWidth=grid.config.cellWidth();
        double ox=(RiverNetwork.unwrap(grid,gx,f.x())-f.x())*cellWidth,oz=(RiverNetwork.unwrap(grid,gz,f.z())-f.z())*cellWidth;
        double along=ox*f.dirX()+oz*f.dirZ(),across=-ox*f.dirZ()+oz*f.dirX();
        double distance=Math.hypot(along,across);
        if(distance>f.radius()) return h;
        double radial=distance/f.radius();
        double angle=Math.atan2(across,Math.max(along,1e-6));
        double flank=1-Noise.smooth(Noise.clamp((Math.abs(angle)/f.spread()-.65)/.35,0,1));
        double front=1-Noise.smooth(Noise.clamp((radial-.66)/.34,0,1));
        double nose=Noise.smooth(Noise.clamp((along+cellWidth)/cellWidth,0,1));
        // The canyon mouth, for the same reason as a delta's: an angle is undefined at zero distance, so
        // without this disc the apex takes full relief in every direction while a metre away outside the
        // fan's sector it takes none, which is a one-column spike rather than a fan.
        double mouth=1-Noise.smooth(Noise.clamp(distance/(f.radius()*.09),0,1));
        double relief=Math.max(flank,mouth)*front*nose;
        return relief<=0?h:h+deposit(f,radial)*relief;
    }
    /** How much sediment the fan lays down at a fraction of its radius, before any taper.
     *
     *  Thickest at the apex and pinching out at the toe, because that is the order the load drops in:
     *  coarse material stops first and near, fines travel on. The exponent above one makes the deposit
     *  thin slowly at first and then quickly, which is what gives the fan surface its concave-up long
     *  profile once it is laid over the valley floor. Exposed so the tests can ask the model for its own
     *  profile rather than keeping a second copy of this expression, which is how the colour ramps and the
     *  orographic constants both went stale. */
    public double deposit(Fan f,double radial) {
        return f.thickness()*Math.pow(1-Noise.clamp(radial,0,1),1.4);
    }
    public List<Fan> fans() {return List.copyOf(fans);}
    public int count() {return fans.size();}
    public double widest() {return widest;}
}
