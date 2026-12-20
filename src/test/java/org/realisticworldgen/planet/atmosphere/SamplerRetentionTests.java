package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.SamplerTestFrames.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class SamplerRetentionTests {
    private static WeatherFrame frame(int step) {
        return new Grid(16, 512).all(PRECIP, .008)
                .cell(storm(11, 10, 0, 6, -8), .02).frame(step, 847);
    }

    private static void assertReleased(WeatherSampler.Pairing pair) {
        assertNull(pair.a, "idle worker retained first weather frame");
        assertNull(pair.b, "idle worker retained second weather frame");
    }

    @Test void allQueryPathsDropFramesEvenWhenOutputThrows() {
        var a = frame(1);
        var b = frame(2);
        var ctx = WeatherSampler.context();
        WeatherSampler.sample(a, b, 0, 65, 0, 63, a.tick, null);
        assertReleased(ctx);
        WeatherSampler.vortices(a, b, 0, 0, 5000, a.tick, new ArrayList<>());
        assertReleased(ctx);
        WeatherSampler.systems(a, b, 0, 0, 5000, a.tick, new ArrayList<>());
        assertReleased(ctx);
        var out = new ArrayList<CellView>() {
            @Override public boolean add(CellView v) { throw new IllegalStateException("closed consumer"); }
        };
        assertThrows(IllegalStateException.class, () -> WeatherSampler.cells(a, b, 0, 0, 5000, a.tick, out));
        assertReleased(ctx);
        WeatherSampler.cells(a, b, 0, 0, 5000, a.tick, new ArrayList<>());
        assertReleased(ctx);
    }

    @Test void flashCacheReleasesEvenOnEmptyPairAndReplaysTheSameEvents() throws Exception {
        var generator = WeatherSampler.context().flashes;
        var field = FlashGenerator.class.getDeclaredField("pairing");
        field.setAccessible(true);
        var pairing = (WeatherSampler.Pairing) field.get(generator);
        var events = new ArrayList<FlashEvent>();
        var a = frame(1);
        var b = frame(2);
        WeatherSampler.flashes(a, b, 0, 0, Double.POSITIVE_INFINITY, a.tick, a.tick + 1200, events);
        assertFalse(events.isEmpty());
        var first = List.copyOf(events);
        assertReleased(pairing);
        var dry = new Grid(16, 512).frame(1, 847);
        WeatherSampler.flashes(dry, null, 0, 0, 5000, a.tick, a.tick + 1200, events);
        assertTrue(events.isEmpty());
        assertReleased(pairing);
        WeatherSampler.flashes(a, b, 0, 0, Double.POSITIVE_INFINITY, a.tick, a.tick + 1200, events);
        assertEquals(first, events);
        assertReleased(pairing);
    }

    @Test void nestedConsumersDoNotChangeOrReleaseTheOuterPair() {
        var a = frame(1);
        var b = frame(2);
        var dry = new Grid(16, 512).frame(1, 847);
        var ctx = WeatherSampler.context();
        var cells = new ArrayList<CellView>() {
            @Override public boolean add(CellView v) {
                WeatherSampler.sample(dry, null, 0, 65, 0, 63, a.tick, null);
                assertSame(a, ctx.a);
                assertSame(b, ctx.b);
                return super.add(v);
            }
        };
        WeatherSampler.cells(a, b, 0, 0, 5000, a.tick, cells);
        assertEquals(1, cells.size());
        assertReleased(ctx);

        var expected = new ArrayList<FlashEvent>();
        var nested = new ArrayList<FlashEvent>() {
            @Override public boolean add(FlashEvent event) {
                WeatherSampler.flashes(dry, null, 0, 0, 5000, 0, 1200, new ArrayList<>());
                return super.add(event);
            }
        };
        WeatherSampler.flashes(a, b, 0, 0, Double.POSITIVE_INFINITY, a.tick, a.tick + 1200, expected);
        WeatherSampler.flashes(a, b, 0, 0, Double.POSITIVE_INFINITY, a.tick, a.tick + 1200, nested);
        assertFalse(expected.isEmpty());
        assertEquals(expected, nested);
    }

    @Test void verticalSamplesReuseIndexButSameTimeReplacementInvalidatesIt() {
        var a = frame(1);
        var b = frame(2);
        var ctx = WeatherSampler.context();
        var s = new WeatherSample();
        WeatherSampler.sample(a, b, 10, 65, 0, 63, a.tick, s);
        var index = ctx.bucketStart;
        long stamp = ctx.stamp;
        assertTrue(s.rainIntensity > .05);
        for (int y = -64; y < 576; y++) {
            WeatherSampler.sample(a, b, 10, y, 0, 63, a.tick, s);
            assertSame(index, ctx.bucketStart);
            assertEquals(stamp, ctx.stamp);
        }
        var dry = new Grid(16, 512);
        WeatherSampler.sample(dry.frame(1, 847), dry.frame(2, 847), 10, 65, 0, 63, a.tick, s);
        assertEquals(0, s.rainIntensity);
        assertNotSame(index, ctx.bucketStart);
        WeatherSampler.sample(a, b, 10, 65, 0, 63, a.tick, s);
        assertTrue(s.rainIntensity > .05);
    }
}
