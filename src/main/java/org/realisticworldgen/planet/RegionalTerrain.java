package org.realisticworldgen.planet;

/** Fixed metre-scale fold belts, weathered uplands and the surface texture below the continental model. */
public final class RegionalTerrain {
    /** Deepest a hollow in land may be cut below sea level by regional relief; the model floods it. */
    static final double SUB_SEA_DIP=4;
    /** Height of the transition from ocean relief to full inland relief above sea level. */
    static final double SHORE_RAMP=7;
    /** Width of the last guard under the room a massif's peaks may use, metres. */
    static final double GUARD=60;
    /** Where the ridge stack becomes crest, and how much a massif widens that footprint. Lowering the bar
     *  admits more of the stack, which is what makes a massif BROAD as well as tall. */
    static final double CREST_BAR=.34,MASSIF_BREADTH=.12;
    /** Measured means of the crest curve at the narrow and broad bar. These are MEASUREMENTS, not choices: only the
     *  `resolved` share of this displacement reaches the coarse height that drainage and river grades are built on, so
     *  a term with a nonzero mean offsets the sampled surface from those grades by (1-resolved)*mean and prints as water
     *  running uphill. Everything here therefore has its own mean removed, and MountainGrainTests fails if either drifts
     *  (as it does for the hills' NOISE_SQUARE and the ravines' profile). The ridged octave's mean went with the gully
     *  octaves that used it, which are ravines now (R404). */
    static final double CREST_MEAN=.4514,CREST_MEAN_BROAD=.4797;
    /** Wavelength of the massif field in metres: several belts across, so a range is high along its length
     *  rather than in patches. */
    static final double MASSIF_METRES=11000;
    private final long seed;
    private final PlanetConfig config;
    private final PlanetGrid grid;
    private final short[] structuralEdges;
    private final Vec3[] normals;
    private final double[] activity;
    private final PlateSystem.Boundary[] kinds;
    /** Which way each belt verges: the side its folds lean, and so which flank is the scarp. */
    private final double[] vergence;
    /** Per-cell factor on fold-ridge amplitude from {@link TectonicLandforms}: foothills, plateau tops, basin floors. */
    private final float[] foldScale;
    /** R240: the massifs of the collision and arc belts, whose peaks this adds on the body the coarse field holds. */
    private final Orogens orogens;
    /** The share of this displacement the coarse field receives ({@link #resolvedShare}). */
    private final double resolved;
    /** Only wavelengths the coarse grid resolves enter global runoff: all of this displacement on a grid of cells
     *  up to 128 m, none of it past 512 m. One definition, read by the coarse pass and by the sampler. */
    static double resolvedShare(PlanetConfig config) {return 1-Noise.smooth(Noise.clamp((config.cellWidth()-128)/384,0,1));}
    public RegionalTerrain(long seed,PlanetGrid grid,PlateSystem plates,short[] structuralEdges,float[] foldScale,Orogens orogens) {
        this.seed=seed;this.grid=grid;config=grid.config;this.structuralEdges=structuralEdges;this.foldScale=foldScale;this.orogens=orogens;resolved=resolvedShare(config);
        int count=plates.edges().size();normals=new Vec3[count];activity=new double[count];kinds=new PlateSystem.Boundary[count];
        vergence=new double[count];
        for(int i=0;i<count;i++) {
            var edge=plates.edges().get(i);var a=plates.plates().get(edge.a());var b=plates.plates().get(edge.b());
            Vec3 delta=b.center().add(a.center().scale(-1));
            if(config.topology()==PlanetConfig.Topology.WRAPPED) delta=new Vec3(delta.x()-2*Math.rint(delta.x()/2),0,delta.z()-2*Math.rint(delta.z()/2));
            normals[i]=delta.normalized();kinds[i]=edge.type();activity[i]=Math.min(1,Math.abs(edge.convergence()));
            vergence[i]=Noise.unit(seed+i*71L+457)<.5?-1:1;
        }
    }
    public double displacement(int face,double u,double v,double macro,double uplift,double age,double channel) {
        return displacement(face,u,v,macro,uplift,age,channel,1);
    }
    /** {@code texturing} is the weight on the metre-scale grain, and the coarse pass passes ZERO for it.
     *  The grain's wavelengths run from 190 m down to 6.5 m, so on a grid sampled at cell centres — 64 m
     *  apart on SMALL — it is not resolved but ALIASED, and the aliased copy lands in the height field that
     *  drainage is routed on. Measured: with the grain in the coarse field, the share of reaches following a
     *  transform trace fell from .451 to .325 against a background of .366, meaning the router had stopped
     *  seeing the structure it is supposed to follow and was chasing sub-cell noise instead. The sampler
     *  still adds the grain, with its own mean of zero, exactly as the resolved/unresolved split intends. */
    public double displacement(int face,double u,double v,double macro,double uplift,double age,double channel,double texturing) {
        return surface(face,u,v,macro,uplift,age,channel,texturing,null);
    }
    /** Components for bounded diagnostic probes; first four entries retain the hillslope sink layout,
     *  followed by broad detail, folds, texture, peaks and Orogens' eight component entries. */
    double[] diagnosticTerms(int face,double u,double v,double macro,double uplift,double age,double channel) {
        double[] sink=new double[18];
        surface(face,u,v,macro,uplift,age,channel,1,sink);
        return sink;
    }
    /** R413. Where a column sits on its hillslope, for the surface materials (R411): {@code position} runs from 0 in a
     *  thalweg or at the foot of a slope to 1 on a crest, and {@code crest}, {@code midslope} and {@code foot} are
     *  continuous weights that sum to 1 (a crest from position .62 up, fully by .87; a foot from .38 down, fully by .13;
     *  midslope between). {@code slope} is the broad surface's slope, metres per metre, before the ravines and the grain,
     *  so steep ground can be told from a gentle crest. {@code ravineDepth} is how deep the ravines are cut here, metres
     *  of half-depth summed over the octaves: zero where the country carries none (a channel, a flat, a massif core), and
     *  read before the waves, so it varies with the country and never with the waves' lattice (see ravines); and
     *  {@code ravine} the signed displacement they make here, metres, negative in a thalweg (before the waterline knee).
     *
     *  Built from the same terms the surface is: the position across every ravine octave (their cross-profile, 1 on an
     *  interfluve and 0 in a thalweg), across the mid-scale hills and the rolling swell, and along the coarse catchment
     *  (a divide against a hollow), each weighted by the metres of relief it carries at the column. All of them are
     *  continuous fields, so none steps at a cell wall. Costs about one sampler displacement; ask it only where a
     *  material is being chosen. The coarse pass has no ravines, and before drainage is bound this reads the hills alone. */
    public record Hillslope(double position,double crest,double midslope,double foot,double slope,double ravineDepth,double ravine) {}
    public Hillslope hillslope(int face,double u,double v,double macro,double uplift,double age,double channel) {
        double[] sink=new double[4];
        surface(face,u,v,macro,uplift,age,channel,1,sink);
        double p=Noise.clamp(sink[0],0,1);
        double crest=Noise.smooth(Noise.clamp((p-.62)/.25,0,1)),foot=Noise.smooth(Noise.clamp((.38-p)/.25,0,1));
        return new Hillslope(p,crest,1-crest-foot,foot,sink[1],sink[2],sink[3]);
    }
    private double surface(int face,double u,double v,double macro,double uplift,double age,double channel,double texturing,double[] sink) {
        double elevation=macro-config.seaLevel();
        double coast=Noise.smooth(Noise.clamp(Math.abs(elevation)/26,0,1));
        double roughness=1-config.erosion()*.55;
        // Rough country and smooth country, as ONE field used by every scale of relief. R174 asks for both
        // tails to be populated — steppe and floodplain at one end, badlands and alpine ground at the other —
        // and an average with no spread fails it as surely as an average that is too low fails R166. Applied
        // to the hills and the rolling swell it decides whether a district is plain or broken country; applied
        // to the grain and the creases below it decides whether that country is soil-mantled or stripped.
        double rugged=Noise.smooth(Noise.clamp(field(seed+359,config,face,u,v,4200)*1.7+.5,0,1));
        // The floor matters as much as the range, and it is where R166 and R174 meet: too low and the calmest
        // districts lose their swell and read as featureless plane, too high and every district carries the
        // same relief. Measured on LARGE: .42 grew a 1.8 km interior run inside an 8 m band, .55 a 2.0 km one
        // whose ends changed only 6.7 m against the 8 m bar, and .72 brings both inside while leaving the
        // flat tail of the ruggedness distribution populated.
        double calm=.72+.72*rugged;
        double skew=hillSkew(rugged,elevation),n520=field(seed+113,config,face,u,v,520),n230=field(seed+131,config,face,u,v,230);
        double hillsRaw=hillsRaw(n520,n230,skew),hills=hillsRaw*calm;
        if(elevation<=0) {
            if(sink!=null) {sink[0]=0;sink[1]=0;sink[2]=0;sink[3]=0;}
            return coast*(hills*.22+(grain(face,u,v,.5)+rough(face,u,v))*.55)*(1-age*.5);
        }
        // Only the waterline band stays calm; coastal plains keep their hills and dissection.
        double shore=Noise.smooth(Noise.clamp(elevation/SHORE_RAMP,0,1));
        // The structural factor and the two things derived from it are read here rather than further down,
        // because the mid-scale relief has to know whether it is standing on a plateau top before it is built.
        double structure=grid.interpolate(foldScale,face,u,v);
        // 1 on ordinary ground, and towards 0 on the interiors where TectonicLandforms cut the fold amplitude:
        // plateau tops, tableland caps and basin floors.
        double caprock=Noise.clamp(structure/TectonicLandforms.FOLD_FLOOR,0,1);

        double cap=Noise.smooth(Noise.clamp((elevation-95)/65,0,1));
        double tableTop=1-(1-Noise.smooth(Noise.clamp(caprock/.45,0,1)))*cap;
        double rollRaw=field(seed+149,config,face,u,v,1750),rolling=rollRaw*24*calm*(.34+.66*tableTop)
                *Noise.smooth(Noise.clamp((elevation-6)/18,0,1));
        // A few ranges stand far above the rest. A uniform comb of equal ridges is the thing that reads as
        // arithmetic; real orogens have massifs, so this field raises the amplitude cap AND widens the crest
        // footprint over a minority of the planet, leaving the rest as ordinary ranges.
        double massif=Noise.smooth(Noise.clamp(field(seed+307,config,face,u,v,MASSIF_METRES)*1.9+.42,0,1));
        double foldsRaw=folds(face,u,v,massif),folds=foldsRaw*structure;
        // The pedestal knee lowered the coarse field, so the gate must reach full strength within its range
        // or the fold crest would collapse to nothing. These two constants travel together.
        double mountain=Noise.smooth(Noise.clamp((elevation-18)/72,0,1));
        double wet=Noise.smooth(Noise.clamp(channel*2.2,0,1));
        double broadDetail=hills*(.7+.3*age)*(.45+.55*caprock)+rolling;
        // How deep the ground allows a hillside to be dissected: deeper on high, uplifted ground, never below the
        // waterline's reach, nothing along a routed channel, and four fifths of it on a plateau top, which R170
        // wants walkable but dissected.
        double incision=Math.min(Math.min(31,4+elevation*.22)*(.6+.5*Noise.clamp(uplift/60,0,1))*(.55+.9*config.erosion()),Math.max(0,elevation-3))
                *(1-wet)*(.80+.20*tableTop);
        double envelope=orogens.envelope(face,u,v);
        // R404: the ravines, once drainage exists (see bindDrainage; the coarse pass runs before it and carries none).
        // They replace the isotropic crease network, whose creases followed the zero contours of warped noise and so
        // neither knew which way was down nor joined the river below; see ravines.
        double ravine=0,bare=.5,across=.5,cut=0,broadSlope=0,rough=1,ravineDepth=0;
        // Where there are none (on a channel line) they are still read for the hillslope signal, which wants the broad slope
        // there too; with no octave cut, every output then equals the defaults above, so the surface is the same either way.
        if(catchment!=null&&(incision>0||wet<1||sink!=null)) {
            double lift0=shore*config.relief();
            // The slope of the broad surface the ravines cut, per unit of u and v: the coarse field and the mid-scale
            // relief this method adds to it, at the weights the surface below gives them. Orientation only, so the fold
            // term's weight is read with the budget as it stands before the texture, which is all a slope needs.
            double amplitude0=Math.min(Noise.clamp((PlanetModel.MAX_TERRAIN_Y-6-macro)/(config.relief()*roughness)-broadDetail,0,380),
                    (150+Math.max(0,uplift)*3.0)*(.64+.84*massif))*mountain;
            double hillWeight=lift0*roughness*calm*(.7+.3*age)*(.45+.55*caprock);
            double rollWeight=lift0*roughness*24*calm*(.34+.66*tableTop)*Noise.smooth(Noise.clamp((elevation-6)/18,0,1));
            double foldWeight=lift0*roughness*amplitude0*structure;
            var work=RAVINE_WORK.get();
            if(work.busy) work=new RavineWork();
            work.busy=true;
            try {
                ravines(face,u,v,hillWeight,rollWeight,foldWeight,massif,skew,n520,n230,incision,wet,rugged,envelope,texturing,work);
                var out=work.result;
                ravine=out[0];bare=out[1];across=out[2];cut=out[3];broadSlope=out[4];rough=1-out[5];ravineDepth=out[6];
            } finally {
                work.busy=false;
            }
        }
        if(sink!=null) {
            // R413: the position, weighted by the relief each term carries here. The hill octaves span about +-25 m
            // of hillsRaw between their crests and hollows; the swell about +-.6 of its field; the catchment is a
            // divide at 0 and a hollow at 1, worth a few metres of relief at the column.
            double hillMetres=25*calm*(.7+.3*age)*(.45+.55*caprock);
            double rollMetres=.6*24*calm*(.34+.66*tableTop)*Noise.smooth(Noise.clamp((elevation-6)/18,0,1));
            double water=catchment==null?.5:Noise.smooth(Noise.clamp((grid.interpolate(catchment,face,u,v)-AREA_LOW)/(AREA_HIGH-AREA_LOW),0,1));
            double position=(across*cut+Noise.smooth(Noise.clamp(.5+hillsRaw/50,0,1))*hillMetres
                    +Noise.smooth(Noise.clamp(.5+rollRaw/1.2,0,1))*rollMetres+(1-water)*6)/(cut+hillMetres+rollMetres+6);
            sink[0]=position;sink[1]=broadSlope;sink[2]=ravineDepth;sink[3]=ravine;
        }
        // Texture carries to the block: the finest octave is a 6.5 m wave, so a slope is rough where a player
        // stands on it and not merely at the scale of a screenshot. Amplified on high structural ground,
        // where rock is bare, and damped hard along a routed channel — a floodplain is genuinely smooth, and
        // the river grades are solved on the coarse grid, which cannot see this grain at all. Left at full
        // strength under a channel the sampled bed sits metres off the water plane its grade assumed, and
        // the channel stage then cuts through the difference: rapid boulders stood 5.1 m and then 4.3 m
        // proud against the sampler contract's 3.05 m allowance at .6 and .85 damping. At the channel line
        // itself the grain is therefore taken out completely, which is also what a floodplain is.
        double texture=(grain(face,u,v,bare)*(.45+1.05*rugged)+rough(face,u,v)*rough*(.8+.5*rugged))*(.85+1.6*mountain*structure)*(.62+.38*caprock)*(1-wet)*texturing;
        double detail=broadDetail+texture;
        // An exact vertical budget: whatever headroom the pedestal and the mid-scale detail leave under the
        // ceiling is what the crest may use. A range therefore builds its summit out of ridges instead of
        // piling against the clamp, which is what flattened summits into domes. Continuous in macro.
        // The second cap is the one that usually binds, and the massif factor is applied to it rather than to
        // the crest, so a massif spends more of the SAME budget instead of overrunning the ceiling.
        double amplitude=Math.min(Noise.clamp((PlanetModel.MAX_TERRAIN_Y-6-macro)/(config.relief()*roughness)-detail,0,380),
                (150+Math.max(0,uplift)*3.0)*(.64+.84*massif))*mountain;
        // A through-going river has cut its corridor into the belt. Drainage is routed on the coarse grid,
        // which receives only the `resolved` share of this displacement — about 40% at LARGE and none at the
        // largest preset — so the fold crest is built at full height across river lines the router never saw,
        // and the channel then has to slice a slot through the ridge it was handed. Standing the crest down
        // along a strong corridor is both the fix and the real landform: a water gap through a fold belt.
        // Driven from the smoothly interpolated channel field, so it cannot print an argmin flip as a cliff.
        double corridor=1-.78*Noise.smooth(Noise.clamp(channel*1.3,0,1));
        // R240. Only RIDGES stand down along a channel; a HOLLOW keeps the share of itself the coarse field saw.
        // The fold and massif terms are mean-free, so a trough or a valley floor is a negative excursion, and on a
        // preset whose grid resolves the term the coarse field drainage is graded on carries that excursion in
        // full. Scaling it towards zero with the ridges lifted the floor under the river: by 79 m in a rift fold
        // trough and up to 146 m in a massif valley on SMALL, which the channel then cut back down through as a
        // slot canyon (in collision belts 12% of river columns on SMALL were slots before R240, 32% with the
        // massifs). Where the grid does not resolve the term the coarse grade never saw the hollow either, so
        // it still stands down there, exactly as before.
        double hollow=1-(1-resolved)*Noise.smooth(Noise.clamp(channel*1.3,0,1));
        double lift=shore*config.relief();
        // BROAD against FINE, and the split exists for one reason: what may cross the waterline. The broad
        // terms run to tens of metres over hundreds, so on ground that stands only a few metres clear they
        // carry whole districts under the sea at once and the model floods the lot. A downward broad
        // excursion is therefore bounded by the height actually available beneath it, and only the
        // metre-scale grain is left free to break the waterline: a hollow it floods is a pond or a marshy
        // hollow rather than a sheet. (The dead-flat pans AT Y63 were a separate defect, in OceanFloor.relief
        // replacing rather than correcting a flooded land column, and are fixed there.)
        // R240: the peaks of a massif, on the body the coarse field already holds. Mean-free for the same reason
        // every other term here is: only the resolved share of it reaches the grades drainage is solved on.
        double foldRelief=folds*amplitude;
        foldRelief=foldRelief>0?foldRelief*corridor:foldRelief*hollow;
        double peaks=0;
        if(envelope>0) {
            // The rift and transform folds take their share of the same budget first: both were sized against
            // the whole room, and a fault-block crest under a horn carried a few summits into the ceiling.
            double room=Math.max(0,(PlanetModel.MAX_TERRAIN_Y-20-macro)/config.relief()-detail-Math.max(0,roughness*foldRelief));
            // Gullies over the whole range, lighter on the high ground, where the horns carry the relief.
            double peakWeight=Orogens.peakWeight(envelope);
            double gullies=Orogens.gullyWeight(envelope)*(1-.7*peakWeight);
            double hornAmplitude=0,peakGate=peakWeight*(.3+.7*caprock);
            if(peakGate>0) {
                // A few summits stand well over the rest: a range has a hierarchy, not one height of horn. R240, second
                // pass: the hierarchy runs from groups of tall horns down to horns of half their height, so the
                // skyline climbs to its summits and falls away between them. Down to a sixth, whole ranges lost their
                // horns and summits over their surroundings fell (MEDIUM, 469 m to 308 m).
                double rank=.6+.65*Noise.smooth(Noise.clamp(field(seed+1031,config,face,u,v,3200)*2+.5,0,1));
                // The vertical budget scales the whole horn field down where the ground it stands on is already
                // high, rather than bending the tops of the horns over. Bent, every horn above the budget landed
                // in the same thirty metres and a massif's summits read as a snow-covered table. A smooth
                // minimum of the amplitude and what the room allows once the gully crests have had theirs, so the
                // scaling cannot crease the surface.
                double allowed=Math.max(1e-3,(room-Orogens.GULLY_CREST*gullies-Orogens.SWELL_METRES*Orogens.swellWeight(envelope))/Orogens.HORN_REACH);
                double wanted=peakGate*rank*Orogens.HORN_METRES;
                hornAmplitude=1/Math.sqrt(Math.sqrt(1/Math.pow(wanted,4)+1/Math.pow(allowed,4)));
            }
            double[] terms=sink!=null&&sink.length>4?new double[10]:null;
            peaks=orogens.relief(face,u,v,envelope,hornAmplitude,gullies,corridor*(1-wet),hollow,terms);
            if(terms!=null)System.arraycopy(terms,0,sink,8,10);
            // A last guard for the rare column the budget above did not foresee: a wide knee, not a lid, and one
            // that tops out at the room rather than past it, so a summit never reaches the terrain ceiling's own
            // fourteen-metre knee and is planed there. R240, second pass: sixty metres wide, not thirty, with the
            // budget reckoned on the horn field's rare far reach, so a summit is seldom bent and never into a dome.
            if(peaks>room-GUARD) peaks=room-GUARD+GUARD*Math.tanh((peaks-room+GUARD)/GUARD);
        }
        double broad=roughness*(broadDetail+foldRelief)+ravine+peaks;
        if(sink!=null&&sink.length>4){sink[4]=broadDetail;sink[5]=foldRelief;sink[6]=texture;sink[7]=peaks;}
        double fine=roughness*texture;
        // The bound is a KNEE, not a compression from zero. A tanh applied to the whole excursion lifts every
        // hollow on the planet a little, and that showed up where it matters: foreland basins stopped sitting
        // below their collision belts and passive lowland rose 4 m against the coastal thrust belts that are
        // supposed to stand over it (TectonicCausalityTests). Below the knee the broad terms are untouched;
        // past it they bend smoothly to a bound of `head`, with the derivative matching at the join.
        double head=Math.max(.75,elevation*.8),bend=head*.55;
        double moved=broad*lift;
        if(moved<-bend) moved=-bend-(head-bend)*Math.tanh((-moved-bend)/(head-bend));
        double surface=macro+moved+lift*fine;
        // Land may dip a few metres below the waterline, and the model floods whatever does. A shallow smooth
        // floor lets a hollow be a hollow and fill with water, while still stopping the grain from opening a
        // pit. The floor is the sea itself right at the shore, reaching its full depth only on ground that
        // stands clear of it.
        // The smoothing width travels with the gate. A smooth maximum lifts its result by k/4 where the two
        // arguments meet, so a FIXED width left the land side of the waterline standing 0.375 m above the
        // ocean side, which returns above before this floor is applied at all: a 0.375 m step ringing every
        // coast on the planet, and the one CoastalFormTests refinement caught. Scaling the width by the same
        // gate as the depth sends both to zero together, so the two branches meet at exactly sea level.
        double dip=Noise.smooth(Noise.clamp(elevation/12,0,1));
        surface=Noise.smoothMax(surface,config.seaLevel()-SUB_SEA_DIP*dip,1.5*dip+1e-3);
        // Final guard only. The amplitude budget already keeps ordinary terrain well below this, so the knee
        // no longer shapes summits; it just catches a genuine outlier.
        double knee=PlanetModel.MAX_TERRAIN_Y-14,range=PlanetModel.MAX_TERRAIN_Y-knee;
        if(surface>knee)surface=knee+range*Math.tanh((surface-knee)/range);
        return surface-macro;
    }
    /** Fractal surface texture, mean-free, in metres. Real ground is rough at EVERY scale; a surface built
     *  only from octaves of a few hundred metres is smooth under a player's feet however much relief it has,
     *  and renders as polished swells with nothing on them (R168).
     *
     *  Amplitude falls by about .58 per octave against a wavelength ratio of about 2.3, which keeps each
     *  octave's slope contribution near .05-.12 and the whole stack under half a block per metre. That
     *  balance is the whole of it: doubling the fine amplitudes turns a rough hillside into a field of
     *  cliffs, and halving them returns the polish.
     *
     *  R404: the two GULLY octaves this carried (82 m and 35 m, cut along the zero contours of isotropic noise) are now
     *  the finest ravine octaves, which run down the fall line (see {@link #ravines}); what is left is roughness.
     *  {@code bare} is where the column sits across those ravines, 1 on the ground between them and 0 in their floors. The
     *  roughness that stands where the ravines do not is {@link #rough}. */
    private double grain(int face,double u,double v,double bare) {
        double coarse=field(seed+331,config,face,u,v,190)*4.0;
        // Fine detail is DAMPED IN THE HOLLOWS the ravines cut. It is the cheap half of what a slope-damped fractal
        // does: sediment collects in a valley floor and leaves it smooth, while the ground between valleys is
        // stripped and stays rough. Without it the same texture covers floors and ridges alike, which is the
        // signature of a noise sum rather than of a worn surface. It is also R413's colluvial foot, smooth where the
        // creep and the wash from the slope above come to rest. The ravine position stands where the 82 m gully octave
        // stood, at the same reach (+-3.4 m): a neutral .5 reads exactly as the 190 m octave alone.
        double stripped=.45+.85*Noise.smooth(Noise.clamp((coarse+6.8*(bare-.5)+3.2)/7.5,0,1));
        return coarse+(field(seed+349,config,face,u,v,15)*1.4
              +field(seed+353,config,face,u,v,6.5)*.68)*stripped;
    }
    /** Amplitude of a plain 82 m roughness octave, metres, laid where the fine ravines stand down: on summits, crests and
     *  hummocks, where no fall line holds long enough for them (TURN_FULL), and on flats. The ravines took the grain's 82 m
     *  gully octave with them, and R175 asks that no ground be smooth at the scale a player walks, flats and tops included.
     *  Symmetric noise rather than a gully, since nothing drains along it, and mean-free; at 2.4 m its spread (1.05 m rms)
     *  is the old gully octave's, and ROUGH_35 does the same for the 35 m one (.8 m rms). Measured on the flat windows of
     *  MountainGrainTests (under 20 m across 256 m), the share reading under .75 m across 24 m: 6.7% on SMALL and 6.6% on
     *  LARGE, against 4.3% and 9.4% before and a bar of 10%. */
    static final double ROUGH_82=2.4,ROUGH_35=1.8;
    /** The two roughness octaves, mean-free, before the share of them the ravines leave. They answer ruggedness as the
     *  dissection they stand in for did (.8 to 1.3), not as the grain does (.45 to 1.5): calm, permeable ground carries
     *  neither ravines nor much grain, and there the crease network was what had kept it from reading smooth. */
    private double rough(int face,double u,double v) {
        return field(seed+337,config,face,u,v,82)*ROUGH_82+field(seed+347,config,face,u,v,35)*ROUGH_35;
    }
    // ---------------------------------------------------------------- R404, R412, R413: ravines that follow the land
    /** Ravine octaves, coarse to fine, wavelength in metres, at a ratio near 2.3 so no two beat. They reach down to the
     *  grain's two old gully octaves (82 and 35 m) and up to the crease network's 340 m, and no further: an oriented wave
     *  can only follow a slope whose direction holds over its own length, and little below a coarse cell does over the
     *  crease network's 900 m. Measured as |cos| between each octave's own gradient and the slope it was oriented by (a
     *  fixed direction reads .21, isotropic .64), a 760 m octave read .55 on SMALL and LARGE alike, oriented by the coarse
     *  field .36-.56, by the 520 m hills .44-.49, even by the 1,750 m swell alone .30-.46. What dissects the ground at
     *  that scale is the coarse field's own erosion (FluvialErosion). */
    static final double[] RAVINE_WAVELENGTH={330,145,64,28};
    /** Each octave's half-depth as a share of the incision the ground allows, and in metres whatever the incision (the
     *  block-scale gullies every slope carries). The nominal stack spans nearly two incisions, and what the ground lets
     *  stand is about a third of that: the turn and share fades keep the two coarse octaves to a fifth to a half of the
     *  land. At .20,.14,.10,.05 and 0,.8,1.5,1.1 m the ravines stood 0.75 m rms on SMALL and 1.13 m on LARGE, against 3.2 m
     *  for the crease network they replace, and LARGE's summits lost more of their points than the ravines gave back
     *  (MountainGrainTests); raised to these, micro-valleys stand at .34 and .62 per km against MountainFormTests' bar of 4
     *  and cliff ground at 7.2% on SMALL against its 10%. */
    static final double[] RAVINE_SHARE={.34,.25,.17,.08};
    static final double[] RAVINE_FLOOR={0,1.3,2.3,1.6};
    /** R412. Octave weights in humid, well-vegetated country, where valleys are widely spaced and rills few, and in dry
     *  country on weak, tight rock, where badland rilling is dense. Blending whole fixed-wavelength octaves by continuous
     *  weights, never varying a wavelength in space: a wavelength that changes along the ground shears its own phase into
     *  fans and seams. */
    static final double[] HUMID_WEIGHT={1.4,.8,.3,.12},BADLAND_WEIGHT={.6,1.1,1.5,1.6};
    /** R404. How each octave answers the water draining through: the coarse ravines deepen downstream and the fine ones
     *  give way to them, so rills at a divide merge into fewer, larger hollows below. Scaled by 2*water-1. */
    static final double[] CATCHMENT_WEIGHT={.5,.1,-.3,-.5};
    /** The relief the ravines follow comes in six components, each with its own slope and curvature: the coarse field
     *  smoothed to about 400 m (bit 1), the 1,750 m swell (2), the folds (4), the 520 m hills (8), the 230 m hills (16)
     *  and the coarse field's detail under the smoothing (32) -- FluvialErosion's valleys, two or three cells wide on
     *  SMALL. What each octave follows, as bits: only relief it could follow, the coarse ones the smooth regional slope
     *  and the fine ones all of it. */
    private static final int[] FOLLOWS_RELIEF={1|2,1|2|8,63,63};
    /** Which coarser ravine octaves each one follows, as bits over the octaves: only those at least four times longer,
     *  whose walls hold their direction over a fine wave. A fine ravine on such a wall runs down it into the coarser one
     *  and joins it, which is the branching. */
    private static final int[] FOLLOWS_RAVINES={0,0,1,1|2};
    /** How far a ravine's orientation may turn over one of its own wavelengths, radians: in full up to TURN_FULL, none
     *  from TURN_NONE. Each lattice point's wave is measured over a lever arm of about a wavelength with the direction read
     *  at the column, so a direction that turns within a wave shears it, and at a ridge or a hollow floor of the relief it
     *  follows -- where the slope across it vanishes and the direction swings through a right angle within metres -- the
     *  wave is scrambled into streaks along the contour. There the ravine stands down, which is also where a ravine has no
     *  business: on a divide (R404) and in the colluvial floor of the hollow below it (R413). Measured as |cos| between the
     *  gradient of the cross-profile alone and the orientation, where the blended waves agree (contrast over .5): .17-.29
     *  below a turn of .5, .26-.33 from .8 to 1.8, .36-.43 from 1.8 to 2.7, and .42-.55 past 4, against .21 for a fixed
     *  direction. The fade sits where the stripes stop reading as stripes, and runs over a band wide enough that it does not
     *  itself switch faster than a metre: ending at 2.7, a fold belt's curvature turned a 64 m ravine on and off within
     *  30 cm on LARGE (HillslopeTests' refinement). */
    static final double TURN_FULL=1.0,TURN_NONE=3.2;
    /** The slope, metres a metre, under which the turn is read as falling to nothing rather than over the slope. */
    static final double TURN_FLOOR=.08;
    /** A ravine is cut in full only where the relief it follows carries most of the local slope, and not at all where it
     *  carries under a quarter of it: the rest is relief it cannot follow, and a 330 m ravine laid down a regional slope
     *  over a 230 m hill would run straight across the hill's crest. So coarse ravines stand on long valley sides and range
     *  flanks, where a slope holds for their length, and hummocky ground carries only the fine ones. */
    static final double OWN_FULL=.75,OWN_NONE=.25;
    /** How steeply a coarser ravine's wall may turn a finer one, as a share of the slope the finer one otherwise follows.
     *  Followed in full, the walls turned the finest octave square to the ground's fall line over most of a hillside and it
     *  read as ribbing along the contour; capped here a tributary joins at an acute angle, as tributaries do. */
    static final double FOLLOW_CAP=.6;
    /** The catchment, log10 of runoff-weighted square metres, over which a column goes from divide to hollow: a thousand
     *  square metres of rain at a divide on SMALL to two square kilometres. */
    static final double AREA_LOW=3.3,AREA_HIGH=6.3;
    /** Slope, metres per metre, over which a ravine comes in. A flow direction is undefined on a flat, so the ravine
     *  fades there rather than snapping to some other direction (the angle-at-zero trap). */
    static final double RAVINE_SLOPE=.02;
    /** R412: how much of the dissection permeable rock keeps. Water goes underground in karst and sand. */
    static final double SOAK=.85;
    /** How far the ravines stand down on a massif, whose own gullies (Orogens) are oriented by the horns this cannot see. */
    static final double MASSIF_RAVINES=.7;
    /** R413: the ravine cross-profile's convex cap and concave foot, as shares of the half-wave from interfluve crest to
     *  thalweg. The foot widens from FOOT to FOOT_WIDE with the water draining through: a rill is a notch, a hollow
     *  with a catchment behind it has a floor. */
    static final double CAP=.40,FOOT=.18,FOOT_WIDE=.34;
    /** R413. The cross-profile as a cosine series in the phase, the first HARMONICS terms, at the narrow and the wide foot:
     *  a ravine is Sum a_n Re(Z^n) for the blended phasor Z of its waves (Orogens.wave2), rather than the profile of Z's
     *  angle scaled by how far the waves agree. The two are the same where the waves agree (|Z| near 1); where they cancel
     *  the angle spins round a point, and the profile's higher harmonics there made a cone, steeper than the ravine's own
     *  wall however the agreement was softened -- 4 to 5 metres a metre at a softening of .12, still .9 at .6, on a 64 m
     *  ravine of 2 m (HillslopeTests' refinement). A polynomial in Z is as smooth as the waves are: there the ravine
     *  relaxes to a gentle cosine instead. And it is mean-free as it stands, every Re(Z^n) averaging to nothing over a
     *  uniform phase, so no measured mean is removed (MountainGrainTests checks the construction). */
    static final int HARMONICS=5;
    static final double[] PROFILE_NARROW=harmonics(FOOT),PROFILE_WIDE=harmonics(FOOT_WIDE);
    /** The cosine coefficients a_1..a_HARMONICS of {@link #ravineProfile} over the phase, by quadrature. */
    static double[] harmonics(double foot) {
        double[] a=new double[HARMONICS];int steps=4096;
        for(int i=0;i<steps;i++) {
            double theta=(i+.5)*Math.PI/steps,s=ravineProfile(theta/Math.PI,CAP,foot);
            for(int n=1;n<=HARMONICS;n++) a[n-1]+=2/Math.PI*s*Math.cos(n*theta)*Math.PI/steps;
        }
        return a;
    }
    /** The steepest wall a ravine octave may stand at, metres a metre, at the midslope of its profile: its half-depth is
     *  capped smoothly at WALL_SLOPE*L*(1-(cap+foot)/2)/4, the depth at which the profile's midslope stands at this. */
    static final double WALL_SLOPE=.7;
    /** How much a wave's stripes are compressed per radian its direction turns over a wavelength, on the side of its lattice
     *  points the lever arm (about .7 of a wavelength) swings in. Without it a 64 m ravine turning 1.25 radians stood at
     *  2.6 metres a metre on LARGE where its cap allowed .7. */
    static final double SHEAR=.7;
    /** Steps for the slopes and curvatures of relief read by differences, metres: the fold stack's, wide enough that its
     *  creased arêtes read as bends, whose curvature -- the second difference of a crease -- changes at the crease's break
     *  of slope over the step squared, and so gently enough at 64 m for a ravine's fade to follow (at 24 and 48 m a ravine
     *  switched on within a metre beside an arête on LARGE); and on the cube and the
     *  torus, where every derivative is a difference along a basis that belongs to the point. (The coarse field and the
     *  noise octaves are differentiated exactly: see macroDerivatives and Noise.derivatives.) */
    static final double FOLD_STEP=64,CUBE_STEP=12;
    /** The coarse field's smoothing for the coarse octaves, metres either side, in whole cells. */
    static final double SMOOTHING=200;
    /** Metres of ravine depth under which the ravine position fades to neutral, so it has a value where there is none. */
    private static final double POSITION_FLOOR=.4;
    /** The coarse field the ravines follow (the stored height less its resolved regional share, as the sampler's macro
     *  is) whole and smoothed, and the catchment and country fields derived from drainage, moisture and rock once they
     *  exist. All null in the coarse pass, which therefore carries no ravines: drainage does not exist yet, and a term
     *  that reads it cannot be resolved into the field drainage is then routed on. */
    private float[] macroField,macroSmooth,catchment,humid,badland,permeable;

