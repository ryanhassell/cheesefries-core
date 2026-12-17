package org.realisticworldgen.planet;

import java.util.*;

/** R218. Rainbow mountains: Zhangye Danxia in Gansu and Vinicunca in the Peruvian Andes. Rounded hills of soft red-bed rock, deeply
 *  gullied, striped red, orange, yellow, cream and lavender-grey by the sandstone and mudstone beds their slopes cut across.
 *
 *  THE CAUSE. Both are continental red beds: sand and mud laid down by rivers and lakes in a basin, oxidised in a hot, dry climate
 *  so the iron in them rusted red, orange and yellow bed by bed (and stayed grey-green or lavender where a bed was never oxidised),
 *  then folded gently and lifted, and cut by the rain of an arid climate into bare hills. So a province needs, one clause each,
 *  fields the model already has:
 *  <ul>
 *  <li>A CLASTIC SEQUENCE: the cell's stratigraphic column ({@link Lithology#sequence}) is at least {@link #CLASTIC} sandstone, red
 *      sandstone and mudstone, which is the red-bed and quartz-sand basins, the mudstone-led basins and the alluvial fill;</li>
 *  <li>OXIDISED, ARID COUNTRY: the lithology's own regional heat ({@link Lithology#heat}, R246), which is what makes those beds
 *      terracotta and red sandstone rather than greywacke and shale, from {@link #HEAT_LOW} to {@link #HEAT_FULL};</li>
 *  <li>GENTLE TO MODERATE FOLDING: uplift, the model's measure of how hard the crust has been squeezed, is what folds the beds
 *      ({@code Lithology.FOLD_BASIN} to {@code FOLD_OROGEN}); a province needs enough of it to tilt them
 *      ({@link #UPLIFT_LOW}) and not so much that the beds stand on end in an orogen ({@link #UPLIFT_HIGH});</li>
 *  <li>RAISED AND UNSTEPPED: land at least {@link #ELEVATION_LOW} metres over the sea, with base level far enough down for the
 *      rain to cut hills; not stepped country (StrataField), whose flat-lying beds weather to mesa benches and badlands instead;
 *      not a district under a flat unconformable cover, whose beds do not fold; not an evaporite basin floor, a lake or a
 *      landmark.</li>
 *  </ul>
 *  The product is a per-cell potential. Connected runs of it are provinces, kept only past {@link #MIN_AREA} square kilometres
 *  of potential-weighted ground, so no speck of one cell stands alone.
 *
 *  THE BANDS FOLLOW THE BEDS. Nothing here paints a height. A block's band is chosen from its bed in the lithology's own
 *  structure ({@link Lithology.Profile#bedIndex}, {@link Lithology.Profile#bedFraction}): the bed index is the same number
 *  wherever that bedding surface is exposed, so a band dips and folds with the strata, crosses every slope at the angle the
 *  strata cross it, and wraps round a spur at the level the bed lies at there. Each bed is split into one to four bands, each at
 *  least two blocks thick, by fractions that drift slowly along the bed, so a band thickens, thins and pinches out; the colour is
 *  drawn from the bed's rock (a mudstone bed red, maroon, lavender-grey or mauve, a red sandstone orange or brick, a sandstone
 *  yellow or cream) and from a package tendency over a few beds, so the sequence has runs and contrasts and differs from one
 *  stretch of the section to the next. Limestone and the other rocks keep their own block.
 *
 *  THE HILLS. Soft rock under an arid climate weathers into rounded hills with steep, fluted flanks, not into peaks: {@link
 *  #surface} draws the ground inside a province towards a branching network of rounded ridges and spurs over the regional surface
 *  without its block-scale grain ({@link #hill}), mean-free, so a province stands at the height of its own country and the
 *  sampler's other landforms give way to it rather than being added to. Down the flanks it cuts GULLIES: sharp creases of noise
 *  stretched along a fixed axis, the axis chosen for each column by how closely it follows that column's fall line ({@link
 *  #crease}), so the gullies run straight down the slope, start under the crest where the ground steepens and fade out on the
 *  valley floor. Continuous in position, and exactly zero outside the provinces, where nothing past one cell lookup is paid. */
