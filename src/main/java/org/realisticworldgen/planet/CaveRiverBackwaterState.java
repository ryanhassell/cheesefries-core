package org.realisticworldgen.planet;

import java.util.Objects;

/** Pure, persistable event storage for one immutable cave-backwater authority. No world or chunk access. */
public final class CaveRiverBackwaterState {
    public record Authority(long planetFingerprint,long bodyId,long geometryFingerprint,long clockId) {}
    public record State(Authority authority,long tick,double storage,double cumulativeInflow,
                        double cumulativeOutlet,double cumulativeOverflow) {
        public State {Objects.requireNonNull(authority);if(tick<0||!finite(storage)||storage<0||!finite(cumulativeInflow)||cumulativeInflow<0||!finite(cumulativeOutlet)||cumulativeOutlet<0||!finite(cumulativeOverflow)||cumulativeOverflow<0)throw new IllegalArgumentException("invalid backwater state");}
    }
    /** Primitive persistence payload. Its authority must match before it can become live state. */
    public record Saved(long planetFingerprint,long bodyId,long geometryFingerprint,long clockId,long tick,
                        double storage,double cumulativeInflow,double cumulativeOutlet,double cumulativeOverflow) {}
    public record Forcing(Authority authority,long fromTick,long toTick,double inflowProxyVolumesPerTick) {
        public Forcing {Objects.requireNonNull(authority);if(fromTick<0||toTick<fromTick||!finite(inflowProxyVolumesPerTick)||inflowProxyVolumesPerTick<0)throw new IllegalArgumentException("invalid backwater forcing boundary");}
    }
    public record Result(State state,double outletProxyVolumesPerTick,double intervalInflow,
                         double intervalOutlet,double intervalOverflow,double balanceError) {}
    private CaveRiverBackwaterState() {}

    public static Authority authority(PlanetModel model,CaveRiverStages.Body body,long clockId) {
        Objects.requireNonNull(model);Objects.requireNonNull(body);return new Authority(model.fingerprint(),body.id(),geometryFingerprint(body),clockId);
    }
    static Authority diagnosticAuthority(CaveRiverStages.Body body) {return new Authority(0,body.id(),geometryFingerprint(body),0);}
    public static State empty(Authority authority,long tick) {return new State(authority,tick,0,0,0,0);}
    public static Saved save(State state) {Objects.requireNonNull(state);var a=state.authority;return new Saved(a.planetFingerprint,a.bodyId,a.geometryFingerprint,a.clockId,state.tick,state.storage,state.cumulativeInflow,state.cumulativeOutlet,state.cumulativeOverflow);}
    public static State restore(Authority expected,CaveRiverStages.Body body,Saved saved) {Objects.requireNonNull(expected);Objects.requireNonNull(body);Objects.requireNonNull(saved);var found=new Authority(saved.planetFingerprint,saved.bodyId,saved.geometryFingerprint,saved.clockId);if(!expected.equals(found)||expected.bodyId!=body.id()||expected.geometryFingerprint!=geometryFingerprint(body))throw new IllegalArgumentException("backwater save authority mismatch");if(saved.storage>body.capacity())throw new IllegalArgumentException("saved storage exceeds geometry");return new State(found,saved.tick,saved.storage,saved.cumulativeInflow,saved.cumulativeOutlet,saved.cumulativeOverflow);}

    public static Result advance(CaveRiverStages.Body body,State initial,Forcing forcing) {
        Objects.requireNonNull(body);Objects.requireNonNull(initial);Objects.requireNonNull(forcing);if(!initial.authority.equals(forcing.authority)||initial.tick!=forcing.fromTick||initial.authority.bodyId!=body.id()||initial.authority.geometryFingerprint!=geometryFingerprint(body)||initial.storage>body.capacity())throw new IllegalArgumentException("backwater authority or clock boundary mismatch");
        long at=forcing.fromTick;double storage=initial.storage,in=0,out=0,overflow=0;while(at<forcing.toTick){long next=Math.min(forcing.toTick,at>Long.MAX_VALUE-20?Long.MAX_VALUE:at+20);double dt=next-at,available=storage+forcing.inflowProxyVolumesPerTick*dt,qCap=CaveRiverStages.spillRating(body,body.capacity()).eventCapacityProxyVolumesPerTick();if(available>=body.capacity()+qCap*dt){storage=body.capacity();out+=qCap*dt;overflow+=available-storage-qCap*dt;}else{double lo=0,hi=Math.min(body.capacity(),available);for(int i=0;i<48;i++){double mid=(lo+hi)*.5;if(mid+CaveRiverStages.spillRating(body,mid).eventCapacityProxyVolumesPerTick()*dt<available)lo=mid;else hi=mid;}storage=(lo+hi)*.5;out+=available-storage;}in+=forcing.inflowProxyVolumesPerTick*dt;at=next;}
        var state=new State(initial.authority,forcing.toTick,storage,initial.cumulativeInflow+in,initial.cumulativeOutlet+out,initial.cumulativeOverflow+overflow);double error=storage-(initial.storage+in-out-overflow);return new Result(state,CaveRiverStages.spillRating(body,storage).eventCapacityProxyVolumesPerTick(),in,out,overflow,error);
    }
    public static long geometryFingerprint(CaveRiverStages.Body body) {Objects.requireNonNull(body);long h=Noise.mix(body.id()^body.riverId()^body.courseId()^Double.doubleToLongBits(body.arc())^Double.doubleToLongBits(body.discharge()));for(var stage:body.stages()){h=Noise.mix(h^stage.level()^stage.spillCells());for(var c:stage.cells())h=Noise.mix(h^((long)c.x()<<42)^((long)c.y()<<21)^c.z());}return h;}
    private static boolean finite(double x){return Double.isFinite(x);}
}
