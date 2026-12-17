package org.realisticworldgen.planet;

/** How one reach's valley envelope is blended into the upland surface around it.
 *
 *  R168. The envelope is graded in by discharge, so a small stream sits in a small valley — that grading is
 *  wanted and is not what was wrong. What was wrong is that the grading also scaled a SENTINEL.
 *
 *  {@link RiverNetwork#legacyEnvelope} is written so that at the outer edge of its footprint it returns exactly
 *  {@code h+12}: the fade reaches zero there and the expression collapses to the ambient surface plus twelve
 *  metres. That twelve is not a landform, it is a guarantee — it is what made the smooth minimum below a
 *  no-op at the fringe, because the smoothing width is at most twelve, so the blend parameter clamps to one
 *  and the ambient surface comes back untouched. Multiplying the envelope by the discharge weight w scaled
 *  the sentinel with it, to {@code h+12w}, and the blend then no longer reached one. The smooth minimum's
 *  own {@code -k b (1-b)} bias — the same fixed-width smooth-extremum trap that put a 0.375 m step around
 *  every coastline — fired inside the footprint and not outside it:
 *
 *      h_new - h = -(6w - k/2)^2 / k,  exactly zero only when w = k/12
 *
 *  which is a drop of 0.75 m at the lowest discharge a default planet can carry, and the full k/4 — about
 *  three metres — as soon as the river density slider populates the band below discharge eight. The same
 *  bias fired unfaded at the {@code discharge>2} guard, printing the same step ALONG the stream at the cell
 *  wall where accumulation crosses two. What a player sees either way is a corridor of lowered ground beside
 *  the stream ending in an abrupt riser that runs parallel to the channel at a constant offset and closes
 *  around the valley head: a moat cut to a ruler, which is the lattice-straightness and abrupt termination
 *  R168 names.
 *
 *  The cure is to scale the smoothing width by the SAME weight, so the sentinel and the width stay in
 *  proportion and the blend parameter is unchanged by the grading:
 *
 *      b = clamp(1/2 + (12w)/(2 k w)) = clamp(1/2 + 6/k) = 1 for every k <= 12, at every w
 *
 *  so the fringe returns the ambient surface exactly, for any discharge. And because the width goes to zero
 *  with the weight, the bias goes with it, so the guard fades out instead of stepping.
 *
 *  Each reach is blended on its own and the caller takes a plain minimum of the results. That is what keeps
 *  it free of an argmin: every term is continuous in position and equals the ambient surface outside its own
 *  footprint, so the minimum over them is continuous, and no per-reach quantity has to be carried out of the
 *  scan and applied to a surface some other reach won.
 *
 *  R407. The smooth minimum above, and its sentinel, now serve only the waterfall reaches, which keep the legacy
 *  envelope every fall formula was written against ({@link #floor}). Every other reach's valley is FITTED into the
 *  ground inside {@link RiverNetwork#valley} -- its shoulder is a smooth minimum there, with a width that is a share of
 *  the wall's own height, against an envelope that clears the ground by more than that width at its extent -- and
 *  arrives here as a surface already at or under the ambient ground and equal to it outside the footprint. Grading that
 *  by discharge is a plain interpolation towards the ambient surface ({@link #cut}), which is exactly the ambient
 *  surface at the fringe for every weight, with no bias to keep in proportion: the class of defect described above
 *  cannot arise on that path. The two agree where they meet: {@link #floor} is itself {@code lerp(h, floor(h, e, 1), w)}
 *  (the width scales with the weight, so the blend parameter does not depend on it), which is why a waterfall's
 *  neighbours can blend to the legacy form inside the valley term and still be graded here like any other reach. */
public final class ValleyFloor {
    private ValleyFloor() {}
    /** How much of a reach's valley envelope is cut here: the discharge grading, zero for a trickle and one from
     *  discharge eight upward, raised to the full envelope where the channel lies INCISED below the ground.
     *
     *  R241. Graded by discharge alone, a small stream whose water stands well below the surface (a head carried up
     *  its valley, or a tributary graded down into its river rather than down the hillside) kept its wetted core
     *  cut to the bed and only a fraction of its valley walls, which leaves a bare vertical slot: at weight one half
     *  a twenty metre incision is a ten metre wall beside a five metre stream — the slot PlanetModel.sampleFace
     *  already records at 55 m for a stream carrying 6.2 units. So from {@link #INCISED} metres of ground above the
     *  envelope the weight climbs to one over {@link #INCISED_RAMP} more. Both inputs are continuous in position
     *  and the envelope is {@code h+12} at the fringe, where this term is zero, so the fringe is untouched. */
    public static double weight(double discharge,double h,double envelope) {
        double graded=Noise.smooth(Noise.clamp((discharge-2)/6,0,1));
        return Math.max(graded,Noise.smooth(Noise.clamp((h-envelope-INCISED)/INCISED_RAMP,0,1)));
    }
    static final double INCISED=3,INCISED_RAMP=9;
    /** Widest blend between the valley floor and the upland around it, metres. */
    private static final double SMOOTHING=12;
    /** R407. The graded valley floor of a reach whose valley is already fitted into the ground: {@code valley} at or
     *  under {@code h} and equal to it outside the footprint ({@link RiverNetwork#valley}). Zero weight is no valley and
     *  full weight the whole of it; the fringe is the ambient surface exactly at every weight. */
    public static double cut(double h,double valley,double weight) {
        if(weight<=0) return h;
        return Noise.lerp(h,Math.min(h,valley),weight);
    }
    /** The graded, smoothed valley floor one reach imposes under this column: the legacy blend,
     *  kept for the waterfall reaches ({@link RiverNetwork#legacyEnvelope}).
     *
     *  @param h        the ambient surface before any valley is cut
     *  @param envelope this reach's raw valley envelope here; {@code h+12} at the edge of its footprint
     *  @param weight   the discharge grading, zero for a trickle and one from discharge eight upward
     *  @return a surface at or below {@code h}, equal to {@code h} at the footprint edge and at zero weight
     */
    public static double floor(double h,double envelope,double weight,int seaLevel) {
        // No weight is no valley. Continuous with the limit below, where the width and the bias both go to zero
        // with the weight, and it keeps the fringe EXACTLY the ambient surface rather than a quarter of a
        // millimetre under it, which a floor on k would have left behind.
        if(weight<=0) return h;
        double graded=Noise.lerp(h,envelope,weight);
        double k=Math.min(SMOOTHING,Math.max(1e-3,h-seaLevel))*weight;
        double blend=Noise.clamp(.5+.5*(graded-h)/k,0,1);
        return Noise.lerp(graded,h,blend)-k*blend*(1-blend);
    }
}
