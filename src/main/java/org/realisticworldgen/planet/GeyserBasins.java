package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import org.realisticworldgen.planet.riverform.ReachIndex;

/** R222. Geyser basins: the Upper Geyser Basin and Norris, fields of erupting geysers and boiling pools on a flat floor of
 *  grey-white silica sinter beside a river.
 *
 *  THREE of the model's fields make one, and no two of them alone do. The HEAT is the geothermal heat R205's sulfur flats
 *  read ({@link SulfurFlats#heat}) — magmatic ground, a rift, a young transform or a hotspot plume, blurred over two cells —
 *  in a district {@link Fumaroles} says is venting, at the core bar R206's springs hold. The ROCK is SILICA: a geyser's
 *  water is alkaline chloride water that has dissolved silica out of rhyolite at depth and throws it down as sinter
 *  (geyserite) when it flashes to steam at the surface. Silicic ground is a cell whose stratigraphic column is at least
 *  {@link #SILICA_SHARE} tuff, granite, quartz or red sandstone and the silica-carbonate rock of a mercury district —
 *  an ash-and-lava arc, a rhyolitic shield, a quartz-sand basin, an epithermal district — and NOT carbonate, which sends
 *  the same heat to R206's travertine instead. And WATER: a geyser is a plumbing system that has to refill between
 *  eruptions, so the air must be wet enough to recharge it ({@link #MOISTURE_BAR}) and the site must lie within
 *  {@link #WATER_REACH} blocks of a channel, as every basin in Yellowstone lines the Firehole or the Gibbon.
 *
 *  So a geyser basin is a different place from the two biomes it could be confused with, by rule and not by spacing.
 *  R205's sulfur flats are an ARID evaporite basin, acid and yellow: an evaporite cell is refused here outright and the
 *  moisture bar refuses the air. R206's travertine is CARBONATE on a HILLSIDE: the carbonate share is refused here and a
 *  basin is sited on a floor, the flattest ground in its district, where a spring is sited on the steepest.
 *
 *  THE FORM. A basin is a lobed outline about a site on the floor, sized by how hot it is. Inside it the ground is a sheet
 *  of sinter: the model's own ground, smoothed, raised by the apron each spring has built round itself, and snapped to a
 *  ladder of levels a block or two apart — so the flat floor reads as a flat floor and the aprons read as the low
 *  concentric terraces a sinter mound really has, without a rim ever being placed anywhere.
 *
 *  THE GEYSERS. Geysers are not scattered and they are not on a lattice: they stand on FRACTURES, a few sinuous traces
 *  crossing the basin along one regional strike, which is what lines up Old Faithful, Castle and Grand along the Firehole.
 *  Springs are spaced unevenly down each trace and offset across it. A spring is a cone (a geyserite mound with an orifice
 *  in its crest) or a pool (a crater of boiling water cut into the sinter), and a pool is rimmed by its bacteria: the blue
 *  of the deep clear water in the middle, a green band of cyanobacteria where it has cooled at the edge, and the orange
 *  band of the cooler filamentous mats outside that, both bands wandering in width so neither is a ring drawn with a
 *  compass.
 *
 *  Not terrain: a basin is sited on the flat, so the sampler never hears of it. Built lazily from finished columns by the
 *  model ({@link PlanetModel#geyserBasins}) the first time the biome source or the decoration asks. */
public final class GeyserBasins {
    /** Geothermal heat a basin's cells must carry, after the blur: the sulfur flats' own bar. */
    static final double HEAT_BAR=SulfurFlats.HEAT_BAR;
    /** The district field a basin must reach: the core of a venting district, the bar R206's springs hold. A geyser is a
     *  shallow plumbing system reaching the surface, not a basin gathering a district's whole flank. */
    static final double DISTRICT_BAR=TravertineTerraces.DISTRICT_BAR;
    /** The share of a stratigraphic column that must be silicic for its water to carry silica: an ash-and-lava arc is two
     *  fifths tuff, a quartz-sand or red-bed basin four fifths sandstone, a mercury district three fifths silica-carbonate
     *  and tuff, and a granite shield three fifths. A basalt plateau is one fifth and makes no sinter, which is right:
     *  basalt is silica-poor and its hot springs deposit carbonate and iron, not geyserite. */
    static final double SILICA_SHARE=.4;
    /** Air wet enough to recharge a geyser between eruptions. Below it the same heat and rock make fumaroles and a dry
     *  crust, which is R205's picture. */
    static final double MOISTURE_BAR=.38;
    /** How far a basin may lie from a channel: the river that recharges it. */
    static final double WATER_REACH=96;
    /** Hot silicic cells examined per district, and lattice points per side over each. */
    static final int CELLS_PER_DISTRICT=10,LATTICE=4;
    /** Sites tried per district, and the most kept. */
    static final int TRIES_PER_DISTRICT=10,PER_DISTRICT=1;
    /** The slope a basin floor must be under, as rise over run, smoothed over eight blocks: flatter than the toe of
     *  R206's hillside, which is where a terrace apron stops. */
    static final double FLOOR_SLOPE=.06;
    /** Basin radius bounds in blocks, before the outline and edge wander. The Upper Geyser Basin is about two kilometres
     *  long and a few hundred metres across; Norris is smaller. Cut from 34-112 after the renders: a basin is meant to be
     *  a find, and at the old size one covered most of a two-hundred-block frame. */
    static final double RADIUS_MIN=22,RADIUS_MAX=70;
    /** How far the ragged edge and lobes can carry the outline past its radius, as a factor: the reach of every query. */
    public static final double REACH=1.45;
    /** Greatest published field reach from its source candidate, including the maximum seeded radius multiplier. */
    public static final int MAX_FIELD_REACH=(int)Math.ceil(RADIUS_MAX*1.2*REACH+16);
    /** Blocks between two basins. Four times the old 640, for the same reason as the radius: 44 basins on SMALL and
     *  1,447 on VERY_LARGE, eight tenths of a percent of all land under sinter, is not a rare place. */
    static final double SPACING=2400;
    /** How far above and below the site's own ground a column may stand and still be basin floor. */
    static final double UP=7,DOWN=12;
    /** The most sinter a column may carry over its OWN ground. A sheet drapes; it does not fill. Without this the
     *  smoothed relief a hollow is raised to stood 23 blocks over the floor of a gully crossing one MEDIUM basin, which
     *  is a plinth and not a deposit; capped, the gully stays a gully with sinter drawn over its shoulders. Cut from 9
     *  to 5 after the eye views: a real apron is a metre or two of deposit, and at 9 the sheet stood in four- and
     *  five-block walls wherever the ground was uneven, which is the quarry look again in miniature. */
    static final double SHEET_MAX=5;
    /** How far into the basin the old sinter of the district can reach, as a share of the outline: past this there is
     *  none of it at all, and inside it only where the patch field says so. */
    public static final double EDGE=.86;
    /** THE DEPOSIT, as a share: sinter precipitates where the water flows, so the sheet is thickest at a vent, ribbons
     *  down every runoff channel and gives out between them. Past {@link #THICK} the deposit builds up and terraces;
     *  from {@link #SKIN_BAR} to it, a skin of it lies on the ground; under that there is no sinter and the country
     *  keeps its own soil, gravel, grass and trees. A first cut claimed the whole lobed outline and drew a continuous
     *  white plain two hundred blocks across with one spring in a corner of it -- a quarry floor, not a thermal basin. */
    static final double THICK=.40,SKIN_BAR=.13;
    /** How far a spring's overflow is followed downslope, how wide the ribbon of sinter it lays is, and how far apart
     *  the step pools that pond behind their own rims down it stand. */
    static final double RUN_MIN=20,RUN_MAX=52,RIBBON_MIN=2.2,RIBBON_MAX=5.5,STEP_MIN=11,STEP_MAX=26;
    /** The share of POOL springs whose overflow runs far enough to lay a channel of its own. A first cut gave every
     *  spring one and strung step pools down all of them, and a basin came back as a hundred and fifty specks of blue
     *  with a speck of green and a speck of orange beside each: confetti, not a thermal basin. A cone's spray leaves no
     *  channel at all, so cones never have one. */
    static final double RUNOFF_SHARE=.45;
    /** Fissures per basin, and springs at most per basin. Both raised hard from 2-4 and 44: a basin must never show a
     *  stretch of sinter with nothing happening on it. */
    static final int FISSURE_MIN=3,FISSURE_MAX=6,GEYSERS_MAX=72;
    /** Blocks between two springs down a fissure. */
    static final double GAP_MIN=7,GAP_MAX=22;
    private static final long SALT=0x6E7A5E11L;

