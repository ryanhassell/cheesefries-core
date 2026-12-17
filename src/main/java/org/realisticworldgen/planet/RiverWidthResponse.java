package org.realisticworldgen.planet;

/**
 * Longitudinal response of an existing physical width field. Distances and full widths use the same
 * units. The smoothing distance and transition slope are procedural controls, not a calibrated
 * hydraulic law. No new width noise or lateral room is introduced here.
 */
final class RiverWidthResponse {
    private RiverWidthResponse() {}

    /**
     * Normalized triangular average of the piecewise-linear width field on actual river arc.
     * Its half-support is {@code correlationWidths * nominal[i]}. Each linear piece is integrated
     * exactly, including where the triangle changes slope; inserting a collinear hydraulic knot
     * therefore does not change the result at an existing station. End windows are truncated and
     * normalized. The caller supplies hydraulic bounds and restores fixed endpoint widths.
     */
    static double[] smooth(double[] arc,double[] requested,double[] nominal,double correlationWidths) {
        check(arc,requested);check(arc,nominal);
        if(!(correlationWidths>0)||!Double.isFinite(correlationWidths))throw new IllegalArgumentException("correlation widths");
        int n=arc.length;double[] out=new double[n];
        for(int i=0;i<n;i++) {
            double center=arc[i],radius=correlationWidths*nominal[i],sum=0,weight=0;
            if(!Double.isFinite(radius))throw new IllegalArgumentException("smoothing radius");
            for(int j=0;j<n-1;j++) {
                double lo=Math.max(arc[j],center-radius),hi=Math.min(arc[j+1],center+radius);
                if(!(hi>lo))continue;
                for(int half=0;half<2;half++) {
                    double a=half==0?lo:Math.max(lo,center),b=half==0?Math.min(hi,center):hi;
                    if(!(b>a))continue;
                    double middle=(a+b)*.5,span=arc[j+1]-arc[j];
                    double va=requested[j]+(requested[j+1]-requested[j])*(a-arc[j])/span;
                    double vm=requested[j]+(requested[j+1]-requested[j])*(middle-arc[j])/span;
                    double vb=requested[j]+(requested[j+1]-requested[j])*(b-arc[j])/span;
                    double ka=Math.max(0,1-Math.abs(a-center)/radius),km=Math.max(0,1-Math.abs(middle-center)/radius),kb=Math.max(0,1-Math.abs(b-center)/radius);
                    // Simpson is exact for this quadratic product of two linear fields.
                    sum+=(b-a)*(va*ka+4*vm*km+vb*kb)/6;
                    weight+=(b-a)*(ka+kb)*.5;
                }
            }
            out[i]=weight>0?sum/weight:requested[i];
        }
        return out;
    }

    /** Least slope-bounded profile above all required widths, including fixed endpoint minima. */
    static double[] minimum(double[] arc,double[] lower,double maxSlope) {
        check(arc,lower);checkSlope(maxSlope);
        double[] out=lower.clone();
        for(int i=1;i<out.length;i++)out[i]=Math.max(out[i],out[i-1]-maxSlope*(arc[i]-arc[i-1]));
        for(int i=out.length-2;i>=0;i--)out[i]=Math.max(out[i],out[i+1]-maxSlope*(arc[i+1]-arc[i]));
        return out;
    }

    /**
     * Greatest slope-bounded profile no wider than the already fitted upper field. This is the
     * exact minimum of the cones {@code upper[j] + maxSlope * |arc[i]-arc[j]|}; two passes suffice.
     * Returns null when a required hydraulic or fixed endpoint width makes that transition
     * impossible. A successful result never widens a fitted bank (apart from roundoff at a bound).
     */
    static double[] constrain(double[] arc,double[] upper,double[] lower,double maxSlope) {
        check(arc,upper);check(arc,lower);checkSlope(maxSlope);
        double[] out=upper.clone();
        for(int i=1;i<out.length;i++)out[i]=Math.min(out[i],out[i-1]+maxSlope*(arc[i]-arc[i-1]));
        for(int i=out.length-2;i>=0;i--)out[i]=Math.min(out[i],out[i+1]+maxSlope*(arc[i+1]-arc[i]));
        for(int i=0;i<out.length;i++) {
            if(out[i]<lower[i]-1e-9)return null;
            out[i]=Math.max(out[i],lower[i]);
        }
        return out;
    }

    private static void check(double[] arc,double[] widths) {
        if(arc.length<2||widths.length!=arc.length)throw new IllegalArgumentException("width stations");
        for(int i=0;i<arc.length;i++)if(!Double.isFinite(arc[i])||i>0&&!(arc[i]>arc[i-1])
                ||!(widths[i]>0)||!Double.isFinite(widths[i]))throw new IllegalArgumentException("invalid width station");
    }
    private static void checkSlope(double slope) {
        if(!(slope>=0)||!Double.isFinite(slope))throw new IllegalArgumentException("width slope");
    }
}
