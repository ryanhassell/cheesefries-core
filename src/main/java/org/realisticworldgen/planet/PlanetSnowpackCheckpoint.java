package org.realisticworldgen.planet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.zip.CRC32;

/** Complete-grid daily snow authority for the live exactly-once thermal, wind-transport, projection and runoff handoff. */
public final class PlanetSnowpackCheckpoint {
    public static final int MAX_CELLS=6*512*512,BYTES_PER_CELL=48;
    public static final int LEGACY_BYTES_PER_CELL=32;
    private static final int MAGIC=0x52575350,SCHEMA=2,SLICE_SCHEMA=3,HEADER_BYTES=52;
    /** Ticks of the shortest closed ledger slice; a slice cursor is a multiple of it (LedgerSliceStore.SLICE_TICKS). */
    public static final long SLICE_TICKS=1_200L;
    public static final int MAX_ENCODED_BYTES=HEADER_BYTES+MAX_CELLS*BYTES_PER_CELL+4;

    public record Source(long modelFingerprint,long forcingPolicyId,long snowPolicyId,int cells,long identity) {
        public Source(long modelFingerprint,long forcingPolicyId,long snowPolicyId,int cells) {
            this(modelFingerprint,forcingPolicyId,snowPolicyId,cells,identity(modelFingerprint,forcingPolicyId,snowPolicyId,cells));
        }
        public Source {
            if(cells<1||cells>MAX_CELLS||identity!=identity(modelFingerprint,forcingPolicyId,snowPolicyId,cells))
                throw new IllegalArgumentException("invalid planet snowpack source");
        }
        private static long identity(long model,long forcing,long snow,int cells) {
            return Noise.mix(0x504c414e4554534eL^model^Long.rotateLeft(forcing,17)^Long.rotateLeft(snow,37)^cells);
        }
    }

    /** A half-open weather span inside ONE weather day, on the slice grid: a whole day or any run of 1,200-tick slices. */
    public static boolean validSpan(long from,long to) {
        return from>=0&&to>from&&from%SLICE_TICKS==0&&(to-from)%SLICE_TICKS==0&&to-from<=Year.TICKS_A_DAY
                &&Math.floorDiv(from,Year.TICKS_A_DAY)==Math.floorDiv(to-1,Year.TICKS_A_DAY);
    }

    public record Day(CellPrecipitation precipitation,double meanSurfaceCelsius) {
        public Day {if(precipitation==null||!Double.isFinite(meanSurfaceCelsius))throw new IllegalArgumentException("invalid snowpack day");}
    }
    @FunctionalInterface public interface Forcing {Day cell(int cell);}

    public static final class Snapshot {
        private final Source source;private final long nextWeatherTick;
        private final double[] stored,snowfall,melt,transportIn,transportOut;private final float[] density,cold;
        private Snapshot(Source source,long tick,double[] stored,double[] snowfall,double[] melt,float[] density,float[] cold,
                         double[] transportIn,double[] transportOut,boolean validate) {
            if(source==null||tick<0||tick%SLICE_TICKS!=0||stored.length!=source.cells()||snowfall.length!=source.cells()
                    ||melt.length!=source.cells()||density.length!=source.cells()||cold.length!=source.cells()
                    ||transportIn.length!=source.cells()||transportOut.length!=source.cells())
                throw new IllegalArgumentException("invalid planet snowpack snapshot");
            this.source=source;this.nextWeatherTick=tick;this.stored=stored;this.snowfall=snowfall;this.melt=melt;this.density=density;this.cold=cold;
            this.transportIn=transportIn;this.transportOut=transportOut;
            if(validate)for(int cell=0;cell<source.cells();cell++)state(cell);
        }
        public Source source(){return source;}public long nextWeatherTick(){return nextWeatherTick;}public int cells(){return source.cells();}
        public SurfaceSnowBudget.State state(int cell) {
            if(cell<0||cell>=cells())throw new IndexOutOfBoundsException(cell);
            return new SurfaceSnowBudget.State(cellSource(source,cell),nextWeatherTick,stored[cell],snowfall[cell],melt[cell],density[cell],cold[cell],transportIn[cell],transportOut[cell]);
        }
        public long compactBytes(){return (long)cells()*BYTES_PER_CELL;}
    }

    public record MeltDay(Snapshot initial,Snapshot state,double[] meltMm,double totalMeltMm,double balanceErrorMm) {
        public MeltDay {meltMm=meltMm.clone();}
        @Override public double[] meltMm(){return meltMm.clone();}
    }

