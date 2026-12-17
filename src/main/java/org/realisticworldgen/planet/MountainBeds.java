package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.MountainBedLaw;
import org.realisticworldgen.planet.riverform.RiverType;

/**
 * RIVER-TYPES-V2 RT-5: the mountain beds (gorge potholes, step-pool crest lines) read off a REAL planet. The pure decisions are
 * {@link MountainBedLaw}; this class builds the per-reach inputs from the finished planet (the reach's arc, water grade, width and rock
 * hardness; the stem's step crests of {@link RiverNetwork#stepCrests}) once per reach, keeps them in {@link RiverTypes#memo}, and answers
 * for a block column. Everything is a pure function of stored fields, so a fresh and a reloaded planet, and two chunks, agree.
 *
 * <p>No picture and no painter lives here: {@code fabric/GorgeBedPainters} lays the blocks from {@link #read}, and the picture and test
 * tools ask the very same function of the very same columns.
 */
public final class MountainBeds {
    private MountainBeds() {}

    private record PotholeKey(int cell) {}
    private record LineKey(int cell) {}

    /** A reach is sampled about once a block along its arc, at most this many stations. */
    static final int MAX_STATIONS = 385;

    /** The cascade bed's rock field at a column, in [0, 1): coherent value noise over about 3 blocks, so the rock shows between the
     *  boulders in patches (hard-edged clusters) and not as white noise; {@link MountainBedLaw#cascade} calls a column rock below
     *  {@link MountainBedLaw#CASCADE_ROCK}. The painter and the picture tool read this same function. */
    public static double cascadeField(PlanetModel model, int x, int z) {
        double v = Noise.value(model.seed ^ 0x5C4A7E11L, x / 3.0, 0, z / 3.0);
        return Math.max(0, Math.min(.999, .5 + .5 * v));
    }

    /** What the law says at one block column of a reach: blocks of pothole cut, the step line the column lies on (or -1) and its water drop. */
    public record Reading(int cut, int line, int drop) {
        public static final Reading NONE = new Reading(0, -1, 0);
    }

    /** The reach's potholes, cached. Built for any reach (the type decides whether the painter asks). */
    public static MountainBedLaw.Potholes potholes(PlanetModel model, int cell) {
        return model.riverTypes().memo(new PotholeKey(cell), () -> buildPotholes(model, cell));
    }

    /** The reach's step lines, cached. */
    public static MountainBedLaw.StepLines stepLines(PlanetModel model, int cell) {
        return model.riverTypes().memo(new LineKey(cell), () -> MountainBedLaw.stepLines(model.rivers.stepCrests(cell)));
    }

    /** True when some station of the reach is of {@code type} (the cheap gate before a build). */
    public static boolean hasType(PlanetModel model, int cell, RiverType type) {
        var store = model.riverTypes();
        int slot = store.slotOf(cell);
        if (slot < 0) return false;
        for (int k = 0; k < RiverTypes.STATIONS; k++) if (store.station(slot, k) == type) return true;
        return false;
    }

    static MountainBedLaw.Potholes buildPotholes(PlanetModel model, int cell) {
        if (!hasType(model, cell, RiverType.GORGE)) return MountainBedLaw.Potholes.NONE;
        RiverNetwork rivers = model.rivers;
        double length = rivers.reachLength(cell);
        if (!(length >= 8)) return MountainBedLaw.Potholes.NONE;
        int n = (int) Math.max(5, Math.min(MAX_STATIONS, Math.round(length / 2) + 1));
        double[] s = new double[n], z = new double[n], width = new double[n], grade = new double[n];
        for (int k = 0; k < n; k++) {
            double t = k / (double) (n - 1);
            s[k] = t * length;
            z[k] = rivers.grade(cell, t);
            width[k] = Math.max(2, 2 * rivers.width(cell, t, 0));
        }
        int lo = 0, hi = 0;
        for (int i = 0; i < n; i++) {
            double hw = Math.max(8, 2 * width[i]);
            while (lo < i && s[lo] < s[i] - hw) lo++;
            if (hi < i) hi = i;
            while (hi < n - 1 && s[hi] < s[i] + hw) hi++;
            double run = s[hi] - s[lo];
            grade[i] = run <= 1e-6 ? 0 : Math.max(0, (z[lo] - z[hi]) / run);
        }
        return MountainBedLaw.potholes(model.seed, cell, s, grade, width, model.geology.province(cell).hardness);
    }

    /** The law's answer at the block column {@code (x, z)} of the reach {@code at}, for a reach of type {@code type}. */
    public static Reading read(PlanetModel model, RiverTypes.Where at, RiverType type, int x, int z) {
        RiverNetwork rivers = model.rivers;
        double half = rivers.width(at.cell(), at.t(), 0);
        double u = RiverTypes.lateral(model, at.cell(), at.t(), x, z);
        if (Math.abs(u) > half + 1) return Reading.NONE;
        double arc = at.t() * rivers.reachLength(at.cell());
        switch (type) {
            case GORGE -> {
                int cut = potholes(model, at.cell()).cut(arc, u, half);
                return cut == 0 ? Reading.NONE : new Reading(cut, -1, 0);
            }
            case STEP_POOL -> {
                var lines = stepLines(model, at.cell());
                int k = lines.onLine(arc, u, half);
                return k < 0 ? Reading.NONE : new Reading(0, k, lines.drop(k));
            }
            default -> {
                return Reading.NONE;
            }
        }
    }

    /**
     * Blocks of pothole a wet river column is cut, for the chunk generator's layer count (0 unless the column is a river bed of a GORGE
     * reach with a pothole under it). Cheap for every other column: two sample reads, then nothing.
     */
    public static int cut(PlanetModel model, PlanetModel.Sample sample, int x, int z) {
        if (!(sample.channelDistance() < 1) || !Double.isFinite(sample.riverWater())) return 0;
        var at = RiverTypes.where(model, x, z);
        if (at == null || model.riverTypes().at(at.cell(), at.t()) != RiverType.GORGE) return 0;
        return read(model, at, RiverType.GORGE, x, z).cut();
    }
}
