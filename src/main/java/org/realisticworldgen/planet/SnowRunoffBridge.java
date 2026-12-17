package org.realisticworldgen.planet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** Pure ownership migration and atomic snow-day/runoff-receipt transaction. It performs no live routing. */
public final class SnowRunoffBridge {
    private static final int MAGIC=0x52575342,SCHEMA=1,HEADER=52;
    public static final int MAX_ENCODED_BYTES=HEADER+PlanetSnowpackCheckpoint.MAX_ENCODED_BYTES+4;

    public record State(PlanetSnowpackCheckpoint.Snapshot snow,long runoffAuthority,long runoffCreditedThroughTick,
                        long runoffStateFingerprint,long migrationIdentity) {
        public State {
            if(snow==null||runoffAuthority==0||runoffCreditedThroughTick!=snow.nextWeatherTick()||runoffStateFingerprint==0||migrationIdentity==0)
                throw new IllegalArgumentException("invalid snow-runoff bridge state");
        }
    }
    public record Migration(State state,Map<Integer,SurfaceSnowVisualLedger.State> visualOwnership) {
        public Migration {
            if(state==null||visualOwnership==null)throw new IllegalArgumentException("invalid snow migration");
            var copy=new TreeMap<Integer,SurfaceSnowVisualLedger.State>();visualOwnership.forEach((cell,markers)->{
                if(cell==null||cell<0||cell>=state.snow().cells()||markers==null)throw new IllegalArgumentException("invalid visual snow migration");
                copy.put(cell,markers);
            });visualOwnership=Collections.unmodifiableMap(copy);
        }
    }
    public record PreparedDay(long sourceIdentity,long fromTick,long toTick,PlanetSnowpackCheckpoint.MeltDay snow,
                              long meltDigest,double massErrorMm) {
        public PreparedDay {
            if(!PlanetSnowpackCheckpoint.validSpan(fromTick,toTick)||snow==null||!Double.isFinite(massErrorMm))
                throw new IllegalArgumentException("invalid prepared snow day");
        }
    }
    public record RunoffReceipt(long runoffAuthority,long sourceIdentity,long fromTick,long toTick,long meltDigest,
                                long runoffStateFingerprint) {
        public RunoffReceipt {
            if(runoffAuthority==0||!PlanetSnowpackCheckpoint.validSpan(fromTick,toTick)||runoffStateFingerprint==0)
                throw new IllegalArgumentException("invalid snow runoff receipt");
        }
    }

    private SnowRunoffBridge() {}

    /** Transfers physical SWE once while retaining the exact marker ledger as visual ownership only. */
    public static Migration migrate(PlanetSnowpackCheckpoint.Source source,long boundary,
                                    Map<Integer,SurfaceSnowBudget.State> sparsePhysical,
                                    Map<Integer,SurfaceSnowVisualLedger.State> visualOwnership,long runoffAuthority,
                                    long runoffStateFingerprint) {
        var snow=PlanetSnowpackCheckpoint.fromStates(source,boundary,sparsePhysical);
        long migration=Noise.mix(source.identity()^boundary^runoffAuthority^0x4d494752415445L);
        if(migration==0)migration=1;
        return new Migration(new State(snow,runoffAuthority,boundary,runoffStateFingerprint,migration),visualOwnership);
    }

    /** Safe for background preparation: reads only immutable input and does not credit runoff. */
    public static PreparedDay prepare(SurfaceSnowBudget.Policy policy,State current,PlanetSnowpackCheckpoint.Forcing forcing) {
        if(policy==null||current==null||forcing==null)throw new IllegalArgumentException("invalid snow-runoff preparation");
        long from=current.snow().nextWeatherTick(),to=from+Year.TICKS_A_DAY;
        var day=PlanetSnowpackCheckpoint.advance(policy,current.snow(),current.snow().source(),to,forcing);
        return prepared(current,from,to,day);
    }

    /**
     * Slice overload: prepares the span {@code [next, next + sliceTicks)} (a closed ledger slice, or a whole day) with the
     * same arithmetic, so {@code sliceTicks = TICKS_A_DAY} reproduces {@link #prepare(SurfaceSnowBudget.Policy,State,PlanetSnowpackCheckpoint.Forcing)} bit for bit.
     */
    public static PreparedDay prepare(SurfaceSnowBudget.Policy policy,State current,PlanetSnowpackCheckpoint.Forcing forcing,long sliceTicks) {
        if(policy==null||current==null||forcing==null)throw new IllegalArgumentException("invalid snow-runoff slice preparation");
        long from=current.snow().nextWeatherTick(),to=from+sliceTicks;
        var day=PlanetSnowpackCheckpoint.advanceSlice(policy,current.snow(),current.snow().source(),to,forcing);
        return prepared(current,from,to,day);
    }

    private static PreparedDay prepared(State current,long from,long to,PlanetSnowpackCheckpoint.MeltDay day) {
        double before=0,after=0,snowfall=0;for(int cell=0;cell<current.snow().cells();cell++) {
            var a=current.snow().state(cell);var b=day.state().state(cell);before+=a.storedSweMm();after+=b.storedSweMm();
            snowfall+=b.cumulativeSnowfallSweMm()-a.cumulativeSnowfallSweMm();
        }
        double error=before+snowfall-day.totalMeltMm()-after;
        return new PreparedDay(current.snow().source().identity(),from,to,day,digest(day.meltMm()),error);
    }

    public static RunoffReceipt receipt(State current,PreparedDay prepared,long resultingRunoffStateFingerprint) {
        if(current==null||prepared==null||resultingRunoffStateFingerprint==0)throw new IllegalArgumentException("missing snow-runoff receipt inputs");
        return new RunoffReceipt(current.runoffAuthority(),prepared.sourceIdentity(),prepared.fromTick(),prepared.toTick(),prepared.meltDigest(),resultingRunoffStateFingerprint);
    }

