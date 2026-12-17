package org.realisticworldgen.planet;

import java.util.*;

/** R381. The tepui: the table mountains of the Guiana Shield -- Roraima, Auyan-tepui, Autana -- sandstone plateaus standing
 *  hundreds of blocks over the forest on sheer walls, their summits bare rock cut into mazes of joints and clefts with pools
 *  in them and plants that grow nowhere below, in cloud most of the day, with waterfalls pouring off the rim that blow out
 *  into mist before they reach the ground.
 *
 *  THE CAUSE, every clause a field the model already holds and all of them multiplied, so no single one can carry it:
 *  <ul>
 *  <li>A RESISTANT CAP OVER SOFT ROCK. The cell's stratigraphic column ({@link Lithology#sequence}) is led by quartz
 *      sandstone and carries a mudstone bed under it -- the two sandstone-basin columns and one sedimentary one, and
 *      nothing else. That is the whole mechanism: the cap holds a vertical face while the weak rock under it is worn out
 *      from beneath, so the face RETREATS instead of falling back to a slope. Read from the sequence and not from the
 *      province, because the sequence is what the rock actually is.</li>
 *  <li>OLD CRUST ({@link #AGE_LOW} to {@link #AGE_FULL}). A tepui is what is left of a cover that has been stripped for an
 *      age; on young crust there has not been time.</li>
 *  <li>TECTONICALLY QUIET ({@link #QUIET_FULL} to {@link #QUIET_GONE} of uplift). A shield, not a mountain belt: uplift
 *      folds and breaks a cap, and then the face never gets to retreat in peace.</li>
 *  <li>HIGH RAINFALL ({@link #WET_LOW} to {@link #WET_FULL}) and WARM ({@link #WARM_LOW} to {@link #WARM_FULL}), which is
 *      what strips the weak rock out from under the cap, what stands the cloud against the wall, and what puts water over
 *      the rim. A dry shield of the same rock makes mesas -- R172's scarp retreat -- and not tepuis.</li>
 *  <li>WORN BACK TO A PLAIN ({@link #RELIEF_FULL} to {@link #RELIEF_GONE} of coarse relief), DRY LAND well over the sea and
 *      clear of every channel and lake, and LEVEL over the whole footprint ({@link #LEVEL}), because a tepui stands out of
 *      flat forest and the same cap on a hillside is a cuesta.</li>
 *  </ul>
 *  Connected runs of that potential are shield districts; each carries tepuis in proportion to its potential-weighted area,
 *  and a district big enough carries one at least. A tepui is sited on a cell drawn by potential and kept only where its own
 *  footprint is level, dry, off water, inside one face and clear of every other tepui's reach.
 *
 *  THE FORM. Three bands, and the whole of the point is that none of them is a curve:
 *  <ul>
 *  <li>The SUMMIT is the cap, standing at one level over the plain. Its rim is a closed outline only in the sense a
 *      coastline is: the radius carries three angular octaves for the shape of the cap and then four more read AT THE RIM
 *      POINT ITSELF, from 240 blocks down to 9, so the wall runs out into buttresses and back into re-entrants and is
 *      notched at block scale. Joint-guided CANYONS cut in from the rim and across the cap, splitting a big tepui into
 *      blocks the way the Canon del Diablo splits Auyan-tepui, and past the rim a few OUTLIERS of the cap survive as
 *      separate towers, rarer the further out they stand, because that is what a retreating face leaves. The summit itself
 *      is bare rock cut into a maze by two sets of joints ({@link #clefts}), swelling and dipping over hundreds of blocks
 *      so it is nowhere a plane.</li>
 *  <li>The WALL is a PROFILE and not a slope: a staircase of risers and treads whose count, drop and width are read from a
 *      field along the rim, so a ledge widens, pinches out and comes back along the face, and the face is sheer where it has
 *      none. The last riser lands on the talus.</li>
 *  <li>The TALUS is the apron of everything the wall has already lost, banked against its foot and thinning outward. The
 *      house-sized blocks in it are laid by the build ({@link TepuiColumn}), which a height field cannot hold.</li>
 *  </ul>
 *  THE WATER. The summit is its own catchment and nothing drains onto it, so its drainage is solved on its own surface
 *  ({@link Summit}): a priority flood over the cap fills every closed basin into a POOL and gives each one the level of its
 *  own outlet, and a walk down the filled surface accumulates the catchment through every cell. Where that flow leaves the
 *  cap it goes over the rim, at whatever notch the joints have already cut there, and that is a FALL. Nothing is scattered:
 *  a pool is where the cap holds water and a fall is where the cap sheds it.
 *
 *  Built from the coarse fields alone in {@link PlanetModel}'s constructor, beside the landmarks and the scarp retreat,
 *  because the sampler reads it and it can therefore never ask for a column. Raise-only, so it can neither open a seam nor
 *  cut into anything placed before it, and exactly zero for the cost of one array read off every tepui. */
public final class Tepuis {
    /** Crustal age at which a shield is old enough to have been stripped, and old enough that the cap is all that is left.
     *  Measured at seed 847 over sandstone-led land: age p10 .18-.34, p50 .49, p90 .59, so this takes its older half. */
    public static final double AGE_LOW=.44,AGE_FULL=.60;
    /** Uplift at which the country is quiet enough for a face to retreat in peace, and at which it is gone. Sandstone-led
     *  land runs |uplift| p50 near 0 and p90 7 to 21. */
    public static final double QUIET_FULL=4,QUIET_GONE=26;
    /** Stored moisture at which the rain is heavy enough, and full: the wetter half of sandstone country (p50 .49 to .60). */
    public static final double WET_LOW=.52,WET_FULL=.80;
    /** Stored temperature at which the country is warm enough and at which it is fully tropical. The climate table's warm
     *  band opens at .13; sandstone-led land runs p50 -.15 to -.04 and p90 .19 to .36, so this takes its warm quarter. */
    public static final double WARM_LOW=-.16,WARM_FULL=.18;
    /** Coarse relief in metres at which the country is a plain, and at which it is hill country with no tepui in it. */
    public static final double RELIEF_FULL=36,RELIEF_GONE=115;
    /** Metres over the sea a cell must stand. */
    public static final double ABOVE_SEA=14;
    /** The most the coarse ground may rise and fall over a footprint, in metres, for a tepui to stand on it. */
    public static final double LEVEL=52;
    /** Tepuis per square kilometre of potential-weighted shield, and the least such area that carries one. */
    static final double DENSITY=.36,MIN_DISTRICT=.14;
    /** Plan radius bounds in blocks, before the outline: Roraima's summit is about 10 km across and Autana's a few hundred
     *  metres, and both are tepuis. */
    public static final double RADIUS_MIN=74,RADIUS_MAX=340;
    /** How far past its radius the outline, the wall, the outliers and the talus can carry a tepui, as a factor. */
    public static final double REACH=1.62;
    /** Wall height bounds in metres, before the terrain ceiling caps them: hundreds of blocks is the requirement. */
    public static final double RISE_MIN=95,RISE_MAX=245;
    /** How far out of the rim one riser of the wall runs, in blocks: under two, so the face is all but vertical and a
     *  two-hundred-block wall is twenty blocks wide at its widest rather than a cone. */
    public static final double RISER_MIN=.5,RISER_RANGE=1.5;
    /** Least ground between two tepuis' reaches, in blocks. */
    static final double GAP=140;
    /** The deepest a joint cleft cuts into the cap, in metres, and the share of the rise a canyon takes out. */
    public static final double CLEFT_MAX=12,CANYON_SHARE=.88;
    /** How many cleft spacings apart the master joints are -- the fractures a canyon opens along -- and the share of them
     *  that has opened at all. */
    public static final double MASTER=9,MASTER_SHARE=.40;
    /** How far out of the rim an outlier must stand before it can survive at all, in blocks: nearer than this it would be
     *  a shoulder on the wall rather than a tower standing free of it. */
    public static final double OUTLIER_GAP=20;
    /** Mean spacing of the solution pits on a summit, in blocks, and the share of that lattice that carries one. */
    public static final double PIT_CELL=19,PIT_SHARE=.62;
    /** What an outlet at the rim must gather for its notch to carry a fall: a share of the cap's own area, with a floor, so
     *  a small tepui still sheds its water over an edge somewhere and a big one does not do it in fifty places. */
    public static final double FALL_SHARE=.045,FALL_FLOOR=520;
    /** Spacing of the summit's drainage solve, in blocks, and the most samples a side it will take. */
    static final int SUMMIT_STEP=2,SUMMIT_MAX=520;
    private static final long SALT=0x7E70_1D00L;
    private static final int BIN=96;

