package org.realisticworldgen.planet;

/** The planet's prevailing wind, DERIVED FROM ITS PRESSURE FIELD ({@link Pressure}), held per coarse cell beside the planet.
 *
 *  THE DIRECTION. Air is pushed from high pressure to low, and a rotating planet turns it: where the Coriolis force is
 *  strong the wind runs ALONG the isobars (clockwise round a high in the northern hemisphere, anticlockwise in the southern,
 *  with the low pressure on its left in the north and its right in the south), and surface friction turns it back toward the low
 *  pressure, about {@link #FRICTION_LAND} degrees over land and {@link #FRICTION_SEA} over water. Where the Coriolis force
 *  vanishes, at the equator, it runs down the gradient. With no latitude the planet has no Coriolis force to speak of and the
 *  wind runs down the gradient with a modest turn, {@link #FREE_TURN} degrees, which is the turn friction alone gives. So the
 *  angle from the down-gradient direction is {@code (90 - friction) * f} on the way to the Coriolis balance, f running from 0
 *  at the equator to 1 about {@link #CORIOLIS_FULL} of the way to the pole, with the sign of the hemisphere.
 *
 *  Hemisphere is the planet's NORTH: on a plane that is -z (the top of the player's compass, which is the atlas's convention
 *  too), on a cube the direction's +y. All of it is done with the 3D tangent frame and the outward normal, so the sense of the
 *  turn is right on a cube's face whatever way that face's grid axes happen to run.
 *
 *  THE SPEED is proportional to the gradient: {@link #REFERENCE_SPEED} metres a second at the gradient the three-cell
 *  circulation has between the subtropical high and the equatorial low on a planet of that size (14 hPa over a twelfth of
 *  the circumference, which on a plane is a sixth of its side).
 *
 *  THE REGIME. {@link Dunes}'s dune seas need to know whether the wind is bimodal (seifs), one dominant wind (transverse
 *  dunes) or from everywhere (stars). All three come from the pressure field's own structure, with no seasons added to the
 *  world: the mean wind is the wind of the whole field; the SWING is the wind of the thermal term alone, which is the
 *  continents' land-sea contrast and is what reverses with the seasons on a real planet (a monsoon); and the VARIABILITY is
 *  the scatter of the passing systems, which is the same everywhere. A wind that is strong against that scatter and not
 *  mostly swing is steady (the trades, the westerlies); a wind that is weak against it is calm and variable (the centre
 *  of a high, a saddle between two lows), which is dune country that is blown from every side; a wind that is mostly swing
 *  reverses, which is two winds a year. One number, {@link #regime}, carries the three, on {@link Winds}'s own scale.
 *
 *  Stored as three components of a 3D vector per cell, in the planet's own frame and not in a face's grid axes, so that
 *  interpolating across a cube's edge never mixes two faces' axes. */
