package org.realisticworldgen.planet;

/** The transition from a channel's existing bed section to its unchanged bank rim. */
public final class RiverBankSection {
    private RiverBankSection() {}

    // Fractions of the channel half-width, bounded inside the existing envelope. These are procedural
    // shape limits: the inner shelf can start at .54; even a strong outer cut bank starts by .84.
    private static final double SHELF_SPREAD=.18,CUT_BANK_DELAY=.12;

    /**
     * The original bed-to-rim weight, with a sediment-fed inner shelf and a steeper outer bank on bends.
     * {@code bend} uses RiverNetwork.bendSide's sign: negative on the inner bank, positive on the outer.
     * {@code gate} is the section's existing 0..1 point-bar gate; {@code sedimentShare} is the continuous
     * 0..1 aggradation share already used by valley-floor deposition. A sediment-starved inner bank keeps
     * the original transition. Outer-bank scour follows bend strength independently of that supply.
     *
     * The existing bed, thalweg and point bars are not changed. The half-width and rim endpoint stay
     * fixed, so containment and the outside bank still meet at nearest=1. There is no influence within
     * half a channel half-width of the centreline. Pass enabled=false for falls and braided sections;
     * these and a zero bend/gate return the old expression exactly.
     */
    public static double rimBlend(double nearest,double bend,double gate,double sedimentShare,boolean enabled) {
        double original=Noise.smooth(Noise.clamp((nearest-.72)/.28,0,1));
        if(!enabled||bend==0||!(gate>0))return original;
        // Quintic activation gives both sides the same value, slope and curvature at an inflection.
        double strength=Noise.smooth(Noise.clamp(Math.abs(bend)*Noise.clamp(gate,0,1),0,1));
        double shift=bend<0?-SHELF_SPREAD*strength*Noise.clamp(sedimentShare,0,1):CUT_BANK_DELAY*strength;
        if(shift==0)return original;
        double start=.72+shift;
        return Noise.smooth(Noise.clamp((nearest-start)/(1-start),0,1));
    }
}