public final class RainbowMountains {
    /** Least share of the column that is sandstone, red sandstone or mudstone. */
    public static final double CLASTIC=.8;
    /** Regional heat at which a province starts and is fully developed: nearly every bed has to be oxidised for the hills to be
     *  coloured rather than grey. */
    public static final double HEAT_LOW=.62,HEAT_FULL=.85;
    /** Uplift at which folding tilts the beds enough (ramped in over UPLIFT_RAMP), and past which they are an orogen's. */
    public static final double UPLIFT_LOW=6,UPLIFT_HIGH=46,UPLIFT_RAMP=10;
    /** Height over the sea, in metres, at which a province starts and is fully developed. */
    public static final double ELEVATION_LOW=18,ELEVATION_FULL=40;
    /** Stepped-country terrane at which the potential is gone: benches, not hills. */
    static final double STEPPED_FROM=.12,STEPPED_GONE=.4;
    /** The least potential-weighted area of a province, in square kilometres. */
    public static final double MIN_AREA=.035;
    /** Potential a cell needs to join a province. */
    static final double JOIN=.3;
    /** Block strength at which the biome is claimed and soil gives way to rock; the painter brings beds in from PAINT_FROM. */
    public static final double CLAIM=.5,BARE=.42,BARE_DITHER=.14,PAINT_FROM=.2,PAINT_FULL=.62;
    /** The mask's edge: where the interpolated potential crosses into a province, and over what band. */
    static final double EDGE=.3,EDGE_BAND=.32,REACH_FROM=.1,REACH_BAND=.8;
    /** The most the province's field is warped, in blocks, whatever the cell width: on the big presets half a cell is half a
     *  kilometre, and the hills would reach that far over the rock beside the red beds. */
    static final double WARP_MOST=180;
    /** Hill amplitude in blocks at full strength and full maturity, and its floor where the province is young. */
    public static final double HILL_METRES=62,HILL_YOUNG=.5,HILL_MEAN=.41;
    /** Hill wavelengths in blocks: rows of hills, the hills in a row, and the knolls on their shoulders. */
    static final double ROWS=150,HILLS=62,KNOLLS=26,WARP=30,MATURITY=1500,CREST_SHARPNESS=6.5;
    /** The deepest a gully is cut, and the spacing of the gullies and the rills between them, in blocks. */
    public static final double GULLY_DEPTH=16,GULLY_SPACING=11,RILL_SPACING=4.5;
    /** How much of the noise's range a crease takes, and the rills' depth against the gullies'. */
    static final double GULLY_WIDTH=.42,RILL_SHARE=.35;
    private static final long SALT=0x7A1B_0DA5L;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** Per cell, 0..1, zero outside every kept province. */
    private final float[] potential;
    /** Per cell, whether any kept province cell lies within reach of the mask's warp and interpolation. */
    private final boolean[] near;
    private final int provinces;
    private final double area;
    private final String census;

    public static RainbowMountains of(PlanetModel model) {return model.rainbowMountains();}

