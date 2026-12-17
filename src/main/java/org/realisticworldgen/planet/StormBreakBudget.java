package org.realisticworldgen.planet;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * The destructive-break budget of one level (V1 2.3 kept by SEVERE-VORTICES-V2 4.4): a per-second token bucket
 * ({@code storm_block_budget}), at most {@link StormDamagePolicy#BREAKS_PER_TICK} breaks per tick and at most
 * {@link StormDamagePolicy#BREAKS_PER_TORNADO} breaks in one tornado's life, keyed by tornado id and forgotten once the
 * tornado has not been seen for {@link StormDamagePolicy#BREAK_COUNTER_FORGET_TICKS}.
 */
public final class StormBreakBudget {
    private double tokens;
    private int thisTick;
    private final Map<Long, long[]> perTornado = new HashMap<>(); // {breaks so far, tick last seen}

    /** Starts a tick: refills the bucket, resets the per-tick count, marks the present tornadoes and forgets the long-gone. */
    public void tick(long now, int perSecond, Collection<Long> present) {
        tokens = Math.min(perSecond, tokens + perSecond / 20.0);
        thisTick = 0;
        for (Long id : present) perTornado.computeIfAbsent(id, k -> new long[2])[1] = now;
        Iterator<long[]> it = perTornado.values().iterator();
        while (it.hasNext()) if (now - it.next()[1] > StormDamagePolicy.BREAK_COUNTER_FORGET_TICKS) it.remove();
    }

    /** True when one more break by this tornado is within the second, the tick and the tornado's lifetime caps. */
    public boolean allow(long tornadoId) {
        return tokens >= 1 && thisTick < StormDamagePolicy.BREAKS_PER_TICK && used(tornadoId) < StormDamagePolicy.BREAKS_PER_TORNADO;
    }

    /** Records one break by this tornado. */
    public void spend(long tornadoId) {
        tokens -= 1;
        thisTick++;
        perTornado.computeIfAbsent(tornadoId, k -> new long[2])[0]++;
    }

    public int used(long tornadoId) {
        long[] e = perTornado.get(tornadoId);
        return e == null ? 0 : (int) e[0];
    }

    /** Tornadoes still counted (for the prune test). */
    public int tracked() {
        return perTornado.size();
    }
}
