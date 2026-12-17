package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Sediment bars deposited where an existing cave river enters an accepted broad lake chamber.
 * The source budget is the owning resurgence catchment's routed/mobile sediment. Its values are model proxies,
 * so they cap relative feature volume rather than pretending to be kilograms or cubic metres. Every accepted bar
 * is supported from the lake floor to a dry top at the lake head and leaves two cardinally connected water routes.
 */
public final class RiverCaveDeltas {
    public enum Block {KEEP,SEDIMENT}
    public record Span(int bottom,int top) {}
    public record Delta(long id,long lakeId,long courseId,double discharge,int head,Sediment material,double supplyIndex,
                        int volumeLimit,int depositedVolume,int upstreamX,int upstreamZ,int forkX,int forkZ,
                        int leftTipX,int leftTipZ,int rightTipX,int rightTipZ,double length,double halfWidth,
                        Map<Long,Span> bars,Set<Long> channels,Set<Long> chunks) {
        public int dryColumns(){return bars.size();}
    }
    public record Stats(long candidates,long accepted,long noSupply,long noRoutes,long noBar) {}
    @FunctionalInterface public interface Deposit {void at(int x,int y,int z,Sediment material);}

    private record Candidate(int x,int z,int bottom,int depth,double q,double lateral) {}
    private record Routes(int startX,int startZ,int forkX,int forkZ,int leftX,int leftZ,int rightX,int rightZ,
                          Set<Long> water) {}

