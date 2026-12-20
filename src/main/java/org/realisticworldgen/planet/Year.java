package org.realisticworldgen.planet;

/** R310, R304. The year, in one place, for everything that has to know what time of year it is.
 *
 *  Minecraft has no season clock of its own. This shared calendar now also drives regional temperature, precipitation
 *  phase and surface snow, alongside animal and plant cues. R310's run happens "once a year, in the same season" and R304's bear "dens in autumn and
 *  sleeps the winter through", and both of those are animals answering a date. The client already counted a year for
 *  the air ({@link org.realisticworldgen.client.AirWind}); the trouble was that it counted it on the CLIENT, where the
 *  server cannot see it, and a bear that denned on one calendar while the leaves turned on another would be a visible
 *  lie. So the count moved here, to code both sides compile against, and the air now reads it from here.
 *
 *  The phase functions here are pure arithmetic on a TICK, and the tick a reader passes is the CALENDAR's season tick
 *  ({@code Seasons.tick(level)}, SEASONS.md 3.1): the weather clock's processed tick through the season calendar, which
 *  is the identity calendar (season tick = weather tick) until {@code /season} changes it. Every client and the server
 *  agree because the clock is the server's (the client extrapolates {@code season_clock_v1}), it costs one modulo, it
 *  survives a save, and the seasons RUN WITH THE DAYLIGHT CYCLE OFF: the weather clock keeps counting game time, so
 *  {@code doDaylightCycle false} freezes the sun and not the year. Only time of day ({@link #withinDay}, animal hours)
 *  still reads the day clock; nothing seasonal does.
 *
 *  THE PHASE runs 0 to 1 from the turn of spring. The two ways of asking about it are different on purpose:
 *  {@link #weight} is a soft overlap, for anything that should fade in rather than switch on at a date (the air's
 *  pollen, a bear's appetite); {@link #day} is a hard day number, for the one thing that genuinely does have a date --
 *  an EVENT with a beginning and an end. R310 is emphatic that the run is not a spawn rate, and a soft weight is
 *  exactly what a spawn rate looks like. */
public final class Year {
    private Year() {}

    /** Game days in a year. Eight days a season: long enough that a season is a spell a player lives through rather
     *  than a flicker, short enough that a player who never sleeps still sees all four. */
    public static final int DAYS=32;
    public static final long TICKS_A_DAY=24000L;
    public static final long TICKS=TICKS_A_DAY*DAYS;

    /** The season centres, as phases: the four points {@link #weight} is measured from. */
    public static final double SPRING=.125,SUMMER=.375,AUTUMN=.625,WINTER=.875;

    /** Where the year stands, 0 to 1 from the turn of spring. */
    public static float phase(long dayTime) {return (float)(Math.floorMod(dayTime,TICKS)/(double)TICKS);}
    /** Which day of the year it is, 0 to {@link #DAYS}-1. */
    public static int day(long dayTime) {return (int)(Math.floorMod(dayTime,TICKS)/TICKS_A_DAY);}
    /** How far through today it is, 0 to 1 -- so a run's first morning is not its whole first day. */
    public static float withinDay(long dayTime) {return (float)(Math.floorMod(dayTime,TICKS_A_DAY)/(double)TICKS_A_DAY);}
    /** The year as a fraction of days, which is what a window wants: day 20 at noon is 20.5. */
    public static float dayFraction(long dayTime) {return day(dayTime)+withinDay(dayTime);}

    /** How far into a given season the year is, 1 at its middle and 0 outside it, overlapping its neighbours so
     *  nothing switches on at a date. */
    public static float weight(float phase,double centre) {
        double d=Math.abs(phase-centre);
        if(d>.5) d=1-d;
        return (float)Math.max(0,1-d*3.2);
    }
    public static float spring(float phase) {return weight(phase,SPRING);}
    public static float summer(float phase) {return weight(phase,SUMMER);}
    public static float autumn(float phase) {return weight(phase,AUTUMN);}
    public static float winter(float phase) {return weight(phase,WINTER);}

    /** How far into a window of whole days the year is, 0 outside it and 1 in its middle, with a day of ramp at each
     *  end. This is the shape of an EVENT: it starts on a date, it builds, it thins, it stops -- rather than being a
     *  rate that is always a little bit on. {@code first} may run past the end of the year and wraps. */
    public static float window(long dayTime,int first,int length) {
        if(length<=0) return 0;
        double at=dayFraction(dayTime)-Math.floorMod(first,DAYS);
        if(at<0) at+=DAYS;
        if(at>=length) return 0;
        // A day of build at the front and a day of fade at the back, or a proportional one where the window is short.
        double ramp=Math.min(1,length/4.0);
        return (float)Math.min(1,Math.min(at/ramp,(length-at)/ramp));
    }
    /** Whether a window of whole days is open at all: the cheap question, one modulo and two compares, which is what
     *  a goal asks before it asks anything else. */
    public static boolean inWindow(long dayTime,int first,int length) {
        if(length<=0) return false;
        int at=day(dayTime)-Math.floorMod(first,DAYS);
        if(at<0) at+=DAYS;
        return at<length;
    }
}
