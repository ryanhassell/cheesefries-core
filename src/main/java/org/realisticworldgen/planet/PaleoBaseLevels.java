package org.realisticworldgen.planet;

/** PLAN-subsurface L3, the history half: THE BASE LEVELS THE LANDSCAPE HAS STOOD AT, AND WHERE EACH ONE LEFT A CAVE LEVEL.
 *
 *  The planet is built as one finished landscape; it has no past. A real cave system is a ladder: each time the rivers (and the
 *  sea at the coast) stood still for long enough at one height, the water table sat at the matching height and dissolved a
 *  horizontal level of passage in whatever soluble rock it crossed; when the land rose or the sea fell the table dropped to the
 *  next level and the old one was left dry on the valley wall, where the springs of that day still show as a row of openings. So
 *  the heights of the ladder at a place are: the present table, plus how far the base level has dropped away from the land since
 *  each stillstand. This class makes up that history, as little of it as will do, deterministic per seed and written down.
 *
 *  <h3>The model</h3>
 *  A small set of STAGES ({@link #stages}): each is a stillstand with an age (thousands of years before now) and a sea level
 *  relative to today's (blocks; a block is a metre). For one cell the level a stage cut is
 *  <pre>   level_k  =  head  +  reach x sea_k  +  rate x age_k</pre>
 *  where {@code head} is the present water table ({@link WaterTable}), the table the stage's own table has shifted away from since:
 *  <ul>
 *  <li><b>reach x sea_k</b>: the sea's change since, felt inland. A sea that stood 40 m lower dropped every river's base, but the
 *      lowering travels up a river as a knickpoint and does not reach the headwaters of a long one. {@code reach} falls with the
 *      distance by drainage to the sea as exp(-distance / {@link #REACH_BLOCKS}); a cell that drains to a closed basin never felt the
 *      sea and has none (its base level is the basin floor).</li>
 *  <li><b>rate x age_k</b>: the land's rise since. The model's {@code uplift} field, 0 to about 100 over the mountains, is read as a
 *      rock uplift rate of {@link #UPLIFT_RATE} blocks per thousand years at 100 (0.6 mm a year: an Alpine core) and zero where it
 *      is negative (subsiding ground buries its levels). A river that has kept pace with uplift has not moved, so the whole of
 *      the rise is incision and the old level is left that far above the present one. Rivers the model has entrenched
 *      ({@code RiverNetwork.entrenchment}: a plateau stream cutting a gorge) are cutting down now, and cut more: the rate is raised by up to
 *      {@link #ENTRENCH_GAIN} times that, by the strongest entrenchment in the cell and its neighbours.</li>
 *  </ul>
 *  A level is KEPT where it lies under the ground by at least {@link #ROOF} blocks (a passage needs a roof) and over the floor of the
 *  world's caves ({@link SolubleBeds#FLOOR}); a level over the ground has been eroded away since, which is the same statement as "the
 *  valley is not deep enough to hold it", so the ladder is consistent with the river's own incision by construction: the deepest
 *  level a valley wall can show is the deepest one its depth allows.
 *
 *  <h3>The stages, and why each is what it is</h3>
 *  The ages and levels are the textbook glacio-eustatic record, rounded: the last interglacial highstand (125 ka, +6 m), a typical
 *  middle Pleistocene glacial lowstand (430 ka, -85 m; the extremes were -120 and -135), the early Pleistocene highstand (1.07 Ma,
 *  +15 m), the Pliocene warm-period highstand (3.2 Ma, +25 m, the range of estimates being +5 to +40) and the late Miocene highstand
 *  (7.5 Ma, +40 m). Each is moved per seed, the level by up to 12 percent and the age by 10, so two planets do not share a ladder. The
 *  lowstand is the one that makes a drowned level: at a coast far from uplift its level lies 85 blocks under the present table, which
 *  is where the existing blue holes and anchialine conduits sit. Stage 0 is the present and is the table itself.
 *
 *  What this is not: a sea-level curve with a hundred wiggles, a thermal history of the crust, or an erosion model. It is five levels
 *  and the arithmetic above, so that "why is there a level here" has an answer a player or a lane can read.
 *
 *  Held on the planet ({@link PlanetModel#derive}); a pure function of it. */
