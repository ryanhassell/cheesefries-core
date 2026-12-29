package org.realisticworldgen.planet;

import org.realisticworldgen.planet.RiverVolumeRouter.Reach;
import org.realisticworldgen.planet.RiverVolumeRouter.Snapshot;
import org.realisticworldgen.planet.SurfaceRiverStage.Cell;
import org.realisticworldgen.planet.SurfaceRiverStage.Evidence;
import org.realisticworldgen.planet.SurfaceRiverStage.Layer;
import org.realisticworldgen.planet.SurfaceRiverStageOwnership.Kind;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.CRC32C;

/**
 * Offline accounting for one surveyed layer of one reach. No chunk access or block edits.
 * The layer adds storage to the existing integrator, so only actual capacity spill can fill it.
 * When channel space opens, the same water returns through the ordinary outlet budget.
 */
public final class SurfaceRiverFloodplain {
    /** Keep the whole checkpoint together across unload. Held water is excluded from the channel snapshot. */
    public record State(List<Reach> graph,Evidence bank,Snapshot channel,double held) {
        public State {
            graph=List.copyOf(graph);
            Objects.requireNonNull(channel);
            if(bank==null||bank.layers().size()!=1||!Double.isFinite(held)||held<0
                    ||held>bank.layers().getFirst().cells().size())
                throw new IllegalArgumentException("invalid floodplain checkpoint");
        }
    }

    /** Reserved and returned are internal transfers, never extra inflow or export. */
    public record Step(State next,boolean contained,double reserved,double returned,double localInflow,
                       double exported,Map<Long,Double> outflowPerTick,double balanceError) {
        public Optional<Layer> fundedLayer() {
            var layer=next.bank().layers().getFirst();
            return contained&&next.held()==layer.cells().size()?Optional.of(layer):Optional.empty();
        }
    }

    private final RiverVolumeRouter channel;
    private final Evidence bank;
    private final Set<Cell> perimeter;
    private final int index;
    private final long identity;

    public SurfaceRiverFloodplain(RiverVolumeRouter channel,Evidence bank) {
        this.channel=Objects.requireNonNull(channel);
        this.bank=Objects.requireNonNull(bank);
        if(bank.layers().size()!=1||bank.geometryFingerprint()==0)
            throw new IllegalArgumentException("one identified flood layer required");
        var footprint=Set.copyOf(bank.layers().getFirst().cells());
        double limit=bank.baseVolume()+footprint.size();
        var reaches=channel.reaches();
        var reach=reaches.stream().filter(r->r.id()==bank.reach()).findFirst().orElseThrow(
                ()->new IllegalArgumentException("unknown flood reach"));
        if(reach.capacity()!=bank.baseVolume()||reach.maxOutflowPerTick()==0
                ||limit-bank.baseVolume()!=footprint.size()||bank.baseSurfaceY()==Integer.MAX_VALUE)
            throw new IllegalArgumentException("flood layer must start at drainable channel capacity");
        index=reaches.indexOf(reach);
        identity=identity(reaches,bank);

        var queue=new ArrayDeque<Cell>();
        var visited=new HashSet<Cell>();
        var sides=new HashSet<Cell>();
        queue.add(footprint.iterator().next());
        while(!queue.isEmpty()) {
            var c=queue.remove();
            if(!visited.add(c))continue;
            for(int d:new int[]{-1,1}) {
                var x=new Cell(Math.addExact(c.x(),d),c.y(),c.z());
                var z=new Cell(c.x(),c.y(),Math.addExact(c.z(),d));
                if(footprint.contains(x))queue.add(x);else sides.add(x);
                if(footprint.contains(z))queue.add(z);else sides.add(z);
            }
        }
        if(!visited.equals(footprint))throw new IllegalArgumentException("disconnected flood layer");
        perimeter=Set.copyOf(sides);
    }

    public State initial(Snapshot snapshot) {
        return new State(channel.reaches(),bank,channel.restore(snapshot),0);
    }

    private enum Survey {UNAVAILABLE,REFUSED,CONTAINED}

