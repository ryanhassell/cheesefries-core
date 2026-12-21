package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Consumer;

/** R472. What the creation of a planet world is doing, stage by stage, for the loading screen and the server log.
 *
 *  WHO WRITES, WHO READS. The server's own threads write: the planet model as it builds (it is handed this as its progress
 *  consumer), the generator, the biome source's stronghold searches, the spawn search and the level-load listener. Every
 *  write is a handful of atomic stores, and a line in the log at the start and end of a stage. The loading screen reads,
 *  on the client's render thread and on its own map thread, by polling {@link #stages()} and the fields the planet is
 *  drawn from: nothing here waits, nothing is copied for the reader, and the server never knows whether anyone is looking.
 *
 *  ONE AT A TIME. A JVM creates one world at a time, so the progress of the world being created is {@link #current()},
 *  set when a planet generator starts building its planet and cleared when the player is standing in the world (or the
 *  server stops). A vanilla world never opens one, so the screen falls back to vanilla's.
 *
 *  THE PLANET AS IT TAKES SHAPE. The model hands over its coarse fields as it allocates them ({@link #planet}) and its
 *  rivers and lakes when they are traced ({@link #hydrology}); they are the arrays it is still writing, read by the map
 *  thread between writes, so the map shows each stage's work as it lands. */
public final class PlanetProgress implements Consumer<String> {
    public enum Stage {
        PLATES("Building the tectonic plates",true),
        EROSION("Eroding to equilibrium",true),
        CLIMATE("Climate and ocean currents",true),
        RIVERS("Rivers and lakes",true),
        LANDFORMS("Sea floor and landforms",true),
        ROCK("Rock and sediment",true),
        SITES("Siting the landforms",false),
        STRONGHOLDS("Placing the stronghold rings",false),
        SPAWN("Preparing a safe spawn",false),
        SPAWN_CHUNKS("Generating the spawn chunks",false);
        public final String title;
        /** Whether the stage is the planet model's own, which runs before any other. */
        public final boolean planet;
        Stage(String title,boolean planet) {this.title=title;this.planet=planet;}
        public String translationKey() {return "gui.realistic_worldgen.loading.stage."+name().toLowerCase(Locale.ROOT);}
    }
    public enum State {PENDING,RUNNING,DONE}
    public enum SpawnStep {SEARCHING,GENERATING,VERIFYING}
    /** One stage as the screen draws it: seconds since it began (to its end once done), and its count where it has one
     *  (total zero: a count with no known end; done and total zero: no count). */
    public record StageView(Stage stage,State state,double seconds,int done,int total,String detail) {
        public double fraction() {return state==State.DONE?1:total>0?Math.min(1,done/(double)total):Double.NaN;}
    }

    private static final int STAGES=Stage.values().length;
    private static volatile PlanetProgress current;

    private final long opened=System.nanoTime();
    private final AtomicLongArray started=new AtomicLongArray(STAGES),finished=new AtomicLongArray(STAGES),logged=new AtomicLongArray(STAGES);
    private final AtomicIntegerArray done=new AtomicIntegerArray(STAGES),total=new AtomicIntegerArray(STAGES);
    private final AtomicReferenceArray<String> detail=new AtomicReferenceArray<>(STAGES);
    private final Consumer<String> log;
    private volatile Stage planetStage;
    private volatile boolean closed;
    private volatile SpawnStep spawnStep=SpawnStep.SEARCHING;
    private final java.util.concurrent.ConcurrentHashMap<String,Boolean> construction=new java.util.concurrent.ConcurrentHashMap<>();
    public final int side,sea;
    public final PlanetConfig.Topology topology;

