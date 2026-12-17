package org.realisticworldgen.planet;

/** R392. What stands on a fynbos hillside, decided per column and per plant from the rule ({@link Fynbos}) and nothing
 *  else, so the decoration that lays the blocks, the census that counts them, the fire that burns them and the renders
 *  that draw them all see the same ground.
 *
 *  THE THREE STAGES ARE THE POINT, and they are told apart by three things at once, because one would not be enough at
 *  a glance:
 *  <ul>
 *  <li>HEIGHT. A young stand is one block high everywhere. A mature one carries proteas two blocks over the ground
 *      layer. An overgrown one carries them three, on a bare leggy stem.</li>
 *  <li>DENSITY. Young is under half cover and the pale sand between the plants is most of what a player sees; mature is
 *      closed; overgrown is closed and thick, with standing dead wood and a litter floor in it.</li>
 *  <li>COLOUR. Young is pale sand with bright green restio and flowering erica on it; mature is mid green with the
 *      pink-red of a protea head standing out of it; overgrown is dark grey-green with brown litter and grey dead
 *      wood.</li>
 *  </ul>
 *  A player standing on a boundary between two patches sees the line, and that is what a fynbos landscape looks like.
 *
 *  AND IT IS ALL IN THE BLOCKS. Nothing here writes a counter and nothing reads one: the stage of a patch is laid into
 *  the plants as their {@code age}, so the ground itself is the record, and a fire that burns a patch at noon leaves a
 *  young stand behind it that the world will grow back through the same three states on its own. What holds after a
 *  fire is what any player would find: rootstocks where the woody plants were, ash on the ground, and seedlings coming
 *  out of the ash.
 *
 *  ROOTSTOCK AND SEED, which is the other half of R392. A fynbos regenerates two ways and they look different. Some
 *  species SPROUT: the top burns off and the swollen woody base underground pushes new shoots in a fortnight, so a
 *  young stand has stumps in it with green on them. Others are killed outright and come back only from SEED the fire
 *  opened — serotinous cones that hold their seed for years and let it go in the heat, and hard-coated seed in the soil
 *  that germinates on smoke — so a young stand also has seedlings in it that are nowhere in an old one. Both are here:
 *  the young stage lays rootstocks and seedlings, and nothing else does.
 *
 *  Nothing here reads a block. Every plant is a pure function of the column and the jittered site it stands on, so a
 *  chunk lays exactly the part of the stand that falls inside it whatever order the chunks are built in. */
public final class FynbosStands {
    /** What a stand is made of. The three plants carry an AGE, which is the stage written into the world. */
    public enum Part {
        /** The reed-like ground layer: a tuft at age 0, a full tussock at 1, a tall grey plumed clump at 2. */
        RESTIO,
        /** The fine-leaved heath: a small bright seedling at age 0, in flower at 1, dark and leggy at 2. */
        ERICA,
        /** The three storeys of a protea. A mature stand carries BASE and HEAD; an overgrown one puts a STEM between
         *  them, which is what makes it visibly a head taller. */
        PROTEA_BASE,PROTEA_STEM,PROTEA_HEAD,
        /** The swollen woody base a sprouting shrub comes back from, left standing after a fire. */
        ROOTSTOCK,
        /** The standing dead wood and the litter floor of an old stand. */
        DEAD_BUSH,LEAF_LITTER,
        /** The bunchgrass that comes in between the shrubs. */
        GRASS;
        public boolean aged() {return this==RESTIO||this==ERICA;}
    }
    /** A plant at a column, with the age the stage writes into it. */
    public interface Sink {
        /** A block of a protea, at an absolute position: the caller carries it down to the ground the chunk actually has. */
        void at(int x,int y,int z,Part part);
        /** A plant on the ground at a column: the caller finds the surface, since the ground a player walks is the
         *  chunk's and not the model's. {@code age} is 0 to 2 for the aged parts and 0 for the rest; {@code kind} is which
         *  heath an erica or a rootstock is ({@link #kind}), and 0 for the rest. */
        void ground(int x,int z,Part part,int age,int kind);
    }

    /** Blocks between protea sites, per stage, and how far a site may spill past its cell. A mature stand carries them
     *  thicker than an overgrown one carries them: the overgrown plants are bigger and there are fewer of them, which is
     *  what senescence looks like. Young carries none at all — a protea is eight years from seed to flowering. */
    public static final int PROTEA_CELL_MATURE=5,PROTEA_CELL_OVERGROWN=6,PROTEA_SPILL=2;
    /** The shares of the ground layer at full density, per stage. Young is open, mature is closed, overgrown is closed
     *  and poorer in kinds: the restio and the dead wood take what the erica has lost. */
    public static final double YOUNG_RESTIO=.24,YOUNG_ERICA=.21,YOUNG_ROOTSTOCK=.06,YOUNG_GRASS=.04;
    public static final double MATURE_RESTIO=.33,MATURE_ERICA=.27,MATURE_GRASS=.07;
    public static final double OLD_RESTIO=.38,OLD_ERICA=.15,OLD_DEAD=.075,OLD_LITTER=.22;