    /** One tepui. {@code x, z} is its centre in blocks and {@code base} the level its wall stands out of; {@code radius} is
     *  the mean plan radius before the outline and {@code rise} the height of the cap over the base; {@code strike} is the
     *  direction the main joint set runs and {@code cross} the second's; {@code wet} is how wet its country is, 0..1. */
    public record Tepui(int id,int district,int face,double x,double z,double base,double radius,double rise,
                        double strike,double cross,double spacing,double wet,long seed) {
        /** The furthest from the centre anything of this tepui can stand, in blocks. */
        public double reach() {return radius*REACH;}
    }
    /** Which of the three bands a column stands in. */
    public enum Band {NONE,SUMMIT,WALL,TALUS}

    private final PlanetModel model;
    /** The model this tepui field was built from: the ground a fall's plunge pool meets off the tepui is the country's. */
    PlanetModel model() {return model;}
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    private final List<Tepui> tepuis;
    /** Per coarse cell, the tepui whose reach covers it as id+1; 0 almost everywhere, and the sampler's whole fast path. */
    private final int[] cover;
    private final Map<Long,int[]> bins;
    private final int districts;
    private final String census;

    Tepuis(PlanetModel model,float[] height,float[] moisture,float[] temperature,float[] uplift,float[] age,float[] relief,
           Drainage drainage,LakeGraph lakes,RiverNetwork rivers) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        var config=model.config;double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        int count=grid.count;
        float[] potential=new float[count];
        for(int i=0;i<count;i++) potential[i]=(float)potential(model,i,height,moisture,temperature,uplift,age,relief);
        int[] water=waterDistance(grid,drainage,lakes,rivers,height,sea);
        int[] district=new int[count];Arrays.fill(district,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[count];
        for(int i=0;i<count;i++) {
            if(potential[i]<=0||district[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;district[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&potential[to]>0&&district[to]<0) {district[to]=id;queue[tail++]=to;}
                }
            }
            int[] cells=Arrays.copyOf(queue,tail);Arrays.sort(cells);members.add(cells);
        }
        record Candidate(int district,double radius,long seed) {}
        var candidates=new ArrayList<Candidate>();var weights=new ArrayList<double[]>();int shields=0;
        for(int d=0;d<members.size();d++) {
            int[] cells=members.get(d);
            double area=0,total=0;double[] weight=new double[cells.length];
            for(int k=0;k<cells.length;k++) {
                int c=cells[k];area+=potential[c]*cellArea;
                double field=RegionalTerrain.field(model.seed^SALT^0x5D1DL,config,grid.face(c),grid.u(c),grid.v(c),2200);
                weight[k]=potential[c]*potential[c]*(.4+.6*(field+1)*.5);
                total+=weight[k];weight[k]=total;
            }
            weights.add(weight);
            long districtSeed=Noise.mix(model.seed^SALT^cells[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int n=(int)Math.floor(expected)+(Noise.unit(districtSeed^1)<expected-Math.floor(expected)?1:0);
            if(n==0&&area>=MIN_DISTRICT) n=1;
            n=Math.min(n,Math.max(1,cells.length));
            if(n>0) shields++;
            for(int k=0;k<n;k++) {
                long tepuiSeed=Noise.mix(districtSeed^(k+1)*0xC2B2AE3D27D4EB4FL);
                // Most modest, a few very large: the size of the cap that has survived here.
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(tepuiSeed^5),1.55);
                candidates.add(new Candidate(d,radius,tepuiSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Tepui>();int[] rejected=new int[6];// 0 face edge, 1 under the bar, 2 not level, 3 sea, 4 water on the cap, 5 crowded
        for(var c:candidates) {
            int[] cells=members.get(c.district());double[] weight=weights.get(c.district());
            Tepui tepui=null;int reason=-1;
            // Twelve tries, each a fresh draw from the district: a tepui that cannot stand where the first draw put it is
            // one that stands somewhere else in the same shield, and the size comes down only after several failures rather
            // than at the first river it meets.
            for(int attempt=0;attempt<12&&tepui==null;attempt++) {
                long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw^2)*weight[weight.length-1];
                int k=0;while(k<cells.length-1&&weight[k]<pick) k++;
                int cell=cells[k];
                double[] centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                double tried=c.radius()*(.74+.26*potential[cell])*Math.pow(.90,attempt/4);
                if(tried<RADIUS_MIN*.6) break;
                var made=validate(c.district(),cell,centre[0],centre[1],tried,c.seed(),placed,potential,height,water,moisture,relief,rivers);
                if(made instanceof Tepui t) tepui=t;else reason=(Integer)made;
            }
            if(tepui==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(tepui);
        }
        tepuis=List.copyOf(placed);districts=shields;
        cover=new int[count];
        for(var t:tepuis) {
            int reach=(int)Math.ceil(t.reach()/cw+Math.sqrt(2)/2)+1;
            int cell=grid.cellAt(t.x(),t.z());int face=grid.face(cell),cx=grid.x(cell),cz=grid.z(cell);
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) cover[grid.index(face,cx+dx,cz+dz)]=t.id()+1;
        }
        var building=new HashMap<Long,List<Integer>>();
        for(var t:tepuis) {
            int span=(int)Math.ceil(t.reach())+2;
            for(int bz=Math.floorDiv((int)Math.floor(t.z()-span),BIN);bz<=Math.floorDiv((int)Math.floor(t.z()+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(t.x()-span),BIN);bx<=Math.floorDiv((int)Math.floor(t.x()+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),q->new ArrayList<>()).add(t.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d tepuis in %d shield districts (%d candidates); rejected: %d at a face edge, "
                        +"%d under the bar at the centre, %d on ground that is not level, %d reaching the sea, %d with a channel or lake on the cap, "
                        +"%d crowding another",
                tepuis.size(),tepuis.stream().mapToInt(Tepui::district).distinct().count(),candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5]);
    }

    /** How strongly a coarse cell is tepui country, 0..1: a resistant cap over soft rock on old, quiet, wet, warm, worn
     *  ground well over the sea. Public so the census and the locator ask exactly the question the placement did. */
    public static double potential(PlanetModel model,int cell) {
        return potential(model,cell,null,null,null,null,null,null);
    }
    private static double potential(PlanetModel model,int cell,float[] height,float[] moisture,float[] temperature,
                                    float[] uplift,float[] age,float[] relief) {
        int sea=model.config.seaLevel();
        double h=height!=null?height[cell]:model.height(cell);
        if(h<=sea+ABOVE_SEA) return 0;
        if(!cap(model.lithology.sequence(cell))) return 0;
        double old=ramp(age!=null?age[cell]:model.age(cell),AGE_LOW,AGE_FULL);
        if(old<=0) return 0;
        double up=Math.abs(uplift!=null?uplift[cell]:model.uplift(cell));
        double quiet=1-ramp(up,QUIET_FULL,QUIET_GONE);
        if(quiet<=0) return 0;
        double wet=ramp(moisture!=null?moisture[cell]:model.moisture(cell),WET_LOW,WET_FULL);
        if(wet<=0) return 0;
        double warm=ramp(temperature!=null?temperature[cell]:model.temperature(cell),WARM_LOW,WARM_FULL);
        if(warm<=0) return 0;
        double plain=1-ramp(relief!=null?relief[cell]:model.relief(cell),RELIEF_FULL,RELIEF_GONE);
        return old*quiet*wet*warm*plain;
    }
    /** A resistant quartz-sandstone cap with a weak bed under it: the mechanism, read off the column itself. */
    public static boolean cap(Lithology.Unit[] sequence) {
        if(sequence.length<2) return false;
        if(sequence[0]!=Lithology.Unit.SANDSTONE&&sequence[0]!=Lithology.Unit.RED_SANDSTONE) return false;
        for(int i=1;i<sequence.length;i++) if(sequence[i]==Lithology.Unit.MUDSTONE) return true;
        return false;
    }
    static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}

    /** A tepui where the ground allows one, or the reason (an Integer) it does not. */
    private Object validate(int districtId,int cell,double x,double z,double radius,long tepuiSeed,List<Tepui> placed,
                            float[] potential,float[] height,int[] water,float[] moisture,float[] relief,RiverNetwork rivers) {
        var config=model.config;double cw=config.cellWidth();
        var centre=grid.facePoint(x,z);int face=centre.face();
        // A tepui is as big as the channel-free ground under it allows: the cap is brought in to clear the nearest coarse
        // channel or lake rather than the candidate being thrown away, because a cap with a graded channel cut across it
        // would have the sampler slot a 200-metre gorge through the plateau after this had raised it.
        radius=Math.min(radius,Math.max(0,gap(cell,radius*REACH,water,cw)-cw));
        if(radius<RADIUS_MIN*.60) return 4;
        double gx=(centre.u()+1)*grid.n*.5-.5,gz=(centre.v()+1)*grid.n*.5-.5;
        // And clear of every TRACED stream, in blocks. The gap above is cell centre to cell centre, but a traced line wanders
        // inside its cell, the rim's outline carries the cap well past its mean radius, and a channel's envelope spreads:
        // the tepui's own summit cell's little stream cut a slot to its bed through the cap (MEDIUM at seed 847, terrain
        // 137: a cap at 341 cut to 98 at 11622,2583, the reach running 4.9 blocks away). So the rim at its greatest reach
        // -- which the outline clamps to the tepui's reach less eighteen -- keeps the channel's whole envelope
        // (RiverNetwork.OUTER times its spread width) and a foot's margin between itself and every traced line near it.
        radius=Math.min(radius,tracedClearance(cell,face,gx,gz,radius,cw,rivers));
        if(radius<RADIUS_MIN*.60) return 4;
        double reach=radius*REACH;
        double margin=(reach+24)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        if(potential[cell]<=.08) return 1;
        // The whole reach on one face and on land, the CAP itself off every channel and lake, and the ground under the
        // reach level: a tepui stands out of flat forest. A river at the foot is not a fault -- it is where the falls go --
        // but a coarse channel crossing the cap would have the sampler cut a valley through the plateau after this raises
        // it, which is a gorge through a table mountain and not a tepui.
        int span=(int)Math.ceil(reach/cw)+1;
        int cx=grid.x(cell),cz=grid.z(cell);
        double lo=Double.MAX_VALUE,hi=-Double.MAX_VALUE;
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            double metres=Math.hypot(dx,dz)*cw;
            if(metres>reach+cw) continue;
            int c=grid.index(face,cx+dx,cz+dz);
            if(grid.face(c)!=face) return 0;
            if(height[c]<=sea+2) return 3;
            lo=Math.min(lo,height[c]);hi=Math.max(hi,height[c]);
        }
        if(hi-lo>LEVEL) return 2;
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<o.reach()+reach+GAP) return 5;
        // The cap that has survived: taller where the shield is strongest, and capped so a summit always leaves the
        // headroom the terrain budget reserves above the highest natural block.
        double rise=(RISE_MIN+(RISE_MAX-RISE_MIN)*Math.pow(Noise.unit(tepuiSeed^7),.85))*(.78+.22*potential[cell]);
        rise=Math.min(rise,PlanetModel.MAX_TERRAIN_Y-30-hi);
        if(rise<RISE_MIN*.62) return 2;
        var p=grid.facePoint(x,z);
        // The joint strike from a regional field read as a doubled angle, so neighbouring tepuis of one shield share their
        // jointing -- they are one cap broken along the same fractures -- and the planet's strikes cover every direction.
        double a=RegionalTerrain.field(model.seed^SALT^0x57A1L,config,p.face(),p.u(),p.v(),3400);
        double b=RegionalTerrain.field(model.seed^SALT^0x57B2L,config,p.face(),p.u(),p.v(),3400);
        double strike=.5*Math.atan2(b,a)+.10*(Noise.unit(tepuiSeed^8)-.5);
        double cross=strike+Math.toRadians(62+28*Noise.unit(tepuiSeed^9))*(Noise.unit(tepuiSeed^10)<.5?1:-1);
        double spacing=9+11*Noise.unit(tepuiSeed^11);
        double wet=Noise.clamp((moisture[cell]-WET_LOW)/(1-WET_LOW),0,1);
        return new Tepui(placed.size(),districtId,face,x,z,height[cell],radius,rise,strike,cross,spacing,wet,tepuiSeed);
    }
    /** Blocks of ground kept between a channel's envelope and a cap's greatest reach. */
    static final double STREAM_FOOT=12;
    /** The largest mean radius a cap centred at (gx, gz) can have and keep its rim, at its greatest reach, clear of every
     *  traced reach near it by that reach's own envelope and {@link #STREAM_FOOT}: measured in blocks to the traced line
     *  itself (RiverNetwork.project), never to a cell's centre. */
    private double tracedClearance(int cell,int face,double gx,double gz,double radius,double cw,RiverNetwork rivers) {
        double out=radius*REACH+RiverNetwork.OUTER*cw*RiverNetwork.WIDE_CAP+STREAM_FOOT;
        int span=(int)Math.ceil(out/cw)+2,cx=grid.x(cell),cz=grid.z(cell);
        double best=radius;
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            int from=grid.index(face,cx+dx,cz+dz);
            if(grid.face(from)!=face||!rivers.contains(from)) continue;
            long projection=rivers.project(from,gx,gz);
            double metres=Math.sqrt(RiverNetwork.distanceSquared(projection))*cw;
            double width=rivers.effectiveWidth(from,rivers.channelWidth(from,rivers.fallParameter(from,projection),metres));
            // The rim's greatest reach is the tepui's reach less eighteen (rim()), so the mean radius is what that allows.
            best=Math.min(best,(metres-RiverNetwork.OUTER*width-STREAM_FOOT+18)/REACH);
        }
        return Math.max(0,best);
    }
    /** How far the nearest coarse channel or lake stands from a cell, in blocks, searched only as far as {@code out}. */
    private double gap(int cell,double out,int[] water,double cw) {
        if(water[cell]<=0) return 0;
        int span=(int)Math.ceil(out/cw)+1,face=grid.face(cell),cx=grid.x(cell),cz=grid.z(cell);
        double least=Double.MAX_VALUE;
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            if(water[grid.index(face,cx+dx,cz+dz)]>0) continue;
            least=Math.min(least,Math.hypot(dx,dz)*cw);
        }
        return least;
    }
    /** Cell distance to the nearest surface water, capped: a footprint only needs a bounded clearance. */
    private static int[] waterDistance(PlanetGrid grid,Drainage drainage,LakeGraph lakes,RiverNetwork rivers,float[] height,int sea) {
        int count=grid.count,cap=10;int[] distance=new int[count];Arrays.fill(distance,cap);
        var frontier=new ArrayDeque<Integer>();
        for(int i=0;i<count;i++)
            // The water itself and nothing else: a cell that merely DRAINS into a river carries no channel of its own, and
            // counting those doubled every river's footprint and left a wet shield with nowhere a cap could stand.
            if(height[i]<=sea||lakes.lake(i)>=0||rivers.contains(i)) {distance[i]=0;frontier.add(i);}
        while(!frontier.isEmpty()) {
            int i=frontier.remove();if(distance[i]>=cap) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int j=grid.neighbor(i,dx,dz);
                if(distance[j]>distance[i]+1) {distance[j]=distance[i]+1;frontier.add(j);}
            }
        }
        return distance;
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Tepui> tepuis() {return tepuis;}
    public int districts() {return districts;}
    public String census() {return census;}

    /** Whether any tepui's reach covers a coarse cell. The sampler's gate: one array read for every column in the world,
     *  and false almost everywhere, so nothing else here is ever paid for off a tepui. */
    public boolean reaches(int cell) {return cover[cell]!=0;}
    /** The tepui whose reach a block column lies in, or null. One array read off every tepui, which is almost everywhere. */
    public Tepui at(int cell,double blockX,double blockZ) {
        int id=cover[cell];
        if(id==0) return null;
        var t=tepuis.get(id-1);
        return Math.abs(blockX-t.x())>t.reach()||Math.abs(blockZ-t.z())>t.reach()?null:t;
    }
    public Tepui at(double blockX,double blockZ) {
        if(tepuis.isEmpty()) return null;
        int[] ids=bins.get(key(Math.floorDiv((int)Math.floor(blockX),BIN),Math.floorDiv((int)Math.floor(blockZ),BIN)));
        if(ids==null) return null;
        for(int id:ids) {
            var t=tepuis.get(id);
            if(Math.abs(blockX-t.x())<=t.reach()&&Math.abs(blockZ-t.z())<=t.reach()) return t;
        }
        return null;
    }
    /** Whether any tepui can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(tepuis.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-1,BIN);bz<=Math.floorDiv(minZ+16,BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,BIN);bx<=Math.floorDiv(minX+16,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    // ------------------------------------------------------------------------------------------------------ the form

    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks, so no octave
     *  shares the lattice's axes or the blocks'. */
    double field(long salt,double bx,double bz,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^SALT^salt,(bx*c-bz*s)/scale,0,(bx*s+bz*c)/scale);
    }
    private double unit(long salt,double bx,double bz,double scale,double angle) {return .5+.5*field(salt,bx,bz,scale,angle);}
    /** The rim radius along the bearing of a unit vector, in blocks: three angular octaves for the shape of the cap, then
     *  four more read AT THE RIM POINT ITSELF, from 240 blocks down to 9, for its buttresses, re-entrants and notches. Read
     *  at the rim and not at the column, so every column on one radial line agrees about where its rim is. */
    public double rim(Tepui t,double ux,double uz) {
        double lobes=1+.30*Noise.value(t.seed()^0x11L,1.7*ux+11,0,1.7*uz+11)
                +.17*Noise.value(t.seed()^0x12L,3.9*uz+31,0,3.9*ux+7)
                +.085*Noise.value(t.seed()^0x13L,8.3*ux+3,0,8.3*uz+19);
        double r0=t.radius()*Noise.clamp(lobes,.42,1.45);
        double px=t.x()+ux*r0,pz=t.z()+uz*r0;
        double warp=t.radius()*(.115*field(0x21L,px,pz,240,.31)+.058*field(0x22L,px,pz,86,1.24)
                +.026*field(0x23L,px,pz,29,2.05)+.011*field(0x24L,px,pz,9.5,.77));
        return Noise.clamp(r0+warp,t.radius()*.30,t.reach()-18);
    }
    /** How much of the cap a canyon has taken out at a point, 0 to 1.
     *
     *  A canyon is a MASTER JOINT of the cap's own two sets -- one fracture in every few that has been opened until it cuts
     *  the plateau through, which is what the Canon del Diablo is on Auyan-tepui. So it is drawn by the same machinery the
     *  clefts are ({@link #cleft}) at nine times the spacing, and it inherits what matters: it runs STRAIGHT along a joint
     *  direction, steps sideways between segments the way joints run en echelon, opens over some stretches and is closed
     *  over others, and widens and pinches along its length.
     *
     *  It was first drawn as the zero-set of a long smooth field, and the render of a big cap showed exactly what that is:
     *  one uniform sinuous ribbon meandering across the plateau like a drawn curve, which is the machine-made form R168
     *  forbids. A joint has no meanders in it. */
    public double canyon(Tepui t,double bx,double bz) {
        double px=bx-t.x(),pz=bz-t.z();
        double ca=Math.cos(t.strike()),sa=Math.sin(t.strike()),cb=Math.cos(t.cross()),sb=Math.sin(t.cross());
        double a=master(t.seed()^0xC1L,px*ca+pz*sa,-px*sa+pz*ca,t.spacing()*MASTER);
        double b=master(t.seed()^0xC2L,px*cb+pz*sb,-px*sb+pz*cb,t.spacing()*MASTER*1.37);
        return Noise.clamp(Math.max(a,b),0,1);
    }
    /** One master joint set: how much of the cap its nearest OPEN canyon has taken here, 0 off every canyon. */
    private double master(long salt,double u,double v,double spacing) {
        int i0=(int)Math.floor(u/spacing);double best=0;
        for(int i=i0-1;i<=i0+1;i++) {
            long h=Noise.mix(seed^SALT^salt^(long)i*0x9E3779B97F4A7C15L);
            // Only a few master joints on a cap have opened at all; the rest are seams.
            if(Noise.unit(h^0x01L)>MASTER_SHARE) continue;
            double p=spacing*(i+.5+.8*(Noise.unit(h)-.5))
                    +26*Noise.value(h^0x11L,v/210,0,3.5)+7*Noise.value(h^0x12L,v/46,0,1.5);
            // Open over stretches a couple of hundred blocks long, so a canyon runs in from one side, widens and ends.
            double open=Noise.value(h^0x21L,v/150,0,2.1)+.55*(Noise.unit(h^0x22L)-.5);
            if(open<.02) continue;
            double strength=Noise.clamp((open-.02)/.45,0,1);
            double half=(3.5+11*Noise.unit(h^0x31L))
                    *(.30+.70*Noise.clamp(.5+.9*Noise.value(h^0x33L,v/58,0,.8),0,1));
            double d=Math.abs(u-p)-1.2*Noise.value(h^0x34L,v/6.5,0,1.1);
            best=Math.max(best,strength*Noise.smooth(Noise.clamp((half-d)/2.2,0,1)));
        }
        return best;
    }
    /** The joint maze cut into the cap: how many metres the summit is sunk at a point by the clefts. */
    public double clefts(Tepui t,double bx,double bz) {
        double px=bx-t.x(),pz=bz-t.z();
        double ca=Math.cos(t.strike()),sa=Math.sin(t.strike()),cb=Math.cos(t.cross()),sb=Math.sin(t.cross());
        // The maze is coarse in places and fine in others: one spacing over the whole cap made the clefts a ruled set of
        // parallel lines, which is the lattice R168 forbids however much each line wanders.
        double coarse=t.spacing()*(.68+.64*unit(t.seed()^0xA1L,bx,bz,210,.83));
        double a=cleft(t.seed()^0xA5L,px*ca+pz*sa,-px*sa+pz*ca,coarse);
        double b=cleft(t.seed()^0xB6L,px*cb+pz*sb,-px*sb+pz*cb,coarse*(1.15+.55*Noise.unit(t.seed()^0xB7L)));
        // NEITHER SET LEADS. Weighted one against the other the summit was striped in one direction; the deeper of the two
        // takes the cleft and the other adds to it, so a crossing is deeper than either -- which is where a shaft opens on
        // a real summit -- and the plan reads as a maze of blocks rather than as a comb.
        double joints=Math.max(a,b)+.45*Math.min(a,b);
        // And the pits: rounded solution hollows that owe nothing to the joints, a few blocks across and a few deep, which
        // is what actually holds the water on a quartzite summit.
        return Math.min(CLEFT_MAX+7,joints+pit(t,bx,bz));
    }
    /** A solution pit: a rounded hollow on a jittered lattice, most cells empty, deeper where the joints already cross. */
    private double pit(Tepui t,double bx,double bz) {
        int cx=(int)Math.floor(bx/PIT_CELL),cz=(int)Math.floor(bz/PIT_CELL);
        double deepest=0;
        // Pits come in DISTRICTS: a stretch of cap pitted and puddled, then a stretch of bare rock with none. Spread at
        // one rate over the whole summit they paved it, and a cap paved in one texture is the uniform sheet R168 forbids.
        double where=Noise.clamp(unit(t.seed()^0x9171L,bx,bz,150,1.42)*1.9-.62,0,1);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            long h=Noise.mix(seed^SALT^t.seed()^0x9170L^(long)(cx+dx)*0x9E3779B97F4A7C15L^(long)(cz+dz)*0x632BE59BD9B4E019L);
            if(Noise.unit(h^1)>PIT_SHARE*where) continue;
            double px=(cx+dx+Noise.unit(h^2))*PIT_CELL,pz=(cz+dz+Noise.unit(h^3))*PIT_CELL;
            double rx=1.6+5.4*Noise.unit(h^4),rz=rx*(.55+.9*Noise.unit(h^5));
            double turn=6.2831853*Noise.unit(h^6),c=Math.cos(turn),sn=Math.sin(turn);
            double ux=(bx-px)*c+(bz-pz)*sn,uz=-(bx-px)*sn+(bz-pz)*c;
            // The rim of a pit is scalloped, never a circle.
            double lobe=1+.30*Noise.value(h^7,ux*.19,0,uz*.19)+.16*Noise.value(h^8,ux*.55,0,uz*.55);
            double q=Math.hypot(ux/(rx*lobe),uz/(rz*lobe));
            if(q>=1) continue;
            deepest=Math.max(deepest,(1.2+4.6*Noise.unit(h^9))*Noise.smooth(Noise.clamp((1-q)/.42,0,1)));
        }
        return deepest;
    }
    /** One joint set at a point: how deep its nearest OPEN cleft cuts here, 0 off every cleft. */
    private double cleft(long salt,double u,double v,double spacing) {
        int i0=(int)Math.floor(u/spacing);double best=0;
        for(int i=i0-2;i<=i0+2;i++) {
            long h=Noise.mix(seed^SALT^salt^(long)i*0x9E3779B97F4A7C15L);
            // Off any spacing, wandering along its own length and stepping sideways between segments the way joints run en
            // echelon, so two neighbouring clefts converge, part and jog rather than running parallel.
            double p=spacing*(i+.5+.72*(Noise.unit(h)-.5))+.30*spacing*Noise.value(h^0x11L,v/34,0,3.5)
                    +.12*spacing*Noise.value(h^0x12L,v/8.5,0,1.5);
            // Open along some stretches and closed along others: a closed joint is a seam in the rock and not a cleft. Read
            // at twenty-six blocks and not sixty, and with a second field a few blocks long multiplying the depth, so a
            // cleft is a chain of pockets and short slots down the joint -- which is what holds pools. Read slowly it cut
            // a canal the whole way across the cap, and a summit of parallel canals is a lattice (R168).
            double open=.95*Noise.value(h^0x21L,v/26,0,2.1)+.8*(Noise.unit(h^0x22L)-.5);
            if(open<.06) continue;
            double strength=Noise.clamp((open-.06)/.52,0,1);
            double pocket=Noise.clamp(.40+.85*Noise.value(h^0x35L,v/8.5,0,2.7),0,1);
            double half=.55+1.4*Noise.unit(h^0x31L)+1.2*Math.max(0,Noise.value(h^0x32L,v/19,0,.9));
            double depth=(2+(CLEFT_MAX-2)*Noise.unit(h^0x33L))*strength*pocket;
            double d=Math.abs(u-p)-.55*Noise.value(h^0x34L,v/3.1,0,1.1);
            best=Math.max(best,depth*Noise.smooth(Noise.clamp((half+1.1-d)/1.9,0,1)));
        }
        return best;
    }
    /** The cap's top over the base before the clefts and the canyons: not a plane, but broad swells and dips over hundreds
     *  of blocks, so the summit drains somewhere and holds water somewhere else. */
    public double crown(Tepui t,double bx,double bz) {
        // The cap is TILTED, a few tens of metres across its width, because a bed that has been lifted is never level and a
        // summit that is level drains off every bearing at once and gathers nothing. The tilt is what makes the summit's
        // water run somewhere, so the pools stand at one end of it and the falls come off the other.
        double tilt=t.rise()*.065*((bx-t.x())*Math.cos(t.strike()+1.1)+(bz-t.z())*Math.sin(t.strike()+1.1))/Math.max(40,t.radius());
        return t.rise()+tilt+16*field(t.seed()^0x41L,bx,bz,430,.63)+6*field(t.seed()^0x42L,bx,bz,124,2.21)
                +2.2*field(t.seed()^0x43L,bx,bz,34,1.07);
    }
    /** The summit surface over the base: the crown, less the joint maze and any canyon. */
    public double summit(Tepui t,double bx,double bz) {
        double top=crown(t,bx,bz)-clefts(t,bx,bz);
        double cut=canyon(t,bx,bz);
        return cut<=0?top:top-cut*CANYON_SHARE*t.rise();
    }
    /** An outlier of the cap standing past the rim, 0..1 of its height: the bar a remnant must clear rises with distance, so
     *  remnants are broad and common against the wall and rare and narrow far out, which is what a retreating face leaves. */
    private double outlier(Tepui t,double bx,double bz,double out) {
        // A remnant stands CLEAR of the wall, with talus between: one banked against the face is not an outlier, it is a
        // shoulder, and the section of a big cap showed that -- one side of the tepui a knife edge and the other a smooth
        // ramp two hundred blocks wide, because the remnant field was merging into the wall and then dying away outward.
        double clear=Noise.smooth(Noise.clamp((out-OUTLIER_GAP)/14,0,1));
        if(clear<=0) return 0;
        double far=Noise.clamp(out/(t.radius()*(REACH-1)),0,1);
        double patch=.72*field(t.seed()^0x61L,bx,bz,74,.44)+.28*field(t.seed()^0x62L,bx,bz,27,1.9);
        // The bar is high even against the wall and unreachable at the outer limit, and the band it crosses is four blocks
        // wide, so a remnant is a TOWER with its own sheer side. Read as a smooth blob it was a fillet banked against the
        // face, and the wall behind it stopped being a wall.
        return clear*Noise.smooth(Noise.clamp((patch-(.40+.66*far))/.055,0,1))*(.55+.45*(1-far));
    }
    /** The wall's staircase at the rim point: how much of the cap's height is still standing at {@code d} blocks out, and
     *  how far out the last riser lands. The bench count, each riser's drop and run and each tread's width are read from
     *  fields ALONG the rim, so a ledge widens, pinches out and comes back along the face rather than ringing the tepui. */
    private double[] staircase(Tepui t,double rimX,double rimZ,double d) {
        int benches=1+(int)Math.floor(unit(t.seed()^0x71L,rimX,rimZ,96,.53)*3.999);
        double remaining=1,at=0,answer=-1;
        for(int k=0;k<benches;k++) {
            boolean last=k==benches-1;
            // Most of the drop goes in the first riser: a tepui wall is SHEER, and a wall that spread its height evenly
            // over three risers and their treads read as a forty-five degree cone on the first render of it.
            double share=last?remaining:remaining*(.48+.40*unit(t.seed()^(0x72L+k*17L),rimX,rimZ,58,1.31+k));
            double run=RISER_MIN+RISER_RANGE*unit(t.seed()^(0x73L+k*17L),rimX,rimZ,44,.19+k);
            if(answer<0&&d<at+run) answer=remaining-share*Noise.smooth((d-at)/run);
            at+=run;remaining-=share;
            if(last) break;
            // A tread only where the slower field says a weak bed has weathered back HERE: a quarter of the circuit carries
            // ledges and the rest of the face has none, so a ledge widens, pinches out and comes back along the wall.
            double wide=Noise.clamp(unit(t.seed()^(0x75L+k*17L),rimX,rimZ,150,.9+k)*2.6-1.45,0,1);
            double tread=(1.4+10.5*unit(t.seed()^(0x74L+k*17L),rimX,rimZ,71,2.4+k))*wide;
            if(answer<0&&d<at+tread) answer=remaining;
            at+=tread;
        }
        return new double[]{answer<0?0:answer,at};
    }

    /** Where a column stands on a tepui, resolved once: how far out of the rim it is, the rim point it answers to, how high
     *  the tepui wants the ground over its base, which band it is in and how deep the talus is under it. */
    public record Place(Tepui tepui,double out,double rimX,double rimZ,double above,Band band,double talus) {}
    public static final Place NOWHERE=new Place(null,0,0,0,0,Band.NONE,0);

    /** The tepui's form at a block column. Pure, and the one answer the sampler, the biome, the build, the census and the
     *  renders all read. */
    public Place place(Tepui t,double bx,double bz) {
        if(t==null) return NOWHERE;
        double dx=bx-t.x(),dz=bz-t.z(),r=Math.hypot(dx,dz);
        if(r>t.reach()) return NOWHERE;
        double ux=r<1e-6?1:dx/r,uz=r<1e-6?0:dz/r;
        double rimR=rim(t,ux,uz);
        double rimX=t.x()+ux*rimR,rimZ=t.z()+uz*rimR;
        // The block-scale rag on the wall's own line. Without it the staircase's treads would ring the tepui as contours,
        // which is the machine-made form R168 forbids.
        double jitter=1.25*field(t.seed()^0x81L,bx,bz,7.5,1.61)+.7*field(t.seed()^0x82L,bx,bz,3.1,.44);
        double out=r-rimR+jitter;
        // The apron is not a ring: long stretches of wall have shed almost nothing and others are banked deep, so both its
        // reach and its depth are read from slow fields along the rim with the whole of their range in play.
        double bank=Noise.clamp(unit(t.seed()^0x94L,rimX,rimZ,230,1.9)*1.7-.36,0,1);
        double talusRun=14+96*unit(t.seed()^0x91L,rimX,rimZ,150,.87)*(.35+.65*bank);
        double talusH=Math.min(t.rise()*.30,(4+40*unit(t.seed()^0x92L,rimX,rimZ,96,2.3))*(.25+.75*bank));
        double[] stair=staircase(t,rimX,rimZ,Math.max(0,out));
        double talus=talusH*Math.pow(Math.max(0,1-Math.max(0,out-stair[1])/talusRun),1.7)
                *(.72+.28*unit(t.seed()^0x93L,bx,bz,17,1.9));
        if(out<=0) {
            double top=summit(t,bx,bz);
            // A canyon cut clean through the cap is not summit: it is a wall and a floor inside the tepui.
            Band band=top>t.rise()*.45?Band.SUMMIT:Band.WALL;
            return new Place(t,out,rimX,rimZ,Math.max(top,talus),band,talus);
        }
        double standing=stair[0]*(crown(t,rimX,rimZ)-.5*clefts(t,rimX,rimZ));
        double remnant=outlier(t,bx,bz,out)*(crown(t,bx,bz)-clefts(t,bx,bz))
                *Noise.smooth(Noise.clamp((t.reach()-r)/40,0,1));
        double above=Math.max(Math.max(standing,remnant),talus);
        Band band=above>talus+2.5?Band.WALL:talus>1.2?Band.TALUS:Band.NONE;
        return new Place(t,out,rimX,rimZ,above,band,talus);
    }
    public Place place(double bx,double bz) {return place(at(bx,bz),bx,bz);}

    /** Raise-only relief at a column, and exactly zero outside every reach for the cost of one array read. Called by the
     *  sampler for every column in the world, so the gate comes first and nothing is allocated off a tepui. */
    public double relief(int cell,double blockX,double blockZ,double h) {
        var t=at(cell,blockX,blockZ);
        if(t==null) return 0;
        var p=place(t,blockX,blockZ);
        if(p.band()==Band.NONE) return 0;
        // The envelope takes the whole form to nothing at the reach, so the base a wall stands out of can never print a step
        // where the tepui ends: every term above is already zero there and this makes the last one so too.
        // Only OUTSIDE the rim: the cap is the cap to its edge. The rim's outline reaches as far as eighteen blocks inside the
        // reach, where this fade is barely half, and faded there the summit's outer lobes stood tens of blocks under their
        // own level -- 328 of MEDIUM's 1,070 summit samples cut more than eight under the cap at terrain 137, a third of the
        // cap holes the guard counts (TepuiCapTests).
        double envelope=p.out()<=0?1:Noise.smooth(Noise.clamp((t.reach()-Math.hypot(blockX-t.x(),blockZ-t.z()))/34,0,1));
        return Math.max(0,(t.base()+p.above()-h)*envelope);
    }

    // ------------------------------------------------------------------------------------------ the summit's drainage

    /** The solved drainage of one summit: which cells hold a pool and to what level, how much catchment drains through each,
     *  and where the flow leaves the cap over the rim. Built on first use, from the form alone. */
    public static final class Summit {
        public final Tepui tepui;
        public final int x0,z0,side,step;
        /** The summit surface at each sample, in metres over the base; NaN off the cap. */
        final float[] top;
        /** The filled surface: the level standing water reaches, equal to {@link #top} where nothing is held. */
        final float[] fill;
        /** Square blocks of catchment draining through each sample. */
        final float[] flow;
        /** The falls that leave this summit, biggest catchment first. */
        public final List<Fall> falls;
        /** How many separate pools stand on it, how many square blocks they cover, and how much cap there is. */
        public final int pools;
        public final double poolArea,capArea;
        Summit(Tepuis owner,Tepui t) {
            tepui=t;
            int span=(int)Math.ceil(t.reach());
            step=2*span/SUMMIT_STEP+1>SUMMIT_MAX?(int)Math.ceil(2.*span/SUMMIT_MAX):SUMMIT_STEP;
            side=2*span/step+1;
            x0=(int)Math.floor(t.x())-span;z0=(int)Math.floor(t.z())-span;
            top=new float[side*side];fill=new float[side*side];flow=new float[side*side];
            Arrays.fill(top,Float.NaN);
            double cap=0;
            for(int k=0;k<side;k++) for(int i=0;i<side;i++) {
                double bx=x0+(double)i*step,bz=z0+(double)k*step;
                var p=owner.place(t,bx,bz);
                // The cap only: the wall and a canyon floor drain off the summit rather than across it.
                if(p.band()==Band.SUMMIT) {top[k*side+i]=(float)p.above();cap+=(double)step*step;}
            }
            capArea=cap;
            // PRIORITY FLOOD. Every cell on the edge of the cap spills over the wall, so the flood starts there and works
            // inward: a cell's water level is the lowest level on any path out, which is the level its own basin fills to.
            var heap=new PriorityQueue<long[]>(Comparator.comparingDouble(a->Double.longBitsToDouble(a[0])));
            boolean[] done=new boolean[side*side];
            for(int k=0;k<side;k++) for(int i=0;i<side;i++) {
                int at=k*side+i;
                if(Float.isNaN(top[at])) continue;
                boolean edge=i==0||k==0||i==side-1||k==side-1;
                for(int s=0;s<4&&!edge;s++) {
                    int ni=i+DX[s],nk=k+DZ[s];
                    if(ni<0||nk<0||ni>=side||nk>=side||Float.isNaN(top[nk*side+ni])) edge=true;
                }
                if(edge) {fill[at]=top[at];done[at]=true;heap.add(new long[]{Double.doubleToRawLongBits(top[at]),at});}
            }
            // The flood's own tree is kept: the cell a given cell was reached FROM is the first step of the lowest path out
            // of it, which is where its water goes once its basin has filled. Without it the flow below dies inside every
            // pool, because a filled pool's surface is flat and steepest descent has nowhere to go.
            int[] parent=new int[side*side];Arrays.fill(parent,-1);
            int[] rank=new int[side*side];Arrays.fill(rank,-1);int order=0;
            while(!heap.isEmpty()) {
                long[] e=heap.poll();int at=(int)e[1];
                if(rank[at]>=0) continue;
                rank[at]=order++;
                int i=at%side,k=at/side;
                for(int s=0;s<4;s++) {
                    int ni=i+DX[s],nk=k+DZ[s];
                    if(ni<0||nk<0||ni>=side||nk>=side) continue;
                    int to=nk*side+ni;
                    if(done[to]||Float.isNaN(top[to])) continue;
                    double raised=Math.max(top[to],fill[at]);
                    fill[to]=(float)raised;done[to]=true;parent[to]=at;
                    heap.add(new long[]{Double.doubleToRawLongBits(raised),to});
                }
            }
            // FLOW. Every cell drains to its lowest neighbour on the FILLED surface, which is what a basin does once it has
            // filled and started to spill; walking the cells from high to low accumulates the catchment through each.
            double cellArea=(double)step*step;
            Arrays.fill(flow,(float)cellArea);
            var list=new ArrayList<Integer>();
            for(int at=0;at<side*side;at++) if(!Float.isNaN(top[at])) list.add(at);
            // Highest first, and where two stand at the same level the one the flood reached LATER first: a flood parent is
            // always popped before its child, so that is a topological order of both trees and the accumulation below can
            // be one pass.
            list.sort((a,b)->fill[a]!=fill[b]?Float.compare(fill[b],fill[a]):Integer.compare(rank[b],rank[a]));
            int[] into=new int[side*side];Arrays.fill(into,-1);
            for(int at:list) {
                int i=at%side,k=at/side;double best=fill[at];int to=-1;
                for(int s=0;s<8;s++) {
                    int ni=i+DX8[s],nk=k+DZ8[s];
                    if(ni<0||nk<0||ni>=side||nk>=side) continue;
                    int j=nk*side+ni;
                    if(Float.isNaN(top[j])) continue;
                    if(fill[j]<best) {best=fill[j];to=j;}
                }
                // Flat: a filled pool's surface. Its water leaves by the way the flood came in, which is its outlet.
                into[at]=to>=0?to:parent[at];
            }
            for(int at:list) {int to=into[at];if(to>=0) flow[to]+=flow[at];}
            // THE FALLS. Where the flow leaves the cap it goes over the rim, at whatever notch the joints have cut there.
            var found=new ArrayList<Fall>();
            for(int at:list) {
                if(into[at]>=0||flow[at]<Math.max(FALL_FLOOR,FALL_SHARE*cap)) continue;
                double bx=x0+(double)(at%side)*step,bz=z0+(double)(at/side)*step;
                var p=owner.place(t,bx,bz);
                found.add(new Fall(0,bx,bz,fill[at],flow[at],p.rimX(),p.rimZ()));
            }
            found.sort((a,b)->Double.compare(b.catchment(),a.catchment()));
            var ranked=new ArrayList<Fall>();
            for(var f:found) ranked.add(new Fall(ranked.size(),f.x(),f.z(),f.lip(),f.catchment(),f.rimX(),f.rimZ()));
            falls=List.copyOf(ranked);
            int ponds=0;double area=0;
            boolean[] seen=new boolean[side*side];
            for(int at=0;at<side*side;at++) {
                if(Float.isNaN(top[at])||fill[at]<=top[at]+POOL_MIN||seen[at]) continue;
                ponds++;
                var stack=new ArrayDeque<Integer>();stack.push(at);seen[at]=true;
                while(!stack.isEmpty()) {
                    int c=stack.pop();area+=cellArea;
                    int i=c%side,k=c/side;
                    for(int s=0;s<4;s++) {
                        int ni=i+DX[s],nk=k+DZ[s];
                        if(ni<0||nk<0||ni>=side||nk>=side) continue;
                        int j=nk*side+ni;
                        if(seen[j]||Float.isNaN(top[j])||fill[j]<=top[j]+POOL_MIN||Math.abs(fill[j]-fill[c])>.6) continue;
                        seen[j]=true;stack.push(j);
                    }
                }
            }
            pools=ponds;poolArea=area;
        }
        private static final int[] DX={1,-1,0,0},DZ={0,0,1,-1};
        private static final int[] DX8={1,-1,0,0,1,1,-1,-1},DZ8={0,0,1,-1,1,-1,1,-1};
        /** The water level standing over the base at a point of the cap, or NaN off it. */
        public double level(double bx,double bz) {
            int i=(int)Math.round((bx-x0)/(double)step),k=(int)Math.round((bz-z0)/(double)step);
            if(i<0||k<0||i>=side||k>=side) return Double.NaN;
            int at=k*side+i;
            return Float.isNaN(top[at])?Double.NaN:fill[at];
        }
        /** Square blocks of catchment draining through a point of the cap, 0 off it. */
        public double flow(double bx,double bz) {
            int i=(int)Math.round((bx-x0)/(double)step),k=(int)Math.round((bz-z0)/(double)step);
            if(i<0||k<0||i>=side||k>=side) return 0;
            int at=k*side+i;
            return Float.isNaN(top[at])?0:flow[at];
        }
    }
    /** How deep water has to stand over the rock for it to count as a pool rather than a wet floor, in metres. */
    public static final double POOL_MIN=.35;
    /** One fall off the rim: where its water leaves the cap, the level it leaves at, and the catchment behind it. */
    public record Fall(int id,double x,double z,double lip,double catchment,double rimX,double rimZ) {}

    // ----------------------------------------------------------------------------------------------- what is laid

    private final Map<Integer,List<TepuiGround.Curtain>> curtains=new java.util.concurrent.ConcurrentHashMap<>();
    /** The falls of a tepui as curtains, resolved once and held: small, so they are kept for every tepui even where the
     *  summit grid they came out of has been let go. */
    public List<TepuiGround.Curtain> curtains(Tepui t) {
        return curtains.computeIfAbsent(t.id(),k->TepuiGround.curtains(this,t));
    }
    private record Held(long key,TepuiGround.Column column) {}
    private final Held[] recent=new Held[8192];
    /** What the build lays at one block column, or null off every tepui. Racy direct-mapped memo, as the stone forests'
     *  is: the answer is a pure function of position, so a miss recomputes it and a race costs one recomputation. */
    public TepuiGround.Column column(int blockX,int blockZ) {
        if(tepuis.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        var held=recent[slot];
        if(held!=null&&held.key()==k) return held.column();
        var t=at(blockX,blockZ);
        TepuiGround.Column made=null;
        if(t!=null) {
            var p=place(t,blockX+.5,blockZ+.5);
            // Off the tepui, only the rim a fall's plunge pool raises round itself.
            boolean rim=false;
            if(p.band()==Band.NONE) for(var c:curtains(t)) if(c.role(blockX,blockZ)!=0) rim=true;
            if(p.band()!=Band.NONE||rim) made=new TepuiGround.Column(this,t,p,blockX,blockZ,curtains(t),
                    p.band()==Band.SUMMIT?summitOf(t):null);
        }
        recent[slot]=new Held(k,made);
        return made;
    }

    private final Map<Integer,Summit> summits=Collections.synchronizedMap(new LinkedHashMap<Integer,Summit>(8,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer,Summit> eldest) {return size()>6;}
    });
    /** The solved summit of a tepui, built on first use and held for the few most recently asked for. A race can build it
     *  twice, which is wasted work and nothing worse: the answer is a pure function of the tepui. */
    public Summit summitOf(Tepui t) {
        var built=summits.get(t.id());
        if(built!=null) return built;
        var made=new Summit(this,t);
        summits.put(t.id(),made);
        return made;
    }
}