public final class PaleoBaseLevels {
    /** One stillstand: its index, name, age (thousands of years) and sea level relative to today's (blocks). */
    public record Stage(int index,String name,double ageKa,double sea) {}
    /** The distance by drainage over which the sea's change dies away upstream, blocks. */
    public static final double REACH_BLOCKS=15_000;
    /** Blocks of rock uplift per thousand years where the model's uplift field is 100. */
    public static final double UPLIFT_RATE=.6;
    /** The most the rate is raised by an entrenching river, as a multiple of itself. */
    public static final double ENTRENCH_GAIN=1;
    /** The thinnest roof a kept level has, blocks. */
    public static final int ROOF=6;

    private static final String[] NAMES={"present","last interglacial (MIS 5e)","middle Pleistocene lowstand","early Pleistocene highstand (MIS 31)",
            "Pliocene highstand","late Miocene highstand"};
    private static final double[] AGE={0,125,430,1070,3200,7500},SEA={0,6,-85,15,25,40};

    /** The stages for a seed. Stage 0 is exact; the others are moved by their own hash of the seed. */
    public static Stage[] stages(long seed) {
        var out=new Stage[NAMES.length];
        for(int k=0;k<out.length;k++) {
            if(k==0) {out[k]=new Stage(0,NAMES[0],0,0);continue;}
            long h=Noise.mix(seed^0x5A17CE11L*(k+1));
            double a=((h&0xFFFF)/32767.5-1),b=(((h>>>16)&0xFFFF)/32767.5-1);
            out[k]=new Stage(k,NAMES[k],AGE[k]*(1+.10*a),SEA[k]*(1+.12*b));
        }
        return out;
    }

    public static PaleoBaseLevels of(PlanetModel model) {
        var held=model.derived(PaleoBaseLevels.class);
        return held!=null?held:model.derive(PaleoBaseLevels.class,new PaleoBaseLevels(model));
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final WaterTable table;
    private final Stage[] stages;
    private final float[] reach,rate,upliftRate;
    private final byte[] inSoluble,kept;
    public final long buildNanos;

    private PaleoBaseLevels(PlanetModel model) {
        long t0=System.nanoTime();
        this.model=model;grid=model.grid;table=WaterTable.of(model);stages=stages(model.seed);
        int n=grid.count;
        reach=new float[n];rate=new float[n];upliftRate=new float[n];inSoluble=new byte[n];kept=new byte[n];
        // Distance by drainage to the open sea, and whether the path ends in a closed basin.
        double[] distance=new double[n];boolean[] known=new boolean[n],closed=new boolean[n];int[] path=new int[n];
        for(int i=0;i<n;i++) if(!table.beds().land(i)) known[i]=true;
        for(int i=0;i<n;i++) {
            if(known[i]) continue;
            int len=0,at=i;
            while(at>=0&&!known[at]&&len<n) {path[len++]=at;at=model.drainage.downstream(at);}
            double d=at>=0&&known[at]?distance[at]:0;boolean c=at<0||(at>=0&&known[at]&&closed[at]);
            int next=at;
            for(int p=len-1;p>=0;p--) {
                int cell=path[p];
                d+=next>=0?step(cell,next):0;c|=model.drainage.closed(cell);
                distance[cell]=d;closed[cell]=c;known[cell]=true;next=cell;
            }
        }
        for(int i=0;i<n;i++) {
            if(!table.beds().land(i)) continue;
            reach[i]=closed[i]?0:(float)Math.exp(-distance[i]/REACH_BLOCKS);
            double entrench=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int j=grid.neighbor(i,dx,dz);
                if(model.rivers.contains(j)) entrench=Math.max(entrench,model.rivers.entrenchment(j));
            }
            double uplift=Noise.clamp(model.uplift(i),0,100)/100;
            upliftRate[i]=(float)(UPLIFT_RATE*uplift);
            rate[i]=(float)(UPLIFT_RATE*uplift*(1+ENTRENCH_GAIN*entrench));
        }
        for(int i=0;i<n;i++) {
            if(!table.beds().land(i)) continue;
            int mask=0,soluble=0;
            for(int k=0;k<stages.length;k++) {
                if(!keeps(i,k)) continue;
                mask|=1<<k;
                if(table.beds().solubleAt(i,(int)Math.round(level(i,k)))) soluble|=1<<k;
            }
            kept[i]=(byte)mask;inSoluble[i]=(byte)soluble;
        }
        buildNanos=System.nanoTime()-t0;
    }

