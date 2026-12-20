package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A persistent, server-owned clock for deterministic local weather catalogs.
 *
 * <p>There are deliberately three different times here. The observed day clock is Minecraft's
 * {@code ServerLevel.getDefaultClockTime()}, and therefore supplies the same season that {@link Year} displays. The
 * monotonic clock is the level game time, which keeps weather moving while the daylight cycle is stopped and tells a
 * command or sleep jump apart from normal progress. The weather cursor is an elapsed, monotonic count of accepted weather
 * ticks: game time under a frozen daylight cycle, and proved day-time progress otherwise. Only that last cursor may
 * consume precipitation.</p>
 *
 * <p>Weather time is game time, plus any day-time jump that the day clock performs. A normal observation has equal positive
 * changes in day time and game time. A stationary day clock (a frozen daylight cycle) still accrues game time, so weather
 * keeps moving and commanded events expire. A forward day-time jump, such as sleeping or {@code /time add}, accrues its
 * whole day-time change as backlog, capped at one year ({@link Year#TICKS}); that backlog drains in bounded pieces, so one
 * night is about ten catch-up calls and a year-long skip is one year of catch-up work. A backward jump ({@code /time set}
 * into the past) is a rewind: the observed anchor moves back, but no weather time is inferred for that interval. Accrued
 * work is never replayed or discarded, so an annual water event is neither duplicated nor lost. The model sun is phased
 * from the observed day clock through {@link #sunOffsetTicks}, so it matches the drawn sun even after a discontinuity has
 * separated the weather cursor from the day clock.</p>
 *
 * <p>The state retains integer weather ticks rather than repeatedly adding fractional seconds. Catalog seconds are derived
 * from a rational number of seconds per {@link Year#TICKS}, so save/reload and split advancement cannot accumulate annual
 * rounding drift. This pure clock does not evolve a storm; the Fabric-side {@code WeatherClockService} owns persistence
 * and is currently consumed by surface-river routing.</p>
 */
public final class WeatherClock {
    /** Version salt for stable policy identities. Change it when the persisted meaning changes. */
    private static final long POLICY_VERSION=0x5745415448455231L;

    /**
     * Exact time mapping and bounded-work policy.
     *
     * @param catalogSecondsNumerator numerator of catalog seconds in one game year
     * @param catalogSecondsDenominator denominator of catalog seconds in one game year
     * @param catalogPhaseOffsetTicks catalog phase at {@link Year} phase zero, in game-year ticks
     * @param maxProcessTicks maximum accrued weather ticks one call may process
     */
    public record Policy(long catalogSecondsNumerator,long catalogSecondsDenominator,
                         long catalogPhaseOffsetTicks,long maxProcessTicks) {
        public Policy {
            if(catalogSecondsNumerator<=0||catalogSecondsDenominator<=0
                    ||catalogPhaseOffsetTicks<0||catalogPhaseOffsetTicks>=Year.TICKS
                    ||maxProcessTicks<=0||maxProcessTicks>Year.TICKS)
                throw new IllegalArgumentException("invalid weather clock policy");
        }

        /**
         * The existing physical-precipitation year, aligned to the shared season clock.
         *
         * <p>{@link PhysicalPrecipitationEvents#seasonalTemperature} has its northern winter minimum at catalog phase zero,
         * while {@link Year} phase zero is the turn of spring. Advancing the catalog by one eighth of a year puts its
         * spring midpoint, summer maximum, autumn midpoint and winter minimum at Year's four named season centres. This
         * explicit offset avoids silently calling the two old phase conventions aligned.</p>
         */
        public static Policy climatology(long maxProcessTicks) {
            return new Policy(365L*86_400L,1,Year.TICKS/8,maxProcessTicks);
        }

        /** Stable identity of every policy field; cache sizes and runtime state are absent. */
        public long id() {
            long id=mix(POLICY_VERSION,catalogSecondsNumerator);
            id=mix(id,catalogSecondsDenominator);id=mix(id,catalogPhaseOffsetTicks);
            return mix(id,maxProcessTicks);
        }

        public double catalogYearSeconds() {
            return catalogSecondsNumerator/(double)catalogSecondsDenominator;
        }

        /** Exact phase tick corresponding to a Year phase tick. */
        public long catalogPhaseTick(long yearPhaseTick) {
            if(yearPhaseTick<0||yearPhaseTick>=Year.TICKS)
                throw new IllegalArgumentException("year phase tick outside year");
            return Math.floorMod(yearPhaseTick+catalogPhaseOffsetTicks,Year.TICKS);
        }

        /** Catalog seconds at a local catalog tick. The persisted cursor itself never uses this floating representation. */
        public double catalogSeconds(long localCatalogTick) {
            if(localCatalogTick<0||localCatalogTick>Year.TICKS)
                throw new IllegalArgumentException("catalog tick outside year");
            return localCatalogTick/(double)Year.TICKS*catalogYearSeconds();
        }
    }

    /** Stable save identity. A changed world, dimension, model or explicit model generation cannot inherit this clock. */
    public record Source(long worldInstanceId,long dimensionInstanceId,long modelFingerprint,long modelGeneration) {
        public Source {
            if(modelGeneration<0)throw new IllegalArgumentException("negative weather model generation");
        }
    }

    /**
     * Persistable state. {@code targetWeatherTick-processedWeatherTick} is conserved backlog; it is never discarded by a
     * work cap, daylight freeze or observed-clock reanchor.
     */
    public record State(long policyId,Source source,long lastObservedDayTick,long lastMonotonicGameTick,
                        long targetWeatherTick,long processedWeatherTick,long reanchors) {
        public State {
            Objects.requireNonNull(source);
            if(lastMonotonicGameTick<0||targetWeatherTick<0||processedWeatherTick<0
                    ||processedWeatherTick>targetWeatherTick||reanchors<0)
                throw new IllegalArgumentException("invalid weather clock state");
        }
        public long pendingTicks(){return targetWeatherTick-processedWeatherTick;}
    }

    /**
     * Why the latest observed clocks did or did not accrue new physical-weather time. {@code FROZEN}: the day clock advanced
     * no more than game time, including a stopped daylight cycle; game time is accrued. {@code JUMPED}: a forward day-time
     * discontinuity (sleep, {@code /time add}, forward {@code /time set}), whose day-time change is accrued up to one year.
     * {@code REANCHORED}: a backward day-time change, or a policy or source reset; nothing is accrued.
     */
    public enum Observation {UNCHANGED,NORMAL,FROZEN,JUMPED,REANCHORED}

    /** Largest forward day-time change that one observation accrues as weather time: one catalog year. */
    public static final long MAX_FORWARD_ACCRUAL_TICKS=Year.TICKS;

    /**
     * One half-open part of an advance, never crossing a catalog-year boundary. Local catalog ticks are in
     * {@code [0, Year.TICKS]}, where an end equal to {@code Year.TICKS} is the exact end of {@code cycle}.
     */
    public record Window(long cycle,long startWeatherTick,long endWeatherTick,
                         long startCatalogTick,long endCatalogTick,
                         double startCatalogSeconds,double endCatalogSeconds) {
        public Window {
            if(cycle<0||startWeatherTick<0||endWeatherTick<=startWeatherTick
                    ||startCatalogTick<0||startCatalogTick>=Year.TICKS
                    ||endCatalogTick<=startCatalogTick||endCatalogTick>Year.TICKS
                    ||!Double.isFinite(startCatalogSeconds)||!Double.isFinite(endCatalogSeconds)
                    ||endCatalogSeconds<=startCatalogSeconds)
                throw new IllegalArgumentException("invalid weather clock window");
        }
        public long ticks(){return endWeatherTick-startWeatherTick;}
    }

    public record Result(State state,Observation observation,long accruedTicks,long processedTicks,
                         List<Window> windows) {
        public Result {
            Objects.requireNonNull(state);Objects.requireNonNull(observation);windows=List.copyOf(windows);
            if(accruedTicks<0||processedTicks<0||processedTicks>state.targetWeatherTick())
                throw new IllegalArgumentException("invalid weather clock result");
            long sum=0;for(var window:windows)sum=Math.addExact(sum,window.ticks());
            if(sum!=processedTicks)throw new IllegalArgumentException("weather windows differ from processed ticks");
        }
    }

    private WeatherClock() {}

    /**
     * Starts at the observed Year phase without claiming precipitation before the service existed. The cycle number starts
     * locally; subsequent identity comes from the persisted state, not from the raw day-clock value.
     */
    public static State initial(Policy policy,Source source,long observedDayTick,long monotonicGameTick) {
        Objects.requireNonNull(policy);Objects.requireNonNull(source);
        if(monotonicGameTick<0)throw new IllegalArgumentException("negative monotonic game tick");
        long phase=Math.floorMod(observedDayTick,Year.TICKS);
        return new State(policy.id(),source,observedDayTick,monotonicGameTick,phase,phase,0);
    }

    /**
     * Observes the two server clocks and accrues weather time: game time while the day clock is no faster than game time
     * (FROZEN, which includes a stopped daylight cycle), the whole forward day-time change when the day clock jumps ahead of
     * game time (JUMPED, at most one year, drained as backlog), and nothing for a backward jump, which re-anchors.
     * Drains at most the policy work cap.
     * Calls with no new observation still drain existing backlog. A lower monotonic clock is a source/reload mismatch and
     * is rejected rather than reanchored.
     */
    public static Result advance(Policy policy,Source source,State before,
                                 long observedDayTick,long monotonicGameTick) {
        Objects.requireNonNull(policy);Objects.requireNonNull(source);Objects.requireNonNull(before);
        validate(policy,source,before);
        if(monotonicGameTick<before.lastMonotonicGameTick())
            throw new IllegalArgumentException("monotonic game clock moved backward");

        long gameDelta=monotonicGameTick-before.lastMonotonicGameTick();
        long dayDelta=observedDayTick-before.lastObservedDayTick();
        long target=before.targetWeatherTick(),reanchors=before.reanchors(),accrued=0;
        Observation observation;
        if(gameDelta==0&&dayDelta==0)observation=Observation.UNCHANGED;
        else if(observedDayTick<before.lastObservedDayTick()) {
            // A rewind is never replayed; the anchor moves back and the model sun follows through sunOffsetTicks.
            reanchors=add(reanchors,1,"weather reanchor counter overflow");
            observation=Observation.REANCHORED;
        } else if(dayDelta>=0&&dayDelta<=gameDelta) {
            // Equal progress is normal. A smaller or zero day-time change is a stalled or stopped daylight cycle, and
            // game time keeps the weather running.
            accrued=gameDelta;
            observation=dayDelta==gameDelta?Observation.NORMAL:Observation.FROZEN;
        } else {
            // A forward jump (sleep, /time add, forward /time set) carries the whole day-time change, including this
            // interval's game ticks. One observation accrues at most one catalog year; the rest is a bounded discontinuity.
            // Direction was checked before using the delta. A negative difference here
            // is a forward jump larger than Long.MAX_VALUE, necessarily above the cap.
            accrued=dayDelta<0?MAX_FORWARD_ACCRUAL_TICKS:Math.min(dayDelta,MAX_FORWARD_ACCRUAL_TICKS);
            observation=Observation.JUMPED;
        }
        target=add(target,accrued,"weather target overflow");

        long pending=target-before.processedWeatherTick();
        long processed=Math.min(pending,policy.maxProcessTicks());
        long end=add(before.processedWeatherTick(),processed,"weather cursor overflow");
        var windows=split(policy,before.processedWeatherTick(),end);
        var state=new State(policy.id(),source,observedDayTick,monotonicGameTick,target,end,reanchors);
        return new Result(state,observation,accrued,processed,windows);
    }

    /**
     * Offset that phases the model sun from the weather cursor: {@code sunDay = floorMod(weatherTick + offset, TICKS_A_DAY)}.
     * It is the observed day clock minus the target cursor, modulo one day, so the sun at the target equals the drawn sun.
     * It stays zero until a discontinuity separates the day clock from the weather cursor.
     */
    public static long sunOffsetTicks(State state) {
        Objects.requireNonNull(state);
        long day=Math.floorMod(state.lastObservedDayTick(),Year.TICKS_A_DAY);
        long target=Math.floorMod(state.targetWeatherTick(),Year.TICKS_A_DAY);
        return Math.floorMod(day-target,Year.TICKS_A_DAY);
    }

    static List<Window> split(Policy policy,long startWeatherTick,long endWeatherTick) {
        if(startWeatherTick<0||endWeatherTick<startWeatherTick)
            throw new IllegalArgumentException("invalid weather interval");
        var windows=new ArrayList<Window>(2);long cursor=startWeatherTick;
        while(cursor<endWeatherTick) {
            long baseCycle=Math.floorDiv(cursor,Year.TICKS),basePhase=Math.floorMod(cursor,Year.TICKS);
            long shifted=basePhase+policy.catalogPhaseOffsetTicks();
            long cycle=add(baseCycle,shifted/Year.TICKS,"weather cycle overflow");
            long local=shifted%Year.TICKS;
            long ticks=Math.min(endWeatherTick-cursor,Year.TICKS-local);
            long localEnd=local+ticks,next=cursor+ticks;
            windows.add(new Window(cycle,cursor,next,local,localEnd,
                policy.catalogSeconds(local),policy.catalogSeconds(localEnd)));
            cursor=next;
        }
        return List.copyOf(windows);
    }

    private static void validate(Policy policy,Source source,State state) {
        if(state.policyId()!=policy.id())throw new IllegalArgumentException("weather policy differs from saved state");
        if(!state.source().equals(source))throw new IllegalArgumentException("weather source differs from saved state");
    }
    private static long add(long a,long b,String message) {
        try{return Math.addExact(a,b);}catch(ArithmeticException e){throw new IllegalArgumentException(message,e);}
    }
    private static long mix(long a,long b){return Noise.mix(a^b);}
}
