package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.ChannelSurface;
import org.realisticworldgen.planet.RiverNetwork;

/** RIVER-REALISM 5.4: the ONE owner function. The scan that used to be written out in {@code PlanetModel.sampleFace} and,
 *  again and thinner, in {@code PlanetModel.overviewChannel} lives here: candidates (legacy ints first, in the exact old order,
 *  then overlay longs), argmin, ties, holds and the winner's surface. The sampler and the overview call it
 *  ({@code RiverCurrents.owner}, {@code RiverMargins} and {@code KarstRiverSections} follow in RR-11b).
 *
 *  <p>Stateless: every call returns a fresh {@link Owner}. With every reach inactive (no overlay entry exists) the result is the
 *  old loop's, bit for bit: each candidate runs the same {@link RiverNetwork} calls through {@link ChannelLayer} in the same order,
 *  and the argmin, the tie list and the hold list store the same values. The two list caps are 16 (they were 8); a column whose
 *  list passes the old cap is counted ({@link ChannelLayer#overflowPastLegacyCap}) because only there is the result not the old one.
 *
 *  <p>Overlay entries pass two gates before any projection (5.4 far field): the entry's box (4 compares), then the distance from
 *  the column to the box against {@link ChannelLayer#farMetres}. A far entry is skipped; its reported ratio would be the constant
 *  {@code OUTER + 1}, which no channel term reads. {@code exactProjection} switches the second gate off (completeness tests). The
 *  REPORTED ratio of an overlay winner is {@code min(true, OUTER + 1)}; the argmin uses the true one. */
public final class OwnerScan {
    private OwnerScan() {}
    /** A winning entry's bed depth law: {@code PlanetModel.channelDepth}, passed in because it needs the planet's geology. */
    @FunctionalInterface public interface Depth {double at(long entry,double t,double width);}

    /** Everything the scan found at one column. Public fields, read by the sampler; never shared between calls. */
    public static final class Owner {
        /** Whether any candidate was found. */
        public boolean found;
        /** The winning entry; meaningful only when {@link #found}. The owner slot of a column holds {@link #slot()}. */
        public long entry;
        /** The reported distance ratio of the winner ({@code +inf} when none), and its true ratio (the argmin key). */
        public double nearest=Double.POSITIVE_INFINITY,trueNearest=Double.POSITIVE_INFINITY;
        public long projection;public double t;
        /** The winner's discharge. */
        public double flow;
        /** The winner's water at its hard parameter; after {@link #surface} its water at the soft parameter, tie-shared. */
        public double channelWater;
        public double channelBar,channelDepth,thalweg,channelSoft=Double.NaN;
        public double channelMetres,channelEnvelope=1,fallingTop=Double.NEGATIVE_INFINITY;
        public double escarpmentSupport,spray,rapid;
        /** RL-28 lift: the boulder step of the winner ({@code -1} when none). */
        public int rapidLift=-1;
        /** R407 holds and ties: entries, their ratios and their projections, in scan order, up to {@link ChannelLayer#LIST_CAP}. */
        public int ties,holds;
        /** CONFLUENCE: the least own ratio of a tributary that yielded this column to the river it runs into (infinity: none). */
        public double mouth=Double.POSITIVE_INFINITY;
        public long[] tieEntry,holdEntry;public double[] tieRatio,holdRatio;public long[] tieProjection,holdProjection;
        /** Overlay entries skipped by the far-field gate (a counter for tests). */
        public int farSkipped;
        private double gx,gz,cellWidth;private long seed;private int liftX,liftZ;private boolean full;

        /** The owner slot value: the winning entry, or {@link ChannelLayer#NO_OWNER}. */
        public long slot() {return found?entry:ChannelLayer.NO_OWNER;}
        /** The host reach of the winner, or {@code -1}. */
        public int reach() {return found?ChannelLayer.reachOf(entry):-1;}
    }

