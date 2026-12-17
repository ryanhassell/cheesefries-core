package org.realisticworldgen.planet.riverform;

public enum Label {
    BRAIDED, ISLAND_BRAIDED, ANASTOMOSED, ANABRANCHING, WANDERING, ALTERNATING_BARS,
    STRAIGHT, SINUOUS, MEANDERING, TORTUOUS;

    /** Planned arms (anabranching, anastomosed): the belt reserves room for islands. */
    public boolean armed() {
        return this == ANABRANCHING || this == ANASTOMOSED;
    }

    /** Braided and alternating-bar reaches do not meander: their belt is the small fixed class cap. */
    public boolean bedForm() {
        return this == BRAIDED || this == ISLAND_BRAIDED || this == ALTERNATING_BARS;
    }
}
