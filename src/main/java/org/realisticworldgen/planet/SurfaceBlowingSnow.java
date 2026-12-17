package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Pure, bounded redistribution of explicitly owned neighboring surface SWE. */
public final class SurfaceBlowingSnow {
    public static final int MAX_CELLS=4_096,MAX_LINKS=32_768;

    public record Policy(double thresholdWindMps,double fullTransportWindMps,double maxErodedFraction,
                         double obstacleCapture,double fullCoverSweMm) {
        public Policy {
            if(!finiteNonnegative(thresholdWindMps)||!Double.isFinite(fullTransportWindMps)
                    ||fullTransportWindMps<=thresholdWindMps||!unit(maxErodedFraction)
                    ||!finiteNonnegative(obstacleCapture)||!finitePositive(fullCoverSweMm))
                throw new IllegalArgumentException("invalid blowing-snow policy");
        }
        public static Policy temperate(){return new Policy(5,15,.25,3,25);}
    }

    /** Cover and exposure are fractions. Density is the cell's persisted bulk snow density. */
    public record Cell(double sweMm,double densityKgM3,double coverFraction,double exposure) {
        public Cell {
            if(!finiteNonnegative(sweMm)||!finitePositive(densityKgM3)
                    ||densityKgM3>SurfaceSnowBudget.MAX_SNOW_DENSITY_KG_M3||!unit(coverFraction)||!unit(exposure)
                    ||sweMm==0&&coverFraction!=0)throw new IllegalArgumentException("invalid blowing-snow cell");
        }
    }

    /** Directed neighboring-cell link. Direction points from {@code from} to {@code to}; it need not be normalized. */
    public record Link(int from,int to,double directionX,double directionZ) {
        public Link {
            if(from<0||to<0||from==to||!Double.isFinite(directionX)||!Double.isFinite(directionZ)
                    ||directionX==0&&directionZ==0)throw new IllegalArgumentException("invalid blowing-snow link");
        }
    }

    /** One gross source-to-destination transfer computed from the immutable initial state. */
    public record Transfer(int from,int to,double sweMm) {
        public Transfer {
            if(from<0||to<0||from==to||!finitePositive(sweMm))
                throw new IllegalArgumentException("invalid blowing-snow transfer");
        }
    }

    public record State(Map<Integer,Cell> cells) {
        public State {
            if(cells==null||cells.size()>MAX_CELLS)throw new IllegalArgumentException("invalid blowing-snow cells");
            var copy=new TreeMap<Integer,Cell>();cells.forEach((id,cell)->{
                if(id==null||id<0||cell==null||copy.putIfAbsent(id,cell)!=null)
                    throw new IllegalArgumentException("invalid blowing-snow cell");
            });cells=Collections.unmodifiableMap(copy);
        }
    }

    public record Step(State initial,State state,Map<Integer,Double> erodedSweMm,
                       Map<Integer,Double> depositedSweMm,List<Transfer> transfers,double balanceErrorMm) {
        public Step {
            if(initial==null||state==null||erodedSweMm==null||depositedSweMm==null||transfers==null
                    ||!Double.isFinite(balanceErrorMm))throw new IllegalArgumentException("invalid blowing-snow step");
            transfers=List.copyOf(transfers);
        }
    }

    private SurfaceBlowingSnow() {}

    static double windFactor(Policy policy,double speed) {
        return clamp((speed-policy.thresholdWindMps())
                /(policy.fullTransportWindMps()-policy.thresholdWindMps()),0,1);
    }

    static double erodedSweMm(Policy policy,Cell source,double sourceObstacle,double speed) {
        if(speed<=policy.thresholdWindMps())return 0;
        return source.sweMm()*policy.maxErodedFraction()*windFactor(policy,speed)*source.coverFraction()
                *source.exposure()*(1-sourceObstacle);
    }

    static double linkWeight(Policy policy,double directionX,double directionZ,double unitWindX,double unitWindZ,
                             double destinationObstacle) {
        double length=Math.hypot(directionX,directionZ);
        double alignment=(directionX/length)*unitWindX+(directionZ/length)*unitWindZ;
        return alignment<=0?0:alignment*alignment*(1+policy.obstacleCapture()*destinationObstacle);
    }