    /** The scan at the grid position {@code (gx, gz)} of {@code face}, whose rounded position is {@code (cx, cz)}.
     *  {@code full = false} is the overview's thin form: argmin, winner and its discharge only (no ties, holds, rapids, spray or
     *  escarpment, which the overview never read). {@code liftX, liftZ} are the block coordinates of the boulder lattice. */
    public static Owner scan(ChannelLayer ch,int face,int cx,int cz,double gx,double gz,double cellWidth,long seed,int liftX,int liftZ,boolean full) {
        Owner o=new Owner();
        o.gx=gx;o.gz=gz;o.cellWidth=cellWidth;o.seed=seed;o.liftX=liftX;o.liftZ=liftZ;o.full=full;
        var span=ch.legacyCandidates(face,cx,cz);
        int[] cells=span.cells();
        for(int k=span.from();k<span.to();k++) consider(ch,o,cells[k]);
        var extra=ch.overlayCandidates(face,cx,cz);
        for(int k=extra.from();k<extra.to();k++) consider(ch,o,extra.entries()[k]);
        if(!full&&o.found) o.flow=ch.discharge(o.entry,o.t);
        return o;
    }

    private static void consider(ChannelLayer ch,Owner o,long e) {
        double gx=o.gx,gz=o.gz,cellWidth=o.cellWidth;
        boolean overlay=ChannelLayer.overlay(e);
        if(overlay) {
            if(!ch.mayInfluence(e,gx,gz)) return;// the entry's box, 4 compares
            if(!ch.exactProjection()&&ch.boxDistanceMetres(e,gx,gz,cellWidth)>ch.farMetres(e,cellWidth)) {o.farSkipped++;return;}
        }
        RiverNetwork rivers=ch.rivers();
        int from=ChannelLayer.reachOf(e);
        // R242: a fall's reach is read in the frame its lip bends, so every fall formula below sees the same edge.
        long projection=ch.project(e,gx,gz);double t=ch.fallParameter(e,projection);
        double distance=StrictMath.sqrt(RiverNetwork.distanceSquared(projection))*cellWidth;
        // Rapids pinch and shallow the channel; the intensity ramps to zero at the window edges and is
        // identically zero through every fall exclusion, so fall geometry sees an unchanged width.
        double width=ch.channelWidth(e,t,distance);
        // Braided and anastomosing reaches spread their bed across a wider envelope; fall reaches never
        // do, so every waterfall, gorge and spray formula keeps receiving the unspread width.
        double widthEff=ch.envelope(e,t,width);
        double mouthTip=ch.mouthTip(e,projection,gx,gz,widthEff);
        widthEff*=mouthTip;// R252: no round cap past a river's mouth
        double ratio=distance/widthEff;
        if(!overlay) {
            double section=rivers.sectionRatio(from,gx,gz);
            if(Double.isFinite(section)&&section>=0) {
                // Variable-width edges can exchange the geometric nearest foot while carrying
                // different widths. Use membership in their existing validated sections; keep
                // geometric projection for the continuous water-grade and bend calculations.
                ratio=section/mouthTip;
                if(distance>0&&ratio>0&&Double.isFinite(ratio))widthEff=distance/ratio;
            }
        }
        // CONFLUENCE: the key the argmin reads. Only a tributary that would win is looked at against the river it runs into.
        double key=ratio;
        if(!overlay&&(ratio<1||!(ratio>=o.trueNearest))) {
            double y=yieldToTrunk(ch,e,gx,gz,cellWidth);
            key=ratio+y;
            if(o.full&&y>0) o.mouth=Math.min(o.mouth,ratio);// order independent: every yielding candidate inside its own channel
        }
        if(!o.full) {
            if(!(key>=o.trueNearest)) win(o,e,projection,t,key,ratio,overlay);// the old overview's test: a NaN ratio still wins
            return;
        }
        double rapidHere=rivers.rapidIntensity(from,t);
        o.escarpmentSupport=Math.max(o.escarpmentSupport,rivers.escarpmentSupport(from,t,distance,width));
        o.spray=Math.max(o.spray,rivers.sprayIntensity(from,t,distance,width));
        double grade=Math.floor(ch.grade(e,t));
        if(ratio<1+ChannelSurface.BAND) {
            if(o.ties<ChannelLayer.LIST_CAP) {
                if(o.tieEntry==null) {o.tieEntry=new long[4];o.tieRatio=new double[4];o.tieProjection=new long[4];}
                else if(o.ties==o.tieEntry.length) {
                    int n=Math.min(ChannelLayer.LIST_CAP,o.ties*2);
                    o.tieEntry=java.util.Arrays.copyOf(o.tieEntry,n);o.tieRatio=java.util.Arrays.copyOf(o.tieRatio,n);o.tieProjection=java.util.Arrays.copyOf(o.tieProjection,n);
                }
                o.tieEntry[o.ties]=e;o.tieRatio[o.ties]=ratio;o.tieProjection[o.ties++]=projection;
                if(o.ties==ChannelLayer.LEGACY_LIST_CAP+1) ch.countLegacyCapOverflow();
            } else ch.countCapOverflow();
        }
        if(ratio>=1&&ratio<RiverNetwork.BANK_REACH) {
            if(o.holds<ChannelLayer.LIST_CAP) {
                if(o.holdEntry==null) {o.holdEntry=new long[4];o.holdRatio=new double[4];o.holdProjection=new long[4];}
                else if(o.holds==o.holdEntry.length) {
                    int n=Math.min(ChannelLayer.LIST_CAP,o.holds*2);
                    o.holdEntry=java.util.Arrays.copyOf(o.holdEntry,n);o.holdRatio=java.util.Arrays.copyOf(o.holdRatio,n);o.holdProjection=java.util.Arrays.copyOf(o.holdProjection,n);
                }
                o.holdEntry[o.holds]=e;o.holdRatio[o.holds]=ratio;o.holdProjection[o.holds++]=projection;
                if(o.holds==ChannelLayer.LEGACY_LIST_CAP+1) ch.countLegacyCapOverflow();
            } else ch.countCapOverflow();
        }
        // [rivers] A fall reach never GOVERNS a shared surface -- its grade steps by the whole drop at the
        // lip and every plunge, gorge and spray formula is written against that exact step -- but it is
        // still a body of water a neighbouring reach can tie against.
        if(key<o.trueNearest) {
            win(o,e,projection,t,key,ratio,overlay);
            o.flow=ch.discharge(e,t);// RR-7 ramp: Q_r(t) on a head reach, the accumulation elsewhere
            o.channelWater=grade;
            o.channelBar=ch.barLift(e,t,distance,widthEff);
            o.channelMetres=distance;o.channelEnvelope=widthEff;
            o.fallingTop=Math.max(rivers.fallingSurface(from,t,distance),rivers.rapidFace(from,t));
            o.rapid=rapidHere;
            // RL-28 lift
            o.rapidLift=rapidHere>0?rivers.boulderLift(o.seed,from,t,ratio,o.liftX,o.liftZ):-1;
        }
    }

