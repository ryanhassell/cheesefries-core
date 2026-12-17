package org.realisticworldgen.planet;

/** R319, R202. WHERE THE BODIES ARE, and how old each one is.
 *
 *  <h2>Why a whale fall is worldgen and not only an event</h2>
 *  R319 ends with the clause the whole feature has to be built around: a whale fall "must be findable rather than a
 *  story". A fall made ONLY by a whale dying in front of a player is not findable -- the world simulates the chunks a
 *  player is standing in, so a sea floor nobody has visited has never had a whale die over it, and the first player to
 *  sail an ocean would find an empty floor everywhere and be told that if they wait long enough something will happen.
 *  That is the shape of failure R202 was written about: a feature that exists in code and occurs zero times.
 *
 *  So the falls are SITED, by the same kind of rule every other feature of this planet is sited by, and a player who
 *  swims down onto the deep floor under a whale road can find one that was there before they arrived. A whale that
 *  dies in play adds one on top of that (see {@code WhaleFallBlocks}); this is the floor of the supply, not the whole
 *  of it.
 *
 *  <h2>Caused</h2>
 *  A body lands where the animal was, so the cause is the animal's own geography and nothing else:
 *  <ul>
 *  <li>the column is a whale ROAD ({@link WhaleRoads#road}) -- open ocean a great whale crosses;</li>
 *  <li>the floor under it is DEEP, at least {@link #FALL_DEEP} metres. Shallower than that a body is broken up in the
 *      light by things that already exist; the fall that lasts for decades is the one that lands in the cold and the
 *      dark, and that is also where R293's isopods already live, which is the seam R319 asks for by name;</li>
 *  <li>and falls are thinned to {@link #PER_CELL} candidate per {@link #CELL}-block cell, so they are hundreds of
 *      blocks apart and finding one is an event rather than a floor covered in dead whales.</li>
 *  </ul>
 *
 *  <h2>How long one lasts, which is the other half of the requirement</h2>
 *  "A feast that lasts... then a bone field with its own life on it." Those are STAGES, and each has a length in days
 *  of the world's own year ({@link org.realisticworldgen.fabric.bird.BirdSeason#YEAR_DAYS}). A sited fall is given an
 *  AGE from the same hash that sited it, so a planet carries falls at every stage of their lives at once -- which is
 *  what a real sea floor carries, and which is why the census can report not just how many there are but how many are
 *  at each stage. Because the bone field is by far the longest stage, most of what a player finds is bone, and the
 *  flesh stage is the rare thing: a fall still being eaten is the one worth swimming down to.
 *
 *  Nothing here is stored and nothing is cached: a fall is a hash of the seed and the cell, so the same planet has the
 *  same falls in the same places for ever, on the server, in the census and in the report, at the cost of a multiply. */
public final class WhaleFalls {
    private WhaleFalls() {}

    /** Metres of water over a floor before a body that lands on it becomes a whale fall. Deeper than the isopod's own
     *  floor line, because a fall is the abyssal version of what a brine pool and a vent field already are: a patch of
     *  food and shelter on a plain that has neither. */
    public static final double FALL_DEEP=44;
    /** The side of one candidate cell, in blocks, and how many candidates a cell gets. One fall to a square kilometre
     *  of qualifying floor at the outside -- and far fewer in practice, because most cells of a planet are land, shelf
     *  or shallow sea and their candidate is refused. */
    public static final int CELL=1024,PER_CELL=1;
    /** The share of candidates that are taken at all, before the ground rules are asked. Whales die, but not often and
     *  not everywhere: this is what keeps a road from being a corridor of corpses. */
    public static final double DENSITY=.42;
    private static final long SALT=0x57A1_E7A1L;

