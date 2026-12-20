package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PrecipitationRouter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RetryPrecipitationTests {
    private static LedgerView.StepRecord step(long seq, long start, int[] cells, float rain, float snow) {
        return new LedgerView.StepRecord(seq, start, start + 100, cells,
                cells.length == 0 ? new float[0] : new float[]{rain},
                cells.length == 0 ? new float[0] : new float[]{snow});
    }

    private static LedgerView view(int end, List<LedgerView.Gap> gaps, LedgerView.StepRecord... steps) {
        var store = new LedgerSliceStore(1, 1);
        store.add(0, 1, 2);
        if (end >= 1200) assertNotNull(store.close(end));
        int[] watched = steps.length == 0 ? new int[0] : steps[steps.length - 1].cells();
        return new LedgerView(1, Long.MIN_VALUE, 1, 1, end, store.retained(), store.openSnapshot(),
                steps, watched, gaps, new LedgerView.Counters(0, 0, 0, 0, 0, 0));
    }

    @Test
    void retryWaterStaysAfterTheRestartEvenWhenReloadLostTheGapDiagnostics() {
        for (int[] cells : List.of(new int[0], new int[]{0})) {
            var rain = step(0, 900, cells, 1, 0);
            var snow = step(1, 1000, cells, 0, 2);
            var dry = step(2, 1100, cells, 0, 0);
            for (var v : List.of(view(1100, List.of(), rain, snow), view(1200, List.of(), rain, snow, dry))) {
                long now = v.ledgerTick();
                var router = PrecipitationRouter.ledgerFromZero(847);
                router.bind(v);
                assertEquals(CellPrecipitation.DRY, router.interval(0, 0, 900, now));
                var expected = new CellPrecipitation(1, 2, true, cells.length != 0);
                assertEquals(expected, router.interval(0, 900, now, now));
                assertEquals(expected, router.interval(0, 0, now, now));
                assertFalse(v.interval(0, 900, now + 1).complete());
                if (cells.length != 0) {
                    assertEquals(new CellPrecipitation(1, 0, true, true), v.interval(0, 900, 1000));
                    assertEquals(new CellPrecipitation(0, 2, true, true), v.interval(0, 1000, 1100));
                    if (now == 1200) assertEquals(CellPrecipitation.DRY, v.interval(0, 1100, now));
                }
            }
        }
    }

    @Test
    void declaredDryPrefixStillCountsAfterTheRingExpires() {
        var v = view(1200, List.of(new LedgerView.Gap(0, 900, "failed step")));
        assertEquals(CellPrecipitation.DRY, v.interval(0, 0, 900));
        assertEquals(new CellPrecipitation(.5, 1, true, false), v.interval(0, 900, 1050));
        assertEquals(new CellPrecipitation(1, 2, true, false), v.interval(0, 0, 1200));
    }

    @Test
    void aLateWatchOrAnEvictedFirstRecordDoesNotProveAnEarlierDryInterval() {
        var late = step(11, 1100, new int[]{0}, 0, 0);
        var v = view(1200, List.of(), late);
        assertEquals(new CellPrecipitation(.25, .5, true, false), v.interval(0, 0, 300));
    }

    @Test
    void earlierSlicesMergedIntoADayKeepTheirWater() {
        var day = view(24000, List.of(), step(0, 1300, new int[0], 0, 0));
        assertEquals(new CellPrecipitation(.05, .1, true, false), day.interval(0, 0, 1200));
    }
}