    private static final double MIN_SUPPLY=.28,INFLOW_MARGIN=.70;
    private static final int MIN_VOLUME=96,MIN_DRY_COLUMNS=24;
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}};
    private final PlanetModel model;
    private final RiverCaveFeatures features;
    private final Map<Long,Optional<Delta>> cache=new ConcurrentHashMap<>();
    private final Map<Long,List<Delta>> byChunk=new ConcurrentHashMap<>();
    private final LongAdder candidates=new LongAdder(),accepted=new LongAdder(),noSupply=new LongAdder(),
            noRoutes=new LongAdder(),noBar=new LongAdder();

    private RiverCaveDeltas(PlanetModel model){this.model=model;features=RiverCaveFeatures.of(model);}
    public static RiverCaveDeltas of(PlanetModel model) {
        var held=model.derived(RiverCaveDeltas.class);
        return held!=null?held:model.derive(RiverCaveDeltas.class,new RiverCaveDeltas(model));
    }

    /** Accepted deltas touching this chunk. Uses the feature system's bounded lazy owner index. */
    public List<Delta> deltasNear(int minX,int minZ) {
        int chunkX=Math.floorDiv(minX,16),chunkZ=Math.floorDiv(minZ,16);long chunk=columnKey(chunkX,chunkZ);
        var held=byChunk.get(chunk);if(held!=null)return held;
        var made=deltasInChunk(chunkX*16,chunkZ*16);if(made.isEmpty())return made;
        var raced=byChunk.putIfAbsent(chunk,made);return raced==null?made:raced;
    }
    private List<Delta> deltasInChunk(int minX,int minZ) {
        var out=new ArrayList<Delta>();
        for(var body:features.bodiesNear(minX,minZ)) {
            if(body.type()!=RiverCaveFeatures.Type.LAKE_CHAMBER)continue;
            delta(body).ifPresent(out::add);
        }
        out.sort(Comparator.comparingLong(Delta::id));return List.copyOf(out);
    }
    public Delta deltaAt(int x,int z) {
        int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
        for(var delta:deltasNear(minX,minZ))if(delta.bars.containsKey(columnKey(x,z))||delta.channels.contains(columnKey(x,z)))return delta;
        return null;
    }
    public Block code(int x,int y,int z) {
        var delta=deltaAt(x,z);if(delta==null)return Block.KEEP;
        var span=delta.bars.get(columnKey(x,z));return span!=null&&y>=span.bottom&&y<=span.top?Block.SEDIMENT:Block.KEEP;
    }
    public Sediment materialAt(int x,int y,int z) {var delta=deltaAt(x,z);return delta!=null&&code(x,y,z)==Block.SEDIMENT?delta.material:null;}
    public boolean channel(int x,int z){var delta=deltaAt(x,z);return delta!=null&&delta.channels.contains(columnKey(x,z));}
    /** Existing cavern hollow with this overlay's supported deposit removed as exact disjoint inclusive runs. */
    public int[] hollowSpans(int x,int z) {
        int[] source=features.hollowSpans(x,z);var delta=deltaAt(x,z);if(delta==null)return source;
        var deposit=delta.bars.get(columnKey(x,z));if(deposit==null)return source;
        var out=new ArrayList<Integer>();
        for(int i=0;i<source.length;i+=2) {
            int low=source[i],high=source[i+1];
            if(deposit.top<low||deposit.bottom>high){out.add(low);out.add(high);continue;}
            if(low<deposit.bottom){out.add(low);out.add(deposit.bottom-1);}
            if(high>deposit.top){out.add(deposit.top+1);out.add(high);}
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    public void forEachDeposit(int minX,int minZ,Deposit deposit) {
        for(var delta:deltasNear(minX,minZ))for(var entry:delta.bars.entrySet()) {
            int x=(int)(entry.getKey()>>32),z=(int)(long)entry.getKey();
            if(x<minX||x>=minX+16||z<minZ||z>=minZ+16)continue;
            for(int y=entry.getValue().bottom;y<=entry.getValue().top;y++)deposit.at(x,y,z,delta.material);
        }
    }
    public Stats stats(){return new Stats(candidates.sum(),accepted.sum(),noSupply.sum(),noRoutes.sum(),noBar.sum());}

    private Optional<Delta> delta(RiverCaveFeatures.Body body) {
        return cache.computeIfAbsent(body.id(),id->Optional.ofNullable(build(body)));
    }
    private Delta build(RiverCaveFeatures.Body body) {
        candidates.increment();var supply=body.sedimentSupply();
        double index=Math.log1p(Math.max(0,supply.routed()))*Noise.clamp(supply.relativeLoad(),0,1)
                +Math.log1p(Math.max(0,supply.carried()));
        double lakeVolume=Math.PI*body.along()*body.across()*Math.max(2,body.head()-body.floor());
        int volumeLimit=(int)Math.floor(lakeVolume*Noise.clamp(index/24,0,.22));
        if(index<MIN_SUPPLY||volumeLimit<MIN_VOLUME){noSupply.increment();return null;}

        // The body's upstream witness is only two six-block river samples from its centre. It proves lineage,
        // but it is still well inside a 24-58 block chamber. Put the depositional apex at the actual retained
        // same-course water where it enters the upstream chamber margin instead of treating that witness as a mouth.
        int[] start=inflow(body);if(start==null){noRoutes.increment();return null;}
        double ax=body.x()-start[0],az=body.z()-start[1],al=Math.hypot(ax,az);
        if(al<1){ax=-body.tx();az=-body.tz();al=1;}ax/=al;az/=al;
        double length=Math.min(body.along()*.72,12+index*3),half=Math.min(body.across()*.72,3+index*1.2);
        Routes routes=null;
        for(double scale:new double[]{1,.86,.72})if((routes=routes(body,start,ax,az,length*scale,half*scale))!=null){length*=scale;half*=scale;break;}
        if(routes==null){noRoutes.increment();return null;}

        var possible=new ArrayList<Candidate>();double nx=-az,nz=ax;
        for(int z=body.minZ();z<=body.maxZ();z++)for(int x=body.minX();x<=body.maxX();x++) {
            if(routes.water.contains(columnKey(x,z)))continue;
            double dx=x-start[0],dz=z-start[1],q=dx*ax+dz*az,lateral=Math.abs(dx*nx+dz*nz);
            if(q<1||q>length)continue;double width=2.2+half*Math.sqrt(q/length);
            if(lateral>width||!waterColumn(body,x,z))continue;
            int bottom=waterBottom(body,x,z);if(bottom>body.head()||!solid(features.code(x,bottom-1,z))
                    ||courseJoin(x,z,bottom,body.head()))continue;
            possible.add(new Candidate(x,z,bottom,body.head()-bottom+1,q,lateral/width));
        }
        final double sortLength=length;
        possible.sort(Comparator.comparingDouble((Candidate c)->c.q/sortLength+c.lateral*.72)
                .thenComparingInt(Candidate::z).thenComparingInt(Candidate::x));
        // Grow outward only from the depositional apex beside the inflow. The two water routes may divide the
        // deposit into bars, but every component starts at that apex; a cheap shallow cell farther into the lake
        // can never become a detached island merely because a deeper nearer column exhausted the volume cap.
        var bars=new HashMap<Long,Span>();int volume=0;boolean progress=true;
        var remaining=new ArrayList<>(possible);
        while(progress&&!remaining.isEmpty()) {progress=false;
            for(var iterator=remaining.iterator();iterator.hasNext();) {var candidate=iterator.next();
                boolean apex=candidate.q<=3.5,attached=apex||adjacent(bars,candidate.x,candidate.z);
                if(!attached||volume+candidate.depth>volumeLimit)continue;
                bars.put(columnKey(candidate.x,candidate.z),new Span(candidate.bottom,body.head()));volume+=candidate.depth;
                iterator.remove();progress=true;
            }
        }
        if(bars.size()<MIN_DRY_COLUMNS||volume<MIN_VOLUME){noBar.increment();return null;}
        // Both distributaries remain feature WATER under AIR and neither may be buried by the selected proxy volume.
        for(long key:routes.water)if(bars.containsKey(key)){noRoutes.increment();return null;}
        long id=Noise.mix(body.id()^0xDE17_A5ED_1E57L);accepted.increment();
        return new Delta(id,body.id(),body.courseId(),body.discharge(),body.head(),supply.dominant(),index,volumeLimit,volume,
                routes.startX,routes.startZ,routes.forkX,routes.forkZ,routes.leftX,routes.leftZ,routes.rightX,routes.rightZ,
                length,half,Map.copyOf(bars),Set.copyOf(routes.water),body.chunks());
    }

    private Routes routes(RiverCaveFeatures.Body body,int[] start,double ax,double az,double length,double half) {
        double nx=-az,nz=ax;int forkX=(int)Math.round(start[0]+ax*length*.32),forkZ=(int)Math.round(start[1]+az*length*.32);
        int[] fork=nearestWater(body,forkX,forkZ,2);if(fork==null)return null;
        int leftX=(int)Math.round(start[0]+ax*(length+2)+nx*half*.48),leftZ=(int)Math.round(start[1]+az*(length+2)+nz*half*.48);
        int rightX=(int)Math.round(start[0]+ax*(length+2)-nx*half*.48),rightZ=(int)Math.round(start[1]+az*(length+2)-nz*half*.48);
        int[] left=nearestWaterBeyond(body,leftX,leftZ,3,start,ax,az,length+.5);
        int[] right=nearestWaterBeyond(body,rightX,rightZ,3,start,ax,az,length+.5);
        if(left==null||right==null||Math.abs(left[0]-right[0])+Math.abs(left[1]-right[1])<4)return null;
        var core=new HashSet<Long>();raster(start[0],start[1],fork[0],fork[1],core);
        raster(fork[0],fork[1],left[0],left[1],core);raster(fork[0],fork[1],right[0],right[1],core);
        for(long key:core)if(!waterColumn(body,(int)(key>>32),(int)key))return null;
        var water=new HashSet<Long>(core);
        for(long key:core) {
            int x=(int)(key>>32),z=(int)key;
            for(var d:HORIZONTAL)if(waterColumn(body,x+d[0],z+d[1]))water.add(columnKey(x+d[0],z+d[1]));
        }
        return new Routes(start[0],start[1],fork[0],fork[1],left[0],left[1],right[0],right[1],water);
    }

    private int[] nearestWater(RiverCaveFeatures.Body body,int x,int z,int radius) {
        int[] best=null;int distance=Integer.MAX_VALUE;
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
            int d=Math.abs(dx)+Math.abs(dz);if(d>=distance||!waterColumn(body,x+dx,z+dz))continue;
            best=new int[]{x+dx,z+dz};distance=d;
        }
        return best;
    }
    private int[] inflow(RiverCaveFeatures.Body body) {
        int[] best=null;double bestAlong=Double.NEGATIVE_INFINITY,bestLateral=Double.POSITIVE_INFINITY;
        for(int z=body.minZ();z<=body.maxZ();z++)for(int x=body.minX();x<=body.maxX();x++) {
            if(!features.courseJoin(x,body.head(),z)||!waterColumn(body,x,z))continue;
            double dx=x+.5-body.x(),dz=z+.5-body.z(),along=dx*body.tx()+dz*body.tz();
            if(along<0)continue;double lateral=Math.abs(-dx*body.tz()+dz*body.tx());
            if(along>bestAlong+1e-9||Math.abs(along-bestAlong)<=1e-9&&(lateral<bestLateral-1e-9
                    ||Math.abs(lateral-bestLateral)<=1e-9&&(best==null||z<best[1]||z==best[1]&&x<best[0]))) {
                best=new int[]{x,z};bestAlong=along;bestLateral=lateral;
            }
        }
        // A flat same-course witness near the chamber centre is still a connection, but it is not an entrance
        // where confined flow can lose competence and deposit a delta. Require the outer upstream thirty percent.
        return bestAlong>=body.along()*INFLOW_MARGIN?best:null;
    }
    private int[] nearestWaterBeyond(RiverCaveFeatures.Body body,int x,int z,int radius,int[] start,
                                     double ax,double az,double minimumAlong) {
        int[] best=null;int distance=Integer.MAX_VALUE;
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
            int px=x+dx,pz=z+dz,d=Math.abs(dx)+Math.abs(dz);
            double along=(px-start[0])*ax+(pz-start[1])*az;
            if(along<minimumAlong||d>=distance||!waterColumn(body,px,pz))continue;
            best=new int[]{px,pz};distance=d;
        }
        return best;
    }
    private boolean waterColumn(RiverCaveFeatures.Body body,int x,int z) {
        if(features.code(x,body.head(),z)!=RiverCaveFeatures.Block.WATER
                ||features.code(x,body.head()+1,z)!=RiverCaveFeatures.Block.AIR
                ||features.code(x,body.head()+2,z)!=RiverCaveFeatures.Block.AIR)return false;
        var owner=features.bodyAt(x,body.head(),z);return owner!=null&&owner.id()==body.id();
    }
    private int waterBottom(RiverCaveFeatures.Body body,int x,int z) {
        int bottom=body.head();
        while(bottom>body.floor()) {
            int y=bottom-1;var owner=features.bodyAt(x,y,z);
            if(owner==null||owner.id()!=body.id()||features.code(x,y,z)!=RiverCaveFeatures.Block.WATER)break;
            bottom=y;
        }
        return bottom;
    }
    private boolean courseJoin(int x,int z,int bottom,int top) {
        for(int y=bottom;y<=top;y++)if(features.courseJoin(x,y,z))return true;return false;
    }
    private static boolean solid(RiverCaveFeatures.Block block) {
        return block==RiverCaveFeatures.Block.BANK||block==RiverCaveFeatures.Block.FLOOR
                ||block==RiverCaveFeatures.Block.SHELL;
    }
    private static boolean adjacent(Map<Long,Span> bars,int x,int z) {
        for(var d:HORIZONTAL)if(bars.containsKey(columnKey(x+d[0],z+d[1])))return true;return false;
    }
    /** Cardinal supercover: consecutive cells always share a face even when the target line is diagonal. */
    private static void raster(int x0,int z0,int x1,int z1,Set<Long> out) {
        int x=x0,z=z0,dx=Math.abs(x1-x0),dz=Math.abs(z1-z0),sx=Integer.compare(x1,x0),sz=Integer.compare(z1,z0),ix=0,iz=0;
        out.add(columnKey(x,z));
        while(ix<dx||iz<dz) {
            if(ix<dx&&(iz>=dz||(1+2*ix)*(long)dz<=(1+2*iz)*(long)dx)){x+=sx;ix++;}
            else {z+=sz;iz++;}
            out.add(columnKey(x,z));
        }
    }
    private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
}
