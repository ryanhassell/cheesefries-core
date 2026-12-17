package org.realisticworldgen.planet;

import java.util.*;

/** Structurally guided blowholes above accepted wave-cut marine caves, opening through an exact dry cliff top. */
public final class SeaCaveExtensions {
    public enum Block {KEEP,SHELL,AIR}
    public record Body(long id,long parentId,Lithology.Unit host,int x,int z,int caveTop,int ground,
                       double axisX,double axisZ,double jointIntensity,int minX,int minY,int minZ,int maxX,int maxY,int maxZ,
                       Set<Long> chunks,Set<Long> air,Set<Long> shell){public int length(){return ground-caveTop;}}
    /** A supported dry exterior landing beside this body's exact surface opening. */
    public record Rim(long bodyId,int x,int y,int z) {}
    @FunctionalInterface public interface Shield{void at(int x,int y,int z);}
    private record Shape(Set<Long>air,Set<Long>shell){}
    private static final int MIN_COVER=4,MAX_COVER=24;
    private static final long SALT=0xD1B100A0EL;
    private static final int[][] STEP={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private final PlanetModel model;private final SeaCaves parents;private final List<Body>bodies;
    private final Map<Long,List<Body>>byChunk;private final Map<Long,Block>codes;private final Map<Long,int[]>spans;

    public static SeaCaveExtensions of(PlanetModel model){var h=model.derived(SeaCaveExtensions.class);return h!=null?h:model.derive(SeaCaveExtensions.class,new SeaCaveExtensions(model));}
    private SeaCaveExtensions(PlanetModel model){
        this.model=model;parents=SeaCaves.of(model);var made=new ArrayList<Body>();
        for(var parent:parents.bodies()){var b=build(parent);if(b!=null)made.add(b);}bodies=List.copyOf(made);
        var index=new HashMap<Long,List<Body>>();var resolved=new HashMap<Long,Block>();
        for(var b:bodies){for(long c:b.chunks)index.computeIfAbsent(c,k->new ArrayList<>()).add(b);for(long v:b.shell)resolved.putIfAbsent(v,Block.SHELL);for(long v:b.air)resolved.put(v,Block.AIR);}
        index.replaceAll((k,v)->List.copyOf(v));byChunk=Map.copyOf(index);codes=Map.copyOf(resolved);
        var ys=new HashMap<Long,List<Integer>>();for(var e:codes.entrySet())if(e.getValue()==Block.AIR)ys.computeIfAbsent(column(vx(e.getKey()),vz(e.getKey())),k->new ArrayList<>()).add(vy(e.getKey()));
        var built=new HashMap<Long,int[]>();for(var e:ys.entrySet())built.put(e.getKey(),intervals(e.getValue()));spans=Map.copyOf(built);
    }
    private Body build(SeaCaves.Body parent){
        double ex=parent.backX()-parent.mouthX(),ez=parent.backZ()-parent.mouthZ();
        for(int step=4;step<=16;step++){
            double q=.28+step*.035;int x=(int)Math.floor(parent.mouthX()+q*ex),z=(int)Math.floor(parent.mouthZ()+q*ez);
            int[] ps=parents.hollowSpans(x,z);if(ps.length==0)continue;int caveTop=ps[ps.length-1],ground=model.column(x,z).top(model.config.seaLevel());
            if(caveTop<=model.config.seaLevel()||ground-caveTop<MIN_COVER||ground-caveTop>MAX_COVER||wet(model.column(x,z)))continue;
            var s=Structure.of(model).at(x+.5,(caveTop+ground)*.5,z+.5);if(s.jointIntensity()<.10)continue;
            double[] axis=worldAxis(model,x+.5,z+.5,s.jointPrimaryX(),s.jointPrimaryZ());long id=Noise.mix(parent.id()^SALT);int r=6;
            var p=new Body(id,parent.id(),parent.host(),x,z,caveTop,ground,axis[0],axis[1],s.jointIntensity(),x-r,caveTop-1,z-r,x+r,ground+1,z+r,Set.of(),Set.of(),Set.of());
            var shape=shape(p);if(shape==null)continue;var volume=new HashSet<Long>(shape.air);volume.addAll(shape.shell);
            int minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxY=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
            for(long v:volume){minX=Math.min(minX,vx(v));minY=Math.min(minY,vy(v));minZ=Math.min(minZ,vz(v));maxX=Math.max(maxX,vx(v));maxY=Math.max(maxY,vy(v));maxZ=Math.max(maxZ,vz(v));}
            var chunks=new HashSet<Long>();
            for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)chunks.add(key(cx,cz));
            return new Body(id,parent.id(),parent.host(),x,z,caveTop,ground,axis[0],axis[1],s.jointIntensity(),minX,minY,minZ,maxX,maxY,maxZ,Set.copyOf(chunks),shape.air,shape.shell);
        }return null;
    }
    private Shape shape(Body b){
        var air=new HashSet<Long>();boolean joins=false,opens=false;
        for(int z=b.minZ;z<=b.maxZ;z++)for(int x=b.minX;x<=b.maxX;x++){
            var c=model.column(x,z);int ground=c.top(model.config.seaLevel());
            for(int y=b.minY;y<=b.maxY;y++)if(geometricAir(b,x,y,z,ground)){
                boolean parent=parents.code(x,y,z)==SeaCaves.AIR;
                if(!parent&&(wet(c)||model.lithology.profile(x,z).at(y)!=b.host))return null;
                air.add(voxel(x,y,z));joins|=parent;opens|=y==ground;
            }
        }
        if(!joins||!opens||air.isEmpty()||!connected(air))return null;
        if(!continuousThroat(air,b.caveTop,b.ground))return null;
        var shell=new HashSet<Long>();for(long v:air)for(var d:STEP){int x=vx(v)+d[0],y=vy(v)+d[1],z=vz(v)+d[2];long n=voxel(x,y,z);if(!air.contains(n)&&!parents.claims(x,y,z)&&y<=model.column(x,z).top(model.config.seaLevel()))shell.add(n);}
        return new Shape(Set.copyOf(air),Set.copyOf(shell));
    }
    private boolean geometricAir(Body b,int x,int y,int z,int ground){if(y<b.caveTop||y>ground)return false;double dx=x-b.x,dz=z-b.z,along=dx*b.axisX+dz*b.axisZ,across=-dx*b.axisZ+dz*b.axisX;double rise=(y-b.caveTop)/(double)Math.max(1,b.ground-b.caveTop);double half=.9+3.8*Noise.smooth(Noise.clamp((rise-.68)/.32,0,1));return Math.abs(across)<=.85&&Math.abs(along)<=half;}
    private static boolean connected(Set<Long>air){var q=new ArrayDeque<Long>();var seen=new HashSet<Long>();long s=air.iterator().next();q.add(s);seen.add(s);while(!q.isEmpty()){long v=q.removeFirst();for(var d:STEP){long n=voxel(vx(v)+d[0],vy(v)+d[1],vz(v)+d[2]);if(air.contains(n)&&seen.add(n))q.add(n);}}return seen.size()==air.size();}
    private static boolean continuousThroat(Set<Long>air,int low,int high){
        for(int y=low;y<high;y++){
            boolean pair=false;
            for(long v:air){if(vy(v)!=y)continue;int x=vx(v),z=vz(v);
                if(air.contains(voxel(x,y+1,z)))for(int[]d:STEP)if(d[1]==0&&air.contains(voxel(x+d[0],y,z+d[2]))&&air.contains(voxel(x+d[0],y+1,z+d[2]))){pair=true;break;}
                if(pair)break;
            }
            if(!pair)return false;
        }
        return true;
    }
    private static boolean wet(PlanetModel.Sample c){return Double.isFinite(c.water())||Double.isFinite(c.fallingWater())||c.wetland()>=Wetlands.BIOME_BAR;}
    static double[] worldAxis(PlanetModel m,double x,double z,double lx,double lz){var p=m.grid.facePoint(x,z);double gx=(p.u()+1)*m.grid.n*.5-.5,gz=(p.v()+1)*m.grid.n*.5-.5;var a=m.grid.block(p.face(),gx+lx*.25,gz+lz*.25);double wx=a[0]-x,wz=a[1]-z,n=Math.hypot(wx,wz);return n<1e-9?new double[]{1,0}:new double[]{wx/n,wz/n};}
    public List<Body>bodies(){return bodies;}public List<Body>nearChunk(int minX,int minZ){if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");return byChunk.getOrDefault(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of());}
    public boolean touches(int x,int z){return !nearChunk(x,z).isEmpty();}public Block code(int x,int y,int z){return codes.getOrDefault(voxel(x,y,z),Block.KEEP);}public boolean claims(int x,int y,int z){return code(x,y,z)==Block.AIR;}public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public int[]hollowSpans(int x,int z){int[]v=spans.get(column(x,z));return v==null?CaveRegistry.EMPTY:v.clone();}
    public List<Rim> rimPositions(Body body) {
        if(!bodies.contains(body))return List.of();
        var openings=new HashMap<Long,Integer>();
        for(long v:body.air()) {
            int x=vx(v),y=vy(v),z=vz(v),openingGround=model.column(x,z).top(model.config.seaLevel());
            if(y==openingGround)openings.put(column(x,z),openingGround);
        }
        var candidates=new HashMap<Long,Rim>();var anchors=new HashSet<Long>();
        for(long opening:openings.keySet()) {
            int ox=(int)(opening>>32),oz=(int)opening,openingGround=openings.get(opening);
            for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++) {
                if(Math.max(Math.abs(dx),Math.abs(dz))>3)continue;
                int nx=ox+dx,nz=oz+dz;var sample=model.column(nx,nz);int ground=sample.top(model.config.seaLevel());
                if(Math.abs(ground-openingGround)>1||ground<=model.config.seaLevel()||wet(sample))continue;
                int feet=ground+1;
                if(code(nx,ground,nz)==Block.AIR||code(nx,feet,nz)!=Block.KEEP||code(nx,feet+1,nz)!=Block.KEEP)continue;
                if(parents.claims(nx,ground,nz)||parents.claims(nx,feet,nz)||parents.claims(nx,feet+1,nz))continue;
                long key=column(nx,nz);candidates.put(key,new Rim(body.id(),nx,feet,nz));
                if(Math.abs(dx)+Math.abs(dz)==1)anchors.add(key);
            }
        }
        // The landing may widen just beyond a diagonal opening's split one-block ring, but every retained component
        // remains anchored to a cardinally adjacent opening cell.
        var kept=new ArrayList<Rim>();var unseen=new HashSet<>(candidates.keySet());
        while(!unseen.isEmpty()) {
            long first=unseen.iterator().next();var queue=new ArrayDeque<Long>();var component=new ArrayList<Rim>();
            queue.add(first);unseen.remove(first);
            while(!queue.isEmpty()) {
                long key=queue.removeFirst();var rim=candidates.get(key);component.add(rim);
                for(int[] d:STEP)if(d[1]==0) {
                    long next=column(rim.x()+d[0],rim.z()+d[2]);
                    var neighbor=candidates.get(next);
                    if(neighbor!=null&&Math.abs(neighbor.y()-rim.y())<=1&&unseen.remove(next))queue.add(next);
                }
            }
            if(component.size()>=4&&component.stream().anyMatch(r->anchors.contains(column(r.x(),r.z()))))kept.addAll(component);
        }
        kept.sort(Comparator.comparingInt(Rim::x).thenComparingInt(Rim::z).thenComparingInt(Rim::y));
        return List.copyOf(kept);
    }
    public void forEachShielded(int minX,int minZ,Shield out){for(var b:nearChunk(minX,minZ)){for(long v:b.air)emit(minX,minZ,v,out);for(long v:b.shell)emit(minX,minZ,v,out);}}
    private static void emit(int x0,int z0,long v,Shield out){int x=vx(v),z=vz(v);if(x>=x0&&x<x0+16&&z>=z0&&z<z0+16)out.at(x,vy(v),z);}
    private static int[]intervals(List<Integer>v){v.sort(Comparator.naturalOrder());int[]o=new int[v.size()*2];int n=0,lo=v.getFirst(),hi=lo;for(int i=1;i<v.size();i++){int y=v.get(i);if(y<=hi+1)hi=y;else{o[n++]=lo;o[n++]=hi;lo=hi=y;}}o[n++]=lo;o[n++]=hi;return Arrays.copyOf(o,n);}
    private static long column(int x,int z){return((long)x<<32)^(z&0xffffffffL);}private static long key(int x,int z){return column(x,z);}
    private static long voxel(int x,int y,int z){return((long)(x&0x3ffffff)<<38)|((long)(z&0x3ffffff)<<12)|(y&0xfffL);}private static int vx(long v){int x=(int)(v>>38);return(x&0x2000000)!=0?x|~0x3ffffff:x;}private static int vz(long v){int z=(int)(v>>12)&0x3ffffff;return(z&0x2000000)!=0?z|~0x3ffffff:z;}private static int vy(long v){int y=(int)v&0xfff;return(y&0x800)!=0?y|~0xfff:y;}
}