    private double step(int a,int b) {
        if(grid.face(a)!=grid.face(b)) return model.config.cellWidth();
        int dx=Math.abs(grid.x(a)-grid.x(b)),dz=Math.abs(grid.z(a)-grid.z(b));
        if(dx>grid.n/2) dx=grid.n-dx;// a step across the wrapped seam
        if(dz>grid.n/2) dz=grid.n-dz;
        return model.config.cellWidth()*Math.hypot(dx,dz);
    }

    private boolean keeps(int cell,int k) {
        if(k==0) return true;
        double level=level(cell,k);
        return level<=table.ground(cell)-ROOF&&level>=SolubleBeds.FLOOR;
    }

    public PlanetModel model() {return model;}
    public Stage[] stages() {return stages.clone();}
    public int stageCount() {return stages.length;}
    public WaterTable table() {return table;}
    /** How much of the sea's change since reaches this cell, 0 to 1. */
    public double reach(int cell) {return reach[cell];}
    /** The cell's rock uplift rate with entrenchment, blocks per thousand years. */
    public double rate(int cell) {return rate[cell];}
    /** Blocks the base level has dropped away from the land since stage {@code k}: how far the level is over the present table. */
    public double lift(int cell,int k) {
        var s=stages[k];return reach[cell]*s.sea+rate[cell]*s.ageKa;
    }
    /** The height of the level stage {@code k} cut at this cell, y in blocks (whether or not it is kept). */
    public double level(int cell,int k) {return table.head(cell)+lift(cell,k);}
    /** The height of the level at a block column, interpolated between cell centres (so continuous), whether or not it is kept. */
    public double levelAt(double blockX,double blockZ,int k) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        var s=stages[k];
        return table.headAt(blockX,blockZ)+grid.interpolate(reach,p.face(),u,v)*s.sea+grid.interpolate(rate,p.face(),u,v)*s.ageKa;
    }
    /** Present elevation of the shoreline cut during stage {@code k}. Unlike {@link #levelAt}, this is the sea's
     *  own former datum plus the rock uplift accumulated since that stillstand; it has no inland drainage-reach term.
     *  Coastal mixing caves use this surface, while ordinary cave levels use the groundwater surface above. */
    public double coastalLevel(int cell,int k) {
        var s=stages[k];return model.config.seaLevel()+s.sea+upliftRate[cell]*s.ageKa;
    }
    /** Interpolated present elevation of the shoreline cut during stage {@code k}. */
    public double coastalLevelAt(double blockX,double blockZ,int k) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        var s=stages[k];return model.config.seaLevel()+s.sea+grid.interpolate(upliftRate,p.face(),u,v)*s.ageKa;
    }
    /** Whether the level survives under the (interpolated) ground at a block column. */
    public boolean keptAt(double blockX,double blockZ,int k) {
        if(k==0) return true;
        double level=levelAt(blockX,blockZ,k);
        return level<=table.groundAt(blockX,blockZ)-ROOF&&level>=SolubleBeds.FLOOR;
    }
    /** Whether the level survives under the ground here. */
    public boolean kept(int cell,int k) {return (kept[cell]>>k&1)!=0;}
    /** Whether the level lies inside a soluble package ({@link SolubleBeds}) as well as under the ground. */
    public boolean inSoluble(int cell,int k) {return (inSoluble[cell]>>k&1)!=0;}
    /** Number of kept levels other than the present table. */
    public int keptCount(int cell) {return Integer.bitCount(kept[cell]&~1);}
    /** The oldest kept stage, 0 where only the present table is. */
    public int oldest(int cell) {int m=kept[cell]&0xFF;return m==0?0:31-Integer.numberOfLeadingZeros(m);}
    /** Bytes this holds. */
    public long bytes() {return grid.count*(4L+4+4+1+1);}
}
