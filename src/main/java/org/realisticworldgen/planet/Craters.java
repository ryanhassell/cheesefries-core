package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** Impact craters, cut into the COARSE height field before drainage is routed.
 *
 *  Where this runs is the whole design. Every other landform in this model is applied by the sampler, which
 *  keeps it from moving a coastline or disturbing a river grade — but a crater is required to alter drainage
 *  and to hold a lake, and a sampler-only crater can do neither: drainage, lake basins and river grades are
 *  all built from the coarse field, so a depression that exists only at sample time is invisible to them and
 *  a river would run straight through the rim. Modifying the coarse field instead means the rest of the
 *  model discovers the crater on its own — water routes into it because the routing sees a basin, and a lake
 *  appears if the basin holds one, with no crater-specific code in either.
 *
 *  That also makes LOWERING safe here, which it is not at sample time. The recurring failure in this model
 *  is a per-feature quantity that lowers terrain, because the nearest-feature choice flips between columns
 *  and prints the difference as a cliff. A coarse-field edit has no such choice in it: the field is written
 *  once and then interpolated smoothly by everything downstream, exactly as the tectonic relief it sits on
 *  already is. */
public final class Craters {
    /** Apex-rare: craters are the one landform here allowed to be a genuine event rather than a texture. */
    private static final double DENSITY=1.1e-4;
    public record Crater(int cell,double radiusCells,double depth,double rim,double peak) {
        public boolean complex() {return peak>0;}
    }
    private Craters() {}
    /** Cuts craters into {@code height} and returns what it cut, for reporting and tests. */
    public static List<Crater> carve(long seed,PlanetGrid grid,float[] height) {
        int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        var craters=new ArrayList<Crater>();
        // Walked in index order with a deterministic hash per cell, so the set of craters depends only on
        // the seed and the grid -- never on iteration order or on how many were accepted before.
        for(int i=0;i<count;i++) {
            if(height[i]<=sea+12) continue;// a marine impact leaves no basin to route into
            if(Noise.unit(seed*0x9E3779B97F4A7C15L^(i*0x2545F4914F6CDD1DL))>DENSITY) continue;
            // Size is drawn once and everything else follows from it, so a crater is internally consistent:
            // a big one is deep, has a high rim and carries a central peak, a small one is a simple bowl.
            double draw=Noise.unit(seed+i*7919L);
            double radiusCells=Noise.lerp(1.8,7.5,draw*draw);
            double span=radiusCells*cellWidth;
            // Depth-to-diameter of roughly a fifth is what a fresh simple crater carries; the largest are
            // proportionally shallower because they collapse, which is also why they grow a central peak.
            double depth=Noise.clamp(span*.19*(1-.45*draw),6,120);
            // Capped so the floor stays above the waterline, which is what makes a crater LAKE possible.
            // Without it the depth ran to its maximum almost everywhere — a fifth of a 2.5 km diameter is
            // far more than the cap — and every crater excavated straight through sea level: measured
            // floors at Y32, Y13 and Y-35 against a sea level of 63, with the routed spill sitting exactly
            // at 63. Those are not crater lakes, they are bays, and the lake model rightly refuses them
            // because it never treats a cell at or below sea level as a lake. This also subsumes the cap
            // against the floor of the world, since sea level is far above MIN_TERRAIN_Y: a deep crater on
            // low ground would otherwise bottom out on the clamp and leave a dead-flat floor.
            depth=Math.min(depth,height[i]-sea-8);
            if(depth<6) continue;// not enough relief here to leave a basin worth the name
            // The rim is capped against the ceiling for the same reason, though it clamps far less often:
            // it is a narrow ring rather than a floor. The central peak needs no cap — it rebounds from the
            // excavated floor, so it never reaches the ground's original height.
            double rim=Math.min(depth*.34,PlanetModel.MAX_TERRAIN_Y-height[i]-10);
            if(rim<1) continue;
            double peak=radiusCells>4.6?depth*.42:0;
            int separation=(int)Math.ceil(radiusCells*2.6);
            boolean clear=true;
            for(var other:craters) {
                if(grid.face(other.cell())!=grid.face(i)) continue;
                double gap=Math.hypot(grid.x(other.cell())-grid.x(i),grid.z(other.cell())-grid.z(i));
                if(gap<separation+other.radiusCells()) {clear=false;break;}
            }
            if(!clear) continue;
            craters.add(new Crater(i,radiusCells,depth,rim,peak));
        }
        // Stamped only after every site is chosen, so selection screens the ORIGINAL terrain: a crater must
        // not be sited against ground an earlier crater already excavated.
        for(var crater:craters) stamp(grid,height,crater);
        return craters;
    }
    private static void stamp(PlanetGrid grid,float[] height,Crater crater) {
        // The rim reaches beyond the bowl, so the stamp has to cover the rim's outer edge, not the radius.
        int span=(int)Math.ceil(crater.radiusCells()*1.3)+1;
        int centre=crater.cell(),face=grid.face(centre);
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            double r=Math.hypot(dx,dz)/crater.radiusCells();
            if(r>1.3) continue;
            int cell=grid.index(face,grid.x(centre)+dx,grid.z(centre)+dz);
            height[cell]=(float)Noise.clamp(height[cell]+profile(crater,r),
                    PlanetModel.MIN_TERRAIN_Y,PlanetModel.MAX_TERRAIN_Y);
        }
    }
    /** Bowl, rim and central peak as one continuous function of the normalised radius. */
    public static double profile(Crater crater,double r) {
        // Excavation: deepest at the centre, gone by the time the rim starts.
        double bowl=-crater.depth()*(1-Noise.smooth(Noise.clamp(r/.82,0,1)));
        // Ejecta piled around the edge, peaking just outside the bowl and thinning outward.
        double rim=crater.rim()*(1-Noise.smooth(Noise.clamp(Math.abs(r-.95)/.35,0,1)));
        // A large impact rebounds: the floor springs back into a central peak. Small ones do not.
        double peak=crater.peak()<=0?0
                :crater.peak()*(1-Noise.smooth(Noise.clamp(r/.20,0,1)));
        return bowl+rim+peak;
    }
}
