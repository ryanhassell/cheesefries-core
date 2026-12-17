package org.realisticworldgen.planet;

/** R349, R202. WHERE A SHOAL OF SMALL FISH IS, AND WHEN IT IS BALLED UP AND EATEN: the ocean's answer to the salmon run.
 *
 *  R349 is written against R310 -- "an event with a place and an end, not a spawn" -- and so this class is the same three
 *  things {@link SalmonRuns} is for a river, in the same order: the WATER the event can happen in, the PLACES in that
 *  water it happens at, and the DAYS and HOURS it happens on. Everything is pure arithmetic on the planet and a hash, so
 *  the census offline and the game online ask exactly these methods and cannot drift apart.
 *
 *  <h2>The water</h2>
 *  Forage fish -- herring, sardine, anchovy, capelin, sand eel -- are where the plankton is, and the plankton is where
 *  deep water is brought up into the light. This planet already knows where that is, twice over:
 *  <ul>
 *  <li>PRODUCTIVITY ({@link OceanCirculation#productivity}), the nutrient upwelling and runoff bring onto a shelf, at the
 *      SAME bar the seabird coasts are read at ({@link SeabirdCliffs#SHOAL}). That is deliberate and it is the whole seam:
 *      R344's gannets, R297's cliffs and R332's pelicans were all placed on coasts "with a shoal off them", and this is
 *      that shoal. A gannetry does not stand over empty water, and after this a player can sail out from one and find
 *      what it was put there for.</li>
 *  <li>RISING WATER ({@link KelpForests#lift}), the Ekman upwelling R215's kelp forests are grown from, read on kelp's own
 *      scale. It does not decide WHETHER there is a shoal -- a fed shelf with no upwelling of its own still carries fish
 *      -- but it makes a site stronger, so the kelp coasts of R215, which mark the coldest and most violently upwelling
 *      water on the planet, are where baitballs are commonest.</li>
 *  <li>SHELF DEPTH: {@link #SHALLOW} to {@link #DEEP} metres. Shallower is surf and lagoon, where nothing that works a
 *      ball from below can get under it; deeper is the open ocean past the slope, where the fish are thin.</li>
 *  <li>OPEN WATER on R227's own fetch ring, at the seabird sea's bar ({@link #OPEN}): a ball in a creek is not something
 *      a player sails to.</li>
 *  <li>and NO LID: water that freezes over ({@link Freezing#freezesMovingWater}) has no birds over it.</li>
 *  </ul>
 *
 *  <h2>The places</h2>
 *  The water is a texture; a baitball is a place. So the water is sampled on a lattice of {@link #SITE}-block cells, one
 *  hashed point in each, and a cell whose point is shoal water is a SITE -- a named spot on the sea that holds its fish,
 *  day after day, and that a player who found a ball at it once can come back to. Nothing is stored: the lattice and the
 *  hash are the storage.
 *
 *  <h2>The days and the hours</h2>
 *  A site does not hold a ball every day. Each day it throws once against {@link #DAILY} times its own strength times the
 *  SEASON, and on a day it wins it has ONE event, starting at a hashed hour of the morning or early afternoon and lasting
 *  at most {@link #LENGTH} ticks. That is the bound R349's "bounded in number so the ocean isn't one long baitball" asks
 *  for, and it is a bound by construction: at most one event per site per day, and never at night, when forage fish
 *  scatter up into the dark water and no gannet can see them.
 *
 *  THE SEASON is the local year from R336's calendar, hemisphere and all, handed in by the caller as a phase; its peak is
 *  {@link #PEAK}, late spring into summer, which is when upwelling runs hardest, when the gannet has a chick to feed, and
 *  -- by the same calendar -- when R319's whales are on their cold feeding grounds. It never falls to zero
 *  ({@link #THIN}): a fed sea in winter still throws the odd ball. */
public final class Shoals {
    private Shoals() {}

    // ---------------------------------------------------------------- the water

    /** Productivity at which there is a shoal at all: the seabird coasts' own bar, never a second opinion of it. */
    public static final double FED=SeabirdCliffs.SHOAL;
    /** Productivity at which a site is at its full strength. */
    public static final double RICH=.50;
    /** Metres of water: shallower has nothing under the ball, deeper is past the shelf. */
    public static final double SHALLOW=12,DEEP=140;
    /** How open the water must be, on R227's fetch ring: the seabird sea's own bar. */
    public static final double OPEN=.35;
    /** How much of its strength a site keeps where the water is NOT rising. Measured at seed 847 on SMALL, half of the fed
     *  coastal band is downwelling (kelp lift p50 -.05, p75 .17), so at .6 the census could hardly tell an upwelling
     *  coast from any other coast; at .35 a downwelling shelf still throws the odd ball and the upwelling coasts, R215's
     *  kelp coasts among them, throw three times as many. */
    public static final double UNRISEN=.35;

