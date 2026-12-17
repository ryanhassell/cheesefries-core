package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** PLAN-subsurface L6, FIRST VERSION: THE CAVE ENVIRONMENT, per passage segment and per cell, as pure functions of the planet.
 *
 *  The solver says where a passage is, what kind it is, what stage it belongs to and whether the water table floods it. This turns that into the numbers a
 *  decoration pass needs to dress it the way the cave's own conditions would, and nothing else: the fields are small and each has a cause the model already
 *  holds. Nothing here is random and nothing reads a block; a pass asks a {@link Context} for a chunk and gets the same answers whichever chunk was made first.
 *
 *  <h3>The fields (all 0 to 1 unless a unit is given)</h3>
 *  <ul>
 *  <li><b>humidity</b>: how damp the air is. The passage type sets it (a sump or a flooded tube is wet, a room is not), the rain over it scales it
 *      ({@link WaterTable#recharge}, relative to {@link CaveDecorDials#RECHARGE_REF}), and water in the passage (a lake, a flood) lifts it.</li>
 *  <li><b>drip</b>: how much water falls through the roof. Recharge over the passage times the thinness of the cover (a thick cover is a slow, thin drip)
 *      times what share of the passage's water drips (a canyon is a stream, a room drips); a flooded passage is not dripped on; frozen ground does not drip.</li>
 *  <li><b>carbonate</b>: the carbonate share of the rock between the roof and the ground (to 48 blocks over the roof), from the stratigraphic column. Water
 *      that has not passed through limestone has no lime to lay down, so a passage under a sandstone cap has no flowstone whatever its drip.</li>
 *  <li><b>cold</b> ({@link Icicles#cold} of the temperature): the surface temperature at the ground over the passage, on the model's climate scale, plus the
 *      geothermal gradient ({@link CaveDecorDials#GEOTHERM} per block of depth). 1 is a cave where moving water freezes.</li>
 *  <li><b>show</b>: how much of a show cave the passage is: its size ({@code sqrt(halfWidth x halfHeight)} from {@link CaveDecorDials#SHOW_R0} to {@code SHOW_R1})
 *      and rooms outright. Halls are dense and passages sparse because of it.</li>
 *  <li><b>light</b> (per cell, not per segment): from the throats and skylights the carve cuts ({@link SolverCarve#mouthsNear}): 1 within a few blocks of a mouth's
 *      axis, falling to 0 at {@link CaveDecorDials#LIGHT_REACH} blocks. Beyond the daylight it is 0 everywhere: a cave has no other light.</li>
 *  <li><b>water</b> is the solver's own state ({@link CaveSolver.Water}: flooded, lake, air), the carve's codes per cell, and the floor of a vadose canyon is its
 *      type; the pass reads them from the segment and the volume, not from a field of its own.</li>
 *  </ul>
 *  L6 also exposes mouth-driven air exchange and draught potential, and host/source availability for sulfate, chloride,
 *  silica, iron and acid generation. These are siting potentials, not pressure, pH, H2S or dissolved concentration.
 *  What is NOT here: microbial anything or a field that varies by arbitrary per-feature randomness. Held on the planet,
 *  memoised per segment, a pure function of it. */
public final class CaveEnvironment {
    private final PlanetModel model;
    private final CaveSolver solver;
    private final SolverCarve carve;
    private final WaterTable table;
    private final CaveChemistry chemistry;
    private final long seed;
    private final int sea;
    private final ConcurrentHashMap<Integer,Seg> segs=new ConcurrentHashMap<>();

    public static CaveEnvironment of(PlanetModel model) {
        var held=model.derived(CaveEnvironment.class);
        return held!=null?held:model.derive(CaveEnvironment.class,new CaveEnvironment(model));
    }
    private CaveEnvironment(PlanetModel model) {
        this.model=model;carve=SolverCarve.of(model);solver=carve.solver();table=solver.table();chemistry=CaveChemistry.of(model);seed=model.seed;sea=model.config.seaLevel();
    }
    public PlanetModel model() {return model;}
    public SolverCarve carve() {return carve;}
    public long seed() {return seed;}

    /** What one segment's environment is. {@code depth} is the blocks between its axis and the ground, {@code cover} the rock over its roof, {@code temperature}
     *  the climate-scale temperature in the passage. */
    public record Seg(int id,CaveSolver.Type type,CaveSolver.Water water,int stage,double humidity,double drip,double carbonate,double cold,double temperature,
                      double show,double cover,double depth,double radius,double meltwater,double airExchange,double draughtPotential,
                      double sulfate,double chloride,double silica,double iron,double acidSource) {}

    public Seg seg(int id) {return segs.computeIfAbsent(id,this::compute);}

    private Seg compute(int s) {
        var type=solver.type(s);var water=solver.water(s);
        int a=solver.vertexA(s),b=solver.vertexB(s);
        double mx=(solver.vx(a)+solver.vx(b))*.5,mz=(solver.vz(a)+solver.vz(b))*.5,my=(solver.vy(a)+solver.vy(b))*.5;
        double hw=(solver.halfWidth(a)+solver.halfWidth(b))*.5,hh=(solver.halfHeight(a)+solver.halfHeight(b))*.5;
        var smp=model.column((int)Math.floor(mx),(int)Math.floor(mz));
        int ground=smp.top(sea);
        double roof=type==CaveSolver.Type.SHAFT?Math.max(solver.vy(a),solver.vy(b)):my+hh;
        double cover=Math.max(0,ground-roof),depth=Math.max(0,ground-my);
        int cell=model.grid.cellAt(mx,mz);
        double recharge=cell>=0?table.recharge(cell):0;
        double rain=Noise.clamp(recharge/CaveDecorDials.RECHARGE_REF,0,1);
        // cold: the surface temperature at the ground over the passage, warmed by the depth
        double surface=Glaciers.temperature(model,mx,mz,ground);
        double temperature=surface+CaveDecorDials.GEOTHERM*Math.min(depth,CaveDecorDials.GEOTHERM_DEPTH_CAP);
        double cold=Icicles.cold(temperature);
        // humidity
        double base=switch(type) {
            case EPIPHREATIC->CaveDecorDials.HUMID_EPIPHREATIC;case PHREATIC->CaveDecorDials.HUMID_PHREATIC;
            case VADOSE->CaveDecorDials.HUMID_VADOSE;case ROOM->CaveDecorDials.HUMID_ROOM;case SHAFT->CaveDecorDials.HUMID_SHAFT;case SUMP->CaveDecorDials.HUMID_SUMP;
        };
        double humidity=Noise.clamp(base*(.55+.45*Math.sqrt(rain)),0,1);
        if(water==CaveSolver.Water.FLOODED) humidity=1;else if(water==CaveSolver.Water.LAKE) humidity=Math.max(humidity,.9);
        // drip
        double share=switch(type) {
            case EPIPHREATIC->CaveDecorDials.DRIP_EPIPHREATIC;case PHREATIC->CaveDecorDials.DRIP_PHREATIC;
            case VADOSE->CaveDecorDials.DRIP_VADOSE;case ROOM->CaveDecorDials.DRIP_ROOM;case SHAFT->CaveDecorDials.DRIP_SHAFT;case SUMP->CaveDecorDials.DRIP_SUMP;
        };
        double thin=1-.5*Noise.clamp((cover-CaveDecorDials.COVER_THIN)/(CaveDecorDials.COVER_THICK-CaveDecorDials.COVER_THIN),0,1);
        double drip=rain*thin*share;
        // the water that would drip if it were not frozen: ice forms from any of it, on any rock
        double melt=drip;
        if(water==CaveSolver.Water.FLOODED) {drip*=CaveDecorDials.DRIP_FLOODED;melt*=CaveDecorDials.DRIP_FLOODED;}else if(water==CaveSolver.Water.LAKE) {drip*=CaveDecorDials.DRIP_LAKE;melt*=CaveDecorDials.DRIP_LAKE;}
        drip*=1-.85*Noise.smooth(Noise.clamp((cold-.6)/.4,0,1));
        double radius=Math.sqrt(Math.max(.01,hw*hh));
        double show=Noise.clamp((radius-CaveDecorDials.SHOW_R0)/(CaveDecorDials.SHOW_R1-CaveDecorDials.SHOW_R0),0,1);
        if(type==CaveSolver.Type.ROOM) show=Math.max(show,CaveDecorDials.SHOW_ROOM);
        // Exchange is proximity to an actual carved mouth. Draught is only a potential: two nearby openings with vertical
        // separation plus a temperature contrast can drive flow, but this does not solve pressure or cave-system airflow.
        double nearest=Double.POSITIVE_INFINITY,low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;int openings=0;
        int system=solver.system(s);
        for(var mouth:carve.mouthsNear((int)Math.floor(mx)-8,(int)Math.floor(mz)-8,112)){
            double d=Math.hypot(mx-mouth.x(),mz-mouth.z());if(d>112||mouth.system()!=system)continue;
            nearest=Math.min(nearest,d);low=Math.min(low,mouth.top());high=Math.max(high,mouth.top());openings++;
        }
        double airExchange=Double.isFinite(nearest)?Noise.clamp(1-nearest/112,0,1):0;
        double slope=Math.abs(solver.vy(a)-solver.vy(b))/Math.max(1,Math.hypot(solver.vx(a)-solver.vx(b),solver.vz(a)-solver.vz(b)));
        double stack=openings>=2?Noise.clamp((high-low)/48,0,1):0;
        double thermal=Noise.clamp(Math.abs(surface-temperature)/.18,0,1);
        double draught=airExchange*Noise.clamp(.55*stack+.25*thermal+.20*Noise.clamp(slope/.5,0,1),0,1);
        var minerals=chemistry.at(mx,my,mz,roof,ground);
        return new Seg(s,type,water,solver.stage(s),humidity,drip,minerals.carbonate(),cold,temperature,show,cover,depth,radius,melt,
                airExchange,draught,minerals.sulfate(),minerals.chloride(),minerals.silica(),minerals.iron(),minerals.acidSource());
    }

    // ------------------------------------------------------------------------------------------------ fields of position (the clusters and the regional richness)
    /** A smooth 3D value noise as a 0..1 variate (value noise is narrow, 2.2 standard deviations about its range), of wavelength {@code w} blocks. */
    public double field(long salt,double x,double y,double z,double w) {
        return .5+.5*Noise.clamp(Noise.value(seed^salt,x/w,y/w,z/w)/.55,-1,1);
    }
    /** The same, stretched: {@code wx} across (x and z) and {@code wy} along y. */
    public double streak(long salt,double x,double y,double z,double wx,double wy) {
        return .5+.5*Noise.clamp(Noise.value(seed^salt,x/wx,y/wy,z/wx)/.55,-1,1);
    }
    /** A hash of a position and a salt, 0 to 1. */
    public double hash(int x,int y,int z,long salt) {
        return Noise.unit(seed^salt^((long)x*0x9e3779b97f4a7c15L)^((long)y*0x632be59bd9b4e019L)^((long)z*0x85157af5d66d8415L));
    }
    /** The regional multiplier of richness: a noise of wavelength {@link CaveDecorDials#REGION_SCALE} raised to {@link CaveDecorDials#REGION_POWER}, 0.12 to 1.6: most of a
     *  cave is under 0.5 of the mean and a few places are over 1. A function of the column only, so a chunk finds the same at its edge as its neighbour does. */
    public double region(double x,double z) {
        double f=field(0xA1B2C3L,x,0,z,CaveDecorDials.REGION_SCALE);
        return .12+1.48*Math.pow(f,CaveDecorDials.REGION_POWER);
    }
    /** The cluster strength at a column, 0 (bare rock) to 1 (the middle of a group): two octaves of noise of wavelength {@link CaveDecorDials#CLUMP_SCALE} and a third of it, STRETCHED ALONG THE
     *  DISTRICT'S JOINTS ({@link CaveSolver#jointAngles}, the solver's own stand-in for the fracture grain): a group is a row {@link CaveDecorDials#CLUMP_STRETCH} times longer than it is wide,
     *  parallel to the joint, so stalactites hang in curtains along a fracture and not in round blobs, and every curtain in a district runs the same way. */
    public double clump(double x,double z) {
        double a=solver.jointAngles(x,z)[0],c=Math.cos(a),s=Math.sin(a);
        double u=(x*c+z*s)/CaveDecorDials.CLUMP_STRETCH,v=-x*s+z*c;
        double f=.7*field(0xC1A3B5L,u,0,v,CaveDecorDials.CLUMP_SCALE)+.3*field(0xC1A3B6L,u,0,v,CaveDecorDials.CLUMP_SCALE*.4);
        return Noise.smooth(Noise.clamp((f-CaveDecorDials.CLUMP_LO)/(CaveDecorDials.CLUMP_HI-CaveDecorDials.CLUMP_LO),0,1));
    }
    /** A patch field (0..1, not stretched) used for clusters of roots and vines. */
    public double patch(long salt,double x,double z,double w) {return field(salt,x,0,z,w);}
    /** How dressed a passage is at a column, 0 to 1 and over: carbonate x drip^0.6 x (BASE + SHOW x show) x region. The speleothems are laid by this and the clusters. */
    public double adornment(Seg e,double x,double z) {
        double passage=CaveDecorDials.ADORN_BASE+CaveDecorDials.ADORN_SHOW*e.show();
        // a cave that is cold enough to freeze its drip hangs ice from any rock: the meltwater is the supply, and the lime is not needed
        if(e.cold()>=CaveDecorDials.COLD_ICICLES) return Math.pow(Math.max(0,e.meltwater()),.6)*passage*Math.max(region(x,z),CaveDecorDials.ICE_REGION_MIN);
        return adornment(e,x,z,e.carbonate());
    }
    /** The same for a mineral that is not lime: {@code supply} (0 to 1, {@link Speleothems.Family#supply}) stands where the soluble share of the rock was. */
    public double adornment(Seg e,double x,double z,double supply) {
        double passage=CaveDecorDials.ADORN_BASE+CaveDecorDials.ADORN_SHOW*e.show();
        return supply*Math.pow(Math.max(0,e.drip()),.6)*passage*region(x,z);
    }

    // ------------------------------------------------------------------------------------------------ a chunk's context
    /** What a pass over one chunk asks: the segments that reach it (to find which passage a cell belongs to), the mouths that light it. */
    public Context context(int minX,int minZ) {return new Context(minX,minZ);}

    public final class Context {
        public final int minX,minZ;
        public final List<SolverCarve.Mouth> mouths;
        private final int[] ids;
        private final double[][] g;// per candidate: ax,az,ay,bx,bz,by,hwA,hwB,hhA,hhB,ex,ez,l2
        private final CaveSolver.Type[] types;
        Context(int minX,int minZ) {
            this.minX=minX;this.minZ=minZ;
            ids=solver.segmentsNear(minX+8,minZ+8,8+SolverCarve.MARGIN);
            g=new double[ids.length][];types=new CaveSolver.Type[ids.length];
            for(int i=0;i<ids.length;i++) {
                int s=ids[i];types[i]=solver.type(s);
                int a=solver.vertexA(s),b=solver.vertexB(s);
                double ax=solver.vx(a),az=solver.vz(a),bx=solver.vx(b),bz=solver.vz(b);
                g[i]=new double[]{ax,az,solver.vy(a),bx,bz,solver.vy(b),solver.halfWidth(a),solver.halfWidth(b),
                        solver.halfHeight(a),solver.halfHeight(b),bx-ax,bz-az,(bx-ax)*(bx-ax)+(bz-az)*(bz-az)};
            }
            mouths=carve.mouthsNear(minX,minZ,(int)Math.ceil(CaveDecorDials.LIGHT_REACH)+4);
        }

        /** The segment a cell belongs to: the one it is deepest inside (least normalised radius, as the carve measures it), or -1 where none is near. {@code x, z} are block
         *  coordinates, the cell's centre is taken. */
        public int owner(int x,int y,int z) {
            double px=x+.5,pz=z+.5,py=y+.5;
            double best=Double.MAX_VALUE;int bi=-1;
            for(int i=0;i<ids.length;i++) {
                double r=rho(i,px,py,pz);
                if(r<best) {best=r;bi=i;}
            }
            return bi<0?-1:ids[bi];
        }
        private double rho(int i,double px,double py,double pz) {
            var k=g[i];var type=types[i];
            double q=k[12]<1e-9?0:Noise.clamp(((px-k[0])*k[10]+(pz-k[1])*k[11])/k[12],0,1);
            double d=Math.hypot(px-(k[0]+k[10]*q),pz-(k[1]+k[11]*q));
            if(type==CaveSolver.Type.SHAFT) {
                double lo=Math.min(k[2],k[5]),hi=Math.max(k[2],k[5]);
                double dy=py<lo?lo-py:py>hi?py-hi:0;
                return Math.hypot(d/k[6],dy/Math.max(1,k[6]));
            }
            double hw=k[6]+(k[7]-k[6])*q,hh=k[8]+(k[9]-k[8])*q,yc=k[2]+(k[5]-k[2])*q;
            return SolverCarve.rho(type,d/hw,(py-yc)/hh);
        }
        /** Where a point stands in its segment's frame: {@code {u, along, across, halfWidth, halfHeight, axisY, length}}: u the lateral offset over the half-width (0 on the axis, 1 at the wall),
         *  {@code along} the signed distance (blocks) from the segment's middle along it, {@code across} the signed lateral offset (blocks), and the section there. */
        public double[] frame(int seg,double px,double pz) {
            for(int i=0;i<ids.length;i++) if(ids[i]==seg) {
                var k=g[i];
                double len=Math.sqrt(k[12]);
                double q=k[12]<1e-9?0:Noise.clamp(((px-k[0])*k[10]+(pz-k[1])*k[11])/k[12],0,1);
                double cx=k[0]+k[10]*q,cz=k[1]+k[11]*q;
                double d=Math.hypot(px-cx,pz-cz);
                double side=len<1e-9?0:((px-cx)*(-k[11])+(pz-cz)*k[10])/len;
                double hw=k[6]+(k[7]-k[6])*q,hh=k[8]+(k[9]-k[8])*q,yc=k[2]+(k[5]-k[2])*q;
                return new double[]{d/hw,(q-.5)*len,Math.signum(side)*d,hw,hh,yc,len};
            }
            return null;
        }
        /** Daylight at a cell, 0 to 1 (see the class comment). {@code x, y, z} are block coordinates. */
        public double light(int x,int y,int z) {
            double best=0;
            double px=x+.5,pz=z+.5;
            for(var m:mouths) {
                double dh=Math.hypot(px-m.x(),pz-m.z());
                double dy=y<m.y0()?m.y0()-y:y>m.top()?y-m.top():0;
                double d=Math.max(0,Math.hypot(dh,dy)-m.r0());
                double l=d<=CaveDecorDials.LIGHT_FULL?1:d>=CaveDecorDials.LIGHT_REACH?0
                        :1-Noise.smooth((d-CaveDecorDials.LIGHT_FULL)/(CaveDecorDials.LIGHT_REACH-CaveDecorDials.LIGHT_FULL));
                if(m.skylight()) l*=CaveDecorDials.SKYLIGHT_DIM;
                if(l>best) best=l;
            }
            return best;
        }
    }

    /** For a report: the segments of a list with their environment. */
    public List<Seg> segs(int[] ids) {
        var out=new ArrayList<Seg>();
        for(int s:ids) out.add(seg(s));
        return out;
    }
}
