package org.realisticworldgen.planet;

/** R242. The blocks at a waterfall that a column's height and water level cannot say by themselves.
 *
 *  Two things. The top of the curtain: a falling sheet is water with air above it, and a water block with air above
 *  is not falling -- vanilla's fluid rule gives it one less than the fullest water beside it at its own level, and a
 *  block with none beside it drains away. So the top block of every sheet column is laid as the flowing water it would
 *  settle to (seven beside the pool above, one less for each column further along a run of equal tops), and a column
 *  whose nominal top has nothing beside it to feed it is lowered until it does. Then the laid sheet is a fixed point of
 *  the fluid ticks: nothing drains, nothing spreads, and the nappe keeps the dipping front the model gave it.
 *
 *  And the overhang: under a tall lip the weaker rock behind the curtain is undercut into a recess
 *  ({@link RiverNetwork#recessDepth}), which a height field cannot hold -- rock above air. The recess stops two blocks
 *  under the bed of the pool above, so that pool keeps a cap, and its floor is the plunge pool's own water carried in
 *  under the lip, walled by the rock either side.
 *
 *  And, where the climate freezes moving water (R214, {@link FrozenFalls}), the same fall in ice: its curtain as columns and
 *  draperies of ice, its plunge pool and the river above iced over and drifted with snow, icicles under the lip. Then no
 *  water in the fall moves.
 *
 *  The chunk generator lays the codes and the report tools read the same codes, so a render of a fall is the blocks the
 *  generator places. A column's code is -1 ({@link Column#at}) wherever the ordinary rule's blocks stand as they are. */
