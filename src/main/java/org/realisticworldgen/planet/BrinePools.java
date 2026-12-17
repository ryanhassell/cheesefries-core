package org.realisticworldgen.planet;

import java.util.*;

/** R217. Brine pools: the lakes on the sea floor. NR1 and the "Jacuzzi of Despair" on the Gulf of Mexico's continental slope,
 *  L'Atalante, Urania and Discovery on the Mediterranean Ridge, Atlantis II in the Red Sea. Water dense with dissolved salt
 *  gathers in a hollow of the deep floor and stays there, under the sea, with a surface and a shore of its own: waves run
 *  across it when something disturbs it, and a fish that swims in dies of it.
 *
 *  THE CAUSE. A brine pool needs salt under the floor and a hollow in it, one clause each, from fields the model has:
 *  <ul>
 *  <li>SALT-BEARING GROUND. A salt giant is laid where a sea stood in the arid belt and evaporated faster than its inflow
 *      replaced it, and it lies under the continental margin that sea became: the Louann salt under the Gulf's slope, the
 *      Messinian evaporites under the Mediterranean, the Miocene salt under the Red Sea's flanks. The model keeps no past,
 *      so the margin's present climate and the evaporite on the land behind it stand in for the basin that laid it: a coarse
 *      ocean cell is salt-bearing by how far its air lies under the evaporite line (the moisture {@link #MOIST_DRY} the
 *      {@link Sediment#EVAPORITE} class and the salt flats read, fading out by {@link #MOIST_WET}, and above
 *      {@link SubBiomes#SALT_FROST}, where a basin would hold ice rather than a salt pan), and by how near it lies to
 *      evaporite ground ({@link #EVAPORITE_REACH} blocks). Only on the continental SLOPE and RISE: salt sits on the thinned
 *      crust of a margin, never on the young oceanic crust of a spreading ridge, its rift, a fracture zone or a trench
 *      (those provinces, and every divergent boundary cell, are refused outright, which keeps R216's vent fields on the
 *      ridges and these pools apart by construction), nor on a shallow bank or a plateau; and deep, at least
 *      {@link #DEEP_MIN} metres down, with every column a pool reaches deeper than a kelp forest grows (R215), so the cold
 *      upwelling coasts of an arid margin can carry both, apart.</li>
 *  <li>A DOME breaching toward the floor. Buried salt is lighter than the sediment over it and rises through it in domes and
 *      walls; where a dome's crest comes near the sea floor, sea water dissolves it and the brine seeps out. Domes come in
 *      provinces where the salt is thick: every connected run of salt-bearing cells is given domes in proportion to its
 *      salt-weighted area ({@link #DENSITY}), one at least once it is big enough to have any ({@link #MIN_PROVINCE}), on
 *      cells drawn by their salt and by a salt-thickness field, never on a lattice.</li>
 *  <li>A HOLLOW. Brine is denser than sea water and runs downhill until something holds it. Near each dome the siting reads
 *      the bathymetry for the most enclosed ground (the floor lowest against a ring round it, least tilted), and the
 *      dissolving salt beneath lets the floor there collapse into a bowl a few metres deep, as the depressions round the
 *      Gulf's brine pools did. The brine fills that bowl, on the real floor's tilt, to its lowest rim and no further: its
 *      surface is the spill level a priority flood of the ground finds, so the pool is lopsided on a slope and its shore
 *      follows the ground's own contours. A bowl that holds less than {@link #MIN_DEPTH} blocks or {@link #MIN_AREA} square
 *      metres of brine holds no pool: its brine ran away down the slope.</li>
 *  </ul>
 *
 *  THE FORM. The bowl's outline is lobed and elongated along the faults that ring a dome, and ragged at block scale; its
 *  walls steepen into a collapse scarp; some pools stand behind a low raised rim of the carbonate crust seeping brine builds.
 *  The brine's surface is flat at its spill level. Its shore, in patches over the sea floor's sediment: authigenic carbonate
 *  crust (calcite) where the brine's methane feeds the microbes that precipitate it (the white bacterial mats where its
 *  sulfide feeds them; a ring of seep mussels at the very edge, bathed in that methane; and in the saturated pools, where the
 *  salt source is thickest ({@link #SATURATED}), halite crust on the shore and salt on the floor, and no mussels.
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns. The generator cuts the bowl and lays
 *  the brine into the chunk after the fill ({@link Column#carve}) and dresses the shore after the surface pass
 *  ({@link Column#dress}); the biome source, the report and the census read the same answers. Built lazily
 *  ({@link PlanetModel#brinePools}) from finished columns. */
