package org.realisticworldgen.planet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32C;

/**
 * The one immutable hydrology-slice checkpoint a river save holds from schema 7 on: the canopy runoff slice (both canopy
 * endpoints and the complete rate field), the optional snow-runoff bridge and the optional pending melt of that slice, and
 * the explicit tick span {@code [routeFrom, routeTo]} the runoff field is routed over. The object is held as is and its
 * bytes are produced only when the world saves ({@link #encode}); installing a record is a pointer swap.
 *
 * <p>A record whose canopy slice is one whole weather day, whose route is that day and whose snow cursors sit on the day
 * grid is {@link #dayShaped() day-shaped}: it has an exact representation in the old schema 6 payload, which an
 * un-switched world keeps writing. A schema-6 decode builds exactly this record with {@code routeFrom} and
 * {@code routeTo} set to the day itself ({@link #ofDay}); the river cursor then says how much of the span is already
 * routed, so a world saved mid-day resumes at its cursor and is never routed again from the day's end or its start.
 */
public final class HydrologySliceRecord {
    public static final int SCHEMA=1;
    private static final int MAGIC=0x52574853;
    private static final int FLAG_BRIDGE=1,FLAG_PENDING=2;
    public static final int MAX_ENCODED_BYTES=96+FullFieldCanopyRunoffSlice.MAX_CHECKPOINT_BYTES+SnowRunoffBridge.MAX_ENCODED_BYTES+512;

    private final long routeFrom,routeTo;
    private final FullFieldCanopyRunoffSlice.Checkpoint canopy;
    private final SnowRunoffBridge.State bridge;
    private final SnowMeltRoutingLedger.State pending;

    public HydrologySliceRecord(long routeFrom,long routeTo,FullFieldCanopyRunoffSlice.Checkpoint canopy,
                                SnowRunoffBridge.State bridge,SnowMeltRoutingLedger.State pending) {
        if(canopy==null)throw new IllegalArgumentException("hydrology slice needs its canopy runoff checkpoint");
        long start=canopy.sliceStart(),end=start+canopy.sliceTicks();
        if(routeFrom<start||routeTo>end||routeTo<routeFrom)
            throw new IllegalArgumentException("route span must lie inside the canopy slice");
        if(pending!=null&&bridge==null)throw new IllegalArgumentException("a pending melt needs the snow-runoff bridge");
        if(pending!=null&&(pending.dayStart()!=start||pending.dayEnd()>end))
            throw new IllegalArgumentException("pending melt does not belong to the canopy slice");
        this.routeFrom=routeFrom;this.routeTo=routeTo;this.canopy=canopy;this.bridge=bridge;this.pending=pending;
    }

    /** The day-long record a schema-6 payload stands for: the route span is the day itself. */
    public static HydrologySliceRecord ofDay(FullFieldCanopyRunoffSlice.Checkpoint canopy,SnowRunoffBridge.State bridge,
                                             SnowMeltRoutingLedger.State pending) {
        if(canopy==null)throw new IllegalArgumentException("hydrology slice needs its canopy runoff checkpoint");
        return new HydrologySliceRecord(canopy.sliceStart(),canopy.sliceStart()+canopy.sliceTicks(),canopy,bridge,pending);
    }

    public long routeFrom(){return routeFrom;}
    public long routeTo(){return routeTo;}
    public long sliceStart(){return canopy.sliceStart();}
    public long sliceEnd(){return canopy.sliceStart()+canopy.sliceTicks();}
    public FullFieldCanopyRunoffSlice.Checkpoint canopy(){return canopy;}
    public SnowRunoffBridge.State bridge(){return bridge;}
    public SnowMeltRoutingLedger.State pending(){return pending;}

    /** The part of the route not yet delivered at a river cursor: the cursor, clamped into the span, up to {@code routeTo}. */
    public long resumeFrom(long cursor){return Math.max(routeFrom,Math.min(cursor,routeTo));}

    /** True when schema 6 can hold this record byte for byte: one whole weather day routed over itself, snow on the day grid. */
    public boolean dayShaped() {
        long day=Year.TICKS_A_DAY;
        return canopy.sliceTicks()==day&&canopy.sliceStart()%day==0&&routeFrom==sliceStart()&&routeTo==sliceEnd()
                &&(bridge==null||bridge.snow().nextWeatherTick()%day==0)
                &&(pending==null||pending.dayStart()%day==0&&pending.dayEnd()-pending.dayStart()==day);
    }

