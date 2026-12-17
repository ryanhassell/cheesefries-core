package org.realisticworldgen.planet;

import java.util.*;

/** SURFACE-1, wave 1, no. 1. Glacial-flour lakes: Moraine Lake, Lake Louise, Pukaki -- lakes whose water is opaque, milky
 *  turquoise because a glacier is grinding the mountain to powder upstream and the meltwater carries the powder in.
 *
 *  THE CAUSE. The colour is rock flour: silt-sized rock a glacier has milled from its bed, held in suspension in the
 *  meltwater, which scatters green and blue light and makes the lake look lit from below. It exists in a lake exactly
 *  when that lake is the FIRST still water the meltwater reaches, and only while the glacier's water is a large enough
 *  share of everything the lake receives to keep the silt in suspension against the clear water that dilutes it. Both
 *  halves are fields the model already holds, and they are MULTIPLIED, so no clause can carry a lake alone:
 *  <ul>
 *  <li>ICE THAT IS MELTING UPSTREAM: a traced glacier tongue ({@link Glaciers#tongues}) whose ablation zone -- the part of its
 *      corridor warmer than the equilibrium line {@link Glaciers#ELA} -- drains toward the lake. How much water that is comes
 *      from the tongue's own supply ({@link Glaciers.Tongue#feed}) and from how warm its snout is, because a snout at the
 *      cold end of the ablation zone melts little.</li>
 *  <li>FIRST STILL WATER DOWNSTREAM: the meltwater is followed down the model's own drainage graph
 *      ({@link Drainage#downstream}) to the first cell of a lake ({@link LakeGraph}). A proglacial lake traps the flour it
 *      receives, which is why the river out of a flour lake runs clear, so a lake below another flour lake gets none of
 *      it, and a lake further than {@link #REACH_METRES} of valley from the snout got only what settled out on the way.</li>
 *  <li>NOT DILUTED AWAY: the glacier's water, in the model's discharge units (a cell's {@link Drainage#accumulation} is the
 *      rain its catchment sheds), against all the water the lake passes. A huge lake fed by a trickle of ice is the
 *      ordinary blue-green lake it was; a small one at a snout is the colour of the postcard.</li>
 *  <li>FRESH AND OPEN: not a soda lake ({@link SodaLakes}), whose closed basin and aridity decide its chemistry first.</li>
 *  </ul>
 *  The lake is decided WHOLE, as the soda lakes are and for the same reason: a line of colour across one body of water would
 *  print a cell edge into it. The biome claim names the lake's water and a band of its bank, so the pale silt shore the
 *  flour settles out along reads as part of it and the lake has a coast in its own biome.
 *
 *  Not terrain in the sampler's sense: the sampler never reads it. The biome source names the water ({@link #claimant}),
 *  the generator lays the flour bed and the silt shore after the surface pass ({@code GlacialLakeBlocks}), and the report
 *  reads the same answers. Built once per planet from the coarse glaciers and lakes, nothing saved. */
public final class GlacialLakes {
    /** How far down the valley the flour stays in suspension to reach a lake, in blocks: a lake this far below the snout
     *  holds a fade of it, and past it none. A glacial stream carries its load for tens of kilometres on Earth; a planet is
     *  a few kilometres across a tongue, and the reach is the same fraction of a tongue's own greatest length. */
    public static final double REACH_METRES=Glaciers.MAX_LENGTH*1.4;
    /** The glacier's share of the water a lake passes at which it begins to colour it, and at which the colour is whole. */
    public static final double SHARE_LOW=.06,SHARE_FULL=.25;
    /** The intensity at which a lake counts as a flour lake. A lake at the margin of the colour is decided one way or the
     *  other for all of its water, not shaded: biomes cannot be half a lake. */
    public static final double BAR=.50;
    /** How far above the waterline the bank is silt, in blocks, at its lowest and highest: ragged, so the band is no contour. */
    public static final double BANK_LOW=1.4,BANK_HIGH=3.4;
    /** Blocks of flour laid under the lake's water on its bed. */
    public static final int BED_DEPTH=2;
    /** Blocks the water of a column may stand from its lake's level and still be the lake's. */
    public static final double LEVEL_SLACK=2;
    /** The least water a flour lake covers, in square blocks: a puddle of silt-coloured water at a snout is a stream's pool, not a lake. */
    public static final double MIN_AREA=16000;
    private static final long SALT=0x61FA_C1A1L;

    /** One flour lake: its id in the planet's lake graph, a point inside it, its water level and cell count, how strongly it
     *  is coloured, the glacier's share of its water, and the nearest tongue's id and the blocks of valley between. */
    public record Lake(int id,double x,double z,int level,int cells,double flour,double share,int tongue,double distance) {}

