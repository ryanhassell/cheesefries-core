package org.realisticworldgen.planet;

/**
 * Complete-grid daily wind authority for blowing snow. The live full-snow owner currently supports only the
 * equal-area bounded and wrapped grids used by surface runoff; cube faces need area-weighted transport first.
 */
public final class PlanetBlowingSnowForcing {
    public static final int LEGACY_CALM_POLICY=0,SPATIAL_POLICY_V1=1;
    /** Ledger wind policy: the day's mean low-level wind comes from the ledger slice means (see {@link #dayFromSlices}). */
    public static final int LEDGER_SPATIAL_POLICY_V2=2;
    public static final long LEDGER_WIND_POLICY_ID=0x4c44474c57494e31L;
    public static final double CONVECTIVE_FULL_DAY_MM=20;

    /** One immutable worker-built forcing sample per equal-area model cell. */
    public static final class Day {
        private final PlanetGrid grid;
        private final PlanetSnowpackCheckpoint.Source source;
        private final long dayStart,fingerprint,uncoveredTicks;
        private final float[] windX,windZ,exposure,obstacle;
        private final boolean[] transportable;

        private Day(PlanetGrid grid,PlanetSnowpackCheckpoint.Source source,long dayStart,float[] windX,float[] windZ,
                    float[] exposure,float[] obstacle,boolean[] transportable,
                    long fingerprint,long uncoveredTicks) {
            this.uncoveredTicks=uncoveredTicks;this.grid=grid;this.source=source;this.dayStart=dayStart;this.windX=windX;this.windZ=windZ;
            this.exposure=exposure;this.obstacle=obstacle;this.transportable=transportable;this.fingerprint=fingerprint;
        }
        public int cells(){return windX.length;}
        public long dayStart(){return dayStart;}
        public long fingerprint(){return fingerprint;}
        /** Ticks of this day that no ledger slice covered (a counted gap). */
        public long uncoveredTicks(){return uncoveredTicks;}
        public Cell cell(int cell) {
            if(cell<0||cell>=cells())throw new IndexOutOfBoundsException(cell);
            return new Cell(windX[cell],windZ[cell],exposure[cell],obstacle[cell],transportable[cell]);
        }
        PlanetGrid grid(){return grid;}
        PlanetSnowpackCheckpoint.Source source(){return source;}
        double windX(int cell){return windX[cell];}
        double windZ(int cell){return windZ[cell];}
        double exposure(int cell){return exposure[cell];}
        double obstacle(int cell){return obstacle[cell];}
        boolean transportable(int cell){return transportable[cell];}
    }

    public record Cell(double windX,double windZ,double exposure,double obstacle,boolean transportable) {
        public Cell {
            if(!Double.isFinite(windX)||!Double.isFinite(windZ)||!unit(exposure)||!unit(obstacle))
                throw new IllegalArgumentException("invalid spatial blowing-snow forcing cell");
        }
        public double speedMps(){return Math.hypot(windX,windZ);}
    }

    private PlanetBlowingSnowForcing() {}

    // LW-17: the catalog (bridge) wind sampler is gone; the day's wind now comes from the ledger slices only (sourceFromSlices).
    // The three entry points below keep their old shapes because SurfaceFullSnowLifecycle and BlowingSnowRedistributionVisualProofTests
    // still call them. The weather argument is ignored.

    /** @deprecated the catalog wind is gone: always throws. Use {@link #sourceFromSlices}. */
    @Deprecated public static PlanetSnowDailyCoordinator.WindSource source(PlanetModel model,Object ignoredWeather,long dayStart) {
        throw new UnsupportedOperationException("catalog blowing-snow wind was removed; use sourceFromSlices");
    }

    /**
     * Selects the exact durable replay policy; unknown future values fail closed instead of changing a pending day. The calm
     * policy still answers (a pending day saved under it must replay); the catalog spatial policy no longer can.
     * @deprecated see {@link #sourceFromSlices}.
     */
    @Deprecated public static PlanetSnowDailyCoordinator.WindSource source(PlanetModel model,Object ignoredWeather,long dayStart,int policy) {
        return switch(policy) {
            case LEGACY_CALM_POLICY -> ignored->PlanetSnowDailyCoordinator.WindDay.calm();
            case SPATIAL_POLICY_V1 -> source(model,ignoredWeather,dayStart);
            default -> throw new IllegalArgumentException("unsupported blowing-snow replay policy");
        };
    }

    /** @deprecated the catalog wind is gone: always throws. Use {@link #dayFromSlices}. */
    @Deprecated public static Day day(PlanetModel model,Object ignoredWeather,PlanetSnowpackCheckpoint.Snapshot thermal,long dayStart) {
        throw new UnsupportedOperationException("catalog blowing-snow wind was removed; use dayFromSlices");
    }

    /**
     * The wind source of a LEDGER level: the day's mean low-level wind (the tick-weighted mean of the slices' atmos-cell
     * means {@code meanVx}, {@code meanVz}, bilinear to each model cell) instead of a day-midpoint catalog sample. Asked only
     * on the slice that ends a day, with that day's slices. Gaps and a late first slice are allowed and counted
     * (see {@link Day#uncoveredTicks}); the last slice must end the day.
     */
    public static PlanetSnowDailyCoordinator.WindSource sourceFromSlices(PlanetModel model,LedgerSnowForcing lookup,
                                                                          java.util.List<org.realisticworldgen.planet.atmosphere.LedgerSlice> daySlices,
                                                                          long dayStart) {
        requireLedgerSupported(model,lookup,dayStart);
        var slices=java.util.List.copyOf(daySlices);
        return thermal->PlanetSnowDailyCoordinator.WindDay.spatial(SurfaceBlowingSnow.Policy.temperate(),
                dayFromSlices(model,lookup,slices,thermal,dayStart));
    }

