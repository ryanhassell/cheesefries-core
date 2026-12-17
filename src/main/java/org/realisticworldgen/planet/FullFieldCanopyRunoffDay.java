package org.realisticworldgen.planet;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32C;

/** Pure complete-day adapter that creates the sole replacement runoff budget for every canopy cell. */
public final class FullFieldCanopyRunoffDay {
    public static final int CHECKPOINT_SCHEMA=1;
    public static final int MAX_CHECKPOINT_BYTES=48*1024*1024;
    private static final int CHECKPOINT_MAGIC=0x52574352;
    private FullFieldCanopyRunoffDay() {}

    public record Authority(String sourceId,long modelFingerprint,long forcingPolicyId) {
        public Authority {
            if(sourceId==null||sourceId.isBlank()||sourceId.length()>80)
                throw new IllegalArgumentException("invalid canopy runoff source");
        }
        public String checkpointSource() {
            return sourceId+"/model-"+Long.toUnsignedString(modelFingerprint,16)
                +"/forcing-"+Long.toUnsignedString(forcingPolicyId,16);
        }
    }

    public static final class Prepared {
        private final Authority authority;private final long dayStart;
        private final FullFieldCanopyWater.State previous;private final FullFieldCanopyWater.Result canopy;private final double[] rates;
        private Prepared(Authority authority,long dayStart,FullFieldCanopyWater.State previous,
                         FullFieldCanopyWater.Result canopy,double[] rates) {
            this.authority=authority;this.dayStart=dayStart;this.previous=previous;this.canopy=canopy;this.rates=rates;
        }
        public Authority authority(){return authority;}public long dayStart(){return dayStart;}
        public FullFieldCanopyWater.State nextCanopyState(){return canopy.state();}
        public int budgetCount(){return rates.length;}public double rate(int cell){return rates[cell];}
        /** The span {@code [from,to)} of this day's prepared rate field, as a river runoff forcing. */
        public SurfaceRiverRunoffForcing forcing(long fromTickInclusive,long toTickExclusive) {
            long dayEnd=dayStart+Year.TICKS_A_DAY;
            if(fromTickInclusive<dayStart||toTickExclusive>dayEnd||toTickExclusive<=fromTickInclusive)
                throw new IllegalArgumentException("runoff slice is outside prepared canopy day");
            return new SurfaceRiverRunoffForcing(fromTickInclusive,toTickExclusive,rates);
        }
        public long retainedBytes(){return previous.storageBytes()+canopy.state().storageBytes()+8L*rates.length;}
        public Checkpoint checkpoint(){return new Checkpoint(authority,dayStart,previous,canopy.state(),rates);}
    }

    /** One atomic prepared-day payload: both canopy endpoints and the exact complete rate field. */
    public static final class Checkpoint {
        private final Authority authority;private final long dayStart;
        private final FullFieldCanopyWater.State previous,terminal;private final double[] rates;
        public Checkpoint(Authority authority,long dayStart,FullFieldCanopyWater.State previous,
                          FullFieldCanopyWater.State terminal,double[] rates) {
            if(authority==null||previous==null||terminal==null||rates==null)
                throw new IllegalArgumentException("complete canopy runoff checkpoint required");
            String source=authority.checkpointSource();long dayEnd=Math.addExact(dayStart,Year.TICKS_A_DAY);
            if(dayStart<0||dayStart%Year.TICKS_A_DAY!=0||!previous.sourceId().equals(source)
                    ||!terminal.sourceId().equals(source)||previous.endTick()!=dayStart||terminal.endTick()!=dayEnd
                    ||previous.cellCount()!=terminal.cellCount()||rates.length!=previous.cellCount())
                throw new IllegalArgumentException("inconsistent canopy runoff checkpoint");
            for(double rate:rates)if(!Double.isFinite(rate)||rate<0||rate>SurfaceRiverRunoffForcing.MAX_CELL_RATE)
                throw new IllegalArgumentException("invalid checkpoint runoff rate");
            this.authority=authority;this.dayStart=dayStart;this.previous=previous;this.terminal=terminal;this.rates=rates.clone();
        }
        public Authority authority(){return authority;}public long dayStart(){return dayStart;}
        public FullFieldCanopyWater.State previous(){return previous;}public FullFieldCanopyWater.State terminal(){return terminal;}
        public int cellCount(){return rates.length;}public double rate(int cell){return rates[cell];}
        public SurfaceRiverRunoffForcing forcing(long from,long to){long end=dayStart+Year.TICKS_A_DAY;if(from<dayStart||to>end||to<=from)throw new IllegalArgumentException("slice outside checkpoint day");return new SurfaceRiverRunoffForcing(from,to,rates);}
    }