    private PlanetSnowpackCheckpoint() {}

    public static Snapshot empty(Source source,long nextWeatherTick) {
        if(source==null)throw new IllegalArgumentException("missing planet snowpack source");
        float[] density=new float[source.cells()];Arrays.fill(density,(float)SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3);
        return new Snapshot(source,nextWeatherTick,new double[source.cells()],new double[source.cells()],new double[source.cells()],
                density,new float[source.cells()],new double[source.cells()],new double[source.cells()],false);
    }

    /** Imports the sparse owner's exact physical states at one agreed day boundary; absent cells begin empty there. */
    public static Snapshot fromStates(Source source,long nextWeatherTick,Map<Integer,SurfaceSnowBudget.State> states) {
        if(source==null||states==null)throw new IllegalArgumentException("missing snowpack migration state");
        double[] stored=new double[source.cells()],snowfall=new double[source.cells()],melt=new double[source.cells()],
                transportIn=new double[source.cells()],transportOut=new double[source.cells()];
        float[] density=new float[source.cells()],cold=new float[source.cells()];Arrays.fill(density,(float)SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3);
        states.forEach((cell,state)->{
            if(cell==null||cell<0||cell>=source.cells()||state==null||state.nextWeatherTick()!=nextWeatherTick
                    ||state.sourceIdentity()!=cellSource(source,cell))throw new IllegalArgumentException("incompatible sparse snowpack migration state");
            stored[cell]=state.storedSweMm();snowfall[cell]=state.cumulativeSnowfallSweMm();melt[cell]=state.cumulativeMeltMm();
            density[cell]=(float)state.bulkDensityKgM3();cold[cell]=(float)state.coldContentMJPerM2();
            transportIn[cell]=state.cumulativeTransportInMm();transportOut[cell]=state.cumulativeTransportOutMm();
        });
        return new Snapshot(source,nextWeatherTick,stored,snowfall,melt,density,cold,transportIn,transportOut,true);
    }

    /** Applies conservative gross internal ownership transfers from the immutable source state. */
    static Snapshot redistribute(Snapshot initial,java.util.List<SurfaceBlowingSnow.Transfer> transfers) {
        if(initial==null||transfers==null)throw new IllegalArgumentException("missing full-field snow redistribution");
        int n=initial.cells();double[] eroded=new double[n],deposited=new double[n],incomingVolume=new double[n],
                coldOut=new double[n],coldIn=new double[n];
        for(var transfer:transfers) {
            if(transfer==null||transfer.from()>=n||transfer.to()>=n)
                throw new IllegalArgumentException("invalid full-field snow transfer");
            var source=initial.state(transfer.from());double swe=transfer.sweMm();
            eroded[transfer.from()]+=swe;deposited[transfer.to()]+=swe;
            incomingVolume[transfer.to()]+=swe/source.bulkDensityKgM3();
            double movedCold=source.storedSweMm()==0?0:source.coldContentMJPerM2()*swe/source.storedSweMm();
            coldOut[transfer.from()]+=movedCold;coldIn[transfer.to()]+=movedCold;
        }
        return redistribute(initial,eroded,deposited,incomingVolume,coldOut,coldIn);
    }

