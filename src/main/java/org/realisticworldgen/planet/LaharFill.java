package org.realisticworldgen.planet;

/** VX-11 (design section 10). Buried forests in lahar valleys. A lahar (a mudflow of ash and meltwater) runs down a stratovolcano's gullies, buries
 *  the forest that grew there and leaves a flat of mud; the next lahar buries that one in turn. A gully floor that a lahar filled is therefore not
 *  ash over gravel but a stack, from the surface down: mud, a buried forest floor (a layer of fallen logs lying one way, over a podzol or coarse
 *  dirt soil), a band of packed mud and mud, a second buried forest floor, mud. Dead trunks of the drowned forest still stand in it, their tops left sticking out of
 *  the mud as snags, and the stream that came after cut the flat into terraced hollows, whose walls show the layers in section.
 *
 *  <p>Pure, no Minecraft classes: every answer is a hash of the fill's seed and the position, so any order of chunks lays the same blocks.
 *  {@code VolcanoColumn} turns a {@link Piece} into a vanilla block (mud, packed mud, a wood's stripped log, podzol, coarse dirt);
 *  {@code VolcanoDecoration} lays what stands above the surface ({@link #poke}) and digs the hollows ({@link #cut}). A fill is laid as deep as
 *  {@link #DEPTH} blocks under the surface of the column, so a cut of up to {@link #CUT_MAX} blocks leaves layers to show. */
public final class LaharFill {
    private LaharFill() {}

    /** Blocks the fill is laid under the surface. */
    public static final int DEPTH=14;
    /** The shallowest a stream hollow is dug (deeper than the upper log layer, which is 2 or 3 under the surface, so a wall always shows it) and the deepest. */
    public static final int CUT_MIN=4,CUT_MAX=6;
    /** A hollow is dug where the field of {@link #cut} is over this level: about one column in six. */
    public static final double CUT_LEVEL=.38,CUT_SIZE=11;
    /** A trunk stands in a cell of this many blocks (one in {@link #TRUNK_SHARE} of the cells holds one): about one trunk per 85 m2. */
    public static final int TRUNK_CELL=7;
    public static final double TRUNK_SHARE=.58;
    /** A trunk is this many blocks tall, {@link #TRUNK_MIN} to {@link #TRUNK_MIN}+{@link #TRUNK_SPAN}-1. */
    public static final int TRUNK_MIN=3,TRUNK_SPAN=7;
    /** Logs lie in rows along one axis in fields of this many blocks; a row is made of runs of 6 blocks, of which one in five holds a log 3 to 5 long. */
    public static final int LOG_FIELD=20,LOG_RUN=6;
    public static final double LOG_RUN_SHARE=.2;
    /** The band of packed mud (the baked, orange pulse) under the upper forest floor, in blocks. */
    public static final int PACKED_BAND=2;

    /** What a block of the fill is. */
    public enum Piece {MUD,PACKED_MUD,PODZOL,COARSE_DIRT,LOG_X,LOG_Z,TRUNK}
    /** The tree of the drowned forest (the wood of its logs). */
    public enum Tree {OAK,SPRUCE,BIRCH,JUNGLE,ACACIA,DARK_OAK}
    /** A standing trunk of the buried forest: which forest floor it stands on (0 the upper, 1 the lower) and how many blocks tall it is. */
    public record Trunk(int forest,int height) {}

    private static long h(long seed,long a,long b,long c) {
        return Noise.mix(seed^a*0x9E3779B97F4A7C15L^b*0x632BE59BD9B4E019L^c*0x85EBCA6BL);
    }

    /** The depth under the surface of the log layer of forest floor {@code k} (0 or 1): the layer is one block of lying logs among mud, and the soil
     *  of the forest floor is the block under it. The upper is 2 or 3 under the surface, the lower 7 to 9. */
    public static int logLayer(long seed,int k) {
        int a0=2+(int)Math.floor(2*Noise.unit(h(seed,1,0,0)));
        if(k==0) return a0;
        return a0+2+3+(int)Math.floor(2*Noise.unit(h(seed,2,0,0)));
    }

