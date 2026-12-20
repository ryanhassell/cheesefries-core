package org.realisticworldgen.planet;

/** Barometric pressure: the planet's sea-level pressure field, what a barometer at a column would read, and a live
 *  reading that drifts and falls with the weather.
 *
 *  THREE LAYERS, each a pure function of the seed, the configuration and a face coordinate (or, for the thermal term, of
 *  the model's own finished temperature field, which is a function of the same), so every client and the server read the
 *  same number and no chunk's order matters:
 *
 *  1. THE ZONAL BELTS, only where the planet has latitude ({@link PlanetConfig#latitude()}): the three-cell circulation
 *     as pressure. A low at the equator (the ITCZ), highs near 30 degrees (the subtropical belts, which is where the
 *     world's deserts are), lows near 60 (the subpolar troughs) and highs at the poles. It is {@code -Z_AMP * cos(3 pi lat)}
 *     with latitude in [-1,1] (90 degrees is 1), which has exactly those extrema, is even in latitude, and has no
 *     slope at the equator or the poles, so it is continuous across a wrapped planet's seam. When latitude is false the
 *     planet has NO bands and this layer is zero.
 *  2. THE THERMAL TERM, from the model's own temperature: warm ground is low, cold ground is high, measured against the
 *     zonal mean of the temperature field (the model's own {@code .9-1.9|latitude|} when it has latitude, zero when it does
 *     not), reduced to sea level (the elevation lapse is not a pressure source: pressure is quoted at sea level) and
 *     weighted towards land, which answers to the temperature far more than water does. It is the continents' monsoon-style
 *     lows and winter-style highs, read off an annual mean, so it is modest: the model adds no seasons and this does not
 *     either. It lives in a per-cell array (planet-held, {@code derive}) because the temperature does.
 *  3. A MODEST REGIONAL NOISE, so no planet is perfectly zonal and a latitude-free planet has large systems at all.
 *
 *  STATION PRESSURE falls with height as an isothermal atmosphere does, {@code exp(-h/8400)}, h in blocks above sea level
 *  (a block is about a metre): a 4000-block peak reads about 62% of the sea-level value.
 *
 *  LIVE PRESSURE is the sea-level field plus a SYNOPTIC WAVE FIELD that drifts downwind with the prevailing wind (storm
 *  systems pass) plus a FALL while vanilla's weather is on. Vanilla weather is global, so it is the one coupling there is:
 *  a rainstorm shows as a falling barometer. {@link #tendency} is its time derivative in hPa per game hour. All of it is
 *  a pure function of its arguments.
 *
 *  Not a terrain field: nothing the sampler reads is changed by this class. */
public final class Pressure {
    /** Standard sea-level pressure, hPa. */
    public static final double MEAN=1013.25;
    /** Scale height of the atmosphere in blocks: pressure falls by e every 8400 of them. */
    public static final double SCALE_HEIGHT=8400;
    /** Amplitude of the zonal belts, hPa: equator to the subtropical high is twice this. */
    static final double ZONAL_AMP=7;
    /** hPa per unit of temperature anomaly (the field spans 2 units), and how much of it water answers to. */
    static final double THERMAL_K=14,OCEAN_SHARE=.35;
    /** Regional noise: two wavelengths as divisors of the planet's side, and their amplitudes, hPa (a value noise has
     *  about a third of its amplitude as a standard deviation). */
    static final double REGION_SCALE_A=3.2,REGION_SCALE_B=6.5,REGION_AMP_A=11,REGION_AMP_B=6;
    /** With belts the noise only bends them, so it is weaker: without them it is the whole of the pattern. */
    static final double REGION_SHARE_WITH_BELTS=.55;
    /** Synoptic waves: wavelength as a divisor of the side, the two octaves' amplitudes (hPa), how many game hours a
     *  system takes to travel one wavelength, and the period at which the advected copies are exchanged. */
    static final double SYNOPTIC_SCALE=6,SYNOPTIC_AMP_A=7,SYNOPTIC_AMP_B=3.5,PASS_HOURS=36,EXCHANGE_HOURS=24;
    /** The barometer's fall at full rain and, on top of it, at full thunder, hPa. */
    static final double RAIN_FALL=6,THUNDER_FALL=4;
    /** One game hour, in ticks. */
    public static final double TICKS_PER_HOUR=1000;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    /** The thermal term, hPa, per coarse cell. */
    private final float[] thermal;
    /** How much of the neighbourhood is land, 0 to 1, per coarse cell. */
    private final float[] land;
    /** What is added so the planet's area-weighted mean sea-level pressure is exactly {@link #MEAN}: a planet's mean is a
     *  property of its atmosphere's mass and not of where its noise happens to put its highs. */
    private final double offset;

