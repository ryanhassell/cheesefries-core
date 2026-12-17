package org.realisticworldgen.planet;

/** Where the GROUND is wet at the waterline: delta plains and their interdistributary bays, backswamps
 *  behind levees, the fringe of a lake or an estuary, and low-gradient coastal margins.
 *
 *  This is a field of the terrain model and not of the biome model, and the order matters more here than
 *  anywhere else in the mod. R192 exists because the tempting implementation is the forbidden one: lowering
 *  or levelling ground to sea level once a swamp biome has been chosen would satisfy the letter of "a swamp
 *  must be wet" and print exactly the machine-made flat plane R168 forbids, which this project has already
 *  shipped twice from clamps. So nothing here moves a single metre of terrain. It reads the surface the
 *  terrain model already produced and answers one question about it - is this ground low, flat and supplied
 *  with water - and the biome source then places swamp and mangrove ON the answer. The two masks agree
 *  because they are the same number, carried on the sample.
 *
 *  The vertical gate is what makes a wetland sit AT the waterline rather than somewhere above it. It spans
 *  the waterline rather than stopping at it, because a wetland is not a kind of land: the pools, channels
 *  and interdistributary bays a player wades through are below sea level and the hummocks between them are
 *  above it, and a mask that stopped at the shoreline would put swamp on the tussocks and ocean in the water
 *  between them, which is the "pond at its edge" failure R191 names.
 */
public final class Wetlands {
    private Wetlands() {}
    /** Metres above the waterline that wetland ground reaches on its own, and metres below it that a wetland
     *  pool stays wetland rather than becoming open sea. The rise is the smaller of the two on purpose: a
     *  marsh is wet because the water is at its feet, so it may stand a little above the waterline and must
     *  reach well below it, which is where the pools and the interdistributary bays are. */
    public static final double RISE=1.3,POOL=3.4;
    /** How far above the waterline a marsh may reach when a channel is close enough to keep it wet, and how
     *  close "close enough" is, in channel widths.
     *
     *  The plain gate was 2.4 m either way and a render is what showed that to be wrong. On LARGE a coarse
     *  cell is 341 m, so an aggradational plain sits within two metres of the waterline for kilometres at a
     *  stretch, and the mask covered 74.9% of a 900 m frame of which 7.1% was water - a green sheet with one
     *  river through it, which is R191's "dry underfoot from one side to the other" exactly. No statistic in
     *  the suite failed on it, because it is a rare very large tract and the medians were fine.
     *
     *  So above the waterline the mask is tight, and it is only a channel that lets it reach further: a
     *  backswamp behind a levee is a marsh because the river keeps it one, and the same ground three
     *  kilometres from any water is a damp meadow. Below the waterline nothing is needed, because the water
     *  is already there.
     *
     *  The distance is in CHANNEL WIDTHS, which is the unit the sampler reports, so a trunk river keeps a
     *  wider backswamp than a creek - and it has to be a small number of them. Twenty-four was tried and is
     *  the same mistake one level down: a distributary 177 m wide on LARGE makes twenty-four widths into
     *  four kilometres, which put the whole delta plain back inside the mask and left the render unchanged
     *  at 64% wetland and 8% water. Five widths is a floodplain. */
    public static final double LEVEE_RISE=3.2,LEVEE_WIDTHS=5;
    /** How much of the supply a column needs before any of it reads as wetland. Below this the ground is
     *  merely low, which most of a coastline is. */
    public static final double SUPPLY_BAR=.32,SUPPLY_SPAN=.34;
    /** How strong the ground has to be before a swamp or a mangrove stands on it, and before its surface is
     *  made of mud rather than of whatever the coast is made of. One number for the biome and one for the
     *  material, the material bar the higher of the two, so the mud is the core of the tract and the biome
     *  reaches a little further out than the mud does - which is the way round a real marsh margin works.
     *
     *  These are the ONLY thresholds in the wetland system, and both are applied to the same continuous
     *  field carried on the sample. That is what makes R192 measurable rather than argued: the terrain mask
     *  and the biome mask are not two models that have to be reconciled, they are one number read twice. */
    public static final double BIOME_BAR=.25,MATERIAL_BAR=.34;

