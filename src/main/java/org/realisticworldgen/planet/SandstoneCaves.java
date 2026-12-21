package org.realisticworldgen.planet;

import java.util.*;

/** E1 shelters cut into exposed weak sandstone beds, with subordinate tafoni in the same cliff face. */
public final class SandstoneCaves {
    private static final long SALT=0x5A4D5704ECA7EL;
    public static final int ROOF=3,MIN_Y=-54;

    public record Pocket(double x,double y,double z,double radius) {}
    public record Body(long id,double length,Lithology.Unit unit,double resistance,double weakBed,
                       double mouthX,double mouthY,double mouthZ,double backX,double backY,double backZ,
                       double halfWidth,double halfHeight,List<Pocket> pockets,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public boolean boundsContain(int x,int z) {return x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ;}
        public Set<Long> chunks() {
            var out=new HashSet<Long>();
            for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)
                for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++) out.add(key(x,z));
            return Set.copyOf(out);
        }
    }

    private final PlanetModel model;private final WaterTable table;private final int sea;private final long seed;
    private record Layout(List<Body> bodies,Map<Long,List<Body>> byChunk) {}
    private final int[] candidates;
    private final long[] possibleChunks;
    /** Final block-authoritative intervals, computed once on demand; shielding never repeatedly resamples a column. */
    private final Map<Long,int[]> columns=new java.util.concurrent.ConcurrentHashMap<>();

    public static SandstoneCaves of(PlanetModel model) {
        return model.deriveOnce(SandstoneCaves.class,()->new SandstoneCaves(model));
    }
    private SandstoneCaves(PlanetModel model) {
        this.model=model;table=WaterTable.of(model);sea=model.config.seaLevel();seed=model.seed;
        var cells=java.util.stream.IntStream.builder();
        var chunks=java.util.stream.LongStream.builder();
        var strength=model.rockStrength();
        for(int cell=0;cell<model.grid.count;cell++) {
            double resist=strength.resistance(cell),weak=strength.bedding(cell);
            if(resist>.60||weak>-.10||model.height(cell)<=sea+6) continue;
            // The draw depends only on seed and cell. Discard misses before loading fine erosion for the cliff.
            if(Noise.unit(draw(cell))>.11) continue;
            cells.add(cell);
            double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
            int x=(int)Math.floor(p[0]),z=(int)Math.floor(p[1]);
            // The mouth is 3 blocks downhill, the back at most 15 uphill from the cell.
            // Body bounds add halfWidth + 3 (<=7.6). Allow rounding in both directions
            // and a further block for owns() and shielding across a chunk edge.
            int reach=25;
            for(int cz=(z-reach)>>4;cz<=(z+reach)>>4;cz++)
                for(int cx=(x-reach)>>4;cx<=(x+reach)>>4;cx++) chunks.add(key(cx,cz));
        }
        candidates=cells.build().toArray();
        possibleChunks=chunks.build().sorted().toArray();
    }
    private long draw(int cell) {return Noise.mix(seed^SALT^(long)cell*0x9E3779B97F4A7C15L);}
    private boolean possible(int x,int z) {
        return Arrays.binarySearch(possibleChunks,key(x>>4,z>>4))>=0;
    }
    private Layout layout() {return model.deriveOnce(Layout.class,this::validateCliffs);}
    private Layout validateCliffs() {
        // The 72-block spacing rule depends on earlier accepted mouths. A possible
        // hit or explicit inventory request always resolves the original global order.
        var made=new ArrayList<Body>();var strength=model.rockStrength();
        for(int cell:candidates) {
            double resist=strength.resistance(cell),weak=strength.bedding(cell);
            long draw=draw(cell);
            double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
            int px=(int)Math.floor(p[0]),pz=(int)Math.floor(p[1]);var centre=model.column(px,pz);
            if(centre.wetland()>=Wetlands.BIOME_BAR||Double.isFinite(centre.water())||Double.isFinite(centre.fallingWater())) continue;
            int g=centre.top(sea);var unit=model.lithology.unit(p[0],p[1],g-2);
            if(!sandstone(unit)||model.surfaceSlope(px,pz)<.42) continue;
            Body b=build(cell,unit,resist,weak,p,draw);if(b==null) continue;
            boolean spaced=true;for(var o:made) if(Math.hypot(o.mouthX-b.mouthX,o.mouthZ-b.mouthZ)<72) {spaced=false;break;}
            if(spaced) made.add(b);
        }
        var byChunk=new HashMap<Long,List<Body>>();
        for(var b:made) for(long c:b.chunks()) byChunk.computeIfAbsent(c,k->new ArrayList<>()).add(b);
        return new Layout(List.copyOf(made),byChunk);
    }
    private static boolean sandstone(Lithology.Unit u) {
        return u==Lithology.Unit.SANDSTONE||u==Lithology.Unit.RED_SANDSTONE;
    }
    private Body build(int cell,Lithology.Unit unit,double resistance,double weak,double[] p,long draw) {
        double step=6;
        double e=model.column((int)Math.floor(p[0]+step),(int)Math.floor(p[1])).height();
        double w=model.column((int)Math.floor(p[0]-step),(int)Math.floor(p[1])).height();
        double s=model.column((int)Math.floor(p[0]),(int)Math.floor(p[1]+step)).height();
        double n=model.column((int)Math.floor(p[0]),(int)Math.floor(p[1]-step)).height();
        double dx=w-e,dz=n-s,grade=Math.hypot(dx,dz)/step/2;if(grade<.42) return null;
        double norm=Math.hypot(dx,dz);dx/=norm;dz/=norm; // downhill, out of the face
        double mx=p[0]+dx*3,mz=p[1]+dz*3,bx=mx-dx*(8+10*Noise.unit(draw^1)),bz=mz-dz*(8+10*Noise.unit(draw^1));
        int gm=model.column((int)Math.floor(mx),(int)Math.floor(mz)).top(sea);
        int gb=model.column((int)Math.floor(bx),(int)Math.floor(bz)).top(sea);
        if(gb-gm<5) return null; // an exposed wall with rock behind it, not a sloping sandstone plain
        double my=gm-1,by=Math.min(my-.5,gb-ROOF-2),hw=2.4+2.2*Noise.unit(draw^2),hh=2.0+1.5*Noise.unit(draw^3);
        // The whole roof and floor sampled along the axis must still be the named sandstone family.
        for(int i=0;i<=8;i++) {double q=i/8.,x=Noise.lerp(mx,bx,q),z=Noise.lerp(mz,bz,q),y=Noise.lerp(my,by,q);
            if(!sandstone(model.lithology.unit(x,z,y-hh))||!sandstone(model.lithology.unit(x,z,y+hh))) return null;}
        double ux=-dz,uz=dx;var pockets=new ArrayList<Pocket>();int want=2+(int)Math.floor(4*Noise.unit(draw^4));
        // Tafoni open into the shallow shelter wall but retain sandstone ribs between cells; they are not a second cave
        // network or a blanket surface texture. Extra attempts make the stable-partition rule deterministic.
        for(int i=0;i<40&&pockets.size()<want;i++) {
            double q=.08+.42*Noise.unit(draw^0x200+i),inward=q*Math.hypot(bx-mx,bz-mz),r=1.05+.55*Noise.unit(draw^0x300+i);
            double width=hw*(.72+.28*Math.sin(Math.PI*q));int sign=((draw>>>i%61)&1)==0?-1:1;
            double side=sign*(width+.55*r),cy=Noise.lerp(my,by,q)+hh*(.05+.35*Noise.unit(draw^0x400+i));
            var candidate=new Pocket(mx-dx*inward+ux*side,cy,mz-dz*inward+uz*side,r);
            boolean partition=true;for(var old:pockets) if(Math.sqrt(sq(candidate.x-old.x)+sq(candidate.y-old.y)+sq(candidate.z-old.z))<candidate.radius+old.radius+1) {partition=false;break;}
            if(partition) pockets.add(candidate);
        }
        if(pockets.size()<2) return null;
        double reach=hw+3;int minX=(int)Math.floor(Math.min(mx,bx)-reach),maxX=(int)Math.ceil(Math.max(mx,bx)+reach);
        int minZ=(int)Math.floor(Math.min(mz,bz)-reach),maxZ=(int)Math.ceil(Math.max(mz,bz)+reach);
        int minY=Math.max(MIN_Y,(int)Math.floor(Math.min(my,by)-hh-2)),maxY=(int)Math.ceil(Math.max(my,by)+hh+2);
        var body=new Body(draw,Math.hypot(bx-mx,bz-mz),unit,resistance,weak,mx,my,mz,bx,by,bz,hw,hh,List.copyOf(pockets),minX,minY,minZ,maxX,maxY,maxZ);
        for(var pocket:pockets) if(!distinctPocket(body,pocket)) return null;
        for(int i=0;i<pockets.size();i++) for(int j=0;j<i;j++)
            if(sameWall(body,pockets.get(i),pockets.get(j))&&!hasFinalRib(body,pockets.get(i),pockets.get(j))) return null;
        return connected(body)?body:null;
    }

    public List<Body> bodies() {return layout().bodies;}
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0) throw new IllegalArgumentException("not a chunk minimum");
        return List.copyOf(near(minX,minZ));
    }
    public boolean touches(int minX,int minZ) {return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z) {return in(y,cachedSpans(x,z));}
    /** Final hollow plus its one-block repaired host shell. The open ground face at a shelter mouth is not a shell. */
    public boolean owns(int x,int y,int z) {
        if(!possible(x,z)) return false;
        if(claims(x,y,z)) return true;
        if(y>=model.column(x,z).top(sea)-1) return false;
        for(int[] d:NEIGHBOR) if(claims(x+d[0],y+d[1],z+d[2])) return true;
        return false;
    }
    public int[] hollowSpans(int x,int z) {
        int[] spans=cachedSpans(x,z);return spans.length==0?CaveRegistry.EMPTY:spans.clone();
    }
    private int[] cachedSpans(int x,int z) {
        if(near(x,z).isEmpty()) return CaveRegistry.EMPTY;
        return columns.computeIfAbsent(columnKey(x,z),ignored->{
            int[] out=CaveRegistry.EMPTY;for(var b:near(x,z)){int[] next=spans(b,x,z);if(next.length>0)out=out.length==0?next:merge(out,next);}return out;
        });
    }
    public void forEachShielded(int minX,int minZ,Shield out) {
        if((minX&15)==0&&(minZ&15)==0&&!possible(minX,minZ)) return;
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {int[] s=cachedSpans(x,z);
            for(int i=0;i<s.length;i+=2) for(int y=s[i];y<=s[i+1];y++) for(int[] d:WITH_SELF) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];if(nx>=minX&&nx<minX+16&&nz>=minZ&&nz<minZ+16&&owns(nx,ny,nz)) out.set(nx,ny,nz);
            }}
    }
    public interface Shield {void set(int x,int y,int z);}

    private int[] spans(Body b,int x,int z) {
        if(!b.boundsContain(x,z)) return CaveRegistry.EMPTY;
        var intervals=new ArrayList<int[]>();double ex=b.backX-b.mouthX,ez=b.backZ-b.mouthZ,l2=ex*ex+ez*ez;
        double q=Noise.clamp(((x+.5-b.mouthX)*ex+(z+.5-b.mouthZ)*ez)/l2,0,1),cx=b.mouthX+ex*q,cz=b.mouthZ+ez*q;
        double d=Math.hypot(x+.5-cx,z+.5-cz),width=b.halfWidth*(.72+.28*Math.sin(Math.PI*q));
        if(d<width) {double shape=Math.sqrt(Math.max(0,1-d*d/(width*width))),cy=Noise.lerp(b.mouthY,b.backY,q);
            add(intervals,(int)Math.ceil(cy-b.halfHeight*shape),(int)Math.floor(cy+b.halfHeight*shape));}
        for(var p:b.pockets) {double dx=x+.5-p.x,dz=z+.5-p.z;if(dx*dx+dz*dz<p.radius*p.radius) {
            double dy=Math.sqrt(p.radius*p.radius-dx*dx-dz*dz);add(intervals,(int)Math.ceil(p.y-dy),(int)Math.floor(p.y+dy));}}
        if(intervals.isEmpty()) return CaveRegistry.EMPTY;
        var col=model.column(x,z);if(Double.isFinite(col.water())||Double.isFinite(col.fallingWater())||col.wetland()>=Wetlands.BIOME_BAR||col.height()<=sea) return CaveRegistry.EMPTY;
        int ground=col.top(sea);double head=table.headAt(x+.5,z+.5);if(!Double.isFinite(head)) return CaveRegistry.EMPTY;int wet=(int)Math.floor(head-.5);
        intervals.sort(Comparator.comparingInt(a->a[0]));int[] out=new int[intervals.size()*2];int n=0,lo=intervals.get(0)[0],hi=intervals.get(0)[1];
        for(int i=1;i<intervals.size();i++){var s=intervals.get(i);if(s[0]<=hi+1)hi=Math.max(hi,s[1]);else{n=clip(out,n,lo,hi,wet,ground,q);lo=s[0];hi=s[1];}}
        n=clip(out,n,lo,hi,wet,ground,q);
        // The coarse weak-bed site chooses the body; the block profile is authoritative. Foreign lenses remain solid,
        // and can split a proposed interval rather than being painted into sandstone by the adapter.
        var exact=new ArrayList<Integer>();int start=Integer.MIN_VALUE;
        for(int i=0;i<n;i+=2) for(int y=out[i];y<=out[i+1]+1;y++) {
            boolean host=y<=out[i+1]&&sandstone(model.lithology.unit(x+.5,z+.5,y+.5));
            if(host&&start==Integer.MIN_VALUE)start=y;
            if(!host&&start!=Integer.MIN_VALUE){exact.add(start);exact.add(y-1);start=Integer.MIN_VALUE;}
        }
        return exact.stream().mapToInt(Integer::intValue).toArray();
    }
    private static int clip(int[] out,int n,int lo,int hi,int wet,int ground,double q) {
        lo=Math.max(MIN_Y,Math.max(lo,wet+1));hi=Math.min(hi,ground-(q<.10?0:ROOF));
        if(hi>=lo) {out[n++]=lo;out[n++]=hi;}return n;
    }
    private static void add(List<int[]> a,int lo,int hi) {if(hi>=lo)a.add(new int[]{lo,hi});}
    private boolean distinctPocket(Body b,Pocket p) {
        for(int x=(int)Math.floor(p.x-p.radius);x<=(int)Math.ceil(p.x+p.radius);x++)
            for(int z=(int)Math.floor(p.z-p.radius);z<=(int)Math.ceil(p.z+p.radius);z++) {
                int[] s=spans(b,x,z);for(int i=0;i<s.length;i+=2) for(int y=s[i];y<=s[i+1];y++)
                    if(!mainContains(b,x,y,z)) return true;
            }
        return false;
    }
    private static boolean sameWall(Body b,Pocket a,Pocket c) {
        return wallSide(b,a)*wallSide(b,c)>0;
    }
    private static double wallSide(Body b,Pocket p) {
        double ax=b.backX-b.mouthX,az=b.backZ-b.mouthZ,n=Math.hypot(ax,az),dx=p.x-b.mouthX,dz=p.z-b.mouthZ;
        return (-dx*az+dz*ax)/n;
    }
    /** A same-face pair is accepted only when an actual final sandstone block survives in the gap between its openings. */
    private boolean hasFinalRib(Body b,Pocket a,Pocket c) {
        double dx=c.x-a.x,dy=c.y-a.y,dz=c.z-a.z,d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double gap=d-a.radius-c.radius;if(gap<1)return false;double t=(a.radius+gap*.5)/d;
        double px=a.x+dx*t,py=a.y+dy*t,pz=a.z+dz*t;
        for(int x=(int)Math.floor(px)-1;x<=(int)Math.floor(px)+1;x++)
            for(int z=(int)Math.floor(pz)-1;z<=(int)Math.floor(pz)+1;z++)
                for(int y=(int)Math.floor(py)-1;y<=(int)Math.floor(py)+1;y++)
                    if(!in(y,spans(b,x,z))&&sandstone(model.lithology.unit(x+.5,z+.5,y+.5))) return true;
        return false;
    }
    /** Analytic primary shelter only; used to prove each tafone cuts a distinct wall voxel. */
    private static boolean mainContains(Body b,int x,int y,int z) {
        double ex=b.backX-b.mouthX,ez=b.backZ-b.mouthZ,l2=ex*ex+ez*ez;
        double q=Noise.clamp(((x+.5-b.mouthX)*ex+(z+.5-b.mouthZ)*ez)/l2,0,1);
        double cx=b.mouthX+ex*q,cz=b.mouthZ+ez*q,d=Math.hypot(x+.5-cx,z+.5-cz),w=b.halfWidth*(.72+.28*Math.sin(Math.PI*q));
        if(d>=w)return false;double shape=Math.sqrt(Math.max(0,1-d*d/(w*w))),cy=Noise.lerp(b.mouthY,b.backY,q);
        return y>=Math.ceil(cy-b.halfHeight*shape)&&y<=Math.floor(cy+b.halfHeight*shape);
    }
    private static int[] merge(int[] a,int[] b) {
        var all=new ArrayList<int[]>();for(int i=0;i<a.length;i+=2)all.add(new int[]{a[i],a[i+1]});for(int i=0;i<b.length;i+=2)all.add(new int[]{b[i],b[i+1]});
        all.sort(Comparator.comparingInt(v->v[0]));int[] out=new int[all.size()*2];int n=0,lo=all.get(0)[0],hi=all.get(0)[1];
        for(int i=1;i<all.size();i++){var s=all.get(i);if(s[0]<=hi+1)hi=Math.max(hi,s[1]);else{out[n++]=lo;out[n++]=hi;lo=s[0];hi=s[1];}}
        out[n++]=lo;out[n++]=hi;return Arrays.copyOf(out,n);
    }
    private boolean connected(Body b) {
        var feet=new HashSet<Long>();var queue=new ArrayDeque<Long>();
        for(int z=b.minZ;z<=b.maxZ;z++) for(int x=b.minX;x<=b.maxX;x++) {int[] s=spans(b,x,z);int ground=model.column(x,z).top(sea);double q=along(b,x,z);
            for(int i=0;i<s.length;i+=2) for(int y=s[i];y<s[i+1];y++) {long v=voxel(x,y,z);feet.add(v);if(q<=.14&&s[i+1]>=ground)queue.add(v);}}
        if(queue.isEmpty()) return false;var seen=new HashSet<Long>(queue);
        while(!queue.isEmpty()) {long v=queue.removeFirst();int x=vx(v),y=vy(v),z=vz(v);if(along(b,x,z)>=.76)return true;
            for(int[] d:NEIGHBOR){long w=voxel(x+d[0],y+d[1],z+d[2]);if(feet.contains(w)&&seen.add(w))queue.add(w);}}
        return false;
    }
    private static double along(Body b,int x,int z) {double ex=b.backX-b.mouthX,ez=b.backZ-b.mouthZ;return Noise.clamp(((x+.5-b.mouthX)*ex+(z+.5-b.mouthZ)*ez)/(ex*ex+ez*ez),0,1);}
    private List<Body> near(int x,int z) {
        if(!possible(x,z)) return List.of();
        return layout().byChunk.getOrDefault(key(x>>4,z>>4),List.of());
    }
    private static boolean in(int y,int[] s){for(int i=0;i<s.length;i+=2)if(y>=s[i]&&y<=s[i+1])return true;return false;}
    private static double sq(double v){return v*v;}
    private static final int[][] NEIGHBOR={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static final int[][] WITH_SELF={{0,0,0},{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}
    private static long columnKey(int x,int z){return key(x,z);}
    private static long voxel(int x,int y,int z){return ((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
    private static int vx(long v){return (int)((v>>>38)&0x3ffffff)-33_554_432;}
    private static int vz(long v){return (int)((v>>>12)&0x3ffffff)-33_554_432;}
    private static int vy(long v){return (int)(v&0xfff)-2048;}
}
