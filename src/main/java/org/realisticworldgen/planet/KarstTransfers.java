package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Immutable, unit-bearing accounting for surface water captured by a swallet and returned at a
 * resurgence. This class does not alter {@link Drainage}: its accumulation is a geomorphic proxy,
 * whereas every flow here is cubic metres per year.
 *
 * <p>A source record has already passed the cave and mouth checks owned by the caller. Capture is
 * budgeted only from natural surface flow. Water credited by another resurgence cannot fund a
 * second capture, which prevents a set of cross-basin transfers from manufacturing water.</p>
 */
public final class KarstTransfers {
    private KarstTransfers() {}

    public record Source(long id,int systemId,int sinkCell,int receiverCell,
                         double capturedM3PerYear,double preLossM3PerYear) {}

    public record Transfer(Source source,int sinkBasin,int receiverBasin) {}

    public enum Rejection {
        DUPLICATE_ID, INVALID_CELL, INVALID_FLOW, CAPTURE_EXCEEDS_PRELOSS,
        CAPTURE_EXCEEDS_AVAILABLE, PRELOSS_EXCEEDS_AVAILABLE, SURFACE_RECIRCULATION
    }

    public record Rejected(Source source,Rejection reason) {}

    /** The small drainage contract also permits synthetic topology tests without constructing a planet. */
    public interface Topology {
        int count();
        int downstream(int cell);
        int basin(int cell);
        boolean closed(int cell);
    }

    public static final class Ledger {
        private final List<Transfer> transfers;
        private final List<Rejected> rejected;
        private final double[] base,loss,gain,capturedAt,effective,outgoing;

        private Ledger(List<Transfer> transfers,List<Rejected> rejected,double[] base,
                       double[] loss,double[] gain,double[] capturedAt,double[] effective,double[] outgoing) {
            this.transfers=List.copyOf(transfers);
            this.rejected=List.copyOf(rejected);
            this.base=base.clone();this.loss=loss;this.gain=gain;this.capturedAt=capturedAt;
            this.effective=effective;this.outgoing=outgoing;
        }

        public List<Transfer> transfers() {return transfers;}
        public List<Rejected> rejected() {return rejected;}
        public double baseFlowM3PerYear(int cell) {return base[cell];}
        /** Gross capture propagated from upstream sinks; consult gain/effective for returned water. */
        public double lostFlowM3PerYear(int cell) {return loss[cell];}
        public double gainedFlowM3PerYear(int cell) {return gain[cell];}
        public double capturedFlowM3PerYear(int cell) {return capturedAt[cell];}
        /** Flow approaching this cell, before a swallet at the cell removes its share. */
        public double effectiveFlowM3PerYear(int cell) {return effective[cell];}
        /** Flow leaving this cell after its local swallet capture. */
        public double outgoingFlowM3PerYear(int cell) {return outgoing[cell];}
        public int cellCount() {return base.length;}
    }

    /** Uses exactly the natural runoff field that supplies CaveSolver; sources still require physical validation. */
    public static Ledger build(PlanetModel model,List<Source> sources) {
        if(model==null)throw new IllegalArgumentException("null planet");
        return build(model.drainage,SurfaceRunoff.of(model).copyFlowM3PerYear(),sources);
    }

    public static Ledger build(Drainage drainage,double[] baseSurfaceFlowM3PerYear,List<Source> sources) {
        if(drainage==null)throw new IllegalArgumentException("null drainage");
        return build(new Topology() {
            public int count() {return baseSurfaceFlowM3PerYear.length;}
            public int downstream(int cell) {return drainage.downstream(cell);}
            public int basin(int cell) {return drainage.basin(cell);}
            public boolean closed(int cell) {return drainage.closed(cell);}
        },baseSurfaceFlowM3PerYear,sources);
    }

