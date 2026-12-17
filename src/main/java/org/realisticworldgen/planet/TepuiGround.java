package org.realisticworldgen.planet;

import java.util.*;

/** R381. What a tepui is MADE of, block by block: the codes the chunk generator lays after the surface pass, the codes the
 *  report tool draws, and the codes the tests count. {@link Tepuis} says where the rock stands; this says what it is, what
 *  water stands on it, what grows where and where the falls are.
 *
 *  THE THREE BANDS, each its own place:
 *  <ul>
 *  <li>The SUMMIT is bare rock. Quartzite under a black CRUST -- the varnish of algae and lichen every long-exposed tepui
 *      surface carries, which is why a tepui reads black from below and pale where it has lately broken. In the clefts the
 *      rain leaves peat and standing water, and on the rock between them stand the plants that grow nowhere below: rosettes
 *      in mats on the bare crust, sun pitchers round the pools and in the wet seams, moss where a cleft holds soil.</li>
 *  <li>The WALL is quartzite again, crusted where it has stood and pale where a slab has lately come away. Its ledges --
 *      the treads of {@link Tepuis}'s staircase -- catch soil and grow ferns in the cracks, and everything inside the reach
 *      of a fall's mist is wet: moss over the rock and ferns on every ledge, which is exactly the dressing R242 already
 *      gives the foot of a waterfall, taken from {@link PlanetModel#sprayBand} rather than invented again here.</li>
 *  <li>The TALUS is what the wall has already dropped: BLOCKS THE SIZE OF HOUSES, angular, half-buried, leaning on each
 *      other, with soil and forest floor in the gaps between them. They are laid as blocks and not as relief because a
 *      height field cannot hold one: the gaps between them have rock over air.</li>
 *  </ul>
 *  THE FALLS are built as the river's falls are ({@link FallBlocks}), which is the one kind of water in this game that
 *  stands still while it pours: still water on the lip, a block of thin flowing water leaving it, falling water the whole
 *  height, and a pool at the foot it lands in. Every block of that is a fixed point of the fluid ticks -- the lip's water
 *  is still, the thin top is fed from beside it and only falls, falling water over falling water never spreads, and the
 *  last of it stands on the pool -- so nothing moves when the fall is ticked, and the client's spray, mist and voice
 *  (WaterfallSpray, R242) find its foot from the blocks exactly as they find a river's. The first falls here were a
 *  curtain of still water hanging in the air, breaking into strands and ending at a mist line, which the game runs off
 *  the wall the moment anything beside it updates (4,066 blocks newly wet within forty ticks of MEDIUM's tallest); the
 *  user chose this instead ("just vanilla waterfalls ... those look really good").
 *
 *  What is the tepui's own is where the water is: {@link Curtain}'s NOTCH is cut into the rim where the summit's
 *  drainage leaves it ({@link Tepuis.Fall}), its still water at the lip's level, and a wide outlet is split by ribs of the
 *  rim into as many as three strands; each strand's SHEET is the column of the wall face outside it, cut clean down the
 *  whole height of the wall so the water falls free beside the sheer face; and its PLUNGE POOL is sunk at the foot, into
 *  the wall's lowest ledges and the talus, and held by a RIM wherever the ground round it is lower than its water. */
public final class TepuiGround {
    private TepuiGround() {}

    /** What the build lays at a block. KEEP leaves what the surface pass put there. */
    public enum Lay {KEEP,AIR,QUARTZITE,CRUST,BOULDER,SOIL,PEAT,MOSS,PODZOL,COARSE,WATER,FALL,SHEET,POOL,FILL,SEAL,
        ROSETTE,PITCHER,MOSS_CARPET,FERN,LARGE_FERN_LOWER,LARGE_FERN_UPPER,BUSH,GLOW_LICHEN,WALL_FERN,HANGING_MOSS,HANGING_MOSS_TIP}

    /** How deep the crust of algae and lichen goes into a face that has stood, in blocks. */
    public static final int CRUST_DEPTH=2;
    /** How deep the tepui's own rock replaces whatever the surface pass laid, under the summit and the wall. */
    public static final int ROCK_DEPTH=9;
    /** House-sized: the smallest and biggest half-width of a fallen block, in blocks, and the mean spacing of their lattice
     *  before it is jittered off it. */
    public static final double BLOCK_MIN=1.8,BLOCK_MAX=5.4,BLOCK_CELL=13;
    /** And a second, finer lattice of smaller blocks between them, so a talus is not one size of boulder on one spacing. */
    public static final double CHIP_MIN=.9,CHIP_MAX=2.3,CHIP_CELL=6;
    /** A column's part in a fall: the notch's still water at the lip, the sheet down the face, the plunge pool, its rim. */
    public static final byte NOTCH=1,SHEET=2,BASIN=3,RIM=4;
    /** Blocks of rock laid under a plunge pool's bed, so no cave the noise left under it can drain it. */
    public static final int SEAL=3;

