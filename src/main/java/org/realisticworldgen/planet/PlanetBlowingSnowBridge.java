package org.realisticworldgen.planet;

import java.util.*;

/** Bounded, replay-safe internal SWE transport for a complete-planet checkpoint. */
public final class PlanetBlowingSnowBridge {
    public record Factors(double coverFraction,double exposure) {
        public Factors {if(!unit(coverFraction)||!unit(exposure))throw new IllegalArgumentException("invalid blowing-snow factors");}
    }
    public record Transaction(long sourceIdentity,long weatherTick,long initialFingerprint,long resultFingerprint,
                              long forcingFingerprint,long identity,PlanetSnowpackCheckpoint.Snapshot result,
                              double transportedSweMm,double balanceErrorMm) {
        public Transaction {
            if(result==null||sourceIdentity!=result.source().identity()||weatherTick!=result.nextWeatherTick()
                    ||initialFingerprint==0||resultFingerprint!=fingerprint(result)||forcingFingerprint==0||identity==0
                    ||!Double.isFinite(transportedSweMm)||transportedSweMm<0||!Double.isFinite(balanceErrorMm))
                throw new IllegalArgumentException("invalid full-field blowing-snow transaction");
        }
    }
    private PlanetBlowingSnowBridge() {}

    public static Transaction prepare(SurfaceBlowingSnow.Policy policy,PlanetSnowpackCheckpoint.Snapshot initial,
                                      Map<Integer,Factors> selected,List<SurfaceBlowingSnow.Link> links,
                                      Map<Integer,Double> obstacles,double windX,double windZ) {
        if(policy==null||initial==null||selected==null||links==null||obstacles==null
                ||selected.size()>SurfaceBlowingSnow.MAX_CELLS||links.size()>SurfaceBlowingSnow.MAX_LINKS)
            throw new IllegalArgumentException("invalid full-field blowing-snow input");
        var cells=new TreeMap<Integer,SurfaceBlowingSnow.Cell>();selected.forEach((cell,factors)->{
            if(cell==null||cell<0||cell>=initial.cells()||factors==null)throw new IllegalArgumentException("invalid selected snow cell");
            var snow=initial.state(cell);double cover=snow.storedSweMm()==0?0:factors.coverFraction();
            cells.put(cell,new SurfaceBlowingSnow.Cell(snow.storedSweMm(),snow.bulkDensityKgM3(),cover,factors.exposure()));
        });
        var step=SurfaceBlowingSnow.redistribute(policy,new SurfaceBlowingSnow.State(cells),links,obstacles,windX,windZ);
        var result=PlanetSnowpackCheckpoint.redistribute(initial,step.transfers());
        long before=fingerprint(initial),after=fingerprint(result),forcing=forcingFingerprint(policy,selected,links,obstacles,windX,windZ);
        long identity=Noise.mix(initial.source().identity()^initial.nextWeatherTick()^before^Long.rotateLeft(after,13)^Long.rotateLeft(forcing,31));
        if(identity==0)identity=1;
        double transported=step.erodedSweMm().values().stream().mapToDouble(Double::doubleValue).sum();
        return new Transaction(initial.source().identity(),initial.nextWeatherTick(),before,after,forcing,identity,result,transported,step.balanceErrorMm());
    }

    /**
     * One closed O(N) equal-area pass. Every transfer reads the immutable thermal checkpoint; density and cold content
     * are mixed only after all donors have been evaluated, so scan order and restart reconstruction cannot alter a day.
     */
    public static Transaction prepareSpatial(SurfaceBlowingSnow.Policy policy,PlanetSnowpackCheckpoint.Snapshot initial,
                                             PlanetBlowingSnowForcing.Day forcing) {
        if(policy==null||initial==null||forcing==null||forcing.cells()!=initial.cells()||!forcing.source().equals(initial.source())
                ||forcing.dayStart()+Year.TICKS_A_DAY!=initial.nextWeatherTick()
                ||forcing.grid().config.topology()==PlanetConfig.Topology.CUBE)
            throw new IllegalArgumentException("invalid spatial full-field blowing-snow input");
        int n=initial.cells();double[] eroded=new double[n],deposited=new double[n],incomingVolume=new double[n],
                coldOut=new double[n],coldIn=new double[n];double transported=0;
        int[] dx={1,-1,0,0},dz={0,0,1,-1},destinations=new int[4];double[] weights=new double[4];
        for(int from=0;from<n;from++) {
            var sourceState=initial.state(from);
            if(!forcing.transportable(from)||sourceState.storedSweMm()<=0)continue;
            double windX=forcing.windX(from),windZ=forcing.windZ(from),speed=Math.hypot(windX,windZ);
            if(speed<=policy.thresholdWindMps())continue;
            double ux=windX/speed,uz=windZ/speed,totalWeight=0;
            int destinationsCount=0;
            for(int direction=0;direction<4;direction++) {
                int to=forcing.grid().neighbor(from,dx[direction],dz[direction]);
                if(to==from||!forcing.transportable(to))continue;
                boolean duplicate=false;for(int i=0;i<destinationsCount;i++)if(destinations[i]==to){duplicate=true;break;}
                if(duplicate)continue;
                double weight=SurfaceBlowingSnow.linkWeight(policy,dx[direction],dz[direction],ux,uz,
                        forcing.obstacle(to));
                if(weight<=0)continue;
                destinations[destinationsCount]=to;weights[destinationsCount]=weight;totalWeight+=weight;destinationsCount++;
            }
            if(totalWeight<=0)continue;double cover=Noise.clamp(sourceState.storedSweMm()/policy.fullCoverSweMm(),0,1);
            var source=new SurfaceBlowingSnow.Cell(sourceState.storedSweMm(),sourceState.bulkDensityKgM3(),cover,forcing.exposure(from));
            double amount=SurfaceBlowingSnow.erodedSweMm(policy,source,forcing.obstacle(from),speed);
            if(amount<=0)continue;
            eroded[from]=amount;transported+=amount;
            double specificCold=sourceState.coldContentMJPerM2()/sourceState.storedSweMm();
            coldOut[from]=specificCold*amount;
            for(int i=0;i<destinationsCount;i++) {
                int to=destinations[i];double transfer=amount*weights[i]/totalWeight;
                deposited[to]+=transfer;incomingVolume[to]+=transfer/sourceState.bulkDensityKgM3();coldIn[to]+=specificCold*transfer;
            }
        }
        double grossIn=0;for(double value:deposited)grossIn+=value;
        double error=transported-grossIn;if(Math.abs(error)>Math.max(1e-10,transported*1e-11))
            throw new IllegalStateException("spatial blowing snow lost mass");
        var result=PlanetSnowpackCheckpoint.redistribute(initial,eroded,deposited,incomingVolume,coldOut,coldIn);
        long before=fingerprint(initial),after=fingerprint(result),forcingFingerprint=spatialFingerprint(policy,forcing);
        long identity=Noise.mix(initial.source().identity()^initial.nextWeatherTick()^before
                ^Long.rotateLeft(after,13)^Long.rotateLeft(forcingFingerprint,31));
        if(identity==0)identity=1;
        return new Transaction(initial.source().identity(),initial.nextWeatherTick(),before,after,forcingFingerprint,
                identity,result,transported,error);
    }

