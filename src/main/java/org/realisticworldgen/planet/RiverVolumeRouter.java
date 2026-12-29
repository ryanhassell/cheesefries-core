package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Pure conservative routing for live surface-river water volumes.
 *
 * <p>Each reach is a bounded control volume with one downstream edge. At each canonical step, every ordinary outlet
 * flux is calculated from the old storage and local inflow before any transfer is committed. Capacity spill is then
 * forwarded in topological order; it can cross several already-full reaches in one commit, but can never disappear.
 * A terminal reach must name {@link #EXPORT}, making water leaving the represented graph an explicit budget term.</p>
 *
 * <p>Volumes are in block volumes and rates in block volumes per game tick. The caller owns conversion from the
 * planet's relative discharge and owns forcing history. This class performs no model, world, chunk or clock access.</p>
 */
public final class RiverVolumeRouter {
    public static final long EXPORT=-1;
    public static final int STEP_TICKS=20;
    /**
     * Hard ceiling on graph size. Every array is sized from the actual reach count; this only bounds worst-case memory
     * (about 220 bytes retained per reach, roughly 58 MB at the ceiling). VERY_LARGE planets route about 79,543
     * channel cells, which the former 65,536 limit rejected.
     */
    public static final int MAX_REACHES=262_144;

    /** A graph larger than {@link #MAX_REACHES}. Still an {@link IllegalArgumentException} for existing callers. */
    public static final class GraphTooLargeException extends IllegalArgumentException {
        private final int count,ceiling;
        public GraphTooLargeException(int count,int ceiling) {
            super("surface-river graph has "+count+" reaches, above the ceiling of "+ceiling);
            this.count=count;this.ceiling=ceiling;
        }
        public int count(){return count;}
        public int ceiling(){return ceiling;}
    }

    public record Reach(long id,long downstream,double capacity,double maxOutflowPerTick) {
        public Reach {
            if(id<0||downstream<EXPORT||downstream==id||!Double.isFinite(capacity)||capacity<=0
                    ||!Double.isFinite(maxOutflowPerTick)||maxOutflowPerTick<0)
                throw new IllegalArgumentException("invalid surface-river reach");
        }
        public boolean exports(){return downstream==EXPORT;}
    }

    /** Persistable state at one canonical global integration boundary. */
    public record Snapshot(long tick,Map<Long,Double> storage) {
        public Snapshot {
            if(tick<0||tick%STEP_TICKS!=0||storage==null)throw new IllegalArgumentException("invalid river-volume snapshot");
            var copy=new LinkedHashMap<Long,Double>();
            storage.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry->{
                Double volume=entry.getValue();
                if(entry.getKey()==null||entry.getKey()<0||volume==null||!Double.isFinite(volume)||volume<0
                        ||copy.put(entry.getKey(),volume)!=null)
                    throw new IllegalArgumentException("invalid river-volume storage");
            });
            storage=Collections.unmodifiableMap(copy);
        }
    }

    /** Totals cover this advance only. Internal transfer is reported but cancels from the external water budget. */
    public record Result(Snapshot snapshot,Map<Long,Double> outflowPerTick,double localInflow,double internalTransfer,double exported,
                         double initialStorage,double finalStorage,double balanceError) {}

    private final List<Reach> reaches;
    private final Map<Long,Integer> index;
    private final int[] downstream,topological;

    public RiverVolumeRouter(List<Reach> input) {
        if(input!=null&&input.size()>MAX_REACHES)throw new GraphTooLargeException(input.size(),MAX_REACHES);
        if(input==null||input.isEmpty())throw new IllegalArgumentException("invalid surface-river graph");
        var sorted=new ArrayList<>(input);sorted.sort(Comparator.comparingLong(Reach::id));
        var indices=new LinkedHashMap<Long,Integer>();
        for(int i=0;i<sorted.size();i++)if(sorted.get(i)==null||indices.put(sorted.get(i).id(),i)!=null)
            throw new IllegalArgumentException("duplicate surface-river reach");
        reaches=List.copyOf(sorted);index=Collections.unmodifiableMap(indices);downstream=new int[reaches.size()];
        int[] indegree=new int[reaches.size()];
        for(int i=0;i<reaches.size();i++) {
            Reach reach=reaches.get(i);
            if(reach.exports())downstream[i]=-1;
            else {
                Integer next=index.get(reach.downstream());
                if(next==null)throw new IllegalArgumentException("downstream reach is outside graph: "+reach.downstream());
                downstream[i]=next;indegree[next]++;
            }
        }
        var ready=new PriorityQueue<Integer>(Comparator.comparingLong(i->reaches.get(i).id()));
        for(int i=0;i<indegree.length;i++)if(indegree[i]==0)ready.add(i);
        topological=new int[reaches.size()];int n=0;
        while(!ready.isEmpty()) {
            int at=ready.remove();topological[n++]=at;int next=downstream[at];
            if(next>=0&&--indegree[next]==0)ready.add(next);
        }
        if(n!=reaches.size())throw new IllegalArgumentException("surface-river graph contains a cycle");
    }

    public List<Reach> reaches(){return reaches;}

    public Snapshot empty(long tick){return snapshot(tick,new double[reaches.size()]);}

    /** Validates and canonicalizes restored storage against this exact graph. Missing and unknown reaches are rejected. */
    public Snapshot restore(Snapshot saved) {
        if(saved==null||saved.storage().size()!=reaches.size()||!saved.storage().keySet().equals(index.keySet()))
            throw new IllegalArgumentException("snapshot does not match surface-river graph");
        double[] volumes=new double[reaches.size()];
        for(int i=0;i<volumes.length;i++) {
            volumes[i]=saved.storage().get(reaches.get(i).id());
            if(volumes[i]>reaches.get(i).capacity())throw new IllegalArgumentException("restored storage exceeds reach capacity");
        }
        return snapshot(saved.tick(),volumes);
    }

    /**
     * Advances over canonical fixed steps. {@code localInflowPerTick} is constant over this call; callers split calls at
     * forcing changes. Every graph reach must have one finite nonnegative rate, which prevents an omitted source from
     * being silently interpreted as dry weather.
     */
    public Result advance(Snapshot initial,long toTick,Map<Long,Double> localInflowPerTick) {
        return advance(initial,toTick,localInflowPerTick,null);
    }

    /** Scratch for one opted-in call. Neither the router nor its legacy snapshots retain a second graph. */
    static final class Retention {
        final int index;
        final double limit;
        double held,reserved,returned;

        Retention(int index,double limit,double held) {
            this.index=index;this.limit=limit;this.held=held;
        }

        double intercept(double spill) {
            double next=Math.min(limit,spill);
            reserved+=Math.max(0,next-held);
            returned+=Math.max(0,held-next);
            held=next;
            return spill-next;
        }
    }

    Result advance(Snapshot initial,long toTick,Map<Long,Double> localInflowPerTick,Retention bank) {
        Snapshot start=restore(initial);
        if(toTick<start.tick()||toTick%STEP_TICKS!=0||localInflowPerTick==null
                ||localInflowPerTick.size()!=reaches.size()||!localInflowPerTick.keySet().equals(index.keySet()))
            throw new IllegalArgumentException("invalid river-volume advance boundary or forcing");
        double[] storage=new double[reaches.size()],rates=new double[reaches.size()];
        double initialTotal=0;
        for(int i=0;i<reaches.size();i++) {
            storage[i]=start.storage().get(reaches.get(i).id());initialTotal+=storage[i];
            Double rate=localInflowPerTick.get(reaches.get(i).id());
            if(rate==null||!Double.isFinite(rate)||rate<0)throw new IllegalArgumentException("invalid local river inflow");
            rates[i]=rate;
        }
        if(bank!=null)initialTotal+=bank.held;
        double localTotal=0,transferTotal=0,exportTotal=0;double[] outflow=new double[reaches.size()];
        for(long tick=start.tick();tick<toTick;tick+=STEP_TICKS) {
            // Return the prior reserve before outlet flux. Intercept only the new excess before it goes downstream.
            if(bank!=null)storage[bank.index]+=bank.held;
            double[] retained=new double[reaches.size()],incoming=new double[reaches.size()];
            for(int i=0;i<reaches.size();i++) {
                Reach reach=reaches.get(i);double local=rates[i]*STEP_TICKS,available=storage[i]+local;
                double out=Math.min(available,reach.maxOutflowPerTick()*STEP_TICKS);
                outflow[i]+=out;
                retained[i]=available-out;localTotal+=local;
                if(downstream[i]<0)exportTotal+=out;else {incoming[downstream[i]]+=out;transferTotal+=out;}
            }
            // Commit simultaneous outlet transfers. Capacity spill is conservative and follows the acyclic graph to a
            // named export; processing predecessors first makes the result independent of input/map iteration order.
            for(int i:topological) {
                double volume=retained[i]+incoming[i],keep=Math.min(volume,reaches.get(i).capacity()),spill=volume-keep;
                storage[i]=keep;
                if(bank!=null&&i==bank.index)spill=bank.intercept(spill);
                if(spill>0) {
                    outflow[i]+=spill;
                    if(downstream[i]<0)exportTotal+=spill;
                    else {incoming[downstream[i]]+=spill;transferTotal+=spill;}
                }
            }
        }
        double finalTotal=0;for(double volume:storage)finalTotal+=volume;
        if(bank!=null)finalTotal+=bank.held;
        double error=finalTotal-(initialTotal+localTotal-exportTotal);
        double ticks=toTick-start.tick();var meanOutflow=new LinkedHashMap<Long,Double>();
        for(int i=0;i<reaches.size();i++)meanOutflow.put(reaches.get(i).id(),ticks==0?0:outflow[i]/ticks);
        return new Result(snapshot(toTick,storage),Collections.unmodifiableMap(meanOutflow),localTotal,transferTotal,
                exportTotal,initialTotal,finalTotal,error);
    }

    private Snapshot snapshot(long tick,double[] storage) {
        var values=new LinkedHashMap<Long,Double>();
        for(int i=0;i<reaches.size();i++)values.put(reaches.get(i).id(),storage[i]);
        return new Snapshot(tick,values);
    }
}