    public static Ledger build(Topology topology,double[] baseSurfaceFlowM3PerYear,List<Source> sources) {
        if(topology==null||baseSurfaceFlowM3PerYear==null||sources==null)
            throw new IllegalArgumentException("null transfer input");
        int n=topology.count();
        if(n<1||baseSurfaceFlowM3PerYear.length!=n)throw new IllegalArgumentException("flow/topology size mismatch");
        double[] base=baseSurfaceFlowM3PerYear.clone();
        for(double flow:base)if(!Double.isFinite(flow)||flow<0)throw new IllegalArgumentException("invalid base surface flow");
        int[] order=upstreamFirst(topology);

        var orderedSources=new ArrayList<Source>(sources.size());
        var idCounts=new HashMap<Long,Integer>();
        for(var source:sources) {
            if(source==null)throw new IllegalArgumentException("null transfer source");
            orderedSources.add(source);idCounts.merge(source.id(),1,Integer::sum);
        }
        orderedSources.sort(Comparator.comparingLong(Source::id).thenComparingInt(Source::systemId)
                .thenComparingInt(Source::sinkCell).thenComparingInt(Source::receiverCell)
                .thenComparingDouble(Source::capturedM3PerYear).thenComparingDouble(Source::preLossM3PerYear));
        var rejected=new ArrayList<Rejected>();
        var candidates=new ArrayList<Source>();
        for(var source:orderedSources) {
            if(idCounts.get(source.id())>1) {rejected.add(new Rejected(source,Rejection.DUPLICATE_ID));continue;}
            if(!validCell(source.sinkCell(),n)||!validCell(source.receiverCell(),n)) {
                rejected.add(new Rejected(source,Rejection.INVALID_CELL));continue;
            }
            if(!Double.isFinite(source.capturedM3PerYear())||!Double.isFinite(source.preLossM3PerYear())
                    ||source.capturedM3PerYear()<=0||source.preLossM3PerYear()<0) {
                rejected.add(new Rejected(source,Rejection.INVALID_FLOW));continue;
            }
            if(source.capturedM3PerYear()>source.preLossM3PerYear()+tolerance(source.preLossM3PerYear())) {
                rejected.add(new Rejected(source,Rejection.CAPTURE_EXCEEDS_PRELOSS));continue;
            }
            if(recirculates(topology,source.receiverCell(),source.sinkCell())) {
                rejected.add(new Rejected(source,Rejection.SURFACE_RECIRCULATION));continue;
            }
            candidates.add(source);
        }
        candidates.sort(Comparator.comparingInt(Source::sinkCell).thenComparingLong(Source::id));
        var atSink=new ArrayList<List<Source>>(n);
        for(int i=0;i<n;i++)atSink.add(new ArrayList<>());
        for(var source:candidates)atSink.get(source.sinkCell()).add(source);

        double[] loss=new double[n],capturedAt=new double[n];
        var accepted=new ArrayList<Transfer>();
        for(int cell:order) {
            if(loss[cell]>base[cell]+tolerance(base[cell]))
                throw new IllegalArgumentException("capture budget exceeds natural surface flow at cell "+cell);
            double available=Math.max(0,base[cell]-loss[cell]);
            double capturedHere=0;
            for(var source:atSink.get(cell)) {
                double captured=source.capturedM3PerYear();
                if(captured>available+tolerance(available)) {
                    rejected.add(new Rejected(source,Rejection.CAPTURE_EXCEEDS_AVAILABLE));continue;
                }
                if(source.preLossM3PerYear()>available+tolerance(available)) {
                    rejected.add(new Rejected(source,Rejection.PRELOSS_EXCEEDS_AVAILABLE));continue;
                }
                accepted.add(new Transfer(source,topology.basin(cell),topology.basin(source.receiverCell())));
                available=Math.max(0,available-captured);capturedHere+=captured;capturedAt[cell]+=captured;
            }
            int downstream=topology.downstream(cell);
            if(propagates(topology,cell,downstream))loss[downstream]+=loss[cell]+capturedHere;
        }

        // A resurgence is an independent positive event. It never increases the capture budget above.
        double[] gain=new double[n];
        for(var transfer:accepted)gain[transfer.source().receiverCell()]+=transfer.source().capturedM3PerYear();
        for(int cell:order) {
            int downstream=topology.downstream(cell);
            if(propagates(topology,cell,downstream))gain[downstream]+=gain[cell];
        }
        double[] effective=new double[n],outgoing=new double[n];
        for(int i=0;i<n;i++) {
            effective[i]=base[i]-loss[i]+gain[i];
            if(effective[i]<0&&effective[i]>-tolerance(base[i]))effective[i]=0;
            if(!Double.isFinite(effective[i])||effective[i]<0)throw new IllegalStateException("negative transfer flow at cell "+i);
            outgoing[i]=effective[i]-capturedAt[i];
            if(outgoing[i]<0&&outgoing[i]>-tolerance(effective[i]))outgoing[i]=0;
            if(!Double.isFinite(outgoing[i])||outgoing[i]<0)throw new IllegalStateException("negative outgoing flow at cell "+i);
        }
        accepted.sort(Comparator.comparingLong(t->t.source().id()));
        rejected.sort(Comparator.comparingLong(r->r.source().id()));
        return new Ledger(accepted,rejected,base,loss,gain,capturedAt,effective,outgoing);
    }

    private static boolean validCell(int cell,int count) {return cell>=0&&cell<count;}

    private static boolean propagates(Topology topology,int cell,int downstream) {
        // Match CaveSolver.surface(), whose m3/year field stops at every closed cell. Drainage's
        // geomorphic accumulation has a different closed-to-closed rule and is not this ledger's baseline.
        return downstream>=0&&!topology.closed(cell);
    }

    /** A receiver whose surface path returns to its own sink would recapture the credited water forever. */
    private static boolean recirculates(Topology topology,int receiver,int sink) {
        int cell=receiver;
        for(int steps=0;cell>=0&&steps<=topology.count();steps++) {
            if(cell==sink)return true;
            cell=topology.downstream(cell);
        }
        return false;
    }

    private static double tolerance(double flow) {return Math.max(1e-9,Math.abs(flow)*1e-12);}

    private static int[] upstreamFirst(Topology topology) {
        int n=topology.count();int[] incoming=new int[n];
        for(int cell=0;cell<n;cell++) {
            int downstream=topology.downstream(cell);
            int basin=topology.basin(cell);
            if(downstream< -1||downstream>=n||downstream==cell||basin<0||basin>=n)
                throw new IllegalArgumentException("invalid drainage topology at "+cell);
            if(downstream>=0)incoming[downstream]++;
        }
        var ready=new PriorityQueue<Integer>();
        for(int cell=0;cell<n;cell++)if(incoming[cell]==0)ready.add(cell);
        int[] order=new int[n];int size=0;
        while(!ready.isEmpty()) {
            int cell=ready.remove();order[size++]=cell;
            int downstream=topology.downstream(cell);
            if(downstream>=0&&--incoming[downstream]==0)ready.add(downstream);
        }
        if(size!=n)throw new IllegalArgumentException("drainage graph contains a cycle");
        return order;
    }
}
