package org.realisticworldgen.planet;

import java.io.*;
import java.util.zip.CRC32;

/**
 * Pure replay guard for routing one prepared melt field through canonical subdaily river steps. The field is one day, or
 * on a LEDGER level one closed slice ({@code dayStart..dayEnd} is then the slice span); the byte layout is unchanged.
 */
public final class SnowMeltRoutingLedger {
    public static final int MAX_BATCH_STEPS=64;
    private static final int MAGIC=0x52574d4c,SCHEMA=2,BODY_BYTES=92,ENCODED_BYTES=BODY_BYTES+4;

    public record State(long sourceIdentity,long dayStart,long dayEnd,long meltDigest,long runoffFieldDigest,
                        long runoffAuthority,int windPolicy,long startingRiverStateFingerprint,long creditedThroughTick,
                        long currentRiverStateFingerprint,long identity) {
        public State(long sourceIdentity,long dayStart,long dayEnd,long meltDigest,long runoffFieldDigest,
                     long runoffAuthority,long startingRiverStateFingerprint,long creditedThroughTick,
                     long currentRiverStateFingerprint,long identity) {
            this(sourceIdentity,dayStart,dayEnd,meltDigest,runoffFieldDigest,runoffAuthority,
                    PlanetBlowingSnowForcing.LEGACY_CALM_POLICY,startingRiverStateFingerprint,creditedThroughTick,
                    currentRiverStateFingerprint,identity);
        }
        public State {
            if(!PlanetSnowpackCheckpoint.validSpan(dayStart,dayEnd)
                    ||runoffAuthority==0||windPolicy<PlanetBlowingSnowForcing.LEGACY_CALM_POLICY||windPolicy>255
                    ||startingRiverStateFingerprint==0
                    ||creditedThroughTick<dayStart||creditedThroughTick>dayEnd
                    ||(creditedThroughTick-dayStart)%RiverVolumeRouter.STEP_TICKS!=0||currentRiverStateFingerprint==0
                    ||identity!=SnowMeltRoutingLedger.identity(sourceIdentity,dayStart,dayEnd,meltDigest,runoffFieldDigest,runoffAuthority,windPolicy,
                    startingRiverStateFingerprint,creditedThroughTick,currentRiverStateFingerprint))
                throw new IllegalArgumentException("invalid pending snow-melt routing ledger");
        }
        public boolean complete(){return creditedThroughTick==dayEnd;}
    }

    private SnowMeltRoutingLedger() {}

