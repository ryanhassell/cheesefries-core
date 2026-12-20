package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** VX-5. Hot spring pools on a volcano's flanks. A volcano that is still warm (not extinct) heats the groundwater under its
 *  lower flank and the apron round its foot, so a cluster of clear hot pools wells up there, in the hollows of the ground and
 *  nowhere else: the same {@link HotSprings} clusters (pools flooded to their spill points, mineral rims, warm bare ground, a
 *  runoff of step pools) that geothermal districts get, sited from the volcano and not from the district field. Everything
 *  downstream of the siting is the existing hot spring system, so the biome, the decoration and the slow healing of a body
 *  standing in the water ({@link HotSprings#bathing}, which {@code SpringWater} reads) all come with the cluster and none of
 *  it is duplicated here.
 *
 *  <h2>The rule</h2>
 *  <ul>
 *  <li>WHICH volcano: a major edifice (stratovolcano, caldera or shield) with {@link Volcanoes.Edifice#youth()} of at least
 *      {@link #YOUTH_MIN}: an extinct cone has cooled. Cinder cones, domes, maars and rift fields are too small to hold a
 *      hydrothermal system of their own.</li>
 *  <li>WHERE: on the flank, between {@link #FLANK_FROM} and {@link #FLANK_TO} of the edifice's radius, so never in the
 *      summit crater, on the rim or the steep upper cone, and a little past the foot, where the apron is. On ground no steeper
 *      than {@link #SLOPE_MAX} (a hollow can only hold water where the ground lets it stand) that is dry, clear of channels
 *      and above the shore: {@link HotSprings#dry}.</li>
 *  <li>HOW MANY: up to {@link #PER_EDIFICE} clusters round one volcano, at least {@link #APART} blocks from one another, the
 *      warmest and the best placed first. Warmth is the volcano's youth, falling away down the flank and wandering with the
 *      bearing, and cold or high country scores higher, as it does for any hot spring.</li>
 *  </ul>
 *  The rule is pure: it reads the ground through {@link Ground}, so a test can feed it a hand-made volcano. */
public final class VolcanoSprings {
    private VolcanoSprings() {}

    /** An edifice younger than this (0 extinct, 1 erupting) is still warm enough to heat groundwater. */
    public static final double YOUTH_MIN=.2;
    /** The flank, as a share of the edifice's plan radius: from under the rim wall to a little past the foot. */
    public static final double FLANK_FROM=.5,FLANK_TO=1.15;
    /** The steepest ground a flank spring may start on, rise over run over six blocks. Steeper than a geothermal district's
     *  {@link HotSprings#SLOPE_MAX}, because a volcano flank is steep; the flood still has to find a hollow to hold the water. */
    public static final double SLOPE_MAX=.18;
    /** Clusters one volcano may carry, the least distance between two of them, and the bearings and radial steps probed. */
    public static final int PER_EDIFICE=2,BEARINGS=16,STEPS=9;
    public static final double APART=140;
    private static final long SALT=0x5B0A5B5C5L;

    /** What the rule needs to know about the ground, a column at a time. */
    public interface Ground {
        /** Dry, unclaimed land a spring can rise through ({@link HotSprings#dry}) and clear of the shore. */
        boolean dry(int x,int z);
        /** Height of the column's ground, in blocks. */
        double height(int x,int z);
        /** Rise over run over six blocks. */
        double slope(int x,int z);
        /** Climate temperature at the column (cold at or under {@link HotSprings#COLD}). */
        double temperature(int x,int z);
    }

    /** Whether this edifice heats a hydrothermal system on its flank. */
    public static boolean eligible(Volcanoes.Edifice e) {
        return e.major()&&e.youth()>=YOUTH_MIN;
    }

    /** The edifice's candidate spring columns, best first, as {@link HotSprings} lists them: {x, z, score, edifice id, heat,
     *  district, source ordinal}. Heat and district are the bars a volcano's own hydrothermal system stands for, so a cluster
     *  sited here is as "caused" as any: hot (the bar and over, more for a younger cone), and venting. The list is
     *  every probe that stood on gentle, dry flank; {@link HotSprings} keeps up to {@link #PER_EDIFICE} of them that are
     *  {@link #apart}, trying the next where no hollow holds water under one. */
    public static List<double[]> candidates(Volcanoes.Edifice e,Ground g,int sea) {
        var all=new ArrayList<double[]>();
        if(!eligible(e)) return all;
        for(int b=0;b<BEARINGS;b++) {
            // The bearing wanders so the probes are not a ruler's marks: a hash of the edifice and the bearing.
            double angle=(b+Noise.unit(e.seed()^SALT^b))*2*Math.PI/BEARINGS;
            double warmth=.5+.5*Noise.unit(e.seed()^SALT^0x77L^b);
            for(int s=0;s<STEPS;s++) {
                double share=FLANK_FROM+(FLANK_TO-FLANK_FROM)*(s+Noise.unit(e.seed()^SALT^0x99L^(b*31L+s)))/STEPS;
                double r=e.radius()*share;
                int x=(int)Math.floor(e.x()+Math.cos(angle)*r),z=(int)Math.floor(e.z()+Math.sin(angle)*r);
                if(!g.dry(x,z)) continue;
                double height=g.height(x,z);
                if(height<sea+6) continue;
                double slope=g.slope(x,z);
                if(slope>SLOPE_MAX) continue;
                double t=g.temperature(x,z);
                double climate=1+(t<=HotSprings.COLD?.35:0)+(height>=sea+HotSprings.MOUNTAIN?.15:0)
                        -Noise.clamp((t-HotSprings.COLD)*.4,0,.5);
                double heat=Noise.clamp(e.youth()*(1-.45*(share-FLANK_FROM)/(FLANK_TO-FLANK_FROM))*(.7+.3*warmth),0,1);
                // A flatter spot wins over a steeper one: the pool has more room.
                double gentle=1-.5*slope/SLOPE_MAX;
                all.add(new double[]{x+.5,z+.5,heat*climate*gentle,e.id(),
                        Math.max(HotSprings.HEAT_BAR,.5+.5*heat),Math.max(HotSprings.DISTRICT_BAR,.6),SulfurFlats.Source.MAGMATIC.ordinal()});
            }
        }
        all.sort((a,c)->a[2]!=c[2]?Double.compare(c[2],a[2]):a[0]!=c[0]?Double.compare(a[0],c[0]):Double.compare(a[1],c[1]));
        return all;
    }

    /** Whether a candidate may be kept beside the ones already kept for the same edifice. */
    public static boolean apart(List<double[]> kept,double[] c) {
        for(double[] k:kept) if(Math.hypot(k[0]-c[0],k[1]-c[1])<APART) return false;
        return true;
    }
}
