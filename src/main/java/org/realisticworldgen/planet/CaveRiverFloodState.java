package org.realisticworldgen.planet;

/**
 * Pure lazy-advance boundary for one persisted routed reach. It performs no discovery, world access or scheduling.
 * The caller supplies the actual Reach (and therefore its capacity), immutable forcing source and retained journal.
 */
public final class CaveRiverFloodState {
    /** Persisted state at a canonical service boundary. */
    public record ReachState(double storage,long lastAdvancedTick) {
        public ReachState {
            if(!Double.isFinite(storage)||storage<0||lastAdvancedTick<0
                    ||lastAdvancedTick%CaveRiverFloodJournal.SAMPLE_TICKS!=0)
                throw new IllegalArgumentException("invalid cave-river routed state");
        }
    }
    public record Advance(ReachState state,CaveRiverFloodRouting.Result result) {
        public Advance {if(state==null||result==null)throw new IllegalArgumentException("missing cave-river advance result");}
    }

    private CaveRiverFloodState() {}

    /**
     * Advances exactly once from the persisted canonical boundary. Delayed source time in
     * {@code [lastAdvanced-lag,toTick-lag)} must be retained by the journal. Negative source time predates world tick
     * zero and contains no event. Missing nonnegative history rejects rather than becoming clear weather.
     */
    public static Advance advance(CaveRiverFloodRouting.Reach reach,CaveRiverFloodForcing.Source source,
                                  CaveRiverFloodJournal.Journal journal,ReachState state,long toTick) {
        if(reach==null||source==null||journal==null||state==null||toTick<state.lastAdvancedTick()
                ||toTick%CaveRiverFloodJournal.SAMPLE_TICKS!=0)
            throw new IllegalArgumentException("invalid cave-river advance boundary");
        if(source.headCell()!=reach.headCell())throw new IllegalArgumentException("forcing source does not own routed head cell");
        if(state.storage()>reach.capacity())throw new IllegalArgumentException("restored storage exceeds actual reach capacity");
        if(toTick==state.lastAdvancedTick())return new Advance(state,new CaveRiverFloodRouting.Result(state.storage(),0,0,0,0));

        long sourceFrom=Math.max(0,state.lastAdvancedTick()-reach.lagTicks());
        long sourceTo=Math.max(0,toTick-reach.lagTicks());
        CaveRiverFloodHistory.History forcing;
        if(sourceFrom==sourceTo)forcing=new CaveRiverFloodHistory.History(java.util.List.of());
        else forcing=CaveRiverFloodJournal.forcingHistory(journal,source,sourceFrom,sourceTo).history();
        var routed=CaveRiverFloodHistory.advance(reach,new CaveRiverFloodRouting.State(state.storage()),forcing,
                state.lastAdvancedTick(),toTick);
        return new Advance(new ReachState(routed.storage(),toTick),routed);
    }

    /** Explicit first-activation/reset boundary. It does not claim or reconstruct weather before {@code tick}. */
    public static ReachState emptyAt(long tick){return new ReachState(0,tick);}
}
