package org.realisticworldgen.planet.atmosphere;

import static org.realisticworldgen.planet.atmosphere.AtmosMath.smooth;

/** Cloud-only projection of the live Holland vortex, shared by the coarse sky and sub-cell samples. */
final class TropicalClouds {
    private TropicalClouds() {}

    private static final double EDGE = 6.3; // end of the rainband envelope, in radii of maximum wind

    /** Uses the rain profile already evaluated by the sampler. The caller opens the eye after merging decks. */
    static void add(VortexView v, double dx, double dz, double r, double rainShape, double eye, VortexField.Acc a) {
        double q = r / v.radius;
        if (!(q < EDGE) || !(v.vmax > 0) || !(v.presence > 0)) return;

        // Remove the diffuse precipitation shield to recover the eyewall and moving band crests.
        double lift = Math.max(0, rainShape - 0.15 * (1 - smooth((q - 4.5) / 1.5)));
        double wall = smooth(lift) * (1 - smooth((q - 1.25) / 0.45));
        double band = Math.min(1, lift / 0.35) * smooth((q - 1.55) / 0.45);
        double strength = v.presence * smooth(v.vmax / 40.0);

        // Translation reinforces tangential wind on one flank. Spread the high canopy
        // downtrack, and let the weaker flank break up earlier between the rainbands.
        double norm = Math.max(1, r) * StrictMath.sqrt(36 + v.carryX * v.carryX + v.carryZ * v.carryZ);
        double along = (dx * v.carryX + dz * v.carryZ) / norm;
        double flank = v.sense * (dz * v.carryX - dx * v.carryZ) / norm;
        double core = 1 - smooth((q - 1.12) / (2.1 + 0.6 * flank));
        double plume = 1 - smooth((q - 1.4) / (4.0 + 0.9 * along));
        double ridge = band * (0.82 + 0.18 * flank);
        double low = Math.min(1, 0.42 * core + 0.58 * wall + 0.86 * ridge);
        double mid = Math.min(1, 0.63 * core + 0.35 * wall + 0.72 * ridge + 0.08 * plume);
        double high = Math.min(1, 0.60 * core + 0.38 * plume + 0.54 * ridge + 0.12 * wall);
        a.low = Math.max(a.low, strength * low);
        a.mid = Math.max(a.mid, strength * mid);
        a.high = Math.max(a.high, strength * high);
        double cover = strength * Math.max(low, Math.max(mid, high)) * (1 - 0.95 * eye);
        a.cover = Math.max(a.cover, cover);
        a.optical += 5 * cover;
    }

    /** One bounded stencil per storm after advection. No whole-grid pass or per-cell objects. */
    static void project(AtmosState state, AtmosTopology topo, AtmosDiagnostics d) {
        if (d == null || state.cyclones.isEmpty()) return;
        var v = new VortexView();
        var a = new VortexField.Acc();
        int n = topo.grid().n();
        for (var c : state.cyclones) {
            if (!AtmosState.finite(c) || !(c.rmw > 0 && c.vmax > 0)) continue;
            v.id = Integer.toUnsignedLong((int) c.id);
            v.radius = (float) c.rmw;
            v.eyeRadius = (float) HollandProfile.eyeRadius(c.vmax, c.rmw);
            v.vmax = (float) c.vmax;
            v.phase = c.phi;
            v.sense = (byte) AtmosTropical.senseOf(c, topo);
            v.carryX = c.vx;
            v.carryZ = c.vz;
            double radius = Math.min(EDGE * v.radius, VortexField.reach(v));
            double span = radius / topo.grid().cellWidth();
            if (topo.wrapped()) span = Math.min(span, n * 0.5);
            double x = topo.gridX(c.x), z = topo.gridZ(c.z);
            int x0 = (int) StrictMath.ceil(x - span), z0 = (int) StrictMath.ceil(z - span);
            int x1 = (int) StrictMath.floor(x + span), z1 = (int) StrictMath.floor(z + span);
            if (topo.wrapped()) {
                x1 = Math.min(x1, x0 + n - 1);
                z1 = Math.min(z1, z0 + n - 1);
            } else {
                x0 = Math.max(x0, 0);
                z0 = Math.max(z0, 0);
                x1 = Math.min(x1, n - 1);
                z1 = Math.min(z1, n - 1);
            }
            for (int iz = z0; iz <= z1; iz++) {
                double dz = topo.blockZ(iz) - c.z;
                for (int ix = x0; ix <= x1; ix++) {
                    double dx = topo.blockX(ix) - c.x;
                    double r = StrictMath.sqrt(dx * dx + dz * dz);
                    if (r >= radius) continue;
                    int i = topo.cellOrMinusOne(ix, iz);
                    double eye = VortexField.eyeClearAt(v, r);
                    a.clear();
                    add(v, dx, dz, r, VortexField.stc(v, dx, dz, r), eye, a);
                    d.cloudLow[i] = Math.max(d.cloudLow[i], (float) (a.low * (1 - 0.95 * eye)));
                    d.cloudMid[i] = Math.max(d.cloudMid[i], (float) (a.mid * (1 - 0.7 * eye)));
                    d.cloudHigh[i] = Math.max(d.cloudHigh[i], (float) (a.high * (1 - 0.92 * eye)));
                }
            }
        }
    }
}
