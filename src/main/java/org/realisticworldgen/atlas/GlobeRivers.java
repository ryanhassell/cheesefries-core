package org.realisticworldgen.atlas;

/** River pigment in the same geographic chart units as the engraved trees,
 * sampled from the close chart. Never projected or drawn separately.
 * One byte per sample, prepared once on first close inspection of a chart. */
final class GlobeRivers {
    private static final int W=2048,H=1024;
    private final byte[] ink=new byte[W*H];
    private final boolean wrapped;

    GlobeRivers(GlobeChart chart) {
        wrapped=chart.wrapped();
        double scale=W/(double)chart.side();
        for(var path:chart.rivers()) {
            // Feeder streams are narrower than a single close-chart square.
            // Keep them in the source geography without stippling the globe.
            if(path.weight()<2) continue;
            int[] x=path.x(),z=path.z();
            for(int i=1;i<x.length;i++) {
                double dx=(double)x[i]-x[i-1],dz=(double)z[i]-z[i-1];
                // The chart splits paths at seams. Never join opposite poles or
                // draw a stray meridian crossing through the centre of the chart.
                if(wrapped&&(Math.abs(dx)>chart.side()*.5||Math.abs(dz)>chart.side()*.5)) continue;
                stroke(W*.5+x[i-1]*scale-.5,H*.5+z[i-1]*scale*.5-.5,
                        dx*scale,dz*scale*.5,path.weight());
            }
        }
    }

    private void stroke(double x,double z,double dx,double dz,int weight) {
        double radius=.94+.42*weight,peak=92+54*weight;
        double inv=1/Math.max(1e-12,dx*dx+dz*dz);
        int top=Math.max(0,(int)Math.ceil(Math.min(z,z+dz)-radius));
        int bottom=Math.min(H-1,(int)Math.floor(Math.max(z,z+dz)+radius));
        for(int j=top;j<=bottom;j++) {
            // Restrict even long diagonal segments to the strip near this row.
            double t=dz==0?0:(j-z)/dz,span=dz==0?1:radius/Math.abs(dz);
            double a=x+dx*Math.clamp(t-span,0,1),b=x+dx*Math.clamp(t+span,0,1);
            int left=(int)Math.ceil(Math.min(a,b)-radius),right=(int)Math.floor(Math.max(a,b)+radius);
            for(int i=left;i<=right;i++) {
                if(!wrapped&&(i<0||i>=W)) continue;
                double px=i-x,pz=j-z,s=Math.clamp((px*dx+pz*dz)*inv,0,1);
                px-=dx*s;pz-=dz*s;
                double d2=px*px+pz*pz;
                if(d2>=radius*radius) continue;
                int at=j*W+(i&(W-1));
                // Soft banks. Use the strongest influence at a junction rather
                // than adding the strokes from every tributary and every vertex.
                int value=(int)(peak*(1-d2/(radius*radius)));
                if(value>(ink[at]&255)) ink[at]=(byte)value;
            }
        }
    }

    double sample(double u,double v) {
        double x=u*W-.5,z=v*H-.5;
        int i=(int)Math.floor(x),j=(int)Math.floor(z);
        int a=wrapped?i&(W-1):Math.max(0,i),b=wrapped?(i+1)&(W-1):Math.min(W-1,i+1);
        int top=Math.max(0,j)*W,bottom=Math.min(H-1,j+1)*W;
        int nw=ink[top+a]&255,ne=ink[top+b]&255,sw=ink[bottom+a]&255,se=ink[bottom+b]&255;
        if((nw|ne|sw|se)==0) return 0;
        double fx=x-i,fz=z-j;
        return ((nw+(ne-nw)*fx)*(1-fz)+(sw+(se-sw)*fx)*fz)/255.;
    }
}
