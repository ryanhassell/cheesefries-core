package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class WeatherFrameFieldTests {
    @Test void everySignedHeightAndSurfaceDayPairKeepsItsExactFloat() {
        int n = 256;
        byte[] data = new byte[n * n * WeatherFrame.CELL_BYTES];
        for (int i = 0; i < n * n; i++) {
            int o = i * WeatherFrame.CELL_BYTES;
            data[o + H_MEAN_Y.offset] = (byte) (i >>> 8);
            data[o + H_MEAN_Y.offset + 1] = (byte) i;
            data[o + T_SURF.offset] = (byte) ~i;
            data[o + T_DAY.offset] = (byte) (i >>> 8);
        }
        var frame = new WeatherFrame(1, 100, 847, 0, 0, n, n, n, n, 1024,
                Topology.WRAPPED, 0, 0, 0, data, new CellRec[0], new SysRec[0], 0);
        for (int i = 0; i < n * n; i++) {
            float temperature = (float) FrameQuantizer.tsValue((byte) ~i, (byte) (i >>> 8));
            assertEquals(Float.floatToRawIntBits(temperature), Float.floatToRawIntBits(frame.value(i, T_SURF)));
            assertEquals(Float.floatToRawIntBits((short) i), Float.floatToRawIntBits(frame.value(i, H_MEAN_Y)));
        }
    }
}
