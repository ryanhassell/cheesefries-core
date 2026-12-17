package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A second ablation-zone moulin whose wet tributary joins an accepted C2 glacier conduit. */
public final class GlacierCaveBranches {
    public enum Code {KEEP,ICE,BED_ROCK,WATER,FALLING}
    public record Diagnostic(long parentId,String reason,int x,int y,int z) {}
    public record Body(long id,long parentId,int tongue,int sourceNode,int joinIndex,double[] x,double[] y,double[] z,
                       double radius,int minX,int minY,int minZ,int maxX,int maxY,int maxZ,Set<Long> chunks) {
        public Body {x=x.clone();y=y.clone();z=z.clone();chunks=Set.copyOf(chunks);}
        @Override public double[] x(){return x.clone();}
        @Override public double[] y(){return y.clone();}
        @Override public double[] z(){return z.clone();}
        public double length(){double out=0;for(int i=1;i<x.length;i++)out+=Math.sqrt(sq(x[i]-x[i-1])+sq(y[i]-y[i-1])+sq(z[i]-z[i-1]));return out;}
    }
    private record V(int x,int y,int z) {}
    private record Column(int lo,Code[] codes) {}
    private static final double RADIUS=1.65,SHELL=1.25;
    private static final int CANDIDATE_LIMIT=64;
    private static final int CANDIDATE_NODE_SEPARATION=6;
    private static final Column EMPTY=new Column(0,new Code[0]);
    private final Glaciers glaciers;
    private final GlacierCaves parent;
    private final PlanetModel model;
    private final List<Body> bodies;
    private final List<Diagnostic> diagnostics;
    private final Map<Long,List<Body>> byChunk=new HashMap<>();
    private final Map<Long,Column> columns=new ConcurrentHashMap<>();

    public static GlacierCaveBranches of(PlanetModel model) {
        var held=model.derived(GlacierCaveBranches.class);
        return held!=null?held:model.derive(GlacierCaveBranches.class,new GlacierCaveBranches(model));
    }
    private GlacierCaveBranches(PlanetModel model) {
        this.model=model;glaciers=Glaciers.of(model);parent=GlacierCaves.of(model);var made=new ArrayList<Body>();var rejected=new ArrayList<Diagnostic>();
        for(var conduit:parent.bodies()) {
            var candidates=candidates(conduit);
            if(candidates.isEmpty()) {
                rejected.add(new Diagnostic(conduit.id(),"NO_CANDIDATE",0,0,0));
                continue;
            }
            boolean accepted=false;int tried=0;
            for(var branch:candidates) {
                if(tried++>=CANDIDATE_LIMIT)break;
                if(overlaps(branch,made)) {
                    rejected.add(new Diagnostic(conduit.id(),"OVERLAP",branch.minX,branch.minY,branch.minZ));
                    continue;
                }
                var failure=connectionFailure(branch);
                if(failure==null) {made.add(branch);accepted=true;break;}
                rejected.add(failure);
            }
            if(!accepted&&tried>=CANDIDATE_LIMIT)
                rejected.add(new Diagnostic(conduit.id(),"CANDIDATE_LIMIT",tried,0,0));
        }
        made.sort(Comparator.comparingLong(Body::id));bodies=List.copyOf(made);
        diagnostics=List.copyOf(rejected);
        for(var body:bodies)for(long chunk:body.chunks())byChunk.computeIfAbsent(chunk,k->new ArrayList<>()).add(body);
    }