    /**
     * Moves snow only across supplied links. Obstacles are optional 0..1 shelter/capture fractions keyed by cell id.
     * All transfers are computed from the initial state, so iteration order and restart reconstruction cannot change a step.
     */
    public static Step redistribute(Policy policy,State initial,List<Link> links,Map<Integer,Double> obstacles,
                                    double windX,double windZ) {
        if(policy==null||initial==null||links==null||obstacles==null||links.size()>MAX_LINKS
                ||!Double.isFinite(windX)||!Double.isFinite(windZ))
            throw new IllegalArgumentException("invalid blowing-snow inputs");
        var obstacle=new TreeMap<Integer,Double>();obstacles.forEach((id,value)->{
            if(id==null||!initial.cells().containsKey(id)||value==null||!unit(value)||obstacle.putIfAbsent(id,value)!=null)
                throw new IllegalArgumentException("invalid blowing-snow obstacle");
        });
        var ordered=new ArrayList<>(links);ordered.sort(java.util.Comparator.comparingInt(Link::from).thenComparingInt(Link::to));
        var seen=new java.util.HashSet<Long>();
        for(var link:ordered)if(!initial.cells().containsKey(link.from())||!initial.cells().containsKey(link.to())
                ||!seen.add(((long)link.from()<<32)|(link.to()&0xffffffffL)))
            throw new IllegalArgumentException("invalid or duplicate blowing-snow link");
        double speed=Math.hypot(windX,windZ);
        if(speed<=policy.thresholdWindMps()||initial.cells().isEmpty())return unchanged(initial);
        double ux=windX/speed,uz=windZ/speed;
        var outgoing=new LinkedHashMap<Integer,List<WeightedLink>>();
        for(var link:ordered) {
            double length=Math.hypot(link.directionX(),link.directionZ());
            double weight=linkWeight(policy,link.directionX(),link.directionZ(),ux,uz,obstacle.getOrDefault(link.to(),0d));
            if(weight<=0)continue;
            outgoing.computeIfAbsent(link.from(),ignored->new ArrayList<>()).add(new WeightedLink(link,weight));
        }
        var eroded=new TreeMap<Integer,Double>();var deposited=new TreeMap<Integer,Double>();
        var incomingVolume=new TreeMap<Integer,Double>();var transfers=new ArrayList<Transfer>();
        for(var entry:outgoing.entrySet()) {
            int from=entry.getKey();var source=initial.cells().get(from);double totalWeight=entry.getValue().stream().mapToDouble(WeightedLink::weight).sum();
            double amount=erodedSweMm(policy,source,obstacle.getOrDefault(from,0d),speed);
            if(amount<=0||totalWeight<=0)continue;
            eroded.put(from,amount);
            for(var weighted:entry.getValue()) {
                double transfer=amount*weighted.weight()/totalWeight;int to=weighted.link().to();
                deposited.merge(to,transfer,Double::sum);incomingVolume.merge(to,transfer/source.densityKgM3(),Double::sum);
                transfers.add(new Transfer(from,to,transfer));
            }
        }
        var next=new TreeMap<Integer,Cell>();double before=0,after=0;
        for(var entry:initial.cells().entrySet()) {
            int id=entry.getKey();var cell=entry.getValue();before+=cell.sweMm();
            double removed=eroded.getOrDefault(id,0d),remaining=cell.sweMm()-removed,incoming=deposited.getOrDefault(id,0d);
            double swe=remaining+incoming,density=swe==0?SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3
                    :swe/(remaining/cell.densityKgM3()+incomingVolume.getOrDefault(id,0d));
            double remainingCover=cell.sweMm()==0?0:cell.coverFraction()*remaining/cell.sweMm();
            double cover=swe==0?0:clamp(remainingCover+incoming/policy.fullCoverSweMm(),0,1);
            next.put(id,new Cell(swe,density,cover,cell.exposure()));after+=swe;
        }
        double error=before-after;if(Math.abs(error)>tolerance(before))throw new IllegalStateException("blowing snow lost mass");
        return new Step(initial,new State(next),Map.copyOf(eroded),Map.copyOf(deposited),transfers,error);
    }

    private static Step unchanged(State state){return new Step(state,state,Map.of(),Map.of(),List.of(),0);}
    private static boolean finiteNonnegative(double value){return Double.isFinite(value)&&value>=0;}
    private static boolean finitePositive(double value){return Double.isFinite(value)&&value>0;}
    private static boolean unit(double value){return Double.isFinite(value)&&value>=0&&value<=1;}
    private static double clamp(double value,double min,double max){return Math.max(min,Math.min(max,value));}
    private static double tolerance(double value){return Math.max(1e-10,Math.abs(value)*1e-12);}
    private record WeightedLink(Link link,double weight) {}
}
