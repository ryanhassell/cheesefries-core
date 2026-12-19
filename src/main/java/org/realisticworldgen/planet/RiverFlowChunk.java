package org.realisticworldgen.planet;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;

/**
 * The quantized flow of the river columns of one chunk (design 3.1.4, wire layout 3.2.2). Immutable and pure.
 *
 * <p>It is built from {@link RiverCurrents#flow} for the 256 columns of a chunk and has a pure byte codec
 * ({@link #write}, {@link #read}). The SERVER reads exactly the decoded quantized values a client gets, so both sides
 * agree bit for bit: the direction angle is 16 bits (step 0.0055 degrees), the base speed is 16 bits of
 * {@code [0, ABS_CAP]} (step 4.6e-6 blocks per tick), the lateral position is a signed byte (n x 127), the rapid
 * intensity is 6 bits plus a 2-bit class. Directions decode through {@link StrictMath}, which is bit-reproducible across
 * platforms.</p>
 *
 * <p>The chunk carries the table of scale keys its columns use (at most {@link #MAX_SCALES}) with their ramp tracks as
 * published. A chunk built on the server holds scale 1.0 tracks; the sender replaces the table through
 * {@link #withScales} with the live tracks of the moment. Channel keys never travel: no client consumer needs geometry
 * identity.</p>
 *
 * <p><b>Thread safety:</b> immutable after construction; every array is private and never exposed. Safe on any thread.</p>
 *
 * <p><b>Both-sides contract:</b> {@code decode(encode(c))} answers every accessor exactly as {@code c} does, and
 * {@link #sample} of the same chunk, column and scale gives the same {@link RiverFlowSample} on either side.</p>
 *
 * <p>The column-to-slot index is a {@code short[256]} rather than the designed {@code byte[256]}: a chunk with all 256
 * columns present needs slot 255, which a signed byte cannot tell apart from "none" (-1).</p>
 */
public final class RiverFlowChunk {
    public static final int MAX_SCALES=32,COLUMNS=256;
    /** Base speed quantization range: q / 65535 x this. */
    public static final double SPEED_RANGE=RiverFlowLaw.ABS_CAP;
    /** One column costs this many bytes on the wire. */
    public static final int COLUMN_BYTES=11;
    private static final double TWO_PI=Math.PI*2;
    // A dry chunk only owns its position and field identity. The private
    // empty arrays are immutable and can be shared across worlds and workers.
    private static final int[] NO_COLUMNS=new int[0];
    private static final float[] NO_SAMPLES=new float[0];
    private static final Scale[] NO_SCALES=new Scale[0];
    private static final short[] NO_SLOTS=new short[COLUMNS];
    static {Arrays.fill(NO_SLOTS,(short)-1);}

    /** One entry of the scale-key table: the key and its ramp track as published. */
    public record Scale(long key,int fromQ,int toQ,long rampStart) {
        public Scale {
            if(fromQ<0||fromQ>0xFFFF||toQ<0||toQ>0xFFFF)throw new IllegalArgumentException("scale outside u16");
        }
        public RiverScaleTrack track() {return new RiverScaleTrack(fromQ,toQ,rampStart);}
        static Scale one(long key) {return new Scale(key,RiverScaleTrack.ONE_Q,RiverScaleTrack.ONE_Q,0);}
    }

    /** A payload that cannot be accepted; {@link #foreignIdentity} is set when the only fault is a foreign field identity. */
    public static final class DecodeException extends IOException {
        public final boolean foreignIdentity;
        DecodeException(String message,boolean foreignIdentity) {super(message);this.foreignIdentity=foreignIdentity;}
    }

    private final int chunkX,chunkZ;
    private final long identity;
    private final Scale[] scales;
    private final short[] slotOf;
    private final int count;
    private final int[] local,minY,span,angleQ,speedQ,scaleIndex,rapidByte,lateralQ;
    private final float[] dirX,dirZ,baseSpeed;

