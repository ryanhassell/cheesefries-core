package org.realisticworldgen.planet;

import java.util.HashMap;
import java.util.Map;

/**
 * L6 potentials for accepted B5 bodies. Values are dimensionless siting fields,
 * not simulated temperature, pressure, humidity transport, or chemistry.
 */
public final class SteamCaveEnvironment {
    public record Env(long body, double heat, double humidity, double airExchange,
                      double carbonate, double sulfate, double chloride, double silica,
                      double iron, double acidSource, SulfurFlats.Source source) {}

    private final SteamCaves caves;
    private final GeyserBasins geysers;
    private final Map<Long, Env> byBody = new HashMap<>();

    public static SteamCaveEnvironment of(PlanetModel model) {
        var held = model.derived(SteamCaveEnvironment.class);
        return held != null ? held
                : model.derive(SteamCaveEnvironment.class, new SteamCaveEnvironment(model));
    }

    private SteamCaveEnvironment(PlanetModel model) {
        caves = SteamCaves.of(model);
        geysers = GeyserBasins.of(model);
        var chemistry = CaveChemistry.of(model);
        for (var body : caves.bodies()) {
            int bx = (int)Math.floor(body.backX());
            int bz = (int)Math.floor(body.backZ());
            int ground = model.column(bx, bz).top(model.config.seaLevel());
            var c = chemistry.at(body.backX(), body.head(), body.backZ(), body.maxY() - 1, ground);
            byBody.put(body.id(), new Env(body.id(), body.heat(), .92, 0,
                    c.carbonate(), c.sulfate(), c.chloride(), c.silica(), c.iron(),
                    c.acidSource(), body.source()));
        }
    }

    public Env body(SteamCaves.Body body) {
        return byBody.get(body.id());
    }

    public Env at(int x, int y, int z) {
        var body = owner(x, y, z);
        if (body == null) return null;
        var base = body(body);
        double length = Math.max(1, body.length());
        double mouth = Math.hypot(x + .5 - body.mouthX(), z + .5 - body.mouthZ());
        double exchange=Noise.clamp(1-mouth/length,0,1);
        double sump=Noise.clamp(1-Math.hypot(x+.5-body.backX(),z+.5-body.backZ())/Math.max(1,body.radius()*2),0,1)
                *Noise.clamp(1-Math.max(0,y+.5-body.head())/8,0,1);
        double humidity=caves.code(x,y,z)==SteamCaves.Block.WATER?1:Noise.clamp(.70+.25*sump+.05*(1-exchange),0,1);
        return new Env(base.body(), base.heat(), humidity, exchange, base.carbonate(),
                base.sulfate(), base.chloride(), Math.max(base.silica(), geysers.silicaAt(x + .5, z + .5) ? 1 : 0),
                base.iron(), base.acidSource(), base.source());
    }

    /**
     * True where the accepted Steam volume supports a thin native siliceous crust.
     * This is a siting decision only; the Fabric adapter still verifies that the
     * existing block is replaceable native full rock.
     */
    public boolean siliceousCrust(int x, int y, int z) {
        var code = caves.code(x, y, z);
        if (code != SteamCaves.Block.SHELL && code != SteamCaves.Block.FLOOR) return false;
        var potential = at(x, y, z);
        if (potential == null || potential.heat() < .45 || potential.humidity() < .78
                || potential.silica() < .65) return false;
        long draw = potential.body() ^ (long)x * 0x9E3779B97F4A7C15L
                ^ (long)y * 0x632BE59BD9B4E019L ^ z;
        if (Noise.unit(draw) > .22) return false;

        boolean besideAir = false;
        int[][] directions = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0},
                {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (var direction : directions) {
            int nx = x + direction[0], ny = y + direction[1], nz = z + direction[2];
            var neighbor = caves.code(nx, ny, nz);
            if (neighbor == SteamCaves.Block.WATER || caves.route(nx, ny, nz)) return false;
            if (neighbor == SteamCaves.Block.AIR) besideAir = true;
        }
        var body = owner(x, y, z);
        return besideAir && body != null
                && Math.hypot(x + .5 - body.mouthX(), z + .5 - body.mouthZ()) > 3;
    }

    /** Resolves ownership in three dimensions; vertically disjoint bodies may share an x/z column. */
    public SteamCaves.Body owner(int x, int y, int z) {
        SteamCaves.Body best = null;
        int minX = Math.floorDiv(x, 16) * 16;
        int minZ = Math.floorDiv(z, 16) * 16;
        for (var body : caves.nearChunk(minX, minZ)) {
            boolean inBounds = x >= body.minX() && x <= body.maxX()
                    && y >= body.minY() && y <= body.maxY()
                    && z >= body.minZ() && z <= body.maxZ();
            if (inBounds && caves.code(x, y, z) != SteamCaves.Block.KEEP
                    && (best == null || body.id() < best.id())) {
                best = body;
            }
        }
        return best;
    }
}
