package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A bounded, deterministic disaggregation of the model's annual precipitation climatology into physical rain and snow
 * observations. This class does not simulate atmospheric vapour. {@link Pressure#synopticAt} supplies only the timing and
 * relative weight of passing systems; the exact water mass remains {@code WaterTable.rain(moisture)} millimetres per declared
 * climatological year.
 *
 * <p>The catalog is suitable for previews and for constructing explicit {@link CaveRiverRainHydrograph.Observation}s. It is
 * not a live-weather scheduler: no mapping from the synthetic year to game ticks is implied, and vanilla rain level never
 * changes an event's depth.</p>
 */
public final class PhysicalPrecipitationEvents {
    /**
     * Every calibration assumption used to turn dimensionless weather opportunity into dated event depths. Temperature is
     * the model's dimensionless climate temperature; the seasonal swing and snow transition use the same units.
     */
    public record SourcePolicy(double yearSeconds,double resolutionSeconds,double wetSlotFraction,
                               double pressureScaleHpa,double fallingPressureScaleHpa,
                               double seasonalTemperatureSwing,double allSnowTemperature,
                               double allRainTemperature,int maxCachedCells) {
        public SourcePolicy {
            double slots=yearSeconds/resolutionSeconds;
            if(!finite(yearSeconds)||yearSeconds<=0||!finite(resolutionSeconds)||resolutionSeconds<=0
                    ||slots<1||slots>100_000||Math.rint(slots)!=slots
                    ||!finite(wetSlotFraction)||wetSlotFraction<=0||wetSlotFraction>1
                    ||!finite(pressureScaleHpa)||pressureScaleHpa<=0
                    ||!finite(fallingPressureScaleHpa)||fallingPressureScaleHpa<=0
                    ||!finite(seasonalTemperatureSwing)||seasonalTemperatureSwing<0
                    ||!finite(allSnowTemperature)||!finite(allRainTemperature)
                    ||allRainTemperature<=allSnowTemperature||maxCachedCells<=0)
                throw new IllegalArgumentException("invalid precipitation source policy");
        }
        public int slots(){return (int)Math.rint(yearSeconds/resolutionSeconds);}
    }

    /** One rectangular physical event. Pressure and tendency are provenance for the relative timing weight, not water flux. */
    public record Event(long id,int cell,int slot,double startSeconds,double endSeconds,double liquidDepthMm,
                        double snowWaterEquivalentMm,double seasonalTemperature,double synopticPressureHpa,
                        double pressureTendencyHpaPerHour,double opportunityWeight) {
        public Event {
            if(cell<0||slot<0||!finite(startSeconds)||!finite(endSeconds)||endSeconds<=startSeconds
                    ||!finite(liquidDepthMm)||liquidDepthMm<0
                    ||!finite(snowWaterEquivalentMm)||snowWaterEquivalentMm<0
                    ||!finite(seasonalTemperature)||!finite(synopticPressureHpa)
                    ||!finite(pressureTendencyHpaPerHour)||!finite(opportunityWeight)||opportunityWeight<=0)
                throw new IllegalArgumentException("invalid physical precipitation event");
        }
        public double totalDepthMm(){return liquidDepthMm+snowWaterEquivalentMm;}
        public double liquidMmPerSecond(){return liquidDepthMm/(endSeconds-startSeconds);}
    }

    /** The exact annual budget and its immutable dated disaggregation for one coarse cell. */
    public record Catalog(long id,int cell,SourcePolicy policy,double annualDepthMm,List<Event> events,
                          double liquidDepthMm,double snowWaterEquivalentMm,double retainedDepthMm) {
        public Catalog {
            events=List.copyOf(events);
            if(cell<0||policy==null||!finite(annualDepthMm)||annualDepthMm<0||events.isEmpty()
                    ||!finite(liquidDepthMm)||liquidDepthMm<0
                    ||!finite(snowWaterEquivalentMm)||snowWaterEquivalentMm<0
                    ||!finite(retainedDepthMm)||retainedDepthMm<0
                    ||Math.abs(annualDepthMm-liquidDepthMm-snowWaterEquivalentMm-retainedDepthMm)>tolerance(annualDepthMm))
                throw new IllegalArgumentException("invalid annual precipitation catalog");
        }
        /** Liquid observations only. Snow water equivalent stays retained by the caller until a melt model releases it. */
        public List<CaveRiverRainHydrograph.Observation> liquidObservations() {
            var out=new ArrayList<CaveRiverRainHydrograph.Observation>();
            for(var event:events) if(event.liquidDepthMm()>0)
                out.add(new CaveRiverRainHydrograph.Observation(event.id(),event.startSeconds(),event.endSeconds(),
                    event.liquidDepthMm()));
            return List.copyOf(out);
        }
    }

    /**
     * One terrestrial-style climatological year in six-hour opportunities. The 12 percent wet share is an explicit
     * intermittency assumption, not a return-period calibration. Six hours samples the existing 24-hour synoptic exchange
     * at four phases instead of aliasing every day to the same pressure phase. All constants remain caller-visible.
     */
    public static SourcePolicy climatologyPolicy() {
        // The transition brackets Freezing.MOVING_WATER in the model's own temperature units.
        // The snow transition is -2..+2 C under SurfaceMicroclimate's declared 15 + 20*t presentation scale.
        // The latitude curve supplies a substantial mid-latitude winter while leaving the equator nearly seasonless.
        return new SourcePolicy(365*86_400d,6*3600d,.12,6,2.5,
            SeasonalTemperature.FULL_SWING_MODEL_UNITS,-.85,-.65,64);
    }

    private final PlanetModel model;
    private final SourcePolicy policy;
    private final Pressure pressure;
    private final long sourceFingerprint;
    private final Map<Integer,Catalog> cache;

    public PhysicalPrecipitationEvents(PlanetModel model,SourcePolicy policy) {
        if(model==null||policy==null)throw new IllegalArgumentException("model and source policy required");
        this.model=model;
        this.policy=policy;
        pressure=Pressure.of(model);
        sourceFingerprint=sourceFingerprint();
        cache=new LinkedHashMap<>(16,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer,Catalog> eldest) {
                return size()>PhysicalPrecipitationEvents.this.policy.maxCachedCells();
            }
        };
    }

    public SourcePolicy policy(){return policy;}

    /** Lazy and bounded: no planet-wide hour census is constructed. */
    public synchronized Catalog catalog(int cell) {
        if(cell<0||cell>=model.grid.count)throw new IllegalArgumentException("cell outside planet");
        return cache.computeIfAbsent(cell,this::build);
    }

    public synchronized int cachedCells(){return cache.size();}

    private Catalog build(int cell) {
        int slots=policy.slots();
        var candidates=new Candidate[slots];
        var grid=model.grid;
        int face=grid.face(cell);
        double u=grid.u(cell),v=grid.v(cell);
        double hoursPerSlot=policy.resolutionSeconds()/3600;
        double[] ranked=new double[slots];
        for(int slot=0;slot<slots;slot++) {
            double hours=(slot+.5)*hoursPerSlot;
            double p=pressure.synopticAt(face,u,v,hours);
            double before=pressure.synopticAt(face,u,v,hours-.5*hoursPerSlot);
            double after=pressure.synopticAt(face,u,v,hours+.5*hoursPerSlot);
            double tendency=(after-before)/hoursPerSlot;
            double low=Math.exp(Noise.clamp(-p/policy.pressureScaleHpa(),-3,3));
            double falling=Math.exp(Noise.clamp(-tendency/policy.fallingPressureScaleHpa(),-2,2));
            // A seeded term breaks equal-pressure ties without adding or removing any annual water.
            double texture=.85+.30*Noise.unit(model.seed^((long)cell*0x9e3779b97f4a7c15L)^slot);
            double opportunity=low*falling*texture;
            candidates[slot]=new Candidate(slot,p,tendency,opportunity);
            ranked[slot]=opportunity;
        }
        java.util.Arrays.sort(ranked);
        int wetSlots=Math.max(1,(int)Math.round(slots*policy.wetSlotFraction()));
        double cutoff=ranked[Math.max(0,slots-wetSlots)];
        double totalWeight=0;
        for(var candidate:candidates) if(candidate.weight>=cutoff) totalWeight+=candidate.weight;
        if(!finite(totalWeight)||totalWeight<=0)throw new IllegalStateException("precipitation opportunity has no mass");

        double annual=WaterTable.rain(model.moisture(cell));
        double remaining=annual,liquid=0,snow=0;
        int selected=0;
        for(var candidate:candidates) if(candidate.weight>=cutoff)selected++;
        var events=new ArrayList<Event>(selected);
        int emitted=0;
        for(var candidate:candidates) {
            if(candidate.weight<cutoff)continue;
            double depth=++emitted==selected?remaining:annual*candidate.weight/totalWeight;
            depth=Math.max(0,Math.min(remaining,depth));
            remaining-=depth;
            double seasonal=seasonalTemperature(model,policy,cell,candidate.slot);
            double rainShare=Noise.clamp((seasonal-policy.allSnowTemperature())
                    /(policy.allRainTemperature()-policy.allSnowTemperature()),0,1);
            double rain=depth*rainShare,swe=depth-rain;
            liquid+=rain;snow+=swe;
            double start=candidate.slot*policy.resolutionSeconds();
            long id=Noise.mix(model.seed^sourceFingerprint^0x505245434950L^((long)cell<<32)^candidate.slot);
            events.add(new Event(id,cell,candidate.slot,start,start+policy.resolutionSeconds(),rain,swe,seasonal,
                candidate.pressure,candidate.tendency,candidate.weight));
        }
        double retained=Math.max(0,annual-liquid-snow);
        long id=Noise.mix(model.seed^sourceFingerprint^0x434c494d415445L^cell);
        return new Catalog(id,cell,policy,annual,events,liquid,snow,retained);
    }

    /** Stable identity of every physical/configuration choice that can change event time or mass; cache size is excluded. */
    private long sourceFingerprint() {
        long h=0x5052454349505f31L;
        h=fingerprint(h,policy.yearSeconds());
        h=fingerprint(h,policy.resolutionSeconds());
        h=fingerprint(h,policy.wetSlotFraction());
        h=fingerprint(h,policy.pressureScaleHpa());
        h=fingerprint(h,policy.fallingPressureScaleHpa());
        h=fingerprint(h,policy.seasonalTemperatureSwing());
        h=fingerprint(h,policy.allSnowTemperature());
        h=fingerprint(h,policy.allRainTemperature());
        var c=model.config;
        h=Noise.mix(h^c.side());h=Noise.mix(h^c.resolution());h=Noise.mix(h^c.plates());
        h=fingerprint(h,c.oceanFraction());h=fingerprint(h,c.relief());h=fingerprint(h,c.erosion());
        h=Noise.mix(h^c.seaLevel()^((long)c.topology().ordinal()<<32)^(c.latitude()?1L<<48:0));
        h=fingerprint(h,c.riverDensity());h=fingerprint(h,c.lakeFrequency());
        return h;
    }

    private static long fingerprint(long prior,double value) {
        return Noise.mix(prior^Double.doubleToLongBits(value));
    }

    /** Exact slot-midpoint temperature used by catalogs and conserved snowpack consumers. */
    public static double seasonalTemperature(PlanetModel model,SourcePolicy policy,int cell,int slot) {
        if(model==null||policy==null||cell<0||cell>=model.grid.count||slot<0||slot>=policy.slots())
            throw new IllegalArgumentException("invalid seasonal temperature sample");
        double phase=(slot+.5)/(double)policy.slots();
        return SeasonalTemperature.catalog(model.temperature(cell),model.grid.latitude(cell),phase,
                policy.seasonalTemperatureSwing());
    }

    private record Candidate(int slot,double pressure,double tendency,double weight) {}
    private static boolean finite(double value){return Double.isFinite(value);}
    private static double tolerance(double depth){return Math.max(1e-10,Math.abs(depth)*1e-12);}
}
