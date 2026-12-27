package org.realisticworldgen.planet;

/**
 * The Quicksilver Caves' region pass, planet side (design: MERCURY-CAVES.md, REGION REVISION R.4 and R.5, MC-12a).
 *
 * <p>Pure functions of a region's seed, a position and a {@link Cells} view of the chunk: the wall zoning of every cave in a
 * region (vermilion, cinnabar, bleached rock and redstone veins that fade out with {@link Fade}) and the floor and wall
 * dress (cinnabar crystals, stibnite sprays, quicksilver beads, a sulfur accent). Nothing here knows about Minecraft: the
 * block adapter ({@code MercuryCaveDecoration.dressRegion}) classifies the chunk's blocks into cell classes and maps the
 * answers back to blocks. A cell outside the chunk reads {@link #UNKNOWN} and never takes part in a rule, so a wall never
 * leans on a neighbour chunk. Roof rows (curtains, drips, roof crystals) and pools belong to MC-12b and answer NONE here.</p>
 */
public final class QuicksilverDress {
    /** Cell classes. DECORATION blocks the pass itself places are classed AIR, so a second run sees the same cave. */
    public static final byte AIR=0,ROCK=1,ORE=2,LIQUID=3,OTHER=4,UNKNOWN=5;

    /** The class of the cell at a world position; {@link #UNKNOWN} outside the chunk and outside the band. */
    @FunctionalInterface public interface Cells {byte at(int x,int y,int z);}
    /** Dress intensity k in [0,1] at a position (0 outside the region). */
    @FunctionalInterface public interface Fade {double k(int x,int y,int z);}
    /** Distances the heart galleries give a column: to the nearest gallery basin, and to the nearest gallery centre. */
    public interface Pools {
        double poolDist(int x,int z);
        double heartDist(int x,int z);
        /** The y of the top quicksilver cell of the pool this column lies over (gallery basin or region pool), or {@link #NO_POOL}. */
        default int poolTop(int x,int z){return NO_POOL;}
        int NO_POOL=Integer.MIN_VALUE;
        Pools NONE=new Pools() {
            @Override public double poolDist(int x,int z){return Double.POSITIVE_INFINITY;}
            @Override public double heartDist(int x,int z){return Double.POSITIVE_INFINITY;}
        };
    }

    public enum Zone {KEEP,VERMILION,CINNABAR,BLEACHED,REDSTONE,SINTER,QUICKSILVER_ORE}
    public enum Dress {NONE,CLUSTER_UP,CLUSTER_DOWN,CLUSTER_NORTH,CLUSTER_SOUTH,CLUSTER_EAST,CLUSTER_WEST,
        SPRAY_UP,SPRAY_DOWN,BEADS,CURTAIN_0,CURTAIN_1,CURTAIN_2,DRIP,SULFUR}

    /** Hot enough for the sulfur accent, and how far from a heart gallery it may stand. */
    public static final double SULFUR_HEAT=.70,SULFUR_REACH=24;
    private static final long LOW_SALT=0x51_4C4F_5753L,BLEACH_SALT=0x51_424C_4348L,HASH_SALT=0x51_4448_5353L;
    private static final long K1=0x9E3779B97F4A7C15L,K2=0xC2B2AE3D27D4EB4FL,K3=0x165667B19E3779F9L,K4=0xD6E8FEB86659FD93L;
    private static final int[][] SIDES={{0,-1},{0,1},{1,0},{-1,0}};
    private static final Dress[] CURTAINS={Dress.CURTAIN_0,Dress.CURTAIN_1,Dress.CURTAIN_2};
    private static final Dress[] FACING={Dress.CLUSTER_NORTH,Dress.CLUSTER_SOUTH,Dress.CLUSTER_EAST,Dress.CLUSTER_WEST};