    /** Calls WeatherRunoffAdapter.budget exactly once per cell, using only that cell's replacement precipitation. */
    public static Prepared prepare(WeatherRunoffAdapter runoff,Authority authority,long dayStart,
                                   FullFieldCanopyWater.State previous,FullFieldCanopyWater.DayForcing forcing) {
        if(runoff==null||authority==null||previous==null||forcing==null)
            throw new IllegalArgumentException("complete canopy runoff preparation required");
        String source=authority.checkpointSource();
        if(previous.cellCount()!=runoff.cellCount())throw new IllegalArgumentException("canopy and runoff cell counts differ");
        var canopy=FullFieldCanopyWater.step(previous,source,dayStart,forcing);
        double[] rates=new double[previous.cellCount()];
        for(int cell=0;cell<rates.length;cell++)rates[cell]=runoff.budget(cell,canopy.runoffReplacement(cell),
            Year.TICKS_A_DAY).runoffRateM3PerTick();
        return new Prepared(authority,dayStart,previous,canopy,rates);
    }

    public static byte[] encode(Checkpoint checkpoint) {
        if(checkpoint==null)throw new IllegalArgumentException("canopy runoff checkpoint required");
        try {
            byte[] source=checkpoint.authority.sourceId().getBytes(StandardCharsets.UTF_8);
            byte[] previous=FullFieldCanopyWater.encode(checkpoint.previous),terminal=FullFieldCanopyWater.encode(checkpoint.terminal);
            var bytes=new ByteArrayOutputStream(64+source.length+previous.length+terminal.length+checkpoint.rates.length*8);
            var out=new DataOutputStream(bytes);out.writeInt(CHECKPOINT_MAGIC);out.writeInt(CHECKPOINT_SCHEMA);
            out.writeInt(source.length);out.write(source);out.writeLong(checkpoint.authority.modelFingerprint());
            out.writeLong(checkpoint.authority.forcingPolicyId());out.writeLong(checkpoint.dayStart);
            out.writeInt(previous.length);out.write(previous);out.writeInt(terminal.length);out.write(terminal);
            out.writeInt(checkpoint.rates.length);for(double rate:checkpoint.rates)out.writeDouble(rate);out.flush();
            byte[] body=bytes.toByteArray();var crc=new CRC32C();crc.update(body,0,body.length);out.writeInt((int)crc.getValue());out.flush();
            byte[] encoded=bytes.toByteArray();if(encoded.length>MAX_CHECKPOINT_BYTES)throw new IllegalArgumentException("canopy runoff checkpoint exceeds byte bound");return encoded;
        } catch(IOException impossible){throw new AssertionError(impossible);}
    }

    public static Checkpoint decode(byte[] encoded) {
        if(encoded==null||encoded.length<52||encoded.length>MAX_CHECKPOINT_BYTES)
            throw new IllegalArgumentException("invalid canopy runoff checkpoint size");
        try {
            int bodyLength=encoded.length-4;var crc=new CRC32C();crc.update(encoded,0,bodyLength);
            int expected=((encoded[bodyLength]&255)<<24)|((encoded[bodyLength+1]&255)<<16)|((encoded[bodyLength+2]&255)<<8)|(encoded[bodyLength+3]&255);
            if((int)crc.getValue()!=expected)throw new IllegalArgumentException("canopy runoff checkpoint checksum mismatch");
            var in=new DataInputStream(new ByteArrayInputStream(encoded,0,bodyLength));
            if(in.readInt()!=CHECKPOINT_MAGIC||in.readInt()!=CHECKPOINT_SCHEMA)throw new IllegalArgumentException("unsupported canopy runoff checkpoint");
            int sourceLength=in.readInt();if(sourceLength<1||sourceLength>320)throw new IllegalArgumentException("invalid checkpoint source bytes");
            byte[] sourceBytes=in.readNBytes(sourceLength);String source=new String(sourceBytes,StandardCharsets.UTF_8);
            if(!Arrays.equals(sourceBytes,source.getBytes(StandardCharsets.UTF_8)))throw new IllegalArgumentException("invalid UTF-8 checkpoint source");
            var authority=new Authority(source,in.readLong(),in.readLong());long dayStart=in.readLong();
            byte[] previous=readBlob(in),terminal=readBlob(in);int cells=in.readInt();
            if(cells<1||cells>FullFieldCanopyWater.MAX_CELLS||in.available()!=cells*8)
                throw new IllegalArgumentException("invalid checkpoint rate payload");
            double[] rates=new double[cells];for(int cell=0;cell<cells;cell++)rates[cell]=in.readDouble();
            return new Checkpoint(authority,dayStart,FullFieldCanopyWater.decode(previous),FullFieldCanopyWater.decode(terminal),rates);
        } catch(IOException e){throw new IllegalArgumentException("invalid canopy runoff checkpoint",e);}
    }

    private static byte[] readBlob(DataInputStream in)throws IOException {
        int length=in.readInt();if(length<28||length>MAX_CHECKPOINT_BYTES/2||length>in.available())
            throw new IllegalArgumentException("invalid embedded canopy state length");
        return in.readNBytes(length);
    }
}
