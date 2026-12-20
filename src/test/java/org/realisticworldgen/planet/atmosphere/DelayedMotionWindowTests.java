package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DelayedMotionWindowTests {
    @Test void newlyReceivedOldFrameKeepsItsOwnWindAfterSpeedChange() {
        double previous = AtmosMotion.scale();
        try {
            AtmosMotion.setPercent(100);
            var f = new SamplerTestFrames.Grid(32, 512).frame(1, 847);
            var tornado = new VortexRec(7, VortexRec.KIND_TORNADO, 1, 0, 0, 40, 0, 100, 960, 0,
                    52, 0, 300, 2700, 1800, 61, 17, 0);
            var frame = new WeatherFrame(f.step, f.tick, f.sourceId, 0, 0, 32, 32, 32, 32, 512, f.topology,
                    0, .25f, .5f, f.grid, f.cells, f.systems, new VortexRec[]{tornado}, 0);
            var near = WeatherFrame.packetWindow(frame, 16, 16);
            var clock = new WindowCodec.Clock(0, 100, 1);
            byte[] bytes = WindowCodec.encode(near, null, clock);
            AtmosMotion.setPercent(5);
            var delayed = WindowCodec.decode(bytes, near.motionScale()).near();
            assertEquals(.05, AtmosMotion.scale());
            assertEquals(.05, WindowCodec.decode(bytes).near().motionScale());
            assertEquals(1.0, delayed.motionScale());
            assertArrayEquals(bytes, WindowCodec.encode(delayed, null, clock));
            var views = new ArrayList<VortexView>();
            WeatherSampler.vortices(delayed, delayed, 0, 0, 1000, 100, views);
            var v = views.getFirst();
            assertEquals(10, v.carryX, .0001);
            var sample = WeatherSampler.sample(delayed, delayed, v.cx, 65, v.cz, 63, 100, null, new WeatherSample());
            assertEquals(10, sample.windX, .0001);
        } finally {
            AtmosMotion.set(previous);
        }
    }
}
