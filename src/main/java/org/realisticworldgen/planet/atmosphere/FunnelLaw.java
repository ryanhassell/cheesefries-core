package org.realisticworldgen.planet.atmosphere;

/**
 * The public face of the funnel's radius law (SV-8a, SEVERE-VORTICES-V2 6.1). {@link AtmosTornadoes} is package-private and
 * SV-18 edits it in the same wave, so the client reaches its {@code funnelRadius} through this delegate and the file stays
 * untouched. Pure: only {@code java.*} and this package.
 */
public final class FunnelLaw {
    /** Stage ordinals as {@link VortexView#stage} carries them (record order). */
    public static final int FORMING = 0, MATURE = 1, ROPE = 2;

    private FunnelLaw() {}

    /**
     * The funnel's half-width in blocks at {@code h01} (0 at the ground, 1 at the cloud base), exactly
     * {@link AtmosTornadoes#funnelRadius}; 0 above the reach ({@code reach} is the record's funnel reach).
     */
    public static double radius(double h01, double rc, double reach, double windFactor, int stage) {
        Tornado.Stage s = switch (stage) {
            case FORMING -> Tornado.Stage.FORMING;
            case ROPE -> Tornado.Stage.ROPE;
            default -> Tornado.Stage.MATURE;
        };
        return AtmosTornadoes.funnelRadius(h01, rc, reach, windFactor, s);
    }
}
