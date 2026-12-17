package org.realisticworldgen.planet;

import java.util.List;

/** One bounded, mass-conserving sand/dust step over explicit loose sediment and surface-water authority. */
public final class AeolianTransport {
    public record Policy(double dryThresholdMps,double saturatedThresholdMps,double maxEntrainmentShare,int maxCells) {
        public Policy {if(!Double.isFinite(dryThresholdMps)||!Double.isFinite(saturatedThresholdMps)||!Double.isFinite(maxEntrainmentShare)||!(dryThresholdMps>0)||saturatedThresholdMps<dryThresholdMps||maxEntrainmentShare<=0||maxEntrainmentShare>1||maxCells<1)throw new IllegalArgumentException("invalid aeolian policy");}
        public static Policy bounded(){return new Policy(7,20,.25,4096);}
    }
    /** Masses are kg over one represented cell; water is mm over the same area. */
    public record Cell(double looseKg,double airborneKg,double erodibility,double surfaceWaterMm,double storageCapacityMm) {
        public Cell {for(double v:new double[]{looseKg,airborneKg,erodibility,surfaceWaterMm,storageCapacityMm})if(!Double.isFinite(v))throw new IllegalArgumentException("non-finite aeolian cell");if(looseKg<0||airborneKg<0||erodibility<0||erodibility>1||surfaceWaterMm<0||storageCapacityMm<=0)throw new IllegalArgumentException("invalid aeolian cell");}
        double saturation(){return Noise.clamp(surfaceWaterMm/storageCapacityMm,0,1);}
    }
    public record Result(List<Cell> cells,double entrainedKg,double depositedKg,double closureErrorKg) {}
    private AeolianTransport() {}

    public static Result step(Policy policy,int width,int height,List<Cell> before,double windX,double windZ) {
        long area=(long)width*height;
        if(policy==null||width<1||height<1||before==null||area!=before.size()||area>policy.maxCells
                ||!Double.isFinite(windX)||!Double.isFinite(windZ))throw new IllegalArgumentException("invalid aeolian stencil");
        double speed=Math.hypot(windX,windZ),max=Math.max(Math.abs(windX),Math.abs(windZ));
        double ax=max==0?0:Math.abs(windX)/max,az=max==0?0:Math.abs(windZ)/max;
        int sx=windX<0?-1:windX>0?1:0,sz=windZ<0?-1:windZ>0?1:0,n=before.size();
        double[] loose=new double[n],air=new double[n],moving=new double[n];double entrained=0,initial=0;
        for(int i=0;i<n;i++){var c=before.get(i);initial+=c.looseKg+c.airborneKg;double threshold=Noise.lerp(policy.dryThresholdMps,policy.saturatedThresholdMps,c.saturation());double excess=Noise.clamp((speed-threshold)/Math.max(threshold,1),0,1);double lift=c.looseKg*c.erodibility*policy.maxEntrainmentShare*excess;loose[i]=c.looseKg-lift;moving[i]=c.airborneKg+lift;entrained+=lift;}
        double[][] weights={{(1-ax)*(1-az),ax*(1-az),(1-ax)*az,ax*az}};
        int[] ox={0,sx,0,sx},oz={0,0,sz,sz};double deposited=0;
        for(int z=0;z<height;z++)for(int x=0;x<width;x++){int from=z*width+x;for(int k=0;k<4;k++){double mass=moving[from]*weights[0][k];if(mass==0)continue;int tx=x+ox[k],tz=z+oz[k];if(tx<0||tx>=width||tz<0||tz>=height){loose[from]+=mass;deposited+=mass;continue;}int to=tz*width+tx;var target=before.get(to);double settle=speed<1?1:Noise.clamp(.08+.72*target.saturation()+.20*(1-Noise.clamp(speed/25,0,1)),.08,1);loose[to]+=mass*settle;air[to]+=mass*(1-settle);deposited+=mass*settle;}}
        var out=new java.util.ArrayList<Cell>(n);double ending=0;for(int i=0;i<n;i++){var c=before.get(i);out.add(new Cell(loose[i],air[i],c.erodibility,c.surfaceWaterMm,c.storageCapacityMm));ending+=loose[i]+air[i];}
        return new Result(List.copyOf(out),entrained,deposited,ending-initial);
    }
}
