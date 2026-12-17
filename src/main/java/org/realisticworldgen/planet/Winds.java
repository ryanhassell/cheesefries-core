package org.realisticworldgen.planet;

/** The planet's prevailing wind, in one place, because more than one landform is made by it.
 *
 *  THE WIND IS THE PRESSURE FIELD'S. It was a regional noise until {@link Pressure} gave the planet a barometric pressure:
 *  now the heading runs along the isobars (clockwise round a high in the northern hemisphere, anticlockwise in the
 *  southern) turned toward low pressure by friction, down the gradient at the equator and where there is no latitude, with
 *  the speed proportional to the gradient, and the steadiness is read off the field's own structure. {@link WindField}
 *  has the physics and the reasoning; this class is how the landforms read it.
 *
 *  {@link Dunes}'s dune seas read a heading and a REGIME that says how steady it is, and {@link DesertDunes} decides from the
 *  pair whether a desert's dunes run across the wind as a transverse train or along it as linear seifs. R204's sabkha reads
 *  the same heading so its blown sand lies the way the desert behind it does. R271's yardangs and R272's gypsum dunes need
 *  the same two answers and the same axes, and four copies of a field is how the four drift apart. So the heading, the
 *  regime and the axes are here, and the callers read them.
 *
 *  THE HEADING is the direction the wind blows TOWARD, so the downwind unit vector is {@code (cos, sin)} in the sampler's own
 *  (x, z) and a landform's upwind side is the one that vector points away from. On a cube it is an angle in the face's own
 *  (u, v) axes, which {@link #direction} turns into the 3D tangent.
 *
 *  THE REGIME runs from negative (bimodal: two winds a year) through the middle band (one dominant wind) to positive (wind
 *  from every quarter), on {@link Dunes}'s own thresholds; the steadiness is how far into the middle band it is.
 *
 *  Not a terrain field and not stored in the world: a per-cell array derived from the finished planet, held beside it. */
public final class Winds {
    private Winds() {}
    /** Weather-time vector sampled from the same pressure field as the fixed landform wind. */
    public record Seasonal(double heading,double metresPerSecond) {}
    /** The regime band in which one wind dominates the year, and so the band a bearing means anything in. Below the
     *  low end the wind is bimodal (seifs), above the high end it blows from every quarter over a year (star dunes).
     *  These are {@link Dunes}'s own two thresholds; the fades are taken INSIDE the band, so a field that needs a
     *  steady wind stops short of the two regimes that have none. */
    public static final double STEADY_LOW=-.25,STEADY_HIGH=.30,STEADY_FADE=.14;