    /** The pressure field of this planet, built once and held beside it. */
    public static Pressure of(PlanetModel model) {
        Pressure built=model.derived(Pressure.class);
        return built!=null?built:model.derive(Pressure.class,new Pressure(model));
    }

    private Pressure(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;
        int count=grid.count;
        float[] land=new float[count];
        for(int i=0;i<count;i++) land[i]=model.height(i)>config.seaLevel()?1:0;
        blur(land,landRadius(grid.n));
        float[] thermal=new float[count];
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            // The temperature at SEA LEVEL: the planetary term and the ocean's heat, without the elevation lapse (the
            // stored field carries the lapse, and clips on high ground, so it is rebuilt from its two public parts).
            double t=model.regionalTemperature(face,u,v)+model.circulation.warmth(i);
            double anomaly=t-zonalTemperature(config,grid.latitude(i));
            thermal[i]=(float)(-THERMAL_K*anomaly*(OCEAN_SHARE+(1-OCEAN_SHARE)*land[i]));
        }
        // The cells are 64 m on SMALL and 1 km on VERY_LARGE; one cell of grain in a pressure field is a step in a wind.
        blur(thermal,thermalRadius(grid.n));
        this.land=land;this.thermal=thermal;
        double sum=0,weight=0;
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            double w=config.topology()==PlanetConfig.Topology.CUBE?Math.pow(1+u*u+v*v,-1.5):1;
            sum+=w*(zonal(config,grid.latitude(i))+thermal[i]+regional(face,u,v));weight+=w;
        }
        offset=-sum/weight;
    }
    /** Radii of the two blurs in coarse cells, as a fraction of the grid so that the field has the same shape on every
     *  preset: a continent's thermal low is a feature of the planet's own scale (about a fortieth of its side), and a
     *  fixed number of cells would make it a coast-sized speckle on a million-cell planet. */
    static int landRadius(int n) {return Math.max(2,Math.round(n/40f));}
    static int thermalRadius(int n) {return Math.max(2,Math.round(n/64f));}
    /** A box blur of the given radius in cells, along u and then along v, twice, over the grid's own neighbourhood (so it is
     *  right across cube edges and a wrapped seam). */
    private void blur(float[] a,int radius) {blur(grid,a,radius);}
    static void blur(PlanetGrid grid,float[] a,int radius) {
        float[] b=new float[a.length];
        double inverse=1.0/(2*radius+1);
        for(int pass=0;pass<2;pass++) {
            for(int axis=0;axis<2;axis++) {
                for(int i=0;i<a.length;i++) {
                    double sum=0;
                    for(int d=-radius;d<=radius;d++) sum+=a[axis==0?grid.neighbor(i,d,0):grid.neighbor(i,0,d)];
                    b[i]=(float)(sum*inverse);
                }
                System.arraycopy(b,0,a,0,a.length);
            }
        }
    }

    // ---------------------------------------------------------------- the layers
    /** The model's own zonal-mean temperature: the band structure when there is latitude, nothing when there is not. */
    static double zonalTemperature(PlanetConfig config,double latitude) {
        return config.latitude()?.9-1.9*Math.abs(latitude):0;
    }
    /** Planetary latitude in [-1,1] at face coordinates: the grid coordinate on a plane, the direction's height on a cube. */
    static double latitude(PlanetConfig config,int face,double u,double v) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return v;
        return Math.asin(CubeProjection.direction(face,u,v).y())/(Math.PI/2);
    }
    /** The zonal belts at a latitude in [-1,1], hPa relative to the mean. Zero without latitude. */
    public static double zonal(PlanetConfig config,double latitude) {
        return config.latitude()?-ZONAL_AMP*Math.cos(3*Math.PI*latitude):0;
    }
    /** The regional noise at face coordinates, hPa. */
    public double regional(int face,double u,double v) {
        double share=config.latitude()?REGION_SHARE_WITH_BELTS:1;
        return share*(REGION_AMP_A*RegionalTerrain.field(seed+1301,config,face,u,v,config.side()/REGION_SCALE_A)
                +REGION_AMP_B*RegionalTerrain.field(seed+1303,config,face,u,v,config.side()/REGION_SCALE_B));
    }
    /** The thermal term at face coordinates, hPa. */
    public double thermalAt(int face,double u,double v) {return grid.interpolateCubic(thermal,face,u,v);}
    /** How much land surrounds a point, 0 to 1 (a smoothed coastline, not the coastline). */
    public double landness(int face,double u,double v) {return Noise.clamp(grid.interpolate(land,face,u,v),0,1);}

    // ---------------------------------------------------------------- the sea-level field
    /** Sea-level pressure at face coordinates, hPa. */
    public double seaLevelAt(int face,double u,double v) {
        return MEAN+offset+zonal(config,latitude(config,face,u,v))+thermalAt(face,u,v)+regional(face,u,v);
    }
    /** Sea-level pressure at a block column, hPa: the pressure the column would read if the ground were at sea level. */
    public static double seaLevel(PlanetModel model,double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return of(model).seaLevelAt(p.face(),p.u(),p.v());
    }
    /** Pressure at height y (a block's y) above a column: sea-level pressure times {@code exp(-h/8400)}, h measured from
     *  the planet's sea level. Strictly decreasing in y. */
    public static double station(PlanetModel model,double blockX,double blockZ,double y) {
        return seaLevel(model,blockX,blockZ)*Math.exp(-(y-model.config.seaLevel())/SCALE_HEIGHT);
    }
    /** The fall of pressure with height alone: the factor station pressure is sea-level pressure times. */
    public static double heightFactor(PlanetConfig config,double y) {return Math.exp(-(y-config.seaLevel())/SCALE_HEIGHT);}

    /** Blocks per unit of face coordinate along u and v at a point: half the side on a plane, the metric of the
     *  central projection on a cube. */
    double[] blocksPerUnit(int face,double u,double v) {
        double half=config.side()*.5;
        if(config.topology()!=PlanetConfig.Topology.CUBE) return new double[]{half,half};
        double d=1.0/grid.n;
        Vec3 a=CubeProjection.direction(face,u+d,v).subtract(CubeProjection.direction(face,u-d,v));
        Vec3 b=CubeProjection.direction(face,u,v+d).subtract(CubeProjection.direction(face,u,v-d));
        return new double[]{Math.sqrt(a.dot(a))/(2*d)*half,Math.sqrt(b.dot(b))/(2*d)*half};
    }
    /** The sea-level pressure gradient at face coordinates, hPa per block, along the face's own u and v axes (the frame
     *  {@link Winds#heading} is given in; on a plane they are the block axes). It points up the pressure, towards the
     *  high. Taken over a span of a few cells, so it is the field's broad slope and not its grain. */
    public double[] gradientAt(int face,double u,double v) {
        double[] raw=rawGradientAt(face,u,v);
        double[] scale=blocksPerUnit(face,u,v);
        return new double[]{raw[0]/scale[0],raw[1]/scale[1]};
    }
    /** The sea-level pressure gradient per unit of face coordinate, hPa: {dp/du, dp/dv}. */
    public double[] rawGradientAt(int face,double u,double v) {
        double d=2.0*GRADIENT_CELLS/grid.n;
        return new double[]{(seaLevelAt(face,u+d,v)-seaLevelAt(face,u-d,v))/(2*d),(seaLevelAt(face,u,v+d)-seaLevelAt(face,u,v-d))/(2*d)};
    }
    /** The same for the thermal term alone: the part of the field the land-sea temperature contrast makes. */
    public double[] rawThermalGradientAt(int face,double u,double v) {
        double d=2.0*GRADIENT_CELLS/grid.n;
        return new double[]{(thermalAt(face,u+d,v)-thermalAt(face,u-d,v))/(2*d),(thermalAt(face,u,v+d)-thermalAt(face,u,v-d))/(2*d)};
    }
    /** Half-width of the gradient stencil, in coarse cells (the full span is twice it). */
    static final double GRADIENT_CELLS=.75;
    /** The same at a block column. */
    public static double[] gradient(PlanetModel model,double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return of(model).gradientAt(p.face(),p.u(),p.v());
    }

    // ---------------------------------------------------------------- live pressure
    /** The synoptic wave field at face coordinates and a time in game hours, hPa. Two octaves of a travelling noise,
     *  carried along the prevailing wind. The wind turns from place to place, and a field carried along a turning wind is
     *  sheared without limit the longer it goes, so two copies are carried and exchanged: each is carried for
     *  {@link #EXCHANGE_HOURS}, then restarts, and a copy's weight is zero at its restart, so the shear stays bounded and no
     *  restart shows. */
    public double synopticAt(int face,double u,double v,double hours) {
        // The wave's amplitude reads absolute latitude. Use the same copy as the
        // wrapped thermal and wind grids even when the caller crossed several seams.
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            u-=2*Math.floor((u+1)/2);
            v-=2*Math.floor((v+1)/2);
        }
        double amp=activityAt(face,u,v);
        double heading=Winds.heading(model,face,u,v);
        double wavelength=config.side()/SYNOPTIC_SCALE,speed=wavelength/PASS_HOURS;
        double total=0;
        for(int k=0;k<2;k++) {
            double tau=hours-EXCHANGE_HOURS*Math.floor(hours/EXCHANGE_HOURS);
            // Copy k runs half an exchange behind copy 0.
            double age=k==0?tau:(tau+EXCHANGE_HOURS/2)%EXCHANGE_HOURS;
            double weight=Math.sin(Math.PI*age/EXCHANGE_HOURS);weight*=weight;
            double travelled=speed*age;
            total+=weight*carried(face,u,v,heading,travelled);
        }
        return amp*total;
    }
    /** The two-octave wave noise at a point carried {@code travelled} blocks along {@code heading} (face coordinates). */
    private double carried(int face,double u,double v,double heading,double travelled) {
        double a,b;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            // Carried in 3D along the tangent the heading names, so it crosses a face edge without a seam.
            double half=config.side()*.5;
            Vec3 p=CubeProjection.direction(face,u,v);
            double[] w=Winds.direction(config,face,u,v,heading,false);
            double s=travelled/half;
            double x=p.x()-w[0]*s,y=p.y()-w[1]*s,z=p.z()-w[2]*s;
            double fa=SYNOPTIC_SCALE/2,fb=fa*2.3;
            a=Noise.value(seed+1319,x*fa,y*fa,z*fa);
            b=Noise.value(seed+1321,x*fb,y*fb,z*fb);
        } else {
            double s=2*travelled/config.side();
            double uu=u-Math.cos(heading)*s,vv=v-Math.sin(heading)*s;
            a=RegionalTerrain.field(seed+1319,config,face,uu,vv,config.side()/SYNOPTIC_SCALE);
            b=RegionalTerrain.field(seed+1321,config,face,uu,vv,config.side()/SYNOPTIC_SCALE/2.3);
        }
        return SYNOPTIC_AMP_A*a+SYNOPTIC_AMP_B*b;
    }
    /** How lively the weather is at a latitude: full away from the equator, thinned in the doldrums where there are none
     *  of the cyclones that cross a pressure map. Without latitude, everywhere is alike. */
    static double activity(double latitude) {return .35+.65*Noise.smooth(Noise.clamp(Math.abs(latitude)/.3,0,1));}
    private double activityAt(int face,double u,double v) {return config.latitude()?activity(latitude(config,face,u,v)):1;}

    /** The barometer's fall for the weather that is on, hPa: nothing in fair weather, {@link #RAIN_FALL} at full rain,
     *  {@link #THUNDER_FALL} more at full thunder. {@code rain} and {@code thunder} are vanilla's levels, 0 to 1. */
    public static double weatherFall(float rain,float thunder) {
        double r=Noise.clamp(rain,0,1),t=Noise.clamp(thunder,0,1);
        return RAIN_FALL*r+THUNDER_FALL*t*r;
    }
    /** Live sea-level pressure at a block column, hPa: the sea-level field, the synoptic waves at this time, and the fall
     *  for the weather that is on. Time is the world's time in ticks. */
    public static double at(PlanetModel model,double blockX,double blockZ,long worldTime,float rain,float thunder) {
        var p=model.grid.facePoint(blockX,blockZ);
        var pressure=of(model);
        return pressure.seaLevelAt(p.face(),p.u(),p.v())+pressure.synopticAt(p.face(),p.u(),p.v(),exchangeHours(worldTime))
                -weatherFall(rain,thunder);
    }
    private static double exchangeHours(long worldTime) {
        // Reduce before conversion so the hour offsets in tendency still resolve at large ticks.
        return Math.floorMod(worldTime,(long)(EXCHANGE_HOURS*TICKS_PER_HOUR))/TICKS_PER_HOUR;
    }
    /** Live pressure at a height: what a barometer reads at y. */
    public static double atStation(PlanetModel model,double blockX,double blockZ,double y,long worldTime,float rain,float thunder) {
        return at(model,blockX,blockZ,worldTime,rain,thunder)*heightFactor(model.config,y);
    }
    /** The change of the synoptic field alone at a column, hPa per game hour, over the game hour about the given time. */
    public static double tendency(PlanetModel model,double blockX,double blockZ,long worldTime) {
        var p=model.grid.facePoint(blockX,blockZ);
        var pressure=of(model);
        double hours=exchangeHours(worldTime);
        return pressure.synopticAt(p.face(),p.u(),p.v(),hours+.5)-pressure.synopticAt(p.face(),p.u(),p.v(),hours-.5);
    }
    /** The change of the live pressure, hPa per game hour: the synoptic tendency plus the weather's own fall, for which the
     *  caller supplies the levels now and one game hour ago (vanilla's weather is global and does not say where it is going). */
    public static double tendency(PlanetModel model,double blockX,double blockZ,long worldTime,
                                  float rainNow,float thunderNow,float rainAgo,float thunderAgo) {
        return tendency(model,blockX,blockZ,worldTime)-(weatherFall(rainNow,thunderNow)-weatherFall(rainAgo,thunderAgo));
    }
}
