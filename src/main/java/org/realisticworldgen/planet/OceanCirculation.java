package org.realisticworldgen.planet;

import java.util.Arrays;

/** Wind-driven surface circulation: a streamfunction whose closed contours ARE the gyres, plus the Ekman
 *  consequences that decide where an ocean is productive and how it moves heat onto a coast.
 *
 *  The velocity field is derived from a streamfunction rather than written directly, because the two
 *  properties that make a current field read as an ocean both fall out of that choice for free. Velocity is
 *  the perpendicular gradient of psi, so the flow is divergence-free — water neither piles up nor drains
 *  away — and every contour of psi closes, which is what a gyre IS. Pinning psi to zero along every coast
 *  then makes the flow parallel to the shore automatically, so a current follows a coastline and turns with
 *  a basin instead of running into the land, with no special case for basin shape anywhere in the code.
 *
 *  Upwelling is a separate and physically distinct thing, and deliberately NOT taken from that field's
 *  divergence, which is zero by construction. Surface water is pushed ninety degrees off the wind — Ekman
 *  transport — and where THAT transport diverges, deep water rises to replace it. Taking its divergence
 *  reproduces both cases that matter without either being special-cased: transport blocked by a shoreline
 *  diverges against it, which is coastal upwelling, and the hemisphere sign flip makes the trades diverge
 *  across the equator, which is the equatorial tongue. */