final class WindField {
    /** Friction's turn toward low pressure, degrees, over land and over water. */
    static final double FRICTION_LAND=30,FRICTION_SEA=15;
    /** The turn of a planet with no latitude: down the gradient, with the turn friction gives. */
    static final double FREE_TURN=35;
    /** How far from the equator the Coriolis balance is complete, as a fraction of the way to the pole (15 degrees of 90). */
    static final double CORIOLIS_FULL=.30;
    /** Metres a second at the reference gradient. */
    static final double REFERENCE_SPEED=7,MAX_SPEED=30;
    /** The reference gradient: 14 hPa over a twelfth of the circumference, per block. */
    static double referenceGradient(PlanetConfig config) {return 14.0/(config.side()/6.0);}
    /** THE REGIME'S TWO SCALES, both read against the reference wind.
     *
     *  CALM: the passing systems scatter a place's wind by about the reference speed (7 m/s: the circulation's own wind), so a
     *  MEAN wind much weaker than that has no constant direction and a mean wind of a few times it is steady. The wind is fully
     *  variable below {@code CALM_LOW} of the reference (about 2.5 m/s, the doldrums and the middle of a high) and fully steady above
     *  {@code CALM_FULL} (7.7 m/s). Direction constancy, the mean wind over the rms of the mean and the scatter, is .33 at the one end
     *  and .74 at the other, which is what the two ends are.
     *
     *  SWING: the thermal term's own wind is the annual mean of the land-sea contrast, and the seasons swing it both ways (a
     *  monsoon). The wind REVERSES once the swing is as strong as the mean wind, which is two opposed winds a year and so a
     *  bimodal regime: {@code SWING_SHARE_FULL} is a swing almost equal to the mean (.88, with the thermal term's own wind read at its
     *  annual-mean size) and {@code SWING_SHARE_LOW} is a swing of two fifths of it, where the wind merely wanders.
     *
     *  These were set against the DUNE-TYPE MIX they decide, over twelve seeds on MEDIUM and six on LARGE (see
     *  {@code WindTuneMain}, {@code DuneMixMain}), not against any one planet: with the first thresholds (.25 to .75 and .55 to
     *  1.05) star dunes occurred on 2 of 6 LARGE seeds where the noise wind they replaced had them on 4 of 6. The regime is read from
     *  strength and swing blurred over a sixty-fourth of the grid ({@link #regimeRadius}), which is why the numbers differ from the
     *  ones that first set them. */
    static final double CALM_LOW=.35,CALM_FULL=1.10;
    static final double SWING_SHARE_LOW=.40,SWING_SHARE_FULL=.88;
    /** How strongly the regime number is set by each of the two ends: variable is positive, bimodal negative. */
    static final double REGIME_END=.6;
    /** HOW MUCH OF THE REGIME IS A SEEDED REGIONAL NOISE rather than the pressure field's own structure, 0 to 1. ZERO, the pure physics, is
     *  what ships. The regime is {@code sqrt(1-w) * physical + sqrt(w) * noise}, so the two VARIANCES add in the proportion w: the noise being
     *  the regime field this model had before it had a pressure field (one wavelength to a fifth of the planet), and the direction being the
     *  pressure field's whatever this is. (A plain {@code (1-w) * physical + w * noise} was measured and is WORSE: it averages the two
     *  toward the middle of the regime band, which is the one-dominant-wind band, and so removes the seifs and stars it was meant to
     *  add; see DuneBlendMain.) The reason the constant exists is variety: the physical wind puts a planet's deserts under one regime at a
     *  time, and a noise term spreads the three regimes over a planet's dune country as the old wind did, at the cost of a regime that no
     *  longer follows from the pressure alone. */
    static final double NOISE_WEIGHT=0;
    /** Added to a wind's strength when its direction is interpolated, so that the direction at a calm point, where the gradient
     *  has no direction to speak of, is a blend of its neighbours' and not a spinning needle. */
    static final double CALM_FLOOR=.18;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    /** Direction times (strength + floor), physical frame. */
    private final float[] ex,ey,ez;
    /** Thermal-pressure wind vector in the same physical frame, scaled by the reference gradient. */
    private final float[] thermalX,thermalY,thermalZ;
    /** Strength against the reference, per cell. */
    private final float[] strength;
    /** The regime number, per cell. */
    private final float[] regime;
    /** The regime before any noise is blended in, per cell, and the regional noise the regime was before there was a pressure field. */
    private final float[] physical,noise;
    /** The swing's strength over the wind's strength, per cell, both blurred as the regime reads them: how much of the wind reverses. */
    private final float[] share;
    /** The strength the regime reads: the wind's strength blurred over the regime's own scale. */
    private final float[] regimeStrength;

    static WindField of(PlanetModel model) {
        WindField built=model.derived(WindField.class);
        return built!=null?built:model.derive(WindField.class,new WindField(model));
    }

