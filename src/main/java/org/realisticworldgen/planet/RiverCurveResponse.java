package org.realisticworldgen.planet;

import java.util.Arrays;

/** Bounded geometric refinement of an already evolved river, in world metres. */
final class RiverCurveResponse {
    private RiverCurveResponse() {}
    record Shape(double[] x,double[] z,double[] station,double[] width,double[] curvature) {}

    /**
     * Replace interior corners by flattened quadratic fillets. The first two and last two vertices
     * stay exact. A fillet trims at most one quarter of either adjacent edge, so neighboring trims
     * cannot overlap. Stations follow the same monotone quadratic interpolation as the geometry.
     * Every fillet includes its quadratic midpoint; further subdivisions satisfy an error bound
     * max(.25m,.01W). These are numerical resolution choices, not a migration law. The served result
     * is this bounded polyline, not a claim of exact C1 continuity between its finite segments.
     * Null means invalid input or an exceeded global node budget; the caller retains the old curve.
     * All terrain, width, ownership, grade and bundle checks still belong to the caller.
     */
    static Shape round(double[] x,double[] z,double[] station,double[] width,int maxNodes) {
        int n=x.length;
        if(n<2||n>maxNodes||z.length!=n||station.length!=n||width.length!=n)return null;
        for(int i=0;i<n;i++)if(!Double.isFinite(x[i])||!Double.isFinite(z[i])||!Double.isFinite(station[i])
                ||!(width[i]>0)||!Double.isFinite(width[i])||i>0&&(!(station[i]>station[i-1])
                ||!(StrictMath.hypot(x[i]-x[i-1],z[i]-z[i-1])>1e-8)))return null;
        double[] ox=new double[maxNodes],oz=new double[maxNodes],ou=new double[maxNodes],ow=new double[maxNodes];int count=0;
        for(int i=0;i<n;i++) {
            double ax=0,az=0,bx=0,bz=0,au=0,bu=0;int pieces=0;
            if(i>=2&&i<n-2) {
                double ix=x[i]-x[i-1],iz=z[i]-z[i-1],ex=x[i+1]-x[i],ez=z[i+1]-z[i];
                double before=StrictMath.hypot(ix,iz),after=StrictMath.hypot(ex,ez);
                double turn=StrictMath.atan2(ix*ez-iz*ex,ix*ex+iz*ez);
                if(Math.abs(turn)>1e-7&&Math.abs(turn)<Math.PI-1e-5) {
                    double trim=.25*Math.min(before,after),fi=trim/before,fo=trim/after;
                    ax=x[i]-fi*ix;az=z[i]-fi*iz;bx=x[i]+fo*ex;bz=z[i]+fo*ez;
                    au=station[i]-fi*(station[i]-station[i-1]);bu=station[i]+fo*(station[i+1]-station[i]);
                    double error=.5*StrictMath.hypot(x[i]-(ax+bx)*.5,z[i]-(az+bz)*.5),tolerance=Math.max(.25,.01*width[i]);
                    pieces=2;while(error/(pieces*(double)pieces)>tolerance&&pieces<16)pieces*=2;
                    if(error/(pieces*(double)pieces)>tolerance)return null;
                }
            }
            if(pieces==0) {
                if(count>=maxNodes)return null;
                ox[count]=x[i];oz[count]=z[i];ou[count]=station[i];ow[count]=width[i];count++;
            } else {
                if(count+pieces+1>maxNodes)return null;
                for(int j=0;j<=pieces;j++) {
                    double t=j/(double)pieces,a=(1-t)*(1-t),b=2*t*(1-t),c=t*t;
                    ox[count]=a*ax+b*x[i]+c*bx;oz[count]=a*az+b*z[i]+c*bz;
                    ou[count]=a*au+b*station[i]+c*bu;
                    int edge=ou[count]<=station[i]?i-1:i;
                    double f=(ou[count]-station[edge])/(station[edge+1]-station[edge]);
                    ow[count]=width[edge]+f*(width[edge+1]-width[edge]);count++;
                }
            }
        }
        ox=Arrays.copyOf(ox,count);oz=Arrays.copyOf(oz,count);ou=Arrays.copyOf(ou,count);ow=Arrays.copyOf(ow,count);
        for(int i=1;i<count;i++)if(!(ou[i]>ou[i-1])||!(StrictMath.hypot(ox[i]-ox[i-1],oz[i]-oz[i-1])>1e-8))return null;
        return new Shape(ox,oz,ou,ow,curvature(ox,oz,ow));
    }

    /**
     * Signed turning measure averaged over a triangular physical-arc window of one local full
     * width. Inserting collinear vertices adds zero turn and leaves every existing query unchanged.
     * This describes the served geometry; it does not add a bend or alter its wavelength.
     */
    static double[] curvature(double[] x,double[] z,double[] width) {
        int n=x.length;double[] arc=new double[n],turn=new double[n],out=new double[n];
        for(int i=1;i<n;i++)arc[i]=arc[i-1]+StrictMath.hypot(x[i]-x[i-1],z[i]-z[i-1]);
        for(int i=1;i<n-1;i++) {
            double ax=x[i]-x[i-1],az=z[i]-z[i-1],bx=x[i+1]-x[i],bz=z[i+1]-z[i];
            turn[i]=StrictMath.atan2(ax*bz-az*bx,ax*bx+az*bz);
        }
        for(int i=1;i<n-1;i++) {
            double radius=width[i],left=Math.min(radius,arc[i]-arc[0]),right=Math.min(radius,arc[n-1]-arc[i]);
            double area=left-left*left/(2*radius)+right-right*right/(2*radius),sum=0;
            for(int j=1;j<n-1;j++)sum+=turn[j]*Math.max(0,1-Math.abs(arc[j]-arc[i])/radius);
            out[i]=area>0?sum/area:0;
        }
        return out;
    }
}
