package org.realisticworldgen.planet;

import java.util.*;

/** R207. Blue holes: the Great Blue Hole of Lighthouse Reef, Dean's Blue Hole on Long Island, the lines of ocean holes off
 *  Andros. Deep, near-circular marine sinkholes in a shallow carbonate bank, dark blue against the pale water over the
 *  bank round them.
 *
 *  THE CAUSE. A carbonate platform is limestone built by what grows on it. When sea level fell in the ice ages the whole
 *  platform stood dry, rain dissolved caves into it along its joints, and where a cave roof collapsed it left a shaft.
 *  The sea came back and drowned the shaft, and the platform went on growing round its rim. So a blue hole needs, one
 *  clause each, fields the model already has:
 *  <ul>
 *  <li>a PLATFORM: the bank the ocean floor model builds where warm, clear, nutrient-poor water lets carbonate grow
 *      ({@link OceanFloor#bank}, R042's reef water) or the carbonate sediment class on the shelf
 *      ({@link SedimentTransport}); every such cell is ground a carbonate factory stands on;</li>
 *  <li>SHALLOW enough to have stood dry at the lowstand, which on this vertical scale is every bank and inner shelf;</li>
 *  <li>RAIN to dissolve it, read from the moisture the model carries over the water. A dry platform still has holes (the
 *      Red Sea's), fewer;</li>
 *  <li>JOINTS to concentrate the solution. Collapses cluster: the Andros holes run in lines along fractures parallel to
 *      the platform margin, where the margin slumps and opens them. So holes come in clusters, a cluster is more likely
 *      near a platform's margin, and its holes scatter along the margin's direction.</li>
 *  </ul>
 *  Every platform (a connected run of such cells) is given clusters in proportion to its potential-weighted area, and
 *  one at least once it is big enough to have karst at all; within it the clusters fall on cells drawn by potential,
 *  margin and a karst district field, never on a lattice. Each hole's size is drawn from a heavy tail, since most
 *  collapses are small and a few are enormous, and its depth from its own depth-to-width ratio, which on Earth runs from
 *  under one (the Great Blue Hole, 318 m across and 124 m deep) to more than ten (Dean's, 35 m across and 202 m deep).
 *
 *  THE FORM. Circular in outline, which is the one place a near-circle is the real landform (R207), but nothing else is
 *  regular: the outline is a little elongated along the fracture and lobed; the shaft leans; some walls are vertical, some
 *  bell out below a neck into the chamber the cave was (Dean's), and all narrow again toward a floor banked with talus
 *  round a debris cone. Recesses cut into the wall at bedding planes: broad shelves with flat roofs and cave mouths that
 *  run deeper. Stalactites hang under them, as they do at forty metres in the Great Blue Hole, because they grew there when
 *  the cave was dry. A lip of reef rock rims the opening, broken, with live coral where the water is warm.
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns, so the bank, its sediment and
 *  every census built on them are unchanged. The generator cuts the hole into the chunk after the fill
 *  ({@link Column#carve}) and dresses it after the surface pass ({@link Column#dress}); the report and the census read the
 *  same two answers. Built lazily ({@link PlanetModel#blueHoles}) from finished columns. */
public final class BlueHoles {
    /** Deepest coarse cell, in metres under the sea, that still counts fully as a platform top, and where it has faded out. */
    static final double PLATFORM_FULL=24,PLATFORM_GONE=44;
    /** Moisture at which a platform's karst is least and fully developed. */
    static final double DRY=.2,WET=.6;
    /** Clusters per square kilometre of platform at full potential. The real Bahamas hold about one blue hole per hundred
     *  square kilometres; the planets here are a few hundred times smaller than Earth and their banks a few square
     *  kilometres, so the rate is what leaves every platform its karst rather than Earth's number. */
    static final double DENSITY=1.0;
    /** Potential-weighted platform area, in square kilometres, above which a platform has at least one cluster. */
    static final double MIN_PLATFORM=.012;
    /** The deepest the bank round an opening may be, and the least water over it, in metres. */
    public static final double BANK_MAX=20,WATER_MIN=2.5;
    /** The deepest a floor may reach: above the terrain floor the density function keeps and clear of bedrock. */
    public static final int MIN_FLOOR_Y=-40;
    /** How much deeper than the bank round it a hole must be, at least: twenty metres, and three times the bank's depth. */
    public static final double MIN_DEPTH=20,DEPTH_OVER_BANK=3;
    /** Opening radius bounds, in blocks. */
    public static final double RADIUS_MIN=4,RADIUS_MAX=60;
    /** Rock laid round the hole to hold its water, in blocks. */
    public static final int SHELL=2;
    /** Surface temperature over which the rim grows live coral. */
    public static final double WARM=.45;
    /** Least rock between two openings' rims, in blocks. Chambers below may meet: compound holes are real. */
    static final double GAP=4;
    private static final long SALT=0xB1E0_4013L;
    private static final int BIN=32;

    /** Authority used for the fracture direction. Margin tangents remain the primary coastal-platform signal; only
     * flat platform interiors fall back to the shared measured rock structure. */
    public enum AxisSource { MARGIN, FAULT, BED }

    /** A recess cut into the wall at a bedding plane: a shelf when wide and shallow, a cave mouth when narrow and deep. */
    public record Recess(double depth,double half,double bearing,double width,double reach,double dip,boolean mouth,long seed) {}