    /** How strongly this column is wetland ground, 0 to 1.
     *
     *  Four factors and every one of them is continuous, because this number decides a boundary a player
     *  walks across. A discrete term anywhere in it - a coast class, a sediment class, a rounded cell - would
     *  put that boundary on a cell wall, which is the defect MaterialBoundary exists to prevent and which
     *  R168 forbids by name.
     *
     *  @param height       the surface the terrain model produced, untouched
     *  @param delta        how far onto a delta plain this column is, 0 to 1
     *  @param floodplain   how open the floodplain of the nearest reach is, 0 to 1
     *  @param shelter      how sheltered from wave energy, 0 to 1: surf scours a marsh away
     *  @param moisture     the reported rainfall, which is what keeps a freshwater swamp standing
     *  @param temperature  biome temperature; a frozen wetland is tundra and not a swamp
     *  @param flatness     local coarse relief over the planet's own mean land relief: 1 is ordinary
     *                      country for this world, 0 is a plain, and the ratio asks the same question of
     *                      every preset where a number of metres does not
     *  @param ripple       metre-scale noise, so the margin of the tract is ragged rather than a contour
     */
    public static double strength(int seaLevel,double height,double delta,double floodplain,double shelter,
                                  double moisture,double temperature,double flatness,double channelWidths,
                                  double ripple) {
        return atWaterline(seaLevel,height,delta,floodplain,shelter,moisture,temperature,flatness,channelWidths,ripple);
    }

    /** A freshwater marsh reads the water that can actually reach it, not the global sea datum. The caller supplies
     *  a connection to an existing river floodplain or a lake's owned shoreline, never just a low-looking column.
     *  No ground or water is placed here; a deep lake, a raised terrace and a dry or frozen basin stay outside the mask. */
    public static double freshwaterStrength(double height,double waterLevel,double connection,double moisture,
                                            double temperature,double flatness,double channelWidths,double ripple) {
        if(!Double.isFinite(waterLevel)||!Double.isFinite(connection)||connection<=0) return 0;
        return Noise.clamp(connection,0,1)*atWaterline(waterLevel,height,0,1,0,
                moisture,temperature,flatness,channelWidths,ripple);
    }

    /** A river supplies marsh only across its nearby, low-gradient floodplain. Distance is measured in channel widths,
     *  so a stream cannot wet a whole valley merely because the coarse cell also contains a larger river. */
    public static double riverConnection(double floodplain,double gradient,double channelWidths) {
        if(!Double.isFinite(gradient)||gradient<0||!Double.isFinite(channelWidths)) return 0;
        double gentle=1-Noise.smooth(Noise.clamp((gradient-.003)/.012,0,1));
        double nearby=1-Noise.smooth(Noise.clamp((channelWidths-2)/(LEVEE_WIDTHS-2),0,1));
        return Noise.clamp(floodplain,0,1)*gentle*nearby;
    }

