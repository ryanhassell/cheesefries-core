package org.realisticworldgen.planet;

/** PLAN-subsurface L3: THE WATER TABLE, AS A HEAD SURFACE.
 *
 *  {@link Geology} has always carried a {@code groundwater} and a {@code springs} field. Neither is a water table: one is
 *  permeability times routed flow times a hollow, the other a permeability contrast, and neither is a HEIGHT that anything can
 *  be compared with the ground, a river or the sea. This is the height: for every land cell, the elevation in blocks (y, the sea
 *  being 63) at which the ground is saturated, solved as steady groundwater flow.
 *
 *  <h3>The physics, as much as is needed to put the table in the right place</h3>
 *  Dupuit flow in an unconfined aquifer, linearised (constant active thickness {@link #ACTIVE}), on the coarse grid:
 *  <pre>   sum over the four neighbours j of  a_ij (h_j - h_i)  +  R_i  -  C_i max(0, h_i - d_i)  =  0</pre>
 *  <ul>
 *  <li><b>a_ij</b> = T_ij / cellWidth^2, where T_ij is the harmonic mean of the two cells' transmissivities T = K x {@link #ACTIVE}.
 *      K is {@link SolubleBeds#conductivity}: the mean over the top 80 blocks of the conductivity of the rock unit at each block,
 *      read from the same {@code Lithology.Profile} that paints the rock (limestone 3 to 60 m a day, sandstone 1, granite .02,
 *      shale .0005). Rock is therefore the cause of how deep the table lies, and the province's own {@code permeability} is used
 *      only for what share of the water that reaches the ground goes in.</li>
 *  <li><b>R_i</b>, recharge. Rain is the model's moisture, P = {@link #RAIN} x moisture^2 millimetres a year (calibrated so that the
 *      "dry" bar the rest of the model uses, .30, is 270 mm and its "wetland" bar, .72, 1,550 mm). Evaporation is the Budyko curve
 *      (Choudhury, n=2) with potential evaporation from the model's temperature; what is left over is split between runoff and
 *      recharge by the province's permeability (15 percent of the surplus on the tightest rock, 75 on carbonate), and frozen
 *      ground shuts it off.</li>
 *  <li><b>The drains</b> are streams the coarse grid cannot see. A cell is drained by streams spaced {@link #SPACING} (rain) apart,
 *      their beds {@code .25 x relief} under the cell's ground (1 to 40 blocks); the conductance 8T/spacing^2 is the one that
 *      gives the textbook mound R spacing^2 / 8T between parallel drains. Without them every interfluve in humid hills sat
 *      a hundred metres over the nearest coarse river.</li>
 *  <li><b>Fixed heads</b>: the open sea (63), every cell a river runs through (the river's own water level, {@code
 *      RiverNetwork.nodeGrade}) and every cell a lake stands over (the lake's level). Rivers are fixed heads whatever they do, so
 *      a river above the table LOSES water to it where the neighbours are lower, and gains where they are higher: the exchange
 *      is a result ({@link #exchange}), and its sign is the river's. (Tried the other way, a river as a CEILING that only drains
 *      the table and stands disconnected over it where the table is lower: 83 percent of SMALL 847's river cells came out
 *      disconnected, median 24 blocks over the table, because the unresolved streams below sit deeper than the coarse river
 *      grade; rejected, since a humid country's rivers are not perched. Fixed heads make the table follow the rivers, which the
 *      brief asks for, and the cost is the exchange magnitude noted at {@link #exchange}.)</li>
 *  <li><b>The ground is a ceiling</b>: the head never stands above the ground. Where the solution wants to, it is held at the ground
 *      and the water it could not store comes out: {@link #seepage}, a spring where the ground is steep and a swamp where it is
 *      flat (the caller's choice; both are {@link #SEEP}). The ceiling is the coarse ground, raised to the water's own level
 *      under a river or lake whose surface stands above it (24 percent of MEDIUM 847's river cells: the river grade and the coarse
 *      height are different scales), which is the only way the head can exceed {@link #ground}.</li>
 *  </ul>
 *  Solved by successive over-relaxation in index order from the ceiling downward, which is deterministic and needs no threads.
 *
 *  <h3>Perched tables</h3>
 *  Where {@link SolubleBeds} finds a confining bed (shale) under permeable rock and the REGIONAL table lies below its top, the bed
 *  holds a perched mound on it: a parabola of height (spacing/2) sqrt(R/K) (Hooghoudt) over the bed, capped by the cover's
 *  thickness. It is a property of the cell's column at its centre; the regional table is not changed by it.
 *
 *  Held on the planet ({@link PlanetModel#derive}), a pure function of it, deterministic. */
