package org.realisticworldgen.planet;

/** R254. What stands on a páramo, decided per column and per plant from the rule ({@link Paramos}) and nothing else, so the
 *  decoration that lays the blocks, the census that counts them and the renders that draw them all see the same hillside.
 *
 *  A páramo is not a meadow with tall flowers in it. It is a tussock grassland on peat, wet underfoot almost everywhere,
 *  with cushion bog in every hollow and a black tarn in the deep ones, and standing out of the grass the FRAILEJONES:
 *  a rosette of thick white woolly leaves on a stubby trunk that is nothing but the plant's own dead leaves, never shed,
 *  packed round the stem for warmth. They grow a centimetre or two a year, so a waist-high one is a lifetime old and a
 *  hillside of them is a crowd of standing figures — which is what the name means, and it is the one thing a player must
 *  see here.
 *
 *  Nothing here reads a block. Every plant is a pure function of the site it stands on — the site of a jittered cell, kept
 *  or dropped by the rule's density there — so a chunk lays exactly the part of the stand that falls inside it whatever
 *  order the chunks are built in. No site sits on a lattice: the cell is jittered across most of its width, drawn against
 *  density, and dropped where the ground cannot hold a plant (R168). */
public final class ParamoStands {
    /** What a stand is made of. A trunk is the frailejón's own dead leaves; the crown is the living rosette on top of it. */
    public enum Part {
        FRAILEJON_TRUNK,FRAILEJON_CROWN,
        TUSSOCK,TALL_TUSSOCK_LOWER,TALL_TUSSOCK_UPPER,FERN,
        CUSHION,RED_CUSHION,PEAT_GROUND,COTTON_GRASS,MOSS_CARPET,DEAD_BUSH;
        public boolean frailejon() {return this==FRAILEJON_TRUNK||this==FRAILEJON_CROWN;}
    }
    /** Where a plant's blocks go. */
    public interface Sink {
        /** A block of a frailejón, at an absolute position: the caller carries it down to the ground the chunk actually has. */
        void at(int x,int y,int z,Part part);
        /** A plant or a ground material at a column: the caller finds the surface, since the ground a player walks is the
         *  chunk's and not the model's. */
        void ground(int x,int z,Part part);
    }

    /** Blocks between frailejón sites: the cell each one is drawn in. Close, because a páramo in flower is a crowd.
     *
     *  {@link #STAND_SPILL} is what keeps that crowd off a lattice. A site jittered INSIDE its own cell can never be
     *  further from its neighbour than two cells nor nearer than a gutter, and at this density -- nearly every cell
     *  carries a plant -- the oblique render showed the result as rows. Letting a site spill this far past its cell's
     *  edge makes neighbouring cells overlap, so two plants can stand together and a stretch of hillside can be empty,
     *  which is what a real stand does and what R168 asks for. The chunk scan reaches the extra cell that spill can
     *  now reach into, so no plant is lost at a chunk boundary and the stand is still a pure function of its cell. */
    public static final int STAND_CELL=6,STAND_SPILL=3;
    /** The tallest and shortest a frailejón stands, counting its crown: one block is a young rosette flat on the peat and
     *  six is an old one well over a player's head, which is the size the oldest Espeletia actually reach.
     *
     *  The DRAW across that range is why these numbers were changed, and the eye-level render is what changed them. The
     *  first stand drew the height from the SQUARE of a unit draw, so most of every hillside stood one and two blocks
     *  high — and the tussock grass beside them is two blocks. The frailejones were inside the grass: the render of the
     *  one thing this biome exists to show had nothing standing in it, on both presets it was taken on. The draw is a
     *  concave power now ({@link #AGE_DRAW}), which biases the stand UP the range rather than down it, so the median
     *  plant on good ground clears the tussock by two blocks and a hillside reads as the crowd R254 asks for — while the
     *  young flat rosettes stay as the bottom of the range instead of being most of it, and the wind-scoured upper edge,
     *  where {@code tall} is low, is still a field of them. */
    public static final int STAND_MIN=1,STAND_MAX=6;
    public static final double AGE_DRAW=.72;

    private final Paramos paramos;
    private final PlanetModel model;
    private final long seed;

    public ParamoStands(Paramos paramos) {
        this.paramos=paramos;model=paramos.model();seed=paramos.seed();
    }
    public static ParamoStands of(PlanetModel model) {return new ParamoStands(Paramos.of(model));}

    /** The top solid block of a column, as the density function leaves it (solid under height + .5). */
    public int ground(PlanetModel.Sample s) {return (int)Math.floor(s.height()+.5);}