    // An unknown cell is not a breach. Only a complete dry terrain survey may retire the bank.
    private Survey inspect(Map<Cell,Kind> survey) {
        boolean water=false,land=false,clear=true;
        for(var c:bank.layers().getFirst().cells()) {
            var target=survey.get(c);
            var below=survey.get(new Cell(c.x(),bank.baseSurfaceY(),c.z()));
            if(target==null||below==null)return Survey.UNAVAILABLE;
            clear&=target==Kind.AIR;
            if(below==Kind.NATURAL_SOURCE)water=true;
            else if(below==Kind.SOLID)land=true;
            else clear=false;
        }
        for(var side:perimeter) {
            var wall=survey.get(side);
            if(wall==null)return Survey.UNAVAILABLE;
            clear&=wall==Kind.SOLID;
        }
        return clear&&water&&land?Survey.CONTAINED:Survey.REFUSED;
    }

    private void validate(State state) {
        if(state==null||!bank.equals(state.bank())||!channel.reaches().equals(state.graph()))
            throw new IllegalArgumentException("wrong floodplain checkpoint");
    }

    /** Advance exactly one step. A missing survey freezes the reserve, a proven breach releases it once. */
    public Step advance(State state,long target,Map<Long,Double> rates,Map<Cell,Kind> survey) {
        if(state==null||target-state.channel().tick()!=RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("wrong floodplain step");
        return route(state,target,rates,survey);
    }

    Step route(State state,long target,Map<Long,Double> rates,Map<Cell,Kind> survey) {
        validate(state);
        long span=target-state.channel().tick();
        if(span<=0||span>SnowMeltRoutingLedger.MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("invalid floodplain batch");
        var status=inspect(survey);
        boolean accepted=status==Survey.CONTAINED;
        var retention=accepted||status==Survey.REFUSED&&state.held()>0
                ?new RiverVolumeRouter.Retention(index,accepted?bank.layers().getFirst().cells().size():0,state.held()):null;
        var result=channel.advance(state.channel(),target,rates,retention);
        if(!Double.isFinite(result.balanceError())||Math.abs(result.balanceError())>
                1e-10*Math.max(1,result.initialStorage()+result.localInflow()+result.exported()))
            throw new IllegalArgumentException("invalid flood budget");
        var next=new State(channel.reaches(),bank,result.snapshot(),retention==null?state.held():retention.held);
        return new Step(next,accepted,retention==null?0:retention.reserved,retention==null?0:retention.returned,
                result.localInflow(),result.exported(),result.outflowPerTick(),result.balanceError());
    }

    private static long mix(long h,long v){return (h^v)*0x100000001b3L;}
    private static long graphIdentity(List<Reach> reaches) {
        long h=0xcbf29ce484222325L;
        for(var r:reaches) {
            h=mix(mix(h,r.id()),r.downstream());
            h=mix(mix(h,Double.doubleToLongBits(r.capacity())),Double.doubleToLongBits(r.maxOutflowPerTick()));
        }
        return h;
    }

    private static long identity(List<Reach> reaches,Evidence bank) {
        long h=graphIdentity(reaches);
        h=mix(mix(mix(h,bank.reach()),bank.geometryFingerprint()),bank.baseSurfaceY());
        for(var c:bank.layers().getFirst().cells())h=mix(mix(h,c.x()),c.z());
        return h;
    }

    private static final int MAGIC=0x52465001, FIXED_BYTES=40; // RFP v1, includes trailing CRC32C

    private static int checksum(byte[] bytes) {
        var crc=new CRC32C();
        crc.update(bytes,0,bytes.length-Integer.BYTES);
        return (int)crc.getValue();
    }

    /** Keep this cursor with the authoritative route commit, independently of any proposed planner bytes. */
    public record Receipt(long authority,long tick,long fingerprint) {}

    /** A suspended bank. No layer is exposed until the plan is known and a fresh survey succeeds. */
    public static final class Checkpoint {
        private final RiverVolumeRouter router;
        private final long authority,planIdentity;
        private final Snapshot channel;
        private final double held;

        private Checkpoint(RiverVolumeRouter router,long authority,long planIdentity,Snapshot channel,double held) {
            if(authority==0||!Double.isFinite(held)||held<0||held>SurfaceRiverStage.MAX_CELLS)
                throw new IllegalArgumentException("invalid retained floodplain state");
            this.router=router;this.authority=authority;this.planIdentity=planIdentity;
            this.channel=channel;this.held=held;
        }

        public Snapshot channel(){return channel;}
        public double held(){return held;}

        public Receipt receipt() {
            // A full channel can have identical storage after either exporting or retaining the same spill.
            long h=mix(graphIdentity(router.reaches()),planIdentity);
            h=mix(h,SnowRunoffBridge.riverStateFingerprint(authority,channel));
            return new Receipt(authority,channel.tick(),mix(h,Double.doubleToLongBits(held)));
        }

        /** Advance just the channel. Preserve the unknown bank's identity and water in the replacement checkpoint. */
        public Deferred advanceUnobserved(long target,Map<Long,Double> rates) {
            if(target-channel.tick()!=RiverVolumeRouter.STEP_TICKS)
                throw new IllegalArgumentException("wrong deferred floodplain step");
            var result=router.advance(channel,target,rates);
            if(!Double.isFinite(result.balanceError())||Math.abs(result.balanceError())>
                    1e-10*Math.max(1,result.initialStorage()+result.localInflow()+result.exported()))
                throw new IllegalArgumentException("invalid deferred flood budget");
            return new Deferred(new Checkpoint(router,authority,planIdentity,result.snapshot(),held),result);
        }

        public State attach(SurfaceRiverFloodplain plan) {
            if(plan==null||plan.identity!=planIdentity||!plan.channel.reaches().equals(router.reaches()))
                throw new IllegalArgumentException("unresolved floodplain plan");
            return new State(plan.channel.reaches(),plan.bank,channel,held);
        }

        public byte[] encode() {
            var out=ByteBuffer.allocate(FIXED_BYTES+Double.BYTES*router.reaches().size());
            out.putInt(MAGIC).putLong(authority).putLong(planIdentity).putLong(channel.tick()).putDouble(held);
            for(var reach:router.reaches())out.putDouble(channel.storage().get(reach.id()));
            out.putInt(checksum(out.array()));
            return out.array();
        }
    }

    public record Deferred(Checkpoint next,RiverVolumeRouter.Result route) {}

    public Checkpoint checkpoint(State state,long authority) {
        validate(state);
        var snapshot=state.channel();
        if(snapshot.storage().size()!=channel.reaches().size())throw new IllegalArgumentException("wrong channel size");
        for(var reach:channel.reaches()) {
            var volume=snapshot.storage().get(reach.id());
            if(volume==null||volume>reach.capacity())throw new IllegalArgumentException("invalid channel storage");
        }
        return new Checkpoint(channel,authority,identity,snapshot,state.held());
    }

    /** Opt-in restart. No survey or geometry is required to retain water, but the exact committed receipt is. */
    public static Checkpoint restore(RiverVolumeRouter router,byte[] bytes,Receipt expected) {
        if(router==null||expected==null)throw new IllegalArgumentException("missing floodplain owner");
        var checkpoint=read(router,bytes,expected.authority(),expected.tick());
        if(!checkpoint.receipt().equals(expected))throw new IllegalArgumentException("different floodplain history");
        return checkpoint;
    }

    /** Unchanged v1 bytes for callers with an already selected checkpoint. */
    public byte[] encode(State state,long authority) {
        return checkpoint(state,authority).encode();
    }

    /** Legacy known-plan reader. Use restore with an independent receipt when selecting among possible histories. */
    public State decode(byte[] bytes,long authority,long expectedTick) {
        return read(channel,bytes,authority,expectedTick).attach(this);
    }

    private static Checkpoint read(RiverVolumeRouter router,byte[] bytes,long authority,long expectedTick) {
        if(bytes==null||bytes.length!=FIXED_BYTES+Double.BYTES*router.reaches().size()||authority==0)
            throw new IllegalArgumentException("invalid floodplain checkpoint size or authority");
        var in=ByteBuffer.wrap(bytes);
        if(in.getInt()!=MAGIC||in.getLong()!=authority||in.getInt(bytes.length-Integer.BYTES)!=checksum(bytes))
            throw new IllegalArgumentException("stale or corrupt floodplain checkpoint");
        long planIdentity=in.getLong();
        if(in.getLong()!=expectedTick)throw new IllegalArgumentException("stale floodplain tick");
        double held=in.getDouble();
        var storage=new LinkedHashMap<Long,Double>();
        for(var reach:router.reaches()) {
            double volume=in.getDouble();
            if(volume>reach.capacity())throw new IllegalArgumentException("overfull channel");
            storage.put(reach.id(),volume);
        }
        return new Checkpoint(router,authority,planIdentity,new Snapshot(expectedTick,storage),held);
    }
}
