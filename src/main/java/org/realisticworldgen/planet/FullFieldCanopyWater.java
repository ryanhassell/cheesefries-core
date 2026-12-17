package org.realisticworldgen.planet;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32C;

/** Pure dense whole-planet canopy store with one exact slice cursor (a day-long slice is the old daily step) and deterministic checkpoint bytes. */
public final class FullFieldCanopyWater {
    /** The day schema: written whenever the cursor sits on a weather-day boundary, so an un-switched world keeps its bytes. */
    public static final int SCHEMA=1;
    /** The slice schema: the same layout, but the cursor may sit on any multiple of {@link #CURSOR_QUANTUM}. */
    public static final int SLICE_SCHEMA=2;
    /** One ledger slice in ticks (LedgerSliceStore.SLICE_TICKS); every canopy cursor and slice length is a multiple of it. */
    public static final long CURSOR_QUANTUM=1_200;
    public static final int MAX_CELLS=6*512*512;
    public static final int MAX_SOURCE_LENGTH=128;
    private static final int MAGIC=0x52574743;
    private FullFieldCanopyWater() {}

    public record CellForcing(CellPrecipitation precipitation,double cover,double capacityMm,
                              double drainFraction,double evaporationDemandMm) {
        public CellForcing { if(precipitation==null)throw new IllegalArgumentException("cell precipitation required"); }
    }
    /**
     * One cell's canopy parameters. The drain fraction and the evaporation demand are per-DAY quantities (the day path
     * applies them as given); {@link #stepSlice} scales them to the slice length.
     */
    @FunctionalInterface public interface DayForcing { CellForcing cell(int cell); }

    public static final class State {
        private final String sourceId;private final long endTick;private final double[] retainedMm;
        public State(String sourceId,long endTick,double[] retainedMm) {
            validateSource(sourceId);
            if(endTick<0||endTick%CURSOR_QUANTUM!=0)throw new IllegalArgumentException("canopy cursor must be a nonnegative slice boundary");
            if(retainedMm==null||retainedMm.length<1||retainedMm.length>MAX_CELLS)throw new IllegalArgumentException("invalid full-field canopy cell count");
            this.sourceId=sourceId;this.endTick=endTick;this.retainedMm=retainedMm.clone();
            for(double value:this.retainedMm)new CanopySurfacePrecipitation.State(value);
        }
        public String sourceId(){return sourceId;}public long endTick(){return endTick;}public int cellCount(){return retainedMm.length;}
        public double retainedMm(int cell){return retainedMm[cell];}public double[] copyRetainedMm(){return retainedMm.clone();}
        public long storageBytes(){return 8L*retainedMm.length;}
    }

    public static final class Result {
        private final State state;private final double[] groundLiquidMm,snowMm;
        private final double previousMm,liquidMm,directMm,throughfallMm,evaporationMm,retainedMm,closureErrorMm;
        private Result(State state,double[] groundLiquidMm,double[] snowMm,double previousMm,double liquidMm,
                       double directMm,double throughfallMm,double evaporationMm,double retainedMm,double closureErrorMm) {
            this.state=state;this.groundLiquidMm=groundLiquidMm;this.snowMm=snowMm;this.previousMm=previousMm;
            this.liquidMm=liquidMm;this.directMm=directMm;this.throughfallMm=throughfallMm;
            this.evaporationMm=evaporationMm;this.retainedMm=retainedMm;this.closureErrorMm=closureErrorMm;
        }
        public State state(){return state;}public int replacementCount(){return groundLiquidMm.length;}
        public CellPrecipitation runoffReplacement(int cell){double total=groundLiquidMm[cell]+snowMm[cell];return new CellPrecipitation(total,total==0?0:groundLiquidMm[cell]/total);}
        public double previousMm(){return previousMm;}public double liquidMm(){return liquidMm;}public double directMm(){return directMm;}
        public double throughfallMm(){return throughfallMm;}public double evaporationMm(){return evaporationMm;}
        public double retainedMm(){return retainedMm;}public double closureErrorMm(){return closureErrorMm;}
        public long workingBytes(){return 16L*groundLiquidMm.length+state.storageBytes();}
    }

