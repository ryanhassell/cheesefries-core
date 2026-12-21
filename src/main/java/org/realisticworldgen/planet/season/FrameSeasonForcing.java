package org.realisticworldgen.planet.season;

/**
 * SN-7a: the forcing of the wave-B default on planes (SEASONS 4.1): the climatology plus what the live atmosphere's latest
 * published frames say at each cell. Per slice and cell, sampled ONCE when the slice is built (one frame sample per land
 * cell, off the server thread):
 *
 * <ul>
 *   <li>{@code T} = the climatology's slice mean + the frame's surface temperature anomaly
 *       ({@code SurfaceTemperatureAnomaly}: the weather's departure from the climatology; the day-mean and the diurnal
 *       wave cancel), so a cold snap, a warm autumn and coastal lag show in the field;</li>
 *   <li>{@code P} = the frame's precipitation rate times the slice length (an instantaneous approximation);</li>
 *   <li>{@code cloudLow} and {@code wind} from the frame (they decide whether a clear calm night makes hoar frost);</li>
 *   <li>{@code sun}, the diurnal slope and the coldest-hour position stay the climatology's: the sun is not weather.</li>
 * </ul>
 *
 * <p>With no frame ({@link FrameSource#available()} false, atmosphere off or not ready, a cube level) the slice IS the
 * climatology's. A cell the frame does not hold, or holds a non-finite value for, takes the climatology's values for that
 * cell alone, so a NaN never reaches the field. The class is pure: the frame access is a {@link FrameSource} the server
 * adapter implements over {@code SeasonFrameSampler}. The frame values are copied into arrays here, so the slice never
 * reads a frame again and cannot see a frame change under it.
 */
public final class FrameSeasonForcing implements SeasonForcing {
    /** The largest anomaly (C) taken at face value; a bigger one is a decode bug and counts as "no data" for the cell. */
    public static final double MAX_ANOMALY_C = 60;

    /** One cell's frame values: anomaly C, precipitation mm per weather tick (rain and snow), low cloud 0..1, wind m/s. */
    public record Sample(double anomalyC, double precipMmPerTick, double lowCloud, double windMs) {
        boolean usable() {
            return Double.isFinite(anomalyC) && Math.abs(anomalyC) <= MAX_ANOMALY_C && Double.isFinite(precipMmPerTick)
                    && Double.isFinite(lowCloud) && Double.isFinite(windMs);
        }
    }

    /** Where the frame values come from. */
    public interface FrameSource {
        /** False when no usable frame exists at all (no atmosphere, not ready, failed): every slice is the climatology. */
        boolean available();

        /** The sample at a land cell for a weather tick, or null where the frame holds nothing for the cell. */
        Sample sample(int cell, long weatherTick);
    }

    private final SeasonForcing climatology;
    private final int cells;
    private final FrameSource source;

    public FrameSeasonForcing(SeasonForcing climatology, int cells, FrameSource source) {
        if (climatology == null || source == null || cells < 0) throw new IllegalArgumentException("frame forcing inputs");
        this.climatology = climatology;
        this.cells = cells;
        this.source = source;
    }

    /** How many cells of the last built slice took the frame (the rest the climatology): a diagnostic for the log line. */
    private volatile int lastFrameCells;

    public int lastFrameCells() {
        return lastFrameCells;
    }

    @Override
    public Slice slice(long fromTick, long toTick) {
        Slice base = climatology.slice(fromTick, toTick);
        if (!source.available()) {
            lastFrameCells = 0;
            return base;
        }
        float[] anomaly = new float[cells], precip = new float[cells], cloud = new float[cells], wind = new float[cells];
        boolean[] frame = new boolean[cells];
        double ticks = toTick - fromTick;
        int used = 0;
        for (int i = 0; i < cells; i++) {
            Sample s = source.sample(i, toTick);
            if (s == null || !s.usable()) continue;
            frame[i] = true;
            used++;
            anomaly[i] = (float) s.anomalyC();
            precip[i] = (float) (Math.max(0, s.precipMmPerTick()) * ticks);
            cloud[i] = (float) Math.clamp(s.lowCloud(), 0, 1);
            wind[i] = (float) Math.max(0, s.windMs());
        }
        lastFrameCells = used;
        return used == 0 ? base : new FrameSlice(base, frame, anomaly, precip, cloud, wind);
    }

    private static final class FrameSlice implements Slice {
        private final Slice base;
        private final boolean[] frame;
        private final float[] anomaly, precip, cloud, wind;

        FrameSlice(Slice base, boolean[] frame, float[] anomaly, float[] precip, float[] cloud, float[] wind) {
            this.base = base;
            this.frame = frame;
            this.anomaly = anomaly;
            this.precip = precip;
            this.cloud = cloud;
            this.wind = wind;
        }

        @Override public long fromTick() { return base.fromTick(); }
        @Override public long toTick() { return base.toTick(); }
        @Override public long seasonFrom() { return base.seasonFrom(); }
        @Override public long seasonTo() { return base.seasonTo(); }
        @Override public double temperature(int c) { return base.temperature(c) + (frame[c] ? anomaly[c] : 0); }
        @Override public double precipitationMm(int c) { return frame[c] ? precip[c] : base.precipitationMm(c); }
        @Override public double slopeCPerDay(int c) { return base.slopeCPerDay(c); }
        @Override public double coldPosition() { return base.coldPosition(); }
        @Override public long seasonAtCold() { return base.seasonAtCold(); }
        @Override public double minimumC(int c, double amplitude) { return base.minimumC(c, amplitude) + (frame[c] ? anomaly[c] : 0); }
        @Override public double meanSun(int c) { return base.meanSun(c); }
        @Override public double cloudLow(int c) { return frame[c] ? cloud[c] : base.cloudLow(c); }
        @Override public double wind(int c) { return frame[c] ? wind[c] : base.wind(c); }
        @Override public double sweMm(int c) { return base.sweMm(c); }
        @Override public boolean endsAtNight() { return base.endsAtNight(); }
    }
}
