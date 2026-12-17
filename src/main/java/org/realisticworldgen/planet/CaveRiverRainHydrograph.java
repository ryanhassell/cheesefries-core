package org.realisticworldgen.planet;

import java.util.*;

/**
 * Immutable physical rain observations allocated once within one returned ledger between a proven HEAD aperture and the
 * remaining surface catchment. This is a model-preview recorder, not runtime authority. Four boundaries remain explicit:
 * <ol>
 * <li>mutable blockage has no allocation API; a runtime must move blocked aperture area back to residual surface area or reject
 *     the whole source;</li>
 * <li>duplicate observation IDs are rejected only inside one batch; persistent ownership must key source ID plus observation
 *     ID across saves;</li>
 * <li>this records one source and does not replace {@link CaveRiverStormCatchments.Portfolio}'s cross-source overlap check;</li>
 * <li>same-river landing WATER is not yet a proven path to a {@link CaveRiverRoutedReaches} storage/control volume.</li>
 * </ol>
 * Output is not converted to ticks, proxy discharge, or {@link CaveRiverFloodRouting} input. Recharge remains a separate deep
 * loss and is not part of this direct-rain allocation. Public value records and {@link #record} reject non-finite inputs and
 * reject a rain-volume balance residual larger than the scale-aware {@code max(1e-12 m3, 1e-12 * totalRainM3)} tolerance.
 */
public final class CaveRiverRainHydrograph {
    /** A rectangular physical rain pulse. Times are elapsed SI seconds in a caller-owned observation epoch. */
    public record Observation(long id,double startSeconds,double endSeconds,double depthMm) {
        public Observation {
            double duration=endSeconds-startSeconds;
            if(!Double.isFinite(startSeconds)||startSeconds<0||!Double.isFinite(endSeconds)
                    ||!Double.isFinite(duration)||duration<=0
                    ||!Double.isFinite(depthMm)||depthMm<0)throw new IllegalArgumentException("invalid rain observation");
        }
        public double durationSeconds(){return endSeconds-startSeconds;}
    }
    /** Exact non-overlapping source-area partition established from model authority. */
    public record Source(long id,long riverId,int headCell,double catchmentAreaM2,double apertureAreaM2,
                         double residualSurfaceAreaM2,boolean requiresMutableWorldRevalidation) {
        public Source {
            if(headCell<0||!Double.isFinite(catchmentAreaM2)||catchmentAreaM2<=0
                    ||!Double.isFinite(apertureAreaM2)||apertureAreaM2<0
                    ||!Double.isFinite(residualSurfaceAreaM2)||residualSurfaceAreaM2<0
                    ||Math.abs(catchmentAreaM2-apertureAreaM2-residualSurfaceAreaM2)>Math.max(1e-9,catchmentAreaM2*1e-12)
                    ||!requiresMutableWorldRevalidation)throw new IllegalArgumentException("invalid rain-source area partition");
        }
    }
    public record Pulse(long observationId,long sourceId,double startSeconds,double endSeconds,double depthMm,
                        double directApertureM3,double directApertureM3PerSecond,
                        double residualSurfaceM3,double totalRainM3,double balanceErrorM3) {
        public Pulse {
            if(!finite(startSeconds)||!finite(endSeconds)||endSeconds<=startSeconds||!finite(depthMm)||depthMm<0
                    ||!finite(directApertureM3)||directApertureM3<0
                    ||!finite(directApertureM3PerSecond)||directApertureM3PerSecond<0
                    ||!finite(residualSurfaceM3)||residualSurfaceM3<0||!finite(totalRainM3)||totalRainM3<0
                    ||!finite(balanceErrorM3)||Math.abs(balanceErrorM3)>tolerance(totalRainM3))
                throw new IllegalArgumentException("invalid physical rain pulse");
        }
    }
    public record Ledger(Source source,List<Pulse> pulses,double directApertureM3,double residualSurfaceM3,
                         double totalRainM3,double balanceErrorM3) {
        public Ledger {
            pulses=List.copyOf(pulses);
            if(source==null||!finite(directApertureM3)||directApertureM3<0
                    ||!finite(residualSurfaceM3)||residualSurfaceM3<0||!finite(totalRainM3)||totalRainM3<0
                    ||!finite(balanceErrorM3)||Math.abs(balanceErrorM3)>tolerance(totalRainM3))
                throw new IllegalArgumentException("invalid physical rain ledger");
        }
    }

