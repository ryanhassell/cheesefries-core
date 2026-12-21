package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeasonWindowLightTests {
    private static double direct(int photo, double lat) {
        double centre = SeasonLaws.SHORTEN_FROM
                + (photo - 0.5) / SeasonLocal.PHOTO_BUCKETS * (SeasonLaws.RESET_PHASE - SeasonLaws.SHORTEN_FROM);
        double degrees = SeasonLaws.latDeg(lat);
        return SeasonLaws.photoperiodPd(SeasonLaws.wSeas(degrees), SeasonLaws.dayLengthHoursAtPhase(degrees, centre));
    }

    private static void check(int photo, double lat) {
        assertEquals(Double.doubleToRawLongBits(direct(photo, lat)),
                Double.doubleToRawLongBits(SeasonLocal.pdAtBucket(photo, lat)),
                () -> "photo " + photo + ", latitude " + lat);
    }

    @Test void everySignedWireLatitudeAndTheAdjacentDoublesKeepTheirExactLight() {
        for (int photo = 1; photo <= SeasonLocal.PHOTO_BUCKETS; photo++) {
            for (int code = -128; code <= 127; code++) {
                double lat = code / 127.0;
                check(photo, lat);
                check(photo, Math.nextDown(lat));
                check(photo, Math.nextUp(lat));
            }
        }
    }

    @Test void generalCallersKeepFullPrecisionOutsideTheWireDomain() {
        for (int photo : new int[]{-1, 0, 1, 4, 8, 9})
            for (double lat : new double[]{0, -0.0, .123456789, -.356, .9987, -1.25, 1.25, Double.POSITIVE_INFINITY})
                check(photo, lat);
    }

    @Test void aNewWindowCannotReuseAnotherHemisphereOrSeasonsLight() {
        for (int code : new int[]{1, -56, 95, -127, 56, 1}) {
            double lat = code / 127.0;
            for (int photo = 1; photo <= SeasonLocal.PHOTO_BUCKETS; photo++) {
                var c = new SeasonLocal.Cell(10, 4, 2, 11, 8, 4, false, false, true, false,
                        true, photo, SeasonLaws.TEMPERATE, lat, 72);
                var w = new SeasonWindow(16384, 256, false, 128, 128, 1, 1, photo * 24000L, new SeasonLocal.Cell[]{c});
                double pd = direct(photo, lat);
                for (int y : new int[]{-32, 72, 100, 240}) {
                    double tw = c.tWeek() + SeasonLocal.LAPSE_C_PER_BLOCK * (c.hCell() - y);
                    double expected = SeasonLocal.clamp(c.s() + SeasonLaws.senescenceTarget(pd, tw)
                            - SeasonLaws.senescenceTarget(pd, c.tWeek()), 0, SeasonLaws.S_MAX);
                    assertEquals(expected, w.sample(32, y, 32).s());
                }
            }
        }
    }
}
