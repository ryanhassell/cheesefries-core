package org.realisticworldgen.planet;

import java.util.*;

/** Pure ownership ledger for vanilla flowing water descended from authored backwater source cells. */
public final class CaveRiverBackwaterFlowOwnership {
    public enum Observed {AIR,FLOWING_WATER,SOURCE_WATER,OTHER}
    public enum Operation {REMOVE_OWNED_FLOW}
    public record Edge(CaveRiverStages.Cell from,CaveRiverStages.Cell to) {}
    public record Graph(Set<CaveRiverStages.Cell> sources,List<Edge> edges) {
        public Graph {sources=Set.copyOf(sources);edges=List.copyOf(edges);if(sources.isEmpty())throw new IllegalArgumentException("flow graph has no staged source");var reached=new HashSet<>(sources);for(var edge:edges){
            Objects.requireNonNull(edge);if(!reached.contains(edge.from)||sources.contains(edge.to)||!adjacentDownhill(edge.from,edge.to)||!reached.add(edge.to))throw new IllegalArgumentException("flow graph must be an ordered, unique downhill tree");}}
        public Set<CaveRiverStages.Cell> flowCells(){var out=new HashSet<CaveRiverStages.Cell>();for(var edge:edges)out.add(edge.to);return Set.copyOf(out);}
    }
    public record Snapshot(CaveRiverBackwaterState.Authority authority,Set<CaveRiverStages.Cell> generatedFlow,
                           Set<CaveRiverStages.Cell> externalTombstones) {
        public Snapshot {Objects.requireNonNull(authority);generatedFlow=Set.copyOf(generatedFlow);externalTombstones=Set.copyOf(externalTombstones);
            if(!Collections.disjoint(generatedFlow,externalTombstones))throw new IllegalArgumentException("flow ownership overlaps external tombstones");}
    }
    /** Zero identifies a source-only body. Flow ownership must always name a surveyed graph. */
    public record Ledger(long graphFingerprint,Snapshot snapshot) {
        public Ledger {
            if(snapshot==null||graphFingerprint==0&&(!snapshot.generatedFlow().isEmpty()
                    ||!snapshot.externalTombstones().isEmpty()))
                throw new IllegalArgumentException("flow without graph authority");
        }

        public static Ledger none(CaveRiverBackwaterState.Authority authority) {
            return new Ledger(0,new Snapshot(authority,Set.of(),Set.of()));
        }

        public static Ledger bind(CaveRiverStages.Body body,Graph graph,Snapshot held) {
            validate(body,graph,held.authority());
            validateSnapshot(graph,held);
            var destinations=graph.flowCells();
            for(var stage:body.stages())for(var cell:stage.cells())
                if(destinations.contains(cell))throw new IllegalArgumentException("flow overlaps source geometry");
            return new Ledger(fingerprint(graph),held);
        }

        public void verify(CaveRiverStages.Body body,Graph graph) {
            if(graphFingerprint==0) {
                if(graph!=null)throw new IllegalArgumentException("missing saved flow graph");
            } else if(graph==null||!equals(bind(body,graph,snapshot))) {
                throw new IllegalArgumentException("flow graph changed");
            }
        }
    }

    private static long fingerprint(Graph graph) {
        var order=Comparator.comparingInt(CaveRiverStages.Cell::x)
                .thenComparingInt(CaveRiverStages.Cell::y).thenComparingInt(CaveRiverStages.Cell::z);
        long hash=Noise.mix(graph.sources().size());
        for(var root:graph.sources().stream().sorted(order).toList())hash=mix(hash,root);
        hash=Noise.mix(hash^graph.edges().size());
        // The forest is parent-before-child. Sibling iteration order carries no authority.
        for(var edge:graph.edges().stream().sorted(Comparator.comparing(Edge::to,order)).toList())
            hash=mix(mix(hash,edge.from()),edge.to());
        return hash==0?1:hash;
    }

    private static long mix(long hash,CaveRiverStages.Cell cell) {
        return Noise.mix(Noise.mix(Noise.mix(hash^cell.x())^cell.y())^cell.z());
    }

    public record Action(Operation operation,CaveRiverStages.Cell cell) {}
    public record Plan(Snapshot next,List<Action> actions) {}
    private CaveRiverBackwaterFlowOwnership() {}

    public static Snapshot empty(CaveRiverStages.Body body,Graph graph,CaveRiverBackwaterState.Authority authority){validate(body,graph,authority);return new Snapshot(authority,Set.of(),Set.of());}

