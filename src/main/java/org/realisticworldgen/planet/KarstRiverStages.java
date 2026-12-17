package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * Pure relative-stage foundation for surface rivers affected by a physically accepted karst transfer.
 * A cross-section is the already eroded bed sampled at equal spacing. No bank, sediment, or water block is authored here.
 *
 * <p>At unchanged slope and roughness, relative conveyance is represented by the Manning section term
 * {@code A * R^(2/3)}. This is a response hypothesis around the model's natural stage, not an absolute discharge
 * calibration and not a flow-conservation solver. KarstTransfers remains the mass ledger.</p>
 */
public final class KarstRiverStages {
    public static final int DRY_SURFACE=Integer.MIN_VALUE;

    public enum Exclusion {NONE,LAKE,FALL,RAPID}
    public enum Status {ACTIVE,DRY,EXCLUDED,INVALID_SECTION,INVALID_FLOW,UNSUPPORTED_QUANTIZATION}

    /**
     * Equal-spaced native bed top-face elevations, from one containing bank to the other. A solid whose highest
     * block is y has bedSurfaceY=y+1. Water surfaceY is likewise one above the highest source-water block.
     */
    public record CrossSection(double[] bedSurfaceY,double spacing) {
        public CrossSection {
            if(bedSurfaceY==null)throw new IllegalArgumentException("null bed");
            bedSurfaceY=bedSurfaceY.clone();
        }
        @Override public double[] bedSurfaceY(){return bedSurfaceY.clone();}
        double[] raw(){return bedSurfaceY;}
    }

    /** downstreamId is -1 at an exterior control. flowRatio is remaining/natural surface flow in [0,1]. */
    public record Reach(int id,int downstreamId,CrossSection section,double naturalSurfaceY,
                        double flowRatio,Exclusion exclusion) {}

    /** continuousSurfaceY is the final response, including an imposed backwater control. */
    public record Stage(int id,int downstreamId,Status status,double continuousSurfaceY,int surfaceY,
                        double targetRatio,double realizedRatio,boolean backwater) {}

    public record Solution(boolean valid,List<Stage> stages,String refusal) {
        public Solution {stages=List.copyOf(stages);}
        public Stage stage(int id){return stages.stream().filter(stage->stage.id()==id).findFirst().orElse(null);}
    }

    private KarstRiverStages() {}

    /**
     * Solves each actual cross-section, then raises upstream stages where a downstream control would otherwise stand
     * higher. {@code maxQuantizedRatioError} is an explicit caller policy for representing a continuous result with
     * full native source-water blocks; no hidden tolerance is selected here.
     */
    public static Solution solve(List<Reach> reaches,double maxQuantizedRatioError) {
        if(reaches==null||!Double.isFinite(maxQuantizedRatioError)||maxQuantizedRatioError<0||maxQuantizedRatioError>1)
            throw new IllegalArgumentException("invalid stage inputs");
        var byId=new HashMap<Integer,Reach>();
        for(var reach:reaches)if(reach==null||reach.id()<0||byId.put(reach.id(),reach)!=null)
            return invalid("null, negative, or duplicate reach id");
        for(var reach:reaches)if(reach.downstreamId()>=0&&!byId.containsKey(reach.downstreamId()))
            return invalid("missing downstream reach "+reach.downstreamId());
        var downstreamFirst=downstreamFirst(reaches,byId);
        if(downstreamFirst==null)return invalid("reach graph contains a cycle");

        var result=new HashMap<Integer,Stage>();
        for(var reach:reaches)result.put(reach.id(),sectionStage(reach,maxQuantizedRatioError));
        for(var stage:result.values())if(stage.status()==Status.INVALID_SECTION||stage.status()==Status.INVALID_FLOW
                ||stage.status()==Status.UNSUPPORTED_QUANTIZATION)
            return new Solution(false,sorted(result),"reach "+stage.id()+" rejected: "+stage.status());

        // Downstream controls are settled first. A higher receiving stage raises the upstream water as backwater;
        // it never lowers the receiver, raises above the natural stage, or makes water flow uphill.
        for(int id:downstreamFirst) {
            var reach=byId.get(id);if(reach.downstreamId()<0)continue;
            var own=result.get(id);
            var down=result.get(reach.downstreamId());
            if(down.surfaceY()==DRY_SURFACE||own.status()==Status.EXCLUDED)continue;
            if(down.surfaceY()>Math.floor(reach.naturalSurfaceY()))
                return invalid("downstream stage exceeds upstream natural stage at reach "+id);
            if(own.surfaceY()==DRY_SURFACE||own.surfaceY()<down.surfaceY()) {
                double realized=relativeConveyance(reach.section(),reach.naturalSurfaceY(),down.surfaceY());
                result.put(id,new Stage(id,reach.downstreamId(),Status.ACTIVE,down.surfaceY(),
                        down.surfaceY(),own.targetRatio(),realized,true));
            }
        }
        // Integer-native revalidation after backwater propagation.
        for(var reach:reaches) {
            var own=result.get(reach.id());
            if(own.surfaceY()!=DRY_SURFACE&&!contained(reach.section(),own.surfaceY()))
                return invalid("quantized water is not contained at reach "+reach.id());
            if(reach.downstreamId()>=0) {
                var down=result.get(reach.downstreamId());
                if(own.surfaceY()!=DRY_SURFACE&&down.surfaceY()!=DRY_SURFACE&&own.surfaceY()<down.surfaceY())
                    return invalid("quantized stage ascends upstream at reach "+reach.id());
            }
        }
        return new Solution(true,sorted(result),"");
    }

