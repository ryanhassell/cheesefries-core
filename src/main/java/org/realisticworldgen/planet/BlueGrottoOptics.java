package org.realisticworldgen.planet;

import java.util.HashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Pure validation of a transmitted optical parent tree against current loaded source water. */
public final class BlueGrottoOptics {
    private BlueGrottoOptics() {}
    public interface Node {
        int x();int y();int z();int parentX();int parentY();int parentZ();float transmission();
    }
    public interface Source {int x();int y();int z();}
    public record TreeNode(int x,int y,int z,int parentX,int parentY,int parentZ,float transmission) implements Node {}
    @FunctionalInterface public interface LiveWater {boolean test(int x,int y,int z);}

    /** Aperture-first live-water BFS. Any capped prefix remains a complete dependency tree. */
    public static List<TreeNode> tree(List<? extends Source> sources,int portalX,int portalY,int portalZ,
                                      double attenuationLength,int cap,LiveWater live) {
        if(!(attenuationLength>0)||cap<=0)return List.of();var byCell=new HashMap<Long,Source>();
        for(var source:sources)if(live.test(source.x(),source.y(),source.z()))
            byCell.putIfAbsent(cell(source.x(),source.y(),source.z()),source);
        long root=cell(portalX,portalY,portalZ);var start=byCell.get(root);if(start==null)return List.of();
        var parent=new HashMap<Long,Long>();var distance=new HashMap<Long,Integer>();var queue=new ArrayDeque<Source>();
        parent.put(root,root);distance.put(root,0);queue.add(start);var out=new ArrayList<TreeNode>(Math.min(cap,byCell.size()));
        int[][] steps={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!queue.isEmpty()&&out.size()<cap) {
            var at=queue.removeFirst();long key=cell(at.x(),at.y(),at.z()),parentKey=parent.get(key);var p=byCell.get(parentKey);
            int d0=distance.get(key);out.add(new TreeNode(at.x(),at.y(),at.z(),p.x(),p.y(),p.z(),
                    (float)Math.exp(-d0/attenuationLength)));
            for(var step:steps) {
                long nextKey=cell(at.x()+step[0],at.y()+step[1],at.z()+step[2]);var next=byCell.get(nextKey);
                if(next!=null&&!parent.containsKey(nextKey)) {
                    parent.put(nextKey,key);distance.put(nextKey,d0+1);queue.addLast(next);
                }
            }
        }
        return List.copyOf(out);
    }

    /** Strongest valid lower/upper sample at the exact camera cell; never searches adjacent columns. */
    public static double transmission(List<? extends Node> nodes,int portalX,int portalY,int portalZ,
                                      int cameraX,int cameraY,int cameraZ,LiveWater live) {
        var byCell=new HashMap<Long,Node>();
        for(var node:nodes)byCell.merge(cell(node.x(),node.y(),node.z()),node,
                (a,b)->a.transmission()>=b.transmission()?a:b);
        double strongest=0;
        var lower=byCell.get(cell(cameraX,cameraY,cameraZ));
        if(lower!=null)strongest=Math.max(strongest,valid(lower,byCell,portalX,portalY,portalZ,live));
        var upper=byCell.get(cell(cameraX,cameraY-1,cameraZ));
        if(upper!=null)strongest=Math.max(strongest,valid(upper,byCell,portalX,portalY,portalZ,live));
        return strongest;
    }

    private static double valid(Node selected,HashMap<Long,Node> byCell,int portalX,int portalY,int portalZ,LiveWater live) {
        Node at=selected;
        for(int remaining=byCell.size();remaining>0;remaining--) {
            if(!live.test(at.x(),at.y(),at.z()))return 0;
            if(at.x()==at.parentX()&&at.y()==at.parentY()&&at.z()==at.parentZ())
                return at.x()==portalX&&at.y()==portalY&&at.z()==portalZ?selected.transmission():0;
            int dx=Math.abs(at.x()-at.parentX()),dy=Math.abs(at.y()-at.parentY()),dz=Math.abs(at.z()-at.parentZ());
            if(dx+dy+dz!=1)return 0;
            at=byCell.get(cell(at.parentX(),at.parentY(),at.parentZ()));
            if(at==null)return 0;
        }
        return 0;
    }

    private static long cell(int x,int y,int z) {
        return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y+2048&0xfff);
    }
}
