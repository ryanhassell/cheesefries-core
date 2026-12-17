package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** R206. Travertine terraces: Pamukkale and Mammoth Hot Springs, white stepped carbonate laid down a hillside by a hot
 *  spring, each step a shallow blue pool behind a rim.
 *
 *  Two of the model's fields make one, and neither alone does. The HEAT is the geothermal heat R205's sulfur flats read
 *  ({@link SulfurFlats#heat}): magmatic ground near by, a rift, a young transform or a hotspot plume, blurred over two
 *  cells, in a district {@link Fumaroles}' district field says is venting. The ROCK is carbonate: water that circulates
 *  deep and hot through limestone or marble comes up charged with dissolved calcium carbonate and carbon dioxide, and
 *  drops the carbonate as the gas leaves it in the air. Carbonate ground is a cell whose stratigraphic column
 *  ({@link Lithology}) is at least {@link #CARBONATE_SHARE} limestone, karst or marble ({@link RockFamily}): the carbonate
 *  platforms, and the marble terrane of a metamorphic belt. Heat without carbonate makes a hot spring (R231) or sinter;
 *  carbonate without heat makes tufa at a cold spring.
 *
 *  And a SLOPE. Travertine terraces are a hillside landform: water leaving a spring at the top of a slope loses its gas
 *  fastest where it runs thin and fast over a lip, so the lip grows, dams a pool behind it, and the pool's own overflow
 *  builds the next lip down. So a spring is sited per hot carbonate district on dry carbonate ground where the model's
 *  own ground falls away: walked up the fall line to the shoulder of the slope (Pamukkale's plateau edge), and the
 *  deposit traced down the fall line from there until the ground levels out, meets water or a channel, or runs 150
 *  blocks. The apron is a fan about that trace, widening downhill with lobed flanks.
 *
 *  THE STEPS. Rims follow the ground's contours because they are its contours: the deposit's surface is the model's
 *  ground, thickened over the apron's middle and swollen by overlapping domes, the lobes each pool builds out over the
 *  next, and a column's top is that surface raised to the next of the field's water levels. The levels are one sequence
 *  per field, a block to three apart, so a tread at one level runs along the hill at that height, scalloped where the
 *  domes bulge it downhill, and the rise between treads grows with how steeply the ground falls. Nothing about it is a
 *  grid: no rim is placed, every rim is where one level gives way to the next.
 *
 *  THE POOLS. Water stands on a tread only where every one of its four neighbours' tops is at least as high, so a pool is
 *  held by construction wherever it is laid, in whatever order chunks decorate. The active middle of the apron holds
 *  water, its flanks are dry old deposit; the spring itself is two blocks deep.
 *
 *  Not terrain: built lazily from finished columns by the model ({@link PlanetModel#travertineTerraces}) the first time
 *  the biome source or the decoration asks, never by the sampler. */
public final class TravertineTerraces {
    /** Geothermal heat a spring's cells must carry, after the blur: the sulfur flats' own bar. */
    static final double HEAT_BAR=SulfurFlats.HEAT_BAR;
    /** The district field a spring must reach: the core of a venting district, the bar {@link Fumaroles} holds a sulfur crust
     *  to. A basin gathers the hot water of a district's whole flank, so the sulfur flats take its venting half; a spring on a
     *  hillside rises only where the plumbing reaches the surface. At the venting half MEDIUM held 84 springs and LARGE 197. */
    static final double DISTRICT_BAR=.45;
    /** The share of a stratigraphic column that must be carbonate: a carbonate platform's columns are four fifths, the
     *  marble terrane of a metamorphic belt two fifths, and a sandstone or mudstone basin with one limestone bed a fifth,
     *  which is not a carbonate aquifer. */
    static final double CARBONATE_SHARE=.4;
    /** Hot carbonate cells examined per district, and lattice points per side over each. */
    static final int CELLS_PER_DISTRICT=10,LATTICE=4;
    /** Springs traced per district, and the most kept. */
    static final int TRACES_PER_DISTRICT=8,PER_DISTRICT=1;
    /** Slope, as rise over run, a spring's hillside must have where it is found, and under which the trace has reached the
     *  foot of the slope. */
    static final double SLOPE_MIN=.14,SLOPE_MAX=1.4,TOE_SLOPE=.07;
    /** Blocks walked per step along the fall line, the most walked up to the shoulder, and the run of the deposit. */
    static final double STEP=2,UPHILL_MAX=40,LENGTH_MAX=150,LENGTH_MIN=30;
    /** The least fall from the spring to the toe: under it there is no hillside to step down. */
    static final double DROP_MIN=10;
    /** Blocks between two springs, beyond both aprons. */
    static final double SPACING=256;
    /** Past this share of the apron's outline a column is a skin of old deposit on the ground, not a step: the flank of a
     *  terrace stands as a ledge, and the ragged edge wanders over the ground rather than printing speckles of steps. */
    public static final double EDGE=.86;
    private static final long SALT=0x7A4E47E1L;

    /** One terrace apron: its spring (the path's first point) and fall-line path in blocks, arc length, fall, widths at
     *  the head and toe, the deposit's thickness, the mean slope and downhill direction, the scallop dome lattice
     *  (along and across the slope, and bulge), the water levels, and the bounds every query checks first. */
    public record Field(int id,int face,double x,double z,double heat,double district,SulfurFlats.Source source,RockFamily rock,
                        double[] path,double[] arc,double[] heights,double length,double drop,double headWidth,double toeWidth,double depth,
                        double slope,double dirX,double dirZ,double along,double across,double bulge,int[] levels,
                        double minX,double maxX,double minZ,double maxZ,long seed) {
        public int springX() {return (int)Math.floor(x);}
        public int springZ() {return (int)Math.floor(z);}
    }
    public enum Floor {CALCITE,TRAVERTINE}

    private final PlanetModel model;
    private final List<Field> fields;
    private final BitSet fieldCells;
    private final String census;

    public static TravertineTerraces of(PlanetModel model) {return model.travertineTerraces();}

    TravertineTerraces(PlanetModel model) {
        this.model=model;var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        int land=0,carbonate=0,hot=0;
        var heatCache=new HashMap<Integer,double[]>();
        var venting=new HashMap<Integer,double[]>();// cell -> {heat, district, source}
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+Fumaroles.SHORE_MARGIN) continue;
            land++;
            if(carbonateShare(model.lithology.sequence(i),model.geology.province(i))<CARBONATE_SHARE) continue;
            carbonate++;
            double[] h=SulfurFlats.heat(model,i,heatCache);
            if(h[0]<HEAT_BAR) continue;
            hot++;
            double district=model.fumaroles.district(grid.face(i),grid.u(i),grid.v(i));
            if(district<DISTRICT_BAR) continue;
            venting.put(i,new double[]{h[0],district,h[1]});
        }
        // Districts: the venting hot carbonate cells joined through their eight neighbours, in cell order.
        var districts=new ArrayList<List<Integer>>();var seen=new BitSet(grid.count);
        var order=new ArrayList<>(venting.keySet());order.sort(null);
        for(int start:order) {
            if(seen.get(start)) continue;
            var members=new ArrayList<Integer>();var stack=new ArrayList<Integer>();stack.add(start);seen.set(start);
            while(!stack.isEmpty()) {
                int c=stack.removeLast();members.add(c);
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int n=grid.neighbor(c,dx,dz);
                    if(!seen.get(n)&&venting.containsKey(n)) {seen.set(n);stack.add(n);}
                }
            }
            districts.add(members);
        }
        var found=new ArrayList<Field>();
        int noSlope=0,short_=0,shallow=0,edge=0,crowded=0,traced=0,curtained=0;
        for(var members:districts) {
            members.sort((a,b)->{
                double sa=venting.get(a)[0]*(venting.get(a)[1]+.5),sb=venting.get(b)[0]*(venting.get(b)[1]+.5);
                return sa!=sb?Double.compare(sb,sa):Integer.compare(a,b);
            });
            // Candidate spring columns: a lattice over the district's hottest cells, kept where the ground is dry carbonate on
            // a hillside, scored by heat and by how well the slope suits a terrace.
            var candidates=new ArrayList<double[]>();// x, z, score, cell
            for(int m=0;m<Math.min(CELLS_PER_DISTRICT,members.size());m++) {
                int cell=members.get(m);double[] v=venting.get(cell);
                for(int j=0;j<LATTICE;j++) for(int i=0;i<LATTICE;i++) {
                    double[] b=grid.block(grid.face(cell),grid.x(cell)-.5+(i+.5)/LATTICE,grid.z(cell)-.5+(j+.5)/LATTICE);
                    double bx=Math.floor(b[0])+.5,bz=Math.floor(b[1])+.5;
                    var s=model.column((int)Math.floor(bx),(int)Math.floor(bz));
                    if(!dry(s,sea)||s.height()<sea+8||s.channelDistance()<3||!carbonateAt(bx,bz)) continue;
                    double slope=slope(bx,bz);
                    if(slope<SLOPE_MIN||slope>SLOPE_MAX) continue;
                    double fit=1-Math.abs(Math.log(slope/.4))/2.5;
                    candidates.add(new double[]{bx,bz,v[0]*(v[1]+.5)*Math.max(.05,fit),cell,v[0],v[1],v[2]});
                }
            }
            if(candidates.isEmpty()) {noSlope++;continue;}
            candidates.sort((a,b)->a[2]!=b[2]?Double.compare(b[2],a[2]):a[0]!=b[0]?Double.compare(a[0],b[0]):Double.compare(a[1],b[1]));
            int placed=0;
            for(int c=0;c<Math.min(TRACES_PER_DISTRICT,candidates.size())&&placed<PER_DISTRICT;c++) {
                double[] cand=candidates.get(c);
                boolean near=false;
                for(var f:found) if(Math.hypot(f.x()-cand[0],f.z()-cand[1])<SPACING+f.length()) near=true;
                if(near) {crowded++;continue;}
                traced++;
                double[] spring=shoulder(cand[0],cand[1],sea);
                var trace=trace(spring[0],spring[1],sea);
                int points=trace.length/2;
                double length=(points-1)*STEP;
                if(length<LENGTH_MIN) {short_++;continue;}
                double top=model.column((int)Math.floor(spring[0]),(int)Math.floor(spring[1])).height();
                double foot=model.column((int)Math.floor(trace[trace.length-2]),(int)Math.floor(trace[trace.length-1])).height();
                double drop=top-foot;
                if(drop<DROP_MIN) {shallow++;continue;}
                long seed=Noise.mix(model.seed^SALT^(long)cand[3]*0x9E3779B97F4A7C15L^c);
                double heatShare=Noise.clamp((cand[4]-HEAT_BAR)/(1-HEAT_BAR),0,1);
                double toe=Noise.clamp(length*(.28+.3*Noise.unit(seed^1)),12,46),head=4+3*Noise.unit(seed^2);
                double reach=Math.max(toe,head)*1.4+8;
                var p=grid.facePoint(spring[0],spring[1]);
                double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                double margin=(LENGTH_MAX+reach+16)/cw+1;
                if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {edge++;continue;}
                boolean crowd=false;
                for(var f:found) if(Math.hypot(f.x()-spring[0],f.z()-spring[1])<SPACING+f.length()+length) crowd=true;
                if(crowd) {crowded++;continue;}
                double[] arc=new double[points],heights=new double[points];
                for(int k=0;k<points;k++) heights[k]=height(trace[2*k],trace[2*k+1]);
                for(int k=1;k<points;k++) arc[k]=arc[k-1]+Math.hypot(trace[2*k]-trace[2*k-2],trace[2*k+1]-trace[2*k-1]);
                double dx=trace[trace.length-2]-spring[0],dz=trace[trace.length-1]-spring[1],dl=Math.max(1e-6,Math.hypot(dx,dz));
                double slope=drop/length;
                // The domes are a tread deep and two or three across, and stand at least a block or two: on a bench they
                // part the water into a mosaic of pools at different levels, on a hillside they scallop the rims (surface).
                double along=6+3*Noise.unit(seed^3),across=along*2.1;
                double bulge=1.3+.8*Noise.unit(seed^4);
                double depth=1.5+2.5*heatShare;
                int low=(int)Math.floor(foot)-48,high=(int)Math.ceil(top)+(int)Math.ceil(depth+bulge)+24;
                var levels=new ArrayList<Integer>();
                for(int y=low,k=0;y<=high;k++) {
                    levels.add(y);
                    // The rise to the next level grows with how steeply the fall line drops where it passes this height, so a
                    // tread is some six to nine blocks deep on any part of the hill: a block apart across a bench, three or
                    // four down a steep pitch. One ladder for the field: every column at a height steps at the same levels.
                    double rise=Noise.clamp(pathSlope(heights,arc,y)*7.5,1,4);
                    y+=(int)Noise.clamp(Math.floor(rise-.5+Noise.unit(seed^0x1E7L^k*0x632BE59BD9B4E019L)*1.99),1,4);
                }
                double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=Double.POSITIVE_INFINITY,maxZ=Double.NEGATIVE_INFINITY;
                for(int k=0;k<points;k++) {
                    minX=Math.min(minX,trace[2*k]);maxX=Math.max(maxX,trace[2*k]);minZ=Math.min(minZ,trace[2*k+1]);maxZ=Math.max(maxZ,trace[2*k+1]);
                }
                var rock=rockAt(spring[0],spring[1]);
                var field=new Field(found.size(),p.face(),spring[0],spring[1],cand[4],cand[5],SulfurFlats.Source.values()[(int)cand[6]],rock,
                        trace,arc,heights,length,drop,head,toe,depth,slope,dx/dl,dz/dl,along,across,bulge,
                        levels.stream().mapToInt(Integer::intValue).toArray(),minX-reach,maxX+reach,minZ-reach,maxZ+reach,seed);
                // Terraces, not a curtain: water standing at three levels or more down the middle of the apron. A hillside
                // steep nearly all the way down draped one CUBE apron in curtain with pools on two levels.
                if(poolLevels(field)<3) {curtained++;continue;}
                found.add(field);
                placed++;
            }
        }
        fields=List.copyOf(found);
        fieldCells=new BitSet(grid.count);
        for(var f:fields) {
            double step=Math.max(1,cw/2);
            for(double z=f.minZ();z<=f.maxZ()+step;z+=step) for(double x=f.minX();x<=f.maxX()+step;x+=step)
                fieldCells.set(grid.cellAt(Math.min(x,f.maxX()),Math.min(z,f.maxZ())));
        }
        var sources=new int[SulfurFlats.Source.values().length];
        for(var f:fields) sources[f.source().ordinal()]++;
        census=String.format(Locale.ROOT,"%d travertine springs in %d districts: %d land cells, %d carbonate, %d of those over geothermal heat, %d venting; "
                        +"heated by magmatic ground %d, rift %d, transform %d, plume %d; %d springs traced; of the districts, %d have no dry carbonate hillside; "
                        +"traces refused: %d too short, %d too shallow a fall, %d too near a face edge, %d too near another spring, %d curtain with water on under three levels",
                fields.size(),districts.size(),land,carbonate,hot,venting.size(),sources[0],sources[1],sources[2],sources[3],traced,noSlope,short_,shallow,edge,crowded,curtained);
    }

    /** The share of a stratigraphic column that is carbonate rock as the game lays it: limestone, karst (calcite) and the
     *  marble a metamorphic belt makes of its diorite beds. */
    static double carbonateShare(Lithology.Unit[] sequence,Geology.Province province) {
        int n=0;
        for(var unit:sequence) {
            var family=RockFamily.of(unit,province);
            if(family==RockFamily.LIMESTONE||family==RockFamily.MARBLE||family==RockFamily.CALCITE||unit==Lithology.Unit.DOLOMITE) n++;
        }
        return (double)n/sequence.length;
    }
    /** Whether the rock under a block column is carbonate, through the same warped contact the rock and province use. */
    boolean carbonateAt(double blockX,double blockZ) {
        int cell=MaterialBoundary.cell(model.grid,model.seed,blockX,blockZ);
        return carbonateShare(model.lithology.sequence(cell),model.geology.province(cell))>=CARBONATE_SHARE;
    }
    /** The carbonate a spring rises through: marble where the column carries any, else limestone. */
    RockFamily rockAt(double blockX,double blockZ) {
        int cell=MaterialBoundary.cell(model.grid,model.seed,blockX,blockZ);
        var province=model.geology.province(cell);
        for(var unit:model.lithology.sequence(cell)) if(RockFamily.of(unit,province)==RockFamily.MARBLE) return RockFamily.MARBLE;
        return RockFamily.LIMESTONE;
    }
    /** The fall line's slope where it passes a height, over eight blocks of path either way: at the spring above it and at
     *  the toe below. */
    static double pathSlope(double[] heights,double[] arc,double y) {
        int n=heights.length,at=y>=heights[0]?0:n-1;double u=0;
        for(int k=0;k+1<n;k++) if(heights[k]>=y&&heights[k+1]<y) {at=k;u=(heights[k]-y)/(heights[k]-heights[k+1]);break;}
        // Between the two points either side of the height, so the slope a column reads never steps where the ground crosses
        // a point's height: it sizes the domes, and a step in it would print a rim along that contour.
        return Noise.lerp(windowSlope(heights,arc,at),windowSlope(heights,arc,Math.min(n-1,at+1)),u);
    }
    private static double windowSlope(double[] heights,double[] arc,int at) {
        int n=heights.length,a=Math.max(0,at-4),b=Math.min(n-1,at+4);
        return b>a?Math.max(0,(heights[a]-heights[b])/(arc[b]-arc[a])):0;
    }
    /** Dry land clear of the shore, where a deposit can be laid. */
    static boolean dry(PlanetModel.Sample s,int sea) {
        return Fumaroles.dryGround(sea,s.height(),s.water())&&s.channelDistance()>1.5&&!SubBiomes.saltFlat(s,sea);
    }
    private double height(double x,double z) {return model.column((int)Math.floor(x),(int)Math.floor(z)).height();}
    /** The ground's downhill gradient over six blocks. */
    private double[] gradient(double x,double z) {
        return new double[]{(height(x+3,z)-height(x-3,z))/6,(height(x,z+3)-height(x,z-3))/6};
    }
    private double slope(double x,double z) {double[] g=gradient(x,z);return Math.hypot(g[0],g[1]);}
    /** Up the fall line from a hillside to its shoulder, where the slope eases to half what it was, or to dry ground's
     *  edge, or to the contact where the carbonate gives out (material contacts are blockwise, so climbing a hillside can leave the
     *  rock the spring was sited on): a spring rises where the water's path to the surface is shortest, at the break of slope. */
    private double[] shoulder(double x,double z,int sea) {
        double start=slope(x,z);
        for(int k=0;k<UPHILL_MAX/STEP;k++) {
            double[] g=gradient(x,z);double s=Math.hypot(g[0],g[1]);
            if(s<start*.5||s<TOE_SLOPE*1.5) break;
            double nx=x+STEP*g[0]/s,nz=z+STEP*g[1]/s;
            var column=model.column((int)Math.floor(nx),(int)Math.floor(nz));
            if(!dry(column,sea)||column.channelDistance()<3||!carbonateAt(Math.floor(nx)+.5,Math.floor(nz)+.5)) break;
            x=nx;z=nz;
        }
        return new double[]{Math.floor(x)+.5,Math.floor(z)+.5};
    }
    /** Down the fall line from a spring, a point every two blocks, turning smoothly, until the ground levels out, rises,
     *  meets water or a channel, or the deposit has run its length. */
    private double[] trace(double x,double z,int sea) {
        var points=new ArrayList<Double>();points.add(x);points.add(z);
        double px=0,pz=0,h=height(x,z);
        for(int k=0;k<LENGTH_MAX/STEP;k++) {
            double[] g=gradient(x,z);double s=Math.hypot(g[0],g[1]);
            if(s<TOE_SLOPE) break;
            double dx=-g[0]/s,dz=-g[1]/s;
            if(k>0) {dx=.55*px+.45*dx;dz=.55*pz+.45*dz;double l=Math.hypot(dx,dz);dx/=l;dz/=l;}
            double nx=x+STEP*dx,nz=z+STEP*dz;
            var column=model.column((int)Math.floor(nx),(int)Math.floor(nz));
            if(!dry(column,sea)||column.height()>h+.5) break;
            x=nx;z=nz;h=column.height();px=dx;pz=dz;
            points.add(x);points.add(z);
        }
        return points.stream().mapToDouble(Double::doubleValue).toArray();
    }

    public List<Field> fields() {return fields;}
    public String census() {return census;}

    /** The apron whose outline this column is furthest inside, or null where none reaches. */
    public Field nearest(double blockX,double blockZ) {
        if(fields.isEmpty()||!fieldCells.get(model.grid.cellAt(blockX,blockZ))) return null;
        Field best=null;double least=Double.POSITIVE_INFINITY;
        int x=(int)Math.floor(blockX),z=(int)Math.floor(blockZ);
        for(var f:fields) {
            if(x<f.minX()||x>f.maxX()||z<f.minZ()||z>f.maxZ()) continue;
            double t=cell(f,x,z).t();
            if(t<least) {least=t;best=f;}
        }
        return best;
    }
    /** Where a column stands against a field's path: {arc length along it, signed distance across it, distance to it, how
     *  far past either end it lies, the model's ground on the path there}. */
    static double[] frame(Field f,double x,double z) {
        double[] p=f.path();double best=Double.POSITIVE_INFINITY,s=0,side=0,past=0,ground=f.heights()[0];
        int n=p.length/2;
        for(int k=0;k+1<n;k++) {
            double ax=p[2*k],az=p[2*k+1],bx=p[2*k+2],bz=p[2*k+3],ex=bx-ax,ez=bz-az,len2=ex*ex+ez*ez,len=Math.sqrt(len2);
            double raw=len2<1e-9?0:((x-ax)*ex+(z-az)*ez)/len2,u=Noise.clamp(raw,0,1);
            double qx=ax+u*ex-x,qz=az+u*ez-z,d=qx*qx+qz*qz;
            if(d<best) {
                best=d;s=f.arc()[k]+u*len;side=ex*(z-az)-ez*(x-ax);
                past=k==0&&raw<0?-raw*len:k+2==n&&raw>1?(raw-1)*len:0;
                ground=f.heights()[k]+u*(f.heights()[k+1]-f.heights()[k]);
            }
        }
        double dist=Math.sqrt(best);
        return new double[]{s,Math.copySign(Math.sqrt(Math.max(0,best-past*past)),side),dist,past,ground};
    }
    /** How far out in its apron a column stands, as a share of the outline there: under 1 inside. The half-width grows
     *  from the head to the toe as a fan does, each flank lobed on its own from unrelated places in the noise, and the edge
     *  is ragged over a few blocks. Past the toe the apron ends within a few blocks, where the trace stopped (the foot of the
     *  slope, water, a channel): a round cap as wide as the fan ran on across the valley floor and over a river. */
    public static double t(Field f,double blockX,double blockZ) {
        return t(f,frame(f,blockX,blockZ),blockX,blockZ);
    }
    static double t(Field f,double[] fr,double blockX,double blockZ) {
        double u=Noise.clamp(fr[0]/Math.max(1,f.length()),0,1);
        double w=f.headWidth()+(f.toeWidth()-f.headWidth())*Math.sqrt(u);
        long side=fr[1]>=0?0x41L:0x51L;
        double lobes=1+.24*Noise.value(f.seed()^side,fr[0]/23,0,3.5)+.11*Noise.value(f.seed()^(side+1),fr[0]/8.5,0,7.5);
        boolean head=fr[0]<=1e-6&&fr[3]>0;
        double across=Math.abs(fr[1]);
        double ragged=.06*Noise.value(f.seed()^0x61L,blockX/3.7,0,blockZ/3.7);
        if(head) return Math.hypot(across,fr[3])/(w*lobes)+ragged;
        // The toe closes over half a width to an end that wanders along the fan's breadth, lobe by lobe. Stretching the
        // distance past the path's last point cut the fan off square across its last step, which on CUBE ran 37 blocks
        // straight along a block axis.
        double end=f.length()+w*(.1+.4*Noise.value(f.seed()^0x62L,fr[1]/(w*.55),0,5.5));
        double closing=Noise.clamp((end-fr[0]-fr[3])/(w*.5),0,1);
        if(closing<=0) return Double.POSITIVE_INFINITY;
        return across/(w*lobes*Math.sqrt(closing))+ragged;
    }
    /** How much higher than the path beside it a column's ground may stand and still be reached by the spring's water,
     *  which spreads across a hillside but not up the far bank of a stream. */
    static final double REACH_UP=3;
    /** The reach, wandering from a fifth to three times {@link #REACH_UP} over a score of blocks, so the deposit laps onto a
     *  rising valley side in tongues. Held constant, and then wandering by less than a block of height, the edge it cut along
     *  a planar valley side on CUBE was that side's own contour, straight for sixty blocks. So it also shrinks from twice as
     *  far near the path to under half at the apron's outline ({@code t}), and the edge takes the outline's lobes. */
    static double reachUp(Field f,double blockX,double blockZ,double t) {
        return REACH_UP*(1.6+1.4*Noise.value(f.seed()^0x63L,blockX/19,0,blockZ/19))*(.4+1.6*Math.max(0,1-t));
    }
    /** Ground steeper than this, smoothed over eight blocks, carries no pool: the water runs over it as a sheet and lays a
     *  draped curtain, as it does down Pamukkale's lower cliffs, where a ladder of one-block treads drew a lattice. */
    static final double CURTAIN=.9;
    /** The rule: dry ground off channels and clear of the shore, not a salt flat, inside an apron, and no higher than the
     *  spring's water can reach. */
    public boolean claims(PlanetModel.Sample s,double blockX,double blockZ) {
        var f=nearest(blockX,blockZ);
        return f!=null&&claims(f,s,blockX,blockZ);
    }
    /** The rule at a block column ({@code s} is that column's sample, read again from the model's cache). */
    public boolean claims(Field f,PlanetModel.Sample s,double blockX,double blockZ) {
        return cell(f,(int)Math.floor(blockX),(int)Math.floor(blockZ)).claimed();
    }
    /** What the rule makes of one column of one apron: whether it claims it and how far out it stands ({@code t}), its
     *  ground, its top, whether it is stepped or a curtain, and the level its deposit reaches (under its top only where the
     *  ground stands above the level, a dry knob). */
    private record Cell(int x,int z,long field,boolean claimed,double t,int ground,int top,boolean stepped,boolean curtain,int level) {}
    /** How many levels hold water down an apron's middle: its path and four blocks either side of it, every other point. */
    private int poolLevels(Field f) {
        var levels=new java.util.HashSet<Integer>();double[] p=f.path();int n=p.length/2;
        for(int k=0;k+1<n;k+=2) {
            double ex=p[2*k+2]-p[2*k],ez=p[2*k+3]-p[2*k+1],l=Math.max(1e-6,Math.hypot(ex,ez));
            for(int off=-4;off<=4;off+=4) {
                int x=(int)Math.floor(p[2*k]-off*ez/l),z=(int)Math.floor(p[2*k+1]+off*ex/l);
                if(pool(f,x,z)) levels.add(top(f,x,z));
            }
        }
        return levels.size();
    }
    /** Cells remembered, direct-mapped and racy as the biome source's zone cache is: a reader either finds the cell it asked
     *  for or computes it. A pool asks its four neighbours' tops, a rim asks them again and each neighbour is a pool or rim
     *  in its turn, so the decoration asks every column about twenty times; unremembered, that cost 50 to 90 microseconds a
     *  column, several hundredths of a second for a chunk of apron. */
    private final Cell[] cells=new Cell[1<<15];
    private Cell cell(Field f,int x,int z) {
        int slot=(int)(Noise.mix(((long)x*0x9E3779B97F4A7C15L)^((long)z*0x632BE59BD9B4E019L)^f.seed())&(cells.length-1));
        Cell held=cells[slot];
        if(held!=null&&held.x()==x&&held.z()==z&&held.field()==f.seed()) return held;
        var built=compute(f,x,z);
        cells[slot]=built;
        return built;
    }
    private Cell compute(Field f,int x,int z) {
        var s=model.column(x,z);int g=s.top(model.config.seaLevel());
        double[] fr=frame(f,x,z);double t=t(f,fr,x,z);
        boolean claimed=dry(s,model.config.seaLevel())&&t<=1&&s.height()<=fr[4]+reachUp(f,x,z,t)
                // A soda lake's water and its shore are the nearer story (the lake model of the closed basins reaches carbonate
                // hillsides now), as the salt flat does.
                &&!SubBiomes.sodaLake(model,s,x,z)&&!SubBiomes.sodaShore(model,s,x,z);
        if(!claimed||t>EDGE) return new Cell(x,z,f.seed(),claimed,t,g,g,false,false,g);
        double[] relief=relief(x,z);
        // Toward the outline the deposit thins onto the ground itself, so an apron ends in a ledge a step or two tall rather
        // than a wall: laid at full thickness to the skin, the toe of a CUBE apron stood thirteen blocks over a bench.
        double edge=Noise.smooth(Math.min(Noise.clamp((EDGE-t)/.24,0,1),Noise.clamp((fr[4]+reachUp(f,x,z,t)-s.height())/3,0,1)));
        double laid=s.height()+edge*(relief[0]+f.depth()*Math.max(0,1-t*t)-s.height());
        if(relief[1]>CURTAIN) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,(int)Math.floor(laid)),false,true,g);
        int level=level(f,laid+edge*bulge(f,relief[0])*domes(f,x,z));
        return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),true,false,level);
    }
    /** The ground smoothed over eight blocks, {height, slope}: the surface the deposit is laid on. Travertine buries what it
     *  covers, so a carbonate hillside's bedding benches are a ramp to it. Stepped from the raw ground, each bench a few
     *  blocks deep between risers of nine on CUBE grew its own box of deposit seven blocks tall with a pool on top, and the
     *  risers between stood bare. */
    private double[] relief(int x,int z) {
        double sum=0,gx=0,gz=0;
        for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) {
            double h=model.column(x+4*i,z+4*j).height(),w=(2-Math.abs(i))*(2-Math.abs(j));
            sum+=w*h;gx+=i*(2-Math.abs(j))*h;gz+=j*(2-Math.abs(i))*h;
        }
        return new double[]{sum/16,Math.hypot(gx/32,gz/32)};
    }
    /** Whether a column is stepped: claimed, inside the skin at the edge, and not a curtain. */
    public boolean stepped(Field f,int x,int z) {return cell(f,x,z).stepped();}
    /** Whether a column is a curtain: claimed, inside the skin, and too steep for a pool. */
    public boolean curtain(Field f,int x,int z) {return cell(f,x,z).curtain();}
    /** The overlapping domes each pool builds out over the next, in the frame of the slope, 0 to 1 before the bulge: a
     *  jittered lattice read through a warp, each dome elliptical, broad across the slope, and the tallest one wins, so
     *  between two domes the contour pinches back into a cusp. The profile flattens at its foot so a dome's flank adds no
     *  more than three quarters of the hillside's slope: a steeper flank crowds the treads on the dome's downhill side into
     *  one-block steps and turns its uphill side into a hollow. */
    static double domes(Field f,int x,int z) {
        double rx=x+.5-f.x(),rz=z+.5-f.z();
        double a=rx*f.dirX()+rz*f.dirZ(),c=-rx*f.dirZ()+rz*f.dirX();
        a+=f.along()*.3*Noise.value(f.seed()^0x71L,x/9.0,0,z/9.0);
        c+=f.across()*.3*Noise.value(f.seed()^0x72L,x/11.0,0,z/11.0);
        int ia=(int)Math.floor(a/f.along()),ic=(int)Math.floor(c/f.across());
        double best=0;
        for(int di=-1;di<=1;di++) for(int dj=-1;dj<=1;dj++) {
            long h=Noise.mix(f.seed()^0x73L^(ia+di)*0x9E3779B97F4A7C15L^(ic+dj)*0x632BE59BD9B4E019L);
            double pa=(ia+di+Noise.unit(h^1))*f.along(),pc=(ic+dj+Noise.unit(h^2))*f.across();
            double ra=(a-pa)/f.along(),rc=(c-pc)/(f.across()*.8),r2=ra*ra+rc*rc;
            if(r2<1) best=Math.max(best,(1-r2)*(1-r2)*(.6+.4*Noise.unit(h^3)));
        }
        return best;
    }
    /** How tall the domes stand at a height: at least the field's bulge, and on a steep pitch two thirds of the rise between
     *  its levels, so they push a rim about a tread downhill whatever the slope. At the field's own bulge alone the rims down
     *  a steep planar ramp on CUBE ran straight along it. */
    static double bulge(Field f,double height) {
        return Math.max(f.bulge(),.67*Noise.clamp(pathSlope(f.heights(),f.arc(),height)*7.5,1,4));
    }
    /** The top solid block the generator leaves in a column ({@link PlanetModel.Sample#top(int)}): the ground every chunk
     *  agrees on, and the one {@link Cell} measures its tops from. Not floor(height), a block under it wherever the height's
     *  fraction is a half or more, which let a pool's neighbour stand a block above the ground the pool judged it by. */
    public int ground(int x,int z) {return model.column(x,z).top(model.config.seaLevel());}
    /** The level a surface is raised to: the lowest of the field's levels at or above it. */
    static int level(Field f,double surface) {
        int[] levels=f.levels();
        if(surface>levels[levels.length-1]) return (int)Math.ceil(surface);
        int lo=0,hi=levels.length-1;
        while(lo<hi) {int mid=(lo+hi)>>>1;if(levels[mid]>=surface) hi=mid;else lo=mid+1;}
        return levels[lo];
    }
    /** A column's top in blocks. Stepped, its tread's level; a curtain, the deposit draped on the smoothed ground, a block
     *  at a time; the skin at the edge and every column the rule does not claim, its own ground. Never below the ground:
     *  travertine is laid, never cut. */
    public int top(Field f,int x,int z) {return cell(f,x,z).top();}
    /** Water on a tread: stepped, in the apron's wet middle, not a knob of ground above its level, and held, which is every
     *  neighbour's top at least as high. */
    public boolean pool(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(!c.stepped()||c.level()<c.top()||!wet(f,x,z)) return false;
        int top=c.top();
        return top(f,x+1,z)>=top&&top(f,x-1,z)>=top&&top(f,x,z+1)>=top&&top(f,x,z-1)>=top;
    }
    /** The spring's pool, two blocks deep: pool columns within a block and a half of the spring. */
    public boolean deep(Field f,int x,int z) {
        return Math.hypot(x+.5-f.x(),z+.5-f.z())<1.6&&pool(f,x,z);
    }
    /** The part of the apron water still runs over: its middle, with an edge wandering over tens of blocks, and dry patches
     *  where the flow has moved off, as it does every few years at Pamukkale. */
    public boolean wet(Field f,int x,int z) {
        double t=cell(f,x,z).t();
        if(t>.72+.16*Noise.value(f.seed()^0x81L,x/19.0,0,z/19.0)) return false;
        return Math.hypot(x+.5-f.x(),z+.5-f.z())<4||SulfurDressing.blob(f.seed()^0x82L,x,z,14)>-.42;
    }
    /** A stepped column with a lower neighbour: the lip of its tread. */
    public boolean rim(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(!c.stepped()) return false;
        int top=c.top();
        return top(f,x+1,z)<top||top(f,x-1,z)<top||top(f,x,z+1)<top||top(f,x,z-1)<top;
    }
    /** A column's top block where it holds no water: fresh white calcite on every lip, over the wet middle and down a
     *  curtain the water runs over; the dry flanks and the skin old travertine gone cream, with fresh patches. */
    public Floor floor(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(c.stepped()&&(rim(f,x,z)||wet(f,x,z))||c.curtain()&&wet(f,x,z)) return Floor.CALCITE;
        return SulfurDressing.blob(f.seed()^0x91L,x,z,9)>.38?Floor.CALCITE:Floor.TRAVERTINE;
    }
}
