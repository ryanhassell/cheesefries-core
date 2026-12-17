package org.realisticworldgen.planet;

/** R388. What stands on a lomas, decided per column from the rule ({@link Lomas}) and nothing else, so the decoration
 *  that lays the blocks, the census that counts them and the renders that draw them all see one hillside.
 *
 *  A lomas is not a meadow. It is a bare desert hill with a strip of it alive, and the strip has two halves that a
 *  player can tell apart at a glance:
 *  <ul>
 *  <li>THE TILLANDSIAS, at the lower and drier edge and out beyond the green. They have NO ROOTS -- none at all -- and
 *      they are not attached to anything: they lie loose on bare sand and rock and take every drop of water they get
 *      out of the air through their own leaves. That is the whole reason the fog matters and it is the one fact about
 *      this place worth showing, so they are laid on bare ground with no soil under them, which nothing else in this
 *      mod does. And they lie in ROWS, across the wind: a tillandsia has no way to hold its ground, so each one shelters
 *      the strip behind it and the next ones settle there, and a real tillandsial is a set of crescent ranks marching
 *      down a slope. The rank field is two octaves across {@link Winds}'s own heading -- the same wind R271's yardangs
 *      lie along and R387's ventifact ribs are cut by -- so the spacing wanders and no two ranks are alike, which is
 *      what keeps ranks from being a grating (R168).</li>
 *  <li>THE HERB FLUSH in the core of the band, where enough fog has fallen for long enough that the stands have made a
 *      thin soil under themselves: grass, ferns, a scatter of flowers, and the columnar cacti that are the only thing
 *      here taller than a knee. The soil is the surface pass's, laid only where this rule says the stand is dense, so
 *      the green and the ground it grows out of share one edge.</li>
 *  </ul>
 *  Nothing here reads a block. Every plant is a pure function of the column or of the site of a jittered cell, so a
 *  chunk lays exactly the part of the band that falls inside it whatever order the chunks are built in. */
public final class LomasStands {
    /** What a stand is made of. */
    public enum Part {
        /** The rootless fog-plant, lying on bare ground. */
        TILLANDSIA,
        /** The flush: grass, ferns and flowers on the thin soil under a dense stand. */
        HERB,TALL_HERB_LOWER,TALL_HERB_UPPER,FERN,FLOWER,LATE_FLOWER,
        /** A columnar cactus's block: several stacked. */
        CACTUS,
        /** The dead bush of the band's dry outer edge, where the fog reaches in a good year and not in an ordinary one. */
        DEAD_BUSH
    }
    /** Where a plant's blocks go. */
    public interface Sink {
        /** A block of a cactus, at an absolute position; the caller carries it down to the ground the chunk has. */
        void at(int x,int y,int z,Part part);
        /** A plant at a column; the caller finds the surface, since the ground a player walks is the chunk's. */
        void ground(int x,int z,Part part);
    }

    /** Blocks between cactus sites and how far one may spill past its cell, so no cactus sits on a lattice. */
    public static final int CACTUS_CELL=13,CACTUS_SPILL=6;
    /** The shortest and tallest a columnar cactus stands, in blocks. */
    public static final int CACTUS_MIN=2,CACTUS_MAX=4;
    /** The rank field the tillandsias settle into: the wavelength across the wind of the coarse ranks and of the finer
     *  ones laid over them, in blocks, and how wide a share of the field's range a rank takes. Two octaves, because one
     *  alone is a grating whatever its wavelength is. */
    static final double RANK=8.5,RANK_FINE=3.3,RANK_SHARE=.34;
    /** How far the rank field is warped along the wind, in blocks, so a rank is a crescent that bends round the slope
     *  rather than a straight bar drawn across it. */
    static final double RANK_BEND=9.0,RANK_BEND_FINE=3.5;
    /** Share of a full stand that is tillandsia at the band's fringe and at its core: the rootless plants are the
     *  WHOLE of the stand outside the green and a scatter inside it, which is how a real lomas is banded. */
    static final double TILLANDSIA_FRINGE=.30,TILLANDSIA_CORE=.08;
    /** A rank is a run of CLUMPS, not a row: the eye-level render stood fifteen tufts shoulder to shoulder along one
     *  rank and read as a picket fence. A slow field along the rank opens gaps in it. */
    static final double CLUMP=6.5,CLUMP_BAR=-.15;
    /** Habitat at which a stand has made enough soil under itself to carry the herb flush: the line the surface pass
     *  lays its thin soil on, so the green and the ground are one edge. */
    public static final double SOIL=.42;
    /** And the patch field the soil is broken into inside the band: a lomas is a flush on STONY ground, and a band
     *  whose whole core is a grass block is a lawn. The first oblique render showed exactly that -- green from the
     *  lens to the desert above -- so the soil is the habitat AND a two-octave block-scale field, and the grit
     *  between the patches carries tillandsias and nothing else. */
    static final double SOIL_PATCH=-.22;

