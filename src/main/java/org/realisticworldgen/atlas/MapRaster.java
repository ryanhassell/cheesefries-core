package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.*;
import java.util.*;

/** Bounded software mesh preparation; the client uploads one small texture, independent of planet size.
 *
 *  Explored cells form a height mesh: a corner takes the mean height of the explored cells that share it, so
 *  neighbouring surveys join into continuous shaded relief while a corner with no explored cell around it is
 *  never created. Everything drawn over the mesh — coastlines, rivers, divides, plate edges — is an edge
 *  between two explored cells or a mark inside one, so no pixel outside an explored footprint is ever coloured
 *  in the regional view. On the globe the same mesh is raised by height and given walls where the known
 *  ground ends, which is what makes it read as relief rather than a painted texture. */
public final class MapRaster {
    public enum Layer {
        RELIEF("Shaded relief",false),BIOME("Biome",false),TEMPERATURE("Temperature",true),PRECIPITATION("Precipitation",true),
        RIVERS("Rivers / watersheds",false),GEOLOGY("Geology",true),PLATES("Plates / boundaries",true),
        BATHYMETRY("Bathymetry",false),CURRENTS("Currents",true),SEDIMENTS("Sediments",true),CRUST("Crust age",true);
        public final String label;public final boolean scientific;
        Layer(String label,boolean scientific) {this.label=label;this.scientific=scientific;}
        public String translationKey() {return "gui.realistic_worldgen.map.layer."+name().toLowerCase(Locale.ROOT);}
    }
    public record Camera(boolean regional,double yaw,double pitch,double zoom,double centerX,double centerZ,double span,
                         int side,int sea,Layer layer,MapStyle style,int level,MapProjection.Surface surface) {
        public Camera(boolean regional,double yaw,double pitch,double zoom,double centerX,double centerZ,double span,
                      double relief,int side,int sea,Layer layer,boolean colorblind,int level) {
            this(regional,yaw,pitch,zoom,centerX,centerZ,span,side,sea,layer,
                    MapStyle.defaults(colorblind?MapStyle.Palette.COLORBLIND:MapStyle.Palette.NATURAL).withRelief(relief),level,MapProjection.bounded(side));
        }
        public static Camera of(MapCamera camera,int sea,Layer layer,MapStyle style,int level) {
            return new Camera(camera.mode()==MapCamera.Mode.REGION,camera.yaw(),camera.pitch(),camera.globeZoom(),camera.centerX(),camera.centerZ(),
                    camera.span(),camera.side(),sea,layer,style,level,camera.surface());
        }
    }
    /** {@code START} is an offered start (the vanilla marker in the colour of its difficulty) and {@code DEFAULT_START} the one the
     *  game picks for you, which is that marker on the vanilla target cross. */
    public record Marker(double x,double z,int color,Shape shape,double heading) {
        public enum Shape {PLAYER,SPAWN,WAYPOINT,OTHER,START,DEFAULT_START}
    }
    public record Scene(List<AtlasStore.Cell> points,List<Marker> markers) {}
    public record Legend(String label,int color) {}
    /** Work counters for budget tests: triangles and lines never scale with planet size, only with the capped point count. */
    public record Stats(int cells,int triangles,int lines) {}
    /** Cube half-widths per metre of relief at exaggeration 1. */
    public static final double RELIEF_UNIT=.0005;
    public static final int MIN_TEXTURE=64, MAX_TEXTURE=1024;
    /** The biome id the planet map's own cells carry ({@link LoadingMap}): their colour is already the planet palette's, so the
     *  relief layer paints them as they are (sea by depth, land as {@link PlanetMapPalette} chose) rather than blending them
     *  towards a surveyed chunk's tint and an elevation ramp. A cell from a visited chunk never has it. */
    public static final String PLANET_BIOME="realistic_worldgen:planet_map";
    static boolean planet(AtlasSample p) {return p.biome().equals(PLANET_BIOME);}
    /** The planet map keeps the relief soft: the picture it follows has no hard shadows. */
    private static final double PLANET_RELIEF=.55;
    private static double soft(AtlasSample p,double light) {return planet(p)?1+(light-1)*PLANET_RELIEF:light;}
    private record Vertex(double x,double y,double z) {}
    private record Placed(AtlasSample sample,boolean full,int gx,int gz,double x,double z,double width,int wash) {}
    private final GlobeEngraving engraving;
    private final int size;
    private final int[] pixels;
    // Reuse at most one scratch z-buffer across frames (8 MiB at the texture cap).
    // Only the fresh pixel array escapes. Overlapping renders never share writable storage.
    private static final java.util.concurrent.atomic.AtomicReference<double[]> SPARE_DEPTH=
            new java.util.concurrent.atomic.AtomicReference<>();
    private final double[] depth;
    private final Camera camera;
    private final MapStyle style;
    private final Map<Long,Placed> index=new HashMap<>();
    private int triangles,lines;
    private MapRaster(int size,Camera camera) {this(size,camera,null);}
    private MapRaster(int size,Camera camera,int[] reuse) {
        if(size<MIN_TEXTURE||size>MAX_TEXTURE) throw new IllegalArgumentException("Map texture size outside budget");
        this.size=size;this.camera=camera;style=camera.style;pixels=reuse!=null&&reuse.length==size*size?reuse:new int[size*size];
        engraving=!camera.regional&&camera.layer==Layer.RELIEF&&style.palette()==MapStyle.Palette.NATURAL&&style.hillshade()
                ?new GlobeEngraving(camera.side,camera.sea,style,pixelsAcross(chunks()*16.0),camera.zoom>=GlobeChartInk.CLOSE_ZOOM):null;
        double[] spare=SPARE_DEPTH.getAndSet(null);
        depth=spare!=null&&spare.length>=pixels.length?spare:new double[pixels.length];
        Arrays.fill(depth,0,pixels.length,-Double.MAX_VALUE);
        Arrays.fill(pixels,style.background());
    }
    public static int[] render(int size,Camera camera,List<AtlasStore.Cell> points,int playerX,int playerZ,int spawnX,int spawnZ,boolean spawnKnown) {
        var markers=new ArrayList<Marker>();
        if(spawnKnown) markers.add(new Marker(spawnX,spawnZ,camera.style.spawn(),Marker.Shape.SPAWN,0));
        markers.add(new Marker(playerX,playerZ,camera.style.player(),Marker.Shape.PLAYER,Double.NaN));
        return render(size,camera,new Scene(points,markers));
    }
    public static int[] render(int size,Camera camera,Scene scene) {return prepare(size,camera,scene,AtlasStore.MAX_POINTS).pixels;}
    /** The caller exclusively owns reuse. A matching array is completely repainted and returned. */
    public static int[] render(int size,Camera camera,Scene scene,int[] reuse) {
        return prepare(size,camera,scene,AtlasStore.MAX_POINTS,reuse).pixels;
    }
    public static boolean chartCompatible(Camera cam,GlobeChart chart) {
        return chart!=null&&!cam.regional&&cam.layer==Layer.RELIEF&&cam.side==chart.side()&&cam.sea==chart.sea()
                &&cam.surface.wrapsX()==chart.wrapped()&&cam.surface.latitudeLongitude();
    }
    /** Public chart for the relief globe. Private observations remain in the survey
     *  for picking and other layers, never baked into the shared chart pigments. */
    public static int[] renderGlobe(int size,Camera cam,Scene scene,int[] reuse,GlobeChart chart) {
        if(!chartCompatible(cam,chart)) return render(size,cam,scene,reuse);
        if(scene.markers().size()>512) throw new IllegalArgumentException("Too many map markers");
        var raster=new MapRaster(size,cam,reuse);
        var ink=new GlobeChartInk(chart,cam);
        raster.globe(ink);
        var terrain=GlobeRelief.of(chart,cam.style.relief());
        terrain.draw(cam,ink,size,raster.pixels,raster.depth);
        for(var m:scene.markers()) raster.marker(m,terrain);
        SPARE_DEPTH.compareAndSet(null,raster.depth);
        return raster.pixels;
    }
    /** R472: the whole planet drawn from its own coarse fields on the loading screen, never sent over the network: up to
     *  {@link #PLANET_POINTS} points, four times a survey's budget, so the map is 128 cells across. */
    public static int[] renderPlanet(int size,Camera camera,Scene scene) {return prepare(size,camera,scene,PLANET_POINTS).pixels;}
    /** Same ownership as render with a reusable output, retaining the larger planet budget. */
    public static int[] renderPlanet(int size,Camera camera,Scene scene,int[] reuse) {
        return prepare(size,camera,scene,PLANET_POINTS,reuse).pixels;
    }
    public static int[] renderPlanet(int size,Camera camera,Scene scene,int limit) {
        return prepare(size,camera,scene,Math.min(MAX_PLANET_POINTS,limit)).pixels;
    }
    /** Complete row-major whole-planet grid. The 2D view reads nearest-cell colours; the cube uses a
     *  low-resolution six-face height mesh so mountains change its actual silhouette and occlusion. */
    public static int[] renderDensePlanet(int size,Camera camera,List<AtlasStore.Cell> points,int cells,List<Marker> markers) {
        return renderDensePlanet(size,camera,points,cells,markers,null);
    }
    public static int[] renderDensePlanet(int size,Camera camera,List<AtlasStore.Cell> points,int cells,List<Marker> markers,int[] preparedColors) {
        if(cells<1||points.size()!=cells*cells||points.size()>MAX_DENSE_POINTS) throw new IllegalArgumentException("Invalid dense planet grid");
        if(markers.size()>512) throw new IllegalArgumentException("Too many map markers");
        var raster=new MapRaster(size,camera);
        int[] colors=preparedColors==null?denseColors(camera,points,cells):preparedColors;
        if(colors.length!=points.size()) throw new IllegalArgumentException("Dense color grid does not match samples");
        if(!camera.regional) {
            raster.globe();
            raster.denseReliefFaces(points,cells,colors);
            for(var marker:markers) raster.marker(marker);
            SPARE_DEPTH.compareAndSet(null,raster.depth);
            return raster.pixels;
        }
        for(int py=0;py<size;py++) for(int px=0;px<size;px++) {
            double wx=camera.centerX+(px+.5-size*.5)/size*camera.span;
            double wz=camera.centerZ+(py+.5-size*.5)/size*camera.span;
            int gx=(int)Math.floor((wx+camera.side*.5)/camera.side*cells);
            int gz=(int)Math.floor((wz+camera.side*.5)/camera.side*cells);
            if(camera.surface.wrapsX()) gx=Math.floorMod(gx,cells);else if(gx<0||gx>=cells) continue;
            if(camera.surface.wrapsZ()) gz=Math.floorMod(gz,cells);else if(gz<0||gz>=cells) continue;
            int index=py*size+px;
            raster.pixels[index]=colors[gz*cells+gx];
        }
        raster.regionGrid();
        for(var marker:markers) raster.marker(marker);
        SPARE_DEPTH.compareAndSet(null,raster.depth);
        return raster.pixels;
    }
    private record CubeVertex(Vec3 point,Vertex screen) {}
    /** Four-sided face patches share vertices, including along cube edges. This avoids terrain triangles
     *  stretching across two faces or the collapsed polar row of an equirectangular map. */
    private void denseReliefFaces(List<AtlasStore.Cell> points,int cells,int[] colors) {
        int patches=Math.clamp(cells/4,12,48);
        double step=2.0/patches;
        Vec3 sun=new Vec3(-.45,.82,.35).normalized();
        for(int face=0;face<6;face++) {
            Vec3 normal=MapProjection.faceNormal(face);
            double faceLight=cubeFaceLight(normal,camera);
            CubeVertex[] upper=denseFaceRow(face,-1,step,patches,points,cells,camera,size);
            for(int row=0;row<patches;row++) {
                double v=-1+(row+.5)*step;
                CubeVertex[] lower=denseFaceRow(face,-1+(row+1)*step,step,patches,points,cells,camera,size);
                for(int col=0;col<patches;col++) {
                    double u=-1+(col+.5)*step;
                    double[] world=camera.surface.world(CubeProjection.direction(face,u,v));
                    if(world==null) continue;
                    int color=colors[denseIndex(world[0],world[1],cells)];
                    var a=upper[col];var b=upper[col+1];var c=lower[col+1];var d=lower[col];
                    triangle(a.screen,b.screen,c.screen,shade(color,terrainLight(a.point,b.point,c.point,normal,sun,faceLight)));
                    triangle(a.screen,c.screen,d.screen,shade(color,terrainLight(a.point,c.point,d.point,normal,sun,faceLight)));
                }
                upper=lower;
            }
        }
    }
    private static CubeVertex[] denseFaceRow(int face,double v,double step,int patches,List<AtlasStore.Cell> points,
                                             int cells,Camera camera,int size) {
        CubeVertex[] row=new CubeVertex[patches+1];
        for(int col=0;col<=patches;col++) {
            Vec3 direction=CubeProjection.direction(face,-1+col*step,v);
            double[] world=camera.surface.world(direction);
            double height=world==null?camera.sea:denseReliefHeight(points,cells,world[0],world[1],camera);
            Vec3 raised=MapProjection.onCube(direction,Math.max(0,height-camera.sea)*camera.style.relief()*RELIEF_UNIT+.002);
            double[] projected=toScreen(raised,camera,size);
            row[col]=new CubeVertex(raised,new Vertex(projected[0],projected[1],projected[2]));
        }
        return row;
    }
    private int denseIndex(double x,double z,int cells) {
        int gx=(int)Math.floor((x+camera.side*.5)/camera.side*cells);
        int gz=(int)Math.floor((z+camera.side*.5)/camera.side*cells);
        gx=camera.surface.wrapsX()?Math.floorMod(gx,cells):Math.clamp(gx,0,cells-1);
        gz=camera.surface.wrapsZ()?Math.floorMod(gz,cells):Math.clamp(gz,0,cells-1);
        return gz*cells+gx;
    }
    private static double denseReliefHeight(List<AtlasStore.Cell> points,int cells,double x,double z,Camera camera) {
        double fx=(x+camera.side*.5)/camera.side*cells-.5;
        double fz=(z+camera.side*.5)/camera.side*cells-.5;
        int x0=(int)Math.floor(fx),z0=(int)Math.floor(fz);
        double tx=fx-x0,tz=fz-z0;
        double a=denseHeightAt(points,cells,x0,z0,camera),b=denseHeightAt(points,cells,x0+1,z0,camera);
        double c=denseHeightAt(points,cells,x0,z0+1,camera),d=denseHeightAt(points,cells,x0+1,z0+1,camera);
        return (a+(b-a)*tx)*(1-tz)+(c+(d-c)*tx)*tz;
    }
    private static double denseHeightAt(List<AtlasStore.Cell> points,int cells,int x,int z,Camera camera) {
        x=camera.surface.wrapsX()?Math.floorMod(x,cells):Math.clamp(x,0,cells-1);
        z=camera.surface.wrapsZ()?Math.floorMod(z,cells):Math.clamp(z,0,cells-1);
        return Math.max(points.get(z*cells+x).sample().height(),camera.sea);
    }
    private static double terrainLight(Vec3 a,Vec3 b,Vec3 c,Vec3 face,Vec3 sun,double faceLight) {
        Vec3 normal=b.subtract(a).cross(c.subtract(a));
        double length=Math.sqrt(normal.dot(normal));
        if(length<1e-12) return faceLight;
        normal=normal.scale(1/length);
        if(normal.dot(face)<0) normal=normal.scale(-1);
        return Math.clamp(faceLight+.4*(normal.dot(sun)-face.dot(sun)),.48,1.15);
    }
    // A parallel slab ignores up to 1e-12 of travel per unit. Allow for that
    // over the camera ray, including inverse rotation at an exact face turn.
    // Otherwise even cos(pi/2) can put a rear pin just outside its occluder.
    // At a grazing fold the entry and exit coincide to the same precision.
    private static final double PARALLEL=1e-12, HIT_EPS=8*PARALLEL, SLAB_LIMIT=1+HIT_EPS;