    /** CONFLUENCE. Inside the wetted core of the river it runs into, a tributary owns nothing. A reach is drawn as a cubic from
     *  its cell to the confluence node, which lies on the receiving river's centreline, with the river's own direction as its
     *  end tangent: so its last stretch, and the round cap past the node, lie inside that river's channel. The owner is the
     *  nearest reach by distance over its OWN width, and a narrow reach is nearest to everything along its own centreline, so it
     *  owned a ribbon through the middle of the wide river and cut that river's bed to its own shallow one, and its raised rim
     *  stood up as a spit pointing down the river. A tributary column whose ratio to either reach of the river it runs into
     *  (the reach that starts at the node, and the main stem that ends there) is under {@link #YIELD} -- inside the flat bed,
     *  short of the bank slope, which starts at .72 -- is keyed past the whole ratio range of the core, so the river
     *  owns it. This scour-pool transfer requires the same quantized hydraulic plane: a nearby lower part of the trunk
     *  is not yet the tributary's shared pool. Otherwise a wider envelope can make a tributary temporarily borrow a lower
     *  plane and climb back to its own grade before reaching the actual junction. Unequal planes keep ordinary geometric
     *  ownership and surface sharing. The tributary keeps its own mouth through the bank band and its ground outside the river. */
    public static final double YIELD=.72;
    /** The priority adjustment shared by terrain and river readers at a tributary mouth. */
    public static double yieldToTrunk(ChannelLayer ch,long e,double gx,double gz,double cellWidth) {
        long a=ch.trunk(e,0);
        if(a==ChannelLayer.NO_OWNER||ch.waterfall(e)) return 0;
        double ra=trunkRatio(ch,a,gx,gz,cellWidth);
        long b=ch.trunk(e,1);
        double rb=b==ChannelLayer.NO_OWNER?Double.POSITIVE_INFINITY:trunkRatio(ch,b,gx,gz,cellWidth);
        if(!(Math.min(ra,rb)<YIELD))return 0;
        long nearest=rb<ra?b:a;
        if(ch.waterfall(nearest))return 0;
        double own=ch.gradeAt(e,ch.project(e,gx,gz),gx,gz);
        double other=ch.gradeAt(nearest,ch.project(nearest,gx,gz),gx,gz);
        // Select by geometry first: an equal-grade farther trunk must not authorize surrender
        // to a nearer unequal-grade one. gradeAt follows the same soft parameter as surface().
        return poolYield(own,ra,nearest==a?other:Double.NaN,rb,nearest==b?other:Double.NaN);
    }
    /** Shared-pool ownership gate; absent/falling trunks use an infinite ratio or a nonfinite grade.
     *  The geometrically nearest trunk is selected before comparing its quantized soft grade. */
    public static double poolYield(double tributaryGrade,double aRatio,double aGrade,double bRatio,double bGrade) {
        double ratio=Math.min(aRatio,bRatio),grade=bRatio<aRatio?bGrade:aGrade;
        return ratio>=0&&ratio<YIELD&&Double.isFinite(tributaryGrade)&&Double.isFinite(grade)
                &&Math.floor(tributaryGrade)==Math.floor(grade)?1:0;
    }
    /** The ratio the argmin reads for the reach {@code e} at the grid position: the same distance over effective width. */
    private static double trunkRatio(ChannelLayer ch,long e,double gx,double gz,double cellWidth) {
        long projection=ch.project(e,gx,gz);double t=ch.fallParameter(e,projection);
        double distance=StrictMath.sqrt(RiverNetwork.distanceSquared(projection))*cellWidth;
        double width=ch.channelWidth(e,t,distance);
        double widthEff=ch.envelope(e,t,width);
        double mouthTip=ch.mouthTip(e,projection,gx,gz,widthEff);
        widthEff*=mouthTip;
        if(!ChannelLayer.overlay(e)) {
            double section=ch.rivers().sectionRatio(ChannelLayer.reachOf(e),gx,gz);
            if(Double.isFinite(section)&&section>=0)return section/mouthTip;
        }
        return distance/widthEff;
    }