    /** One blue hole. {@code x, z} is the centre of its opening in blocks, {@code radius} the opening's mean radius,
     *  {@code top} the bank's surface block round it and {@code depth} how far the floor lies below it. */
    public static final class Hole {
        public final int id,cluster,platform,face,top,structureY;
        public final double x,z,radius,depth,bankDepth,bell,neck,widest,taper,talus,mound,moundX,moundZ,moundRadius,
                leanX,leanZ,eccentricity,fractureX,fractureZ,rimWidth,reach,debris;
        private final double[] lobeAmp,lobePhase,wallAmp,wallPhase,wallTurn;
        public final int lip;
        public final boolean coral;
        public final AxisSource axisSource;
        public final long seed;
        public final List<Recess> recesses;
        Hole(int id,int cluster,int platform,int face,double x,double z,double radius,int top,double depth,double bankDepth,
             double fx,double fz,AxisSource axisSource,int structureY,boolean coral,long seed) {
            this.id=id;this.cluster=cluster;this.platform=platform;this.face=face;this.x=x;this.z=z;this.radius=radius;
            this.top=top;this.depth=depth;this.bankDepth=bankDepth;this.fractureX=fx;this.fractureZ=fz;this.axisSource=axisSource;
            this.structureY=structureY;this.coral=coral;this.seed=seed;
            Random rng=new Random(seed);
            // Bells are the rarer form, and a wide opening cannot roof a wide chamber: the overhang is held to about 24 blocks.
            double u=rng.nextDouble();
            bell=u*u*Math.min(1.4,24/radius);
            neck=Math.max(8,depth*(.1+.25*rng.nextDouble()));
            widest=neck+(depth-neck)*(.3+.5*rng.nextDouble());
            taper=.2+.8*rng.nextDouble();
            talus=Math.min(.3*depth,2+.22*radius*(.5+rng.nextDouble()));
            mound=Math.min(radius*.45,depth*(.04+.12*rng.nextDouble()));
            double ma=rng.nextDouble()*2*Math.PI,mr=radius*.45*rng.nextDouble();
            double lean=Math.pow(rng.nextDouble(),2)*.12,la=rng.nextDouble()*2*Math.PI;
            leanX=lean*Math.cos(la);leanZ=lean*Math.sin(la);
            moundX=x+leanX*depth+mr*Math.cos(ma);moundZ=z+leanZ*depth+mr*Math.sin(ma);
            moundRadius=radius*(.5+.4*rng.nextDouble());
            eccentricity=.12*rng.nextDouble();
            // The outline and the wall's lobes as a short Fourier series with random phases, amplitudes falling with order: a
            // lattice noise read round a circle drew a rounded polygon, one facet a lattice cell. The wall's lobes turn slowly
            // with depth, so the shaft's cross-section changes shape down it without twisting.
            lobeAmp=new double[5];lobePhase=new double[5];wallAmp=new double[3];wallPhase=new double[3];wallTurn=new double[3];
            for(int k=0;k<5;k++) {lobeAmp[k]=.075*(.4+.6*rng.nextDouble())/Math.pow(k+2,1.1);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
            for(int k=0;k<3;k++) {wallAmp[k]=.05*(.4+.6*rng.nextDouble())/(k+1);wallPhase[k]=rng.nextDouble()*2*Math.PI;wallTurn[k]=(rng.nextDouble()-.5)*.12;}
            debris=rng.nextDouble()*2*Math.PI;
            var list=new ArrayList<Recess>();
            int count=(int)Math.floor(rng.nextDouble()*(1+depth/30))+(depth>30&&rng.nextDouble()<.5?1:0);
            count=Math.min(4,count);
            double deepest=0;
            for(int k=0;k<count;k++) {
                boolean mouth=rng.nextDouble()<.4;
                double half=mouth?1.5+1.5*rng.nextDouble():1.2+1.8*rng.nextDouble();
                double at=Math.max(5+half,6+(depth-12)*rng.nextDouble());
                if(at+half*1.6>depth-3) continue;
                double reachK=mouth?5+8*rng.nextDouble():2+4*rng.nextDouble();
                double width=mouth?3+4*rng.nextDouble():10+Math.PI*radius*rng.nextDouble();
                list.add(new Recess(at,half,rng.nextDouble()*2*Math.PI,width,reachK,(rng.nextDouble()-.5)*.16,mouth,rng.nextLong()));
                deepest=Math.max(deepest,reachK);
            }
            recesses=List.copyOf(list);
            lip=1+(rng.nextDouble()<.3?1:0);
            rimWidth=2+3*rng.nextDouble();
            reach=radius*(1.2+eccentricity)*(1+bell)+deepest+Math.hypot(leanX,leanZ)*depth+SHELL+4;
        }
        /** The shape of the wall down the shaft: straight, belling out below the neck and drawing in toward the floor. */
        double shape(double d) {
            double rise=Noise.smooth(Noise.clamp((d-neck)/Math.max(3,widest-neck),0,1));
            double fall=Noise.smooth(Noise.clamp((d-widest)/Math.max(3,depth-widest),0,1));
            return 1+bell*rise*(1-taper*fall);
        }
        /** The wall's radius at bearing (ux, uz) and depth d before recesses and roughness: the opening's lobed outline,
         *  elongated along the fracture, varying a little down the shaft, times the shaft's shape. */
        public double base(double ux,double uz,double d) {
            double along=ux*fractureX+uz*fractureZ;
            double outline=1+eccentricity*(2*along*along-1);
            double theta=Math.atan2(uz,ux);
            for(int k=0;k<5;k++) outline+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            double lobe=0;
            if(d>0) {
                for(int k=0;k<3;k++) lobe+=wallAmp[k]*Math.cos((k+1)*theta+wallPhase[k]+wallTurn[k]*d);
                lobe*=Noise.smooth(Noise.clamp(d/6,0,1));
            }
            return radius*(outline+lobe)*shape(d);
        }
        /** How far the recesses push the wall back at bearing (ux, uz) and depth d, where {@code wall} is the base radius.
         *  Roofs are flat bedding planes with a slight dip; floors fall away; the back wall is ragged. */
        double push(double ux,double uz,double d,double wall) {
            if(recesses.isEmpty()) return 0;
            double theta=Math.atan2(uz,ux),best=0;
            for(var k:recesses) {
                double signed=Math.IEEEremainder(theta-k.bearing(),2*Math.PI)*wall;
                double s=Math.abs(signed);
                double w=k.width()*(.8+.2*Noise.value(k.seed(),d/3,0,1.5));
                if(s>w+2) continue;
                double v=d-k.depth()+k.dip()*signed;
                if(v<-k.half()||v>k.half()*1.6) continue;
                double along=1-Noise.smooth(Noise.clamp((s-w*.55)/(w*.45+1.5),0,1));
                double roof=Noise.smooth(Noise.clamp(v+k.half(),0,1));
                double floor=1-Noise.smooth(Noise.clamp((v-k.half()*.3)/(k.half()*1.3),0,1));
                double back=.7+.3*Noise.value(k.seed()^5,s/4.5,d/2.5,0);
                best=Math.max(best,k.reach()*along*roof*floor*back);
            }
            return best;
        }
        /** Whether depth d at this bearing lies in a recess's height band at all, for the speleothems. */
        boolean recess(double ux,double uz,double d,double wall) {return push(ux,uz,d,wall)>1;}
        /** Block-scale roughness of the wall, fading out over the top few blocks so the lip is the outline's alone. */
        double rough(int bx,int y,int bz,double d) {
            return (1.1*Noise.value(seed^0x21L,bx/6.5,y/4.5,bz/6.5)+.45*Noise.value(seed^0x22L,bx/2.3,y/2.1,bz/2.3))
                    *Noise.smooth(Noise.clamp((d-1)/4,0,1));
        }
        /** The floor under a column: the shaft's bottom, banked with talus toward the wall and heaped into a debris cone. */
        public double floor(double px,double pz) {
            double cx=x+leanX*depth,cz=z+leanZ*depth,dx=px-cx,dz=pz-cz,r=Math.hypot(dx,dz);
            double ux=r>1e-6?dx/r:1,uz=r>1e-6?dz/r:0;
            double wall=Math.max(2,base(ux,uz,depth));
            // Talus heaps highest under the side the roof fell from.
            double side=.45+.55*(.5+.5*Math.cos(Math.atan2(uz,ux)-debris));
            double banked=talus*side*Noise.smooth(Noise.clamp((r/wall-.25)/.75,0,1));
            double m=Math.hypot(px-moundX,pz-moundZ)/moundRadius;
            double cone=m<1?mound*Math.pow(1-m*m,1.2):0;
            return top-depth+banked+cone+1.2*Noise.value(seed^0x31L,px/7,0,pz/7);
        }
        /** The opening's radius at a bearing, at the bank's surface. */
        public double opening(double ux,double uz) {return base(ux,uz,0);}
    }

