package org.realisticworldgen.planet;

/** Pure ownership decision for one sampled surface-snow position. */
public final class SurfaceSnowProjection {
    public enum Observed {AIR,WEATHER_SNOW,OTHER}
    public enum Action {NONE,PLACE,SET_LAYERS,REMOVE}
    public record Decision(Action action,boolean ownAfter,int layersAfter) {}
    private SurfaceSnowProjection() {}

    public static Decision decide(boolean owned,Observed observed,int observedLayers,int targetLayers,boolean supported) {
        if(observed==null||observedLayers<0||observedLayers>8||targetLayers<0||targetLayers>8)
            throw new IllegalArgumentException("invalid snow projection");
        if(owned) {
            if(observed!=Observed.WEATHER_SNOW)return new Decision(Action.NONE,false,0);
            if(targetLayers==0)return new Decision(Action.REMOVE,false,0);
            return new Decision(observedLayers==targetLayers?Action.NONE:Action.SET_LAYERS,true,targetLayers);
        }
        if(observed==Observed.AIR&&supported&&targetLayers>0)return new Decision(Action.PLACE,true,targetLayers);
        return new Decision(Action.NONE,false,0);
    }

    // ---- P3-7: the projection invariant on a LEDGER level --------------------------------------------------------

    /** The ledger slice length in ticks; a LEDGER snowpack cursor is always a multiple of it. */
    public static final long SLICE_TICKS=1_200L;
    /** At most this many slices lie between the snowpack cursor and the tick being shown (closed ones plus the open one). */
    public static final int MAX_PROJECTED_SLICES=2;
    /** One closed ledger slice as the snowpack will commit it: its end tick and its precipitation and mean temperature. */
    public record ClosedStep(long toTick,PlanetSnowpackCheckpoint.Day day) {}
    /** The closed slice that starts at a tick, or null while the ledger has not closed it. Same data the commit reads. */
    @FunctionalInterface public interface ClosedSlices {ClosedStep closed(long fromTick);}
    /** Precipitation and mean temperature of the still open remainder {@code [from, to)}, or null when nothing is known. */
    @FunctionalInterface public interface OpenRemainder {PlanetSnowpackCheckpoint.Day open(long fromTick,long toTick);}
    /**
     * @param state       the pack state with every closed slice and the open remainder applied (read-only, never committed)
     * @param sweMm       snow water equivalent that fell inside the projected span
     * @param throughTick the tick the state is projected to (the cursor when nothing was projected)
     * @param closedSlices how many closed slices were applied exactly as the commit applies them
     * @param exact       false when the cursor lags more than {@link #MAX_PROJECTED_SLICES} slices (or is not slice aligned):
     *                    the pack state is returned unchanged and the water appears when the snowpack commits it
     */
    public record Projected(SurfaceSnowBudget.State state,double sweMm,long throughTick,int closedSlices,boolean exact) {}

    /**
     * Design 5.5: at most two slices are projected, and each slice commit moves exactly that mass from the projection into
     * the pack. A closed slice is applied through the same {@link SurfaceSnowBudget#advance} step with the same
     * {@link PlanetSnowpackCheckpoint.Day} the commit reads, so at the tick a slice commits the projection and the pack agree
     * to the last bit; only the open remainder is an estimate, and it is empty at a slice edge.
     */
    public static Projected ledger(SurfaceSnowBudget.Policy policy,SurfaceSnowBudget.State physical,long now,
                                   ClosedSlices closed,OpenRemainder open) {
        if(policy==null||physical==null||closed==null||open==null||now<0)
            throw new IllegalArgumentException("invalid ledger projection input");
        long cursor=physical.nextWeatherTick();
        if(now<=cursor)return new Projected(physical,0,cursor,0,true);
        if(cursor%SLICE_TICKS!=0||now-cursor>MAX_PROJECTED_SLICES*SLICE_TICKS)
            return new Projected(physical,0,cursor,0,false);
        var state=physical;long at=cursor;double swe=0;int steps=0;
        while(steps<MAX_PROJECTED_SLICES&&at<now) {
            var step=closed.closed(at);
            if(step==null||step.toTick()<=at||step.toTick()>now)break;
            state=SurfaceSnowBudget.advance(policy,state,step.toTick(),step.day().precipitation(),step.day().meanSurfaceCelsius()).state();
            swe+=step.day().precipitation().snowWaterEquivalentMm();at=step.toTick();steps++;
        }
        if(at<now) {
            var rest=open.open(at,now);
            if(rest!=null) {
                state=SurfaceSnowBudget.advance(policy,state,now,rest.precipitation(),rest.meanSurfaceCelsius()).state();
                swe+=rest.precipitation().snowWaterEquivalentMm();at=now;
            }
        }
        return new Projected(state,swe,at,steps,true);
    }
}