    /** The life of a fall, in days of {@link org.realisticworldgen.fabric.bird.BirdSeason}'s ninety-six-day year.
     *
     *  Real whale falls run: months of mobile scavengers, a year or two of enrichment, and DECADES of a bone field. The
     *  proportions here are that shape compressed to a scale a player lives on -- a few hours of play for the feast, and
     *  a bone field that is effectively permanent -- because the requirement's two promises are that the feast LASTS and
     *  that the bone field is a place, and a stage that expires while somebody is walking back to it is neither. */
    public enum Stage {
        /** The body itself, still soft. Isopods and the deep's scavengers converge; this is the feast. */ FLESH,
        /** Stripped to the skeleton, the sediment round it black and rich, the scavengers still working it. */ ENRICHED,
        /** A bone field, and the things that live on bone and nothing else. It does not end. */ BONES
    }
    /** Days each stage lasts. BONES is not listed because it does not end. */
    public static final int FLESH_DAYS=7,ENRICHED_DAYS=25;
    /** Days a sited fall's age is drawn from. Past {@link #FLESH_DAYS}+{@link #ENRICHED_DAYS} every age is a bone
     *  field, so this one number decides what share of a planet's falls are still a feast.
     *
     *  MEASURED AND CHANGED. At 448 days the census found ONE fall still at the flesh stage on the whole of a SMALL
     *  planet, which is faithful to a real sea floor and useless to a player: R319 asks for the feast as well as for
     *  the bone field, and a stage nobody can find is a stage that does not exist (R202's own complaint). At 200 the
     *  shares are about 3.5% flesh, 12.5% enriched and 84% bone field -- still overwhelmingly bone, which is the
     *  honest shape, but a feast is now something a planet has several of. */
    public static final int AGE_SPREAD=200;

    /** Which stage a fall of this age, in days, is in. */
    public static Stage stage(int ageDays) {
        if(ageDays<FLESH_DAYS) return Stage.FLESH;
        if(ageDays<FLESH_DAYS+ENRICHED_DAYS) return Stage.ENRICHED;
        return Stage.BONES;
    }

    /** One sited fall: where its spine lies on the floor, which way it is lying, and how old it is. */
    public record Fall(int x,int z,double bearing,int ageDays,int length) {
        public Stage stage() {return WhaleFalls.stage(ageDays);}
    }

    /** How long a fall's bone field is, in blocks, at its shortest and longest: an animal fourteen blocks long leaves a
     *  spine about that long, give or take how it settled. */
    public static final int LENGTH_MIN=9,LENGTH_MAX=15;

    /** The candidate a cell carries, before the ground is asked, or null where the cell's own hash refuses one. Split
     *  out so the census and the decorator agree on which cells are even worth a column read. */
    public static Fall candidate(long seed,int cellX,int cellZ) {
        long h=mix(seed^SALT,cellX,cellZ);
        if(unit(h)>=DENSITY) return null;
        int x=cellX*CELL+(int)Math.floorMod(h>>>11,CELL);
        int z=cellZ*CELL+(int)Math.floorMod(h>>>29,CELL);
        double bearing=unit(mix(h,1,0))*Math.PI;
        int age=(int)Math.floorMod(h>>>41,AGE_SPREAD);
        int length=LENGTH_MIN+(int)Math.floorMod(h>>>47,LENGTH_MAX-LENGTH_MIN+1);
        return new Fall(x,z,bearing,age,length);
    }

    /** The fall this cell actually holds: its candidate, if the floor under it is deep ocean on a whale road. Null
     *  otherwise, which is most cells of most planets. */
    public static Fall at(PlanetModel planet,int cellX,int cellZ) {
        var fall=candidate(planet.seed,cellX,cellZ);
        if(fall==null) return null;
        return floor(planet,fall.x(),fall.z())?fall:null;
    }
    /** Whether a column is floor a fall can lie on: deep enough, and under a road. */
    public static boolean floor(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(planet.config.seaLevel()-column.height()<FALL_DEEP) return false;
        return WhaleRoads.road(planet,column,blockX,blockZ);
    }

    /** Every fall whose centre lies in the block window given, cells walked rather than columns. The decorator asks
     *  this of one chunk's window grown by a fall's own length, so a fall lays its far end into the next chunk. */
    public static java.util.List<Fall> near(PlanetModel planet,int x0,int z0,int x1,int z1) {
        var found=new java.util.ArrayList<Fall>();
        for(int cz=Math.floorDiv(z0,CELL);cz<=Math.floorDiv(z1,CELL);cz++)
            for(int cx=Math.floorDiv(x0,CELL);cx<=Math.floorDiv(x1,CELL);cx++) {
                var fall=at(planet,cx,cz);
                if(fall!=null&&fall.x()>=x0&&fall.x()<=x1&&fall.z()>=z0&&fall.z()<=z1) found.add(fall);
            }
        return found;
    }

    private static long mix(long seed,int a,int b) {
        long h=seed^(a*0x9E3779B97F4A7C15L)^(b*0xC2B2AE3D27D4EB4FL);
        h^=h>>>33;h*=0xFF51AFD7ED558CCDL;h^=h>>>33;h*=0xC4CEB9FE1A85EC53L;h^=h>>>33;
        return h;
    }
    private static double unit(long h) {return (h>>>11)/(double)(1L<<53);}
}
