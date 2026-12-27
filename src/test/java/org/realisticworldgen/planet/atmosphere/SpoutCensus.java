package org.realisticworldgen.planet.atmosphere;

import java.util.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.season.SeasonLaws;

/**
 * Offline diagnostic, launched as a separate JVM from test classes. Never called by the game.
 * Example: SpoutCensus SMALL 847 0-600-33-1 0-600-100-1. Arguments are size, seed and one or more
 * startDay-steps-motionPercent-naturalGenesis cases. Each starts at climatology independently.
 * Output in the working directory, gzip CSV per case. Steps are 1-based and relative to startDay.
 * M metadata, P posts (sector at start), C cell, D consumed spout latch, V vortex, R post inside
 * nominal cell radius, W weather at such a post, F post within 3000 of a funnel, T totals.
 * No commands, modified hazards, accelerated intervals or rendering. A hit is not a sighting.
 */
public final class SpoutCensus {
    static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    static final int STEP = AtmosState.STEP_TICKS;
    static String local(AtmosTopology t, double x, double z, long tick) {
        double lat = t.latitudeClimate(x, z);
        return (lat >= 0 ? "N" : "S") + (int)(4 * SeasonLaws.localPhase(tick, lat));
    }
    record Post(int x, int y, int z, boolean water) {}
    static Post post(PlanetModel m, int x, int z) {
        var c = m.column(x, z);
        int h = c.top(m.config.seaLevel());
        double water = Double.isFinite(c.water()) ? c.water() : m.config.seaLevel();
        return new Post(x, (int)Math.ceil(Math.max(h, water)) + 1, z, h <= m.config.seaLevel() || water > h);
    }