    /** Measured authority for a basin's regional fissure guide. */
    public enum AxisSource { FAULT, BED }

    /** What a column of a basin is made of. */
    public enum Cover {
        /** The sinter sheet: the terraced floor of the basin. */
        SINTER,
        /** The ragged skin of old sinter at the outline, laid on the ground rather than over it. */
        SKIN,
        /** A geyserite cone's flank. */
        CONE,
        /** The orifice in a cone's crest, or a flat spouter's vent. */
        VENT,
        /** A spring's boiling water. */
        POOL,
        /** The yellow band of sulfur at a pool's edge: vanilla's sulfur rock. */
        SULFUR,
        /** The red band of cinnabar outside the yellow: vanilla's cinnabar rock. */
        CINNABAR
    }

    /** A step pool in a spring's runoff channel: where the overflow ponds behind the rim it is building for itself, the
     *  chain of small bright eyes that runs downslope from every hot spring at Mammoth and Orakei Korako. */
    public record Step(double x,double z,double pool,int depth,long seed) {}
    /** One spring of a basin: where it stands, which fissure it sits on, the height of its cone (0 where it is a pool
     *  spring), the radius of the sinter apron it has built, the radius and depth of its pool, the wet collar round its
     *  foot, the width of the ribbon its overflow lays, how far anything of it reaches, the runoff channel walked down
     *  the fall line, the step pools down that channel, and its seed. */
    public record Geyser(int id,double x,double z,int fissure,int cone,double apron,double mound,double pool,int depth,
                         double collar,double ribbon,double reach,double[] runoff,List<Step> steps,long seed) {
        public boolean spouter() {return cone>0;}
    }
    /** One basin: its site on the face grid and in blocks, what heats it, its radius, the floor's height, the strike its
     *  fissures follow, the fissure traces, its springs, its level ladder, and the bounds every query checks first. */
    public record Field(int id,int face,double gx,double gz,double x,double z,double heat,double district,SulfurFlats.Source source,
                        double moisture,double radius,double level,double strike,double strikeX,double strikeZ,
                        AxisSource axisSource,int structureY,List<double[]> fissures,List<Geyser> geysers,
                        int[] levels,double minX,double maxX,double minZ,double maxZ,long seed) {
        public int siteX() {return (int)Math.floor(x);}
        public int siteZ() {return (int)Math.floor(z);}
        public long cones() {return geysers.stream().filter(Geyser::spouter).count();}
        public long pools() {return geysers.size()-cones();}
    }

    private final PlanetModel model;
    private final List<Field> fields;
    private final BitSet fieldCells;
    private final String census;

    public static GeyserBasins of(PlanetModel model) {return model.geyserBasins();}

