package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.LedgerSliceStore;

import java.util.concurrent.ForkJoinPool;

import static org.junit.jupiter.api.Assertions.*;

class CanopyRunoffProfileTests {
    @Test void emptyCanopySkipsColdTerrainButWetAndDrainingCellsMatchFullProfiles() throws Exception {
        var config=new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var model=new PlanetModel(1,config,ignored->{},true,true);
        var grid=AtmosGrid.of(config);
        var wind=ModelCanopyForcing.prevailingWind(model);
        var rain=PhysicalPrecipitationEvents.climatologyPolicy();
        var policy=ModelCanopyForcing.ledgerPolicyId(model.fingerprint(),89,rain,wind);
        var authority=new FullFieldCanopyRunoffDay.Authority("surface-river-canopy-v1",model.fingerprint(),policy);
        int n=config.cells();
        var ledger=new LedgerSliceStore(n,grid.count());
        var empty=new FullFieldCanopyWater.State(authority.checkpointSource(),0,new double[n]);
        var dry=ledger.close(1200);
        try(var pool=new ForkJoinPool(1)) {
            var erosion=model.fineErosion();
            long before=erosion.tilesComputed()+erosion.tilesLoaded();
            var first=CanopyPreparedSliceCoordinator.captureSlice(authority.sourceId(),model.fingerprint(),89,
                model,grid,rain,wind,dry,empty);
            var dryResult=CanopyPreparedSliceCoordinator.prepareAsync(first,pool).get().prepared();
            assertEquals(n,dryResult.budgetCount());
            assertEquals(before,erosion.tilesComputed()+erosion.tilesLoaded(),"empty slice read cold terrain");

            var full=ModelCanopyForcing.buildLedgerAsync(model,89,rain,wind,pool).get();
            var adapter=new WeatherRunoffAdapter(model);
            var reference=FullFieldCanopyRunoffSlice.prepare(adapter,authority,0,1200,empty,full.slice(dry,grid));
            assertArrayEquals(FullFieldCanopyRunoffSlice.encode(reference.checkpoint()),
                FullFieldCanopyRunoffSlice.encode(dryResult.checkpoint()));

            int draining=-1,raining=-1;
            for(int i=0;i<n;i++)if(full.profile(i).annualCover()>.25) {
                if(draining<0)draining=i;
                else {raining=i;break;}
            }
            assertTrue(raining>=0,"fixture requires two vegetated cells");
            double[] held=new double[n];
            held[draining]=.12;
            var previous=new FullFieldCanopyWater.State(authority.checkpointSource(),1200,held);
            ledger.add(raining,4,0);
            ledger.add((raining+1)%n,0,2);
            var mixed=ledger.close(2400);
            var request=CanopyPreparedSliceCoordinator.captureSlice(authority.sourceId(),model.fingerprint(),89,
                model,grid,rain,wind,mixed,previous);
            var actual=CanopyPreparedSliceCoordinator.prepareAsync(request,pool).get().prepared();
            var expected=FullFieldCanopyRunoffSlice.prepare(adapter,authority,1200,1200,previous,full.slice(mixed,grid));
            assertTrue(expected.nextCanopyState().retainedMm(draining)>0);
            assertTrue(expected.nextCanopyState().retainedMm(draining)<held[draining]);
            assertTrue(expected.nextCanopyState().retainedMm(raining)>0);
            assertArrayEquals(FullFieldCanopyRunoffSlice.encode(expected.checkpoint()),
                FullFieldCanopyRunoffSlice.encode(actual.checkpoint()));
            assertEquals(expected.canopy().throughfallMm(),actual.canopy().throughfallMm());
            assertEquals(expected.canopy().evaporationMm(),actual.canopy().evaporationMm());
            for(int i=0;i<n;i++)
                assertEquals(expected.canopy().runoffReplacement(i),actual.canopy().runoffReplacement(i));
        }
    }
}