    /** The prevailing wind's bearing in radians at face coordinates: the direction the wind blows TOWARD. */
    public static double heading(PlanetModel model,int face,double u,double v) {
        return WindField.of(model).heading(face,u,v);
    }
    /** The wind's speed in metres a second at face coordinates: proportional to the pressure gradient. */
    public static double speed(PlanetModel model,int face,double u,double v) {
        // A wind of the reference gradient is 7 m/s; the strongest gradients are several times it, which a soft cap holds to a gale.
        double raw=WindField.REFERENCE_SPEED*WindField.of(model).strength(face,u,v);
        return WindField.MAX_SPEED*Math.tanh(raw/WindField.MAX_SPEED);
    }
    /** Seasonal thermal-pressure anomaly; factor -1..1 is set by the shared calendar and hemisphere. */
    public static Seasonal seasonal(PlanetModel model,int face,double u,double v,double factor) {
        if(!Double.isFinite(factor)||factor< -1||factor>1)throw new IllegalArgumentException("invalid seasonal pressure factor");
        return WindField.of(model).seasonal(face,u,v,factor);
    }
    /** The same at a block column. */
    public static double speed(PlanetModel model,double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return speed(model,p.face(),p.u(),p.v());
    }
    /** The same at a block column. */
    public static double heading(PlanetModel model,double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return heading(model,p.face(),p.u(),p.v());
    }
    /** The same at a coarse cell's centre. */
    public static double headingAt(PlanetModel model,int cell) {
        var grid=model.grid;
        return heading(model,grid.face(cell),grid.u(cell),grid.v(cell));
    }
    /** The downwind unit vector {x, z} at a block column, in the sampler's own block axes. */
    public static double[] downwind(PlanetModel model,double blockX,double blockZ) {
        double a=heading(model,blockX,blockZ);
        return new double[]{Math.cos(a),Math.sin(a)};
    }
    /** The wind regime, read off the pressure field's structure ({@link WindField}): negative is bimodal, the middle band one
     *  dominant wind, positive a wind that comes from everywhere over a year. */
    public static double regime(PlanetModel model,int face,double u,double v) {
        return WindField.of(model).regime(face,u,v);
    }
    /** At a coarse cell: the wind's strength against the reference gradient (the three-cell circulation's own), before the cap
     *  {@link #speed} applies. */
    public static double strengthAt(PlanetModel model,int cell) {return WindField.of(model).strengthAtCell(cell);}
    /** At a coarse cell: the share of the wind that is swing, the part the land-sea contrast reverses (a monsoon). */
    public static double swingShareAt(PlanetModel model,int cell) {return WindField.of(model).shareAt(cell);}
    /** At a coarse cell: the regime from the pressure field alone, and the regional noise that may be blended into it
     *  ({@code WindField.NOISE_WEIGHT}, zero as shipped). For the census that says what the blend would cost. */
    public static double physicalRegimeAt(PlanetModel model,int cell) {return WindField.of(model).physicalAt(cell);}
    public static double noiseRegimeAt(PlanetModel model,int cell) {return WindField.of(model).noiseAt(cell);}
    /** The same at a coarse cell's centre. */
    public static double regimeAt(PlanetModel model,int cell) {
        var grid=model.grid;
        return regime(model,grid.face(cell),grid.u(cell),grid.v(cell));
    }
    /** How steady the wind is, 0 to 1: one for a year of wind out of one quarter, zero where it is bimodal or comes
     *  from everywhere, with both ends faded in so nothing steps at a threshold. */
    public static double steadiness(PlanetModel model,int face,double u,double v) {
        double r=regime(model,face,u,v);
        return Noise.smooth(Noise.clamp((r-STEADY_LOW)/STEADY_FADE,0,1))
                *(1-Noise.smooth(Noise.clamp((r-(STEADY_HIGH-STEADY_FADE))/STEADY_FADE,0,1)));
    }
    /** The same at a coarse cell's centre. */
    public static double steadinessAt(PlanetModel model,int cell) {
        var grid=model.grid;
        return steadiness(model,grid.face(cell),grid.u(cell),grid.v(cell));
    }

