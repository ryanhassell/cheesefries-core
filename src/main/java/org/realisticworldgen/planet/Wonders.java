package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** The planet's handful of grand landforms: at most one of each kind, placed at the best site the whole
 *  planet offers and held far apart from each other.
 *
 *  These are the only landforms in the model that are SINGULAR. Every other family — landmarks, craters,
 *  dunes, deltas — is a population placed by density and separation, and a population is a texture: it
 *  tells the player what kind of world this is. A wonder is a place. It is worth walking to, it is the
 *  answer to "what is over there", and there is exactly one of it, so it cannot be a texture even by
 *  accident. That is why selection here is a global argmax rather than a density: the rift valley is not
 *  a rift valley that passed a threshold, it is THE best rift site on the planet.
 *
 *  Like {@link Craters} these are cut into the COARSE height field, and for the same reason: the model has
 *  to discover them rather than be told about them. A rift graben that existed only at sample time would
 *  have rivers running across it and no lakes in it, because drainage, lake basins and river grades are all
 *  solved on the coarse field. Cutting the field instead means the rift fills with a chain of lakes, the
 *  fjord floods from the sea, and the inland sea reaches the ocean through its own strait, with no
 *  wonder-specific code in the hydrology at all. Lowering is safe here for the reason set out in
 *  {@code Craters}: a coarse-field edit is written once and then interpolated, so it has none of the
 *  nearest-feature argmin that makes a sampler cut print as a cliff.
 *
 *  Unlike craters they are PERSISTED, because {@code /planet locate wonder} has to work on a world that was
 *  loaded rather than generated. Craters can be forgotten on load — nothing asks where they were — but the
 *  moment a feature is addressable by name it needs an identity that survives a restart.
 *
 *  They make no resource decisions whatever. A wonder moves the coarse height field and stops; ore, loot and
 *  structure placement never read this class, so no wonder can hold anything a player cannot get elsewhere. */
public final class Wonders {
    /** Declaration order is placement order and earlier kinds claim their site first, so the kinds that need
     *  the rarest ground are declared first. A fjord needs a cold mountainous coast, of which a planet may
     *  have very little; a tepui needs only a resistant upland, of which it has plenty. */
    public enum Kind {
        /** A continental graben: a long flat-floored trough between raised shoulders, which fills with a
         *  chain of lakes because drainage finds a line of closed lows where there was a watershed. */
        RIFT_VALLEY("great rift valley"),
        /** A broad basin dropped below the waterline behind a rim with one gap in it. The gap is what makes
         *  it a sea rather than a lake: the ocean reaches in through the strait. */
        INLAND_SEA("near-enclosed inland sea"),
        /** A drowned glacial trough reaching far inland from a mountainous cold coast, its floor well below
         *  sea level between steep walls. */
        FJORD("long fjord"),
        /** An enclosed mountain basin with saddles and spurs along the divide. */
        RING_BASIN("mountain ring basin"),
        /** A flat-topped plateau standing alone above the country around it on near-vertical walls. */
        TEPUI("isolated tepui plateau"),
        /** A semicircular headwall around a flat floor, open on one side: a natural amphitheatre. */
        AMPHITHEATER("natural amphitheatre");
        public final String label;
        Kind(String label) {this.label=label;}
    }
    /** Lengths in CELLS, heights in metres, bearing in radians. {@code halfLength} is along the bearing and
     *  {@code halfWidth} across it; the radial kinds set both to their radius and use the bearing only where
     *  an opening or a strait needs a direction. */
    public record Wonder(Kind kind,int cell,double halfLength,double halfWidth,double bearing,
                         double drop,double rise) {
        /** How far the stamp reaches from the centre, in cells. Separation is measured against this, not
         *  against the nominal half-length, or two wonders could touch at their tapered ends. */
        public double reach() {return Math.max(halfLength*1.06,halfWidth*2.6)+2;}
    }
    private static final Kind[] KINDS=Kind.values();
    private Wonders() {}