public final class BrinePools {
    /** Stored moisture at the evaporite line, and where aridity has faded out. */
    public static final double MOIST_DRY=.3,MOIST_WET=.45;
    /** Temperature range over the salt frost line in which a basin comes to lay salt. */
    static final double WARM_RANGE=.2;
    /** How far, in blocks, evaporite ground on land marks the margin beside it as salt-bearing (3 to 12 cells). */
    public static final double EVAPORITE_REACH=4000;
    /** Metres of sea over salt-bearing ground and the ground round a pool, at least. Every column a pool reaches lies deeper
     *  still than a kelp forest grows ({@link KelpForests#DEEP_GONE}), so the two never share water. */
    public static final double DEEP_MIN=34;
    /** Domes breaching toward the floor per square kilometre of salt-weighted ground. */
    static final double DENSITY=.6;
    /** Salt-weighted area, in square kilometres, above which a salt province has at least one dome. */
    static final double MIN_PROVINCE=.02;
    /** Bowl radius bounds, in blocks. */
    public static final double RADIUS_MIN=5,RADIUS_MAX=40;
    /** The least brine a pool holds: blocks deep at its deepest, and square metres of surface. */
    public static final int MIN_DEPTH=2,MIN_AREA=30;
    /** Blocks of shore dressed round the brine, and of it sealed to hold the brine in. */
    public static final int SHORE=3,SEAL=2;
    /** Least ground between two pools' bowls, in blocks. */
    static final double GAP=24;
    /** Salt at and over which a pool can be saturated, laying halite. */
    public static final double SATURATED=.6;
    /** The deepest a pool's floor may lie: above the terrain floor the density function keeps and clear of bedrock. */
    public static final int MIN_FLOOR_Y=-40;
    /** How far from its dome, in blocks, the brine can find its hollow. */
    static final double SEEP_REACH=36;
    private static final long SALT=0xB21E_9001L;
    private static final int BIN=32;
    private static final int NONE=127;