    // ---------------------------------------------------------------- the axes an aeolian form is built on
    /** The fixed axes an aeolian form is built on, and why they are fixed.
     *
     *  A form that runs ALONG the wind (a yardang) or ACROSS it (a transverse dune) needs a coordinate measured along
     *  a direction that varies from place to place. Rotating the position about the origin by a heading that itself
     *  varies -- {@code along = x*cos(a(x,z)) + z*sin(a(x,z))} -- is not that coordinate: its gradient carries a term
     *  in the DISTANCE FROM THE ORIGIN times the heading's own gradient, so a tenth of a degree of turn moves the
     *  coordinate by hundreds of blocks a hundred kilometres out, and the form dissolves into aliased noise far from
     *  x=z=0 while looking perfect at the origin. R218's gullies met this and solved it by blending fixed axes; this
     *  is the same solution. A small set of axes that never turn, each carrying its own noise, each weighted by how
     *  closely it follows the direction wanted HERE. One or two axes carry any given column, so the form has a
     *  definite bearing; where the wind turns, one axis's ridges fade out as the next one's come in, which is what a
     *  real field does where the wind bends round a range.
     *
     *  Six axes thirty degrees apart for a plane, and the cube's thirteen symmetry axes read in 3D so a ridge crosses
     *  a face edge without a seam. {@code axis[0]} is the axis, {@code [1]} and {@code [2]} two unit vectors across it. */
    static final double[][][] FLAT_AXES=axes(false),CUBE_AXES=axes(true);
    private static double[][][] axes(boolean cube) {
        var out=new java.util.ArrayList<double[][]>();
        if(!cube) for(int k=0;k<6;k++) {
            // Offset off the compass points so no axis lies exactly north or east: an axis on a block axis would draw
            // its ridges along the chunk grid, which reads as machine-made however varied their spacing is (R168).
            double a=Math.PI*k/6+.37;
            out.add(new double[][]{{Math.cos(a),0,Math.sin(a)},{-Math.sin(a),0,Math.cos(a)},{0,1,0}});
        } else {
            double[][] dirs={{1,0,0},{0,1,0},{0,0,1},{1,1,0},{1,-1,0},{1,0,1},{1,0,-1},{0,1,1},{0,1,-1},{1,1,1},{1,1,-1},{1,-1,1},{-1,1,1}};
            for(double[] d:dirs) {
                Vec3 a=new Vec3(d[0],d[1],d[2]).normalized();
                Vec3 helper=Math.abs(a.y())<.9?new Vec3(0,1,0):new Vec3(1,0,0);
                Vec3 b=a.cross(helper).normalized(),c=a.cross(b).normalized();
                out.add(new double[][]{{a.x(),a.y(),a.z()},{b.x(),b.y(),b.z()},{c.x(),c.y(),c.z()}});
            }
        }
        return out.toArray(double[][][]::new);
    }
    /** How sharply an axis's weight falls off with its angle to the wanted direction: an axis takes over within about
     *  fifteen degrees, which is the spread a real yardang field's ridges scatter over. */
    static final double ALIGN=12;
    /** The axes of this topology. */
    static double[][][] axesOf(PlanetConfig config) {
        return config.topology()==PlanetConfig.Topology.CUBE?CUBE_AXES:FLAT_AXES;
    }
    /** The physical position and the surface normal at face coordinates, as the axis blend reads them: {x, y, z, nx, ny, nz}.
     *  On a plane the normal is up and y is zero; on a cube the position is the point on the sphere scaled to blocks and
     *  the normal its direction, so an axis can be projected into the local tangent plane. */
    static double[] frame(PlanetConfig config,int face,double u,double v) {
        double half=config.side()*.5;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            Vec3 p=CubeProjection.direction(face,u,v);
            return new double[]{p.x()*half,p.y()*half,p.z()*half,p.x(),p.y(),p.z()};
        }
        return new double[]{u*half,0,v*half,0,1,0};
    }
    /** The wanted direction as a physical unit vector in the same frame: the downwind vector turned into the cube's 3D
     *  tangent plane where the topology needs it, or {cos, 0, sin} on a plane. {@code quarter} turns it a right angle,
     *  for a form that runs across the wind rather than along it. */
    static double[] direction(PlanetConfig config,int face,double u,double v,double heading,boolean quarter) {
        double a=heading+(quarter?Math.PI/2:0);
        double du=Math.cos(a),dv=Math.sin(a);
        if(config.topology()!=PlanetConfig.Topology.CUBE) return new double[]{du,0,dv};
        // The heading is given in face coordinates, so it is turned into 3D through the face's own tangents.
        double half=config.side()*.5,d=2.0/config.side();
        Vec3 t1=CubeProjection.direction(face,u+d,v).subtract(CubeProjection.direction(face,u-d,v)).scale(half);
        Vec3 t2=CubeProjection.direction(face,u,v+d).subtract(CubeProjection.direction(face,u,v-d)).scale(half);
        Vec3 g=t1.scale(du).add(t2.scale(dv));
        double n=Math.sqrt(g.dot(g));
        return n<1e-9?new double[]{1,0,0}:new double[]{g.x()/n,g.y()/n,g.z()/n};
    }
    /** A noise stretched along a fixed axis is not periodic, so on a WRAPPED planet the form fades out over the last
     *  blocks before the seam rather than meeting a different phase across it. */
    static double seamFade(PlanetConfig config,double px,double pz) {
        if(config.topology()!=PlanetConfig.Topology.WRAPPED) return 1;
        double half=config.side()*.5;
        return Noise.smooth(Noise.clamp((half-Math.max(Math.abs(px),Math.abs(pz)))/96,0,1));
    }
}