    /** Cuts the wonders into {@code height} and returns what it cut, in placement order. */
    public static List<Wonder> carve(long seed,PlanetGrid grid,float[] height,float[] temperature,
                                     float[] uplift,float[] continental,float[] age) {
        return carve(seed,grid,height,temperature,uplift,continental,age,true);
    }
    static List<Wonder> carve(long seed,PlanetGrid grid,float[] height,float[] temperature,
                               float[] uplift,float[] continental,float[] age,boolean shapeLakes) {
        int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth(),n=grid.n;
        // Widely separated, per R125, and measured in CELLS rather than metres so it means the same thing on
        // every preset: a seventh of the grid apart is a seventh of the planet apart whether a cell is 64 m
        // or a kilometre. In metres it would be vacuous on SMALL and unsatisfiable on VERY_LARGE.
        double separation=Math.max(20,n*.14);
        var placed=new ArrayList<Wonder>();
        // Keep every original winner. On a small bounded plane, retry only missing bowls against
        // the occupied footprints, including the sites of kinds later in declaration order.
        boolean retry=grid.config.topology()==PlanetConfig.Topology.BOUNDED
                &&grid.config.side()<=PlanetConfig.Size.SMALL.side;
        for(int pass=0;pass<(retry?2:1);pass++) for(Kind kind:KINDS) {
            if(pass==1) {
                if(kind!=Kind.RING_BASIN&&kind!=Kind.AMPHITHEATER) continue;
                if(placed.stream().anyMatch(w->w.kind()==kind)) continue;
            }
            Wonder best=null,reserve=null;double bestScore=0,reserveScore=0;
            // Walked in index order with a deterministic score per cell, so the chosen site depends only on
            // the seed and the fields — never on iteration order or on what was accepted before it.
            for(int i=0;i<count;i++) {
                double fit=fit(kind,grid,i,height,temperature,uplift,continental,age,sea);
                if(fit<=0) continue;
                // The same jitter the landmark placer uses. Without it an argmax over a smooth field lands on
                // its single arithmetic extreme, which sits in much the same relative place on every seed.
                double score=fit*(.72+.56*Noise.unit(seed^i*6491L+kind.ordinal()*104729L));
                // Everything below this line is comparatively expensive, and it only ever has to run for a
                // site that is already winning, so the cheap score gates it.
                if(score<=bestScore) continue;
                Wonder candidate=shape(kind,seed,grid,i,height,sea,cellWidth,n);
                if(candidate==null||!fits(candidate,grid,height,sea)) continue;
                if(shapeLakes) {
                    var aligned=WonderRelief.align(candidate,grid,height);
                    if(aligned!=candidate&&fits(aligned,grid,height,sea)) candidate=aligned;
                }
                if(pass==0) {
                    if(!clear(candidate,placed,grid,separation)) continue;
                } else {
                    // Prefer the original gap between actual footprints. Only use a closer site
                    // when none has that room, and leave at least one bowl radius untouched.
                    double gap=bowlGap(candidate,placed,grid,separation);
                    if(gap<candidate.halfWidth()) continue;
                    if(gap<separation) {
                        if(score>reserveScore) {reserve=candidate;reserveScore=score;}
                        continue;
                    }
                }
                best=candidate;bestScore=score;
            }
            if(best!=null) placed.add(best);
            else if(reserve!=null) placed.add(reserve);
        }
        if(retry) placed.sort(java.util.Comparator.comparing(Wonder::kind));
        // Choose sites with the original conservative footprint. Narrow the sea across its
        // outlet axis only after placement, so this cannot displace another landmark.
        if(shapeLakes) placed.replaceAll(w->w.kind()!=Kind.INLAND_SEA?w:
                new Wonder(w.kind(),w.cell(),w.halfLength(),w.halfWidth()*(.68+.14*Noise.unit(seed^w.cell())),
                        w.bearing(),w.drop(),w.rise()));
        // Stamped only once every site is chosen, so each wonder is sited against the ORIGINAL terrain and
        // never against ground an earlier wonder already moved. Craters take the same care for the same
        // reason; here it matters more, because these edits are hundreds of metres rather than tens.
        for(var wonder:placed) stamp(grid,height,wonder,shapeLakes);
        return List.copyOf(placed);
    }

