package org.realisticworldgen.planet;

import java.util.Arrays;

/** R407, R415, R416, R417: the character of every reach's valley, settled once when the network is built, and the
 *  profile arithmetic {@link RiverNetwork#valley} fits it into the ground with.
 *
 *  What this replaces. A reach's valley was {@code grade + 1 + slope * (distance past the channel edge)}, faded to a
 *  sentinel between .65 and 1.0 of one fixed radius: a surface of revolution round the displaced centreline. Its height
 *  hung on radial distance alone, so its walls were straight lines at one slope, its rim a circle swept along the reach,
 *  and wherever the upland stood higher than the wall could climb inside the radius -- every mountain valley on SMALL
 *  and MEDIUM -- the fade band itself became the wall: a near-vertical cliff at a constant .65-1.0 of the radius. Seed
 *  847, rendered by ValleyReportMain: on SMALL 87% of measured rims sat between .6 and 1.2 radii and the median rim
 *  varied along its reach by 9.5% (the coefficient of variation), which is a tube; at every head the same arithmetic
 *  closed the valley in a round cup one radius across.
 *
 *  What a valley is instead, section by section (all distances in metres from the displaced centreline):
 *  <ul><li>a FLOOR at the bankfull plain, {@code grade + 1}, from the channel out to {@code width * floorRatio}: many
 *  channel widths for a large gentle river on soft ground, none at all for a small steep one (R415), node-averaged so
 *  the same river widens its floor as it grows;</li>
 *  <li>a WALL at the angle the rock and climate hold -- hard rock and dry country stand steep, soft rock and wet country
 *  lay back, a planet with more erosion lays everything back -- entering the floor through a concave colluvial FOOT;</li>
 *  <li>where the wall cannot reach the upland inside the valley's own extent, the shortfall is spread up the wall by a
 *  sigmoid that is flat at the foot and flat at the extent, so a deep valley in high ground steepens from the foot up
 *  and meets the upland TANGENTIALLY rather than at a cliff: an inner gorge with a convex upper slope, which is what a
 *  river incising faster than its slopes can retreat actually leaves;</li>
 *  <li>a convex SHOULDER where the wall meets the upland: a smooth minimum against the ambient ground whose width is a
 *  share of the wall's own height, sharp on hard rock and in canyons, round on soft wet ground;</li>
 *  <li>ASYMMETRY at bends (the cut-bank side steeper and closer, the slip-off side gentler and further) and SPURS: the
 *  valley's axis swings from side to side of the channel along the reach at about two and a half valley extents, so spurs reach
 *  in from alternate sides of an upland V-valley (R416). The spur phase is carried down the main stem from reach to
 *  reach, so a spur does not restart at every node;</li>
 *  <li>and at the ends, no round caps: a valley HEAD opens upslope as a hollow or a spray of converging hollows that
 *  shallows into the upland (R417); a reach's downstream end runs straight on and closes, over a channel width where
 *  the next reach or the receiving river carries on, and over most of a valley extent into a lake, a sink or the sea.</li></ul>
 *
 *  Every character here is stored at the reach's two NODES, averaged over every reach meeting there, exactly as the
 *  canyon character is, so a valley changes shape along a reach and never steps at a join. */
final class ValleyForm {
    /** How a reach's valley begins: at a node another traced reach feeds, or at a head of one of four kinds. */
    static final byte FED=0,SPRAY=1,AMPHITHEATRE=2,OUTLET=3,SEEP=4;
    /** How a reach's valley ends: the main stem carrying on, a tributary joining a larger river, the sea, or anything
     *  else that is not a traced river (a lake, a sink). */
    static final byte CONTINUES=0,JOINS=1,SEA=2,TERMINAL=3;
    /** The share of the valley radius a valley's extent may use. The rest is the guard band past an end of a reach, where
     *  a section measured across the reach's heading must still close inside the radius the reach scan is complete for. */
    static final double ROOM=.96;
    /** Node-averaged characters, two per reach, index {@code 2*reach} the upstream end: the wall slope the rock and
     *  climate hold, the floor's half-width in metres, the valley's extent as a share of the radius the reach scan
     *  allows, the spur amplitude, the shoulder's share of the wall height, the foot's share of the wall run. The floor
     *  is averaged along the main stem only -- with the reach this one continues and the reach that continues it -- because
     *  it is a size: averaged over every reach at a confluence, a five metre tributary took a floor a hundred and forty
     *  metres wide from the river it joins. */
    final float[] wall,floor,extent,spur,shoulder,foot;
    /** Per reach: spur phase at the upstream end and spur wavelength in metres; head hollow length in metres, the
     *  angle between the hollows of a spray and its skew. */
    final float[] phase,wavelength,hollow,spread,skew;
    /** Per reach, the valley radius the reach scan is complete for, in metres ({@link RiverNetwork#valleyRadius(int)}); and
     *  two per reach, the room a valley's extent may use at each node: {@link #ROOM} of the smaller of the bounds of the
     *  reach and the main-stem reach it continues or is continued by, so the room ramps along a reach from a narrow bound
     *  to a wide one instead of stepping at the node where a river first becomes wide. */
    final float[] bound,room;
    final byte[] start,end,branches;
    /** Per reach, the cell of the traced reach it continues (its largest inflow), or -1 at a head: the reach whose valley
     *  a round join behind this reach's start lies in (RiverNetwork.formedSection). */
    final int[] inflow;
    /** Whether a reach's valley is drawn in the legacy form at its upstream / downstream node, because a waterfall reach
     *  meets it there and every plunge, gorge, sheet and spray formula of that fall is written against the legacy
     *  valley (see {@link #markFalls}). Empty until the falls are chosen. */
    final boolean[] legacyStart,legacyEnd;