    private final long seed;
    private final double cos,sin,heat;
    /** Cells the dress never decorates: the locate cell of each heart gallery and the cell above it (MC-13). */
    @FunctionalInterface public interface Clear {boolean keeps(int x,int y,int z);}
    private Clear clear=(x,y,z)->false;
    /** Keeps the cells {@code clear} names free of every dress row (a player is sent to stand there). Returns this. */
    public QuicksilverDress keepClear(Clear clear){this.clear=clear;return this;}

    /** @param seed the region's seed, @param strike the dip direction of the veins (radians), @param heat the region's heat in [0,1]. */
    public QuicksilverDress(long seed,double strike,double heat) {
        this.seed=seed;this.cos=Math.cos(strike);this.sin=Math.sin(strike);this.heat=heat;
    }

    /** The dress intensity from membership: 0 outside the biome line, about .1 at it, 1 from m = .85. */
    public static double fade(double m) {
        if(m<QuicksilverRegions.CLAIM)return 0;
        return .1+.9*QuicksilverRegions.smoothstep(QuicksilverRegions.CLAIM,.85,m);
    }

    public static boolean solid(byte cell){return cell==ROCK||cell==ORE;}

    /**
     * The vein field: noise stretched along the region's strike so the veins read as dipping sheets. The thresholds of R.4
     * were written for a field that sweeps its whole range like a sine; value noise of uniform corners has a spread of only
     * about .39, so it is stretched by {@link #LOW_GAIN} (measured once, MC-12a) to give the intended face mix.
     */
    public double low(int x,int y,int z) {
        double u=x*cos+z*sin,w=-x*sin+z*cos;
        return LOW_GAIN*Noise.value(seed^LOW_SALT,u/22.0,y/9.0,w/22.0);
    }
    public static final double LOW_GAIN=3.1;
    /** Bleaching in [0,1]: high away from veins. */
    public double bleach(int x,int y,int z) {
        // The vein term reads the field at the spread the card assumed for bleaching (raw noise times 1.6, not the zoning gain).
        double low=Math.abs(low(x,y,z))/LOW_GAIN*1.6;
        return .6*Math.clamp((low-.30)/.70,0,1)+.4*(.5+.5*Noise.value(seed^BLEACH_SALT,x/40.0,y/20.0,z/40.0));
    }
    /** A hash in [0,1) keyed on the salt, the position and the region seed. */
    public double h(int salt,int x,int y,int z) {
        return Noise.unit(Noise.mix(seed^HASH_SALT^salt*K4^(long)x*K1^(long)y*K2^(long)z*K3));
    }

    // ---- zoning (R.4)

    /** A face cell is a rock cell with an AIR neighbour; layer 2 is a rock cell with a face neighbour and no AIR neighbour. */
    public static boolean airAdjacent(Cells c,int x,int y,int z) {
        return c.at(x+1,y,z)==AIR||c.at(x-1,y,z)==AIR||c.at(x,y+1,z)==AIR||c.at(x,y-1,z)==AIR||c.at(x,y,z+1)==AIR||c.at(x,y,z-1)==AIR;
    }
    private static boolean faceNeighbour(Cells c,int x,int y,int z) {
        return solid(c.at(x+1,y,z))&&airAdjacent(c,x+1,y,z)||solid(c.at(x-1,y,z))&&airAdjacent(c,x-1,y,z)
                ||solid(c.at(x,y+1,z))&&airAdjacent(c,x,y+1,z)||solid(c.at(x,y-1,z))&&airAdjacent(c,x,y-1,z)
                ||solid(c.at(x,y,z+1))&&airAdjacent(c,x,y,z+1)||solid(c.at(x,y,z-1))&&airAdjacent(c,x,y,z-1);
    }
    /** True when any LIQUID cell lies within one block (the 3x3x3 round the cell). */
    public static boolean nearLiquid(Cells c,int x,int y,int z) {
        for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(c.at(x+dx,y+dy,z+dz)==LIQUID)return true;
        return false;
    }

