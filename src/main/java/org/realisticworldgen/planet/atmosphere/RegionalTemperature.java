package org.realisticworldgen.planet.atmosphere;

/** Temperature tendencies in degrees C. No new random clock or persisted state.
 * Air carries these departures between cells and the ocean integrates them across days. */
final class RegionalTemperature {
    private RegionalTemperature() {}

    // Positive z points south. A north wind imports colder air in the northern
    // hemisphere and warmer air in the southern. Taper this across the ITCZ.
    static double poleward(double lat, double south) {
        return Math.clamp(lat * 3, -1, 1) * Math.clamp(south / 5, -1, 1);
    }

    // Settled, dry continental air warms under persistent ridging. A frontal
    // passage with pole-to-equator flow favours a cold surge. Use the same
    // pressure, sky, soil and transport that drive this step's water budget.
    static double anomaly(double lat, double south, double low, double front,
                          double land, double shade, double soil, double summer) {
        double warm = poleward(lat, south);
        double ridge = AtmosMath.smooth((-low - .10) / .48);
        double blocked = ridge * (1 - shade) * (1 - .65 * soil) * (1 - front);
        double surge = Math.max(0, -warm) * (.4 + .6 * front);
        double season = Math.clamp(lat * 3, -1, 1) * summer;
        return (.27 + .73 * land) * (3.2 * warm + (5.2 + 2.3 * season) * blocked
                - (5.6 - 1.8 * season) * surge - 2.2 * front - low);
    }
}