    /** Array seam used by the complete-grid pass; every array has exactly one entry per equal-area cell. */
    static Snapshot redistribute(Snapshot initial,double[] eroded,double[] deposited,double[] incomingVolume,
                                 double[] coldOut,double[] coldIn) {
        if(initial==null||eroded==null||deposited==null||incomingVolume==null||coldOut==null||coldIn==null)
            throw new IllegalArgumentException("missing full-field snow redistribution");
        int n=initial.cells();
        if(eroded.length!=n||deposited.length!=n||incomingVolume.length!=n||coldOut.length!=n||coldIn.length!=n)
            throw new IllegalArgumentException("full-field snow redistribution size differs");
        double[] stored=initial.stored.clone(),snowfall=initial.snowfall.clone(),melt=initial.melt.clone(),
                transportIn=initial.transportIn.clone(),transportOut=initial.transportOut.clone();
        float[] density=initial.density.clone(),cold=initial.cold.clone();double grossOut=0,grossIn=0,totalColdOut=0,totalColdIn=0;
        for(int cell=0;cell<n;cell++) {
            for(double value:new double[]{eroded[cell],deposited[cell],incomingVolume[cell],coldOut[cell],coldIn[cell]})
                if(!Double.isFinite(value)||value<0)throw new IllegalArgumentException("invalid full-field snow redistribution value");
            double tolerance=Math.max(1e-10,Math.abs(stored[cell])*1e-12);
            if(eroded[cell]>stored[cell]+tolerance||coldOut[cell]>cold[cell]+tolerance)
                throw new IllegalArgumentException("full-field snow redistribution exceeds source storage");
            double remaining=Math.max(0,stored[cell]-eroded[cell]),next=remaining+deposited[cell];
            double volume=remaining/density[cell]+incomingVolume[cell];
            double nextCold=Math.max(0,cold[cell]-coldOut[cell])+coldIn[cell];
            stored[cell]=next;density[cell]=(float)(next==0?SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3:next/volume);
            cold[cell]=(float)(next==0?0:nextCold);transportOut[cell]+=eroded[cell];transportIn[cell]+=deposited[cell];
            grossOut+=eroded[cell];grossIn+=deposited[cell];totalColdOut+=coldOut[cell];totalColdIn+=coldIn[cell];
        }
        double scale=Math.max(1,Math.max(grossOut,grossIn));
        if(Math.abs(grossOut-grossIn)>scale*1e-11||Math.abs(totalColdOut-totalColdIn)>Math.max(1,totalColdOut)*1e-11)
            throw new IllegalStateException("full-field blowing snow is not conservative");
        return new Snapshot(initial.source(),initial.nextWeatherTick(),stored,snowfall,melt,density,cold,transportIn,transportOut,true);
    }

    /** Advances exactly one complete physical day for every cell and emits that day's melt once. */
    public static MeltDay advance(SurfaceSnowBudget.Policy policy,Snapshot initial,Source expected,long toWeatherTick,Forcing forcing) {
        if(policy==null||initial==null||expected==null||forcing==null||!initial.source().equals(expected)
                ||policy.id()!=expected.snowPolicyId()||toWeatherTick!=initial.nextWeatherTick()+Year.TICKS_A_DAY)
            throw new IllegalArgumentException("invalid planet snowpack advance");
        return advanceChecked(policy,initial,expected,toWeatherTick,forcing);
    }

    /**
     * Advances one ledger slice (or any run of slices inside one day, up to a whole day): the same arithmetic as
     * {@link #advance}, so a day-long slice reproduces the daily result bit for bit. The span must be on the slice grid.
     */
    public static MeltDay advanceSlice(SurfaceSnowBudget.Policy policy,Snapshot initial,Source expected,long toWeatherTick,Forcing forcing) {
        if(policy==null||initial==null||expected==null||forcing==null||!initial.source().equals(expected)
                ||policy.id()!=expected.snowPolicyId()||!validSpan(initial.nextWeatherTick(),toWeatherTick))
            throw new IllegalArgumentException("invalid planet snowpack slice advance");
        return advanceChecked(policy,initial,expected,toWeatherTick,forcing);
    }

    private static MeltDay advanceChecked(SurfaceSnowBudget.Policy policy,Snapshot initial,Source expected,long toWeatherTick,Forcing forcing) {
        int n=initial.cells();double[] stored=new double[n],snowfall=new double[n],melt=new double[n],out=new double[n],
                transportIn=initial.transportIn.clone(),transportOut=initial.transportOut.clone();
        float[] density=new float[n],cold=new float[n];double total=0,error=0;
        for(int cell=0;cell<n;cell++) {
            Day day=forcing.cell(cell);if(day==null)throw new IllegalArgumentException("missing forcing for cell "+cell);
            var step=SurfaceSnowBudget.advance(policy,initial.state(cell),toWeatherTick,day.precipitation(),day.meanSurfaceCelsius());
            var state=step.state();stored[cell]=state.storedSweMm();snowfall[cell]=state.cumulativeSnowfallSweMm();melt[cell]=state.cumulativeMeltMm();
            density[cell]=(float)state.bulkDensityKgM3();cold[cell]=(float)state.coldContentMJPerM2();out[cell]=step.meltMm();
            total+=out[cell];error+=step.balanceErrorMm();
        }
        var next=new Snapshot(expected,toWeatherTick,stored,snowfall,melt,density,cold,transportIn,transportOut,true);
        return new MeltDay(initial,next,out,total,error);
    }

    /** The day-cursor schema 2 while the cursor is on a day boundary; the slice schema 3 only for an off-day slice cursor. */
    public static byte[] encode(Snapshot snapshot)throws IOException {
        return encode(snapshot,snapshot!=null&&snapshot.nextWeatherTick()%Year.TICKS_A_DAY!=0);
    }