    /** Advances every cell exactly once across one full weather day. */
    public static Result step(State previous,String sourceId,long startTick,DayForcing forcing) {
        if(previous==null||forcing==null)throw new IllegalArgumentException("full-field canopy state and forcing required");
        validateSource(sourceId);
        if(!previous.sourceId.equals(sourceId))throw new IllegalArgumentException("full-field canopy source changed");
        if(previous.endTick!=startTick||startTick<0||startTick%Year.TICKS_A_DAY!=0)
            throw new IllegalArgumentException("full-field canopy day does not begin at exact cursor");
        return advance(previous,sourceId,startTick,Year.TICKS_A_DAY,forcing);
    }

    /**
     * Advances every cell exactly once across one slice of {@code sliceTicks} (a multiple of 1,200, at most one day).
     * The forcing carries per-day drain and demand; the drain compounds to the day's value over a day of slices and the
     * demand scales linearly, so a day-long slice is {@link #step} bit for bit. The water budget closes per slice.
     */
    public static Result stepSlice(State previous,String sourceId,long startTick,long sliceTicks,DayForcing forcing) {
        if(previous==null||forcing==null)throw new IllegalArgumentException("full-field canopy state and forcing required");
        validateSource(sourceId);
        if(!previous.sourceId.equals(sourceId))throw new IllegalArgumentException("full-field canopy source changed");
        if(sliceTicks<=0||sliceTicks>Year.TICKS_A_DAY||sliceTicks%CURSOR_QUANTUM!=0)
            throw new IllegalArgumentException("canopy slice length must be a multiple of 1,200 ticks up to one day");
        if(previous.endTick!=startTick||startTick<0||startTick%CURSOR_QUANTUM!=0)
            throw new IllegalArgumentException("full-field canopy slice does not begin at exact cursor");
        return advance(previous,sourceId,startTick,sliceTicks,forcing);
    }

    private static Result advance(State previous,String sourceId,long startTick,long sliceTicks,DayForcing forcing) {
        long endTick=Math.addExact(startTick,sliceTicks);int n=previous.retainedMm.length;
        boolean scaled=sliceTicks!=Year.TICKS_A_DAY;double share=sliceTicks/(double)Year.TICKS_A_DAY;
        double[] next=new double[n],ground=new double[n],snow=new double[n];
        double oldSum=0,liquidSum=0,directSum=0,throughSum=0,evapSum=0,nextSum=0;
        for(int cell=0;cell<n;cell++) {
            var input=forcing.cell(cell);if(input==null)throw new IllegalArgumentException("missing canopy forcing cell "+cell);
            double drain=input.drainFraction(),demand=input.evaporationDemandMm();
            if(scaled){drain=1-Math.pow(1-drain,share);demand=demand*share;}
            var partition=CanopySurfacePrecipitation.step(new CanopySurfacePrecipitation.State(previous.retainedMm[cell]),
                input.precipitation(),input.cover(),input.capacityMm(),drain,demand);
            oldSum+=previous.retainedMm[cell];liquidSum+=partition.liquidPrecipitationMm();directSum+=partition.directRainMm();
            throughSum+=partition.delayedThroughfallMm();evapSum+=partition.canopyEvaporationMm();
            nextSum+=next[cell]=partition.state().retainedCanopyMm();ground[cell]=partition.directRainMm()+partition.delayedThroughfallMm();
            snow[cell]=input.precipitation().snowWaterEquivalentMm();
        }
        double closure=oldSum+liquidSum-directSum-throughSum-evapSum-nextSum;
        return new Result(new State(sourceId,endTick,next),ground,snow,oldSum,liquidSum,directSum,throughSum,evapSum,nextSum,closure);
    }