    public static State begin(SnowRunoffBridge.PreparedDay snow,long runoffFieldDigest,long runoffAuthority,
                              long startingRiverStateFingerprint) {
        return begin(snow,runoffFieldDigest,runoffAuthority,startingRiverStateFingerprint,
                PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    public static State begin(SnowRunoffBridge.PreparedDay snow,long runoffFieldDigest,long runoffAuthority,
                              long startingRiverStateFingerprint,int windPolicy) {
        if(snow==null||runoffAuthority==0||startingRiverStateFingerprint==0)
            throw new IllegalArgumentException("invalid pending snow-melt routing inputs");
        return state(snow.sourceIdentity(),snow.fromTick(),snow.toTick(),snow.meltDigest(),runoffFieldDigest,
                runoffAuthority,windPolicy,startingRiverStateFingerprint,snow.fromTick(),startingRiverStateFingerprint);
    }

    /** Consumes one contiguous canonical router batch and chains its input/output routed-state fingerprints. */
    public static State advance(State before,long fromTick,long toTick,long runoffFieldDigest,
                                long inputRiverStateFingerprint,long outputRiverStateFingerprint) {
        long duration=toTick-fromTick,maximum=MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS;
        if(before==null||before.complete()||fromTick!=before.creditedThroughTick()
                ||duration<=0||duration>maximum||duration%RiverVolumeRouter.STEP_TICKS!=0||toTick>before.dayEnd()
                ||runoffFieldDigest!=before.runoffFieldDigest()
                ||inputRiverStateFingerprint!=before.currentRiverStateFingerprint()||outputRiverStateFingerprint==0)
            throw new IllegalArgumentException("snow-melt routing interval is duplicate, reordered or incompatible");
        return state(before.sourceIdentity(),before.dayStart(),before.dayEnd(),before.meltDigest(),before.runoffFieldDigest(),
                before.runoffAuthority(),before.windPolicy(),before.startingRiverStateFingerprint(),toTick,outputRiverStateFingerprint);
    }

    public static SnowRunoffBridge.RunoffReceipt finish(State ledger,SnowRunoffBridge.PreparedDay snow) {
        if(ledger==null||snow==null||!ledger.complete()||ledger.sourceIdentity()!=snow.sourceIdentity()
                ||ledger.dayStart()!=snow.fromTick()||ledger.dayEnd()!=snow.toTick()||ledger.meltDigest()!=snow.meltDigest())
            throw new IllegalArgumentException("pending snow-melt routing day is incomplete or mismatched");
        return new SnowRunoffBridge.RunoffReceipt(ledger.runoffAuthority(),ledger.sourceIdentity(),ledger.dayStart(),
                ledger.dayEnd(),ledger.meltDigest(),ledger.currentRiverStateFingerprint());
    }

    public static byte[] encode(State state)throws IOException {
        if(state==null)throw new IllegalArgumentException("missing pending snow-melt ledger");
        var bytes=new ByteArrayOutputStream(ENCODED_BYTES);try(var out=new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);out.writeInt(SCHEMA);out.writeLong(state.sourceIdentity());out.writeLong(state.dayStart());
            out.writeLong(state.dayEnd());out.writeLong(state.meltDigest());out.writeLong(state.runoffFieldDigest());
            out.writeLong(state.runoffAuthority());out.writeLong(state.startingRiverStateFingerprint());
            out.writeLong(state.creditedThroughTick());out.writeLong(state.currentRiverStateFingerprint());out.writeLong(state.identity());
            out.writeInt(state.windPolicy());
        }
        byte[] body=bytes.toByteArray();var crc=new CRC32();crc.update(body);try(var out=new DataOutputStream(bytes)){out.writeInt((int)crc.getValue());}
        return bytes.toByteArray();
    }

    public static State decode(byte[] encoded)throws IOException {
        if(encoded==null||encoded.length!=ENCODED_BYTES)throw new IOException("invalid pending snow-melt ledger length");
        var crc=new CRC32();crc.update(encoded,0,BODY_BYTES);try(var tail=new DataInputStream(new ByteArrayInputStream(encoded,BODY_BYTES,4))) {
            if(tail.readInt()!=(int)crc.getValue())throw new IOException("pending snow-melt ledger checksum mismatch");
        }
        try(var in=new DataInputStream(new ByteArrayInputStream(encoded,0,BODY_BYTES))) {
            if(in.readInt()!=MAGIC)throw new IOException("unsupported pending snow-melt ledger");int schema=in.readInt();
            if(schema!=1&&schema!=SCHEMA)throw new IOException("unsupported pending snow-melt ledger");
            long source=in.readLong(),start=in.readLong(),end=in.readLong(),melt=in.readLong(),field=in.readLong();
            long authority=in.readLong(),starting=in.readLong(),through=in.readLong(),current=in.readLong(),identity=in.readLong();
            int windPolicy=in.readInt();if(schema==1&&windPolicy!=PlanetBlowingSnowForcing.LEGACY_CALM_POLICY)
                throw new IOException("unsupported legacy pending snow-melt policy");
            try{return new State(source,start,end,melt,field,authority,windPolicy,starting,through,current,identity);}
            catch(IllegalArgumentException e){throw new IOException("invalid pending snow-melt ledger",e);}
        }
    }

    private static State state(long source,long start,long end,long melt,long field,long authority,int windPolicy,
                               long starting,long through,long current) {
        return new State(source,start,end,melt,field,authority,windPolicy,starting,through,current,
                identity(source,start,end,melt,field,authority,windPolicy,starting,through,current));
    }
    private static long identity(long source,long start,long end,long melt,long field,long authority,int windPolicy,
                                 long starting,long through,long current) {
        long hash=0xcbf29ce484222325L;for(long value:new long[]{source,start,end,melt,field,authority,starting,through,current})
            hash=(hash^value)*0x100000001b3L;
        // Preserve schema-1 identity bytes exactly for legacy calm pending days.
        if(windPolicy!=PlanetBlowingSnowForcing.LEGACY_CALM_POLICY)hash=(hash^windPolicy)*0x100000001b3L;
        return hash==0?1:hash;
    }
}