    /**
     * {@code ledgerSegment} marks a snapshot owned by a LEDGER segment of the precipitation router: it is written with
     * schema 3 (same layout, slice cursor) so a pre-slice jar refuses it loudly. Without a LEDGER segment the writer keeps
     * the old schema 2, byte for byte.
     */
    public static byte[] encode(Snapshot snapshot,boolean ledgerSegment)throws IOException {
        if(snapshot==null)throw new IllegalArgumentException("missing planet snowpack snapshot");
        int schema=ledgerSegment||snapshot.nextWeatherTick()%Year.TICKS_A_DAY!=0?SLICE_SCHEMA:SCHEMA;
        var bytes=new ByteArrayOutputStream(HEADER_BYTES+snapshot.cells()*BYTES_PER_CELL+4);
        try(var out=new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);out.writeInt(schema);out.writeLong(snapshot.source().modelFingerprint());
            out.writeLong(snapshot.source().forcingPolicyId());out.writeLong(snapshot.source().snowPolicyId());
            out.writeInt(snapshot.cells());out.writeLong(snapshot.source().identity());out.writeLong(snapshot.nextWeatherTick());
            for(int cell=0;cell<snapshot.cells();cell++){out.writeDouble(snapshot.stored[cell]);out.writeDouble(snapshot.snowfall[cell]);
                out.writeDouble(snapshot.melt[cell]);out.writeFloat(snapshot.density[cell]);out.writeFloat(snapshot.cold[cell]);
                out.writeDouble(snapshot.transportIn[cell]);out.writeDouble(snapshot.transportOut[cell]);}
        }
        byte[] body=bytes.toByteArray();var crc=new CRC32();crc.update(body);try(var out=new DataOutputStream(bytes)){out.writeInt((int)crc.getValue());}
        return bytes.toByteArray();
    }

    public static Snapshot decode(byte[] encoded)throws IOException {
        if(encoded==null||encoded.length<HEADER_BYTES+4||(long)encoded.length>HEADER_BYTES+(long)MAX_CELLS*BYTES_PER_CELL+4)
            throw new IOException("invalid planet snowpack payload length");
        var crc=new CRC32();crc.update(encoded,0,encoded.length-4);int expectedCrc;
        try(var tail=new DataInputStream(new ByteArrayInputStream(encoded,encoded.length-4,4))){expectedCrc=tail.readInt();}
        if((int)crc.getValue()!=expectedCrc)throw new IOException("planet snowpack checksum mismatch");
        try(var in=new DataInputStream(new ByteArrayInputStream(encoded,0,encoded.length-4))) {
            if(in.readInt()!=MAGIC)throw new IOException("unsupported planet snowpack payload");int schema=in.readInt();
            if(schema!=1&&schema!=SCHEMA&&schema!=SLICE_SCHEMA)throw new IOException("unsupported planet snowpack payload");
            long model=in.readLong(),forcing=in.readLong(),snow=in.readLong();int cells=in.readInt();long identity=in.readLong(),tick=in.readLong();
            int bytesPerCell=schema==1?LEGACY_BYTES_PER_CELL:BYTES_PER_CELL;
            if(schema!=SLICE_SCHEMA&&tick%Year.TICKS_A_DAY!=0)throw new IOException("planet snowpack day cursor is off the day grid");
            if(cells<1||cells>MAX_CELLS||encoded.length!=HEADER_BYTES+cells*bytesPerCell+4)
                throw new IOException("invalid planet snowpack cell count");
            Source source;try{source=new Source(model,forcing,snow,cells,identity);}catch(IllegalArgumentException e){throw new IOException(e.getMessage(),e);}
            double[] stored=new double[cells],snowfall=new double[cells],melt=new double[cells],transportIn=new double[cells],transportOut=new double[cells];float[] density=new float[cells],cold=new float[cells];
            for(int cell=0;cell<cells;cell++){stored[cell]=in.readDouble();snowfall[cell]=in.readDouble();melt[cell]=in.readDouble();density[cell]=in.readFloat();cold[cell]=in.readFloat();
                if(schema>=2){transportIn[cell]=in.readDouble();transportOut[cell]=in.readDouble();}}
            try{return new Snapshot(source,tick,stored,snowfall,melt,density,cold,transportIn,transportOut,true);}catch(IllegalArgumentException e){throw new IOException("invalid planet snowpack state",e);}
        }
    }

    private static long cellSource(Source source,int cell) {
        return SurfaceSnowBudget.sourceIdentity(source.modelFingerprint(),source.forcingPolicyId(),cell,source.snowPolicyId());
    }
}
