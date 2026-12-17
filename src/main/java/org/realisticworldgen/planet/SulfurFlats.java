package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** R205. Sulfur and acid flats: the Danakil Depression's Dallol field, where geothermal heat rises under an arid basin
 *  and its hot, acid brine breaks out across the salt.
 *
 *  Two of the model's own fields make one, and neither alone does. The ARID BASIN is the salt flat's: evaporite ground
 *  that ponds, in air dry enough to take the water back, dry and off-channel today ({@link SubBiomes#saltFlat}). The HEAT
 *  is the ground under it: a basin lying in or beside a volcanic or hydrothermal province (the fumarole field's own
 *  ground, {@link Geology.Province#VOLCANIC} and {@link Geology.Province#CINNABAR}), on a continental rift (a divergent
 *  plate boundary, Afar's own setting), over a hotspot plume, or in a pull-apart on a young transform (the Salton
 *  Trough). And of the hot basins, only those in a district that is venting at all, read from the same district field
 *  {@link Fumaroles} reads, since most volcanic country is quiet.
 *
 *  So a sulfur flat is a FIELD in a basin, not the whole basin: the hydrothermal system breaks out over a few hundred
 *  metres around where the heat rises, and the rest of the basin floor stays salt flat, which is Danakil's picture:
 *  salt plain on every side of Dallol. Sited per basin at the hottest venting cell whose ground really is dry salt flat,
 *  sized by how hot it is, and shaped by a lobed outline and a ragged edge so it interfingers with the salt around it
 *  rather than stopping at a circle.
 *
 *  Not terrain. The basin is already the low ground the evaporite class says it is; this reads finished columns, so it
 *  is built lazily by the model ({@link PlanetModel#sulfurFlats}) the first time the biome source or the decoration
 *  asks, and never by the sampler. */
public final class SulfurFlats {
    /** Heat a basin cell must carry, after the blur, to hold a field. Measured on seed 847: at .5, of the arid basin cells
     *  17% are hot on SMALL, 30% on MEDIUM, 39% on LARGE, 29% on VERY_LARGE, 6% on WRAPPED and 35% on CUBE. */
    static final double HEAT_BAR=.5;
    /** The district field a basin cell must reach to vent: the venting half of the field. {@link Fumaroles} holds a crust
     *  on the rock itself to .45, the core of a district; a basin gathers the hot water of the district's whole flank, and
     *  at .45 SMALL and CUBE held no field at all and VERY_LARGE two. */
    static final double DISTRICT_BAR=0;
    /** A transform's heat before its crust ages: a pull-apart is hot while it is young, and cold crust sliding past cold
     *  crust has no heat engine. Divergent rifts and magmatic ground count fully whatever the plates' age. */
    static final double TRANSFORM_HEAT=.7,COLD_AGE=.8,AGE_FADE=.3;
    /** Hotspot swell, in the model's potential units, that counts as a plume's full heat. */
    static final double PLUME_RISE=60;
    /** Field radius bounds in blocks, before the outline and edge wander. Dallol's field is a kilometre or two across. */
    static final double FIELD_MIN=28,FIELD_MAX=120;
    /** The most of the dry floor's own radius a field may take. */
    static final double FLOOR_SHARE=.55;
    /** How far the ragged edge and lobes can carry the field past its radius, as a factor: the reach of every query. */
    static final double REACH=1.45;
    /** Coarse cells between two fields in one basin. */
    static final double SPACING_CELLS=3;
    private static final long SALT=0x5D1F0A11L;

    /** What heats a field's basin. */
    public enum Source {MAGMATIC,RIFT,TRANSFORM,PLUME}
    /** One sulfur field: its centre on the face grid, its radius in blocks, the heat and district it was sited on, and
     *  its vents ({@link SulfurDressing}). {@code level} is the basin floor's height at the centre. */
    public record Field(int id,int lake,int face,double gx,double gz,double x,double z,double radius,double heat,double district,
                        Source source,double level,long seed,List<SulfurDressing.Vent> vents) {}

    private final PlanetModel model;
    private final List<Field> fields;
    private final BitSet fieldCells;
    private final String census;

    public static SulfurFlats of(PlanetModel model) {return model.sulfurFlats();}

    SulfurFlats(PlanetModel model) {
        this.model=model;var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        int basinCells=0;
        var groups=new TreeMap<Integer,List<double[]>>();// lake -> {cell, heat, district, source}
        var heatCache=new HashMap<Integer,double[]>();
        int hot=0;
        for(int i=0;i<grid.count;i++) {
            if(model.sediment(i)!=Sediment.EVAPORITE.ordinal()||model.height(i)<=sea+1) continue;
            basinCells++;
            double[] h=heat(model,i,heatCache);
            if(h[0]<HEAT_BAR) continue;
            hot++;
            double district=model.fumaroles.district(grid.face(i),grid.u(i),grid.v(i));
            if(district<DISTRICT_BAR) continue;
            int lake=model.lakes.lake(i);
            groups.computeIfAbsent(lake>=0?lake:-1-i,k->new ArrayList<>()).add(new double[]{i,h[0],district,h[1]});
        }
        var found=new ArrayList<Field>();int flooded=0,edge=0,venting=0,perched=0;
        var soda=SodaLakes.of(model);
        for(var group:groups.entrySet()) {
            var cells=group.getValue();venting+=cells.size();
            cells.sort((a,b)->a[1]*(a[2]+.5)!=b[1]*(b[2]+.5)?Double.compare(b[1]*(b[2]+.5),a[1]*(a[2]+.5)):Double.compare(a[0],b[0]));
            int allowed=1+cells.size()/12,placed=0;boolean wet=false,cut=false,high=false;
            var sites=new ArrayList<Field>();
            for(double[] c:cells) {
                if(placed>=Math.min(3,allowed)) break;
                int cell=(int)c[0];
                boolean near=false;
                for(var f:sites) if(f.face()==grid.face(cell)&&Math.hypot(f.gx()-grid.x(cell),f.gz()-grid.z(cell))<SPACING_CELLS) near=true;
                if(near) continue;
                long seed=Noise.mix(model.seed^SALT^cell*0x9E3779B97F4A7C15L);
                double[] centre=dryFloor(cell,soda);
                if(centre==null) {wet=true;continue;}
                // As hot as the heat makes it, but no more than part of the dry floor it breaks out on, so salt flat is left
                // round it: a small basin holds a small field.
                double floor=Math.sqrt(centre[2]/Math.PI)*FLOOR_SHARE;
                double radius=Math.max(FIELD_MIN,Math.min(floor,(FIELD_MIN+(FIELD_MAX-FIELD_MIN)*Noise.clamp((c[1]-HEAT_BAR)/(1-HEAT_BAR),0,1))
                        *(.8+.4*Noise.unit(seed^1))));
                var p=grid.facePoint(centre[0],centre[1]);
                double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                double margin=(radius*REACH+SulfurDressing.VENT_MAX+8)/cw+1;
                if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {cut=true;continue;}
                var column=model.column((int)Math.floor(centre[0]),(int)Math.floor(centre[1]));
                // Two basins' hot cells can pick the same stretch of floor; the first field sited there keeps it.
                boolean overlaps=false;
                for(var f:found) if(f.face()==p.face()&&Math.hypot(f.x()-centre[0],f.z()-centre[1])<(f.radius()+radius)*REACH+16) overlaps=true;
                for(var f:sites) if(f.face()==p.face()&&Math.hypot(f.x()-centre[0],f.z()-centre[1])<(f.radius()+radius)*REACH+16) overlaps=true;
                if(overlaps) continue;
                // In a hot basin BELOW the land round it: a dry floor perched above the ground a few hundred blocks out is a
                // bench on a slope, not a basin a player looks down into, however the coarse cells pond.
                if(column.height()>=surroundings(centre[0],centre[1],radius)) {high=true;continue;}
                int id=found.size()+sites.size();
                var vents=SulfurDressing.vents(model,id,centre[0],centre[1],radius,seed);
                sites.add(new Field(id,group.getKey(),p.face(),gx,gz,centre[0],centre[1],radius,c[1],c[2],Source.values()[(int)c[3]],
                        column.height(),seed,vents));
                placed++;
            }
            found.addAll(sites);
            if(placed==0) {if(cut) edge++;else if(high) perched++;else if(wet) flooded++;}
        }
        fields=List.copyOf(found);
        fieldCells=new BitSet(grid.count);
        for(var f:fields) {
            int centre=grid.index(f.face(),(int)Math.round(f.gx()),(int)Math.round(f.gz()));
            int ring=(int)Math.ceil((f.radius()*REACH+SulfurDressing.VENT_MAX)/cw)+1;
            for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) fieldCells.set(grid.neighbor(centre,dx,dz));
        }
        var sources=new int[Source.values().length];
        for(var f:fields) sources[f.source().ordinal()]++;
        census=String.format(Locale.ROOT,"%d sulfur fields in %d basins: %d arid basin cells, %d over geothermal heat, %d of those venting; "
                        +"heated by magmatic ground %d, rift %d, transform %d, plume %d; of the venting basins without one, %d hold no dry salt flat to break out on, "
                        +"%d have their dry floor no lower than the land round it, %d lie too near a face edge",
                fields.size(),fields.stream().mapToInt(Field::lake).distinct().count(),basinCells,hot,venting,
                sources[0],sources[1],sources[2],sources[3],flooded,perched,edge);
    }

    /** Geothermal heat at a basin cell and what carries most of it: each cell's own heat blurred over two cells, since a
     *  basin on a volcanic range's flank or a rift's shoulder is still warm, and a heat source that stepped at a cell edge
     *  would print that edge into the field. R206's travertine terraces read the same heat ({@link TravertineTerraces}),
     *  where the blur matters more still: a carbonate cell is never itself volcanic ground, so its heat is its neighbours'. */
    static double[] heat(PlanetModel model,int cell,Map<Integer,double[]> cache) {
        var grid=model.grid;double sum=0,weight=0;double[] by=new double[Source.values().length];
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int at=grid.neighbor(cell,dx,dz);
            double[] raw=cache.computeIfAbsent(at,c->raw(model,c));
            double k=Math.exp(-(dx*dx+dz*dz)/2.5);
            weight+=k;
            for(int s=0;s<by.length;s++) by[s]+=k*raw[s];
        }
        int best=0;
        for(int s=0;s<by.length;s++) {if(by[s]>by[best]) best=s;}
        for(int s=0;s<by.length;s++) sum=Math.max(sum,by[s]);
        return new double[]{sum/weight,best};
    }
    /** The median height of the dry land on three rings round a field, from just past its edge to a few hundred blocks
     *  out: the ground a player standing in the field sees round the basin. */
    public double surroundings(double x,double z,double radius) {
        int sea=model.config.seaLevel();var heights=new ArrayList<Double>();
        for(double r:new double[]{radius*1.5+48,radius*1.5+128,radius*1.5+256}) for(int a=0;a<32;a++) {
            var s=model.column((int)Math.floor(x+r*Math.cos(a*Math.PI/16)),(int)Math.floor(z+r*Math.sin(a*Math.PI/16)));
            if(!Double.isFinite(s.water())&&s.height()>sea) heights.add(s.height());
        }
        if(heights.isEmpty()) return Double.POSITIVE_INFINITY;
        java.util.Collections.sort(heights);
        return heights.get(heights.size()/2);
    }
    /** A cell's own heat by source, 0 to 1. */
    private static double[] raw(PlanetModel model,int cell) {
        var grid=model.grid;double[] by=new double[Source.values().length];
        var province=model.geology.province(cell);
        if(province==Geology.Province.VOLCANIC||province==Geology.Province.CINNABAR) by[Source.MAGMATIC.ordinal()]=1;
        int boundary=model.boundary(cell);
        if(boundary==PlateSystem.Boundary.DIVERGENT.ordinal()) by[Source.RIFT.ordinal()]=1;
        if(boundary==PlateSystem.Boundary.TRANSFORM.ordinal())
            by[Source.TRANSFORM.ordinal()]=TRANSFORM_HEAT*Noise.smooth(Noise.clamp((COLD_AGE-model.age(cell))/AGE_FADE,0,1));
        by[Source.PLUME.ordinal()]=Noise.clamp(model.tectonics.hotspotRise(grid.face(cell),grid.u(cell),grid.v(cell))/PLUME_RISE,0,1);
        return by;
    }
    /** The middle of a cell's dry salt flat floor, in blocks: the salt flat column on a lattice over the cell with the
     *  most salt flat round it, or null where the cell's ground holds too little of it to break out on. */
    private double[] dryFloor(int cell,SodaLakes soda) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        int side=17;
        boolean[] flat=new boolean[side*side];double[][] at=new double[side*side][];int count=0;
        for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
            // Over the cell and the ring round it, each lattice point through the grid's own block mapping, since a cube
            // face's block axes need not run with its grid.
            double[] b=grid.block(grid.face(cell),grid.x(cell)-1.5+3.0*i/(side-1),grid.z(cell)-1.5+3.0*j/(side-1));
            at[j*side+i]=b;
            var s=model.column((int)Math.floor(b[0]),(int)Math.floor(b[1]));
            if(SubBiomes.saltFlat(s,sea)&&!soda.claims(s,b[0],b[1])) {flat[j*side+i]=true;count++;}
        }
        if(count<3) return null;
        int best=-1,bestScore=-1;
        for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
            if(!flat[j*side+i]) continue;
            int score=0;
            for(int dj=-3;dj<=3;dj++) for(int di=-3;di<=3;di++) {
                int a=i+di,b=j+dj;
                if(a>=0&&b>=0&&a<side&&b<side&&flat[b*side+a]) score++;
            }
            score=score*100-(Math.abs(i-side/2)+Math.abs(j-side/2));
            if(score>bestScore) {bestScore=score;best=j*side+i;}
        }
        double cellArea=Math.pow(3*model.config.cellWidth()/(side-1),2);
        return new double[]{Math.floor(at[best][0])+.5,Math.floor(at[best][1])+.5,count*cellArea};
    }

    public List<Field> fields() {return fields;}
    public String census() {return census;}

    /** How far out in its field a column stands, as a share of the field's lobed, ragged outline along that bearing, or
     *  +infinity off every field. A column is in a field under 1. */
    public double t(double blockX,double blockZ) {
        var field=nearest(blockX,blockZ);
        return field==null?Double.POSITIVE_INFINITY:t(field,blockX,blockZ);
    }
    /** The field whose outline this column is furthest inside, or null where none reaches. */
    public Field nearest(double blockX,double blockZ) {
        if(fields.isEmpty()||!fieldCells.get(model.grid.cellAt(blockX,blockZ))) return null;
        Field best=null;double least=Double.POSITIVE_INFINITY;
        for(var f:fields) {
            double d=Math.hypot(blockX-f.x(),blockZ-f.z());
            if(d>f.radius()*REACH) continue;
            double t=t(f,blockX,blockZ);
            if(t<least) {least=t;best=f;}
        }
        return best;
    }
    /** A field's outline: two broad lobe sizes read round the centre from unrelated places in the noise (one alone reads
     *  as a rounded square or a flower, as the soda lake cones found), and a ragged edge at a few blocks, so the salt and
     *  the sulfur interfinger along it. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.18*Noise.value(f.seed()^0x21L,1.4*cx+7,0,1.4*cz+7)+.12*Noise.value(f.seed()^0x22L,2.7*cz+19,0,2.7*cx+23)
                +.07*Noise.value(f.seed()^0x23L,5.1*cx+3,0,5.1*cz+3);
        double ragged=.1*Noise.value(f.seed()^0x24L,blockX/9,0,blockZ/9)+.05*Noise.value(f.seed()^0x25L,blockX/3.5,0,blockZ/3.5);
        return r/(f.radius()*lobes)+ragged;
    }
    /** The sulfur flat's rule: an arid basin's dry salt flat floor inside a field, where a soda lake's shore or cone does
     *  not claim it first. The salt flat gives way to it ({@link SubBiomes#saltFlat(PlanetModel, PlanetModel.Sample, double, double)}). */
    public boolean claims(PlanetModel.Sample s,double blockX,double blockZ) {
        if(fields.isEmpty()||!SubBiomes.saltFlat(s,model.config.seaLevel())) return false;
        if(!(t(blockX,blockZ)<=1)) return false;
        return !SodaLakes.of(model).claims(s,blockX,blockZ);
    }
}
