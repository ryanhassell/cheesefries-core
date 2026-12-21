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

/** A12 globular mixing chambers cut into carbonate at former shorelines.
 *
 *  These are neither present-day wave caves nor anchialine conduits. Their elevation comes from a non-present
 *  {@link PaleoBaseLevels.Stage}: the sea datum of that stillstand, carried to its present elevation by the modeled
 *  rock uplift since. A chamber is accepted only where that surface crosses the actual terrain, every interior
 *  block is soluble carbonate, and a final two-block-high route joins a real cliff opening to a roofed lobe.
 *  Today's {@link WaterTable} then decides which part is dry or flooded. */
public final class FlankMarginCaves {
    public static final byte KEEP=0,AIR=1,WATER=2;
    public static final int ROOF=5,SHELL=2;
    private static final double SPACING=72;
    private static final long SALT=0xA12F1A6B4A26EL;
    private static final int[][] SIDES={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    public enum State {DRY,MIXED,FLOODED}
    /** One overlapping globular dissolution chamber. Axes are aligned with the old coast's inward/tangent basis. */
    public record Lobe(double x,double z,double inward,double tangent,double vertical) {}
    public record Body(long id,int sourceCell,int stage,double historicLevel,Lithology.Unit host,int waterLevel,
                       double mouthX,double mouthZ,double centreX,double centreZ,double inwardX,double inwardZ,
                       double neckHalf,List<Lobe> lobes,State state,int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        public Body {lobes=List.copyOf(lobes);}
        public Set<Long> chunks() {
            var out=new HashSet<Long>();
            for(int z=Math.floorDiv(minZ,16);z<=Math.floorDiv(maxZ,16);z++)
                for(int x=Math.floorDiv(minX,16);x<=Math.floorDiv(maxX,16);x++) out.add(key(x,z));
            return Set.copyOf(out);
        }
        public double length() {
            double n=Math.hypot(centreX-mouthX,centreZ-mouthZ);
            for(var l:lobes) n+=Math.max(l.inward,l.tangent);return n;
        }
    }

    private record Held(long key,int[] spans) {}
    private record Outlet(int floor,int dryAir,int waterLevel,boolean wet) {}
    private final PlanetModel model;
    private final PaleoBaseLevels paleo;
    private final WaterTable table;
    private final int sea;
    private volatile List<Body> bodies;
    private final Held[] columns=new Held[8192];
    private final int regionShift;
    private static final int PAD=64;
    private final Map<Long,District> regions=new HashMap<>();
    private record Site(int cell,int stage,long id,double level,double[] land,double[] low) {}
    private record Layout(List<Body> bodies,Map<Long,List<Body>> chunks,Set<Long> routes) {}
    private static final Layout EMPTY=new Layout(List.of(),Map.of(),Set.of());

    // A district contains every site that can compete for spacing or touch a
    // chamber in it, transitively. The forest is flattened before publication.
    private final class District {
        District parent=this;
        final List<Site> sites=new ArrayList<>();
        volatile Layout ready;
        District root() {
            District d=this;
            while(d.parent!=d) {d.parent=d.parent.parent;d=d.parent;}
            return d;
        }
        Layout layout() {
            var value=ready;
            if(value!=null)return value;
            synchronized(this) {
                if(ready!=null)return ready;
                var made=new ArrayList<Body>();
                var routes=new HashSet<Long>();
                var index=new HashMap<Long,List<Body>>();
                for(var site:sites) {
                    var route=new HashSet<Long>();
                    Body body=build(site,route);
                    if(body==null||!spaced(body,made))continue;
                    made.add(body);routes.addAll(route);
                    for(long chunk:body.chunks())index.computeIfAbsent(chunk,unused->new ArrayList<>()).add(body);
                }
                // A failed build leaves no partially published index or routes.
                ready=made.isEmpty()?EMPTY:new Layout(made,index,routes);
                return ready;
            }
        }
    }

    public static FlankMarginCaves of(PlanetModel model) {
        var held=model.derived(FlankMarginCaves.class);
        return held!=null?held:model.derive(FlankMarginCaves.class,new FlankMarginCaves(model));
    }

    private FlankMarginCaves(PlanetModel model) {
        this.model=model;paleo=PaleoBaseLevels.of(model);table=WaterTable.of(model);sea=model.config.seaLevel();
        // Keep even the coarsest custom grid bounded to at most 4 x 4 bins
        // per site: the endpoints are at most two cell widths apart.
        regionShift=Math.max(7,32-Integer.numberOfLeadingZeros((int)Math.ceil(model.config.cellWidth())-1));
        var candidates=new ArrayList<Site>();
        for(int cell=0;cell<model.grid.count;cell++) {
            // The height contour must belong to an actual coastal drainage basin. Without this reach test every
            // mountain contour at an old sea elevation could pretend to be a shoreline, including closed basins.
            if(model.geology.province(cell)!=Geology.Province.CARBONATE||paleo.reach(cell)<.78) continue;
            for(int stage=1;stage<paleo.stageCount();stage++) {
                long id=Noise.mix(model.seed^SALT^(long)cell*0x9E3779B97F4A7C15L^(long)stage*0xC2B2AE3D27D4EB4FL);
                if(Noise.unit(id)>.12) continue;
                var site=site(cell,stage,id);
                if(site==null)continue;
                candidates.add(site);
                // The mouth is within 1.5 of the land-low segment, the centre
                // within another 24. A lobe shifts by <11, radius <=16, plus
                // SHELL+2 and rounding. PAD covers both a touching neighbour
                // (1.5+24+11+16+4+1+1) and spacing (1.5+24+SPACING/2).
                // The bins align with chunks, so each chunk sees one district.
                var district=new District();
                int x0=region(Math.min(site.land[0],site.low[0])-PAD),x1=region(Math.max(site.land[0],site.low[0])+PAD);
                int z0=region(Math.min(site.land[1],site.low[1])-PAD),z1=region(Math.max(site.land[1],site.low[1])+PAD);
                for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++) {
                    var other=regions.putIfAbsent(key(x,z),district);
                    if(other!=null)other.root().parent=district;
                }
            }
        }
        regions.replaceAll((k,d)->d.root());
        // Retain the original global cell/stage order within each independent scan.
        for(var s:candidates)regions.get(key(region(s.land[0]),region(s.land[1]))).sites.add(s);
    }
    private int region(double value) {return (int)Math.floor(value)>>regionShift;}
    private Layout layout(int x,int z) {
        var d=regions.get(key(x>>regionShift,z>>regionShift));
        return d==null?EMPTY:d.layout();
    }

