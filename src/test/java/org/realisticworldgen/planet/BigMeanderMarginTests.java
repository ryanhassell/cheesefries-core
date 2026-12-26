package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BigMeanderMarginTests {
    @Test
    void nearestFloorDistanceAndBestAsymmetricBankCanComeFromDifferentSegments() {
        var floor=new BigMeanders.Floor(new double[]{-40,40,40,40,-40},new double[]{0,0,0,10,10},
                new double[]{2,2,2,18,18},new double[]{1,1,1,9,9},24,8);
        var axis=new BigMeanders.OwnedAxis(new double[]{20,30},new double[]{3,3},25,3,9);
        var obstacles=new BigMeanders.Obstacle[]{
                new BigMeanders.Obstacle(4,new double[]{-40,40},new double[]{6,6},true,false),
                new BigMeanders.Obstacle(6,new double[]{-40,40},new double[]{-13,-13},false,true)};
        // An opaque corridor forces the original independent margin and distance scans.
        var separate=new BigMeanders.Corridor() {
            public double margin(double x,double z) {return floor.margin(x,z);}
            public double distance(double x,double z) {return floor.distance(x,z);}
        };
        var actual=domain(floor,axis,obstacles);
        var expected=domain(separate,axis,obstacles);
        assertEquals(1,actual.margin(0,1.5));
        assertEquals(1,actual.margin(25,3));
        assertEquals(-1,actual.margin(300,300));
        for(int i=-96;i<=96;i++) for(int j=-40;j<=64;j++) {
            double x=i*.5,z=j*.5;
            check(expected,actual,x,z);
            if(i%16==0)check(expected,actual,Math.nextDown(x),Math.nextUp(z));
            if(j%8==0)check(expected,actual,x+.17,z-.13);
        }
    }

    private static BigMeanders.Domain domain(BigMeanders.Corridor floor,BigMeanders.OwnedAxis axis,
                                             BigMeanders.Obstacle[] obstacles) {
        return new BigMeanders.Domain(floor,new BigMeanders.OwnedAxis[]{axis},obstacles,-40,0,-40,10,6,1,1);
    }

    private static void check(BigMeanders.Domain expected,BigMeanders.Domain actual,double x,double z) {
        assertEquals(Double.doubleToRawLongBits(expected.margin(x,z)),Double.doubleToRawLongBits(actual.margin(x,z)),
                ()->"bank clearance at "+x+","+z);
    }
}