    /** Blocks across a clump of one heath, and the cumulative shares of the four kinds: the pink bush is the common one
     *  and the yellow mound the scarce one. */
    public static final double KIND_CLUMP=5.5;
    private static final double[] KIND_SHARE={.40,.65,.85,1};

    private final Fynbos rule;
    private final PlanetModel model;
    private final long seed;

    public FynbosStands(Fynbos rule) {this.rule=rule;model=rule.model();seed=rule.seed();}
    public static FynbosStands of(PlanetModel model) {return new FynbosStands(Fynbos.of(model));}

    /** The top solid block of a column, as the density function leaves it (solid under height + .5). */
    public int ground(PlanetModel.Sample s) {return (int)Math.floor(s.height()+.5);}

    /** Lays everything that falls inside the 16 by 16 columns whose least corner is (minX, minZ). */
    public void chunk(int minX,int minZ,Sink sink) {
        int cell=PROTEA_CELL_MATURE;// the smaller of the two, so the scan reaches every site either stage could hold
        for(int cz=Math.floorDiv(minZ-1-PROTEA_SPILL,cell);cz<=Math.floorDiv(minZ+16+PROTEA_SPILL,cell);cz++)
            for(int cx=Math.floorDiv(minX-1-PROTEA_SPILL,cell);cx<=Math.floorDiv(minX+16+PROTEA_SPILL,cell);cx++)
                protea(cx,cz,minX,minZ,sink);
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) cover(x,z,sink);
    }

    /** Where a protea of a cell stands and how many blocks tall it is -- 1 a seedling that has not headed, 2 a flowering
     *  plant, 3 an old leggy one -- or null where that cell holds none. */
    public record Site(int x,int z,int base,int height) {}
    /** Shares of a mature stand's proteas that are still headless seedlings, and of an overgrown stand's that have not
     *  yet gone leggy. The first overgrown eye-level render showed every protea in the stand at exactly three blocks,
     *  a field of lollipops at one height, which is a repeated motif (R168) and not what a stand of plants of many
     *  ages looks like; the ages overlap in a real one, so they overlap here. */
    public static final double MATURE_SEEDLINGS=.15,OVERGROWN_UNLIFTED=.28;

    /** The site of one cell: jittered across the cell and its spill, refused off the fynbos, refused on ground a plant
     *  cannot root in, refused in a young stand outright, and drawn against the density there. */
    public Site site(int cellX,int cellZ) {
        int cell=PROTEA_CELL_MATURE;
        long key=Noise.mix(seed^0xF17B101L^(long)cellX*0x9E3779B97F4A7C15L^(long)cellZ*0xC2B2AE3D27D4EB4FL);
        int span=cell+2*PROTEA_SPILL;
        int x=cellX*cell-PROTEA_SPILL+(int)(Noise.unit(key^1)*span),z=cellZ*cell-PROTEA_SPILL+(int)(Noise.unit(key^2)*span);
        var s=model.column(x,z);
        double habitat=rule.habitat(s,x,z);
        if(habitat<Fynbos.FYNBOS) return null;
        if(!rootable(s,x,z)) return null;
        var stage=rule.stage(x,z);
        if(stage==Fynbos.Stage.YOUNG) return null;
        double density=Fynbos.density(habitat);
        // An overgrown stand carries its proteas on the wider cell, which is done by dropping the extra sites rather
        // than by scanning a second lattice: the same sites, thinned, so a patch that burns does not move its plants.
        double keep=stage==Fynbos.Stage.MATURE?.62+.30*density
                :(.62+.30*density)*((double)PROTEA_CELL_MATURE*PROTEA_CELL_MATURE)/(PROTEA_CELL_OVERGROWN*PROTEA_CELL_OVERGROWN);
        if(Noise.unit(key^3)>keep) return null;
        double age=Noise.unit(key^5);
        int height=stage==Fynbos.Stage.MATURE?(age<MATURE_SEEDLINGS?1:2):(age<OVERGROWN_UNLIFTED?2:3);
        return new Site(x,z,ground(s),height);
    }
    private void protea(int cellX,int cellZ,int minX,int minZ,Sink sink) {
        var site=site(cellX,cellZ);
        if(site==null||site.x()<minX||site.z()<minZ||site.x()>=minX+16||site.z()>=minZ+16) return;
        int x=site.x(),z=site.z(),base=site.base();
        sink.at(x,base+1,z,Part.PROTEA_BASE);
        if(site.height()==3) sink.at(x,base+2,z,Part.PROTEA_STEM);
        if(site.height()>=2) sink.at(x,base+site.height(),z,Part.PROTEA_HEAD);
    }

    /** The ground layer at one column: the restios, the ericas and what goes with them, at the age the patch is. */
    private void cover(int x,int z,Sink sink) {
        var s=model.column(x,z);
        double habitat=rule.habitat(s,x,z);
        if(habitat<Fynbos.FYNBOS) return;
        if(!rootable(s,x,z)) return;
        double density=Fynbos.density(habitat);
        // Thickness varies inside a patch as well as between patches, at the scale of a hollow, so a stand is not an
        // even carpet with one number behind it.
        double patchy=.72+.42*rule.field(0xF17B111L,x,z,19,.83);
        double scale=(.55+.45*density)*patchy;
        double draw=unit(x,z,1);
        var stage=rule.stage(x,z);
        switch(stage) {
            case YOUNG -> {
                double at=YOUNG_RESTIO*scale;
                if(draw<at) {sink.ground(x,z,Part.RESTIO,0,0);return;}
                if(draw<(at+=YOUNG_ERICA*scale)) {sink.ground(x,z,Part.ERICA,0,kind(x,z));return;}
                // The stumps that survived the fire, still where the old shrubs were, and so on a coarser grain than the
                // seedlings: they are the SAME plants, not new ones, so they sit where an old stand's shrubs sat.
                if(draw<(at+=YOUNG_ROOTSTOCK*patchy)) {sink.ground(x,z,Part.ROOTSTOCK,0,kind(x,z));return;}
                if(draw<at+YOUNG_GRASS*scale) sink.ground(x,z,Part.GRASS,0,0);
            }
            case MATURE -> {
                double at=MATURE_RESTIO*scale;
                if(draw<at) {sink.ground(x,z,Part.RESTIO,1,0);return;}
                if(draw<(at+=MATURE_ERICA*scale)) {sink.ground(x,z,Part.ERICA,1,kind(x,z));return;}
                if(draw<at+MATURE_GRASS*scale) sink.ground(x,z,Part.GRASS,0,0);
            }
            case OVERGROWN -> {
                double at=OLD_RESTIO*scale;
                if(draw<at) {sink.ground(x,z,Part.RESTIO,2,0);return;}
                if(draw<(at+=OLD_ERICA*scale)) {sink.ground(x,z,Part.ERICA,2,kind(x,z));return;}
                if(draw<(at+=OLD_DEAD*scale)) {sink.ground(x,z,Part.DEAD_BUSH,0,0);return;}
                // The litter is the floor UNDER the stand, so it is drawn last and covers the bare ground between the
                // plants rather than replacing one.
                if(draw<at+OLD_LITTER*scale) sink.ground(x,z,Part.LEAF_LITTER,0,0);
            }
        }
    }

    /** Which of the four heaths stands at a column. Heaths grow in CLUMPS, because a seed falls near its parent and a
     *  burl sprouts where the plant was: a jittered cell a few blocks across, its lattice warped off its axes, draws one
     *  kind for everything in it. A per-column draw would speckle four colours evenly over the ground, which reads as
     *  confetti and not as a hillside of different plants. */
    public int kind(int x,int z) {
        double wx=x+3.5*rule.field(0xF17B131L,x,z,13,.61),wz=z+3.5*rule.field(0xF17B132L,x,z,13,1.83);
        long cell=Noise.mix(seed^0xF17B133L^(long)Math.floor(wx/KIND_CLUMP)*0x9E3779B97F4A7C15L^(long)Math.floor(wz/KIND_CLUMP)*0xC2B2AE3D27D4EB4FL);
        double draw=Noise.unit(cell);
        for(int k=0;k<KIND_SHARE.length;k++) if(draw<KIND_SHARE[k]) return k;
        return 0;
    }

    /** Whether a plant can root at a column: fynbos ground the surface pass leaves soil on, off standing and running
     *  water. The soil test is the surface builder's own ({@link Soil#blocks}), so nothing roots on the bare sandstone
     *  of a crag, where no root would hold. */
    public boolean rootable(PlanetModel.Sample s,int x,int z) {
        if(s.channelDistance()<1.5) return false;
        if(Double.isFinite(s.water())&&s.water()>s.height()) return false;
        return Soil.blocks(model.surfaceSlope(x,z),s.temperature(),s.moisture(),s.uplift(),model.seed,x,z)>0;
    }

    private double unit(int x,int z,int salt) {
        return Noise.unit(Noise.mix(seed^0xF17B121L*salt^(long)x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL));
    }
}
