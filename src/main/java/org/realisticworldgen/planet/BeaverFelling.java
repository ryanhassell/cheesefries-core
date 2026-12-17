package org.realisticworldgen.planet;

import java.util.*;

/** BEAVER-DAMS-V2, BV-6. THE PURE HALF OF THE FALLEN TREES ROUND A COLONY (the world half is
 *  {@code fabric.BeaverFellingDecoration}).
 *
 *  From play: "they also spawn with these cut down logs, take those away and do fallen logs instead. like a bunch of
 *  trees in the area become fallen log vanilla structures." A colony no longer lays gnawed stumps; instead some of the
 *  standing trees near its water come down and vanilla's own {@code minecraft:fallen_<species>_tree} lies where they
 *  stood. This class holds what can be decided without a world: which species have a vanilla fallen tree, and which
 *  leaves a felled tree takes with it.
 *
 *  <h2>The leaves</h2>
 *  A tree taken down leaves its crown in the air. Vanilla's own rule is that a leaf block stays only while a log is
 *  within six leaf-steps of it ({@code distance} 1 beside a log, one more through each leaf, 7 decays). So the crown of
 *  the felled tree is exactly the leaves of its species that NO REMAINING log reaches: a neighbour's trunk still holds the
 *  leaves it holds, and only an isolated crown goes. */
public final class BeaverFelling {
    private BeaverFelling() {}

    /** The most leaf-steps a log holds a leaf over: vanilla's {@code LeavesBlock.DECAY_DISTANCE} less one. */
    public static final int HOLD=6;

    /** The vanilla configured feature a felled tree of this wood becomes, or null for a species that has none (dark oak,
     *  pale oak, acacia, cherry, mangrove: they are left standing). A birch of 9 blocks or more is the super birch. */
    public static String featureId(String wood,int trunkHeight) {
        return switch(wood) {
            case "oak"->"fallen_oak_tree";
            case "birch"->trunkHeight>=9?"fallen_super_birch_tree":"fallen_birch_tree";
            case "spruce"->"fallen_spruce_tree";
            case "jungle"->"fallen_jungle_tree";
            case "poplar"->"fallen_poplar_tree";
            default->null;
        };
    }

    /** Whether a trunk is thicker than one block: any of the eight columns round its base holds the same log. Vanilla has
     *  no fallen tree of that girth and half of the trunk would be left standing, so the tree is left alone.
     *  {@code sameLog(dx, dz)} answers for the column offset from the base. */
    public static boolean isThick(java.util.function.BiPredicate<Integer,Integer> sameLog) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if((dx!=0||dz!=0)&&sameLog.test(dx,dz)) return true;
        return false;
    }

    /** What the leaf rule reads of a world, by block position. */
    public interface Probe {
        /** A log that STAYS standing (the tree being felled is already counted out). */
        boolean log(int x,int y,int z);
        /** Any leaf block at all: a connector in vanilla's distance rule, whatever its species. */
        boolean leaf(int x,int y,int z);
        /** A leaf the felling may take: of the felled tree's species and not placed by a player ({@code persistent == false}). */
        boolean removable(int x,int y,int z);
    }

    /** The leaves the felled tree takes with it: every {@link Probe#removable} leaf in the box that no remaining log
     *  holds within {@link #HOLD} leaf-steps. Logs up to {@link #HOLD} outside the box count, since they hold leaves
     *  inside it. Box bounds are inclusive. Returned in a fixed order (y, then z, then x). */
    public static List<int[]> strandedLeaves(Probe world,int x0,int y0,int z0,int x1,int y1,int z1) {
        var dist=new HashMap<Long,Integer>();
        var queue=new ArrayDeque<int[]>();
        int[][] faces={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(int y=y0-HOLD;y<=y1+HOLD;y++) for(int z=z0-HOLD;z<=z1+HOLD;z++) for(int x=x0-HOLD;x<=x1+HOLD;x++) {
            if(!world.log(x,y,z)) continue;
            for(var f:faces) {
                int a=x+f[0],b=y+f[1],c=z+f[2];
                if(!world.leaf(a,b,c)) continue;
                if(dist.putIfAbsent(pack(a,b,c),1)==null) queue.add(new int[]{a,b,c,1});
            }
        }
        while(!queue.isEmpty()) {
            var at=queue.poll();
            if(at[3]>=HOLD) continue;
            for(var f:faces) {
                int a=at[0]+f[0],b=at[1]+f[1],c=at[2]+f[2];
                if(!world.leaf(a,b,c)) continue;
                if(dist.putIfAbsent(pack(a,b,c),at[3]+1)==null) queue.add(new int[]{a,b,c,at[3]+1});
            }
        }
        var out=new ArrayList<int[]>();
        for(int y=y0;y<=y1;y++) for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++)
            if(world.removable(x,y,z)&&!dist.containsKey(pack(x,y,z))) out.add(new int[]{x,y,z});
        return out;
    }

    private static long pack(int x,int y,int z) {return ((long)x&0x3FFFFFF)<<38|((long)z&0x3FFFFFF)<<12|((long)y&0xFFF);}

    /** A colony and how far a block is from its water. */
    public record Near(BeaverColonies.Colony colony,int distance) {}

    /** The colony that decides a trunk's fate: among the colonies whose water is within reach the NEAREST (lowest id on a
     *  tie), so a trunk between two colonies has one answer in whatever order they are visited. Null when none is in reach. */
    public static Near nearestColony(List<BeaverColonies.Colony> colonies,int x,int z) {
        Near best=null;
        for(var colony:colonies) {
            int d=colony.waterDistance(x,z);
            if(d>BeaverColonies.FELL_REACH) continue;
            if(best==null||d<best.distance()||d==best.distance()&&colony.id<best.colony().id) best=new Near(colony,d);
        }
        return best;
    }
}
