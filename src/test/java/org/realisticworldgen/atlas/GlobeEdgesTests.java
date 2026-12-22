package org.realisticworldgen.atlas;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CubeProjection;
import org.realisticworldgen.planet.Vec3;

import static org.junit.jupiter.api.Assertions.*;

class GlobeEdgesTests {
    private static final int SIDE = 16384, SEA = 63;
    private static final double RAY_EPS = 2e-7;

    private static void sameRay(Vec3 expected, Vec3 actual) {
        var a = expected.normalized();
        var b = actual.normalized();
        assertEquals(a.x(), b.x(), RAY_EPS);
        assertEquals(a.y(), b.y(), RAY_EPS);
        assertEquals(a.z(), b.z(), RAY_EPS);
    }

    @Test void equatorAndPrimeMeridianAdvanceAtConstantSpacingRightToTheFold() {
        // On the +Z face, 45 degrees spans exactly one cube half-width.
        // The previous radial mapping placed the halfway mark at tan(22.5 degrees).
        for (int i = -32; i <= 32; i++) {
            double t = i / 32.;
            var east = MapProjection.cube(t * SIDE / 8, 0, SIDE, 0);
            var south = MapProjection.cube(0, t * SIDE / 4, SIDE, 0);
            assertEquals(t, east.x(), RAY_EPS);
            assertEquals(-t, south.y(), RAY_EPS);
            assertEquals(1, east.z(), RAY_EPS);
            assertEquals(1, south.z(), RAY_EPS);
        }
    }

    @Test void everyFaceUsesEquiangularCoordinatesIncludingEdgesAndCorners() {
        double[] values = {-1, -.999, -.73, -.5, 0, .32, .75, .999, 1};
        for (int face = 0; face < 6; face++) {
            for (double u : values) for (double v : values) {
                var display = CubeProjection.direction(face, u, v);
                var expected = CubeProjection.direction(face, Math.tan(u * Math.PI / 4), Math.tan(v * Math.PI / 4));
                sameRay(expected, MapProjection.geographic(display));
                sameRay(expected, MapProjection.geographic(display.scale(1.17)));
                var world = MapProjection.world(display, SIDE);
                sameRay(display, MapProjection.direction(world[0], world[1], SIDE));
            }
        }
    }

    @Test void crossingEveryFoldKeepsTheSameGeographyFromEitherSide() {
        for (int face = 0; face < 6; face++) for (int sign : new int[]{-1, 1}) {
            for (double t : new double[]{-1, -.6, 0, .6, 1}) for (boolean vertical : new boolean[]{false, true}) {
                var edge = CubeProjection.direction(face, vertical ? sign : t, vertical ? t : sign);
                var onEdge = MapProjection.geographic(edge).normalized();
                for (double d : new double[]{-1e-6, 1e-6}) {
                    double across = sign * (1 + d);
                    var point = CubeProjection.direction(face, vertical ? across : t, vertical ? t : across);
                    var offset = MapProjection.geographic(point).normalized().subtract(onEdge);
                    assertTrue(offset.dot(offset) < 1e-11, "jump across face " + face);
                }
            }
        }
    }

    @Test void worldCoordinatesSurviveRoundTripsAtBothSidesOfTheBackMeridianAndNearThePoles() {
        for (var surface : List.of(MapProjection.bounded(SIDE), MapProjection.wrapped(SIDE))) {
            for (double x : new double[]{-8191.75, -6144, -2048.25, -2048, -2047.75, 0, 2048, 8191.75}) {
                for (double z : new double[]{-8191, -4096, -2730, 0, 3111, 4096, 8191}) {
                    var display = surface.direction(x, z);
                    assertEquals(1, display.dot(display), 1e-10);
                    double[] world = surface.world(display.scale(1.09));
                    assertEquals(x, world[0], .002);
                    assertEquals(z, world[1], .002);
                }
            }
        }
    }

    @Test void thePaintedBandsPicksAndPinsAgreeAcrossTheFrontFace() {
        // Eight alternating land and sea bands each occupy 1/32 of the world.
        int n = 128, size = 401;
        byte[] land = new byte[n * n];
        short[] height = new short[land.length];
        for (int i = 0; i < land.length; i++) {
            land[i] = (byte) ((i % n / 4) & 1);
            height[i] = (short) (SEA + (land[i] == 0 ? -32 : 18));
        }
        var chart = new GlobeChart(SIDE, SEA, false, n, land, height, List.of());
        var style = MapStyle.defaults().withRelief(0).withOverlays(false, false, false);
        var cam = new MapRaster.Camera(false, 0, 0, 1, 0, 0, SIDE, SIDE, SEA,
                MapRaster.Layer.RELIEF, style, 2, MapProjection.bounded(SIDE));
        int[] image = MapRaster.renderGlobe(size, cam, new MapRaster.Scene(List.of(), List.of()), null, chart);
        double scale = size * MapCamera.GLOBE_SCALE;
        for (int j = -16; j < 16; j++) {
            int col = (int) Math.floor(size * .5 + scale * (j + .5) / 16);
            double t = (col + .5 - size * .5) / scale;
            int band = (int) Math.floor(16 + t * 4);
            int color = (band & 1) == 0 ? GlobePaint.pigment(0, -32) : GlobePaint.pigment(1, 18);
            assertEquals(color, image[size / 2 * size + col], "chart column " + col);
            double x = t * SIDE / 8;
            var pick = MapRaster.unproject(size, cam, col + .5, size * .5, chart);
            assertNotNull(pick);
            assertEquals(x, pick[0], .002);
            var pin = MapRaster.screen(size, cam, x, 0, SEA, chart);
            assertEquals(col + .5, pin[0], .001);
            assertEquals(1, pin[3]);
        }
    }

    @Test void aNarrowRidgeRisesUnderItsPrintedLongitude() {
        int n = 384;
        byte[] land = new byte[n * n];
        short[] height = new short[land.length];
        for (int i = 0; i < land.length; i++) {
            // The crest at x = 5/64 of the world should be at display x = 5/8.
            boolean crest = i % n >= 219 && i % n < 225;
            land[i] = (byte) (crest ? 6 : 1);
            height[i] = (short) (SEA + (crest ? 300 : 10));
        }
        var terrain = GlobeRelief.of(new GlobeChart(SIDE, SEA, false, n, land, height, List.of()), 1);
        assertTrue(terrain.point(new Vec3(.625, 0, 1)).z() > 1.05);
        assertEquals(1, terrain.point(new Vec3(.53125, 0, 1)).z(), RAY_EPS);
    }

    @Test void aRealCubeLayoutRetainsItsNativeFaceCoordinates() {
        var surface = MapProjection.cube(SIDE, new MapProjection.CubeLayout() {
            public CubeProjection.FacePoint locate(double x, double z) {
                return new CubeProjection.FacePoint(4, x, z);
            }
            public double[] block(CubeProjection.FacePoint p) {return new double[]{p.u(), p.v()};}
        });
        var nativeRay = new Vec3(.5, .75, 1);
        sameRay(nativeRay, surface.direction(.5, -.75));
        assertArrayEquals(new double[]{.5, -.75}, surface.world(nativeRay), 1e-12);
    }
}
