package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class RegionalTemperatureTests {
    @Test void meltedSnowCanRefreezeOrReachTheGroundAsLiquid() {
        assertEquals(0, AtmosColumn.liquidFraction(-18, -7));
        assertFalse(AtmosColumn.sleet(-18, -7));
        assertEquals(1, AtmosColumn.liquidFraction(-10, -1));
        assertTrue(AtmosColumn.freezing(-10, -1));
        assertFalse(AtmosColumn.sleet(-10, -1));
        assertEquals(0, AtmosColumn.liquidFraction(-10, -7));
        assertTrue(AtmosColumn.sleet(-10, -7));
        assertFalse(AtmosColumn.freezing(-10, -7));
        assertEquals(1, AtmosColumn.liquidFraction(-10, 6));
        assertFalse(AtmosColumn.freezing(-10, 6));
        assertFalse(AtmosColumn.sleet(-10, 6));
    }

    @Test void pressureAndTransportFollowHemisphereAndMaritimeExposure() {
        double summer = RegionalTemperature.anomaly(.55, 5, -.65, 0, 1, 0, 0, 1);
        assertEquals(summer, RegionalTemperature.anomaly(-.55, -5, -.65, 0, 1, 0, 0, -1), 1e-6);
        assertTrue(summer > 6);
        assertTrue(RegionalTemperature.anomaly(.55, 5, -.65, 0, 0, 0, 0, 1) < summer / 2);
        assertTrue(RegionalTemperature.anomaly(.55, -5, .5, 1, 1, 1, 1, -1) < -6);
        assertTrue(RegionalTemperature.poleward(-.7, -3) > 0);
        assertTrue(RegionalTemperature.poleward(.7, -3) < 0);
        assertEquals(0, RegionalTemperature.poleward(0, 7), 1e-6);
    }

    @Test void aDryColumnCannotContributePelletsOrDoubleCountSnow() {
        var timeline = new AtmosphereTimeline();
        var eye = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        for (int i = 0; i < 6; i++) {
            var f = new SamplerTestFrames.Grid(8, 512)
                    .all(T_DAY, -5).all(T_SURF, -7).all(RH, .95).all(CLOUD_LOW, .8)
                    .all(FLAGS, 1 << WeatherFrame.FLAG_SLEET).all(RAIN_FRAC, 0)
                    .all(PRECIP, i < 3 ? .0015 : 0).frame(i, 847);
            timeline.offerWindow(i * 100, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                    FarWindow.of(f, 4, 4), new WindowCodec.Clock(i * 100, i * 100, 1))));
            var sample = timeline.advance(i * 100, eye, eye).camera();
            assertEquals(0, sample.hailMm());
            assertEquals(0, sample.freezingRain());
            assertEquals(0, sample.rain());
            assertEquals(sample.snow(), sample.sleet(), 1e-5);
            if (i == 2) assertTrue(sample.sleet() > 0);
            if (i == 5) assertEquals(0, sample.sleet());
        }
    }

    @Test void organizedCoresKeepMovingAndHaveBoundedNaturalLifetimes() {
        for (double cape : new double[] {0, 500, 1600, 4600}) {
            assertTrue(RegionalStorms.naturalLife(cape, 0) >= 12000);
            assertTrue(RegionalStorms.naturalLife(cape, 1) <= 24000);
        }
        assertEquals(1, RegionalStorms.propagation(ConvectiveCell.Kind.COMMANDED, 18, 6));
        assertEquals(1, RegionalStorms.propagation(ConvectiveCell.Kind.SUPERCELL, 0, 0));
        assertEquals(3.6, 10 * RegionalStorms.propagation(ConvectiveCell.Kind.SUPERCELL, 8, 6), 1e-5);
    }
}