    /** Applies once; replay against the already-produced snapshot is an idempotent no-op. */
    public static PlanetSnowpackCheckpoint.Snapshot apply(PlanetSnowpackCheckpoint.Snapshot current,Transaction transaction) {
        if(current==null||transaction==null||current.source().identity()!=transaction.sourceIdentity()
                ||current.nextWeatherTick()!=transaction.weatherTick())throw new IllegalArgumentException("blowing-snow transaction authority mismatch");
        long fingerprint=fingerprint(current);
        if(fingerprint==transaction.resultFingerprint())return current;
        if(fingerprint!=transaction.initialFingerprint())throw new IllegalArgumentException("blowing-snow transaction input changed");
        return transaction.result();
    }

    static long fingerprint(PlanetSnowpackCheckpoint.Snapshot snapshot) {
        long hash=(snapshot.source().identity()^snapshot.nextWeatherTick())*0x100000001b3L;
        for(int cell=0;cell<snapshot.cells();cell++) {var s=snapshot.state(cell);
            for(long value:new long[]{Double.doubleToRawLongBits(s.storedSweMm()),Double.doubleToRawLongBits(s.cumulativeSnowfallSweMm()),
                    Double.doubleToRawLongBits(s.cumulativeMeltMm()),Double.doubleToRawLongBits(s.bulkDensityKgM3()),
                    Double.doubleToRawLongBits(s.coldContentMJPerM2()),Double.doubleToRawLongBits(s.cumulativeTransportInMm()),
                    Double.doubleToRawLongBits(s.cumulativeTransportOutMm())})hash=(hash^value)*0x100000001b3L;
        }return hash==0?1:hash;
    }
    private static long forcingFingerprint(SurfaceBlowingSnow.Policy p,Map<Integer,Factors> selected,
                                           List<SurfaceBlowingSnow.Link> links,Map<Integer,Double> obstacles,double wx,double wz) {
        long hash=0xcbf29ce484222325L;
        for(double v:new double[]{p.thresholdWindMps(),p.fullTransportWindMps(),p.maxErodedFraction(),p.obstacleCapture(),p.fullCoverSweMm(),wx,wz})hash=mix(hash,Double.doubleToRawLongBits(v));
        for(var e:new TreeMap<>(selected).entrySet()){hash=mix(hash,e.getKey());hash=mix(hash,Double.doubleToRawLongBits(e.getValue().coverFraction()));hash=mix(hash,Double.doubleToRawLongBits(e.getValue().exposure()));}
        var ordered=new ArrayList<>(links);ordered.sort(Comparator.comparingInt(SurfaceBlowingSnow.Link::from).thenComparingInt(SurfaceBlowingSnow.Link::to));
        for(var l:ordered){hash=mix(hash,l.from());hash=mix(hash,l.to());hash=mix(hash,Double.doubleToRawLongBits(l.directionX()));hash=mix(hash,Double.doubleToRawLongBits(l.directionZ()));}
        for(var e:new TreeMap<>(obstacles).entrySet()){hash=mix(hash,e.getKey());hash=mix(hash,Double.doubleToRawLongBits(e.getValue()));}
        return hash==0?1:hash;
    }
    private static long spatialFingerprint(SurfaceBlowingSnow.Policy p,PlanetBlowingSnowForcing.Day forcing) {
        long hash=forcing.fingerprint();
        for(double value:new double[]{p.thresholdWindMps(),p.fullTransportWindMps(),p.maxErodedFraction(),
                p.obstacleCapture(),p.fullCoverSweMm()})hash=mix(hash,Double.doubleToRawLongBits(value));
        return hash==0?1:hash;
    }
    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
    private static boolean unit(double value){return Double.isFinite(value)&&value>=0&&value<=1;}
}
