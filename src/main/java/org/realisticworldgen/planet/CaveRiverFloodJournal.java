package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable persisted rain observations for delayed cave-river forcing.
 *
 * <p>The journal records rain at one source cell, not runoff or flood excess. Values are quantized only for stable
 * persistence; catchment forcing remains a separate calibrated transform. Runs are half-open, contiguous sampled
 * time, and coalesced when their quantized value is equal. After advancing active reaches the runtime retains the samples needed
 * for their next delayed interval. Older missing coverage always requires warm-up.</p>
 */
public final class CaveRiverFloodJournal {
    public static final long SAMPLE_TICKS=40;
    public static final int RAIN_LEVELS=1000;

    /** Serialize-friendly half-open run of one quantized vanilla rain level. */
    public record Run(long startTick,long endTick,int rainQ) {
        public Run {
            if(startTick<0||endTick<=startTick||rainQ<0||rainQ>RAIN_LEVELS)
                throw new IllegalArgumentException("invalid cave-river weather run");
        }
        public double rainLevel(){return rainQ/(double)RAIN_LEVELS;}
    }

    /** Chronological, contiguous and maximally coalesced immutable journal state. */
    public record Journal(List<Run> runs) {
        public Journal {
            runs=List.copyOf(runs);
            Run prior=null;
            for(var run:runs) {
                if(run==null||run.startTick()%SAMPLE_TICKS!=0||run.endTick()%SAMPLE_TICKS!=0
                        ||prior!=null&&(run.startTick()!=prior.endTick()||run.rainQ()==prior.rainQ()))
                    throw new IllegalArgumentException("weather journal is gapped, overlapping, or not coalesced");
                prior=run;
            }
        }
        public static Journal empty(){return new Journal(List.of());}
        public long firstTick(){return runs.isEmpty()?-1:runs.getFirst().startTick();}
        public long coveredUntil(){return runs.isEmpty()?-1:runs.getLast().endTick();}
    }

    /** A transformed forcing history plus the exact retained interval whose dry gaps it represents. */
    public record ForcingHistory(long fromTick,long toTick,CaveRiverFloodHistory.History history) {
        public ForcingHistory {
            if(fromTick<0||toTick<fromTick||history==null)throw new IllegalArgumentException("invalid forcing history coverage");
            for(var interval:history.intervals())if(interval.startTick()<fromTick||interval.endTick()>toTick)
                throw new IllegalArgumentException("forcing interval lies outside retained coverage");
        }
    }

    private CaveRiverFloodJournal() {}

    /** Quantizes a vanilla rain level without applying a hydrologic calibration. */
    public static int quantize(double rainLevel) {
        if(!Double.isFinite(rainLevel)||rainLevel<0||rainLevel>1)
            throw new IllegalArgumentException("rain level outside [0,1]");
        return (int)Math.round(rainLevel*RAIN_LEVELS);
    }

    /** Appends one canonical observation at the exact covered boundary. Missing samples are unknown and fail closed. */
    public static Journal observe(Journal journal,long sampleTick,double rainLevel) {
        if(journal==null||sampleTick<0||sampleTick%SAMPLE_TICKS!=0)
            throw new IllegalArgumentException("rain observation is not on the 40-tick lattice");
        int rainQ=quantize(rainLevel);
        if(journal.runs().isEmpty())return new Journal(List.of(new Run(sampleTick,add(sampleTick,SAMPLE_TICKS),rainQ)));
        var last=journal.runs().getLast();
        if(sampleTick!=journal.coveredUntil())throw new IllegalArgumentException("rain observation is not contiguous");
        var result=new ArrayList<>(journal.runs());
        long end=add(sampleTick,SAMPLE_TICKS);
        if(last.rainQ()==rainQ)replaceLast(result,new Run(last.startTick(),end,rainQ));
        else result.add(new Run(sampleTick,end,rainQ));
        return new Journal(result);
    }

    /** Round back to the sample that straddles the oldest required source tick. */
    public static Journal retainFrom(Journal journal,long tick) {
        if(tick<0)throw new IllegalArgumentException("negative retention boundary");
        long first=tick-tick%SAMPLE_TICKS;
        if(journal.runs().isEmpty()||first<=journal.firstTick())return journal;
        if(first>=journal.coveredUntil())return Journal.empty();
        return new Journal(history(journal,first,journal.coveredUntil()));
    }

    /** Returns exact clipped runs in {@code [fromTick,toTick)} without altering the retained journal. */
    public static List<Run> history(Journal journal,long fromTick,long toTick) {
        if(journal==null||fromTick<0||toTick<fromTick)throw new IllegalArgumentException("invalid weather history range");
        if(fromTick==toTick)return List.of();
        if(journal.runs().isEmpty()||fromTick<journal.firstTick()||toTick>journal.coveredUntil())
            throw new IllegalArgumentException("requested weather history is not retained");
        var result=new ArrayList<Run>();
        for(var run:journal.runs()) {
            if(run.endTick()<=fromTick)continue;
            if(run.startTick()>=toTick)break;
            result.add(new Run(Math.max(fromTick,run.startTick()),Math.min(toTick,run.endTick()),run.rainQ()));
        }
        return List.copyOf(result);
    }

    /**
     * Applies the immutable source-cell response to retained rain observations. Zero-response runs remain represented
     * by this result's exact coverage and become dry gaps in {@link CaveRiverFloodHistory#advance}; no tick is omitted
     * from the requested interval. Adjacent positive runs with exactly equal transformed forcing are coalesced.
     */
    public static ForcingHistory forcingHistory(Journal journal,CaveRiverFloodForcing.Source source,
                                                long fromTick,long toTick) {
        if(source==null)throw new IllegalArgumentException("missing flood-forcing source");
        var transformed=new ArrayList<CaveRiverFloodHistory.Interval>();
        for(var run:history(journal,fromTick,toTick)) {
            double excess=CaveRiverFloodForcing.excessFlowQuantized(source,run.rainQ());
            if(excess==0)continue;
            if(!transformed.isEmpty()) {
                var prior=transformed.getLast();
                if(prior.endTick()==run.startTick()&&prior.excessFlow()==excess) {
                    transformed.set(transformed.size()-1,new CaveRiverFloodHistory.Interval(prior.startTick(),run.endTick(),excess));
                    continue;
                }
            }
            transformed.add(new CaveRiverFloodHistory.Interval(run.startTick(),run.endTick(),excess));
        }
        return new ForcingHistory(fromTick,toTick,new CaveRiverFloodHistory.History(transformed));
    }

    private static void replaceLast(ArrayList<Run> runs,Run replacement){runs.set(runs.size()-1,replacement);}
    private static long add(long tick,long delta){return Math.addExact(tick,delta);}
}
