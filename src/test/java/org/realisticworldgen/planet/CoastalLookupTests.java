package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.PlanetConfig.Topology.*;

class CoastalLookupTests {
    private static final int SIDE=4096;
    private static PlanetModel planet(long seed,PlanetConfig.Topology topology) {
        return new PlanetModel(seed,config(topology));
    }

    private static PlanetConfig config(PlanetConfig.Topology topology) {
        return new PlanetConfig(SIDE,32,8,.55,.25,.45,63,topology,true,.25,0);
    }

    private static void sameClimate(PlanetModel model,int x,int z,int copyX,int copyZ) {
        var grid=model.grid;
        assertEquals(grid.cellAt(x,z),grid.cellAt(copyX,copyZ));
        var a=grid.facePoint(x,z);
        var b=grid.facePoint(copyX,copyZ);
        assertEquals(model.regionalTemperature(a.face(),a.u(),a.v()),
                model.regionalTemperature(b.face(),b.u(),b.v()),1e-12);
        assertEquals(Glaciers.temperature(model,x,z,63),Glaciers.temperature(model,copyX,copyZ,63),1e-12);
        assertEquals(model.regionalMoisture(a.face(),a.u(),a.v()),
                model.regionalMoisture(b.face(),b.u(),b.v()),1e-12);
        var surface=WeatherSampler.surfaceOf(model);
        assertEquals(AtmosphereInputs.annualRainMm(surface.groundMoisture(x,z)),
                AtmosphereInputs.annualRainMm(surface.groundMoisture(copyX,copyZ)));
        assertEquals(surface.nearbyWater(x,z),surface.nearbyWater(copyX,copyZ));
    }

    @Test void wrappedShoreKeepsItsThermalBandAcrossBothSeams() {
        var model=planet(847,WRAPPED);
        var shore=model.column(64,847);
        assertEquals(shore,model.column(64,847-SIDE));
        assertTrue(shore.height()>63&&shore.height()<64);
        var eco=model.ecoregions();
        var local=eco.at(64,847,shore);
        assertEquals(Ecoregions.Zone.COOL_PLAINS,local.zone());
        for(int turn:new int[]{-2,-1,1,2}) {
            int z=847+turn*SIDE;
            sameClimate(model,64,847,64,z);
            var copy=eco.at(64,z,shore);
            assertEquals(local.band(),copy.band());
            assertEquals(local.zone(),copy.zone());
        }
    }

    @Test void firstColumnAcrossSeamKeepsHemisphereWithoutReversingTheGradient() {
        checkSeam(planet(-852,WRAPPED),586);
    }

    @Test void preShelfRecoveryKeepsOriginalSeamAspect() {
        checkSeam(new PlanetModel(-848,config(WRAPPED),s->{},RiverFormOptions.PRODUCTION,false),192);
    }

    private static void checkSeam(PlanetModel model,int x) {
        // Both rows descend toward +z. Only the hemisphere changes at the seam.
        assertTrue(seamAspect(model,x,2047,-2049)<-.9);
        assertTrue(seamAspect(model,x,-2048,2048)>.9);
    }

    private static double seamAspect(PlanetModel model,int x,int z,int copyZ) {
        var slope=model.column(x,z);
        assertEquals(slope,model.column(x,copyZ));
        // Check the terrain direction independently of the climate lookup.
        double dx=model.column(x+8,z).height()-model.column(x-8,z).height();
        double dz=model.column(x,z+8).height()-model.column(x,z-8).height();
        assertTrue(-dz>16*.09); // Steeper than the full-strength aspect grade across the stencil.
        assertTrue(-dz>.9*Math.hypot(dx,dz));
        var eco=model.ecoregions();
        var local=eco.at(x,z,slope);
        var copy=eco.at(x,copyZ,slope);
        assertEquals(local.aspect(),copy.aspect(),1e-12);
        assertEquals(local.band(),copy.band());
        assertEquals(local.zone(),copy.zone());
        sameClimate(model,x,z,x,copyZ);
        return local.aspect();
    }

    @Test void rotatedCubeShoreReadsTheSameClimate() {
        var model=planet(847,CUBE);
        sameClimate(model,4095,-1984,2112,-4096);
    }

    @Test void boundedLatitudeDoesNotRepeatAtTheEdge() {
        var model=planet(847,BOUNDED);
        double v=1.125;
        double noise=PlanetModel.fieldNoise(model.config,847+17,0,.25,v,2.8);
        assertEquals(.9-1.9*v+noise*.9*.25,model.regionalTemperature(0,.25,v),1e-12);
    }
}
