package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** River deltas: the sediment lobes a river builds where it drops its load into standing water, and the
 *  distributary channels that split its discharge across them.
 *
 *  The plain is RAISE-ONLY and the channels are CUT through it, each as an extremum over continuous terms. A
 *  per-feature quantity that LOWERS terrain by a nearest-feature choice turns the boundary between two features
 *  into a cliff the moment the choice flips, and this model has produced that defect more than once. So the
 *  plain is the maximum over every lobe that reaches a column, and the channels the minimum over every cut, and
 *  no argmin anywhere decides a height.
 *
 *  Where a delta forms is a statement about the receiving water, not about the river alone. A large river
 *  entering a steep coast builds nothing, because the sediment is carried down the slope and away; it needs
 *  a shallow shelf to spread across. That is why a fjord has no delta and the Mississippi does.
 *
 *  R252: the SHAPE is a network, not a figure. The first form was a sector of the apex's circle split into equal
 *  angular lobes, with one straight corridor down the axis of the eight-way step the drainage took into the sea:
 *  on the ground that was straight-edged strips fanning from a point, a triangle of plain with a straight
 *  hypotenuse, and a channel 2.4 cells long that ran dead straight wherever the step pointed — across the inlet it
 *  entered and on over the hill on the far side, cut to below sea level through 170 m of ground on VERY_LARGE.
 *  Now every delta TRACES its channels at creation: the trunk leaves the apex along the river's own step and is
 *  steered down the coarse surface toward open water, wandering as it goes, and the branches split off it at
 *  their own angles and are steered the same way. The plain is what those channels deposit — a levee-flanked
 *  tongue along each, widening to a lobate mouth bar where it ends, with a ragged edge — and the still water
 *  between two tongues is the interdistributary bay. A channel is a delta's own only where it crosses low ground:
 *  it is not cut through a hill it happens to point at. */