    private RiverFlowChunk(int chunkX,int chunkZ,long identity,Scale[] scales,short[] slotOf,int count,int[] local,int[] minY,
                           int[] span,int[] angleQ,int[] speedQ,int[] scaleIndex,int[] rapidByte,int[] lateralQ) {
        this.chunkX=chunkX;this.chunkZ=chunkZ;this.identity=identity;this.scales=scales;this.slotOf=slotOf;this.count=count;
        this.local=local;this.minY=minY;this.span=span;this.angleQ=angleQ;this.speedQ=speedQ;this.scaleIndex=scaleIndex;
        this.rapidByte=rapidByte;this.lateralQ=lateralQ;
        if(count==0) {
            dirX=dirZ=baseSpeed=NO_SAMPLES;
            return;
        }
        dirX=new float[count];dirZ=new float[count];baseSpeed=new float[count];
        for(int i=0;i<count;i++) {
            double angle=angleQ[i]*TWO_PI/65536.0;
            dirX[i]=(float)StrictMath.cos(angle);dirZ[i]=(float)StrictMath.sin(angle);
            baseSpeed[i]=(float)(speedQ[i]/65535.0*SPEED_RANGE);
        }
    }

    /** A chunk with no river column: the quick-reject answer ("no river"), never written to the wire. */
    public static RiverFlowChunk empty(int chunkX,int chunkZ,long identity) {
        return new RiverFlowChunk(chunkX,chunkZ,identity,NO_SCALES,NO_SLOTS,0,
                NO_COLUMNS,NO_COLUMNS,NO_COLUMNS,NO_COLUMNS,NO_COLUMNS,NO_COLUMNS,NO_COLUMNS,NO_COLUMNS);
    }