    private WindField(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;
        int count=grid.count;
        ex=new float[count];ey=new float[count];ez=new float[count];
        thermalX=new float[count];thermalY=new float[count];thermalZ=new float[count];
        strength=new float[count];regime=new float[count];share=new float[count];
        float[] swing=new float[count];regimeStrength=new float[count];physical=new float[count];noise=new float[count];
        var pressure=Pressure.of(model);
        double reference=referenceGradient(config);
        for(int i=0;i<count;i++) {
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            double[] w=wind(pressure,face,u,v,pressure.landness(face,u,v));
            // w: {x,y,z of a unit direction, strength against the reference, swing strength against the reference}
            double s=w[3]/reference,sw=w[4]/reference;
            double floor=s+CALM_FLOOR;
            ex[i]=(float)(w[0]*floor);ey[i]=(float)(w[1]*floor);ez[i]=(float)(w[2]*floor);
            thermalX[i]=(float)(w[5]/reference);thermalY[i]=(float)(w[6]/reference);thermalZ[i]=(float)(w[7]/reference);
            strength[i]=(float)s;swing[i]=(float)sw;
        }
        // THE REGIME IS A STATISTIC OF A WHOLE REGION'S WIND, and a dune field answers to the wind over its own extent and not to
        // the wind at a cell: so the strength and the swing it is read from are blurred over a sixty-fourth of the grid. Read at
        // cell scale the regime turns a dune's crests through a right angle in a couple of cells, a few dune spacings, and where
        // the crests are part-way round the two sets of them cross and the sand's face stands at forty or fifty degrees
        // (DesertDuneTests.theFacesStandAtTheAngleSandKeeps measured p90 55 degrees on MEDIUM seed 847).
        float[] blurredStrength=strength.clone();
        Pressure.blur(grid,blurredStrength,regimeRadius(grid.n));Pressure.blur(grid,swing,regimeRadius(grid.n));
        for(int i=0;i<count;i++) {
            regimeStrength[i]=blurredStrength[i];
            physical[i]=(float)regimeOf(blurredStrength[i],swing[i]);
            noise[i]=(float)RegionalTerrain.field(model.seed+911,config,grid.face(i),grid.u(i),grid.v(i),config.side()/5.0);
            regime[i]=(float)(Math.sqrt(1-NOISE_WEIGHT)*physical[i]+Math.sqrt(NOISE_WEIGHT)*noise[i]);
            share[i]=(float)(blurredStrength[i]<=1e-9?0:swing[i]/blurredStrength[i]);
        }
    }
    /** Radius of the regime's blur, in coarse cells: a sixty-fourth of the grid, so it is the same share of every planet. */
    static int regimeRadius(int n) {return Math.max(2,Math.round(n/64f));}
    /** The regime number from the wind's strength and the strength of its swing, both against the reference. */
    static double regimeOf(double strength,double swing) {
        double variable=1-Noise.smooth(Noise.clamp((strength-CALM_LOW)/(CALM_FULL-CALM_LOW),0,1));
        double share=strength<=1e-9?0:swing/strength;
        double reverses=Noise.smooth(Noise.clamp((share-SWING_SHARE_LOW)/(SWING_SHARE_FULL-SWING_SHARE_LOW),0,1));
        return REGIME_END*variable-REGIME_END*reverses*(1-variable);
    }