public final class WaterTable {
    /** Active thickness of the flow zone, blocks: the depth over which lateral flow is carried. */
    public static final double ACTIVE=80;
    /** Rain, mm a year, is {@code RAIN x moisture^2}. */
    public static final double RAIN=3000;
    /** Cell flags. */
    public static final int OCEAN=1,RIVER=2,LAKE=4,SEEP=8,PERCHED=16,DRAINED=32;
    /** Over-relaxation factor, convergence bar (blocks) and sweep limit. */
    static final double OMEGA=1.5,TOLERANCE=.0002;
    static final int MAX_SWEEPS=4000;
    /** Seepage (mm a year over the cell) from which a SEEP cell is a spring and not just damp ground. */
    public static final double SPRING_FLOW=40;
    /** Local relief (the model's 3x3 range, blocks) from which a seep is a spring and under which it is a swamp. */
    public static final double SPRING_RELIEF=15;
    private static final double MM_PER_YEAR=365000;

    /** Drain spacing in blocks from moisture: 200 where it rains most, 1,200 where it does not. */
    static double spacing(double moisture) {double d=1-Noise.clamp(moisture,0,1);return 200+1000*d*d;}
    /** Rain, mm a year. */
    static double rain(double moisture) {double m=Noise.clamp(moisture,0,1);return RAIN*m*m;}
    /** Potential evaporation, mm a year, from the model's temperature (-1 to 1). */
    static double potentialEvaporation(double temperature) {return 200+1100*Noise.clamp((temperature+1)*.5,.1,1);}
    /** Recharge, mm a year, from rain, temperature and the province's permeability. */
    static double recharge(double moisture,double temperature,double permeability) {
        double p=rain(moisture),pet=potentialEvaporation(temperature);
        double evaporated=p<=0?0:p*pet/Math.sqrt(p*p+pet*pet);
        double surplus=p-evaporated;
        double frozen=Noise.smooth(Noise.clamp((temperature+.6)/.35,0,1));
        return Math.min(.6*p,surplus*(.15+.7*permeability))*frozen;
    }

    /** How much of a cell's ground is drained by streams too small for the grid, 0 to 1: all of it where the rock is tight (K at or
     *  under {@link #TIGHT}, m a day), none where it is so open that rain goes down and stays down (K at or over {@link #OPEN}:
     *  limestone, karst, gravel, breccia: a karst plateau has dry valleys and sinks, not streams), the log of K between. */
    static double streams(double k) {
        return Noise.clamp((Math.log10(OPEN)-Math.log10(Math.max(k,1e-9)))/(Math.log10(OPEN)-Math.log10(TIGHT)),0,1);
    }
    static final double TIGHT=.3,OPEN=3;

    /** For every land cell, the level of the first river, lake or sea cell down its drainage path (infinite where there is none). */
    private double[] baseLevels() {
        int n=grid.count;double[] base=new double[n];boolean[] known=new boolean[n];int[] path=new int[n];
        for(int i=0;i<n;i++) if((flags[i]&(OCEAN|RIVER|LAKE))!=0) {base[i]=head[i];known[i]=true;}
        for(int i=0;i<n;i++) {
            if(known[i]) continue;
            int len=0,at=i;
            while(at>=0&&!known[at]&&len<n) {path[len++]=at;at=model.drainage.downstream(at);}
            double level=at>=0&&known[at]?base[at]:Double.POSITIVE_INFINITY;
            for(int p=len-1;p>=0;p--) {base[path[p]]=level;known[path[p]]=true;}
        }
        return base;
    }

