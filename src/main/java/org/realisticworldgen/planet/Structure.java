package org.realisticworldgen.planet;

/**
 * L1 structural attitude shared by cave models. Bedding is measured from {@link Lithology}'s actual continuous
 * bed phase; fault orientation and intensity come from the cell's existing tectonic edge. This class creates no
 * independent random fracture field.
 */
public final class Structure {
    public record Sample(double strikeX,double strikeZ,double dipX,double dipZ,double dipRadians,boolean bedValid,
                         double jointPrimaryX,double jointPrimaryZ,double jointSecondaryX,double jointSecondaryZ,
                         double jointIntensity,int faultEdge,double faultX,double faultZ,double faultIntensity,
                         PlateSystem.Boundary boundary) {
        public boolean faulted(){return faultEdge>=0&&faultIntensity>0;}
    }

    private static final double DIFFERENCE_BLOCKS=8,LOCAL_BLOCKS=2,MAX_STRIKE_PHASE_DRIFT=.08;
    private final PlanetModel model;
    private record Held(int cell,Sample sample) {}
    /** Bounded racy memo of immutable regional samples; solver walks revisit the same coarse districts heavily. */
    private final Held[] groundCache=new Held[16384];

    private Structure(PlanetModel model){this.model=model;}
    public static Structure of(PlanetModel model){
        var held=model.derived(Structure.class);
        return held!=null?held:model.derive(Structure.class,new Structure(model));
    }

    /** Structure at the generated ground. Cave models with a known depth should use {@link #at(double,double,double)}. */
    public Sample at(double x,double z){return at(x,model.column((int)Math.floor(x),(int)Math.floor(z)).height(),z);}
    /** Structure through the bed containing {@code y}. Returned horizontal vectors use the queried face's local X/Z axes. */
    public Sample at(double x,double y,double z){
        var p=model.grid.facePoint(x,z);return sample(model.grid.cellAt(x,z),p.face(),p.u(),p.v(),y);
    }
    public Sample atCell(int cell){
        int slot=(int)(Noise.mix(cell)&(groundCache.length-1));var held=groundCache[slot];
        if(held!=null&&held.cell==cell)return held.sample;
        var made=atCell(cell,model.height(cell));groundCache[slot]=new Held(cell,made);return made;
    }
    public Sample atCell(int cell,double y){return sample(cell,model.grid.face(cell),model.grid.u(cell),model.grid.v(cell),y);}

    /** Fault geometry depends on plate motion and position alone. Scans that never
     *  use bedding can skip the bed profiles and leave the ground cache intact. */
    record Fault(int faultEdge,double faultX,double faultZ,double faultIntensity,PlateSystem.Boundary boundary) {
        boolean faulted(){return faultEdge>=0&&faultIntensity>0;}
    }
    Fault faultAtCell(int cell) {
        return fault(cell,model.grid.face(cell),model.grid.u(cell),model.grid.v(cell));
    }
    private Fault fault(int cell,int face,double u,double v) {
        return fault(model.tectonics,model.config.topology(),face,u,v,model.structuralEdge(cell),
                PlateSystem.Boundary.values()[model.boundary(cell)]);
    }