    // ---- the planet, as the model builds it
    public volatile PlanetGrid grid;
    public volatile float[] height,temperature,moisture;
    public volatile short[] plate;
    public volatile byte[] boundary,sediment;
    public volatile RiverNetwork rivers;
    public volatile LakeGraph lakes;
    /** The volcanoes and the rock provinces, handed over when they are built, so the map can colour a cone, a caldera, a lava
     *  field and a red-rock country. Read-only to the map; null until the model has made them. */
    public volatile Volcanoes volcanoes;
    public volatile Geology geology;
    // NOT RECORDED: where each stronghold search landed. It used to be, and the loading screen drew a marker on the globe
    // for every one and named the last one's block position under the stage -- so a player watching their world being made
    // was handed the stronghold rings before they had found anything. The stage, its count and its time stay; where they
    // are does not leave the server. Anything else a player is meant to find belongs on the same side of this line.
    public volatile int spawnX,spawnZ;
    public volatile boolean spawnKnown;
    public enum SpawnDifficulty {
        EASY("Easy"),MODERATE("Moderate"),CHALLENGING("Hard");
        public final String label;
        SpawnDifficulty(String label) {this.label=label;}
    }
    /** One model-scored broad region offered before the player resorts to placing a custom marker. */
    public record SpawnRecommendation(int x,int z,int elevation,String title,String description,SpawnDifficulty difficulty,String brief,boolean starter) {
        /** {@code starter}: the automatic spawn, which the map marks with the vanilla target cross. */
        public SpawnRecommendation(int x,int z,int elevation,String title,String description,SpawnDifficulty difficulty,String brief) {
            this(x,z,elevation,title,description,difficulty,brief,false);
        }
        /** {@code brief} is the few words a compact list row shows beside the title; empty when there are none. */
        public SpawnRecommendation(int x,int z,int elevation,String title,String description,SpawnDifficulty difficulty) {
            this(x,z,elevation,title,description,difficulty,"",false);
        }
    }
    /** The broad kind of ground under a point, named for the picker's readout. Coarse: one word for a whole map cell,
     *  from the same fields the map is coloured from, never from a generated chunk. */
    public enum Ground {
        DEEP_OCEAN("Deep ocean"),OCEAN("Ocean"),FROZEN_OCEAN("Frozen ocean"),LAKE("Lake"),RIVER("River"),
        SNOW("Snowfield"),TUNDRA("Tundra"),TAIGA("Taiga"),FOREST("Forest"),PLAINS("Plains"),SAVANNA("Savanna"),
        DESERT("Desert"),JUNGLE("Jungle"),UNKNOWN("Unsurveyed");
        public final String label;
        Ground(String label) {this.label=label;}
        public String translationKey() {return "gui.realistic_worldgen.loading.ground."+name().toLowerCase(Locale.ROOT);}
    }
    /** What the planet holds at one block column, as the coarse model knows it: where it is, how high, and what kind of
     *  ground. {@code elevation} is metres above sea level on land and metres of water below sea on water. */
    public record Site(int x,int z,int elevation,boolean water,Ground ground,double temperature,double moisture,boolean inside,
                       int plate,int boundary,int sediment) {}
    /** Why a point cannot be picked. The model's own coarse answer; the server still verifies the block it lands on. */
    public enum Refusal {NONE,OFF_PLANET,OUTSIDE_BORDER,OCEAN,NOT_READY}
    private volatile boolean choosingSpawn;
    private volatile String spawnChoiceMessage;
    private volatile List<SpawnRecommendation> spawnRecommendations=List.of();

    private PlanetProgress(PlanetConfig config,Consumer<String> log) {
        this.log=log;side=config.side();sea=config.seaLevel();topology=config.topology();
    }
    /** Starts recording a world's creation: the generator calls this before it builds or reads its planet. */
    public static PlanetProgress open(PlanetConfig config,Consumer<String> log) {
        var progress=new PlanetProgress(config,log);
        current=progress;
        log.accept(String.format(Locale.ROOT,"[loading] Creating a planet of %d blocks (%s)",config.side(),config.topology().name().toLowerCase(Locale.ROOT)));
        return progress;
    }
    /** The world being created in this JVM, or null: none, or a vanilla one. */
    public static PlanetProgress current() {return current;}
    /** The player is standing in the world, or the server stopped: the record is let go and a later load screen is vanilla's. */
    public void close() {
        if(closed) return;
        // What is still running ends here, with the count it reached: a landform the world did not need yet is built when
        // the first chunk asking for it is generated.
        for(var stage:Stage.values()) if(started.get(stage.ordinal())!=0) finish(stage);
        closed=true;
        // A spawn choice offered to the player outlives the loading screen: the record stays reachable so the choosing
        // screen can go on drawing the planet from it. finishSpawnChoice lets it go.
        if(current==this&&!choosingSpawn) current=null;
        log.accept(String.format(Locale.ROOT,"[loading] Planet world ready after %.1f s",seconds()));
    }
    public boolean closed() {return closed;}
    public SpawnStep spawnStep() {return spawnStep;}
    /** The server identifies the actual blocking operation; clients never infer it from translated prose. */
    public void spawnStep(SpawnStep step,String message) {
        if(closed) return;
        spawnStep=java.util.Objects.requireNonNull(step);
        detail(Stage.SPAWN,message);
    }
    /** Called only by the winning constructor of a shared field, never by workers waiting for it. */
    void constructionStarted(String name) {if(!closed) construction.put(name,Boolean.TRUE);}
    void constructionFinished(String name) {construction.remove(name);}
    private String spawnDetail(String fallback) {
        if(spawnStep!=SpawnStep.GENERATING||construction.isEmpty()) return fallback;
        var names=construction.keySet().stream().sorted().limit(2).toList();
        return names.isEmpty()?fallback:"Building "+String.join(" · ",names);
    }
    /** Seconds since the record was opened. */
    public double seconds() {return (System.nanoTime()-opened)/1e9;}

