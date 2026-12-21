package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import java.util.function.ToDoubleFunction;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Unregistered lifecycle boundary for routed cave floods.
 *
 * <p>A level owns one instance. Server-thread methods request bounded preparation, publish completed immutable
 * geometry, observe canonical weather and export persistence. Workers may call only {@link #prepare(Ticket,
 * PlanetModel)}. Readers on any thread use {@link #snapshot()}, which never performs discovery or reads the model.
 * Closing the instance invalidates every outstanding ticket, so a delayed job cannot enter another dimension or
 * another instance of the same dimension.</p>
 *
 * <p>This service changes no blocks and registers no callbacks. In particular, publishing a newly discovered reach
 * starts it at the exact current observation boundary; it never reconstructs weather before that boundary.</p>
 */
public final class CaveRiverFloodRuntime {
    public static final int MAX_PENDING_CHUNKS=8,MAX_PREPARED_CHUNKS=256,MAX_REACHES=256;

    /** Identity of one loaded planet dimension. instance distinguishes reloads of the same dimension and seed. */
    public record WorldKey(String dimension,long seed,long instance) {
        public WorldKey {
            if(dimension==null||dimension.isBlank()||instance<0)throw new IllegalArgumentException("invalid flood world key");
        }
    }
    public record Ticket(WorldKey world,long generation,long nonce,int minX,int minZ) {
        public Ticket {
            if(world==null||generation<0||nonce<=0||Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)
                throw new IllegalArgumentException("invalid flood preparation ticket");
        }
    }
    public record PreparedReach(CaveRiverRoutedReaches.Evidence evidence,CaveRiverFloodForcing.Source source) {
        public PreparedReach {
            if(evidence==null||source==null||source.headCell()!=evidence.routing().headCell())
                throw new IllegalArgumentException("invalid prepared flood reach");
        }
        public long id(){return evidence.routing().id();}
    }
    public record Preparation(Ticket ticket,List<PreparedReach> reaches) {
        public Preparation {
            if(ticket==null||reaches==null||reaches.size()>MAX_REACHES)
                throw new IllegalArgumentException("invalid flood preparation");
            var copy=new ArrayList<PreparedReach>(reaches.size());
            var ids=new java.util.HashSet<Long>();
            for(var reach:reaches) {
                if(reach==null||!ids.add(reach.id()))
                    throw new IllegalArgumentException("duplicate prepared flood reach");
                copy.add(reach);
            }
            reaches=List.copyOf(copy);
        }
    }
    public record Persisted(Map<Integer,CaveRiverFloodJournal.Journal> journals,
                            Map<Long,CaveRiverFloodState.ReachState> reaches) {
        public Persisted {
            if(journals==null||reaches==null)throw new IllegalArgumentException("invalid flood persistence");
            journals=Map.copyOf(journals);
            reaches=Map.copyOf(reaches);
            for(var entry:journals.entrySet())
                if(entry.getKey()<0||entry.getValue().runs().isEmpty())
                    throw new IllegalArgumentException("invalid flood source history");
        }
        public static Persisted empty(){return new Persisted(Map.of(),Map.of());}
    }
    public record ReachView(long id,double storage,long lastAdvancedTick,boolean warming,
                            CaveRiverFloodStage.Snapshot stage) {
        public ReachView {
            if(stage==null||!Double.isFinite(storage)||storage<0)throw new IllegalArgumentException("invalid flood view");
        }
    }
    public record Snapshot(WorldKey world,long generation,long observationTick,boolean closed,Map<Long,ReachView> reaches) {
        public Snapshot {
            if(world==null||generation<0||observationTick<0||reaches==null)
                throw new IllegalArgumentException("invalid flood snapshot");
            reaches=Map.copyOf(reaches);
        }
    }

    private final WorldKey world;
    private final long generation;
    private final AtomicReference<Snapshot> published;
    private final LinkedHashMap<Long,PreparedReach> prepared=new LinkedHashMap<>();
    private final LinkedHashMap<Long,CaveRiverFloodState.ReachState> states=new LinkedHashMap<>();
    private final java.util.HashSet<Long> warming=new java.util.HashSet<>();
    private final LinkedHashMap<Long,Ticket> pendingChunks=new LinkedHashMap<>();
    private final LinkedHashMap<Long,Set<Long>> preparedChunks=new LinkedHashMap<>();
    // Evicted storage remains available for exact catch-up, outside the per-observation loop.
    private final Map<Long,CaveRiverFloodState.ReachState> dormant=new LinkedHashMap<>();
    private Map<Integer,CaveRiverFloodJournal.Journal> journals;
    // A restored or evicted reach can finish discovery just after the next observation
    // prunes its delayed rain. Keep one prior immutable observation for catch-up.
    private Map<Integer,CaveRiverFloodJournal.Journal> handoff=Map.of();
    private boolean sampled,reportedGap;
    private long observationTick,nextNonce=1;
    private boolean closed;

    /** Restores one level at its exact canonical observation boundary. */
    public CaveRiverFloodRuntime(WorldKey world,long generation,long observationTick,Persisted persisted) {
        if(world==null||generation<0||persisted==null||observationTick<0
                ||observationTick%CaveRiverFloodJournal.SAMPLE_TICKS!=0)
            throw new IllegalArgumentException("invalid flood runtime");
        for(var journal:persisted.journals().values())
            if(journal.coveredUntil()-CaveRiverFloodJournal.SAMPLE_TICKS>observationTick)
                throw new IllegalArgumentException("weather journal is ahead of observation boundary");
        for(var state:persisted.reaches().values())if(state.lastAdvancedTick()>observationTick)
            throw new IllegalArgumentException("persisted reach is ahead of its world");
        this.world=world;this.generation=generation;this.observationTick=observationTick;
        journals=persisted.journals();
        sampled=journals.values().stream().anyMatch(j->j.coveredUntil()>observationTick);
        dormant.putAll(persisted.reaches());
        published=new AtomicReference<>(new Snapshot(world,generation,observationTick,false,Map.of()));
    }

    /** Backpressure is normal when a player crosses a chunk boundary during discovery. */
    public synchronized java.util.Optional<Ticket> tryRequestChunk(int minX,int minZ) {
        if(closed||pendingChunks.size()>=MAX_PENDING_CHUNKS)return java.util.Optional.empty();
        return requestChunk(minX,minZ);
    }

    /** Server thread: reserves one bounded chunk job. Empty means already prepared/pending. */
    public synchronized java.util.Optional<Ticket> requestChunk(int minX,int minZ) {
        open();
        if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not a chunk minimum");
        long chunk=chunk(minX,minZ);
        if(preparedChunks.containsKey(chunk)||pendingChunks.containsKey(chunk))return java.util.Optional.empty();
        if(pendingChunks.size()>=MAX_PENDING_CHUNKS)throw new IllegalStateException("flood preparation queue is full");
        var ticket=new Ticket(world,generation,nextNonce++,minX,minZ);
        pendingChunks.put(chunk,ticket);
        return java.util.Optional.of(ticket);
    }

    /**
     * Worker thread: performs the one bounded model query named by the ticket and returns only immutable records.
     * CaveRiverRoutedReaches serializes its own cache publication; callers must not queue more than the service cap.
     */
    public static Preparation prepare(Ticket ticket,PlanetModel model) {
        if(ticket==null||model==null||ticket.world().seed()!=model.seed)
            throw new IllegalArgumentException("preparation uses the wrong planet");
        var source=CaveRiverRoutedReaches.of(model);
        var reaches=source.prepareChunk(ticket.minX(),ticket.minZ()).stream()
                .map(evidence->new PreparedReach(evidence,CaveRiverFloodForcing.source(model,evidence.routing())))
                .sorted(Comparator.comparingLong(PreparedReach::id)).toList();
        return new Preparation(ticket,reaches);
    }

    /** Server thread: publishes a completed job transactionally, or returns false for a stale/closed ticket. */
    public synchronized boolean publish(Preparation preparation) {
        return publish(preparation,reach->0);
    }

    /** Keep the reaches nearest any player. For equal distances retire older geometry first. */
    public synchronized boolean publish(Preparation preparation,ToDoubleFunction<PreparedReach> distance) {
        if(preparation==null)throw new IllegalArgumentException("missing flood preparation");
        var ticket=preparation.ticket();long chunk=chunk(ticket.minX(),ticket.minZ());
        if(closed||!ticket.world().equals(world)||ticket.generation()!=generation
                ||!ticket.equals(pendingChunks.get(chunk)))return false;
        var nextPrepared=new LinkedHashMap<>(prepared);
        var nextStates=new LinkedHashMap<>(states);
        var nextWarming=new java.util.HashSet<>(warming);
        for(var reach:preparation.reaches()) {
            var prior=nextPrepared.putIfAbsent(reach.id(),reach);
            if(prior!=null&&!prior.equals(reach))throw new IllegalArgumentException("conflicting prepared flood reach");
            if(prior!=null)continue;
            var state=dormant.get(reach.id());
            if(state!=null)validate(reach,state);
            int head=reach.source().headCell();
            var journal=journals.getOrDefault(head,CaveRiverFloodJournal.Journal.empty());
            if(state!=null&&state.lastAdvancedTick()==observationTick-CaveRiverFloodJournal.SAMPLE_TICKS)
                journal=handoff.getOrDefault(head,journal);
            if(state==null||!historyCovered(journal,reach.evidence().routing(),state.lastAdvancedTick(),observationTick)) {
                nextStates.put(reach.id(),CaveRiverFloodState.emptyAt(observationTick));
                nextWarming.add(reach.id());
            } else if(state.lastAdvancedTick()<observationTick) {
                nextStates.put(reach.id(),advance(reach,state,observationTick,journal).state());
            } else nextStates.put(reach.id(),state);
        }
        int overflow=nextPrepared.size()-MAX_REACHES;
        var removed=new java.util.HashSet<Long>();
        if(overflow>0) {
            nextPrepared.values().stream().sorted(Comparator.comparingDouble(distance).reversed())
                    .limit(overflow).forEach(r->removed.add(r.id()));
            for(long id:removed) {
                nextPrepared.remove(id);
                nextStates.remove(id);
                nextWarming.remove(id);
            }
        }
        var nextSnapshot=snapshot(nextPrepared,nextStates,nextWarming,observationTick,false);
        // A longer-lag reach may also need part of the old record on its next step.
        // Only extend a currently sampled head. A missing sample must remain unknown.
        if(!handoff.isEmpty()&&!preparation.reaches().isEmpty()) {
            Map<Integer,CaveRiverFloodJournal.Journal> extended=null;
            for(var reach:preparation.reaches()) {
                var saved=dormant.get(reach.id());
                if(saved==null||saved.lastAdvancedTick()!=observationTick-CaveRiverFloodJournal.SAMPLE_TICKS
                        ||nextWarming.contains(reach.id())||!nextPrepared.containsKey(reach.id()))continue;
                int head=reach.source().headCell();
                var prior=handoff.get(head);
                var current=(extended==null?journals:extended).get(head);
                if(prior==null||current==null||prior.coveredUntil()!=observationTick)continue;
                long from=Math.max(0,observationTick-reach.evidence().routing().lagTicks());
                if(from>=current.firstTick()||prior.firstTick()>=current.firstTick())continue;
                if(extended==null)extended=new LinkedHashMap<>(journals);
                extended.put(head,CaveRiverFloodJournal.observe(CaveRiverFloodJournal.retainFrom(prior,from),
                        observationTick,current.runs().getLast().rainLevel()));
            }
            if(extended!=null)journals=Map.copyOf(extended);
        }
        for(long id:removed)if(states.containsKey(id)&&!warming.contains(id))dormant.put(id,states.get(id));
        nextPrepared.keySet().forEach(dormant::remove);
        prepared.clear();prepared.putAll(nextPrepared);states.clear();states.putAll(nextStates);
        warming.clear();warming.addAll(nextWarming);pendingChunks.remove(chunk);
        if(!removed.isEmpty())preparedChunks.values().removeIf(ids->!java.util.Collections.disjoint(ids,removed));
        var ids=preparation.reaches().stream().map(PreparedReach::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
        if(java.util.Collections.disjoint(ids,removed))remember(chunk,ids);
        published.set(nextSnapshot);return true;
    }

    /** Server thread: releases a failed job without publishing partial geometry. */
    public synchronized boolean cancel(Ticket ticket) {
        if(ticket==null||closed||!ticket.world().equals(world)||ticket.generation()!=generation)return false;
        long chunk=chunk(ticket.minX(),ticket.minZ());
        if(!ticket.equals(pendingChunks.get(chunk)))return false;
        pendingChunks.remove(chunk);return true;
    }

    /** Uniform input for previews and the legacy weather fallback. */
    public synchronized Snapshot observe(long sampleTick,double rainLevel) {
        CaveRiverFloodJournal.quantize(rainLevel);
        return observe(sampleTick,head->rainLevel);
    }

    /** Sample once per distinct head. Publish nothing until every source and stage has validated. */
    public synchronized Snapshot observe(long sampleTick,IntToDoubleFunction rainAtHead) {
        open();
        if(sampleTick<observationTick||sampleTick%CaveRiverFloodJournal.SAMPLE_TICKS!=0
                ||sampled&&sampleTick==observationTick||rainAtHead==null)
            throw new IllegalArgumentException("invalid cave flood sample");
        boolean gap=sampleTick!=observationTick+(sampled?CaveRiverFloodJournal.SAMPLE_TICKS:0);
        var maxLag=new LinkedHashMap<Integer,Integer>();
        for(var reach:prepared.values())
            maxLag.merge(reach.source().headCell(),reach.evidence().routing().lagTicks(),Math::max);
        var nextJournals=new LinkedHashMap<Integer,CaveRiverFloodJournal.Journal>();
        for(int head:maxLag.keySet()) {
            var prior=journals.get(head);
            if(gap||prior==null||prior.coveredUntil()!=sampleTick)prior=CaveRiverFloodJournal.Journal.empty();
            nextJournals.put(head,CaveRiverFloodJournal.observe(prior,sampleTick,rainAtHead.applyAsDouble(head)));
        }
        var nextStates=new LinkedHashMap<>(states);
        var nextWarming=new java.util.HashSet<>(warming);
        for(var reach:prepared.values()) {
            var state=states.get(reach.id());
            var journal=nextJournals.get(reach.source().headCell());
            if(gap||!historyCovered(journal,reach.evidence().routing(),state.lastAdvancedTick(),sampleTick)) {
                state=CaveRiverFloodState.emptyAt(sampleTick);
                nextWarming.add(reach.id());
            } else if(state.lastAdvancedTick()<sampleTick) {
                state=advance(reach,state,sampleTick,journal).state();
                nextWarming.remove(reach.id());
            }
            nextStates.put(reach.id(),state);
        }
        nextJournals.replaceAll((head,journal)->CaveRiverFloodJournal.retainFrom(journal,
                Math.max(0,sampleTick-maxLag.get(head))));
        var nextSnapshot=snapshot(prepared,nextStates,nextWarming,sampleTick,false);
        handoff=!gap&&!dormant.isEmpty()?journals:Map.of();
        journals=Map.copyOf(nextJournals);
        states.clear();states.putAll(nextStates);warming.clear();warming.addAll(nextWarming);
        observationTick=sampleTick;sampled=true;published.set(nextSnapshot);
        if(gap&&!reportedGap) {
            reportedGap=true;
            System.getLogger(CaveRiverFloodRuntime.class.getName()).log(System.Logger.Level.WARNING,
                    "Missing cave flood weather in {0} at tick {1}. Restarting warm-up.",world.dimension(),sampleTick);
        }
        return nextSnapshot;
    }

    /** Server-thread coordinator only. Never query the terrain cache from a tick. */
    synchronized PreparedReach preparedReach(long id){return prepared.get(id);}

    synchronized boolean raining(int head) {
        var journal=journals.get(head);
        return journal!=null&&journal.runs().getLast().rainQ()>0;
    }

    /** Any thread: immutable, discovery-free current view. */
    public Snapshot snapshot(){return published.get();}

    /** Server thread: complete persistence state, including not-yet-prepared restored reaches. */
    public synchronized Persisted persisted(){
        var stable=new LinkedHashMap<>(dormant);
        for(var entry:states.entrySet())if(!warming.contains(entry.getKey()))stable.put(entry.getKey(),entry.getValue());
        return new Persisted(journals,stable);
    }

    /** Server thread: invalidates pending jobs and clears every model-derived reference. */
    public synchronized void close() {
        if(closed)return;closed=true;pendingChunks.clear();preparedChunks.clear();prepared.clear();states.clear();warming.clear();
        dormant.clear();journals=Map.of();handoff=Map.of();
        published.set(new Snapshot(world,generation,observationTick,true,Map.of()));
    }

    private static CaveRiverFloodState.Advance advance(PreparedReach reach,CaveRiverFloodState.ReachState state,
                                                        long toTick,CaveRiverFloodJournal.Journal journal) {
        validate(reach,state);
        return CaveRiverFloodState.advance(reach.evidence().routing(),reach.source(),journal,state,toTick);
    }
    private static void validate(PreparedReach reach,CaveRiverFloodState.ReachState state) {
        if(state.storage()>reach.evidence().routing().capacity())
            throw new IllegalArgumentException("restored flood storage exceeds prepared reach capacity");
    }
    private Snapshot snapshot(Map<Long,PreparedReach> prepared,
                              Map<Long,CaveRiverFloodState.ReachState> states,
                              java.util.Set<Long> warming,long tick,boolean closed) {
        var views=new LinkedHashMap<Long,ReachView>();
        prepared.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry->{
            var state=states.get(entry.getKey());
            var previous=published.get().reaches().get(entry.getKey());
            var stage=previous!=null&&previous.storage()==state.storage()?previous.stage()
                    :CaveRiverFloodStage.of(entry.getValue().evidence(),new CaveRiverFloodRouting.State(state.storage()));
            views.put(entry.getKey(),new ReachView(entry.getKey(),state.storage(),state.lastAdvancedTick(),
                    warming.contains(entry.getKey()),stage));
        });
        return new Snapshot(world,generation,tick,closed,views);
    }
    private static boolean historyCovered(CaveRiverFloodJournal.Journal journal,CaveRiverFloodRouting.Reach reach,
                                          long fromTick,long toTick) {
        long sourceFrom=Math.max(0,fromTick-reach.lagTicks()),sourceTo=Math.max(0,toTick-reach.lagTicks());
        return sourceFrom==sourceTo||!journal.runs().isEmpty()
                &&sourceFrom>=journal.firstTick()&&sourceTo<=journal.coveredUntil();
    }
    private void remember(long chunk,Set<Long> ids) {
        preparedChunks.put(chunk,ids);
        while(preparedChunks.size()>MAX_PREPARED_CHUNKS)preparedChunks.remove(preparedChunks.keySet().iterator().next());
    }
    private void open(){if(closed)throw new IllegalStateException("flood runtime is closed");}
    private static long chunk(int minX,int minZ){return (long)Math.floorDiv(minX,16)<<32^(Math.floorDiv(minZ,16)&0xffffffffL);}
}
