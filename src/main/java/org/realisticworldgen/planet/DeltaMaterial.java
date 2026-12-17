package org.realisticworldgen.planet;

/** R197: what a delta is MADE of, from what the river carried and what its catchment drains, graded within
 *  the lobe rather than only between lobes.
 *
 *  A delta is not one material. It is the river's load, dropped in the order a slowing current lets go of it:
 *  the coarsest fraction settles first, at the apex, where the flow still has force; the finest is carried
 *  furthest and settles at the front and in the still water of the interdistributary bays. So the grain here
 *  is a QUANTILE of what the reach is actually carrying, taken at a position that runs from the coarse tail at
 *  the apex to the fine tail at the front. A river carrying no gravel cannot lay a gravel apex, which is what
 *  makes the distribution across a planet follow the rivers rather than a table.
 *
 *  Provenance decides what the coarse end is CALLED. The same grain size off a basalt province is volcanic
 *  sand and off a limestone one is carbonate, and a delta draining basalt should not read as quartz sand.
 *
 *  Two things this must not do, both learned here the hard way. The class is DISCRETE, so a contact between
 *  two of them is a curve and the only question is its shape: choosing on a bare radius draws that curve as a
 *  circle centred on the apex, which is a repeated identical form on a lattice of river mouths and is R168 in
 *  the same guise as the square coastline contacts MaterialBoundary exists to fix. The settling position is
 *  therefore dithered by a fractal noise in METRES, so the gravel-to-sand contact is ragged at eye level and
 *  the same raggedness on every preset. And nothing here touches the GEOMETRY: lobeSurface stays raise-only
 *  with every taper reaching zero at its boundary, and a material change can no more introduce an edge than a
 *  colour change can move the ground. */
public final class DeltaMaterial {
    private DeltaMaterial() {}
    /** The four transported fractions, coarsest first, as the classes they are deposited as. */
    private static final Sediment[] GRAINS={Sediment.GRAVEL,Sediment.SAND,Sediment.SILT,Sediment.CLAY};
    /** Dither on the settling position: wavelengths in BLOCKS so the contact frays the same at every preset. */
    private static final double COARSE_WAVE=44,COARSE_AMPLITUDE=.17,FINE_WAVE=13,FINE_AMPLITUDE=.07;
    /** How much of the fine tail the still water behind a distributary adds: an interdistributary bay is the
     *  quietest water on a delta and is where the mud goes. */
    private static final double BAY_FINING=.35;
    /** How much lobe has to be present before the ground is made of the delta rather than of the shore it sits
     *  on, against a noisy threshold. Sets where the ragged rim sits on average. */
    private static final double EDGE=.42;
    /** What the delta plain is made of at this column, or the ambient class where no delta reaches it. */
    public static Sediment of(Deltas.Place place,SedimentTransport transport,Geology geology,PlanetConfig config,long seed,
                              int face,double u,double v,Sediment ambient) {
        if(place==null) return ambient;
        // RT-9: an estuary lays no plain; its tide-band flats and the salt-marsh edge are mud (silt), whatever the climate, because a
        // tidal flat is made by the tide and not by the rain. The mud ends where the supply does, so it frays with the flood set.
        if(place.estuary()) return place.bay()>=.5?Sediment.SILT:ambient;
        // The FOOTPRINT edge has to be ragged too, not only the contacts inside it.
        //
        // The first version of this switched from the delta's class to the ambient one wherever the lobe ended,
        // and the lobe ends at a radius: the rendered plain was a disc with a razor-sharp circular rim, which
        // is a repeated identical form on a lattice of river mouths and is R168 in the same guise as the square
        // coastline contacts MaterialBoundary exists to fix. The geometry never had this problem because every
        // taper in lobeSurface reaches zero at its own boundary; a discrete class cannot taper, so instead the
        // threshold it is compared against is noisy, and the rim becomes a ragged curve with outliers either
        // side of it — an outcrop of delta mud beyond the front, a tongue of shore sand reaching inside it.
        double ragged=.5+.5*(.62*noise(config,seed^0x30FE1D7L,face,u,v,37)+.38*noise(config,seed^0x7A2C905L,face,u,v,11));
        if(place.presence()<ragged*EDGE) return ambient;
        int mouth=place.mouth();
        // The load the reach is actually delivering, coarsest fraction first.
        double total=0;double[] share=new double[GRAINS.length];
        for(int g=0;g<GRAINS.length;g++) {share[g]=Math.max(0,transport.carried(g,mouth));total+=share[g];}
        if(total<=0) return ambient;
        // Where in that load this column sits: 0 is the coarse tail at the apex, 1 the fine tail at the front.
        // The bays are quieter than the distributaries at the same distance out, so they fine independently.
        double settling=Noise.smooth(Noise.clamp(place.radial(),0,1))+BAY_FINING*(1-place.lobe())
                +COARSE_AMPLITUDE*noise(config,seed^0x5EDC0A7L,face,u,v,COARSE_WAVE)
                +FINE_AMPLITUDE*noise(config,seed^0x1B7A33FL,face,u,v,FINE_WAVE);
        settling=Noise.clamp(settling,0,1);
        // The quantile of the carried load at that position. A fraction the river is not carrying is skipped
        // entirely, so the mix decides which classes a given delta can show at all.
        double cut=settling*total,run=0;int grain=GRAINS.length-1;
        for(int g=0;g<GRAINS.length;g++) {run+=share[g];if(cut<=run) {grain=g;break;}}
        var kind=GRAINS[grain];
        // Provenance names the coarse end. Only the coarse end: silt and clay off any rock are silt and clay.
        if(grain<=1) {
            var rock=geology.province(mouth);
            if(rock==Geology.Province.VOLCANIC) kind=Sediment.VOLCANIC;
            else if(rock==Geology.Province.CARBONATE) kind=Sediment.CARBONATE;
        }
        return kind;
    }
    /** Dither noise at a wavelength in BLOCKS, through the planet's own seamless construction.
     *
     *  Noise.value at an absolute block coordinate has no period, so on a WRAPPED planet it read two different
     *  values at the two edges that are the same place, and the material contacts it dithers changed along a
     *  straight line down the seam: measured 47 of 275 column pairs across the seam disagreeing, 17%. This is
     *  the trap the tectonics package found in RegionalTerrain's fold trace. PlanetModel.fieldNoise is the one
     *  construction that is continuous across a torus seam and across cube faces alike, and MaterialBoundary
     *  already reads it for the same reason, so it is reused rather than copied. A full circuit of u is the
     *  planet's side in blocks, so a wavelength of W blocks is side/(2W) lattice cells per unit of u. */
    private static double noise(PlanetConfig config,long seed,int face,double u,double v,double wavelength) {
        return PlanetModel.fieldNoise(config,Noise.mix(seed),face,u,v,config.side()/(2*wavelength));
    }
}
