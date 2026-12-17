package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.*;
import java.util.ArrayList;
import java.util.List;

/** R472. The atlas's own map of a planet while it is being created, drawn from the planet model's coarse fields as the
 *  model writes them ({@link PlanetProgress#planet}) rather than from surveyed chunks.
 *
 *  The same globe and the same colours as the atlas screen ({@link MapRaster}), with one point per map cell in place of a
 *  visited chunk: 64 cells across the loading planet, each read at the coarse cell under its centre. What the map shows follows
 *  what exists. While the plates are being built the heights are still the plates' potential, so the map is the plates
 *  and their boundaries (the atlas's plates layer); from erosion on it is shaded relief, sea and bathymetry; once the
 *  climate is derived the land takes a colour from its temperature and rain (snow, tundra, forest, grass, desert, jungle);
 *  once the rivers are traced they and the lakes are drawn in; and the spawn is marked once it is found.
 *
 *  WHAT IS NEVER DRAWN. Anywhere a player is meant to go and find for themselves. The stronghold searches used to be
 *  marked here as they landed, which handed away the rings to anyone watching their world being made. Pure: reads the
 *  published arrays, writes nothing, safe on any thread. */
public final class LoadingMap {
    private LoadingMap() {}
    /** Immutable whole-planet input for interactive globe frames. A client keeps at most one of these and replaces it
     * when {@link #prepareKey} changes; camera motion then only rerasterizes, never resamples the model fields. */
    public record Prepared(long key,int cells,int level,List<AtlasStore.Cell> points,int[] colors) {
        public Prepared {points=List.copyOf(points);colors=colors.clone();}
    }
    /** Deliberately coarse loading-map grid. The spawn screen uses 64 cells while turning and 128 at rest.
     *  Every tier is capped at the model's own grid, because beyond that there is nothing more to read. */
    public static final int CELLS=64;
    public static int cellsFor(PlanetProgress progress,int wanted) {
        var grid=progress.grid;
        return grid==null?wanted:Math.max(16,Math.min(wanted,grid.n));
    }
    /** Cheap identity/stage key for a cached prepared globe. Published model arrays are immutable after their stage. */
    public static long prepareKey(PlanetProgress progress,int wantedCells) {
        long key=cellsFor(progress,wantedCells);
        for(Object value:new Object[]{progress.grid,progress.height,progress.temperature,progress.moisture,progress.plate,
                progress.boundary,progress.sediment,progress.rivers,progress.lakes}) key=key*0x9e3779b97f4a7c15L+System.identityHashCode(value);
        for(var stage:progress.stages()) {key=key*31+stage.state().ordinal();key=key*31+stage.done();key=key*31+stage.total();}
        return key;
    }
    public static Prepared prepare(PlanetProgress progress,int wantedCells) {
        var grid=progress.grid;if(grid==null) return null;
        int cellsWanted=cellsFor(progress,wantedCells),side=progress.side,chunksAcross=2*((side+31)/32);
        int level=Math.max(0,31-Integer.numberOfLeadingZeros(Math.max(1,chunksAcross/cellsWanted)));
        int chunks=1<<level,cells=Math.max(1,chunksAcross/chunks),half=(side+31)/32;
        var stages=progress.stages();
        boolean eroded=stages.get(PlanetProgress.Stage.EROSION.ordinal()).state()!=PlanetProgress.State.PENDING;
        boolean climate=stages.get(PlanetProgress.Stage.CLIMATE.ordinal()).state()==PlanetProgress.State.DONE;
        var points=points(progress,grid,cells,chunks,half,eroded,climate);
        var camera=camera(progress,0,null,null,0);
        return new Prepared(prepareKey(progress,wantedCells),cells,level,points,MapRaster.denseColors(camera,points,cells));
    }
    /** The picture: size by size ARGB pixels, the globe turned to the given yaw. Null until the model has handed over its
     *  fields. */
    public static int[] render(PlanetProgress progress,int size,double yaw) {
        var grid=progress.grid;
        if(grid==null) return null;
        return render(progress,size,camera(progress,yaw,null,null,0),null,null);
    }
    /** The globe at rest: turning by itself, at the presentation tilt and zoom the loading screen has always used. */
    public static MapRaster.Camera camera(PlanetProgress progress,double yaw,Double focusX,Double focusZ,double focusSpan) {
        return camera(progress,yaw,0,DEFAULT_ZOOM,focusX,focusZ,focusSpan);
    }
    /** The globe as the loading screen is showing it, so a click can be unprojected onto exactly what was drawn.
     *  {@code pitchOffset} is periodic and unrestricted; {@code zoom} is clamped to the legible whole-planet range. */
    public static final double DEFAULT_ZOOM=1.05,MIN_ZOOM=.7,MAX_ZOOM=3.2;
    public static MapRaster.Camera camera(PlanetProgress progress,double yaw,double pitchOffset,double zoom,
                                          Double focusX,Double focusZ,double focusSpan) {
        return camera(progress,yaw,pitchOffset,zoom,focusX,focusZ,focusSpan,CELLS);
    }
    /** As above, at a chosen number of cells across the planet: a close view drawn for a screen that asks for more
     *  detail is sampled finer, not just magnified. */
    public static MapRaster.Camera camera(PlanetProgress progress,double yaw,double pitchOffset,double zoom,
                                          Double focusX,Double focusZ,double focusSpan,int wantedCells) {
        var mode=focusX!=null&&focusZ!=null?MapCamera.Mode.REGION:MapCamera.Mode.GLOBE;
        return camera(progress,mode,yaw,pitchOffset,zoom,focusX,focusZ,focusSpan,wantedCells);
    }
    /** Explicit selector camera. REGION is the complete north-up 2D map when no focus is supplied, and a pannable
     * close map when it is; GLOBE rotates the pixel-art cube through unrestricted yaw/pitch. */
    public static MapRaster.Camera camera(PlanetProgress progress,MapCamera.Mode mode,double yaw,double pitchOffset,double zoom,
                                          Double focusX,Double focusZ,double focusSpan,int wantedCells) {
        int cells=cellsFor(progress,wantedCells);
        var surface=surface(progress);
        var view=new MapCamera(surface);
        var style=MapStyle.defaults(MapStyle.Palette.NATURAL);
        boolean eroded=progress.stages().get(PlanetProgress.Stage.EROSION.ordinal()).state()!=PlanetProgress.State.PENDING;
        var layer=eroded?MapRaster.Layer.RELIEF:MapRaster.Layer.PLATES;
        int chunksAcross=2*((progress.side+31)/32);
        int level=Math.max(0,31-Integer.numberOfLeadingZeros(Math.max(1,chunksAcross/cells)));
        if(mode==MapCamera.Mode.REGION) {
            double x=focusX==null?0:focusX,z=focusZ==null?0:focusZ;
            double span=focusSpan>0?focusSpan:progress.side;
            int detail=regionLevel(progress,span,cells);
            return new MapRaster.Camera(true,0,0,1,x,z,span,progress.side,progress.sea,layer,style,detail,surface);
        }
        if(focusX!=null&&focusZ!=null) {
            view.lookAt(focusX,focusZ,false);view.zoomTo(focusSpan,false);
            return MapRaster.Camera.of(view,progress.sea,layer,style,regionLevel(progress,view.span(),cells));
        }
        double pitch=view.pitch()+.35+Math.IEEEremainder(pitchOffset,Math.PI*2);
        return new MapRaster.Camera(false,yaw,pitch,Math.clamp(zoom,MIN_ZOOM,MAX_ZOOM),view.centerX(),view.centerZ(),view.span(),
                progress.side,progress.sea,layer,style,level,surface);
    }
    /** The level of detail a region looked at close to is drawn at. Zooming in used to magnify the whole planet's 128
     *  cells, so a picked region was a dozen huge squares; the planet has no more detail than its coarse cells, but it
     *  does have that much, and the close view shows it -- the model's own cell size, or the view's own pixel size where
     *  that is coarser, and never finer than the globe's. */
    public static int regionLevel(PlanetProgress progress,double span) {return regionLevel(progress,span,CELLS);}
    public static int regionLevel(PlanetProgress progress,double span,int cells) {
        int chunksAcross=2*((progress.side+31)/32);
        int planet=Math.max(0,31-Integer.numberOfLeadingZeros(Math.max(1,chunksAcross/cells)));
        var grid=progress.grid;
        if(grid==null||span<=0) return planet;
        double want=Math.max(progress.side/(double)grid.n,span*1.25/cells);
        int level=Math.max(0,(int)Math.ceil(Math.log(Math.max(1,want/16))/Math.log(2)));
        return Math.min(planet,level);
    }
    public static int[] render(PlanetProgress progress,int size,MapRaster.Camera camera,Double selectionX,Double selectionZ) {
        return render(progress,size,camera,CELLS,selectionX,selectionZ);
    }
    /** Draws with a precomputed camera at a chosen number of cells across the planet; a selected spawn region is marked
     *  at its centre. */
    public static int[] render(PlanetProgress progress,int size,MapRaster.Camera camera,int wantedCells,Double selectionX,Double selectionZ) {
        return render(progress,size,camera,wantedCells,selectionX,selectionZ,null);
    }
    /** Interactive overload: a matching prepared globe avoids all model resampling while yaw/pitch/zoom changes. */
    public static int[] render(PlanetProgress progress,int size,MapRaster.Camera camera,int wantedCells,Double selectionX,Double selectionZ,Prepared prepared) {
        var grid=progress.grid;
        if(grid==null) return null;
        int cellsWanted=cellsFor(progress,wantedCells);
        var stages=progress.stages();
        boolean eroded=stages.get(PlanetProgress.Stage.EROSION.ordinal()).state()!=PlanetProgress.State.PENDING;
        boolean climate=stages.get(PlanetProgress.Stage.CLIMATE.ordinal()).state()==PlanetProgress.State.DONE;
        int side=progress.side;
        int chunksAcross=2*((side+31)/32);
        int level=Math.max(0,31-Integer.numberOfLeadingZeros(Math.max(1,chunksAcross/cellsWanted)));
        int chunks=1<<level,cells=Math.max(1,chunksAcross/chunks),half=(side+31)/32;
        boolean cached=prepared!=null&&prepared.key()==prepareKey(progress,wantedCells)&&prepared.level()==level;
        var points=cached?prepared.points():camera.regional()?regionPoints(progress,grid,camera,eroded,climate)
                :points(progress,grid,cells,chunks,half,eroded,climate);
        // Only what the player is choosing or has been given: the offered regions, their own marker and the spawn itself.
        // Nothing a player is meant to go and find is drawn here -- the stronghold rings used to be, and are not any more.
        var markers=new ArrayList<MapRaster.Marker>();
        if(progress.spawnKnown) markers.add(new MapRaster.Marker(progress.spawnX,progress.spawnZ,camera.style().spawn(),MapRaster.Marker.Shape.SPAWN,0));
        if(progress.choosingSpawn()) for(var recommendation:progress.spawnRecommendations()) {
            // The vanilla map marker in the vanilla colour of its difficulty; the one the game picks for you sits on the vanilla target cross.
            markers.add(new MapRaster.Marker(recommendation.x(),recommendation.z(),PlanetMapPalette.tier(recommendation.difficulty()),
                    recommendation.starter()?MapRaster.Marker.Shape.DEFAULT_START:MapRaster.Marker.Shape.START,0));
        }
        if(selectionX!=null&&selectionZ!=null) markers.add(new MapRaster.Marker(selectionX,selectionZ,0xffffffff,MapRaster.Marker.Shape.WAYPOINT,0));
        while(markers.size()>512) markers.removeFirst();
        if(cached) return MapRaster.renderDensePlanet(size,camera,prepared.points(),prepared.cells(),markers,prepared.colors());
        if(!camera.regional()) return MapRaster.renderDensePlanet(size,camera,points,cells,markers);
        return MapRaster.renderPlanet(size,camera,new MapRaster.Scene(points,markers),Math.max(MapRaster.PLANET_POINTS,cells*cells));
    }
    private static MapProjection.Surface surface(PlanetProgress progress) {
        return progress.topology==PlanetConfig.Topology.WRAPPED?MapProjection.wrapped(progress.side):MapProjection.bounded(progress.side);
    }
    /** The cells of the camera's own level that fall inside the view, read from the model at each cell's centre. The
     *  count is bounded by the camera's level, which is chosen so a view is never more than {@link #CELLS} cells across,
     *  so this costs the same as the globe however far the view is zoomed in. A wrapped planet's view is clipped at the
     *  seam rather than wrapped round it: the close view is for judging one region, and the globe carries the whole. */
    private static List<AtlasStore.Cell> regionPoints(PlanetProgress progress,PlanetGrid grid,MapRaster.Camera camera,boolean eroded,boolean climate) {
        int side=progress.side,half=(side+31)/32,chunksAcross=2*half;
        int chunks=1<<camera.level(),cellsAcross=Math.max(1,chunksAcross/chunks),blocks=chunks*16;
        double margin=camera.span()*.6;
        int gx0=cellIndex(camera.centerX()-margin,half,chunks,cellsAcross),gx1=cellIndex(camera.centerX()+margin,half,chunks,cellsAcross);
        int gz0=cellIndex(camera.centerZ()-margin,half,chunks,cellsAcross),gz1=cellIndex(camera.centerZ()+margin,half,chunks,cellsAcross);
        var out=new ArrayList<AtlasStore.Cell>();long explored=(long)chunks*chunks;
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++) {
            if(out.size()>=MapRaster.MAX_PLANET_POINTS) return out;
            int chunkX=gx*chunks-half,chunkZ=gz*chunks-half;
            out.add(sample(progress,grid,grid.cellAt(chunkX*16+blocks/2.0,chunkZ*16+blocks/2.0),chunkX,chunkZ,eroded,climate,explored));
        }
        return out;
    }
    private static int cellIndex(double blockX,int half,int chunks,int cellsAcross) {
        return Math.clamp(Math.floorDiv((int)Math.floor(blockX/16)+half,chunks),0,cellsAcross-1);
    }
    private static List<AtlasStore.Cell> points(PlanetProgress progress,PlanetGrid grid,int cells,int chunks,int half,boolean eroded,boolean climate) {
        int n=grid.n;
        var out=new ArrayList<AtlasStore.Cell>(cells*cells);long explored=(long)chunks*chunks;
        for(int mz=0;mz<cells;mz++) for(int mx=0;mx<cells;mx++) {
            int gx=Math.min(n-1,(int)((mx+.5)*n/cells)),gz=Math.min(n-1,(int)((mz+.5)*n/cells));
            out.add(sample(progress,grid,grid.index(0,gx,gz),mx*chunks-half,mz*chunks-half,eroded,climate,explored));
        }
        return out;
    }
    /** One map cell, read from the model's coarse fields at {@code cell} and placed at a chunk position. */
    private static AtlasStore.Cell sample(PlanetProgress progress,PlanetGrid grid,int cell,int chunkX,int chunkZ,
                                          boolean eroded,boolean climate,long explored) {
        float[] height=progress.height,temperature=progress.temperature,moisture=progress.moisture;
        short[] plate=progress.plate;byte[] boundary=progress.boundary,sediment=progress.sediment;
        var rivers=progress.rivers;var lakes=progress.lakes;
        int sea=progress.sea;
        cell=Math.clamp(cell,0,grid.count-1);
        double h=eroded&&height!=null?finite(height[cell],sea):sea-1;
        boolean water=h<=sea;
        int surfaceY=clampY(water?sea:h),floor=clampY(h);
        float t=climate&&temperature!=null?(float)finite(temperature[cell],0):0;
        float m=climate&&moisture!=null?(float)finite(moisture[cell],.5):.5f;
        int flags=water?AtlasSample.WATER|AtlasSample.DEPTH_KNOWN:0;
        if(!water&&climate&&t<-.55) flags|=AtlasSample.SNOW;
        if(rivers!=null&&!water&&rivers.contains(cell)) flags|=AtlasSample.RIVER;
        if(lakes!=null&&!water&&(flags&AtlasSample.RIVER)==0&&lakes.lake(cell)>=0) flags|=AtlasSample.LAKE;
        int grade=sediment==null||sediment[cell]<0?0:Byte.toUnsignedInt(sediment[cell]);
        int b=boundary==null?-1:boundary[cell];
        int ground=0xff8f8a7a,grass=water?0xff3f76a4:0xff7fa35f;
        if(climate&&!water) {
            // Sampled at the middle of the map cell, with the cell's width as the reach of a vent or cone smaller than it.
            var volcano=PlanetMapPalette.Volcano.NONE;
            if(progress.volcanoes!=null) {
                double[] at=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
                volcano=PlanetMapPalette.volcano(progress.volcanoes,grid.face(cell),at[0],at[1],progress.side/160.0);
            }
            int province=progress.geology==null?-1:progress.geology.province(cell).ordinal();
            ground=PlanetMapPalette.land(new PlanetMapPalette.Terrain(h-sea,t,m,grade,b,province,volcano,
                    (flags&AtlasSample.RIVER)!=0,(flags&AtlasSample.LAKE)!=0));
            grass=grass(t,m,h-sea);
        }
        return new AtlasStore.Cell(new AtlasSample(chunkX,chunkZ,surfaceY,floor,ground,grass,MapRaster.PLANET_BIOME,
                t,m,0,0,0,0,plate==null?0:plate[cell],Math.floorMod(grade,Sediment.values().length),0,0,-1,b<0||b>7?-1:b,flags),explored);
    }
    private static double finite(float value,double otherwise) {return Float.isFinite(value)?value:otherwise;}
    private static int clampY(double y) {return (int)Math.round(Math.max(AtlasSample.MIN_Y,Math.min(AtlasSample.MAX_Y,y)));}
    /** The ground's colour from its climate, as a player would see it from the air: snow, tundra, boreal forest, temperate
     *  forest and grass, dry steppe, desert, and tropical forest. */
    static int ground(double t,double m) {
        return ground(t,m,0,0,-1);
    }
    /** Physical loading-map surface palette: climate supplies the vegetation, while elevation, deposited material and
     * plate setting keep deserts, salt, rock, alpine ground and active margins visually distinct. */
    static int ground(double t,double m,double aboveSea,int sediment,int boundary) {
        return PlanetMapPalette.land(new PlanetMapPalette.Terrain(aboveSea,t,m,sediment,boundary,-1,PlanetMapPalette.Volcano.NONE,false,false));
    }
    static int grass(double t,double m) {return grass(t,m,0);}
    static int grass(double t,double m,double aboveSea) {
        int base=MapRaster.mix(MapRaster.mix(0xffbfb77a,0xff6f9e4a,Math.clamp(m*1.4,0,1)),0xff4f8f3a,Math.clamp(t,0,1)*Math.clamp(m*1.4,0,1));
        return MapRaster.mix(base,0xff8e887f,Math.clamp((aboveSea-180)/300,0,.8));
    }
}
