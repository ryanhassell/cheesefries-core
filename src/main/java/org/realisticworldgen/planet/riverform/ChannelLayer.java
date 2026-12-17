package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

import java.util.concurrent.atomic.LongAdder;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

/** RIVER-REALISM 5.1: the thin facade {@code PlanetModel} owns and every channel consumer calls. Each method delegates in one
 *  line to the class that owns the logic, so parallel tasks edit different classes.
 *
 *  <p>Stage 1 ({@link #build}) runs in the {@code PlanetModel} constructor on both paths, immediately after {@code deltas}
 *  (the last writer of the network's wide-scan stamps) and before {@code fans}, {@code landmarks}, {@code tepuis} and
 *  {@code towerKarst}, so those read the layer at construction. Stage 2 ({@link #finish}) builds the stamped {@link RiverFeatures}.
 *
 *  <h2>Entries (RR-11a)</h2>
 *  An ENTRY is the unit the sampler scans: a {@code long}. Bit 63 marks an OVERLAY entry (a thread, a tail, a feature of the
 *  new planform); the low 32 bits are the HOST REACH ({@link #reachOf}); bits 32..62 are the overlay's own slot. A LEGACY entry
 *  is a reach cell: the entry equals the (non-negative) reach id, so {@code entry == reachOf(entry)}, and every method below on
 *  a legacy entry is a one-line call of the same {@link RiverNetwork} method on its reach, bit for bit. An overlay entry needs
 *  geometry that RR-13 builds; until then none exists, so none is ever listed and the overlay methods that need geometry throw.
 *  The overlay's box, extent and widest effective width are stored by the {@link ReachIndex} (5.9). */
public final class ChannelLayer {
    /** Bit 63 of an entry: an overlay entry. */
    public static final long OVERLAY=1L<<63;
    /** The owner slot of a column no entry owns. (An overlay entry of reach 0 and slot 0, which is exactly this value, is never issued.) */
    public static final long NO_OWNER=Long.MIN_VALUE;
    /** The largest ratio a column reports for an overlay entry (5.4 far field): {@code OUTER + 1}. */
    public static final double REPORT_CAP=RiverNetwork.OUTER+1;
    /** Tie and hold lists keep up to this many entries (5.4; today's cap is 8). */
    public static final int LIST_CAP=16,LEGACY_LIST_CAP=8;