    /** Claims only a proven vanilla propagation edge. A generic block-state callback is insufficient provenance. */
    public static Snapshot propagated(CaveRiverStages.Body body,Graph graph,Snapshot held,Set<CaveRiverStages.Cell> activeSources,
                                      Edge event,Observed before,Observed after,Set<Long> loadedChunks){
        validate(body,graph,held.authority);validateSnapshot(graph,held);validateActive(graph,activeSources);if(before!=Observed.AIR||after!=Observed.FLOWING_WATER||!graph.edges.contains(event))return held;
        if(!loadedChunks.contains(chunk(event.from))||!loadedChunks.contains(chunk(event.to))||held.externalTombstones.contains(event.to))return held;
        if(!activeSources.contains(event.from)&&!held.generatedFlow.contains(event.from))return held;
        var owned=new HashSet<>(held.generatedFlow);owned.add(event.to);return new Snapshot(held.authority,owned,held.externalTombstones);
    }

    /** Any mutation not carrying the owned-propagation token permanently relinquishes this cell for the authority. */
    public static Snapshot externalMutation(CaveRiverStages.Body body,Graph graph,Snapshot held,CaveRiverStages.Cell cell){
        validate(body,graph,held.authority);validateSnapshot(graph,held);if(!graph.flowCells().contains(cell))return held;var owned=new HashSet<>(held.generatedFlow);owned.remove(cell);var tombstones=new HashSet<>(held.externalTombstones);tombstones.add(cell);return new Snapshot(held.authority,owned,tombstones);
    }

    /** Recession removes only reachable-ledger flow in already-loaded chunks. It never changes source ownership. */
    public static Plan recede(CaveRiverStages.Body body,Graph graph,Snapshot held,Set<CaveRiverStages.Cell> activeSources,
                              Set<Long> loadedChunks,Map<CaveRiverStages.Cell,Observed> observed){
        validate(body,graph,held.authority);validateSnapshot(graph,held);validateActive(graph,activeSources);var reachable=new HashSet<>(activeSources);for(var edge:graph.edges)if(reachable.contains(edge.from)&&!held.externalTombstones.contains(edge.to))reachable.add(edge.to);
        var owned=new HashSet<>(held.generatedFlow);var tombstones=new HashSet<>(held.externalTombstones);var actions=new ArrayList<Action>();
        for(var cell:held.generatedFlow)if(!reachable.contains(cell)&&loadedChunks.contains(chunk(cell))){var seen=observed.get(cell);if(seen==null)throw new IllegalArgumentException("missing observation for "+cell);owned.remove(cell);if(seen==Observed.FLOWING_WATER)actions.add(new Action(Operation.REMOVE_OWNED_FLOW,cell));else tombstones.add(cell);}
        actions.sort(Comparator.comparingInt((Action a)->a.cell.y()).thenComparingInt(a->a.cell.x()).thenComparingInt(a->a.cell.z()));return new Plan(new Snapshot(held.authority,owned,tombstones),List.copyOf(actions));
    }
    private static boolean adjacentDownhill(CaveRiverStages.Cell a,CaveRiverStages.Cell b){return Math.abs((long)a.x()-b.x())+Math.abs((long)a.y()-b.y())+Math.abs((long)a.z()-b.z())==1&&b.y()<=a.y();}
    private static long chunk(CaveRiverStages.Cell c){return(long)Math.floorDiv(c.x(),16)<<32^(Math.floorDiv(c.z(),16)&0xffffffffL);}
    private static void validateSnapshot(Graph graph,Snapshot held){var flow=graph.flowCells();if(!flow.containsAll(held.generatedFlow)||!flow.containsAll(held.externalTombstones))throw new IllegalArgumentException("flow snapshot left bounded graph");}
    private static void validateActive(Graph graph,Set<CaveRiverStages.Cell> active){if(!graph.sources.containsAll(active))throw new IllegalArgumentException("active source left graph roots");}
    private static void validate(CaveRiverStages.Body body,Graph graph,CaveRiverBackwaterState.Authority authority){Objects.requireNonNull(body);Objects.requireNonNull(graph);if(authority.bodyId()!=body.id()||authority.geometryFingerprint()!=CaveRiverBackwaterState.geometryFingerprint(body))throw new IllegalArgumentException("flow authority mismatch");var geometry=new HashSet<CaveRiverStages.Cell>();for(var stage:body.stages())geometry.addAll(stage.cells());if(!geometry.containsAll(graph.sources))throw new IllegalArgumentException("flow source outside staged geometry");}
}
