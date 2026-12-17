package org.realisticworldgen.planet;

/** Environmental gates and bounded geometry for local surface accents; no new climate biomes. */
public final class SubBiomes {
    private SubBiomes() {}
    public static boolean sulfurRiver(PlanetModel.Sample s,int sea) {
        return !Freezing.freezesMovingWater(s.temperature())&&s.channelDistance()<1&&Double.isFinite(s.water())
                &&s.water()>=sea&&s.height()<s.water()&&!Double.isFinite(s.fallingWater());
    }
    /** Colder than this a closed basin holds ice and snow, not a salt pan. Shared with SedimentTransport's
     *  evaporite classification so the sediment class and the biome can never disagree about the same ground;
     *  it matches the -.45 the model already uses for a frozen spray band. */
    public static final double SALT_FROST=-.45;
    /** Drier than this, evaporation outruns what reaches a closed basin: SedimentTransport's evaporite line. */
    public static final double ARID=.3;
    /** The arid closed basin under a column: ground that ponds (the EVAPORITE class is SedimentTransport's name for
     *  it), in air dry enough to take the water back and not so cold the basin holds ice. */
    public static boolean aridBasin(PlanetModel.Sample s) {
        return s.sediment()==Sediment.EVAPORITE&&s.temperature()>SALT_FROST&&s.moisture()<ARID;
    }
    /** The salt flat's own clauses, which are also the candidate a report counts. What the game places is the
     *  four-argument form below, which gives way to a soda lake's shore. */
    public static boolean saltFlat(PlanetModel.Sample s,int sea) {
        return aridBasin(s)&&s.height()>sea+1&&!Double.isFinite(s.water())&&s.channelDistance()>1.3;
    }
    /** R229 and R205. A salt flat, where a soda lake's shore band or cone, or a sulfur field, does not claim the ground
     *  first. The shore is the
     *  lakebed the water left a few centuries ago, wetted by spray and springs and ringed with tufa, and the flat
     *  beyond it is the basin floor that has been dry for far longer; both are evaporite, and where they overlap the
     *  nearer story is the lake's. Measured on seed 847 to take none of WRAPPED's flats and about a third of SMALL's
     *  and CUBE's, whose flats crowd their soda lakes; every preset keeps most of its salt flats. */
    public static boolean saltFlat(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return saltFlat(s,model.config.seaLevel())&&!SodaLakes.of(model).claims(s,blockX,blockZ)
                &&!SulfurFlats.of(model).claims(s,blockX,blockZ)
                // R384. And to the salar, which is the same evaporite floor with the one property the salt flat does
                // not have: it is the bed of a lake, so it is level to the block and the sampler has drawn it to one
                // datum. The salar is the nearer story where both hold, and the flat keeps every other pan.
                &&Salars.of(model).cover(blockX,blockZ,s.height())==null;
    }
    /** R205. A sulfur flat: the dry floor of an arid basin inside a hydrothermal field where geothermal heat rises under it
     *  ({@link SulfurFlats}). The salt flat's own ground, so the salt flat gives way to it and the two lie side by side. */
    public static boolean sulfurFlat(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return SulfurFlats.of(model).claims(s,blockX,blockZ);
    }
    /** R229. A soda lake's dry ground, its shore band and its cone islands, that the soda lake biome takes. */
    public static boolean sodaShore(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return !Double.isFinite(s.water())||s.water()<=s.height()?SodaLakes.of(model).claims(s,blockX,blockZ):false;
    }
    /** R203. The arid closed basin that did NOT dry: the lake model still stands water in it. A salt flat is the
     *  same basin with the water gone, so the water clause is the difference and the two can never claim one
     *  column. That clause was the largest single cut on the salt flat candidates, 196 to 72 sample columns on
     *  LARGE, because the lake model fills arid closed basins with water, and that water is what this names.
     *
     *  The same two climate lines as the salt flat, read for the whole lake rather than for the column, because a
     *  lake is one body of water; {@link SodaLakes} records the two per-column versions that were measured and
     *  failed. A river channel's water is the river's, and the river biome already takes it. */
    public static boolean sodaLake(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return SodaLakes.of(model).water(s,blockX,blockZ);
    }
    /** R204. The salt flat moved to the coast: see {@link Sabkhas#sabkha}. Never a salt flat's column, never a wetland's,
     *  and never under lake or river water (the rule admits no water above the sea), so it cannot shadow any of them. The
     *  height band is asked first, from the sample alone, so most columns never look the planet's sabkha fields up. */
    public static boolean sabkha(PlanetModel model,PlanetModel.Sample s,int blockX,int blockZ) {
        return Sabkhas.band(s,model.config.seaLevel())&&Sabkhas.of(model).sabkha(s,blockX,blockZ);
    }
    /** A volcanic shore the surf could not sort: the parent basalt the surface builder lays there, broken with
     *  blackstone and tuff. {@code shore} is the class the surface builder lays, {@link Shores#sediment}. The SEDIMENT
     *  decides it, and not the rock province, since R227: every crust thinner than continental is volcanic province,
     *  which is most coasts, and the province test was repainting the sand R167's surf rule had sorted — about half
     *  of the margin — into black rock under a beach. A volcanic coast the waves did sort is a beach of its sand. */
    public static boolean volcanicShore(PlanetModel.Sample s,Sediment shore,int sea) {
        return shore==Sediment.VOLCANIC
                &&s.height()>=sea-3&&s.height()<=sea+4&&s.channelDistance()>1.3
                &&(!Double.isFinite(s.water())||s.water()<=sea);
    }
    /** Water sits inside two closed rims. The upper pool is nested in the lower terrace. */
    public static boolean springWater(int dx,int dz) {
        int radiusSquared=dx*dx+dz*dz;
        return radiusSquared<=2||radiusSquared>=9&&radiusSquared<=16;
    }
    public static int springTop(int base,int dx,int dz) {return base+(dx*dx+dz*dz<=8?1:0);}
    public static double roll(long seed,int x,int z,long salt) {
        return Noise.unit(seed^salt^((long)x*0x9e3779b97f4a7c15L)^((long)z*0x632be59bd9b4e019L));
    }
    /** R249. Where a salt flat's halite floor gives way to a patch of calcite: the basin's carbonate mud showing through where
     *  the salt is thin, in patches about twenty blocks across over a fifth of the floor. The decoration and the reports read
     *  this one answer. The patches used to be plain value noise over its contour, whose lattice drew them as rounded
     *  rectangles square to the block axes; that went unseen while the floor was as grainy as the calcite, and the first
     *  render of the smooth halite floor showed a row of them as soft-cornered boxes (R168). They are the sulfur flats'
     *  warped, turned two-octave field now, whose contours wander. */
    public static boolean saltFlatCalcite(long seed,int x,int z) {return SulfurDressing.blob(seed^0xCA1C17EL,x,z,23)>.35;}
    public static double patch(long seed,int x,int z,long salt,double width) {
        return Noise.value(seed^salt,x/width,0,z/width);
    }
}