    /** Lays everything that falls inside the 16 by 16 columns whose least corner is (minX, minZ). */
    public void chunk(int minX,int minZ,Sink sink) {
        for(int cz=Math.floorDiv(minZ-1-STAND_SPILL,STAND_CELL);cz<=Math.floorDiv(minZ+16+STAND_SPILL,STAND_CELL);cz++)
            for(int cx=Math.floorDiv(minX-1-STAND_SPILL,STAND_CELL);cx<=Math.floorDiv(minX+16+STAND_SPILL,STAND_CELL);cx++)
                frailejon(cx,cz,minX,minZ,sink);
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) cover(x,z,sink);
    }

    /** Where a frailejón of a cell stands, or null where that cell holds none. */
    public record Site(int x,int z,int base,int height,double habitat) {}

    /** The site of one cell: jittered across the cell, drawn against the density there, and refused on every ground a
     *  rosette on a stem of dead leaves could not be standing on — bare crag, open tarn water, a channel. */
    public Site site(int cellX,int cellZ) {
        long key=Noise.mix(seed^0x9A12101L^(long)cellX*0x9E3779B97F4A7C15L^(long)cellZ*0xC2B2AE3D27D4EB4FL);
        int span=STAND_CELL+2*STAND_SPILL;
        int x=cellX*STAND_CELL-STAND_SPILL+(int)(Noise.unit(key^1)*span),z=cellZ*STAND_CELL-STAND_SPILL+(int)(Noise.unit(key^2)*span);
        var s=model.column(x,z);
        double habitat=paramos.habitat(s,x,z);
        if(habitat<Paramos.FRINGE) return null;
        var ground=paramos.ground(s,x,z);
        if(ground==Paramos.Ground.TARN) return null;
        if(!rootable(s,x,z)) return null;
        double density=Paramos.density(habitat);
        // Thinner toward the biome's own line, thicker in its core, and thinner again in the cushion bog, where the
        // water table is at the surface and a frailejón's trunk rots: they stand round a mire, not in it.
        double keep=(.38+.54*density)*(ground==Paramos.Ground.BOG?.34:1);
        if(Noise.unit(key^3)>keep) return null;
        // How old the plant is. Height is the one thing a frailejón's age shows, so it is drawn per plant and pushed by
        // the ground it stands on: the sheltered, well watered core carries the old tall ones and the wind-scoured upper
        // edge the young flat ones.
        double draw=Noise.unit(key^4);
        double tall=Noise.clamp(.18+.64*density-.30*Noise.clamp(paramos.factors(s,x,z).rise()/Paramos.RISE_MAX,0,1),0,1);
        int height=STAND_MIN+(int)Math.floor(Math.pow(draw,AGE_DRAW)*(STAND_MAX-STAND_MIN+1)*(.42+.58*tall));
        return new Site(x,z,ground(s),Math.clamp(height,STAND_MIN,STAND_MAX),habitat);
    }
    private void frailejon(int cellX,int cellZ,int minX,int minZ,Sink sink) {
        var site=site(cellX,cellZ);
        if(site==null||site.x()<minX||site.z()<minZ||site.x()>=minX+16||site.z()>=minZ+16) return;
        for(int i=0;i<site.height()-1;i++) sink.at(site.x(),site.base()+1+i,site.z(),Part.FRAILEJON_TRUNK);
        sink.at(site.x(),site.base()+site.height(),site.z(),Part.FRAILEJON_CROWN);
    }

    /** The ground cover at one column: the peat and cushion of a mire, or the tussock grass, ferns and moss of the open
     *  grassland, thinning toward the biome's line. */
    private void cover(int x,int z,Sink sink) {
        var s=model.column(x,z);
        double habitat=paramos.habitat(s,x,z);
        if(habitat<Paramos.FRINGE) return;
        var ground=paramos.ground(s,x,z);
        if(ground==Paramos.Ground.TARN) return;
        double grows=Noise.smooth(Noise.clamp((habitat-Paramos.FRINGE)/(Paramos.PARAMO-Paramos.FRINGE),0,1));
        double density=Paramos.density(habitat);
        double draw=unit(x,z,1);
        if(ground==Paramos.Ground.BOG) {
            // The mire: peat under a quilt of cushions, with cotton grass standing out of the wet. The cushions are
            // sphagnum, which is the mod's own bog moss (R232) and is honestly what a páramo mire is made of; nothing new
            // is invented for ground another wet, cold, base-poor place already has.
            double cushion=.55*paramos.field(0x9A12201L,x,z,9,.61)+.30*paramos.field(0x9A12202L,x,z,3.7,2.11);
            sink.ground(x,z,cushion>-.10?(unit(x,z,7)<.12?Part.RED_CUSHION:Part.CUSHION):Part.PEAT_GROUND);
            if(draw<.13*grows) sink.ground(x,z,Part.COTTON_GRASS);
            else if(draw<.13*grows+.05*grows) sink.ground(x,z,Part.TUSSOCK);
            return;
        }
        if(!rootable(s,x,z)) {
            // Bare crag between the tussocks: a mat of moss over the rock and nothing that needs soil.
            if(draw<.18*grows) sink.ground(x,z,Part.MOSS_CARPET);
            return;
        }
        double scale=grows*(.50+.50*density);
        double tussock=.30*scale,tall=.12*scale,fern=.07*scale,moss=.06*scale,dead=.015*scale*(1-density);
        double at=tussock;
        if(draw<at) {sink.ground(x,z,Part.TUSSOCK);return;}
        if(draw<(at+=tall)) {sink.ground(x,z,Part.TALL_TUSSOCK_LOWER);return;}
        if(draw<(at+=fern)) {sink.ground(x,z,Part.FERN);return;}
        if(draw<(at+=moss)) {sink.ground(x,z,Part.MOSS_CARPET);return;}
        if(draw<at+dead) sink.ground(x,z,Part.DEAD_BUSH);
    }

    /** Whether a plant can root at a column: páramo ground the surface pass leaves soil on, off standing and running
     *  water. The soil test is the surface builder's own ({@link Soil#blocks}), so nothing roots on the bare rock of a
     *  crag, where no root would hold. */
    public boolean rootable(PlanetModel.Sample s,int x,int z) {
        if(s.channelDistance()<1.5) return false;
        if(Double.isFinite(s.water())&&s.water()>s.height()) return false;
        return Soil.blocks(model.surfaceSlope(x,z),s.temperature(),s.moisture(),s.uplift(),model.seed,x,z)>0;
    }

    private double unit(int x,int z,int salt) {
        return Noise.unit(Noise.mix(seed^0x9A12301L*salt^(long)x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL));
    }
}
