package org.realisticworldgen.planet;

/** Coarse cells and canonical neighbor lookup, shared by drainage and interpolation. */
public final class PlanetGrid {
    public final PlanetConfig config;
    public final int n, count;
    public PlanetGrid(PlanetConfig config) { this.config=config; n=config.resolution(); count=config.cells(); }
    public int face(int index) { return index/(n*n); }
    public int x(int index) { return index%n; }
    public int z(int index) { return index/n%n; }
    public double u(int index) { return 2*(x(index)+.5)/n-1; }
    public double v(int index) { return 2*(z(index)+.5)/n-1; }
    public int index(int face,int x,int z) {
        switch(config.topology()) {
            case BOUNDED -> { x=Math.clamp(x,0,n-1); z=Math.clamp(z,0,n-1); }
            case WRAPPED -> { x=Math.floorMod(x,n); z=Math.floorMod(z,n); }
            case CUBE -> {
                if(x<0||z<0||x>=n||z>=n) {
                    // Unfolded across the edge, not projected. Both faces have n cells along a shared edge, so
                    // unfolding maps cell centres exactly onto cell centres and a stencil reaching over the edge
                    // reads the same physical cells from either side. The central projection this replaced
                    // shrinks the along-edge coordinate by 1/(1+d) past the edge, which near a corner picked a
                    // cell one over and left a 17.7 m step at cube edges (CubeTopologyTests).
                    var p=CubeAtlas.fold(n,CubeAtlas.originX(n,face)+x+.5,CubeAtlas.originZ(n,face)+z+.5,face);
                    face=p.face();
                    x=Math.clamp((int)Math.floor(p.x()-CubeAtlas.originX(n,face)),0,n-1);
                    z=Math.clamp((int)Math.floor(p.z()-CubeAtlas.originZ(n,face)),0,n-1);
                }
            }
        }
        return (face*n+z)*n+x;
    }
    public int neighbor(int index,int dx,int dz) { return index(face(index),x(index)+dx,z(index)+dz); }
    // ---- Block coordinates through the topology's layout. A bounded or wrapped plane IS face 0 in block space;
    // a cube lays its six faces out as a net (CubeAtlas). Every lookup from a Minecraft position goes through
    // these three, because a second copy of "which face is this block on" is a seam waiting to happen. The
    // non-cube branches are the exact expressions the callers used before, so those worlds are unchanged. ----
    /** Face and face coordinates of the block column at (blockX, blockZ). */
    public CubeProjection.FacePoint facePoint(double blockX,double blockZ) {
        if(config.topology()==PlanetConfig.Topology.CUBE) return CubeAtlas.columnCentre(config.side(),blockX,blockZ);
        return new CubeProjection.FacePoint(0,blockX*2./config.side(),blockZ*2./config.side());
    }
    /** The coarse cell containing a block column. */
    public int cellAt(double blockX,double blockZ) {
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeAtlas.columnCentre(config.side(),blockX,blockZ);
            return index(p.face(),(int)Math.floor((p.u()+1)*.5*n),(int)Math.floor((p.v()+1)*.5*n));
        }
        return index(0,(int)Math.floor((blockX/config.side()+.5)*n),(int)Math.floor((blockZ/config.side()+.5)*n));
    }
    /** One block axis in the wrapped sampler's half-open interval. Other layouts keep their original coordinates. */
    int wrapBlock(int block) {
        if(config.topology()!=PlanetConfig.Topology.WRAPPED)return block;
        int side=config.side(),half=side/2;
        if(block>=-half&&block<half)return block;
        int r=Math.floorMod(block,side);
        return r>=half?r-side:r;
    }
    /** Canonical field coordinates in CubeSeams packing. Fold the block's centre like columnCentre. */
    long canonicalColumn(int x,int z) {
        if(config.topology()==PlanetConfig.Topology.CUBE&&CubeAtlas.faceAt(config.side(),x,z)<0) {
            var p=CubeAtlas.fold(config.side(),x+.5,z+.5);
            return CubeSeams.pack((int)Math.floor(p.x()),(int)Math.floor(p.z()));
        }
        return CubeSeams.pack(wrapBlock(x),wrapBlock(z));
    }
    /** Chunk gates take the transform of the chunk centre. A turned corner need not be north-west. */
    long canonicalChunkOrigin(int x,int z) {
        if(config.topology()==PlanetConfig.Topology.CUBE&&CubeAtlas.faceAt(config.side(),x,z)<0) {
            var p=CubeAtlas.fold(config.side(),x+8.,z+8.);
            return CubeSeams.pack((int)Math.floor(p.x())&~15,(int)Math.floor(p.z())&~15);
        }
        return CubeSeams.pack(wrapBlock(x),wrapBlock(z));
    }
    /** Block X/Z of a point in face grid coordinates (cell centres at integer gx, gz). */
    public double[] block(int face,double gx,double gz) {
        if(config.topology()==PlanetConfig.Topology.CUBE) return CubeAtlas.world(config.side(),face,2*(gx+.5)/n-1,2*(gz+.5)/n-1);
        return new double[]{(gx+.5)*config.cellWidth()-config.side()/2.0,(gz+.5)*config.cellWidth()-config.side()/2.0};
    }
    /** Planetary latitude in [-1,1], negative south. On a cube the grid coordinate is not latitude — a face
     *  is a projection, so latitude has to come from the direction the cell actually points. Climate and
     *  ocean circulation both key off this, and they must key off the SAME expression: a second copy that
     *  drifts would put the trade winds at one latitude and the temperature bands at another. */
    public double latitude(int index) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return v(index);
        return Math.asin(CubeProjection.direction(face(index),u(index),v(index)).y())/(Math.PI/2);
    }
    public float interpolate(float[] field,int face,double u,double v) {
        double gx=(u+1)*.5*n-.5,gz=(v+1)*.5*n-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);
        double tx=gx-x,tz=gz-z;
        return (float)Noise.lerp(Noise.lerp(field[index(face,x,z)],field[index(face,x+1,z)],tx),
                Noise.lerp(field[index(face,x,z+1)],field[index(face,x+1,z+1)],tx),tz);
    }
    /** Continuous first derivatives remove the visible coarse-cell facets in terrain normals. */
    public float interpolateCubic(float[] field,int face,double u,double v) {
        double gx=(u+1)*.5*n-.5,gz=(v+1)*.5*n-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);double tx=gx-x,tz=gz-z;
        return (float)cubic(row(field,face,x,z-1,tx),row(field,face,x,z,tx),
                row(field,face,x,z+1,tx),row(field,face,x,z+2,tx),tz);
    }
    /** A uniform cubic B-spline of the field over the same 4x4 cells {@link #interpolateCubic} reads, with its slope and
     *  curvature, per unit of u and of v, added times {@code weight} into {@code out}: {value, d/du, d/dv, d2/du2,
     *  d2/dudv, d2/dv2}. It does not pass through the cell values (it is their local average, (a+4b+c)/6 at a centre),
     *  but it is C2, so its curvature is continuous across cell walls where Catmull-Rom's steps: for anything that reads a
     *  field's curvature rather than its value. */
    public void bspline(float[] field,int face,double u,double v,double weight,double[] out) {
        spline(field,null,face,u,v,weight,out,true);
    }
    /** Two fields on one stencil. Adds the same six terms per field as bspline, or just
     *  the two values in slots 0 and 1 for the finite differences on a torus or cube. */
    void bsplinePair(float[] a,float[] b,int face,double u,double v,double[] out,boolean derivatives) {
        spline(a,b,face,u,v,1,out,derivatives);
    }
    private void spline(float[] a,float[] b,int face,double u,double v,double weight,double[] out,boolean derivatives) {
        double gx=(u+1)*.5*n-.5,gz=(v+1)*.5*n-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);double tx=gx-x,tz=gz-z;
        double w0=basis(0,tx),w1=basis(1,tx),w2=basis(2,tx),w3=basis(3,tx);
        double d0=slope(0,tx),d1=slope(1,tx),d2=slope(2,tx),d3=slope(3,tx);
        double q0=bend(0,tx),q1=bend(1,tx),q2=bend(2,tx),q3=bend(3,tx);
        double k=n*.5; // d/du = d/dgx * n/2
        // Within a face every topology uses the same contiguous rows. Map every edge
        // sample through index so clamping, wrapping and rotated cube corners stay exact.
        boolean inside=x>=1&&x<n-2&&z>=1&&z<n-2;
        for(int j=0;j<4;j++) {
            int row=z-1+j;
            int i0,i1,i2,i3;
            if(inside) {
                i0=(face*n+row)*n+x-1;i1=i0+1;i2=i0+2;i3=i0+3;
            } else {
                i0=index(face,x-1,row);i1=index(face,x,row);i2=index(face,x+1,row);i3=index(face,x+2,row);
            }
            double w=weight*basis(j,tz),d=weight*slope(j,tz),q=weight*bend(j,tz);
            for(int f=0;f<(b==null?1:2);f++) {
                float[] field=f==0?a:b;
                double v0=field[i0],v1=field[i1],v2=field[i2],v3=field[i3];
                // Preserve the old ascending multiply-add order, including the initial positive zero.
                double r=0.0+w0*v0+w1*v1+w2*v2+w3*v3;
                if(!derivatives) {out[f]+=w*r;continue;}
                double s=0.0+d0*v0+d1*v1+d2*v2+d3*v3;
                double t=0.0+q0*v0+q1*v1+q2*v2+q3*v3;
                int at=f*6;
                out[at]+=w*r;out[at+1]+=w*s*k;out[at+2]+=d*r*k;
                out[at+3]+=w*t*k*k;out[at+4]+=d*s*k*k;out[at+5]+=q*r*k*k;
            }
        }
    }
    private static double basis(int i,double t) {
        double s=1-t;
        return switch(i) {
            case 0 -> s*s*s/6;
            case 1 -> (3*t*t*t-6*t*t+4)/6;
            case 2 -> (-3*t*t*t+3*t*t+3*t+1)/6;
            default -> t*t*t/6;
        };
    }
    private static double slope(int i,double t) {
        double s=1-t;
        return switch(i) {case 0 -> -s*s/2;case 1 -> 1.5*t*t-2*t;case 2 -> -1.5*t*t+t+.5;default -> t*t/2;};
    }
    private static double bend(int i,double t) {
        return switch(i) {case 0 -> 1-t;case 1 -> 3*t-2;case 2 -> 1-3*t;default -> t;};
    }
    private double row(float[] field,int face,int x,int z,double t) {
        return cubic(field[index(face,x-1,z)],field[index(face,x,z)],field[index(face,x+1,z)],field[index(face,x+2,z)],t);
    }
    private static double cubic(double a,double b,double c,double d,double t) {
        return b+.5*t*(c-a+t*(2*a-5*b+4*c-d+t*(3*(b-c)+d-a)));
    }
}