    private List<Body> candidates(GlacierCaves.Body conduit) {
        var layout=glaciers.layout(conduit.tongue());var candidates=new ArrayList<Candidate>();
        int first=Math.max(conduit.moulinNode()+3,layout.ela+2),last=layout.nodes()-7;
        for(int node=first;node<=last;node++) {
            if(layout.surface[node]-layout.floor[node]<14||layout.crevasse[node]>=.20)continue;
            int a=Math.max(0,node-1),b=Math.min(layout.nodes()-1,node+1);
            double tx=layout.px[b]-layout.px[a],tz=layout.pz[b]-layout.pz[a],length=Math.hypot(tx,tz);if(length<1e-6)continue;
            tx/=length;tz/=length;double offset=Math.min(8,Math.max(4,layout.half[node]*.32));
            for(int side:new int[]{-1,1}) {
                double sx=layout.px[node]-tz*offset*side,sz=layout.pz[node]+tx*offset*side;
                var at=glaciers.at((int)Math.floor(sx),(int)Math.floor(sz));
                if(at==null||at.part()!=Glaciers.Part.ICE||at.tongue().id()!=conduit.tongue()||at.firn()
                        ||at.thickness()<12||at.crevasse()>=.20||Math.hypot(sx-conduit.x()[0],sz-conduit.z()[0])<24)continue;
                var join=findJoin(conduit,sx,sz,at.floor()+1.5);if(join==null)continue;
                if(openSnoutAtJoin(layout,join))continue;
                double lateral=Math.hypot(sx-join.voxel().x(),sz-join.voxel().z());if(lateral<3||lateral>18)continue;
                candidates.add(new Candidate(node,side,sx,sz,at,join,lateral));
            }
        }
        candidates.sort(Comparator.comparingDouble((Candidate c)->c.at().thickness()).reversed()
                .thenComparingInt(Candidate::node).thenComparingInt(Candidate::side)
                .thenComparingDouble(Candidate::x).thenComparingDouble(Candidate::z));
        var selected=new ArrayList<Candidate>(Math.min(CANDIDATE_LIMIT,candidates.size()));
        for(var candidate:candidates) {
            boolean separated=true;
            for(var held:selected)if(Math.abs(candidate.node()-held.node())<CANDIDATE_NODE_SEPARATION){separated=false;break;}
            if(separated)selected.add(candidate);
            if(selected.size()==CANDIDATE_LIMIT)break;
        }
        if(selected.size()<CANDIDATE_LIMIT)for(var candidate:candidates) {
            if(!selected.contains(candidate))selected.add(candidate);
            if(selected.size()==CANDIDATE_LIMIT)break;
        }
        var out=new ArrayList<Body>(selected.size());
        for(var candidate:selected)out.add(body(conduit,candidate));
        return List.copyOf(out);
    }

    private boolean openSnoutAtJoin(Glaciers.Layout layout,Join join) {
        int reach=(int)Math.ceil(RADIUS+SHELL),cx=join.voxel().x(),cy=join.voxel().y(),cz=join.voxel().z();
        for(int z=cz-reach;z<=cz+reach;z++)for(int x=cx-reach;x<=cx+reach;x++)
            for(int y=cy;y<=cy+1;y++)if(layout.caveAir(x+.5,y,z+.5)&&parent.code(x,y,z)==GlacierCaves.Code.KEEP)return true;
        return false;
    }

