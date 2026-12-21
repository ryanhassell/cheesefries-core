package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodRestoreTests {
    private static final CaveRiverFloodRuntime.WorldKey WORLD =
            new CaveRiverFloodRuntime.WorldKey("realisticworldgen:test", 847, 1);

    private static CaveRiverFloodRuntime.PreparedReach reach(long id, int head, int lag) {
        int x = id == 7 ? 0 : 16;
        var layer = List.of(new CaveRiverRoutedReaches.Cell(x, 11, 0),
                new CaveRiverRoutedReaches.Cell(x + 1, 11, 0));
        var control = new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,
                x + 2, 10, 0, 1, false, List.of(1, 2));
        var route = new CaveRiverFloodRouting.Reach(id, 1, head, 0, 10, 2400, lag, List.of(2), control);
        var evidence = new CaveRiverRoutedReaches.Evidence(1, 2, 3, 4, head, control,
                List.of(layer), List.of(List.of(), List.of()), route);
        return new CaveRiverFloodRuntime.PreparedReach(evidence,
                new CaveRiverFloodForcing.Source(head, 1800, 1800, 10, false));
    }

    private static void install(CaveRiverFloodRuntime run, CaveRiverFloodRuntime.PreparedReach r) {
        var ticket = run.requestChunk(r.id() == 7 ? 0 : 16, 0).orElseThrow();
        assertTrue(run.publish(new CaveRiverFloodRuntime.Preparation(ticket, List.of(r))));
    }

    private static CaveRiverFloodRuntime saved(CaveRiverFloodRuntime.PreparedReach a,
                                                CaveRiverFloodRuntime.PreparedReach b) {
        var run = new CaveRiverFloodRuntime(WORLD, 1, 400, CaveRiverFloodRuntime.Persisted.empty());
        install(run, a);
        install(run, b);
        for (int tick = 400; tick <= 520; tick += 40) run.observe(tick, tick == 480 ? 1 : 0);
        assertEquals(2, run.persisted().reaches().size());
        return run;
    }

    @Test void sharedHeadRestoredOneSampleApartKeepsDelayedStorm() {
        var a = reach(7, 5, 60);
        var b = reach(8, 5, 60);
        var direct = saved(a, b);
        var saved = direct.persisted();
        var expected = direct.observe(560, 0).reaches();
        assertTrue(expected.get(8L).storage() > 0);
        for (var first : List.of(a, b)) {
            var resumed = new CaveRiverFloodRuntime(WORLD, 2, 520, saved);
            install(resumed, first);
            resumed.observe(560, 0);
            install(resumed, first == a ? b : a);
            assertEquals(expected, resumed.snapshot().reaches());
        }
    }

    @Test void shorterRouteCannotTrimTheNextDelayedIntervalOrTheNextSave() {
        var a = reach(7, 5, 0);
        var b = reach(8, 5, 60);
        var direct = saved(a, b);
        var resumed = new CaveRiverFloodRuntime(WORLD, 2, 520, direct.persisted());
        install(resumed, a);
        direct.observe(560, .237);
        resumed.observe(560, .237);
        install(resumed, b);
        assertEquals(direct.persisted(), resumed.persisted());
        var again = new CaveRiverFloodRuntime(WORLD, 3, 560, resumed.persisted());
        install(again, b);
        install(again, a);
        for (int t = 600; t <= 800; t += 40) {
            var expected = direct.observe(t, 0).reaches();
            assertEquals(expected, resumed.observe(t, 0).reaches());
            assertEquals(expected, again.observe(t, 0).reaches());
            assertEquals(direct.persisted(), again.persisted());
        }
    }

    @Test void aDifferentHeadCanFinishItsLastKnownIntervalButCannotBorrowRain() {
        var a = reach(7, 5, 0);
        var b = reach(8, 6, 60);
        var direct = saved(a, b);
        var resumed = new CaveRiverFloodRuntime(WORLD, 2, 520, direct.persisted());
        install(resumed, a);
        resumed.observe(560, head -> {
            assertEquals(5, head);
            return 1;
        });
        install(resumed, b);
        assertEquals(direct.observe(560, 1).reaches(), resumed.snapshot().reaches());
        assertFalse(resumed.persisted().journals().containsKey(6));
        assertTrue(resumed.observe(600, 0).reaches().get(8L).warming());
        assertFalse(resumed.persisted().reaches().containsKey(8L));
    }

    @Test void aMissedSampleCannotResurrectTheSavedStorm() {
        var a = reach(7, 5, 60);
        var b = reach(8, 5, 60);
        var resumed = new CaveRiverFloodRuntime(WORLD, 2, 520, saved(a, b).persisted());
        install(resumed, a);
        resumed.observe(600, 0);
        install(resumed, b);
        assertTrue(resumed.snapshot().reaches().get(8L).warming());
        assertEquals(0, resumed.snapshot().reaches().get(8L).storage());
        assertTrue(resumed.persisted().reaches().isEmpty());
    }

    @Test void aFailedObservationKeepsThePriorWindowButASecondCommitExpiresIt() {
        var a = reach(7, 5, 60);
        var b = reach(8, 5, 60);
        var saved = saved(a, b).persisted();
        for (boolean second : List.of(false, true)) {
            var resumed = new CaveRiverFloodRuntime(WORLD, 2, 520, saved);
            install(resumed, a);
            resumed.observe(560, 0);
            var before = resumed.persisted();
            assertThrows(IllegalArgumentException.class, () -> resumed.observe(600, head -> Double.NaN));
            assertEquals(before, resumed.persisted());
            if (second) resumed.observe(600, 0);
            install(resumed, b);
            assertEquals(second, resumed.snapshot().reaches().get(8L).warming());
            assertEquals(!second, resumed.persisted().reaches().containsKey(8L));
        }
    }
}