    /** One fall, resolved: where its water leaves and lands, how wide it is, and the columns it is built in -- {@code lip}
     *  the level of the notch's still water and the sheet's top, {@code pool} the plunge pool's surface and {@code bed} its
     *  floor, and {@code roles} every column's part in it, keyed as {@link #key}. {@code reachDown} is 1: every fall reaches
     *  its pool now. */
    public record Curtain(Tepuis.Fall fall,double lipY,double footY,double nx,double nz,double width,double reachDown,
                          int lip,int pool,int bed,Map<Long,Byte> roles) {
        public double drop() {return lipY-footY;}
        /** This column's part in the fall, or 0. */
        public byte role(int x,int z) {Byte r=roles.get(key(x,z));return r==null?0:r;}
    }
    static long key(int x,int z) {return (long)x<<32^(z&0xFFFFFFFFL);}
    /** The ground a column really has: the model's own column's top block (Sample.top), which is what the terrain lays. */
    static int groundAt(Tepuis owner,int x,int z) {
        var model=owner.model();
        return model.column(x,z).top(model.config.seaLevel());
    }

    /** Everything the build needs to know about one block column of a tepui, resolved once. */
    public static final class Column {
        public final Tepuis owner;
        public final Tepuis.Tepui tepui;
        public final Tepuis.Band band;
        public final int x,z;
        /** The tepui's own ground at this column, in world Y. */
        public final int ground;
        /** The level standing water reaches here, or Integer.MIN_VALUE where none stands. */
        public final int pool;
        /** How much of the mist of every fall reaches this column, 0..1: what makes the wall wet. */
        public final double mist;
        /** How far out of the rim this column stands, in blocks, and how deep the talus is under it. */
        public final double out,talus;
        private final List<Curtain> curtains;
        private final long hash;
        /** This column's part in a fall ({@link #NOTCH}, {@link #SHEET}, {@link #BASIN}, {@link #RIM}) and the fall, or 0
         *  and null. */
        public final byte role;
        public final Curtain plunge;
        /** The fall whose plunge pool or sheet this column stands beside, or null: its voids at the pool's levels -- a cave
         *  the noise left in the wall behind the pool -- are sealed with rock, or the pool runs into them. */
        public final Curtain beside;
        /** The lip of the fall whose notch this column stands beside, or Integer.MIN_VALUE: its voids at the lip -- ground the
         *  noise left lower than the tepui's own -- are sealed, or the notch's water runs into them. */
        public final int lipSeal;
        /** The top block the world itself has here (the model's column). The tepui's cap and wall stand on it: wherever it
         *  is lower than the tepui's own ground, the build fills the difference with the tepui's rock. */
        public final int world;
        /** Whether the model stands water on this column -- a river's channel or its banks, which the generator rebuilds to
         *  the model's own envelope, or a lake. The tepui is not built up over it: a river that runs through the foot of a
         *  wall keeps its slot through it rather than being dammed by the wall's rock. */
        public final boolean wet;
        /** The levels a summit pool beside this column stands at, from just over its floor to its surface, or an empty
         *  range: voids this column has there are sealed, or the pool runs into them. */
        public final int poolSealLo,poolSealHi;