    /** Orthographic ray against a unit cube in object space. A real face intersection drives both drawing and picking. */
    private static Vec3 cubeHit(Vec3 origin,Vec3 direction) {
        double t=cubeHitDistance(origin.x(),origin.y(),origin.z(),direction.x(),direction.y(),direction.z());
        return Double.isFinite(t)?origin.add(direction.scale(t)):null;
    }
    // A component this small can magnify a few ulps beyond HIT_EPS.
    private static final double GRAZING=1e-3;
    private static double cubeHitDistance(double ox,double oy,double oz,double dx,double dy,double dz) {
        double enter=Double.NEGATIVE_INFINITY,exit=Double.POSITIVE_INFINITY,stable=enter;
        for(int axis=0;axis<3;axis++) {
            double o=axis==0?ox:axis==1?oy:oz;
            double d=axis==0?dx:axis==1?dy:dz;
            if(Math.abs(d)<PARALLEL) {if(Math.abs(o)>SLAB_LIMIT) return Double.NaN;continue;}
            double a=(-1-o)/d,b=(1-o)/d;
            double near=Math.min(a,b);
            if(Math.abs(d)>=GRAZING) stable=Math.max(stable,near);
            enter=Math.max(enter,near);exit=Math.min(exit,Math.max(a,b));
        }
        return cubeEntry(ox,oy,oz,dx,dy,dz,enter,exit,stable);
    }
    private static double cubeEntry(double ox,double oy,double oz,double dx,double dy,double dz,
                                    double enter,double exit,double stable) {
        if(exit<0) return Double.NaN;
        // At a corner both limiting slabs may be almost parallel. Prefer
        // the entry on the third face only if it lies on the whole cube.
        if(stable<enter&&onCube(ox,oy,oz,dx,dy,dz,stable)) return stable;
        if(enter-HIT_EPS>exit) return grazingHit(ox,oy,oz,dx,dy,dz,enter,exit);
        return enter>=0?enter:exit;
    }
    // Dividing by a nearly parallel component can turn a few ulps of
    // position error into a large time error. At a grazing edge test both
    // candidate endpoints in cube coordinates, leaving the ray unchanged.
    private static final double ROUND_LIMIT=1+16*Math.ulp(1.);
    private static double grazingHit(double ox,double oy,double oz,double dx,double dy,double dz,double enter,double exit) {
        if(onCube(ox,oy,oz,dx,dy,dz,enter)) return enter;
        return onCube(ox,oy,oz,dx,dy,dz,exit)?exit:Double.NaN;
    }
    private static boolean onCube(double ox,double oy,double oz,double dx,double dy,double dz,double t) {
        return (Math.abs(dx)<PARALLEL||Math.abs(ox+t*dx)<=ROUND_LIMIT)
                &&(Math.abs(dy)<PARALLEL||Math.abs(oy+t*dy)<=ROUND_LIMIT)
                &&(Math.abs(dz)<PARALLEL||Math.abs(oz+t*dz)<=ROUND_LIMIT);
    }
    private static double cubeFaceLight(Vec3 hit,Camera camera) {
        Vec3 normal;
        double x=Math.abs(hit.x()),y=Math.abs(hit.y()),z=Math.abs(hit.z());
        if(x>=y&&x>=z) normal=new Vec3(Math.signum(hit.x()),0,0);
        else if(y>=z) normal=new Vec3(0,Math.signum(hit.y()),0);
        else normal=new Vec3(0,0,Math.signum(hit.z()));
        Vec3 view=MapCamera.rotate(normal,camera.yaw,camera.pitch);
        return Math.clamp(.68+.32*(.65*view.z()-.35*view.x()+.25*view.y()),.55,1.06);
    }
    /** Camera-independent color and relief cache for one prepared layer/style. */
    public static int[] denseColors(Camera camera,List<AtlasStore.Cell> points,int cells) {
        if(cells<1||points.size()!=cells*cells) throw new IllegalArgumentException("Invalid dense planet grid");
        int[] colors=new int[points.size()];double width=camera.side/(double)cells;
        for(int z=0;z<cells;z++) for(int x=0;x<cells;x++) {
            int at=z*cells+x;var sample=points.get(at).sample();double light=1;
            if(camera.style.hillshade()&&camera.layer!=Layer.CURRENTS) {
                double west=denseHeight(points,cells,x-1,z,camera.sea),east=denseHeight(points,cells,x+1,z,camera.sea);
                double north=denseHeight(points,cells,x,z-1,camera.sea),south=denseHeight(points,cells,x,z+1,camera.sea);
                light=lambert((east-west)/(2*width),(south-north)/(2*width),width,camera.style.relief());
            }
            colors[at]=shade(color(sample,camera.layer,camera.style,camera.sea),soft(sample,light));
        }
        return colors;
    }
    private static double denseHeight(List<AtlasStore.Cell> points,int cells,int x,int z,int sea) {
        x=Math.clamp(x,0,cells-1);z=Math.clamp(z,0,cells-1);
        return Math.max(points.get(z*cells+x).sample().height(),sea);
    }
    public static final int PLANET_POINTS=128*128;
    /** The most a whole-planet view may draw, at any resolution. The spawn screen asks for more cells than the loading
     *  screen; this is what stops a request turning into an unbounded raster. */
    public static final int MAX_PLANET_POINTS=320*320;
    /** Dense cached maps retain no hashes or terrain triangles and may use the model's complete 512² grid. */
    public static final int MAX_DENSE_POINTS=512*512;
    public static Stats measure(int size,Camera camera,Scene scene) {var r=prepare(size,camera,scene,AtlasStore.MAX_POINTS);return new Stats(r.index.size(),r.triangles,r.lines);}
    private static MapRaster prepare(int size,Camera camera,Scene scene,int limit) {
        return prepare(size,camera,scene,limit,null);
    }
    private static MapRaster prepare(int size,Camera camera,Scene scene,int limit,int[] reuse) {
        if(scene.points().size()>limit) throw new IllegalArgumentException("Too many map points");
        if(scene.markers().size()>512) throw new IllegalArgumentException("Too many map markers");
        var raster=new MapRaster(size,camera,reuse);
        raster.place(scene.points());
        raster.buildGrid();
        if(camera.regional) raster.regionGrid();
        else {
            raster.markFolds();
            raster.globe();
        }
        for(var placed:raster.index.values()) raster.cell(placed);
        if(raster.folds!=null) raster.fillFolds();
        raster.overlays();
        for(var marker:scene.markers()) raster.marker(marker);
        SPARE_DEPTH.compareAndSet(null,raster.depth);
        return raster;
    }
    private int chunks() {return 1<<camera.level;}
    private int halfChunks() {return (camera.side+31)/32;}
    private static long key(int gx,int gz) {return ((long)gx<<32)^(gz&0xffffffffL);}
    private void place(List<AtlasStore.Cell> points) {
        int chunks=chunks(),half=halfChunks();
        for(var cell:points) {
            var s=cell.sample();
            int gx=Math.floorDiv(s.chunkX()+half,chunks),gz=Math.floorDiv(s.chunkZ()+half,chunks);
            // At coarse LOD the sole coloured point is an actual surveyed chunk, never the enclosing unsurveyed cell.
            boolean full=cell.explored()==(long)chunks*chunks;
            double x=full?(gx*chunks-half)*16.0:s.chunkX()*16.0,z=full?(gz*chunks-half)*16.0:s.chunkZ()*16.0;
            int wash=engraving!=null&&full&&!planet(s)?engraving.wash(s):0;
            index.put(key(gx,gz),new Placed(s,full,gx,gz,x,z,full?chunks*16.0:16,wash));
        }
    }
    // DENSE-GRID FAST PATH. Both whole-planet views lay their cells on one contiguous gx/gz grid, and the raster's hot
    // loop is lookups on it: four corner heights a cell, and four more inside each of the four corner shades. Through a
    // HashMap those are twenty-odd boxed-Long hashes a cell, which is most of the frame. On a contiguous grid they are
    // array indices instead. A partly explored atlas is not contiguous, so the map stays as the fallback.
    private Placed[] cells;
    private Vertex[] projected;
    private double[] cornerCache;
    private boolean[] cornerKnown;
    private int gridX0,gridZ0,gridW,gridH;
    private void buildGrid() {
        if(index.isEmpty()) return;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE,fullCount=0;
        for(var p:index.values()) {
            if(p.full) fullCount++;
            minX=Math.min(minX,p.gx);maxX=Math.max(maxX,p.gx);
            minZ=Math.min(minZ,p.gz);maxZ=Math.max(maxZ,p.gz);
        }
        // One cell of margin on every side, because a corner reads the cells north and west of it.
        long w=(long)maxX-minX+3,h=(long)maxZ-minZ+3;
        if(w<=0||h<=0||w*h>(1L<<21)||w*h<index.size()) return;
        gridX0=minX-1;gridZ0=minZ-1;gridW=(int)w;gridH=(int)h;
        cells=new Placed[gridW*gridH];
        // Only cache dense globe meshes. A sparse survey can span millions of empty slots.
        if(!camera.regional && cells.length<=2*Math.min(fullCount,AtlasStore.MAX_POINTS))
            projected=new Vertex[cells.length];
        cornerCache=new double[gridW*gridH];cornerKnown=new boolean[gridW*gridH];
        for(var p:index.values()) cells[(p.gz-gridZ0)*gridW+(p.gx-gridX0)]=p;
    }
    private int slot(int gx,int gz) {
        int x=gx-gridX0,z=gz-gridZ0;
        return x<0||z<0||x>=gridW||z>=gridH?-1:z*gridW+x;
    }
    private Placed full(int gx,int gz) {
        if(cells!=null) {int at=slot(gx,gz);if(at<0) return null;var p=cells[at];return p!=null&&p.full?p:null;}
        var p=index.get(key(gx,gz));return p!=null&&p.full?p:null;
    }
    private double reliefHeight(AtlasSample s) {return Math.max(s.height(),camera.sea);}
    private final Map<Long,Double> corners=new HashMap<>();
    /** Mean height of the explored cells sharing a mesh corner; the corner at (gx,gz) is the north-west one of cell (gx,gz). */
    private double corner(int gx,int gz,double fallback) {
        double mean;
        int at=cells!=null?slot(gx,gz):-1;
        if(at>=0) {
            if(cornerKnown[at]) mean=cornerCache[at];
            else {mean=meanCorner(gx,gz);cornerCache[at]=mean;cornerKnown[at]=true;}
        } else if(cells!=null) mean=meanCorner(gx,gz);
        else mean=corners.computeIfAbsent(key(gx,gz),k->meanCorner(gx,gz));
        return Double.isNaN(mean)?fallback:mean;
    }
    private double meanCorner(int gx,int gz) {
        double sum=0;int count=0;
        for(int dz=-1;dz<=0;dz++) for(int dx=-1;dx<=0;dx++) {var p=full(gx+dx,gz+dz);if(p!=null) {sum+=reliefHeight(p.sample);count++;}}
        return count==0?Double.NaN:sum/count;
    }
    /** Shade at a mesh corner, from central differences of the neighbouring corners. A neighbour with no explored
     *  ground takes this corner's own height, so the edge of the survey is never shaded as a slope that was not seen. */
    private double vertexShade(int gx,int gz,double here,double width) {
        double west=corner(gx-1,gz,here),east=corner(gx+1,gz,here),north=corner(gx,gz-1,here),south=corner(gx,gz+1,here);
        return lambert((east-west)/(2*width),(south-north)/(2*width),width,style.relief());
    }
    // Cull only the draw. Keep the full survey for slope, shared edges and river connectivity.
    private boolean outside(Placed p,double margin) {
        double reach=camera.span*.5+margin;
        return p.x>camera.centerX+reach||p.z>camera.centerZ+reach
                ||p.x+p.width<camera.centerX-reach||p.z+p.width<camera.centerZ-reach;
    }
    // Full cells share the same corner height and position for this raster only.
    // Partial samples, overlay strokes and wall bases have independent heights.
    private Vertex meshCorner(int slot,double x,double z,double height) {
        Vertex v=projected[slot];
        if(v==null) projected[slot]=v=world(x,z,height);
        return v;
    }
    // One pen per raster. Only full survey samples can supply neighbouring pigment.
    private GlobeEngraving pen(Placed p) {
        if(p.wash==0) return null;
        if(engraving.bound(p.gx,p.gz)) return engraving;
        engraving.bind(p.gx,p.gz,p.x,p.z,p.width,p.sample);
        int count=(int)Math.round(camera.side/p.width);
        boolean wrap=camera.surface.wrapsX()&&camera.surface.latitudeLongitude()&&count>0&&count*p.width==camera.side;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int gx=wrap?Math.floorMod(p.gx+dx,count):p.gx+dx;
            var n=full(gx,p.gz+dz);
            engraving.neighbour(4+dz*3+dx,n==null?0:n.wash,n==null?null:n.sample);
        }
        return engraving;
    }
    private void cell(Placed p) {
        if(camera.regional&&outside(p,camera.span/size)) return;
        var s=p.sample;int color=p.wash!=0?p.wash:color(s,camera.layer,style,camera.sea);
        double h=reliefHeight(s);
        double h00=h,h10=h,h11=h,h01=h,s00=1,s10=1,s11=1,s01=1;
        if(p.full) {
            h00=corner(p.gx,p.gz,h);h10=corner(p.gx+1,p.gz,h);h11=corner(p.gx+1,p.gz+1,h);h01=corner(p.gx,p.gz+1,h);
            // Per-corner shading interpolated across each triangle: slopes and ridges read as continuous lit and shaded
            // faces rather than one tone per chunk.
            if(style.hillshade()&&camera.layer!=Layer.CURRENTS) {
                s00=vertexShade(p.gx,p.gz,h00,p.width);s10=vertexShade(p.gx+1,p.gz,h10,p.width);
                s11=vertexShade(p.gx+1,p.gz+1,h11,p.width);s01=vertexShade(p.gx,p.gz+1,h01,p.width);
                s00=soft(s,s00);s10=soft(s,s10);s11=soft(s,s11);s01=soft(s,s01);
            }
        }
        double x0=p.x,z0=p.z,x1=p.x+p.width,z1=p.z+p.width;
        Vertex a,b,c,d;
        if(projected!=null && p.full) {
            int nw=slot(p.gx,p.gz);
            a=meshCorner(nw,x0,z0,h00);b=meshCorner(nw+1,x1,z0,h10);
            c=meshCorner(nw+gridW+1,x1,z1,h11);d=meshCorner(nw+gridW,x0,z1,h01);
        } else {
            a=world(x0,z0,h00);b=world(x1,z0,h10);c=world(x1,z1,h11);d=world(x0,z1,h01);
        }
        if(camera.regional) regionalCell(a,b,c,d,color,s00,s10,s11,s01);
        else {
            // On a globe the shared corners can be far below either cell's peak.
            // Ink the visible triangles themselves, with the same depth as their terrain.
            boolean shore=p.full&&style.coastlines()&&!planet(s)&&camera.layer!=Layer.CURRENTS;
            boolean east=shore&&coast(s,full(p.gx+1,p.gz));
            boolean south=shore&&coast(s,full(p.gx,p.gz+1));
            boolean west=shore&&coast(s,full(p.gx-1,p.gz));
            boolean north=shore&&coast(s,full(p.gx,p.gz-1));
            double radius=shore&&thick(p.width)?1:.5;
            var pen=pen(p);
            shadedTriangle(a,b,c,color,s00,s10,s11,north,east,false,radius,pen,true);
            shadedTriangle(a,c,d,color,s00,s11,s01,false,south,west,radius,pen,false);
        }
        if(Math.abs(a.x-c.x)<1.5&&Math.abs(a.y-c.y)<1.5) dot(world(x0+p.width/2,z0+p.width/2,h),color,camera.regional?0:1);
        if(!camera.regional&&p.full&&style.relief()>0) {
            int wall=shade(color,.5);
            if(full(p.gx,p.gz-1)==null) wall(a,b,x0,z0,x1,z0,wall);
            if(full(p.gx+1,p.gz)==null) wall(b,c,x1,z0,x1,z1,wall);
            if(full(p.gx,p.gz+1)==null) wall(c,d,x1,z1,x0,z1,wall);
            if(full(p.gx-1,p.gz)==null) wall(d,a,x0,z1,x0,z0,wall);
        }
    }
    private static boolean coast(AtlasSample sample,Placed other) {
        return other!=null&&!planet(other.sample)&&sample.has(AtlasSample.WATER)!=other.sample.has(AtlasSample.WATER);
    }
    /** A wall from a raised edge down to sea-level radius where known ground ends. */
    private void wall(Vertex topA,Vertex topB,double xa,double za,double xb,double zb,int color) {
        Vertex baseA=world(xa,za,camera.sea),baseB=world(xb,zb,camera.sea);
        triangle(topA,topB,baseB,color);triangle(topA,baseB,baseA,color);
    }
    /** Whole-cell shading from the four corner heights, at exaggeration 1. Kept for tests and tools. */
    static double hillshade(double h00,double h10,double h11,double h01,double width) {
        return lambert(((h10+h11)-(h00+h01))/(2*width),((h01+h11)-(h00+h10))/(2*width),width,1);
    }
    /** Lambertian shading of a surface gradient under a north-west light 45 degrees up; flat ground returns exactly 1.
     *  The relief-exaggeration setting scales slopes (0 draws flat), and the exaggeration also grows with the square
     *  root of cell width so coarse whole-planet cells, whose true slopes are tiny, still read as relief. */
    static double lambert(double dhdx,double dhdz,double width,double relief) {
        double k=relief*Math.max(1,Math.sqrt(width/16));
        double nx=-dhdx*k,nz=-dhdz*k,length=Math.sqrt(nx*nx+1+nz*nz),ly=Math.sqrt(.5);
        double light=Math.max(0,(-.5*nx+ly-.5*nz)/length)/ly;
        return Math.clamp(.3+.7*light,.3,1.35);
    }
    private void overlays() {
        for(var p:index.values()) {
            if(!p.full||camera.regional&&outside(p,p.width*.5+2*camera.span/size)) continue;
            var s=p.sample;
            // Each shared edge is visited once, from the cell on its west or north side.
            var east=full(p.gx+1,p.gz);var south=full(p.gx,p.gz+1);
            for(var other:new Placed[]{east,south}) {
                if(other==null) continue;
                boolean vertical=other==east;
                double ex=vertical?p.x+p.width:p.x,ez=vertical?p.z:p.z+p.width,fx=p.x+p.width,fz=p.z+p.width;
                var o=other.sample;
                if(camera.regional&&style.coastlines()&&!planet(s)&&s.has(AtlasSample.WATER)!=o.has(AtlasSample.WATER)&&camera.layer!=Layer.CURRENTS)
                    edge(ex,ez,fx,fz,Math.max(reliefHeight(s),reliefHeight(o)),style.coast());
                if(camera.layer==Layer.PLATES&&s.plate()!=o.plate()) edge(ex,ez,fx,fz,Math.max(reliefHeight(s),reliefHeight(o)),0xfff4f4f4);
                // Divides separate land catchments. Open sea carries a basin id per sampled column, and drawing those drew a grid over the ocean.
                if(camera.layer==Layer.RIVERS&&s.basin()!=0&&o.basin()!=0&&s.basin()!=o.basin()&&!s.has(AtlasSample.WATER)&&!o.has(AtlasSample.WATER)) edge(ex,ez,fx,fz,Math.max(reliefHeight(s),reliefHeight(o)),0xffd9c27a);
                if(camera.layer==Layer.GEOLOGY&&s.province()!=o.province()&&s.province()>=0&&o.province()>=0)
                    edge(ex,ez,fx,fz,Math.max(reliefHeight(s),reliefHeight(o)),0xff1d1d1d);
            }
            // Lines only through land a river crosses. Sampled flow is the discharge of the NEAREST reach, so it is
            // high across a whole valley and cannot say where the channel is; river-flagged water is tinted instead,
            // because joining every chunk of a wide river's water drew a lattice rather than a channel.
            boolean river=s.has(AtlasSample.RIVER)&&!s.has(AtlasSample.WATER);
            // The relief globe has geographic river pigment. A survey-centre
            // connector would also paint a square lattice while the chart loads.
            if(river&&layerShowsWater()&&(camera.regional||camera.layer!=Layer.RELIEF)) {
                var center=world(p.x+p.width/2,p.z+p.width/2,reliefHeight(s)+.5);boolean joined=false;
                for(int[] step:new int[][]{{1,0},{0,1},{-1,0},{0,-1}}) {
                    var n=full(p.gx+step[0],p.gz+step[1]);
                    if(n==null||!n.sample.has(AtlasSample.RIVER)) continue;
                    joined=true;
                    if(step[0]+step[1]>0) line(center,world(n.x+n.width/2,n.z+n.width/2,reliefHeight(n.sample)+.5),planet(s)?PlanetMapPalette.river():style.river(),bias(),thick(Math.min(p.width,n.width)));
                }
                if(!joined) dot(center,planet(s)?PlanetMapPalette.river():style.river(),Math.max(0,(int)Math.min(1,pixelsAcross(p.width)/8)));
            }
            if(camera.layer==Layer.CURRENTS&&camera.regional) {
                double magnitude=Math.hypot(s.currentX(),s.currentZ()),length=Math.min(5,pixelsAcross(p.width)*.45);
                if(magnitude>.01&&length>=1.5) {
                    var center=world(p.x+p.width/2,p.z+p.width/2,reliefHeight(s)+1);
                    line(center,new Vertex(center.x+s.currentX()/magnitude*length,center.y+s.currentZ()/magnitude*length,center.z),0xfff7f0ce,bias());
                }
            }
        }
    }
    private boolean layerShowsWater() {return camera.layer==Layer.RELIEF||camera.layer==Layer.BIOME||camera.layer==Layer.RIVERS||camera.layer==Layer.BATHYMETRY;}
    private double pixelsAcross(double blocks) {
        return camera.regional?blocks/camera.span*size:blocks/(camera.side/8.0)*size*MapCamera.GLOBE_SCALE*camera.zoom;
    }
    /** Overlays sit on the mesh. The regional view is top-down, so there they must win outright over any relief height. */
    private double bias() {return camera.regional?5000:.004;}
    /** A shared cell edge, pulled in slightly at both ends so a rounded end pixel cannot land in a diagonal neighbour that was never explored. */
    private void edge(double x0,double z0,double x1,double z1,double h,int color) {
        boolean thick=thick(Math.hypot(x1-x0,z1-z0));
        Vertex a=world(x0,z0,h),b=world(x1,z1,h);
        if(camera.regional) {
            if(thick) {regionalEdge(a,b,color);return;}
            // A shared edge's pixels fall in one of the two cells it separates, both explored by construction.
            double length=Math.hypot(b.x-a.x,b.y-a.y);if(length<1.5) return;
            double dx=(b.x-a.x)*.75/length,dy=(b.y-a.y)*.75/length;
            a=new Vertex(a.x+dx,a.y+dy,a.z);b=new Vertex(b.x-dx,b.y-dy,b.z);
        }
        line(a,b,color,bias(),thick);
    }
    // Regional shared edges run east or south between two fully explored cells at least
    // three texels wide. Cover [axis-1,axis+1] continuously so committing a new raster
    // cannot snap a two-texel boundary by a whole texel. Visit each texel only once.
    private void regionalEdge(Vertex a,Vertex b,int color) {
        lines++;
        boolean vertical=a.x==b.x;
        double axis=vertical?a.x:a.y;
        int center=(int)Math.floor(axis);
        double fraction=axis-center;
        int first=Math.max(0,(int)Math.floor((vertical?a.y:a.x)+.75));
        int last=Math.min(size-1,(int)Math.floor((vertical?b.y:b.x)-.75));
        if(first>last) return;
        double z=a.z+bias();
        for(int offset=-1;offset<=1;offset++) {
            int at=center+offset;
            double weight=offset<0?1-fraction:offset>0?fraction:1;
            if(at<0||at>=size||weight==0) continue;
            int index=vertical?first*size+at:at*size+first;
            int step=vertical?size:1;
            for(int p=first;p<=last;p++,index+=step) if(z>=depth[index]) {
                pixels[index]=weight==1?color:mix(pixels[index],color,weight);
                depth[index]=z;
            }
        }
    }
    private static int faceIndex(double x,double y,double z) {
        double ax=Math.abs(x),ay=Math.abs(y),az=Math.abs(z);
        if(ax>=ay&&ax>=az) return x>=0?0:1;
        if(ay>=az) return y>=0?2:3;
        return z>=0?4:5;
    }
    // The equirectangular mesh joins raised corners with straight chords. Where a cell
    // folds onto another face its chord can pass *behind* the unit cube. Back the fold
    // with the actual front hit, never a neighbour or a partially surveyed coarse cell.
    // Keep the cube's depth so relief, meridians and far-side occlusion work as before.
    // At most one bit per texel. Each successful depth write removes its texel,
    // including graticules and the world edge, even if their colours match the base.
    private BitSet folds;
    private void fillFolds() {
        int half=halfChunks(),width=chunks();
        for(int i=folds.nextSetBit(0);i>=0;i=folds.nextSetBit(i+1)) {
            if(depth[i]==-Double.MAX_VALUE) continue;
            double[] world=unproject(size,camera,i%size+.5,i/size+.5);
            if(world==null) continue;
            int cx=(int)Math.floor(world[0]/16),cz=(int)Math.floor(world[1]/16);
            if(world[0]>=camera.side*.5) cx=camera.surface.wrapsX()?-half:half-1;
            if(world[1]>=camera.side*.5) cz=half-1;
            Placed p=full(Math.floorDiv(cx+half,width),Math.floorDiv(cz+half,width));
            if(p!=null) {
                var pen=pen(p);
                double x=world[0]>=camera.side*.5&&camera.surface.wrapsX()?world[0]-camera.side:world[0];
                pixels[i]=pen==null?color(p.sample,camera.layer,style,camera.sea)
                        :pen.ink((x-p.x)/p.width,(world[1]-p.z)/p.width,1,false);
            }
        }
        folds=null;
    }
    private void markFolds() {
        if(!camera.surface.latitudeLongitude()) return;
        int width=chunks()*16;
        boolean cutsMeridian=camera.side%(8*width)!=0;
        // Latitude spans pi, longitude 2*pi. From a cell centre the maximum
        // angular distance is bounded by half the diagonal in that chart.
        double arc=Math.sqrt(5)*Math.PI*.5*width/camera.side;
        // Radial projection onto each face has operator norm 1/cos(angle)^2,
        // at most 3 at a cube corner. The equiangular face transform
        // scales by at most 4/pi. Rotation cannot increase this bound.
        double reach=(12/Math.PI)*arc*size*MapCamera.GLOBE_SCALE*camera.zoom;
        double start=camera.side*Math.atan(Math.sqrt(.5))/Math.PI;
        for(var p:index.values()) if(p.full) {
            double x=p.x+width*.5,z=p.z+width*.5;
            if(!cutsMeridian&&(Math.abs(z)+width*.5<start||Math.abs(z)-width*.5>camera.side*.25)) continue;
            var d=camera.surface.direction(x,z);
            var geographic=MapProjection.geographic(d).normalized();
            double ax=Math.abs(geographic.x()),ay=Math.abs(geographic.y()),az=Math.abs(geographic.z());
            // Two absolute components tie on a fold, with gradient at most sqrt(2).
            if(Math.abs(ay-Math.max(ax,az))>Math.sqrt(2)*arc
                    &&(!cutsMeridian||Math.abs(ax-az)>Math.sqrt(2)*arc)) continue;
            Vertex center=project(MapProjection.onCube(d,0));
            int left=Math.max(0,(int)Math.floor(center.x-reach)),right=Math.min(size,(int)Math.ceil(center.x+reach));
            int top=Math.max(0,(int)Math.floor(center.y-reach)),bottom=Math.min(size,(int)Math.ceil(center.y+reach));
            if(left>=right||top>=bottom) continue;
            if(folds==null) folds=new BitSet(pixels.length);
            for(int row=top;row<bottom;row++) folds.set(row*size+left,row*size+right);
        }
    }
    private void globe() {globe(null);}
    private void globe(GlobeChartInk chart) {
        double scale=size*MapCamera.GLOBE_SCALE*camera.zoom;
        Vec3 ray=MapCamera.unrotate(new Vec3(0,0,-1),camera.yaw,camera.pitch);
        // The cube has six flat faces. Rotate their normals once, and factor the same
        // inverse camera transform as unproject() by scanline instead of per texel.
        double cs=Math.cos(camera.yaw),sn=Math.sin(camera.yaw),cp=Math.cos(camera.pitch),sp=Math.sin(camera.pitch);
        int[] faces=new int[6];
        for(int f=0;f<6;f++) {
            Vec3 n=MapProjection.faceNormal(f);
            faces[faceIndex(n.x(),n.y(),n.z())]=shade(style.unexplored(),cubeFaceLight(n,camera));
        }
        // Project the unit cube onto the two screen axes. The extrema of each
        // row of the rotation matrix over [-1,1]^3 are its absolute row sum.
        // Leave a guard pixel. Raised terrain and markers still use the full canvas.
        double halfWidth=Math.abs(cs)+Math.abs(sn);
        double halfHeight=Math.abs(cp)+Math.abs(sp)*halfWidth;
        int left=Math.max(0,(int)(size*.5-scale*halfWidth)-1);
        int top=Math.max(0,(int)(size*.5-scale*halfHeight)-1);
        // All orthographic rays share the same slab order. Reuse the Y slab for
        // a scanline and keep exact division for X/Z to preserve edge ties.
        double dx=ray.x(),dy=ray.y(),dz=ray.z();
        boolean parallelX=Math.abs(dx)<PARALLEL,parallelZ=Math.abs(dz)<PARALLEL;
        boolean stableX=Math.abs(dx)>=GRAZING,stableY=Math.abs(dy)>=GRAZING,stableZ=Math.abs(dz)>=GRAZING;
        boolean grazing=!stableX||!stableZ||(!stableY&&Math.abs(dy)>=PARALLEL);
        double nx=dx>0?-1:1,ny=dy>0?-1:1,nz=dz>0?-1:1;
        // Column terms are independent of the row. Keep the original order of
        // operations rather than accumulating a stride, especially at face seams.
        double[] horizontal=new double[2*size];
        for(int x=left;x<size-left;x++) {
            double screenX=(x+.5-size*.5)/scale;
            horizontal[2*x]=screenX*cs;horizontal[2*x+1]=screenX*sn;
        }
        for(int y=top;y<size-top;y++) {
            double screenY=-(y+.5-size*.5)/scale;
            double oy=screenY*cp+4*sp,z=-screenY*sp+4*cp;
            double nearY=Double.NEGATIVE_INFINITY,farY=Double.POSITIVE_INFINITY;
            if(Math.abs(dy)<PARALLEL) {
                if(Math.abs(oy)>SLAB_LIMIT) continue;
            } else {
                nearY=(ny-oy)/dy;farY=(-ny-oy)/dy;
            }
            for(int x=left;x<size-left;x++) {
                double ox=horizontal[2*x]-z*sn,oz=horizontal[2*x+1]+z*cs;
                // Reuse the scanline Y slab even for near-axis poses. Parallel
                // slabs constrain the origin only, just as in cubeHitDistance.
                if((parallelX&&Math.abs(ox)>SLAB_LIMIT)||(parallelZ&&Math.abs(oz)>SLAB_LIMIT)) continue;
                double nearX=parallelX?Double.NEGATIVE_INFINITY:(nx-ox)/dx;
                double nearZ=parallelZ?Double.NEGATIVE_INFINITY:(nz-oz)/dz;
                double farX=parallelX?Double.POSITIVE_INFINITY:(-nx-ox)/dx;
                double farZ=parallelZ?Double.POSITIVE_INFINITY:(-nz-oz)/dz;
                double t=Math.max(Math.max(nearX,nearY),nearZ);
                if(grazing) {
                    double stable=Math.max(stableX?nearX:Double.NEGATIVE_INFINITY,
                            Math.max(stableY?nearY:Double.NEGATIVE_INFINITY,stableZ?nearZ:Double.NEGATIVE_INFINITY));
                    t=cubeEntry(ox,oy,oz,dx,dy,dz,t,Math.min(farY,Math.min(farX,farZ)),stable);
                } else {
                    double limit=t-HIT_EPS;
                    if(limit>farY||limit>farX||limit>farZ)
                        t=grazingHit(ox,oy,oz,dx,dy,dz,t,Math.min(farY,Math.min(farX,farZ)));
                }
                if(!Double.isFinite(t)) continue;
                double hx=ox+dx*t,hy=oy+dy*t,hz=oz+dz*t;
                int index=y*size+x;
                depth[index]=hy*sp+(-hx*sn+hz*cs)*cp;
                int face=faceIndex(hx,hy,hz);
                pixels[index]=chart==null?faces[face]:chart.paint(hx,hy,hz,face);
            }
        }
        var surface=camera.surface;
        if(!surface.latitudeLongitude()) return;
        if(chart!=null&&!style.graticule()) return;
        if(style.graticule()) {
            polyline(-camera.side/2.0,0,camera.side/2.0,0,style.grid(),false);
            polyline(0,-camera.side/2.0,0,camera.side/2.0,style.grid(),false);
        }
        // The finite square's edge: its X edges meet on the far meridian and its Z edges collapse to the poles
        // that meridian joins. A wrapped planet's seam lies in the same place but is dashed, because it is crossed, not met.
        polyline(camera.side/2.0-1e-6,-camera.side/2.0,camera.side/2.0-1e-6,camera.side/2.0,style.edge(),!surface.bordered());
    }
    private void polyline(double x0,double z0,double x1,double z1,int color,boolean dashed) {
        int segments=Math.clamp(size/8,64,128);Vertex previous=null;
        for(int i=0;i<=segments;i++) {
            double t=i/(double)segments;
            var v=project(MapProjection.onCube(camera.surface.direction(x0+(x1-x0)*t,z0+(z1-z0)*t),.0025));
            if(previous!=null&&(!dashed||i%2==0)) line(previous,v,color,.004);
            previous=v;
        }
    }
    private Vertex project(Vec3 p) {double[] v=toScreen(p,camera,size);return new Vertex(v[0],v[1],v[2]);}
    private static double[] toScreen(Vec3 p,Camera camera,int size) {
        var r=MapCamera.rotate(p,camera.yaw,camera.pitch);
        double scale=size*MapCamera.GLOBE_SCALE*camera.zoom;
        return new double[]{size*.5+r.x()*scale,size*.5-r.y()*scale,r.z()};
    }
    private Vertex world(double x,double z,double h) {
        if(camera.regional) return new Vertex((x-camera.centerX)/camera.span*size+size*.5,
                (z-camera.centerZ)/camera.span*size+size*.5,h);
        return project(MapProjection.onCube(camera.surface.direction(x,z),Math.max(0,h-camera.sea)*style.relief()*RELIEF_UNIT+.002));
    }
    /** Texture position, depth and visibility of a block position: used to place labels beside raster markers. */
    public static double[] screen(int size,Camera camera,double x,double z,double h) {
        var raster=new Probe(size,camera);var v=raster.at(x,z,h);
        boolean visible=camera.regional?v.x>=0&&v.y>=0&&v.x<size&&v.y<size:v.z>0;
        return new double[]{v.x,v.y,v.z,visible?1:0};
    }
    /** The painted chart supplies its own anchor height. A marker is visible
     * only if no cube face or raised ridge stands between it and the eye. */
    public static double[] screen(int size,Camera camera,double x,double z,double h,GlobeChart chart) {
        if(!chartCompatible(camera,chart)) return screen(size,camera,x,z,h);
        var terrain=GlobeRelief.of(chart,camera.style.relief());
        Vec3 point=terrain.point(camera.surface.direction(x,z));
        var v=toScreen(point,camera,size);
        return new double[]{v[0],v[1],v[2],chartVisible(camera,terrain,point)?1:0};
    }
    private static boolean chartVisible(Camera camera,GlobeRelief terrain,Vec3 point) {
        Vec3 ray=MapCamera.unrotate(new Vec3(0,0,-1),camera.yaw,camera.pitch);
        Vec3 origin=point.subtract(ray.scale(4));
        double cube=chartCubeLimit(origin,ray),limit=4-1e-8;
        // Raised triangles can only shorten the hit distance. A pin already behind
        // the cube is hidden, but a silhouette beyond its edge still needs the mesh.
        return cube>=limit&&terrain.hit(origin,ray,cube)>=limit;
    }
    private static double chartCubeLimit(Vec3 origin,Vec3 ray) {
        double t=cubeHitDistance(origin.x(),origin.y(),origin.z(),ray.x(),ray.y(),ray.z());
        return Double.isFinite(t)?t:Double.POSITIVE_INFINITY;
    }
    private static double chartDistance(GlobeRelief terrain,Vec3 origin,Vec3 ray) {
        return terrain.hit(origin,ray,chartCubeLimit(origin,ray));
    }
    private static final class Probe {
        final int size;final Camera camera;Probe(int size,Camera camera) {this.size=size;this.camera=camera;}
        Vertex at(double x,double z,double h) {
            if(camera.regional) return new Vertex((x-camera.centerX)/camera.span*size+size*.5,(z-camera.centerZ)/camera.span*size+size*.5,h);
            var p=MapProjection.onCube(camera.surface.direction(x,z),Math.max(0,h-camera.sea)*camera.style.relief()*RELIEF_UNIT+.002);
            double[] v=toScreen(p,camera,size);return new Vertex(v[0],v[1],v[2]);
        }
    }
    /** Block X/Z under a texture pixel, or null over empty space. Cube drawing and picking use the same face ray. */
    public static double[] unproject(int size,Camera camera,double px,double py) {
        if(camera.regional) return new double[]{camera.centerX+(px/size-.5)*camera.span,camera.centerZ+(py/size-.5)*camera.span};
        double scale=size*MapCamera.GLOBE_SCALE*camera.zoom;
        var origin=MapCamera.unrotate(new Vec3((px-size*.5)/scale,-(py-size*.5)/scale,4),camera.yaw,camera.pitch);
        var direction=MapCamera.unrotate(new Vec3(0,0,-1),camera.yaw,camera.pitch);
        var hit=cubeHit(origin,direction);
        return hit==null?null:camera.surface.world(hit);
    }
    /** Pick the same raised surface used by renderGlobe, including a peak
     * whose silhouette extends past the edge of the underlying cube. */
    public static double[] unproject(int size,Camera camera,double px,double py,GlobeChart chart) {
        if(!chartCompatible(camera,chart)) return unproject(size,camera,px,py);
        double scale=size*MapCamera.GLOBE_SCALE*camera.zoom;
        Vec3 origin=MapCamera.unrotate(new Vec3((px-size*.5)/scale,-(py-size*.5)/scale,4),camera.yaw,camera.pitch);
        Vec3 ray=MapCamera.unrotate(new Vec3(0,0,-1),camera.yaw,camera.pitch);
        double t=chartDistance(GlobeRelief.of(chart,camera.style.relief()),origin,ray);
        return Double.isFinite(t)?camera.surface.world(origin.add(ray.scale(t))):null;
    }
    /** Hit the same raised face triangles that the finished-planet cube renders. A click on a peak outside
     *  the unit cube still reaches the mountain, and the foremost triangle wins over terrain behind it. */
    public static double[] unprojectDense(int size,Camera camera,List<AtlasStore.Cell> points,int cells,double px,double py) {
        if(camera.regional) return unproject(size,camera,px,py);
        if(cells<1||points.size()!=cells*cells||points.size()>MAX_DENSE_POINTS) throw new IllegalArgumentException("Invalid dense planet grid");
        int patches=Math.clamp(cells/4,12,48);
        double step=2.0/patches;
        CubeHit nearest=null;
        for(int face=0;face<6;face++) {
            CubeVertex[] upper=denseFaceRow(face,-1,step,patches,points,cells,camera,size);
            for(int row=0;row<patches;row++) {
                CubeVertex[] lower=denseFaceRow(face,-1+(row+1)*step,step,patches,points,cells,camera,size);
                for(int col=0;col<patches;col++) {
                    CubeVertex a=upper[col],b=upper[col+1],c=lower[col+1],d=lower[col];
                    CubeHit first=hitTriangle(a,b,c,px,py,nearest==null?-Double.MAX_VALUE:nearest.depth);
                    if(first!=null) nearest=first;
                    CubeHit second=hitTriangle(a,c,d,px,py,nearest==null?-Double.MAX_VALUE:nearest.depth);
                    if(second!=null) nearest=second;
                }
                upper=lower;
            }
        }
        return nearest==null?null:camera.surface.world(nearest.point);
    }
    private record CubeHit(double depth,Vec3 point) {}
    private static CubeHit hitTriangle(CubeVertex a,CubeVertex b,CubeVertex c,double x,double y,double depth) {
        Vertex pa=a.screen,pb=b.screen,pc=c.screen;
        double area=edge(pa,pb,pc.x,pc.y);
        if(Math.abs(area)<.00001) return null;
        double wa=edge(pb,pc,x,y)/area,wb=edge(pc,pa,x,y)/area,wc=1-wa-wb;
        if(wa<0||wb<0||wc<0) return null;
        double z=pa.z*wa+pb.z*wb+pc.z*wc;
        if(z<=depth) return null;
        return new CubeHit(z,a.point.scale(wa).add(b.point.scale(wb)).add(c.point.scale(wc)));
    }
    private void regionGrid() {
        // The world border and the wrapped seam are not the grid and are always drawn; the spacing lines are.
        if(style.graticule()) {
            double spacing=Math.pow(2,Math.ceil(Math.log(camera.span/8)/Math.log(2)));
            for(double x=Math.floor((camera.centerX-camera.span/2)/spacing)*spacing;x<=camera.centerX+camera.span/2;x+=spacing)
                line(world(x,camera.centerZ-camera.span/2,-1000),world(x,camera.centerZ+camera.span/2,-1000),style.grid(),0);
            for(double z=Math.floor((camera.centerZ-camera.span/2)/spacing)*spacing;z<=camera.centerZ+camera.span/2;z+=spacing)
                line(world(camera.centerX-camera.span/2,z,-1000),world(camera.centerX+camera.span/2,z,-1000),style.grid(),0);
        }
        double edge=camera.side/2.0;var surface=camera.surface;
        if(surface.bordered()) {
            line(world(-edge,-edge,-999),world(edge,-edge,-999),style.edge(),0);
            line(world(edge,-edge,-999),world(edge,edge,-999),style.edge(),0);
            line(world(edge,edge,-999),world(-edge,edge,-999),style.edge(),0);
            line(world(-edge,edge,-999),world(-edge,-edge,-999),style.edge(),0);
        } else {
            // A wrapped planet has no border: its seams are marked dashed, and nothing stops travel across them.
            for(double seam:new double[]{-edge,edge}) {
                dashed(world(seam,-edge,-999),world(seam,edge,-999),style.edge());
                dashed(world(-edge,seam,-999),world(edge,seam,-999),style.edge());
            }
        }
    }
    private void dashed(Vertex a,Vertex b,int color) {
        int parts=64;
        for(int i=0;i<parts;i+=2) {
            double t0=i/(double)parts,t1=(i+1)/(double)parts;
            line(new Vertex(a.x+(b.x-a.x)*t0,a.y+(b.y-a.y)*t0,a.z),new Vertex(a.x+(b.x-a.x)*t1,a.y+(b.y-a.y)*t1,a.z),color,0);
        }
    }
    /** Whole texels per sprite texel: one at a postage-stamp size, six on the biggest texture, so an icon is about as large
     *  against its map as vanilla's are against theirs. */
    private int iconScale() {return Math.max(1,(int)Math.round(size/160.0*style.markerScale()));}
    private void marker(Marker m) {marker(m,null);}
    private void marker(Marker m,GlobeRelief terrain) {
        Vertex v;
        if(terrain!=null) {
            Vec3 point=terrain.point(camera.surface.direction(m.x,m.z));
            if(!chartVisible(camera,terrain,point)) return;
            v=project(point);
        } else v=world(m.x(),m.z(),camera.sea+8);
        double z=camera.regional||terrain!=null?1e6:v.z+.05;
        int scale=iconScale();
        switch(m.shape()) {
            case PLAYER -> {
                double angle=0;
                if(Double.isFinite(m.heading())) {
                    // Minecraft yaw 0 faces +Z (south); positive yaw turns toward -X. The arrow turns to where that points on screen.
                    double dx=-Math.sin(Math.toRadians(m.heading())),dz=Math.cos(Math.toRadians(m.heading()));
                    if(camera.regional) angle=Math.atan2(dx,-dz);
                    else {double ax=m.x()+dx*camera.side*.01,az=m.z()+dz*camera.side*.01;
                        var ahead=terrain==null?world(ax,az,camera.sea+8):project(terrain.point(camera.surface.direction(ax,az)));
                        if(Math.hypot(ahead.x-v.x,ahead.y-v.y)>1e-6) angle=Math.atan2(ahead.x-v.x,-(ahead.y-v.y));}
                }
                sprite(v,z,MapIcons.PLAYER,m.color(),scale,angle);
            }
            case SPAWN -> sprite(v,z,MapIcons.POINT,m.color(),scale,0);
            case WAYPOINT -> sprite(v,z,MapIcons.BANNER,m.color(),scale,0);
            case OTHER,START -> sprite(v,z,MapIcons.PIN,m.color(),scale,0);
            case DEFAULT_START -> {sprite(v,z,MapIcons.TARGET_X,0xffffffff,scale+1,0);sprite(v,z,MapIcons.PIN,m.color(),scale,0);}
        }
    }
    /** One sprite, nearest-texel and unsmoothed, with its anchor on {@code v}. A turned sprite is sampled back through the turn. */
    private void sprite(Vertex v,double z,MapIcons.Sprite sprite,int color,int scale,double angle) {
        int reach=(int)Math.ceil(8*scale*(angle==0?1:1.5));
        int cx=(int)Math.round(v.x),cy=(int)Math.round(v.y);
        double cos=Math.cos(angle),sin=Math.sin(angle);
        for(int dy=-reach;dy<=reach;dy++) for(int dx=-reach;dx<=reach;dx++) {
            double sx=angle==0?dx:dx*cos+dy*sin,sy=angle==0?dy:-dx*sin+dy*cos;
            int tx=(int)Math.floor(sx/scale+sprite.anchorX()),ty=(int)Math.floor(sy/scale+sprite.anchorY());
            int argb=MapIcons.tone(sprite.at(tx,ty),color);
            if(argb!=0) pixel(cx+dx,cy+dy,z,argb);
        }
    }
    private void square(Vertex p,int radius,int color) {
        int cx=(int)Math.round(p.x),cy=(int)Math.round(p.y);
        for(int y=cy-radius-1;y<=cy+radius+1;y++) for(int x=cx-radius-1;x<=cx+radius+1;x++)
            pixel(x,y,p.z,Math.abs(x-cx)>radius||Math.abs(y-cy)>radius?0xff0b1520:color);
    }
    private void dot(Vertex p,int color,int radius) {
        int cx=(int)Math.round(p.x),cy=(int)Math.round(p.y);
        for(int y=cy-radius;y<=cy+radius;y++) for(int x=cx-radius;x<=cx+radius;x++) {
            if(Math.abs(x-cx)+Math.abs(y-cy)>radius) continue;pixel(x,y,p.z,color);
        }
    }
    /** Regional cells are axis-aligned. Visit each covered texel once, retaining both
     *  original triangular gradients and testing both triangles on their shared diagonal. */
    private void regionalCell(Vertex a,Vertex b,Vertex c,Vertex d,int color,double sa,double sb,double sc,double sd) {
        double area=edge(a,b,c.x,c.y);
        if(Math.abs(area)<.00001) return;
        triangles+=2;
        int x0=Math.max(0,(int)Math.ceil(a.x-.5)),x1=Math.min(size-1,(int)Math.floor(c.x-.5));
        int y0=Math.max(0,(int)Math.ceil(a.y-.5)),y1=Math.min(size-1,(int)Math.floor(c.y-.5));
        boolean upperFlat=sa==1&&sb==1&&sc==1,lowerFlat=sa==1&&sc==1&&sd==1;
        for(int y=y0;y<=y1;y++) {
            double v=y+.5;
            double left=edge(c,d,a.x,v)/area;
            for(int x=x0;x<=x1;x++) {
                double u=x+.5;
                double split=edge(c,a,u,v);
                if(split<=0) {
                    double wa=edge(b,c,u,v)/area,wb=split/area,wc=1-wa-wb;
                    if(wc>=0) pixel(x,y,a.z*wa+b.z*wb+c.z*wc,upperFlat?color:shade(color,sa*wa+sb*wb+sc*wc));
                }
                // Within roundoff of the diagonal preserve the original second depth test.
                if(split>=area*1e-14) {
                    double wa=left,wc=edge(d,a,u,v)/area,wd=1-wa-wc;
                    if(wd>=0) pixel(x,y,a.z*wa+c.z*wc+d.z*wd,lowerFlat?color:shade(color,sa*wa+sc*wc+sd*wd));
                }
            }
        }
    }
    // An orthographic triangle interpolates depth as a convex combination. If even
    // its nearest vertex is behind the stored surface, skip the barycentric tests.
    // Include roundoff in the bound so tied edges still reach pixel's >= depth test.
    private static double nearestDepth(Vertex a,Vertex b,Vertex c) {
        double guard=1e-12*(1+Math.abs(a.z)+Math.abs(b.z)+Math.abs(c.z));
        return Math.max(a.z,Math.max(b.z,c.z))+guard;
    }
    private void triangle(Vertex a,Vertex b,Vertex c,int color) {
        double area=edge(a,b,c.x,c.y);if(Math.abs(area)<.00001) return;
        triangles++;
        int x0=Math.clamp((int)Math.floor(Math.min(a.x,Math.min(b.x,c.x))),0,size-1),x1=Math.clamp((int)Math.ceil(Math.max(a.x,Math.max(b.x,c.x))),0,size-1);
        int y0=Math.clamp((int)Math.floor(Math.min(a.y,Math.min(b.y,c.y))),0,size-1),y1=Math.clamp((int)Math.ceil(Math.max(a.y,Math.max(b.y,c.y))),0,size-1);
        double nearest=nearestDepth(a,b,c);
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x++) {
            if(depth[y*size+x]>nearest) continue;
            double w0=edge(b,c,x+.5,y+.5)/area,w1=edge(c,a,x+.5,y+.5)/area,w2=1-w0-w1;
            if(w0>=0&&w1>=0&&w2>=0) pixel(x,y,a.z*w0+b.z*w1+c.z*w2,color);
        }
    }
    // A barycentric weight is proportional to distance from the opposite edge.
    // Only test the finite segment inside the one-texel band around its line.
    private static double band(Vertex a,Vertex b,double radius,double area) {
        return radius*Math.hypot(b.x-a.x,b.y-a.y)/Math.abs(area);
    }
    private static boolean nearEdge(Vertex a,Vertex b,double x,double y,double radius) {
        double dx=b.x-a.x,dy=b.y-a.y;
        double t=Math.clamp(((x-a.x)*dx+(y-a.y)*dy)/(dx*dx+dy*dy),0,1);
        double u=x-a.x-t*dx,v=y-a.y-t*dy;
        return u*u+v*v<=radius*radius;
    }
    private void shadedTriangle(Vertex a,Vertex b,Vertex c,int color,double sa,double sb,double sc,
                                boolean coastAB,boolean coastBC,boolean coastCA,double radius,GlobeEngraving pen,boolean upper) {
        boolean flat=sa==1&&sb==1&&sc==1;
        if(pen==null&&flat&&!coastAB&&!coastBC&&!coastCA) {triangle(a,b,c,color);return;}
        double area=edge(a,b,c.x,c.y);if(Math.abs(area)<.00001) return;
        double ab=coastAB?band(a,b,radius,area):-1;
        double bc=coastBC?band(b,c,radius,area):-1;
        double ca=coastCA?band(c,a,radius,area):-1;
        triangles++;
        int x0=Math.clamp((int)Math.floor(Math.min(a.x,Math.min(b.x,c.x))),0,size-1),x1=Math.clamp((int)Math.ceil(Math.max(a.x,Math.max(b.x,c.x))),0,size-1);
        int y0=Math.clamp((int)Math.floor(Math.min(a.y,Math.min(b.y,c.y))),0,size-1),y1=Math.clamp((int)Math.ceil(Math.max(a.y,Math.max(b.y,c.y))),0,size-1);
        double nearest=nearestDepth(a,b,c);
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x++) {
            if(depth[y*size+x]>nearest) continue;
            double w0=edge(b,c,x+.5,y+.5)/area,w1=edge(c,a,x+.5,y+.5)/area,w2=1-w0-w1;
            if(w0>=0&&w1>=0&&w2>=0) {
                boolean shore=w2<=ab&&nearEdge(a,b,x+.5,y+.5,radius)
                        ||w0<=bc&&nearEdge(b,c,x+.5,y+.5,radius)
                        ||w1<=ca&&nearEdge(c,a,x+.5,y+.5,radius);
                double z=a.z*w0+b.z*w1+c.z*w2;
                if(z<depth[y*size+x]) continue;
                double light=flat?1:sa*w0+sb*w1+sc*w2;
                // Interpolate the original geographic corners along with their relief.
                // Both triangles meet at u=v and share their outer edges with the next cell.
                int pigment=pen!=null?pen.ink(upper?w1+w2:w1,upper?w2:w1+w2,light,shore)
                        :shore?style.coast():flat?color:shade(color,light);
                pixel(x,y,z,pigment);
            }
        }
    }
    private static double edge(Vertex a,Vertex b,double x,double y) {return (x-a.x)*(b.y-a.y)-(y-a.y)*(b.x-a.x);}
    private void line(Vertex a,Vertex b,int color,double bias) {line(a,b,color,bias,false);}
    /** Overlay lines are two texels wide on a high-resolution texture, which is drawn at fewer screen pixels than texels and would
     *  otherwise drop one-texel lines. Regional shared edges get fractional coverage in regionalEdge. Other lines
     *  add a texel west or north of the first, inside the same explored cells. */
    private boolean thick(double cellBlocks) {return size>=384&&pixelsAcross(cellBlocks)>=3;}
    private void line(Vertex a,Vertex b,int color,double bias,boolean thick) {
        lines++;boolean steep=Math.abs(b.y-a.y)>Math.abs(b.x-a.x);
        double steps=Math.max(Math.abs(a.x-b.x),Math.abs(a.y-b.y));
        // Clip the parameter interval before stepping, even when the world border is far off-screen.
        double lo=0,hi=1;double[] origin={a.x,a.y},delta={b.x-a.x,b.y-a.y};
        for(int axis=0;axis<2;axis++) {
            if(Math.abs(delta[axis])<1e-9) {if(origin[axis]<0||origin[axis]>=size) return;continue;}
            double t0=-origin[axis]/delta[axis],t1=(size-1-origin[axis])/delta[axis];
            lo=Math.max(lo,Math.min(t0,t1));hi=Math.min(hi,Math.max(t0,t1));
        }
        if(lo>hi) return;int count=Math.clamp((int)Math.ceil(steps*(hi-lo)),1,size*2);
        for(int i=0;i<=count;i++) {
            double t=lo+(hi-lo)*i/count;int x=(int)Math.floor(a.x+(b.x-a.x)*t),y=(int)Math.floor(a.y+(b.y-a.y)*t);double z=a.z+(b.z-a.z)*t+bias;
            pixel(x,y,z,color);if(thick) {if(steep) pixel(x-1,y,z,color);else pixel(x,y-1,z,color);}
        }
    }
    private void pixel(int x,int y,double z,int color) {
        if(x<0||y<0||x>=size||y>=size) return;
        int index=y*size+x;
        if(z>=depth[index]) {
            pixels[index]=color;depth[index]=z;
            if(folds!=null) folds.clear(index);
        }
    }
    public static int color(AtlasSample p,Layer layer,boolean accessible,int sea) {
        return color(p,layer,MapStyle.defaults(accessible?MapStyle.Palette.COLORBLIND:MapStyle.Palette.NATURAL),sea);
    }
    public static int color(AtlasSample p,Layer layer,MapStyle style,int sea) {
        var palette=style.palette();boolean water=p.has(AtlasSample.WATER);
        if(layer==Layer.RELIEF&&palette==MapStyle.Palette.NATURAL&&planet(p))
            return water?PlanetMapPalette.ocean(Math.max(0,p.height()-p.floor()),p.temperature()):p.color();
        return switch(layer) {
            case RELIEF -> {
                int base;
                if(water) {
                    boolean natural=palette==MapStyle.Palette.NATURAL;
                    base=p.has(AtlasSample.DEPTH_KNOWN)?natural?PlanetMapPalette.ocean(p.height()-p.floor(),0):depthColor(p.height()-p.floor(),palette):mix(0xff3f76a4,p.biomeColor(),.45);
                    if(p.has(AtlasSample.LAKE)) base=mix(base,natural?PlanetMapPalette.LAKE:0xff5fb3d9,.4);
                    if(p.has(AtlasSample.RIVER)) base=mix(base,style.river(),.45);
                } else {
                    // Surface colour varies chunk to chunk (stone, gravel, grass) far more than shading does, and left
                    // alone it hides the relief. Blending toward an elevation tint keeps the biome character while
                    // letting the hillshade carry slope and ridge.
                    base=mix(mix(p.color(),p.biomeColor(),.35),hypsometric(p.height()-sea),.45);
                    if(p.has(AtlasSample.RIVER)) base=mix(base,style.river(),.55);
                }
                yield p.has(AtlasSample.SNOW)?mix(base,0xfff4f8fb,.75):base;
            }
            case BIOME -> {
                int base=water?(p.has(AtlasSample.LAKE)?0xff5fb3d9:0xff376f9d):mix(p.biomeColor(),p.color(),.42);
                if(!water) base=mix(base,hypsometric(p.height()-sea),.18);
                yield p.has(AtlasSample.SNOW)?mix(base,0xfff4f8fb,.68):base;
            }
            case TEMPERATURE -> ramp((p.temperature()+1)/2.0,TEMPERATURE_RAMPS[palette.ordinal()]);
            case PRECIPITATION -> ramp(p.precipitation(),PRECIPITATION_RAMPS[palette.ordinal()]);
            case RIVERS -> water?(p.has(AtlasSample.RIVER)?mix(0xff2f5f86,style.river(),.6):p.has(AtlasSample.LAKE)?0xff5fb3d9:0xff2f5f86):
                    p.has(AtlasSample.RIVER)?style.river():p.basin()!=0?shade(category(p.basin(),palette),.8):0xff6f7a6a;
            case GEOLOGY -> p.province()<0?0xff5d646b:GEOLOGY_COLOURS[palette==MapStyle.Palette.NATURAL?0:1][p.province()%GEOLOGY_COLOURS[0].length];
            case PLATES -> p.boundary()>=0&&p.boundary()<3?mix(category(p.plate(),palette),BOUNDARY_COLOURS[palette==MapStyle.Palette.NATURAL?0:1][p.boundary()],.55):category(p.plate(),palette);
            case BATHYMETRY -> water?(p.has(AtlasSample.DEPTH_KNOWN)?depthColor(p.height()-p.floor(),palette):0xff4d6070):shade(0xff8c8574,.7+Math.clamp((p.height()-sea)/400.0,0,.5));
            case CURRENTS -> {
                double t=(Math.atan2(p.currentZ(),p.currentX())+Math.PI)/(Math.PI*2);
                yield palette==MapStyle.Palette.NATURAL?ramp(t,new int[]{0xff477cb7,0xffead8a4,0xffad6575}):ramp(1-Math.abs(2*t-1),new int[]{0xff0072b2,0xfff0f0f0,0xffe69f00});
            }
            case SEDIMENTS -> SEDIMENT_COLOURS[palette==MapStyle.Palette.NATURAL?0:1][Math.floorMod(p.sediment(),SEDIMENT_COLOURS[0].length)];
            case CRUST -> ramp(p.age(),CRUST_RAMPS[palette.ordinal()]);
        };
    }
    /** Elevation tint above sea level: lowland green, foothill olive, upland tan, mountain grey, summit pale. */
    static int hypsometric(double metres) {
        double[] at={0,60,150,260,400};int[] colours={0xff5f8f4e,0xff9aa86a,0xffb49a74,0xff9b8f86,0xffe6e2dc};
        if(metres<=at[0]) return colours[0];
        for(int i=1;i<at.length;i++) if(metres<=at[i]) return mix(colours[i-1],colours[i],(metres-at[i-1])/(at[i]-at[i-1]));
        return colours[colours.length-1];
    }
    private static int depthColor(int metres,MapStyle.Palette palette) {return ramp(metres/100.0,BATHYMETRY_RAMPS[palette.ordinal()]);}
    /** Low, middle and high stops per palette. The colour-blind and high-contrast ramps are monotone in luminance. */
    static final int[][] TEMPERATURE_RAMPS={{0xff4f86bf,0xfff2d7a0,0xffc85441},{0xff00224e,0xff7c7b78,0xfffee838},{0xff0030c0,0xffa0a0a0,0xffffff40}};
    static final int[][] PRECIPITATION_RAMPS={{0xffb57e56,0xff78b6a0,0xff315a8c},{0xfffde725,0xff21918c,0xff440154},{0xffffff60,0xff00a0a0,0xff200080}};
    static final int[][] BATHYMETRY_RAMPS={{0xff95d2cc,0xff377eaf,0xff253355},{0xffc6dbef,0xff4292c6,0xff08306b},{0xff90ffff,0xff0090ff,0xff000070}};
    static final int[][] CRUST_RAMPS={{0xffefba6b,0xff9e88ae,0xff4a526e},{0xfffcfdbf,0xffde4968,0xff3b0f70},{0xffffffb0,0xffff4060,0xff300070}};
    /** One colour per sediment grade, in the enum's own order. The modulus is a guard against a malformed
     *  stored sample, NOT a substitute for keeping this in step: when it was written as a literal 8 and
     *  EVAPORITE was added, the modulus quietly WRAPPED the new grade onto gravel's colour, so salt flats
     *  drew as gravel on the map and nothing failed. Sizing the fold to the palette makes that impossible,
     *  and the static check below makes the palette itself impossible to leave short. */
    static final int[][] SEDIMENT_COLOURS={
            {0xff879096,0xffdfc38c,0xff968575,0xffb7a5a0,0xff677765,0xff565466,0xffe6d4b0,0xff66778f,0xfff4efe4},
            {0xff999999,0xfff0e442,0xffe69f00,0xffcc79a7,0xff009e73,0xffd55e00,0xff56b4e9,0xff0072b2,0xffffffff}};
    /** One colour a province, in {@link Geology.Province} order; R393's ultramafic ophiolite is the serpentinite green in
     *  the natural palette and a purple no other colour-blind entry is near. */
    static final int[][] GEOLOGY_COLOURS={
            {0xffb08d72,0xff8e6f9e,0xff5b5452,0xffd9d2b0,0xffd6a15f,0xff9fb07a,0xffe7cf8a,0xffa8453f,0xff3f6b4a},
            {0xffe69f00,0xff56b4e9,0xff009e73,0xfff0e442,0xff0072b2,0xffd55e00,0xffcc79a7,0xffb03060,0xff6a3d9a}};
    /** Convergent, divergent and transform boundaries; passive margins are left untinted. */
    static final int[][] BOUNDARY_COLOURS={{0xffe0584f,0xff4fd1e0,0xffe8d05a},{0xffd55e00,0xff0072b2,0xfff0e442}};
    static final int[][] CATEGORIES={
            {0xffbd997c,0xff7faa98,0xff7e9bc5,0xffae8daf,0xffd2b46d,0xff73b4bd,0xffc88384,0xff99ac7d,0xff8f8fc9,0xffc9a27f,0xff6fa37a,0xffb58fb0},
            {0xffe69f00,0xff56b4e9,0xff009e73,0xfff0e442,0xff0072b2,0xffd55e00,0xffcc79a7,0xffdddddd},
            {0xffff8c00,0xff00bfff,0xff00e676,0xffffff00,0xff2962ff,0xffff1744,0xffd500f9,0xffffffff}};
    static {
        if(SEDIMENT_COLOURS[0].length!=Sediment.values().length||SEDIMENT_COLOURS[1].length!=Sediment.values().length)
            throw new IllegalStateException("Sediment palette has "+SEDIMENT_COLOURS[0].length+" colours for "+Sediment.values().length+" grades");
        if(GEOLOGY_COLOURS[0].length!=Geology.Province.values().length||GEOLOGY_COLOURS[1].length!=Geology.Province.values().length)
            throw new IllegalStateException("Geology palette does not cover every province");
    }
    /** Categories are spread by a multiplicative hash so consecutive ids (neighbouring plates, adjacent basins) rarely share a colour;
     *  the drawn edges separate the ones that still do. */
    static int category(int id,MapStyle.Palette palette) {
        int[] colours=CATEGORIES[palette.ordinal()];
        return colours[Math.floorMod(id*0x9E3779B1,colours.length)];
    }
    /** What each colour on a layer means, for the on-screen legend. */
    public static List<Legend> legend(Layer layer,MapStyle style) {
        return legend(layer,style,false);
    }
    /** Only the painted Globe chart uses GlobePaint. A partial survey, a
     * regional map and the accessibility palettes keep their own key. */
    public static List<Legend> legend(Layer layer,MapStyle style,boolean paintedGlobe) {
        var p=style.palette();var list=new ArrayList<Legend>();
        switch(layer) {
            case RELIEF -> {
                boolean painted=paintedGlobe&&p==MapStyle.Palette.NATURAL;
                list.add(new Legend("Land (surface, biome, elevation)",painted?GlobePaint.pigment(1,40):0xff7fa35f));
                list.add(new Legend("Water",painted?GlobePaint.pigment(0,-32):0xff3f76a4));
                list.add(new Legend("Known depth",painted?GlobePaint.pigment(0,-100):BATHYMETRY_RAMPS[p.ordinal()][2]));
                list.add(new Legend("River / lake",painted&&style.river()==PlanetMapPalette.RIVER
                        ?GlobePaint.pigment(2,0):style.river()));
                list.add(new Legend("Snow / ice",painted?GlobePaint.pigment(1,275):0xfff4f8fb));
                list.add(new Legend("Coastline",painted?GlobePaint.strand(false,true,style.coast()):style.coast()));
            }
            case BIOME -> list.add(new Legend("Client biome tint",0xff7fb238));
            case TEMPERATURE -> {list.add(new Legend("Cold",TEMPERATURE_RAMPS[p.ordinal()][0]));list.add(new Legend("Mild",TEMPERATURE_RAMPS[p.ordinal()][1]));list.add(new Legend("Hot",TEMPERATURE_RAMPS[p.ordinal()][2]));}
            case PRECIPITATION -> {list.add(new Legend("Dry",PRECIPITATION_RAMPS[p.ordinal()][0]));list.add(new Legend("Moderate",PRECIPITATION_RAMPS[p.ordinal()][1]));list.add(new Legend("Wet",PRECIPITATION_RAMPS[p.ordinal()][2]));}
            case RIVERS -> {list.add(new Legend("River",style.river()));list.add(new Legend("Lake",0xff5fb3d9));list.add(new Legend("Sea",0xff2f5f86));list.add(new Legend("Watershed divide",0xffd9c27a));}
            case GEOLOGY -> {for(var province:Geology.Province.values()) list.add(new Legend(province.id(),GEOLOGY_COLOURS[p==MapStyle.Palette.NATURAL?0:1][province.ordinal()]));}
            case PLATES -> {String[] names={"Convergent","Divergent","Transform"};for(int i=0;i<3;i++) list.add(new Legend(names[i],BOUNDARY_COLOURS[p==MapStyle.Palette.NATURAL?0:1][i]));list.add(new Legend("Plate edge",0xfff4f4f4));}
            case BATHYMETRY -> {list.add(new Legend("Shallow",BATHYMETRY_RAMPS[p.ordinal()][0]));list.add(new Legend("100 m+",BATHYMETRY_RAMPS[p.ordinal()][2]));list.add(new Legend("Depth unknown",0xff4d6070));}
            case CURRENTS -> {list.add(new Legend("Flow direction hue",p==MapStyle.Palette.NATURAL?0xffead8a4:0xfff0f0f0));list.add(new Legend("Arrows in region view",0xfff7f0ce));}
            case SEDIMENTS -> {for(var grade:Sediment.values()) list.add(new Legend(grade.name().toLowerCase(Locale.ROOT),SEDIMENT_COLOURS[p==MapStyle.Palette.NATURAL?0:1][grade.ordinal()]));}
            case CRUST -> {list.add(new Legend("Young crust",CRUST_RAMPS[p.ordinal()][0]));list.add(new Legend("Old crust",CRUST_RAMPS[p.ordinal()][2]));}
        }
        list.add(new Legend("Unexplored",style.unexplored()));
        return list;
    }
    static int ramp(double t,int[] stops) {return t<.5?mix(stops[0],stops[1],Math.clamp(t*2,0,1)):mix(stops[1],stops[2],Math.clamp(t*2-1,0,1));}
    static int mix(int a,int b,double t) {return 0xff000000|((int)(((a>>16)&255)*(1-t)+((b>>16)&255)*t)<<16)|((int)(((a>>8)&255)*(1-t)+((b>>8)&255)*t)<<8)|(int)((a&255)*(1-t)+(b&255)*t);}
    static int shade(int color,double amount) {return 0xff000000|((int)Math.min(255,((color>>16)&255)*amount)<<16)|((int)Math.min(255,((color>>8)&255)*amount)<<8)|(int)Math.min(255,(color&255)*amount);}
    /** Relative luminance, for palette tests. */
    static double luminance(int color) {
        double[] c={((color>>16)&255)/255.0,((color>>8)&255)/255.0,(color&255)/255.0};
        for(int i=0;i<3;i++) c[i]=c[i]<=.03928?c[i]/12.92:Math.pow((c[i]+.055)/1.055,2.4);
        return .2126*c[0]+.7152*c[1]+.0722*c[2];
    }
}