    private static double atWaterline(double waterLevel,double height,double delta,double floodplain,double shelter,
                                      double moisture,double temperature,double flatness,double channelWidths,double ripple) {
        // The ripple goes into the ELEVATION and not only into the supply, and that is what stops the
        // seaward edge being a depth contour. Offshore the sea floor is smooth, so a vertical gate on depth
        // alone drew the mask as a smooth arc a kilometre long - visible in the first render of this field
        // and exactly the machine-made edge R168 forbids. Three quarters of a metre of wobble on a shelf
        // falling at half a percent moves that edge by a hundred and fifty metres either way.
        double above=height-waterLevel-.75*ripple;
        double reach=reach(channelWidths);
        if(above>reach||above<-POOL) return 0;
        // Smoothstep on both sides of the waterline, so the mask fades rather than ending on a contour, and
        // so a column exactly at sea level is the strongest rather than the edge of anything.
        double level=above>=0?Noise.smooth(Noise.clamp((reach-above)/reach,0,1))
                :Noise.smooth(Noise.clamp((POOL+above)/POOL,0,1));
        // Water has to come from somewhere and stay. A delta bay is supplied by its own distributaries, a
        // backswamp by the river that built the levee in front of it, and a low coastal flat only by the sea
        // - which is why the coastal term is the weakest of the three. At equal weight it saturated: a
        // sheltered coast scores 0.85 of it almost everywhere, so every flat metre near the waterline became
        // marsh and a 900 m frame on LARGE came out 56% mask with 9% water in it. Weakened, a plain coastal
        // flat has to be lower and flatter to qualify, while a bay or a backswamp still qualifies at once.
        // The
        // three are combined with a plain maximum rather than a smooth one: Noise.smoothMax(a,b,k) returns
        // max+k/4 when a equals b, so a smooth maximum applied here and not to the bar below would raise
        // every supply value by a constant and move the whole mask.
        double supply=Noise.clamp((Math.max(Math.max(delta,floodplain),.74*shelter)
                +.18*ripple-SUPPLY_BAR)/SUPPLY_SPAN,0,1);
        // Flat country - but only just, and deliberately so. The vertical gate above has already done most
        // of this work: ground cannot stay within four and a half metres of the waterline across a tract
        // unless it is flat, so a second strict flatness test is not measuring the landscape, it is measuring
        // the COARSE GRID. That is what it did: the neighbourhood this relief is read over is 128 m across on
        // SMALL and 2 km on LARGE, so a coastal cell on LARGE has the continental slope inside it and scored
        // 0.95 of the planet's mean relief against 0.56 on SMALL, which cut LARGE to 0.31% of land against
        // 1.72%. Loosened to exclude only genuinely mountainous coast, where a cliff foot at the waterline
        // is a shore platform and not a marsh.
        double flat=Noise.clamp((1.8-flatness)/1.4,0,1);
        // A swamp needs standing water it does not lose. Cold enough and it is frozen ground; dry enough and
        // the flat is a salt pan, which is a different landform and not this one.
        double climate=Noise.clamp((temperature+.42)/.3,0,1)*Noise.clamp((moisture-.20)/.28,0,1);
        return Noise.clamp(level*supply*flat*climate,0,1);
    }
    /** How high above the waterline the mask may reach here: RISE on its own, more where a channel is close
     *  enough to keep the ground wet. */
    public static double reach(double channelWidths) {
        return RISE+(LEVEE_RISE-RISE)*Noise.smooth(Noise.clamp((LEVEE_WIDTHS-channelWidths)/(LEVEE_WIDTHS*.75),0,1));
    }

    /** The four factors separately, for calibration. Same arithmetic, so it cannot drift from the one above. */
    public static double[] factors(int seaLevel,double height,double delta,double floodplain,double shelter,
                                   double moisture,double temperature,double flatness,double channelWidths,double ripple) {
        double above=height-seaLevel-.75*ripple;
        double reach=reach(channelWidths);
        double level=above>reach||above<-POOL?0:above>=0?Noise.smooth(Noise.clamp((reach-above)/reach,0,1))
                :Noise.smooth(Noise.clamp((POOL+above)/POOL,0,1));
        double raw=Math.max(Math.max(delta,floodplain),.74*shelter);
        return new double[]{level,Noise.clamp((raw+.18*ripple-SUPPLY_BAR)/SUPPLY_SPAN,0,1),
                Noise.clamp((1.8-flatness)/1.4,0,1),
                Noise.clamp((temperature+.42)/.3,0,1)*Noise.clamp((moisture-.20)/.28,0,1),
                delta,floodplain,shelter,flatness,raw};
    }

    /** The ragged edge, in metres rather than in cells, so a tract margin looks the same at eye level on
     *  every preset. Two octaves: the long one breaks the tract into lobes and bays, the short one breaks
     *  the lobe edge into tussocks. */
    public static double ripple(PlanetConfig config,long seed,int face,double u,double v) {
        return PlanetModel.fieldNoise(config,seed^0x3B7D19L,face,u,v,config.side()/2.0/420)
                +.55*PlanetModel.fieldNoise(config,seed^0x6C24E8L,face,u,v,config.side()/2.0/130);
    }

    /** Where a wetland reaches the open shore, which of the two it is. Mangrove wants warmth and no frost at
     *  all; salt marsh takes the temperate end of the same coast. Continuous, so the changeover between them
     *  is a broad latitude band rather than a line. */
    public static double mangroveShare(double temperature) {
        return Noise.smooth(Noise.clamp((temperature-.24)/.30,0,1));
    }

    /** Keep the existing coastal fringe unchanged, but do not turn a warm upland freshwater marsh into a mangrove.
     *  The first five metres include the entire ragged coastal mask; the fade above them avoids a biome contour. */
    public static double coastalMangroveShare(double temperature,int seaLevel,double surface) {
        return mangroveShare(temperature)*(1-Noise.smooth(Noise.clamp((surface-seaLevel-5)/8,0,1)));
    }
}
