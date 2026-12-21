package org.realisticworldgen.planet;

/** VOLCANOES-V2 2.5, card VO-10: the BEAT of a Strombolian eruption as the sky show keeps it, PURE (no Minecraft types, no
 *  world seed). A client is told an edifice's id and the game tick its state began (the {@code VolcanoStates} entry) and
 *  nothing else, so the beat is a function of exactly those two numbers plus the tick: every client that holds the same
 *  states draws the same burst on the same tick, with no random source and no clock of its own.
 *
 *  <p>The law is the clock's own ({@link VolcanoClock#burstAtOrAfter}): a gap of 1 to 3 game minutes before each burst
 *  (1200 to 3600 ticks), one burst in {@link VolcanoClock#VULCANIAN_IN} a Vulcanian blast. The clock's series is hashed from
 *  the WORLD SEED, which a client never holds, so the sky show's burst ticks and the server's (bombs, VO-11) are two series
 *  of one law, not one series. A card that needs a burst on the SAME tick on both sides calls this class from the server
 *  too (it is in the common source set for that reason), with the entry's id and state start.
 *
 *  <p>Bursts are numbered from 0 from the first tick of the ERUPTING state. */
public final class EruptionBeat {
    private EruptionBeat() {}

    /** The shortest gap before a burst and the extra span on top of it, in ticks (1 to 3 game minutes). */
    public static final long MIN_GAP = VolcanoClock.MINUTE, SPAN = 2 * VolcanoClock.MINUTE;
    /** Cover the full 60 game days allowed by /volcano set, even at the shortest possible gap. */
    public static final int MAX_BURSTS = (int) (60 * VolcanoClock.DAY / MIN_GAP);

    /** One burst: its index in the eruption, its tick and whether it is the Vulcanian blast. */
    public record Burst(int index, long tick, boolean vulcanian) {}

    private static long key(int id, long stateStart) {
        return Noise.mix(Noise.mix(0x45525550544E4CL + 0x9E3779B97F4A7C15L * (id + 1L)) ^ (stateStart * 0xC2B2AE3D27D4EB4FL));
    }

    /** The gap before burst {@code j}. */
    public static long gap(int id, long stateStart, int j) {
        return gap(key(id, stateStart), j);
    }

    private static long gap(long key, int j) {
        return MIN_GAP + Math.round(SPAN * Noise.unit(key + 0x2545F4914F6CDD1DL * (j + 1L)));
    }

    /** Whether burst {@code j} is a Vulcanian blast. */
    public static boolean vulcanian(int id, long stateStart, int j) {
        return Noise.unit(key(id, stateStart) ^ (0x56554C43L + 0x165667B19E3779F9L * (j + 1L))) < 1.0 / VolcanoClock.VULCANIAN_IN;
    }

    /** The first burst at or after {@code tick} of the eruption that began at {@code stateStart}, or null past the search
     *  bound. */
    public static Burst atOrAfter(int id, long stateStart, long tick) {
        long t = stateStart, key = key(id, stateStart);
        for(int j = 0; j < MAX_BURSTS; j++) {
            t += gap(key, j);
            if(t >= tick) return new Burst(j, t, vulcanian(id, stateStart, j));
        }
        return null;
    }

    /** The last burst at or before {@code tick}, or null if the eruption has not had one yet. */
    public static Burst latestAtOrBefore(int id, long stateStart, long tick) {
        long t = stateStart, key = key(id, stateStart);
        // The plume and fountain query this throughout the eruption. Only the
        // selected burst needs a blast roll and a record, even after a late join.
        int count = 0;
        while(count < MAX_BURSTS) {
            long next = t + gap(key, count);
            if(next > tick) break;
            t = next;
            count++;
        }
        return count == 0 ? null : new Burst(count - 1, t, vulcanian(id, stateStart, count - 1));
    }
}