    private final RiverFormOptions options;
    private final RiverNetwork rivers;
    private final float[] accumulation;
    private volatile ReachIndex index;
    /** Stage 2 (RR-8a): the stamped features. {@link RiverFeatures#EMPTY} until {@link #finish}, and always with the switches off. */
    private volatile RiverFeatures features=RiverFeatures.EMPTY;
    private final java.util.List<RiverFeatures.Source> featureSources=new java.util.concurrent.CopyOnWriteArrayList<>();
    private final LongAdder overflowLegacyCap=new LongAdder(),overflowCap=new LongAdder();
    private ChannelLayer(RiverFormOptions options,RiverNetwork rivers,float[] accumulation,ReachIndex index) {
        this.options=options;this.rivers=rivers;this.accumulation=accumulation;this.index=index;
    }
    /** Stage 1. Freezes the network's wide-scan stamps (there is no writer after the deltas) and indexes every cell.
     *  {@code accumulation} is the drainage's per-cell accumulation, the discharge a legacy reach reports. */
    public static ChannelLayer build(PlanetGrid grid,RiverNetwork rivers,RiverFormOptions options,float[] accumulation) {
        rivers.freezeWideScan();
        return new ChannelLayer(options,rivers,accumulation,ReachIndex.buildLegacy(grid,rivers));
    }
    /** Offers a feature source (RR-8b {@code Headwaters}, RR-17 oxbows) to stage 2. Call before {@link #finish}. */
    public void registerSource(RiverFeatures.Source source) {featureSources.add(source);}
    /** Stage 2 (5.1, RR-8a): the LAST statement of both {@code PlanetModel} constructor paths, when the uncarved ground can be sampled.
     *  Collects the registered sources' candidates, runs the ordered global rework against the channels and stamps the survivors.
     *  With the headwater and planform switches both off nothing is built, so the planet is {@code main}'s. */
    public void finish(PlanetGrid grid,double cellWidth,RiverFeatures.Ground uncarved) {
        // Valley-floor constrained migration is installed after stage 1. Its conservative boxes are
        // known without a run; refresh candidates before any finished column can observe the model.
        if(rivers.hasMigrationCandidates())index=ReachIndex.buildLegacy(grid,rivers);
        if(!options.headwaters()&&!options.planform()) return;
        var candidates=new java.util.ArrayList<RiverFeatures.Feature>();
        var context=new RiverFeatures.Context(grid,rivers,cellWidth,uncarved);
        for(var source:featureSources) source.candidates(context,candidates::add);
        features=RiverFeatures.build(grid,cellWidth,candidates,f->true);
    }
    /** The registered source of the given type, or null (tests and reports). */
    public <T extends RiverFeatures.Source> T source(Class<T> type) {
        for(var s:featureSources) if(type.isInstance(s)) return type.cast(s);
        return null;
    }
    /** The stamped features. */
    public RiverFeatures features() {return features;}
    /** Replaces the stamped features (tests install synthetic ones; not thread-safe against concurrent scans). */
    public void setFeatures(RiverFeatures stamped) {this.features=stamped;}
    /** The feature pass's query (5.4): what the stamped features do to the column; {@link RiverFeatures.Fx#NONE} when none reach it. */
    public RiverFeatures.Fx features(int face,double gx,double gz,int cell,double nearest,double h,double uncarved) {
        return features.features(face,gx,gz,cell,nearest,h,uncarved);
    }
    public RiverFormOptions options() {return options;}
    public ReachIndex index() {return index;}
    /** Replaces the overlay part of the index (RR-13 builds it; tests use it with synthetic entries). Not thread-safe against
     *  concurrent scans: call it before the layer is shared. */
    public void setOverlay(ReachIndex withOverlay) {this.index=withOverlay;}
    public RiverNetwork rivers() {return rivers;}
    /** The reaches the sampler scans at the rounded grid position {@code (cx, cz)} of {@code face} (see {@link ReachIndex}). */
    public ReachIndex.Span legacyCandidates(int face,int cx,int cz) {return index.legacy(face,cx,cz);}
    /** The overlay entries whose stamped box meets the cell of the rounded position {@code (cx, cz)}, ascending. */
    public ReachIndex.LongSpan overlayCandidates(int face,int cx,int cz) {return index.overlay(face,cx,cz);}

    // --- entry encoding ---------------------------------------------------------------------------------------------
    public static boolean overlay(long e) {return e<0;}
    /** The host reach of an entry (a legacy entry is its own reach). */
    public static int reachOf(long e) {return (int)e;}
    public static long legacy(int reach) {return reach;}

    // --- overflow counters (5.4 tie and hold caps) --------------------------------------------------------------------
    /** Columns whose tie or hold list went past TODAY's cap of 8 (they would differ from main); the neutrality probe asserts 0. */
    public long overflowPastLegacyCap() {return overflowLegacyCap.sum();}
    /** Entries dropped because a list was full at {@link #LIST_CAP}. */
    public long overflowPastCap() {return overflowCap.sum();}
    void countLegacyCapOverflow() {overflowLegacyCap.increment();}
    void countCapOverflow() {overflowCap.increment();}