public final class Deltas {
    /** Apex at the river mouth, a seaward direction, and the lobes it splits into. */
    public record Delta(int mouth,int apexCell,double x,double z,double dirX,double dirZ,double radius,double reach,
                        double discharge,int lobes,double spread,double trunk,long key,double level,int lake,boolean starved) {
        /** An inland delta, built into a lake rather than the sea. */
        public boolean inland() {return lake>=0;}
    }
    /** How far a drowned mouth widens: the flare multiplies the river's own width at the coast. */
    private static final double ESTUARY_FLARE=2.2;
    /** Discharge below this never builds a delta at all -- a creek deposits a bar, not a landform.
     *
     *  Was 45, which put a delta on a MINORITY of river mouths: eighteen against fifty-five marine outlets on
     *  SMALL. Two thirds of rivers therefore reached the coast with nothing to carry them across it, which is
     *  both why the player sees no delta at a river mouth and why nothing bridges the last hundred metres of
     *  flat coast between the channel and the sea. A delta is what a river builds wherever it drops its load
     *  into standing water, and that is nearly every river; only a genuine creek deposits a bar instead. */
    private static final double MINIMUM_FLOW=4;
    /** How far the distributary CHANNEL runs, as a floor in cells, however small the fan is.
     *
     *  The fan and the channel through it are sized by different things and conflating them was wrong both
     *  ways. A lobe is built out of what the river carries, so it scales with discharge; the channel has to
     *  cross the coastal flat, and the width of that flat is a property of the COAST, not of the river. Sizing
     *  both by discharge meant either a creek got a plain two cells wide, or — with the flow bar set high
     *  enough to prevent that — 116 of 218 marine outlets on SMALL got nothing at all and their rivers stopped
     *  short of the sea. Measured: every one of those refusals was a flow between 5 and 12.
     *
     *  R252: the trunk is traced for between half and 1.35 times this, stopping early once it is out over open
     *  water: a channel that has reached the sea has nothing left to cross. */
    private static final double CHANNEL_REACH_CELLS=2.4;
    /** How much wider the distributary is at its front than at its apex. A drowned mouth flares; a channel that
     *  keeps one width to the end stops at a face instead of opening into the water. */
    private static final double MOUTH_FLARE=1.6;
    /** How deep a distributary is cut below the water it flows into, in metres. Two blocks of water, so the
     *  channel reads as water rather than as a damp line. */
    private static final double DISTRIBUTARY_DEPTH=2.5;
    /** How steep a receiving floor can be before the sediment is carried away down it instead of spreading. */
    private static final double MAX_RECEIVING_GRADE=.045;
    /** R252. Open water, for a traced channel: ground this far under the receiving level, as deep as the cut itself. */
    private static final double OPEN_WATER=DISTRIBUTARY_DEPTH;
    /** R252. A distributary is cut in full through ground up to CUT_FULL metres over the water it runs to, and not at
     *  all through ground CUT_FULL+CUT_FADE over it. The trunk has to cross the coastal flat, its own plain and the low
     *  bar or ridge a coarse cell leaves between a river's end and the water the drainage sent it to (measured on seed
     *  847 SMALL at -4832,-3552: 13 m for 20 m of run); the old straight corridor, cut to 2.5 m under the sea whatever
     *  stood in its way, is what ran a slot across 170 m of hill. Faded, not clamped, and monotone in the ground
     *  height, so it cannot invert a slope. */
    private static final double CUT_FULL=14,CUT_FADE=16;
    /** R252. Tracing step and the spacing of the stored centreline, in metres. */
    private static final double TRACE_STEP=40,POINT_SPACING=80;
    /** R252. How hard a channel is steered down the coarse surface, per 40 m of run at full slope, and the slope at
     *  which that steering is full; how far it meanders either side of that heading, in radians; and the cosine of the
     *  furthest the steered heading may turn from where the channel set out. */
    private static final double STEER=.6,STEER_SLOPE=.002,MEANDER=.6,TURN_LIMIT=0;
    /** R252. How ragged the plain's edge is: the lobe width and the front radius are scaled by up to this share
     *  either way by a fractal noise in metres about the apex. */
    private static final double RAGGED_WIDTH=.38,RAGGED_FRONT=.22;
    /** R252. The sea floor a delta plain is laid on in full, and the further depth over which it thins out, in metres. */
    private static final double SHELF_DEPTH=2,SHELF_FADE=6;
    /** R252. How far beside its tongues a delta's interdistributary bay reaches, in plain widths. */
    private static final double BAY_REACH=2.6;
    private final PlanetGrid grid;
    private final float[] height;
    /** R252. The surface a channel is traced over: the coarse field with its regional relief, what the sampler builds on. */
    private final RiverNetwork.Terrain terrain;
    private final List<Delta> deltas=new ArrayList<>();
    /** R252. The traced channels of each delta, index-aligned with {@link #deltas}; the trunk first. */
    private final List<Channel[]> networks=new ArrayList<>();
    /** R252. How far each delta's footprint reaches from its apex, in metres, index-aligned with {@link #deltas}. */
    private final List<Double> extents=new ArrayList<>();
    /** Cell buckets: head[cell] indexes a chain, delta[e] names the delta, next[e] the rest of the chain. */
    private final int[] head,next,delta;
    private final double maxRadius;
    private final int scan;
    /** RT-9. Test switch for the whole estuary rule (never a world setting): off, the sampler is what it was before the card. */
    static volatile boolean estuaries=true;
    /** RT-9. How far a mouth's estuary window reaches, in reaches (coarse cells) of the river: one to three, one number per
     *  mouth, scaled by the mouth's own ragged noise so the window's limit is never an arc. */
    private static final double ESTUARY_REACHES_MIN=1,ESTUARY_REACHES_MAX=3,ESTUARY_RAGGED=.3;
    /** RT-9. The estuary raster's cell, in grid cells, and its half-size in cells: the window at its largest, 3 reaches grown
     *  by the ragged scale, plus a margin. Independent of the preset: the same raster covers the same number of reaches. */
    private static final double ESTUARY_STEP=1/16.0;
    private static final int ESTUARY_HALF=(int)Math.ceil(ESTUARY_REACHES_MAX*(1+ESTUARY_RAGGED)/ESTUARY_STEP)+2;
    /** RT-9. The labelled estuary raster of each delta, built the first time a column near a starved marine mouth asks. The
     *  raster is a pure function of stored fields (the macro surface), so a reloaded planet builds the same one; two threads
     *  racing to build it build the same thing. */
    private final java.util.concurrent.atomic.AtomicReferenceArray<Estuary.Mask> masks;
    /** A traced channel: its centreline in metres relative to the apex, the run to each point, its half-width at the
     *  head, the width of the plain it builds at its head and its end, whether it reached open water, and the depth it
     *  is cut to below the receiving level. The bounding box, grown by everything a channel can reach sideways, lets
     *  a column far from it skip the segments. */
    static final class Channel {
        final double[] x,z,run;final double half,plainHead,plainEnd,depth,flare;final boolean reached;
        final double minX,maxX,minZ,maxZ;
        Channel(double[] x,double[] z,double half,double flare,double plainHead,double plainEnd,double depth,boolean reached) {
            this.x=x;this.z=z;this.half=half;this.flare=flare;this.plainHead=plainHead;this.plainEnd=plainEnd;this.depth=depth;this.reached=reached;
            run=new double[x.length];
            for(int k=1;k<x.length;k++) run[k]=run[k-1]+Math.hypot(x[k]-x[k-1],z[k]-z[k-1]);
            double reach=Math.max(half*(1+flare)*1.25*1.9,Math.max(plainHead,plainEnd)*(1+RAGGED_WIDTH)*BAY_REACH);
            double a=Double.POSITIVE_INFINITY,b=Double.NEGATIVE_INFINITY,c=Double.POSITIVE_INFINITY,d=Double.NEGATIVE_INFINITY;
            for(int k=0;k<x.length;k++) {a=Math.min(a,x[k]);b=Math.max(b,x[k]);c=Math.min(c,z[k]);d=Math.max(d,z[k]);}
            minX=a-reach;maxX=b+reach;minZ=c-reach;maxZ=d+reach;
        }
        double length() {return run[run.length-1];}
        /** How far the channel reaches from the apex, sideways reach included. */
        double extent() {
            double far=0;
            for(int k=0;k<x.length;k++) far=Math.max(far,Math.hypot(x[k],z[k]));
            return far+Math.max(half*(1+flare)*1.25*1.9,Math.max(plainHead,plainEnd)*(1+RAGGED_WIDTH)*BAY_REACH);
        }
    }
    public Deltas(long seed,PlanetGrid grid,Drainage drainage,RiverNetwork rivers,LakeGraph lakes,float[] height,RiverNetwork.Terrain terrain) {
        this.grid=grid;this.height=height;this.terrain=terrain;int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        for(int from=0;from<count;from++) {
            if(height[from]<=sea||!rivers.contains(from)||lakes.lake(from)>=0) continue;
            int to=drainage.downstream(from);
            if(to<0) continue;
            // The receiving water is the sea, or a lake the river enters. An inland delta is the same landform
            // built against a different water plane, so the lobe is sized against that plane and not sea level.
            int lake=height[to]>sea?lakes.lake(to):-1;
            if(height[to]>sea&&lake<0) continue;// not an outlet into standing water
            double level=lake>=0?lakes.lakes().get(lake).level():sea;
            double discharge=drainage.accumulation[from];
            if(discharge<MINIMUM_FLOW/grid.config.riverDensity()) continue;
            if(lake>=0&&(lakes.lakes().get(lake).area()<1||level<=height[to]+1)) continue;// a basin holding no water
            int dx=RiverNetwork.step(grid,grid.x(from),grid.x(to)),dz=RiverNetwork.step(grid,grid.z(from),grid.z(to));
            // Drainage always routes to an ADJACENT cell, so a step of more than one (after taking a WRAPPED
            // seam the short way) means the pair sits across a cube-face seam, where a delta is not worth a
            // face transform.
            if((dx==0&&dz==0)||Math.abs(dx)>1||Math.abs(dz)>1) continue;
            double length=Math.hypot(dx,dz);
            // Walk seaward to see what the river is emptying INTO. A shelf lets the load spread into lobes;
            // a slope carries it away, which is why steep coasts carry estuaries and fjords instead.
            int probe=to;double drop=0;
            for(int step=0;step<4;step++) {
                int ahead=grid.index(grid.face(probe),grid.x(probe)+(int)Math.round(dx/length),
                        grid.z(probe)+(int)Math.round(dz/length));
                if(ahead==probe) break;
                drop+=Math.max(0,height[probe]-height[ahead]);probe=ahead;
            }
            // The load is carried away down the slope, so nothing fills the drowned valley and the mouth stays
            // an open funnel: a fjord and a ria get no delta PLAIN. They still need the river to arrive at the
            // water, though, and refusing them outright is what left them stranded — the rendered estuary
            // exemplar on seed 847 is exactly such a mouth, and 16 of 29 low-energy SMALL mouths were refused
            // here. So a starved mouth is still recorded, purely to carry its distributary channel through the
            // shallows; lobeSurface raises nothing for it.
            boolean starved=drop/(4*cellWidth)>MAX_RECEIVING_GRADE;
            if(starved&&lake<0) rivers.flareMouth(from,ESTUARY_FLARE*Noise.clamp(Math.log1p(discharge)/5,.4,1));
            // Radius grows with the square root of discharge: the lobe is an area fed by a volume, so it
            // widens far more slowly than the river's flow does. A lake bounds its own delta: a lobe cannot
            // spread past the far shore.
            // The lobe has to REACH the water. Its apex sits at the end of the channel and its front has to be
            // out in open sea, or the distributaries below have nowhere to arrive; measured, the channel stops a
            // median of 91 m short of the sea on SMALL, which is 1.4 cells, and the old floor of 0.9 cells could
            // not span it. Two and a bit cells covers the measured gap at every preset because the gap is a
            // property of the coastal flat, which is a few cells wide whatever the cell is.
            double radius=Noise.clamp(Math.sqrt(discharge)*cellWidth*.12,cellWidth*.9,cellWidth*5.5);
            double reach=Math.max(radius,cellWidth*CHANNEL_REACH_CELLS);
            if(lake>=0) radius=Math.min(radius,Math.max(cellWidth*.9,Math.sqrt(lakes.lakes().get(lake).area())*cellWidth*.5));
            long key=Noise.mix(seed*0x27D4EB2F165667C5L^from);
            int lobes=2+(int)(Noise.unit(key)*4);
            double spread=.55+.45*Noise.unit(key^0x9E3779B97F4A7C15L);
            // The apex sits at the CENTRE of the mouth cell, which in the sampler's grid coordinates is
            // gx = x exactly: gx is defined as (u+1)*n/2-.5 and cell x has u = 2(x+.5)/n-1, so the half
            // cancels. Adding another half here put every delta half a cell off its own river mouth.
            // The apex sits where the CHANNEL ENDS, which is the receiving cell, not the last land cell. The
            // river's own traced reach runs from `from` to `to` and stops there; putting the fan's apex a cell
            // upstream of that left the fan behind the very ground it was supposed to carry the river across.
            int apexCell=grid.index(grid.face(from),grid.x(from)+dx,grid.z(from)+dz);
            double trunk=Noise.clamp(Math.max(4,rivers.width(from)),4,reach*.18);
            var made=new Delta(from,apexCell,grid.x(from)+dx,grid.z(from)+dz,dx/length,dz/length,
                    radius,reach,discharge,lobes,spread,trunk,key,level,lake,starved);
            deltas.add(made);
            // The trunk leaves the apex as wide as the river arrives there: a drowned mouth arrives flared, and a trunk
            // at the river's own width left the flare ending in a round pool with a narrow way out of it (R252).
            double arrives=starved&&lake<0?Math.min(cellWidth*RiverNetwork.WIDE_CAP,trunk*(1+rivers.estuary(from))):trunk;
            var network=network(made,arrives);networks.add(network);
            double extent=made.radius()*(1+RAGGED_FRONT);
            for(var channel:network) extent=Math.max(extent,channel.extent());
            // RT-9: a starved marine mouth is an estuary, and its window reaches further than its channel does.
            if(starved&&lake<0) extent=Math.max(extent,(ESTUARY_HALF+1)*ESTUARY_STEP*cellWidth);
            extents.add(extent);
        }
        masks=new java.util.concurrent.atomic.AtomicReferenceArray<>(deltas.size());
        double widest=0;
        for(double extent:extents) widest=Math.max(widest,extent);
        maxRadius=widest;
        // Each delta is STAMPED into every cell it can reach, rather than being found by scanning outward
        // from the query. Bucketing by the mouth alone would have forced the sampler to sweep the influence
        // radius on every column -- nearly nine cells on a big preset, so 289 lookups per column in the
        // hottest path in the generator, to find nothing almost every time. Stamping moves that cost to
        // creation, where it is paid once per delta.
        //
        // The margin is the completeness bound this model keeps getting wrong: a cell is stamped when its
        // CENTRE lies within the radius plus the half-diagonal a position loses when it is rounded to a
        // cell, plus the ceil slack. Without it a column near the edge of the footprint would land in an
        // unstamped cell and the delta would simply vanish there, leaving a step at its rim. R252: the radius
        // is the traced footprint's, channels and ragged edge included.
        scan=(int)Math.ceil(maxRadius/cellWidth+Math.sqrt(2)/2)+1;
        head=new int[count];java.util.Arrays.fill(head,-1);
        var entries=new ArrayList<int[]>();// {deltaIndex, nextEntry}
        for(int i=0;i<deltas.size();i++) {
            var delta=deltas.get(i);
            int span=(int)Math.ceil(extents.get(i)/cellWidth+Math.sqrt(2)/2)+1;
            int apex=delta.apexCell(),face=grid.face(apex);
            // Clamped edges and folded corners can send several offsets to the same cell.
            // Only entries since first belong to this mouth. Keep every other mouth in order.
            int first=entries.size();
            for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
                int cell=grid.index(face,grid.x(apex)+dx,grid.z(apex)+dz);
                if(head[cell]>=first) continue;
                entries.add(new int[]{i,head[cell]});head[cell]=entries.size()-1;
            }
        }
        next=new int[entries.size()];delta=new int[entries.size()];
        for(int e=0;e<entries.size();e++) {delta[e]=entries.get(e)[0];next[e]=entries.get(e)[1];}
    }
    /** R252. The channels of one delta: the trunk, then the branches.
     *
     *  The trunk leaves the apex along the drainage step and is traced down the coarse surface (see trace). A
     *  starved mouth keeps only the trunk: it lays no plain for branches to wander across. Otherwise the delta splits
     *  into as many channels as it has lobes, each branch leaving a channel already traced, a fifth to a half of the
     *  way along it and never further out than the inner half of the plain, at 20 to 46 degrees to it and on
     *  alternating sides, and each narrower than the channel it left. */
    private Channel[] network(Delta d,double arrives) {
        double cellWidth=grid.config.cellWidth(),radius=d.radius();
        long key=d.key();
        var channels=new ArrayList<Channel>();
        double trunkReach=d.reach();
        // How open the receiving water is: the share of the 5x5 cells round the apex under its level, against what an open
        // coast holds. A plain as wide as the delta's discharge would lay it across a narrow inlet closes the inlet with a
        // bar; the plain is narrowed with the water it is built into instead.
        int wet=0,face=grid.face(d.apexCell());
        // Once the upper clamp is reached, further samples cannot change the plain.
        final double openShare=.45;
        window: for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            if(surface(face,d.x()+dx,d.z()+dz)<=d.level()) wet++;
            if(wet>=25*openShare) break window;
        }
        double open=Noise.clamp(wet/25.0/openShare,.3,1);
        channels.add(trace(d,0,0,d.dirX(),d.dirZ(),Math.max(trunkReach*.5,d.starved()?0:radius*.9),trunkReach*1.35,arrives,d.starved()?.5:MOUTH_FLARE,
                d.trunk()*1.2,radius*(.3+.12*Noise.unit(key^0x51))*open,DISTRIBUTARY_DEPTH,key^0x7F4A7C15L));
        if(d.starved()) return channels.toArray(Channel[]::new);
        int side=Noise.unit(key^0x33)<.5?1:-1;
        for(int b=1;b<d.lobes();b++) {
            long bk=Noise.mix(key^b*0x9E3779B97F4A7C15L);
            var parent=channels.get(b<=2?0:(int)(Noise.unit(bk^1)*channels.size()));
            double length=parent.length();
            if(length<cellWidth*.25) break;
            double at=Math.min(length*Noise.lerp(.2,.5,Noise.unit(bk^2)),radius*.55);
            // The point `at` metres down the parent, and the parent's heading there.
            int k=1;while(k<parent.run.length-1&&parent.run[k]<at) k++;
            double seg=parent.run[k]-parent.run[k-1],t=seg<=0?0:Noise.clamp((at-parent.run[k-1])/seg,0,1);
            double px=Noise.lerp(parent.x[k-1],parent.x[k],t),pz=Noise.lerp(parent.z[k-1],parent.z[k],t);
            double hx=parent.x[k]-parent.x[k-1],hz=parent.z[k]-parent.z[k-1],hl=Math.hypot(hx,hz);
            if(hl<=0) continue;
            double angle=side*Noise.lerp(.35,.8,Noise.unit(bk^3));side=-side;
            double cx=hx/hl*Math.cos(angle)-hz/hl*Math.sin(angle),cz=hx/hl*Math.sin(angle)+hz/hl*Math.cos(angle);
            double out=Math.hypot(px,pz),longest=Math.max(radius*.45,radius*1.1-out);
            double half=Math.max(2,parent.half*Noise.lerp(.5,.75,Noise.unit(bk^4)));
            // A distributary carries water to the sea or it is not one: a branch that runs out over dry ground before it
            // finds open water is not kept, or it ends as a pool in a field.
            var branch=trace(d,px,pz,cx,cz,Math.max(longest*.4,radius*.9-out),longest,half,MOUTH_FLARE,half*1.2,radius*(.2+.12*Noise.unit(bk^5))*open,
                    DISTRIBUTARY_DEPTH*.75,bk);
            if(branch.reached) channels.add(branch);
        }
        return channels.toArray(Channel[]::new);
    }
    /** R252. One channel traced from a point (metres from the apex) along a heading: steered down the coarse surface
     *  the sampler builds on, wandering by a noise along its own run, and stopped once it has run at least
     *  {@code least} metres and stands over open water, or at {@code most}. */
    private Channel trace(Delta d,double x0,double z0,double hx,double hz,double least,double most,double half,double flare,
                          double plainHead,double plainEnd,double depth,long key) {
        double cellWidth=grid.config.cellWidth();int face=grid.face(d.apexCell());
        double step=Math.min(TRACE_STEP,cellWidth/4),spacing=Math.max(step,Math.min(POINT_SPACING,most/12));
        double wave=Math.max(8*half,Math.min(700,most*.3));
        ArrayList<Double> xs=new ArrayList<>(),zs=new ArrayList<>();
        xs.add(x0);zs.add(z0);
        double x=x0,z=z0,run=0,sinceStored=0;boolean reached=false;
        double e=.6;// cells, for the gradient
        // The BASE heading is what the ground steers; the channel meanders about it by a bounded angle read off a noise
        // along its run. Integrating the wander into the heading instead let it drift without bound, and a channel
        // over a hollow in the coarse surface wound itself into a ring. The base may not turn past 100 degrees from
        // where the channel set out, for the same reason: steered straight down into a hollow, it circles the bottom.
        double ox=hx,oz=hz,bx=hx,bz=hz;
        while(run<most) {
            double gx=d.x()+x/cellWidth,gz=d.z()+z/cellWidth;
            if(run>=least&&surface(face,gx,gz)<d.level()-OPEN_WATER) {reached=true;break;}
            double sx=(surface(face,gx+e,gz)-surface(face,gx-e,gz))/(2*e*cellWidth);
            double sz=(surface(face,gx,gz+e)-surface(face,gx,gz-e))/(2*e*cellWidth);
            double slope=Math.hypot(sx,sz);
            if(slope>1e-9) {
                double pull=STEER*Noise.clamp(slope/STEER_SLOPE,0,1)*step/TRACE_STEP;
                double nx=bx-sx/slope*pull,nz=bz-sz/slope*pull,nl=Math.hypot(nx,nz);
                if(nl>1e-9) {nx/=nl;nz/=nl;}
                if(nl>1e-9&&nx*ox+nz*oz>=TURN_LIMIT) {bx=nx;bz=nz;}
            }
            double wander=MEANDER*(Noise.value(key,run/wave,.5,0)+.5*Noise.value(key^0x2B,run/(wave*.37),.5,0));
            double c=Math.cos(wander),s=Math.sin(wander);
            hx=bx*c-bz*s;hz=bx*s+bz*c;
            x+=hx*step;z+=hz*step;run+=step;sinceStored+=step;
            if(sinceStored>=spacing-1e-9) {xs.add(x);zs.add(z);sinceStored=0;}
        }
        if(sinceStored>0||xs.size()<2) {xs.add(x);zs.add(z);}
        // Corner-cut twice (Chaikin), ends held: the stored centreline is a chain of chords, and a channel steered off a
        // wall turns at a vertex, which the plan printed as a kink in a straight-sided strip.
        for(int pass=0;pass<2&&xs.size()>2;pass++) {
            var cx=new ArrayList<Double>();var cz=new ArrayList<Double>();
            cx.add(xs.getFirst());cz.add(zs.getFirst());
            for(int k=0;k+1<xs.size();k++) {
                double px=xs.get(k),pz=zs.get(k),qx=xs.get(k+1),qz=zs.get(k+1);
                if(k>0) {cx.add(.75*px+.25*qx);cz.add(.75*pz+.25*qz);}
                if(k+2<xs.size()) {cx.add(.25*px+.75*qx);cz.add(.25*pz+.75*qz);}
            }
            cx.add(xs.getLast());cz.add(zs.getLast());
            xs=cx;zs=cz;
        }
        double[] ax=new double[xs.size()],az=new double[zs.size()];
        for(int k=0;k<ax.length;k++) {ax[k]=xs.get(k);az[k]=zs.get(k);}
        return new Channel(ax,az,half,flare,plainHead,plainEnd,depth,reached);
    }
    /** The traced-over surface at a grid position on the apex's face, folded across a WRAPPED seam as the sampler folds. */
    private double surface(int face,double gx,double gz) {
        double u=2*(gx+.5)/grid.n-1,v=2*(gz+.5)/grid.n-1;
        if(grid.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return terrain.height(face,u,v);
    }
    /** The floor a delta builds under this column, never below what is already there. */
    public double surface(int face,double gx,double gz,double h,int sea) {
        if(deltas.isEmpty()) return h;
        double raised=h;
        // Only this column's own cell is consulted, because every delta that can reach it already stamped
        // itself here at creation. Every delta found is applied and the maximum taken -- never the nearest
        // one -- so two overlapping deltas both raise the floor instead of a choice between them flipping
        // from column to column and cutting a step down the seam where they meet.
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        for(int e=head[cell];e>=0;e=next[e]) {
            double target=lobeSurface(delta[e],gx,gz,h);
            if(target>raised) raised=target;
        }
        // And then the distributaries are CUT through what was raised. A delta that only ever raises ground
        // cannot carry a river anywhere: the plain it builds stands above the waterline by design, so without a
        // channel through it the river arrives at a wall of its own sediment. On this coast the ambient surface
        // is a flat at 63.6 to 64.0 m with the sea at 63, so the gaps between lobes are not enough either.
        //
        // Taken as a MINIMUM over the deltas that reach this column, for exactly the reason the lobes are taken
        // as a maximum: a minimum of continuous functions is continuous, so no nearest-feature choice can flip
        // and print a cliff. Every term equals the raised surface outside its own footprint, so a delta that
        // does not reach here can never deepen anything, and each one tapers to zero at its own boundary, so
        // the cut cannot leave a rim any more than the raise can.
        double opened=raised;
        for(int e=head[cell];e>=0;e=next[e]) opened=Math.min(opened,distributary(delta[e],gx,gz,raised));
        return opened;
    }
    /** Where in a delta a column lies: which mouth built it, how far out as a share of the lobe radius, how much of a
     *  LOBE as opposed to an interdistributary bay is under it, how much plain it carries once the front has faded it,
     *  and how much of it is BAY — the still water between two lobes, faded out at the same front so it has no rim.
     *  R197 grades material by the first three; wetlands read the bay. RT-9: {@code estuary} marks the place of a DROWNED mouth
     *  (no plain, presence and lobe 0): its bay is the estuary supply, and its material is the mud of the tide band. */
    public record Place(int mouth,double radial,double lobe,double presence,double bay,boolean estuary) {
        /** A delta's own place (never an estuary's). */
        Place(int mouth,double radial,double lobe,double presence,double bay) {this(mouth,radial,lobe,presence,bay,false);}
    }
    /** The delta whose lobe reaches furthest over this column, or null outside every one of them.
     *
     *  "Furthest" and not "nearest": the surface takes a maximum over overlapping lobes, so the one that
     *  decides the ground is the one raising it most, and material has to follow the same choice or a column
     *  would be made of a delta that is not the one under it. Where no lobe raises it, the delta whose bay is
     *  deepest there. */
    public Place place(int face,double gx,double gz) {
        if(deltas.isEmpty()) return null;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        Place best=null;double strongest=0;
        Place drowned=null;double flooding=0;
        double cellWidth=grid.config.cellWidth();
        for(int e=head[cell];e>=0;e=next[e]) {
            var d=deltas.get(delta[e]);
            if(d.starved()) {
                // A drowned steep mouth lays no plain, so it is made of nothing. It is an ESTUARY (RT-9): the sea floods the
                // low ground of its floor, and the tide-band flats and the salt-marsh edge read that as bay water.
                if(!estuaries||d.inland()) continue;
                double supply=estuarySupplyOf(delta[e],gx,gz);
                if(supply>flooding) {
                    flooding=supply;
                    double ox=(RiverNetwork.unwrap(grid,gx,d.x())-d.x())*cellWidth,oz=(RiverNetwork.unwrap(grid,gz,d.z())-d.z())*cellWidth;
                    drowned=new Place(d.mouth(),Math.hypot(ox,oz)/d.radius(),0,0,supply,true);
                }
                continue;
            }
            double ox=(RiverNetwork.unwrap(grid,gx,d.x())-d.x())*cellWidth,oz=(RiverNetwork.unwrap(grid,gz,d.z())-d.z())*cellWidth;
            double distance=Math.hypot(ox,oz);
            if(distance>d.radius()*(1+RAGGED_FRONT)) continue;
            double rag=ragged(d,ox,oz),front=front(d,distance,rag);
            if(front<=0) continue;
            double lobe=plain(delta[e],ox,oz,rag,1);
            // The bay is the still water BESIDE the tongues, out to BAY_REACH plain widths from a channel: read as the
            // plain a wider tongue would lay less the plain there is. One minus the lobe everywhere inside the front made
            // the bay a disc about the apex, and the wetland it feeds a ring.
            double presence=lobe*front,bay=Math.max(0,plain(delta[e],ox,oz,rag,BAY_REACH)-lobe)*front;
            double score=presence+1e-3*bay;
            if(score>strongest) {strongest=score;best=new Place(d.mouth(),distance/d.radius(),lobe,presence,bay);}
        }
        // No estuary where a delta exists: a plain laid over this column wins, and the estuary speaks only where none did.
        return best!=null?best:drowned;
    }
    /** The window of a mouth's estuary, in metres from its apex: one to three reaches of the river, grown or cut by the
     *  mouth's own ragged noise, so where the window ends is a frayed curve and never an arc. */
    private double estuaryLimit(Delta d,double ox,double oz) {
        double reaches=ESTUARY_REACHES_MIN+(ESTUARY_REACHES_MAX-ESTUARY_REACHES_MIN)*Noise.unit(d.key()^0x3A5E);
        return reaches*grid.config.cellWidth()*(1+ESTUARY_RAGGED*ragged(d,ox,oz));
    }
    /** RT-9. The labelled raster of one mouth's estuary, built on first use. Only a starved marine mouth has one. */
    public Estuary.Mask estuary(int index) {
        var d=deltas.get(index);
        if(!d.starved()||d.inland()) return null;
        var built=masks.get(index);
        if(built!=null) return built;
        int half=ESTUARY_HALF,w=2*half+1,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        int face=grid.face(d.apexCell());
        boolean wrapped=grid.config.topology()==PlanetConfig.Topology.WRAPPED;
        double[] ground=new double[w*w];boolean[] allowed=new boolean[w*w];
        for(int j=0;j<w;j++) for(int i=0;i<w;i++) {
            double ox=(i-half)*ESTUARY_STEP,oz=(j-half)*ESTUARY_STEP;
            double gx=d.x()+ox,gz=d.z()+oz;
            double u=2*(gx+.5)/grid.n-1,v=2*(gz+.5)/grid.n-1;
            // Past a face's edge on a cube there is no ground to read here: that cell is outside the window.
            if(!wrapped&&(Math.abs(u)>1||Math.abs(v)>1)) {ground[j*w+i]=Double.POSITIVE_INFINITY;continue;}
            double mx=ox*cellWidth,mz=oz*cellWidth;
            ground[j*w+i]=surface(face,gx,gz);
            allowed[j*w+i]=Math.hypot(mx,mz)<=estuaryLimit(d,mx,mz);
        }
        var made=Estuary.label(ground,allowed,w,w,ESTUARY_STEP,sea,Estuary.tide(d.key()),half,half);
        return masks.compareAndSet(index,null,made)?made:masks.get(index);
    }
    /** RT-9. How much estuary water supply this grid position carries from one starved mouth, 0 to 1 (zero off its window). */
    private double estuarySupplyOf(int index,double gx,double gz) {
        var d=deltas.get(index);
        double ox=RiverNetwork.unwrap(grid,gx,d.x())-d.x(),oz=RiverNetwork.unwrap(grid,gz,d.z())-d.z();
        int half=ESTUARY_HALF;
        double fx=ox/ESTUARY_STEP+half,fz=oz/ESTUARY_STEP+half;
        if(fx<0||fz<0||fx>2*half||fz>2*half) return 0;
        var mask=estuary(index);
        return mask==null?0:mask.supplyAt(fx,fz);
    }
    /** RT-9. The estuary supply at a grid position: the largest over every drowned mouth that reaches it. */
    public double estuarySupply(int face,double gx,double gz) {
        if(!estuaries||deltas.isEmpty()) return 0;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        double best=0;
        for(int e=head[cell];e>=0;e=next[e]) if(deltas.get(delta[e]).starved()) best=Math.max(best,estuarySupplyOf(delta[e],gx,gz));
        return best;
    }
    /** The ragged-edge noise of one delta at a point in metres from its apex, -1 to 1: two octaves at a quarter and a
     *  tenth of the plain's radius, on axes turned by the delta's own angle so no two deltas fray along the lattice. */
    private static double ragged(Delta d,double ox,double oz) {
        double angle=Noise.unit(d.key()^0xA11CE)*Math.PI*2,c=Math.cos(angle),s=Math.sin(angle);
        double rx=ox*c-oz*s,rz=ox*s+oz*c;
        double coarse=Math.max(60,d.radius()*.28),fine=Math.max(24,d.radius()*.1);
        double finest=Math.max(10,d.radius()*.04);
        return Noise.clamp(.62*Noise.value(d.key()^0x5EED1,rx/coarse,.37,rz/coarse)+.36*Noise.value(d.key()^0x5EED2,rx/fine,.71,rz/fine)
                +.2*Noise.value(d.key()^0x5EED3,rx/finest,.13,rz/finest),-1,1);
    }
    /** The front: the plain grades out between seven tenths of a ragged radius and the whole of it. */
    private static double front(Delta d,double distance,double rag) {
        double radial=distance/(d.radius()*(1+RAGGED_FRONT*rag));
        return 1-Noise.smooth(Noise.clamp((radial-.7)/.3,0,1));
    }
    /** How much plain the channels lay under a point in metres from the apex, 0 to 1: the maximum over every channel's
     *  segments of a tongue centred on the segment, as wide as the plain at that run (narrow at a channel's head,
     *  widening to its mouth bar), frayed by the ragged noise. A maximum of continuous terms, so the plain has no
     *  seam where two tongues meet and no step where the nearest segment changes. */
    private double plain(int index,double ox,double oz,double rag,double widen) {
        double most=0;
        double scale=(1+RAGGED_WIDTH*rag)*widen;
        for(var channel:networks.get(index)) {
            if(ox<channel.minX||ox>channel.maxX||oz<channel.minZ||oz>channel.maxZ) continue;
            double length=Math.max(1e-6,channel.length());
            for(int k=1;k<channel.x.length;k++) {
                double ax=channel.x[k-1],az=channel.z[k-1],vx=channel.x[k]-ax,vz=channel.z[k]-az,vv=vx*vx+vz*vz;
                double t=vv<=0?0:Noise.clamp(((ox-ax)*vx+(oz-az)*vz)/vv,0,1);
                double fx=ax+vx*t-ox,fz=az+vz*t-oz,dist2=fx*fx+fz*fz;
                double run=channel.run[k-1]+(channel.run[k]-channel.run[k-1])*t;
                double width=Noise.lerp(channel.plainHead,channel.plainEnd,Noise.smooth(Noise.clamp(run/length,0,1)))*scale;
                if(dist2>=width*width) continue;
                double tongue=1-Noise.smooth(Noise.clamp((Math.sqrt(dist2)-width*.5)/(width*.5),0,1));
                if(tongue>most) {most=tongue;if(most>=1) return 1;}
            }
        }
        return most;
    }
    /** One delta's distributary channels: the way through its own plain, from the apex at the end of the river to
     *  open water. Lowering, continuous, and zero outside every channel's corridor. */
    private double distributary(int index,double gx,double gz,double h) {
        var d=deltas.get(index);
        double level=d.level();
        // Ground well above the water is not the delta's to cut (CUT_FULL, CUT_FADE).
        // Nor floor the sea already covers: a channel is the way through dry or barely drowned ground, and cut on through
        // a shelf a metre or two deep it ran on as a groove across the sea floor for a kilometre past the shore.
        double fade=(1-Noise.smooth(Noise.clamp((h-level-CUT_FULL)/CUT_FADE,0,1)))*Noise.smooth(Noise.clamp(h-level+1.5,0,1));
        if(fade<=0) return h;
        double cellWidth=grid.config.cellWidth();
        double ox=(RiverNetwork.unwrap(grid,gx,d.x())-d.x())*cellWidth,oz=(RiverNetwork.unwrap(grid,gz,d.z())-d.z())*cellWidth;
        double result=h;
        for(var channel:networks.get(index)) {
            // A channel that found no open water is not cut: it would be a second river running beside the first down a
            // valley the drainage calls sea, or a ditch ending in a field. The plain it lays still stands.
            if(!channel.reached||ox<channel.minX||ox>channel.maxX||oz<channel.minZ||oz>channel.maxZ) continue;
            double target=level-channel.depth;
            if(target>=result) continue;
            double open=cut(channel,d.key(),ox,oz);
            if(open>0) result=Math.min(result,Noise.lerp(h,Math.min(h,target),open*fade));
        }
        return result;
    }
    /** How fully one channel is cut under a point, 0 to 1, as the maximum over its segments. The channel OPENS OUT as
     *  it goes — a river meeting standing water widens as its banks fall away, and that flare is what makes a mouth
     *  read as a mouth rather than a channel stopping at a face — and its banks wander in width by a noise along its
     *  run, and it shoals away over its last fifth. */
    private static double cut(Channel channel,long key,double ox,double oz) {
        double best=0,length=Math.max(1e-6,channel.length());
        // The widest bank has full flare and a noise multiplier of at most
        // 1.25. Leave slack for rounding in the smoothstep and interpolations.
        // Reject on the same projected distance used by the exact cut below.
        double outer=channel.half*(1+channel.flare)*1.26*1.9;
        double outer2=outer*outer;
        for(int k=1;k<channel.x.length;k++) {
            double ax=channel.x[k-1],az=channel.z[k-1],vx=channel.x[k]-ax,vz=channel.z[k]-az,vv=vx*vx+vz*vz;
            double t=vv<=0?0:Noise.clamp(((ox-ax)*vx+(oz-az)*vz)/vv,0,1);
            double fx=ax+vx*t-ox,fz=az+vz*t-oz,dist2=fx*fx+fz*fz;
            if(dist2>outer2) continue;
            double run=channel.run[k-1]+(channel.run[k]-channel.run[k-1])*t,share=run/length;
            double half=channel.half*(1+channel.flare*Noise.smooth(Noise.clamp((share-.15)/.85,0,1)))
                    *(1+.25*Noise.value(key^0xBA4C,run/(channel.half*9),.29,0));
            double reach=half*1.9;
            if(dist2>=reach*reach) continue;
            double corridor=1-Noise.smooth(Noise.clamp((Math.sqrt(dist2)-half)/(half*.9),0,1));
            // Out in open water the cut shoals away over the last fifth, so its end is not a round cap of the corridor's
            // width, which drew a pill of deeper water off every mouth.
            double close=1-Noise.smooth(Noise.clamp((share-.8)/.2,0,1));
            double open=corridor*close;
            if(open>best) {best=open;if(best>=1) return 1;}
        }
        return best;
    }
    /** One delta's contribution, blended from the ambient floor toward the delta plain by how much plain is under
     *  the column.
     *
     *  Blending from h, rather than returning a height of its own and cutting off at the rim, is what keeps
     *  the edge of a delta continuous. An earlier version returned a fixed value inside its footprint and
     *  nothing outside: where the floor it was building on lay deeper than the lobe's own front value, the
     *  raise-only maximum stepped straight from one to the other and cut a cliff around the whole rim —
     *  the very defect the raise-only design was chosen to avoid, reintroduced at the boundary instead of
     *  between two features. Every taper below therefore reaches zero smoothly, and where it does the
     *  expression returns h exactly. */
    private double lobeSurface(int index,double gx,double gz,double h) {
        var d=deltas.get(index);
        if(d.starved()) return h;// a drowned steep mouth builds no plain; only its channel survives
        double cellWidth=grid.config.cellWidth();
        double ox=(RiverNetwork.unwrap(grid,gx,d.x())-d.x())*cellWidth,oz=(RiverNetwork.unwrap(grid,gz,d.z())-d.z())*cellWidth;
        double distance=Math.hypot(ox,oz);
        if(distance>d.radius()*(1+RAGGED_FRONT)) return h;// beyond the front the tapers below are zero anyway
        // The delta plain stands barely above the waterline at the apex and grades to nothing at its front,
        // which is what makes a delta read as flat, wet ground rather than a hill in the sea.
        // Sized against the water the delta is actually built into: the sea, or the lake level for an inland one.
        // The grade is read at the same ragged radius as the front, or the emergent edge of every plain is an arc of a
        // circle about its apex (R252).
        double rag=ragged(d,ox,oz);
        double crest=d.level()+1.5-6.5*Noise.smooth(Noise.clamp(distance/(d.radius()*(1+RAGGED_FRONT*rag)),0,1));
        if(crest<=h) return h;
        double front=front(d,distance,rag);
        if(front<=0) return h;
        // A delta is built on a shelf. Past the depth its foreset can fill the plain is not laid at all: blended toward
        // its crest over deep water, the mouth bar of a delta on a steep coast stood in the open sea as a fan of
        // shallows with deep water between it and the shore. Read on the traced-over surface, not on h, so the gate
        // is the ground's and a contribution measured over any reference floor keeps its shape.
        double shelf=1-Noise.smooth(Noise.clamp((d.level()-surface(grid.face(d.apexCell()),gx,gz)-SHELF_DEPTH)/SHELF_FADE,0,1));
        if(shelf<=0) return h;
        double relief=plain(index,ox,oz,rag,1)*front*shelf;
        return relief<=0?h:Noise.lerp(h,crest,relief);
    }
    public List<Delta> deltas() {return List.copyOf(deltas);}
    public int count() {return deltas.size();}
    public double widest() {return maxRadius;}
    public int scanSpan() {return scan;}
}
