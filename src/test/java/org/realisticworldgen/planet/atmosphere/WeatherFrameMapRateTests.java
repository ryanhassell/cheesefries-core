package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WeatherFrameMapRateTests {
    @Test void everyRateByteKeepsItsExactDecodedValue() {
        byte[] data = new byte[256 * WeatherFrame.CELL_BYTES];
        for (int i = 0; i < 256; i++) data[i * WeatherFrame.CELL_BYTES + WeatherFrame.Field.PRECIP.offset] = (byte) i;
        var frame = new WeatherFrame(1, 100, 847, 0, 0, 16, 16, 16, 16, 1024,
                PlanetConfig.Topology.BOUNDED, 0, 0, 0, data, new CellRec[0], new SysRec[0], 0);
        for (int i = 0; i < 256; i++)
            assertEquals(Float.floatToRawIntBits(FrameQuantizer.logValue(i, FrameQuantizer.RATE_X0)),
                    Float.floatToRawIntBits(frame.value(i, WeatherFrame.Field.PRECIP)));
    }
}
