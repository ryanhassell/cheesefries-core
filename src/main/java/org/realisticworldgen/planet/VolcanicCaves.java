package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** B2 inflation lenses and B4 shallow roof collapses tied to real B1 lava-tube flows. */
public final class VolcanicCaves {
    public enum Type {INFLATION,COLLAPSE_PIT}
    public enum Block {KEEP,SHELL,LINING,FLOOR,RUBBLE,AIR}
    private static final Block[] BLOCKS=Block.values();
    public record Body(long id,long parentId,Type type,int network,int volcano,int tube,double flowS,double crust,double sourceGround,
                       int accessX,int accessY,int accessZ,
                       double x,double z,double tx,double tz,double along,double across,int floor,int height,
                       int minX,int maxX,int minZ,int maxZ,int minY,int maxY,double length,Set<Long> chunks,
                       Set<Long> hostColumns,Set<Long> route,int removedRoof,int rubbleBlocks) {}
    @FunctionalInterface public interface Shield {void at(int x,int y,int z);}

    private final PlanetModel model;
    private final LavaTubes tubes;
    private final List<Body> bodies;
    private final Map<Long,List<Body>> byChunk;
    private record Cache(Type type,long spatial) {}
    private final Map<Cache,int[]> spans=new ConcurrentHashMap<>();
    private final Map<Cache,Codes> codeChunks=new ConcurrentHashMap<>();
    public static final class Codes {
        public final int minX,minZ,minY,maxY;private final byte[] values;
        private Codes(int minX,int minZ,int minY,int maxY,byte[] values){this.minX=minX;this.minZ=minZ;this.minY=minY;this.maxY=maxY;this.values=values;}
        public boolean empty(){return values==null;}
        public Block at(int x,int y,int z){if(values==null||x<minX||x>=minX+16||z<minZ||z>=minZ+16||y<minY||y>maxY)return Block.KEEP;
            return BLOCKS[values[((y-minY)*16+(z-minZ))*16+x-minX]];}
    }

    public static VolcanicCaves of(PlanetModel model) {
        var held=model.derived(VolcanicCaves.class);
        return held!=null?held:model.derive(VolcanicCaves.class,new VolcanicCaves(model));
    }
    /** Cheap conservative chunk gate which never traces a tube or constructs B2/B4 bodies. A B2 centre can stand at
     * most {@code MAX_HALF+5.5} from its source tube and its lens adds at most 16+2 blocks; B4 can add at most
     * 5.2+2 beyond its parent. Their combined 37.7-block reach is smaller than the untraced network bound's margin
     * beyond {@code MAX_TRUNK+CRATER} ({@code MAX_HALF*4+SHELL+16}), so a chunk outside every raw network bound cannot
     * contain inflation or collapse authority. A positive result remains only a possibility and must call {@link #touches}. */
    public static boolean mayTouch(PlanetModel model,int minX,int minZ) {
        int maxX=minX+15,maxZ=minZ+15;
        for(var network:model.lavaTubes().networks())
            if(network.boundMaxX>=minX&&network.boundMinX<=maxX&&network.boundMaxZ>=minZ&&network.boundMinZ<=maxZ)return true;
        return false;
    }
    private VolcanicCaves(PlanetModel model) {
        this.model=model;tubes=model.lavaTubes();var made=new ArrayList<Body>();
        for(var network:tubes.networks()) {
            Body best=null;int attempts=0;
            for(var tube:network.tubes()) {
                if(tube.kind!=LavaTubes.Kind.TRUNK||tube.vertices()<8) continue;
                // At most nine exact final-volume attempts per network. Each attempt samples host columns and runs a
                // bounded voxel BFS, so walking every flow vertex here would front-load a planet-scale cave census.
                int step=Math.max(3,(tube.vertices()-8)/8);
                for(int i=4;i<tube.vertices()-4&&attempts<9;i+=step,attempts++) {
                    var body=body(network,tube,i);if(body==null) continue;
                    if(best==null||body.along>best.along) best=body;
                }
                if(attempts>=9)break;
            }
            if(best!=null) made.add(best);
        }
        var inflation=List.copyOf(made);
        for(var parent:inflation) {var pit=collapse(parent);if(pit!=null) made.add(pit);}
        bodies=List.copyOf(made);var index=new HashMap<Long,List<Body>>();
        for(var body:bodies) for(long chunk:body.chunks) index.computeIfAbsent(chunk,k->new ArrayList<>()).add(body);
        for(var entry:index.entrySet()) entry.setValue(List.copyOf(entry.getValue()));byChunk=Map.copyOf(index);
    }

