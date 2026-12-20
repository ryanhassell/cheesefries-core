package org.realisticworldgen.planet;

/** Material authority for the relief already authored in a surface rapid.
 *
 * <p>{@link RiverNetwork#boulderLift} shapes real bed-grounded boulders while leaving the thalweg open. This class
 * identifies those exact columns for the block painter, and grades the remaining rapid bed between source-rock gravel
 * and clustered cobble. It never raises a block, changes a water surface, or places a cross-channel sill.</p> */
public final class RiverRapidBeds {
    private RiverRapidBeds() {}

    public enum Kind {NONE,GRAVEL,COBBLE,BOULDER}
    public record Cover(Kind kind,int reach,double parameter,double ratio,double intensity,int lift) {
        public static final Cover NONE=new Cover(Kind.NONE,-1,Double.NaN,Double.NaN,0,-1);
        public boolean present(){return kind!=Kind.NONE;}
    }

    /** Exact cover at one final model column. Standing water, falls, banks and non-rapid reaches return NONE. */
    public static Cover at(PlanetModel model,int x,int z) {
        x=model.grid.wrapBlock(x);z=model.grid.wrapBlock(z);
        return at(model,x,z,model.column(x,z));
    }

    /** Same query when the caller already owns the immutable final surface sample. */
    public static Cover at(PlanetModel model,int x,int z,PlanetModel.Sample sample) {
        // A rapid's own one-block falling face is part of the rapid, not the named-waterfall exclusion below.
        if(sample.rapid()<=0||sample.channelDistance()>=1||!Double.isFinite(sample.riverWater()))return Cover.NONE;
        // The terrain sampler folds a wrapped column before computing its boulder lattice.
        x=model.grid.wrapBlock(x);z=model.grid.wrapBlock(z);
        var face=model.grid.facePoint(x,z);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        if(Double.isFinite(model.lakes.water(model.grid,face.face(),gx,gz,sample.height()))
                ||Double.isFinite(sample.water())&&sample.water()>sample.riverWater()+1e-6)return Cover.NONE;
        int reach=RiverCurrents.of(model).governingReach(x,z);
        if(reach<0||model.rivers.waterfall(reach)!=null||model.rivers.rapid(reach)==null)return Cover.NONE;
        long projection=model.rivers.project(reach,gx,gz);
        double hard=model.rivers.fallParameter(reach,projection);
        double distance=Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
        double width=model.rivers.channelWidth(reach,hard,distance);
        double effective=model.rivers.effectiveWidth(reach,width)
                *model.rivers.mouthTip(reach,projection,gx,gz,model.rivers.effectiveWidth(reach,width));
        double ratio=distance/Math.max(1e-9,effective);
        if(ratio>=1)return Cover.NONE;
        int lift=model.rivers.boulderLift(model.seed,reach,hard,ratio,x,z);
        Kind kind=kind(model.seed,x,z,sample.rapid(),model.rivers.grain(reach),
                model.rivers.rapid(reach).boulders(),lift);
        return new Cover(kind,reach,hard,ratio,sample.rapid(),lift);
    }

    /** Pure material decision. A boulder is exact terrain metadata; cobbles need coarse local supply and cluster. */
    static Kind kind(long seed,int x,int z,double rapid,double grain,double rockSupply,int lift) {
        if(rapid<=0)return Kind.NONE;
        if(lift>=0)return Kind.BOULDER;
        double competence=Noise.clamp(rapid*(.35+.65*Math.max(grain,rockSupply)),0,1);
        double cluster=.58*Noise.value(seed^0x68A91D2BL,x/4.5,0,z/4.5)
                +.42*Noise.value(seed^0x41C0BB1EL,x/1.8,0,z/1.8);
        return competence>=.18&&cluster>.38-.72*competence?Kind.COBBLE:Kind.GRAVEL;
    }
}