    /** Binds what the ravines read, once drainage exists and before the rivers grade their water on the surface. Every
     *  input is final by then -- nothing writes the coarse height after drainage is routed -- and is rebuilt identically
     *  on load (drainage and the stored height are persisted, moisture too, and Geology is derived from them), so a
     *  restored planet binds the same fields.
     *
     *  Moisture is taken over the 3x3 neighbourhood: the stored field carries the orographic lift, which swings it by up
     *  to 1.1 between neighbouring cells (see PlanetModel.regionalMoisture), and a drainage density that flipped on every
     *  ridge would print the coarse grid. The rock is the basement province's, as every landform reads it. The country
     *  fields made from them are then blurred over COUNTRY_SMOOTHING (see below). */
    void bindDrainage(Drainage drainage,float[] height,float[] regionalHeight,float[] moisture,Geology geology) {
        int count=grid.count;double cell=config.cellWidth()*(double)config.cellWidth();
        float[] area=new float[count],wet=new float[count],dry=new float[count],soak=new float[count],macro=new float[count],smooth=new float[count];
        for(int i=0;i<count;i++) {
            area[i]=(float)Math.log10(Math.max(.05,drainage.accumulation[i])*cell);
            double m=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) m+=moisture[grid.neighbor(i,dx,dz)];
            m/=9;
            var rock=geology.basement(i);
            // Full on carbonate (.85), alluvium (.66) and sandstone (.58), none on the tight crystalline and volcanic rock.
            double permeable=Noise.smooth(Noise.clamp((rock.permeability-.32)/.26,0,1));
            soak[i]=(float)permeable;
            wet[i]=(float)Noise.smooth(Noise.clamp((m-.5)/.35,0,1));
            dry[i]=(float)(Noise.smooth(Noise.clamp((.42-m)/.3,0,1))*Noise.smooth(Noise.clamp((rock.weatherability-.45)/.35,0,1))*(1-permeable));
            macro[i]=height[i]-regionalHeight[i];
        }
        blur(macro,smooth,(int)Math.round(SMOOTHING/config.cellWidth()));
        // The country is a province's, cell by cell, and read bilinearly it changes across one cell along the cell walls, so
        // a district of dense ravines beside a sparse one met along straight lines and right angles, the staircase of the
        // basement's cells (R168; plain on LARGE's 341 m cells in HillslopeReportMain's depth map). Blurred over at least a
        // cell either side, the change is spread over three cells or more and its outline rounds.
        int country=Math.max(1,(int)Math.round(COUNTRY_SMOOTHING/config.cellWidth()));
        float[] humidBlur=new float[count],badlandBlur=new float[count],soakBlur=new float[count];
        blur(wet,humidBlur,country);blur(dry,badlandBlur,country);blur(soak,soakBlur,country);
        macroField=macro;macroSmooth=smooth;humid=humidBlur;badland=badlandBlur;permeable=soakBlur;
        catchment=area;
    }
    /** The country's smoothing, metres either side, in whole cells and never less than one. */
    static final double COUNTRY_SMOOTHING=200;
    /** A box mean of {@code field} over (2r+1)^2 cells into {@code into}, across cube edges and wrapped borders as the grid
     *  joins them. */
    private void blur(float[] field,float[] into,int r) {
        for(int i=0;i<grid.count;i++) {
            double s=0;
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) s+=field[grid.neighbor(i,dx,dz)];
            into[i]=(float)(s/((2*r+1)*(2*r+1)));
        }
    }
    /** R413: a stripe's cross-profile, 1 on the interfluve crest (t=0) and -1 in the thalweg (t=1): a convex parabolic
     *  cap over the first {@code cap} of the half-wave, a straight midslope, and a concave parabolic foot over the last
     *  {@code foot}. C1 with zero slope at both ends, so the crest is rounded and the floor smooth; the gradient is
     *  bounded by the midslope's, 2/(1-(cap+foot)/2) per half-wave. A cap wider than the foot is what breaks the
     *  symmetry of a noise sum: broad convex spurs between narrow concave hollows, not humps and their mirror images. */
    static double ravineProfile(double t,double cap,double foot) {
        double m=2/(1-(cap+foot)/2);
        if(t<cap) return 1-m/(2*cap)*t*t;
        if(t>1-foot) {double r=1-t;return -1+m/(2*foot)*r*r;}
        return 1-m*cap/2-m*(t-cap);
    }
    /** R413. The mid-scale hills' profile: a noise octave n is drawn through (n-skew*(n*n-NOISE_SQUARE)-HILL_FLATTEN*n^3)
     *  /(1-HILL_FLATTEN) rather than taken as it stands. A plain octave is a symmetric swell, its hollows its humps upside
     *  down; creep rounds a hilltop broadly and wash steepens the slope below it into a straighter midslope that eases into
     *  a concave foot. A positive skew compresses the high ground and stretches the low, so crests are broad and convex and
     *  the lower slopes steeper than the upper; the cube flattens both extremes against the middle, so the midslope is the
     *  straightest, steepest part and the foot bends out of it concave rather than dropping to a point. At HILL_SKEW the
     *  slope factor runs from 1.27 at a hollow's floor (n=-1) through 1.11 at midslope to .29 on a crest (n=+1), never
     *  reaching zero, so the transform makes no flat of its own. Mean-free at any skew: the skew carries the octave's
     *  measured mean square (NOISE_SQUARE, MountainGrainTests) and the cube's mean is zero, value noise being symmetric.
     *
     *  The broad convex crest is soil-mantled country's, where creep carries the ground. Stripped, rugged high country is
     *  weathering-limited: its crests are sharp and its hollows the broad part, so the skew reverses there (hillSkew).
     *  (Measured, the reversal sharpens LARGE's high summits only a little: a 96 m ring within 3 m of the top .289 of the
     *  way round with the skew everywhere, .283 with a first form of the reversal; see MountainGrainTests.) */
    static final double HILL_SKEW=.22,HILL_FLATTEN=.10,NOISE_SQUARE=.2047;
    /** The skew for this country: HILL_SKEW on low ground, and on ground standing 60 to 200 m clear of the sea falling to
     *  .3 of it where the regional ruggedness field says the country is soil-mantled and reversing to -HILL_SKEW where it
     *  says stripped: relief makes slopes steep and weathering-limited, ruggedness says whether the soil has gone. */
    static double hillSkew(double rugged,double elevation) {
        return HILL_SKEW*(1-2*(.35+.65*rugged)*Noise.smooth(Noise.clamp((elevation-60)/140,0,1)));
    }
    static double hillProfile(double n,double skew) {return (n-skew*(n*n-NOISE_SQUARE)-HILL_FLATTEN*n*n*n)/(1-HILL_FLATTEN);}
    static double hillProfileSlope(double n,double skew) {return (1-2*skew*n-3*HILL_FLATTEN*n*n)/(1-HILL_FLATTEN);}
    static double hillProfileBend(double n,double skew) {return (-2*skew-6*HILL_FLATTEN*n)/(1-HILL_FLATTEN);}
    /** The mid-scale hill octaves before the calm factor, through the R413 profile: the one expression {@link #displacement}
     *  builds them from. */
    /** The two hill octaves (the 520 m and 230 m fields, read once by the caller) through the hill profile, in metres. */
    private static double hillsRaw(double n520,double n230,double skew) {
        return hillProfile(n520,skew)*38+hillProfile(n230,skew)*12;
    }
    // One fixed-size numeric workspace per sampling thread. No planet, field or
    // returned sample is retained. A nested evaluation gets its own temporary.
    private static final class RavineWork {
        final double[] derivatives=new double[30],pair=new double[12],walls=new double[2*RAVINE_WAVELENGTH.length];
        final double[] wave=new double[3],result=new double[7];
        final double[] centre=new double[6],a=new double[6],b=new double[6],c=new double[6],d=new double[6],e=new double[6];
        boolean busy;
    }
    private static final ThreadLocal<RavineWork> RAVINE_WORK=ThreadLocal.withInitial(RavineWork::new);

    /** The six components of the relief the ravines follow at a point (see FOLLOWS_RELIEF), each at the weight the
     *  surface gives it, for differences: {smoothed coarse field, swell, folds, 520 m hills, 230 m hills, coarse detail}. */
    private void components(int face,double u,double v,double hillWeight,double rollWeight,double foldWeight,double massif,double skew,double[] out) {
        out[0]=out[1]=0; // The paired values accumulate. Slots 2..5 are overwritten below.
        grid.bsplinePair(macroSmooth,macroField,face,u,v,out,false);
        double smooth=out[0],whole=out[1];
        out[0]=smooth;out[1]=rollWeight*field(seed+149,config,face,u,v,1750);
        out[2]=foldWeight>0?foldWeight*folds(face,u,v,massif):0;
        out[3]=hillWeight*38*hillProfile(field(seed+113,config,face,u,v,520),skew);out[4]=hillWeight*12*hillProfile(field(seed+131,config,face,u,v,230),skew);
        out[5]=whole-smooth;
    }
    private void componentsAt(double[] out,Vec3 q,double hillWeight,double rollWeight,double foldWeight,double massif,double skew) {
        var p=CubeProjection.project(q);
        components(p.face(),p.u(),p.v(),hillWeight,rollWeight,foldWeight,massif,skew,out);
    }
    /** Adds a coarse field's slope and curvature at a column into {@code out} (five per component, see ravines)
     *  from its cubic B-spline (PlanetGrid.bsplinePair): C2, so the curvature, and with it the turn a ravine
     *  fades on, changes smoothly across cell walls. Read from Catmull-Rom it stepped at every wall, and differenced over
     *  half a cell it still changed at the jump over the step: on SMALL's eroded valleys a 64 m ravine's turn climbed
     *  from 1.0 to 2.4 inside 1.5 m, and the ravine stood out of the ground over its last metre (HillslopeTests). */
    private static void macroDerivatives(double[] b,int offset,double metres,double[] out,int at) {
        out[at]+=b[offset+1]/metres;out[at+1]+=b[offset+2]/metres;
        out[at+2]+=b[offset+3]/(metres*metres);out[at+3]+=b[offset+4]/(metres*metres);out[at+4]+=b[offset+5]/(metres*metres);
    }
    /** R404, R412, R413. Ravines that follow the land: {displacement in metres, where the column sits across the fine
     *  ravines (1 between them, 0 in their floors), the same over all octaves, their depth there weighted by how far each
     *  octave's waves agree, the broad slope, the share of the fine ravines' nominal depth they keep, and their depth there
     *  summed over the octaves as the country cuts it (the waves' agreement left out: it is 1 at every lattice point and
     *  dips between, so a signal that carries it prints the lattice, a square grid at each octave's wavelength)}.
     *
     *  Phase-blended oriented waves, the construction Orogens' gullies use (Orogens.wave2/wave3): each of the nearest
     *  lattice points carries a wave that varies ACROSS the local slope, measured from its own jittered origin, so the
     *  crests and thalwegs run down the fall line. The octaves are built coarse to fine, and each is oriented by the slope
     *  of the relief it can follow (FOLLOWS_RELIEF) -- the coarse field, whose valleys are the ones the traced rivers run
     *  in, the swell, the hills, the folds -- and of the coarser ravines (FOLLOWS_RAVINES), so a fine ravine runs down the
     *  wall of the coarse one it finds itself on and joins it, which is how drained ground branches, and every ravine runs
     *  down into the river valley it drains to rather than across it. Each is cut only where that slope's direction holds
     *  over its own length (TURN_FULL) and carries most of the local slope (OWN_FULL), so none crosses a divide or streaks
     *  along a contour.
     *
     *  Depth follows the ground (incision), the country (R412: dense on weak dry rock, wide in humid ground, almost none
     *  on permeable rock) and the water draining through (the coarse catchment, INTERPOLATED, never read off the cell):
     *  coarse ravines deepen and widen downstream while fine ones give way, and all of them fade onto flats, where a fall
     *  line is undefined, and onto the channel line, where the river's own valley takes over. */
    private void ravines(int face,double u,double v,double hillWeight,double rollWeight,double foldWeight,double massif,double skew,double n520,double n230,
                             double incision,double wet,double rugged,double envelope,double texturing,RavineWork work) {
        double metres=config.side()/2.;
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE,wrapped=config.topology()==PlanetConfig.Topology.WRAPPED;
        int period=wrapped?config.side():0;
        double fw=foldWeight;
        // Per component, its slope {g1,g2} and curvature {h11,h12,h22}, metres per metre, in a tangent basis: x and z on a
        // plane, and on a cube a basis e1, e2 that belongs to the point rather than to the face.
        double px,py,pz,e1x=1,e1y=0,e1z=0,e2x=0,e2y=0,e2z=1;
        double[] d=work.derivatives;
        if(cube||wrapped) {
            // TOPOLOGY. On a cube a derivative in u and v turns with the face frame, and a difference along each face's own
            // axes reaches different ground from either side of a rotated edge. So every derivative there is a central
            // difference along a basis of the point's own, each offset read on its own canonical face: the same ground
            // gives the same slope and curvature from either face of an edge. A torus takes plain differences, which close
            // across its seam with the fields they are taken of.
            double s=CUBE_STEP;double[] c0=work.centre,ca=work.a,cb=work.b,cc=work.c,cd=work.d,ce=work.e;
            if(cube) {
                Vec3 n=CubeProjection.direction(face,u,v);
                px=n.x()*metres;py=n.y()*metres;pz=n.z()*metres;
                double ax=.41,ay=.83,az=.37;
                e1x=ay*n.z()-az*n.y();e1y=az*n.x()-ax*n.z();e1z=ax*n.y()-ay*n.x();double e1l=Math.sqrt(e1x*e1x+e1y*e1y+e1z*e1z);
                if(e1l<1e-6) {e1x=0;e1y=n.z();e1z=-n.y();e1l=Math.sqrt(e1y*e1y+e1z*e1z);}
                e1x/=e1l;e1y/=e1l;e1z/=e1l;
                e2x=n.y()*e1z-n.z()*e1y;e2y=n.z()*e1x-n.x()*e1z;e2z=n.x()*e1y-n.y()*e1x;
                double h=s/metres;
                components(face,u,v,hillWeight,rollWeight,fw,massif,skew,c0);
                componentsAt(ca,new Vec3(n.x()+e1x*h,n.y()+e1y*h,n.z()+e1z*h),hillWeight,rollWeight,fw,massif,skew);
                componentsAt(cb,new Vec3(n.x()-e1x*h,n.y()-e1y*h,n.z()-e1z*h),hillWeight,rollWeight,fw,massif,skew);
                componentsAt(cc,new Vec3(n.x()+e2x*h,n.y()+e2y*h,n.z()+e2z*h),hillWeight,rollWeight,fw,massif,skew);
                componentsAt(cd,new Vec3(n.x()-e2x*h,n.y()-e2y*h,n.z()-e2z*h),hillWeight,rollWeight,fw,massif,skew);
                componentsAt(ce,new Vec3(n.x()+(e1x+e2x)*h,n.y()+(e1y+e2y)*h,n.z()+(e1z+e2z)*h),hillWeight,rollWeight,fw,massif,skew);
            } else {
                px=(u+1)*metres;py=0;pz=(v+1)*metres;double h=s/metres;
                components(face,u,v,hillWeight,rollWeight,fw,massif,skew,c0);
                components(face,u+h,v,hillWeight,rollWeight,fw,massif,skew,ca);components(face,u-h,v,hillWeight,rollWeight,fw,massif,skew,cb);
                components(face,u,v+h,hillWeight,rollWeight,fw,massif,skew,cc);components(face,u,v-h,hillWeight,rollWeight,fw,massif,skew,cd);
                components(face,u+h,v+h,hillWeight,rollWeight,fw,massif,skew,ce);
            }
            for(int j=0;j<6;j++) {
                d[5*j]=(ca[j]-cb[j])/(2*s);d[5*j+1]=(cc[j]-cd[j])/(2*s);
                d[5*j+2]=(ca[j]-2*c0[j]+cb[j])/(s*s);d[5*j+4]=(cc[j]-2*c0[j]+cd[j])/(s*s);d[5*j+3]=(ce[j]-ca[j]-cc[j]+c0[j])/(s*s);
            }
        } else {
            px=(u+1)*metres;py=0;pz=(v+1)*metres;
            // The smoothed field, and the detail the whole field carries over it, read once each.
            double[] pair=work.pair;
            // Both derivative stages accumulate, and a missing fold leaves zeros.
            java.util.Arrays.fill(pair,0);
            java.util.Arrays.fill(d,0);
            grid.bsplinePair(macroSmooth,macroField,face,u,v,pair,true);
            macroDerivatives(pair,0,metres,d,0);
            macroDerivatives(pair,6,metres,d,25);
            for(int j=0;j<5;j++) d[25+j]-=d[j];
            // The swell and the hills, analytic: Noise.value(seed,x/L,0,z/L) in metres, each derivative carrying 1/L per order.
            double x=px-metres,z=pz-metres;
            noiseDerivatives(seed+149,x,z,1750,rollWeight,d,5);
            hillDerivatives(seed+113,x,z,520,hillWeight*38,n520,skew,d,15);
            hillDerivatives(seed+131,x,z,230,hillWeight*12,n230,skew,d,20);
            if(fw>0) {
                // The slope only: the fold stack's curvature is left out of every turn (below), so d[12..14] stay zero and
                // the stack is read at four points, not six.
                double s=FOLD_STEP,h=s/metres;
                double fa=folds(face,u+h,v,massif),fb=folds(face,u-h,v,massif),fc=folds(face,u,v+h,massif),fd=folds(face,u,v-h,massif);
                d[10]=fw*(fa-fb)/(2*s);d[11]=fw*(fc-fd)/(2*s);
            }
        }
        // The two finest octaves both use this full gradient and the same
        // curvature sum. Keep the component order and omit fold curvature.
        double b1=0,b2=0,b11=0,b12=0,b22=0;
        for(int j=0;j<6;j++) {
            b1+=d[5*j];b2+=d[5*j+1];
            if(j!=2) {b11+=d[5*j+2];b12+=d[5*j+3];b22+=d[5*j+4];}
        }
        double broadSlope=Math.hypot(b1,b2);
        double water=Noise.smooth(Noise.clamp((grid.interpolate(catchment,face,u,v)-AREA_LOW)/(AREA_HIGH-AREA_LOW),0,1));
        double hu=grid.interpolate(humid,face,u,v),bl=grid.interpolate(badland,face,u,v),soak=grid.interpolate(permeable,face,u,v);
        // Regional ruggedness, as the crease network had it: a dissected upland beside a smooth one (R174).
        double keep=(.35+.55*(.45+1.05*rugged))*(1-SOAK*soak)*(1-MASSIF_RAVINES*Orogens.gullyWeight(envelope))*(.75+.5*water);
        double foot=FOOT+(FOOT_WIDE-FOOT)*water;
        double total=0,pos=0,weight=0,barePos=0,bareWeight=0,fineNominal=0,fineKept=0,depthSum=0;
        // What each coarser ravine adds to the slope a finer one follows: two per octave.
        double[] walls=work.walls;
        java.util.Arrays.fill(walls,0); // A skipped octave contributes no wall.
        for(int k=0;k<RAVINE_WAVELENGTH.length;k++) {
            double wavelength=RAVINE_WAVELENGTH[k];
            double density=Noise.lerp(Noise.lerp(1,HUMID_WEIGHT[k],hu),BADLAND_WEIGHT[k],bl)*(1+CATCHMENT_WEIGHT[k]*(2*water-1));
            // What the ground would carry with no country to thin it, which the roughness octaves make up where the ravines do
            // not stand (the grain's rough): R175 asks texture of karst and humid ground too, and R412 thins only the ravines.
            double reference=incision*RAVINE_SHARE[k]+RAVINE_FLOOR[k]*(1-wet)*(wavelength<100?texturing:1);
            if(k>=1) fineNominal+=reference;
            double depth=reference*density*keep;
            if(depth<=0) continue;
            // The relief this octave follows, and the rest of the slope, which it cannot.
            double g1=0,g2=0,h11=0,h12=0,h22=0;
            // The fold stack orients the octave and counts in its share, but its curvature is left out of the turn: the second
            // difference of a creased stack moves with its slope at three points, about S/1024 a metre over FOLD_STEP, and
            // swung a 64 m ravine's turn by 1.5 a metre on SMALL. The stack's own direction, a difference over 128 m, turns
            // gently enough on its own.
            double own;
            if(FOLLOWS_RELIEF[k]==63) {
                g1=b1;g2=b2;h11=b11;h12=b12;h22=b22;own=broadSlope;
            } else {
                for(int j=0;j<6;j++) if((FOLLOWS_RELIEF[k]>>j&1)!=0) {
                    g1+=d[5*j];g2+=d[5*j+1];
                    if(j!=2) {h11+=d[5*j+2];h12+=d[5*j+3];h22+=d[5*j+4];}
                }
                own=Math.hypot(g1,g2);
            }
            double r1=b1-g1,r2=b2-g2;
            if(own<1e-9) continue;
            // Whether the octave stands here is read off the relief alone, which is smooth: the share of the local slope it
            // explains, and how fast its direction turns, radians per wavelength (the curvature across the slope over the
            // slope). The coarser ravines only bend it (below). Read off them too, the fades switched in centimetres
            // wherever a coarser ravine's blended waves cancel and its wall swings: a 28 m ravine rose 1.7 m out of the
            // ground in 27 cm on SMALL (HillslopeTests).
            double share=own*own/(own*own+r1*r1+r2*r2);
            // The turn is the curvature across the slope, H.g-perp, over slope squared plus TURN_FLOOR squared: the true turn
            // on real slopes, falling to nothing on flats, where the ravine stands down anyway (RAVINE_SLOPE). Over the bare
            // slope, a vanishing slope magnified every change of curvature, and every swing of the direction the curvature is
            // read along, into a fade switched in centimetres: a 64 m ravine went from none to all of its depth in 30 cm on
            // LARGE at a slope of .026, and a SMALL one in 40 cm at .023.
            double t1=-h11*g2+h12*g1,t2=-h12*g2+h22*g1,turn=Math.hypot(t1,t2)/(own*own+TURN_FLOOR*TURN_FLOOR)*wavelength;
            double holds=Noise.smooth(Noise.clamp((TURN_NONE-turn)/(TURN_NONE-TURN_FULL),0,1))
                    *Noise.smooth(Noise.clamp((share-OWN_NONE)/(OWN_FULL-OWN_NONE),0,1));
            if(holds<=0) continue;
            // The coarser walls it follows, capped at FOLLOW_CAP of the relief's slope by a smooth ratio, so a tributary
            // joins at an angle and its direction never swings more than about thirty degrees off the relief's.
            double w1=0,w2=0;
            for(int j=0;j<k;j++) if((FOLLOWS_RAVINES[k]>>j&1)!=0) {w1+=walls[2*j];w2+=walls[2*j+1];}
            double slope;
            if(w1==0&&w2==0&&Double.isFinite(own)) {
                // With no wall the cap is exactly one. Preserve signed zero additions.
                g1+=w1;g2+=w2;slope=own;
            } else {
                double wl=Math.hypot(w1,w2),cap=1/Math.sqrt(1+wl*wl/(FOLLOW_CAP*FOLLOW_CAP*own*own));
                g1+=w1*cap;g2+=w2*cap;
                slope=Math.hypot(g1,g2);
            }
            if(slope<1e-9) continue;
            // Across the slope: the wave varies this way, so its crests and floors run downhill.
            double c1=-g2/slope,c2=g1/slope;
            double[] wave=cube?Orogens.wave3(seed+1361+k*6L,px,py,pz,c1*e1x+c2*e2x,c1*e1y+c2*e2y,c1*e1z+c2*e2z,wavelength,work.wave)
                    :Orogens.wave2(seed+1361+k*6L,px,pz,c1,c2,wavelength,period,work.wave);
            // The profile on the blended phasor Z: Sum a_n Re(Z^n), the foot widening with the water (PROFILE_NARROW).
            double zr=wave[0],zi=wave[1],pr=zr,pi=zi,shape=0,first=0;
            for(int n=0;n<HARMONICS;n++) {
                double a=Noise.lerp(PROFILE_NARROW[n],PROFILE_WIDE[n],water);
                shape+=a*pr;if(n==0) first=a;
                double r=pr*zr-pi*zi;pi=pr*zi+pi*zr;pr=r;
            }
            // Bounded by the wall a wave of this length may stand at (WALL_SLOPE), through a smooth ratio: a 28 m wave cut
            // 6 m deep in badland stood at better than 45 degrees, a cliff where a gully was meant.
            // A wave whose direction turns within its length is compressed on one side of its lattice points by about
            // SHEAR*turn (the lever arm), and its wall with it, so the cap allows for that too.
            double wall=WALL_SLOPE*wavelength*(1-(CAP+foot)/2)/4/(1+SHEAR*turn);
            double dk=depth/Math.sqrt(1+depth*depth/(wall*wall))*holds*Noise.smooth(Noise.clamp(own/RAVINE_SLOPE,0,1));
            if(k>=1) fineKept+=dk;
            depthSum+=dk;
            total+=dk*shape;
            // Where the column sits across it, 1 on the interfluve and 0 in the thalweg, weighted by how far the waves agree.
            // Weighted towards the coarse octaves, which are the landform: a 28 m rill's interfluve is not a crest.
            double across=Noise.clamp(.5+.5*shape,0,1),agree=dk*wave[2]*Math.min(1,wavelength/145);
            pos+=agree*across;weight+=agree;
            if(k>=1) {barePos+=agree*across;bareWeight+=agree;}
            // What a finer octave follows: this one's slope through its first harmonic, a1 Re(Z), whose slope is smooth
            // everywhere and turns through zero at a crest instead of reversing in a step (as Orogens' gullies do).
            double wallSlope=-first*zi*2*Math.PI/wavelength*dk;
            walls[2*k]=wallSlope*c1;walls[2*k+1]=wallSlope*c2;
        }
        double[] out=work.result;
        out[0]=total;out[1]=(barePos+.5*POSITION_FLOOR)/(bareWeight+POSITION_FLOOR);
        out[2]=(pos+.5*POSITION_FLOOR)/(weight+POSITION_FLOOR);out[3]=weight;out[4]=broadSlope;
        out[5]=fineKept/(fineNominal+POSITION_FLOOR);out[6]=depthSum;
    }
    /** The same for a hill octave drawn through {@link #hillProfile}, whose raw value at the point is {@code value}: the
     *  chain rule, slope P'(n)*grad n and curvature P'(n)*hess n + P''(n)*grad n grad n. */
    private static void hillDerivatives(long seed,double x,double z,double wavelength,double weight,double value,double skew,double[] out,int at) {
        double[] n=new double[5];
        Noise.derivatives(seed,x/wavelength,z/wavelength,1,n);
        double k=1/wavelength,g1=n[0]*k,g2=n[1]*k,p=hillProfileSlope(value,skew),q=hillProfileBend(value,skew);
        out[at]+=weight*p*g1;out[at+1]+=weight*p*g2;
        out[at+2]+=weight*(p*n[2]*k*k+q*g1*g1);out[at+3]+=weight*(p*n[3]*k*k+q*g1*g2);out[at+4]+=weight*(p*n[4]*k*k+q*g2*g2);
    }
    /** {@link Noise#derivatives} of a plane field of this wavelength at block metres x, z, in metres, into out[at..at+4]. */
    private static void noiseDerivatives(long seed,double x,double z,double wavelength,double weight,double[] out,int at) {
        double[] n=new double[5];
        Noise.derivatives(seed,x/wavelength,z/wavelength,weight,n);
        double k=1/wavelength;
        out[at]+=n[0]*k;out[at+1]+=n[1]*k;out[at+2]+=n[2]*k*k;out[at+3]+=n[3]*k*k;out[at+4]+=n[4]*k*k;
    }
    /** Differential erosion of bedding planes. A smooth height field can only ever make smooth mounds: no
     *  amount of amplitude turns a noise slope into a vertical face, it only makes a taller mound. Real rock
     *  faces are stepped because hard beds stand as risers while soft ones weather back to benches, so this
     *  snaps the surface toward bedding planes.
     *
     *  The transform is self-gating, which is why it needs no slope term in the sampler's hot path: ground
     *  that barely changes height stays inside one bed and comes out flat, while ground that climbs quickly
     *  crosses many beds and breaks into treads and risers. It is continuous in h by construction — at a bed
     *  boundary the floor term steps up exactly as the riser term resets — so it cannot print a seam, and it
     *  displaces by at most half a bed, so it cannot breach the terrain clamp.
     *
     *  WHERE it applies is now a property of the country rather than of all rock ({@link StrataField}): the
     *  terrane factor is zero over most of the planet, so an unlayered slope keeps its own texture and a
     *  bedded one is cut into benches at full strength. Bed thickness and dip still vary smoothly across the
     *  planet so a range does not read as one wedding cake. */
    public double bedding(int face,double u,double v,double h,double sea,double terrane,Lithology lithology) {
        double strength=beddingStrength(h,sea,terrane);
        if(strength<=0) return h;
        // The bed geometry belongs to Lithology and is READ from it, never copied. The bench this transform
        // cuts and the band the materials paint have to be the same surface; two copies of one expression
        // drift, and a drifted copy puts two sets of bedding planes in one cliff.
        double bed=lithology.bedThickness(face,u,v);
        double dip=lithology.bedDatum(face,u,v);
        double p=(h+dip)/bed,floor=Math.floor(p);
        // A narrow transition band is what makes the riser steep: the surface gradient through it is
        // multiplied by roughly 1/.34, turning an ordinary hillside into a genuine face.
        double riser=Noise.smooth(Noise.clamp((p-floor-.5)/.34+.5,0,1));
        return Noise.lerp(h,bed*(floor+riser)-dip,strength*.95);
    }
    /** How strongly this column is stepped, 0 for smooth rock and 1 for full bench-and-riser country: the
     *  exact factor {@link #bedding} applies, exposed so a biome can be placed BECAUSE the ground has that
     *  form rather than painted over whatever the height field happened to do (R169). It is a product of two
     *  continuous fields — the lithology terrane and a height gate — so it never steps at a cell boundary.
     *  The height gate is the transform's own: bedding needs a few tens of metres of relief to cut benches
     *  into, so it fades in over the first 38 m above the waterline. */
    public double beddingStrength(double h,double sea,double terrane) {
        return terrane*Noise.smooth(Noise.clamp((h-sea-8)/30,0,1));
    }
    /** The ridge stack a fold belt is built from, shared by every belt and exposed so the mean removed from
     *  it above can be MEASURED against the real function rather than guessed (MountainGrainTests).
     *
     *  Four octaves at deliberately non-harmonic ratios (1, 1.61, 2.9, 5.7): a single octave of value noise
     *  puts its crests one lattice cell apart, which is a comb, and harmonic octaves stack their crests in
     *  the same places, which is a comb with decoration. A smooth MAX rather than a sum, because summing
     *  crests that never coincide is what produced rounded humps; a maximum keeps one connected arete and
     *  lets the finer scales break through as branching spurs. The crag term then varies the crest ALONG its
     *  length, so a range breaks into horns and cols instead of standing as one flat-topped wall. */
    static double crest(long s,double x,double z,double bar,double vergence) {
        double n=Noise.plane(s,x,z);
        // Asymmetric flanks: a fold verges, so one side is a scarp and the other a dip slope. Both exponents
        // are at least 1 — an exponent below 1 has an unbounded gradient at the crest line and would print
        // the arete as a needle (the pow(x,<1) trap).
        double main=1-Math.pow(Math.abs(n),n*vergence>=0?1.1:2.0);
        double mid=1-Math.abs(Noise.plane(s+11,x*1.61,z*1.61));
        double spur=1-Math.abs(Noise.plane(s+23,x*2.9,z*2.9));
        double crag=1-Math.abs(Noise.plane(s+37,x*5.7,z*5.7));
        double ridge=Noise.smoothMax(Noise.smoothMax(main,mid*.95,.15),spur*.88,.12);
        // The crag weight is what cuts COLS along a crest, and it is set by a measurement rather than by
        // taste: at .45 only 19 of 32 long ranges on LARGE had a pass crossing them, against a requirement
        // of three in five, because the massifs stand as unbroken walls. At .55 the same ridges keep their
        // height and lose it in places.
        return Math.pow(Noise.clamp((ridge-bar)/(1-bar),0,1),1.4)*(.38+.62*crag*crag);
    }
    /** The fold field at a column before the structural factor: the four corner cells' belts, blended. Blend whole
     *  fixed-strike landforms, not their phase angles: changing plate ownership cannot open a seam. Interpolated, never
     *  read off the cell: a per-cell factor would step the whole fold field at every boundary. A method of its own so the
     *  ravines can read its slope (R404) from the same expression the surface is built from. */
    private double folds(int face,double u,double v,double massif) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);double tx=gx-x,tz=gz-z;
        int a=structuralEdges[grid.index(face,x,z)],b=structuralEdges[grid.index(face,x+1,z)];
        int c=structuralEdges[grid.index(face,x,z+1)],d=structuralEdges[grid.index(face,x+1,z+1)];
        double fa=fold(a,face,u,v,massif),fb=a==b?fa:fold(b,face,u,v,massif);
        double fc=c==a?fa:c==b?fb:fold(c,face,u,v,massif),fd=d==a?fa:d==b?fb:d==c?fc:fold(d,face,u,v,massif);
        return Noise.lerp(Noise.lerp(fa,fb,tx),Noise.lerp(fc,fd,tx),tz);
    }
    private double fold(int edge,int face,double u,double v,double massif) {
        // R240: a convergent belt's relief is its massif (Orogens); nothing below is read for it. Likewise a
        // passive margin, whose profile was always multiplied by zero.
        if(kinds[edge]==PlateSystem.Boundary.CONVERGENT||kinds[edge]==PlateSystem.Boundary.PASSIVE) return 0;
        Vec3 normal=normals[edge];double across,along,minorAcross;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            Vec3 direction=CubeProjection.direction(face,u,v);
            across=direction.dot(normal)*config.side()/2;
            Vec3 tangent=normal.cross(Math.abs(normal.y())<.8?new Vec3(0,1,0):new Vec3(1,0,0)).normalized();
            along=direction.dot(tangent)*config.side()/2;minorAcross=across;
        }
        else if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            // Integer torus modes give exact periodicity even when the structural strike is oblique.
            double modes=config.side()/720.0;
            across=(Math.rint(normal.x()*modes)*u+Math.rint(normal.z()*modes)*v)*360;
            // The subsidiary ridge has its own wavelength and so needs its own integer modes. Read off `across`,
            // a 430 m wave does not close around a planet built from 720 m modes, and every convergent belt
            // that reached a seam ended in a 26 m step there (WrappedTopologyTests.columnsEitherSide...).
            double minor=config.side()/430.0;
            minorAcross=(Math.rint(normal.x()*minor)*u+Math.rint(normal.z()*minor)*v)*215;
            along=0;
        } else {
            across=(u*normal.x()+v*normal.z())*config.side()/2;
            along=(-u*normal.z()+v*normal.x())*config.side()/2;minorAcross=across;
        }
        double warp=field(seed+edge*71L,config,face,u,v,1200)*.65;
        // A strike-slip trace is a LINE. Its own ridge stack is stretched eight times harder along the strike
        // than a fold belt's, so the troughs it makes run for kilometres instead of breaking up every few
        // hundred metres, which is what a river follows: with the fold belt's own proportions the share of
        // reaches running along the trace fell to the background rate (TectonicCausalityTests).
        // Outside the torus a transform uses only the strike profile. Do not
        // also sample the divergent belt's second warp and four crest octaves.
        if(kinds[edge]==PlateSystem.Boundary.TRANSFORM&&config.topology()!=PlanetConfig.Topology.WRAPPED) {
            double strikeAcross=across/520,strikeAlong=along/6400;
            return -(crest(seed+edge*71L+601,strikeAcross+warp,strikeAlong,CREST_BAR,vergence[edge])-CREST_MEAN)/(1-CREST_MEAN)*.20;
        }
        double profile;
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            // A torus has to close, so the strike-projected wave stays — but it is no longer the shape. It is
            // modulated by a periodic ridged field, which breaks the train into separate massifs and cols and
            // stops it reading as a wave. The modulator's MAXIMUM is 1, so the vertical budget above still
            // holds exactly, and its mean of .83 only pulls an already-positive profile mean towards zero,
            // which is the safe direction for the river grades.
            double folded=.5+.5*Math.cos((across/720+warp+Noise.unit(seed+edge)*9)*Math.PI*2);
            double subsidiary=.5+.5*Math.cos((minorAcross/430+warp*.6)*Math.PI*2);
            double broken=1-Math.abs(field(seed+edge*71L+401,config,face,u,v,900));
            profile=(Math.pow(folded,1.4)*.78+subsidiary*.22-.25)*(.55+.45*broken);
        } else {
            // Irregular, anisotropic ridge networks break into massifs and subsidiary spurs.
            // All wavelengths are physical metres, independent of planet width. Two INDEPENDENT domain warps,
            // one per axis: a single warp shared by both shifts the whole lattice sideways and leaves its
            // regular spacing intact, which is precisely the comb the ridges used to read as.
            double warpB=field(seed+edge*71L+503,config,face,u,v,690)*.55;
            double bar=CREST_BAR-MASSIF_BREADTH*massif;
            double mean=Noise.lerp(CREST_MEAN,CREST_MEAN_BROAD,massif);
            // Calibrated against the measured crest distribution: the stack sits high, so a crest curve that
            // looks centred is in fact almost always near its top, and removing its own mean is what buys the
            // dynamic range that makes a range read as a range. The scale is pinned so the maximum lands on 1,
            // keeping the vertical budget above exact.
            profile=(crest(seed+edge*71L+401,across/640+warp,along/1700+warpB,bar,vergence[edge])-mean)/(1-mean);
        }
        return switch(kinds[edge]) {
            // R240: a convergent belt's relief is its massif (Orogens), no longer a ridge stack laid over it.
            case CONVERGENT -> 0;
            // A rift shoulder is a ridged escarpment above a floor, not a periodic trough: the cosine this
            // replaced printed a corduroy of parallel valleys 720 m apart across every divergent belt, which
            // is the textbook "ridgeline that reads as a smooth periodic wave" (R168). The mean is held at
            // the old term's, because the coarse grid sees only part of this and a drifting mean is what
            // makes water run uphill.
            case DIVERGENT -> (profile*.38-.16)*activity[edge];
            // A strike-slip trace is a LINE OF VALLEYS along the fault, so the ridge stack is inverted rather
            // than used as it stands: its features are elongated along the strike (the across-strike axis runs
            // at 640 m against 1,700 m along it), and negating them turns that grain into linear troughs that
            // drainage follows. Upright, it printed ridges there instead and rivers stopped following the
            // trace at all (TectonicCausalityTests).
            // On a TORUS the ridged trace cannot be used: crest() is built on Noise.value, which has no period,
            // and the strike coordinate it reads is scaled by 520 m while the wrapped projection only closes on
            // multiples of the 720 m mode. The two disagree by a fraction of a lattice cell at the seam, which
            // printed as a 17.5 m step in regional relief there against an interior worst of 1.9 m. A torus
            // gets the periodic profile instead, negated for the same reason the ridged one is: a strike-slip
            // trace is a line of valleys, not a line of ridges.
            case TRANSFORM -> -profile*.20; // Only the torus reaches this case.
            case PASSIVE -> 0;
        };
    }
    /** Wavelength is in blocks/metres and does not inflate with the selected planet size. */
    static double field(long seed,PlanetConfig config,int face,double u,double v,double wavelength) {
        double frequency=config.side()/(2*wavelength);
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            Vec3 p=CubeProjection.direction(face,u,v);return Noise.value(seed,p.x()*frequency,p.y()*frequency,p.z()*frequency);
        }
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            // Flat-torus noise. The sum of two 3D noises it replaced saw each axis through a cosine in one of its
            // terms, so every wrapped field was half-correlated with its own reflection (WrappedTopologyTests).
            return PeriodicNoise.torus(seed,u,v,frequency);
        }
        return Noise.plane(seed,u*frequency,v*frequency);
    }
}