    private final PlanetModel model;
    private final List<Hole> holes;
    private final BitSet cells;
    private final Map<Long,int[]> bins;
    private final int platforms,clusters;
    private final String census;

    public static BlueHoles of(PlanetModel model) {return model.blueHoles();}

    BlueHoles(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        // 1. Platform potential per coarse cell.
        float[] potential=new float[grid.count];
        for(int i=0;i<grid.count;i++) potential[i]=(float)potential(model,i);
        // 2. Platforms: connected runs of potential, with each cell's distance in from the margin.
        int[] platform=new int[grid.count];Arrays.fill(platform,-1);
        int[] margin=new int[grid.count];
        var platformCells=new ArrayList<int[]>();
        int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0||platform[i]>=0) continue;
            int id=platformCells.size(),head=0,tail=0;queue[tail++]=i;platform[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&potential[to]>0&&platform[to]<0) {platform[to]=id;queue[tail++]=to;}
                }
            }
            int[] members=Arrays.copyOf(queue,tail);Arrays.sort(members);
            platformCells.add(members);
        }
        // Margin distance, breadth-first from every platform cell touching water that is not platform.
        int head=0,tail=0;Arrays.fill(margin,Integer.MAX_VALUE);
        for(int i=0;i<grid.count;i++) {
            if(platform[i]<0) continue;
            boolean edge=false;
            for(int dz=-1;dz<=1&&!edge;dz++) for(int dx=-1;dx<=1;dx++) if(potential[grid.neighbor(i,dx,dz)]<=0) {edge=true;break;}
            if(edge) {margin[i]=0;queue[tail++]=i;}
        }
        while(head<tail) {
            int at=queue[head++];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(at,dx,dz);
                if(platform[to]>=0&&margin[to]>margin[at]+1) {margin[to]=margin[at]+1;queue[tail++]=to;}
            }
        }
        // 3. Clusters per platform, and their candidate holes.
        record Candidate(int cluster,int platform,int face,double x,double z,double radius,double ratio,double fx,double fz,
                         AxisSource axisSource,long seed) {}
        var candidates=new ArrayList<Candidate>();int clusterCount=0,karstPlatforms=0;
        for(int p=0;p<platformCells.size();p++) {
            int[] members=platformCells.get(p);
            double area=0;double[] weight=new double[members.length];double total=0;
            for(int k=0;k<members.length;k++) {
                int c=members[k];area+=potential[c]*cellArea;
                double district=RegionalTerrain.field(model.seed^SALT^0x0D15L,config,grid.face(c),grid.u(c),grid.v(c),1800);
                weight[k]=potential[c]*(.55+.45*Math.exp(-margin[c]/2.5))*(.6+.2*(district+1));
                total+=weight[k];weight[k]=total;
            }
            long platformSeed=Noise.mix(model.seed^SALT^members[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int count=(int)Math.floor(expected)+(Noise.unit(platformSeed^1)<expected-Math.floor(expected)?1:0);
            if(count==0&&area>=MIN_PLATFORM) count=1;
            count=Math.min(count,members.length*4);
            if(count>0) karstPlatforms++;
            for(int n=0;n<count;n++) {
                long clusterSeed=Noise.mix(platformSeed^(n+1)*0xC2B2AE3D27D4EB4FL);
                double pick=Noise.unit(clusterSeed^2)*total;
                int k=0;while(k<members.length-1&&weight[k]<pick) k++;
                int cell=members[k],face=grid.face(cell);
                double gx=grid.x(cell)+Noise.unit(clusterSeed^3)-.5,gz=grid.z(cell)+Noise.unit(clusterSeed^4)-.5;
                double[] centre=grid.block(face,gx,gz);
                // The fracture runs along the platform's margin: across the gradient of its potential, or where the platform is
                // flat inside, along a direction the karst district field gives the region.
                double ax=potential[grid.neighbor(cell,1,0)]-potential[grid.neighbor(cell,-1,0)];
                double az=potential[grid.neighbor(cell,0,1)]-potential[grid.neighbor(cell,0,-1)];
                double tx,tz;AxisSource axisSource;
                if(Math.hypot(ax,az)>.05) {tx=-az;tz=ax;axisSource=AxisSource.MARGIN;}
                else {
                    // Flat platform interiors have no margin tangent. Read a real structural guide at a representative
                    // karst depth; each accepted hole is resampled at its exact final cavity midpoint in validate().
                    int sy=(int)Math.floor(model.column((int)Math.floor(centre[0]),(int)Math.floor(centre[1])).height()-MIN_DEPTH*.5);
                    var structure=Structure.of(model).at(centre[0],sy,centre[1]);
                    if(structure.faulted()) {tx=structure.faultX();tz=structure.faultZ();axisSource=AxisSource.FAULT;}
                    else if(structure.bedValid()) {tx=structure.strikeX();tz=structure.strikeZ();axisSource=AxisSource.BED;}
                    else continue;
                }
                double tl=Math.hypot(tx,tz);tx/=tl;tz/=tl;
                double[] ahead=grid.block(face,gx+tx*.25,gz+tz*.25);
                double fx=ahead[0]-centre[0],fz=ahead[1]-centre[1],fl=Math.hypot(fx,fz);
                if(fl<1e-9) {fx=1;fz=0;} else {fx/=fl;fz/=fl;}
                int holeCount=Math.min(9,1+(int)Math.floor(-Math.log(1-Noise.unit(clusterSeed^5))*2.2));
                // Strung out along the fracture from the first collapse both ways, each gap drawn from an exponential, so a line
                // of holes never repeats one spacing; each hole wanders off the line a little.
                double[] end={0,0},endRadius={0,0};
                // Fractures bend: the line curves a little, one way or the other, over the length of the cluster.
                double bend=(Noise.unit(clusterSeed^6)-.5)*.004;
                for(int j=0;j<holeCount;j++) {
                    long hs=Noise.mix(clusterSeed^(j+11)*0x9E3779B97F4A7C15L);
                    double radius=Noise.clamp(3.5*Math.exp(1.1*Math.abs(gauss(hs^3)))+2.5,RADIUS_MIN,RADIUS_MAX);
                    double ratio=Math.exp(Math.log(2.0)+.5*gauss(hs^4));
                    double along=0,across=0;
                    if(j==0) {endRadius[0]=endRadius[1]=radius*(1.2+.12);}
                    else {
                        int side=Noise.unit(hs^7)<.5?0:1;
                        double gap=radius*1.32+endRadius[side]+GAP+6-Math.log(1-Noise.unit(hs^1))*(8+1.2*radius);
                        end[side]+=gap;endRadius[side]=radius*1.32;
                        along=side==0?end[side]:-end[side];
                        across=gauss(hs^2)*(9+1.1*radius)+bend*along*along;
                    }
                    candidates.add(new Candidate(clusterCount,p,face,centre[0]+fx*along-fz*across,centre[1]+fz*along+fx*across,
                            radius,ratio,fx,fz,axisSource,hs));
                }
                clusterCount++;
            }
        }
        // 4. Largest first, each validated against the columns round it and kept clear of the openings already placed.
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Hole>();var near=new HashMap<Long,List<Hole>>();
        int[] rejected=new int[7];// 0 land/shallow, 1 platform, 2 deep bank, 3 face, 4 crowded, 5 depth, 6 structure
        for(var c:candidates) {
            double radius=c.radius();Hole hole=null;int reason=-1;
            for(int attempt=0;attempt<3&&hole==null;attempt++,radius*=.72) {
                if(radius<RADIUS_MIN) break;
                var tried=validate(c.cluster(),c.platform(),c.face(),c.x(),c.z(),radius,c.ratio(),c.fx(),c.fz(),
                        c.axisSource(),c.seed(),placed.size());
                if(tried instanceof Hole h) hole=h;else reason=(Integer)tried;
                if(hole!=null) {
                    boolean crowded=false;
                    long bin=bin64(hole.x,hole.z);
                    for(int dz=-3;dz<=3&&!crowded;dz++) for(int dx=-3;dx<=3&&!crowded;dx++) {
                        var list=near.get(bin+((long)dx<<32)+dz);
                        if(list==null) continue;
                        for(var o:list) if(Math.hypot(o.x-hole.x,o.z-hole.z)<o.radius*(1.2+o.eccentricity)+o.rimWidth+hole.radius*(1.2+hole.eccentricity)+hole.rimWidth+GAP) {crowded=true;break;}
                    }
                    if(crowded) {hole=null;reason=4;}
                }
            }
            if(hole==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(hole);
            near.computeIfAbsent(bin64(hole.x,hole.z),k->new ArrayList<>()).add(hole);
        }
        holes=List.copyOf(placed);
        platforms=karstPlatforms;clusters=clusterCount;
        cells=new BitSet(grid.count);bins=new HashMap<>();
        var building=new HashMap<Long,List<Integer>>();
        for(var h:holes) {
            int span=(int)Math.ceil(h.reach);
            double step=Math.max(4,Math.min(cw/2,16));
            for(double oz=-span;oz<=span+step;oz+=step) for(double ox=-span;ox<=span+step;ox+=step)
                cells.set(grid.cellAt(h.x+Math.min(ox,span),h.z+Math.min(oz,span)));
            for(int bz=Math.floorDiv((int)Math.floor(h.z-span),BIN);bz<=Math.floorDiv((int)Math.floor(h.z+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(h.x-span),BIN);bx<=Math.floorDiv((int)Math.floor(h.x+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(h.id);
        }
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        long clustersWithHoles=holes.stream().mapToInt(h->h.cluster).distinct().count();
        census=String.format(Locale.ROOT,"%d blue holes in %d clusters on %d platforms (%d platforms, %d clusters drawn, %d candidate holes); "
                        +"candidates rejected: %d over land or too shallow water, %d off the carbonate platform, %d on a bank deeper than %.0f m, "
                        +"%d at a face edge, %d crowding an opening, %d with no room for depth, %d without a coherent structural fallback",
                holes.size(),clustersWithHoles,holes.stream().mapToInt(h->h.platform).distinct().count(),karstPlatforms,clusterCount,candidates.size(),
                rejected[0],rejected[1],rejected[2],BANK_MAX,rejected[3],rejected[4],rejected[5],rejected[6]);
    }

    /** How strongly a coarse cell is a karstified carbonate platform, 0..1: the bank or carbonate shelf it is made of, how
     *  shallow it lies, and how wet the air over it is. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        float h=model.height(cell);
        if(h>sea) return 0;
        double bank=model.oceanFloor.bank(cell);
        boolean carbonate=model.sediment(cell)==Sediment.CARBONATE.ordinal();
        double platform=Math.max(Noise.smooth(Noise.clamp((bank-.2)/.3,0,1)),carbonate?.7:0);
        if(platform<=0) return 0;
        double depth=sea-h;
        double shallow=1-Noise.smooth(Noise.clamp((depth-PLATFORM_FULL)/(PLATFORM_GONE-PLATFORM_FULL),0,1));
        double rain=Noise.smooth(Noise.clamp((model.moisture(cell)-DRY)/(WET-DRY),0,1));
        return platform*shallow*(.35+.65*rain);
    }

    /** A hole where the columns round the candidate allow one, or the reason (an Integer) they do not. */
    private Object validate(int cluster,int platformId,int face,double x,double z,double radius,double ratio,double fx,double fz,
                            AxisSource axisSource,long seed,int id) {
        var grid=model.grid;int sea=model.config.seaLevel();
        // A provisional hole at the bank's own depth sizes the footprint; the real one is built once the bank is read.
        var sizing=new Hole(id,cluster,platformId,face,x,z,radius,sea-6,Math.min(99,radius*ratio+10),6,fx,fz,
                axisSource,sea-6-(int)Math.round(Math.min(99,radius*ratio+10)*.5),false,seed);
        double reach=sizing.reach;
        // Face edges and the planet's bounds: the whole footprint on one face, clear of the edge.
        var centre=grid.facePoint(x,z);
        double gx=(centre.u()+1)*grid.n*.5-.5,gz=(centre.v()+1)*grid.n*.5-.5,margin=reach/model.config.cellWidth()+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 3;
        var heights=new double[16];int onPlatform=0;
        for(int ring=0;ring<3;ring++) {
            int points=ring==0?1:ring==1?16:24;
            double r=ring==0?0:ring==1?radius*1.15+1:reach;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*a/points,px=x+r*Math.cos(angle),pz=z+r*Math.sin(angle);
                if(ring==2&&grid.facePoint(px,pz).face()!=face) return 3;
                var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
                if(!Double.isFinite(s.water())||s.water()>sea+.01||s.height()>sea-WATER_MIN||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) return 0;
                double depth=sea-s.height();
                if(depth>BANK_MAX+(ring==2?6:0)) return 2;
                if(ring<2) {
                    int cell=grid.cellAt(px,pz);
                    boolean carbonate=model.oceanFloor.province(cell)==OceanFloor.Province.BANK||model.sediment(cell)==Sediment.CARBONATE.ordinal();
                    if(ring==0&&!carbonate) return 1;
                    if(ring==1) {heights[a]=s.height();if(carbonate) onPlatform++;}
                }
            }
        }
        if(onPlatform<12) return 1;
        Arrays.sort(heights);
        int top=(int)Math.floor((heights[7]+heights[8])/2);
        double bankDepth=sea-(heights[7]+heights[8])/2;
        double depth=Math.min(radius*ratio+10,top-MIN_FLOOR_Y);
        depth=Math.max(depth,Math.max(MIN_DEPTH,DEPTH_OVER_BANK*bankDepth+8));
        if(top-depth<MIN_FLOOR_Y) return 5;
        int structureY=(int)Math.floor(top-depth*.5);
        if(axisSource!=AxisSource.MARGIN) {
            var structure=Structure.of(model).at(x,structureY,z);
            if(structure.faulted()) {fx=structure.faultX();fz=structure.faultZ();axisSource=AxisSource.FAULT;}
            else if(structure.bedValid()) {fx=structure.strikeX();fz=structure.strikeZ();axisSource=AxisSource.BED;}
            else return 6;
            var world=worldAxis(model,x,z,fx,fz);fx=world[0];fz=world[1];
        }
        var sample=model.column((int)Math.floor(x),(int)Math.floor(z));
        var hole=new Hole(id,cluster,platformId,face,x,z,radius,top,depth,bankDepth,fx,fz,axisSource,structureY,
                sample.temperature()>WARM,seed);
        // The real footprint can outgrow the sizing one where the depth grew: read its ring too.
        if(hole.reach>reach+.5) for(int a=0;a<24;a++) {
            double angle=2*Math.PI*a/24,px=x+hole.reach*Math.cos(angle),pz=z+hole.reach*Math.sin(angle);
            if(grid.facePoint(px,pz).face()!=face) return 3;
            var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
            if(!Double.isFinite(s.water())||s.water()>sea+.01||s.height()>sea-WATER_MIN||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) return 0;
            if(sea-s.height()>BANK_MAX+6) return 2;
        }
        double hm=hole.reach/model.config.cellWidth()+2;
        if(gx-hm<0||gz-hm<0||gx+hm>grid.n-1||gz+hm>grid.n-1) return 3;
        return hole;
    }
    /** Convert Structure's face-local direction into the block X/Z coordinates used by hole geometry. */
    static double[] worldAxis(PlanetModel model,double x,double z,double localX,double localZ) {
        var p=model.grid.facePoint(x,z);
        double gx=(p.u()+1)*model.grid.n*.5-.5,gz=(p.v()+1)*model.grid.n*.5-.5;
        var ahead=model.grid.block(p.face(),gx+localX*.25,gz+localZ*.25);
        double wx=ahead[0]-x,wz=ahead[1]-z,n=Math.hypot(wx,wz);
        return n<1e-9?new double[]{1,0}:new double[]{wx/n,wz/n};
    }
    private static double gauss(long seed) {
        double u1=1-Noise.unit(seed^0xA1L),u2=Noise.unit(seed^0xA2L);
        return Math.sqrt(-2*Math.log(u1))*Math.cos(2*Math.PI*u2);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
    private static long bin64(double x,double z) {return ((long)Math.floorDiv((int)Math.floor(x),64)<<32)+Math.floorDiv((int)Math.floor(z),64);}

    public List<Hole> holes() {return holes;}
    public int platforms() {return platforms;}
    public int clusters() {return clusters;}
    public String census() {return census;}

    /** Whether any hole can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(holes.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[4096];
    private static final Column NONE=new Column();
    /** The hole at one block column, or null where none reaches. Racy direct-mapped memo: the biome source asks a column
     *  once per vertical quart, and the answer is a pure function of position. */
    public Column column(int blockX,int blockZ) {
        if(holes.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(blockX,blockZ);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }
    private Column compute(int blockX,int blockZ) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids==null) return null;
        List<Hole> reaching=null;
        for(int id:ids) {
            var h=holes.get(id);
            if(Math.hypot(blockX+.5-h.x,blockZ+.5-h.z)>h.reach) continue;
            if(reaching==null) reaching=new ArrayList<>(2);
            reaching.add(h);
        }
        return reaching==null?null:new Column(this,model.config.seaLevel(),reaching,blockX,blockZ);
    }

    /** The biome claim at a block (a quart's centre): the water over an opening from just under its floor to the air above the
     *  sea, and the hole's water where it reaches under a roof. */
    public boolean claims(int blockX,int y,int blockZ) {
        var c=column(blockX,blockZ);
        if(c==null||y>model.config.seaLevel()+16) return false;
        if(c.opening) return y>=c.floorLow-6;
        return c.hole(y);
    }

    /** Which rock a coral rim block is: -1 for the reef rock (calcite) between colonies, else one of the four reef-building
     *  corals (brain, tube, fire, horn) in patches a few blocks across, so a rim reads as heads of coral on rubble. */
    public static int rimCoral(long planetSeed,int x,int y,int z) {
        double patch=Noise.value(planetSeed^SALT^0xC0A1L,x/7.0,y/3.0,z/7.0)+.35*Noise.value(planetSeed^SALT^0xC0A3L,x/2.5,y/2.0,z/2.5);
        if(patch<.3) return -1;
        double kind=(Noise.value(planetSeed^SALT^0xC0A2L,x/11.0,y/5.0,z/11.0)+1)*2;
        return Math.clamp((int)Math.floor(kind),0,3);
    }
    /** Whether a wall block of the platform is a bed of grey limestone or of white calcite (the purer, recrystallised beds):
     *  on the region's own bed thickness and dip ({@link Lithology#profile}), so the wall is bedded the way the country round
     *  it is, each bed chosen by its index rather than strictly alternating, so no two walls band alike. */
    public static boolean limestoneBed(long planetSeed,Lithology.Profile profile,int y) {
        int bed=(int)Math.floor((y+profile.datum())/profile.bed());
        return Noise.unit(planetSeed^SALT^bed*0x9E3779B97F4A7C15L)<.62;
    }

    /** What the carve and the dressing put at one block. */
    public enum Block {KEEP,WATER,SEAL,WALL,FLOW,FLOOR,LIP,CORAL,
        DRIP_DOWN_TIP,DRIP_DOWN_FRUSTUM,DRIP_DOWN_MIDDLE,DRIP_DOWN_BASE,DRIP_UP_TIP,DRIP_UP_FRUSTUM,DRIP_UP_MIDDLE,DRIP_UP_BASE}

    /** How a hole treats one block column, resolved once for every height. */
    public static final class Column {
        private static final byte HOLE=1,NEAR=2,FLOWSTONE=4,RECESS=8;
        public final int x,z,minY,maxY;
        /** Whether the column is inside an opening, so its water is open to the sea above. */
        public final boolean opening;
        /** The lowest floor any reaching hole has under this column. */
        public final double floorLow;
        /** Blocks of rim lip standing on the bank (0 for none), and whether it is live coral. */
        public final int lip;
        public final boolean coral;
        public final List<Hole> holes;
        private final byte[] flags,drip;
        private final BlueHoles owner;
        private volatile byte[] shellFlags;
        private Column() {owner=null;x=z=minY=maxY=lip=0;opening=coral=false;floorLow=0;holes=List.of();flags=drip=new byte[0];}
        Column(BlueHoles owner,int sea,List<Hole> reaching,int bx,int bz) {
            this.owner=owner;
            this.x=bx;this.z=bz;this.holes=List.copyOf(reaching);
            int low=Integer.MAX_VALUE;
            for(var h:reaching) low=Math.min(low,(int)Math.floor(h.top-h.depth)-SHELL-3);
            minY=low;maxY=sea;
            int n=maxY-minY+1;flags=new byte[n];drip=new byte[n];
            double px=bx+.5,pz=bz+.5,lowest=Double.POSITIVE_INFINITY;
            boolean open=false;int lipHeight=0;boolean warm=false;
            for(var h:reaching) {
                double fl=h.floor(px,pz);lowest=Math.min(lowest,fl);
                // Rock beside water is rock within two blocks of it, whatever this column's own floor is: under a steep talus the
                // floor two blocks over can lie several lower, so the shell is read against the lowest floor round the column.
                double around=fl;
                for(int[] o:new int[][]{{SHELL,0},{-SHELL,0},{0,SHELL},{0,-SHELL},{SHELL,SHELL},{-SHELL,-SHELL},{SHELL,-SHELL},{-SHELL,SHELL}})
                    around=Math.min(around,h.floor(px+o[0],pz+o[1]));
                double dx0=px-h.x,dz0=pz-h.z,r0=Math.hypot(dx0,dz0);
                double ux0=r0>1e-6?dx0/r0:1,uz0=r0>1e-6?dz0/r0:0;
                double mouth=h.opening(ux0,uz0);
                if(r0<mouth) open=true;
                for(int y=minY;y<=maxY;y++) {
                    double f=y-fl;
                    if(y-around<=-SHELL-1) continue;
                    double d=Math.max(0,h.top-y);
                    double dx=px-h.x-h.leanX*d,dz=pz-h.z-h.leanZ*d,r=Math.hypot(dx,dz);
                    double ux=r>1e-6?dx/r:1,uz=r>1e-6?dz/r:0;
                    double wall=d==0?mouth:h.base(ux,uz,d);
                    if(r>wall+14) continue;
                    double push=d==0?0:h.push(ux,uz,d,wall);
                    double reachR=wall+push;
                    if(d>0&&Math.abs(reachR-r)<3.6) reachR+=h.rough(bx,y,bz,d);
                    double m=reachR-r;
                    int i=y-minY;
                    if(m>0&&f>0) {flags[i]|=HOLE;if(push>1) flags[i]|=RECESS;}
                    else if(m>-SHELL-.5) flags[i]|=NEAR;
                }
            }
            opening=open;floorLow=lowest;
            if(!open) for(var h:reaching) {
                double dx=px-h.x,dz=pz-h.z,r=Math.hypot(dx,dz);
                double ux=r>1e-6?dx/r:1,uz=r>1e-6?dz/r:0;
                double t=r-h.opening(ux,uz);
                if(t<0||t>=h.rimWidth) continue;
                double broken=.6*Noise.value(h.seed^0x41L,bx/3.5,0,bz/3.5)+.4*Noise.value(h.seed^0x42L,bx/9.0,0,bz/9.0);
                if(broken<-.15) continue;
                int height=h.lip-(t>h.rimWidth*.6?1:0);
                if(height>lipHeight) {lipHeight=height;warm=h.coral;}
            }
            lip=lipHeight;coral=warm;
            if(open) return;
            // Speleothems: stalactites under the roofs, most under a recess's flat roof, and a few stalagmites on its floor.
            long seed=reaching.get(0).seed;
            for(int i=1;i<n-1;i++) {
                if((flags[i]&HOLE)==0) continue;
                if((flags[i+1]&HOLE)==0) {
                    int y=minY+i;
                    double p=(flags[i]&RECESS)!=0?.3:.09;
                    if(SubBiomes.roll(seed,bx*31+y,bz,0xD41FL)<p) {
                        // Counted down through open water only, and a block of it left under the tip.
                        int run=1;while(i-run>=0&&(flags[i-run]&HOLE)!=0&&drip[i-run]==0) run++;
                        double u=SubBiomes.roll(seed,bx,bz*31+y,0xD42FL);
                        int length=Math.min(run-1,1+(u<.45?0:u<.75?1:u<.93?2:3));
                        if(length>=1) {
                            for(int k=0;k<length;k++) drip[i-k]=(byte)(dripCode(k,length)+1);
                            flags[i+1]|=FLOWSTONE;
                        }
                    }
                }
                if((flags[i-1]&HOLE)==0&&(flags[i]&RECESS)!=0&&drip[i]==0) {
                    int y=minY+i;
                    if(SubBiomes.roll(seed,bx*17+y,bz,0xD43FL)<.08) {
                        int length=1+(SubBiomes.roll(seed,bx,bz*17+y,0xD44FL)<.3?1:0);
                        boolean room=true;
                        for(int k=0;k<=length;k++) if(i+k>=n||(flags[i+k]&HOLE)==0||drip[i+k]!=0) room=false;
                        if(room) {
                            for(int k=0;k<length;k++) drip[i+k]=(byte)(Block.DRIP_UP_TIP.ordinal()-Block.DRIP_DOWN_TIP.ordinal()+dripCode(k,length)+1);
                            flags[i-1]|=FLOWSTONE;
                        }
                    }
                }
            }
        }
        /** The speleothem part at k blocks from its attached end, as an offset from DRIP_DOWN_TIP. */
        private static int dripCode(int k,int length) {
            int fromTip=length-1-k;
            if(fromTip==0) return 0;
            if(fromTip==1) return 1;
            return k==0?3:2;
        }
        public boolean hole(int y) {return y>=minY&&y<=maxY&&(flags[y-minY]&HOLE)!=0;}
        /** Rock the hole needs round it at y: every block within two faces of its water, and never the water itself. The
         *  radial margin alone is not a distance where a wall turns sharply (the side of a cave mouth moves several blocks in
         *  one), so the neighbouring columns' water is asked too. Resolved once per column, on first use. */
        public boolean shell(int y) {
            if(y<minY||y>maxY) return false;
            byte[] s=shellFlags;
            if(s==null) shellFlags=s=buildShell();
            return s[y-minY]!=0;
        }
        private static final int[][] AROUND={{1,0},{-1,0},{0,1},{0,-1},{2,0},{-2,0},{0,2},{0,-2},{1,1},{1,-1},{-1,1},{-1,-1}};
        private byte[] buildShell() {
            int n=flags.length;byte[] s=new byte[n];
            Column[] beside=new Column[AROUND.length];
            for(int k=0;k<AROUND.length;k++) beside[k]=owner.column(x+AROUND[k][0],z+AROUND[k][1]);
            for(int i=0;i<n;i++) {
                if((flags[i]&HOLE)!=0) continue;
                int y=minY+i;
                boolean near=(flags[i]&NEAR)!=0;
                for(int k=1;k<=SHELL&&!near;k++) if(hole(y-k)||hole(y+k)) near=true;
                for(int k=0;k<AROUND.length&&!near;k++) {
                    var c=beside[k];
                    if(c==null) continue;
                    if(c.hole(y)||Math.abs(AROUND[k][0])+Math.abs(AROUND[k][1])==1&&(c.hole(y-1)||c.hole(y+1))) near=true;
                }
                if(near) s[i]=1;
            }
            return s;
        }
        /** The carve, after the fill: water in the hole, rock round it wherever the fill left air, fluid or loose sediment
         *  over the water. {@code top} is the column's own ground, the first solid block under the sea. */
        public Block carve(int y,int top) {
            if(hole(y)) return Block.WATER;
            if(y<=top&&shell(y)) return Block.SEAL;
            return Block.KEEP;
        }
        /** The dressing, after the surface pass: speleothems in the water, bedded platform limestone in the wall, flowstone
         *  where speleothems hang or stand, carbonate sediment on floors and ledges, and the rim's lip on the bank. */
        public Block dress(int y,int top) {
            if(hole(y)) {
                int code=drip[y-minY];
                return code==0?Block.WATER:Block.values()[Block.DRIP_DOWN_TIP.ordinal()+code-1];
            }
            if(y>top) return y<=top+lip&&y<=maxY-2?(coral?Block.CORAL:Block.LIP):Block.KEEP;
            if(!shell(y)) return Block.KEEP;
            if((flags[y-minY]&FLOWSTONE)!=0) return Block.FLOW;
            if(hole(y+1)&&!hole(y-1)&&!hole(y-2)) return Block.FLOOR;
            if(hole(y-1)) return Block.WALL;
            // The bank's own sediment where it meets the lip: sand laid on the platform by the surface pass stays sand.
            if(y>top-3) return Block.KEEP;
            return Block.WALL;
        }
    }
}
