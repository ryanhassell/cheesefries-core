package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds quantised {@link WeatherFrame}s cell by cell for the sampler and flash tests (T22): every field is written with
 * the wire scale of {@link FrameQuantizer}, so a test states game values and reads them back through the sampler.
 */
final class SamplerTestFrames {
    private SamplerTestFrames() {}

    /** A square grid of {@code n × n} cells being filled. Defaults: a mild, clear, calm 15 °C day at sea level. */
    static final class Grid {
        final int n;
        final double cellWidth;
        final byte[] g;
        final List<CellRec> cells = new ArrayList<>();
        final List<SysRec> systems = new ArrayList<>();
        PlanetConfig.Topology topology = PlanetConfig.Topology.BOUNDED;
        float sunFrac = 0.25f;

        Grid(int n, double cellWidth) {
            this.n = n;
            this.cellWidth = cellWidth;
            this.g = new byte[n * n * WeatherFrame.CELL_BYTES];
            all(WeatherFrame.Field.RAIN_FRAC, 1);
            all(WeatherFrame.Field.T_SURF, 15);
            all(WeatherFrame.Field.RH, 0.6);
            all(WeatherFrame.Field.H_MEAN_Y, 63);
            all(WeatherFrame.Field.LCL, CloudGeometry.lclBlocks(15, 0.6));
            all(WeatherFrame.Field.EL, CloudGeometry.Z_UPPER);
            all(WeatherFrame.Field.T_DAY, 15);
        }

        /** Block x of the centre of grid column {@code gx}. */
        double blockX(double gx) {
            return (gx + 0.5) * cellWidth - n * cellWidth / 2;
        }

        Grid all(WeatherFrame.Field f, double v) {
            for (int i = 0; i < n * n; i++) set(i, f, v);
            return this;
        }

        Grid set(int gx, int gz, WeatherFrame.Field f, double v) {
            return set(gz * n + gx, f, v);
        }

        Grid set(int cell, WeatherFrame.Field f, double v) {
            int o = cell * WeatherFrame.CELL_BYTES + f.offset;
            FrameQuantizer.Tally t = new FrameQuantizer.Tally();
            switch (f) {
                case CLOUD_LOW, CLOUD_HIGH, CLOUD_MID, RAIN_FRAC, RH -> g[o] = (byte) FrameQuantizer.cover(v, t);
                case CLOUD_WATER -> g[o] = (byte) FrameQuantizer.logCode(v, FrameQuantizer.WATER_X0, t);
                case PRECIP -> g[o] = (byte) FrameQuantizer.logCode(v, FrameQuantizer.RATE_X0, t);
                case FLAGS, LOW_TYPE -> g[o] = (byte) (int) v;
                case WIND_X, WIND_Z -> g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.WIND_STEP, -128, 127, t);
                // Ts is carried as its deviation from the cell's day mean (T29s2): encoded against the day byte set now.
                case T_SURF -> g[o] = (byte) FrameQuantizer.tsCode(v, g[cell * WeatherFrame.CELL_BYTES
                        + WeatherFrame.Field.T_DAY.offset], t);
                case CAPE -> g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.CAPE_STEP, 0, 255, t);
                case P_PRIME -> g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.PPRIME_STEP, -128, 127, t);
                case H_MEAN_Y -> {
                    int h = FrameQuantizer.scaled(v, 1.0, -32_768, 32_767, t);
                    g[o] = (byte) (h >> 8);
                    g[o + 1] = (byte) h;
                }
                case LCL -> g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.LCL_STEP, 0, 255, t);
                case EL -> g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.EL_STEP, 0, 255, t);
                case T_DAY -> {
                    // Keep the cell's surface temperature where it was: it is stored relative to the day mean.
                    int base = cell * WeatherFrame.CELL_BYTES;
                    double ts = FrameQuantizer.tsValue(g[base + WeatherFrame.Field.T_SURF.offset], g[o]);
                    g[o] = (byte) FrameQuantizer.scaled(v, FrameQuantizer.TDAY_STEP, -128, 127, t);
                    g[base + WeatherFrame.Field.T_SURF.offset] = (byte) FrameQuantizer.tsCode(ts, g[o], t);
                }
            }
            return this;
        }

        Grid cell(ConvectiveCell c, double coreRate) {
            cells.add(FrameQuantizer.cellRecord(c, coreRate, new FrameQuantizer.Tally()));
            return this;
        }

        Grid system(SynopticSystem s) {
            systems.add(FrameQuantizer.systemRecord(s, new FrameQuantizer.Tally()));
            return this;
        }

        WeatherFrame frame(long step, long sourceId) {
            CellRec[] cs = cells.toArray(new CellRec[0]);
            java.util.Arrays.sort(cs, java.util.Comparator.comparingLong(c -> c.idLow() & 0xFFFF_FFFFL));
            return new WeatherFrame(step, step * AtmosState.STEP_TICKS, sourceId, 0, 0, n, n, n, n, cellWidth, topology,
                    0, 0.3f, sunFrac, g, cs, systems.toArray(new SysRec[0]), 0);
        }
    }

    /** A mature thunderstorm cell. */
    static ConvectiveCell storm(long id, double x, double z, double vx, double vz) {
        ConvectiveCell c = new ConvectiveCell();
        c.id = id;
        c.x = x;
        c.z = z;
        c.vx = vx;
        c.vz = vz;
        c.r = 1_200;
        c.rTarget = 1_200;
        c.w = 20;
        c.age = 6_000;
        c.life = 15_000;
        c.ro = 2_500;
        c.ringStrength = 16;
        c.cpool = 4;
        c.flashPerMin = 6;
        c.hailMm = 14;
        c.lobePhase = 0.7;
        c.kind = ConvectiveCell.Kind.THUNDER;
        c.stage = ConvectiveCell.Stage.MATURE;
        c.baseY = 95;
        c.topY = 520;
        c.elY = 520;
        return c;
    }

    /** Every public float field of a sample, by name, in declaration order. */
    static List<Field> floatFields() {
        List<Field> out = new ArrayList<>();
        for (Field f : WeatherSample.class.getFields()) {
            if (f.getType() == float.class) out.add(f);
        }
        return out;
    }

    static float get(Field f, WeatherSample s) {
        try {
            return f.getFloat(s);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    /** Every public float field of a sample is finite. */
    static String firstNonFinite(WeatherSample s) {
        for (Field f : floatFields()) {
            if (!Float.isFinite(get(f, s))) return f.getName() + "=" + get(f, s);
        }
        return null;
    }
}