    /** How strongly the water at a column holds a shoal, 0 where it holds none and 1 at its best. Column reads and one
     *  kelp lookup, nothing built on the way in but the planet's shared kelp layer. */
    public static double strength(PlanetModel planet,int blockX,int blockZ) {
        var s=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(!Shores.sea(s,sea)) return 0;
        if(Freezing.freezesMovingWater(s.temperature())) return 0;
        double depth=sea-s.height();
        if(depth<SHALLOW||depth>DEEP) return 0;
        double p=s.productivity();
        if(p<FED) return 0;
        if(Shores.openness(planet,blockX,blockZ,sea)<OPEN) return 0;
        double fed=.35+.65*Noise.smooth(Noise.clamp((p-FED)/(RICH-FED),0,1));
        double lift=KelpForests.of(planet).lift(blockX,blockZ);
        double rising=Noise.smooth(Noise.clamp((lift-KelpForests.LIFT_LOW)/KelpForests.LIFT_SPAN,0,1));
        return fed*(UNRISEN+(1-UNRISEN)*rising);
    }
    /** Whether a column is shoal water at all. */
    public static boolean water(PlanetModel planet,int blockX,int blockZ) {return strength(planet,blockX,blockZ)>0;}

    // ---------------------------------------------------------------- the places

    /** Blocks on a side of one site cell. A player on a boat sees about this far across the water and a pod crosses it in
     *  a minute, so two sites are two different places and one site is one. */
    public static final int SITE=384;
    /** The share of a cell its point may fall in, kept off the edges so two neighbouring sites are never side by side. */
    static final double INSET=.75;

    /** One site: which cell, where on the sea its fish are, and how strong its water is. The id is the cell's, so it is
     *  the same site on every server that loads this planet. */
    public record Site(int cellX,int cellZ,int x,int z,double strength) {
        public long id() {return ((long)cellX<<32)^(cellZ&0xFFFFFFFFL);}
    }
    /** The site of a cell, or null where its point is not shoal water. */
    public static Site site(PlanetModel planet,int cellX,int cellZ) {
        long h=hash(planet.seed,cellX,cellZ,0x5A0A1L);
        double margin=(1-INSET)/2;
        int x=cellX*SITE+(int)Math.floor((margin+INSET*Noise.unit(h))*SITE);
        int z=cellZ*SITE+(int)Math.floor((margin+INSET*Noise.unit(h^0x9E3779B97F4A7C15L))*SITE);
        double strength=strength(planet,x,z);
        return strength>0?new Site(cellX,cellZ,x,z,strength):null;
    }
    /** The site of the cell a block is in, or null. */
    public static Site siteAt(PlanetModel planet,int blockX,int blockZ) {
        return site(planet,Math.floorDiv(blockX,SITE),Math.floorDiv(blockZ,SITE));
    }

    // ---------------------------------------------------------------- the days and the hours

    /** The chance a full-strength site holds a baitball on a day at the height of the season. */
    public static final double DAILY=.45;
    /** The season's share at the quietest time of the local year. Never zero. */
    public static final double THIN=.15;
    /** Where in the local year (R336's phase, 0 at the turn of the year, .25 spring) the season peaks: late spring into
     *  summer, when upwelling is strongest and a gannet has a chick to feed. */
    public static final float PEAK=.42F;
    /** Ticks of the day clock: the earliest an event may begin (a little after sunrise), the latest (mid afternoon), and
     *  the dusk it must be over by, when the fish scatter up into the dark and the birds go home. */
    public static final int FIRST=600,LAST=8400,DUSK=12500;
    /** The longest an event lasts, in ticks, if nothing has eaten it to an end first. */
    public static final int LENGTH=6000;
    /** Ticks in a day. */
    public static final int DAY=24000;

    /** The season's share, {@link #THIN} at the trough and 1 at {@link #PEAK}: a cosine, so it comes on and goes off. */
    public static double season(float localPhase) {
        double c=.5+.5*Math.cos((localPhase-PEAK)*Math.PI*2);
        return THIN+(1-THIN)*c*c;
    }
    /** One day's event at one site: the day it is on, and the ticks of that day's clock it runs between. */
    public record Event(Site site,long day,int start,int end) {
        /** Whether the event is running at a tick of this day's clock. */
        public boolean live(long dayTime) {
            if(Math.floorDiv(dayTime,DAY)!=day) return false;
            int t=(int)Math.floorMod(dayTime,DAY);
            return t>=start&&t<end;
        }
        /** A key for this event that no other site's or day's has. */
        public long key() {return site.id()*0x9E3779B97F4A7C15L^day;}
    }
    /** The chance a site holds a ball today. */
    public static double chance(Site site,float localPhase) {return Math.min(1,DAILY*site.strength()*season(localPhase));}
    /** The event a site holds on a day, or null if it holds none. One throw a site a day, so there is never a second. */
    public static Event event(long seed,Site site,long day,float localPhase) {
        long h=hash(seed,site.cellX(),site.cellZ(),day*0x2545F4914F6CDD1DL+0xBA17L);
        if(Noise.unit(h)>=chance(site,localPhase)) return null;
        int start=FIRST+(int)Math.floor(Noise.unit(h^0xD1B54A32D192ED03L)*(LAST-FIRST));
        return new Event(site,day,start,Math.min(DUSK,start+LENGTH));
    }
    /** The event running at a site at a moment of the day clock, or null. */
    public static Event live(long seed,Site site,long dayTime,float localPhase) {
        var event=event(seed,site,Math.floorDiv(dayTime,DAY),localPhase);
        return event!=null&&event.live(dayTime)?event:null;
    }

    static long hash(long seed,int cellX,int cellZ,long salt) {
        return Noise.mix(seed^0x5B0A15L^salt^(long)cellX*0xC2B2AE3D27D4EB4FL^(long)cellZ*0x165667B19E3779F9L);
    }
}