    /** One brine pool. {@code x, z} is the bowl's centre, {@code domeX, domeZ} the seep it collects from, {@code surface} the
     *  Y of the brine's top block, {@code deepest} the lowest ground under it (the model's, rounded). The window
     *  ({@code x0, z0, w, h}) holds every column the bowl, its rim or its shore reaches. */
    public static final class Pool {
        public final int id,province,face,surface,deepest,area,x0,z0,w,h,rimHeight;
        public final double x,z,domeX,domeZ,radius,sag,salt,concavity,slope,eccentricity,fractureX,fractureZ,wall;
        /** How much steeper the wall toward the dome is than the far one, the bench's place down the wall and its height. */
        final double asymmetry,bench,benchLevel,towardX,towardZ;
        public final boolean saturated;
        public final long seed;
        private final double[] lobeAmp,lobePhase;
        /** Per column of the window, row by row: blocks the bowl cuts below the ground (negative where the rim raises it),
         *  and the Chebyshev distance to the nearest brine column (0 in the brine, {@link #NONE} past the shore). */
        final byte[] cut,shore;
        Pool(int id,int province,int face,double x,double z,double domeX,double domeZ,double radius,double salt,double concavity,
             double slope,double fx,double fz,long seed,int x0,int z0,int w,int h) {
            this.id=id;this.province=province;this.face=face;this.x=x;this.z=z;this.domeX=domeX;this.domeZ=domeZ;this.radius=radius;
            this.salt=salt;this.concavity=concavity;this.slope=slope;this.fractureX=fx;this.fractureZ=fz;this.seed=seed;
            this.x0=x0;this.z0=z0;this.w=w;this.h=h;
            Random rng=new Random(seed);
            sag=Noise.clamp(3+radius*(.1+.2*rng.nextDouble()),3,11);
            eccentricity=.08+.3*rng.nextDouble();
            wall=.3+.3*rng.nextDouble();
            asymmetry=.1+.2*rng.nextDouble();
            bench=.3+.4*rng.nextDouble();
            benchLevel=.3+.4*rng.nextDouble();
            double tx=domeX-x,tz=domeZ-z,tl=Math.hypot(tx,tz);
            if(tl<1) {double a=rng.nextDouble()*2*Math.PI;tx=Math.cos(a);tz=Math.sin(a);} else {tx/=tl;tz/=tl;}
            towardX=tx;towardZ=tz;
            double u=rng.nextDouble();
            rimHeight=u<.45?0:u<.85?1:2;
            saturated=salt>=SATURATED&&rng.nextDouble()<.65;
            lobeAmp=new double[5];lobePhase=new double[5];
            for(int k=0;k<5;k++) {lobeAmp[k]=.16*(.35+.65*rng.nextDouble())/Math.pow(k+2,1.05);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
            cut=new byte[w*h];shore=new byte[w*h];
            surface=deepest=area=0;
        }
        private Pool(Pool p,int surface,int deepest,int area) {
            id=p.id;province=p.province;face=p.face;x=p.x;z=p.z;domeX=p.domeX;domeZ=p.domeZ;radius=p.radius;salt=p.salt;concavity=p.concavity;
            slope=p.slope;fractureX=p.fractureX;fractureZ=p.fractureZ;seed=p.seed;x0=p.x0;z0=p.z0;w=p.w;h=p.h;sag=p.sag;eccentricity=p.eccentricity;
            wall=p.wall;asymmetry=p.asymmetry;bench=p.bench;benchLevel=p.benchLevel;towardX=p.towardX;towardZ=p.towardZ;rimHeight=p.rimHeight;saturated=p.saturated;lobeAmp=p.lobeAmp;lobePhase=p.lobePhase;cut=p.cut;shore=p.shore;
            this.surface=surface;this.deepest=deepest;this.area=area;
        }
        /** The bowl's outline radius at a bearing: lobed, elongated along the fault, before its block-scale raggedness. */
        public double outline(double ux,double uz) {
            double along=ux*fractureX+uz*fractureZ;
            double r=1+eccentricity*(2*along*along-1);
            double theta=Math.atan2(uz,ux);
            for(int k=0;k<5;k++) r+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            return radius*r;
        }
        /** The bowl's reach: its widest outline, its ragged edge and its rim. */
        double reach() {return radius*(1+eccentricity+.35)*1.3+4;}
        /** How far the collapse lowers the ground at a block column, in blocks (fractional), less the rim it raises. */
        double sagAt(int bx,int bz) {
            double dx=bx+.5-x,dz=bz+.5-z,r=Math.hypot(dx,dz);
            double ux=r>1e-6?dx/r:1,uz=r>1e-6?dz/r:0;
            double edge=outline(ux,uz)+2.2*Noise.value(seed^0x51L,bx/8.0,0,bz/8.0)+1.0*Noise.value(seed^0x52L,bx/3.0,0,bz/3.0);
            double rho=r/Math.max(2,edge);
            double down=0;
            if(rho<1) {
                // Not a dish. The side the salt withdrew under, toward the dome, breaks away in a steep scarp and the far side
                // ramps down gently; part way down a slump leaves a bench, at a height and a place that wander round the bowl.
                double theta=Math.atan2(uz,ux);
                double toward=ux*towardX+uz*towardZ;
                double steep=Noise.clamp(wall+asymmetry*toward+.12*Noise.value(seed^0x55L,Math.cos(theta)*1.3,0,Math.sin(theta)*1.3),.12,.88);
                double t=Noise.clamp((rho-steep)/(1-steep),0,1);
                double at=Noise.clamp(bench+.15*Noise.value(seed^0x56L,Math.cos(theta)*1.1,5,Math.sin(theta)*1.1),.25,.75);
                double level=Noise.clamp(benchLevel+.2*Noise.value(seed^0x57L,Math.cos(theta)*1.7,9,Math.sin(theta)*1.7),.15,.8);
                double inner=1-Noise.smooth(Noise.clamp(t/at,0,1)),outer=1-Noise.smooth(Noise.clamp((t-at)/(1-at),0,1));
                down=sag*(t<at?level+(1-level)*inner:level*outer);
                // The floor of a collapse is broken ground, slumped blocks and hummocks.
                double floor=1-Noise.smooth(Noise.clamp((rho-steep*.9)/.3,0,1));
                down+=(1.3*Noise.value(seed^0x53L,bx/6.0,0,bz/6.0)+.5*Noise.value(seed^0x58L,bx/2.5,0,bz/2.5))*floor;
            }
            if(rimHeight>0&&rho>.9&&rho<1.35) {
                double bump=1-Math.abs(rho-1.1)/.25;
                double patch=Noise.value(seed^0x54L,bx/6.0,0,bz/6.0);
                if(bump>0&&patch>-.2) down-=rimHeight*Noise.smooth(Noise.clamp(bump*1.6,0,1));
            }
            return Math.max(-rimHeight,down);
        }
        /** Blocks the bowl lowers the ground at a column of its window (negative for the rim), or 0 outside it. */
        public int cut(int bx,int bz) {
            int i=bx-x0,k=bz-z0;
            return i<0||k<0||i>=w||k>=h?0:cut[k*w+i];
        }
        /** Chebyshev distance to the nearest brine column, 0 in the brine, or -1 past the shore. */
        public int shore(int bx,int bz) {
            int i=bx-x0,k=bz-z0;
            if(i<0||k<0||i>=w||k>=h) return -1;
            int d=shore[k*w+i];
            return d==NONE?-1:d;
        }
        /** Whether a column holds brine. */
        public boolean brine(int bx,int bz) {return shore(bx,bz)==0;}
        /** Metres of sea over the brine's surface. */
        public int waterOver(int sea) {return sea-surface;}
    }

    private final PlanetModel model;
    private final float[] salt;
    private final List<Pool> pools;
    private final Map<Long,int[]> bins;
    private final int saltCells,provinces,domes;
    private final double saltArea;
    private final String census;

    public static BrinePools of(PlanetModel model) {return model.brinePools();}

