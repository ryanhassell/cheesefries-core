package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Paired real mouths of one solver network with a bounded route through the final solver-air union.
 *  The network identity belongs to both endpoints. The final volume deliberately unions cave intersections, so the
 *  voxel route may use a real junction with another network; it never infers network identity from proximity. */
public final class CaveAirflow {
    public static final int MIN_RISE=5,MAX_SEPARATION=240,SEARCH_PAD=48,MAX_VISITED=240_000;
    /** Approximate stack pressure, hPa, per block of mouth rise and unit of the model's temperature contrast. */
    private static final double STACK_PRESSURE=.008;

    public record Body(long id,int system,SolverCarve.Mouth a,SolverCarve.Mouth b,double length,Set<Long> chunks) {}
    private record Candidate(SolverCarve.Mouth a,SolverCarve.Mouth b,double length,double score) {}

    private final PlanetModel model;
    private final SolverCarve carve;
    private final CaveSolver solver;
    private volatile List<Body> candidates=List.of();
    private volatile Map<Long,List<Body>> index=Map.of();
    private volatile Map<Integer,List<Body>> ranked=Map.of();
    private volatile boolean indexing,indexed;
    private final Map<Long,Body> accepted=new ConcurrentHashMap<>();
    private final Map<Integer,Long> acceptedSystems=new ConcurrentHashMap<>();
    private final Set<Long> rejected=ConcurrentHashMap.newKeySet();
    private final Set<Integer> queuedSystems=ConcurrentHashMap.newKeySet(),rejectedSystems=ConcurrentHashMap.newKeySet();
    /** One daemon validates at most eight nearby candidates waiting behind it. World generation never runs on a server tick. */
    private static final ThreadPoolExecutor VALIDATOR=new ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8),r->{var t=new Thread(r,"realistic-worldgen-cave-airflow");t.setDaemon(true);return t;},
            new ThreadPoolExecutor.AbortPolicy());
    private static final AtomicLong EPOCH=new AtomicLong();
    private static final class Job implements Runnable {
        private final Runnable work,cancel;
        private final AtomicBoolean started=new AtomicBoolean();
        Job(Runnable work,Runnable cancel) {this.work=work;this.cancel=cancel;}
        @Override public void run() {started.set(true);work.run();}
        void cancel() {if(started.compareAndSet(false,true)) cancel.run();}
    }

    public static CaveAirflow of(PlanetModel model) {
        var held=model.derived(CaveAirflow.class);
        return held!=null?held:model.derive(CaveAirflow.class,new CaveAirflow(model));
    }

    private CaveAirflow(PlanetModel model) {
        this.model=model;carve=SolverCarve.of(model);solver=CaveSolver.of(model);
    }

    /** Mouth discovery can still visit every solver segment, so it shares the bounded background executor with route
     * validation. Constructing the derived model stores three references; the first nearby packet query only offers
     * this job and returns no draught until the index is ready. */
    private void ensureIndex() {
        if(indexed||indexing) return;
        synchronized(this) {
            if(indexed||indexing) return;
            indexing=true;
            long epoch=EPOCH.get();
            Runnable release=()->{synchronized(this){indexing=false;notifyAll();}};
            try {VALIDATOR.execute(new Job(()->{try {buildIndex(epoch);} finally {release.run();}},release));}
            catch(RejectedExecutionException full) {indexing=false;}
        }
    }
    private void buildIndex(long epoch) {
        var bySystem=new HashMap<Integer,List<SolverCarve.Mouth>>();
        for(var mouth:carve.mouths()) bySystem.computeIfAbsent(mouth.system(),unused->new ArrayList<>()).add(mouth);
        var made=new ArrayList<Body>();
        for(var entry:bySystem.entrySet()) {
            var mouths=entry.getValue();mouths.sort(Comparator.comparingDouble(SolverCarve.Mouth::x)
                    .thenComparingDouble(SolverCarve.Mouth::z).thenComparingInt(SolverCarve.Mouth::top));
            var candidates=new ArrayList<Candidate>();
            for(int i=0;i<mouths.size();i++) for(int j=i+1;j<mouths.size();j++) {
                var a=mouths.get(i);var b=mouths.get(j);
                double plan=Math.hypot(b.x()-a.x(),b.z()-a.z());
                int rise=Math.abs(b.top()-a.top());
                if(plan<20||plan>MAX_SEPARATION||rise<MIN_RISE) continue;
                candidates.add(new Candidate(a,b,plan,rise+plan*.04));
            }
            candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
            for(int i=0;i<Math.min(3,candidates.size());i++) {
                var candidate=candidates.get(i);
                made.add(candidate(entry.getKey(),candidate.a(),candidate.b(),candidate.length()));
            }
        }
        var built=new HashMap<Long,List<Body>>();var immutable=List.copyOf(made);
        var systems=new HashMap<Integer,List<Body>>();
        for(var body:immutable) systems.computeIfAbsent(body.system,unused->new ArrayList<>()).add(body);
        for(var entry:systems.entrySet()) entry.setValue(List.copyOf(entry.getValue()));
        for(var body:immutable) for(long chunk:body.chunks)
            built.computeIfAbsent(chunk,unused->new ArrayList<>()).add(body);
        for(var entry:built.entrySet()) entry.setValue(List.copyOf(entry.getValue()));
        if(EPOCH.get()!=epoch)return;
        index=Map.copyOf(built);ranked=Map.copyOf(systems);candidates=immutable;indexed=true;
    }
    /** Deterministic synchronous entry used only by pure-model tests. */
    void indexNowForTest() {
        synchronized(this) {
            while(indexing&&!indexed) try {wait();} catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();throw new IllegalStateException("interrupted while indexing cave airflow",interrupted);
            }
            if(!indexed) buildIndex(EPOCH.get());
        }
    }
    /** Drops queued work when a server closes. Queued jobs release their per-model flags; the active bounded search
     * observes the epoch and exits promptly. A raw queue clear would strand {@link #indexing} or a system's queue flag. */
    public static void cancelPending() {
        EPOCH.incrementAndGet();
        var dropped=new ArrayList<Runnable>();VALIDATOR.getQueue().drainTo(dropped);
        for(var task:dropped) if(task instanceof Job job) job.cancel();
    }

    private Body candidate(int system,SolverCarve.Mouth a,SolverCarve.Mouth b,double length) {
        long id=Noise.mix(model.seed^0xD2AFA17EL^(long)system*0x9E3779B97F4A7C15L
                ^(long)Math.floor(a.x())*0xC2B2AE3D27D4EB4FL^(long)Math.floor(a.z())*0x165667B19E3779F9L
                ^(long)Math.floor(b.x())*0x85EBCA77C2B2AE63L^(long)Math.floor(b.z())
                ^mouthIdentity(a)*0xD6E8FEB86659FD93L^mouthIdentity(b)*0xA5A3564E27F8862BL);
        var chunks=new HashSet<Long>();
        addEndpointChunks(chunks,a);addEndpointChunks(chunks,b);
        return new Body(id,system,a,b,length,Set.copyOf(chunks));
    }

    /** Accepted bodies only. Nearby candidates enter this list after their asynchronous final-volume check. */
    public List<Body> bodies(){return candidates.stream().filter(b->accepted.containsKey(b.id)).toList();}
    /** Cheap endpoint candidates, exposed for deterministic pure-model tests and diagnostics. */
    public List<Body> candidates(){return candidates;}
    /** Bodies with either mouth within {@code reach} of the chunk. The index holds endpoint neighbourhoods only. */
    public List<Body> near(int minX,int minZ,int reach) {
        ensureIndex();if(!indexed)return List.of();
        int r=(int)Math.ceil(reach/16.0),cx=Math.floorDiv(minX,16),cz=Math.floorDiv(minZ,16);
        var found=new HashMap<Long,Body>();
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
            var at=index.get(key(cx+dx,cz+dz));if(at==null) continue;
            for(var body:at) if(near(body.a,minX,minZ,reach)||near(body.b,minX,minZ,reach)) {
                Long winner=acceptedSystems.get(body.system);
                if(winner!=null&&winner!=body.id) continue;
                var ready=accepted.get(body.id);
                if(ready!=null) found.put(body.id,ready);else scheduleSystem(body.system);
            }
        }
        return List.copyOf(found.values());
    }

    /** A nearby endpoint wakes its whole system's small ranked list. Trying that canonical order in one job keeps the
     * selected pair independent of which endpoint chunk a player happens to visit first. */
    private void scheduleSystem(int system) {
        if(acceptedSystems.containsKey(system)||rejectedSystems.contains(system)||!queuedSystems.add(system)) return;
        long epoch=EPOCH.get();
        try {
            VALIDATOR.execute(new Job(()->{try {
                for(var body:ranked.getOrDefault(system,List.of())) {
                    if(rejected.contains(body.id)) continue;
                    boolean ok=connected(body,epoch);
                    if(EPOCH.get()!=epoch) return;
                    if(ok) {accept(body);return;}
                    rejected.add(body.id);
                }
                if(EPOCH.get()==epoch) rejectedSystems.add(system);
            } finally {queuedSystems.remove(system);}},()->queuedSystems.remove(system)));
        } catch(RejectedExecutionException full) {queuedSystems.remove(system);}
    }
    /** Synchronous form for tests; production calls it only on the bounded validator. Both success and failure are cached. */
    boolean validateNow(Body body) {
        if(accepted.containsKey(body.id)) return true;
        if(rejected.contains(body.id)) return false;
        Long winner=acceptedSystems.get(body.system);
        if(winner!=null&&winner!=body.id) {rejected.add(body.id);return false;}
        if(connected(body,-1)) {return accept(body);}
        rejected.add(body.id);return false;
    }
    private boolean accept(Body body) {
        Long winner=acceptedSystems.putIfAbsent(body.system,body.id);
        if(winner!=null&&winner!=body.id) {rejected.add(body.id);return false;}
        accepted.put(body.id,body);return true;
    }

    /** Signed A-to-B drive. Synoptic pressure is reduced to the same sea-level datum at both mouths; otherwise raw
     * station pressure makes every high mouth a low-pressure outlet before weather or temperature says anything. The
     * second term is stack pressure from temperature contrast over the mouths' height difference. */
    public double drive(Body body,long worldTime,float rain,float thunder) {
        var a=body.a;var b=body.b;
        double pressureA=Pressure.at(model,a.x(),a.z(),worldTime,rain,thunder);
        double pressureB=Pressure.at(model,b.x(),b.z(),worldTime,rain,thunder);
        double ta=model.column((int)Math.floor(a.x()),(int)Math.floor(a.z())).temperature();
        double tb=model.column((int)Math.floor(b.x()),(int)Math.floor(b.z())).temperature();
        return drive(pressureA,pressureB,a.top(),b.top(),ta,tb);
    }
    static double drive(double pressureA,double pressureB,double heightA,double heightB,
                        double temperatureA,double temperatureB) {
        return pressureA-pressureB+STACK_PRESSURE*Math.abs(heightB-heightA)*(temperatureB-temperatureA);
    }

    /** Exact AIR-with-headroom connectivity in SolverCarve's final union after caps and water rims. */
    private boolean connected(Body body,long epoch) {
        var a=body.a;var b=body.b;
        int minX=(int)Math.floor(Math.min(a.x(),b.x()))-SEARCH_PAD,maxX=(int)Math.floor(Math.max(a.x(),b.x()))+SEARCH_PAD;
        int minZ=(int)Math.floor(Math.min(a.z(),b.z()))-SEARCH_PAD,maxZ=(int)Math.floor(Math.max(a.z(),b.z()))+SEARCH_PAD;
        int minY=(int)Math.floor(Math.min(a.y0(),b.y0()))-16,maxY=Math.max(a.top(),b.top())+2;
        if((long)(maxX-minX+1)*(maxZ-minZ+1)>180_000L||maxY-minY>160) return false;
        var volumes=new HashMap<Long,SolverCarve.Volume>();var queue=new ArrayDeque<Long>();var seen=new HashSet<Long>();
        var corridor=new HashMap<Long,Boolean>();
        seed(body,a,minX,maxX,minY,maxY,minZ,maxZ,volumes,corridor,queue,seen);
        if(queue.isEmpty()) return false;
        while(!queue.isEmpty()&&seen.size()<=MAX_VISITED&&(epoch<0||EPOCH.get()==epoch)) {
            long at=queue.removeFirst();int x=vx(at),y=vy(at),z=vz(at);
            if(nearMouth(b,x,y,z)) return true;
            for(var d:NEIGHBORS) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>maxX||nz<minZ||nz>maxZ||ny<minY||ny>maxY
                        ||!clear(body,nx,ny,nz,volumes,corridor)) continue;
                long next=voxel(nx,ny,nz);if(seen.add(next)) queue.addLast(next);
            }
        }
        return false;
    }

    private void seed(Body body,SolverCarve.Mouth mouth,int minX,int maxX,int minY,int maxY,int minZ,int maxZ,
                      Map<Long,SolverCarve.Volume> volumes,Map<Long,Boolean> corridor,ArrayDeque<Long> queue,Set<Long> seen) {
        int cx=(int)Math.floor(mouth.x()),cz=(int)Math.floor(mouth.z());
        int lo=Math.max(minY,(int)Math.floor(mouth.y0())-2),hi=Math.min(maxY,mouth.top());
        int radius=(int)Math.ceil(Math.min(5,mouth.r0()+1));
        for(int x=cx-radius;x<=cx+radius;x++) for(int z=cz-radius;z<=cz+radius;z++) for(int y=lo;y<=hi;y++) {
            if(x<minX||x>maxX||z<minZ||z>maxZ||!clear(body,x,y,z,volumes,corridor)) continue;
            long v=voxel(x,y,z);if(seen.add(v)) queue.add(v);
        }
    }

    private boolean air(int x,int y,int z,Map<Long,SolverCarve.Volume> volumes) {
        int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;long chunk=key(minX>>4,minZ>>4);
        if(!volumes.containsKey(chunk)) volumes.put(chunk,carve.volume(minX,minZ));
        var volume=volumes.get(chunk);
        return volume!=null&&volume.code(x,y,z)==SolverCarve.AIR;
    }
    private boolean clear(Body body,int x,int y,int z,Map<Long,SolverCarve.Volume> volumes,Map<Long,Boolean> corridor) {
        return inOwningCorridor(body,x,y,z,corridor)&&inOwningCorridor(body,x,y+1,z,corridor)
                &&air(x,y,z,volumes)&&air(x,y+1,z,volumes);
    }
    private boolean inOwningCorridor(Body body,int x,int y,int z,Map<Long,Boolean> cache) {
        if(nearMouth(body.a,x,y,z)||nearMouth(body.b,x,y,z)) return true;
        long voxel=voxel(x,y,z);var held=cache.get(voxel);if(held!=null)return held;
        boolean owns=solver.contains(body.system,x,y,z);cache.put(voxel,owns);return owns;
    }
    private static boolean nearMouth(SolverCarve.Mouth mouth,int x,int y,int z) {
        double dx=x+.5-mouth.x(),dz=z+.5-mouth.z(),r=Math.max(1.5,mouth.r0()+1);
        return dx*dx+dz*dz<=r*r&&y>=Math.floor(mouth.y0())-2&&y<=mouth.top();
    }
    private static boolean near(SolverCarve.Mouth mouth,int minX,int minZ,int reach) {
        // A chunk occupies the continuous half-open square [min,min+16). Using the last block coordinate (+15)
        // rejects a mouth at 15.x from its own endpoint chunk when reach is zero.
        double x=Math.max(minX,Math.min(minX+16,mouth.x())),z=Math.max(minZ,Math.min(minZ+16,mouth.z()));
        double dx=mouth.x()-x,dz=mouth.z()-z;return dx*dx+dz*dz<=reach*reach;
    }
    private static void addEndpointChunks(Set<Long> chunks,SolverCarve.Mouth mouth) {
        int cx=Math.floorDiv((int)Math.floor(mouth.x()),16),cz=Math.floorDiv((int)Math.floor(mouth.z()),16);
        chunks.add(key(cx,cz));
    }
    private static long mouthIdentity(SolverCarve.Mouth mouth) {
        return ((long)(mouth.vertex()+1)<<33)^((long)(mouth.segment()+1)<<1)^(mouth.skylight()?1:0);
    }
    private static final int[][] NEIGHBORS={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static long key(int x,int z){return(long)x<<32^(z&0xffffffffL);}
    private static long voxel(int x,int y,int z){return((long)(x+33_554_432)&0x3ffffffL)<<38|((long)(z+33_554_432)&0x3ffffffL)<<12|(y+2048&0xfffL);}
    private static int vx(long v){return(int)((v>>>38)&0x3ffffff)-33_554_432;}
    private static int vz(long v){return(int)((v>>>12)&0x3ffffff)-33_554_432;}
    private static int vy(long v){return(int)(v&0xfff)-2048;}
}
