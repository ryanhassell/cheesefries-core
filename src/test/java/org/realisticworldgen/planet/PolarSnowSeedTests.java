package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PolarSnowSeedTests {
    private static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();

    private static SurfaceSnowBudget.State seed(PlanetModel model,int cell,long tick) {
        var grid=model.grid;
        double[] block=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        var empty=SurfaceSnowBudget.initial(model.fingerprint(),303,cell,POLICY,tick);
        return SurfaceSnowClimatology.seed(POLICY,empty,AtmosphereInputs.annualRainMm(model.moisture(cell)),
                t->SurfaceMicroclimate.sample(model,block[0],block[1],t,0,0).surfaceCelsius());
    }

    private static final PlanetConfig POLAR=new PlanetConfig(4096,32,8,.55,.25,.45,63,
            PlanetConfig.Topology.WRAPPED,true,.25,0);

    @Test void missingHistoryUsesTheSamePolarSnowAtTheSameYearPhase() throws IOException {
        // The current dry polar site (-704,-1728) still resolves three layers without hitting the cap.
        assertPhase(new PlanetModel(841,POLAR),74,4*Year.TICKS_A_DAY,3);
    }

    @Test void preShelfPolarSnowKeepsItsThreeLayers() throws IOException {
        var legacy=new PlanetModel(847,POLAR,s->{},RiverFormOptions.PRODUCTION,false);
        assertPhase(legacy,123,4*Year.TICKS_A_DAY,3);
    }

    @Test void wetterPolarSitePacksFullyThroughSouthernWinter() throws IOException {
        // The lower upwind ridge on new 847 worlds removes the rain shadow at (1472,-1600).
        var model=new PlanetModel(847,POLAR);
        assertPhase(model,123,4*Year.TICKS_A_DAY,8);
        // Southern midwinter coincides with northern midsummer.
        assertPhase(model,123,(long)(Year.SUMMER*Year.TICKS),8);
    }

    private static void assertPhase(PlanetModel model,int cell,long tick,int layers) throws IOException {
        assertTrue(model.grid.latitude(cell)<-.74 && model.height(cell)>63);
        var grid=model.grid;
        double[] block=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        var ground=model.column((int)block[0],(int)block[1]);
        assertTrue(ground.height()>63 && ground.water()==Double.NEGATIVE_INFINITY);
        assertTrue(SurfaceMicroclimate.sample(model,block[0],block[1],tick,0,0).surfaceCelsius()<0);
        var first=seed(model,cell,tick);
        var next=seed(model,cell,tick+Year.TICKS);
        double depth=SurfaceSnowVisualLedger.depthMetresFor(first);
        assertTrue(depth>=layers*.125);
        if(layers<8)assertTrue(depth<(layers+1)*.125);
        assertEquals(layers,SurfaceSnowVisualLedger.layersFor(first));
        assertEquals(tick,first.nextWeatherTick());
        assertEquals(SurfaceSnowVisualLedger.layersFor(first),SurfaceSnowVisualLedger.layersFor(next));
        assertEquals(first.storedSweMm(),next.storedSweMm());
        assertEquals(first.bulkDensityKgM3(),next.bulkDensityKgM3());
        assertEquals(first.coldContentMJPerM2(),next.coldContentMJPerM2());
        assertEquals(first.sourceIdentity(),next.sourceIdentity());
        assertEquals(tick+Year.TICKS,next.nextWeatherTick());

        var source=new PlanetSnowpackCheckpoint.Source(model.fingerprint(),303,POLICY.id(),model.grid.count);
        var snapshot=PlanetSnowpackCheckpoint.fromStates(source,next.nextWeatherTick(),Map.of(cell,next));
        var restored=PlanetSnowpackCheckpoint.decode(PlanetSnowpackCheckpoint.encode(snapshot));
        assertEquals(layers,SurfaceSnowVisualLedger.layersFor(restored.state(cell)));
        assertEquals(snapshot.state(cell),restored.state(cell));
        assertEquals(next.nextWeatherTick(),restored.nextWeatherTick());
    }

    @Test void spinUpKeepsTheTimeOfDayAndTheFirstYearsTemperatureSamples() {
        long phase=Year.TICKS-1200;
        for(int year:new int[]{0,1,7}) {
            long cursor=year*Year.TICKS+phase;
            int[] calls={0};
            var empty=SurfaceSnowBudget.initial(847,303,1,POLICY,cursor);
            var pack=SurfaceSnowClimatology.seed(POLICY,empty,320,t->{
                long step=SurfaceSnowClimatology.STEP_DAYS*Year.TICKS_A_DAY;
                long start=phase+4*Year.TICKS-SurfaceSnowClimatology.SPINUP_DAYS*Year.TICKS_A_DAY;
                assertEquals(start+step*calls[0]+step/2,t);
                calls[0]++;
                return -10;
            });
            assertEquals(SurfaceSnowClimatology.SPINUP_DAYS/SurfaceSnowClimatology.STEP_DAYS,calls[0]);
            assertEquals(cursor,pack.nextWeatherTick());
        }
    }
}