    /** What the host-rock cell at (x,y,z) becomes; KEEP for every cell that is not ROCK, outside the fade, or beside liquid. */
    public Zone zone(int x,int y,int z,Cells c,Fade fade){return zone(x,y,z,c,fade,Pools.NONE);}

    /** As {@link #zone(int,int,int,Cells,Fade)} with the pools of the chunk: the sinter apron (R.4 rule 2) and the weeping seam (rule 3). */
    public Zone zone(int x,int y,int z,Cells c,Fade fade,Pools pools) {
        if(c.at(x,y,z)!=ROCK)return Zone.KEEP;
        double k=fade.k(x,y,z);if(k<=0)return Zone.KEEP;
        boolean face=airAdjacent(c,x,y,z);
        if(!face&&(h(100,x,y,z)>=.6||!faceNeighbour(c,x,y,z)))return Zone.KEEP;
        double low=Math.abs(low(x,y,z));Zone zone;
        boolean floorFace=face&&c.at(x,y+1,z)==AIR;
        double pd=face&&(floorFace||low<.14)?pools.poolDist(x,z):Double.POSITIVE_INFINITY;
        if(low>=.40&&low<=.46&&h(101,x,y,z)<.5*k)zone=Zone.REDSTONE;
        else if(floorFace&&pd>MercuryCaves.RING_BLOCKS&&pd<=MercuryCaves.RING_BLOCKS+2.5)zone=Zone.SINTER;
        else if(face&&low<.14&&pd<=6)zone=Zone.QUICKSILVER_ORE;
        else if(face&&low<.34*k)zone=Zone.VERMILION;
        else if(low<.72*k)zone=face&&bleach(x,y,z)>.62?Zone.BLEACHED:Zone.CINNABAR;
        else if(face&&bleach(x,y,z)>.58+.4*(1-k))zone=Zone.BLEACHED;
        else return Zone.KEEP;
        return nearLiquid(c,x,y,z)?Zone.KEEP:zone;
    }

    // ---- dress (R.5)

    private static boolean crust(Zone zone){return zone==Zone.VERMILION||zone==Zone.CINNABAR||zone==Zone.QUICKSILVER_ORE;}
    private static boolean wallCrust(Zone zone){return zone==Zone.VERMILION||zone==Zone.QUICKSILVER_ORE;}

    /** The decoration of the AIR cell at (x,y,z), or NONE. Floor rows first, then the roof rows, then the wall row. */
    public Dress dress(int x,int y,int z,Cells c,Fade fade,Pools pools) {
        if(c.at(x,y,z)!=AIR)return Dress.NONE;
        double k=fade.k(x,y,z);if(k<=0)return Dress.NONE;
        if(clear.keeps(x,y,z))return Dress.NONE;
        if(solid(c.at(x,y-1,z))) {
            double pool=pools.poolDist(x,z),near=Math.clamp(1-pool/10,0,1);
            if(pool>.6&&pool<=4&&h(1,x,y,z)<.35*(1-(pool-.6)/3.4)&&!nearLiquid(c,x,y,z))return Dress.BEADS;
            if(h(2,x,y,z)<(.04+.08*near)*k&&crust(zone(x,y-1,z,c,fade,pools))&&!nearLiquid(c,x,y,z))return Dress.CLUSTER_UP;
            if(h(3,x,y,z)<.06*k&&bleach(x,y,z)>.6&&!nearLiquid(c,x,y,z))return Dress.SPRAY_UP;
            if(h(4,x,y,z)<.03&&heat>=SULFUR_HEAT&&pools.heartDist(x,z)<=SULFUR_REACH&&pool>2.5&&!nearLiquid(c,x,y,z))return Dress.SULFUR;
            if(h(5,x,y,z)<.4*k&&hollow(c,x,y,z)&&!nearLiquid(c,x,y,z))return Dress.BEADS;
        }
        var plan=curtainPlan(x,y,z,c,pools);
        if(plan!=null) {
            int i=plan.n-1;
            if(i<plan.length)return CURTAINS[i];
            if(plan.drip&&i==plan.length)return Dress.DRIP;
        }
        if(solid(c.at(x,y+1,z))) {
            double pool=pools.poolDist(x,z),near=Math.clamp(1-pool/10,0,1);
            if(h(9,x,y,z)<(.03+.05*near)*k&&crust(zone(x,y+1,z,c,fade,pools))&&!nearLiquid(c,x,y,z))return Dress.CLUSTER_DOWN;
            if(h(10,x,y,z)<.05*k&&bleach(x,y,z)>.6&&!nearLiquid(c,x,y,z))return Dress.SPRAY_DOWN;
            if(h(11,x,y,z)<.012*k&&crust(zone(x,y+1,z,c,fade,pools))&&!nearLiquid(c,x,y,z))return Dress.DRIP;
        }
        if(h(12,x,y,z)<.03*k) {
            for(int i=0;i<4;i++) {
                int nx=x+SIDES[i][0],nz=z+SIDES[i][1];
                // The cluster faces away from its support: a support to the north (dz -1) means it faces south.
                if(solid(c.at(nx,y,nz))&&wallCrust(zone(nx,y,nz,c,fade,pools))&&!nearLiquid(c,x,y,z))return FACING[i^1];
            }
        }
        return Dress.NONE;
    }

