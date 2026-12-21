package org.realisticworldgen.planet.season;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeasonCodecIntegrityTests {
    private static final long MODEL = 847, CURSOR = 24000;
    private static final int HEADER = 32;
    private static SeasonField.Climate climate(int cells) {
        return new SeasonField.Climate() {
            public int cells() { return cells; }
            public double seasonLatitude(int i) { return .5; }
            public double annualRainMm(int i) { return 760; }
            public double dailyMeanC(int i, long tick) { return 23; }
        };
    }

    private static byte[] winter(int cells) {
        var f = new SeasonField(climate(cells));
        for (int i = 0; i < cells; i++) f.setState(i, -12, -9, 2, 18, .9, .5, 48, 1, 0, 3, 0);
        return SeasonFieldCodec.encode(f, MODEL, CURSOR);
    }

    // A correct envelope is necessary to exercise the inner stream, independent of its outer CRC.
    private static byte[] envelope(byte[] data, int cells) {
        var bytes = ByteBuffer.wrap(data);
        bytes.putInt(24, cells);
        bytes.putInt(28, data.length - HEADER - 4);
        var crc = new CRC32();
        crc.update(data, 0, data.length - 4);
        bytes.putInt(data.length - 4, (int) crc.getValue());
        return data;
    }

    private static void rejectedWithoutCommit(byte[] data) {
        var target = new SeasonField(climate(1));
        var before = SeasonFieldCodec.encode(target, MODEL, CURSOR);
        var input = data.clone();
        var result = SeasonFieldCodec.decodeInto(data, target, MODEL);
        assertAll(() -> assertFalse(result.ok()),
                () -> assertFalse(result.problem().isBlank()),
                () -> assertArrayEquals(input, data),
                () -> assertArrayEquals(before, SeasonFieldCodec.encode(target, MODEL, CURSOR)));
    }

    @Test void completeArraysWithoutTheZlibTrailerAreNotACompleteSnapshot() {
        var valid = winter(1);
        rejectedWithoutCommit(envelope(Arrays.copyOf(valid, valid.length - 1), 1));
    }

    @Test void unreadCompressedSuffixCannotBeIgnored() {
        var valid = winter(1);
        for (int extra : new int[]{1, 1024}) {
            var longer = Arrays.copyOf(valid, valid.length + extra);
            Arrays.fill(longer, valid.length - 4, longer.length - 4, (byte) 17);
            rejectedWithoutCommit(envelope(longer, 1));
        }
    }

    @Test void extraInflatedCellCannotShiftTheOtherFields() {
        rejectedWithoutCommit(envelope(winter(2), 1));
    }

    @Test void mismatchedBodyCannotInstallWinterIceAtAWarmSite() {
        var site = climate(1);
        var field = new SeasonField(site);
        var forcing = new ClimatologySeasonForcing(site);
        var init = SeasonStepper.initialise(field, envelope(winter(2), 1), MODEL, forcing, CURSOR);
        var fresh = field.twin();
        fresh.spinUp(forcing, CURSOR);
        assertAll(() -> assertEquals(SeasonStepper.Origin.SPUN_UP, init.origin()),
                () -> assertFalse(init.warning().isEmpty()),
                () -> assertEquals(0, field.ice(0)),
                () -> assertEquals(1, CropSeason.growthChance(field.tDay(0))),
                () -> assertArrayEquals(SeasonFieldCodec.encode(fresh, MODEL, CURSOR),
                        SeasonFieldCodec.encode(field, MODEL, init.cursor())));
    }

    @Test void validSeasonSnapshotsStillRoundTripAndKeepWinter() {
        for (int n : new int[]{0, 1, 7, 65}) {
            var encoded = winter(n);
            var target = new SeasonField(climate(n));
            var result = SeasonFieldCodec.decodeInto(encoded, target, MODEL);
            assertTrue(result.ok(), result.problem());
            assertEquals(CURSOR, result.cursor());
            assertArrayEquals(encoded, SeasonFieldCodec.encode(target, MODEL, result.cursor()));
            if (n > 0) {
                assertEquals(48, target.ice(0));
                assertEquals(0, CropSeason.growthChance(target.tDay(0)));
            }
        }
    }

    @Test void validMultiBufferFieldAndExistingCrcGuardRemainIntact() {
        var source = new SeasonField(climate(256));
        for (int i = 0; i < 256; i++) {
            source.setState(i, i / 8.0 - 16, i / 13.0, i, i / 7.0, i / 255.0, .3, 255 - i, .5, 0, .01, i & 7);
        }
        var bytes = SeasonFieldCodec.encode(source, MODEL, -1200);
        assertTrue(bytes.length > 1024);
        var target = source.twin();
        var ok = SeasonFieldCodec.decodeInto(bytes, target, MODEL);
        assertTrue(ok.ok(), ok.problem());
        assertEquals(-1200, ok.cursor());
        assertArrayEquals(bytes, SeasonFieldCodec.encode(target, MODEL, ok.cursor()));

        var damaged = bytes.clone();
        damaged[HEADER + 3] ^= 1;
        assertFalse(SeasonFieldCodec.decodeInto(damaged, target, MODEL).ok());
        assertArrayEquals(bytes, SeasonFieldCodec.encode(target, MODEL, ok.cursor()));
    }
}
