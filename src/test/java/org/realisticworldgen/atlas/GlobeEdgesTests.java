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

    // Expanded angular polynomial in percent of a face half-width. Use the
    // library tangent and the physical face frames as an independent oracle.
    private static double tangent(double x, double y) {
        double a = x * x, b = y * y;
        double base = -22 + 9*a + 13*a*a + b*(40 - 46*a + 6*a*a) + 2*b*b*(1-a);
        double delta = x*b*(base/100 + (Math.sqrt(2)-1.2)*Math.pow(1-a,25));
        double shoulder = 6670 + 7455*a - 10834*b + 1075*a*a - 14761*a*b + 4253*b*b;
        delta += x*a*(1-a)*b*b*b*(1-b)*shoulder/10000;
        return Math.tan((x + delta) * Math.PI / 4);
    }

    @Test void everyFaceUsesTheSameCorrectionIncludingEdgesAndCorners() {
        double[] values = {-1, -.999, -.73, -.5, 0, .32, .75, .999, 1};
        for (int face = 0; face < 6; face++) {
            for (double u : values) for (double v : values) {
                var display = CubeProjection.direction(face, u, v);
                var expected = CubeProjection.direction(face, tangent(u, v), tangent(v, u));
                sameRay(expected, MapProjection.geographic(display));
                sameRay(expected, MapProjection.geographic(display.scale(1.17)));
                var world = MapProjection.world(display, SIDE);
                sameRay(display, MapProjection.direction(world[0], world[1], SIDE));
            }
        }
    }

    @Test void transverseSpacingStaysWithinEightPercentAllTheWayToTheFold() {
        // Measure the display height of a fixed geographic latitude increment.
        // At the fold the slope compensates for the full radial scale of sqrt(2).
        double dz = SIDE / 65536.;
        double center = MapProjection.cube(0, -dz, SIDE, 0).y();
        for (int i = -128; i <= 128; i++) {
            double u = i / 128.;
            double h = MapProjection.cube(u * SIDE / 8, -dz, SIDE, 0).y() / center;
            assertTrue(h >= .99999 && h < 1.08, "relative height " + h + " at " + u);
            if (Math.abs(i) == 128) assertEquals(1, h, 1e-7);
        }
    }

    private static Vec3 sphere(double x, double y) {
        return MapProjection.geographic(new Vec3(x, y, 1)).normalized();
    }

    @Test void reducingStretchKeepsAreaAndPrincipalScalesInBounds() {
        // Finite differences inside the face give the solid angle per unit
        // square and the singular values of the map onto a unit sphere.
        int n = 128, highRatio = 0, edge = 0, stretched = 0, corner = 0, stretchedCorner = 0;
        double step = 1e-5, squaredError = 0;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            double x = (i + .5) / n, y = (j + .5) / n;
            var a = sphere(x + step, y).subtract(sphere(x - step, y)).scale(.5 / step);
            var b = sphere(x, y + step).subtract(sphere(x, y - step)).scale(.5 / step);
            double area = a.cross(b).dot(sphere(x, y));
            double relative = area / (Math.PI / 6);
            assertTrue(relative > .85 && relative < 1.18, "local area " + relative);
            squaredError += (relative - 1) * (relative - 1);
            double ratio = (a.dot(a) + b.dot(b) + Math.hypot(a.dot(a) - b.dot(b), 2 * a.dot(b))) / (2 * area);
            assertTrue(ratio < 1.733, "local scale ratio " + ratio);
            if (ratio > 1.45) highRatio++;
            if (Math.max(x, y) > .9) {
                edge++;
                if (ratio > 1.45) stretched++;
            }
            if (Math.min(x, y) > .9) {
                corner++;
                if (ratio > 1.45) stretchedCorner++;
            }
        }
        assertTrue(stretched < .025 * edge, "stretched edge samples " + stretched);
        assertTrue(stretchedCorner < .34 * corner, "stretched corner samples " + stretchedCorner);
        assertTrue(highRatio < .005 * n * n, "excessively skewed samples " + highRatio);
        assertTrue(Math.sqrt(squaredError / (n * n)) < .085);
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

    @Test void southFaceDoesNotShowARearPinOnItsCorner() {
        int size = 384;
        var chart = new GlobeChart(SIDE, SEA, false, 64, new byte[4096], new short[4096], List.of());
        var camera = new MapCamera(MapProjection.bounded(SIDE));
        camera.selectFace(3, false);
        var view = MapRaster.Camera.of(camera, SEA, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        var rear = MapRaster.screen(size, view, -2048, -2816, SEA, chart);
        assertEquals(0, rear[3]);
        var pick = MapRaster.unproject(size, view, rear[0], rear[1], chart);
        assertNotNull(pick);
        assertTrue(pick[1] > 0);
        assertEquals(1, MapRaster.screen(size, view, pick[0], pick[1], SEA, chart)[3]);
        assertNull(MapRaster.unproject(size, view, rear[0] - .001, rear[1], chart));
        var pin = new MapRaster.Marker(-2048, -2816, 0xff00ff00, MapRaster.Marker.Shape.WAYPOINT, 0);
        assertArrayEquals(MapRaster.renderGlobe(size, view, new MapRaster.Scene(List.of(), List.of()), null, chart),
                MapRaster.renderGlobe(size, view, new MapRaster.Scene(List.of(), List.of(pin)), null, chart));
    }

    @Test void aVisibleFoldAnchorSurvivesTheInverseTurnNearThePole() {
        var chart = new GlobeChart(SIDE, SEA, true, 64, new byte[4096], new short[4096], List.of());
        for (double zoom : new double[]{.6, 1, 1.35}) {
            var view = new MapRaster.Camera(false, .55, Math.PI / 2 - .03, zoom, 0, 0, SIDE,
                    SIDE, SEA, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(SIDE));
            var pin = MapRaster.screen(384, view, -6144, -3004, SEA, chart);
            assertEquals(1, pin[3]);
            assertArrayEquals(new double[]{-6144, -3004},
                    MapRaster.unproject(384, view, pin[0], pin[1], chart), 1e-7);
        }
    }

    @Test void aNearlyParallelFaceStillMeetsTheVisibleEdge() {
        int size = 384;
        var chart = new GlobeChart(SIDE, SEA, true, 64, new byte[4096], new short[4096], List.of());
        for (double turn : new double[]{Math.nextDown(1e-12), 1e-12, Math.nextUp(1e-12), 1e-7, 1e-5})
            for (int sign : new int[]{-1, 1}) {
                var view = new MapRaster.Camera(false, sign * turn, 0, 1, 0, 0, SIDE, SIDE,
                        SEA, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(SIDE));
                // Project the known front corner (sign, 0, 1) independently.
                double x = 192 + sign * 103.68 * (Math.cos(turn) + Math.sin(turn));
                double[] expected = {sign * 2048, 0};
                assertArrayEquals(expected, MapRaster.unproject(size, view, x, 192), 1e-6);
                assertArrayEquals(expected, MapRaster.unproject(size, view, x, 192, chart), 1e-6);
                assertNotNull(MapRaster.unproject(size, view, x - sign * .001, 192, chart));
                assertNull(MapRaster.unproject(size, view, x + sign * .001, 192, chart));
                assertEquals(1, MapRaster.screen(size, view, sign * 2048, 0, SEA, chart)[3]);
                assertEquals(0, MapRaster.screen(size, view, sign * 6144, 0, SEA, chart)[3]);
            }
    }

    @Test void bothPolarTangentsKeepTheirFrontAnchor() {
        int size = 384;
        var chart = new GlobeChart(SIDE, SEA, true, 64, new byte[4096], new short[4096], List.of());
        for (double turn : new double[]{1e-12, 1.1e-12, 1e-7, 1e-5}) for (int sign : new int[]{-1, 1}) {
            var view = new MapRaster.Camera(false, 0, sign * (Math.PI / 2 - turn), 1, 0, 0,
                    SIDE, SIDE, SEA, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(SIDE));
            double y = 192 - sign * 103.68 * (Math.cos(turn) + Math.sin(turn));
            var pos = MapRaster.unproject(size, view, 192, y, chart);
            assertNotNull(pos);
            sameRay(new Vec3(0, sign, -1), view.surface().direction(pos[0], pos[1]));
            assertNull(MapRaster.unproject(size, view, 192, y - sign * .001, chart));
        }
    }

    @Test void aCornerAtTwoGrazingFacesKeepsItsThirdFaceIntersection() {
        var chart = new GlobeChart(SIDE, SEA, true, 64, new byte[4096], new short[4096], List.of());
        var point = new Vec3(1, -1, -1);
        for (double turn : new double[]{1e-5, 1e-4}) for (double zoom : new double[]{1, 1.35}) {
            double yaw = -turn, pitch = -Math.PI / 2 + turn;
            var view = new MapRaster.Camera(false, yaw, pitch, zoom, 0, 0,
                    SIDE, SIDE, SEA, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(SIDE));
            var r = MapCamera.rotate(point, yaw, pitch);
            double scale = 256 * .27 * zoom;
            var picked = MapRaster.unproject(256, view, 128 + r.x() * scale, 128 - r.y() * scale, chart);
            assertNotNull(picked);
            sameRay(point, view.surface().direction(picked[0], picked[1]));
        }
    }

    @Test void geographicRetainsAxisOrderAndSignedZeroAtCloudSamples() {
        double[] values = {-1, -.375, -0.0, 0.0, .5, 1};
        for (double x : values) for (double y : values) for (double z : values) {
            double d = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
            if (d == 0) continue;
            Vec3 expected;
            if (Math.abs(y) == d) expected = new Vec3(axis(x/d, z/d), Math.copySign(1, y), axis(z/d, x/d));
            else if (Math.abs(x) == d) expected = new Vec3(Math.copySign(1, x), axis(y/d, z/d), axis(z/d, y/d));
            else expected = new Vec3(axis(x/d, y/d), axis(y/d, x/d), Math.copySign(1, z));
            assertEquals(expected, MapProjection.geographic(x, y, z));
        }
    }

    private static double axis(double a, double b) {
        return MapProjection.geographicAxis(MapProjection.warp(a, b), 1);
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