    private static void win(Owner o,long e,long projection,double t,double key,double ratio,boolean overlay) {
        o.found=true;o.entry=e;o.projection=projection;o.t=t;
        o.trueNearest=key;o.nearest=overlay?Math.min(ratio,ChannelLayer.REPORT_CAP):ratio;
    }

    /** The winner's surface, read at the NON-JUMPING parameter (the second half of the old loop's epilogue): water, bar, depth and
     *  thalweg at the soft parameter, the rapid's shallowing, and the shared surface of every tied entry. Call after {@link #scan}
     *  with {@code full = true}. {@code depth} is the planet's bed depth law. */
    public static void surface(ChannelLayer ch,Owner o,double gx,double gz,Depth depth) {
        // [rivers] The governing reach's own plane is read at the non-jumping parameter, which is what stops a
        // single reach stepping its water two blocks between adjacent columns on the concave side of a bend.
        // [rivers] And its bars and islands at the same non-jumping parameter, or an island steps in and out of
        // existence at every polyline vertex.
        // R414: and its pools, riffles, steps and wandering thalweg too, which are keyed along the reach. The parameter is
        // found once and shared: gradeAt, barLiftAt and bendSide each read the same softParameter, so this is bit-identical
        // to calling them, for a third of the cost. A fall reach keeps the hard parameter its every formula is written on.
        if(!o.found) return;
        long e=o.entry;
        if(!ch.waterfall(e)) {
            o.channelSoft=ch.softParameter(e,o.projection,gx,gz);
            o.channelWater=Math.floor(ch.grade(e,o.channelSoft));
            o.channelBar=ch.barLift(e,o.channelSoft,o.channelMetres,o.channelEnvelope,RiverNetwork.side(o.projection));
            o.channelDepth=depth.at(e,o.channelSoft,o.channelEnvelope);
            o.thalweg=ch.thalweg(e,o.channelSoft);
        } else {
            o.channelWater=Math.floor(ch.gradeAt(e,o.projection,gx,gz));
            o.channelBar=ch.barLiftAt(e,o.projection,gx,gz,o.channelMetres,o.channelEnvelope);
            o.channelDepth=depth.at(e,o.t,o.channelEnvelope);
        }
        if(o.rapid>0) o.channelDepth=Math.max(1.2,o.channelDepth*(1-.55*o.rapid));
        // CONFLUENCE. A tributary's mouth is a scour pool in the river's bed, not a place for the river's own bars and islands: where
        // a tributary yielded the column, the river's bar fades out over the tributary's own width (full at its bank, none at its
        // axis), so an island of the river no longer stands up as a spit at the junction and ends in a wall at the next reach.
        if(o.mouth<1&&o.channelBar>0) {double f=Math.max(0,Math.min(1,(o.mouth-.3)/.7));o.channelBar*=f*f*(3-2*f);}
        // [rivers] Two overlapping cores are one body of water; sharing the surface turns the argmin cliff
        // between them into a one-block lip. Inert within half a core width of a centreline.
        // R407: shared with EVERY reach the column ties with, not with the second nearest alone. Chosen by argmin, the rival
        // itself flipped between the second and third nearest reaches where they tied, and the shared surface flipped with
        // it: two block walls inside one channel where it met two others at different levels (SMALL, X1728-1729 Z-450:
        // 67 beside 65 as the rival turned from a reach at 69 to one at 63). Each reach's pull fades out with its tie, so
        // none can enter or leave the sum with a step; with one reach tied this is ChannelSurface.plane exactly.
        if(o.ties>1&&!ch.waterfall(e)) {
            double pull=0,weights=0;
            for(int k=0;k<o.ties;k++) {
                if(o.tieEntry[k]==e) continue;
                double weight=ChannelSurface.weight(o.nearest,o.tieRatio[k]);
                if(weight<=0) continue;
                double other=Math.floor(ch.gradeAt(o.tieEntry[k],o.tieProjection[k],gx,gz));
                pull+=weight*(other-o.channelWater);weights+=weight;
            }
            if(weights>0) o.channelWater=Math.floor(o.channelWater+Math.round(pull/(1+weights)));
        }
    }

    /** The bend side of the winner at its non-jumping parameter (read only where the section is cut, as before). */
    public static double bendSide(ChannelLayer ch,Owner o,double gx,double gz) {
        return Double.isNaN(o.channelSoft)?ch.bendSide(o.entry,o.projection,gx,gz):ch.bendSideAt(o.entry,o.projection,o.channelSoft);
    }

    /** The water entry {@code k} of the hold list stands at, at its own non-jumping parameter (R407). */
    public static double heldWater(ChannelLayer ch,Owner o,int k,double gx,double gz) {
        long e=o.holdEntry[k];
        return Math.floor(ch.grade(e,ch.waterfall(e)?ch.fallParameter(e,o.holdProjection[k]):ch.softParameter(e,o.holdProjection[k],gx,gz)));
    }
}