    /**
     * Builds the chunk from the model. A chunk that cannot hold a river (the quick reject of
     * {@link RiverCurrents#mayHaveRiver}) never samples a column and answers {@link #empty}.
     */
    public static RiverFlowChunk build(int chunkX,int chunkZ,long identity,RiverCurrents currents) {
        if(!currents.mayHaveRiver(chunkX,chunkZ))return empty(chunkX,chunkZ,identity);
        RiverCurrents.Flow[] columns=new RiverCurrents.Flow[COLUMNS];
        int minX=chunkX*16,minZ=chunkZ*16;
        for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++)columns[dz*16+dx]=currents.flow(minX+dx,minZ+dz);
        return of(chunkX,chunkZ,identity,columns);
    }

    /**
     * Quantizes 256 flows (index {@code z*16+x}; {@link RiverCurrents.Flow#NONE} or null for no river). A chunk with more
     * than {@link #MAX_SCALES} distinct scale keys keeps the columns of the first 32 keys by ascending column index and
     * drops the rest (a chunk of 256 columns cannot realistically hold that many reaches).
     */
    public static RiverFlowChunk of(int chunkX,int chunkZ,long identity,RiverCurrents.Flow[] flows) {
        if(flows==null||flows.length!=COLUMNS)throw new IllegalArgumentException("256 flows required");
        int n=0;
        for(var f:flows)if(f!=null&&f.present())n++;
        if(n==0)return empty(chunkX,chunkZ,identity);
        short[] slotOf=new short[COLUMNS];Arrays.fill(slotOf,(short)-1);
        int[] local=new int[n],minY=new int[n],span=new int[n],angle=new int[n],speed=new int[n],index=new int[n],rapid=new int[n],lat=new int[n];
        long[] keys=new long[MAX_SCALES];int keyCount=0,slot=0;
        for(int i=0;i<COLUMNS;i++) {
            var f=flows[i];
            if(f==null||!f.present())continue;
            int k=-1;
            for(int j=0;j<keyCount;j++)if(keys[j]==f.scaleKey()){k=j;break;}
            if(k<0) {
                if(keyCount==MAX_SCALES)continue;
                keys[k=keyCount++]=f.scaleKey();
            }
            local[slot]=i;
            int lo=Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,f.minY()));
            minY[slot]=lo;
            span[slot]=Math.max(0,Math.min(255,f.maxY()-lo));
            double a=StrictMath.atan2(f.dirZ(),f.dirX());
            angle[slot]=(int)Math.rint(a/TWO_PI*65536.0)&0xFFFF;
            speed[slot]=(int)Math.max(0,Math.min(65535,Math.rint(f.baseSpeed()/SPEED_RANGE*65535.0)));
            index[slot]=k;
            int cls=f.rapidClass()>=RiverFlowLaw.RAPID_RIFFLE&&f.rapidClass()<=RiverFlowLaw.RAPID_CATARACT?f.rapidClass()+1:0;
            rapid[slot]=((int)Math.max(0,Math.min(63,Math.rint(f.rapid()*63)))&63)|(cls<<6);
            lat[slot]=(int)Math.max(-127,Math.min(127,Math.rint(f.lateral()*127)));
            slotOf[i]=(short)slot;slot++;
        }
        if(slot==0)return empty(chunkX,chunkZ,identity);
        Scale[] table=new Scale[keyCount];
        for(int j=0;j<keyCount;j++)table[j]=Scale.one(keys[j]);
        // These arrays are local to the builder. Only trim them if the scale
        // limit actually discarded columns.
        if(slot==n)return new RiverFlowChunk(chunkX,chunkZ,identity,table,slotOf,slot,local,minY,span,angle,speed,index,rapid,lat);
        return new RiverFlowChunk(chunkX,chunkZ,identity,table,slotOf,slot,Arrays.copyOf(local,slot),Arrays.copyOf(minY,slot),
                Arrays.copyOf(span,slot),Arrays.copyOf(angle,slot),Arrays.copyOf(speed,slot),Arrays.copyOf(index,slot),
                Arrays.copyOf(rapid,slot),Arrays.copyOf(lat,slot));
    }

    /** The same columns with a replacement scale table of the same keys in the same order (the sender's live tracks). */
    public RiverFlowChunk withScales(Scale[] table) {
        if(table==null||table.length!=scales.length)throw new IllegalArgumentException("scale table size changed");
        for(int i=0;i<table.length;i++)if(table[i].key()!=scales[i].key())throw new IllegalArgumentException("scale key order changed");
        return new RiverFlowChunk(chunkX,chunkZ,identity,table.clone(),slotOf,count,local,minY,span,angleQ,speedQ,scaleIndex,
                rapidByte,lateralQ);
    }

    public int chunkX() {return chunkX;}
    public int chunkZ() {return chunkZ;}
    public long identity() {return identity;}
    public int columnCount() {return count;}
    public boolean isEmpty() {return count==0;}
    public int scaleCount() {return scales.length;}
    public Scale scale(int index) {return scales[index];}

    /** True when the column at local index {@code z*16+x} holds river water. */
    public boolean present(int localIndex) {return localIndex>=0&&localIndex<COLUMNS&&slotOf[localIndex]>=0;}

    private int slot(int localIndex) {
        int s=localIndex>=0&&localIndex<COLUMNS?slotOf[localIndex]:-1;
        if(s<0)throw new IllegalArgumentException("no river column at local "+localIndex);
        return s;
    }

    public int minY(int localIndex) {return minY[slot(localIndex)];}
    public int maxY(int localIndex) {int s=slot(localIndex);return minY[s]+span[s];}
    public int angleQ(int localIndex) {return angleQ[slot(localIndex)];}
    public int speedQ(int localIndex) {return speedQ[slot(localIndex)];}
    public float dirX(int localIndex) {return dirX[slot(localIndex)];}
    public float dirZ(int localIndex) {return dirZ[slot(localIndex)];}
    public float baseSpeed(int localIndex) {return baseSpeed[slot(localIndex)];}
    public long scaleKey(int localIndex) {return scales[scaleIndex[slot(localIndex)]].key();}
    public int scaleIndex(int localIndex) {return scaleIndex[slot(localIndex)];}
    /** {@link RiverFlowLaw#RAPID_NONE} or the {@code RiverNetwork.RapidClass} ordinal. */
    public int rapidClass(int localIndex) {return (rapidByte[slot(localIndex)]>>6)-1;}
    public float rapid(int localIndex) {return (rapidByte[slot(localIndex)]&63)/63f;}
    /** Signed n as a fraction of the half-width (+n toward the normal); eta is its absolute value. */
    public float lateral(int localIndex) {return lateralQ[slot(localIndex)]/127f;}

    /**
     * The live sample of a column at the given scale (the interpolated per-reach scale of the calling side's game time),
     * or null where the column holds no river. {@code speed = liveSpeed(baseSpeed, scale)}.
     */
    public RiverFlowSample sample(int localIndex,double scale) {
        if(!present(localIndex))return null;
        int s=slotOf[localIndex];
        double speed=RiverFlowLaw.riverSpeed(baseSpeed[s],scale);
        int cls=RiverFlowLaw.SpeedClass.of(speed).ordinal();
        return new RiverFlowSample(scales[scaleIndex[s]].key(),dirX[s],dirZ[s],baseSpeed[s],(float)scale,(float)speed,cls,
                (rapidByte[s]>>6)-1,(rapidByte[s]&63)/63f,lateralQ[s]/127f,minY[s],minY[s]+span[s]);
    }

    /** Encoded size in bytes of this chunk as {@link #write} produces it. */
    public int encodedSize() {
        int size=4+4+8+1+2+COLUMN_BYTES*count;
        for(var s:scales)size+=varLongSize(s.key())+2+2+varLongSize(s.rampStart());
        return size;
    }

    /** Writes the {@code river_flow_chunk_v1} body (3.2.2). A chunk with no column is never sent. */
    public void write(DataOutput out) throws IOException {
        if(count==0)throw new IllegalStateException("an empty flow chunk is never encoded");
        out.writeInt(chunkX);out.writeInt(chunkZ);out.writeLong(identity);
        out.writeByte(scales.length);
        for(var s:scales) {
            writeVarLong(out,s.key());out.writeShort(s.fromQ());out.writeShort(s.toQ());writeVarLong(out,s.rampStart());
        }
        out.writeShort(count);
        for(int i=0;i<count;i++) {
            out.writeByte(local[i]);out.writeShort(minY[i]);out.writeByte(span[i]);out.writeShort(angleQ[i]);
            out.writeShort(speedQ[i]);out.writeByte(scaleIndex[i]);out.writeByte(rapidByte[i]);out.writeByte(lateralQ[i]);
        }
    }

    /**
     * Decodes and validates a {@code river_flow_chunk_v1} body: foreign identity, scale count outside 1 to 32, duplicate
     * scale keys, column count outside 1 to 256, duplicate or out-of-range locals, a scale index at or beyond the scale
     * count, a lateral of -128 and a negative ramp start all throw a {@link DecodeException}.
     */
    public static RiverFlowChunk read(DataInput in,long expectedIdentity) throws IOException {
        int cx=in.readInt(),cz=in.readInt();
        long id=in.readLong();
        if(id!=expectedIdentity)throw new DecodeException("foreign field identity",true);
        int scaleCount=in.readUnsignedByte();
        if(scaleCount<1||scaleCount>MAX_SCALES)throw new DecodeException("scale count "+scaleCount,false);
        Scale[] table=new Scale[scaleCount];
        for(int i=0;i<scaleCount;i++) {
            long key=readVarLong(in);int from=in.readUnsignedShort(),to=in.readUnsignedShort();long ramp=readVarLong(in);
            if(ramp<0)throw new DecodeException("negative ramp start",false);
            for(int j=0;j<i;j++)if(table[j].key()==key)throw new DecodeException("duplicate scale key",false);
            table[i]=new Scale(key,from,to,ramp);
        }
        int n=in.readUnsignedShort();
        if(n<1||n>COLUMNS)throw new DecodeException("column count "+n,false);
        short[] slotOf=new short[COLUMNS];Arrays.fill(slotOf,(short)-1);
        int[] local=new int[n],minY=new int[n],span=new int[n],angle=new int[n],speed=new int[n],index=new int[n],rapid=new int[n],lat=new int[n];
        for(int i=0;i<n;i++) {
            local[i]=in.readUnsignedByte();
            if(slotOf[local[i]]>=0)throw new DecodeException("duplicate local "+local[i],false);
            slotOf[local[i]]=(short)i;
            minY[i]=in.readShort();span[i]=in.readUnsignedByte();angle[i]=in.readUnsignedShort();speed[i]=in.readUnsignedShort();
            index[i]=in.readUnsignedByte();
            if(index[i]>=scaleCount)throw new DecodeException("scale index "+index[i]+" of "+scaleCount,false);
            rapid[i]=in.readUnsignedByte();lat[i]=in.readByte();
            if(lat[i]==-128)throw new DecodeException("lateral -128",false);
        }
        return new RiverFlowChunk(cx,cz,id,table,slotOf,n,local,minY,span,angle,speed,index,rapid,lat);
    }

    static void writeVarLong(DataOutput out,long value) throws IOException {
        while((value&~0x7FL)!=0) {out.writeByte((int)((value&0x7F)|0x80));value>>>=7;}
        out.writeByte((int)value);
    }

    static long readVarLong(DataInput in) throws IOException {
        long value=0;
        for(int shift=0;shift<70;shift+=7) {
            int b=in.readUnsignedByte();
            if(shift==63&&(b&0x7E)!=0)throw new DecodeException("varlong overflow",false);
            value|=(long)(b&0x7F)<<shift;
            if((b&0x80)==0)return value;
        }
        throw new DecodeException("varlong too long",false);
    }

    static int varLongSize(long value) {
        int size=1;
        while((value&~0x7FL)!=0) {size++;value>>>=7;}
        return size;
    }
}