    // ---------------------------------------------------------------- the physics, at one point
    /** The tangent vectors (blocks per unit of u and of v) and the outward normal at face coordinates. On a plane the
     *  axes are the block axes with the normal up. */
    static Vec3[] frame(PlanetConfig config,int face,double u,double v) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return new Vec3[]{new Vec3(1,0,0),new Vec3(0,0,1),new Vec3(0,1,0)};
        double d=1.0/config.resolution();
        Vec3 t1=CubeProjection.direction(face,u+d,v).subtract(CubeProjection.direction(face,u-d,v)).scale(.5/d);
        Vec3 t2=CubeProjection.direction(face,u,v+d).subtract(CubeProjection.direction(face,u,v-d)).scale(.5/d);
        return new Vec3[]{t1,t2,CubeProjection.direction(face,u,v)};
    }
    /** The planet's north-ness at face coordinates, -1 to 1: positive in the northern hemisphere. */
    static double northness(PlanetConfig config,int face,double u,double v) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return -v;
        return CubeProjection.direction(face,u,v).y();
    }
    /** {unit mean direction, mean strength, thermal strength, thermal vector} in the physical frame. */
    private double[] wind(Pressure pressure,int face,double u,double v,double land) {
        Vec3[] fr=frame(config,face,u,v);
        double[] g=pressure.rawGradientAt(face,u,v),gt=pressure.rawThermalGradientAt(face,u,v);
        Vec3 grad=physical(fr,g[0],g[1]),swing=physical(fr,gt[0],gt[1]);
        double blocks=blocksPerUnit(config,fr);
        double strength=Math.sqrt(grad.dot(grad))/blocks,swingStrength=Math.sqrt(swing.dot(swing))/blocks;
        double friction=Math.toRadians(FRICTION_SEA+(FRICTION_LAND-FRICTION_SEA)*land);
        double angle;
        if(config.latitude()) {
            double n=northness(config,face,u,v);
            double f=Math.signum(n)*Noise.smooth(Noise.clamp(Math.abs(n)/CORIOLIS_FULL,0,1));
            angle=(Math.PI/2-friction)*f;
        } else angle=Math.toRadians(FREE_TURN);
        // Clockwise seen from above is negative about the outward normal: that is the northern turn.
        Vec3 normal=fr[2].normalized();
        Vec3 dir=strength<1e-12?new Vec3(1,0,0):rotate(grad.scale(-1/Math.sqrt(grad.dot(grad))),normal,-angle);
        Vec3 thermal=swingStrength<1e-12?new Vec3(0,0,0)
                :rotate(swing.scale(-1/Math.sqrt(swing.dot(swing))),normal,-angle).scale(swingStrength);
        return new double[]{dir.x(),dir.y(),dir.z(),strength,swingStrength,thermal.x(),thermal.y(),thermal.z()};
    }
    /** The 3D tangent vector whose components along t1 and t2 are the two given (the metric solve). */
    static Vec3 physical(Vec3[] fr,double pu,double pv) {
        double a=fr[0].dot(fr[0]),b=fr[0].dot(fr[1]),c=fr[1].dot(fr[1]);
        double det=a*c-b*b;
        double cu=(c*pu-b*pv)/det,cv=(a*pv-b*pu)/det;
        return fr[0].scale(cu).add(fr[1].scale(cv));
    }
    /** Blocks of the planet's radius per unit of the frame's length: half the side, on a plane and a cube alike (the frame's
     *  vectors are in units of the planet's radius). */
    private static double blocksPerUnit(PlanetConfig config,Vec3[] fr) {return config.side()*.5;}
    /** Rodrigues' rotation of a vector about a unit axis by an angle (right-handed about the axis). */
    static Vec3 rotate(Vec3 v,Vec3 axis,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return v.scale(c).add(axis.cross(v).scale(s)).add(axis.scale(axis.dot(v)*(1-c)));
    }

    // ---------------------------------------------------------------- reads
    /** The wind's direction at face coordinates as a heading in face coordinates: the angle of its (du, dv) components. */
    double heading(int face,double u,double v) {
        double x=grid.interpolate(ex,face,u,v),y=grid.interpolate(ey,face,u,v),z=grid.interpolate(ez,face,u,v);
        return headingOf(face,u,v,x,y,z);
    }
    /** Pressure-thermal seasonal anomaly changes the vector, so genuine monsoon cells may turn or reverse. */
    Winds.Seasonal seasonal(int face,double u,double v,double factor) {
        double x=grid.interpolate(ex,face,u,v),y=grid.interpolate(ey,face,u,v),z=grid.interpolate(ez,face,u,v);
        double length=Math.sqrt(x*x+y*y+z*z),mean=grid.interpolate(strength,face,u,v);
        if(length>1e-12){x*=mean/length;y*=mean/length;z*=mean/length;}
        x+=factor*grid.interpolate(thermalX,face,u,v);
        y+=factor*grid.interpolate(thermalY,face,u,v);
        z+=factor*grid.interpolate(thermalZ,face,u,v);
        double raw=Math.sqrt(x*x+y*y+z*z);
        return new Winds.Seasonal(headingOf(face,u,v,x,y,z),
                MAX_SPEED*Math.tanh(REFERENCE_SPEED*raw/MAX_SPEED));
    }
    private double headingOf(int face,double u,double v,double x,double y,double z) {
        if(config.topology()!=PlanetConfig.Topology.CUBE) return Math.atan2(z,x);
        Vec3[] fr=frame(config,face,u,v);
        Vec3 n=fr[2].normalized(),w=new Vec3(x,y,z);
        w=w.subtract(n.scale(n.dot(w)));
        double a=fr[0].dot(fr[0]),b=fr[0].dot(fr[1]),c=fr[1].dot(fr[1]),pu=fr[0].dot(w),pv=fr[1].dot(w);
        double det=a*c-b*b;
        double du=(c*pu-b*pv)/det,dv=(a*pv-b*pu)/det;
        return Math.atan2(dv,du);
    }
    /** The wind's strength against the reference at face coordinates. */
    double strength(int face,double u,double v) {return grid.interpolate(strength,face,u,v);}
    /** The strength against the reference the REGIME reads, at a cell: blurred over the regime's scale. */
    double strengthAtCell(int cell) {return regimeStrength[cell];}
    /** The regime a cell would have with no noise blended in, and the noise alone. */
    double physicalAt(int cell) {return physical[cell];}
    double noiseAt(int cell) {return noise[cell];}
    /** How much of the wind is swing, at a cell. */
    double shareAt(int cell) {return share[cell];}
    /** The regime number at face coordinates, from a cubic of the blurred per-cell field, so it has no kink at a cell wall for a
     *  dune's crests to turn on. */
    double regime(int face,double u,double v) {return grid.interpolateCubic(regime,face,u,v);}
}