    private CaveRiverRainHydrograph() {}

    /** Validates that every aperture column belongs to the catchment cells before exposing the area partition. */
    public static Source source(PlanetModel model,CaveRiverRainApertures.Authority aperture,
                                CaveRiverStormCatchments.Catchment catchment) {
        if(model==null||aperture==null||catchment==null||aperture.status()!=CaveRiverRainApertures.Status.ACCEPTED
                ||aperture.riverId()!=catchment.riverId()||aperture.headCell()!=catchment.headCell())
            throw new IllegalArgumentException("aperture and catchment do not identify one accepted source");
        int[] catchmentCells=catchment.cells();
        for(var column:aperture.columns()) {
            int cell=model.grid.cellAt(column.x()+.5,column.z()+.5);
            if(Arrays.binarySearch(catchmentCells,cell)<0)
                throw new IllegalArgumentException("aperture column lies outside its catchment: "+column.x()+","+column.z());
        }
        double residual=catchment.areaM2()-aperture.areaM2();
        return new Source(aperture.sourceId(),aperture.riverId(),aperture.headCell(),catchment.areaM2(),aperture.areaM2(),
            residual,aperture.requiresMutableWorldRevalidation());
    }

    /** Observations must be chronological, non-overlapping, and uniquely identified. */
    public static Ledger record(Source source,List<Observation> observations) {
        if(source==null||observations==null)throw new IllegalArgumentException("source and observations required");
        var pulses=new ArrayList<Pulse>();var ids=new HashSet<Long>();double priorEnd=Double.NEGATIVE_INFINITY;
        double apertureTotal=0,residualTotal=0,rainTotal=0;
        for(var observation:observations) {
            if(observation==null||!ids.add(observation.id())||observation.startSeconds()<priorEnd)
                throw new IllegalArgumentException("duplicate, overlapping, or unordered rain observation");
            priorEnd=observation.endSeconds();
            double aperture=volume(observation.depthMm(),source.apertureAreaM2());
            double residual=volume(observation.depthMm(),source.residualSurfaceAreaM2());
            double total=volume(observation.depthMm(),source.catchmentAreaM2());
            double error=total-aperture-residual;
            double rate=aperture/observation.durationSeconds();
            if(!finite(aperture)||!finite(residual)||!finite(total)||!finite(rate)||!finite(error))
                throw new IllegalArgumentException("rain hydrograph volume overflows");
            if(Math.abs(error)>tolerance(total))throw new IllegalStateException("rain area partition does not conserve volume");
            pulses.add(new Pulse(observation.id(),source.id(),observation.startSeconds(),observation.endSeconds(),
                observation.depthMm(),aperture,rate,residual,total,error));
            apertureTotal+=aperture;residualTotal+=residual;rainTotal+=total;
        }
        double error=rainTotal-apertureTotal-residualTotal;
        if(!finite(apertureTotal)||!finite(residualTotal)||!finite(rainTotal)||!finite(error))
            throw new IllegalArgumentException("rain hydrograph totals overflow");
        if(Math.abs(error)>tolerance(rainTotal))throw new IllegalStateException("rain ledger does not conserve volume");
        return new Ledger(source,pulses,apertureTotal,residualTotal,rainTotal,error);
    }

    private static double volume(double depthMm,double areaM2){return depthMm*.001*areaM2;}
    private static boolean finite(double value){return Double.isFinite(value);}
    private static double tolerance(double volume){return Math.max(1e-12,Math.abs(volume)*1e-12);}
}