    /** The slice-schema payload: canopy slice, the snow bridge and the pending melt in their slice forms, one checksum. */
    public byte[] encode() {
        try {
            byte[] canopyBytes=FullFieldCanopyRunoffSlice.encode(canopy);
            byte[] bridgeBytes=bridge==null?new byte[0]:SnowRunoffBridge.encode(bridge,true);
            byte[] pendingBytes=pending==null?new byte[0]:SnowMeltRoutingLedger.encode(pending);
            var bytes=new ByteArrayOutputStream(48+canopyBytes.length+bridgeBytes.length+pendingBytes.length);
            var out=new DataOutputStream(bytes);
            out.writeInt(MAGIC);out.writeInt(SCHEMA);out.writeLong(routeFrom);out.writeLong(routeTo);
            out.writeInt((bridge==null?0:FLAG_BRIDGE)|(pending==null?0:FLAG_PENDING));
            out.writeInt(canopyBytes.length);out.write(canopyBytes);
            out.writeInt(bridgeBytes.length);out.write(bridgeBytes);
            out.writeInt(pendingBytes.length);out.write(pendingBytes);out.flush();
            byte[] body=bytes.toByteArray();var crc=new CRC32C();crc.update(body,0,body.length);out.writeInt((int)crc.getValue());out.flush();
            byte[] encoded=bytes.toByteArray();
            if(encoded.length>MAX_ENCODED_BYTES)throw new IllegalArgumentException("hydrology slice exceeds byte bound");
            return encoded;
        } catch(IOException e){throw new IllegalStateException("could not encode hydrology slice",e);}
    }

    public static HydrologySliceRecord decode(byte[] encoded) {
        if(encoded==null||encoded.length<48||encoded.length>MAX_ENCODED_BYTES)
            throw new IllegalArgumentException("invalid hydrology slice size");
        try {
            int bodyLength=encoded.length-4;var crc=new CRC32C();crc.update(encoded,0,bodyLength);
            int expected=((encoded[bodyLength]&255)<<24)|((encoded[bodyLength+1]&255)<<16)|((encoded[bodyLength+2]&255)<<8)|(encoded[bodyLength+3]&255);
            if((int)crc.getValue()!=expected)throw new IllegalArgumentException("hydrology slice checksum mismatch");
            var in=new DataInputStream(new ByteArrayInputStream(encoded,0,bodyLength));
            if(in.readInt()!=MAGIC||in.readInt()!=SCHEMA)throw new IllegalArgumentException("unsupported hydrology slice");
            long from=in.readLong(),to=in.readLong();int flags=in.readInt();
            if((flags&~(FLAG_BRIDGE|FLAG_PENDING))!=0)throw new IllegalArgumentException("unknown hydrology slice flags");
            var canopy=FullFieldCanopyRunoffSlice.decode(blob(in,1,FullFieldCanopyRunoffSlice.MAX_CHECKPOINT_BYTES));
            SnowRunoffBridge.State bridge=null;SnowMeltRoutingLedger.State pending=null;
            byte[] bridgeBytes=blob(in,0,SnowRunoffBridge.MAX_ENCODED_BYTES),pendingBytes=blob(in,0,512);
            if((bridgeBytes.length>0)!=((flags&FLAG_BRIDGE)!=0)||(pendingBytes.length>0)!=((flags&FLAG_PENDING)!=0))
                throw new IllegalArgumentException("hydrology slice flags differ from its payloads");
            if(bridgeBytes.length>0)bridge=SnowRunoffBridge.decode(bridgeBytes);
            if(pendingBytes.length>0)pending=SnowMeltRoutingLedger.decode(pendingBytes);
            if(in.available()!=0)throw new IllegalArgumentException("hydrology slice has trailing bytes");
            return new HydrologySliceRecord(from,to,canopy,bridge,pending);
        } catch(IOException e){throw new IllegalArgumentException("invalid hydrology slice: "+e.getMessage(),e);}
    }

    private static byte[] blob(DataInputStream in,int min,int max)throws IOException {
        int length=in.readInt();
        if(length<min||length>max||length>in.available())throw new IllegalArgumentException("invalid hydrology slice section length");
        return in.readNBytes(length);
    }
}