    /**
     * Stable schema/checksum representation suitable for one dense checkpoint blob. A cursor on a weather-day boundary
     * is written in the old schema {@link #SCHEMA} (byte for byte what a day-only world has always written); any other
     * cursor needs {@link #SLICE_SCHEMA}.
     */
    public static byte[] encode(State state) {
        if(state==null)throw new IllegalArgumentException("full-field canopy state required");
        return encode(state,state.endTick%Year.TICKS_A_DAY==0?SCHEMA:SLICE_SCHEMA);
    }

    /** Writes the named schema; the old schema is refused for a cursor that is not a weather-day boundary. */
    public static byte[] encode(State state,int schema) {
        if(state==null)throw new IllegalArgumentException("full-field canopy state required");
        if(schema!=SCHEMA&&schema!=SLICE_SCHEMA)throw new IllegalArgumentException("unknown full-field canopy schema");
        if(schema==SCHEMA&&state.endTick%Year.TICKS_A_DAY!=0)
            throw new IllegalArgumentException("old canopy schema holds only a daily cursor");
        try {
            var bytes=new ByteArrayOutputStream(32+state.sourceId.length()+state.retainedMm.length*8);
            var out=new DataOutputStream(bytes);byte[] source=state.sourceId.getBytes(StandardCharsets.UTF_8);
            out.writeInt(MAGIC);out.writeInt(schema);out.writeInt(source.length);out.write(source);out.writeLong(state.endTick);
            out.writeInt(state.retainedMm.length);for(double value:state.retainedMm)out.writeDouble(value);out.flush();
            byte[] body=bytes.toByteArray();var crc=new CRC32C();crc.update(body,0,body.length);out.writeInt((int)crc.getValue());out.flush();
            return bytes.toByteArray();
        } catch(IOException impossible){throw new AssertionError(impossible);}
    }

    public static State decode(byte[] encoded) {
        if(encoded==null||encoded.length<28)throw new IllegalArgumentException("truncated full-field canopy checkpoint");
        try {
            int bodyLength=encoded.length-4;var crc=new CRC32C();crc.update(encoded,0,bodyLength);
            int expected=((encoded[bodyLength]&255)<<24)|((encoded[bodyLength+1]&255)<<16)|((encoded[bodyLength+2]&255)<<8)|(encoded[bodyLength+3]&255);
            if((int)crc.getValue()!=expected)throw new IllegalArgumentException("full-field canopy checksum mismatch");
            var in=new DataInputStream(new ByteArrayInputStream(encoded,0,bodyLength));
            if(in.readInt()!=MAGIC)throw new IllegalArgumentException("unsupported full-field canopy checkpoint");
            int schema=in.readInt();if(schema!=SCHEMA&&schema!=SLICE_SCHEMA)throw new IllegalArgumentException("unsupported full-field canopy checkpoint");
            int sourceLength=in.readInt();if(sourceLength<1||sourceLength>MAX_SOURCE_LENGTH*4)throw new IllegalArgumentException("invalid canopy source bytes");
            String source=new String(in.readNBytes(sourceLength),StandardCharsets.UTF_8);long endTick=in.readLong();int cells=in.readInt();
            if(cells<1||cells>MAX_CELLS||in.available()!=cells*8)throw new IllegalArgumentException("invalid canopy checkpoint cell payload");
            if(schema==SCHEMA&&endTick%Year.TICKS_A_DAY!=0)throw new IllegalArgumentException("old canopy schema holds only a daily cursor");
            double[] retained=new double[cells];for(int i=0;i<cells;i++)retained[i]=in.readDouble();
            return new State(source,endTick,retained);
        } catch(IOException e){throw new IllegalArgumentException("invalid full-field canopy checkpoint",e);}
    }

    public static long digest(State state) {
        long h=Noise.mix(state.sourceId.hashCode()^state.endTick);
        for(double value:state.retainedMm)h=Noise.mix(h^Double.doubleToLongBits(value));return h;
    }
    private static void validateSource(String sourceId){if(sourceId==null||sourceId.isBlank()||sourceId.length()>MAX_SOURCE_LENGTH)throw new IllegalArgumentException("invalid full-field canopy source");}
}
