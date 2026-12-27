package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceClockTests {
    @Test void seasonMovesOnlyAirEvenAtWrappedPolesAndWithAnOffsetSun() {
        var model=AtmosTestPlanets.wrapped();
        boolean warmer=false,colder=false,lit=false,dark=false,distinctWind=false;
        for(double z:new double[]{-4095.75,-3600.5,3600.5,4095.75}) {
            for(long weather:new long[]{-1,28L*Year.TICKS_A_DAY,28L*Year.TICKS_A_DAY+12_000}) {
                long season=-18L*Year.TICKS_A_DAY;
                var raw=SurfaceMicroclimate.sampleWithSunOffset(model,-321.5,z,weather,6_000,.65,.4);
                assertEquals(raw,SurfaceMicroclimate.sampleAtSeason(model,-321.5,z,weather,6_000,weather,.65,.4));
                var actual=SurfaceMicroclimate.sampleAtSeason(model,-321.5,z,weather,6_000,season,.65,.4);
                var annual=SurfaceMicroclimate.sample(model,-321.5,z,Year.TICKS+season,.65,.4);
                assertEquals(annual.airCelsius(),actual.airCelsius());
                assertEquals(raw.surfaceCelsius()-raw.airCelsius(),actual.surfaceCelsius()-actual.airCelsius(),1e-11);
                assertEquals(raw.windMetresPerSecond(),actual.windMetresPerSecond());
                assertEquals(raw.shortwaveWattsPerSquareMetre(),actual.shortwaveWattsPerSquareMetre());
                assertEquals(raw.wetness(),actual.wetness());
                assertEquals(raw.skyView(),actual.skyView());
                assertEquals(raw.nearbyWater(),actual.nearbyWater());
                warmer|=actual.airCelsius()>raw.airCelsius()+10;
                colder|=actual.airCelsius()<raw.airCelsius()-10;
                lit|=actual.shortwaveWattsPerSquareMetre()>100;
                dark|=actual.shortwaveWattsPerSquareMetre()==0;
                distinctWind|=annual.windMetresPerSecond()!=actual.windMetresPerSecond();
            }
        }
        assertTrue(warmer&&colder);
        assertTrue(lit&&dark);
        assertTrue(distinctWind);
    }
}