    /** @param reach   the reach index of every traced cell, or -1
     *  @param relief  per reach, how far the valley sides stand above the water half a radius out: the MEASURED
     *                 confinement RiverNetwork's hydraulic geometry already uses */
    ValleyForm(long seed,PlanetGrid grid,Drainage drainage,Geology geology,float[] moisture,float[] uplift,RiverNetwork rivers,
               int[] reach,float[] relief,int[] upstream,boolean[] fed,double radius,double wideRadius) {
        int count=grid.count,active=0;
        for(int i=0;i<count;i++) if(reach[i]>=0) active=Math.max(active,reach[i]+1);
        wall=new float[2*active];floor=new float[2*active];extent=new float[2*active];spur=new float[2*active];
        shoulder=new float[2*active];foot=new float[2*active];
        phase=new float[active];wavelength=new float[active];hollow=new float[active];spread=new float[active];skew=new float[active];
        start=new byte[active];end=new byte[active];branches=new byte[active];
        legacyStart=new boolean[active];legacyEnd=new boolean[active];
        bound=new float[active];room=new float[2*active];inflow=new int[active];Arrays.fill(inflow,-1);
        // R415. A reach wide enough to be stamped into the radius-3 scan may cut a valley out to wideRadius: the scan is
        // complete for it (RiverNetwork.WIDE_VALLEY). Measured on the width the stamp itself is decided on.
        for(int i=0;i<count;i++) if(reach[i]>=0)
            bound[reach[i]]=(float)(rivers.effectiveWidth(i,rivers.width(i))>RiverNetwork.NEAR_CAP*grid.config.cellWidth()?wideRadius:radius);
        for(int i=0;i<count;i++) {
            int r=reach[i];if(r<0) continue;
            int to=drainage.downstream(i),up=upstream[i];
            double first=bound[r],last=bound[r];
            if(fed[i]&&up>=0&&reach[up]>=0&&drainage.downstream(up)==i) first=Math.min(first,bound[reach[up]]);
            if(to>=0&&reach[to]>=0&&upstream[to]==i) last=Math.min(last,bound[reach[to]]);
            room[2*r]=(float)(ROOM*first);room[2*r+1]=(float)(ROOM*last);
        }
        double erosion=grid.config.erosion();
        float[] sum=new float[6*count];byte[] meeting=new byte[count];
        float[] own=new float[6*active];
        for(int i=0;i<count;i++) {
            int r=reach[i];if(r<0) continue;
            int to=drainage.downstream(i);
            double hard=geology.province(i).hardness,wet=moisture[i];
            double arid=Noise.smooth(Noise.clamp((.38-wet)/.26,0,1)),humid=Noise.smooth(Noise.clamp((wet-.5)/.3,0,1));
            // The angle a valley side stands at, as rise over run. Calibrated on the ranges geomorphology reports for
            // soil-mantled and rock slopes: weak rock under a wet climate creeps and slides back to 12-15 degrees, strong
            // rock under a dry one holds 30-35, and the planet's erosion setting lays every slope back together. Seed 847:
            // the craton and metamorphic provinces (hardness .78-.94) at middling moisture stand at .52-.60, 27-31
            // degrees; alluvium in wet lowland at .21. The canyon and slot characters steepen it further where they are
            // read (RiverNetwork.formedWall). The legacy wall was .32 everywhere, whatever the rock.
            double slope=(.16+.46*hard)*(1+.35*arid)*(1-.3*humid)*(1.2-.45*erosion);
            double acc=drainage.accumulation(i);
            double size=Noise.smooth(Noise.clamp(Math.log(Math.max(1,acc)/5)/Math.log(80),0,1));
            double confine=Math.max(Noise.clamp(relief[r]/90,0,1),.6*Noise.clamp(uplift[i]/70,0,1));
            double gentle=1-Noise.smooth(Noise.clamp(rivers.gradient(i)/.012,0,1));
            // R415. The floor a river builds is set by what it carries, how gently it flows and how much room the valley
            // gives it: seven half-widths either side for a large gentle river in open country, plus what the floodplain
            // model already says the reach builds, and nothing for a steep small stream. A continuum, not a switch.
            double floorRatio=Noise.clamp(7*gentle*(1-.75*confine)*size+3*rivers.floodiness(i),0,9);
            double floorMetres=rivers.effectiveWidth(i,rivers.width(i))*(1+floorRatio);
            // How far the valley reaches out, as a share of the room the reach scan allows: wider for a larger river and
            // in softer rock, which retreats further for the same incision. Never much under the room: where the upland
            // stands higher than the wall can climb, the extent IS the wall's run, and every metre given up is steepness.
            double reachOut=Noise.clamp(.86+.08*size+.06*(1-hard),.85,1);
            // R416. Spurs belong to confined upland valleys; a wide floor truncates them.
            double spurs=.45*Noise.smooth(Noise.clamp(confine/.7,0,1))*(1-Noise.smooth(Noise.clamp(floorRatio/3,0,1)));
            // The shoulder: a share of the wall's height rounded off where it meets the upland. Hard rock breaks sharp, a
            // wet soil-mantled slope creeps round.
            // A fifth of a soft wet wall's height, a sixteenth of a hard dry one's: the shoulder's width is also the margin the
            // wall must clear the ground by at its extent, so a rounder shoulder is a steeper wall below it.
            double round=Noise.clamp(.22-.12*hard+.06*humid,.06,.26);
            // The colluvial foot: a share of the wall's run over which it lays down onto the floor.
            double apron=Noise.clamp(.22-.1*hard+.12*humid,.08,.34);
            double[] v={slope,floorMetres,reachOut,spurs,round,apron};
            for(int k=0;k<6;k++) own[6*r+k]=(float)v[k];
            for(int node:new int[]{i,to}) {
                if(node<0) continue;
                for(int k=0;k<6;k++) sum[6*node+k]+=(float)v[k];
                meeting[node]=(byte)Math.min(127,meeting[node]+1);
            }
            // Forms of the two ends.
            end[r]=rivers.marine(i)?SEA:to>=0&&reach[to]>=0?(upstream[to]==i?CONTINUES:JOINS):TERMINAL;
            if(fed[i]) {
                start[r]=FED;
                int up=upstream[i];
                if(up>=0&&reach[up]>=0&&drainage.downstream(up)==i) inflow[r]=up;
            }
            else {
                var source=rivers.source(i);
                start[r]=source==RiverNetwork.Source.LAKE?OUTLET
                        :source==RiverNetwork.Source.SPRING||source==RiverNetwork.Source.KARST_SPRING||source==RiverNetwork.Source.BREAK_SPRING
                        ?(rivers.headOnSlope(i)?AMPHITHEATRE:SEEP)// RR-9: an amphitheatre only against a slope, else a flat boil pool
                        :source==RiverNetwork.Source.WETLAND||source==RiverNetwork.Source.SEEP?SEEP:SPRAY;
            }
            // R417. A head hollow runs most of the room the scan allows up past the channel head, a different length at
            // every head; a spray is two or three hollows fanned 18 to 34 degrees apart and skewed to one side.
            long h=seed^(long)i*0x632BE59BD9B4E019L;
            hollow[r]=(float)(.8*bound[r]*(.55+.45*Noise.unit(h)));
            branches[r]=(byte)(Noise.unit(h^0x3C6EF372L)<.4?3:2);
            spread[r]=(float)Math.toRadians(18+16*Noise.unit(h^0xA54FF53AL));
            skew[r]=(float)(.8*Noise.unit(h^0x510E527FL)-.4);
            // Spurs interlock at about two and a half valley half-extents, a little more than the valley's width: a window a
            // kilometre across on LARGE shows two spurs a side, where five half-extents drew a canyon as two straight walls.
            wavelength[r]=(float)Noise.clamp(2.5*reachOut*ROOM*bound[r],32,1600);
        }
        for(int i=0;i<count;i++) {
            int r=reach[i];if(r<0) continue;
            int to=drainage.downstream(i);
            for(int e=0;e<2;e++) {
                int node=e==0?i:to;float n=node<0?1:Math.max(1,meeting[node]);
                float[][] targets={wall,floor,extent,spur,shoulder,foot};
                for(int k=0;k<6;k++) targets[k][2*r+e]=node<0?own[6*r+k]:sum[6*node+k]/n;
            }
            // The floor, along the main stem only (see the field).
            int up=upstream[i];
            floor[2*r]=fed[i]&&up>=0&&reach[up]>=0&&drainage.downstream(up)==i?(own[6*r+1]+own[6*reach[up]+1])/2:own[6*r+1];
            floor[2*r+1]=end[r]==CONTINUES?(own[6*r+1]+own[6*reach[to]+1])/2:own[6*r+1];
            // Spurs die out where a valley opens or ends: at a head, into the sea and into anything that is not a river.
            if(start[r]!=FED) spur[2*r]=0;
            if(end[r]==SEA||end[r]==TERMINAL) spur[2*r+1]=0;
        }
        // R416. The spur phase runs down the main stem: a reach starts where the reach feeding it (its largest inflow)
        // left off, so a spur does not restart at every node. Distance to the outlet orders a flow tree upstream first.
        int[] order=java.util.stream.IntStream.range(0,count).filter(i->reach[i]>=0).boxed()
                .sorted((a,b)->Integer.compare(drainage.distanceToOutlet(b),drainage.distanceToOutlet(a)))
                .mapToInt(Integer::intValue).toArray();
        boolean[] set=new boolean[active];
        for(int i:order) {
            int r=reach[i];
            if(!set[r]) {phase[r]=(float)(2*Math.PI*Noise.unit(seed^(long)i*0x2545F4914F6CDD1DL));set[r]=true;}
            int to=drainage.downstream(i);
            if(to>=0&&reach[to]>=0&&upstream[to]==i&&!set[reach[to]]) {
                phase[reach[to]]=(float)((phase[r]+2*Math.PI*rivers.reachLength(i)/wavelength[r])%(2*Math.PI));
                set[reach[to]]=true;
            }
        }
    }
    /** Marks the reaches whose valley meets a waterfall reach's at a node. Their valley blends to the legacy form over
     *  their last (or first) stretch, so the fall reach's own legacy valley -- tube, round caps and all, which every fall
     *  formula is written against -- is enclosed by ground drawn the same way rather than biting a round alcove into a
     *  new-form wall beside it. */
    void markFalls(PlanetGrid grid,Drainage drainage,int[] reach,RiverNetwork rivers) {
        Arrays.fill(legacyStart,false);Arrays.fill(legacyEnd,false);
        for(var fall:rivers.waterfalls()) {
            int f=fall.from(),to=drainage.downstream(f);
            for(int node:new int[]{f,to}) {
                if(node<0) continue;
                if(reach[node]>=0&&rivers.waterfall(node)==null) legacyStart[reach[node]]=true;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int n=grid.neighbor(node,dx,dz);
                    if(n!=node&&drainage.downstream(n)==node&&reach[n]>=0&&rivers.waterfall(n)==null) legacyEnd[reach[n]]=true;
                }
            }
        }
    }
    /** A node-averaged character along a reach, at s, the reach parameter already passed through the smoothstep every
     *  node-averaged character is interpolated with (RiverNetwork.ends), so it is computed once per evaluation. */
    static double ends(float[] values,int reach,double s) {return values[2*reach]+(values[2*reach+1]-values[2*reach])*s;}
    /** The concave colluvial foot: a wall run p laid onto the floor over a foot of f metres, as a quadratic that meets the
     *  straight wall with the same slope, so the section has no kink at the foot. Returns an equivalent straight run. */
    static double footed(double p,double f) {return p<=0?0:p<f?p*p/(2*f):p-f/2;}
    /** The share of a wall's shortfall taken up at u of the way from the foot to the valley's extent: flat at both ends,
     *  straight between. Concave over the first sixth or so, convex over the last, so the wall leaves the floor gently and
     *  meets the upland tangentially -- no cliff at the extent, which is where the legacy fade put one -- and only 1.18
     *  times the average slope through its middle. The quintic stood a wall at 1.875 times the average and the cubic at
     *  1.5, and a wall made steeper than it has to be reads as a trench however smoothly it is joined: with the cubic the
     *  trench probe found 45% of the ground 30-40 m from SMALL's braided rivers steeper than one in one. */
    static double shortfall(double u) {
        if(u<=0) return 0;
        if(u>=1) return 1;
        double e=.15,m=1/(1-e);
        return u<e?m*u*u/(2*e):u>1-e?1-m*(1-u)*(1-u)/(2*e):m*(u-e/2);
    }
    /** A smooth minimum of width k: the convex shoulder. Exactly {@code h} once the wall stands k over it, and never above
     *  either argument. */
    static double shoulder(double h,double wall,double k) {
        if(k<=1e-9) return Math.min(h,wall);
        double b=Noise.clamp(.5+.5*(wall-h)/k,0,1);
        return Noise.lerp(wall,h,b)-k*b*(1-b);
    }
}