    /**
     * The opal curtain over a pool (3.4.7): a stalactite hangs from the roof cell of a column over a pool, its length decided at
     * the roof cell, so every cell of it agrees; whole or absent. {@code n} is the cell's distance under the roof cell, {@code
     * length} the segments (0: a lone drip, the roof being too low for one segment), {@code drip} whether a drip hangs under the tip.
     */
    record Plan(int n,int length,boolean drip) {}

    /** The tip stays at y >= top + 3 and the drip at y >= top + 2, with the roof cell within four cells above the cell. */
    Plan curtainPlan(int x,int y,int z,Cells c,Pools pools) {
        int n=1;while(n<=4&&c.at(x,y+n,z)==AIR)n++;
        if(n>4||!solid(c.at(x,y+n,z)))return null;
        int ry=y+n;
        if(h(6,x,ry,z)>=.30)return null;
        int top=pools.poolTop(x,z);if(top==Pools.NO_POOL)return null;
        int room=ry-(top+3);double dripRoll=h(8,x,ry,z);
        if(room>=1) {
            int length=Math.min(1+(int)Math.floor(3*h(7,x,ry,z)),room),tip=ry-length;
            for(int yy=ry-1;yy>=tip;yy--)if(c.at(x,yy,z)!=AIR||nearLiquid(c,x,yy,z))return null;
            if(c.at(x,tip-1,z)!=AIR||solid(c.at(x,tip-2,z)))return null;// a cell under the tip that is air and not a floor
            return new Plan(n,length,dripRoll<.70);
        }
        if(room==0&&c.at(x,ry-1,z)==AIR&&!nearLiquid(c,x,ry-1,z))return new Plan(n,0,dripRoll<.50);
        return null;
    }

    /** The number of segments of the stalactite whose cell this is (CURTAIN_i), or 0. */
    public int curtainLength(int x,int y,int z,Cells c,Pools pools) {
        var plan=curtainPlan(x,y,z,c,pools);return plan==null?0:plan.length;
    }

    /** At least three of the four horizontal neighbours are solid (a hollow in the floor). */
    private static boolean hollow(Cells c,int x,int y,int z) {
        int n=0;for(var s:SIDES)if(solid(c.at(x+s[0],y,z+s[1])))n++;
        return n>=3;
    }

    // ---- region pools (R.5, MC-12b)

    public static final double POOL_CHANCE=.35;
    public static final int POOL_MARGIN=3,POOL_MIN=2,POOL_MAX=24,DAM_MAX=3;

    public static final boolean DAM_SWITCH=true;

