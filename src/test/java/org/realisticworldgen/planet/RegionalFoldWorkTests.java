package org.realisticworldgen.planet;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegionalFoldWorkTests {
    private static void same(double expected,double actual) {
        assertEquals(Double.doubleToRawLongBits(expected),Double.doubleToRawLongBits(actual));
    }

    @Test void planeMatchesTheZeroHeightSliceIncludingLatticeBoundaries() {
        double[] edge={-1048576,-19.25,Math.nextDown(-1.),-1,Math.nextUp(-1.),-Double.MIN_VALUE,
                -0.,0.,Double.MIN_VALUE,Math.nextDown(1.),1,Math.nextUp(1.),65536.5,1048576};
        var random=new SplittableRandom(847);
        for(double x:edge) for(double z:edge) {
            long seed=random.nextLong();
            same(Noise.value(seed,x,0,z),Noise.plane(seed,x,z));
        }
        for(int i=0;i<8192;i++) {
            long seed=random.nextLong();
            double x=random.nextDouble(-1048576,1048576),z=random.nextDouble(-1048576,1048576);
            same(Noise.value(seed,x,0,z),Noise.plane(seed,x,z));
        }
    }

    @Test void transformUsesTheStrikeProfileExceptOnThePeriodicPlane() throws ReflectiveOperationException {
        long seed=-8017371772679740918L;
        var fold=RegionalTerrain.class.getDeclaredMethod("fold",int.class,int.class,double.class,double.class,double.class);
        fold.setAccessible(true);
        for(var topology:PlanetConfig.Topology.values()) {
            var config=new PlanetConfig(4096,32,12,.7,1,.45,63,topology,true);
            var grid=new PlanetGrid(config);
            var plates=new PlateSystem(seed,config);
            var terrain=new RegionalTerrain(seed,grid,plates,new short[grid.count],new float[grid.count],null);
            int tested=0;
            for(int i=0;i<plates.edges().size();i++) {
                var edge=plates.edges().get(i);
                if(edge.type()!=PlateSystem.Boundary.TRANSFORM) continue;
                Vec3 delta=plates.plates().get(edge.b()).center().add(plates.plates().get(edge.a()).center().scale(-1));
                if(topology==PlanetConfig.Topology.WRAPPED)
                    delta=new Vec3(delta.x()-2*Math.rint(delta.x()/2),0,delta.z()-2*Math.rint(delta.z()/2));
                Vec3 normal=delta.normalized();
                for(int face=0;face<(topology==PlanetConfig.Topology.CUBE?6:1);face++)
                    for(double u:new double[]{-1,-.45,0,.7,1}) for(double v:new double[]{-1,.23,1}) {
                        double expected=transform(seed,i,config,normal,face,u,v);
                        same(expected,(double)fold.invoke(terrain,i,face,u,v,.4));
                        tested++;
                    }
            }
            assertTrue(tested>0,topology.name());
        }
    }

    private static double transform(long seed,int edge,PlanetConfig config,Vec3 normal,int face,double u,double v) {
        double warp=RegionalTerrain.field(seed+edge*71L,config,face,u,v,1200)*.65;
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            double modes=config.side()/720.,minor=config.side()/430.;
            double across=(Math.rint(normal.x()*modes)*u+Math.rint(normal.z()*modes)*v)*360;
            double other=(Math.rint(normal.x()*minor)*u+Math.rint(normal.z()*minor)*v)*215;
            double folded=.5+.5*Math.cos((across/720+warp+Noise.unit(seed+edge)*9)*Math.PI*2);
            double subsidiary=.5+.5*Math.cos((other/430+warp*.6)*Math.PI*2);
            double broken=1-Math.abs(RegionalTerrain.field(seed+edge*71L+401,config,face,u,v,900));
            return -((Math.pow(folded,1.4)*.78+subsidiary*.22-.25)*(.55+.45*broken))*.20;
        }
        double across,along;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var direction=CubeProjection.direction(face,u,v);
            var tangent=normal.cross(Math.abs(normal.y())<.8?new Vec3(0,1,0):new Vec3(1,0,0)).normalized();
            across=direction.dot(normal)*config.side()/2;
            along=direction.dot(tangent)*config.side()/2;
        } else {
            across=(u*normal.x()+v*normal.z())*config.side()/2;
            along=(-u*normal.z()+v*normal.x())*config.side()/2;
        }
        double vergence=Noise.unit(seed+edge*71L+457)<.5?-1:1;
        double ridge=RegionalTerrain.crest(seed+edge*71L+601,across/520+warp,along/6400,RegionalTerrain.CREST_BAR,vergence);
        return -(ridge-RegionalTerrain.CREST_MEAN)/(1-RegionalTerrain.CREST_MEAN)*.20;
    }
}
