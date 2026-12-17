package org.realisticworldgen.planet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure boundary between authoritative river routing and externally visible current effects.
 *
 * <p>The intent is safe to prepare and replay without publishing anything. A publisher may use {@link #reconcile}
 * only when its receipt is stored in the same authority domain as the effect, or when the effect consumer is
 * idempotent by intent identity. A separate SavedData receipt cannot by itself make a packet or world mutation atomic.</p>
 */
public final class SurfaceRiverEffectIntent {
    private static final int MAGIC=0x52564549,VERSION=1,FIXED_BYTES=100,BYTES_PER_REACH=16;
    public static final int MAX_ENCODED_BYTES=FIXED_BYTES+BYTES_PER_REACH*RiverVolumeRouter.MAX_REACHES;
    public record Authority(long graphFingerprint,long snowSourceIdentity,long dayStart,long dayEnd,
                            long meltDigest,long runoffFieldDigest) {
        public Authority {
            if(graphFingerprint==0||snowSourceIdentity==0||dayStart<0||dayEnd<=dayStart
                    ||dayStart%RiverVolumeRouter.STEP_TICKS!=0||dayEnd%RiverVolumeRouter.STEP_TICKS!=0)
                throw new IllegalArgumentException("invalid river effect authority");
        }
    }

    public record Intent(Authority authority,long fromTick,long toTick,long fromRiverFingerprint,
                         long toRiverFingerprint,Map<Long,Double> currentScale,long identity) {
        public Intent {
            if(authority==null||fromTick<authority.dayStart()||toTick>authority.dayEnd()||toTick<=fromTick
                    ||fromTick%RiverVolumeRouter.STEP_TICKS!=0||toTick%RiverVolumeRouter.STEP_TICKS!=0
                    ||fromRiverFingerprint==0||toRiverFingerprint==0||currentScale==null||currentScale.isEmpty()
                    ||currentScale.size()>RiverVolumeRouter.MAX_REACHES)
                throw new IllegalArgumentException("invalid river effect intent");
            for(var entry:currentScale.entrySet()) {
                Double scale=entry.getValue();
                if(entry.getKey()==null||entry.getKey()<0||scale==null||!Double.isFinite(scale)||scale<0)
                    throw new IllegalArgumentException("invalid river current scale");
            }
            var copy=new LinkedHashMap<Long,Double>();
            currentScale.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry->{
                Double scale=entry.getValue();
                if(copy.put(entry.getKey(),scale)!=null)
                    throw new IllegalArgumentException("invalid river current scale");
            });
            currentScale=Collections.unmodifiableMap(copy);
            if(identity!=fingerprint(authority,fromTick,toTick,fromRiverFingerprint,toRiverFingerprint,currentScale))
                throw new IllegalArgumentException("river effect intent identity mismatch");
        }
    }

    public record Receipt(Authority authority,long publishedThroughTick,long riverFingerprint,long lastIntentIdentity) {
        public Receipt {
            if(authority==null||publishedThroughTick<authority.dayStart()||publishedThroughTick>authority.dayEnd()
                    ||publishedThroughTick%RiverVolumeRouter.STEP_TICKS!=0||riverFingerprint==0)
                throw new IllegalArgumentException("invalid river effect receipt");
        }
    }

    public enum Decision {PUBLISH,ALREADY_PUBLISHED}
    public record Advance(Decision decision,Receipt receipt) {}

    private SurfaceRiverEffectIntent() {}

    public static Intent prepare(Authority authority,List<RiverVolumeRouter.Reach> reaches,
                                 RiverVolumeRouter.Snapshot before,RiverVolumeRouter.Result routed) {
        if(authority==null||reaches==null||reaches.isEmpty()||reaches.size()>RiverVolumeRouter.MAX_REACHES
                ||before==null||routed==null||routed.snapshot()==null||routed.snapshot().tick()<=before.tick()
                ||routed.outflowPerTick()==null||routed.outflowPerTick().size()!=reaches.size())
            throw new IllegalArgumentException("invalid routed river effect");
        var scales=new LinkedHashMap<Long,Double>();
        for(var reach:reaches) {
            Double actual=routed.outflowPerTick().get(reach.id());
            if(actual==null||!Double.isFinite(actual)||actual<0||scales.put(reach.id(),
                    reach.maxOutflowPerTick()>0?actual/reach.maxOutflowPerTick():0)!=null)
                throw new IllegalArgumentException("routed effect differs from river graph");
        }
        long from=SnowRunoffBridge.riverStateFingerprint(authority.graphFingerprint(),before);
        long to=SnowRunoffBridge.riverStateFingerprint(authority.graphFingerprint(),routed.snapshot());
        long id=fingerprint(authority,before.tick(),routed.snapshot().tick(),from,to,scales);
        return new Intent(authority,before.tick(),routed.snapshot().tick(),from,to,scales,id);
    }

    public static Receipt initial(Authority authority,long tick,long riverFingerprint) {
        return new Receipt(authority,tick,riverFingerprint,0);
    }

    /** Rejects gaps, reordering, changed day authority, and a recomputed route from a different river state. */
    public static Advance reconcile(Receipt receipt,Intent intent) {
        if(receipt==null||intent==null||!receipt.authority().equals(intent.authority()))
            throw new IllegalArgumentException("river effect authority mismatch");
        if(intent.toTick()==receipt.publishedThroughTick()) {
            if(intent.identity()!=receipt.lastIntentIdentity()||intent.toRiverFingerprint()!=receipt.riverFingerprint())
                throw new IllegalArgumentException("conflicting river effect replay");
            return new Advance(Decision.ALREADY_PUBLISHED,receipt);
        }
        if(intent.fromTick()!=receipt.publishedThroughTick()||intent.fromRiverFingerprint()!=receipt.riverFingerprint())
            throw new IllegalArgumentException("river effect gap or reorder");
        return new Advance(Decision.PUBLISH,new Receipt(intent.authority(),intent.toTick(),
                intent.toRiverFingerprint(),intent.identity()));
    }

    public static byte[] encode(Intent intent) {
        if(intent==null)throw new IllegalArgumentException("missing river effect intent");
        try {
            var bytes=new ByteArrayOutputStream(FIXED_BYTES+BYTES_PER_REACH*intent.currentScale().size());
            var out=new DataOutputStream(bytes);var a=intent.authority();
            out.writeInt(MAGIC);out.writeInt(VERSION);out.writeLong(a.graphFingerprint());
            out.writeLong(a.snowSourceIdentity());out.writeLong(a.dayStart());out.writeLong(a.dayEnd());
            out.writeLong(a.meltDigest());out.writeLong(a.runoffFieldDigest());out.writeLong(intent.fromTick());
            out.writeLong(intent.toTick());out.writeLong(intent.fromRiverFingerprint());
            out.writeLong(intent.toRiverFingerprint());out.writeLong(intent.identity());
            out.writeInt(intent.currentScale().size());
            for(var entry:intent.currentScale().entrySet()) {out.writeLong(entry.getKey());out.writeDouble(entry.getValue());}
            out.flush();return bytes.toByteArray();
        } catch(IOException impossible) {throw new IllegalStateException(impossible);}
    }

    public static Intent decode(byte[] encoded) {
        if(encoded==null||encoded.length<FIXED_BYTES||encoded.length>MAX_ENCODED_BYTES
                ||(encoded.length-FIXED_BYTES)%BYTES_PER_REACH!=0)
            throw new IllegalArgumentException("invalid river effect intent length");
        try {
            var in=new DataInputStream(new ByteArrayInputStream(encoded));
            if(in.readInt()!=MAGIC||in.readInt()!=VERSION)throw new IllegalArgumentException("unsupported river effect intent");
            var authority=new Authority(in.readLong(),in.readLong(),in.readLong(),in.readLong(),in.readLong(),in.readLong());
            long from=in.readLong(),to=in.readLong(),fromRiver=in.readLong(),toRiver=in.readLong(),identity=in.readLong();
            int count=in.readInt();
            if(count<1||count>RiverVolumeRouter.MAX_REACHES||encoded.length!=FIXED_BYTES+BYTES_PER_REACH*count)
                throw new IllegalArgumentException("river effect intent reach count mismatch");
            var scales=new LinkedHashMap<Long,Double>();
            for(int i=0;i<count;i++)if(scales.put(in.readLong(),in.readDouble())!=null)
                throw new IllegalArgumentException("duplicate river effect reach");
            if(in.available()!=0)throw new IllegalArgumentException("trailing river effect intent bytes");
            return new Intent(authority,from,to,fromRiver,toRiver,scales,identity);
        } catch(IOException e) {throw new IllegalArgumentException("truncated river effect intent",e);}
    }

    private static long fingerprint(Authority authority,long from,long to,long fromRiver,long toRiver,
                                    Map<Long,Double> scales) {
        long hash=0xcbf29ce484222325L;
        hash=mix(hash,authority.graphFingerprint());hash=mix(hash,authority.snowSourceIdentity());
        hash=mix(hash,authority.dayStart());hash=mix(hash,authority.dayEnd());hash=mix(hash,authority.meltDigest());
        hash=mix(hash,authority.runoffFieldDigest());hash=mix(hash,from);hash=mix(hash,to);
        hash=mix(hash,fromRiver);hash=mix(hash,toRiver);
        for(var entry:scales.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            hash=mix(hash,entry.getKey());hash=mix(hash,Double.doubleToLongBits(entry.getValue()));
        }
        return hash==0?1:hash;
    }

    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
}