public final class OceanCirculation {
    private static final int[] DX={1,-1,0,0},DZ={0,0,1,-1};
    /** Target mean current speed. The field is normalized to it so the downstream tuning in sediment
     *  transport reads the same magnitudes whatever a preset's cell size or basin geometry produce. */
    private static final double SPEED=.55;
    private final float[] currentX,currentZ,upwelling,productivity,warmth,stream,maritime;
    private final boolean[] ocean;
    public OceanCirculation(long seed,PlanetGrid grid,float[] height) {
        int count=grid.count,sea=grid.config.seaLevel();var config=grid.config;
        currentX=new float[count];currentZ=new float[count];upwelling=new float[count];
        productivity=new float[count];warmth=new float[count];stream=new float[count];maritime=new float[count];
        ocean=new boolean[count];
        for(int i=0;i<count;i++) ocean[i]=height[i]<=sea;
        float[] distance=distanceToCoast(grid,ocean);
        // The raw field is a breadth-first COUNT, and using it directly put facets and vertical streaks
        // through the whole ocean. Two things do it: the count is an integer, so the central difference
        // that decides western intensification quantises to a step; and the field has a crease along the
        // medial axis between any two coasts, where the nearest shore switches. The streamfunction's
        // gradient IS the current, so a crease in the field is a direction discontinuity in the water —
        // clearly visible as polygonal facets in the current map even though the divergence measured a
        // harmless 0.002, because a finite difference cannot see a kink it straddles. Rounding the field
        // off first removes both, and costs only a slight softening of a quantity that was never meant to
        // be exact to the cell.
        smoothAcrossOcean(grid,ocean,distance,8);
        // Each sea is normalized by its OWN width. A landlocked sea and an open ocean both run a gyre, but
        // one whose reach is measured against the other would either spin far too slowly or not close at all.
        float[] reach=basinReach(grid,ocean,distance);
        // Which way the nearest coast lies, as its OWN smoothed field rather than a gradient read at use
        // time. This matters more than it looks: the northward current is the x-derivative of the
        // streamfunction, and the streamfunction contains this term, so reading it as a local difference
        // made the water's speed depend on the SECOND derivative of a breadth-first count. Smoothing the
        // distance field alone removed the facets but left vertical streaks everywhere from exactly that
        // amplification; the quantity wanted here is which side of a basin a cell sits on, which is a
        // large-scale fact and survives heavy smoothing unharmed.
        // Which half of its basin a cell sits in, taken from the basin's own EXTENT rather than from any
        // derivative of the distance field.
        //
        // Three versions of this used a gradient before the problem was understood, and no amount of
        // smoothing was going to fix it. This term multiplies inside the shape function, so the current —
        // which is already the first derivative of the streamfunction — picks up its derivative too, and a
        // gradient-derived term therefore enters the water as the SECOND derivative of a breadth-first
        // count. The ocean striped vertically no matter how hard the inputs were filtered, and disabling
        // the term outright was what proved where it came from. A basin's western half is a large-scale
        // geometric fact and needs no derivative at all: measured from the component's own x-extent it is
        // piecewise linear, so its gradient is a constant and the water stops caring about cell noise.
        float[] west=westFacingDistance(grid,ocean);
        smoothAcrossOcean(grid,ocean,west,4);
        // Every scratch field here is float rather than double, and the whole ocean fits in one of them
        // eight times over on the largest preset. As double[] these four alone cost 32 MB on VERY_LARGE and
        // helped push the shared test JVM past its 2 GB heap; the circulation is accurate to nowhere near
        // the precision that bought.
        float[] windX=new float[count],windZ=new float[count];
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i),lat=grid.latitude(i);
            // Three-cell zonal wind: easterly trades at the equator, midlatitude westerlies, polar easterlies.
            // The wobble keeps the bands from being perfectly zonal, which would make every gyre a rectangle.
            double wobble=.30*RegionalTerrain.field(seed+601,config,face,u,v,config.side()/3.0);
            windX[i]=(float)(-Math.cos(3*Math.PI*lat)+wobble);
            windZ[i]=(float)(.22*RegionalTerrain.field(seed+607,config,face,u,v,config.side()/2.5));
        }
        for(int i=0;i<count;i++) {
            if(!ocean[i]) continue;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i),lat=grid.latitude(i);
            // Gyre centres sit between the wind extrema, which is where the real ones sit: psi peaks a
            // sixth of the way between the trades and the westerlies rather than under either.
            double gyre=Math.sin(3*Math.PI*lat);
            double span=Math.max(1,reach[i]);
            // Western intensification. A gyre's return flow crowds against the western boundary and runs
            // fast and narrow there — the Gulf Stream and the Kuroshio are this one asymmetry. It is
            // produced by letting psi climb over a shorter distance when the nearest coast lies to the
            // west, so the same streamfunction yields a steeper gradient and a faster current on that side.
            double shape=Noise.smooth(Noise.clamp(distance[i]/span,0,1));
            // Western intensification, as Stommel wrote it: a boundary-layer factor MULTIPLYING the broad
            // interior profile, rising from zero at a west-facing shore to one within a few cells. The
            // narrowness of that rise is the fast current — the same streamfunction climbing over a much
            // shorter distance — and it is why a Gulf Stream exists on one side of an ocean and not the
            // other. As a FACTOR it enters the velocity as a first derivative, like everything else here;
            // an earlier version put the asymmetry inside the shape function as a varying width, which
            // made the water depend on its second derivative and striped the entire ocean.
            double boundary=west[i]==Float.MAX_VALUE?1:1-Math.exp(-west[i]/3.2);
            double eddy=1+.28*RegionalTerrain.field(seed+613,config,face,u,v,config.side()/9.0);
            stream[i]=(float)(gyre*shape*boundary*eddy);
        }
        double total=0;int wet=0;
        for(int i=0;i<count;i++) {
            if(!ocean[i]) continue;
            // Velocity is the perpendicular gradient of the streamfunction, which is what makes it
            // divergence-free and its contours closed.
            currentX[i]=(float)((stream[grid.neighbor(i,0,1)]-stream[grid.neighbor(i,0,-1)])*.5);
            currentZ[i]=(float)(-(stream[grid.neighbor(i,1,0)]-stream[grid.neighbor(i,-1,0)])*.5);
            total+=Math.hypot(currentX[i],currentZ[i]);wet++;
        }
        double scale=wet>0&&total>0?SPEED*wet/total:0;
        for(int i=0;i<count;i++) {currentX[i]*=(float)scale;currentZ[i]*=(float)scale;}
        // Ekman transport: ninety degrees right of the wind in the north, left in the south. The tanh
        // carries that sign flip smoothly across the equator instead of stepping, which both avoids the
        // 1/f singularity the real balance has there and leaves a genuine divergence in the band itself.
        float[] ekmanX=new float[count],ekmanZ=new float[count];
        for(int i=0;i<count;i++) {
            if(!ocean[i]) continue;// transport is zero over land, which is what makes a coast diverge
            double hemisphere=Math.tanh(grid.latitude(i)/.08);
            ekmanX[i]=(float)(hemisphere*windZ[i]);ekmanZ[i]=(float)(-hemisphere*windX[i]);
        }
        double peak=0;
        for(int i=0;i<count;i++) {
            if(!ocean[i]) continue;
            double divergence=(ekmanX[grid.neighbor(i,1,0)]-ekmanX[grid.neighbor(i,-1,0)]
                    +ekmanZ[grid.neighbor(i,0,1)]-ekmanZ[grid.neighbor(i,0,-1)])*.5;
            // Upwelling is where the transport DIVERGES: surface water leaves faster than it arrives, and
            // what replaces it comes from below. The sign is the whole physical content of this line.
            upwelling[i]=(float)divergence;peak=Math.max(peak,Math.abs(divergence));
        }
        if(peak>0) for(int i=0;i<count;i++) upwelling[i]/=(float)peak;
        for(int i=0;i<count;i++) {
            if(!ocean[i]) continue;
            double lift=Math.max(0,upwelling[i]),depth=sea-height[i];
            // Nutrients arrive from below or from the land; light comes from above. Productivity needs
            // both, which is why the open subtropical gyre — deeply stratified, brightly lit, and starved
            // of either source — is the ocean's desert and the narrow upwelling coast is its garden.
            double shelf=1-Noise.smooth(Noise.clamp((depth-180)/420,0,1));
            double runoff=1-Noise.smooth(Noise.clamp(distance[i]/14,0,1));
            double desert=.34*Noise.smooth(Math.abs(stream[i]));
            productivity[i]=(float)Noise.clamp(.52*lift+.30*runoff+.18*shelf-desert,0,1);
            // Poleward flow carries warm water into cold latitudes and equatorward flow does the reverse;
            // upwelled water is cold by definition. Together these are why one ocean coast at a given
            // latitude is temperate and the opposite one is foggy desert.
            // The same smooth hemisphere the Ekman term uses, and for the same reason. Math.signum here put
            // a discontinuity straight down the equator: two adjacent cells on opposite sides of it got
            // opposite signs, so the anomaly jumped by twice the poleward term across a single cell.
            double poleward=currentZ[i]*Math.tanh(grid.latitude(i)/.08);
            warmth[i]=(float)Noise.clamp(.42*poleward-.30*lift,-.5,.5);
        }
        spreadAshore(grid,ocean);
    }
    /** How strongly a cell feels the sea: 1 over water, decaying inland. */
    private static final double MARITIME=5.5;
    private static final int SMOOTHING=6;
    /** Carries the ocean's thermal anomaly onto the land.
     *
     *  This is a real effect before it is a numerical convenience — the air over a current blows inland,
     *  which is why a maritime coast is mild and the interior behind it is not, and why a cold upwelling
     *  current puts a desert on the shore beside it. But it is also REQUIRED for continuity. Applied to
     *  water only, the anomaly put a step of up to its full range into the temperature field at every
     *  shoreline: a per-cell quantity applied to one side of a discrete boundary, which the sampler then
     *  interpolates into a visible climate seam running along every coast. Measured 1.04 against a contract
     *  of 0.35 before this existed. */
    private void spreadAshore(PlanetGrid grid,boolean[] ocean) {
        int count=grid.count;
        float[] carried=new float[count],distance=new float[count];
        Arrays.fill(distance,Float.MAX_VALUE);
        int[] queue=new int[count];int head=0,tail=0;
        for(int i=0;i<count;i++) if(ocean[i]) {carried[i]=warmth[i];distance[i]=0;queue[tail++]=i;}
        while(head<tail) {
            int cell=queue[head++];
            for(int d=0;d<4;d++) {
                int to=grid.neighbor(cell,DX[d],DZ[d]);
                if(to==cell||ocean[to]||distance[to]<Float.MAX_VALUE) continue;
                distance[to]=distance[cell]+1;carried[to]=carried[cell];queue[tail++]=to;
            }
        }
        for(int i=0;i<count;i++) {
            if(ocean[i]) {maritime[i]=1;continue;}
            // A landlocked cell on a planet with no ocean at all never receives a distance.
            double inland=distance[i]==Float.MAX_VALUE?Double.POSITIVE_INFINITY:distance[i];
            maritime[i]=(float)Math.exp(-inland/MARITIME);
            warmth[i]=(float)(carried[i]*maritime[i]);
        }
        // The nearest-source fill leaves flat tiles meeting along the midline between two coasts, and the
        // two sources can differ by the anomaly's whole range -- a warm current on one side of a peninsula
        // and a cold upwelling coast on the other. Those joins are the remaining discontinuity once the
        // waterline one is gone, and they need enough passes to actually round off: at two passes the
        // climate still stepped 0.44 against a contract of 0.35. Smoothing the water as well as the land is
        // both what removes the joint at the shore itself and what the atmosphere does anyway.
        // One scratch buffer reused across passes, rather than a clone per pass. Six clones of a field this
        // size is 24 MB of garbage on the largest preset for no benefit.
        float[] scratch=carried;// finished with, and exactly the right size
        for(int pass=0;pass<SMOOTHING;pass++) {
            for(int i=0;i<count;i++) {
                double sum=warmth[i];int n=1;
                for(int d=0;d<4;d++) {int to=grid.neighbor(i,DX[d],DZ[d]);if(to==i) continue;sum+=warmth[to];n++;}
                scratch[i]=(float)(sum/n);
            }
            System.arraycopy(scratch,0,warmth,0,count);
        }
    }
    /** Rings outward from every shoreline at once, so each ocean cell learns its distance from the nearest
     *  land in cells. Multi-source breadth-first from all coasts is what makes it the NEAREST coast rather
     *  than the nearest coast of some particular basin. */
    private static float[] distanceToCoast(PlanetGrid grid,boolean[] ocean) {
        float[] distance=new float[grid.count];Arrays.fill(distance,Float.MAX_VALUE);
        int[] queue=new int[grid.count];int head=0,tail=0;
        for(int i=0;i<grid.count;i++) if(!ocean[i]) {distance[i]=0;queue[tail++]=i;}
        // A planet with no land at all has no coast to measure from; every cell is equally open ocean.
        if(tail==0) {Arrays.fill(distance,1);return distance;}
        while(head<tail) {
            int cell=queue[head++];
            for(int d=0;d<4;d++) {
                int to=grid.neighbor(cell,DX[d],DZ[d]);
                if(to==cell||!ocean[to]||distance[to]<Float.MAX_VALUE) continue;
                distance[to]=distance[cell]+1;queue[tail++]=to;
            }
        }
        return distance;
    }
    /** Distance, in cells, from the nearest WEST-FACING shore — a coast with its land to the east, which is
     *  the western boundary of the water beside it. Measured from those shores only, so it is a local fact
     *  about the coast a cell sits against rather than about the whole ocean.
     *
     *  A first attempt measured position within the basin's x-extent instead. It was perfectly smooth and
     *  completely useless: the ocean is one connected component spanning the planet, so "the western half"
     *  meant the western half of the WORLD, and every local coast got whatever value its longitude implied.
     *  Western intensification measured 1.03 against an eastern margin — present only by rounding. */
    private static float[] westFacingDistance(PlanetGrid grid,boolean[] ocean) {
        float[] distance=new float[grid.count];Arrays.fill(distance,Float.MAX_VALUE);
        int[] queue=new int[grid.count];int head=0,tail=0;
        for(int i=0;i<grid.count;i++) {
            if(!ocean[i]) continue;
            int east=grid.neighbor(i,1,0);
            if(east!=i&&!ocean[east]) {distance[i]=0;queue[tail++]=i;}
        }
        if(tail==0) {Arrays.fill(distance,Float.MAX_VALUE);return distance;}
        while(head<tail) {
            int cell=queue[head++];
            for(int d=0;d<4;d++) {
                int to=grid.neighbor(cell,DX[d],DZ[d]);
                if(to==cell||!ocean[to]||distance[to]<Float.MAX_VALUE) continue;
                distance[to]=distance[cell]+1;queue[tail++]=to;
            }
        }
        return distance;
    }
    /** Rounds the distance field off, averaging each ocean cell with its ocean neighbours only.
     *
     *  Land is excluded from the average rather than counted as zero: including it would drag the whole
     *  coastal band toward the shoreline and narrow every basin, which is the opposite of what the field
     *  is for. The shore stays pinned at zero because it is never written. */
    private static void smoothAcrossOcean(PlanetGrid grid,boolean[] ocean,float[] field,int passes) {
        float[] scratch=new float[field.length];
        for(int pass=0;pass<passes;pass++) {
            for(int i=0;i<field.length;i++) {
                if(!ocean[i]) {scratch[i]=field[i];continue;}
                double sum=field[i];int n=1;
                for(int d=0;d<4;d++) {
                    int to=grid.neighbor(i,DX[d],DZ[d]);
                    if(to==i||!ocean[to]) continue;
                    sum+=field[to];n++;
                }
                scratch[i]=(float)(sum/n);
            }
            System.arraycopy(scratch,0,field,0,field.length);
        }
    }
    /** The half-width of the sea each ocean cell belongs to, as the deepest distance-from-coast reached
     *  anywhere in its connected component. */
    private static float[] basinReach(PlanetGrid grid,boolean[] ocean,float[] distance) {
        float[] reach=new float[grid.count];int[] queue=new int[grid.count];
        boolean[] seen=new boolean[grid.count];
        for(int start=0;start<grid.count;start++) {
            if(!ocean[start]||seen[start]) continue;
            int head=0,tail=0;queue[tail++]=start;seen[start]=true;float deepest=0;
            while(head<tail) {
                int cell=queue[head++];deepest=Math.max(deepest,distance[cell]);
                for(int d=0;d<4;d++) {
                    int to=grid.neighbor(cell,DX[d],DZ[d]);
                    if(to==cell||!ocean[to]||seen[to]) continue;
                    seen[to]=true;queue[tail++]=to;
                }
            }
            // queue[0,tail) already holds exactly this component, so the width it turned out to have can be
            // stamped straight onto those cells. Walking the component a second time to find them again
            // would also have to distinguish "not yet stamped" from "stamped zero", which a landlocked
            // one-cell sea makes indistinguishable.
            for(int k=0;k<tail;k++) reach[queue[k]]=deepest;
        }
        return reach;
    }
    public float[] currentXField() {return currentX;}
    public float[] currentZField() {return currentZ;}
    public float[] upwellingField() {return upwelling;}
    public float[] productivityField() {return productivity;}
    public float[] warmthField() {return warmth;}
    public float[] maritimeField() {return maritime;}
    public double maritime(int cell) {return maritime[cell];}
    public float[] streamField() {return stream;}
    public boolean isOcean(int cell) {return ocean[cell];}
    public double upwelling(int cell) {return upwelling[cell];}
    public double productivity(int cell) {return productivity[cell];}
    public double warmth(int cell) {return warmth[cell];}
    public double speed(int cell) {return Math.hypot(currentX[cell],currentZ[cell]);}
}