    private final Lomas lomas;
    private final PlanetModel model;
    private final long seed;

    public LomasStands(Lomas lomas) {this.lomas=lomas;model=lomas.model();seed=lomas.seed();}
    public static LomasStands of(PlanetModel model) {return new LomasStands(Lomas.of(model));}

    /** The top solid block of a column, as the density function leaves it. */
    public int ground(PlanetModel.Sample s) {return (int)Math.floor(s.height()+.5);}

    /** Lays everything that falls inside the 16 by 16 columns whose least corner is (minX, minZ). */
    public void chunk(int minX,int minZ,Sink sink) {
        for(int cz=Math.floorDiv(minZ-1-CACTUS_SPILL,CACTUS_CELL);cz<=Math.floorDiv(minZ+16+CACTUS_SPILL,CACTUS_CELL);cz++)
            for(int cx=Math.floorDiv(minX-1-CACTUS_SPILL,CACTUS_CELL);cx<=Math.floorDiv(minX+16+CACTUS_SPILL,CACTUS_CELL);cx++)
                cactus(cx,cz,minX,minZ,sink);
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) cover(x,z,sink);
    }

    /** Whether the thin soil of a dense stand lies at a column: the surface pass's own question, asked here so the
     *  plants and the ground they need can never disagree. */
    public boolean soil(PlanetModel.Sample s,int x,int z) {
        // Never on a dune. A lomas on moving sand is a TILLANDSIAL -- the grey rootless ranks and nothing else, which is
        // exactly what the dune lomas of southern Peru are -- because nothing with roots holds a slip face.
        return lomas.habitat(s,x,z)>=SOIL&&patch(x,z)>SOIL_PATCH&&lomas.desert().dune(s,x,z)<Hyperarid.DUNE_SAND;
    }
    /** The soil's own patches: two octaves turned off the block axes, so the grassed ground and the bare grit between
     *  it interfinger instead of one ending where the other begins. */
    public double patch(int x,int z) {
        return .70*lomas.field(0x10A5B11L,x,z,13,.61)+.34*lomas.field(0x10A5B12L,x,z,4.5,2.29);
    }

    /** Whether a tillandsia's RANK passes through a column: the two-octave field across the wind, bent along it. */
    public boolean rank(int x,int z) {
        double a=Winds.heading(model,x,z);
        double cos=Math.cos(a),sin=Math.sin(a);
        double along=x*cos+z*sin,across=-x*sin+z*cos;
        // The bend: the rank's line is pushed along the wind by a slow field, so a rank is a crescent and the ranks
        // are not parallel rules ruled across the hillside.
        // Two bends, one slow and one quick, so a rank is a crescent that wanders and the ranks are never parallel
        // rules ruled across a hillside. The first oblique render of this band showed them as rows lying along the
        // contour, because the wind there ran along it and one bend of 5.5 blocks over 34 was not enough to break the
        // line; at this amplitude neighbouring ranks cross and merge, which is what a real tillandsial does.
        double bent=across+RANK_BEND*Noise.value(seed^0x10A5A11L,along/26.0,0,across/26.0)
                +RANK_BEND_FINE*Noise.value(seed^0x10A5A12L,along/8.0,0,across/8.0);
        double field=Math.sin(Math.PI*bent/RANK)*.60+Math.sin(Math.PI*bent/RANK_FINE+1.7)*.30
                +.22*Noise.value(seed^0x10A5A13L,along/5.0,0,across/5.0);
        return field>1-2*RANK_SHARE;
    }

    /** The ground cover at one column. */
    private void cover(int x,int z,Sink sink) {
        var s=model.column(x,z);
        double habitat=lomas.habitat(s,x,z);
        if(habitat<Lomas.FRINGE) return;
        double density=Lomas.density(habitat);
        double grows=Noise.smooth(Noise.clamp((habitat-Lomas.FRINGE)/(Lomas.LOMAS-Lomas.FRINGE),0,1));
        double draw=unit(x,z,1);
        // The rootless plants, in ranks, on whatever BARE ground there is: the fringe outside the green, and the grit
        // between the soil's own patches inside it. That is the honest division of this band -- a plant with no roots
        // lives where a rooted one cannot, and the two are side by side here rather than in two separate places.
        boolean soil=soil(s,x,z);
        double tillandsia=soil?TILLANDSIA_CORE:TILLANDSIA_FRINGE;
        if(rank(x,z)&&draw<tillandsia&&lomas.field(0x10A5A21L,x,z,CLUMP,.83)>CLUMP_BAR) {sink.ground(x,z,Part.TILLANDSIA);return;}
        if(!soil) {
            // Outside the green: bare ground with a dead bush now and then, which is the year the fog fell short.
            if(draw<.02*grows) sink.ground(x,z,Part.DEAD_BUSH);
            return;
        }
        // A lomas flush is a scatter of herbs on stony ground, not a lawn. The first eye-level render was a wall of
        // tall grass with a daisy at the lens: at .34 short grass and .11 tall the core was continuous cover, which is
        // a meadow and says it rains here.
        double scale=grows*(.45+.55*density);
        double herb=.19*scale,tall=.018*scale,fern=.030*scale,flower=.026*scale,late=.011*scale;
        double at=herb;
        if(draw<at) {sink.ground(x,z,Part.HERB);return;}
        if(draw<(at+=tall)) {sink.ground(x,z,Part.TALL_HERB_LOWER);return;}
        if(draw<(at+=fern)) {sink.ground(x,z,Part.FERN);return;}
        if(draw<(at+=flower)) {sink.ground(x,z,Part.FLOWER);return;}
        if(draw<at+late) sink.ground(x,z,Part.LATE_FLOWER);
    }

    /** Where a cactus of a cell stands, or null where that cell holds none. */
    public record Site(int x,int z,int base,int height,double habitat) {}
    public Site site(int cellX,int cellZ) {
        long key=Noise.mix(seed^0x10A5C01L^(long)cellX*0x9E3779B97F4A7C15L^(long)cellZ*0xC2B2AE3D27D4EB4FL);
        int span=CACTUS_CELL+2*CACTUS_SPILL;
        int x=cellX*CACTUS_CELL-CACTUS_SPILL+(int)(Noise.unit(key^1)*span),z=cellZ*CACTUS_CELL-CACTUS_SPILL+(int)(Noise.unit(key^2)*span);
        var s=model.column(x,z);
        double habitat=lomas.habitat(s,x,z);
        // A cactus is the one thing here with roots that go anywhere, so it stands in the core of the band and not on
        // the bare fringe with the tillandsias -- and it is scarce, because a lomas is a flush of herbs and not a
        // cactus garden. It stands on the GRIT between the soil patches, never on the soil: a columnar cactus is a
        // plant of stony ground, and vanilla's cactus stays put only on the sand its foot is laid in.
        if(habitat<SOIL||soil(s,x,z)) return null;
        if(Noise.unit(key^3)>.13*Lomas.density(habitat)+.03) return null;
        int height=CACTUS_MIN+(int)(Math.pow(Noise.unit(key^4),1.3)*(CACTUS_MAX-CACTUS_MIN+1));
        return new Site(x,z,ground(s),Math.clamp(height,CACTUS_MIN,CACTUS_MAX),habitat);
    }
    private void cactus(int cellX,int cellZ,int minX,int minZ,Sink sink) {
        var site=site(cellX,cellZ);
        if(site==null||site.x()<minX||site.z()<minZ||site.x()>=minX+16||site.z()>=minZ+16) return;
        for(int i=1;i<=site.height();i++) sink.at(site.x(),site.base()+i,site.z(),Part.CACTUS);
    }

    private double unit(int x,int z,int salt) {
        return Noise.unit(Noise.mix(seed^0x10A5D01L*salt^(long)x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL));
    }
}
