package org.realisticworldgen.planet;

/**
 * Server-owned near-surface wind for one place and weather-clock instant.
 *
 * <p>{@link Winds} remains the climatological pressure-field authority. This sample adds weather-scale
 * variation, directional terrain shelter, and reduced drag on exposed high ground. Speed is metres per second;
 * heading is radians toward downwind in the local face axes. A ridge is exposed only when it stands above
 * its surrounding coarse cells, while higher ground immediately upwind shelters the sample.</p>
 */
public final class LocalWind {
    private LocalWind() {}
    /** Checkpoint source version for daily gust, thermal-season, terrain and altitude wind behavior. */
    public static final long POLICY_ID=0x4c4f43414c574e32L;

    public record Sample(double heading,double metresPerSecond,double terrainMultiplier,double dailyMultiplier) {
        public Sample {
            if(!Double.isFinite(heading)||!Double.isFinite(metresPerSecond)||metresPerSecond<0
                    ||!Double.isFinite(terrainMultiplier)||!Double.isFinite(dailyMultiplier))
                throw new IllegalArgumentException("non-finite local wind");
        }
    }

    /** Samples a cell. Convective intensity is a bounded 0..1 storm gust proxy from the shared precipitation authority. */
    public static Sample sample(PlanetModel model,int cell,long weatherTick,double convective) {
        var grid=model.grid;
        double[] block=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        return sample(model,block[0],block[1],weatherTick,convective);
    }