    RainbowMountains(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        float[] raw=new float[grid.count];
        int[] stage=new int[5];// cells passing each clause: land, clastic, hot, folded, raised and unstepped
        for(int i=0;i<grid.count;i++) raw[i]=(float)potential(model,i,stage);
        int[] district=new int[grid.count];Arrays.fill(district,-1);int[] queue=new int[grid.count];
        potential=new float[grid.count];
        int kept=0,small=0;double keptArea=0;
        for(int i=0;i<grid.count;i++) {
            if(raw[i]<JOIN||district[i]>=0) continue;
            int head=0,tail=0;queue[tail++]=i;district[i]=i;double weight=0;
            while(head<tail) {
                int at=queue[head++];weight+=raw[at]*cellArea;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&raw[to]>=JOIN&&district[to]<0) {district[to]=i;queue[tail++]=to;}
                }
            }
            if(weight<MIN_AREA) {small++;continue;}
            kept++;keptArea+=weight;
            // The province and the ground just round it, so the mask's edge comes in over the cells beside the run.
            for(int k=0;k<tail;k++) {
                int c=queue[k];potential[c]=raw[c];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {int to=grid.neighbor(c,dx,dz);potential[to]=Math.max(potential[to],raw[to]);}
            }
        }
        near=new boolean[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0) continue;
            for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) near[grid.neighbor(i,dx,dz)]=true;
        }
        provinces=kept;area=keptArea;
        // The funnel first, every count before the semicolon (PlanetSites reads it), then what the districts lost.
        census=String.format(Locale.ROOT,"%d rainbow mountain provinces from %d land cells, %d clastic, %d hot, %d folded, %d raised and unstepped; %d districts too small, %.2f km2 of potential kept",
                kept,stage[0],stage[1],stage[2],stage[3],stage[4],small,keptArea);
    }

    /** How strongly a coarse cell is rainbow mountain country, 0..1: a clastic column in hot, arid, gently folded, raised and
     *  unstepped ground. {@code stages} counts the cells passing each clause in turn, for the census. */
    static double potential(PlanetModel model,int cell,int[] stages) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+2) return 0;
        stages[0]++;
        if(clasticShare(model.lithology.sequence(cell))<CLASTIC) return 0;
        stages[1]++;
        double hot=Noise.smooth(Noise.clamp((model.lithology.heatOf(cell)-HEAT_LOW)/(HEAT_FULL-HEAT_LOW),0,1));
        if(hot<=0) return 0;
        stages[2]++;
        double uplift=model.uplift(cell);
        double folded=Noise.smooth(Noise.clamp((uplift-UPLIFT_LOW)/UPLIFT_RAMP,0,1))*(1-Noise.smooth(Noise.clamp((uplift-UPLIFT_HIGH)/UPLIFT_RAMP,0,1)));
        if(folded<=0) return 0;
        stages[3]++;
        double raised=Noise.smooth(Noise.clamp((h-sea-ELEVATION_LOW)/(ELEVATION_FULL-ELEVATION_LOW),0,1));
        double unstepped=1-Noise.smooth(Noise.clamp((model.steppedTerrane(cell)-STEPPED_FROM)/(STEPPED_GONE-STEPPED_FROM),0,1));
        double uncovered=1-model.lithology.coverOf(cell);
        double p=hot*folded*raised*unstepped*uncovered;
        if(p<=0) return 0;
        if(model.sediment(cell)==Sediment.EVAPORITE.ordinal()||model.lakes.lake(cell)>=0) return 0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(model.landmarks.site(model.grid.neighbor(cell,dx,dz))!=null) return 0;
        stages[4]++;
        return p;
    }
    public static boolean clastic(Lithology.Unit unit) {
        return unit==Lithology.Unit.SANDSTONE||unit==Lithology.Unit.RED_SANDSTONE||unit==Lithology.Unit.MUDSTONE;
    }
    static double clasticShare(Lithology.Unit[] sequence) {
        int n=0;for(var unit:sequence) if(clastic(unit)) n++;
        return (double)n/sequence.length;
    }
    public int provinces() {return provinces;}
    /** Potential-weighted area of the kept provinces, in square kilometres. */
    public double area() {return area;}
    public String census() {return census;}
    /** The per-cell potential of the kept provinces and the ground beside them, for measurement. */
    public double cellPotential(int cell) {return potential[cell];}

    // ---------------------------------------------------------------- the mask
    /** How strongly this ground is a rainbow mountain province, 0 to 1, at a block column. */
    public double strength(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return strength(p.face(),p.u(),p.v());
    }
    /** The same at face coordinates: the province's field ({@link #field}) through a narrow band, so the biome, the bare ground and
     *  the painted beds have an edge a player can find. */
    public double strength(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-EDGE)/EDGE_BAND,0,1));
    }
    /** How far the hills reach at face coordinates, 0 to 1: the same field through a band three times as wide, so the ground rises
     *  into hills over the country round a province rather than at a wall along its edge. */
    public double reach(int face,double u,double v) {
        double f=field(face,u,v);
        return f<=0?0:Noise.smooth(Noise.clamp((f-REACH_FROM)/REACH_BAND,0,1));
    }
    /** The potential read cubically at a point warped by about half a cell, plus a two-octave edge field, so an outline is lobed
     *  and ragged rather than a contour of the coarse grid; 0 at once where no province is near. */
    private double field(int face,double u,double v) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        if(!near[grid.index(face,(int)Math.round(gx),(int)Math.round(gz))]) return 0;
        double cw=config.cellWidth(),toU=2.0/config.side();
        double reach=Math.min(.55*cw,WARP_MOST),wave=Math.clamp(2.2*cw,160,4*WARP_MOST);
        double wu=u+RegionalTerrain.field(seed^SALT^0x11,config,face,u,v,wave)*reach*toU;
        double wv=v+RegionalTerrain.field(seed^SALT^0x13,config,face,u,v,wave)*reach*toU;
        double base=grid.interpolateCubic(potential,face,wu,wv);
        double edge=.13*RegionalTerrain.field(seed^SALT^0x17,config,face,u,v,Math.clamp(1.4*cw,130,3*WARP_MOST))
                +.07*RegionalTerrain.field(seed^SALT^0x19,config,face,u,v,55);
        return base+edge;
    }

    // ---------------------------------------------------------------- the hills
    /** The sampler's surface at a column: {@code h} as it stands, drawn towards rounded, gullied hills over {@code base}, the
     *  regional surface without its block-scale grain, in proportion to how far the hills reach there ({@link #reach}, which the
     *  caller has checked is over zero). Mean-free over the hill form, so a province stands at the height of its country. */
    double surface(int face,double u,double v,double h,double base,double reach) {
        int sea=config.seaLevel();
        double room=Noise.clamp((base-sea-6)/40,0,1);
        double amplitude=reach*room*HILL_METRES*(HILL_YOUNG+(1-HILL_YOUNG)*.5*(1+RegionalTerrain.field(seed^SALT^0x21,config,face,u,v,MATURITY)));
        amplitude=Math.min(amplitude,Math.max(0,PlanetModel.MAX_TERRAIN_Y-40-base));
        if(amplitude<=.01) return Noise.lerp(h,base,reach);
        double crest=hill(face,u,v),lift=amplitude*crest;
        // The fall line: the hill form's gradient, by central differences two blocks either side, as a physical vector.
        double d=2.0*2/config.side();
        double east=hill(face,u+d,v),west=hill(face,u-d,v),south=hill(face,u,v+d),north=hill(face,u,v-d);
        double[] fall=fall(face,u,v,d,amplitude*(east-west),amplitude*(south-north));
        double slope=fall[3];
        double gully=0;
        if(slope>.06&&lift>1) {
            double gate=Noise.smooth(Noise.clamp((slope-.08)/.30,0,1))*Noise.smooth(Noise.clamp((lift-4)/12,0,1));
            if(gate>0) {
                double crease=crease(face,u,v,fall);
                gully=GULLY_DEPTH*reach*gate*(.55+.45*Noise.clamp(lift/30,0,1))*crease;
            }
        }
        double form=Noise.smoothMax(base+lift-amplitude*HILL_MEAN-gully,sea+3,2);
        return Noise.lerp(h,form,reach);
    }
    /** The hill form, 0..1: a Gaussian of three octaves of noise over a warped plane. The crests run along the noise's zero contours,
     *  so the hills join into a branching network of ridges and spurs, as dissected soft rock does; the Gaussian gives each crest a
     *  rounded top and concave lower flanks, and no clamp anywhere, so no plane. */
    double hill(int face,double u,double v) {
        double toU=2.0/config.side();
        double wu=u+RegionalTerrain.field(seed^SALT^0x31,config,face,u,v,WARP*3.3)*WARP*toU;
        double wv=v+RegionalTerrain.field(seed^SALT^0x33,config,face,u,v,WARP*3.3)*WARP*toU;
        double n=.70*RegionalTerrain.field(seed^SALT^0x35,config,face,wu,wv,ROWS)
                +.36*RegionalTerrain.field(seed^SALT^0x37,config,face,wu,wv,HILLS)
                +.13*RegionalTerrain.field(seed^SALT^0x39,config,face,wu,wv,KNOLLS);
        return 1-Math.exp(-CREST_SHARPNESS*n*n);
    }
    /** The downhill unit vector as a physical displacement per block in the sampler's own coordinates, and the slope in blocks per
     *  block: {x, y, z, slope}. On a cube the vector is in 3D and tangent to the sphere, so the same ground gives the same fall
     *  line from either face of an edge. */
    private double[] fall(int face,double u,double v,double d,double dh1,double dh2) {
        double half=config.side()*.5;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            Vec3 t1=CubeProjection.direction(face,u+d,v).subtract(CubeProjection.direction(face,u-d,v)).scale(half);
            Vec3 t2=CubeProjection.direction(face,u,v+d).subtract(CubeProjection.direction(face,u,v-d)).scale(half);
            double a11=t1.dot(t1),a12=t1.dot(t2),a22=t2.dot(t2),det=a11*a22-a12*a12;
            double a=(dh1*a22-dh2*a12)/det,b=(dh2*a11-dh1*a12)/det;
            Vec3 g=t1.scale(a).add(t2.scale(b));
            double slope=Math.sqrt(g.dot(g));
            if(slope<1e-9) return new double[]{0,0,0,0};
            return new double[]{-g.x()/slope,-g.y()/slope,-g.z()/slope,slope};
        }
        double gu=dh1/(2*d*half),gv=dh2/(2*d*half),slope=Math.hypot(gu,gv);
        if(slope<1e-9) return new double[]{0,0,0,0};
        return new double[]{-gu/slope,0,-gv/slope,slope};
    }
    /** Axes a gully layer is stretched along, with two unit vectors across each: six horizontal ones thirty degrees apart for a
     *  plane, and the cube's thirteen symmetry axes for a cube, where everything is read in 3D so a gully crosses a face edge. */
    private static final double[][][] FLAT_AXES=axes(false),CUBE_AXES=axes(true);
    private static double[][][] axes(boolean cube) {
        var out=new ArrayList<double[][]>();
        if(!cube) for(int k=0;k<6;k++) {
            double a=Math.PI*k/6+.21;
            out.add(new double[][]{{Math.cos(a),0,Math.sin(a)},{-Math.sin(a),0,Math.cos(a)},{0,1,0}});
        } else {
            double[][] dirs={{1,0,0},{0,1,0},{0,0,1},{1,1,0},{1,-1,0},{1,0,1},{1,0,-1},{0,1,1},{0,1,-1},{1,1,1},{1,1,-1},{1,-1,1},{-1,1,1}};
            for(double[] d:dirs) {
                Vec3 a=new Vec3(d[0],d[1],d[2]).normalized();
                Vec3 helper=Math.abs(a.y())<.9?new Vec3(0,1,0):new Vec3(1,0,0);
                Vec3 b=a.cross(helper).normalized(),c=a.cross(b).normalized();
                out.add(new double[][]{{a.x(),a.y(),a.z()},{b.x(),b.y(),b.z()},{c.x(),c.y(),c.z()}});
            }
        }
        return out.toArray(double[][][]::new);
    }
    /** Weight exponent on the alignment of a layer's axis with the fall line: a layer takes over within about fifteen degrees. */
    static final double ALIGN=12;
    /** A gully's length and the rills' along the fall line, in blocks. */
    static final double GULLY_LENGTH=110,RILL_LENGTH=40;
    /** The gully and rill creases at a column, 0..1.4: sharp V creases of noise stretched along the fall line. Each layer is a
     *  noise stretched along a fixed axis, weighted by how closely that axis follows this column's fall line, so on a hillside one
     *  layer carries the slope and its creases run straight down it, parallel and irregularly spaced; where the fall line turns,
     *  one layer's gullies fade out as the next one's come in. The axes never turn, so no coordinate is ever rotated about a
     *  distant origin. */
    private double crease(int face,double u,double v,double[] fall) {
        double px,py,pz,nx=0,ny=1,nz=0,fade=1;
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        double half=config.side()*.5;
        if(cube) {
            Vec3 p=CubeProjection.direction(face,u,v);
            nx=p.x();ny=p.y();nz=p.z();px=nx*half;py=ny*half;pz=nz*half;
        } else {
            px=u*half;py=0;pz=v*half;
            // A stretched noise is not periodic, so on a torus the creases fade out in the last blocks before the seam.
            if(config.topology()==PlanetConfig.Topology.WRAPPED) fade=Noise.smooth(Noise.clamp((half-Math.max(Math.abs(px),Math.abs(pz)))/96,0,1));
        }
        if(fade<=0) return 0;
        double total=0,sum=0;
        for(double[][] axis:cube?CUBE_AXES:FLAT_AXES) {
            double[] a=axis[0];
            double tx=a[0],ty=a[1],tz=a[2];
            if(cube) {double dot=tx*nx+ty*ny+tz*nz;tx-=dot*nx;ty-=dot*ny;tz-=dot*nz;}
            double t2=tx*tx+ty*ty+tz*tz;
            if(t2<.05) continue;
            double along=fall[0]*tx+fall[1]*ty+fall[2]*tz;
            double w=t2*Math.pow(along*along/t2,ALIGN);
            total+=w;
            if(w<1e-3) continue;
            double[] b=axis[1],c=axis[2];
            double pa=px*a[0]+py*a[1]+pz*a[2],pb=px*b[0]+py*b[1]+pz*b[2],pc=px*c[0]+py*c[1]+pz*c[2];
            long salt=seed^SALT^(long)(a[0]*1000)*31^(long)(a[2]*1000)*17^(long)(a[1]*1000)*7;
            double g=Noise.value(salt,pb/(2*GULLY_SPACING),pc/(2*GULLY_SPACING),pa/GULLY_LENGTH);
            double r=Noise.value(salt^0x5151,pb/(2*RILL_SPACING),pc/(2*RILL_SPACING),pa/RILL_LENGTH);
            double cg=Math.max(0,1-Math.abs(g)/GULLY_WIDTH),cr=Math.max(0,1-Math.abs(r)/GULLY_WIDTH);
            sum+=w*(cg*cg+RILL_SHARE*cr*cr);
        }
        return total>0?fade*sum/total:0;
    }

    // ---------------------------------------------------------------- the biome
    /** Whether the quart at block (x, y, z) is a rainbow mountain province's surface: dry land off channels and wetlands, from
     *  under the ground to the air over it, where the province is strong enough to claim. */
    public boolean claims(int x,int y,int z) {
        var s=model.column(x,z);
        if(y<s.height()-8||y>s.height()+40) return false;
        if(Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return false;
        return strength(x,z)>=CLAIM&&redBeds(x,z);
    }

    /** Whether the rock at a block column is itself a clastic sequence: the province's field is smooth and reaches a little way
     *  past the red beds, and where it crosses a contact into other rock the biome, the bare ground and the bands stop at the
     *  contact, which is an irregular curve (MaterialBoundary), while the hills die away over the country beyond. */
    public boolean redBeds(int x,int z) {return clasticShare(model.lithology.sequence(model.materialCell(x,z)))>=CLASTIC;}

    // ---------------------------------------------------------------- the bands
    /** The band colours, each a vanilla terracotta: the colours the game already fires its clay in are the colours of oxidised
     *  red-bed rock (R225 asks for a new block only where none is honest). */
    public enum Colour {
        RED("minecraft:red_terracotta"),BRICK("minecraft:terracotta"),ORANGE("minecraft:orange_terracotta"),
        YELLOW("minecraft:yellow_terracotta"),CREAM("minecraft:white_terracotta"),LAVENDER("minecraft:light_gray_terracotta"),
        MAUVE("minecraft:purple_terracotta"),PINK("minecraft:pink_terracotta"),BROWN("minecraft:brown_terracotta");
        public final String block;
        Colour(String block) {this.block=block;}
        public String id() {return name().toLowerCase(Locale.ROOT);}
    }
    private static final Colour[] COLOURS=Colour.values();
    /** Weights per colour, in Colour order, by the bed's rock: an oxidised mudstone red, maroon-pink, and lavender-grey or mauve
     *  where a bed kept its iron reduced; a red sandstone orange and brick; a quartz sandstone yellow and cream; a greywacke bed,
     *  unoxidised sand, the pale greys. */
    private static final double[][] WEIGHTS={
            {32,16,10,7,4,12,8,8,3},    // MUDSTONE
            {20,22,32,12,4,3,2,4,1},    // RED_SANDSTONE
            {8,12,18,28,20,7,1,3,3},    // SANDSTONE
            {2,4,2,10,22,45,8,1,6}      // GREYWACKE
    };
    /** Families a packet of beds leans towards, in Colour ordinals: reds, oranges, the pale yellows and creams, the greys. */
    private static final int[][] FAMILIES={{0,7,1},{2,1,3},{3,4},{5,6}};
    /** How often a packet leans to each family: the reds and oranges of oxidised beds most, the greys of reduced ones least. */
    private static final double[] FAMILY_SHARE={.36,.30,.20,.14};
    /** The weight a packet's family takes, and how far a band's share of its bed drifts along the bed, over what wavelength. */
    static final double LEAN=3.2,DRIFT_WAVELENGTH=520,DRIFT=.9;
    /** A packet is a run of beds laid down under one regime, sharing a colour: beds go in pairs, a new packet starts at a pair with
     *  this chance, and after at most PACKET_MOST pairs whatever the draw. */
    static final double PACKET_START=.45;
    static final int PACKET_MOST=4;
    /** How thick a band must be, in blocks, before it can take a colour of its own rather than its packet's, and over how many
     *  more blocks its chance of doing so grows to OWN_MOST. A band thinner than that at block scale is a dashed line. */
    public static final double OWN_FROM=2.2,OWN_RAMP=2.4,OWN_MOST=.8;
    /** A bed is split into one to BANDS_MOST bands, the count a draw on the bed, never on its thickness, so a band never appears or
     *  vanishes at a line: it thins to nothing as its share of the bed drifts to zero. */
    static final int BANDS_MOST=3;

    /** A painter for one column, or null where the province is too weak there to paint a bed: how strong the province is and a
     *  one-bed memo of the bands the bed splits into, published whole, so a painter may be shared between threads. */
    public Painter painter(int blockX,int blockZ) {
        double sigma=strength(blockX,blockZ);
        return sigma<=PAINT_FROM||!redBeds(blockX,blockZ)?null:new Painter(sigma,blockX,blockZ);
    }
    /** One bed's bands: its index, whether the province paints it at this strength, the band cuts as fractions of the bed from its
     *  base, the bed's hash, and its packet's colour draw and family. */
    private record Layout(long bed,boolean painted,double[] cuts,long hash,double packet,int family) {}
    public final class Painter {
        public final double strength;
        private final int x,z;
        private volatile Layout memo;
        Painter(double strength,int x,int z) {this.strength=strength;this.x=x;this.z=z;}
        /** Whether this column's soil gives way to bare rock: where the province is strong, against a block-scale dither, so the
         *  edge of the bare ground is ragged, tongues of rock into the soil and patches of soil left on the rock. */
        public boolean bare() {return strength+BARE_DITHER*Noise.value(seed^SALT^0x61,x/13.0,0,z/13.0)>=BARE;}
        /** The band colour at a height of this column's profile, or null where the rock keeps its own block. */
        public Colour at(Lithology.Profile profile,double y) {
            var m=layout(profile,y);
            if(!m.painted()) return null;
            double f=profile.bedFraction(y),thick=profile.thickness(y);int j=band(m,f);
            double low=j==0?0:m.cuts()[j-1],high=j==m.cuts().length?1:m.cuts()[j];
            // Read from the rock at the band's middle, so a band is one colour from base to top: a lens or an interbed edge a block
            // off the band's own edge would otherwise leave a sliver of another colour.
            int rock=rock(profile.at(y+((low+high)*.5-f)*thick));
            if(rock<0) return null;
            // A band takes a colour of its own only where it is thick enough to read as a band; otherwise, and often anyway, its
            // packet's, so thin beds run together into bands and a thick packet carries contrasting bands inside it.
            long h=Noise.mix(m.hash()^(j+11)*0x94D049BB133111EBL);
            double own=OWN_MOST*Noise.clamp(((high-low)*thick-OWN_FROM)/OWN_RAMP,0,1);
            double t=draw(h,1)<own?draw(h,0):m.packet();
            return pick(WEIGHTS[rock],FAMILIES[m.family()],t);
        }
        /** A key naming the band at a height, the same for the same band in every column, or Long.MIN_VALUE where nothing is
         *  painted. For measurement: a band's surface is found in a neighbouring column by its key. */
        public long key(Lithology.Profile profile,double y) {
            if(at(profile,y)==null) return Long.MIN_VALUE;
            var m=layout(profile,y);
            return Noise.mix(m.bed()*31+band(m,profile.bedFraction(y)));
        }
        private int band(Layout m,double f) {
            int j=0;double[] cuts=m.cuts();while(j<cuts.length&&f>=cuts[j]) j++;
            return j;
        }
        private Layout layout(Lithology.Profile profile,double y) {
            long index=profile.bedIndex(y);
            Layout m=memo;
            if(m==null||m.bed()!=index) memo=m=split(index);
            return m;
        }
        /** Splits a bed into bands. Keyed on the bed index and the planet, never the block or the bed's thickness here, so a band is
         *  the same band wherever its bed is exposed; the split drifts along the bed over hundreds of blocks, so bands thicken, thin
         *  and pinch out as wedges. */
        private Layout split(long index) {
            long h=Noise.mix(seed^SALT^index*0x9E3779B97F4A7C15L);
            // A province comes in bed by bed at its edge, each bed at its own strength, so the edge interfingers.
            boolean painted=strength>=PAINT_FROM+(PAINT_FULL-PAINT_FROM)*draw(h,0);
            // The packet: beds go in pairs, so no packet is one thin bed, and a packet is a run of pairs; back to the pair that started it.
            long start=Math.floorDiv(index,2);
            for(int k=0;k<PACKET_MOST-1;k++) {
                if(draw(Noise.mix(seed^SALT^0x9ACE7L^start*0xC2B2AE3D27D4EB4FL),0)<PACKET_START) break;
                start--;
            }
            long p=Noise.mix(seed^SALT^start*0xC2B2AE3D27D4EB4FL);
            double lean=draw(p,1);
            int family=0;while(family<FAMILY_SHARE.length-1&&lean>=FAMILY_SHARE[family]) {lean-=FAMILY_SHARE[family];family++;}
            if(!painted) return new Layout(index,false,new double[0],h,draw(p,0),family);
            int count=1+(int)(draw(h,1)*BANDS_MOST);
            double[] w=new double[count];double total=0;
            for(int i=0;i<count;i++) {
                double drift=Noise.value(h^(i+1)*0x632BE59BD9B4E019L,x/DRIFT_WAVELENGTH,(index&1023)*.37,z/DRIFT_WAVELENGTH);
                // Never below zero and continuous: a band whose share drifts to nothing pinches out as a wedge.
                w[i]=Math.max(0,.35+draw(h,2+i)+DRIFT*drift);total+=w[i];
            }
            double[] cuts=new double[count-1];double run=0;
            for(int i=0;i<count-1;i++) {run+=total>0?w[i]/total:1.0/count;cuts[i]=run;}
            return new Layout(index,true,cuts,h,draw(p,0),family);
        }
    }
    /** Which weight row a rock takes, or -1 for a rock that keeps its own block. */
    private static int rock(Lithology.Unit unit) {
        return switch(unit) {case MUDSTONE->0;case RED_SANDSTONE->1;case SANDSTONE->2;case GREYWACKE->3;default->-1;};
    }
    private static Colour pick(double[] weights,int[] family,double t) {
        double[] w=weights.clone();for(int k:family) w[k]*=LEAN;
        double total=0;for(double x:w) total+=x;
        double at=t*total;
        for(int k=0;k<w.length;k++) {at-=w[k];if(at<0) return COLOURS[k];}
        return COLOURS[w.length-1];
    }
    private static double draw(long hash,int field) {return (Noise.mix(hash+field*0x9E3779B97F4A7C15L)>>>11)*0x1.0p-53;}
}
