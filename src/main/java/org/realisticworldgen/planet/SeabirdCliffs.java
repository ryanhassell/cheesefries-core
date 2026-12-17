package org.realisticworldgen.planet;

/** R297. SEABIRD CLIFFS: where cold upwelling water meets a tall cliff coast, and the guano that runs down it.
 *
 *  R297 names its own cause in its last line -- "caused by the upwelling field that already feeds the kelp forests,
 *  and by cliff height" -- so this reads exactly those two fields and nothing else. It is the ONE rule behind three
 *  different things, which is why it lives here rather than in any of them:
 *  <ul>
 *  <li>the worldgen pass that paints the guano ({@code SubBiomeDecoration});</li>
 *  <li>R344's gannet, whose spawn rule is this rule
 *      ({@code MobSpawns.seabirdCliffColumn} delegates here);</li>
 *  <li>and the census, which measures it offline for a whole planet.</li>
 *  </ul>
 *  Three copies of a rule is three coasts that drift apart, and a census that describes a different world from the
 *  one the game builds is worse than no census.
 *
 *  <h2>What makes a seabird cliff</h2>
 *  <ol>
 *  <li>A BARE ROCK COAST. R227's own stony shore ({@link Shores}): rock meeting the sea with no soil on it. Not a
 *      second slope test -- the ledges a bird nests on and the biome a player sees share one edge.</li>
 *  <li>TALL. R297 asks for a tall cliff and a metre of rock at the waterline is not one, so the column has to stand
 *      at least {@link #LEAST} blocks out of the sea.</li>
 *  <li>A SHOAL UNDER IT. {@link OceanCirculation#productivity}, the nutrient that upwelling and runoff bring onto a
 *      shelf, is the field R042's mask and R296's kelp forests already read, and it is the one that decides. There
 *      are handsome sea cliffs on every planet this generator makes; only the ones with productive water at their
 *      foot carry a colony, and that is the whole of R297's causal chain.</li>
 *  <li>COLD. Upwelling water is cold water, and R297 says so.</li>
 *  </ol>
 *
 *  <h2>The guano</h2>
 *  It is NOT a uniform coat of white, and that is the only interesting decision here. Guano runs off a ledge in
 *  STREAKS -- narrow vertical runs directly under where the birds actually sit, spreading and fading as they go down
 *  -- and a cliff painted evenly white reads as a cliff somebody painted. So {@link #guano} is a vertical streak
 *  field: a noise across the face picks which columns carry a run, the run is strongest just under the ledge band and
 *  thins with every block it falls, and it stops entirely at the waterline where the sea washes it off.
 *
 *  Everything here is column reads and arithmetic. Nothing is cached and nothing allocates. */
public final class SeabirdCliffs {
    private SeabirdCliffs() {}

    /** How far above the sea a coast must stand to be a cliff a colony will use, and how high stops being a sea
     *  cliff at all -- R227's own ceiling for bare rock at the waterline. */
    public static final int LEAST=11,MOST=(int)Shores.CLIFF_TOP;
    /** Productivity at which the water under a cliff carries a shoal worth a colony. Kelp's own fertile bar is where
     *  a coast begins to be fed at all; a colony wants better than the beginning of it. */
    public static final double SHOAL=.36;
    /** The warm end of the water a seabird cliff stands over, on the climate table's own scale. */
    public static final double COLDEST=-1.0,WARMEST=.52;
    /** How far out from a dry column the sea at the foot of its cliff may be, in blocks. */
    public static final int REACH=28;

    /** How far down the face the guano runs before it has thinned to nothing, and how far under the ledge band the
     *  strongest of it lies. A cliff's white is heaviest just below the nests and fades with every block. */
    public static final int RUN=22,UNDER=2;
    /** How wide a streak is, in blocks, and where on the noise the streaks begin. Noise.value runs -1 to 1, so a bar
     *  a little over the middle of it leaves roughly two fifths of the face carrying a run -- which is guano as runs
     *  rather than as a coat, and a coat is what a cliff somebody painted looks like. */
    public static final double STREAK=2.6,BAR=.05;
    private static final long SALT=0x6EA81BD5L;

    /** Whether there is a shoal off a column: productive water, cold enough. */
    public static boolean shoal(PlanetModel model,int blockX,int blockZ) {
        var column=model.column(blockX,blockZ);
        if(column.temperature()<COLDEST||column.temperature()>WARMEST) return false;
        return column.productivity()>=SHOAL;
    }
    /** Whether any sea within {@link #REACH} of a dry column carries a shoal. Sixteen points on a ring, which is what
     *  the shore rule itself uses and is enough for a coast running in any direction. */
    public static boolean shoalNear(PlanetModel model,int blockX,int blockZ) {
        int sea=model.config.seaLevel();
        for(int[] offset:RING) {
            int x=blockX+offset[0],z=blockZ+offset[1];
            if(model.column(x,z).height()>sea) continue;
            if(shoal(model,x,z)) return true;
        }
        return false;
    }
    /** THE RULE. A bare rock coast, tall, with productive cold water at its foot. */
    public static boolean colony(PlanetModel model,int blockX,int blockZ) {
        int sea=model.config.seaLevel();
        double above=model.column(blockX,blockZ).height()-sea;
        if(above<LEAST||above>MOST) return false;
        if(Shores.at(model,blockX,blockZ)!=Shores.Kind.STONY_SHORE) return false;
        return shoalNear(model,blockX,blockZ);
    }

    /** HOW WHITE ONE BLOCK OF A CLIFF FACE IS, 0 to 1: the share of guano on it.
     *
     *  @param ledge the height the nests are at, which is the top of the cliff at this column.
     *  @param y the block being asked about. */
    public static double guano(PlanetModel model,int blockX,int blockZ,double ledge,int y) {
        int sea=model.config.seaLevel();
        // The sea washes the foot of it clean, and nothing above the nests is stained at all.
        if(y>ledge-UNDER||y<sea+1) return 0;
        double fallen=(ledge-UNDER)-y;
        if(fallen>RUN) return 0;
        // Thins with every block it falls: heaviest just under the birds.
        double down=1-fallen/RUN;
        // WHICH columns carry a run. A streak is narrow and vertical and the noise is therefore horizontal only --
        // sampling it in y as well would give blotches, which is a cliff with a disease rather than a cliff with
        // birds over it.
        double streak=Noise.value(model.seed^SALT,blockX/STREAK,0,blockZ/STREAK);
        double where=Noise.clamp((streak-BAR)/.30,0,1);
        return Noise.clamp(Noise.smooth(where)*down*down,0,1);
    }

    /** Sixteen points on a ring out to {@link #REACH}. */
    private static final int[][] RING=ring(REACH);
    private static int[][] ring(int reach) {
        var out=new int[16][2];
        for(int k=0;k<16;k++) {
            double angle=k*Math.PI/8;
            out[k][0]=(int)Math.round(Math.cos(angle)*reach);
            out[k][1]=(int)Math.round(Math.sin(angle)*reach);
        }
        return out;
    }
}
