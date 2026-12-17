package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A15: a short carbonate spring conduit joining an existing solver passage to an existing travertine terrace spring. */
public final class TravertineCaves {
    public enum Code {KEEP,HOST,RIM,AIR,WATER}
    public record Body(long id,int field,int system,int segment,RockFamily host,double ax,double ay,double az,double bx,double by,double bz,
                       double radius,int waterTop,int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public double length(){return Math.sqrt((bx-ax)*(bx-ax)+(by-ay)*(by-ay)+(bz-az)*(bz-az));}
        public Set<Long> chunks(){var out=new HashSet<Long>();for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)
            for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++)out.add(key(x,z));return Set.copyOf(out);}
    }
    private static final double REACH=72,SHELL=1.5;
    private static final int ROOF=4;
    private final PlanetModel model;private final TravertineTerraces terraces;private final CaveSolver solver;private final SolverCarve carve;
    private final int sea;private final List<Body> bodies;private final Map<Long,List<Body>> index=new HashMap<>();
    private final Map<Long,PlanetModel.Sample> columns=new ConcurrentHashMap<>();

    public static TravertineCaves of(PlanetModel model){return model.deriveOnce(TravertineCaves.class,()->new TravertineCaves(model));}
    private TravertineCaves(PlanetModel model){
        this.model=model;terraces=TravertineTerraces.of(model);solver=CaveSolver.of(model);carve=SolverCarve.of(model);sea=model.config.seaLevel();
        var made=new ArrayList<Body>();
        for(var f:terraces.fields()) {var b=link(f);if(b!=null&&connected(b)) made.add(b);}
        bodies=List.copyOf(made);
        for(var b:bodies)for(int z=Math.floorDiv(b.minZ,16);z<=Math.floorDiv(b.maxZ,16);z++)for(int x=Math.floorDiv(b.minX,16);x<=Math.floorDiv(b.maxX,16);x++)index.computeIfAbsent(key(x,z),q->new ArrayList<>()).add(b);
    }
    private Body link(TravertineTerraces.Field f){
        int sx=f.springX(),sz=f.springZ();
        if(!terraces.pool(f,sx,sz)||!terraces.deep(f,sx,sz)) return null;
        if(f.rock()!=RockFamily.CALCITE&&f.rock()!=RockFamily.LIMESTONE&&f.rock()!=RockFamily.MARBLE) return null;
        double best=Double.POSITIVE_INFINITY,px=0,pz=0,py=0;int chosen=-1;
        for(int s:solver.segmentsNear(sx+.5,sz+.5,REACH)) {
            if(solver.water(s)==CaveSolver.Water.AIR||solver.type(s)==CaveSolver.Type.SHAFT) continue;
            int va=solver.vertexA(s),vb=solver.vertexB(s);double ax=solver.vx(va),az=solver.vz(va),bx=solver.vx(vb),bz=solver.vz(vb);
            double ex=bx-ax,ez=bz-az,l2=ex*ex+ez*ez,q=l2<1e-9?0:Noise.clamp(((sx+.5-ax)*ex+(sz+.5-az)*ez)/l2,0,1);
            double x=ax+q*ex,z=az+q*ez,d=Math.hypot(x-sx-.5,z-sz-.5);
            if(d<best&&d<=REACH){best=d;chosen=s;px=x;pz=z;py=Noise.lerp(solver.vy(va),solver.vy(vb),q);}
        }
        if(chosen<0) return null;
        int[] anchor=anchor(px,py,pz);if(anchor==null) return null;
        int top=terraces.top(f,sx,sz),ground=terraces.ground(sx,sz);double ty=top-1.5;
        if(anchor[1]>=ground-ROOF||ty-anchor[1]<2||solver.table().headAt(sx+.5,sz+.5)<top-.5) return null;
        for(int i=0;i<=4;i++){
            double q=i/4.0,x=Noise.lerp(anchor[0]+.5,sx+.5,q),z=Noise.lerp(anchor[2]+.5,sz+.5,q);
            RockFamily host=terraces.rockAt(x,z);
            if(host!=RockFamily.CALCITE&&host!=RockFamily.LIMESTONE&&host!=RockFamily.MARBLE)return null;
            if(solver.table().headAt(x,z)<top-.5)return null;
        }
        double radius=2.0+.65*Noise.unit(model.seed^f.seed()^0x7A15L),reach=radius+SHELL;
        int minX=(int)Math.floor(Math.min(anchor[0]+.5,sx+.5)-reach),maxX=(int)Math.ceil(Math.max(anchor[0]+.5,sx+.5)+reach);
        int minZ=(int)Math.floor(Math.min(anchor[2]+.5,sz+.5)-reach),maxZ=(int)Math.ceil(Math.max(anchor[2]+.5,sz+.5)+reach);
        int minY=(int)Math.floor(Math.min(anchor[1]+.5,ty)-reach),maxY=(int)Math.ceil(Math.max(anchor[1]+.5,top)+reach);
        var body=new Body(f.seed(),f.id(),solver.system(chosen),chosen,f.rock(),anchor[0]+.5,anchor[1]+.5,anchor[2]+.5,sx+.5,ty,sz+.5,radius,top,minX,minY,minZ,maxX,maxY,maxZ);
        long cells=(long)(maxX-minX+1)*(maxY-minY+1)*(maxZ-minZ+1);
        return body.length()<=80&&cells<=250_000?body:null;
    }
    private int[] anchor(double px,double py,double pz){
        int[] best=null;double bd=Double.POSITIVE_INFINITY;
        for(int z=(int)Math.floor(pz)-4;z<=(int)Math.floor(pz)+4;z++)for(int x=(int)Math.floor(px)-4;x<=(int)Math.floor(px)+4;x++){
            var volume=carve.volume(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);if(volume==null)continue;int[] spans=volume.spans(x,z);for(int i=0;i<spans.length;i+=2)for(int y=spans[i];y<=spans[i+1];y++){
                if(volume.code(x,y,z)!=SolverCarve.WATER)continue;
                double d=(x+.5-px)*(x+.5-px)+(y+.5-py)*(y+.5-py)+(z+.5-pz)*(z+.5-pz);if(d<bd){bd=d;best=new int[]{x,y,z};}
            }}
        return bd<=36?best:null;
    }
    private boolean connected(Body b){
        record V(int x,int y,int z){}var wetCells=new HashSet<V>();int water=0;
        for(int z=b.minZ;z<=b.maxZ;z++)for(int x=b.minX;x<=b.maxX;x++)for(int y=b.minY;y<=b.maxY;y++){
            Code c=codeWith(b,x,y,z);if(c!=Code.WATER)continue;water++;wetCells.add(new V(x,y,z));
        }
        V start=new V((int)Math.floor(b.ax),(int)Math.floor(b.ay),(int)Math.floor(b.az));
        V spring=new V((int)Math.floor(b.bx),b.waterTop-1,(int)Math.floor(b.bz));
        if(!wetCells.contains(start)||!wetCells.contains(spring)||codeWith(b,start.x,start.y+1,start.z)!=Code.WATER
                ||codeWith(b,spring.x,spring.y+1,spring.z)!=Code.WATER)return false;
        var seen=new HashSet<V>();var queue=new ArrayDeque<V>();seen.add(start);queue.add(start);
        int[][] steps={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!queue.isEmpty()){
            var v=queue.removeFirst();
            for(var d:steps){var n=new V(v.x+d[0],v.y+d[1],v.z+d[2]);if(wetCells.contains(n)&&codeWith(b,n.x,n.y+1,n.z)==Code.WATER&&seen.add(n))queue.addLast(n);}
        }
        return water>=8&&seen.contains(spring);
    }
    private static double d2(int x,int y,int z,double px,double py,double pz){double dx=x+.5-px,dy=y+.5-py,dz=z+.5-pz;return dx*dx+dy*dy+dz*dz;}
    public List<Body>bodies(){return bodies;}
    /** Conservative owned vertical bounds in one column, or an empty array. */
    public int[] bounds(int x,int z){int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;for(var b:at(x,z)){low=Math.min(low,b.minY);high=Math.max(high,b.maxY);}return low>high?CaveRegistry.EMPTY:new int[]{low,high};}
    public boolean touches(int minX,int minZ){return !near(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){Code c=code(x,y,z);return c==Code.AIR||c==Code.WATER;}
    public boolean owns(int x,int y,int z){return code(x,y,z)!=Code.KEEP;}
    public int[] hollowSpans(int x,int z){int[] bounds=bounds(x,z);if(bounds.length==0)return CaveRegistry.EMPTY;int low=bounds[0],high=bounds[1];
        int[] out=new int[Math.max(2,(high-low+1)*2)];int n=0,start=Integer.MIN_VALUE;
        for(int y=low;y<=high+1;y++){Code c=y<=high?code(x,y,z):Code.KEEP;boolean hollow=c==Code.AIR||c==Code.WATER;if(hollow&&start==Integer.MIN_VALUE)start=y;else if(!hollow&&start!=Integer.MIN_VALUE){out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;}}
        return n==0?CaveRegistry.EMPTY:Arrays.copyOf(out,n);}
    public Code code(int x,int y,int z){return resolveWater(rawUnion(x,y,z,null),x,y,z,null);}
    private Code codeWith(Body candidate,int x,int y,int z){return resolveWater(rawUnion(x,y,z,candidate),x,y,z,candidate);}
    private Code resolveWater(Code raw,int x,int y,int z,Body candidate){
        if(raw!=Code.WATER)return raw;
        for(int[]d:new int[][]{{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}}){
            Code n=rawUnion(x+d[0],y+d[1],z+d[2],candidate);if(n==Code.AIR||n==Code.KEEP)return Code.RIM;
        }
        return Code.WATER;
    }
    /** Union every raw interior before sealing water; a crossing conduit therefore cannot become a calcite wall. */
    private Code rawUnion(int x,int y,int z,Body candidate){
        Code best=Code.KEEP;for(var b:at(x,z))best=merge(best,rawCode(b,x,y,z));
        if(candidate!=null)best=merge(best,rawCode(candidate,x,y,z));return best;
    }
    private static Code merge(Code a,Code b){
        if(a==Code.AIR||b==Code.AIR)return Code.AIR;if(a==Code.WATER||b==Code.WATER)return Code.WATER;
        if(a==Code.RIM||b==Code.RIM)return Code.RIM;if(a==Code.HOST||b==Code.HOST)return Code.HOST;return Code.KEEP;
    }
    private Code rawCode(Body b,int x,int y,int z){
        double ex=b.bx-b.ax,ey=b.by-b.ay,ez=b.bz-b.az,l2=ex*ex+ey*ey+ez*ez,q=l2<1e-9?0:Noise.clamp(((x+.5-b.ax)*ex+(y+.5-b.ay)*ey+(z+.5-b.az)*ez)/l2,0,1);
        double cx=b.ax+q*ex,cy=b.ay+q*ey,cz=b.az+q*ez,d=Math.sqrt((x+.5-cx)*(x+.5-cx)+(y+.5-cy)*(y+.5-cy)+(z+.5-cz)*(z+.5-cz));
        if(d>b.radius+SHELL)return Code.KEEP;
        // The anchor is already authoritative solver hollow. Do not wrap that junction in this connector's host shell.
        if(q<.12&&d>b.radius)return Code.KEEP;
        if(!carbonateHost(x,y,z))return Code.KEEP;
        var column=column(x,z);boolean terminal=q>.80&&nearTerminal(b,x,z);
        if(!terminal&&(Double.isFinite(column.water())||Double.isFinite(column.fallingWater())||column.wetland()>=Wetlands.BIOME_BAR||y>column.top(sea)-ROOF))return Code.KEEP;
        if(terminal&&y>b.waterTop)return Code.KEEP;
        if(d<=b.radius)return Code.WATER;
        return terminal?Code.RIM:Code.HOST;
    }
    private boolean nearTerminal(Body b,int x,int z){return Math.hypot(x+.5-b.bx,z+.5-b.bz)<=b.radius+1;}
    private boolean carbonateHost(int x,int y,int z){
        Lithology.Unit unit=model.lithology.unit(x+.5,z+.5,y+.5);
        if(unit==Lithology.Unit.DOLOMITE)return true;
        RockFamily actual=RockFamily.of(unit,model.geology.province(model.materialCell(x,z)));
        return actual==RockFamily.CALCITE||actual==RockFamily.LIMESTONE||actual==RockFamily.MARBLE;
    }
    private PlanetModel.Sample column(int x,int z){return columns.computeIfAbsent(blockKey(x,z),k->model.column(x,z));}
    private List<Body>near(int minX,int minZ){var b=index.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return b==null?List.of():b;}
    private List<Body>at(int x,int z){return near(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);}
    public int ground(int x,int z){return column(x,z).top(sea);}
    public void forEachShielded(int minX,int minZ,Shield out){for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++){
        int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;for(var b:at(x,z)){low=Math.min(low,b.minY);high=Math.max(high,b.maxY);}for(int y=low;y<=high;y++)if(code(x,y,z)!=Code.KEEP)out.set(x,y,z);}}
    public interface Shield{void set(int x,int y,int z);}
    private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}
    private static long blockKey(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