    /** Samples an exact block column, keeping daily variation continuous between coarse cells and over topology seams. */
    public static Sample sample(PlanetModel model,double blockX,double blockZ,long weatherTick,double convective) {
        var grid=model.grid;
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
            double side=model.config.side();
            blockX-=side*Math.floor(blockX/side+.5);
            blockZ-=side*Math.floor(blockZ/side+.5);
        }
        var point=grid.facePoint(blockX,blockZ);
        int face=point.face();
        // Match the precipitation catalog's climate-latitude convention on both flat and cube planets.
        // Off-map columns (a cloud footprint reaches past the north or south edge) lie beyond the pole. Clamp the
        // latitude here, not inside seasonalPressureFactor, so direct callers still get the strict check.
        double latitude=model.config.topology()==PlanetConfig.Topology.CUBE
                ?Math.asin(Noise.clamp(CubeProjection.direction(face,point.u(),point.v()).y(),-1,1))/(Math.PI/2)
                :Noise.clamp(point.v(),-1,1);
        double season;
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
            // Like the wind grid, a translated column must see the same season. The last
            // north and south cell centers are neighbors, with opposite seasonal forcing.
            double edge=1-1.0/grid.n;
            season=seasonalPressureFactor(Math.clamp(latitude,-edge,edge),weatherTick);
            if(Math.abs(latitude)>edge) {
                double opposite=seasonalPressureFactor(latitude<0?edge:-edge,weatherTick);
                season=Noise.lerp(season,opposite,(Math.abs(latitude)-edge)*grid.n*.5);
            }
        } else season=seasonalPressureFactor(latitude,weatherTick);
        var pressureWind=Winds.seasonal(model,face,point.u(),point.v(),season);
        double meanHeading=pressureWind.heading();
        double day=weatherTick/(double)Year.TICKS_A_DAY;
        long whole=(long)Math.floor(day);
        double through=Noise.smooth(day-whole);
        double speedVariation=Noise.lerp(daily(model,face,point.u(),point.v(),whole,0),daily(model,face,point.u(),point.v(),whole+1,0),through);
        double turnVariation=Noise.lerp(daily(model,face,point.u(),point.v(),whole,1),daily(model,face,point.u(),point.v(),whole+1,1),through);
        double dailyMultiplier=.72+.58*speedVariation;
        double heading=meanHeading+Math.toRadians(36*(turnVariation-.5));
        double terrain=terrainMultiplierAt(model,face,point.u(),point.v(),meanHeading);
        double altitude=altitudeMultiplier(height(model,face,point.u(),point.v()),model.config.seaLevel(),terrain);
        double storm=1+.8*Noise.clamp(convective,0,1);
        double speed=Noise.clamp(pressureWind.metresPerSecond()*dailyMultiplier*terrain*altitude*storm,0,45);
        return new Sample(heading,speed,terrain,dailyMultiplier);
    }

    /** Opposite-hemisphere thermal cycles follow the precipitation catalog's climate latitude without an equator step. */
    static double seasonalPressureFactor(double climateLatitude,long weatherTick) {
        if(!Double.isFinite(climateLatitude)||climateLatitude< -1||climateLatitude>1)throw new IllegalArgumentException("invalid climate latitude");
        double strength=Noise.smooth(Noise.clamp(Math.abs(climateLatitude)/.15,0,1));
        double phase=Math.floorMod(weatherTick,Year.TICKS)/(double)Year.TICKS;
        return strength*Math.cos(2*Math.PI*(phase-(climateLatitude>=0?Year.SUMMER:Year.WINTER)));
    }

    /** Smooth daily value in [0,1], deterministic in planet space and independent of query order. */
    private static double daily(PlanetModel model,int face,double u,double v,long day,int channel) {
        var grid=model.grid;
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);
        double tx=Noise.smooth(gx-x),tz=Noise.smooth(gz-z);
        double a=dailyCell(model.seed,grid.index(face,x,z),day,channel);
        double b=dailyCell(model.seed,grid.index(face,x+1,z),day,channel);
        double c=dailyCell(model.seed,grid.index(face,x,z+1),day,channel);
        double d=dailyCell(model.seed,grid.index(face,x+1,z+1),day,channel);
        return Noise.lerp(Noise.lerp(a,b,tx),Noise.lerp(c,d,tx),tz);
    }

    private static double dailyCell(long seed,int cell,long day,int channel) {
        long key=seed^((long)cell*0x9e3779b97f4a7c15L)^(day*0x632be59bd9b4e019L)
                ^((long)channel*0x85157af5d66d8415L)^0x4c4f43414c57494eL;
        return Noise.unit(key);
    }

    /**
     * Directional exposure from coarse terrain. The response is bounded to 0.40..1.30. Absolute altitude is absent:
     * equal-height neighborhoods return 1 at sea level or on a plateau alike.
     */
    static double terrainMultiplier(PlanetModel model,int cell,double heading) {
        var g=model.grid;
        return terrainMultiplierAt(model,g.face(cell),g.u(cell),g.v(cell),heading);
    }

    /** Continuous directional exposure from the interpolated coarse terrain, including canonical cube-edge lookup. */
    static double terrainMultiplierAt(PlanetModel model,int face,double u,double v,double heading) {
        double step=2.0/model.grid.n,du=Math.cos(heading)*step,dv=Math.sin(heading)*step;
        double here=height(model,face,u,v);
        double up=height(model,face,u-du,v-dv);
        double down=height(model,face,u+du,v+dv);
        double left=height(model,face,u-dv,v+du);
        double right=height(model,face,u+dv,v-du);
        return terrainMultiplier(here,up,down,left,right);
    }

    private static double height(PlanetModel model,int face,double u,double v) {
        var g=model.grid;double gx=(u+1)*g.n*.5-.5,gz=(v+1)*g.n*.5-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);double tx=Noise.smooth(gx-x),tz=Noise.smooth(gz-z);
        return Noise.lerp(Noise.lerp(model.height(g.index(face,x,z)),model.height(g.index(face,x+1,z)),tx),
                Noise.lerp(model.height(g.index(face,x,z+1)),model.height(g.index(face,x+1,z+1)),tx),tz);
    }

    static double terrainMultiplier(double here,double upwind,double downwind,double left,double right) {
        double surrounding=(upwind+downwind+left+right)/4;
        double prominence=Math.max(0,here-surrounding);
        double barrier=Math.max(0,upwind-here);
        double exposed=.30*Noise.smooth(Noise.clamp(prominence/48,0,1));
        double sheltered=.60*Noise.smooth(Noise.clamp(barrier/64,0,1));
        return Noise.clamp(1+exposed-sheltered,.40,1.30);
    }

    /** High exposed ground has less near-surface drag; an upwind wall cancels this extra acceleration. */
    static double altitudeMultiplier(double height,double seaLevel,double terrainMultiplier) {
        double high=Noise.smooth(Noise.clamp((height-seaLevel-48)/160,0,1));
        double unsheltered=Noise.clamp((terrainMultiplier-.40)/.60,0,1);
        return 1+.35*high*unsheltered;
    }

}
