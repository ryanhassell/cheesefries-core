package org.realisticworldgen.planet;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32C;

/**
 * Pure complete-slice sibling of {@link FullFieldCanopyRunoffDay}: the canopy of one ledger slice (a multiple of 1,200
 * ticks, at most a day) and the sole replacement runoff budget of every cell over that slice. A day-long slice that begins
 * on a weather-day boundary is the day class bit for bit: same rates, same terminal state, and the old checkpoint
 * schema 1 bytes. Any other slice writes {@link #CHECKPOINT_SCHEMA} 2, which adds the slice length.
 */
public final class FullFieldCanopyRunoffSlice {
    public static final int CHECKPOINT_SCHEMA=2;
    public static final int MAX_CHECKPOINT_BYTES=FullFieldCanopyRunoffDay.MAX_CHECKPOINT_BYTES;
    private static final int CHECKPOINT_MAGIC=0x52574352;
    private FullFieldCanopyRunoffSlice() {}

    static void checkSlice(long sliceStart,long sliceTicks) {
        if(sliceStart<0||sliceStart%FullFieldCanopyWater.CURSOR_QUANTUM!=0||sliceTicks<=0||sliceTicks>Year.TICKS_A_DAY
                ||sliceTicks%FullFieldCanopyWater.CURSOR_QUANTUM!=0)
            throw new IllegalArgumentException("canopy runoff slice must be whole 1,200-tick slices, at most one day");
    }
    private static boolean dayShaped(long sliceStart,long sliceTicks){return sliceTicks==Year.TICKS_A_DAY&&sliceStart%Year.TICKS_A_DAY==0;}

    public static final class Prepared {
        private final FullFieldCanopyRunoffDay.Authority authority;private final long sliceStart,sliceTicks;
        private final FullFieldCanopyWater.State previous;private final FullFieldCanopyWater.Result canopy;private final double[] rates;
        private Prepared(FullFieldCanopyRunoffDay.Authority authority,long sliceStart,long sliceTicks,
                         FullFieldCanopyWater.State previous,FullFieldCanopyWater.Result canopy,double[] rates) {
            this.authority=authority;this.sliceStart=sliceStart;this.sliceTicks=sliceTicks;
            this.previous=previous;this.canopy=canopy;this.rates=rates;
        }
        public FullFieldCanopyRunoffDay.Authority authority(){return authority;}
        public long sliceStart(){return sliceStart;}public long sliceTicks(){return sliceTicks;}
        public FullFieldCanopyWater.State nextCanopyState(){return canopy.state();}
        public FullFieldCanopyWater.Result canopy(){return canopy;}
        public int budgetCount(){return rates.length;}public double rate(int cell){return rates[cell];}
        /** The runoff of any canonical sub-interval of this slice: the rate is constant over the slice. */
        public SurfaceRiverRunoffForcing forcing(long fromTickInclusive,long toTickExclusive) {
            if(fromTickInclusive<sliceStart||toTickExclusive>sliceStart+sliceTicks||toTickExclusive<=fromTickInclusive)
                throw new IllegalArgumentException("runoff interval is outside prepared canopy slice");
            return new SurfaceRiverRunoffForcing(fromTickInclusive,toTickExclusive,rates);
        }
        public long retainedBytes(){return previous.storageBytes()+canopy.state().storageBytes()+8L*rates.length;}
        public Checkpoint checkpoint(){return new Checkpoint(authority,sliceStart,sliceTicks,previous,canopy.state(),rates);}
    }