    private final PlanetModel model;
    private final List<Lake> lakes;
    private final double[] flour;
    private final BitSet near;
    private final String census;

    public static GlacialLakes of(PlanetModel model) {
        var built=model.derived(GlacialLakes.class);
        if(built!=null) return built;
        return model.derive(GlacialLakes.class,new GlacialLakes(model));
    }

    GlacialLakes(PlanetModel model) {
        this.model=model;var grid=model.grid;var graph=model.lakes;var drainage=model.drainage;var config=model.config;
        int n=graph.lakes().size(),count=grid.count;
        double cw=config.cellWidth();
        int reachCells=(int)Math.max(2,Math.ceil(REACH_METRES/cw));
        // Per lake: what its cells pass (the largest discharge any of them holds) and the cells themselves.
        double[] through=new double[n];int[] cells=new int[n];double[] cx=new double[n],cz=new double[n];int[] face=new int[n];
        for(int i=0;i<count;i++) {
            int id=graph.lake(i);
            if(id<0) continue;
            through[id]=Math.max(through[id],drainage.accumulation(i));
            var at=grid.block(grid.face(i),grid.x(i),grid.z(i));
            if(cells[id]==0) face[id]=grid.face(i);
            if(grid.face(i)==face[id]) {cx[id]+=at[0];cz[id]+=at[1];cells[id]++;}
        }
        var glaciers=Glaciers.of(model);
        double[] delivered=new double[n],nearest=new double[n];int[] tongue=new int[n];
        Arrays.fill(nearest,Double.POSITIVE_INFINITY);Arrays.fill(tongue,-1);
        int sources=0,reaching=0;
        for(var t:glaciers.tongues()) {
            if(t.tidewater()) continue;
            int[] chain=t.chain();
            // The ablation zone: from the first cell of the corridor warmer than the equilibrium line to its end. A tongue
            // that never reaches it melts nothing a lake can see.
            int from=-1;
            for(int k=0;k<chain.length;k++) if(Glaciers.temperature(model,chain[k])>Glaciers.ELA) {from=k;break;}
            if(from<0) from=chain.length-1;
            int snout=chain[chain.length-1];
            double warm=Noise.clamp((Glaciers.temperature(model,snout)-(Glaciers.ELA-.06))/.24,.30,1);
            double water=drainage.accumulation(snout)*warm;
            if(water<=0) continue;
            sources++;
            // Down the valley from the ablation zone to the first still water: through the corridor's own cells first (a
            // proglacial lake can lie inside it), then down the drainage graph.
            int hit=-1;double walked=0;
            for(int k=from;k<chain.length&&hit<0;k++) if(graph.lake(chain[k])>=0) hit=graph.lake(chain[k]);
            int at=snout;
            for(int step=0;step<reachCells&&hit<0;step++) {
                int to=drainage.downstream(at);
                if(to<0||to==at) break;
                at=to;walked+=cw;
                if(graph.lake(at)>=0) hit=graph.lake(at);
            }
            if(hit<0) continue;
            reaching++;
            double fade=1-Noise.smooth(Noise.clamp(walked/REACH_METRES,0,1));
            delivered[hit]+=water*fade;
            if(walked<nearest[hit]) {nearest[hit]=walked;tongue[hit]=t.id();}
        }
        flour=new double[n];
        var found=new ArrayList<Lake>();
        near=new BitSet(count);
        for(int id=0;id<n;id++) {
            if(delivered[id]<=0||cells[id]==0||through[id]<=0) continue;
            if(cells[id]*cw*cw<MIN_AREA) continue;
            var lake=graph.lakes().get(id);
            // A soda lake's chemistry is its closed arid basin's, and decides first.
            if(model.sodaLakes().soda(id)) continue;
            double share=Math.min(1,delivered[id]/through[id]);
            double index=Noise.smooth(Noise.clamp((share-SHARE_LOW)/(SHARE_FULL-SHARE_LOW),0,1));
            flour[id]=index;
            if(index<BAR) continue;
            found.add(new Lake(id,cx[id]/cells[id],cz[id]/cells[id],(int)Math.floor(lake.level()),cells[id],index,share,tongue[id],nearest[id]));
        }
        lakes=List.copyOf(found);
        var flat=new boolean[n];for(var l:lakes) flat[l.id()]=true;
        if(!lakes.isEmpty()) for(int i=0;i<count;i++) {
            int id=graph.lake(i);
            if(id<0||!flat[id]) continue;
            for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) near.set(grid.neighbor(i,dx,dz));
        }
        census=String.format(Locale.ROOT,"%d flour lakes of %d lakes; %d tongues melt (%d reach a lake)",lakes.size(),n,sources,reaching);
    }

    public List<Lake> lakes() {return lakes;}
    public int count() {return lakes.size();}
    public String census() {return census;}
    /** How strongly a lake is coloured, 0 to 1 (0 for a lake no glacier water reaches). */
    public double flour(int lake) {return lake<0||lake>=flour.length?0:flour[lake];}
    public boolean flourLake(int lake) {return flour(lake)>=BAR;}

    /** Whether a coarse cell can hold a flour lake's columns or the bank of one: a gate for the generator's per-chunk test. */
    public boolean near(int cell) {return !lakes.isEmpty()&&near.get(cell);}
    public boolean near(double blockX,double blockZ) {return !lakes.isEmpty()&&near.get(model.grid.cellAt(blockX,blockZ));}

    /** The highest eligible contained lake whose water stands at this column, using the sampler's ownership rule. */
    public int lake(PlanetModel.Sample s,double blockX,double blockZ) {
        return lakeAt(s,blockX,blockZ,s.height());
    }
    private int lakeAt(PlanetModel.Sample s,double blockX,double blockZ,double height) {
        var grid=model.grid;var p=grid.facePoint(blockX,blockZ);
        return model.lakes.lakeAt(grid,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5,height);
    }
    /** The highest eligible contained lake at this ground height, using the sampler's ownership rule, or -1: for a picture
     *  that has the model's coarse height and no column. */
    public int lakeAt(double blockX,double blockZ,double height) {
        var grid=model.grid;var p=grid.facePoint(blockX,blockZ);
        return model.lakes.lakeAt(grid,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5,height);
    }
    /** Whether this column is a flour lake's open water: lake water, not a river's, over a flour lake. */
    public boolean water(PlanetModel.Sample s,double blockX,double blockZ) {
        if(lakes.isEmpty()||!near(blockX,blockZ)) return false;
        int sea=model.config.seaLevel();
        if(!Double.isFinite(s.water())||s.water()<=sea+1||s.height()>=s.water()) return false;
        // A river channel crossing the lake's footprint holds the lake's own water (the sampler floods the channel to the lake's
        // surface there), and leaving it to the river biome would stripe the lake; the water must stand at the lake's level, so the
        // river running out of it, whose surface steps down, is not the lake's.
        int id=lake(s,blockX,blockZ);
        return flourLake(id)&&Math.abs(s.water()-model.lakes.lakes().get(id).level())<=LEVEL_SLACK;
    }
    /** How many blocks over the waterline the silt reaches at this column, ragged along the shore: a field, so the band is
     *  broad in one place and a hand's breadth in the next and no height is a contour. */
    public double bank(double blockX,double blockZ) {
        double field=.55*Noise.value(model.seed^SALT,blockX/23.0,0,blockZ/23.0)+.45*Noise.value(model.seed^(SALT+1),blockX/7.0,0,blockZ/7.0);
        return BANK_LOW+(BANK_HIGH-BANK_LOW)*Noise.clamp(.5+.6*field,0,1);
    }
    /** The flour lake this column's dry ground is the bank of, or -1: low ground within the lake's own footprint (the
     *  nearest-cell rule), under the ragged bank height, off every channel. */
    public int bankLake(PlanetModel.Sample s,double blockX,double blockZ) {
        if(lakes.isEmpty()||!near(blockX,blockZ)) return -1;
        int sea=model.config.seaLevel();
        if(Double.isFinite(s.water())&&s.water()>s.height()) return -1;
        if(s.height()<=sea+1||s.channelDistance()<=1) return -1;
        // A sulfur field builds pools and terraces whose dry rim must remain its own gypsum/halite ground. Flour laid first on
        // that rim made SubBiomeDecoration refuse the non-natural substrate, so only part of a pool was built and its water ran.
        if(SulfurFlats.of(model).claims(s,blockX,blockZ)) return -1;
        int id=lakeAt(s,blockX,blockZ,s.height()-bank(blockX,blockZ));
        return flourLake(id)?id:-1;
    }
    /** The flour lake this column belongs to, water or bank, or -1: what the biome source reads once per quart. */
    public int claimant(PlanetModel.Sample s,double blockX,double blockZ) {
        if(lakes.isEmpty()||!near(blockX,blockZ)) return -1;
        if(Double.isFinite(s.water())&&s.water()>s.height()) return water(s,blockX,blockZ)?lake(s,blockX,blockZ):-1;
        return bankLake(s,blockX,blockZ);
    }
    /** Blocks under the model's bed a body may be and still be in the lake's water: the density pass rounds the bed. */
    public static final double BED_SLACK=2;
}