    // --- the entry API (5.1): inactive reaches delegate to RiverNetwork --------------------------------------------------
    /** Packed (sign * dist^2 in cell units, axis t), as {@link RiverNetwork#project}. */
    public long project(long e,double gx,double gz) {requireLegacy(e);return rivers.project((int)e,gx,gz);}
    /** The first gate: always true for a legacy entry (the index listed it by the old scan radius); for an overlay entry, the column is
     *  inside the built box widened by the far margin. */
    public boolean mayInfluence(long e,double gx,double gz) {
        return e>=0||index.inBox(e,gx,gz);
    }
    public double fallParameter(long e,long projection) {requireLegacy(e);return rivers.fallParameter((int)e,projection);}
    public double softParameter(long e,long projection,double gx,double gz) {requireLegacy(e);return rivers.softParameter((int)e,projection,gx,gz);}
    public double gradeAt(long e,long projection,double gx,double gz) {requireLegacy(e);return rivers.gradeAt((int)e,projection,gx,gz);}
    public double grade(long e,double t) {requireLegacy(e);return rivers.grade((int)e,t);}
    public double channelWidth(long e,double t,double distance) {requireLegacy(e);return rivers.channelWidth((int)e,t,distance);}
    /** The braid-spread width (legacy: {@link RiverNetwork#effectiveWidth}). */
    public double envelope(long e,double t,double channelWidth) {requireLegacy(e);return rivers.sampledEnvelope((int)e,t,channelWidth);}
    public double mouthTip(long e,long projection,double gx,double gz,double width) {requireLegacy(e);return rivers.mouthTip((int)e,projection,gx,gz,width);}
    /** The share of the reach's discharge this entry carries: 1 on a legacy entry. */
    public double share(long e,double t) {requireLegacy(e);return 1;}
    /** The depth factor of the entry's own discharge: 1 on a legacy entry. */
    public double depthFactor(long e,double t) {requireLegacy(e);return 1;}
    public double bendSideAt(long e,long projection,double soft) {requireLegacy(e);return rivers.bendSideAt((int)e,projection,soft);}
    public double bendSide(long e,long projection,double gx,double gz) {requireLegacy(e);return rivers.bendSide((int)e,projection,gx,gz);}
    public double thalweg(long e,double t) {requireLegacy(e);return rivers.thalweg((int)e,t);}
    public double poolRiffle(long e,double t) {requireLegacy(e);return rivers.poolRiffle((int)e,t);}
    public double barLift(long e,double t,double distance,double envelope) {requireLegacy(e);return rivers.barLift((int)e,t,distance,envelope);}
    /** RT-19: the same, with the side of the centreline the column lies on (+1 or -1), which a braid bar pattern needs. */
    public double barLift(long e,double t,double distance,double envelope,double side) {requireLegacy(e);return rivers.barLift((int)e,t,distance,envelope,side);}
    public double barLiftAt(long e,long projection,double gx,double gz,double distance,double envelope) {
        requireLegacy(e);return rivers.barLiftAt((int)e,projection,gx,gz,distance,envelope);
    }
    /** Q_r(t) x share: the one discharge (3.5). A legacy entry reports the reach's discharge with the drainage accumulation. */
    public double discharge(long e,double t) {requireLegacy(e);int from=(int)e;return rivers.discharge(from,t,accumulation[from]);}
    /** The reach id: RIVER-LIFE's scale key and P3's {@code RiverFlowState} key. */
    public long scaleKey(long e) {return reachOf(e);}
    public boolean waterfall(long e) {return rivers.waterfall(reachOf(e))!=null;}
    /** CONFLUENCE: the k-th reach of the river entry {@code e} runs into as a non-major inflow, as a legacy entry, or {@code NO_OWNER}. */
    public long trunk(long e,int k) {if(overlay(e)) return NO_OWNER;int r=rivers.trunkReach(reachOf(e),k);return r<0?NO_OWNER:legacy(r);}
    public boolean exactProjection() {return options.exactProjection();}

    // --- overlay extents (5.9): the far-field rule reads them -----------------------------------------------------------
    /** The entry's box {@code {minGx, minGz, maxGx, maxGz}} in grid units from its BUILT extent; an overlay entry only. */
    public float[] bounds(long e) {return index.box(e);}
    /** The largest built lateral extent {@code X_e} of an overlay entry from its axis, in grid (cell) units. */
    public double extent(long e) {return index.extent(e);}
    /** The far line in METRES, measured from the entry's built box (which already contains {@code X_e}): {@code (OUTER + 1) effW + 2}
     *  with {@code effW} the entry's widest effective width. Tighter than or equal to {@code X_e + (OUTER + 1) effW + 2} from the axis. */
    public double farMetres(long e,double cellWidth) {return ReachIndex.farMargin(index.maxWidth(e));}
    /** Metres from the grid point to the entry's BUILT box (0 inside it): the cheap bound before any projection. */
    public double boxDistanceMetres(long e,double gx,double gz,double cellWidth) {
        return index.boxDistance(e,gx,gz)*cellWidth;
    }
    /** Every entry: each legacy reach (in id order), then every overlay entry (ascending). */
    public LongStream entries() {
        return LongStream.concat(IntStream.range(0,index.reachCount()).filter(rivers::contains).asLongStream(),index.overlayEntries());
    }
    private void requireLegacy(long e) {
        if(e<0) throw new IllegalStateException("overlay entry "+Long.toHexString(e)+" has no geometry before RR-13");
    }
}