    /** Size and orientation for a candidate site, or null where the ground cannot carry the form.
     *
     *  Every vertical magnitude is capped against the room actually available at the site — a drop against
     *  the waterline or the floor of the world, a rise against the terrain ceiling. Without those caps the
     *  clamp in {@link #stamp} does the capping instead, and a clamp does it by FLATTENING: a tepui whose
     *  summit overshoots the ceiling becomes a disc, and a rift whose floor overshoots the world floor
     *  becomes a dead-flat pan. The landmark placer learned this as a decapitated volcano. */
    static Wonder shape(Kind kind,long seed,PlanetGrid grid,int i,float[] height,int sea,
                                double cellWidth,double n) {
        double bearing=2*Math.PI*Noise.unit(seed^i*9176L^kind.ordinal()*7919L);
        double h=height[i],headroom=PlanetModel.MAX_TERRAIN_Y-h-20,above=h-sea;
        double roomBelow=h-PlanetModel.MIN_TERRAIN_Y-10;
        if(headroom<20||roomBelow<20) return null;
        switch(kind) {
            case RIFT_VALLEY: {
                double halfLength=span(n,cellWidth,.10,38_000);
                // A rift floor that reached the waterline would be an arm of the sea rather than a valley,
                // so the drop is capped to leave dry ground: the chain of lakes it collects should be lakes.
                double drop=Math.min(Math.min(230,above-12),roomBelow);
                return drop<40?null
                        :new Wonder(kind,i,halfLength,Math.max(2,halfLength*.11),bearing,drop,Math.min(160,headroomUnder(grid,height,i,halfLength)));
            }
            case INLAND_SEA: {
                double radius=span(n,cellWidth,.055,20_000);
                // The strait has to point AT the ocean, so the bearing is the direction of the nearest open
                // water rather than a hash. A basin with no water in reach cannot have a strait, and a
                // landlocked basin this deep would swallow a continent's drainage instead of joining the
                // sea — so a site with nothing to connect to is refused outright rather than enclosed.
                double toWater=waterBearing(grid,height,i,sea,(int)Math.ceil(radius*1.6));
                if(Double.isNaN(toWater)) return null;
                // Sized to put the floor well BELOW the waterline — that is the whole point of this one — so
                // the drop is measured down PAST sea level rather than capped above it as the others are.
                double drop=Noise.clamp(above+55,40,Math.min(300,roomBelow));
                return drop<40?null:new Wonder(kind,i,radius,radius,toWater,drop,Math.min(95,headroom));
            }
            case FJORD: {
                // Runs inland, which is directly away from the water it opens into.
                double toWater=waterBearing(grid,height,i,sea,4);
                if(Double.isNaN(toWater)) return null;
                double halfLength=span(n,cellWidth,.085,22_000);
                // A fjord is narrow by definition: the length-to-width ratio is what separates it from a bay.
                // Held to a tenth of its length and to roughly a kilometre across, whichever is tighter, and
                // never below one cell — a trough narrower than the grid is a trough the grid cannot hold.
                double halfWidth=Noise.clamp(halfLength*.09,1.2,Math.max(1.2,700/cellWidth));
                double drop=Noise.clamp(above+45,30,Math.min(260,roomBelow));
                return drop<30?null:new Wonder(kind,i,halfLength,halfWidth,toWater+Math.PI,drop,Math.min(200,headroomUnder(grid,height,i,halfLength)));
            }
            case RING_BASIN: {
                double radius=span(n,cellWidth,.042,14_000);
                double rise=Math.min(250,headroomUnder(grid,height,i,radius));
                return rise<80?null
                        :new Wonder(kind,i,radius,radius,bearing,Math.min(Math.min(95,above-20),roomBelow),rise);
            }
            case TEPUI: {
                double radius=span(n,cellWidth,.022,5_500);
                double rise=Math.min(310,headroomUnder(grid,height,i,radius));
                return rise<110?null:new Wonder(kind,i,radius,radius,bearing,0,rise);
            }
            case AMPHITHEATER: {
                double radius=span(n,cellWidth,.024,5_000);
                double rise=Math.min(190,headroomUnder(grid,height,i,radius));
                return rise<70?null
                        :new Wonder(kind,i,radius,radius,bearing,Math.min(Math.min(75,above-15),roomBelow),rise);
            }
            default: return null;
        }
    }
    /** Room under the terrain ceiling over a radial wonder's whole footprint, not only at its centre. R240 put
     *  massifs where a ring basin looks for high ground, and a ring capped against its centre cell raised its
     *  rim over the massif beside it into the ceiling clamp, which planed the rim flat at Y672. */
    private static double headroomUnder(PlanetGrid grid,float[] height,int i,double radius) {
        int face=grid.face(i),cx=grid.x(i),cz=grid.z(i);double highest=height[i];
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++)
            highest=Math.max(highest,height[grid.index(face,cx+(int)Math.round(dx*radius*1.3/4),cz+(int)Math.round(dz*radius*1.3/4))]);
        return PlanetModel.MAX_TERRAIN_Y-highest-20;
    }
    /** A size in cells that is both a fixed fraction of the grid and a bounded distance on the ground.
     *
     *  Neither alone works. A fixed number of CELLS is a wonder 16 km long on SMALL and 250 km long on
     *  VERY_LARGE, where a cell is sixteen times wider; a fixed number of METRES is a quarter of a SMALL
     *  planet and an invisible speck on a VERY_LARGE one. The fraction sets the proportion and the metre cap
     *  stops the largest presets producing something a player would have to fly for an hour to cross. */
    private static double span(double n,double cellWidth,double fraction,double metres) {
        // The floor is in metres for the same reason the ceiling is: on SMALL a cell is 64 m, so the smallest
        // form's fraction of the grid came out 720 m across — a respectable hill and not a wonder. Anything
        // addressable by name has to be worth the walk on every preset, so nothing here is under 1.6 km.
        return Noise.clamp(Math.min(n*fraction,metres/cellWidth),Math.max(4,800/cellWidth),n*.28);
    }

    /** Does the ground under the footprint suit the form? Checked on a coarse lattice rather than every cell:
     *  the point is to reject a site whose far end is in the sea or off a cliff, and the extremes are where
     *  that shows. A per-cell check here would cost more than the placement scan itself. */
    static boolean fits(Wonder w,PlanetGrid grid,float[] height,int sea) {
        double cos=Math.cos(w.bearing()),sin=Math.sin(w.bearing());
        int face=grid.face(w.cell()),cx=grid.x(w.cell()),cz=grid.z(w.cell());
        boolean water=false;
        for(int step=-4;step<=4;step++) {
            double along=w.halfLength()*step/4.0;
            for(int side=-1;side<=1;side++) {
                double across=w.halfWidth()*1.6*side;
                int x=cx+(int)Math.round(along*cos-across*sin),z=cz+(int)Math.round(along*sin+across*cos);
                float ground=height[grid.index(face,x,z)];
                if(ground<=sea) water=true;
                switch(w.kind()) {
                    // A fjord starts AT a coast, so its seaward half is expected to be under water and only
                    // its inland half has to be land. Requiring the whole axis to be dry would reject every
                    // real site; requiring none of it to be would site it in open sea.
                    case FJORD-> {if(step>=2&&ground<=sea) return false;}
                    // The sea's rim is allowed to reach the ocean — it has to, or the strait opens onto
                    // nothing — so only the inner half of the AXIS has to start as land. Note that this is
                    // the inner half by step and not by distance, so the two off-axis points it also covers
                    // sit about 1.7 radii out: the rule is stricter than "the interior must be land" and
                    // pushes the basin a little further inland than the rim alone would require. That is
                    // the conservative direction — a site rejected here is one whose strait would have been
                    // very short — so it is left as it is rather than loosened on an untested hunch.
                    case INLAND_SEA-> {if(Math.abs(step)<=2&&ground<=sea+2) return false;}
                    default-> {if(ground<=sea+4) return false;}
                }
            }
        }
        // The strait is a gap in a rim, and a gap is only a strait if there is water on the other side of it.
        return w.kind()!=Kind.INLAND_SEA||water;
    }
    static boolean clear(Wonder w,List<Wonder> placed,PlanetGrid grid,double separation) {
        for(var other:placed) {
            // Cells on different cube faces have unrelated x/z, so a distance between them is meaningless.
            // Separate faces are far apart by construction, which is the answer the check would give anyway.
            if(grid.face(other.cell())!=grid.face(w.cell())) continue;
            double gap=Math.hypot(grid.x(other.cell())-grid.x(w.cell()),grid.z(other.cell())-grid.z(w.cell()));
            if(gap<separation+w.reach()+other.reach()) return false;
        }
        return true;
    }

    /** The square walked by stamp is deliberately generous. The radial profiles end by 1.28 radii,
     *  and the two long forms fit inside their oriented length and 2.5 half-widths to either side.
     *  Return the smallest gap between those bounds, or a negative value for insufficient centre
     *  separation or a bounded edge that would clamp several stamp offsets to one cell. */
    private static double bowlGap(Wonder w,List<Wonder> placed,PlanetGrid grid,double separation) {
        int x=grid.x(w.cell()),z=grid.z(w.cell());
        double radius=1.3*w.halfWidth(),gap=Double.POSITIVE_INFINITY;
        if(Math.min(Math.min(x,z),grid.n-1-Math.max(x,z))<radius) return -1;
        for(var other:placed) {
            double dx=x-grid.x(other.cell()),dz=z-grid.z(other.cell());
            double distance=Math.hypot(dx,dz);
            if(distance<separation) return -1;
            double toEdge;
            if(other.kind()==Kind.RIFT_VALLEY||other.kind()==Kind.FJORD) {
                double cos=Math.cos(other.bearing()),sin=Math.sin(other.bearing());
                double along=Math.abs(dx*cos+dz*sin)-other.halfLength();
                double across=Math.abs(dz*cos-dx*sin)-2.5*other.halfWidth();
                toEdge=Math.hypot(Math.max(0,along),Math.max(0,across));
            } else toEdge=distance-1.3*other.halfWidth();
            gap=Math.min(gap,toEdge-radius);
        }
        return gap;
    }

    static double fit(Kind kind,PlanetGrid grid,int i,float[] height,float[] temperature,
                              float[] uplift,float[] continental,float[] age,int sea) {
        double above=height[i]-sea;
        if(kind==Kind.FJORD) {
            // A coast, not an inland valley: there has to be open water within a few cells.
            if(above<10||temperature[i]>-.05||!coastal(grid,height,i,sea,4)) return 0;
            return Noise.clamp((-.05-temperature[i])/.45,0,1)*Noise.clamp(relief(grid,height,i,3)/70,0,1);
        }
        if(kind==Kind.INLAND_SEA) {
            // Low continental ground, but not the shoreline itself — a basin cut into the beach is a lagoon.
            // How near the water it has to be is a function of its own radius and so belongs in shape().
            if(above<6||above>80||continental[i]<.45||coastal(grid,height,i,sea,3)) return 0;
            return (1-Noise.clamp(above/80,0,1))*Noise.clamp(continental[i],0,1);
        }
        if(above<18) return 0;
        return switch(kind) {
            // Continental crust pulling APART: a rift is extensional, so it belongs where the interior is
            // thick and quiet rather than where plates are colliding. Scoring it on uplift would have put it
            // in a mountain belt, which is the one place a graben does not form.
            case RIFT_VALLEY->continental[i]<.55||uplift[i]>26?0
                    :Noise.clamp(continental[i],0,1)*(1-Noise.clamp(uplift[i]/26,0,1))
                            *Noise.clamp(above/90,0,1)*Noise.clamp(age[i]/.5,0,1);
            // A ring of mountains needs mountains: active uplift, and ground already standing high.
            case RING_BASIN->uplift[i]<18||above<110?0
                    :Noise.clamp((uplift[i]-18)/50,0,1)*Noise.clamp(above/260,0,1);
            // A table mountain is what is LEFT when everything around it went: old resistant rock on ground
            // that has not itself been carved into relief, or the plateau would already be dissected.
            case TEPUI->above<55||above>340?0
                    :Noise.clamp(age[i]/.55,0,1)*(1-Noise.clamp(relief(grid,height,i,3)/75,0,1))
                            *Noise.clamp(above/140,0,1);
            // A headwall needs a mountain front to be cut into, so this one wants the relief a tepui rejects.
            case AMPHITHEATER->above<90?0
                    :Noise.clamp(relief(grid,height,i,3)/110,0,1)*Noise.clamp(above/180,0,1);
            case INLAND_SEA,FJORD->0;
        };
    }
    /** Height range over a 3x3 ring at the given spacing: local relief without a field to read it from. The
     *  relief field is built much later, after drainage, and wonders are cut long before any of that. */
    private static double relief(PlanetGrid grid,float[] height,int i,int span) {
        float lo=height[i],hi=height[i];int face=grid.face(i),cx=grid.x(i),cz=grid.z(i);
        for(int dz=-span;dz<=span;dz+=span) for(int dx=-span;dx<=span;dx+=span) {
            float h=height[grid.index(face,cx+dx,cz+dz)];
            lo=Math.min(lo,h);hi=Math.max(hi,h);
        }
        return hi-lo;
    }
    private static boolean coastal(PlanetGrid grid,float[] height,int i,int sea,int span) {
        int face=grid.face(i),cx=grid.x(i),cz=grid.z(i);
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++)
            if(height[grid.index(face,cx+dx,cz+dz)]<=sea) return true;
        return false;
    }
    /** Bearing from the site TOWARD the nearest open water within {@code span} cells, or NaN where there is
     *  none. Sampled on a lattice rather than every cell because the span can be a hundred cells across and
     *  a two-cell error in where a coast starts moves the bearing by a fraction of a degree. */
    private static double waterBearing(PlanetGrid grid,float[] height,int i,int sea,int span) {
        int face=grid.face(i),cx=grid.x(i),cz=grid.z(i),bx=0,bz=0,step=Math.max(1,span/24);
        double best=Double.MAX_VALUE;
        for(int dz=-span;dz<=span;dz+=step) for(int dx=-span;dx<=span;dx+=step) {
            if(height[grid.index(face,cx+dx,cz+dz)]>sea) continue;
            double d=dx*(double)dx+dz*(double)dz;
            // Ties broken by scan order rather than left to chance, so the bearing is a function of the
            // field alone and a rebuild of the same planet produces the same strait.
            if(d<best) {best=d;bx=dx;bz=dz;}
        }
        return best==Double.MAX_VALUE?Double.NaN:Math.atan2(bz,bx);
    }

    /** How far this wonder moves the ground at a cell offset from its own centre, in metres.
     *
     *  Public because the stamp is not the only thing that needs to know where a wonder actually IS. Its
     *  footprint is nothing like the square the stamp walks — {@code reach} is a bound generous enough for
     *  separation, not the extent of the form — so anything asking "what did this change" has to ask here
     *  rather than assume a disc. Restating this arithmetic at the call site is how a measurement ends up
     *  describing a region two and a half times too wide and reporting it as fact. */
    public static double displacement(Wonder w,double dx,double dz) {
        return displacement(w,dx,dz,true);
    }
    /** Pass false when reconstructing a planet that predates the new relief. */
    public static double displacement(Wonder w,double dx,double dz,boolean shapeLakes) {
        double cos=Math.cos(w.bearing()),sin=Math.sin(w.bearing());
        double distance=Math.hypot(dx,dz);
        // An angle is UNDEFINED at the centre, and an angular mask evaluated there returns whatever the
        // arithmetic happens to give — which is how a delta apex once grew a two-hundred-metre spike. Every
        // mask that reads this is already zero at the centre; the guard is so that stays true if one of the
        // profiles is ever reshaped.
        double facing=distance<1e-9?0:(dx*cos+dz*sin)/distance;
        double along=(dx*cos+dz*sin)/w.halfLength(),across=(-dx*sin+dz*cos)/w.halfWidth();
        if(shapeLakes&&w.kind()!=Kind.INLAND_SEA) return WonderRelief.displacement(w,along,across);
        // The two equal radii in earlier snapshots describe the original round stamp.
        if(shapeLakes&&w.kind()==Kind.INLAND_SEA&&w.halfWidth()!=w.halfLength()) {
            double radius=Math.hypot(along,across);
            if(radius>=1.28) return 0;
            long key=Noise.mix(w.cell()^Double.doubleToLongBits(w.bearing()));
            // Vary both the position of the shoreline and the height of the enclosing ridges.
            // Keep the central floor, original outlet direction and outer footprint intact.
            double bays=Noise.value(key,along*2.1,0,across*2.1);
            double relief=Noise.value(key+1,along*3.7,0,across*3.7);
            double inset=.13+.10*bays+.03*relief;
            double shaped=profile(w,along,across,radius/(1-inset),facing);
            return shaped<=0?shaped:shaped*Noise.smooth(Noise.clamp((relief+.48)/1.15,0,1));
        }
        return profile(w,along,across,distance/w.halfWidth(),facing);
    }
    private static void stamp(PlanetGrid grid,float[] height,Wonder w,boolean shapeLakes) {
        int reach=(int)Math.ceil(w.reach()),face=grid.face(w.cell()),cx=grid.x(w.cell()),cz=grid.z(w.cell());
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            double delta=displacement(w,dx,dz,shapeLakes);
            if(delta==0) continue;
            int cell=grid.index(face,cx+dx,cz+dz);
            double raised=height[cell]+delta;
            // R240: a rise that would pass the ceiling bends under it instead of being clamped flat against it.
            // The caps in shape() read the ground at the site, and a massif beside a fjord or under a ring's rim
            // stands higher than any lattice of samples is sure to see.
            double knee=PlanetModel.MAX_TERRAIN_Y-50;
            if(delta>0&&raised>knee) raised=Math.max(height[cell],knee+30*Math.tanh((raised-knee)/30));
            height[cell]=(float)Noise.clamp(raised,PlanetModel.MIN_TERRAIN_Y,PlanetModel.MAX_TERRAIN_Y);
        }
    }
    /** The whole shape of a wonder as one continuous function, zero at and beyond its own edge.
     *
     *  {@code along} and {@code across} are normalised to the half-length and half-width, {@code radius} to
     *  the half-width, and {@code facing} is the cosine of the angle between the offset and the bearing —
     *  +1 straight along it, -1 straight against it. */
    public static double profile(Wonder w,double along,double across,double radius,double facing) {
        return switch(w.kind()) {
            case RIFT_VALLEY-> {
                // Flat-floored to half the half-width, then up over the wall, with raised shoulders outside
                // it. The shoulders are what make a graben read as a rift rather than as a wide valley: the
                // ground beside it stands HIGHER than the plateau, because it rebounded as the floor fell.
                double end=1-Noise.smooth(Noise.clamp((Math.abs(along)-.58)/.42,0,1));
                if(end<=0) yield 0;
                double floor=1-Noise.smooth(Noise.clamp((Math.abs(across)-.5)/.5,0,1));
                double shoulder=1-Noise.smooth(Noise.clamp(Math.abs(Math.abs(across)-1.55)/.95,0,1));
                yield end*(w.rise()*shoulder-w.drop()*floor);
            }
            case INLAND_SEA-> {
                double bowl=1-Noise.smooth(Noise.clamp((radius-.18)/.72,0,1));
                // One gap in the rim, and the gap is the point: closed, this is a lake, and a closed basin
                // at this size and depth would swallow a continent's drainage instead of joining the ocean.
                double strait=Noise.smooth(Noise.clamp((.955-facing)/.085,0,1));
                double rim=(1-Noise.smooth(Noise.clamp(Math.abs(radius-1.02)/.26,0,1)))*strait;
                yield w.rise()*rim-w.drop()*bowl;
            }
            case FJORD-> {
                // Full depth from the mouth and shallowing at the head, which is the way round a real one
                // runs: the ice was thickest, and so cut deepest, where it had already gathered near the sea.
                double mouth=Noise.smooth(Noise.clamp((along+.18)/.16,0,1));
                double head=1-Noise.smooth(Noise.clamp((along-.66)/.34,0,1));
                if(mouth<=0||head<=0) yield 0;
                double trough=1-Noise.smooth(Noise.clamp((Math.abs(across)-.45)/.55,0,1));
                // Walls only where the trough has already fallen away, and never seaward of the mouth, where
                // a raised lip would dam the fjord off from the sea that is supposed to fill it.
                double wall=(1-Noise.smooth(Noise.clamp((Math.abs(across)-1.05)/1.15,0,1)))*(1-trough)
                        *Noise.smooth(Noise.clamp((along-.02)/.12,0,1));
                yield mouth*head*(w.rise()*wall-w.drop()*trough);
            }
            case RING_BASIN-> {
                double fade=1-Noise.smooth(Noise.clamp((radius-1.0)/.16,0,1));
                if(fade<=0) yield 0;
                double ring=1-Noise.smooth(Noise.clamp(Math.abs(radius-.80)/.30,0,1));
                double bowl=1-Noise.smooth(Noise.clamp(radius/.62,0,1));
                yield fade*(w.rise()*ring-w.drop()*bowl);
            }
            case TEPUI-> {
                // Flat to within a couple of cells of the edge, then the wall. The steepness comes from the
                // BAND being narrow, not from a low exponent, and that distinction is the whole of this line.
                // A pow(...,.22) taper reads as a table and is continuous, but its gradient is UNBOUNDED where
                // it reaches zero: refined from 0.02 to 0.005 its worst step fell by only 0.42 and was heading
                // for 0.74, because a step that shrinks like spacing^0.22 barely shrinks at all. On the ground
                // that is a vertical rim at the outer edge of the footprint, where the form is supposed to be
                // blending into the country around it. A smoothstep over a two-cell band is as steep as the
                // coarse field can express anyway, and its gradient is finite everywhere.
                double band=Noise.clamp(2.2/w.halfWidth(),.12,.36);
                yield w.rise()*(1-Noise.smooth(Noise.clamp((radius-(.96-band))/band,0,1)));
            }
            case AMPHITHEATER-> {
                double fade=1-Noise.smooth(Noise.clamp((radius-1.05)/.18,0,1));
                if(fade<=0) yield 0;
                // Open on the bearing side, walled everywhere else. This is the one kind whose angular mask
                // is nonzero near the centre, so it is also the one the centre guard exists for.
                double open=Noise.clamp((facing-.05)/.55,0,1);
                double wall=(1-Noise.smooth(Noise.clamp(Math.abs(radius-.82)/.34,0,1)))*(1-open);
                double floor=1-Noise.smooth(Noise.clamp(radius/.72,0,1));
                yield fade*(w.rise()*wall-w.drop()*floor);
            }
        };
    }
}
