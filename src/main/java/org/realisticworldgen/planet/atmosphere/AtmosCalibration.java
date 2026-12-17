package org.realisticworldgen.planet.atmosphere;

/**
 * The controller's calibration constants (ATMOSPHERE-DESIGN 2.10, task T7). T29 fits the coefficients of the initial
 * log-multiplier {@code lnK0} from the climate descriptors of a cell; until then it returns zero, so the controller starts
 * neutral everywhere.
 *
 * <p>Pure: no imports beyond the package. The arguments are not read yet and no value throws.
 */
public final class AtmosCalibration {
    private AtmosCalibration() {}

    /**
     * Initial controller log-multiplier of one atmos cell. Returns exactly {@code 0.0} for every input until T29 supplies
     * the fitted regression over moisture, temperature, distance to the ocean, mean height and absolute latitude.
     */
    public static double lnK0(double moisture, double tModel, double dOceanBlocks, double hMeanY, double absLat) {
        return 0.0;
    }
}