    // ---------------------------------------------------------------- written by the server

    /** The planet model's own messages: logged as they always were, and shown under the stage running. */
    @Override public void accept(String message) {
        log.accept(message);
        var stage=planetStage;
        if(stage!=null) detail.set(stage.ordinal(),message);
    }
    /** The model moving to its next stage: the one before it ends here. */
    public void planetStage(Stage stage) {
        var before=planetStage;
        if(before!=null&&before!=stage) finish(before);
        planetStage=stage;begin(stage);
    }
    /** The model is built: its last stage ends. */
    public void planetDone() {
        var before=planetStage;
        if(before!=null) finish(before);
        planetStage=null;
    }
    public void begin(Stage stage) {
        if(started.compareAndSet(stage.ordinal(),0,System.nanoTime()))
            log.accept("[loading] "+stage.title+"...");
    }
    public void finish(Stage stage) {
        begin(stage);
        int i=stage.ordinal();
        if(finished.compareAndSet(i,0,System.nanoTime())) {
            int n=done.get(i),of=total.get(i);
            String count=of>0?String.format(Locale.ROOT," (%d of %d)",n,of):n>0?String.format(Locale.ROOT," (%d)",n):"";
            log.accept(String.format(Locale.ROOT,"[loading] %s: done in %.1f s%s",stage.title,(finished.get(i)-started.get(i))/1e9,count));
        }
    }
    public void detail(Stage stage,String text) {detail.set(stage.ordinal(),text);}
    public void total(Stage stage,int n) {total.set(stage.ordinal(),n);}
    /** The stage's count now; the stage begins if it has not. */
    public void progress(Stage stage,int now,int of) {
        begin(stage);done.set(stage.ordinal(),now);total.set(stage.ordinal(),of);logCount(stage);
    }
    /** One more of the stage's count; it ends when the count reaches a known total. */
    public int increment(Stage stage) {
        begin(stage);
        int i=stage.ordinal(),n=done.incrementAndGet(i),of=total.get(i);
        if(of>0&&n>=of) finish(stage);else logCount(stage);
        return n;
    }
    /** A running count in the log every five seconds, so a dedicated server shows the long stages moving. */
    private void logCount(Stage stage) {
        int i=stage.ordinal();long now=System.nanoTime(),last=logged.get(i);
        if(now-Math.max(last,started.get(i))<5_000_000_000L||!logged.compareAndSet(i,last,now)) return;
        int n=done.get(i),of=total.get(i);
        log.accept(of>0?String.format(Locale.ROOT,"[loading] %s: %d of %d, %.0f s",stage.title,n,of,(now-started.get(i))/1e9)
                :String.format(Locale.ROOT,"[loading] %s: %d, %.0f s",stage.title,n,(now-started.get(i))/1e9));
    }
    /** The coarse fields the map is drawn from, as the model allocates them; it goes on writing them. */
    public void planet(PlanetGrid grid,float[] height,short[] plate,byte[] boundary,float[] temperature,float[] moisture,byte[] sediment) {
        this.height=height;this.plate=plate;this.boundary=boundary;this.temperature=temperature;this.moisture=moisture;this.sediment=sediment;
        this.grid=grid;
    }
    public void hydrology(RiverNetwork rivers,LakeGraph lakes) {this.lakes=lakes;this.rivers=rivers;}
    public void volcanoes(Volcanoes volcanoes) {this.volcanoes=volcanoes;}
    public void geology(Geology geology) {this.geology=geology;}
    public void spawn(int x,int z) {spawnX=x;spawnZ=z;spawnKnown=true;}
    /** Offers the player a spawn of their own choosing. NOTHING WAITS: the world opens on the spawn the game found, and
     *  the client puts a real screen up once the player is in it (SpawnChoiceService). */
    public void beginSpawnChoice() {beginSpawnChoice(List.of());}
    public void beginSpawnChoice(List<SpawnRecommendation> recommendations) {
        spawnRecommendations=List.copyOf(recommendations);
        choosingSpawn=true;spawnChoiceMessage=null;
    }
    public boolean choosingSpawn() {return choosingSpawn;}
    public String spawnChoiceMessage() {return spawnChoiceMessage;}
    public void spawnChoiceMessage(String message) {spawnChoiceMessage=message;}
    public List<SpawnRecommendation> spawnRecommendations() {return spawnRecommendations;}
    /** Radius of the broad area picked on the map: 1,024 to 4,096 blocks across, depending on planet size. */
    public int spawnChoiceRadius() {return Math.max(512,side/32);}
    /** The choice is over, kept or moved. The record is let go with it, if the world was already ready. */
    public void finishSpawnChoice() {
        choosingSpawn=false;spawnChoiceMessage=null;spawnRecommendations=List.of();
        if(closed&&current==this) current=null;
    }
    /** Whether a block column is inside the world the planet will make: a bounded planet stops at its edge, a wrapped one
     *  has no edge at all. A pick outside is refused before it can reach the server. */
    public boolean inside(double blockX,double blockZ) {
        if(topology==PlanetConfig.Topology.WRAPPED) return true;
        double edge=side/2.0-64;
        return Math.abs(blockX)<=edge&&Math.abs(blockZ)<=edge;
    }
    /** What the coarse planet holds at a block column: null while the model has not handed over its fields yet. Read-only,
     *  safe on the client's render thread while the server goes on writing the same arrays. */
    public Site site(double blockX,double blockZ) {
        var g=grid;var h=height;
        if(g==null||h==null) return null;
        int cell=g.cellAt(blockX,blockZ);
        if(cell<0||cell>=h.length) return null;
        double ground=Float.isFinite(h[cell])?h[cell]:sea-1;
        boolean water=ground<=sea;
        var t=temperature;var m=moisture;
        double warmth=t!=null&&cell<t.length&&Float.isFinite(t[cell])?t[cell]:0;
        double wet=m!=null&&cell<m.length&&Float.isFinite(m[cell])?m[cell]:.5;
        boolean climateKnown=finished.get(Stage.CLIMATE.ordinal())!=0;
        var rivers=this.rivers;var lakes=this.lakes;
        Ground kind;
        if(water) kind=warmth<-.55?Ground.FROZEN_OCEAN:sea-ground>28?Ground.DEEP_OCEAN:Ground.OCEAN;
        else if(rivers!=null&&rivers.contains(cell)) kind=Ground.RIVER;
        else if(lakes!=null&&lakes.lake(cell)>=0) kind=Ground.LAKE;
        else if(!climateKnown) kind=Ground.UNKNOWN;
        else kind=land(warmth,wet);
        int elevation=(int)Math.round(water?sea-ground:ground-sea);
        var plates=this.plate;var boundaries=this.boundary;var grades=this.sediment;
        int b=boundaries==null||cell>=boundaries.length?-1:boundaries[cell];
        return new Site((int)Math.round(blockX),(int)Math.round(blockZ),elevation,water,kind,warmth,wet,inside(blockX,blockZ),
                plates==null||cell>=plates.length?-1:plates[cell],b<0||b>2?-1:b,
                grades==null||cell>=grades.length?-1:grades[cell]);
    }
    /** The same climate bands the loading map paints the ground with, named. */
    public static Ground land(double warmth,double wet) {
        if(warmth<-.55) return Ground.SNOW;
        if(warmth<-.18) return wet>.42?Ground.TAIGA:Ground.TUNDRA;
        if(wet<.18) return Ground.DESERT;
        if(warmth>.48&&wet>.68) return Ground.JUNGLE;
        if(warmth>.42&&wet<.42) return Ground.SAVANNA;
        return wet>.56?Ground.FOREST:Ground.PLAINS;
    }
    /** Whether a broad region may be picked, and if not, why. The eventual block spawn is still verified by the server,
     *  which knows about lava, structures and the blocks themselves; this only refuses what the model can already see. */
    public Refusal canSpawnAt(double blockX,double blockZ) {
        if(grid==null||height==null) return Refusal.NOT_READY;
        if(!inside(blockX,blockZ)) return Refusal.OUTSIDE_BORDER;
        return spawnRegionHasLand(blockX,blockZ,spawnChoiceRadius())?Refusal.NONE:Refusal.OCEAN;
    }
    /** Cheap client-side rejection for a selected area containing only ocean. The server performs the authoritative search. */
    public boolean spawnRegionHasLand(double centerX,double centerZ,int radius) {
        var g=grid;var h=height;if(g==null||h==null) return false;
        double r=Math.abs((double)radius),radius2=r*r,cw=g.config.cellWidth();
        boolean wrapped=topology==PlanetConfig.Topology.WRAPPED;
        if(wrapped) {
            centerX=Math.IEEEremainder(centerX,side);
            centerZ=Math.IEEEremainder(centerZ,side);
        }
        // Only cells in the pick's bounding square can pass the exact circle test.
        // Keep the published height field live and visit each wrapped cell at most once.
        for(int face=0;face<g.config.faces();face++) {
            double ox=topology==PlanetConfig.Topology.CUBE?CubeAtlas.originX(side,face):-side*.5;
            double oz=topology==PlanetConfig.Topology.CUBE?CubeAtlas.originZ(side,face):-side*.5;
            int x0=(int)Math.floor((centerX-r-ox)/cw),x1=(int)Math.floor((centerX+r-ox)/cw);
            int z0=(int)Math.floor((centerZ-r-oz)/cw),z1=(int)Math.floor((centerZ+r-oz)/cw);
            if(wrapped) {
                x1=Math.min(x1,x0+g.n-1);
                z1=Math.min(z1,z0+g.n-1);
            } else {
                x0=Math.max(0,x0);x1=Math.min(g.n-1,x1);
                z0=Math.max(0,z0);z1=Math.min(g.n-1,z1);
            }
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
                int i=g.index(face,x,z);
                if(h[i]<=sea+4) continue;
                double[] at=g.block(face,g.x(i),g.z(i));
                double dx=Math.abs(at[0]-centerX),dz=Math.abs(at[1]-centerZ);
                if(wrapped) {dx=Math.min(dx,side-dx);dz=Math.min(dz,side-dz);}
                if(dx*dx+dz*dz<=radius2) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- read by the screen

    /** Every stage as it stands now. */
    public List<StageView> stages() {
        long now=System.nanoTime();var out=new ArrayList<StageView>(STAGES);
        for(var stage:Stage.values()) {
            int i=stage.ordinal();long begun=started.get(i),ended=finished.get(i);
            State state=ended!=0?State.DONE:begun!=0?State.RUNNING:State.PENDING;
            double seconds=begun==0?0:((ended!=0?ended:now)-begun)/1e9;
            String message=detail.get(i);
            if(stage==Stage.SPAWN&&state==State.RUNNING) message=spawnDetail(message);
            out.add(new StageView(stage,state,seconds,done.get(i),total.get(i),message));
        }
        return out;
    }
    /** The stage the screen should name as happening: the latest begun of those still running, else the last to end. */
    public Stage headline() {
        Stage running=null,ended=null;long runningAt=-1,endedAt=-1;
        for(var stage:Stage.values()) {
            int i=stage.ordinal();long begun=started.get(i),end=finished.get(i);
            if(begun!=0&&end==0&&begun>runningAt) {running=stage;runningAt=begun;}
            if(end!=0&&end>endedAt) {ended=stage;endedAt=end;}
        }
        return running!=null?running:ended;
    }
}