    /** Returns the only persistable next state after the consumer proves it accepted this exact melt field. */
    public static State commit(State current,PreparedDay prepared,RunoffReceipt receipt) {
        if(current==null||prepared==null||receipt==null||prepared.sourceIdentity()!=current.snow().source().identity()
                ||prepared.fromTick()!=current.snow().nextWeatherTick()||!PlanetSnowpackCheckpoint.validSpan(prepared.fromTick(),prepared.toTick())
                ||prepared.snow().initial()!=current.snow()||Math.abs(prepared.massErrorMm())>tolerance(totalSwe(current.snow()))
                ||receipt.runoffAuthority()!=current.runoffAuthority()||receipt.sourceIdentity()!=prepared.sourceIdentity()
                ||receipt.fromTick()!=prepared.fromTick()||receipt.toTick()!=prepared.toTick()||receipt.meltDigest()!=prepared.meltDigest()
                ||receipt.runoffStateFingerprint()==0)
            throw new IllegalArgumentException("snow day and runoff receipt are not one atomic transaction");
        return new State(prepared.snow().state(),current.runoffAuthority(),prepared.toTick(),receipt.runoffStateFingerprint(),current.migrationIdentity());
    }

    public static byte[] encode(State state)throws IOException {
        return encode(state,state!=null&&state.snow().nextWeatherTick()%Year.TICKS_A_DAY!=0);
    }

    /** {@code ledgerSegment}: the state belongs to a LEDGER segment, so its snowpack is written with the slice schema. */
    public static byte[] encode(State state,boolean ledgerSegment)throws IOException {
        if(state==null)throw new IllegalArgumentException("missing snow-runoff state");byte[] snow=PlanetSnowpackCheckpoint.encode(state.snow(),ledgerSegment);
        var bytes=new ByteArrayOutputStream(HEADER+snow.length+4);try(var out=new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);out.writeInt(SCHEMA);out.writeLong(state.runoffAuthority());out.writeLong(state.runoffCreditedThroughTick());
            out.writeLong(state.runoffStateFingerprint());out.writeLong(state.migrationIdentity());out.writeInt(snow.length);out.writeLong(state.snow().source().identity());out.write(snow);
        }
        byte[] body=bytes.toByteArray();var crc=new CRC32();crc.update(body);try(var out=new DataOutputStream(bytes)){out.writeInt((int)crc.getValue());}
        return bytes.toByteArray();
    }

    public static State decode(byte[] encoded)throws IOException {
        if(encoded==null||encoded.length<HEADER+4+52+PlanetSnowpackCheckpoint.LEGACY_BYTES_PER_CELL+4
                ||encoded.length>MAX_ENCODED_BYTES)
            throw new IOException("invalid snow-runoff bridge payload");
        var crc=new CRC32();crc.update(encoded,0,encoded.length-4);int expected;
        try(var tail=new DataInputStream(new ByteArrayInputStream(encoded,encoded.length-4,4))){expected=tail.readInt();}
        if((int)crc.getValue()!=expected)throw new IOException("snow-runoff bridge checksum mismatch");
        try(var in=new DataInputStream(new ByteArrayInputStream(encoded,0,encoded.length-4))) {
            if(in.readInt()!=MAGIC||in.readInt()!=SCHEMA)throw new IOException("unsupported snow-runoff bridge payload");
            long authority=in.readLong(),credited=in.readLong(),runoffState=in.readLong(),migration=in.readLong();int length=in.readInt();long source=in.readLong();
            if(length<52+PlanetSnowpackCheckpoint.LEGACY_BYTES_PER_CELL+4||length>PlanetSnowpackCheckpoint.MAX_ENCODED_BYTES
                    ||((length-56)%PlanetSnowpackCheckpoint.BYTES_PER_CELL!=0
                    &&(length-56)%PlanetSnowpackCheckpoint.LEGACY_BYTES_PER_CELL!=0)||length!=encoded.length-HEADER-4)
                throw new IOException("invalid snow-runoff checkpoint length");
            byte[] snow=in.readNBytes(length);var snapshot=PlanetSnowpackCheckpoint.decode(snow);
            if(snapshot.source().identity()!=source)throw new IOException("snow-runoff source mismatch");
            try{return new State(snapshot,authority,credited,runoffState,migration);}catch(IllegalArgumentException e){throw new IOException("invalid snow-runoff bridge state",e);}
        }
    }

    private static long digest(double[] melt) {long hash=0xcbf29ce484222325L;for(double value:melt)hash=(hash^Double.doubleToRawLongBits(value))*0x100000001b3L;return hash;}
    public static long riverStateFingerprint(long runoffAuthority,RiverVolumeRouter.Snapshot snapshot) {
        if(runoffAuthority==0||snapshot==null)throw new IllegalArgumentException("invalid routed-state fingerprint input");
        long hash=(runoffAuthority^snapshot.tick())*0x100000001b3L;
        for(var entry:snapshot.storage().entrySet()) {hash=(hash^entry.getKey())*0x100000001b3L;hash=(hash^Double.doubleToRawLongBits(entry.getValue()))*0x100000001b3L;}
        return hash==0?1:hash;
    }
    private static double totalSwe(PlanetSnowpackCheckpoint.Snapshot snow){double total=0;for(int c=0;c<snow.cells();c++)total+=snow.state(c).storedSweMm();return total;}
    private static double tolerance(double value){return Math.max(1e-9,Math.abs(value)*1e-11);}
}