public final class FallBlocks {
    private FallBlocks() {}
    public static final int AIR=0,ROCK=1,SOURCE=2,FALL=3,FLOW=10;
    /** R214's ice, snow and icicles. {@code SNOW} plus 1 to 3 is a snow layer that many layers deep; the icicles hang down. */
    public static final int ICE=20,PACKED_ICE=21,BLUE_ICE=22,SNOW_BLOCK=23,POWDER_SNOW=24,ICICLE_TIP=25,ICICLE_MIDDLE=26,ICICLE_BASE=27,SNOW=30;
    /** Whether a code is liquid water: still, falling, or flowing at an amount. */
    public static boolean water(int code) {return code==SOURCE||code==FALL||code>FLOW&&code<=FLOW+7;}
    /** Whether a code is a full block of ice or snow a fluid cannot enter and an icicle can hang from. */
    public static boolean frozen(int code) {return code>=ICE&&code<=POWDER_SNOW;}
    /** Whether a code is a block a fluid runs into as it would into air: an icicle or a snow layer. */
    public static boolean open(int code) {return code==AIR||code>=ICICLE_TIP&&code<=ICICLE_BASE||code>SNOW&&code<=SNOW+8;}
    /** The blocks of a column the ordinary rule lays: rock to the model height, water above it to the water level,
     *  falling above the pool where the model has a sheet. */
    public static int ordinary(PlanetModel.Sample s,int y) {
        if(y<=Math.floor(s.height())) return ROCK;
        if(Double.isFinite(s.water())&&y<=s.water()) return Double.isFinite(s.fallingWater())&&y>s.riverWater()?FALL:SOURCE;
        return AIR;
    }
    /** The codes a waterfall changes in one column, from lo to hi; null where the column is laid by the ordinary rule. */
    public record Column(int lo,int hi,int[] codes) {
        public int at(int y) {return y<lo||y>hi?-1:codes[y-lo];}
    }
    public static Column of(PlanetModel model,int x,int z) {
        if(!model.rivers.nearFall(model.grid.cellAt(x,z))) return null;
        var s=model.column(x,z);
        var liquid=liquid(model,x,z,s);
        return FrozenFalls.of(model).freeze(x,z,s,liquid);
    }
    /** The codes a running fall lays in a column, or null. */
    static Column liquid(PlanetModel model,int x,int z,PlanetModel.Sample s) {
        if(s.channelDistance()>=1||!Double.isFinite(s.water())) return null;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        int[] recess=recess(model,x,z,s);
        boolean sheet=Double.isFinite(s.fallingWater());
        if(recess!=null) {lo=recess[0];hi=recess[1];}
        // Still water beside an open column runs into it at its own level and falls to the water below. Where the lip bends
        // a nappe column round beside the pool above, that column's water starts at the pool's level and not lower down the
        // nappe; and where it bends a column of the pool below round beside the pool above, a strand pours into it. Both are
        // laid as the water they settle to rather than left to the first fluid tick. Steps of one block are the quantised
        // surface every river has and stay as they are.
        int sheetTop=sheet?(int)Math.floor(s.fallingWater()):Integer.MIN_VALUE;
        int own=(int)Math.floor(sheet?s.riverWater():s.water());
        for(int[] d:SIDES) {
            var n=model.column(x+d[0],z+d[1]);
            if(!Double.isFinite(n.fallingWater())&&Double.isFinite(n.water())&&Math.floor(n.water())>Math.floor(n.height())
                    &&Math.floor(n.water())>=own+2&&Math.floor(n.water())>Math.floor(s.height())+1)
                sheetTop=Math.max(sheetTop,(int)Math.floor(n.water()));
        }
        boolean pour=sheetTop>Math.max(own,(int)Math.floor(s.height()))+(sheet?0:1);
        sheet=sheet||pour;
        if(sheet) {lo=Math.min(lo,own+1);hi=Math.max(hi,sheetTop);}
        if(lo>hi) return null;
        int[] codes=new int[hi-lo+1];
        for(int y=lo;y<=hi;y++) codes[y-lo]=ordinary(s,y);
        if(sheet) {
            int bottom=Math.max(own,(int)Math.floor(s.height()));
            for(int y=sheetTop;y>bottom;y--) {
                int amount=feed(model,x,z,y);
                if(amount>0) {
                    codes[y-lo]=FLOW+amount;
                    for(int below=y-1;below>bottom;below--) codes[below-lo]=FALL;
                    break;
                }
                codes[y-lo]=AIR;
            }
        }
        if(recess!=null) for(int y=recess[0];y<=recess[1];y++) if(recess[2+y-recess[0]]>=0) codes[y-lo]=recess[2+y-recess[0]];
        return codes.length==0?null:new Column(lo,hi,codes);
    }
    /** Whether a block is inside a fall's recess: no spring may be seeded in its walls. */
    public static boolean recessed(PlanetModel model,int x,int y,int z) {
        var column=of(model,x,z);
        if(column==null||y>Math.floor(model.column(x,z).height())) return false;
        int code=column.at(y);
        return code==AIR||code>=ICICLE_TIP&&code<=ICICLE_BASE;
    }
    /** What water a column holds at y for its neighbours, before this pass: 8 for still or falling water with more water
     *  above it, -1 for the nominal top of a sheet (itself fed from beside), 0 for none. */
    private static int holds(PlanetModel model,int x,int y,int z) {
        var s=model.column(x,z);
        if(y<=Math.floor(s.height())||!Double.isFinite(s.water())||y>s.water()) return 0;
        if(Double.isFinite(s.fallingWater())&&y>s.riverWater()) return y<Math.floor(s.fallingWater())?8:-1;
        return 8;
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    /** The amount vanilla settles a water block with air above it to: one less than the fullest water beside it, found
     *  by walking a run of sheet tops at the same level back to the water that feeds them. Zero when nothing does. */
    private static int feed(PlanetModel model,int x,int z,int y) {
        long[] frontier={key(x,z)};java.util.HashSet<Long> seen=new java.util.HashSet<>();seen.add(frontier[0]);
        for(int step=1;step<=7&&frontier.length>0;step++) {
            var next=new java.util.ArrayList<Long>();
            for(long k:frontier) {
                int cx=(int)(k>>32),cz=(int)k;
                for(int[] d:SIDES) {
                    int nx=cx+d[0],nz=cz+d[1];long nk=key(nx,nz);
                    if(!seen.add(nk)) continue;
                    int held=holds(model,nx,y,nz);
                    if(held==8) return 8-step;
                    if(held==-1&&step<7) next.add(nk);
                }
            }
            frontier=next.stream().mapToLong(Long::longValue).toArray();
        }
        return 0;
    }
    private static long key(int x,int z) {return ((long)x<<32)|(z&0xffffffffL);}
    /** The recess at a column, as {lo, hi, code per y} with -1 where the ordinary block stands, or null. */
    private static int[] recess(PlanetModel model,int x,int z,PlanetModel.Sample s) {
        var grid=model.grid;var rivers=model.rivers;
        var point=grid.facePoint(x,z);int face=point.face();
        double gx=(point.u()+1)*grid.n*.5-.5,gz=(point.v()+1)*grid.n*.5-.5;
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int from=grid.index(face,(int)Math.round(gx)+dx,(int)Math.round(gz)+dz);
            var fall=rivers.contains(from)&&grid.face(from)==face?rivers.waterfall(from):null;
            if(fall==null) continue;
            long projection=rivers.project(from,gx,gz);
            double t=rivers.fallParameter(from,projection);
            double across=RiverNetwork.side(projection)*Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
            for(int k=0;k<fall.tiers().size();k++) {
                var tier=fall.tiers().get(k);
                double back=-(t-tier.parameter())*fall.reachLength();
                if(back<0||back>4.5) continue;
                // Two blocks of cap under the bed of the pool above, the lowest bed of that pool round the column included.
                double bed=s.height();
                for(int[] d:SIDES) {
                    var n=model.column(x+d[0],z+d[1]);
                    if(Double.isFinite(n.water())&&n.water()>=tier.top()&&!Double.isFinite(n.fallingWater())) bed=Math.min(bed,n.height());
                }
                int bottom=tier.bottom(),top=Math.min((int)Math.floor(bed)-2,tier.top()-3);
                if(top<=bottom+1) continue;
                int[] out=new int[2+top-(bottom-1)+1];
                java.util.Arrays.fill(out,-1);out[0]=bottom-1;out[1]=top;boolean any=false;
                for(int y=bottom+1;y<=top;y++) {
                    double share=(y-bottom)/(double)(top+1-bottom);
                    if(back<rivers.recessDepth(fall,k,share,across)) {out[2+y-(bottom-1)]=AIR;any=true;}
                }
                if(!any) continue;
                // The pool reaches in under the lip wherever the recess is open at its foot.
                if(out[2+2]==AIR) {out[2]=SOURCE;out[3]=SOURCE;}
                return out;
            }
        }
        return null;
    }
}
