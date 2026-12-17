package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Adjacent summit intervals along a range's best-fit axis, excluding the across-range variation. */
class VolcanoArcSpacingTests {
    record Spacing(int edge,int count,double variation,double gapRatio,double shareSigma) {}

    static List<Spacing> measure(PlanetModel model,ArcRanges ranges) {
        var chains=new TreeMap<Integer,List<Volcanoes.Edifice>>();
        for(var cone:model.volcanoes.edifices()) {
            if(!cone.major())continue;
            if(cone.setting()!=Volcanoes.Setting.ARC&&cone.setting()!=Volcanoes.Setting.ISLAND_ARC)continue;
            chains.computeIfAbsent(cone.group(),k->new ArrayList<>()).add(cone);
        }
        var results=new ArrayList<Spacing>();
        for(var entry:chains.entrySet()) {
            var chain=entry.getValue();
            int n=chain.size();
            if(n<5)continue;
            double mx=chain.stream().mapToDouble(Volcanoes.Edifice::x).average().orElseThrow();
            double mz=chain.stream().mapToDouble(Volcanoes.Edifice::z).average().orElseThrow();
            double xx=0,xz=0,zz=0;
            double[] shares=new double[n];
            for(int i=0;i<n;i++) {
                var cone=chain.get(i);
                double x=cone.x()-mx,z=cone.z()-mz;
                xx+=x*x;xz+=x*z;zz+=z*z;
                shares[i]=ranges.share(model.grid.cellAt(cone.x(),cone.z()));
            }
            double a=.5*Math.atan2(2*xz,xx-zz);
            double[] along=chain.stream().mapToDouble(e->e.x()*Math.cos(a)+e.z()*Math.sin(a)).sorted().toArray();
            double[] gaps=new double[n-1];
            for(int i=1;i<n;i++)gaps[i-1]=along[i]-along[i-1];
            Arrays.sort(gaps);
            double median=(gaps[(n-2)/2]+gaps[(n-1)/2])/2;
            double mean=(along[n-1]-along[0])/(n-1);
            results.add(new Spacing(entry.getKey(),n,sigma(gaps)/mean,gaps[n-2]/median,sigma(shares)));
        }
        return results;
    }

    private static double sigma(double[] values) {
        double mean=Arrays.stream(values).average().orElseThrow();
        return Math.sqrt(Arrays.stream(values).map(x->(x-mean)*(x-mean)).average().orElseThrow());
    }

    @Test void arcsHaveGroupsGapsAndAcrossRangeVariation() {
        for(var size:List.of(PlanetConfig.Size.SMALL,PlanetConfig.Size.MEDIUM)) {
            var model=new PlanetModel(847,size.config());
            var stats=measure(model,ArcRanges.of(model));
            for(var s:stats) {
                System.out.println(size+" "+s);
                assertTrue(s.variation>=.35,s.toString());
                assertTrue(s.shareSigma>=.05,s.toString());
            }
            if(size==PlanetConfig.Size.MEDIUM)
                assertTrue(stats.stream().anyMatch(s->s.gapRatio>=2.2),"missing long gaps");
        }
    }
}