    private Body body(LavaTubes.Network network,LavaTubes.Tube tube,int i) {
        double slope=Math.abs(tube.floor(i+1)-tube.floor(i-1))/Math.max(1,tube.s(i+1)-tube.s(i-1));
        if(slope>.08||tube.roof(i)<4||tube.height(i)<3) return null;
        double[] tan=tube.tangent(tube.s(i));double side=(Noise.mix(network.id*31L+i^model.seed)&1)==0?-1:1;
        double offset=tube.half(i)+5.5,x=tube.x(i)-tan[1]*side*offset,z=tube.z(i)+tan[0]*side*offset;
        var sample=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(Double.isFinite(sample.water())||sample.channelDistance()<3) return null;
        var place=model.volcanoes.place(x,z);
        if(place==null||place.edifice().id()!=network.volcano) return null;
        var ground=model.volcanoes.ground(x,z);
        if(ground==null||ground.top()!=Volcanoes.Cover.PAHOEHOE&&ground.under()!=Volcanoes.Cover.PAHOEHOE) return null;
        int floor=(int)Math.floor(tube.floor(i));
        if(floor<=WaterTable.of(model).headAt(x,z)+1) return null;
        int ax=(int)Math.floor(tube.x(i)),az=(int)Math.floor(tube.z(i));
        if(tubes.code(ax,floor+1,az)!=LavaTubes.Block.AIR||tubes.code(ax,floor+2,az)!=LavaTubes.Block.AIR) return null;
        if(tubes.cavity((int)Math.floor(x),floor+1,(int)Math.floor(z))) return null;
        long seed=Noise.mix(model.seed^network.id*0x9E3779B97F4A7C15L^i*0xD6E8FEB86659FD93L);
        double along=10+6*Noise.unit(seed),across=5+3*Noise.unit(seed^1);int height=3+(Noise.unit(seed^2)>.55?1:0);
        double nx=-tan[1],nz=tan[0];
        if(!host(network.volcano,x+tan[0]*along*.75,z+tan[1]*along*.75)||!host(network.volcano,x-tan[0]*along*.75,z-tan[1]*along*.75)
                ||!host(network.volcano,x+nx*across*.75,z+nz*across*.75)||!host(network.volcano,x-nx*across*.75,z-nz*across*.75)) return null;
        int pad=2,minX=(int)Math.floor(Math.min(x-along,ax+.5))-pad,maxX=(int)Math.ceil(Math.max(x+along,ax+.5))+pad;
        int minZ=(int)Math.floor(Math.min(z-along,az+.5))-pad,maxZ=(int)Math.ceil(Math.max(z+along,az+.5))+pad;
        int minY=floor-1,maxY=floor+height+2;
        var chunks=new HashSet<Long>();
        for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)
            for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++) chunks.add(key(cx,cz));
        var body=new Body(seed,-1,Type.INFLATION,network.id,network.volcano,tube.index,tube.s(i),tube.roof(i),tube.ground(i),
                ax,floor+1,az,x,z,tan[0],tan[1],along,across,
                floor,height,minX,maxX,minZ,maxZ,minY,maxY,2*along,Set.copyOf(chunks),Set.of(),Set.of(),0,0);
        var hostColumns=new HashSet<Long>();
        for(int bx=minX;bx<=maxX;bx++) for(int bz=minZ;bz<=maxZ;bz++) if(shape(body,bx,floor+1,bz)&&physical(body,bx,bz))
            hostColumns.add(columnKey(bx,bz));
        body=copy(body,Set.copyOf(hostColumns),Set.of());var route=route(body);
        return route.isEmpty()?null:copy(body,body.hostColumns,route);
    }
    private static Body copy(Body b,Set<Long> hostColumns,Set<Long> route) {
        return new Body(b.id,b.parentId,b.type,b.network,b.volcano,b.tube,b.flowS,b.crust,b.sourceGround,b.accessX,b.accessY,b.accessZ,
                b.x,b.z,b.tx,b.tz,b.along,b.across,b.floor,b.height,b.minX,b.maxX,b.minZ,b.maxZ,b.minY,b.maxY,b.length,
                b.chunks,hostColumns,route,b.removedRoof,b.rubbleBlocks);
    }

    /** A distinct B4 opening only where a broad accepted B2 lens has a physically thin roof. B1 already owns its
     * skylights and collapse ends, so proximity to any of those rejects this candidate rather than double-carving it. */
    private Body collapse(Body parent) {
        int bestX=0,bestZ=0,bestTop=0,bestRoof=Integer.MAX_VALUE,broad=0;
        for(long packed:parent.hostColumns) {
            int x=(int)(packed>>32),z=(int)packed,hi=Integer.MIN_VALUE;
            for(int y=parent.floor+1;y<=parent.floor+parent.height;y++) if(hollow(parent,x,y,z)) hi=y;
            if(hi==Integer.MIN_VALUE) continue;
            int ground=model.column(x,z).top(model.config.seaLevel()),roof=ground-hi;
            double dx=x+.5-parent.x,dz=z+.5-parent.z;
            if(Math.hypot(dx,dz)<parent.across*.30||roof<2||roof>7) continue;
            int support=0;
            for(int oz=-4;oz<=4;oz++) for(int ox=-4;ox<=4;ox++)
                if(ox*ox+oz*oz<=16&&hollow(parent,x+ox,parent.floor+1,z+oz)) support++;
            if(support<28) continue;
            var network=network(parent.network);boolean duplicate=false;
            for(var sky:network.skylights()) if(sky.reach(x,z,1.45,1.45)<1.15) {duplicate=true;break;}
            if(duplicate) continue;
            if(roof<bestRoof||roof==bestRoof&&(x<bestX||x==bestX&&z<bestZ)) {bestRoof=roof;bestX=x;bestZ=z;bestTop=hi;broad=support;}
        }
        if(bestRoof==Integer.MAX_VALUE) return null;
        var sample=model.column(bestX,bestZ);
        if(Double.isFinite(sample.water())||Double.isFinite(sample.fallingWater())||sample.wetland()>=Wetlands.BIOME_BAR) return null;
        int ground=sample.top(model.config.seaLevel());double radius=Noise.clamp(1.7+bestRoof*.34+Math.sqrt(broad)/9,2.5,5.2);
        long id=Noise.mix(parent.id^0xB4C011A95EEDL);double skew=.78+.18*Noise.unit(id);
        int pad=2,minX=(int)Math.floor(bestX+.5-radius)-pad,maxX=(int)Math.ceil(bestX+.5+radius)+pad;
        int minZ=(int)Math.floor(bestZ+.5-radius)-pad,maxZ=(int)Math.ceil(bestZ+.5+radius)+pad;
        int minY=parent.floor,maxSurface=ground;var chunks=new HashSet<Long>();var columns=new HashSet<Long>();
        for(int z=minZ;z<=maxZ;z++) for(int x=minX;x<=maxX;x++) {
            double dx=x+.5-(bestX+.5),dz=z+.5-(bestZ+.5);
            double a=(dx*parent.tx+dz*parent.tz)/radius,c=(-dx*parent.tz+dz*parent.tx)/(radius*skew);
            double rough=.93+.09*Noise.value(id,x/2.1,0,z/2.1);
            if(a*a+c*c>=rough) continue;
            var at=model.column(x,z);var place=model.volcanoes.place(x,z);
            if(Double.isFinite(at.water())||Double.isFinite(at.fallingWater())||at.wetland()>=Wetlands.BIOME_BAR
                    ||place==null||place.edifice().id()!=parent.volcano) return null;
            int lensTop=Integer.MIN_VALUE;for(int y=parent.floor+1;y<=parent.floor+parent.height;y++)if(hollow(parent,x,y,z))lensTop=y;
            if(lensTop==Integer.MIN_VALUE)continue;int localGround=at.top(model.config.seaLevel()),localRoof=localGround-lensTop;
            if(localRoof<2||localRoof>8)continue;
            for(var sky:network(parent.network).skylights())if(sky.reach(x,z,1.45,1.45)<1.15)return null;
            maxSurface=Math.max(maxSurface,localGround);
            columns.add(columnKey(x,z));
        }
        if(columns.size()<12)return null;
        int maxY=maxSurface+2;
        for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)
            for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)chunks.add(key(cx,cz));
        var pit=new Body(id,parent.id,Type.COLLAPSE_PIT,parent.network,parent.volcano,parent.tube,parent.flowS,bestRoof,ground,
                bestX,bestTop,bestZ,bestX+.5,bestZ+.5,parent.tx,parent.tz,radius,radius*skew,parent.floor,ground-parent.floor,
                minX,maxX,minZ,maxZ,minY,maxY,ground-bestTop,Set.copyOf(chunks),Set.copyOf(columns),Set.of(),0,0);
        int removed=0,rubble=0;
        for(int z=minZ;z<=maxZ;z++) for(int x=minX;x<=maxX;x++) for(int y=minY;y<=maxY;y++) {
            if(pitRubble(pit,x,y,z)) {if(parent.route.contains(voxel(x,y,z)))return null;rubble++;}
            else if(pitVoid(pit,parent,x,y,z)&&y<=model.column(x,z).top(model.config.seaLevel())&&!hollow(parent,x,y,z)) removed++;
        }
        if(removed<24||rubble==0||rubble>removed) return null;
        pit=new Body(pit.id,pit.parentId,pit.type,pit.network,pit.volcano,pit.tube,pit.flowS,pit.crust,pit.sourceGround,
                pit.accessX,pit.accessY,pit.accessZ,pit.x,pit.z,pit.tx,pit.tz,pit.along,pit.across,pit.floor,pit.height,
                pit.minX,pit.maxX,pit.minZ,pit.maxZ,pit.minY,pit.maxY,pit.length,pit.chunks,pit.hostColumns,pit.route,removed,rubble);
        var route=pitRoute(pit,parent);return route.isEmpty()?null:copy(pit,pit.hostColumns,route);
    }

    private Set<Long> pitRoute(Body pit,Body parent) {
        int sx=(int)Math.floor(pit.x),sz=(int)Math.floor(pit.z),sy=model.column(sx,sz).top(model.config.seaLevel());
        long start=voxel(sx,sy,sz);var queue=new java.util.ArrayDeque<Long>();var from=new HashMap<Long,Long>();
        queue.add(start);from.put(start,start);long goal=Long.MIN_VALUE;int[][] steps={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
        while(!queue.isEmpty()&&from.size()<12_000) {long at=queue.removeFirst();int x=vx(at),y=vy(at),z=vz(at);
            if(hollow(parent,x,y,z)) {goal=at;break;}
            for(var d:steps) {int nx=x+d[0],ny=y+d[1],nz=z+d[2];if(nx<pit.minX||nx>pit.maxX||nz<pit.minZ||nz>pit.maxZ||ny<pit.minY||ny>=pit.maxY)continue;
                if(!(pitVoid(pit,parent,nx,ny,nz)||hollow(parent,nx,ny,nz))||pitRubble(pit,nx,ny,nz)
                        ||!(pitVoid(pit,parent,nx,ny+1,nz)||hollow(parent,nx,ny+1,nz))||pitRubble(pit,nx,ny+1,nz))continue;
                long next=voxel(nx,ny,nz);if(from.putIfAbsent(next,at)==null)queue.addLast(next);}
        }
        if(goal==Long.MIN_VALUE)return Set.of();var route=new HashSet<Long>();
        for(long at=goal;;at=from.get(at)){route.add(at);route.add(voxel(vx(at),vy(at)+1,vz(at)));if(at==start)break;}return Set.copyOf(route);
    }
    private boolean host(int volcano,double x,double z) {
        var sample=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(Double.isFinite(sample.water())||sample.channelDistance()<3) return false;
        var ground=model.volcanoes.ground(x,z);var place=model.volcanoes.place(x,z);
        return ground!=null&&place!=null&&place.edifice().id()==volcano
                &&(ground.top()==Volcanoes.Cover.PAHOEHOE||ground.under()==Volcanoes.Cover.PAHOEHOE);
    }
    private LavaTubes.Network network(int id){for(var network:tubes.networks())if(network.id==id)return network;throw new IllegalStateException("missing B1 network "+id);}

    private boolean physical(Body body,int x,int z) {
        if(!host(body.volcano,x,z)) return false;var sample=model.column(x,z);double top=sample.top(model.config.seaLevel());
        return body.floor>WaterTable.of(model).headAt(x,z)+1&&top>=body.floor+body.height+3&&Math.abs(top-body.sourceGround)<=7;
    }
    /** Exact bounded cardinal route for a two-high player from the B1 anchor through the centre into the back of the lens. */
    private Set<Long> route(Body body) {
        int sx=body.accessX,sy=body.accessY,sz=body.accessZ;double vx=body.x-(sx+.5),vz=body.z-(sz+.5),vl=Math.max(1,Math.hypot(vx,vz));
        int tx=(int)Math.floor(body.x+vx/vl*body.across*.35),tz=(int)Math.floor(body.z+vz/vl*body.across*.35);
        long start=voxel(sx,sy,sz);var queue=new java.util.ArrayDeque<Long>();var parent=new HashMap<Long,Long>();
        queue.add(start);parent.put(start,start);int[][] steps={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
        long goal=Long.MIN_VALUE;
        while(!queue.isEmpty()&&parent.size()<20_000) {
            long at=queue.removeFirst();int x=vx(at),y=vy(at),z=vz(at);
            if(Math.abs(x-tx)<=1&&Math.abs(z-tz)<=1&&hollow(body,x,y,z)) {goal=at;break;}
            for(var d:steps) {int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<body.minX||nx>body.maxX||nz<body.minZ||nz>body.maxZ||ny<body.floor+1||ny>body.floor+body.height-1
                        ||!clear(body,nx,ny,nz)) continue;
                long next=voxel(nx,ny,nz);if(parent.putIfAbsent(next,at)==null) queue.addLast(next);
            }
        }
        if(goal==Long.MIN_VALUE)return Set.of();var route=new HashSet<Long>();
        for(long at=goal;;at=parent.get(at)) {route.add(at);route.add(voxel(vx(at),vy(at)+1,vz(at)));if(at==start)break;}
        return Set.copyOf(route);
    }
    private boolean clear(Body body,int x,int y,int z) {
        return open(body,x,y,z)&&open(body,x,y+1,z);
    }
    private boolean open(Body body,int x,int y,int z) {
        return hollow(body,x,y,z)||tubes.code(x,y,z)==LavaTubes.Block.AIR;
    }

    public List<Body> bodies() {return bodies;}
    public long seed(){return model.seed;}
    public List<Body> bodies(Type type) {return bodies.stream().filter(b->b.type==type).toList();}
    public boolean touches(int minX,int minZ) {return touches(Type.INFLATION,minX,minZ);}
    public boolean touches(Type type,int minX,int minZ) {for(var b:byChunk.getOrDefault(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)),List.of()))if(b.type==type)return true;return false;}
    public boolean claims(int x,int y,int z) {return claims(Type.INFLATION,x,y,z);}
    public boolean claims(Type type,int x,int y,int z) {for(var body:near(x,z)) if(body.type==type&&hollow(body,x,y,z)) return true;return false;}
    public boolean owns(int x,int y,int z) {return owns(Type.INFLATION,x,y,z);}
    public boolean owns(Type type,int x,int y,int z) {
        if(type==Type.COLLAPSE_PIT)for(var body:near(x,z))if(body.type==type&&pitRubble(body,x,y,z))return true;
        if(claims(type,x,y,z)||route(type,x,y,z)) return true;
        if(type==Type.COLLAPSE_PIT&&y>model.column(x,z).top(model.config.seaLevel()))return false;
        int[][] d={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(var q:d) if(claims(type,x+q[0],y+q[1],z+q[2])) return true;return false;
    }
    public Block code(int x,int y,int z) {return code(Type.INFLATION,x,y,z);}
    public Block code(Type type,int x,int y,int z) {
        return codes(type,Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16).at(x,y,z);
    }
    private Block rawCode(Type type,int x,int y,int z) {
        if(type==Type.COLLAPSE_PIT) for(var body:near(x,z)) if(body.type==type&&pitRubble(body,x,y,z))return Block.RUBBLE;
        if(claims(type,x,y,z)) return Block.AIR;
        if(!owns(type,x,y,z)) return Block.KEEP;
        if(tubes.code(x,y,z)==LavaTubes.Block.AIR) return Block.AIR;
        if(type==Type.COLLAPSE_PIT&&claims(Type.INFLATION,x,y,z))return Block.AIR;
        if(claims(type,x,y+1,z)) return Block.FLOOR;
        for(var q:new int[][]{{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}})
            if(claims(type,x+q[0],y+q[1],z+q[2])) return Block.LINING;
        return Block.SHELL;
    }
    public Codes codes(Type type,int minX,int minZ) {
        long chunk=key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16));if(!touches(type,minX,minZ))return new Codes(minX,minZ,0,-1,null);
        var k=new Cache(type,chunk);return codeChunks.computeIfAbsent(k,unused->{int[] bounds=yBounds(type,minX,minZ);if(bounds.length==0)return new Codes(minX,minZ,0,-1,null);
            int lo=bounds[0],hi=bounds[1];byte[] values=new byte[256*(hi-lo+1)];
            for(int y=lo;y<=hi;y++)for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)
                values[((y-lo)*16+z-minZ)*16+x-minX]=(byte)rawCode(type,x,y,z).ordinal();
            return new Codes(minX,minZ,lo,hi,values);});
    }
    public int[] hollowSpans(int x,int z) {return hollowSpans(Type.INFLATION,x,z);}
    public int[] hollowSpans(Type type,int x,int z) {return cachedSpans(type,x,z).clone();}
    private int[] cachedSpans(Type type,int x,int z) {
        long chunk=key(Math.floorDiv(x,16),Math.floorDiv(z,16));if(!byChunk.containsKey(chunk))return new int[0];
        var k=new Cache(type,columnKey(x,z));return spans.computeIfAbsent(k,unused->{
            var nearby=near(x,z);if(nearby.isEmpty()) return new int[0];
            int minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
            for(var body:nearby) {minY=Math.min(minY,body.minY);maxY=Math.max(maxY,body.maxY);}
            var out=new ArrayList<Integer>();boolean open=false;
            for(int y=minY;y<=maxY+1;y++) {boolean now=y<=maxY&&claims(type,x,y,z);
                if(now&&!open) {out.add(y);open=true;} else if(!now&&open) {out.add(y-1);open=false;}}
            return out.stream().mapToInt(Integer::intValue).toArray();
        });
    }
    public void forEachShielded(int minX,int minZ,Shield shield) {forEachShielded(Type.INFLATION,minX,minZ,shield);}
    public void forEachShielded(Type type,int minX,int minZ,Shield shield) {
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            var nearby=near(x,z);if(nearby.isEmpty()) continue;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            for(var body:nearby) {lo=Math.min(lo,body.minY);hi=Math.max(hi,body.maxY);}
            for(int y=lo;y<=hi;y++) if(owns(type,x,y,z)) shield.at(x,y,z);
        }
    }
    /** Inclusive vertical bounds for bodies reaching this chunk, or an empty array. */
    public int[] yBounds(Type type,int minX,int minZ) {
        var near=byChunk.get(key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));
        if(near==null)return new int[0];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var body:near)if(body.type==type){lo=Math.min(lo,body.minY);hi=Math.max(hi,body.maxY);}return lo==Integer.MAX_VALUE?new int[0]:new int[]{lo,hi};
    }
    /** Retained two-high access route; settle clears later obstructions only here, leaving supported decoration elsewhere. */
    public boolean route(Type type,int x,int y,int z) {
        long at=voxel(x,y,z);for(var body:near(x,z))if(body.type==type&&body.route.contains(at))return true;return false;
    }

    private boolean hollow(Body b,int x,int y,int z) {
        if(!b.hostColumns.contains(columnKey(x,z)))return false;
        if(b.type==Type.COLLAPSE_PIT){var parent=parent(b);return parent!=null&&pitVoid(b,parent,x,y,z)&&!pitRubble(b,x,y,z);}
        return shape(b,x,y,z);
    }
    private static boolean shape(Body b,int x,int y,int z) {
        if(x<b.minX||x>b.maxX||z<b.minZ||z>b.maxZ||y<=b.floor||y>b.floor+b.height) return false;
        double dx=x+.5-b.x,dz=z+.5-b.z,a=(dx*b.tx+dz*b.tz)/b.along,c=(-dx*b.tz+dz*b.tx)/b.across;
        c/=c<0?.86:1.12; // one inflated margin advanced farther before the sheet drained
        double lens=a*a+c*c+(y-(b.floor+1.0))/Math.max(2,b.height*1.2);
        if(lens<=1) return true;
        double vx=b.x-(b.accessX+.5),vz=b.z-(b.accessZ+.5),l2=vx*vx+vz*vz;
        double q=Noise.clamp(((x+.5-(b.accessX+.5))*vx+(z+.5-(b.accessZ+.5))*vz)/Math.max(1,l2),0,1);
        double nx=b.accessX+.5+q*vx,nz=b.accessZ+.5+q*vz;
        return Math.hypot(x+.5-nx,z+.5-nz)<=1.35&&y<=b.floor+2;
    }
    private List<Body> near(int x,int z) {return byChunk.getOrDefault(key(Math.floorDiv(x,16),Math.floorDiv(z,16)),List.of());}
    private Body parent(Body child){for(var b:bodies)if(b.id==child.parentId)return b;return null;}
    private boolean pitVoid(Body pit,Body parent,int x,int y,int z){
        if(!pit.hostColumns.contains(columnKey(x,z)))return false;int ground=model.column(x,z).top(model.config.seaLevel());
        int base=parent.floor+1;for(int py=parent.floor+parent.height;py>=parent.floor+1;py--)if(hollow(parent,x,py,z)){base=py;break;}
        return y>=base&&y<=ground+1;
    }
    private static boolean pitRubble(Body pit,int x,int y,int z){
        if(!pit.hostColumns.contains(columnKey(x,z))||y<=pit.floor)return false;
        double dx=x+.5-(pit.x-pit.tz*pit.across*.32),dz=z+.5-(pit.z+pit.tx*pit.across*.32);
        double r=Math.hypot(dx/(pit.along*.88),dz/(pit.across*.72));
        int high=pit.floor+(int)Math.floor(Math.max(0,(1-r)*Math.min(4,pit.crust*.55)));
        return r<1&&y<=high;
    }
    private static long key(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
    private static long columnKey(int x,int z) {return (long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z) {return((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
    private static int vx(long v){return(int)((v>>>38)&0x3ffffff)-33_554_432;}
    private static int vz(long v){return(int)((v>>>12)&0x3ffffff)-33_554_432;}
    private static int vy(long v){return(int)(v&0xfff)-2048;}
}