    /** One atomic prepared-slice payload: both canopy endpoints and the exact complete rate field. */
    public static final class Checkpoint {
        private final FullFieldCanopyRunoffDay.Authority authority;private final long sliceStart,sliceTicks;
        private final FullFieldCanopyWater.State previous,terminal;private final double[] rates;
        public Checkpoint(FullFieldCanopyRunoffDay.Authority authority,long sliceStart,long sliceTicks,
                          FullFieldCanopyWater.State previous,FullFieldCanopyWater.State terminal,double[] rates) {
            if(authority==null||previous==null||terminal==null||rates==null)
                throw new IllegalArgumentException("complete canopy runoff checkpoint required");
            checkSlice(sliceStart,sliceTicks);
            String source=authority.checkpointSource();long end=Math.addExact(sliceStart,sliceTicks);
            if(!previous.sourceId().equals(source)||!terminal.sourceId().equals(source)||previous.endTick()!=sliceStart
                    ||terminal.endTick()!=end||previous.cellCount()!=terminal.cellCount()||rates.length!=previous.cellCount())
                throw new IllegalArgumentException("inconsistent canopy runoff checkpoint");
            for(double rate:rates)if(!Double.isFinite(rate)||rate<0||rate>SurfaceRiverRunoffForcing.MAX_CELL_RATE)
                throw new IllegalArgumentException("invalid checkpoint runoff rate");
            this.authority=authority;this.sliceStart=sliceStart;this.sliceTicks=sliceTicks;
            this.previous=previous;this.terminal=terminal;this.rates=rates.clone();
        }
        public FullFieldCanopyRunoffDay.Authority authority(){return authority;}
        public long sliceStart(){return sliceStart;}public long sliceTicks(){return sliceTicks;}
        public FullFieldCanopyWater.State previous(){return previous;}public FullFieldCanopyWater.State terminal(){return terminal;}
        public int cellCount(){return rates.length;}public double rate(int cell){return rates[cell];}
        public SurfaceRiverRunoffForcing forcing(long from,long to) {
            if(from<sliceStart||to>sliceStart+sliceTicks||to<=from)throw new IllegalArgumentException("interval outside checkpoint slice");
            return new SurfaceRiverRunoffForcing(from,to,rates);
        }
    }

    /**
     * Calls WeatherRunoffAdapter.budget exactly once per cell, using only that cell's replacement precipitation, and
     * credits it over {@code sliceTicks} (a coarse slice is credited over its own length).
     */
    public static Prepared prepare(WeatherRunoffAdapter runoff,FullFieldCanopyRunoffDay.Authority authority,long sliceStart,
                                   long sliceTicks,FullFieldCanopyWater.State previous,FullFieldCanopyWater.DayForcing forcing) {
        if(runoff==null||authority==null||previous==null||forcing==null)
            throw new IllegalArgumentException("complete canopy runoff preparation required");
        checkSlice(sliceStart,sliceTicks);
        String source=authority.checkpointSource();
        if(previous.cellCount()!=runoff.cellCount())throw new IllegalArgumentException("canopy and runoff cell counts differ");
        // A day-long slice goes through the day step itself, so the equality with the day class is by construction.
        var canopy=dayShaped(sliceStart,sliceTicks)?FullFieldCanopyWater.step(previous,source,sliceStart,forcing)
            :FullFieldCanopyWater.stepSlice(previous,source,sliceStart,sliceTicks,forcing);
        double[] rates=new double[previous.cellCount()];
        for(int cell=0;cell<rates.length;cell++)rates[cell]=runoff.budget(cell,canopy.runoffReplacement(cell),sliceTicks).runoffRateM3PerTick();
        return new Prepared(authority,sliceStart,sliceTicks,previous,canopy,rates);
    }

    /** A day-long slice on a day boundary is written in the day class's schema 1 bytes; every other slice in schema 2. */
    public static byte[] encode(Checkpoint checkpoint) {
        if(checkpoint==null)throw new IllegalArgumentException("canopy runoff checkpoint required");
        return encode(checkpoint,dayShaped(checkpoint.sliceStart,checkpoint.sliceTicks)?FullFieldCanopyRunoffDay.CHECKPOINT_SCHEMA:CHECKPOINT_SCHEMA);
    }