        Column(Tepuis owner,Tepuis.Tepui t,Tepuis.Place p,int bx,int bz,List<Curtain> curtains,Tepuis.Summit summit) {
            this.owner=owner;tepui=t;band=p.band();x=bx;z=bz;this.curtains=curtains;
            out=p.out();talus=p.talus();
            int g=(int)Math.floor(t.base()+p.above());
            // What the pools and the falls are held by is the ground the world actually has, the model's own column
            // (Sample.top), and not the tepui's form alone: on terrain 137 the bedding benches, pits and clefts put 57% of
            // summit columns a few blocks off floor(base + above), and a fall's notch that trusted the form stood against
            // air.
            var sample=owner.model().column(bx,bz);
            int world=sample.top(owner.model().config.seaLevel());
            this.world=world;
            // (The cap itself is sited off every channel and lake, and stands whole whatever the model has on it.)
            wet=band!=Tepuis.Band.SUMMIT&&(sample.channelBuilt(owner.model().config.seaLevel())
                    ||Double.isFinite(sample.water())&&sample.water()>sample.height());
            hash=Noise.mix(t.seed()^(long)bx*0x9E3779B97F4A7C15L^(long)bz*0xC2B2AE3D27D4EB4FL);
            int water=Integer.MIN_VALUE;
            byte part=0;Curtain in=null;
            for(var c:curtains) {byte r=c.role(bx,bz);if(r!=0) {part=r;in=c;break;}}
            role=part;plunge=in;
            Curtain next=null;
            if(part!=SHEET&&part!=BASIN) for(var c:curtains) for(int[] d:SIDES) {
                byte r=c.role(bx+d[0],bz+d[1]);
                if(r==SHEET||r==BASIN) {next=c;break;}
            }
            beside=next;
            int sealLip=Integer.MIN_VALUE;
            if(part!=NOTCH) for(var c:curtains) for(int[] d:SIDES) if(c.role(bx+d[0],bz+d[1])==NOTCH) sealLip=Math.max(sealLip,c.lip());
            lipSeal=sealLip;
            if(part==NOTCH) {g=in.lip()-1;water=in.lip();}
            else if(part==SHEET||part==BASIN) {g=in.bed();water=in.pool();}
            else if(part==RIM) g=Math.max(g,in.pool());
            else if(band==Tepuis.Band.SUMMIT&&summit!=null) {
                water=poolAt(owner,t,summit,bx,bz,p);
                // THE RIM. A pool the solve left standing in a column at the summit's edge has the wall for its side there,
                // and the wall's top is the cliff's ledge, tens of blocks down: MEDIUM's first tepui at seed 847 had 79
                // blocks of pool water against the air over the drop, 140 faces, all at the rim. Such a column is the
                // pool's lip instead, raised dry to the pool's level, and the pool behind it is held by it.
                if(water!=Integer.MIN_VALUE) for(int[] d:SIDES) {
                    var n=owner.place(t,bx+d[0]+.5,bz+d[1]+.5);
                    // A fall's sheet and plunge pool beside it are cut down to the pool at the foot. The wall is built up to
                    // its own form wherever the world's ground there is lower.
                    int beside=groundAt(owner,bx+d[0],bz+d[1]);
                    if(n.band()==Tepuis.Band.WALL) beside=Math.max(beside,(int)Math.floor(t.base()+n.above()));
                    for(var c:curtains) {byte r=c.role(bx+d[0],bz+d[1]);if(r==SHEET||r==BASIN) beside=Math.min(beside,c.pool());}
                    if(n.band()==Tepuis.Band.SUMMIT||beside>=water) continue;
                    g=Math.max(g,water);water=Integer.MIN_VALUE;
                    break;
                }
                // THE LIP. The solve runs on a grid and a pool's edge is decided a block at a time, so a column the solve
                // left dry, or holding a lower pool, could stand under the water of the pool beside it: SMALL's first tepui
                // at seed 847 had 17 faces of pool water against the air over such a column, and the first ticks ran them
                // out over the cap. Such a column is raised to the highest pool beside it, dry, which is the sill a real
                // summit pool is held by.
                int need=Integer.MIN_VALUE;
                for(int[] d:SIDES) {
                    int nx=bx+d[0],nz=bz+d[1];
                    var n=owner.place(t,nx+.5,nz+.5);
                    if(n.band()!=Tepuis.Band.SUMMIT) continue;
                    need=Math.max(need,poolAt(owner,t,summit,nx,nz,n));
                }
                if(need>Math.max(Math.max(g,world),water)) {g=need;water=Integer.MIN_VALUE;}
            }
            ground=g;
            pool=water;
            int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            if(summit!=null||band!=Tepuis.Band.SUMMIT) {
                var solved=owner.summitOf(t);
                for(int[] d:SIDES) {
                    int nx=bx+d[0],nz=bz+d[1];
                    var n=owner.place(t,nx+.5,nz+.5);
                    if(n.band()!=Tepuis.Band.SUMMIT) continue;
                    int level=poolAt(owner,t,solved,nx,nz,n);
                    if(level==Integer.MIN_VALUE) continue;
                    int floor=Math.max((int)Math.floor(t.base()+n.above()),groundAt(owner,nx,nz));
                    lo=Math.min(lo,floor+1);hi=Math.max(hi,level);
                }
            }
            poolSealLo=lo;poolSealHi=hi;
            double wet=0;
            for(var c:curtains) wet=Math.max(wet,mistAt(c,bx,bz));
            mist=wet;fallTop=part==SHEET?in.lip()+1:Integer.MIN_VALUE;
        }
        /** The level a summit pool stands at in a column, or Integer.MIN_VALUE where none does: a pool stands where the
         *  cap's own filled surface is over its rock, and never deeper than the rock it stands on -- the solve runs on a grid
         *  and a column is a block, so the block's own ground decides. */
        private static int poolAt(Tepuis owner,Tepuis.Tepui t,Tepuis.Summit summit,int x,int z,Tepuis.Place p) {
            // A fall's notch holds still water at the lip, which the rim round it is raised to hold like any pool's.
            for(var c:owner.curtains(t)) if(c.role(x,z)==NOTCH) return c.lip();
            return rawPool(t,summit,x,z,p);
        }
        /** The pool the summit's own solve stands in a column, before any fall is cut. */
        static int rawPool(Tepuis.Tepui t,Tepuis.Summit summit,int x,int z,Tepuis.Place p) {
            double level=summit.level(x,z);
            return !Double.isNaN(level)&&level>p.above()+Tepuis.POOL_MIN?(int)Math.floor(t.base()+level):Integer.MIN_VALUE;
        }
        /** The highest block any fall can put water in over this column, or Integer.MIN_VALUE where none can. The build
         *  walks to here and no further: a tepui column that carries no curtain has nothing two hundred blocks over its
         *  own ground and must not pay to find that out for every block of the wall it stands under. */
        public final int fallTop;
        private static double mistAt(Curtain c,double bx,double bz) {
            double px=bx+.5-c.fall().rimX(),pz=bz+.5-c.fall().rimZ();
            double along=px*c.nx()+pz*c.nz(),across=px*-c.nz()+pz*c.nx();
            if(along<-6||along>34) return 0;
            double spread=c.width()*1.3+10;
            return Noise.clamp(1-Math.hypot(Math.max(0,along-2)/22,across/spread),0,1);
        }
        /** Whether a fallen block of the cap stands over this point. Ellipsoids on a jittered lattice, so they lean on each
         *  other and leave gaps a player can walk into, which is what a talus of house-sized blocks is. */
        /** The fallen blocks whose reach covers this column, resolved once: each is a centre, three half-widths, a turn and
         *  its own hash. Nine lattice cells, each asking the tepui's form where the talus it lies on stands -- which is far
         *  too much arithmetic to repeat for every block of a column, so it is done once here. */
        private double[] blocks;
        private double[] blocks() {
            var made=blocks;
            if(made!=null) return made;
            var found=new double[18*8];int n=0;
            for(int pass=0;pass<2;pass++) {
                double cell=pass==0?BLOCK_CELL:CHIP_CELL,lo=pass==0?BLOCK_MIN:CHIP_MIN,hi=pass==0?BLOCK_MAX:CHIP_MAX;
                long salt=pass==0?0xB01DL:0xC41DL;
                int cx=Math.floorDiv(x,(int)cell),cz=Math.floorDiv(z,(int)cell);
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    long h=Noise.mix(tepui.seed()^salt^(long)(cx+dx)*0x9E3779B97F4A7C15L^(long)(cz+dz)*0x632BE59BD9B4E019L);
                    double bx=(cx+dx)*cell+cell*Noise.unit(h^1),bz=(cz+dz)*cell+cell*Noise.unit(h^2);
                    var p=owner.place(tepui,bx,bz);
                    // A block only lies where the wall has dropped one: on the talus, thickest right under the face, and
                    // thinning to nothing out where the apron dies away.
                    double bank=p.talus();
                    if(bank<1.2||p.band()==Tepuis.Band.SUMMIT) continue;
                    if(Noise.unit(h^3)>Noise.clamp(bank/11,.08,.95)) continue;
                    double r=lo+(hi-lo)*Math.pow(Noise.unit(h^4),1.5);
                    double ry=r*(.50+.7*Noise.unit(h^5)),rx=r*(.75+.6*Noise.unit(h^6)),rz=r*(.75+.6*Noise.unit(h^7));
                    // Half buried, and tipped: the turn comes out of the cell's own hash rather than a matrix a block.
                    double by=tepui.base()+p.above()+ry*(.25+.5*Noise.unit(h^8));
                    double turn=6.2831853*Noise.unit(h^9);
                    found[n*8]=bx;found[n*8+1]=bz;found[n*8+2]=by;found[n*8+3]=rx;found[n*8+4]=ry;found[n*8+5]=rz;
                    found[n*8+6]=turn;found[n*8+7]=Double.longBitsToDouble(h|1);
                    n++;
                }
            }
            blocks=made=java.util.Arrays.copyOf(found,n*8);
            return made;
        }
        private boolean bouldered(int y) {
            if(talus<1.2&&band!=Tepuis.Band.TALUS) return false;
            double[] b=blocks();
            for(int i=0;i<b.length;i+=8) {
                double rx=b[i+3],ry=b[i+4],rz=b[i+5];
                if(y+.5>b[i+2]+ry+1) continue;
                double a=Math.cos(b[i+6]),c=Math.sin(b[i+6]);
                double ux=(x+.5-b[i])*a+(z+.5-b[i+1])*c,uz=-(x+.5-b[i])*c+(z+.5-b[i+1])*a;
                double across=ux*ux/(rx*rx)+uz*uz/(rz*rz);
                if(across>=1) continue;
                long h=Double.doubleToRawLongBits(b[i+7]);
                // Angular, not round: the surface is pushed in and out by a field, so a block has corners and flat faces.
                double rough=.16*Noise.value(h^0xAL,ux*.55,(y-b[i+2])*.55,uz*.55)+.09*Noise.value(h^0xBL,ux*1.7,(y-b[i+2])*1.7,uz*1.7);
                double top=b[i+2]+ry*Math.sqrt(Math.max(0,1+rough-across));
                // BEDDED, not balanced. A block was laid only where the ellipsoid covered the point, and the ground under
                // the downhill half of one on a slope is metres lower -- so the render of a talus showed blocks standing
                // in the air on a stalk. A fallen block is filled from its top down to this column's own ground, which is
                // what a house-sized slab half buried in its own debris actually is, and nothing of it can float.
                if(y+.5<=top&&y>=Math.min(ground,world)) return true;
            }
            return false;
        }
        /** The lowest block the build lays in this column: under its ground's own rock -- the tepui's or the world's,
         *  whichever is lower, since the cap and the wall are built up from the world's -- or under the plunge pool it holds
         *  or stands beside, with the seal under that pool. */
        public int lowest() {
            int low=Math.min(ground,world)-ROCK_DEPTH-1;
            if(plunge!=null) low=Math.min(low,plunge.bed()-SEAL);
            if(beside!=null) low=Math.min(low,beside.bed()-SEAL);
            if(lipSeal!=Integer.MIN_VALUE) low=Math.min(low,lipSeal-1);
            if(poolSealLo!=Integer.MAX_VALUE) low=Math.min(low,poolSealLo);
            return low;
        }
        /** The highest block this column can carry: the ground, its plants, and any fallen block standing on it. Nothing of
         *  a fall is included -- that hangs in the air far above -- so a walk that uses this must still ask for water. */
        public int ceiling() {
            // A pool can stand well over the ground the form gives, where the world's own ground is higher than it.
            int top=Math.max(ground+3,pool==Integer.MIN_VALUE?Integer.MIN_VALUE:pool+2);
            double[] b=blocks();
            for(int i=0;i<b.length;i+=8) top=Math.max(top,(int)Math.ceil(b[i+2]+b[i+4])+1);
            return top;
        }
        /** The block the build lays at y. {@code surface} is the column's top solid block as the surface pass left it. */
        public Lay at(int y,int surface) {
            if(role!=0) {var laid=fall(y,surface);if(laid!=null) return laid;}
            if(band==Tepuis.Band.NONE) return Lay.KEEP;
            var laid=ordinary(y,surface);
            if(laid!=Lay.KEEP) return laid;
            // The voids beside a summit pool at its levels.
            if(y>=poolSealLo&&y<=poolSealHi) return Lay.SEAL;
            if(beside!=null&&y<=beside.pool()&&y>=beside.bed()-SEAL) return Lay.SEAL;
            if(lipSeal!=Integer.MIN_VALUE&&(y==lipSeal||y==lipSeal-1)) return Lay.SEAL;
            return Lay.KEEP;
        }
        /** The block the build lays at y where no fall asks for anything. */
        private Lay ordinary(int y,int surface) {

            int top=band==Tepuis.Band.TALUS||wet?surface:Math.max(ground,surface);
            if(y>top) {
                if(pool!=Integer.MIN_VALUE&&y<=pool) return Lay.WATER;
                if(bouldered(y)) return Lay.BOULDER;
                var growth=growth(y,top);
                return growth;
            }
            if(band==Tepuis.Band.TALUS) {
                if(bouldered(y)) return Lay.BOULDER;
                return y==top?floor():Lay.KEEP;
            }
            if(y==top&&pool!=Integer.MIN_VALUE) return Lay.PEAT;
            if(y>top-CRUST_DEPTH) return exposed(y)?Lay.CRUST:Lay.QUARTZITE;
            if(y>top-ROCK_DEPTH||y>=surface) return Lay.QUARTZITE;
            return Lay.KEEP;
        }
        /** What a fall lays in this column at y, or null where the column is laid as it would be without one. */
        private Lay fall(int y,int surface) {
            int lip=plunge.lip(),level=plunge.pool(),bed=plunge.bed();
            switch(role) {
                case NOTCH -> {
                    // The rim cut down to the lip: still water in the notch, on a floor of the cap's own rock.
                    if(y>lip) return Lay.AIR;
                    if(y==lip) return Lay.POOL;
                    if(y==lip-1) return Lay.FILL;
                    return null;
                }
                case SHEET -> {
                    // The face cut clean down the whole height: the thin top leaving the notch, the falling water under it,
                    // and the plunge pool it lands in.
                    if(y>lip) return Lay.AIR;
                    if(y==lip) return Lay.SHEET;
                    if(y>level) return Lay.FALL;
                    if(y>bed) return Lay.POOL;
                    if(y>=Math.min(bed-SEAL,surface)) return Lay.FILL;
                    return null;
                }
                case BASIN -> {
                    // The bed and its seal, built up from the world's ground wherever that is lower than the seal.
                    if(y>level) return Lay.AIR;
                    if(y>bed) return Lay.POOL;
                    if(y>=Math.min(bed-SEAL,surface)) return Lay.FILL;
                    return null;
                }
                case RIM -> {
                    // Ground lower than the pool's water raised to it, and nothing the ground already holds replaced. The
                    // surface handed in is the first block OVER the ground (the generator reads it off a heightmap), so the
                    // raise starts there: started a block higher it left the rim's top standing over one of air.
                    if(y>level||y<surface) return null;
                    if(band==Tepuis.Band.TALUS||band==Tepuis.Band.NONE) {
                        if(y<level) return Lay.SOIL;
                        var face=band==Tepuis.Band.NONE?Lay.KEEP:floor();
                        return face==Lay.KEEP?Lay.COARSE:face;
                    }
                    return Lay.FILL;
                }
                default -> {return null;}
            }
        }
        /** Bare rock the weather has had at it: the crust, broken where a slab has lately come away and the rock under it
         *  is still pale. Never a continuous skin, which would read as paint. */
        private boolean exposed(int y) {
            // Read at twenty-three blocks this drew pale BLOTCHES over the open cap, which is a crust nobody has ever seen.
            // A crust is broken where a slab has lately come away, so the pale rock is a speckle a block or two across
            // following the breaks, and the mist keeps the crust thickest of all.
            //
            // And it is read in Y as well as in X and Z. Read on the ground plane alone every column of a vertical face
            // carried one answer from its top to its foot, and a two-hundred-block wall was ruled in pale and dark
            // STRIPES the whole way down -- a lattice on the most visible surface this landform has (R168). A scar on a
            // face is a slab-sized patch, so it is as tall as it is wide.
            double scar=.62*Noise.value(tepui.seed()^0xC205L,x/15.0,y/13.0,z/15.0)
                    +.38*Noise.value(tepui.seed()^0xC206L,x/4.4,y/5.2,z/4.4);
            return scar>-.50+.46*Noise.clamp(out/45,0,1)-.34*mist;
        }
        /** The ground between the fallen blocks of the talus: forest floor, thinning to bare grit right under the face. */
        private Lay floor() {
            double soil=Noise.clamp(talus/14,0,1);
            double patch=.7*Noise.value(tepui.seed()^0xF100L,x/9.3,0,z/6.8)+.3*Noise.value(tepui.seed()^0xF101L,z/3.1,0,x/3.1);
            if(mist>.35) return patch>-.2?Lay.MOSS:Lay.PODZOL;
            if(soil>.55) return patch>.35?Lay.PODZOL:Lay.KEEP;
            return patch>.2?Lay.COARSE:patch<-.5?Lay.MOSS:Lay.KEEP;
        }
        /** What stands in the air over the ground: the summit's own plants, the wall's ferns and the talus's undergrowth. */
        private Lay growth(int y,int top) {
            if(y==top+1) {
                double roll=(hash>>>11)*0x1.0p-53;
                double wet=tepui.wet();
                if(band==Tepuis.Band.SUMMIT) {
                    boolean beside=pool!=Integer.MIN_VALUE||besidePool();
                    // Sun pitchers stand in the wet seams and round the pools; rosettes make mats on the open crust; moss
                    // where a cleft has held soil long enough. The bare rock between them is most of the summit.
                    if(beside) return roll<.07?Lay.PITCHER:roll<.24?Lay.MOSS_CARPET:Lay.KEEP;
                    double deep=owner.clefts(tepui,x+.5,z+.5);
                    if(deep>4) return roll<.06+.09*wet?Lay.PITCHER:roll<.24+.2*wet?Lay.MOSS_CARPET:roll<.30?Lay.FERN:Lay.KEEP;
                    // Rosettes grow in MATS and not as a scatter: a plant every seventh block over a whole summit is a
                    // lawn, and a tepui's open crust is bare rock with a mat of them here and there on it.
                    double mat=Noise.clamp(.55*Noise.value(tepui.seed()^0x9202L,x/31.0,0,z/31.0)
                            +.45*Noise.value(tepui.seed()^0x9203L,x/9.0,0,z/9.0),-1,1);
                    double mats=Noise.clamp(mat*1.7-.30,0,1);
                    return roll<(.06+.34*wet)*mats?Lay.ROSETTE:roll<.045&&wallFace(y)>=0?Lay.GLOW_LICHEN:Lay.KEEP;
                }
                if(band==Tepuis.Band.WALL) {
                    boolean face=wallFace(y)>=0;
                    // A ledge: soil in the cracks, ferns out of the face, moss where the mist reaches.
                    if(mist>.3) return roll<.34?Lay.MOSS_CARPET:roll<.50?Lay.FERN:roll<.56&&face?Lay.WALL_FERN:Lay.KEEP;
                    return roll<.11?(face?Lay.WALL_FERN:Lay.KEEP):roll<.17?Lay.FERN:roll<.20?Lay.ROSETTE:Lay.KEEP;
                }
                // The talus: forest floor between the blocks. The biome's own tree features plant the forest over it.
                if(roll<.20+.25*wet) return Lay.FERN;
                if(roll<.30+.25*wet) return Lay.LARGE_FERN_LOWER;
                if(roll<.40+.2*wet) return Lay.MOSS_CARPET;
                if(roll<.46) return Lay.BUSH;
                return Lay.KEEP;
            }
            if(y==top+2) {
                double roll=(hash>>>11)*0x1.0p-53;
                if(band==Tepuis.Band.TALUS&&roll>=.20+.25*tepui.wet()&&roll<.30+.25*tepui.wet()) return Lay.LARGE_FERN_UPPER;
            }
            return Lay.KEEP;
        }
        /** Which way a fern or a lichen on the face at {@code y} looks: away from the rock it grips, as an index into
         *  {@link #SIDES}, or -1 where no neighbouring column has rock there.
         *
         *  Asked of the RULE and never of the blocks already laid. A neighbouring column can be in the next chunk, and a
         *  build that read it back got a different answer depending on which chunk was built first -- which is a world
         *  that does not generate the same twice, and is what the block test caught. */
        public int wallFace(int y) {
            for(int k=0;k<4;k++) {
                var p=owner.place(tepui,x+.5+SIDES[k][0],z+.5+SIDES[k][1]);
                if(p.band()==Tepuis.Band.NONE) continue;
                if(y<=tepui.base()+p.above()) return k;
            }
            return -1;
        }
        private boolean besidePool() {
            var summit=owner.summitOf(tepui);
            for(int[] d:SIDES) {
                double level=summit.level(x+d[0]*2,z+d[1]*2);
                var p=owner.place(tepui,x+d[0]*2.,z+d[1]*2.);
                if(!Double.isNaN(level)&&level>p.above()+Tepuis.POOL_MIN) return true;
            }
            return false;
        }
        private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    }

    /** The curtains of a tepui's falls, resolved once from its summit's outlets, each with the columns it is built in. A
     *  fall whose columns another fall of the same tepui has already taken, or whose drop is too small to fall, is left
     *  out: the summit's water there stands at the rim as any pool's does. */
    public static List<Curtain> curtains(Tepuis owner,Tepuis.Tepui t) {
        var summit=owner.summitOf(t);
        var out=new ArrayList<Curtain>();
        var taken=new HashSet<Long>();
        for(var fall:summit.falls) {
            double ux=fall.rimX()-t.x(),uz=fall.rimZ()-t.z(),len=Math.hypot(ux,uz);
            if(len<1e-6) continue;
            ux/=len;uz/=len;
            double lipY=t.base()+fall.lip();
            // Walk out from the rim until the wall has landed: that is where the water arrives.
            double footY=t.base();
            for(double d=2;d<=140;d+=2) {
                var p=owner.place(t,fall.rimX()+ux*d,fall.rimZ()+uz*d);
                if(p.band()==Tepuis.Band.TALUS||p.band()==Tepuis.Band.NONE) {footY=t.base()+p.above();break;}
            }
            double width=Noise.clamp(1.6+Math.sqrt(fall.catchment())/26,1.6,8);
            var built=plunge(owner,t,summit,fall,ux,uz,lipY,footY,width,taken);
            if(built!=null) out.add(built);
        }
        return List.copyOf(out);
    }
    /** How far below its lip a fall has to land to be a fall at all, in blocks. */
    static final int LEAST_DROP=6;
    /** THE NOTCH, THE SHEET, THE PLUNGE POOL AND ITS RIM of one fall, or null where it cannot be built.
     *  <ul>
     *  <li>NOTCH: the summit's edge columns across the outlet -- split by ribs of rim into as many as three strands where
     *      the outlet is wide -- cut down to the lip, with still water at the lip's level. The lip is the outlet's own level
     *      or the highest summit pool beside the notch, so no pool stands over it.</li>
     *  <li>SHEET: every column beside the notch that is not summit: the thin water leaving it, and the falling water to the
     *      pool. A sheet column with the notch on three sides would spread its water sideways off the lip, so it is taken
     *      into the notch instead.</li>
     *  <li>BASIN: the plunge pool, an oval out from the foot of the face under the sheet, cut into the wall's lowest ledges
     *      and the talus down to its bed. Its level is the talus at the foot.</li>
     *  <li>RIM: every column beside the pool off the cap, the country's beyond the tepui included, built up to the pool's
     *      water from whatever ground the world has there.</li>
     *  </ul> */
    private static Curtain plunge(Tepuis owner,Tepuis.Tepui t,Tepuis.Summit summit,Tepuis.Fall fall,double ux,double uz,
                                  double lipY,double footY,double width,Set<Long> taken) {
        double half=width/2,drop=Math.max(4,lipY-footY);
        int strands=width<3.5?1:width<6?2:3;
        double spacing=width/strands,strandHalf=Math.max(.6,spacing/2-.6);
        double ra=Math.min(9,3.5+.4*half+drop/60),rb=Math.min(10,half+2+drop/80),ac=ra-2.5;
        int depth=(int)Noise.clamp(2+drop/50,2,6);
        double reach=ac+ra+2,wide=rb+2;
        // The window the fall is built in, in blocks.
        int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,z0=Integer.MAX_VALUE,z1=Integer.MIN_VALUE;
        for(double a:new double[]{-4,reach}) for(double b:new double[]{-wide,wide}) {
            double wx=fall.rimX()+ux*a-uz*b,wz=fall.rimZ()+uz*a+ux*b;
            x0=Math.min(x0,(int)Math.floor(wx)-1);x1=Math.max(x1,(int)Math.ceil(wx)+1);
            z0=Math.min(z0,(int)Math.floor(wz)-1);z1=Math.max(z1,(int)Math.ceil(wz)+1);
        }
        var places=new HashMap<Long,Tepuis.Place>();
        java.util.function.BiFunction<Integer,Integer,Tepuis.Place> at=(x,z)->places.computeIfAbsent(key(x,z),k->owner.place(t,x+.5,z+.5));
        // The notch.
        var notch=new HashSet<Long>();
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            if(at.apply(x,z).band()!=Tepuis.Band.SUMMIT) continue;
            double px=x+.5-fall.rimX(),pz=z+.5-fall.rimZ();
            double a=px*ux+pz*uz,b=-px*uz+pz*ux;
            if(a<-3||a>2) continue;
            boolean strand=false;
            for(int k=0;k<strands;k++) if(Math.abs(b-(-half+spacing*(k+.5)))<=strandHalf) strand=true;
            if(!strand) continue;
            boolean edge=false;
            for(int[] d:ALL_SIDES) if(at.apply(x+d[0],z+d[1]).band()!=Tepuis.Band.SUMMIT) edge=true;
            if(edge) notch.add(key(x,z));
        }
        if(notch.isEmpty()) return null;
        // The sheet: every column beside the notch that is not the cap. A sheet column with the notch on three sides would
        // spread its water sideways off the lip (a thin block beside three still ones does), so the notch gives up the
        // column of it deepest into the cap there, which the rim round it then holds dry, until none is.
        var sheet=new HashSet<Long>();
        for(int pass=0;pass<8;pass++) {
            sheet.clear();
            for(long k:notch) {
                int x=(int)(k>>32),z=(int)k;
                for(int[] d:ALL_SIDES) {
                    long n=key(x+d[0],z+d[1]);
                    if(!notch.contains(n)&&at.apply(x+d[0],z+d[1]).band()!=Tepuis.Band.SUMMIT) sheet.add(n);
                }
            }
            long given=Long.MIN_VALUE;
            for(long k:sheet) {
                int x=(int)(k>>32),z=(int)k,c=0;double deepest=Double.MAX_VALUE;long which=0;
                for(int[] d:ALL_SIDES) {
                    long n=key(x+d[0],z+d[1]);
                    if(!notch.contains(n)) continue;
                    c++;
                    double a=(x+d[0]+.5-fall.rimX())*ux+(z+d[1]+.5-fall.rimZ())*uz;
                    if(a<deepest) {deepest=a;which=n;}
                }
                if(c>=3) {given=which;break;}
            }
            if(given==Long.MIN_VALUE) break;
            notch.remove(given);
            if(notch.isEmpty()) return null;
        }
        for(long k:sheet) if(at.apply((int)(k>>32),(int)k).band()==Tepuis.Band.NONE) return null;
        // The lip: the outlet's level, or the highest summit pool standing against the notch.
        int lip=(int)Math.floor(lipY);
        for(long k:notch) {
            int x=(int)(k>>32),z=(int)k;
            for(int[] d:ALL_SIDES) {
                int nx=x+d[0],nz=z+d[1];
                if(notch.contains(key(nx,nz))) continue;
                var n=at.apply(nx,nz);
                if(n.band()==Tepuis.Band.SUMMIT) lip=Math.max(lip,Column.rawPool(t,summit,nx,nz,n));
            }
        }
        // The plunge pool.
        var basin=new HashSet<>(sheet);
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            long k=key(x,z);
            if(notch.contains(k)) continue;
            var p=at.apply(x,z);
            if(p.band()==Tepuis.Band.SUMMIT||p.band()==Tepuis.Band.NONE) continue;
            double px=x+.5-fall.rimX(),pz=z+.5-fall.rimZ();
            double a=px*ux+pz*uz,b=-px*uz+pz*ux;
            if((a-ac)*(a-ac)/(ra*ra)+b*b/(rb*rb)<=1) basin.add(k);
        }
        int level=(int)Math.floor(footY);
        if(lip-level<LEAST_DROP) return null;
        var roles=new HashMap<Long,Byte>();
        for(long k:notch) roles.put(k,NOTCH);
        for(long k:basin) roles.put(k,sheet.contains(k)?SHEET:BASIN);
        for(long k:basin) {
            int x=(int)(k>>32),z=(int)k;
            for(int[] d:ALL_SIDES) {
                int nx=x+d[0],nz=z+d[1];long n=key(nx,nz);
                if(roles.containsKey(n)) continue;
                // Every column round the pool off the cap is its rim, the country's beyond the tepui included, and is built up
                // to the pool's water from the ground the WORLD has there: the model's column and the blocks can disagree
                // by several blocks at the foot of a wall (seven at SMALL's first fall on terrain 138, where a pool measured
                // against the model's ground ran out over the country's).
                if(at.apply(nx,nz).band()==Tepuis.Band.SUMMIT) continue;
                roles.put(n,RIM);
            }
        }
        for(long k:roles.keySet()) if(taken.contains(k)) return null;
        taken.addAll(roles.keySet());
        return new Curtain(fall,lipY,footY,ux,uz,width,1,lip,level,level-depth,Map.copyOf(roles));
    }
    private static final int[][] ALL_SIDES={{1,0},{-1,0},{0,1},{0,-1}};
}