    static void run(PlanetModel m, long seed, int startDay, int steps, int speed, boolean enable, PrintWriter out) {
        check(m.config.topology() == PlanetConfig.Topology.BOUNDED, "bounded only");
        check(STEP == 100 && STEP == AtmosphereScheduler.NORMAL_SPAN && Year.TICKS_A_DAY == 24000 && Year.TICKS == 768000, "timing contract");
        check(VortexParams.NATURAL_SHIPPED && VortexParams.enabled() && !VortexParams.testEnabled
                && !VortexParams.testGenesisAnySize && VortexParams.testGenesisScale == 1.0
                && VortexParams.testNaturalLimit == 0 && VortexParams.testFetchRadius == 0, "release switches");
        check(speed >= AtmosMotion.MIN_PERCENT && speed <= AtmosMotion.MAX_PERCENT, "bad speed");
        AtmosMotion.setPercent(speed);
        var engine = RegionalAtmosphere.of(m, seed, 1);
        var st = engine.statics();
        var topo = st.topology();
        var grid = st.grid();
        var env = new AtmosCells.Env(topo);
        for (int i = 0; i < grid.count(); i++) env.land[i] = st.landFrac(i);
        long start = startDay * Year.TICKS_A_DAY;
        var s = engine.climatology(start, 0);
        List<Post> sites = new ArrayList<>();
        // Select before observing any event. Include water for the boat case. Reserve 64+ for targeted archived controls.
        for (int z = -7; z <= 7; z += 2) for (int x = -7; x <= 7; x += 2)
            sites.add(post(m, x * m.config.side() / 16, z * m.config.side() / 16));
        if (seed == 847 && m.config.side() == 65536) {
            sites.add(post(m, 7382, -7576));
            sites.add(post(m, -14337, -1956));
        } else if (seed == 847 && m.config.side() == 16384) {
            sites.add(post(m, -3761, -57));
            sites.add(post(m, 4432, 1543));
        }
        out.printf("M,%d,%d,%d,%d,%d,%b%n",seed,m.config.side(),start,steps,speed,enable);
        for (int i = 0; i < sites.size(); i++) {
            var pt = sites.get(i);
            out.printf("P,%d,%d,%d,%d,%b,%s%n", i, pt.x,pt.y,pt.z,pt.water,local(topo,pt.x,pt.z,start));
        }
        var surface = WeatherSampler.surfaceOf(m);
        WeatherFrame prev = null;
        int draws = 0, rolls = 0, spouts = 0, latches = 0, fails = 0, positive = 0;
        for (int step = 1; step <= steps; step++) {
            long t = start + STEP * (long)step;
            long sun = AtmosphereScheduler.sunTick(t, t, t - STEP, false);
            var r = engine.step(s, new StepInput(s.step, STEP, sun, List.of(), enable, AtmosMotion.scale()));
            check(!r.rejected(),engine.lastRejection());
            var old = s;
            s = r.next();
            var d = r.diag();
            check(s.step * STEP == t && s.span == STEP && s.perturbations.isEmpty(), "time or input");
            for (float f : s.lnK) check(f == 0, "non-unit regional publication");
            var rp = d.tropical.tornado;
            int trials = 0, cold = 0, spawned = 0, blocked = 0;
            if (!enable) check(s.cyclones.isEmpty() && s.tornadoes.isEmpty(), "genesis off");
            var frame = FrameQuantizer.build(s,d,grid,seed,Year.phase(t),Year.withinDay(t),0);
            check(Math.abs(frame.motionScale() - AtmosMotion.scale()) < .001, "published motion");
            for (var c : s.cells) {
                String season = local(topo,c.x,c.z,t);
                out.printf("C,%d,%d,%s,%s,%d,%d,%.3f,%.3f,%.2f,%s%n",step,c.id,c.kind,c.stage,c.age,c.life,c.x,c.z,c.r,season);
                check(c.life >= 12000 && c.life <= 24000,"natural life");
                if (enable && (c.kind == ConvectiveCell.Kind.SHOWER || c.kind == ConvectiveCell.Kind.THUNDER)
                        && c.stage == ConvectiveCell.Stage.MATURE) {
                    boolean latched = false;
                    for (var prior : old.cells) if (prior.id == c.id) {
                        latched = (prior.tornadoBits & ConvectiveCell.TOR_SPOUT_DRAWN) != 0;
                        break;
                    }
                    if (!latched) {
                        // Read the first eligible step with the solver's own interpolation and draw.
                        // A land shower defers. Open water consumes the latch even if SST or wind gives P=0.
                        var at = new AtmosCells.Ctx(s,env,seed,old.step,STEP,null,null,null,d.cells).stencil(c.x,c.z);
                        double land = at.of(env.land);
                        double water = 1 - land;
                        boolean set = (c.tornadoBits & ConvectiveCell.TOR_SPOUT_DRAWN) != 0;
                        if (set) latches++;
                        double sea = at.of(s.sst);
                        double wind = StrictMath.hypot(at.of(d.windX),at.of(d.windZ));
                        boolean open = water >= AtmosTornadoes.WS_OPEN_WATER;
                        if (!open) blocked++;
                        check(set == (land < AtmosTornadoes.LAND_GATE || c.kind == ConvectiveCell.Kind.THUNDER), "shared latch");
                        if (set) {
                            double p = open ? AtmosTornadoes.pWaterspout(sea,wind) : 0;
                            double u = open ? AtmosTornadoes.draw(seed,AtmosTornadoes.D_SPOUT,c.id) : -1;
                            if (open) {
                                trials++;
                                if (sea < AtmosTornadoes.WS_SST_HARD) cold++;
                                if (p > 0) positive++;
                                if (u < p) rolls++;
                            }
                            out.printf("D,%d,%d,%s,%b,%.8f,%.5f,%.5f,%.10g,%.10g%n",step,c.id,season,open,water,sea,wind,p,u);
                        }
                    }
                }
            }
            for (var v : s.tornadoes) {
                if (v.kind == Tornado.Kind.WATERSPOUT && v.age == 0) spawned++;
                out.printf("V,%d,%d,%s,%d,%d,%.4f,%.4f,%.2f,%.2f,%d,%b,%b%n",step,v.id,v.kind,v.age,v.life,v.x,v.z,v.rc,v.v,v.parentId,v.touchdown,v.overWater);
            }
            check(trials == rp.spoutDraws && cold == rp.spoutSstFail && spawned == rp.spoutSpawned
                    && blocked == rp.spoutLandFail,"spout report mismatch at " + step);
            fails += blocked; draws += trials; spouts += spawned;
            if (prev != null) for (int i = 0; i < sites.size(); i++) {
                Post pt = sites.get(i);
                double x = pt.x + .5, z = pt.z + .5;
                boolean sampled = false;
                for (var c : s.cells) {
                    double dist = Math.hypot(c.x-x,c.z-z);
                    if (dist <= c.r) {
                        out.printf("R,%d,%d,%d%n",step,i,c.id);
                        sampled = true;
                    }
                }
                for (var v : s.tornadoes) {
                    double dist = Math.hypot(v.x-x,v.z-z);
                    if (dist <= 3000) out.printf("F,%d,%d,%d,%.4f%n",step,i,v.id,dist);
                }
                if (sampled) {
                    var w = WeatherSampler.sample(prev,frame,x,pt.y+1.62,z,pt.y,t,surface,null);
                    out.printf("W,%d,%d,%.5f,%.5f,%.3f,%.3f%n",step,i,w.rainIntensity,w.snowIntensity,Math.hypot(w.windX,w.windZ),w.hailMm);
                }
            }
            prev=frame;
        }
        check(spouts <= rolls,"birth without winning draw");
        var line = "total steps="+steps+" latches="+latches+" refusedStepChecks="+fails+" open="+draws+" pPositive="+positive+" won="+rolls+" born="+spouts;
        System.out.println(line);
        out.println("T,"+line);
        check(!out.checkError(),"writing");
    }
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        if (args.length < 3 || !(args[0].equals("SMALL") || args[0].equals("MEDIUM")))
            throw new IllegalArgumentException("SMALL|MEDIUM seed startDay-steps-motionPercent-0|1 ...");
        long seed=Long.parseLong(args[1]);
        var m=new PlanetModel(seed,PlanetConfig.Size.valueOf(args[0]).config());
        for(int i=2;i<args.length;i++) {
            if (!args[i].matches("[0-9]+-[0-9]+-[0-9]+-[01]"))
                throw new IllegalArgumentException("Expected startDay-steps-motionPercent-0|1");
            String[] parts=args[i].split("-");
            int steps = Integer.parseInt(parts[1]);
            check(steps > 0 && steps <= Year.TICKS / STEP, "one year maximum per case");
            String key=args[0]+"-"+seed+"-"+args[i];
            System.out.println(key);
            try(var out=new PrintWriter(new GZIPOutputStream(new FileOutputStream(key+".csv.gz")))) {
                run(m,seed,Integer.parseInt(parts[0]),steps,Integer.parseInt(parts[2]),
                        Integer.parseInt(parts[3])==1,out);
            }
        }
    }
}
