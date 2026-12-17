package org.realisticworldgen.planet;

/** RIVER-GOLD 6.3: {@link PlacerTraps} read from the traced river network, the same reach scan the sampler and the margin
 *  decoration use ({@link RiverMargins#reach}), the painter's own rapid covers ({@link RiverRapidBeds}) and the carry-over of
 *  {@link Confluences}. Nothing here reads {@code Sample.currentX/Z}, which is OCEAN circulation, never the river's flow.
 *
 *  <p>Every direction in this class is the NETWORK's: water runs along +t of a reach (its grade falls along +t, proved by
 *  {@code PlacerTrapsTests.downstreamPointsDownhill}). Pure arithmetic, {@code sqrt} and clamps only. */
public final class NetworkPlacerTraps implements PlacerTraps {
    private final PlanetModel m;
    private final Confluences confluences;

    public NetworkPlacerTraps(PlanetModel model) {
        m=model;confluences=Confluences.of(model);
    }

    @Override public Site at(int x,int z,PlanetModel.Sample s) {
        var r=RiverMargins.reach(m,x,z);
        if(r==null) return null;
        var rivers=m.rivers;
        int from=r.from();double t=r.t();
        double len=Math.max(rivers.reachLength(from),1e-6);
        double width=rivers.channelWidth(from,t,0);
        double cd=s.channelDistance();

        double bar=PlacerGold.up(-r.bend(),0,PlacerGold.BEND_FULL)*PlacerGold.band(cd,.30,.55,1.10,1.35);

        // plunge and runout: the feature of this reach, else the one carried in from the reach above (Confluences)
        double plunge=0,runout=0;
        var fall=rivers.waterfall(from);var rapid=rivers.rapid(from);
        if(fall!=null) plunge=below((t-fall.parameter())*len,width,5);
        if(rapid!=null) runout=below((t-rapid.endParameter())*len,width,6);
        if(fall==null&&rapid==null) {
            var kind=confluences.carryKind(from);
            if(kind!=Confluences.Carry.NONE) {
                double u=confluences.carry(from)+t*len;
                if(kind==Confluences.Carry.FALL) plunge=below(u,width,5);
                else runout=below(u,width,6);
            }
        }

        double braid=PlacerGold.up(rivers.braid(from),.35,.65);

        RiverRapidBeds.Cover cover=RiverRapidBeds.at(m,x,z,s);
        double rapidGravel=0;
        if(s.rapid()>0&&cd<1) rapidGravel=switch(cover.kind()) {case GRAVEL->1;case COBBLE->.5;default->0;};

        double riffleTail=0;
        double riffle=PlacerGold.band(r.poolRiffle(),.70,.85,1.00,1.15);
        if(riffle>0) {
            double ahead=rivers.poolRiffle(from,Math.min(1,t+.01)),behind=rivers.poolRiffle(from,Math.max(0,t-.01));
            if(ahead>behind) riffleTail=riffle;
        }

        double lee=0;
        if(s.rapid()>0&&rapid!=null&&rapid.boulders()>0&&cover.kind()!=RiverRapidBeds.Kind.BOULDER) lee=lee(x,z,from,t,len,width);

        return new Site(from,t,r.bend(),r.gradient(),r.grain(),r.poolRiffle(),RiverMargins.shelter(r),RiverMargins.slack(r),
                bar,lee,plunge,runout,braid,rapidGravel,riffleTail);
    }

    /** {@code [0 < u <= k w] * (1 - up(u, 2w, k w))}: a pool or a run-out that fades out over {@code k} channel widths. */
    private static double below(double u,double w,double k) {
        if(!(u>0)||w<=0||u>k*w) return 0;
        return 1-PlacerGold.up(u,2*w,k*w);
    }

    /** The lattice lee (6.3): 1, .75, .50 when a BOULDER cover lies 1, 2, 3 blocks upstream along the network's own downstream
     *  direction, asked of the MODEL and never of a neighbour chunk. */
    private double lee(int x,int z,int from,double t,double len,double width) {
        var rivers=m.rivers;var grid=m.grid;
        int face=grid.face(from);
        var own=grid.facePoint(x,z);
        boolean cube=m.config.topology()==PlanetConfig.Topology.CUBE;
        if(cube&&own.face()!=face) return 0;
        var pa=rivers.point(from,Math.max(0,t-.02));var pb=rivers.point(from,Math.min(1,t+.02));
        double[] a=grid.block(face,pa.x(),pa.z()),b=grid.block(face,pb.x(),pb.z());
        double dx=b[0]-a[0],dz=b[1]-a[1];
        double d=Math.sqrt(dx*dx+dz*dz);
        if(!(d>0)||d>.2*len+8) return 0;
        // the reach point and the column must be in one frame: under WRAPPED the reach lives in the base tile, so fold the column in
        double cx=x,cz=z;
        if(m.config.topology()==PlanetConfig.Topology.WRAPPED) {
            double side=m.config.side();
            cx-=side*Math.floor(cx/side+.5);cz-=side*Math.floor(cz/side+.5);
        }
        var pm=rivers.point(from,t);double[] mid=grid.block(face,pm.x(),pm.z());
        double ex=mid[0]-cx,ez=mid[1]-cz;
        if(Math.sqrt(ex*ex+ez*ez)>width+8) return 0;
        double nx=dx/d,nz=dz/d;
        for(int k=1;k<=3;k++) {
            int sx=x-(int)Math.round(k*nx),sz=z-(int)Math.round(k*nz);
            if(cube&&grid.facePoint(sx,sz).face()!=own.face()) return 0;
            if(RiverRapidBeds.at(m,sx,sz).kind()==RiverRapidBeds.Kind.BOULDER) return k==1?1:k==2?.75:.50;
        }
        return 0;
    }
}