    private Site site(int cell,int stage,long id) {
        var grid=model.grid;int face=grid.face(cell);double level=paleo.coastalLevel(cell,stage);
        // A shoreline is a high point beside ground below the old sea on the same unfolded face. The same level is
        // used on both ends: it is the sea surface which cut this particular uplifted piece of rock.
        if(model.height(cell)<=level+2) return null;
        double[] land=grid.block(face,grid.x(cell),grid.z(cell)),low=null;double least=Double.POSITIVE_INFINITY;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;int next=grid.neighbor(cell,dx,dz);
            if(grid.face(next)!=face||model.height(next)>=level-2) continue;
            double[] p=grid.block(face,grid.x(next),grid.z(next));double d=Math.hypot(p[0]-land[0],p[1]-land[1]);
            if(d>model.config.cellWidth()*2||d>=least) continue;least=d;low=p;
        }
        return low==null?null:new Site(cell,stage,id,level,land,low);
    }
    private Body build(Site site,Set<Long> route) {
        int cell=site.cell,stage=site.stage;long id=site.id;
        double level=site.level;double[] land=site.land,low=site.low;
        double nx=land[0]-low[0],nz=land[1]-low[1],length=Math.hypot(nx,nz);if(length<1) return null;nx/=length;nz/=length;
        double hx=land[0],hz=land[1],lx=low[0],lz=low[1];
        for(int i=0;i<14;i++) {
            double mx=(hx+lx)*.5,mz=(hz+lz)*.5;
            if(model.column((int)Math.floor(mx),(int)Math.floor(mz)).height()>level) {hx=mx;hz=mz;} else {lx=mx;lz=mz;}
        }
        double mouthX=(hx+lx)*.5-nx*1.5,mouthZ=(hz+lz)*.5-nz*1.5;
        double back=12+12*Noise.unit(id^1),centreX=mouthX+nx*back,centreZ=mouthZ+nz*back;
        if(model.column((int)Math.floor(centreX),(int)Math.floor(centreZ)).height()<level+ROOF+4) return null;
        var host=model.lithology.unit(centreX,centreZ,level);
        if(!carbonate(host)||model.geology.province(model.grid.cellAt(centreX,centreZ))!=Geology.Province.CARBONATE) return null;
        int count=2+(int)(Noise.unit(id^2)*3);double tx=-nz,tz=nx;var lobes=new ArrayList<Lobe>();
        lobes.add(new Lobe(centreX,centreZ,7+6*Noise.unit(id^3),8+8*Noise.unit(id^4),4+4*Noise.unit(id^5)));
        for(int i=1;i<count;i++) {
            double side=(i%2==0?-1:1)*(5+5*Noise.unit(id^0x10L+i));
            double inward=(i==count-1?4:1)*Noise.unit(id^0x20L+i);
            double x=centreX+tx*side+nx*inward,z=centreZ+tz*side+nz*inward;
            lobes.add(new Lobe(x,z,6+5*Noise.unit(id^0x30L+i),7+7*Noise.unit(id^0x40L+i),3.5+4*Noise.unit(id^0x50L+i)));
        }
        double reach=0;for(var l:lobes) reach=Math.max(reach,Math.hypot(l.x-centreX,l.z-centreZ)+Math.max(l.inward,l.tangent));
        reach+=SHELL+2;double neck=2.2+1.5*Noise.unit(id^6);
        int minX=(int)Math.floor(Math.min(mouthX,centreX)-reach),maxX=(int)Math.ceil(Math.max(mouthX,centreX)+reach);
        int minZ=(int)Math.floor(Math.min(mouthZ,centreZ)-reach),maxZ=(int)Math.ceil(Math.max(mouthZ,centreZ)+reach);
        double vertical=lobes.stream().mapToDouble(Lobe::vertical).max().orElse(4);
        int minY=(int)Math.floor(level-vertical-SHELL-2),maxY=(int)Math.ceil(level+vertical+SHELL+2);
        var mouthSample=model.column((int)Math.floor(mouthX),(int)Math.floor(mouthZ));
        if(mouthSample.channelDistance()<2.5) return null;
        var body=new Body(id,cell,stage,level,host,Integer.MIN_VALUE,mouthX,mouthZ,centreX,centreZ,nx,nz,neck,lobes,State.DRY,
                minX,minY,minZ,maxX,maxY,maxZ);
        Outlet outlet=outlet(body);if(outlet==null) return null;
        // A drowned mouth inherits its one exact standing surface-water block head. A dry opening caps that head:
        // water above the lowest exterior-air voxel would discharge. Reject a shoreline whose wet and dry openings
        // demand incompatible heads instead of selecting one by column or query order.
        int cap=outlet.dryAir==Integer.MAX_VALUE?Integer.MAX_VALUE:outlet.dryAir-1;
        if(outlet.wet&&outlet.waterLevel>cap) return null;
        int waterLevel=outlet.wet?outlet.waterLevel:(int)Math.floor(Math.min(table.headAt(centreX,centreZ),Math.min(cap,outlet.floor-1)));
        State state=waterLevel<level-vertical?State.DRY:waterLevel>=level+vertical?State.FLOODED:State.MIXED;
        body=new Body(id,cell,stage,level,host,waterLevel,mouthX,mouthZ,centreX,centreZ,nx,nz,neck,lobes,state,
                minX,minY,minZ,maxX,maxY,maxZ);
        var spans=new ValidationSpans(body);
        return contained(body,spans)&&valid(body,spans,route)?body:null;
    }

    private Outlet outlet(Body body) {
        int floor=Integer.MAX_VALUE,dryAir=Integer.MAX_VALUE,waterMin=Integer.MAX_VALUE,waterMax=Integer.MIN_VALUE;
        for(int z=body.minZ;z<=body.maxZ;z++) for(int x=body.minX;x<=body.maxX;x++) {
            if(along(body,x,z)>=.20) continue;
            // The box includes the space around the neck. Only an actual opening
            // can contribute a floor or an exterior water level.
            int[] spans=span(body,x,z);if(spans.length==0) continue;
            var sample=model.column(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<spans[i+1];y++) if(outside(sample,y)&&outside(sample,y+1)) {
                floor=Math.min(floor,y);
                for(int yy=y;yy<=y+1;yy++) {
                    if(exteriorCode(sample,yy)==WATER) {
                        int head=(int)Math.floor(sample.water());waterMin=Math.min(waterMin,head);waterMax=Math.max(waterMax,head);
                    } else dryAir=Math.min(dryAir,yy);
                }
            }
        }
        if(floor==Integer.MAX_VALUE||waterMin!=Integer.MAX_VALUE&&waterMin!=waterMax) return null;
        return new Outlet(floor,dryAir,waterMin,waterMin!=Integer.MAX_VALUE);
    }

    private boolean spaced(Body body,List<Body> placed) {
        for(var old:placed) {
            // Final code must never depend on which accepted body happens to be first in the chunk index.
            if(touches(body,old)) return false;
            if(Math.abs(old.historicLevel-body.historicLevel)<28&&Math.hypot(old.centreX-body.centreX,old.centreZ-body.centreZ)<SPACING) return false;
        }
        return true;
    }

    private boolean touches(Body a,Body b) {
        int minX=Math.max(a.minX,b.minX-1),maxX=Math.min(a.maxX,b.maxX+1);
        int minZ=Math.max(a.minZ,b.minZ-1),maxZ=Math.min(a.maxZ,b.maxZ+1);
        if(minX>maxX||minZ>maxZ||a.minY>b.maxY+1||b.minY>a.maxY+1) return false;
        for(int z=minZ;z<=maxZ;z++) for(int x=minX;x<=maxX;x++) {
            int[] as=span(a,x,z);if(as.length==0) continue;
            if(spanTouch(as,span(b,x,z),1)||spanTouch(as,span(b,x-1,z),0)||spanTouch(as,span(b,x+1,z),0)
                    ||spanTouch(as,span(b,x,z-1),0)||spanTouch(as,span(b,x,z+1),0)) return true;
        }
        return false;
    }

    private static boolean spanTouch(int[] a,int[] b,int verticalPad) {
        for(int i=0;i<a.length;i+=2) for(int j=0;j<b.length;j+=2)
            if(a[i]<=b[j+1]+verticalPad&&b[j]<=a[i+1]+verticalPad) return true;
        return false;
    }

    public List<Body> bodies() {
        var all=bodies;
        if(all==null) {
            var ordered=new ArrayList<Body>();
            for(var district:new HashSet<>(regions.values()))ordered.addAll(district.layout().bodies);
            ordered.sort(Comparator.comparingInt(Body::sourceCell).thenComparingInt(Body::stage));
            bodies=all=List.copyOf(ordered);
        }
        return all;
    }
    public List<Body> nearChunk(int minX,int minZ) {
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0) throw new IllegalArgumentException("not a chunk minimum");
        var found=layout(minX,minZ).chunks.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return found==null?List.of():List.copyOf(found);
    }
    public boolean touches(int minX,int minZ) {return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z) {return code(x,y,z)!=KEEP;}
    public boolean accessRoute(int x,int y,int z) {return layout(x,z).routes.contains(voxel(x,y,z));}
    public boolean owns(int x,int y,int z) {
        if(claims(x,y,z)) return true;
        // The seaward neighbour of a mouth is the registered physical connection, not missing shell. Preserve its
        // exact terrain air or surface water instead of closing the only entrance during repair.
        if(outside(model.column(x,z),y)) return false;
        for(var d:SIDES) if(claims(x+d[0],y+d[1],z+d[2])) return true;
        return false;
    }
    public byte code(int x,int y,int z) {
        if(!in(y,cachedSpans(x,z))) return KEEP;
        for(var body:at(x,z)) if(in(y,span(body,x,z))) return finalCode(body,x,y,z);
        return KEEP;
    }
    public int[] hollowSpans(int x,int z) {int[] held=cachedSpans(x,z);return held.length==0?CaveRegistry.EMPTY:held.clone();}
    /** One accepted body's inclusive spans, for package-level geometry regressions. */
    int[] bodySpans(Body body,int x,int z) {int[] spans=span(body,x,z);return spans.length==0?CaveRegistry.EMPTY:spans.clone();}
    /** Every hollow and its one-block shell in this chunk, including sources across a chunk border. */
    public void forEachShielded(int minX,int minZ,Shield output) {
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=cachedSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<=spans[i+1];y++) {
                shield(minX,minZ,x,y,z,output);
                for(var d:SIDES) shield(minX,minZ,x+d[0],y+d[1],z+d[2],output);
            }
        }
    }
    public interface Shield {void set(int x,int y,int z);}
    private int[] cachedSpans(int x,int z) {
        long k=key(x,z);int slot=(int)(Noise.mix(k)&(columns.length-1));Held held=columns[slot];
        if(held!=null&&held.key==k) return held.spans;
        int[] out=CaveRegistry.EMPTY;for(var body:at(x,z)) {int[] next=span(body,x,z);if(next.length>0) out=out.length==0?next:merge(out,next);}
        columns[slot]=new Held(k,out);return out;
    }

    private int[] span(Body body,int x,int z) {
        if(x<body.minX||x>body.maxX||z<body.minZ||z>body.maxZ) return CaveRegistry.EMPTY;
        double px=x+.5,pz=z+.5,lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        double ex=body.centreX-body.mouthX,ez=body.centreZ-body.mouthZ,l2=ex*ex+ez*ez;
        double q=Noise.clamp(((px-body.mouthX)*ex+(pz-body.mouthZ)*ez)/l2,0,1);
        double cx=body.mouthX+q*ex,cz=body.mouthZ+q*ez,d=Math.hypot(px-cx,pz-cz);
        double neck=body.neckHalf*(.75+.25*Math.sin(Math.PI*q));
        if(d<neck) {double shape=Math.sqrt(Math.max(0,1-d*d/(neck*neck)));lo=body.historicLevel-2.2*shape;hi=body.historicLevel+2.8*shape;}
        double tx=-body.inwardZ,tz=body.inwardX;
        for(var l:body.lobes) {
            double dx=px-l.x,dz=pz-l.z,u=(dx*body.inwardX+dz*body.inwardZ)/l.inward,v=(dx*tx+dz*tz)/l.tangent;
            double r=u*u+v*v;if(r>=1) continue;double shape=Math.sqrt(1-r);
            double rough=.88+.12*Noise.value(model.seed^body.id,px/5.7,0,pz/5.7);
            lo=Math.min(lo,body.historicLevel-l.vertical*shape*rough);hi=Math.max(hi,body.historicLevel+l.vertical*shape*rough);
        }
        if(!Double.isFinite(lo)||hi-lo<1) return CaveRegistry.EMPTY;
        var sample=model.column(x,z);boolean mouth=q<.18;int low=(int)Math.ceil(lo),high=(int)Math.floor(hi);
        if(!mouth) {
            if(Double.isFinite(sample.water())||Double.isFinite(sample.fallingWater())||sample.wetland()>=Wetlands.BIOME_BAR) return CaveRegistry.EMPTY;
            high=Math.min(high,sample.top(sea)-ROOF);
        }
        if(high-low+1<2) return CaveRegistry.EMPTY;
        var parts=new ArrayList<Integer>();int start=Integer.MIN_VALUE;int cell=model.grid.cellAt(px,pz);
        boolean carbonate=model.geology.province(cell)==Geology.Province.CARBONATE;
        for(int y=low;y<=high+1;y++) {
            boolean exterior=y<=high&&mouth&&outside(sample,y);
            boolean host=y<=high&&carbonate&&carbonate(model.lithology.unit(px,pz,y+.5));
            boolean open=exterior||host;
            if(open&&start==Integer.MIN_VALUE) start=y;
            else if(!open&&start!=Integer.MIN_VALUE) {if(y-start>=2) {parts.add(start);parts.add(y-1);}start=Integer.MIN_VALUE;}
        }
        return parts.stream().mapToInt(Integer::intValue).toArray();
    }

    // Containment visits the same neighbor column for every voxel on a wall.
    // Retain the exact spans only until this one candidate passes both checks.
    private final class ValidationSpans {
        private final Body body;
        private final int width;
        private final int[][] columns;

        ValidationSpans(Body body) {
            this.body=body;
            width=body.maxX-body.minX+1;
            columns=new int[width*(body.maxZ-body.minZ+1)][];
        }

        int[] at(int x,int z) {
            if(x<body.minX||x>body.maxX||z<body.minZ||z>body.maxZ) return CaveRegistry.EMPTY;
            int i=(z-body.minZ)*width+x-body.minX;
            int[] held=columns[i];
            if(held==null) columns[i]=held=span(body,x,z);
            return held;
        }
    }

    private boolean valid(Body body,ValidationSpans check,Set<Long> route) {
        int sx=body.maxX-body.minX+1,sy=body.maxY-body.minY+1,sz=body.maxZ-body.minZ+1,plane=sx*sz;
        boolean[] feet=new boolean[plane*sy];int[] parent=new int[feet.length];Arrays.fill(parent,-2);
        var queue=new ArrayDeque<Integer>();var target=new HashSet<Integer>();boolean entrance=false,roofed=false;
        for(int z=body.minZ;z<=body.maxZ;z++) for(int x=body.minX;x<=body.maxX;x++) {
            int[] spans=check.at(x,z);if(spans.length==0) continue;
            double q=along(body,x,z);var sample=model.column(x,z);
            boolean lobe=inLobe(body,x+.5,z+.5);
            for(int i=0;i<spans.length;i+=2) {
                if(lobe&&spans[i+1]<=sample.top(sea)-ROOF) roofed=true;
                for(int y=spans[i];y<spans[i+1];y++) {
                    if(finalCode(body,x,y,z)==KEEP||finalCode(body,x,y+1,z)==KEEP) continue;
                    int v=(y-body.minY)*plane+(z-body.minZ)*sx+x-body.minX;feet[v]=true;
                    if(q<.20&&outside(sample,y)&&outside(sample,y+1)) {entrance=true;queue.add(v);parent[v]=-1;}
                    if(lobe) target.add(v);
                }
            }
        }
        if(!entrance||!roofed||queue.isEmpty()||target.isEmpty()) return false;
        boolean[] seen=new boolean[feet.length];for(int v:queue) seen[v]=true;
        while(!queue.isEmpty()) {
            int v=queue.removeFirst();
            if(target.contains(v)) {
                for(int at=v;at>=0;at=parent[at]) {
                    int yi=at/plane,c=at%plane,zi=c/sx,xi=c%sx;
                    int x=body.minX+xi,y=body.minY+yi,z=body.minZ+zi;route.add(voxel(x,y,z));route.add(voxel(x,y+1,z));
                }
                return true;
            }
            int yi=v/plane,c=v%plane,zi=c/sx,xi=c%sx;
            if(xi>0) enqueue(v,v-1,feet,seen,parent,queue);if(xi+1<sx) enqueue(v,v+1,feet,seen,parent,queue);
            if(zi>0) enqueue(v,v-sx,feet,seen,parent,queue);if(zi+1<sz) enqueue(v,v+sx,feet,seen,parent,queue);
            if(yi>0) enqueue(v,v-plane,feet,seen,parent,queue);if(yi+1<sy) enqueue(v,v+plane,feet,seen,parent,queue);
        }
        return false;
    }

    /** No source-water side/down face may meet final air, including water approaching through the preserved mouth. */
    private boolean contained(Body body,ValidationSpans check) {
        for(int z=body.minZ;z<=body.maxZ;z++) for(int x=body.minX;x<=body.maxX;x++) {
            int[] spans=check.at(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=spans[i];y<=spans[i+1];y++) {
                byte source=finalCode(body,x,y,z);
                for(int[] d:SIDES) {
                    // WATER flows sideways/down. For AIR, inspect sideways/up because a source there flows into it.
                    if(source==WATER?d[1]>0:d[1]<0) continue;int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                    if(in(ny,check.at(nx,nz))) {if(finalCode(body,nx,ny,nz)!=source) return false;continue;}
                    var sample=model.column(nx,nz);
                    if(outside(sample,ny)&&exteriorCode(sample,ny)!=source) return false;
                    // A buried non-hollow neighbour is the deterministic shell emitted by the block adapter.
                }
            }
        }
        return true;
    }

    /** The exact first non-solid voxel of the generated surface envelope. */
    private boolean outside(PlanetModel.Sample sample,int y) {return y>sample.top(sea);}
    private byte finalCode(Body body,int x,int y,int z) {
        var sample=model.column(x,z);
        if(outside(sample,y)) return exteriorCode(sample,y);
        return y<=body.waterLevel?WATER:AIR;
    }
    private static byte exteriorCode(PlanetModel.Sample sample,int y) {
        return Double.isFinite(sample.water())&&y<=Math.floor(sample.water())?WATER:AIR;
    }
    static boolean carbonate(Lithology.Unit unit) {
        return unit==Lithology.Unit.LIMESTONE||unit==Lithology.Unit.KARST||unit==Lithology.Unit.DOLOMITE;
    }
    private static boolean inLobe(Body body,double x,double z) {
        double tx=-body.inwardZ,tz=body.inwardX;
        for(var l:body.lobes) {double dx=x-l.x,dz=z-l.z,u=(dx*body.inwardX+dz*body.inwardZ)/l.inward,v=(dx*tx+dz*tz)/l.tangent;if(u*u+v*v<.45) return true;}
        return false;
    }
    private List<Body> at(int x,int z) {var found=layout(x,z).chunks.get(key(Math.floorDiv(x,16),Math.floorDiv(z,16)));return found==null?List.of():found;}
    private static double along(Body b,int x,int z) {
        double ex=b.centreX-b.mouthX,ez=b.centreZ-b.mouthZ;
        return Noise.clamp(((x+.5-b.mouthX)*ex+(z+.5-b.mouthZ)*ez)/(ex*ex+ez*ez),0,1);
    }
    private static void enqueue(int from,int to,boolean[] feet,boolean[] seen,int[] parent,ArrayDeque<Integer> queue) {
        if(feet[to]&&!seen[to]) {seen[to]=true;parent[to]=from;queue.addLast(to);}
    }
    private static void shield(int minX,int minZ,int x,int y,int z,Shield output) {
        if(x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16) output.set(x,y,z);
    }
    private static int[] merge(int[] a,int[] b) {
        var pairs=new ArrayList<int[]>();for(int i=0;i<a.length;i+=2) pairs.add(new int[]{a[i],a[i+1]});for(int i=0;i<b.length;i+=2) pairs.add(new int[]{b[i],b[i+1]});
        pairs.sort(Comparator.comparingInt(p->p[0]));int[] out=new int[pairs.size()*2];int n=0,lo=pairs.get(0)[0],hi=pairs.get(0)[1];
        for(int i=1;i<pairs.size();i++) {int[] p=pairs.get(i);if(p[0]<=hi+1) hi=Math.max(hi,p[1]);else {out[n++]=lo;out[n++]=hi;lo=p[0];hi=p[1];}}
        out[n++]=lo;out[n++]=hi;return Arrays.copyOf(out,n);
    }
    private static boolean in(int y,int[] spans) {for(int i=0;i<spans.length;i+=2) if(y>=spans[i]&&y<=spans[i+1]) return true;return false;}
    private static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z) {return ((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
}