    BrinePools(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        // 1. Salt-bearing ground per coarse cell.
        salt=saltField(model);
        int count=0;double area=0;
        for(int i=0;i<grid.count;i++) if(salt[i]>0) {count++;area+=salt[i]*cellArea;}
        saltCells=count;saltArea=area;
        // 2. Salt provinces: connected runs of it.
        int[] province=new int[grid.count];Arrays.fill(province,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(salt[i]<=0||province[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;province[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&salt[to]>0&&province[to]<0) {province[to]=id;queue[tail++]=to;}
                }
            }
            int[] run=Arrays.copyOf(queue,tail);Arrays.sort(run);members.add(run);
        }
        // 3. Domes per province, and the hollow each one's brine finds.
        record Candidate(int province,int face,double domeX,double domeZ,double radius,long seed,double salt) {}
        var candidates=new ArrayList<Candidate>();int provincesWithDomes=0;
        for(int p=0;p<members.size();p++) {
            int[] run=members.get(p);
            double weighted=0,total=0;double[] cumulative=new double[run.length];
            for(int k=0;k<run.length;k++) {
                int c=run[k];weighted+=salt[c]*cellArea;
                double thick=RegionalTerrain.field(model.seed^SALT^0x7417L,config,grid.face(c),grid.u(c),grid.v(c),2600);
                total+=salt[c]*(.5+.25*(thick+1));cumulative[k]=total;
            }
            long provinceSeed=Noise.mix(model.seed^SALT^run[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*weighted;
            int n=(int)Math.floor(expected)+(Noise.unit(provinceSeed^1)<expected-Math.floor(expected)?1:0);
            if(n==0&&weighted>=MIN_PROVINCE) n=1;
            n=Math.min(n,run.length*3);
            if(n>0) provincesWithDomes++;
            for(int d=0;d<n;d++) {
                long domeSeed=Noise.mix(provinceSeed^(d+1)*0xC2B2AE3D27D4EB4FL);
                double pick=Noise.unit(domeSeed^2)*total;
                int k=0;while(k<run.length-1&&cumulative[k]<pick) k++;
                int cell=run[k],face=grid.face(cell);
                double[] at=grid.block(face,grid.x(cell)+Noise.unit(domeSeed^3)-.5,grid.z(cell)+Noise.unit(domeSeed^4)-.5);
                double radius=Noise.clamp(4.5*Math.exp(.75*Math.abs(gauss(domeSeed^5)))+1.5,RADIUS_MIN,RADIUS_MAX);
                candidates.add(new Candidate(p,face,at[0],at[1],radius,domeSeed,salt[cell]));
            }
        }
        domes=candidates.size();provinces=provincesWithDomes;
        // 4. Largest first, each validated against the columns round it and kept clear of the pools already placed.
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Pool>();
        int[] rejected=new int[7];// 0 shallow or not open sea, 1 off salt, 2 face edge, 3 holds too little brine, 4 crowded, 5 spills from the window, 6 too deep
        for(var c:candidates) {
            double radius=c.radius();Pool pool=null;int reason=-1;
            for(int attempt=0;attempt<3&&pool==null;attempt++,radius*=.75) {
                if(radius<RADIUS_MIN) break;
                var tried=site(c.province(),c.face(),c.domeX(),c.domeZ(),radius,c.seed(),placed);
                if(tried instanceof Pool built) pool=built;else reason=(Integer)tried;
            }
            if(pool==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(pool);
        }
        pools=List.copyOf(placed);
        var building=new HashMap<Long,List<Integer>>();
        for(var pool:pools)
            for(int bz=Math.floorDiv(pool.z0,BIN);bz<=Math.floorDiv(pool.z0+pool.h-1,BIN);bz++)
                for(int bx=Math.floorDiv(pool.x0,BIN);bx<=Math.floorDiv(pool.x0+pool.w-1,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(pool.id);
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d brine pools from %d salt domes in %d of %d salt provinces (%d salt-bearing cells, %.2f km2 salt-weighted); "
                        +"domes rejected: %d over shallow or enclosed water, %d off salt-bearing ground, %d at a face edge, %d whose hollow holds too little brine, "
                        +"%d crowding a pool, %d whose brine spills out of its hollow, %d too deep for the terrain floor",
                pools.size(),domes,provinces,members.size(),saltCells,saltArea,rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5],rejected[6]);
    }

    /** Salt-bearing ground per coarse cell, 0..1: how arid and warm the air over a deep continental slope or rise is, or how
     *  near it lies to evaporite ground, whichever is more. Zero on every other province, shallow water and land. */
    static float[] saltField(PlanetModel model) {
        var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        int reach=Math.clamp((int)Math.round(EVAPORITE_REACH/config.cellWidth()),3,12);
        int[] distance=new int[grid.count],queue=new int[grid.count];Arrays.fill(distance,Integer.MAX_VALUE);
        int head=0,tail=0,evaporite=Sediment.EVAPORITE.ordinal();
        for(int i=0;i<grid.count;i++) if(model.sediment(i)==evaporite&&model.height(i)>sea) {distance[i]=0;queue[tail++]=i;}
        while(head<tail) {
            int at=queue[head++];
            if(distance[at]>=reach) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(at,dx,dz);
                if(distance[to]>distance[at]+1) {distance[to]=distance[at]+1;queue[tail++]=to;}
            }
        }
        float[] field=new float[grid.count];
        for(int i=0;i<grid.count;i++) field[i]=(float)salt(model,i,distance[i],reach);
        return field;
    }
    /** One cell's salt, given its cell distance to evaporite ground and the reach that distance is read against. */
    static double salt(PlanetModel model,int cell,int evaporiteDistance,int reach) {
        int sea=model.config.seaLevel();
        if(model.height(cell)>sea-DEEP_MIN) return 0;
        var zone=model.oceanFloor.zone(cell);
        if(zone!=OceanFloor.Province.SLOPE&&zone!=OceanFloor.Province.RISE) return 0;
        if(!margin(model.oceanFloor.province(cell))) return 0;
        if(model.boundary(cell)==PlateSystem.Boundary.DIVERGENT.ordinal()) return 0;
        double arid=Noise.smooth(Noise.clamp((MOIST_WET-model.moisture(cell))/(MOIST_WET-MOIST_DRY),0,1))
                *Noise.smooth(Noise.clamp((model.temperature(cell)-SubBiomes.SALT_FROST)/WARM_RANGE,0,1));
        double near=evaporiteDistance<=reach?1-Noise.smooth(Noise.clamp((evaporiteDistance-1.0)/reach,0,1)):0;
        return Math.max(arid,near);
    }
    /** The provinces salt can lie under: a margin's slope and rise and what its rivers build on them, never a ridge, a rift, a
     *  fracture zone, a trench, a plateau or a bank. */
    public static boolean margin(OceanFloor.Province province) {
        return switch(province) {
            case SLOPE,RISE,ABYSSAL_PLAIN,SHELF,CANYON,FAN -> true;
            default -> false;
        };
    }

    /** A pool where the dome's neighbourhood holds one, or the reason (an Integer) it does not. */
    private Object site(int provinceId,int face,double domeX,double domeZ,double radius,long seed,List<Pool> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();
        // The hollow: of the ground within reach of the seep, the most enclosed, least tilted place.
        double bestScore=Double.NEGATIVE_INFINITY,bx=domeX,bz=domeZ,bestConcavity=0,bestSlope=0;
        double ring=radius+4;
        for(int k=0;k<19;k++) {
            double px,pz;
            if(k==0) {px=domeX;pz=domeZ;}
            else if(k<7) {double a=k*Math.PI/3+Noise.unit(seed^k)*.5;px=domeX+SEEP_REACH*.5*Math.cos(a);pz=domeZ+SEEP_REACH*.5*Math.sin(a);}
            else {double a=(k-7)*Math.PI/6+Noise.unit(seed^k)*.3;px=domeX+SEEP_REACH*Math.cos(a);pz=domeZ+SEEP_REACH*Math.sin(a);}
            var centre=model.column((int)Math.floor(px),(int)Math.floor(pz));
            if(!Double.isFinite(centre.water())) continue;
            double mean=0,gx=0,gz=0;
            for(int a=0;a<16;a++) {
                double an=a*Math.PI/8;
                double hh=model.column((int)Math.floor(px+ring*Math.cos(an)),(int)Math.floor(pz+ring*Math.sin(an))).height();
                mean+=hh;gx+=hh*Math.cos(an);gz+=hh*Math.sin(an);
            }
            mean/=16;
            double slope=Math.hypot(gx,gz)/8/ring,concavity=mean-centre.height();
            double score=concavity-.9*slope*ring-.02*Math.hypot(px-domeX,pz-domeZ);
            if(score>bestScore) {bestScore=score;bx=px;bz=pz;bestConcavity=concavity;bestSlope=slope;}
        }
        // Salt faults ring a dome, so the bowl is drawn out across the line to it; at the dome itself, along the region's grain.
        double fx=-(bz-domeZ),fz=bx-domeX,fl=Math.hypot(fx,fz);
        if(fl<4) {
            double angle=Math.PI*RegionalTerrain.field(model.seed^SALT^0xFA17L,model.config,face,grid.facePoint(bx,bz).u(),grid.facePoint(bx,bz).v(),1200);
            fx=Math.cos(angle);fz=Math.sin(angle);
        } else {fx/=fl;fz/=fl;}
        int centreCell=grid.cellAt(bx,bz);
        if(salt[centreCell]<=0) return 1;
        var sizing=new Pool(-1,provinceId,face,bx,bz,domeX,domeZ,radius,salt[centreCell],bestConcavity,bestSlope,fx,fz,seed,0,0,1,1);
        int half=(int)Math.ceil(sizing.reach())+SHORE+2;
        int x0=(int)Math.floor(bx)-half,z0=(int)Math.floor(bz)-half,w=2*half+1,h=w;
        // Face edges and the planet's bounds: the whole window on one face, clear of the edge.
        var fp=grid.facePoint(bx,bz);
        double gx=(fp.u()+1)*grid.n*.5-.5,gz=(fp.v()+1)*grid.n*.5-.5,margin=half/model.config.cellWidth()+2;
        if(fp.face()!=face||gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 2;
        for(int[] corner:new int[][]{{x0,z0},{x0+w-1,z0},{x0,z0+h-1},{x0+w-1,z0+h-1}})
            if(grid.facePoint(corner[0],corner[1]).face()!=face) return 2;
        // Crowding, on the windows' footprints.
        for(var o:placed) if(Math.hypot(o.x-bx,o.z-bz)<o.reach()+sizing.reach()+GAP) return 4;
        // Open, deep sea round the bowl.
        for(int a=0;a<24;a++) {
            double an=a*Math.PI/12;
            var s=model.column((int)Math.floor(bx+half*Math.cos(an)),(int)Math.floor(bz+half*Math.sin(an)));
            if(!Double.isFinite(s.water())||s.water()>sea+.01||sea-s.height()<DEEP_MIN||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) return 0;
            int cell=grid.cellAt(bx+half*Math.cos(an),bz+half*Math.sin(an));
            if(!margin(model.oceanFloor.province(cell))||model.boundary(cell)==PlateSystem.Boundary.DIVERGENT.ordinal()) return 1;
        }
        var pool=new Pool(placed.size(),provinceId,face,bx,bz,domeX,domeZ,radius,salt[centreCell],bestConcavity,bestSlope,fx,fz,seed,x0,z0,w,h);
        // The ground the brine meets: the model's floor, lowered by the collapse and raised by the rim.
        int[] ground=new int[w*h];
        for(int k=0;k<h;k++) for(int i=0;i<w;i++) {
            var s=model.column(x0+i,z0+k);
            if(!Double.isFinite(s.water())||sea-s.height()<=KelpForests.DEEP_GONE) return 0;
            int c=(int)Math.round(pool.sagAt(x0+i,z0+k));
            pool.cut[k*w+i]=(byte)Math.clamp(c,-8,40);
            ground[k*w+i]=(int)Math.floor(s.height())-c;
        }
        // The deepest ground near the centre is where the brine collects; its spill level is the lowest rim it would cross to
        // leave the window.
        int start=-1;
        int reachIn=(int)Math.ceil(radius*.7);
        for(int k=half-reachIn;k<=half+reachIn;k++) for(int i=half-reachIn;i<=half+reachIn;i++)
            if(start<0||ground[k*w+i]<ground[start]) start=k*w+i;
        int[] level=flood(ground,w,h);
        int surface=level[start];
        int depth=surface-ground[start];
        if(depth<MIN_DEPTH) return 3;
        // The brine: the ground under the spill level connected to the deepest point.
        boolean[] brine=new boolean[w*h];
        int[] stack=new int[w*h];int top=0,area=0,deepest=ground[start];
        stack[top++]=start;brine[start]=true;
        boolean spills=false;
        while(top>0) {
            int at=stack[--top];area++;deepest=Math.min(deepest,ground[at]);
            int ai=at%w,ak=at/w;
            if(ai<=SHORE||ak<=SHORE||ai>=w-1-SHORE||ak>=h-1-SHORE) spills=true;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int ni=ai+d[0],nk=ak+d[1];
                if(ni<0||nk<0||ni>=w||nk>=h) continue;
                int j=nk*w+ni;
                if(!brine[j]&&ground[j]<surface) {brine[j]=true;stack[top++]=j;}
            }
        }
        if(spills) return 5;
        if(area<MIN_AREA) return 3;
        if(deepest<MIN_FLOOR_Y) return 6;
        // The shore: Chebyshev distance to the brine, out to SHORE.
        Arrays.fill(pool.shore,(byte)NONE);
        int[] queue=new int[w*h];int head=0,tail=0;
        for(int j=0;j<w*h;j++) if(brine[j]) {pool.shore[j]=0;queue[tail++]=j;}
        while(head<tail) {
            int at=queue[head++];int d=pool.shore[at];
            if(d>=SHORE) continue;
            int ai=at%w,ak=at/w;
            for(int dk=-1;dk<=1;dk++) for(int di=-1;di<=1;di++) {
                int ni=ai+di,nk=ak+dk;
                if(ni<0||nk<0||ni>=w||nk>=h) continue;
                int j=nk*w+ni;
                if(pool.shore[j]>d+1) {pool.shore[j]=(byte)(d+1);queue[tail++]=j;}
            }
        }
        return new Pool(pool,surface,deepest,area);
    }
    /** Priority flood of a grid of ground from its border: each column's spill level, the lowest level water standing on it
     *  would have to rise to before it could leave the grid. */
    static int[] flood(int[] ground,int w,int h) {
        int[] level=new int[w*h];boolean[] done=new boolean[w*h];
        var queue=new PriorityQueue<long[]>(Comparator.comparingLong((long[] a)->a[0]).thenComparingLong(a->a[1]));
        for(int k=0;k<h;k++) for(int i=0;i<w;i++) if(i==0||k==0||i==w-1||k==h-1) {
            int j=k*w+i;level[j]=ground[j];done[j]=true;queue.add(new long[]{ground[j],j});
        }
        while(!queue.isEmpty()) {
            var a=queue.poll();int j=(int)a[1],i=j%w,k=j/w;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int ni=i+d[0],nk=k+d[1];
                if(ni<0||nk<0||ni>=w||nk>=h) continue;
                int n=nk*w+ni;
                if(done[n]) continue;
                done[n]=true;level[n]=Math.max(ground[n],(int)a[0]);queue.add(new long[]{level[n],n});
            }
        }
        return level;
    }
    private static double gauss(long seed) {
        double u1=1-Noise.unit(seed^0xA1L),u2=Noise.unit(seed^0xA2L);
        return Math.sqrt(-2*Math.log(u1))*Math.cos(2*Math.PI*u2);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Pool> pools() {return pools;}
    public String census() {return census;}
    public int saltCells() {return saltCells;}
    public double saltArea() {return saltArea;}
    public int domes() {return domes;}
    /** Salt-bearing ground at a coarse cell, 0..1. */
    public double salt(int cell) {return salt[cell];}

    /** Whether any pool's window reaches a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(pools.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** The pool whose window holds a block column, resolved for that column, or null. Windows never overlap (the siting keeps
     *  them {@link #GAP} apart), so one pool answers. */
    public Column column(int blockX,int blockZ) {
        if(pools.isEmpty()) return null;
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids==null) return null;
        for(int id:ids) {
            var p=pools.get(id);
            if(blockX<p.x0||blockZ<p.z0||blockX>=p.x0+p.w||blockZ>=p.z0+p.h) continue;
            int cut=p.cut(blockX,blockZ),shore=p.shore(blockX,blockZ);
            if(cut==0&&shore<0) return null;
            return new Column(p,blockX,blockZ,cut,shore);
        }
        return null;
    }

    /** The biome claim at a block (a quart's centre): a brine column, from a little under its floor to a little over the
     *  brine's surface. */
    public boolean claims(int blockX,int y,int blockZ) {
        var c=column(blockX,blockZ);
        if(c==null||!c.brine) return false;
        int ground=(int)Math.floor(model.column(blockX,blockZ).height())-c.cut;
        return y>=ground-3&&y<=c.pool.surface+2;
    }
    /** The pool whose brine holds a body at block column (x, z) and height y, or null: the brine block's own test, for what
     *  has no chunk to read. */
    public Pool bathing(int blockX,double y,int blockZ) {
        var c=column(blockX,blockZ);
        if(c==null||!c.brine) return null;
        int ground=(int)Math.floor(model.column(blockX,blockZ).height())-c.cut;
        return y>ground&&y<c.pool.surface+1?c.pool:null;
    }

    /** What the carve and the dressing put at one block. */
    public enum Block {KEEP,BRINE,WATER,SEAL,CRUST,HALITE,MUSSEL_BED,MUSSELS}

    /** How a pool treats one block column. */
    public static final class Column {
        public final Pool pool;
        public final int x,z,cut,shore;
        public final boolean brine;
        Column(Pool pool,int x,int z,int cut,int shore) {
            this.pool=pool;this.x=x;this.z=z;this.cut=cut;this.shore=shore;brine=shore==0;
        }
        /** The ground under the column once the bowl is cut, given its ground {@code top} before: lowered by the collapse,
         *  raised by the rim, and on the first {@link #SEAL} blocks of shore never below the brine's surface, so the brine is
         *  held however the fill left the ground there. */
        public int ground(int top) {
            int g=top-cut;
            if(shore>=1&&shore<=SEAL&&g<pool.surface) g=pool.surface;
            return g;
        }
        /** The lowest and highest Y the carve can touch, given the column's ground before it. */
        public int low(int top) {
            int g=ground(top);
            if(brine) return Math.min(top+1,g-SEAL);
            if(shore>=1&&shore<=SEAL) return Math.min(top+1,pool.deepest-SEAL);
            return Math.min(top,g)+1;
        }
        public int high(int top) {return Math.max(Math.max(top,ground(top)),brine?pool.surface:top);}
        /** The carve, after the fill, where {@code top} is the column's own ground: rock up to the new ground where the fill
         *  left it lower, water over it where the collapse lowered it, brine over it to the pool's surface. Under the brine and
         *  in the first blocks of shore the ground is sealed too ({@link Block#SEAL} under the column's own ground, which the
         *  generator lays only where the fill left air, fluid or a replaceable block): two blocks under the brine's floor, and
         *  the shore from two under the pool's deepest floor up, so no noise cave or aquifer opened beside or under the bowl
         *  can drain the brine. */
        public Block carve(int y,int top) {
            int g=ground(top);
            if(y<=g) {
                if(y>top) return Block.SEAL;
                if(brine&&y>=g-SEAL||shore>=1&&shore<=SEAL&&y>=pool.deepest-SEAL) return Block.SEAL;
                return Block.KEEP;
            }
            if(brine&&y<=pool.surface) return Block.BRINE;
            return y<=top?Block.WATER:Block.KEEP;
        }
        /** The dressing, after the surface pass, where {@code top} is the ground it left. In a saturated pool, halite on the
         *  floor, thickening toward the deepest brine. On the shore, in patches over the sea floor's own sediment: the carbonate
         *  crust the brine's methane lets microbes precipitate; in a saturated pool halite crust in their place on the first
         *  blocks of shore. And round a pool that is not saturated, between the crust's patches, the SEEP MUSSEL BED
         *  ({@link #bedWidth}): a band of mussels packed shell to shell, of a width that wanders along the shore and is widest
         *  toward the seep, with live mussels heaped on it in clumps and a fringe of them thinning out past it. A saturated
         *  brine is too salty for the mussels, and its shore has none. */
        public Block dress(int y,int top) {
            long seed=pool.seed;
            if(brine) {
                if(y!=top||!pool.saturated) return Block.KEEP;
                double deep=Noise.clamp((pool.surface-top)/(double)Math.max(1,pool.surface-pool.deepest),0,1);
                double patch=Noise.value(seed^0x61L,x/4.0,0,z/4.0)+.4*Noise.value(seed^0x62L,x/1.7,0,z/1.7);
                return patch>.55-.9*deep?Block.HALITE:Block.KEEP;
            }
            if(shore<1||shore>SHORE) return Block.KEEP;
            if(y==top) {
                double patch=Noise.value(seed^0x63L,x/3.5,0,z/3.5)+.45*Noise.value(seed^0x64L,x/1.6,0,z/1.6);
                boolean patched=patch>=-.55+.35*shore;
                double kind=Noise.value(seed^0x67L,x/6.5,0,z/6.5)+.35*Noise.value(seed^0x68L,x/2.4,0,z/2.4);
                if(pool.saturated) {
                    if(!patched) return Block.KEEP;
                    if(shore<=2&&kind>-.25) return Block.HALITE;
                    return kind>.05?Block.CRUST:Block.KEEP;
                }
                // The crust keeps its patches exactly where they were; the bed takes the band between them, and past the
                // band the seep's own sediment is left bare.
                if(patched&&kind>.05) return Block.CRUST;
                return top<=pool.surface+2&&shore<=bedWidth()?Block.MUSSEL_BED:Block.KEEP;
            }
            if(y==top+1&&!pool.saturated&&top<=pool.surface+2) {
                double width=bedWidth();
                double clump=Noise.value(seed^0x65L,x/5.0,0,z/5.0)+.5*Noise.value(seed^0x66L,x/2.2,0,z/2.2);
                // Live mussels heaped on the bed in clumps, and a fringe of them past its edge that thins to nothing.
                if(shore<=width) return clump>.25&&dress(top,top)==Block.MUSSEL_BED?Block.MUSSELS:Block.KEEP;
                return clump>-.3+.9*(shore-width)?Block.MUSSELS:Block.KEEP;
            }
            return Block.KEEP;
        }
        /** THE MUSSEL BED'S WIDTH at this column, in blocks of shore (0 to {@link #SHORE}): the band a pool's mussels live in.
         *  Bathymodiolus lives on the methane the brine carries, so the bed is widest where the most of it seeps -- toward the
         *  salt dome, on the steep side the brine comes up under -- and thins to nothing on the far ramp; along the shore it
         *  wanders at the scale of a few metres, broad here and gone there, so it is never a ring. */
        public double bedWidth() {
            double dx=x+.5-pool.x,dz=z+.5-pool.z,r=Math.hypot(dx,dz);
            double toward=r<1e-6?0:(dx*pool.towardX+dz*pool.towardZ)/r;
            double along=Noise.value(pool.seed^0x69L,x/6.0,0,z/6.0)+.4*Noise.value(pool.seed^0x6AL,x/2.6,0,z/2.6);
            return (SHORE+1.2)*Noise.clamp(.36+.62*along+.36*toward,0,1)-.6;
        }
    }
}
