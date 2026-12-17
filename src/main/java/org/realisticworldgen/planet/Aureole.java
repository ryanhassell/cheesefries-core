package org.realisticworldgen.planet;

public final class Aureole {
    /** From the intrusion outward. The ordinal is the order. */
    public enum Zone {CORE,HORNFELS,SKARN,MARBLE,LIMESTONE;
        public String id() {return name().toLowerCase(java.util.Locale.ROOT);}}

    public final long seed;
    /** The intrusion's centre, in blocks. */
    public final double x,z;
    /** Radius of the core and the width of each ring outside it, in blocks. The limestone ring is {@link #LIMESTONE_WIDTH}. */
    public final double core,hornfels,skarn,marble;
    /** Whether the intrusion is the stock of a volcanic body rather than a granite pluton. */
    public final boolean volcanic;
    static final double LIMESTONE_WIDTH=40,LOBE=.13;

    Aureole(long seed,double x,double z,double core,double hornfels,double skarn,double marble,boolean volcanic) {
        this.seed=seed;this.x=x;this.z=z;this.core=core;this.hornfels=hornfels;this.skarn=skarn;this.marble=marble;this.volcanic=volcanic;
    }
    /** The same aureole {@code dx} and {@code dz} blocks over (a wrapped planet repeats). */
    public Aureole shifted(int dx,int dz) {return new Aureole(seed,x+dx,z+dz,core,hornfels,skarn,marble,volcanic);}
    /** The furthest from the centre any zone reaches, with the outline's lobing. */
    public double reach() {return (core+hornfels+skarn+marble+LIMESTONE_WIDTH)*(1+LOBE);}

    /** The outer radius of a zone along a bearing, before the lobing: the core's, then each ring's. */
    public double outer(Zone zone) {
        return switch(zone) {
            case CORE->core;case HORNFELS->core+hornfels;case SKARN->core+hornfels+skarn;case MARBLE->core+hornfels+skarn+marble;
            case LIMESTONE->core+hornfels+skarn+marble+LIMESTONE_WIDTH;
        };
    }
    /** The lobing at a bearing: one factor for every ring, so the bands run parallel. */
    private double lobe(double dx,double dz) {
        double ang=Math.atan2(dz,dx);
        return 1+LOBE*Noise.value(seed,Math.cos(ang)*1.4+3.1,0,Math.sin(ang)*1.4);
    }
    /** The zone at a block column, or null outside the aureole. */
    public Zone zoneAt(double bx,double bz) {
        double dx=bx-x,dz=bz-z,d=Math.hypot(dx,dz)/lobe(dx,dz);
        for(var zone:Zone.values()) if(d<=outer(zone)) return zone;
        return null;
    }
    /** The point at a distance from the centre along a bearing, in block coordinates, lobing included: where a ring really is. */
    public double[] at(Zone zone,double fraction,double bearing) {
        double inner=zone==Zone.CORE?0:outer(Zone.values()[zone.ordinal()-1]);
        double r=(inner+(outer(zone)-inner)*fraction)*lobe(Math.cos(bearing),Math.sin(bearing));
        return new double[]{x+r*Math.cos(bearing),z+r*Math.sin(bearing)};
    }
    @Override public String toString() {
        return String.format(java.util.Locale.ROOT,"%s aureole at %.0f,%.0f: core %.0f, hornfels %.0f, skarn %.0f, marble %.0f",volcanic?"volcanic":"granite",x,z,core,hornfels,skarn,marble);
    }
}