    /**
     * Cheap necessary precursor for a basin site in the supplied block rectangle. A real candidate is sampled inside a
     * coarse cell which passes every predicate below. Terrain shape, exact channel distance, spacing, structure and ranking
     * are intentionally omitted, so this may return true where no basin survives but cannot hide a bounded-world basin.
     */
    public static boolean maySourceNear(PlanetModel model,int minX,int minZ,int maxX,int maxZ) {
        if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return true;
        var grid=model.grid;double cw=model.config.cellWidth(),half=model.config.side()*.5;
        int x0=Math.clamp((int)Math.floor((minX+half)/cw),0,grid.n-1);
        int z0=Math.clamp((int)Math.floor((minZ+half)/cw),0,grid.n-1);
        int x1=Math.clamp((int)Math.floor((maxX+half)/cw),0,grid.n-1);
        int z1=Math.clamp((int)Math.floor((maxZ+half)/cw),0,grid.n-1);
        if(x0>x1||z0>z1)return false;
        int sea=model.config.seaLevel();var heatCache=new HashMap<Integer,double[]>();
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++) {
            int cell=grid.index(0,x,z);
            if(model.height(cell)<=sea+Fumaroles.SHORE_MARGIN||model.sediment(cell)==Sediment.EVAPORITE.ordinal())continue;
            var sequence=model.lithology.sequence(cell);var province=model.geology.province(cell);
            if(silicaShare(sequence)<SILICA_SHARE
                    ||TravertineTerraces.carbonateShare(sequence,province)>=TravertineTerraces.CARBONATE_SHARE
                    ||model.moisture(cell)<MOISTURE_BAR)continue;
            // Placement skips this same cell when both reach lists are empty. Check before
            // the 25-cell heat survey and the caller's first planet-wide basin lookup.
            if(!mayHaveChannel(grid,model.channels.index(),cell))continue;
            if(SulfurFlats.heat(model,cell,heatCache)[0]<HEAT_BAR)continue;
            if(model.fumaroles.district(grid.face(cell),grid.u(cell),grid.v(cell))>=DISTRICT_BAR)return true;
        }
        return false;
    }

    GeyserBasins(PlanetModel model) {
        this.model=model;var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        int land=0,silicic=0,hot=0,wet=0;
        var heatCache=new HashMap<Integer,double[]>();
        var venting=new HashMap<Integer,double[]>();// cell -> {heat, district, source, moisture}
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+Fumaroles.SHORE_MARGIN) continue;
            land++;
            // Never the arid evaporite floor R205 breaks out on: one hot basin is acid and yellow or silica and pools,
            // never both, and the rock decides which.
            if(model.sediment(i)==Sediment.EVAPORITE.ordinal()) continue;
            var sequence=model.lithology.sequence(i);var province=model.geology.province(i);
            if(silicaShare(sequence)<SILICA_SHARE) continue;
            if(TravertineTerraces.carbonateShare(sequence,province)>=TravertineTerraces.CARBONATE_SHARE) continue;
            silicic++;
            if(model.moisture(i)<MOISTURE_BAR) continue;
            wet++;
            double[] h=SulfurFlats.heat(model,i,heatCache);
            if(h[0]<HEAT_BAR) continue;
            hot++;
            double district=model.fumaroles.district(grid.face(i),grid.u(i),grid.v(i));
            if(district<DISTRICT_BAR) continue;
            venting.put(i,new double[]{h[0],district,h[1],model.moisture(i)});
        }
        // Districts: the venting hot wet silicic cells joined through their eight neighbours, in cell order.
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
        var found=new ArrayList<Field>();
        int noFloor=0,edge=0,crowded=0,tried=0,barren=0,unstructured=0;
        // The districts' candidate sites are each a pure function of the district's own columns, so a batch of them is
        // listed across the pool before its districts are placed in order; a batch at a time, so the tiles its listing
        // read are still cached when its placing reads the same ground again. Identical to listing them one by one.
        @SuppressWarnings("unchecked") List<double[]>[] listed=new List[Math.min(PlanetModel.BATCH,districts.size())];
        for(int d=0;d<districts.size();d++) {
            if(d%PlanetModel.BATCH==0) {
                int from=d,to=Math.min(districts.size(),d+PlanetModel.BATCH);
                java.util.stream.IntStream.range(from,to).parallel().forEach(k->listed[k-from]=candidates(districts.get(k),venting,sea));
            }
            var candidates=listed[d%PlanetModel.BATCH];
            if(candidates.isEmpty()) {noFloor++;continue;}
            candidates.sort((a,b)->a[2]!=b[2]?Double.compare(b[2],a[2]):a[0]!=b[0]?Double.compare(a[0],b[0]):Double.compare(a[1],b[1]));
            int placed=0;boolean cut=false,thin=false;
            for(int c=0;c<Math.min(TRIES_PER_DISTRICT,candidates.size())&&placed<PER_DISTRICT;c++) {
                double[] cand=candidates.get(c);
                tried++;
                long seed=Noise.mix(model.seed^SALT^(long)cand[3]*0x9E3779B97F4A7C15L^c);
                double heatShare=Noise.clamp((cand[4]-HEAT_BAR)/(1-HEAT_BAR),0,1);
                double radius=(RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*heatShare)*(.8+.4*Noise.unit(seed^1));
                var p=grid.facePoint(cand[0],cand[1]);
                double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                double margin=(radius*REACH+32)/cw+1;
                if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {cut=true;continue;}
                boolean near=false;
                for(var f:found) if(Math.hypot(f.x()-cand[0],f.z()-cand[1])<SPACING+f.radius()+radius) near=true;
                if(near) {crowded++;continue;}
                var siteColumn=model.column((int)Math.floor(cand[0]),(int)Math.floor(cand[1]));
                double level=siteColumn.height();
                // Surface fissures inherit the measured native bed immediately under the basin works. The shared guide
                // establishes their regional bearing; each persisted trace retains its own smaller seeded wander.
                int structureY=siteColumn.top(sea)-1;
                var structure=Structure.of(model).at(cand[0],structureY,cand[1]);
                double localX,localZ;AxisSource axisSource;
                if(structure.faulted()) {localX=structure.faultX();localZ=structure.faultZ();axisSource=AxisSource.FAULT;}
                else if(structure.bedValid()) {localX=structure.strikeX();localZ=structure.strikeZ();axisSource=AxisSource.BED;}
                else {unstructured++;continue;}
                var world=worldAxis(model,cand[0],cand[1],localX,localZ);
                double strikeX=world[0],strikeZ=world[1],strike=Math.atan2(strikeZ,strikeX);
                var fissures=fissures(cand[0],cand[1],radius,strike,seed);
                var geysers=geysers(fissures,cand[0],cand[1],radius,sea,level,seed);
                if(geysers.isEmpty()) {thin=true;continue;}
                double reach=radius*REACH+16;
                var levels=new ArrayList<Integer>();
                int low=(int)Math.floor(level)-24,high=(int)Math.ceil(level)+24;
                for(int y=low,k=0;y<=high;k++) {
                    levels.add(y);
                    // A block, or two now and then: a sinter sheet steps rarely and low, so the floor stays a floor and an
                    // apron reads as two or three terraces rather than a staircase.
                    y+=Noise.unit(seed^0x1E7L^k*0x632BE59BD9B4E019L)>.72?2:1;
                }
                found.add(new Field(found.size(),p.face(),gx,gz,cand[0],cand[1],cand[4],cand[5],SulfurFlats.Source.values()[(int)cand[6]],
                        cand[7],radius,level,strike,strikeX,strikeZ,axisSource,structureY,fissures,geysers,
                        levels.stream().mapToInt(Integer::intValue).toArray(),
                        cand[0]-reach,cand[0]+reach,cand[1]-reach,cand[1]+reach,seed));
                placed++;
            }
            if(placed==0&&candidates.size()>0) {if(thin) barren++;else if(cut) edge++;}
        }
        fields=List.copyOf(found);
        fieldCells=new BitSet(grid.count);
        for(var f:fields) {
            int centre=grid.index(f.face(),(int)Math.round(f.gx()),(int)Math.round(f.gz()));
            int ring=(int)Math.ceil(f.radius()*REACH/cw)+1;
            for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) fieldCells.set(grid.neighbor(centre,dx,dz));
        }
        var sources=new int[SulfurFlats.Source.values().length];
        int cones=0,pools=0;
        for(var f:fields) {sources[f.source().ordinal()]++;cones+=f.cones();pools+=f.pools();}
        census=String.format(Locale.ROOT,"%d geyser basins in %d districts: %d land cells, %d silicic and not carbonate, %d of those wet enough, "
                        +"%d over geothermal heat, %d venting; heated by magmatic ground %d, rift %d, transform %d, plume %d; %d sites tried; "
                        +"%d cones and %d pools; of the districts, %d hold no flat, watered silicic floor; sites refused: %d too near a face edge, "
                        +"%d drew no spring, %d without coherent mapped structure, %d too near another basin",
                fields.size(),districts.size(),land,silicic,wet,hot,venting.size(),sources[0],sources[1],sources[2],sources[3],tried,
                cones,pools,noFloor,edge,barren,unstructured,crowded);
    }

    /** Convert Structure's face-local direction into the block X/Z coordinates used by persisted fissure traces. */
    static double[] worldAxis(PlanetModel model,double x,double z,double localX,double localZ) {
        var p=model.grid.facePoint(x,z);
        double gx=(p.u()+1)*model.grid.n*.5-.5,gz=(p.v()+1)*model.grid.n*.5-.5;
        var ahead=model.grid.block(p.face(),gx+localX*.25,gz+localZ*.25);
        double wx=ahead[0]-x,wz=ahead[1]-z,n=Math.hypot(wx,wz);
        return n<1e-9?new double[]{1,0}:new double[]{wx/n,wz/n};
    }

    /** A candidate needs a reported channel distance in (2.5, WATER_REACH]. Without
     *  a legacy or overlay entry the owner scan reports infinity. A headwater rill
     *  can replace that report only inside its bed (ratio below one), also ineligible. */
    static boolean mayHaveChannel(PlanetGrid grid,ReachIndex index,int cell) {
        // The lattice is inset by half a step. Keep two blocks of inset so flooring
        // the column and mapping it through any face cannot change the owner cell.
        if(grid.config.cellWidth()<4*LATTICE) return true;
        int face=grid.face(cell),x=grid.x(cell),z=grid.z(cell);
        return index.legacy(face,x,z).size()>0
                ||index.overlay(face,x,z).size()>0;
    }

    /** One district's candidate sites: a lattice over its hottest cells, kept on dry, gently sloping ground above the shore
     *  and within reach of a channel, scored by heat and by how flat and how well watered the floor is. Sorts
     *  the district's own cells, hottest first, as it goes. */
    private List<double[]> candidates(List<Integer> members,Map<Integer,double[]> venting,int sea) {
        var grid=model.grid;
        members.sort((a,b)->{
            double sa=venting.get(a)[0]*(venting.get(a)[1]+.5),sb=venting.get(b)[0]*(venting.get(b)[1]+.5);
            return sa!=sb?Double.compare(sb,sa):Integer.compare(a,b);
        });
        var candidates=new ArrayList<double[]>();// x, z, score, cell, heat, district, source, moisture
        for(int m=0;m<Math.min(CELLS_PER_DISTRICT,members.size());m++) {
            int cell=members.get(m);double[] v=venting.get(cell);
            if(!mayHaveChannel(grid,model.channels.index(),cell)) continue;
            for(int j=0;j<LATTICE;j++) for(int i=0;i<LATTICE;i++) {
                double[] b=grid.block(grid.face(cell),grid.x(cell)-.5+(i+.5)/LATTICE,grid.z(cell)-.5+(j+.5)/LATTICE);
                double bx=Math.floor(b[0])+.5,bz=Math.floor(b[1])+.5;
                var s=model.column((int)Math.floor(bx),(int)Math.floor(bz));
                if(!dry(s,sea)||s.height()<sea+6||!silicaAt(bx,bz)) continue;
                if(s.channelDistance()>WATER_REACH) continue;
                double slope=relief((int)Math.floor(bx),(int)Math.floor(bz))[1];
                if(slope>FLOOR_SLOPE) continue;
                candidates.add(new double[]{bx,bz,v[0]*(v[1]+.5)*(1-slope/FLOOR_SLOPE*.6)*(.6+.4*v[3]),cell,v[0],v[1],v[2],v[3]});
            }
        }
        return candidates;
    }
    /** The share of a stratigraphic column whose rock carries silica into solution: rhyolitic ash-flow tuff, granite, quartz
     *  and red sandstone, and the silica-carbonate rock of a mercury district. Basalt, andesite, dolerite, gneiss and the
     *  carbonates are not it. */
    static double silicaShare(Lithology.Unit[] sequence) {
        int n=0;
        for(var unit:sequence) if(unit==Lithology.Unit.TUFF||unit==Lithology.Unit.GRANITE||unit==Lithology.Unit.SANDSTONE
                ||unit==Lithology.Unit.RED_SANDSTONE||unit==Lithology.Unit.CINNABAR) n++;
        return (double)n/sequence.length;
    }
    /** Whether the rock under a block column is silicic and not carbonate, through the warped contact the rock and province
     *  use, so the basin's edge is the contact's and not the coarse grid's. */
    public boolean silicaAt(double blockX,double blockZ) {
        int cell=MaterialBoundary.cell(model.grid,model.seed,blockX,blockZ);
        var sequence=model.lithology.sequence(cell);
        return silicaShare(sequence)>=SILICA_SHARE
                &&TravertineTerraces.carbonateShare(sequence,model.geology.province(cell))<TravertineTerraces.CARBONATE_SHARE;
    }
    /** Dry land clear of the shore and off a channel, where sinter can be laid: never a salt flat, which is R205's and
     *  R204's ground. */
    static boolean dry(PlanetModel.Sample s,int sea) {
        return Fumaroles.dryGround(sea,s.height(),s.water())&&s.channelDistance()>2.5&&!SubBiomes.saltFlat(s,sea);
    }
    /** The ground smoothed over eight blocks, {height, slope}: the surface the sinter sheet is laid on, and the measure a
     *  basin floor is chosen by. */
    private double[] relief(int x,int z) {
        double sum=0,gx=0,gz=0;
        for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) {
            double h=model.column(x+4*i,z+4*j).height(),w=(2-Math.abs(i))*(2-Math.abs(j));
            sum+=w*h;gx+=i*(2-Math.abs(j))*h;gz+=j*(2-Math.abs(i))*h;
        }
        return new double[]{sum/16,Math.hypot(gx/32,gz/32)};
    }

    /** The fissure traces of a basin: a few sinuous lines crossing it along the regional strike, each starting from its own
     *  offset across the strike and wandering off it by up to a third of a radian, a point every four blocks. Geysers stand
     *  on these and nowhere else, which is what stops the field reading as scatter or as a lattice. */
    private List<double[]> fissures(double cx,double cz,double radius,double strike,long seed) {
        int count=FISSURE_MIN+(int)(Noise.unit(seed^3)*(FISSURE_MAX-FISSURE_MIN+1));
        var out=new ArrayList<double[]>();
        double sx=Math.cos(strike),sz=Math.sin(strike);
        for(int k=0;k<count;k++) {
            long fs=Noise.mix(seed^0x51L^k*0x9E3779B97F4A7C15L);
            double across=(Noise.unit(fs^1)*2-1)*radius*.62;
            // Start behind the basin and run through it, so a trace crosses rather than starting at the middle.
            double run=radius*(1.5+.7*Noise.unit(fs^2));
            double x=cx-sx*run*.5-sz*across,z=cz-sz*run*.5+sx*across;
            var path=new ArrayList<Double>();
            double offset=(Noise.unit(fs^3)*2-1)*.25;
            for(double s=0;s<=run;s+=4) {
                path.add(x);path.add(z);
                // Smooth curvature remains seed-specific but is a bounded subordinate deviation from mapped structure;
                // accumulating the turn here let long traces forget their structural direction entirely.
                double bearing=strike+offset+.09*Noise.value(fs^4,s/38,0,k*7.3);
                x+=4*Math.cos(bearing);z+=4*Math.sin(bearing);
            }
            out.add(path.stream().mapToDouble(Double::doubleValue).toArray());
        }
        return List.copyOf(out);
    }
    /** The springs down the fissures: spaced unevenly along each trace, offset across it, kept where the trace is inside the
     *  basin on ground the rule allows and no other spring is within its own apron. */
    private List<Geyser> geysers(List<double[]> fissures,double cx,double cz,double radius,int sea,double level,long seed) {
        var out=new ArrayList<Geyser>();
        for(int k=0;k<fissures.size()&&out.size()<GEYSERS_MAX;k++) {
            double[] path=fissures.get(k);int n=path.length/2;
            long fs=Noise.mix(seed^0x61L^k*0x632BE59BD9B4E019L);
            double next=GAP_MIN*Noise.unit(fs^1),walked=0;
            for(int i=0;i+1<n&&out.size()<GEYSERS_MAX;i++) {
                double ax=path[2*i],az=path[2*i+1],ex=path[2*i+2]-ax,ez=path[2*i+3]-az,len=Math.hypot(ex,ez);
                if(len<1e-6) continue;
                while(walked+len>=next&&out.size()<GEYSERS_MAX) {
                    double u=(next-walked)/len;
                    long gs=Noise.mix(fs^0x71L^out.size()*0x9E3779B97F4A7C15L^(long)(next*31));
                    double off=(Noise.unit(gs^1)*2-1)*5.5;
                    double x=ax+u*ex-off*ez/len,z=az+u*ez+off*ex/len;
                    next+=GAP_MIN+(GAP_MAX-GAP_MIN)*Noise.unit(gs^2);
                    if(t(cx,cz,radius,seed,x,z)>.95) continue;
                    var s=model.column((int)Math.floor(x),(int)Math.floor(z));
                    if(!dry(s,sea)||Math.abs(s.height()-level)>UP) continue;
                    if(!silicaAt(x,z)) continue;
                    boolean crowd=false;
                    for(var g:out) if(Math.hypot(g.x()-x,g.z()-z)<5) crowd=true;
                    if(crowd) continue;
                    // Cones are the minority: most springs are pools, as they are on the ground at Yellowstone, and a cone
                    // stands one to four blocks. Apron, pool and depth all vary, so no two springs are the same form.
                    // Aprons are smaller than they were: a spring lays a mound round itself, not a district-wide floor.
                    boolean spouter=Noise.unit(gs^3)<.34;
                    int cone=spouter?1+(int)(Noise.unit(gs^4)*4):0;
                    double pool=spouter?0:1.8+Noise.unit(gs^5)*4.5;
                    // The apron is WHITE SINTER and is meant to read as such: wide enough that a spring's coloured rings
                    // sit in a sheet of its own deposit. A first cut made it barely wider than the bands and the basin
                    // came back as confetti -- orange, green and blue blocks scrambled with the live ground, no rock.
                    double apron=(spouter?9+Noise.unit(gs^6)*8:pool*1.6+7+Noise.unit(gs^6)*7);
                    double mound=spouter?1+Noise.unit(gs^7)*1.8:.6+Noise.unit(gs^7)*1.6;
                    int depth=1+(int)(Noise.unit(gs^8)*3);
                    // A cone's foot is a wet collar of orange filament, and a pool's is its own bands: either way every
                    // spring carries its own colour, which is what makes a thermal basin legible from the air.
                    double collar=spouter?2.6+cone*.75+Noise.unit(gs^9)*2.2:pool+1.2;
                    double ribbon=RIBBON_MIN+(RIBBON_MAX-RIBBON_MIN)*Noise.unit(gs^0xA);
                    boolean flows=!spouter&&Noise.unit(gs^0xB)<RUNOFF_SHARE;
                    double[] runoff=flows?runoff(Math.floor(x)+.5,Math.floor(z)+.5,sea,level,gs):new double[0];
                    var steps=steps(runoff,gs);
                    double reach=apron*1.6+4;
                    for(int q=0;q+1<runoff.length;q+=2)
                        reach=Math.max(reach,Math.hypot(runoff[q]-Math.floor(x)-.5,runoff[q+1]-Math.floor(z)-.5)+ribbon+5);
                    out.add(new Geyser(out.size(),Math.floor(x)+.5,Math.floor(z)+.5,k,cone,apron,mound,pool,depth,
                            collar,ribbon,reach,runoff,steps,gs));
                }
                walked+=len;
            }
        }
        return List.copyOf(out);
    }

    /** The runoff channel below a spring: the overflow walked down the fall line in three-block steps, wandering off it,
     *  until it leaves the ground the rule allows. Silica comes out of solution all the way down this channel, which is
     *  why a hot spring at Mammoth or Orakei Korako trails a bright ribbon downslope instead of sitting in a disc. */
    private double[] runoff(double sx,double sz,int sea,double level,long seed) {
        var path=new ArrayList<Double>();
        double x=sx,z=sz,run=RUN_MIN+(RUN_MAX-RUN_MIN)*Noise.unit(seed^0x91L),bearing=Double.NaN;
        for(double walk=0;walk<=run;walk+=3) {
            path.add(x);path.add(z);
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            double gx=model.column(bx+4,bz).height()-model.column(bx-4,bz).height();
            double gz=model.column(bx,bz+4).height()-model.column(bx,bz-4).height();
            double fall=Math.hypot(gx,gz);
            if(fall<1e-4) {
                // Dead flat: keep the bearing it had, or take one from the seed, so a channel on a floor still runs.
                if(Double.isNaN(bearing)) bearing=Noise.unit(seed^0x92L)*2*Math.PI;
            } else bearing=Math.atan2(-gz/fall,-gx/fall);
            bearing+=.32*Noise.value(seed^0x93L,walk/24,0,0);
            x+=3*Math.cos(bearing);z+=3*Math.sin(bearing);
            var c=model.column((int)Math.floor(x),(int)Math.floor(z));
            if(!dry(c,sea)||Math.abs(c.height()-level)>UP+8||!silicaAt(x,z)) break;
        }
        return path.stream().mapToDouble(Double::doubleValue).toArray();
    }
    /** The step pools down a runoff channel, unevenly spaced: each a small crater the overflow ponds in behind the rim
     *  it is building, and each carrying its own bands. */
    private static List<Step> steps(double[] runoff,long seed) {
        if(runoff.length<6) return List.of();
        var out=new ArrayList<Step>();
        double walked=0,next=STEP_MIN*(.4+.6*Noise.unit(seed^0xA1L));
        for(int i=0;i+3<runoff.length;i+=2) {
            double ax=runoff[i],az=runoff[i+1],ex=runoff[i+2]-ax,ez=runoff[i+3]-az,len=Math.hypot(ex,ez);
            if(len<1e-6) continue;
            while(walked+len>=next) {
                double u=(next-walked)/len;
                long ps=Noise.mix(seed^0xB1L^out.size()*0x9E3779B97F4A7C15L);
                out.add(new Step(ax+u*ex,az+u*ez,2.0+Noise.unit(ps^1)*2.5,1+(int)(Noise.unit(ps^2)*2),ps));
                next+=STEP_MIN+(STEP_MAX-STEP_MIN)*Noise.unit(ps^3);
            }
            walked+=len;
        }
        return List.copyOf(out);
    }
    /** The distance from a column to a runoff channel, wobbled at a few blocks so the ribbon it draws has an edge and
     *  not a margin. */
    static double toRunoff(double[] path,long seed,double px,double pz) {
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i+3<path.length;i+=2) {
            double ax=path[i],az=path[i+1],ex=path[i+2]-ax,ez=path[i+3]-az,l2=ex*ex+ez*ez;
            double u=l2<1e-9?0:Math.clamp(((px-ax)*ex+(pz-az)*ez)/l2,0,1);
            double d=Math.hypot(px-ax-u*ex,pz-az-u*ez);
            if(d<best) best=d;
        }
        return best-.9*Noise.value(seed^0x81L,px/4.5,0,pz/4.5);
    }

    public List<Field> fields() {return fields;}
    public String census() {return census;}
    /** Whether any basin reaches into the sixteen columns at (minX, minZ). */
    public boolean touches(int minX,int minZ) {
        for(var f:fields) if(f.maxX()>=minX-1&&f.minX()<=minX+16&&f.maxZ()>=minZ-1&&f.minZ()<=minZ+16) return true;
        return false;
    }
    /** The basin whose outline this column is furthest inside, or null where none reaches. */
    public Field nearest(double blockX,double blockZ) {
        if(fields.isEmpty()||!fieldCells.get(model.grid.cellAt(blockX,blockZ))) return null;
        Field best=null;double least=Double.POSITIVE_INFINITY;
        for(var f:fields) {
            if(blockX<f.minX()||blockX>f.maxX()||blockZ<f.minZ()||blockZ>f.maxZ()) continue;
            double t=t(f,blockX,blockZ);
            if(t<least) {least=t;best=f;}
        }
        return best;
    }
    /** How far out in its basin a column stands, as a share of the lobed, ragged outline along that bearing: in the basin
     *  under 1. Two broad lobe sizes read round the site from unrelated places in the noise, as the sulfur field's outline
     *  is built, and a ragged edge at a few blocks so the sinter and the country interfinger. */
    public static double t(Field f,double blockX,double blockZ) {return t(f.x(),f.z(),f.radius(),f.seed(),blockX,blockZ);}
    static double t(double cx,double cz,double radius,long seed,double blockX,double blockZ) {
        double dx=blockX-cx,dz=blockZ-cz,r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double ux=dx/r,uz=dz/r;
        double lobes=1+.2*Noise.value(seed^0x21L,1.3*ux+5,0,1.3*uz+5)+.13*Noise.value(seed^0x22L,2.6*uz+17,0,2.6*ux+29)
                +.07*Noise.value(seed^0x23L,4.9*ux+3,0,4.9*uz+3);
        double ragged=.09*Noise.value(seed^0x24L,blockX/11,0,blockZ/11)+.05*Noise.value(seed^0x25L,blockX/3.5,0,blockZ/3.5);
        return r/(radius*lobes)+ragged;
    }
    /** The distance to a spring's middle, warped so no outline round it is a circle: lobed round the bearing and ragged at a
     *  few blocks, returned as a share of {@code radius}. */
    static double around(Geyser g,double radius,double blockX,double blockZ) {
        return around(g.x(),g.z(),radius,g.seed(),blockX,blockZ);
    }
    static double around(double cx,double cz,double radius,long seed,double blockX,double blockZ) {
        double dx=blockX+.5-cx,dz=blockZ+.5-cz,r=Math.hypot(dx,dz);
        if(radius<=0) return Double.POSITIVE_INFINITY;
        if(r<1e-6) return 0;
        double ux=dx/r,uz=dz/r;
        double lobes=1+.22*Noise.value(seed^0x31L,1.7*ux+11,0,1.7*uz+11)+.12*Noise.value(seed^0x32L,3.3*uz+7,0,3.3*ux+23);
        double ragged=.08*Noise.value(seed^0x33L,blockX/2.6,0,blockZ/2.6);
        return r/(radius*lobes)+ragged;
    }

    /** What the rule makes of one column of one basin: whether it claims it, how far out it stands, its ground, the top of
     *  the solid block, the water surface (MIN_VALUE where it is dry), what covers it and which spring owns it. */
    private record Cell(int x,int z,long field,boolean claimed,double t,int ground,int top,int water,Cover cover,int geyser) {}
    /** Cells remembered, direct-mapped and racy as R206's are: a reader either finds the cell it asked for or computes it.
     *  A pool asks its four neighbours' tops and the decoration asks every column several times, so an unremembered cell
     *  would be recomputed a dozen times a block. */
    private final Cell[] cells=new Cell[1<<15];
    private Cell cell(Field f,int x,int z) {
        int slot=(int)(Noise.mix(((long)x*0x9E3779B97F4A7C15L)^((long)z*0x632BE59BD9B4E019L)^f.seed())&(cells.length-1));
        Cell held=cells[slot];
        if(held!=null&&held.x()==x&&held.z()==z&&held.field()==f.seed()) return held;
        var built=compute(f,x,z);
        cells[slot]=built;
        return built;
    }
    private Cell compute(Field f,int x,int z) {
        var s=model.column(x,z);int g=s.top(model.config.seaLevel());
        // The STATIC outline share, explicitly: the remembering accessor t(Field,int,int) below matches (int,int) exactly,
        // so writing t(f,x,z) here calls that, which calls cell, which calls this, for ever.
        double t=t(f,(double)x,(double)z);
        boolean inside=dry(s,model.config.seaLevel())&&t<=1&&s.height()<=f.level()+UP&&s.height()>=f.level()-DOWN&&silicaAt(x+.5,z+.5);
        if(!inside) return new Cell(x,z,f.seed(),false,t,g,g,Integer.MIN_VALUE,Cover.SINTER,-1);
        // HOW MUCH DEPOSIT, which the outline used to decide on its own. Silica comes out of solution where the water
        // is: thickest at a vent, thinning across its apron, ribboning down every runoff channel, ponding at every step
        // pool, and away from all of those only in the islands of old sinter the patch field leaves.
        double share=0;Geyser owner=null;double own=Double.POSITIVE_INFINITY;
        Step step=null;double onStep=Double.POSITIVE_INFINITY;boolean onRunoff=false;
        for(var geyser:f.geysers()) {
            if(Math.abs(x+.5-geyser.x())>geyser.reach()||Math.abs(z+.5-geyser.z())>geyser.reach()) continue;
            double a=around(geyser,geyser.apron(),x,z);
            if(a<1) {
                share=Math.max(share,1-a*a);
                if(a<own) {own=a;owner=geyser;}
            }
            double d=toRunoff(geyser.runoff(),geyser.seed(),x+.5,z+.5);
            if(d<geyser.ribbon()) {
                share=Math.max(share,.92*(1-d/geyser.ribbon()));
                // Only the middle of the ribbon is mat; the rest of it is the sinter the channel lays.
                if(d<geyser.ribbon()*.38) onRunoff=true;
                if(owner==null) owner=geyser;
            }
            for(var pool:geyser.steps()) {
                double b=Math.hypot(x+.5-pool.x(),z+.5-pool.z());
                if(b>pool.pool()+4.5) continue;
                share=Math.max(share,Math.clamp(1-(b-pool.pool())/4.5,0,1));
                if(b<onStep) {onStep=b;step=pool;}
            }
        }
        // The old sinter of the district, in ISLANDS and not a plain: a patch field over the basin's core, so live
        // ground survives between them and a basin reads as a cluster of thermal features in a landscape.
        double core=Noise.smooth(Noise.clamp((EDGE-t)/.5,0,1));
        double patch=.5+.5*Noise.value(f.seed()^0x71L,x/34.0,0,z/34.0);
        share=Math.max(share,core*Noise.clamp((patch-.70)*4.4,0,1)*.36);
        if(share<SKIN_BAR) return new Cell(x,z,f.seed(),false,t,g,g,Integer.MIN_VALUE,Cover.SINTER,-1);
        if(share<THICK) return new Cell(x,z,f.seed(),true,t,g,g,Integer.MIN_VALUE,Cover.SKIN,-1);
        double[] relief=relief(x,z);
        double mound=0;
        if(owner!=null&&own<1) {double k=1-own*own;mound=owner.mound()*k*k;}
        // Raised by as much as there is of it, so the sheet thins onto the ground at its own edge and never ends in a
        // wall, and never stands more than SHEET_MAX over its own ground. It SATURATES at THICK: inside the sheet every
        // column is raised the same way, so the surface there is the smoothed ground and not a copy of the deposit
        // field's own bumps. Letting the raise keep climbing past THICK made every apron a dome and every ribbon a
        // ridge, and at eye height the basin read as a heap of loose cubes.
        double raise=Noise.smooth(Noise.clamp((share-SKIN_BAR)/(THICK-SKIN_BAR),0,1));
        // A block-scale dither before the snap, under half a block, so a level boundary is a ragged lip and never a
        // straight line: where the smoothed ground is nearly planar its contours run almost straight for tens of blocks,
        // and a sheet snapped to them alone drew a 71-block lip along a block axis on one basin.
        double laid=Math.min(s.height()+SHEET_MAX,s.height()+raise*(relief[0]+mound-s.height()))
                +.40*Noise.value(f.seed()^0x2AL,x/3.7,0,z/3.7);
        int level=level(f,laid);
        // RELIEF ON THE TREAD, so a section is not a slab. How far a column was snapped up says where on its tread it
        // stands: one barely lifted is at the tread's outer edge, where a sinter terrace builds its RIM, and that rim is
        // cut by SPILL NOTCHES where the water goes over. Further in, TERRACETTES: the low ripples a sheet of overflow
        // leaves across a tread, a block high and a few across.
        // A second rule for terracettes further in was dropped: over a sheet this broken it was block noise, not ripples.
        double gap=level-laid;
        if(gap>.66&&Noise.value(f.seed()^0x2BL,x/6.5,0,z/6.5)>-.22) level+=1;
        // THE COLOUR FOLLOWS THE WATER, and every spring and every step pool paints its own rings, so a basin reads as
        // many small blue-green-orange eyes down its fissures and channels rather than one patch in a white plain.
        if(owner!=null&&owner.spouter()) {
            double c=around(owner,1.8+owner.cone()*.75,x,z);
            if(c<1) {
                int crest=level+(int)Math.round(owner.cone()*Math.max(0,1-c*c));
                return new Cell(x,z,f.seed(),true,t,g,Math.max(g,crest),Integer.MIN_VALUE,c<.34?Cover.VENT:Cover.CONE,owner.id());
            }
        }
        if(step!=null) {
            double q=around(step.x(),step.z(),step.pool(),step.seed(),x,z);
            int who=owner==null?-1:owner.id();
            if(q<1) return new Cell(x,z,f.seed(),true,t,g,level-step.depth(),level,Cover.POOL,who);
            double green=1+.30+.16*Noise.value(step.seed()^0x41L,x/7.0,0,z/7.0);
            double orange=green+.28+.20*Noise.value(step.seed()^0x42L,x/9.0,0,z/9.0);
            if(q<green) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.SULFUR,who);
            if(q<orange) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.CINNABAR,who);
        }
        if(owner!=null) {
            if(owner.spouter()) {
                // A cone has no pool; what rings its foot is the wet collar of orange filament its own spray keeps warm.
                if(around(owner,owner.collar(),x,z)<1)
                    return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.CINNABAR,owner.id());
            } else {
                double p=around(owner,owner.pool(),x,z);
                if(p<1) return new Cell(x,z,f.seed(),true,t,g,level-owner.depth(),level,Cover.POOL,owner.id());
                // The bands outside the water, each wandering in width over a score of blocks so neither is a drawn ring.
                // A ring, not a field: two or three blocks of mat round the water, so the apron beyond them is sinter.
                double green=1+.26+.14*Noise.value(owner.seed()^0x41L,x/9.0,0,z/9.0);
                double orange=green+.24+.18*Noise.value(owner.seed()^0x42L,x/13.0,0,z/13.0);
                if(p<green) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.SULFUR,owner.id());
                if(p<orange) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.CINNABAR,owner.id());
            }
        }
        // The runoff trail itself: the orange-brown filament that lines a hot spring's overflow all the way down.
        int who=owner==null?-1:owner.id();
        if(onRunoff) return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.CINNABAR,who);
        return new Cell(x,z,f.seed(),true,t,g,Math.max(g,level),Integer.MIN_VALUE,Cover.SINTER,who);
    }
    /** The level a surface is raised to: the lowest of the basin's levels at or above it. */
    static int level(Field f,double surface) {
        int[] levels=f.levels();
        if(surface>levels[levels.length-1]) return (int)Math.ceil(surface);
        if(surface<=levels[0]) return levels[0];
        int lo=0,hi=levels.length-1;
        while(lo<hi) {int mid=(lo+hi)>>>1;if(levels[mid]>=surface) hi=mid;else lo=mid+1;}
        return levels[lo];
    }

    /** The rule: dry silicic ground off channels and clear of the shore, not a salt flat, inside a basin's outline and on
     *  its floor. */
    public boolean claims(PlanetModel.Sample s,double blockX,double blockZ) {
        var f=nearest(blockX,blockZ);
        return f!=null&&cell(f,(int)Math.floor(blockX),(int)Math.floor(blockZ)).claimed();
    }
    public boolean claims(Field f,int x,int z) {return cell(f,x,z).claimed();}
    /** The model's ground at a column, rounded down: the height every chunk agrees on. */
    public int ground(int x,int z) {return model.column(x,z).top(model.config.seaLevel());}
    /** A column's top SOLID block: the sinter sheet's level, a cone's crest, or a pool's bed. */
    public int top(Field f,int x,int z) {return cell(f,x,z).top();}
    /** A column's water surface, or {@link Integer#MIN_VALUE} where it is dry: the level the POOL it belongs to settles
     *  at, which is the pool's own lowest sill, and not the terrace level of this one column. Dry where that level is
     *  not above this column's bed. */
    public int water(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(c.water()==Integer.MIN_VALUE) return Integer.MIN_VALUE;
        int settled=surface(f,x,z);
        return settled>c.top()?settled:Integer.MIN_VALUE;
    }
    public Cover cover(Field f,int x,int z) {return cell(f,x,z).cover();}
    public double t(Field f,int x,int z) {return cell(f,x,z).t();}
    /** The spring that owns a column, or -1. */
    public int geyser(Field f,int x,int z) {return cell(f,x,z).geyser();}
    /** The height of the topmost block at a column that can hold water beside it: a pool's own surface, and otherwise
     *  the solid top. A pool's {@link #top} is its BED, several blocks under its water, so a rule that asked neighbours
     *  for their tops found every interior pool column unheld by the pool beside it and laid almost no water at all —
     *  the block test caught two held blocks in a window with a dozen pools in it, where the report, which never asked,
     *  drew them all. Every holding test reads this. */
    public int rim(Field f,int x,int z) {
        int held=water(f,x,z);
        return held!=Integer.MIN_VALUE?held:cell(f,x,z).top();
    }
    /** Water actually held: a pool column the pool's settled surface stands above. Held by construction wherever it is
     *  laid, in whatever order chunks decorate, because the surface is a property of the whole pool and not of the
     *  column; a pool that straddles a terrace drains to the low side and leaves the high side a dry crater, which is
     *  what a spring that has cut through its own rim is. */
    public boolean pool(Field f,int x,int z) {
        return cell(f,x,z).cover()==Cover.POOL&&water(f,x,z)!=Integer.MIN_VALUE;
    }

    /** A column and the field that claimed it, for the pool surfaces remembered below. */
    private record Where(long field,int x,int z) {}
    private final java.util.concurrent.ConcurrentHashMap<Where,Integer> surfaces=new java.util.concurrent.ConcurrentHashMap<>();
    /** No pool of a spring is anywhere near this wide; the bound is here so a chain of pools run together along a runoff
     *  can never walk a whole basin, and the fall-back is the column's own level, which is what the old rule used. */
    private static final int POOL_MAX=4096;

    /** THE LEVEL A POOL SETTLES AT: its lowest sill, and one level for the whole connected body of water.
     *
     *  The rule used to be asked of a column, and answered from the column's own terrace level and its four neighbours'
     *  reported levels. That believed a neighbour's water even where the neighbour would be left DRY, and the block
     *  tests found what came of it: a pool at one terrace standing its water against the open crater of the pool at the
     *  next, and, when the block rule was taught to refuse that, the refusal walking outward one column per run. Water
     *  does not work a column at a time. A connected body of it has ONE surface, and that surface is the lowest thing
     *  round its edge -- so the pool is flooded once, as a whole: every column of it is filled to the same height, or
     *  left dry where its bed stands above that height, and every column round it is solid at that height by
     *  construction. Nothing downstream has to guess, and no order of chunks can change it. */
    private int surface(Field f,int x,int z) {
        var key=new Where(f.seed(),x,z);
        var known=surfaces.get(key);
        if(known!=null) return known;
        var body=new ArrayList<Where>();
        var seen=new java.util.HashSet<Where>();
        var queue=new java.util.ArrayDeque<Where>();
        queue.add(key);seen.add(key);
        int settled=Integer.MAX_VALUE;
        while(!queue.isEmpty()) {
            var at=queue.poll();
            var c=cell(f,at.x(),at.z());
            body.add(at);
            settled=Math.min(settled,c.water());
            if(body.size()>POOL_MAX) return cell(f,x,z).water();
            for(int[] step:SIDES) {
                var next=new Where(f.seed(),at.x()+step[0],at.z()+step[1]);
                if(!seen.add(next)) continue;
                var n=cell(f,next.x(),next.z());
                // The sill: what anything that is not this water presents to it. A column's top is solid to that height
                // whatever it is -- raised sinter, a cone, the skin laid on the ground, or the ground itself.
                if(n.cover()!=Cover.POOL||n.water()==Integer.MIN_VALUE) {settled=Math.min(settled,n.top());continue;}
                queue.add(next);
            }
        }
        if(surfaces.size()>1<<18) surfaces.clear();
        for(var at:body) surfaces.put(at,settled);
        return settled;
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    /** A sinter column with a lower neighbour: the lip of a terrace, which the report counts and no code places. */
    public boolean step(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(!c.claimed()||c.cover()==Cover.POOL) return false;
        int top=c.top();
        return top(f,x+1,z)<top||top(f,x-1,z)<top||top(f,x,z+1)<top||top(f,x,z-1)<top;
    }

    // ---- VO-22: fumarole fields, mud pots and hot ground, laid over the basin's plain sinter ----

    /** VO-22. What the fumarole layer makes of one column: nothing, or one of the BINDING BLOCK MAP's hot-ground blocks.
     *  Only a column whose basin cover is the plain sinter sheet ever answers anything but NONE, so a pool, a cone, a
     *  vent, the bands round a pool and the skin at the outline are never overwritten. */
    public enum Hot {
        NONE,
        /** The mouth of a fumarole: vanilla magma_block, the one hot block here that burns. */
        MAGMA,
        /** The crust round a rich vent: vanilla potent_sulfur. */
        POTENT_SULFUR,
        /** The sulfur round a vent and the sulfur patches in its hot ground: vanilla sulfur. */
        SULFUR,
        /** Bleached clay ground, within {@link #HOT_RADIUS_MAX} of a vent: vanilla white, plain, yellow and orange terracotta. */
        WHITE, PLAIN, YELLOW, ORANGE,
        /** The silica-sinter apron beyond the hot ground, and the lip of a mud pot: vanilla calcite. */
        CALCITE,
        /** A mud pot: vanilla mud, and in its middle the bubbling grey mud of the mud volcano family. */
        MUD, MUD_BUBBLING;
        public boolean terracotta() {return this==WHITE||this==PLAIN||this==YELLOW||this==ORANGE;}
        public boolean crust() {return this==SULFUR||this==POTENT_SULFUR;}
    }
    /** The greatest distance from a vent's middle at which terracotta hot ground lies, in blocks. */
    public static final double HOT_RADIUS_MAX=3.0;
    /** One fumarole: the column of its middle, the radius of its magma mouth, of its hot ground (never over
     *  {@link #HOT_RADIUS_MAX}) and of the calcite apron round that, whether it is a rich vent, and its seed. */
    public record Vent(int x,int z,double mouth,double hot,double apron,boolean rich,long seed) {
        public double cx() {return x+.5;}
        public double cz() {return z+.5;}
    }
    /** One mud pot: the column of its middle, its radius, its seed. */
    public record Pot(int x,int z,double radius,long seed) {
        public double cx() {return x+.5;}
        public double cz() {return z+.5;}
    }
    private record Sites(List<Vent> vents,List<Pot> pots) {}
    private final java.util.concurrent.ConcurrentHashMap<Long,Sites> sites=new java.util.concurrent.ConcurrentHashMap<>();
    /** Blocks between lattice cells and the share of cells that hold a site: jittered over the whole cell and thinned, so the
     *  vents stand where the hash says and never on a grid. */
    private static final int VENT_CELL=9,POT_CELL=11;
    private static final double VENT_SHARE=.72,POT_SHARE=.8;
    /** Closest two vents may stand, and the clearance a pot keeps from every vent's apron. */
    private static final double VENT_GAP=6,POT_GAP=6,POT_CLEAR=2;

    /** The fumarole vents of a basin: on plain sinter only, jittered, and never on a lattice. */
    public List<Vent> vents(Field f) {return sites(f).vents();}
    /** The mud pots of a basin. */
    public List<Pot> pots(Field f) {return sites(f).pots();}
    private Sites sites(Field f) {return sites.computeIfAbsent(f.seed(),k->findSites(f));}

    /** A site needs plain sinter under it and in the four columns beside it, so a vent is never half on a pool's band. */
    private boolean plainAround(Field f,int x,int z) {
        for(int[] d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}}) {
            var c=cell(f,x+d[0],z+d[1]);
            if(!c.claimed()||c.cover()!=Cover.SINTER) return false;
        }
        return t(f,(double)x,(double)z)<=EDGE;
    }
    /** A pot's footprint is mostly plain sinter on one terrace: within {@code reach} of its middle at least six columns in ten
     *  are plain sinter and the tops of those differ by at most one block, so a pot straddling a terrace step never stands a
     *  pillar of mud over a ledge. */
    private boolean levelAround(Field f,int x,int z,int reach) {
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE,plain=0,all=0;
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            if(dx*dx+dz*dz>reach*reach) continue;
            all++;
            var c=cell(f,x+dx,z+dz);
            if(!c.claimed()||c.cover()!=Cover.SINTER) continue;
            plain++;lo=Math.min(lo,c.top());hi=Math.max(hi,c.top());
        }
        return plain*10>=all*6&&hi-lo<=1;
    }
    private Sites findSites(Field f) {
        var vents=new ArrayList<Vent>();var pots=new ArrayList<Pot>();
        int minX=(int)Math.floor(f.minX()),maxX=(int)Math.ceil(f.maxX()),minZ=(int)Math.floor(f.minZ()),maxZ=(int)Math.ceil(f.maxZ());
        // Pots first, vents then keep clear of them: a pot is the rarer of the two.
        for(int cz=Math.floorDiv(minZ,POT_CELL);cz<=Math.floorDiv(maxZ,POT_CELL);cz++) for(int cx=Math.floorDiv(minX,POT_CELL);cx<=Math.floorDiv(maxX,POT_CELL);cx++) {
            long h=Noise.mix(f.seed()^0x3D91C7E5L^(cx*0x9E3779B97F4A7C15L)^(cz*0x632BE59BD9B4E019L));
            if(Noise.unit(h)>=POT_SHARE) continue;
            int x=cx*POT_CELL+(int)(Noise.unit(h+1)*POT_CELL),z=cz*POT_CELL+(int)(Noise.unit(h+2)*POT_CELL);
            if(x<minX||x>maxX||z<minZ||z>maxZ||!plainAround(f,x,z)) continue;
            boolean close=false;
            for(var p:pots) if(Math.hypot(p.x()-x,p.z()-z)<POT_GAP) {close=true;break;}
            if(close) continue;
            double radius=1.7+1.3*Noise.unit(h+3);
            if(!levelAround(f,x,z,(int)Math.ceil(radius*1.1))) continue;
            pots.add(new Pot(x,z,radius,Noise.mix(h+4)));
        }
        for(int cz=Math.floorDiv(minZ,VENT_CELL);cz<=Math.floorDiv(maxZ,VENT_CELL);cz++) for(int cx=Math.floorDiv(minX,VENT_CELL);cx<=Math.floorDiv(maxX,VENT_CELL);cx++) {
            long h=Noise.mix(f.seed()^0x7E2F1A5BL^(cx*0x9E3779B97F4A7C15L)^(cz*0x632BE59BD9B4E019L));
            if(Noise.unit(h)>=VENT_SHARE) continue;
            int x=cx*VENT_CELL+(int)(Noise.unit(h+1)*VENT_CELL),z=cz*VENT_CELL+(int)(Noise.unit(h+2)*VENT_CELL);
            if(x<minX||x>maxX||z<minZ||z>maxZ||!plainAround(f,x,z)) continue;
            double hot=2.6+.4*Noise.unit(h+3),apron=hot+2+2*Noise.unit(h+5);
            boolean close=false;
            for(var v:vents) if(Math.hypot(v.x()-x,v.z()-z)<VENT_GAP) {close=true;break;}
            for(var p:pots) if(Math.hypot(p.x()-x,p.z()-z)<=apron+p.radius()*1.3+POT_CLEAR) {close=true;break;}
            if(close) continue;
            vents.add(new Vent(x,z,.75+.45*Noise.unit(h+4),hot,apron,Noise.unit(h+6)<.4,Noise.mix(h+7)));
        }
        return new Sites(List.copyOf(vents),List.copyOf(pots));
    }

    /** VO-22. The hot ground of one column of a basin. A pure function of the model: whichever chunk builds the column, it
     *  gets the same answer. Order of the rings from a vent's middle: the magma mouth, a ring of sulfur (potent sulfur at a
     *  rich vent), bleached clay ground with sulfur patches out to the vent's own hot radius, then patchy calcite. A mud
     *  pot is vanilla mud with a bubbling middle and a lip of calcite. */
    public Hot hot(Field f,int x,int z) {
        var c=cell(f,x,z);
        if(!c.claimed()||c.cover()!=Cover.SINTER) return Hot.NONE;
        var s=sites(f);
        double px=x+.5,pz=z+.5;
        for(var v:s.vents()) {
            double dx=px-v.cx(),dz=pz-v.cz();
            if(Math.abs(dx)>v.apron()||Math.abs(dz)>v.apron()) continue;
            double d=Math.hypot(dx,dz);
            if(d>v.apron()) continue;
            if(d<=v.mouth()) return Hot.MAGMA;
            double ring=v.mouth()+.45+.55*(.5+.5*Noise.value(v.seed()^0x75L,px/2.4,0,pz/2.4));
            if(d<=ring) return v.rich()&&d<=v.mouth()+1.0?Hot.POTENT_SULFUR:Hot.SULFUR;
            if(d<=v.hot()) {
                if(Noise.value(v.seed()^0x78L,px/2.1,0,pz/2.1)>.6) return Hot.SULFUR;
                double n=Noise.value(v.seed()^0x77L,px/3.4,0,pz/3.4);
                if(n<-.2||d<ring+.5&&n<.1) return Hot.WHITE;
                if(n>.4) return Hot.YELLOW;
                if(n>.15) return Hot.ORANGE;
                return Hot.PLAIN;
            }
            // The apron thins outward: the further from the hot ground, the higher the bar its patch noise must clear.
            double out=(d-v.hot())/Math.max(.5,v.apron()-v.hot());
            if(Noise.value(v.seed()^0x79L,px/2.8,0,pz/2.8)>-.25+.9*out) return Hot.CALCITE;
        }
        for(var p:s.pots()) {
            double dx=px-p.cx(),dz=pz-p.cz();
            if(Math.abs(dx)>p.radius()*1.3+1.3||Math.abs(dz)>p.radius()*1.3+1.3) continue;
            double dw=Math.hypot(dx,dz)*(1+.22*Noise.value(p.seed()^0x51L,px/2.7,0,pz/2.7));
            if(dw<=p.radius()) return dw<=.5*p.radius()?Hot.MUD_BUBBLING:Hot.MUD;
            if(dw<=p.radius()+1.2&&Noise.value(p.seed()^0x52L,px/1.9,0,pz/1.9)>-.35) return Hot.CALCITE;
        }
        return Hot.NONE;
    }
    /** VO-22. The share of sulfur columns of the hot ground that carry a pointed sulfur spike: about one in five, so they
     *  stand about the mouth in ones and twos and never in a lawn. */
    public static final double SPIKE_SHARE=.2;
    /** VO-22. Whether a sulfur column of the hot ground carries a pointed sulfur spike standing on it. */
    public boolean spike(Field f,int x,int z) {
        return hot(f,x,z).crust()&&Noise.unit(Noise.mix(f.seed()^0x5B1CE5L^(x*0x9E3779B97F4A7C15L)^(z*0x632BE59BD9B4E019L)))<SPIKE_SHARE;
    }

}