    private Body body(GlacierCaves.Body conduit,Candidate best) {
        double[] x={best.x(),best.x(),best.join().voxel().x()+.5},y={Math.floor(best.at().surface()),best.at().floor()+1.5,best.join().voxel().y()+.5},
                z={best.z(),best.z(),best.join().voxel().z()+.5};
        double reach=RADIUS+SHELL;int minX=(int)Math.floor(Arrays.stream(x).min().orElse(0)-reach),
                maxX=(int)Math.ceil(Arrays.stream(x).max().orElse(0)+reach),minY=(int)Math.floor(Arrays.stream(y).min().orElse(0)-reach),
                maxY=(int)Math.ceil(Arrays.stream(y).max().orElse(0)+reach),minZ=(int)Math.floor(Arrays.stream(z).min().orElse(0)-reach),
                maxZ=(int)Math.ceil(Arrays.stream(z).max().orElse(0)+reach);
        var chunks=new HashSet<Long>();for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)
            for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)chunks.add(key(cx,cz));
        long id=Noise.mix(conduit.id()^best.node()^((long)(best.side()+2)<<48)^0xB2A7C4L);
        return new Body(id,conduit.id(),conduit.tongue(),best.node(),
                best.join().index(),x,y,z,RADIUS,minX,minY,minZ,maxX,maxY,maxZ,chunks);
    }
    private record Candidate(int node,int side,double x,double z,Glaciers.At at,Join join,double lateral) {}
    private record Join(V voxel,int index) {}

    private Join findJoin(GlacierCaves.Body body,double x,double z,double targetY) {
        Join best=null;double distance=Double.POSITIVE_INFINITY;double[] px=body.x(),py=body.y(),pz=body.z();
        for(int bz=(int)Math.floor(z)-8;bz<=(int)Math.floor(z)+8;bz++)for(int bx=(int)Math.floor(x)-8;bx<=(int)Math.floor(x)+8;bx++)
            for(int y=(int)Math.floor(targetY)-4;y<=(int)Math.ceil(targetY)+4;y++) {
                if(wet(parent.code(bx,y,bz))&&wet(parent.code(bx,y+1,bz))) {
                    int index=0;double parentDistance=Double.POSITIVE_INFINITY;
                    for(int i=0;i<px.length;i++){double pd=Math.sqrt(sq(bx+.5-px[i])+sq(y+.5-py[i])+sq(bz+.5-pz[i]));if(pd<parentDistance){parentDistance=pd;index=i;}}
                    if(parentDistance>body.radius()+1)continue;
                    double d=Math.sqrt(sq(bx+.5-x)+sq(y+.5-targetY)+sq(bz+.5-z));if(d<distance){distance=d;best=new Join(new V(bx,y,bz),index);}
                }
            }
        return best;
    }

    private Diagnostic connectionFailure(Body body) {
        V start=new V((int)Math.floor(body.x[0]),(int)Math.floor(body.y[0])-1,(int)Math.floor(body.z[0]));
        V end=new V((int)Math.floor(body.x[2]),(int)Math.floor(body.y[2]),(int)Math.floor(body.z[2]));
        if(!composite(body,start.x,start.y,start.z))return new Diagnostic(body.parentId,"MOUTH_FEET",start.x,start.y,start.z);
        if(!composite(body,start.x,start.y+1,start.z))return new Diagnostic(body.parentId,"MOUTH_HEAD",start.x,start.y+1,start.z);
        var seen=new HashSet<V>();var queue=new ArrayDeque<V>();seen.add(start);queue.add(start);int[][] d={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!queue.isEmpty()&&seen.size()<50_000){var v=queue.removeFirst();for(var q:d){var n=new V(v.x+q[0],v.y+q[1],v.z+q[2]);
            if(composite(body,n.x,n.y,n.z)&&composite(body,n.x,n.y+1,n.z)&&seen.add(n))queue.add(n);}}
        if(!seen.contains(end))return new Diagnostic(body.parentId,"NO_ROUTE",end.x,end.y,end.z);
        return containmentFailure(body);
    }
    private Diagnostic containmentFailure(Body body) {
        int[][] faces={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0},{0,1,0}};
        for(int z=body.minZ;z<=body.maxZ;z++)for(int x=body.minX;x<=body.maxX;x++)for(int y=body.minY;y<=body.maxY;y++) {
            if(!wet(code(body,x,y,z)))continue;
            for(var face:faces) {
                int nx=x+face[0],ny=y+face[1],nz=z+face[2];Code own=code(body,nx,ny,nz);
                var parentFace=parent.code(nx,ny,nz);
                if(wet(own)||own==Code.ICE||own==Code.BED_ROCK||wet(parentFace)||parentFace==GlacierCaves.Code.ICE)continue;
                var at=glaciers.at(x,z);
                boolean mouth=Math.hypot(x+.5-body.x[0],z+.5-body.z[0])<=body.radius+1;
                if(face[1]>0&&mouth&&y==(int)Math.floor(at.surface()))continue;
                return new Diagnostic(body.parentId,"OPEN_FACE_"+face[0]+"_"+face[1]+"_"+face[2],x,y,z);
            }
        }
        return null;
    }
    private boolean overlaps(Body candidate,List<Body> accepted) {
        for(var other:accepted) {
            if(candidate.maxX<other.minX||candidate.minX>other.maxX||candidate.maxY<other.minY
                    ||candidate.minY>other.maxY||candidate.maxZ<other.minZ||candidate.minZ>other.maxZ)continue;
            for(int z=Math.max(candidate.minZ,other.minZ);z<=Math.min(candidate.maxZ,other.maxZ);z++)
                for(int x=Math.max(candidate.minX,other.minX);x<=Math.min(candidate.maxX,other.maxX);x++)
                    for(int y=Math.max(candidate.minY,other.minY);y<=Math.min(candidate.maxY,other.maxY);y++)
                        if(code(candidate,x,y,z)!=Code.KEEP&&code(other,x,y,z)!=Code.KEEP)return true;
        }
        return false;
    }
    private boolean composite(Body body,int x,int y,int z){return wet(code(body,x,y,z))||wet(parent.code(x,y,z));}
    public List<Body> bodies(){return bodies;}
    public List<Diagnostic> diagnostics(){return diagnostics;}
    public boolean touches(int minX,int minZ){return byChunk.containsKey(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));}
    public Code code(int x,int y,int z){var c=column(x,z);return y<c.lo||y>=c.lo+c.codes.length?Code.KEEP:c.codes[y-c.lo];}
    public boolean claims(int x,int y,int z){return wet(code(x,y,z));}
    public boolean owns(int x,int y,int z){return code(x,y,z)!=Code.KEEP;}
    public int[] bounds(int x,int z){var c=column(x,z);return c.codes.length==0?CaveRegistry.EMPTY:new int[]{c.lo,c.lo+c.codes.length-1};}
    public int[] hollowSpans(int x,int z){var b=bounds(x,z);if(b.length==0)return CaveRegistry.EMPTY;int[] out=new int[(b[1]-b[0]+1)*2];int n=0,s=Integer.MIN_VALUE;
        for(int y=b[0];y<=b[1]+1;y++){boolean in=y<=b[1]&&claims(x,y,z);if(in&&s==Integer.MIN_VALUE)s=y;else if(!in&&s!=Integer.MIN_VALUE){out[n++]=s;out[n++]=y-1;s=Integer.MIN_VALUE;}}return Arrays.copyOf(out,n);}
    public void forEachShielded(int minX,int minZ,GlacierCaves.Shield out){if(!touches(minX,minZ))return;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++){int[] b=bounds(x,z);if(b.length==0)continue;
            for(int y=b[0];y<=b[1];y++)if(code(x,y,z)!=Code.KEEP)out.set(x,y,z);}}
    private Column column(int x,int z){if(!byChunk.containsKey(key(Math.floorDiv(x,16),Math.floorDiv(z,16))))return EMPTY;
        return columns.computeIfAbsent(blockKey(x,z),k->makeColumn(x,z));}
    private Column makeColumn(int x,int z){var near=byChunk.get(key(Math.floorDiv(x,16),Math.floorDiv(z,16)));if(near==null)return EMPTY;
        int lo=near.stream().mapToInt(Body::minY).min().orElse(0),hi=near.stream().mapToInt(Body::maxY).max().orElse(-1);if(lo>hi)return EMPTY;
        Code[] codes=new Code[hi-lo+1];Arrays.fill(codes,Code.KEEP);for(int y=lo;y<=hi;y++)for(var b:near){var c=code(b,x,y,z);if(wet(c)){codes[y-lo]=c;break;}if(c==Code.ICE||c==Code.BED_ROCK)codes[y-lo]=c;}return new Column(lo,codes);}
    private Code code(Body b,int x,int y,int z) {
        if(x<b.minX||x>b.maxX||y<b.minY||y>b.maxY||z<b.minZ||z>b.maxZ)return Code.KEEP;
        Code raw=rawCode(b,x,y,z);if(raw!=Code.KEEP)return raw;
        if(wet(parent.code(x,y,z)))return Code.KEEP;
        if(y>model.column(x,z).top(model.config.seaLevel())-1)return Code.KEEP;
        var at=glaciers.at(x,z);
        if(at==null||at.part()!=Glaciers.Part.ICE||at.tongue().id()!=b.tongue)return Code.KEEP;
        int[][] faces={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(var face:faces)if(wet(rawCode(b,x+face[0],y+face[1],z+face[2])))return Code.BED_ROCK;
        return Code.KEEP;
    }
    private Code rawCode(Body b,int x,int y,int z){double d=distance(b,x+.5,y+.5,z+.5);if(d>b.radius+SHELL)return Code.KEEP;
        if(wet(parent.code(x,y,z)))return Code.KEEP;var at=glaciers.at(x,z);if(at==null||at.part()!=Glaciers.Part.ICE||at.tongue().id()!=b.tongue)return Code.KEEP;
        int floor=(int)Math.floor(at.floor()),surface=(int)Math.floor(at.surface());if(y<floor||y>surface)return Code.KEEP;
        var material=glaciers.layout(at.tongue()).code(at,x,y,z,model.column(x,z).top(model.config.seaLevel()));
        if(material!=Glaciers.Material.PACKED_ICE&&material!=Glaciers.Material.BLUE_ICE
                &&material!=Glaciers.Material.DIRTY_ICE)return Code.KEEP;
        if(d>b.radius)return Code.ICE;boolean mouth=Math.hypot(x+.5-b.x[0],z+.5-b.z[0])<=b.radius+1;
        if(!mouth&&y>surface-3)return Code.KEEP;return mouth&&y<surface?Code.FALLING:Code.WATER;}
    private double distance(Body b,double x,double y,double z){double best=Double.POSITIVE_INFINITY;for(int i=1;i<b.x.length;i++){double ax=b.x[i-1],ay=b.y[i-1],az=b.z[i-1],dx=b.x[i]-ax,dy=b.y[i]-ay,dz=b.z[i]-az,l=dx*dx+dy*dy+dz*dz,q=l<1e-9?0:Noise.clamp(((x-ax)*dx+(y-ay)*dy+(z-az)*dz)/l,0,1);best=Math.min(best,Math.sqrt(sq(x-ax-q*dx)+sq(y-ay-q*dy)+sq(z-az-q*dz)));}return best;}
    private static boolean wet(Code c){return c==Code.WATER||c==Code.FALLING;}
    private static boolean wet(GlacierCaves.Code c){return c==GlacierCaves.Code.WATER||c==GlacierCaves.Code.FALLING;}
    private static double sq(double v){return v*v;}private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}private static long blockKey(int x,int z){return key(x,z);}
}
