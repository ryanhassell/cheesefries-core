package org.realisticworldgen.planet;

import java.util.*;

/** E3/E4 mechanical caves in hard rock. Talus caves are voids under a real failed-rock apron below a steep face;
 * crevice caves are narrow fissures aligned with the structural edge that deformed hard crystalline ground. */
public final class MechanicalCaves {
    public enum Type {TALUS,CREVICE}
    /** One causally linked fracture in a CREVICE network. MAIN owns the surface mouth, SPLAY is a conjugate joint,
     * LOWER is a parallel deeper tier, and LINK joins that tier back to the accessible network. */
    public enum MemberKind {MAIN,SPLAY,LOWER,LINK}
    public record RouteCell(int x,int y,int z) {}
    public record Member(MemberKind kind,double x0,double z0,double y0,double x1,double z1,double y1,
                         double halfWidth,double halfHeight) {
        public double length() {return Math.sqrt((x1-x0)*(x1-x0)+(y1-y0)*(y1-y0)+(z1-z0)*(z1-z0));}
    }
    public record Body(long id,Type type,int cell,Geology.Province province,double hardness,double slope,double talus,int boundary,int structuralEdge,
                       double x0,double z0,double y0,double x1,double z1,double y1,double halfWidth,double halfHeight,
                       int minX,int minY,int minZ,int maxX,int maxY,int maxZ,List<Member> members,Set<RouteCell> route) {
        public boolean boundsContain(int x,int z) {return x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ;}
        public double length() {double n=0;for(var member:members)n+=member.length();return n;}
        /** Conservative generation/report chunks, including the one-block owned host shell. */
        public Set<Long> chunks() {
            var out=new HashSet<Long>();
            for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++) for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++) out.add(key(cx,cz));
            return Set.copyOf(out);
        }
    }

    public static final int ROOF=3,MIN_Y=-54,MAX_REACH=7;
    private static final long SALT=0xE3E4CA7E5L;
    private final PlanetModel model;private final WaterTable table;private final Structure structure;private final long seed;private final int sea;
    private final List<Body> bodies;private final Map<Long,List<Body>> byChunk=new HashMap<>();
    private record Held(long id,int x,int z,int[] spans) {}
    /** Bounded racy memo of immutable body-column spans. Shell repair asks the same columns at many Y levels. */
    private final Held[] resolved=new Held[16384];

    public static MechanicalCaves of(PlanetModel model) {
        return model.deriveOnce(MechanicalCaves.class,()->new MechanicalCaves(model));
    }
    private MechanicalCaves(PlanetModel model) {this(model,true);}
    /** {@code scan} false makes a builder that holds no bodies: the candidate methods work, the planet scan does not run ({@link Coarse} uses it). */
    private MechanicalCaves(PlanetModel model,boolean scan) {
        this.model=model;table=WaterTable.of(model);structure=Structure.of(model);seed=model.seed;sea=model.config.seaLevel();
        var made=new ArrayList<Body>();
        for(int cell=0;scan&&cell<model.grid.count;cell++) {
            var gate=gate(model,structure,cell,sea,seed);
            if(gate==null) continue;
            if(gate.talusRoll) addIfSpaced(made,talusCandidate(cell,gate));
            if(gate.creviceRoll) addIfSpaced(made,creviceCandidate(cell,gate));
        }
        bodies=List.copyOf(made);
        for(var b:bodies) for(int cz=Math.floorDiv(b.minZ,16);cz<=Math.floorDiv(b.maxZ,16);cz++)
            for(int cx=Math.floorDiv(b.minX,16);cx<=Math.floorDiv(b.maxX,16);cx++) byChunk.computeIfAbsent(key(cx,cz),k->new ArrayList<>()).add(b);
    }
    /** The TALUS body the cell proposes, or null: a function of the cell alone (spacing against other bodies is applied by the caller). */
    private Body talusCandidate(int cell,Gate g) {
        double slope=model.surfaceSlope((int)Math.floor(g.p[0]),(int)Math.floor(g.p[1]));
        double talus=model.talusAt(g.p[0],g.p[1]);
        return slope>=.38&&talus>=.7?talus(cell,g.province,g.hard,slope,talus,g.p,g.draw):null;
    }
    /** The CREVICE body the cell proposes, or null: a function of the cell alone. */
    private Body creviceCandidate(int cell,Gate g) {return crevice(cell,g.province,g.hard,g.fabric,g.p,g.draw);}
    /** The cheap per-cell gate in front of every body, shared by the constructor and {@link #coarse}: land, hard rock, hardness, and the two seed rolls. Everything
     *  after it (slope, talus, the axis, water, the walking route, spacing) can only remove a candidate, never add one. */
    private record Gate(double[] p,double hard,Geology.Province province,long draw,boolean talusRoll,boolean creviceRoll,Structure.Fault fabric) {}
    private static Gate gate(PlanetModel model,Structure structure,int cell,int sea,long seed) {
        if(model.height(cell)<=sea) return null;
        var province=model.geology.province(cell);
        if(!hard(province)) return null;
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        double hard=model.hardnessAt(p[0],p[1]);
        if(hard<.70) return null;
        long draw=Noise.mix(seed^SALT^(long)cell*0x9E3779B97F4A7C15L);
        // The roll is independent of the expensive fine-erosion slope/talus samples. Reject the seven eighths that
        // cannot become TALUS before asking FineErosion; evaluation order changes, accepted bodies do not.
        boolean talusRoll=Noise.unit(draw^1)<.13;
        var fabric=structure.faultAtCell(cell);
        double fractured=fabric.faultIntensity();
        boolean creviceRoll=fabric.faulted()&&fractured>=.12&&Noise.unit(draw^2)<.07+.10*fractured;
        if(!talusRoll&&!creviceRoll) return null;
        return new Gate(p,hard,province,draw,talusRoll,creviceRoll,fabric);
    }

    /** Farthest a TALUS body's box can reach from its cell's ground point: the mouth 6 out, the axis 24 more, the 7-block index reach. */
    private static final int TALUS_FAR=40;
    /** The same for a CREVICE body: the axis centre 6 off, a half axis of 21, a splay of 30, the index reach. */
    private static final int CREVICE_FAR=70;
    /** The exact answer to "does a body of this planet reach the chunk", got lazily and WITHOUT the planet scan. The cheap gate picks the candidate cells once; a
     *  cell's proposed body is a pure function of the cell ({@link #talusCandidate}), and the scan keeps a proposal exactly when no earlier kept body of its type
     *  has a centre within the spacing. So a chunk is answered by building only the proposals within reach of it and, for spacing, those within the spacing of
     *  those (recursively, earlier cells only). The same code builds the bodies in the constructor, so the answer equals {@link MechanicalCaves#touches}. */
    public static final class Lazy {
        private final MechanicalCaves builder;
        private final Map<Long,List<Cand>> near=new HashMap<>(),bucket=new HashMap<>();
        private int proposed;
        private static final int BUCKET=64;
        private static final int GROUP_CHUNKS=BUCKET/16;
        // Long.hashCode otherwise XORs the two small grid coordinates together. An odd
        // multiplier spreads the X bits while keeping the packed pair one-to-one.
        private static long bucketKey(int bx,int bz) {return key(bx*0x9E3779B9,bz);}
        private static final class Cand {
            final int cell;final Gate g;final Type type;Body body;boolean built;Boolean kept;
            final int minCX,minCZ,maxCX,maxCZ;
            Cand(int cell,Gate g,Type type){
                this.cell=cell;this.g=g;this.type=type;
                int px=(int)Math.floor(g.p[0]),pz=(int)Math.floor(g.p[1]);
                int far=type==Type.TALUS?TALUS_FAR:CREVICE_FAR;
                minCX=Math.floorDiv(px-far,16);maxCX=Math.floorDiv(px+far,16);
                minCZ=Math.floorDiv(pz-far,16);maxCZ=Math.floorDiv(pz+far,16);
            }
        }
        private Lazy(MechanicalCaves builder) {this.builder=builder;}
        /** Proposed bodies built so far (tests and the log). */
        public synchronized int proposed() {return proposed;}
        public boolean touches(int minX,int minZ) {return touches(Type.TALUS,minX,minZ)||touches(Type.CREVICE,minX,minZ);}
        public synchronized boolean touches(Type type,int minX,int minZ) {
            int cx=Math.floorDiv(minX,16),cz=Math.floorDiv(minZ,16);
            var list=near.get(bucketKey(Math.floorDiv(cx,GROUP_CHUNKS),Math.floorDiv(cz,GROUP_CHUNKS)));
            if(list==null) return false;
            for(var c:list) {
                // Filter to the original inclusive chunk window before any terrain lookup.
                if(c.type!=type||cx<c.minCX||cx>c.maxCX||cz<c.minCZ||cz>c.maxCZ) continue;
                var b=body(c);
                if(b!=null&&cx>=Math.floorDiv(b.minX,16)&&cx<=Math.floorDiv(b.maxX,16)&&cz>=Math.floorDiv(b.minZ,16)&&cz<=Math.floorDiv(b.maxZ,16)&&kept(c)) return true;
            }
            return false;
        }
        private Body body(Cand c) {
            if(!c.built) {c.body=c.type==Type.TALUS?builder.talusCandidate(c.cell,c.g):builder.creviceCandidate(c.cell,c.g);c.built=true;proposed++;}
            return c.body;
        }
        /** Whether the scan keeps this cell's proposal: it has one and no earlier kept body of its type has a centre within the spacing of its own. */
        private boolean kept(Cand c) {
            if(c.kept!=null) return c.kept;
            var b=body(c);
            if(b==null) return c.kept=false;
            double spacing=c.type==Type.CREVICE?80:96;
            int reach=(int)Math.ceil(spacing+(c.type==Type.CREVICE?12:60));
            int px=(int)Math.floor(c.g.p[0]),pz=(int)Math.floor(c.g.p[1]);
            for(int bz=Math.floorDiv(pz-reach,BUCKET);bz<=Math.floorDiv(pz+reach,BUCKET);bz++)
                for(int bx=Math.floorDiv(px-reach,BUCKET);bx<=Math.floorDiv(px+reach,BUCKET);bx++) {
                    var in=bucket.get(bucketKey(bx,bz));
                    if(in==null) continue;
                    for(var o:in) {
                        if(o.type!=c.type||o.cell>=c.cell) continue;
                        var ob=body(o);
                        if(ob!=null&&Math.hypot((ob.x0+ob.x1-b.x0-b.x1)*.5,(ob.z0+ob.z1-b.z0-b.z1)*.5)<spacing&&kept(o)) return c.kept=false;
                    }
                }
            return c.kept=true;
        }
        private void add(Cand c) {
            // One reference per intersecting 4 x 4 group instead of 36-100 per-chunk entries.
            // Append in the scan's original cell order so the first kept match stays the same.
            for(int bz=Math.floorDiv(c.minCZ,GROUP_CHUNKS);bz<=Math.floorDiv(c.maxCZ,GROUP_CHUNKS);bz++)
                for(int bx=Math.floorDiv(c.minCX,GROUP_CHUNKS);bx<=Math.floorDiv(c.maxCX,GROUP_CHUNKS);bx++)
                    near.computeIfAbsent(bucketKey(bx,bz),k->new ArrayList<>(2)).add(c);
            int px=(int)Math.floor(c.g.p[0]),pz=(int)Math.floor(c.g.p[1]);
            bucket.computeIfAbsent(bucketKey(Math.floorDiv(px,BUCKET),Math.floorDiv(pz,BUCKET)),k->new ArrayList<>(2)).add(c);
        }
    }
    public static Lazy lazy(PlanetModel model) {
        return model.deriveOnce(Lazy.class,()->{
            var builder=new MechanicalCaves(model,false);
            var out=new Lazy(builder);
            for(int cell=0;cell<model.grid.count;cell++) {
                var g=gate(model,builder.structure,cell,builder.sea,model.seed);
                if(g==null) continue;
                if(g.talusRoll) out.add(new Lazy.Cand(cell,g,Type.TALUS));
                if(g.creviceRoll) out.add(new Lazy.Cand(cell,g,Type.CREVICE));
            }
            return out;
        });
    }
    private static boolean hard(Geology.Province p) {
        return p==Geology.Province.CRATON||p==Geology.Province.METAMORPHIC||p==Geology.Province.VOLCANIC||p==Geology.Province.ULTRAMAFIC;
    }
    private void addIfSpaced(List<Body> made,Body b) {
        if(b==null) return;
        double spacing=b.type==Type.CREVICE?80:96;
        for(var o:made) if(o.type==b.type&&Math.hypot((o.x0+o.x1-b.x0-b.x1)*.5,(o.z0+o.z1-b.z0-b.z1)*.5)<spacing) return;
        made.add(b);
    }
    private Body talus(int cell,Geology.Province province,double hard,double slope,double talus,double[] p,long draw) {
        double step=8,hE=model.column((int)Math.floor(p[0]+step),(int)Math.floor(p[1])).height(),hW=model.column((int)Math.floor(p[0]-step),(int)Math.floor(p[1])).height();
        double hS=model.column((int)Math.floor(p[0]),(int)Math.floor(p[1]+step)).height(),hN=model.column((int)Math.floor(p[0]),(int)Math.floor(p[1]-step)).height();
        double dx=hW-hE,dz=hN-hS,n=Math.hypot(dx,dz);if(n<2) return null;dx/=n;dz/=n;// downhill
        double len=10+14*Noise.unit(draw^3),x0=p[0]+dx*6,z0=p[1]+dz*6,x1=x0-dx*len,z1=z0-dz*len;
        int g0=model.column((int)Math.floor(x0),(int)Math.floor(z0)).top(sea),g1=model.column((int)Math.floor(x1),(int)Math.floor(z1)).top(sea);
        double y0=g0-1,y1=Math.min(g1-ROOF-1,y0-2),hw=1.7+1.5*Noise.unit(draw^4),hh=1.5+1.2*Noise.unit(draw^5);
        var member=new Member(MemberKind.MAIN,x0,z0,y0,x1,z1,y1,hw,hh);
        return build(draw,Type.TALUS,cell,province,hard,slope,talus,model.boundary(cell),-1,
                x0,z0,y0,x1,z1,y1,hw,hh,List.of(member));
    }
    private Body crevice(int cell,Geology.Province province,double hard,Structure.Fault fabric,double[] p,long draw) {
        if(!fabric.faulted()) return null;
        int ei=fabric.faultEdge(),boundary=fabric.boundary().ordinal();
        double dx=fabric.faultX(),dz=fabric.faultZ();
        double len=18+24*Noise.unit(draw^6),off=(Noise.unit(draw^7)-.5)*12;
        double cx=p[0]-dz*off,cz=p[1]+dx*off,x0=cx-dx*len*.5,z0=cz-dz*len*.5,x1=cx+dx*len*.5,z1=cz+dz*len*.5;
        int g0=model.column((int)Math.floor(x0),(int)Math.floor(z0)).top(sea),g1=model.column((int)Math.floor(x1),(int)Math.floor(z1)).top(sea);
        double y0=g0-1,y1=Math.min(g1-ROOF-1,y0-(8+10*Noise.unit(draw^8)));
        double hw=1.4+1.0*Noise.unit(draw^10),hh=4+4*Noise.unit(draw^11);
        var members=new ArrayList<Member>();members.add(new Member(MemberKind.MAIN,x0,z0,y0,x1,z1,y1,hw,hh));
        // Conjugate joints leave the principal mapped fracture at real shared points. Their angle is set once by the
        // structural edge; noise changes length and side, never the geological cause or the junction.
        int splays=1+(Noise.unit(draw^12)<.38?1:0);
        for(int k=0;k<splays;k++) {
            double q=.34+k*.28,joinX=Noise.lerp(x0,x1,q),joinZ=Noise.lerp(z0,z1,q),joinY=Noise.lerp(y0,y1,q);
            double angle=(.88+.28*Noise.unit(draw^13+k))*(Noise.unit(draw^15+k)<.5?-1:1);
            double sx=dx*Math.cos(angle)-dz*Math.sin(angle),sz=dx*Math.sin(angle)+dz*Math.cos(angle);
            double sl=12+18*Noise.unit(draw^17+k),sy=joinY-(3+6*Noise.unit(draw^19+k));
            members.add(new Member(MemberKind.SPLAY,joinX,joinZ,joinY,joinX+sx*sl,joinZ+sz*sl,sy,
                    Math.max(1.15,hw*.72),Math.max(2.4,hh*.62)));
        }
        // Strongly deformed, thick hard rock can carry a second parallel joint tier. A steep connector starts and ends
        // on the two tiers, so the lower fracture is never a detached noise cavity.
        if(fabric.faultIntensity()>.48&&hh>=5.2&&Noise.unit(draw^21)<.52) {
            double drop=8+7*Noise.unit(draw^22),q0=.25,q1=.82;
            double lx0=Noise.lerp(x0,x1,q0),lz0=Noise.lerp(z0,z1,q0),ly0=Noise.lerp(y0,y1,q0)-drop;
            double lx1=Noise.lerp(x0,x1,q1),lz1=Noise.lerp(z0,z1,q1),ly1=Noise.lerp(y0,y1,q1)-drop;
            members.add(new Member(MemberKind.LOWER,lx0,lz0,ly0,lx1,lz1,ly1,Math.max(1.2,hw*.82),Math.max(2.5,hh*.55)));
            double jq=.42,jx=Noise.lerp(x0,x1,jq),jz=Noise.lerp(z0,z1,jq),jy=Noise.lerp(y0,y1,jq);
            members.add(new Member(MemberKind.LINK,jx,jz,jy,jx,jz,jy-drop,Math.max(1.2,hw*.72),Math.max(2.3,hh*.48)));
        }
        return build(draw,Type.CREVICE,cell,province,hard,0,0,boundary,ei,x0,z0,y0,x1,z1,y1,hw,hh,List.copyOf(members));
    }
    private Body build(long id,Type type,int cell,Geology.Province province,double hard,double slope,double talus,int boundary,int edge,
                       double x0,double z0,double y0,double x1,double z1,double y1,double hw,double hh,List<Member> members) {
        // Includes talus wander, the full hollow radius and one owned host-rock shell column.
        double reach=hw*1.55+1.5;if(reach>MAX_REACH) throw new IllegalArgumentException("mechanical cave exceeds index reach");
        double bx0=Double.POSITIVE_INFINITY,bx1=Double.NEGATIVE_INFINITY,bz0=Double.POSITIVE_INFINITY,bz1=Double.NEGATIVE_INFINITY;
        double by0=Double.POSITIVE_INFINITY,by1=Double.NEGATIVE_INFINITY;
        for(var m:members) {double r=m.halfWidth*1.55+1.5;if(r>MAX_REACH)throw new IllegalArgumentException("mechanical member exceeds index reach");
            bx0=Math.min(bx0,Math.min(m.x0,m.x1)-r);bx1=Math.max(bx1,Math.max(m.x0,m.x1)+r);
            bz0=Math.min(bz0,Math.min(m.z0,m.z1)-r);bz1=Math.max(bz1,Math.max(m.z0,m.z1)+r);
            by0=Math.min(by0,Math.min(m.y0,m.y1)-m.halfHeight-1);by1=Math.max(by1,Math.max(m.y0,m.y1)+m.halfHeight+1);}
        int minX=(int)Math.floor(bx0),maxX=(int)Math.ceil(bx1),minZ=(int)Math.floor(bz0),maxZ=(int)Math.ceil(bz1);
        int minY=Math.max(MIN_Y,(int)Math.floor(by0)),maxY=(int)Math.ceil(by1);
        if(maxY<=MIN_Y) return null;
        // A mechanical cave is dry open space. Reject a body whose axis meets the head or standing surface water at any of five stations.
        for(int i=0;i<=4;i++) {double q=i/4.0,x=Noise.lerp(x0,x1,q),z=Noise.lerp(z0,z1,q),y=Noise.lerp(y0,y1,q);
            var s=model.column((int)Math.floor(x),(int)Math.floor(z));double head=table.headAt(x,z);
            if(Double.isFinite(s.water())||Double.isFinite(s.fallingWater())||!Double.isFinite(head)||head>=y-hh+.5) return null;}
        var body=new Body(id,type,cell,province,hard,slope,talus,boundary,edge,x0,z0,y0,x1,z1,y1,hw,hh,minX,minY,minZ,maxX,maxY,maxZ,members,Set.of());
        // The continuous axis is only a proposal. Accept it only if the FINAL discrete dry volume has a two-block-high,
        // six-connected walking route from a real ground opening to the back of the body.
        Set<RouteCell> route=connectedFinalVolume(body);if(route==null)return null;
        return new Body(id,type,cell,province,hard,slope,talus,boundary,edge,x0,z0,y0,x1,z1,y1,hw,hh,
                minX,minY,minZ,maxX,maxY,maxZ,members,route);
    }

    public List<Body> bodies() {return bodies;}
    public List<Body> bodies(Type type) {return bodies.stream().filter(b->b.type==type).toList();}
    public int ground(int x,int z) {return model.column(x,z).top(sea);}
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0) throw new IllegalArgumentException("not a chunk minimum");
        var b=byChunk.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return b==null?List.of():List.copyOf(b);
    }
    public boolean touches(int minX,int minZ) {return !nearChunk(minX,minZ).isEmpty();}
    public boolean touches(Type type,int minX,int minZ) {return nearChunk(minX,minZ).stream().anyMatch(b->b.type==type);}
    public boolean claims(int x,int y,int z) {for(var b:near(x,z)) if(in(intervals(b,x,z),y)) return true;return false;}
    public boolean claims(Type type,int x,int y,int z) {for(var b:near(x,z)) if(b.type==type&&in(intervals(b,x,z),y)) return true;return false;}
    /** The retained two-high access tree from the real mouth to every member endpoint. */
    public boolean accessRoute(Type type,int x,int y,int z) {
        var cell=new RouteCell(x,y,z);for(var b:near(x,z))if(b.type==type&&b.route.contains(cell))return true;return false;
    }
    private static boolean in(int[] spans,int y) {for(int i=0;i<spans.length;i+=2)if(y>=spans[i]&&y<=spans[i+1])return true;return false;}
    public int[] hollowSpans(int x,int z) {
        return hollowSpans(null,x,z);
    }
    public int[] hollowSpans(Type type,int x,int z) {
        var a=new ArrayList<int[]>();for(var b:near(x,z))if(type==null||b.type==type){int[] spans=intervals(b,x,z);for(int i=0;i<spans.length;i+=2)a.add(new int[]{spans[i],spans[i+1]});}if(a.isEmpty())return CaveRegistry.EMPTY;
        a.sort(Comparator.comparingInt(v->v[0]));int[] out=new int[a.size()*2];int n=0,lo=a.get(0)[0],hi=a.get(0)[1];
        for(int i=1;i<a.size();i++){var s=a.get(i);if(s[0]<=hi+1)hi=Math.max(hi,s[1]);else{out[n++]=lo;out[n++]=hi;lo=s[0];hi=s[1];}}
        out[n++]=lo;out[n++]=hi;return Arrays.copyOf(out,n);
    }
    /** Final mechanical void and its one-block host shell, for the generator's later-carver shield. */
    public void forEachShielded(Type type,int minX,int minZ,Shield out) {
        // Scan a halo so a cave ending just outside this chunk still owns and shields its wall inside this chunk.
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {int[] spans=hollowSpans(type,x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<=spans[i+1];y++) {
                shield(minX,minZ,x,y,z,out);shield(minX,minZ,x,y-1,z,out);shield(minX,minZ,x,y+1,z,out);
                shield(minX,minZ,x-1,y,z,out);shield(minX,minZ,x+1,y,z,out);shield(minX,minZ,x,y,z-1,out);shield(minX,minZ,x,y,z+1,out);
            }}
    }
    public interface Shield {void set(int x,int y,int z);}
    private static void shield(int minX,int minZ,int x,int y,int z,Shield out) {
        if(x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16) out.set(x,y,z);
    }
    private List<Body> near(int x,int z) {var b=byChunk.get(key(Math.floorDiv(x,16),Math.floorDiv(z,16)));return b==null?List.of():b;}
    private record Section(int lo,int hi,boolean mouth) {}
    /** Exact, bounded acceptance over the body's final voxels. Terrain and head are sampled once per X/Z column. */
    private Set<RouteCell> connectedFinalVolume(Body b) {
        int sx=b.maxX-b.minX+1,sy=b.maxY-b.minY+1,sz=b.maxZ-b.minZ+1,plane=sx*sz;
        if(sx<=0||sy<2||sz<=0) return null;
        for(var member:b.members) {
            int x=(int)Math.floor((member.x0+member.x1)*.5),z=(int)Math.floor((member.z0+member.z1)*.5);
            int[] anchor=intervals(b,x,z);if(anchor.length==0)return null;
            int y=(int)Math.floor((member.y0+member.y1)*.5);boolean held=false;
            for(int i=0;i<anchor.length;i+=2)if(y>=anchor[i]-1&&y<=anchor[i+1]+1){held=true;break;}
            if(!held)return null;
        }
        int[][] span=new int[plane][];int[] ground=new int[plane];boolean[] feet=new boolean[plane*sy];var queue=new ArrayDeque<Integer>();
        for(int z=b.minZ;z<=b.maxZ;z++) for(int x=b.minX;x<=b.maxX;x++) {
            int c=(z-b.minZ)*sx+x-b.minX;
            span[c]=intervals(b,x,z,ground,c);
        }
        boolean mouth=false;
        for(int z=b.minZ;z<=b.maxZ;z++) for(int x=b.minX;x<=b.maxX;x++) {
            int c=(z-b.minZ)*sx+x-b.minX;int[] s=span[c];
            if(s.length==0) continue;
            double q=along(b,x,z);
            for(int k=0;k<s.length;k+=2) {boolean opens=q<=.15&&s[k+1]>=ground[c];
                for(int y=Math.max(s[k],b.minY);y<Math.min(s[k+1],b.maxY);y++) {
                    int v=(y-b.minY)*plane+c;feet[v]=true;
                    if(opens) {queue.add(v);mouth=true;}
                }}
        }
        if(!mouth) return null;
        boolean[] seen=new boolean[feet.length];int[] parent=new int[feet.length];Arrays.fill(parent,-2);
        for(int v:queue) {seen[v]=true;parent[v]=-1;}
        while(!queue.isEmpty()) {
            int v=queue.removeFirst(),yi=v/plane,c=v%plane,zi=c/sx,xi=c%sx;
            if(xi>0) enqueue(v,v-1,feet,seen,parent,queue);if(xi+1<sx) enqueue(v,v+1,feet,seen,parent,queue);
            if(zi>0) enqueue(v,v-sx,feet,seen,parent,queue);if(zi+1<sz) enqueue(v,v+sx,feet,seen,parent,queue);
            if(yi>0) enqueue(v,v-plane,feet,seen,parent,queue);if(yi+1<sy) enqueue(v,v+plane,feet,seen,parent,queue);
        }
        // Every accepted crevice member belongs to the mouth's final discrete component. This makes splays and a lower
        // tier actual extensions of the accessible cave rather than detached fractures inside one generous bound.
        for(int i=0;i<feet.length;i++)if(feet[i]&&!seen[i])return null;
        var route=new HashSet<RouteCell>();
        for(var member:b.members) {
            int target=nearestFoot(b,member.x1,member.y1,member.z1,feet,seen,sx,sy,sz,plane);if(target<0)return null;
            for(int v=target;v>=0;v=parent[v]) {int yi=v/plane,c=v%plane,zi=c/sx,xi=c%sx;
                int x=b.minX+xi,y=b.minY+yi,z=b.minZ+zi;route.add(new RouteCell(x,y,z));route.add(new RouteCell(x,y+1,z));}
        }
        return Set.copyOf(route);
    }
    private static int nearestFoot(Body b,double x,double y,double z,boolean[] feet,boolean[] seen,int sx,int sy,int sz,int plane) {
        int best=-1;double distance=Double.POSITIVE_INFINITY;
        for(int yi=0;yi<sy;yi++)for(int zi=0;zi<sz;zi++)for(int xi=0;xi<sx;xi++) {int v=yi*plane+zi*sx+xi;if(!feet[v]||!seen[v])continue;
            double d=Math.abs(b.minX+xi+.5-x)+Math.abs(b.minY+yi-y)+Math.abs(b.minZ+zi+.5-z);
            if(d<distance){distance=d;best=v;}}
        return distance<=8?best:-1;
    }
    private static void enqueue(int from,int v,boolean[] feet,boolean[] seen,int[] parent,ArrayDeque<Integer> queue) {
        if(feet[v]&&!seen[v]) {seen[v]=true;parent[v]=from;queue.addLast(v);}
    }
    private static double along(Body b,int x,int z) {
        double ex=b.x1-b.x0,ez=b.z1-b.z0,l2=ex*ex+ez*ez;
        return l2<1e-9?0:Noise.clamp(((x+.5-b.x0)*ex+(z+.5-b.z0)*ez)/l2,0,1);
    }
    private int[] intervals(Body b,int x,int z) {
        if(!b.boundsContain(x,z)) return CaveRegistry.EMPTY;
        int slot=(int)(Noise.mix(b.id^((long)x*0x9E3779B97F4A7C15L)^((long)z*0x632BE59BD9B4E019L))&(resolved.length-1));
        Held held=resolved[slot];if(held!=null&&held.id==b.id&&held.x==x&&held.z==z)return held.spans;
        int[] spans=intervals(b,x,z,null,0);
        resolved[slot]=new Held(b.id,x,z,spans);return spans;
    }
    // A diagonal fissure can occupy very little of its box. Resolve terrain only
    // once a member reaches this column. Only nonempty spans need a mouth height.
    private int[] intervals(Body b,int x,int z,int[] groundOut,int slot) {
        boolean[] open=null;
        Lithology.Profile profile=null;
        int ground=0,wet=0;
        for(var member:b.members) {
            var section=section(b,member,x,z);
            if(section==null) continue;
            if(open==null) {
                var column=model.column(x,z);
                if(Double.isFinite(column.water())||Double.isFinite(column.fallingWater())
                        ||column.wetland()>=Wetlands.BIOME_BAR||column.height()<=sea) return CaveRegistry.EMPTY;
                profile=model.lithology.profile(x+.5,z+.5);
                ground=column.top(sea);
                double head=table.headAt(x+.5,z+.5);
                if(!Double.isFinite(head)) return CaveRegistry.EMPTY;
                wet=(int)Math.floor(head-.5);
                if(groundOut!=null) groundOut[slot]=ground;
                open=new boolean[b.maxY-b.minY+1];
            }
            int lo=Math.max(section.lo,wet+1),hi=Math.min(section.hi,ground-(section.mouth?0:ROOF));
            for(int y=lo;y<=hi;y++) if(b.type==Type.TALUS||hardUnit(profile.at(y+.5))) open[y-b.minY]=true;
        }
        if(open==null) return CaveRegistry.EMPTY;
        int[] out=new int[open.length*2];int n=0;
        for(int i=0;i<open.length;) {while(i<open.length&&!open[i])i++;if(i==open.length)break;int lo=i;while(i+1<open.length&&open[i+1])i++;
            if(i-lo+1>=2) {out[n++]=b.minY+lo;out[n++]=b.minY+i;}i++;}
        return n==0?CaveRegistry.EMPTY:Arrays.copyOf(out,n);
    }
    private Section section(Body b,Member member,int x,int z) {
        double ex=member.x1-member.x0,ez=member.z1-member.z0,l2=ex*ex+ez*ez;
        double q=l2<1e-9?.5:Noise.clamp(((x+.5-member.x0)*ex+(z+.5-member.z0)*ez)/l2,0,1);
        double cx=member.x0+ex*q,cz=member.z0+ez*q;
        if(b.type==Type.TALUS) {// spaces wander between angular fallen blocks instead of following one smooth tube
            cx+=Noise.value(seed^b.id^0xB01DL,q*7,0,0)*b.halfWidth*.38;
            cz+=Noise.value(seed^b.id^0xB01EL,q*7,0,0)*b.halfWidth*.38;
        }
        double d=Math.hypot(x+.5-cx,z+.5-cz),rough=.85+.15*Noise.value(seed^b.id,x/5.0,0,z/5.0);
        if(d>=member.halfWidth*rough) return null;
        double shape=Math.sqrt(Math.max(0,1-d*d/(member.halfWidth*member.halfWidth)));
        double yc=Noise.lerp(member.y0,member.y1,q);
        int lo=Math.max(MIN_Y,(int)Math.ceil((l2<1e-9?Math.min(member.y0,member.y1):yc)-member.halfHeight*shape));
        int hi=(int)Math.floor((l2<1e-9?Math.max(member.y0,member.y1):yc)+member.halfHeight*shape);
        if(b.type==Type.TALUS) {
            long block=Noise.mix(seed^b.id^((long)x*0x9E3779B97F4A7C15L)^((long)z*0x632BE59BD9B4E019L));
            // Contacts remain around the walking slot, while the middle of the apron stays a connected crawl passage.
            if(d>b.halfWidth*.42) {
                if(Noise.unit(block)<.13) return null;
                lo+=Noise.unit(block^1)<.42?1:0;hi-=Noise.unit(block^2)<.35?1:0;
            }
        }
        return new Section(lo,hi,member.kind==MemberKind.MAIN&&q<.08);
    }
    static boolean hardUnit(Lithology.Unit unit) {return switch(unit) {
        case GRANITE,DIORITE,ANDESITE,GNEISS,DEEPSLATE,BASALT,DOLERITE,SERPENTINITE,PERIDOTITE->true;
        default->false;
    };}
    private static long key(int cx,int cz) {return (long)cx<<32^(cz&0xffffffffL);}
}
