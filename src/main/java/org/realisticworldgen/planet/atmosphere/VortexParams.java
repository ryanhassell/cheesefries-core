package org.realisticworldgen.planet.atmosphere;

/**
 * The switches and fixed numbers of the severe-vortex slot (SEVERE-VORTICES sections 1, 4 and 6, task SV-1). Pure.
 *
 * <p>{@link #ENABLED} is {@code true} since SV-20 (SEVERE-VORTICES-V2 3.7): vortices already alive always step and the
 * window packet carries them (the count byte is 0 while none is alive), so a commanded tornado or hurricane can be seen.
 * <b>Natural genesis</b> (cyclone seeding, supercell and waterspout tornado births, band tornadoes of a natural cyclone) is
 * a separate switch: it runs only while {@link #NATURAL_SHIPPED} and the {@code realistic_worldgen:severe_weather} game
 * rule are both true, and it rides {@link StepInput#naturalGenesis()}. {@link #NATURAL_SHIPPED} is {@code true} (shipped);
 * {@code /gamerule realistic_worldgen:severe_weather false} switches natural genesis off at runtime.
 */
public final class VortexParams {
    private VortexParams() {}

    /**
     * Master switch of the vortex physics (SV-20): on, so commanded vortices exist, step and ride the window packet. With no
     * vortex alive and natural genesis off the stepping returns early and every frame is byte-identical to a build with the
     * slot off. It is a compile-time constant: the idle baseline of the cost gate uses {@link #testDisabled}.
     */
    public static final boolean ENABLED = true;

    /**
     * Whether natural genesis may ever run in the shipped game (SV-20, SEVERE-VORTICES-V2 3.7). {@code true} since SV-16
     * passed its gate (it was {@code false} before); the service passes {@code NATURAL_SHIPPED && severe_weather rule} as
     * {@link StepInput#naturalGenesis()}. Commands work regardless. The rule (default true) is the runtime off switch.
     */
    public static final boolean NATURAL_SHIPPED = true;

    /**
     * Test-only switch (SV-2): the physics tests turn the vortex stepping on without touching the shipped constant. Package
     * private and volatile; nothing in the game ever sets it, so the shipped behaviour is {@link #ENABLED}.
     */
    static volatile boolean testEnabled = false;

    /** Test-only switch (SV-2): lets natural genesis run on a planet smaller than MEDIUM (the tests use an 8 km planet). */
    static volatile boolean testGenesisAnySize = false;

    /** Test-only multiplier (SV-2) of the genesis rates ({@code p0} and {@code λs}), so a short test sees births; 1 in the game. */
    static volatile double testGenesisScale = 1.0;

    /** Test-only (SV-18): when above 0, replaces {@link #naturalCycloneLimit}, so a test can fill the limit on an 8 km planet that cannot hold 15 km of spacing. */
    static volatile int testNaturalLimit = 0;

    /** Test-only fetch radius (SV-2), blocks; 0 means the design's 6,000 (an 8 km test planet cannot hold 6,000 blocks of open water). */
    static volatile double testFetchRadius = 0.0;

    /**
     * Test-and-tool switch (SV-17): the tornado report fills its sample lists (supercells, events, landspout hazards) only while
     * this is on; the soak turns it on. Counts are always kept. Package private and volatile; the game never sets it.
     */
    static volatile boolean testMeters = false;

    /**
     * Test-only off switch (SV-20), the mirror of {@link #testEnabled}: once {@link #ENABLED} is a compile-time true there is
     * otherwise no "off" branch to pair against in one JVM (the idle row of the cost gate, 3.9). Nothing in the game sets it.
     */
    static volatile boolean testDisabled = false;

    /** The effective master switch: the shipped {@link #ENABLED} or the test-only override, unless {@link #testDisabled}. */
    public static boolean enabled() {
        return (ENABLED || testEnabled) && !testDisabled;
    }

    /** Most tropical cyclones and tornadoes (all kinds) one state holds. */
    public static final int CYCLONE_CAP = 8, TORNADO_CAP = 32;

    /**
     * Most NATURAL cyclones alive at once (SV-18, 3.4): 4 on a MEDIUM map (side 65,536) and smaller, 6 on a larger one. Natural
     * genesis is refused (and counted) at the limit; a command may still reach {@link #CYCLONE_CAP}.
     */
    public static int naturalCycloneLimit(int side) {
        if (testNaturalLimit > 0) return testNaturalLimit;
        return side <= AtmosTropical.MEDIUM_SIDE ? 4 : 6;
    }

    /** Window packet: cyclones within 60 km (at most 4) and tornadoes and waterspouts within 26 km (at most 12), nearest first. */
    public static final int PACKET_MAX_CYCLONES = 4, PACKET_MAX_TORNADOES = 12;
    public static final int PACKET_MAX_VORTICES = PACKET_MAX_CYCLONES + PACKET_MAX_TORNADOES;
    public static final double PACKET_CYCLONE_REACH = 60_000.0, PACKET_TORNADO_REACH = 26_000.0;

    /** The cyclone track ring: the last 48 positions, one per 1,200 ticks. */
    public static final int TRACK_MAX = 48;
    public static final int TRACK_INTERVAL_TICKS = 1_200;

    /** Guard on a cyclone's age (8 game days), ticks; also the {@code lifeQ} of a cyclone record. */
    public static final long CYCLONE_AGE_GUARD_TICKS = 192_000L;

    /** The surface wind of a vortex never exceeds this, m/s (sections 1.1 and 1.2). */
    public static final double WIND_CAP = 95.0;

    /** Air density used by both pressure laws, kg per cubic metre. */
    public static final double RHO = 1.15;
}