    public static byte[] encode(Checkpoint checkpoint,int schema) {
        if(checkpoint==null)throw new IllegalArgumentException("canopy runoff checkpoint required");
        if(schema==FullFieldCanopyRunoffDay.CHECKPOINT_SCHEMA) {
            if(!dayShaped(checkpoint.sliceStart,checkpoint.sliceTicks))
                throw new IllegalArgumentException("old canopy runoff schema holds only a whole weather day");
            return FullFieldCanopyRunoffDay.encode(new FullFieldCanopyRunoffDay.Checkpoint(checkpoint.authority,
                checkpoint.sliceStart,checkpoint.previous,checkpoint.terminal,checkpoint.rates));
        }
        if(schema!=CHECKPOINT_SCHEMA)throw new IllegalArgumentException("unknown canopy runoff schema");
        try {
            byte[] source=checkpoint.authority.sourceId().getBytes(StandardCharsets.UTF_8);
            byte[] previous=FullFieldCanopyWater.encode(checkpoint.previous),terminal=FullFieldCanopyWater.encode(checkpoint.terminal);
            var bytes=new ByteArrayOutputStream(72+source.length+previous.length+terminal.length+checkpoint.rates.length*8);
            var out=new DataOutputStream(bytes);out.writeInt(CHECKPOINT_MAGIC);out.writeInt(CHECKPOINT_SCHEMA);
            out.writeInt(source.length);out.write(source);out.writeLong(checkpoint.authority.modelFingerprint());
            out.writeLong(checkpoint.authority.forcingPolicyId());out.writeLong(checkpoint.sliceStart);out.writeLong(checkpoint.sliceTicks);
            out.writeInt(previous.length);out.write(previous);out.writeInt(terminal.length);out.write(terminal);
            out.writeInt(checkpoint.rates.length);for(double rate:checkpoint.rates)out.writeDouble(rate);out.flush();
            byte[] body=bytes.toByteArray();var crc=new CRC32C();crc.update(body,0,body.length);out.writeInt((int)crc.getValue());out.flush();
            byte[] encoded=bytes.toByteArray();if(encoded.length>MAX_CHECKPOINT_BYTES)throw new IllegalArgumentException("canopy runoff checkpoint exceeds byte bound");return encoded;
        } catch(IOException impossible){throw new AssertionError(impossible);}
    }

    /** Reads schema 1 as a day-long slice and schema 2 as written. */
    public static Checkpoint decode(byte[] encoded) {
        if(encoded==null||encoded.length<52||encoded.length>MAX_CHECKPOINT_BYTES)
            throw new IllegalArgumentException("invalid canopy runoff checkpoint size");
        int schema=((encoded[4]&255)<<24)|((encoded[5]&255)<<16)|((encoded[6]&255)<<8)|(encoded[7]&255);
        if(schema==FullFieldCanopyRunoffDay.CHECKPOINT_SCHEMA) {
            var day=FullFieldCanopyRunoffDay.decode(encoded);
            double[] rates=new double[day.cellCount()];for(int cell=0;cell<rates.length;cell++)rates[cell]=day.rate(cell);
            return new Checkpoint(day.authority(),day.dayStart(),Year.TICKS_A_DAY,day.previous(),day.terminal(),rates);
        }
        try {
            int bodyLength=encoded.length-4;var crc=new CRC32C();crc.update(encoded,0,bodyLength);
            int expected=((encoded[bodyLength]&255)<<24)|((encoded[bodyLength+1]&255)<<16)|((encoded[bodyLength+2]&255)<<8)|(encoded[bodyLength+3]&255);
            if((int)crc.getValue()!=expected)throw new IllegalArgumentException("canopy runoff checkpoint checksum mismatch");
            var in=new DataInputStream(new ByteArrayInputStream(encoded,0,bodyLength));
            if(in.readInt()!=CHECKPOINT_MAGIC||in.readInt()!=CHECKPOINT_SCHEMA)throw new IllegalArgumentException("unsupported canopy runoff checkpoint");
            int sourceLength=in.readInt();if(sourceLength<1||sourceLength>320)throw new IllegalArgumentException("invalid checkpoint source bytes");
            byte[] sourceBytes=in.readNBytes(sourceLength);String source=new String(sourceBytes,StandardCharsets.UTF_8);
            if(!Arrays.equals(sourceBytes,source.getBytes(StandardCharsets.UTF_8)))throw new IllegalArgumentException("invalid UTF-8 checkpoint source");
            var authority=new FullFieldCanopyRunoffDay.Authority(source,in.readLong(),in.readLong());long sliceStart=in.readLong(),sliceTicks=in.readLong();
            byte[] previous=readBlob(in),terminal=readBlob(in);int cells=in.readInt();
            if(cells<1||cells>FullFieldCanopyWater.MAX_CELLS||in.available()!=cells*8)
                throw new IllegalArgumentException("invalid checkpoint rate payload");
            double[] rates=new double[cells];for(int cell=0;cell<cells;cell++)rates[cell]=in.readDouble();
            return new Checkpoint(authority,sliceStart,sliceTicks,FullFieldCanopyWater.decode(previous),FullFieldCanopyWater.decode(terminal),rates);
        } catch(IOException e){throw new IllegalArgumentException("invalid canopy runoff checkpoint",e);}
    }

    private static byte[] readBlob(DataInputStream in)throws IOException {
        int length=in.readInt();if(length<28||length>MAX_CHECKPOINT_BYTES/2||length>in.available())
            throw new IllegalArgumentException("invalid embedded canopy state length");
        return in.readNBytes(length);
    }
}