    /**
     * The day's spatial wind from ledger slice means (design 5.3, P3-6). Per atmos cell the day mean of
     * {@code meanVx}/{@code meanVz} is the duration-weighted mean over the slices that sampled it (NaN slices are left out;
     * no sample at all reads calm). Each model cell takes the ledger's bilinear tent of those means, then the same terrain
     * multiplier, altitude multiplier and 45 m/s cap as {@link LocalWind}; exposure, shelter and transportability use the
     * same terrain formulas as {@link LocalWind}.
     */
    public static Day dayFromSlices(PlanetModel model,LedgerSnowForcing lookup,
                                    java.util.List<org.realisticworldgen.planet.atmosphere.LedgerSlice> daySlices,
                                    PlanetSnowpackCheckpoint.Snapshot thermal,long dayStart) {
        requireLedgerSupported(model,lookup,dayStart);
        if(thermal==null||daySlices==null||thermal.cells()!=model.grid.count
                ||thermal.nextWeatherTick()!=dayStart+Year.TICKS_A_DAY||thermal.source().modelFingerprint()!=model.fingerprint())
            throw new IllegalArgumentException("snow and wind day authority differ");
        int atmos=lookup.atmosCells();double[] sx=new double[atmos],sz=new double[atmos],weight=new double[atmos];
        long cursor=dayStart,covered=0,dayEnd=dayStart+Year.TICKS_A_DAY,hash=0xcbf29ce484222325L;
        for(var slice:daySlices) {
            if(slice==null||slice.startTick()<cursor||slice.endTick()<=slice.startTick()||slice.endTick()>dayEnd
                    ||slice.meanVx().length!=atmos||slice.meanVz().length!=atmos)
                throw new IllegalArgumentException("ledger slices are out of order, overlap or leave the snow day");
            double duration=slice.durationTicks();covered+=slice.endTick()-slice.startTick();
            for(int a=0;a<atmos;a++) {
                float vx=slice.meanVx()[a],vz=slice.meanVz()[a];
                if(!Float.isFinite(vx)||!Float.isFinite(vz))continue;
                sx[a]+=duration*vx;sz[a]+=duration*vz;weight[a]+=duration;
            }
            cursor=slice.endTick();
        }
        if(!daySlices.isEmpty()&&cursor!=dayEnd)throw new IllegalArgumentException("the last ledger slice must end the snow day");
        long uncovered=Year.TICKS_A_DAY-covered;
        for(int a=0;a<atmos;a++){
            if(weight[a]>0){sx[a]/=weight[a];sz[a]/=weight[a];}else{sx[a]=Double.NaN;sz[a]=Double.NaN;}
        }
        int count=model.grid.count;float[] wx=new float[count],wz=new float[count],exposure=new float[count],obstacle=new float[count];
        boolean[] transportable=new boolean[count];
        hash=mix(hash,model.fingerprint());hash=mix(hash,LEDGER_WIND_POLICY_ID);hash=mix(hash,LocalWind.POLICY_ID);
        hash=mix(hash,thermal.source().identity());hash=mix(hash,dayStart);hash=mix(hash,uncovered);
        for(int cell=0;cell<count;cell++) {
            double vx=lookup.bilinear(sx,cell),vz=lookup.bilinear(sz,cell);
            if(Double.isNaN(vx)||Double.isNaN(vz)){vx=0;vz=0;}
            double heading=Math.atan2(vz,vx),raw=Math.hypot(vx,vz);
            double terrain=LocalWind.terrainMultiplier(model,cell,heading);
            double altitude=LocalWind.altitudeMultiplier(model.height(cell),model.config.seaLevel(),terrain);
            double speed=Noise.clamp(raw*terrain*altitude,0,45);
            double exposed=Noise.clamp(terrain/1.30,0,1),sheltered=Noise.clamp((1-terrain)/.60,0,1);
            wx[cell]=(float)(Math.cos(heading)*speed);wz[cell]=(float)(Math.sin(heading)*speed);
            exposure[cell]=(float)exposed;obstacle[cell]=(float)sheltered;
            double ground=model.height(cell);
            transportable[cell]=ground>model.config.seaLevel()
                    &&!(model.lakes.lake(cell)>=0&&ground+.1<model.lakes.grade(cell));
            hash=mix(hash,Float.floatToRawIntBits(wx[cell]));hash=mix(hash,Float.floatToRawIntBits(wz[cell]));
            hash=mix(hash,Float.floatToRawIntBits(exposure[cell]));hash=mix(hash,Float.floatToRawIntBits(obstacle[cell]));
            hash=mix(hash,transportable[cell]?1:0);
        }
        if(hash==0)hash=1;
        return new Day(model.grid,thermal.source(),dayStart,wx,wz,exposure,obstacle,transportable,hash,uncovered);
    }

    private static void requireLedgerSupported(PlanetModel model,LedgerSnowForcing lookup,long dayStart) {
        if(model==null||lookup==null||dayStart<0||dayStart%Year.TICKS_A_DAY!=0||dayStart>Long.MAX_VALUE-Year.TICKS_A_DAY
                ||lookup.modelCells()!=model.grid.count||model.config.topology()==PlanetConfig.Topology.CUBE)
            throw new IllegalArgumentException("ledger blowing snow requires an equal-area bounded or wrapped day");
    }
    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
    private static boolean unit(double value){return Double.isFinite(value)&&value>=0&&value<=1;}
}