    /** One region pool: its cells at one level (one deep), and the sinter dams that close it (empty while the switch is off). */
    public record Pool(int y,java.util.List<int[]> cells,java.util.List<int[]> dams) {
        public boolean has(int x,int z){for(var c:cells)if(c[0]==x&&c[1]==z)return true;return false;}
    }
    /** Whether the pool level y lies in the region over the chunk's whole 3x3 block (the card's rule). */
    @FunctionalInterface public interface Gate {boolean holds(int y);}

    /**
     * True when membership is at least {@link QuicksilverRegions#POOL_M} at all 16 corner columns of the chunk's 3x3 block at
     * level y: the horizontal part of membership varies on the scale of the region radius (200 or more), so the corners decide.
     */
    public static boolean neighbourhoodHolds(QuicksilverRegions regions,int minX,int minZ,int y) {
        int[] off={-16,0,16,31};
        for(int a:off)for(int b:off)if(regions.membership(minX+a,y,minZ+b)<QuicksilverRegions.POOL_M)return false;
        return true;
    }

    /**
     * Finds the region pools of a chunk: at each level the 4-connected components of floor cells (air with a solid below and air above)
     * of 2 to 24 cells, all at least 3 cells from the chunk edge, every horizontal neighbour of which is in the component or a solid cell
     * inside the chunk, whose lowest cell wins the roll {@code hp < POOL_CHANCE * k}. With {@code dams} a neighbour that is a floor
     * cell under a low ceiling may be closed by a sinter dam (at most three blocks on two sides, inside the margin).
     */
    public java.util.List<Pool> pools(Cells c,int minX,int minZ,int yLo,int yHi,Fade fade,Gate gate,boolean dams) {
        var out=new java.util.ArrayList<Pool>();
        int lo=POOL_MARGIN,hi=15-POOL_MARGIN,span=hi-lo+1;
        boolean[] cand=new boolean[span*span];boolean[] seen=new boolean[span*span];
        for(int y=yLo;y<=yHi;y++) {
            boolean any=false;
            for(int dz=lo;dz<=hi;dz++)for(int dx=lo;dx<=hi;dx++) {
                int x=minX+dx,z=minZ+dz;
                boolean ok=c.at(x,y,z)==AIR&&solid(c.at(x,y-1,z))&&c.at(x,y+1,z)==AIR;
                cand[(dz-lo)*span+dx-lo]=ok;seen[(dz-lo)*span+dx-lo]=false;any|=ok;
            }
            if(!any)continue;
            Boolean level=null;
            for(int dz=lo;dz<=hi;dz++)for(int dx=lo;dx<=hi;dx++) {
                int idx=(dz-lo)*span+dx-lo;if(!cand[idx]||seen[idx])continue;
                var cells=new java.util.ArrayList<int[]>();var stack=new java.util.ArrayDeque<int[]>();
                stack.push(new int[]{dx,dz});seen[idx]=true;
                while(!stack.isEmpty()) {
                    var p=stack.pop();cells.add(p);
                    for(var s:SIDES) {
                        int nx=p[0]+s[0],nz=p[1]+s[1];
                        if(nx<lo||nx>hi||nz<lo||nz>hi)continue;
                        int ni=(nz-lo)*span+nx-lo;if(!cand[ni]||seen[ni])continue;
                        seen[ni]=true;stack.push(new int[]{nx,nz});
                    }
                }
                if(cells.size()<POOL_MIN||cells.size()>POOL_MAX)continue;
                // The lowest cell is the smallest z then x, so the roll does not depend on the traversal.
                cells.sort((a,b)->a[1]!=b[1]?Integer.compare(a[1],b[1]):Integer.compare(a[0],b[0]));
                var dam=new java.util.ArrayList<int[]>();boolean closed=true;
                int openSides=0;
                for(var p:cells) {
                    if(clear.keeps(minX+p[0],y,minZ+p[1])) {closed=false;break;}
                    for(int i=0;i<SIDES.length;i++) {
                        var s=SIDES[i];
                        int nx=p[0]+s[0],nz=p[1]+s[1];
                        if(inList(cells,nx,nz))continue;
                        if(solid(c.at(minX+nx,y,minZ+nz)))continue;
                        // A narrow gap may span three cells but at most two sides.
                        openSides|=1<<i;
                        if(Integer.bitCount(openSides)>2||clear.keeps(minX+nx,y,minZ+nz)){closed=false;break;}
                        if(inList(dam,nx,nz))continue;
                        boolean margin=nx>=lo&&nx<=hi&&nz>=lo&&nz<=hi;
                        if(dams&&margin&&c.at(minX+nx,y,minZ+nz)==AIR&&solid(c.at(minX+nx,y-1,minZ+nz))&&dam.size()<DAM_MAX)dam.add(new int[]{nx,nz});
                        else closed=false;
                    }
                }
                if(!closed)continue;
                var first=cells.get(0);int fx=minX+first[0],fz=minZ+first[1];
                if(h(20,fx,y,fz)>=POOL_CHANCE*fade.k(fx,y,fz))continue;
                if(level==null)level=gate.holds(y);
                if(!level||!insideBand(cells,minX,minZ,y,fade))continue;
                var abs=new java.util.ArrayList<int[]>();for(var p:cells)abs.add(new int[]{minX+p[0],minZ+p[1]});
                var absDam=new java.util.ArrayList<int[]>();for(var p:dam)absDam.add(new int[]{minX+p[0],minZ+p[1]});
                out.add(new Pool(y,abs,absDam));
            }
        }
        return out;
    }
    // Between the corner samples, changes in ground height can cross the vertical
    // fade in one quart. Recheck the liquid and its four-sided lip (including dams)
    // using the adapter's cached columns, only after the roll and neighbourhood gate.
    private static boolean insideBand(java.util.List<int[]> cells,int minX,int minZ,int y,Fade fade) {
        double minimum=fade(QuicksilverRegions.POOL_M);
        for(var p:cells) {
            int x=minX+p[0],z=minZ+p[1];
            if(fade.k(x,y,z)<minimum)return false;
            for(var s:SIDES)if(fade.k(x+s[0],y,z+s[1])<minimum)return false;
        }
        return true;
    }
    private static boolean inList(java.util.List<int[]> list,int x,int z){for(var p:list)if(p[0]==x&&p[1]==z)return true;return false;}

