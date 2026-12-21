package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** R231. Hot springs: an onsen or an Icelandic hot pot, a cluster of clear, hot, mineral pools welling up where geothermal
 *  heat meets groundwater, with a mineral rim, bright algal colour at the cooler edges, warm bare ground round them and a
 *  runoff trail stepping away downhill.
 *
 *  <h2>Why here</h2>
 *  The HEAT is the geothermal heat R205's sulfur flats and R206's terraces read ({@link SulfurFlats#heat}): magmatic ground
 *  near by, a rift, a young transform or a hotspot plume, blurred over two cells, in a district {@link Fumaroles}' own field
 *  says is venting. The GROUNDWATER is the ground itself: a hot spring is rain that sank, was heated at depth and came back
 *  up, so it needs ground that holds water and lets it out again — land above the shore, off the sea, off channels and
 *  wetlands, and not an arid basin's salt floor, which is where the water leaves rather than arrives.
 *
 *  And the ROCK and the GROUND are what keep this apart from its neighbours, by cause and not by a spacing rule:
 *  <ul>
 *  <li>NOT CARBONATE. Water circulating through limestone or marble comes up charged with calcium carbonate and builds
 *      R206's terraces; that rock is {@link TravertineTerraces#CARBONATE_SHARE} of a column or more, and a hot spring rises
 *      through the rest. The travertine class says as much in its own first paragraph: heat without carbonate makes a hot
 *      spring.</li>
 *  <li>GENTLE. A terrace is a hillside landform — its water has to run thin and fast over a lip to build one, and R206 asks
 *      a slope of {@link TravertineTerraces#SLOPE_MIN} at least. A hot spring is the opposite: water standing in the ground's
 *      own hollows, so it is sited where the ground is flatter than {@link #SLOPE_MAX}, under that line. The two rules can
 *      never choose one column, and a group is refused outright inside an apron's reach besides.</li>
 *  </ul>
 *  Cold and mountain country is where a hot spring READS — Hokkaido, Iceland, the Andes — so the candidate score prefers it
 *  and the census counts it, but it is a preference and not a gate: a hot spring in warm country is a real thing, and a gate
 *  would have left whole presets with none (R202).
 *
 *  <h2>The pools</h2>
 *  R231 asks for pools that follow the ground rather than circles, and these are the ground: a pool is a HOLLOW FLOODED TO
 *  ITS SPILL POINT. From the spring column the water is raised a block at a time and the ground filled from it each time,
 *  four ways, and the last level whose flood stays inside {@link #MAIN_REACH} blocks of the spring, under {@link #CAP}
 *  columns and inside a lip no more than {@link #COLLAR} blocks under it, is the pool. So its outline is a contour of the
 *  real ground, its depth is the hollow's own depth (deep at the middle, a block at the edge), and no radius, ellipse or
 *  noise outline is drawn anywhere: a knoll standing out of the water is left standing, and an inlet in the ground is an
 *  inlet in the pool.
 *
 *  Nothing is excavated and nothing is filled. The bed is the ground the flood ran over — the spring's own mouth is dug one
 *  block, for a throat — and the only blocks built are the RIM: the columns round the water that stand under its surface,
 *  raised to it in mineral deposit, at most {@link #COLLAR} blocks. That is why the flood rejects a lip lower than that: a
 *  pool perched on a break of slope would need a wall round it, and a wall is what R168 forbids.
 *
 *  A cluster is two to {@link #POOLS_MAX} pools: the spring, then siblings walked downhill from bearings round it, each
 *  flooded the same way with its own reach, so they differ in size and level as the ground differs, and each is kept two
 *  blocks clear of the others so no two waters ever touch. From the lowest pool the RUNOFF leaves down the fall line — a
 *  mineral trail with a string of small pools stepping down it, each flooded by the same rule — which is what a hot spring's
 *  outflow looks like and never a flowing stream that would have to be simulated.
 *
 *  Not terrain: built lazily from finished columns by the model ({@link PlanetModel#hotSprings}) the first time the biome
 *  source or the decoration asks, never by the sampler. */
public final class HotSprings {
    /** Geothermal heat a spring's cells must carry, after the blur: the sulfur flats' and terraces' own bar. */
    static final double HEAT_BAR=SulfurFlats.HEAT_BAR;
    /** The district field a spring must reach. Between the sulfur flats' bar (0, a basin gathers a whole flank's water) and
     *  the terraces' ({@link TravertineTerraces#DISTRICT_BAR}, the core of a venting district): a spring is plumbing reaching
     *  the surface, as a terrace's is, but it needs no fall to build on and so is commoner. */
    static final double DISTRICT_BAR=.35;
    /** At or over this share of carbonate in the column the water comes up charged with carbonate and R206 builds terraces
     *  instead: the terraces' own line, read from the same place, so the two rules cannot disagree. */
    static final double CARBONATE_MAX=TravertineTerraces.CARBONATE_SHARE;
    /** Ground steeper than this, as rise over run over six blocks, is a hillside: R206's ground, under its own
     *  {@link TravertineTerraces#SLOPE_MIN}, so a column can never satisfy both rules. */
    static final double SLOPE_MAX=.11;
    /** Vanilla's cold band: at or under this the climate table hands out taiga and snow, and steam off water shows. A
     *  preference in the score and a column in the census, never a gate. */
    public static final double COLD=-.15;
    /** Metres over the sea at which the score counts a spring as mountain country. */
    static final int MOUNTAIN=100;
    /** Hot venting cells examined per district, lattice points per side over each, springs tried, and groups kept. */
    static final int CELLS_PER_DISTRICT=8,LATTICE=4,TRIES=6,PER_DISTRICT=1;
    /** Blocks between two clusters, and from a cluster to a travertine apron's spring (past that apron's run). */
    static final double SPACING=640,TRAVERTINE_CLEAR=96;
    /** Blocks a cluster keeps clear of a geyser basin's outline (past its lobed reach): about the most a cluster spreads,
     *  its runoff and siblings included. A geyser basin IS a field of hot pools on sinter, sited on the same heat by
     *  R222; a cluster sited inside one was built and then buried under the basin's sinter, mats and vents, which is what
     *  a player found at the end of {@code /planet locate hot_springs} ("hot springs gen are broken", 2026-09-21: on
     *  SMALL at seed 847 the one cluster the locator named lay in the middle of a basin, 59 blocks of its travertine left
     *  standing among the basin's 12,797 of sinter). The basin keeps its ground, as the terraces do. */
    static final double GEYSER_BASIN_CLEAR=96;
    /** How far a flood may run from its spring before the hollow counts as open ground, for the spring's own pool and for a
     *  sibling. An onsen pool is metres across; the largest here is about sixteen blocks wide. */
    static final int MAIN_REACH=8,SIBLING_REACH=5;
    /** The most columns one flood may hold before it counts as escaped. A disc of the main reach is 253. */
    static final int CAP=250;
    /** The deepest water a flood may stand in: past this the hollow is a pot, not a pool. */
    static final int MAX_DEPTH=6;
    /** The most a rim column may be raised to hold the water beside it. Two blocks of deposit is a spring's own lip; more
     *  would be a wall built round a pool perched on a slope. */
    static final int COLLAR=2;
    /** The fewest columns of water the spring's pool may hold, a sibling, and a runoff bead. */
    static final int MIN_AREA=7,SIBLING_MIN_AREA=4,BEAD_MIN_AREA=3;
    /** Bearings tried round the spring for siblings, and the reach of the walk out to each. */
    static final int SIBLINGS_TRIED=12;
    /** The most pools a cluster holds before its runoff beads: a few, as an onsen or a hot-pot field is. */
    static final int POOLS_MAX=5;
    static final double SIBLING_NEAR=3,SIBLING_FAR=16;
    /** The box searched round a bearing for the hollow a sibling stands in: half a side, in blocks. */
    static final int LOW_SEARCH=4;
    /** The runoff: blocks walked per step down the fall line, the longest run, the least slope it keeps to, and the spacing
     *  of the beads strung along it. */
    static final double RUNOFF_STEP=2,RUNOFF_MAX=72,RUNOFF_SLOPE=.02,BEAD_SPACING=7;
    /** How far the warm ground reaches past the water, before the edge wanders: the scalded apron a spring keeps clear. */
    static final double APRON=7;
    private static final long SALT=0x4057A317L;

    /** What a column of a cluster is. Nothing here is a radius: every kind is decided from the flooded sets and the
     *  ground. */
    public enum Kind {
        /** Not a cluster's column. */ NONE,
        /** Standing spring water, its bed the ground the flood ran over. */ WATER,
        /** The spring's own mouth: water over a throat dug one block into the bed. */ VENT,
        /** A column round the water, raised in mineral deposit to the level it holds. */ RIM,
        /** The mineral trail the runoff lays between its beads, and the sinter apron at the water's edge. */ SINTER,
        /** The warm, wet ground round the pools: bare, scalded, mat in patches. */ SCALD
    }
    /** The block a column's top (or a pool's bed) is made of. */
    public enum Floor {
        /** Old mineral deposit: the mod's travertine. */ TRAVERTINE,
        /** Fresh white deposit at a lip or a vent: vanilla calcite. */ CALCITE,
        /** The red of cinnabar, the mercury sulfide hot water lays down at a pool's edge: vanilla's cinnabar rock. */ CINNABAR,
        /** The yellow of sulfur crusting the cooler wet ground outside it: vanilla's sulfur rock. */ SULFUR,
        /** Bare warm ground: coarse dirt. */ DIRT,
        /** Bare warm ground: gravel, in patches. */ GRAVEL,
        /** The ground's own cover, left alone: the warm ground is bare in patches and not a painted disc. */ NATIVE
    }

    /** One flooded hollow: its spring column, the level its water stands at, and the columns of its water and its rim,
     *  each sorted for binary search. {@code bead} marks the small pools strung down the runoff. */
    public record Pool(int id,int x,int z,int level,double radius,long[] water,long[] rim,
                       int minX,int maxX,int minZ,int maxZ,boolean bead) {
        public int area() {return water.length;}
        public boolean water(int bx,int bz) {return Arrays.binarySearch(water,key(bx,bz))>=0;}
        public boolean rim(int bx,int bz) {return Arrays.binarySearch(rim,key(bx,bz))>=0;}
    }
    /** One cluster: where it is, what heats it, the climate it stands in, its pools (the spring's first) and the fall line
     *  its runoff takes, with the bounds every query checks first. */
    public record Group(int id,int face,int x,int z,double heat,double district,SulfurFlats.Source source,
                        double temperature,int elevation,List<Pool> pools,double[] path,
                        double minX,double maxX,double minZ,double maxZ,long seed) {
        public Pool spring() {return pools.getFirst();}
        /** Cold country: the band vanilla's climate table hands taiga and snow, where the steam shows. */
        public boolean cold() {return temperature<=COLD;}
        public int area() {int n=0;for(var p:pools) n+=p.area();return n;}
        public int bathing() {int n=0;for(var p:pools) if(!p.bead()) n+=p.area();return n;}
        public double runoff() {return path.length<4?0:(path.length/2-1)*RUNOFF_STEP;}
    }

    private final PlanetModel model;
    private record Layout(List<Group> groups,BitSet groupCells,String census) {}
    private record Sources(int land,int hot,HashMap<Integer,double[]> venting,BitSet possible) {}
    private volatile Sources sources;
    private volatile Layout layout;

    /** A biome worker outside every possible cluster need not wait for global placement. */
    public static HotSprings of(PlanetModel model) {return model.springQueries();}
    /** Conservative rejection before an inventory read. While placement is pending, the
     *  source mask includes entire vent cells and volcanic flanks plus maximum group reach.
     *  Once placed, use the same group mask that nearest checks before selecting any owner. */
    public boolean mayClaimChunk(int minX,int minZ) {
        Layout ready=layout;
        if(ready!=null) return intersectsChunk(model.grid,ready.groupCells,minX,minZ);
        Sources pending=sources;
        return pending==null||intersectsChunk(model.grid,pending.possible,minX,minZ);
    }

    static boolean intersectsChunk(PlanetGrid grid,BitSet mask,int minX,int minZ) {
        // On the bounded plane each clamped cell axis is monotone. Include every row
        // and column even for small cells and chunks crossing a cell boundary.
        if(grid.config.topology()!=PlanetConfig.Topology.BOUNDED) return true;
        if(mask.isEmpty()) return false;
        int lo=grid.cellAt(minX,minZ),hi=grid.cellAt(minX+15.,minZ+15.);
        if(lo==hi) return mask.get(lo);
        int width=grid.x(hi)-grid.x(lo);
        for(int start=lo;start<=hi;start+=grid.n)
            for(int i=start;i<=start+width;i++) if(mask.get(i)) return true;
        return false;
    }

    public List<Group> groups() {return model.hotSprings().layout.groups;}
    public String census() {return model.hotSprings().layout.census;}

    static long key(int x,int z) {return ((long)x<<32)^(z&0xFFFFFFFFL);}

    HotSprings(PlanetModel model) {
        this.model=model;var grid=model.grid;int sea=model.config.seaLevel();
        int land=0,hot=0;
        var heatCache=new HashMap<Integer,double[]>();
        var venting=new HashMap<Integer,double[]>();// cell -> {heat, district, source}
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+Fumaroles.SHORE_MARGIN) continue;
            land++;
            double[] h=SulfurFlats.heat(model,i,heatCache);
            if(h[0]<HEAT_BAR) continue;
            hot++;
            double district=model.fumaroles.district(grid.face(i),grid.u(i),grid.v(i));
            if(district<DISTRICT_BAR) continue;
            // Carbonate country is R206's, whatever else is true of it.
            if(TravertineTerraces.carbonateShare(model.lithology.sequence(i),model.geology.province(i))>=CARBONATE_MAX) continue;
            venting.put(i,new double[]{h[0],district,h[1]});
        }
        sources=new Sources(land,hot,venting,possible(grid,venting.keySet(),
                model.volcanoes==null?List.of():model.volcanoes.edifices()));
    }

    /** One-axis allowance from a candidate to the outer edge of its group box. Downhill 12,
     *  main radius at most 17 (even a full 29 by 29 cut), sibling offset 16 plus search 4,
     *  rim 11, runoff 72, bead rim 8 and apron 17 leave over 30 blocks for rounding.
     *  Mark the whole source cell or volcanic flank, including candidates that later lose. */
    private static final int MAX_GROUP_OFFSET=192;
    static BitSet possible(PlanetGrid grid,Iterable<Integer> venting,List<Volcanoes.Edifice> edifices) {
        if(grid.config.topology()!=PlanetConfig.Topology.BOUNDED) return null;
        var mask=new BitSet(grid.count);
        double half=grid.config.cellWidth()*.5;
        for(int cell:venting) {
            double[] p=grid.block(0,grid.x(cell),grid.z(cell));
            include(grid,mask,p[0],p[1],half+MAX_GROUP_OFFSET);
        }
        for(var e:edifices) if(VolcanoSprings.eligible(e))
            include(grid,mask,e.x(),e.z(),e.radius()*VolcanoSprings.FLANK_TO+MAX_GROUP_OFFSET);
        return mask;
    }
    private static void include(PlanetGrid grid,BitSet mask,double x,double z,double radius) {
        int lo=grid.cellAt(x-radius,z-radius),hi=grid.cellAt(x+radius,z+radius);
        for(int row=grid.z(lo);row<=grid.z(hi);row++)
            mask.set(row*grid.n+grid.x(lo),row*grid.n+grid.x(hi)+1);
    }

    /** Only PlanetModel.hotSprings calls this, under its placement lock. A failed build leaves
     *  the sources intact for retry. Publish the whole layout before retiring the coarse map. */
    HotSprings finish() {
        if(layout==null) {
            layout=place(sources);
            sources=null;
        }
        return this;
    }

    private Layout place(Sources input) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        int land=input.land,hot=input.hot;var venting=input.venting;
        // Districts: the venting non-carbonate cells joined through their eight neighbours, in cell order.
        var districts=new ArrayList<List<Integer>>();var seen=new BitSet(grid.count);
        var order=new ArrayList<>(venting.keySet());order.sort(null);
        for(int start:order) {
            if(seen.get(start)) continue;
            var members=new ArrayList<Integer>();var stack=new ArrayList<Integer>();stack.add(start);seen.set(start);
            while(!stack.isEmpty()) {
                int c=stack.removeLast();members.add(c);
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int n=grid.neighbor(c,dx,dz);
                    if(!seen.get(n)&&venting.containsKey(n)) {seen.set(n);stack.add(n);}
                }
            }
            districts.add(members);
        }
        // The terraces and the geyser basins a spring gives way to are asked for when the first district is placed, not
        // before: built beside this rather than inside it, they are usually done by then.
        TravertineTerraces terraces=null;
        GeyserBasins basins=null;
        var found=new ArrayList<Group>();
        int noGround=0,tried=0,noPool=0,edge=0,crowded=0,nearTerraces=0,inBasin=0,carbonate=0,cold=0,mountain=0;
        // The districts' candidate columns are each a pure function of the district's own ground, so they are all listed
        // across the pool before any district is placed in order -- while the terraces and geyser basins this waits on
        // are still being built beside it. Identical to listing them one by one.
        @SuppressWarnings("unchecked") List<double[]>[] listed=new List[districts.size()];
        java.util.stream.IntStream.range(0,districts.size()).parallel().forEach(k->listed[k]=candidates(districts.get(k),venting,sea));
        for(int d=0;d<districts.size();d++) {
            var candidates=listed[d];
            if(candidates.isEmpty()) {noGround++;continue;}
            if(terraces==null) {terraces=TravertineTerraces.of(model);basins=GeyserBasins.of(model);}
            int placed=0;
            for(int c=0;c<Math.min(TRIES,candidates.size())&&placed<PER_DISTRICT;c++) {
                double[] cand=candidates.get(c);
                int sx=(int)Math.floor(cand[0]),sz=(int)Math.floor(cand[1]);
                boolean near=false;
                for(var g:found) if(Math.hypot(g.x()-sx,g.z()-sz)<SPACING) near=true;
                if(near) {crowded++;continue;}
                // R206's ground comes first where the two could meet: a hillside apron reaches onto the flat at its toe.
                boolean apron=false;
                for(var f:terraces.fields()) if(Math.hypot(f.x()-sx,f.z()-sz)<TRAVERTINE_CLEAR+f.length()) apron=true;
                if(apron) {nearTerraces++;continue;}
                // R222's ground likewise: a geyser basin is hot pools on sinter already, and its decoration would bury these.
                boolean basin=false;
                for(var f:basins.fields()) if(Math.hypot(f.x()-sx,f.z()-sz)<GEYSER_BASIN_CLEAR+f.radius()*GeyserBasins.REACH) basin=true;
                if(basin) {inBasin++;continue;}
                var p=grid.facePoint(cand[0],cand[1]);
                double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                double margin=(RUNOFF_MAX+MAIN_REACH+SIBLING_FAR+SIBLING_REACH+APRON+16)/cw+1;
                if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {edge++;continue;}
                tried++;
                long seed=Noise.mix(model.seed^SALT^(long)cand[3]*0x9E3779B97F4A7C15L^c);
                var group=build(found.size(),p.face(),sx,sz,cand,seed,sea);
                if(group==null) {noPool++;continue;}
                // The spring stands in the hollow its candidate drains to, up to a dozen blocks off, and the rock is painted by
                // the wandering material boundary rather than the coarse cell the district was read from: so the column the
                // water rises through is asked again, by the lithology's own measure, and a carbonate one is R206's.
                int rock=MaterialBoundary.cell(grid,model.seed,group.x()+.5,group.z()+.5);
                if(TravertineTerraces.carbonateShare(model.lithology.sequence(rock),model.geology.province(rock))>=CARBONATE_MAX) {carbonate++;continue;}
                found.add(group);
                if(group.cold()) cold++;
                if(group.elevation()>=MOUNTAIN) mountain++;
                placed++;
            }
        }
        // VX-5. A warm volcano's own flank springs, after the districts' so that a district's cluster keeps the ground it was
        // sited on and a flank cluster only takes what is left. The same refusals as a district's, with the volcano's own
        // spacing: a flank is a few hundred blocks round, not a district's six hundred and forty.
        int onVolcano=0;
        if(model.volcanoes!=null) {
            if(terraces==null) {terraces=TravertineTerraces.of(model);basins=GeyserBasins.of(model);}
            var edifices=model.volcanoes.edifices();
            @SuppressWarnings("unchecked") List<double[]>[] flank=new List[edifices.size()];
            VolcanoSprings.Ground ground=new VolcanoSprings.Ground() {
                @Override public boolean dry(int x,int z) {return HotSprings.dry(model.column(x,z),sea);}
                @Override public double height(int x,int z) {return model.column(x,z).height();}
                @Override public double slope(int x,int z) {return HotSprings.this.slope(x,z);}
                @Override public double temperature(int x,int z) {return model.column(x,z).temperature();}
            };
            java.util.stream.IntStream.range(0,edifices.size()).parallel().forEach(k->flank[k]=VolcanoSprings.candidates(edifices.get(k),ground,sea));
            for(int k=0;k<edifices.size();k++) {
                int mine=0;var kept=new ArrayList<double[]>();
                for(int c=0;c<flank[k].size()&&mine<VolcanoSprings.PER_EDIFICE&&c<TRIES*3;c++) {
                    double[] cand=flank[k].get(c);
                    if(!VolcanoSprings.apart(kept,cand)) continue;
                    int sx=(int)Math.floor(cand[0]),sz=(int)Math.floor(cand[1]);
                    boolean near=false;
                    for(var g:found) if(Math.hypot(g.x()-sx,g.z()-sz)<VolcanoSprings.APART) near=true;
                    if(near) {crowded++;continue;}
                    boolean apron=false;
                    for(var f:terraces.fields()) if(Math.hypot(f.x()-sx,f.z()-sz)<TRAVERTINE_CLEAR+f.length()) apron=true;
                    if(apron) {nearTerraces++;continue;}
                    boolean basin=false;
                    for(var f:basins.fields()) if(Math.hypot(f.x()-sx,f.z()-sz)<GEYSER_BASIN_CLEAR+f.radius()*GeyserBasins.REACH) basin=true;
                    if(basin) {inBasin++;continue;}
                    var p=grid.facePoint(cand[0],cand[1]);
                    double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                    double margin=(RUNOFF_MAX+MAIN_REACH+SIBLING_FAR+SIBLING_REACH+APRON+16)/cw+1;
                    if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {edge++;continue;}
                    tried++;
                    long seed=Noise.mix(model.seed^SALT^0x5B5L^(long)cand[3]*0x9E3779B97F4A7C15L^c);
                    var group=build(found.size(),p.face(),sx,sz,cand,seed,sea);
                    if(group==null) {noPool++;continue;}

                    int rock=MaterialBoundary.cell(grid,model.seed,group.x()+.5,group.z()+.5);
                    if(TravertineTerraces.carbonateShare(model.lithology.sequence(rock),model.geology.province(rock))>=CARBONATE_MAX) {carbonate++;continue;}
                    found.add(group);kept.add(cand);mine++;onVolcano++;
                    if(group.cold()) cold++;
                    if(group.elevation()>=MOUNTAIN) mountain++;
                }
            }
        }
        var groups=List.copyOf(found);
        var groupCells=new BitSet(grid.count);
        for(var g:groups) {
            double step=Math.max(1,cw/2);
            for(double z=g.minZ();z<=g.maxZ()+step;z+=step) for(double x=g.minX();x<=g.maxX()+step;x+=step)
                groupCells.set(grid.cellAt(Math.min(x,g.maxX()),Math.min(z,g.maxZ())));
        }
        var sources=new int[SulfurFlats.Source.values().length];
        int pools=0,beads=0,area=0;
        for(var g:groups) {
            sources[g.source().ordinal()]++;
            for(var pool:g.pools()) {if(pool.bead()) beads++;else pools++;area+=pool.area();}
        }
        String census=String.format(Locale.ROOT,"%d hot spring clusters in %d districts: %d land cells, %d over geothermal heat, %d venting and not carbonate; "
                        +"heated by magmatic ground %d, rift %d, transform %d, plume %d; %d pools and %d runoff beads over %d water columns; "
                        +"%d in cold country, %d in mountain country; %d springs tried; of the districts, %d have no gentle, dry, unclaimed ground; "
                        +"springs refused: %d flooded no pool, %d too near a face edge, %d too near another cluster, %d inside a travertine apron's reach, "
                        +"%d inside a geyser basin's reach, %d whose spring column is carbonate; %d of the clusters stand on a warm volcano's flank",
                groups.size(),districts.size(),land,hot,venting.size(),sources[0],sources[1],sources[2],sources[3],
                pools,beads,area,cold,mountain,tried,noGround,noPool,edge,crowded,nearTerraces,inBasin,carbonate,onVolcano);
        return new Layout(groups,groupCells,census);
    }

    @FunctionalInterface interface Columns {PlanetModel.Sample get(int x,int z);}

    private List<double[]> candidates(List<Integer> members,java.util.Map<Integer,double[]> venting,int sea) {
        return candidates(model.grid,members,venting,sea,model::column);
    }

    // Rank is part of the seed. Keep the original score, x, z order and stable ties.
    private static int rank(double[] a,double[] b) {
        return a[2]!=b[2]?Double.compare(b[2],a[2]):a[0]!=b[0]?Double.compare(a[0],b[0]):Double.compare(a[1],b[1]);
    }

    /** Only the first TRIES gentle sites can ever be tried. Score each cell's dry sites first,
     *  so a site below the current cut never needs four neighbouring terrain samples. Finish
     *  one cell at a time while its erosion tiles are still local to the worker. */
    static List<double[]> candidates(PlanetGrid grid,List<Integer> members,java.util.Map<Integer,double[]> venting,
                                     int sea,Columns columns) {
        members.sort((a,b)->{
            double sa=venting.get(a)[0]*(venting.get(a)[1]+.5),sb=venting.get(b)[0]*(venting.get(b)[1]+.5);
            return sa!=sb?Double.compare(sb,sa):Integer.compare(a,b);
        });
        var best=new ArrayList<double[]>(TRIES);
        var batch=new ArrayList<double[]>(LATTICE*LATTICE); // x, z, score, cell, heat, district, source
        for(int m=0;m<Math.min(CELLS_PER_DISTRICT,members.size());m++) {
            int cell=members.get(m);double[] v=venting.get(cell);
            double base=v[0]*(v[1]+.5);
            // Climate adds at most .35 for cold and .15 for height. A tie can still win by position.
            if(best.size()==TRIES&&base*1.5<best.getLast()[2]) break;
            batch.clear();
            for(int j=0;j<LATTICE;j++) for(int i=0;i<LATTICE;i++) {
                double[] b=grid.block(grid.face(cell),grid.x(cell)-.5+(i+.5)/LATTICE,grid.z(cell)-.5+(j+.5)/LATTICE);
                int bx=(int)Math.floor(b[0]),bz=(int)Math.floor(b[1]);
                var s=columns.get(bx,bz);
                if(!dry(s,sea)||s.height()<sea+6||s.channelDistance()<3) continue;
                // Cold and mountain country score higher: a steaming pool in snow is what R231 is about. .5 to 1.5.
                double climate=1+(s.temperature()<=COLD?.35:0)+(s.height()>=sea+MOUNTAIN?.15:0)
                        -Noise.clamp((s.temperature()-COLD)*.4,0,.5);
                double score=base*climate;
                if(best.size()==TRIES&&score<best.getLast()[2]) continue;
                batch.add(new double[]{bx+.5,bz+.5,score,cell,v[0],v[1],v[2]});
            }
            batch.sort(HotSprings::rank);
            for(var candidate:batch) {
                int index=best.size();
                while(index>0&&rank(candidate,best.get(index-1))<0) index--;
                if(index==TRIES) break; // The rest of this sorted cell cannot beat the last accepted site.
                int x=(int)Math.floor(candidate[0]),z=(int)Math.floor(candidate[1]);
                double dx=(columns.get(x+3,z).height()-columns.get(x-3,z).height())/6;
                if(Math.abs(dx)>SLOPE_MAX) continue;
                double dz=(columns.get(x,z+3).height()-columns.get(x,z-3).height())/6;
                if(Math.hypot(dx,dz)>SLOPE_MAX) continue;
                if(best.size()==TRIES) best.removeLast();
                best.add(index,candidate);
            }
        }
        return best;
    }
    /** Dry, unclaimed ground a spring can rise through: land clear of the shore, off channels, out of wetlands, and not a
     *  salt flat, where the water leaves the ground rather than arriving in it. */
    static boolean dry(PlanetModel.Sample s,int sea) {
        return Fumaroles.dryGround(sea,s.height(),s.water())&&s.channelDistance()>1.6&&s.wetland()<Wetlands.BIOME_BAR
                &&!SubBiomes.saltFlat(s,sea);
    }
    /** The top solid block of a column, as the density function leaves it: floor(height + .5), which is where the
     *  generator's own surface lands. It was
     *  floor(height), a block under the real ground wherever the height's fraction is a half or more: measured on SMALL at
     *  seed 847 over the cluster at [580, 170], the real top was floor(height) on 2184 columns and a block above it on
     *  2043, splitting at a fraction of .5 -- so half of every pool was flooded a block down and roofed with the turf the
     *  pass never cleared (50 of 161 pool columns there were water under a grass block). */
    private int ground(int x,int z) {return (int)Math.floor(model.column(x,z).height()+.5);}
    /** The ground's downhill gradient over six blocks, as {@link TravertineTerraces} reads it. */
    private double[] gradient(double x,double z) {
        return new double[]{(height(x+3,z)-height(x-3,z))/6,(height(x,z+3)-height(x,z-3))/6};
    }
    private double height(double x,double z) {return model.column((int)Math.floor(x),(int)Math.floor(z)).height();}
    private double slope(double x,double z) {double[] g=gradient(x,z);return Math.hypot(g[0],g[1]);}

    // ---- Siting: one cluster round one spring column. ----

    private Group build(int id,int face,int sx,int sz,double[] cand,long seed,int sea) {
        // The water shows where the ground already gathers it, so the spring stands in the hollow the candidate drains to.
        int[] low=downhill(sx,sz,12,sea);
        if(low==null) return null;
        var spring=basin(0,low[0],low[1],MAIN_REACH,3.6+3.1*Noise.unit(seed^0xB0L),MIN_AREA,List.of(),sea,seed^0xB0L);
        if(spring==null) return null;
        sx=low[0];sz=low[1];
        var pools=new ArrayList<Pool>();pools.add(spring);
        // Siblings: bearings round the spring, each looking for its own hollow in the warm ground out there. Their reaches
        // are drawn apart, so a cluster holds pools of different sizes, and no two waters ever come within two blocks.
        for(int b=0;b<SIBLINGS_TRIED&&pools.size()<POOLS_MAX;b++) {
            double angle=(b+Noise.unit(seed^0xB1L^b))*2*Math.PI/SIBLINGS_TRIED;
            double out=SIBLING_NEAR+(SIBLING_FAR-SIBLING_NEAR)*Noise.unit(seed^0xB2L^b);
            int ox=sx+(int)Math.round(Math.cos(angle)*(spring.radius()+out)),oz=sz+(int)Math.round(Math.sin(angle)*(spring.radius()+out));
            int[] hollow=lowest(ox,oz,LOW_SEARCH,pools,sea);
            if(hollow==null) continue;
            int reach=2+(int)Math.round((SIBLING_REACH-2)*Noise.unit(seed^0xB3L^b));
            var sibling=basin(pools.size(),hollow[0],hollow[1],reach,1.7+3.0*Noise.unit(seed^0xB4L^b),SIBLING_MIN_AREA,pools,sea,seed^0xB4L^b);
            if(sibling!=null) pools.add(sibling);
        }
        // The runoff leaves the lowest pool down the fall line, with step pools dammed along it.
        Pool lowest=pools.getFirst();
        for(var pool:pools) if(pool.level()<lowest.level()) lowest=pool;
        double[] path=runoff(lowest,sea);
        double lastBead=-BEAD_SPACING;
        for(int k=1;k*2+1<path.length;k++) {
            double at=k*RUNOFF_STEP;
            // The step pools are not spaced on a ruler: the gap is drawn afresh each time, from two thirds of the spacing
            // to twice it, so the rill is a broken chain and never a row of identical beads (R168).
            if(at-lastBead<BEAD_SPACING*(.66+1.34*Noise.unit(seed^0xB5L^k))) continue;
            var bead=cut(pools.size(),(int)Math.floor(path[2*k]),(int)Math.floor(path[2*k+1]),
                    .9+1.5*Noise.unit(seed^0xB6L^k),BEAD_MIN_AREA,pools,sea,true,seed^0xB6L^k);
            if(bead==null) continue;
            pools.add(bead);lastBead=at;
        }
        double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=Double.POSITIVE_INFINITY,maxZ=Double.NEGATIVE_INFINITY;
        for(var pool:pools) {
            minX=Math.min(minX,pool.minX());maxX=Math.max(maxX,pool.maxX());
            minZ=Math.min(minZ,pool.minZ());maxZ=Math.max(maxZ,pool.maxZ());
        }
        for(int k=0;k*2+1<path.length;k++) {
            minX=Math.min(minX,path[2*k]);maxX=Math.max(maxX,path[2*k]);
            minZ=Math.min(minZ,path[2*k+1]);maxZ=Math.max(maxZ,path[2*k+1]);
        }
        double reach=APRON*1.8+4;
        var s=model.column(sx,sz);
        return new Group(id,face,sx,sz,cand[4],cand[5],SulfurFlats.Source.values()[(int)cand[6]],s.temperature(),
                (int)Math.round(s.height())-sea,List.copyOf(pools),path,minX-reach,maxX+reach,minZ-reach,maxZ+reach,seed);
    }

    /** The lowest column of a box round a point that a spring could rise through and that stands clear of the pools already
     *  placed: where a sibling's own hollow is. Null where the box holds none. */
    private int[] lowest(int cx,int cz,int half,List<Pool> placed,int sea) {
        int[] best=null;int least=Integer.MAX_VALUE;
        for(int dz=-half;dz<=half;dz++) for(int dx=-half;dx<=half;dx++) {
            int x=cx+dx,z=cz+dz;
            if(!dry(model.column(x,z),sea)) continue;
            boolean clash=false;
            for(var pool:placed) if(near(pool,x,z)) clash=true;
            if(clash) continue;
            int g=ground(x,z);
            if(g<least) {least=g;best=new int[]{x,z};}
        }
        return best;
    }

    /** Down the fall line from a column, a block at a time, to a local low: a spring's water shows where the ground already
     *  gathers it. Null where the walk leaves ground a spring can rise through. */
    private int[] downhill(int x,int z,int steps,int sea) {
        for(int k=0;k<steps;k++) {
            if(!dry(model.column(x,z),sea)) return null;
            int bx=x,bz=z,best=ground(x,z);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if((dx|dz)==0) continue;
                int h=ground(x+dx,z+dz);
                if(h<best) {best=h;bx=x+dx;bz=z+dz;}
            }
            if(bx==x&&bz==z) break;
            x=bx;z=bz;
        }
        return dry(model.column(x,z),sea)?new int[]{x,z}:null;
    }

    /** Flood a hollow from a column and take the last level that stays in it.
     *
     *  The water is raised a block at a time from the ground at the spring. At each level the ground under that level is
     *  filled four ways from the spring; the level is KEPT when the fill stays within {@code reach} blocks of the spring and
     *  under {@link #CAP} columns (an open hollow lets it run away), every column of it stands no more than {@code depth}
     *  under the water (deeper is a pot, not a pool), every column outside the fill that touches it stands no more than
     *  {@link #COLLAR} under the water (a lower lip would need a wall built round the pool), every column is ground a spring
     *  can rise through, and no column comes within two blocks of a pool already placed. The last kept level is the pool, so
     *  the outline is the ground's own contour at its spill point. */
    private Pool flood(int id,int sx,int sz,int reach,int depth,int minArea,List<Pool> placed,int sea,boolean bead) {
        int floor=ground(sx,sz);
        if(!dry(model.column(sx,sz),sea)) return null;
        long[] best=null;int bestLevel=0;
        for(int level=floor+1;level<=floor+depth;level++) {
            long[] fill=fill(sx,sz,level,reach,depth,placed,sea);
            if(fill==null) break;
            best=fill;bestLevel=level;
        }
        if(best==null||best.length<minArea) return null;
        // The rim: every column touching the water that is not water itself. Eight ways, so the mineral lip closes the
        // diagonals too and the pool is never seen through a corner.
        var rim=new java.util.LinkedHashSet<Long>();
        for(long k:best) {
            int x=(int)(k>>32),z=(int)k;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if((dx|dz)==0) continue;
                long n=key(x+dx,z+dz);
                if(Arrays.binarySearch(best,n)<0) rim.add(n);
            }
        }
        long[] rims=rim.stream().mapToLong(Long::longValue).toArray();Arrays.sort(rims);
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        for(long k:best) {
            int x=(int)(k>>32),z=(int)k;
            minX=Math.min(minX,x);maxX=Math.max(maxX,x);minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
        }
        return new Pool(id,sx,sz,bestLevel,Math.sqrt(best.length/Math.PI),best,rims,minX-1,maxX+1,minZ-1,maxZ+1,bead);
    }

    /** One level's fill, sorted, or null where the water escapes the hollow or the hollow will not hold it. */
    private long[] fill(int sx,int sz,int level,int reach,int depth,List<Pool> placed,int sea) {
        var found=new ArrayList<Long>();
        var queue=new ArrayDeque<int[]>();
        var seen=new java.util.HashSet<Long>();
        queue.add(new int[]{sx,sz});seen.add(key(sx,sz));
        while(!queue.isEmpty()) {
            int[] at=queue.poll();int x=at[0],z=at[1];
            if(Math.abs(x-sx)>reach||Math.abs(z-sz)>reach) return null;// escaped the hollow
            if(found.size()>=CAP) return null;
            int g=ground(x,z);
            if(g<level-depth) return null;// a pot, not a pool
            if(!dry(model.column(x,z),sea)) return null;
            for(var pool:placed) if(near(pool,x,z)) return null;
            found.add(key(x,z));
            for(int[] step:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int nx=x+step[0],nz=z+step[1];
                if(!seen.add(key(nx,nz))) continue;
                int ng=ground(nx,nz);
                if(ng<=level-1) {queue.add(new int[]{nx,nz});continue;}
                // Not water: it is the lip, and it must be able to hold what stands beside it.
                if(ng<level-COLLAR||!dry(model.column(nx,nz),sea)) return null;
                for(var pool:placed) if(near(pool,nx,nz)) return null;
            }
        }
        long[] out=found.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(out);
        return out;
    }
    /** Within two blocks of a pool's water: no two pools of a cluster ever touch, so one water can never leak into
     *  another standing lower. */
    private static boolean near(Pool pool,int x,int z) {
        if(x<pool.minX()-2||x>pool.maxX()+2||z<pool.minZ()-2||z>pool.maxZ()+2) return false;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) if(pool.water(x+dx,z+dz)) return true;
        return false;
    }

    /** A pool the spring has DISSOLVED for itself where the ground holds no hollow deep enough: the water stands at the
     *  height of the ground round it, in a basin cut a block into that ground, and its own mineral rim — at most
     *  {@link #COLLAR} blocks of deposit, and only where the ground beside it is lower — holds it in. That is what an
     *  Icelandic hot pot and an onsen basin really are: a vent that has eaten its own bowl and lined it, lying flush in the
     *  warm ground rather than standing in a wall. A first draft stood the water a block OVER the ground and raised every
     *  column round it to hold it, and the eye-height render showed the result for what it was — a row of white bathtubs.
     *
     *  The outline is the ground's and a warp's, never a disc or a box: only columns lying within three blocks of the
     *  middle's height hold water, they must be one connected piece, and {@link #inRim} decides how far the basin reaches on
     *  each bearing. Nothing flows: a chain of these stepping down the fall line IS the warm stream. Null where the ground
     *  will not take one.
     *
     *  {@code radius} is how far the basin reaches before the warp, so the spring's own is up to seven blocks across and a
     *  runoff bead two. */
    private Pool cut(int id,int cx,int cz,double radius,int minArea,List<Pool> placed,int sea,boolean bead,long seed) {
        int level=ground(cx,cz);
        if(!dry(model.column(cx,cz),sea)) return null;
        int bound=(int)Math.ceil(radius*1.7)+2;
        var water=new ArrayList<Long>();
        var queue=new ArrayDeque<int[]>();
        var seen=new java.util.HashSet<Long>();
        queue.add(new int[]{cx,cz});seen.add(key(cx,cz));
        while(!queue.isEmpty()) {
            int[] at=queue.poll();int x=at[0],z=at[1];
            int h=ground(x,z);
            if(h>level||h<level-3||!dry(model.column(x,z),sea)||!inRim(seed,cx,cz,x,z,radius)) continue;
            for(var pool:placed) if(near(pool,x,z)) return null;
            water.add(key(x,z));
            for(int[] step:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int nx=x+step[0],nz=z+step[1];
                if(Math.abs(nx-cx)>bound||Math.abs(nz-cz)>bound||!seen.add(key(nx,nz))) continue;
                queue.add(new int[]{nx,nz});
            }
        }
        if(water.size()<minArea) return null;
        long[] set=water.stream().mapToLong(Long::longValue).toArray();Arrays.sort(set);
        var rim=new java.util.LinkedHashSet<Long>();
        for(long k:set) {
            int x=(int)(k>>32),z=(int)k;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if((dx|dz)==0) continue;
                int nx=x+dx,nz=z+dz;
                if(Arrays.binarySearch(set,key(nx,nz))>=0) continue;
                // A side the water touches squarely has to hold it; a corner only has to look right.
                if(dx==0||dz==0) {
                    if(ground(nx,nz)<level-COLLAR||!dry(model.column(nx,nz),sea)) return null;
                    for(var pool:placed) if(near(pool,nx,nz)) return null;
                }
                rim.add(key(nx,nz));
            }
        }
        long[] rims=rim.stream().mapToLong(Long::longValue).toArray();Arrays.sort(rims);
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        for(long k:set) {
            int x=(int)(k>>32),z=(int)k;
            minX=Math.min(minX,x);maxX=Math.max(maxX,x);minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
        }
        return new Pool(id,cx,cz,level,Math.sqrt(set.length/Math.PI),set,rims,minX-1,maxX+1,minZ-1,maxZ+1,bead);
    }
    /** How far the rim a spring has built round its vent reaches on this bearing: a distance measured through a warp, so the
     *  basin's outline wanders in lobes and cusps and is never a disc, a box or an ellipse (R168). The warp is two blocks and a
     *  half over six, which is enough to turn a circle of radius three into a shape with no axis to it. */
    private static boolean inRim(long seed,int cx,int cz,int x,int z,double radius) {
        double wx=x+2.5*Noise.value(seed^0xD1L,x/6.0,0,z/6.0),wz=z+2.5*Noise.value(seed^0xD2L,x/6.0,0,z/6.0);
        double dx=wx-cx,dz=wz-cz,d=Math.hypot(dx,dz);
        double lobes=1+.3*Noise.value(seed^0xD3L,dx/4.0,0,dz/4.0);
        return d<=radius*lobes;
    }

    /** A pool where the spring stands: the ground's own hollow flooded to its spill point where there is one, and a dammed
     *  basin where there is not. The hollow is tried first and is always the better picture — deeper, and shaped by the
     *  ground over a wider reach. */
    private Pool basin(int id,int cx,int cz,int reach,double radius,int minArea,List<Pool> placed,int sea,long seed) {
        var flooded=flood(id,cx,cz,reach,MAX_DEPTH,minArea,placed,sea,false);
        return flooded!=null?flooded:cut(id,cx,cz,radius,minArea,placed,sea,false,seed);
    }

    /** The fall line the runoff takes from the lowest pool: from its lowest rim column, turning smoothly, until the ground
     *  levels out, rises, meets water or a channel, or the trail has run its length. */
    private double[] runoff(Pool lowest,int sea) {
        int bx=lowest.x(),bz=lowest.z();int best=Integer.MAX_VALUE;
        for(long k:lowest.rim()) {
            int x=(int)(k>>32),z=(int)k;int g=ground(x,z);
            if(g<best) {best=g;bx=x;bz=z;}
        }
        var points=new ArrayList<Double>();
        double x=bx+.5,z=bz+.5,px=0,pz=0,h=height(x,z);
        points.add(x);points.add(z);
        for(int k=0;k<RUNOFF_MAX/RUNOFF_STEP;k++) {
            double[] g=gradient(x,z);double s=Math.hypot(g[0],g[1]);
            if(s<RUNOFF_SLOPE) break;
            double dx=-g[0]/s,dz=-g[1]/s;
            if(k>0) {dx=.55*px+.45*dx;dz=.55*pz+.45*dz;double l=Math.hypot(dx,dz);dx/=l;dz/=l;}
            double nx=x+RUNOFF_STEP*dx,nz=z+RUNOFF_STEP*dz;
            var column=model.column((int)Math.floor(nx),(int)Math.floor(nz));
            if(!dry(column,sea)||column.height()>h+.5) break;
            x=nx;z=nz;h=column.height();px=dx;pz=dz;
            points.add(x);points.add(z);
        }
        return points.stream().mapToDouble(Double::doubleValue).toArray();
    }

    // ---- The rule, read by the biome source, the decoration and the reports. ----

    /** The cluster whose ground this column stands on, or null. */
    public Group nearest(double blockX,double blockZ) {
        int at=model.grid.cellAt(blockX,blockZ);
        Layout ready=layout;
        if(ready==null) {
            Sources pending=sources;
            if(pending!=null&&pending.possible!=null&&!pending.possible.get(at)) return null;
            ready=model.hotSprings().layout;
        }
        var groups=ready.groups;
        if(groups.isEmpty()||!ready.groupCells.get(at)) return null;
        int x=(int)Math.floor(blockX),z=(int)Math.floor(blockZ);
        Group best=null;double least=Double.POSITIVE_INFINITY;
        for(var g:groups) {
            if(x<g.minX()||x>g.maxX()||z<g.minZ()||z>g.maxZ()) continue;
            double d=reach(g,x,z);
            if(d<least) {least=d;best=g;}
        }
        return best;
    }
    /** How far a column stands from the cluster's water, in blocks: the least distance to a pool's middle less that pool's
     *  own radius, or to the runoff's trail. Negative inside the water. */
    static double reach(Group g,int x,int z) {
        double least=Double.POSITIVE_INFINITY;
        for(var pool:g.pools()) least=Math.min(least,Math.hypot(x+.5-(pool.x()+.5),z+.5-(pool.z()+.5))-pool.radius());
        double[] p=g.path();
        for(int k=0;k*2+1<p.length;k++) least=Math.min(least,Math.hypot(x+.5-p[2*k],z+.5-p[2*k+1])-.8);
        return least;
    }
    /** How far the scalded apron reaches here: {@link #APRON} blocks, wandering by half as much again over a score of
     *  blocks, so the ground a spring keeps bare ends in tongues rather than at a circle (R168). */
    static double apron(Group g,int x,int z) {
        return APRON*(.55+.9*(.5+.5*Noise.value(g.seed()^0xA1L,x/17.0,0,z/17.0)))
                +2*SulfurDressing.blob(g.seed()^0xA2L,x,z,9);
    }

    /** Cells remembered, direct-mapped and racy as the biome source's zone cache and the terraces' are: a reader either
     *  finds the column it asked for or computes it. The decoration asks every column of a chunk once for its kind and
     *  again for its floor, and the biome source asks each quart's corner for every vertical quart of the band. */
    private record Cell(int x,int z,long group,Kind kind,int top,int bed,int pool,double edge) {}
    private final Cell[] cells=new Cell[1<<14];
    private Cell cell(Group g,int x,int z) {
        int slot=(int)(Noise.mix(((long)x*0x9E3779B97F4A7C15L)^((long)z*0x632BE59BD9B4E019L)^g.seed())&(cells.length-1));
        Cell held=cells[slot];
        if(held!=null&&held.x()==x&&held.z()==z&&held.group()==g.seed()) return held;
        var built=compute(g,x,z);
        cells[slot]=built;
        return built;
    }
    private Cell compute(Group g,int x,int z) {
        int ground=ground(x,z);
        // The water and its rim first: they are the flooded sets, so they never depend on a noise field or a radius.
        Pool inside=null,beside=null;int level=Integer.MIN_VALUE;
        for(var pool:g.pools()) {
            if(x<pool.minX()||x>pool.maxX()||z<pool.minZ()||z>pool.maxZ()) continue;
            if(pool.water(x,z)) {inside=pool;break;}
            if(pool.rim(x,z)&&pool.level()>level) {beside=pool;level=pool.level();}
        }
        if(inside!=null) {
            boolean vent=!inside.bead()&&x==inside.x()&&z==inside.z();
            // The bed: the ground the flood ran over, or, in a basin the spring dissolved, a block into it — and one more
            // under the spring's own mouth, for a throat.
            int bed=Math.min(ground,inside.level()-1);
            return new Cell(x,z,g.seed(),vent?Kind.VENT:Kind.WATER,inside.level(),vent?bed-1:bed,inside.id(),0);
        }
        double d=reach(g,x,z);
        if(beside!=null) {
            // The lip a spring builds: deposit thrown down where the water laps over the edge, so a pool stands a little
            // proud of the ground it sits in. Raised to the water's surface where the ground is under it (a corner the
            // flood never tested, and most of a dammed basin's ring), and a block over it where the deposit has built up —
            // a quarter of the lip in short broken runs and never all of it, because an unbroken wall round a pool is what R168 forbids
            // and the gaps are where the water leaves. NEVER MORE THAN COLLAR blocks of build, all told: at three the lips
            // of a pool on a bench ran together into a low white wall along its near edge in the eye-height render, so the
            // deposit is added only where the ground already stands within a block of the water, and past COLLAR the ground
            // itself is the lip and only its crust is laid.
            boolean built=SulfurDressing.blob(g.seed()^0xA3L,x,z,4)>.34&&level-ground<=1;
            int lip=Math.max(ground,built?level+1:level);
            if(lip>ground&&lip-ground<=COLLAR) return new Cell(x,z,g.seed(),Kind.RIM,lip,ground,beside.id(),d);
        }
        if(!dry(model.column(x,z),model.config.seaLevel())) return new Cell(x,z,g.seed(),Kind.NONE,ground,ground,-1,d);
        // Then the ground round them. The sinter apron is the crust the water lays where it still washes the ground, and
        // its edge wanders from a block to four over half a dozen; the scald beyond it is the warm ground, ending where
        // {@link #apron} says. Neither is a ring drawn round anything.
        double sinter=1.1+2.9*(.5+.5*Noise.value(g.seed()^0xA4L,x/6.5,0,z/6.5));
        if(beside!=null||d<=sinter) return new Cell(x,z,g.seed(),Kind.SINTER,ground,ground,beside==null?-1:beside.id(),d);
        if(d<=apron(g,x,z)) return new Cell(x,z,g.seed(),Kind.SCALD,ground,ground,-1,d);
        return new Cell(x,z,g.seed(),Kind.NONE,ground,ground,-1,d);
    }

    /** R231, R222. THE RARE GEYSER. Most clusters are quiet pools; about one in {@link #GEYSER_SHARE}'s reciprocal holds a
     *  single true spouter among them, so finding one is an event rather than a feature of the biome. It is the SAME
     *  geyser R222's basins have -- the same block, the same clock, the same water column -- at the scale a single
     *  spring gives it, and it does not turn the cluster into a geyser basin: one vent, and every other pool, rim and
     *  scald exactly as it was.
     *
     *  Sited on DRY ground of the cluster's own (its sinter apron or the scald round it), never on a rim, and at least
     *  {@link #GEYSER_CLEAR} blocks from the water of any pool a player could bathe in, so the jet and the scalding
     *  water it throws come down on deposit and not into the bath. Found by walking rings outward from the spring and
     *  taking the first column that will have it, which is deterministic and costs a few hundred cell reads once per
     *  cluster. */
    public record Spout(int x,int z,int cone) {}
    /** The share of clusters that hold a geyser, and how far its vent must stand from any bathing water. */
    public static final double GEYSER_SHARE=.07;
    public static final int GEYSER_CLEAR=4;
    private final java.util.Map<Integer,java.util.Optional<Spout>> spouts=new java.util.concurrent.ConcurrentHashMap<>();
    public java.util.Optional<Spout> spout(Group g) {
        return spouts.computeIfAbsent(g.id(),k->{
            long seed=Noise.mix(g.seed()^0x6E75E12L);
            if(Noise.unit(seed)>=GEYSER_SHARE) return java.util.Optional.empty();
            var spring=g.spring();
            for(int ring=4;ring<=15;ring++) {
                int turns=6*ring;
                for(int a=0;a<turns;a++) {
                    double angle=2*Math.PI*(a+Noise.unit(seed^ring)*turns)/turns;
                    int x=spring.x()+(int)Math.round(ring*Math.cos(angle)),z=spring.z()+(int)Math.round(ring*Math.sin(angle));
                    var kind=kind(g,x,z);
                    if(kind!=Kind.SINTER&&kind!=Kind.SCALD) continue;
                    if(!clearOfBathing(g,x,z)) continue;
                    return java.util.Optional.of(new Spout(x,z,1+(int)(Noise.unit(seed^0x5AL)*3)));
                }
            }
            return java.util.Optional.empty();
        });
    }
    /** Whether every column within {@link #GEYSER_CLEAR} of this one is free of water a player would bathe in. */
    private boolean clearOfBathing(Group g,int x,int z) {
        for(int dz=-GEYSER_CLEAR;dz<=GEYSER_CLEAR;dz++) for(int dx=-GEYSER_CLEAR;dx<=GEYSER_CLEAR;dx++) {
            if(dx*dx+dz*dz>GEYSER_CLEAR*GEYSER_CLEAR) continue;
            var kind=kind(g,x+dx,z+dz);
            if(kind==Kind.WATER||kind==Kind.VENT) return false;
        }
        return true;
    }
    /** What a column is. */
    public Kind kind(Group g,int x,int z) {return cell(g,x,z).kind();}
    /** The pool a column belongs to, or -1: its water's, or the one whose lip it is. */
    public int pool(Group g,int x,int z) {return cell(g,x,z).pool();}
    /** The y of a column's top block: the water's surface block in a pool, the lip a rim is raised to, the ground
     *  elsewhere. Never below the ground: a hot spring lays deposit and never cuts, the vent's own throat excepted. */
    public int top(Group g,int x,int z) {return cell(g,x,z).top();}
    /** The y of the block under a pool's water, which is the ground the flood ran over (a block lower at the spring's own
     *  mouth), or the ground where there is none. */
    public int bed(Group g,int x,int z) {return cell(g,x,z).bed();}
    /** The model's ground at a column, rounded down: the height every chunk agrees on. */
    public int ground(Group g,int x,int z) {return ground(x,z);}
    /** Whether the biome and the decoration claim this column at all. */
    public boolean claims(Group g,int x,int z) {return cell(g,x,z).kind()!=Kind.NONE;}
    public boolean claims(double blockX,double blockZ) {
        var g=nearest(blockX,blockZ);
        return g!=null&&claims(g,(int)Math.floor(blockX),(int)Math.floor(blockZ));
    }
    /** R231. Whether a body standing at this column, at height {@code y}, is in a hot spring's water: the column is a pool's,
     *  and the body is below the top of its surface block and no further under the bed than {@link #BED_SLACK}. The one
     *  question the regeneration asks of the model. Beads count: the runoff is the same water, a hand's depth of it. */
    public boolean bathing(double blockX,double blockZ,double y) {
        var g=nearest(blockX,blockZ);
        if(g==null) return false;
        int x=(int)Math.floor(blockX),z=(int)Math.floor(blockZ);
        var c=cell(g,x,z);
        if(c.kind()!=Kind.WATER&&c.kind()!=Kind.VENT) return false;
        return y<c.top()+1&&y>=c.bed()-BED_SLACK;
    }
    /** Blocks under the bed a body may be and still be in the pool: the soda lakes' own slack, for its reason — a hole dug
     *  into a bed fills from the water over it. */
    public static final double BED_SLACK=2;

    /** The block a column's top, or a pool's bed, is made of.
     *
     *  In the water: the mat of heat-loving microbes over the shallow bed at a pool's edge, orange where the water has cooled
     *  a little against the rim, and fresh white deposit at the spring's own mouth and out over the deep middle. Round it:
     *  the mineral lip, old cream deposit with fresh white patches where the water still washes it, and outside that the
     *  darker cyanobacterial sheet on wet ground and bare warm earth beyond. */
    public Floor floor(Group g,int x,int z) {
        var c=cell(g,x,z);
        double d=c.edge();
        return switch(c.kind()) {
            case VENT->Floor.CALCITE;
            case WATER->{
                // A block of water at the edge is where the mat grows; the hotter water further in kills it, which is why a
                // hot spring's colour is a RING seen through clear water and never a wash over the whole pool.
                int deep=c.top()-c.bed();
                if(deep<=1&&SulfurDressing.blob(g.seed()^0xC1L,x,z,4)>-.4) yield Floor.CINNABAR;
                yield deep<=2&&SulfurDressing.blob(g.seed()^0xC2L,x,z,6)>.35?Floor.CINNABAR:Floor.CALCITE;
            }
            case RIM->SulfurDressing.blob(g.seed()^0xC3L,x,z,6)>-.05?Floor.CALCITE:Floor.TRAVERTINE;
            case SINTER->{
                // Outward from the lip: the rust-orange crust of heat-loving microbes in the water still running off it,
                // fresh white deposit in patches, old cream deposit, and the darker cyanobacterial sheet where the film has
                // cooled. The bands are the temperature falling away from the vent, broken by the blobs so no two are a ring.
                if(d<=1.1&&SulfurDressing.blob(g.seed()^0xC4L,x,z,4)>.12) yield Floor.CINNABAR;
                if(SulfurDressing.blob(g.seed()^0xC5L,x,z,7)>.25) yield Floor.CALCITE;
                if(d>2.2&&SulfurDressing.blob(g.seed()^0xC6L,x,z,6)>.18) yield Floor.SULFUR;
                yield Floor.TRAVERTINE;
            }
            case SCALD->{
                // The warm ground: bare in patches and never a painted disc, so the grass of the country round it comes and
                // goes across it and the apron has no edge of its own.
                if(d<=3.0&&SulfurDressing.blob(g.seed()^0xC7L,x,z,6)>.34) yield Floor.SULFUR;
                if(SulfurDressing.blob(g.seed()^0xC8L,x,z,11)>.44) yield Floor.GRAVEL;
                if(SulfurDressing.blob(g.seed()^0xC9L,x,z,8)>-.18) yield Floor.DIRT;
                yield Floor.NATIVE;
            }
            case NONE->Floor.NATIVE;
        };
    }
}