    public static WaterTable of(PlanetModel model) {
        return model.deriveOnce(WaterTable.class,()->new WaterTable(model));
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final SolubleBeds beds;
    private final float[] head,ground,recharge,seepage,exchange,perchedHead;
    private final short[] perchedBase;
    private final byte[] flags;
    /** What the solve did: sweeps, the largest change in the last sweep, the sums of the water that came in and went out, in
     *  cubic blocks a day, and build time. */
    public final int sweeps;
    public final double lastChange,rechargeTotal,toSea,toRivers,toLakes,toSeepage,toDrains;
    /** River cells, and how many of them lose water to the ground (negative {@link #exchange}). */
    public final int riverCells,losingRivers;
    public final long buildNanos,solveNanos;

    /** A table solved with another relaxation factor, not held: for tests and probes of the solver itself. */
    static WaterTable solved(PlanetModel model,double omega) {return new WaterTable(model,omega);}
    private WaterTable(PlanetModel model) {this(model,OMEGA);}
    private WaterTable(PlanetModel model,double omega) {
        long t0=System.nanoTime();
        this.model=model;grid=model.grid;beds=SolubleBeds.of(model);
        int n=grid.count,sea=model.config.seaLevel();double w=model.config.cellWidth(),w2=w*w;
        head=new float[n];ground=new float[n];recharge=new float[n];seepage=new float[n];exchange=new float[n];
        perchedHead=new float[n];perchedBase=new short[n];flags=new byte[n];
        java.util.Arrays.fill(perchedHead,Float.NaN);java.util.Arrays.fill(perchedBase,Short.MIN_VALUE);
        double[] k=new double[n],drain=new double[n],drainLevel=new double[n],rate=new double[n];
        for(int i=0;i<n;i++) {
            ground[i]=model.height(i);
            if(!beds.land(i)) {flags[i]|=OCEAN;head[i]=sea;continue;}
            k[i]=beds.conductivity(i);
            double permeability=model.geology.basement(i).permeability;
            double mm=recharge(model.moisture(i),model.temperature(i),permeability);
            recharge[i]=(float)mm;rate[i]=mm/MM_PER_YEAR;
            boolean river=model.rivers.contains(i);
            boolean lake=model.lakes.lake(i)>=0&&model.height(i)<model.rivers.nodeGrade(i);
            if(river||lake) {
                float level=model.rivers.nodeGrade(i);
                flags[i]|=(byte)((river?RIVER:0)|(lake?LAKE:0));
                head[i]=level;ground[i]=Math.max(ground[i],level);
                continue;
            }
            double relief=model.relief(i);
            double depth=Noise.clamp(.25*relief,1,40);
            drainLevel[i]=Math.max(ground[i]-depth,Math.min(ground[i],sea));
            double transmissivity=k[i]*ACTIVE,spacing=spacing(model.moisture(i));
            drain[i]=streams(k[i])*8*transmissivity/(spacing*spacing);
        }
        // An unresolved stream runs into the coarse river, lake or sea its cell drains to, so its bed cannot lie below that water.
        double[] base=baseLevels();
        for(int i=0;i<n;i++) if(drain[i]>0) drainLevel[i]=Math.max(drainLevel[i],Math.min(base[i],ground[i]));
        // Neighbour table: four neighbours of every land cell and the conductance to each, in 1/day.
        int[] nb=new int[4*n];float[] a=new float[4*n];
        int[][] steps={{1,0},{-1,0},{0,1},{0,-1}};
        for(int i=0;i<n;i++) {
            if((flags[i]&OCEAN)!=0) continue;
            double ti=k[i]*ACTIVE;
            for(int s=0;s<4;s++) {
                int j=grid.neighbor(i,steps[s][0],steps[s][1]);nb[4*i+s]=j;
                double tj=(flags[j]&OCEAN)!=0?ti:k[j]*ACTIVE;
                double t=ti+tj<=0?0:2*ti*tj/(ti+tj);
                a[4*i+s]=(float)(t/w2);
            }
        }
        // The head starts at the ceiling, which the relaxation can only lower.
        long s0=System.nanoTime();
        int sweep=0;double change=0;
        // Over-relaxation converges fast where the cells are small (MEDIUM: 118 sweeps at 1.88) and not at all where they are big (LARGE, 341-block
        // cells: 1.88 oscillated for 4,000 sweeps, last change 58 blocks), because the drains and the ceiling make each cell's own equation
        // piecewise. 1.5 converged on both; if a planet still does not, the relaxation is restarted from the ceiling as plain Gauss-Seidel, which
        // cannot oscillate on a monotone problem.
        for(int attempt=0;attempt<2;attempt++) {
            double w0=attempt==0?omega:1.0;
            for(int i=0;i<n;i++) if((flags[i]&(OCEAN|RIVER|LAKE))==0) head[i]=ground[i];
            sweep=0;
            for(;sweep<MAX_SWEEPS;sweep++) {
                change=0;
                for(int i=0;i<n;i++) {
                    if((flags[i]&(OCEAN|RIVER|LAKE))!=0) continue;
                    double sum=0,weighted=0;
                    for(int s=0;s<4;s++) {double c=a[4*i+s];sum+=c;weighted+=c*head[nb[4*i+s]];}
                    double target;
                    if(sum<=0) target=ground[i];
                    else {
                        double dry=(weighted+rate[i])/sum;
                        target=dry<=drainLevel[i]?dry:(weighted+rate[i]+drain[i]*drainLevel[i])/(sum+drain[i]);
                    }
                    double next=head[i]+w0*(target-head[i]);
                    if(next>ground[i]) next=ground[i];
                    change=Math.max(change,Math.abs(next-head[i]));
                    head[i]=(float)next;
                }
                if(change<TOLERANCE) {sweep++;break;}
                // A nearly isolated, dry pocket can still drain slowly after
                // 1,000 sweeps. Accelerate just this tail on fine grids.
                // A divergent run still falls back to Gauss-Seidel.
                if(sweep==1000&&w<=64&&w0==OMEGA&&change<.1) w0=1.8;
                // Stop a divergent run early if the largest change still exceeds one block.
                if(sweep==1000&&change>1) break;
            }
            if(change<TOLERANCE||w0==1.0) break;
        }
        sweeps=sweep;lastChange=change;solveNanos=System.nanoTime()-s0;
        // What comes out, in cubic blocks a day: the cell's own recharge plus what flows in from the neighbours, less what the
        // drains take; at a fixed head all of it leaves; at a ceiling the rest is seepage.
        double rTot=0,sea0=0,riv=0,lak=0,see=0,dr=0;int losing=0,rivers=0;
        for(int i=0;i<n;i++) {
            if((flags[i]&OCEAN)!=0) continue;
            double inflow=0;boolean fixedHere=(flags[i]&(RIVER|LAKE))!=0;
            for(int s=0;s<4;s++) {
                int j=nb[4*i+s];
                // Two fixed heads side by side exchange nothing the model represents: the aquifer between them is not a cell.
                if(fixedHere&&(flags[j]&(OCEAN|RIVER|LAKE))!=0) continue;
                inflow+=a[4*i+s]*(head[j]-head[i]);
                if((flags[j]&OCEAN)!=0) sea0+=a[4*i+s]*(head[i]-head[j])*w2;
            }
            rTot+=rate[i]*w2;
            if((flags[i]&(RIVER|LAKE))!=0) {
                double net=inflow+rate[i];
                exchange[i]=(float)(net*MM_PER_YEAR);
                if((flags[i]&RIVER)!=0) {riv+=net*w2;rivers++;if(net<0) losing++;} else lak+=net*w2;
                continue;
            }
            double out=drain[i]*Math.max(0,head[i]-drainLevel[i]);
            if(out>0) flags[i]|=DRAINED;
            dr+=out*w2;
            double residual=inflow+rate[i]-out;
            if(head[i]>=ground[i]-1e-4&&residual>1e-12) {
                flags[i]|=SEEP;seepage[i]=(float)(residual*MM_PER_YEAR);see+=residual*w2;
            }
        }
        rechargeTotal=rTot;toSea=sea0;toRivers=riv;toLakes=lak;toSeepage=see;toDrains=dr;losingRivers=losing;riverCells=rivers;
        perch(k,rate);
        buildNanos=System.nanoTime()-t0;
    }

    /** Perched mounds over confining beds that stand above the regional table. */
    private void perch(double[] k,double[] rate) {
        for(int i=0;i<grid.count;i++) {
            int top=beds.confiningTop(i);
            if(top==Integer.MIN_VALUE||(flags[i]&(OCEAN|RIVER|LAKE))!=0) continue;
            double cover=SolubleBeds.top(model,i)-top;
            if(cover<SolubleBeds.MIN_COVER||top<=head[i]+3) continue;
            double over=Math.max(1e-6,SolubleBeds.conductivity(beds.overlyingUnit(i)));
            double mound=.5*spacing(model.moisture(i))*Math.sqrt(rate[i]*1.0/over);
            double headAt=top+Math.min(cover,mound);
            if(headAt<=head[i]) continue;
            perchedBase[i]=(short)top;perchedHead[i]=(float)Math.min(headAt,ground[i]);flags[i]|=PERCHED;
        }
    }

    public PlanetModel model() {return model;}
    public SolubleBeds beds() {return beds;}
    /** The table at a cell, y in blocks: the sea's level on the open sea. Never above {@link #ground}. */
    public double head(int cell) {return head[cell];}
    /** The ceiling the table is held under: the coarse ground, or the water's own level under a river or lake above it. */
    public double ground(int cell) {return ground[cell];}
    /** Blocks from the ceiling down to the table; zero at a river, lake or seep. */
    public double depth(int cell) {return ground[cell]-head[cell];}
    public int flags(int cell) {return flags[cell];}
    public boolean is(int cell,int flag) {return (flags[cell]&flag)!=0;}
    /** Recharge, mm a year. */
    public double recharge(int cell) {return recharge[cell];}
    /** Water the ground could not hold and gave back, mm a year over the cell. */
    public double seepage(int cell) {return seepage[cell];}
    /** A seep that is a SPRING: strong enough ({@link #SPRING_FLOW}) and on ground steep enough ({@link #SPRING_RELIEF}) for the water to
     *  come out at a point and run away. */
    public boolean spring(int cell) {return seepage[cell]>=SPRING_FLOW&&model.relief(cell)>=SPRING_RELIEF;}
    /** A seep that is a SWAMP: the table held at the surface over flat ground. */
    public boolean swamp(int cell) {return (flags[cell]&SEEP)!=0&&!spring(cell);}
    /** At a river or lake cell: what the ground gives to the water (positive) or takes from it (negative), mm a year over the
     *  cell. READ THE SIGN, NOT THE SIZE. The coarse river grade steps several blocks from one cell to the next and the head is held
     *  to it, so across conductive rock (karst, gravel) a few blocks of mismatch between a river cell and the free cells beside it moves
     *  hundreds of times the cell's own recharge: on MEDIUM 847 the gross exchange is about ten times the recharge, in both directions,
     *  and a third of the river cells come out losing. A reach whose cells are mostly negative is a candidate for a losing stream; the
     *  amount is not a discharge. A river whose flow bounds the loss, or a bed conductance, would be the next refinement. */
    public double exchange(int cell) {return exchange[cell];}
    /** The top of the perched mound over a confining bed, or NaN. */
    public double perchedHead(int cell) {return perchedHead[cell];}
    /** The top of the confining bed that holds it, or {@code Integer.MIN_VALUE}. */
    public int perchedBase(int cell) {return perchedBase[cell]==Short.MIN_VALUE?Integer.MIN_VALUE:perchedBase[cell];}
    public float[] headField() {return head;}
    public float[] groundField() {return ground;}

    /** The table at a block column, interpolated bilinearly between cell centres (so continuous everywhere, the ocean included). */
    public double headAt(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return grid.interpolate(head,p.face(),u,v);
    }
    /** The ceiling at a block column, interpolated the same way. */
    public double groundAt(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return grid.interpolate(ground,p.face(),u,v);
    }
    /** Bytes this holds on the heap (the arrays; the beds are counted by {@link SolubleBeds#bytes}). */
    public long bytes() {int n=grid.count;return n*(4L*6+2+1);}
}