    private Sample sample(int cell,int face,double u,double v,double y) {
        double e=DIFFERENCE_BLOCKS*2/model.config.side(),local=LOCAL_BLOCKS*2/model.config.side(),mid=e*.5;
        var centre=profile(face,u,v);
        // The public attitude is local: use the two-block derivative that cave geometry actually follows. Wider
        // four/eight-block derivatives only decide whether that local attitude is coherent enough to publish.
        double qx=(level(face,u+local,v,y)-level(face,u-local,v,y))/(2*LOCAL_BLOCKS);
        double qz=(level(face,u,v+local,y)-level(face,u,v-local,y))/(2*LOCAL_BLOCKS);
        double qxMid=(level(face,u+mid,v,y)-level(face,u-mid,v,y))/DIFFERENCE_BLOCKS;
        double qzMid=(level(face,u,v+mid,y)-level(face,u,v-mid,y))/DIFFERENCE_BLOCKS;
        double qxFar=(level(face,u+e,v,y)-level(face,u-e,v,y))/(2*DIFFERENCE_BLOCKS);
        double qzFar=(level(face,u,v+e,y)-level(face,u,v-e,y))/(2*DIFFERENCE_BLOCKS);
        double qy=(centre.structuralLevel(y+1)-centre.structuralLevel(y-1))*.5;
        double qyNear=centre.structuralLevel(y+.5)-centre.structuralLevel(y-.5);
        // A bed phase must increase upward through one local sequence. A negative/zero vertical derivative means
        // the sample straddled the cover unconformity's fold step, where one continuous attitude is not defined.
        boolean bedValid=Double.isFinite(qx)&&Double.isFinite(qz)&&Double.isFinite(qy)&&qy>1e-9&&qyNear>1e-9
                &&Math.hypot(qx-qxMid,qz-qzMid)<=Math.max(.02,.5*Math.hypot(qx,qz))
                &&Math.hypot(qxMid-qxFar,qzMid-qzFar)<=Math.max(.02,.5*Math.hypot(qxMid,qzMid))
                &&Math.abs(qy-qyNear)<=Math.max(.02,.5*Math.abs(qy));
        double gx=Math.abs(qy)<1e-9?0:-qx/qy,gz=Math.abs(qy)<1e-9?0:-qz/qy;
        if(!bedValid){gx=0;gz=0;}
        double slope=Math.hypot(gx,gz),dipX,dipZ,strikeX,strikeZ;
        if(slope<1e-9){dipX=1;dipZ=0;strikeX=0;strikeZ=1;}
        else {
            // gx/gz is the bed-height gradient (up-dip); the public vector points down the bed.
            dipX=-gx/slope;dipZ=-gz/slope;strikeX=-dipZ;strikeZ=dipX;
        }
        // A finite derivative can straddle a unit/province discontinuity yet look consistent at two scales. Verify
        // the consequence: the reported strike itself must remain on one structural phase over a four-block chord.
        if(bedValid) {
            double du=strikeX*local,dv=strikeZ*local;
            double phaseA=level(face,u-du,v-dv,y),phaseB=level(face,u+du,v+dv,y);
            double dipU=dipX*local,dipV=dipZ*local;
            double phaseUp=level(face,u-dipU,v-dipV,y),phaseDown=level(face,u+dipU,v+dipV,y);
            if(!Double.isFinite(phaseA)||!Double.isFinite(phaseB)||Math.abs(phaseA-phaseB)>MAX_STRIKE_PHASE_DRIFT
                    ||!Double.isFinite(phaseUp)||!Double.isFinite(phaseDown)||phaseDown<phaseUp-1e-6) {
                bedValid=false;dipX=1;dipZ=0;strikeX=0;strikeZ=1;slope=0;
            }
        }

        var fault=fault(cell,face,u,v);
        double primaryX=fault.faultEdge>=0?fault.faultX:strikeX,primaryZ=fault.faultEdge>=0?fault.faultZ:strikeZ;
        // The second guide is the conjugate structural direction. It is an orientation for consumers, not a claim
        // that a discrete fracture exists; intensity still comes from mapped deformation or folded bedding below.
        double secondaryX=-primaryZ,secondaryZ=primaryX;
        // Folded, visibly bedded rock supplies a weaker flexural-joint guide even away from a mapped plate edge.
        // This is present-day structural geometry, not a reconstructed fracture history.
        double bedJoint=bedValid?Noise.clamp(centre.banding()*Math.sin(Math.atan(slope)),0,1):0;
        double jointIntensity=Math.max(fault.faultIntensity,bedJoint);
        return new Sample(strikeX,strikeZ,dipX,dipZ,Math.atan(slope),bedValid,primaryX,primaryZ,
                secondaryX,secondaryZ,jointIntensity,fault.faultEdge,fault.faultX,fault.faultZ,fault.faultIntensity,fault.boundary);
    }

    private Lithology.Profile profile(int face,double u,double v) {
        // Block geology uses the displaced MaterialBoundary owner, which may differ from grid.cellAt at a contact.
        // Read that exact public authority rather than differentiating an undisplaced coarse-column surrogate.
        var p=canonical(face,u,v);return model.lithology.profile(p[0],p[1]);
    }
    private double level(int face,double u,double v,double y){return profile(face,u,v).structuralLevel(y);}
    /** World block coordinates for a face-local point, canonical across cube and wrapped seams. */
    private double[] canonical(int face,double u,double v) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {
            var q=CubeProjection.canonical(face,u,v);return CubeAtlas.world(model.config.side(),q.face(),q.u(),q.v());
        }
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return new double[]{u*model.config.side()*.5,v*model.config.side()*.5};
    }
    static Fault fault(PlateSystem tectonics,PlanetConfig.Topology topology,int face,double u,double v,
                       int index,PlateSystem.Boundary boundary) {
        if(index<0||index>=tectonics.edges().size()||boundary==PlateSystem.Boundary.PASSIVE)
            return new Fault(-1,0,0,0,boundary);
        var edge=tectonics.edges().get(index);
        double intensity=Noise.clamp(Math.max(Math.abs(edge.shear()),Math.abs(edge.convergence())),0,1);
        var a=tectonics.plates().get(edge.a()).center();var b=tectonics.plates().get(edge.b()).center();
        double x,z;
        if(topology==PlanetConfig.Topology.CUBE) {
            var point=CubeProjection.direction(face,u,v);
            // The great-circle tangent of the plate-centre chord, expressed in this face's local axes.
            var local=CubeProjection.localTangent(face,point.cross(b.subtract(a)));x=local[0];z=local[1];
        } else {
            double nx=b.x()-a.x(),nz=b.z()-a.z();
            if(topology==PlanetConfig.Topology.WRAPPED){nx-=2*Math.rint(nx/2);nz-=2*Math.rint(nz/2);}
            x=-nz;z=nx;
        }
        double n=Math.hypot(x,z);
        if(n<1e-9)return new Fault(-1,0,0,0,boundary);
        double ax=x/n,az=z/n;
        if(Math.hypot(ax,az)<1e-9)return new Fault(-1,0,0,0,boundary);
        return new Fault(index,ax,az,intensity,boundary);
    }
}