    /** The trunk standing in a column, or null: one per cell of {@link #TRUNK_CELL} blocks at a hashed place in it, with shares by forest floor. */
    public static Trunk trunk(long seed,int x,int z) {
        int cx=Math.floorDiv(x,TRUNK_CELL),cz=Math.floorDiv(z,TRUNK_CELL);
        if(Noise.unit(h(seed,3,cx,cz))>=TRUNK_SHARE) return null;
        int tx=cx*TRUNK_CELL+(int)Math.floor(TRUNK_CELL*Noise.unit(h(seed,4,cx,cz))),tz=cz*TRUNK_CELL+(int)Math.floor(TRUNK_CELL*Noise.unit(h(seed,5,cx,cz)));
        if(tx!=x||tz!=z) return null;
        return new Trunk(Noise.unit(h(seed,6,cx,cz))<.7?0:1,TRUNK_MIN+(int)Math.floor(TRUNK_SPAN*Noise.unit(h(seed,7,cx,cz))));
    }
    /** How many blocks of a trunk stand ABOVE the surface of its column: a trunk of height h on forest floor k fills the h cells from the log layer
     *  upward ({@code logLayer - h + 1} to {@code logLayer} under the surface), so the tops that lie over the surface are the snags. 0 where no trunk
     *  stands or it is buried. */
    public static int poke(long seed,int x,int z) {
        var t=trunk(seed,x,z);
        return t==null?0:Math.max(0,t.height()-logLayer(seed,t.forest())-1);
    }

    /** The lying log of forest floor {@code k} at a column: 0 none, 1 along x, 2 along z. A field of {@link #LOG_FIELD} blocks has its logs all one way
     *  (the way the flow ran), in rows; each row is cut into runs, and one run in five holds a log of 3 to 5 blocks. */
    public static int lyingLog(long seed,int k,int x,int z) {
        long fieldHash=h(seed,8+k,Math.floorDiv(x,LOG_FIELD),Math.floorDiv(z,LOG_FIELD));
        boolean alongX=Noise.unit(fieldHash)<.5;
        int u=alongX?x:z,v=alongX?z:x;
        int shift=(int)Math.floor(LOG_RUN*Noise.unit(h(seed,10+k,v,alongX?1:2)));
        int run=Math.floorDiv(u+shift,LOG_RUN),at=Math.floorMod(u+shift,LOG_RUN);
        long runHash=h(seed,12+k,run,v*2L+(alongX?1:0));
        if(Noise.unit(runHash)>=LOG_RUN_SHARE) return 0;
        int len=3+(int)Math.floor(3*Noise.unit(runHash^0x4C06L));
        return at<len?(alongX?1:2):0;
    }

    /** The piece at {@code depth} blocks under the surface of a column of the fill, or null outside it. */
    public static Piece piece(long seed,int depth,int x,int z) {
        if(depth<0||depth>=DEPTH) return null;
        int a0=logLayer(seed,0),a1=logLayer(seed,1);
        var tr=trunk(seed,x,z);
        if(tr!=null) {
            int base=tr.forest()==0?a0:a1;
            if(depth<=base&&depth>base-tr.height()) return Piece.TRUNK;
        }
        if(depth==a0) {
            return switch(lyingLog(seed,0,x,z)) {case 1->Piece.LOG_X;case 2->Piece.LOG_Z;default->Piece.MUD;};
        }
        if(depth==a1) {
            return switch(lyingLog(seed,1,x,z)) {case 1->Piece.LOG_X;case 2->Piece.LOG_Z;default->Piece.MUD;};
        }
        if(depth==a0+1||depth==a1+1) return Noise.unit(h(seed,14,x,z*7L+depth))<.45?Piece.PODZOL:Piece.COARSE_DIRT;
        return depth>=a0+2&&depth<a0+2+PACKED_BAND?Piece.PACKED_MUD:Piece.MUD;
    }

    /** How deep a stream hollow is dug in a column: 0, or {@link #CUT_MIN} to {@link #CUT_MAX} blocks, in terraces (deeper in the middle of a hollow) of a
     *  noise {@link #CUT_SIZE} blocks across; a column that holds a trunk is never dug, so the trunk stands in the wall of the hollow beside it. */
    public static int cut(long seed,int x,int z) {
        if(trunk(seed,x,z)!=null) return 0;
        double v=Noise.value(seed^0xC07L,x/CUT_SIZE,.5,z/CUT_SIZE);
        if(v<CUT_LEVEL) return 0;
        return CUT_MIN+(v>.55?1:0)+(v>.7?1:0);
    }

    /** The tree of the drowned forest at a place, from the latitude (-1 to 1) and the moisture (0 to 1) the way the regions' trees are: spruce in the
     *  cold north, birch and oak in the temperate belt, dry acacia and wet jungle in the tropics, and dark oak in the wet temperate. Pure. */
    public static Tree tree(long seed,double latitude,double wet) {
        double lat=Math.abs(latitude),u=Noise.unit(h(seed,15,0,0));
        if(lat>.6) return Tree.SPRUCE;
        if(lat>.42) return u<.4?Tree.BIRCH:u<.55&&wet>.6?Tree.SPRUCE:Tree.OAK;
        if(lat<.25&&wet>.65) return Tree.JUNGLE;
        if(lat<.4&&wet<.3) return Tree.ACACIA;
        return wet>.7&&u<.5?Tree.DARK_OAK:u<.2?Tree.BIRCH:Tree.OAK;
    }
}
