package org.realisticworldgen.atlas;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapRasterTransferTests {
    @Test void legacyResultsRemainIndependentAndWrongSizeIsNeverReused() {
        var camera = MapRaster.Camera.of(new MapCamera(MapProjection.bounded(16384)),
                63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        var empty = new MapRaster.Scene(List.of(), List.of());
        int[] first = MapRaster.render(256, camera, empty);
        int[] prior = first.clone();
        assertNotSame(first, MapRaster.render(256, camera, empty));
        int[] second = MapRaster.render(512, camera, empty, first);
        assertNotSame(first, second);
        assertEquals(512 * 512, second.length);
        assertArrayEquals(prior, first);
        Arrays.fill(second, 0x12345678);
        assertSame(second, MapRaster.renderPlanet(512, camera, empty, second));
        assertArrayEquals(MapRaster.renderPlanet(512, camera, empty), second);
    }

    @Test void aReusableTargetCannotBypassTheSurveyLimit() {
        var camera = MapRaster.Camera.of(new MapCamera(MapProjection.wrapped(16384)),
                63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        var large = new MapRaster.Scene(java.util.Collections.nCopies(AtlasStore.MAX_POINTS + 1, null), List.of());
        assertThrows(IllegalArgumentException.class, () -> MapRaster.render(256, camera, large, new int[256 * 256]));
    }
}
