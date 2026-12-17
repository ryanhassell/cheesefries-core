package org.realisticworldgen.planet;

import java.util.function.Consumer;

/**
 * Observation seam for the channel-belt source and capacity experiment (docs/CHANNEL-BELT-SEDIMENT-DESIGN.md, "Next bounded
 * experiment"). It is read by {@code PlanetModel.sampleFace} and by nothing else in production.
 *
 * A column in the bank band (nearest at or above 1, inside the scan envelope) is reported too, with {@code plain} NaN and
 * {@code target} the banked ground, so a report can see the room beside the core.
 *
 * With {@link #observer} null (the default) the sampler pays one volatile read and allocates nothing. With an observer the
 * sampler hands it one detached {@link Column} per FINAL sample (the sample that lays features and crater lakes) whose column lies
 * inside an owning channel core; it computes extra values from the same locals, calls no sampler and mutates nothing, so the
 * terrain is identical with the observer on or off. The observer runs on the sampling thread: record and return, never sample.
 * Not a production dependency: nothing may build a material ledger from it.
 */
public final class ChannelBeltProbe {
    private ChannelBeltProbe() {}

    /**
     * One channel-core column, all heights in blocks above the same datum as the sampler.
     * @param unraised     the raw pre-fine ground ({@code uncarved}); with {@code fine} this gives the conservative substrate
     * @param fine         the baseline ground after ordinary fine erosion (before aeolian sand and lake containment)
     * @param formed       the ground the channel pass actually starts from (after sand and lake containment)
     * @param plain        NaN outside the core, otherwise the section with no point-bar raise, no braid bar and the original (sediment-share zero) rim blend
     * @param target       the production section at the same column before rapid roughness, boulders, holds and features
     * @param legacyRatio  least distance ratio to any PRE-MIGRATION reach body (below 1: inside a pre-migration wetted body)
     * @param migrated     whether the owning reach serves a migrated polyline
     * @param fall         the owning reach is a waterfall reach
     * @param braided      braid strength at or above the section's braid threshold (the bed carries its own bars)
     * @param rapid        rapid intensity (0 outside rapids)
     * @param standing     the lake surface the formed ground already lies under, or -infinity
     * @param mouth        the confluence yield ratio (below 1: a tributary mouth in the trunk's pool)
     */
    public record Column(int face,double gx,double gz,int from,double nearest,double bend,double water,double depth,
                         double unraised,double fine,double formed,double plain,double target,
                         double channelBar,double legacyRatio,boolean migrated,boolean fall,boolean braided,
                         double rapid,double standing,double mouth) {}

    /** Null in production. */
    public static volatile Consumer<Column> observer;
}
