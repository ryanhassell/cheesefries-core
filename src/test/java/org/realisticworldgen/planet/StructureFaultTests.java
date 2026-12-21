package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StructureFaultTests {
    @Test void faultGeometryMatchesTheOriginalFullSampleAcrossFacesAndSeams() {
        for(var topology:PlanetConfig.Topology.values()) {
            var config=new PlanetConfig(4096,32,12,.7,1,.45,63,topology,true);
            var plates=new PlateSystem(847,config);
            var weights=new double[config.plates()];
            int active=0;
            for(int face=0;face<config.faces();face++) {
                for(double u:new double[]{-1,-.96875,-.5,0,.75,.96875,1})
                    for(double v:new double[]{-1,-.96875,-.25,0,.5,.96875,1}) {
                        var field=plates.sample(face,u,v,weights);
                        int id=field.structuralEdge();
                        var fault=Structure.fault(plates,topology,face,u,v,id,field.boundary());
                        assertEquals(field.boundary(),fault.boundary());
                        if(id<0||id>=plates.edges().size()||field.boundary()==PlateSystem.Boundary.PASSIVE) {
                            assertAbsent(fault);
                            continue;
                        }
                        var edge=plates.edges().get(id);
                        var a=plates.plates().get(edge.a()).center();
                        var b=plates.plates().get(edge.b()).center();
                        double x,z;
                        if(topology==PlanetConfig.Topology.CUBE) {
                            var local=CubeProjection.localTangent(face,CubeProjection.direction(face,u,v).cross(b.subtract(a)));
                            x=local[0];z=local[1];
                        } else {
                            double nx=b.x()-a.x(),nz=b.z()-a.z();
                            if(topology==PlanetConfig.Topology.WRAPPED) {
                                nx-=2*Math.rint(nx/2);nz-=2*Math.rint(nz/2);
                            }
                            x=-nz;z=nx;
                        }
                        double length=Math.hypot(x,z);
                        if(length<1e-9){assertAbsent(fault);continue;}
                        double intensity=Noise.clamp(Math.max(Math.abs(edge.shear()),Math.abs(edge.convergence())),0,1);
                        assertEquals(id,fault.faultEdge());
                        assertEquals(x/length,fault.faultX());
                        assertEquals(z/length,fault.faultZ());
                        assertEquals(intensity,fault.faultIntensity());
                        assertEquals(intensity>0,fault.faulted());
                        active++;
                    }
            }
            assertTrue(active>0);
        }
    }

    @Test void passiveAndMissingEdgesRemainUnfaulted() {
        var config=new PlanetConfig(4096,32,12,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var plates=new PlateSystem(981,config);
        for(int id:new int[]{-1,plates.edges().size()})
            assertAbsent(Structure.fault(plates,config.topology(),0,0,0,id,PlateSystem.Boundary.TRANSFORM));
        assertAbsent(Structure.fault(plates,config.topology(),0,0,0,0,PlateSystem.Boundary.PASSIVE));
    }

    private static void assertAbsent(Structure.Fault fault) {
        assertFalse(fault.faulted());
        assertEquals(-1,fault.faultEdge());
        assertEquals(0.,fault.faultX());
        assertEquals(0.,fault.faultZ());
        assertEquals(0.,fault.faultIntensity());
    }
}