    /** The pools of the gallery side joined with this chunk's region pools: distance to the nearest of either, and the top of the pool under a column. */
    public static Pools withPools(Pools base,java.util.List<Pool> pools) {
        if(pools.isEmpty())return base;
        return new Pools() {
            @Override public double poolDist(int x,int z) {
                double best=base.poolDist(x,z);
                for(var p:pools) {
                    for(var cell:p.cells()) {
                        double dx=Math.abs(x-cell[0]),dz=Math.abs(z-cell[1]);
                        if(dx>=best+.5||dz>=best+.5)continue;
                        best=Math.min(best,Math.max(0,Math.hypot(dx,dz)-.5));
                    }
                }
                return best;
            }
            @Override public double heartDist(int x,int z){return base.heartDist(x,z);}
            @Override public int poolTop(int x,int z) {
                for(var p:pools)if(p.has(x,z))return p.y();
                return base.poolTop(x,z);
            }
        };
    }

    /** The direction a wall cluster faces, or null for the other dress. */
    public static int[] facing(Dress dress) {
        return switch(dress) {
            case CLUSTER_NORTH->new int[]{0,0,-1};case CLUSTER_SOUTH->new int[]{0,0,1};
            case CLUSTER_EAST->new int[]{1,0,0};case CLUSTER_WEST->new int[]{-1,0,0};
            case CLUSTER_UP->new int[]{0,1,0};case CLUSTER_DOWN->new int[]{0,-1,0};default->null;
        };
    }
}