    private static Stage sectionStage(Reach reach,double maxError) {
        var section=reach.section();
        if(!valid(section,reach.naturalSurfaceY()))
            return stage(reach,Status.INVALID_SECTION,Double.NaN,DRY_SURFACE,Double.NaN,false);
        if(reach.exclusion()==null)return stage(reach,Status.INVALID_SECTION,Double.NaN,DRY_SURFACE,Double.NaN,false);
        if(reach.exclusion()!=Exclusion.NONE) {
            int natural=(int)Math.floor(reach.naturalSurfaceY());
            return stage(reach,Status.EXCLUDED,reach.naturalSurfaceY(),natural,1,false);
        }
        if(!Double.isFinite(reach.flowRatio())||reach.flowRatio()<0||reach.flowRatio()>1)
            return stage(reach,Status.INVALID_FLOW,Double.NaN,DRY_SURFACE,Double.NaN,false);
        if(reach.flowRatio()==0)return stage(reach,Status.DRY,min(section.raw()),DRY_SURFACE,0,false);

        double naturalK=conveyance(section,reach.naturalSurfaceY());
        double low=min(section.raw()),high=reach.naturalSurfaceY();
        for(int i=0;i<64;i++) {
            double mid=(low+high)*.5;
            if(conveyance(section,mid)/naturalK<reach.flowRatio())low=mid;else high=mid;
        }
        double continuous=(low+high)*.5;
        int naturalTop=(int)Math.floor(reach.naturalSurfaceY());
        int first=(int)Math.floor(min(section.raw()))+1;
        int best=DRY_SURFACE;double bestError=Double.POSITIVE_INFINITY,bestRatio=0;
        for(int top=first;top<=naturalTop;top++) {
            if(!contained(section,top))continue;
            double ratio=relativeConveyance(section,reach.naturalSurfaceY(),top);
            double error=Math.abs(ratio-reach.flowRatio());
            if(error<bestError||(error==bestError&&top<best)) {best=top;bestError=error;bestRatio=ratio;}
        }
        if(best==DRY_SURFACE||bestError>maxError)
            return stage(reach,Status.UNSUPPORTED_QUANTIZATION,continuous,DRY_SURFACE,bestRatio,false);
        return stage(reach,Status.ACTIVE,continuous,best,bestRatio,false);
    }

    private static Stage stage(Reach reach,Status status,double continuous,int top,double realized,boolean backwater) {
        return new Stage(reach.id(),reach.downstreamId(),status,continuous,top,reach.flowRatio(),realized,backwater);
    }

    /** Relative section conveyance at a full-block water top. */
    public static double relativeConveyance(CrossSection section,double naturalSurfaceY,int surfaceY) {
        double natural=conveyance(section,naturalSurfaceY);
        return natural<=0?Double.NaN:conveyance(section,surfaceY)/natural;
    }

    /** Uses the wetted faces of the native stepped block section (Manhattan perimeter), not a smoothed Euclidean bed. */
    static double conveyance(CrossSection section,double stage) {
        double[] bed=section.raw();double spacing=section.spacing();
        double area=0,perimeter=0,previous=0;int wet=0;
        for(int i=0;i<bed.length;i++) {
            double depth=Math.max(0,stage-bed[i]);
            area+=depth*spacing;
            if(depth>0){perimeter+=spacing;wet++;}
            if(i==0)perimeter+=depth;else perimeter+=Math.abs(depth-previous);
            previous=depth;
        }
        perimeter+=previous;
        if(wet==0||area<=0||perimeter<=0)return 0;
        double radius=area/perimeter;
        return area*Math.pow(radius,2.0/3.0);
    }

    private static boolean valid(CrossSection section,double naturalStage) {
        if(section==null||section.raw().length<3||!Double.isFinite(section.spacing())||section.spacing()<=0
                ||!Double.isFinite(naturalStage))return false;
        for(double bed:section.raw())if(!Double.isFinite(bed))return false;
        double min=min(section.raw());
        return naturalStage>min&&section.raw()[0]>=naturalStage&&section.raw()[section.raw().length-1]>=naturalStage
                &&wetRuns(section,naturalStage)==1&&conveyance(section,naturalStage)>0;
    }

    private static boolean contained(CrossSection section,int surfaceY) {
        return section.raw()[0]>=surfaceY&&section.raw()[section.raw().length-1]>=surfaceY
                &&wetRuns(section,surfaceY)==1;
    }

    private static int wetRuns(CrossSection section,double surfaceY) {
        int runs=0;boolean wet=false;
        for(double bed:section.raw()) {
            boolean next=surfaceY>bed;
            if(next&&!wet)runs++;
            wet=next;
        }
        return runs;
    }

    private static double min(double[] values){return Arrays.stream(values).min().orElse(Double.NaN);}
    private static List<Stage> sorted(HashMap<Integer,Stage> stages){return stages.values().stream().sorted(Comparator.comparingInt(Stage::id)).toList();}
    private static Solution invalid(String reason){return new Solution(false,List.of(),reason);}

    /** Returns reach ids downstream-first, or null for a cycle. */
    private static int[] downstreamFirst(List<Reach> reaches,HashMap<Integer,Reach> byId) {
        var depth=new HashMap<Integer,Integer>();
        for(var reach:reaches) {
            int id=reach.id(),steps=0;
            var seen=new java.util.HashSet<Integer>();
            while(id>=0&&seen.add(id)&&steps<=reaches.size()){id=byId.get(id).downstreamId();steps++;}
            if(id>=0)return null;depth.put(reach.id(),steps);
        }
        return reaches.stream().sorted(Comparator.comparingInt(reach->depth.get(reach.id())))
                .mapToInt(Reach::id).toArray();
    }
}
