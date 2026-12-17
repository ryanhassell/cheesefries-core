package org.realisticworldgen.planet;

import java.util.*;

/** R216. Hydrothermal vent fields: the black smokers of the mid-ocean ridges. The Main Endeavour field on the Juan de Fuca
 *  Ridge, TAG and Snake Pit on the Mid-Atlantic Ridge, the vents at 9 degrees north on the East Pacific Rise.
 *
 *  THE CAUSE. Sea water sinks through the young, fissured crust at a spreading axis, is heated to three or four hundred
 *  degrees over the magma lens a kilometre or two down, leaches metals and sulfur from the basalt, and comes back up the
 *  fissures that the spreading keeps opening. Where it meets cold sea water its sulfides precipitate at once, as black
 *  smoke, and the smoke builds the chimney it pours from. So a vent field needs, one clause each, fields the model already
 *  has:
 *  <ul>
 *  <li>a SPREADING AXIS: {@link OceanFloor#spreadingAxis}, the medial line of the young oceanic crust at a divergent plate
 *      boundary ({@link PlateSystem.Boundary#DIVERGENT}), whose widened trough is the rift valley the ocean floor model
 *      cuts, and a field stands only in that province or on the ridge swell round it;</li>
 *  <li>HEAT, which is the axis's youth: a young, fast-spreading ridge sits over a shallow magma supply and vents often, an
 *      old slow belt seldom. The axis weight is youth already, so a field is drawn in proportion to it and none where the
 *      belt is too old ({@link #ACTIVE});</li>
 *  <li>DEPTH: the fluid only stays liquid at chimney-building temperatures under the pressure of deep water, and a vent on
 *      a shallow ridge boils and seeps instead of smoking. On this planet's vertical scale that is forty metres or more of
 *      water ({@link #DEPTH_MIN}), which leaves the shallow rift seas between young continents without black smokers.</li>
 *  </ul>
 *  Real fields are neither on a spacing nor everywhere along an axis: they cluster where the magma supply of a ridge segment
 *  is strongest, a few kilometres apart on a fast ridge and a hundred on a slow one. So the axis cells are joined into
 *  segments, each segment is given fields in proportion to its heat-weighted length ({@link #RATE}), and the fields fall
 *  on cells drawn by that heat and by a magma supply field along the ridge, kept a least distance apart ({@link #GAP}), so
 *  the gaps between them are irregular and they gather where the supply is high.
 *
 *  THE FIELD. A field is a stretch of the axial valley floor tens to a couple of hundred metres long, elongated along the
 *  axis because its fluid rises through the axis's own fissures. Its floor is fresh pillow basalt. Its vents are edifices
 *  strung along one to three fissures and bunched round one to three hot spots, so they neither line up nor spread evenly;
 *  each edifice is a sulfide mound of broken chimney rubble with chimneys rising from it. The hottest edifices are ACTIVE
 *  (black smokers pouring smoke), cooler ones WANING (diffuse shimmering flow, the life's favourite water), the coolest at
 *  the fringe EXTINCT (grey, broken stubs). Chimney heights are drawn from a heavy tail: most are a block or a few, a few
 *  are tall spires, and the hottest edifice of the field grows the tallest. Tall chimneys carry flanges (the ledges hot
 *  fluid pools under), some active ones end in a beehive, and some branch into a candelabra of smaller spires.
 *
 *  ROUND EACH EDIFICE lies the rock it sheds: pieces of fallen chimney -- sulfide, blackstone, and grey leached tuff off a
 *  dead one -- and the field's own pillow basalt, in heaps a block or two high, thick near the mound and thinning out,
 *  heavier on one side than the other ({@link #debris}). THE LIFE is chemistry, not sunlight: tube worms in bushes where
 *  the warm water seeps out closest to the active and waning edifices. (The white bacterial mats that lay over the warm
 *  ground were removed, as asked for from play: "remove the bacteria mats because they're lowkey nasty. Just put some rock
 *  near them.")
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns. The decoration builds the field
 *  after the surface pass; the biome source, the report and the census read the same lists. Built lazily
 *  ({@link PlanetModel#hydrothermalVents}) from finished columns. */
public final class HydrothermalVents {
    /** Spreading-axis weight (the belt's youth) below which a ridge is too old to vent, and at which it vents fully. */
    public static final double ACTIVE=.3,FULL=.8;
    /** The least water over a field's floor, in metres. Shallower, the fluid boils instead of building chimneys. */
    public static final double DEPTH_MIN=40;
    /** Fields per kilometre of fully hot, deep axis. The Endeavour segment holds five major fields in fifteen kilometres. */
    static final double RATE=1.0;
    /** The least distance between two fields' centres, in blocks. */
    static final double GAP=260;
    /** The least water left over the tallest crown, in blocks. */
    public static final int WATER_OVER=8;
    /** The most relief the floor may have under a field's footprint, in metres: a field stands on the valley floor, not on
     *  its wall. */
    static final double STEEP=18;
    /** The tallest chimney, in blocks from its foot. Godzilla, on the Endeavour segment, stood 45 m before it fell. */
    public static final int TALLEST=30;
    /** Stem lean in blocks per block of height, and the wander about it, both small: a chimney is built by rising fluid. */
    static final double LEAN=.1,WANDER=.35;
    private static final long SALT=0x7E47F1E1DL;
    private static final int BIN=32;

    public enum Activity {ACTIVE,WANING,EXTINCT}
    /** What the floor of a column is laid with. */
    public enum Ground {KEEP,BASALT,BLACKSTONE,RUBBLE}
    /** The rock or life at one block. */
    public enum Rock {SULFIDE,VENT,BLACKSTONE,BASALT,TUFF,GYPSUM,WORMS}

    /** A ledge round a chimney, one block thick, at {@code y}, over an arc {@code span} wide about {@code bearing}. */
    public record Flange(int y,double bearing,double span,double reach,long seed) {}
    /** A candelabra arm: it leaves the stem at {@code from}, bends out {@code out} blocks along {@code bearing} over
     *  {@code rise} blocks of height and climbs to {@code top}. */
    public record Branch(int from,int top,double bearing,double out,double rise,double radius,long seed) {}

    public static final class Chimney {
        public final int id,edifice,field,base,top,cap;
        public final double x,z,radius,leanX,leanZ,extent;
        public final long seed;
        public final Activity activity;
        public final List<Flange> flanges;
        public final List<Branch> branches;
        Chimney(int id,int edifice,int field,double x,double z,int base,int top,double radius,Activity activity,int cap,
                List<Flange> flanges,List<Branch> branches,long seed) {
            this.id=id;this.edifice=edifice;this.field=field;this.x=x;this.z=z;this.base=base;this.top=top;this.radius=radius;
            this.activity=activity;this.cap=cap;this.flanges=List.copyOf(flanges);this.branches=List.copyOf(branches);this.seed=seed;
            double lean=LEAN*Noise.unit(seed^0x1EA1L),angle=2*Math.PI*Noise.unit(seed^0x1EA2L);
            leanX=lean*Math.cos(angle);leanZ=lean*Math.sin(angle);
            double e=radius*1.5*1.25*1.22+.75+lean*(top-base+3)+WANDER;
            if(cap>0) e=Math.max(e,radius*2.3+.75+lean*(top-base+3)+WANDER);
            for(var f:flanges) e=Math.max(e,radius*1.9+f.reach()+1+lean*(top-base+3)+WANDER);
            for(var b:branches) e=Math.max(e,b.out()+b.radius()*1.3+1.5+lean*(b.from()-base+3)+WANDER);
            extent=e;
        }
        public int height() {return top-base;}
        public boolean smoker() {return activity==Activity.ACTIVE;}
    }

    public static final class Edifice {
        public final int id,field;
        public final double x,z,radius,height,vigor;
        public final Activity activity;
        public final long seed;
        final List<Chimney> chimneys=new ArrayList<>();
        private final double[] lobeAmp=new double[4],lobePhase=new double[4];
        Edifice(int id,int field,double x,double z,double radius,double height,double vigor,Activity activity,long seed) {
            this.id=id;this.field=field;this.x=x;this.z=z;this.radius=radius;this.height=height;this.vigor=vigor;this.activity=activity;this.seed=seed;
            for(int k=0;k<4;k++) {lobeAmp[k]=.16*(.35+.65*Noise.unit(seed^(0x10+k)))/(k+1);lobePhase[k]=2*Math.PI*Noise.unit(seed^(0x20+k));}
        }
        public List<Chimney> chimneys() {return Collections.unmodifiableList(chimneys);}
        /** The mound's outline radius at a bearing: lobed, never a circle. */
        double outline(double theta) {
            double o=1;
            for(int k=0;k<4;k++) o+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            return radius*o;
        }
        /** Height of the sulfide mound over the floor at a point, in blocks: a low lobed dome, rough on top. */
        public double mound(double px,double pz) {
            double dx=px-x,dz=pz-z,r=Math.hypot(dx,dz);
            if(r>=radius*1.5) return 0;
            double t=r/outline(Math.atan2(dz,dx));
            if(t>=1) return 0;
            double h=height*Math.pow(1-t*t,1.2)*(1+.3*Noise.value(seed^0x33L,px/3.3,0,pz/3.3));
            return Math.max(0,h);
        }
        /** How far the warm water round the edifice reaches beyond its mound: where the mats and worms live. */
        public double life() {return activity==Activity.EXTINCT?0:activity==Activity.ACTIVE?5+.35*radius:3+.2*radius;}
        public double reach() {return radius*1.5+life()+2;}
    }

    public static final class Field {
        public final int id,cell,face,floor,floorLow,segment;
        public final double x,z,fx,fz,length,width,depth,heat;
        public final long seed;
        final List<Edifice> edifices=new ArrayList<>();
        final List<Chimney> chimneys=new ArrayList<>();
        double reach;
        int crown;
        Field(int id,int segment,int cell,int face,double x,double z,double fx,double fz,double length,double width,double depth,double heat,int floor,int floorLow,long seed) {
            this.id=id;this.segment=segment;this.cell=cell;this.face=face;this.x=x;this.z=z;this.fx=fx;this.fz=fz;this.length=length;this.width=width;
            this.depth=depth;this.heat=heat;this.floor=floor;this.floorLow=floorLow;this.seed=seed;
        }
        /** The highest block any chimney of the field reaches. */
        public int crown() {return crown;}
        public List<Edifice> edifices() {return Collections.unmodifiableList(edifices);}
        public List<Chimney> chimneys() {return Collections.unmodifiableList(chimneys);}
        public double reach() {return reach;}
        /** How far out in the field's floor outline a point lies: under 1 inside the fresh lava floor, ragged at the edge. */
        public double outline(int px,int pz) {
            double dx=px+.5-x,dz=pz+.5-z,along=dx*fx+dz*fz,across=-dx*fz+dz*fx;
            return Math.hypot(along/(length/2+10),across/(width/2+8))+.2*SulfurDressing.blob(seed^0xF1E1DL,px,pz,17)+.12*SulfurDressing.blob(seed^0xF1E2DL,px,pz,6);
        }
    }

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int segments,hotSegments,candidateCells;
    private final String census;

    public static HydrothermalVents of(PlanetModel model) {return model.hydrothermalVents();}

    HydrothermalVents(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        double cw=config.cellWidth();
        // 1. Venting potential per coarse cell: the axis's heat, on deep water, in the ridge's own provinces.
        float[] potential=new float[grid.count];int cells=0;
        for(int i=0;i<grid.count;i++) {potential[i]=(float)potential(model,i);if(potential[i]>0) cells++;}
        candidateCells=cells;
        // 2. Ridge segments: connected runs of venting axis.
        int[] segment=new int[grid.count];Arrays.fill(segment,-1);
        var segmentCells=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0||segment[i]>=0) continue;
            int id=segmentCells.size(),head=0,tail=0;queue[tail++]=i;segment[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&potential[to]>0&&segment[to]<0) {segment[to]=id;queue[tail++]=to;}
                }
            }
            int[] members=Arrays.copyOf(queue,tail);Arrays.sort(members);
            segmentCells.add(members);
        }
        segments=segmentCells.size();
        // 3. Fields per segment, on cells drawn by heat and magma supply, a least distance apart.
        var placed=new ArrayList<Field>();var near=new HashMap<Long,List<Field>>();
        int[] rejected=new int[6];// 0 shallow or not sea, 1 off the ridge, 2 steep, 3 face or planet edge, 4 crowded, 5 no room for a chimney
        int hot=0,drawn=0;
        for(int p=0;p<segmentCells.size();p++) {
            int[] members=segmentCells.get(p);
            double km=0,total=0;double[] weight=new double[members.length];
            for(int k=0;k<members.length;k++) {
                int c=members[k];km+=potential[c]*cw/1000;
                double supply=.5+.5*RegionalTerrain.field(model.seed^SALT^0x5E9L,config,grid.face(c),grid.u(c),grid.v(c),2600);
                weight[k]=potential[c]*(.25+.75*Noise.smooth(Noise.clamp(supply,0,1)));
                total+=weight[k];weight[k]=total;
            }
            long segmentSeed=Noise.mix(model.seed^SALT^members[0]*0x9E3779B97F4A7C15L);
            double expected=RATE*km;
            int count=(int)Math.floor(expected)+(Noise.unit(segmentSeed^1)<expected-Math.floor(expected)?1:0);
            count=Math.min(count,members.length);
            if(count>0) hot++;
            int got=0;
            for(int attempt=0;attempt<count*4&&got<count;attempt++) {
                long fieldSeed=Noise.mix(segmentSeed^(attempt+1)*0xC2B2AE3D27D4EB4FL);
                double pick=Noise.unit(fieldSeed^2)*total;
                int k=0;while(k<members.length-1&&weight[k]<pick) k++;
                drawn++;
                Object tried=site(members[k],p,placed.size(),fieldSeed);
                if(!(tried instanceof Field f)) {rejected[(Integer)tried]++;continue;}
                boolean crowded=false;long bin=bin(f.x,f.z);int span=(int)Math.ceil(GAP/256);
                for(int dz=-span;dz<=span&&!crowded;dz++) for(int dx=-span;dx<=span&&!crowded;dx++) {
                    var list=near.get(bin+((long)dx<<32)+dz);
                    if(list!=null) for(var o:list) if(Math.hypot(o.x-f.x,o.z-f.z)<GAP) {crowded=true;break;}
                }
                if(crowded) {rejected[4]++;continue;}
                placed.add(f);near.computeIfAbsent(bin,key->new ArrayList<>()).add(f);got++;
            }
        }
        fields=List.copyOf(placed);hotSegments=hot;
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.reach);
            for(int bz=Math.floorDiv((int)Math.floor(f.z-span),BIN);bz<=Math.floorDiv((int)Math.floor(f.z+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x-span),BIN);bx<=Math.floorDiv((int)Math.floor(f.x+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id);
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        long chimneys=fields.stream().mapToLong(f->f.chimneys.size()).sum();
        census=String.format(Locale.ROOT,"%d vent fields (%d chimneys) on %d of %d hot ridge segments (%d venting axis cells, %d segments given a field, %d sites drawn); "
                        +"sites rejected: %d not on water %.0f m deep, %d off the spreading ridge, %d on floor steeper than %.0f m, %d at a face or planet edge, %d crowding a field, %d with no smoking chimney",
                fields.size(),chimneys,fields.stream().mapToInt(f->f.segment).distinct().count(),segments,candidateCells,hotSegments,drawn,
                rejected[0],DEPTH_MIN,rejected[1],rejected[2],STEEP,rejected[3],rejected[4],rejected[5]);
    }

    /** How strongly a coarse cell vents, 0..1: the spreading axis's heat, on water deep enough, in the ridge's provinces. */
    public static double potential(PlanetModel model,int cell) {
        double axis=model.oceanFloor.spreadingAxis(cell);
        if(axis<ACTIVE) return 0;
        var province=model.oceanFloor.province(cell);
        if(province!=OceanFloor.Province.RIFT_VALLEY&&province!=OceanFloor.Province.RIDGE) return 0;
        if(model.boundary(cell)!=PlateSystem.Boundary.DIVERGENT.ordinal()) return 0;
        double depth=model.config.seaLevel()-model.height(cell);
        if(depth<DEPTH_MIN) return 0;
        return .2+.8*Noise.smooth(Noise.clamp((axis-ACTIVE)/(FULL-ACTIVE),0,1));
    }
    /** Whether a coarse cell is on the spreading ridge the model classifies: the axis's provinces at a divergent boundary. */
    public static boolean onSpreadingRidge(PlanetModel model,int cell) {
        var province=model.oceanFloor.province(cell);
        return (province==OceanFloor.Province.RIFT_VALLEY||province==OceanFloor.Province.RIDGE)
                &&model.boundary(cell)==PlateSystem.Boundary.DIVERGENT.ordinal();
    }

    /** A field at a drawn axis cell, or the reason (an Integer) there is none. */
    private Object site(int cell,int segmentId,int id,long seed) {
        var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        int face=grid.face(cell);
        // The axis's direction: the principal axis of the venting axis cells round it.
        double sxx=0,sxz=0,szz=0,w=0;
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int to=grid.neighbor(cell,dx,dz);double a=model.oceanFloor.spreadingAxis(to);
            if(a<=0) continue;
            sxx+=a*dx*dx;sxz+=a*dx*dz;szz+=a*dz*dz;w+=a;
        }
        double angle=w>0&&sxx+szz>1e-6?.5*Math.atan2(2*sxz,sxx-szz):Math.PI*RegionalTerrain.field(model.seed^SALT^0xA4L,config,face,grid.u(cell),grid.v(cell),900);
        // Anywhere along the cell's stretch of axis, but only a little across it: on a kilometre cell a jitter of half a cell
        // across scattered the fields over a band wider than the neovolcanic zone they belong in.
        double along=(Noise.unit(seed^3)-.5)*.9,across=(Noise.unit(seed^4)-.5)*2*Math.min(.45,90/config.cellWidth());
        double gx=grid.x(cell)+along*Math.cos(angle)-across*Math.sin(angle),gz=grid.z(cell)+along*Math.sin(angle)+across*Math.cos(angle);
        double[] at=grid.block(face,gx,gz);
        double[] ahead=grid.block(face,gx+Math.cos(angle)*.25,gz+Math.sin(angle)*.25);
        double fx=ahead[0]-at[0],fz=ahead[1]-at[1],fl=Math.hypot(fx,fz);
        if(fl<1e-9) {fx=1;fz=0;} else {fx/=fl;fz/=fl;}
        // Down into the axial valley's floor: the deepest of a few columns round the drawn point, twice.
        double cx=at[0],cz=at[1];
        for(double r:new double[]{36,14}) {
            double bestH=model.column((int)Math.floor(cx),(int)Math.floor(cz)).height(),bx=cx,bz=cz;
            for(int k=0;k<8;k++) {
                double a=2*Math.PI*k/8+Noise.unit(seed^(0x50+(long)r)),px=cx+r*Math.cos(a),pz=cz+r*Math.sin(a);
                double h=model.column((int)Math.floor(px),(int)Math.floor(pz)).height();
                if(h<bestH) {bestH=h;bx=px;bz=pz;}
            }
            cx=bx;cz=bz;
        }
        var centre=model.column((int)Math.floor(cx),(int)Math.floor(cz));
        if(!sea(centre,sea)||sea-centre.height()<DEPTH_MIN) return 0;
        int centreCell=grid.cellAt(cx,cz);
        if(!onSpreadingRidge(model,centreCell)) return 1;
        double heat=Math.max(potential(model,centreCell),potential(model,cell));
        // The field's size along and across the axis.
        double length=Noise.clamp(56*Math.exp(.45*gauss(seed^5)),28,200)*(.75+.5*heat);
        double width=Noise.clamp(length*(.28+.25*Noise.unit(seed^6)),16,72);
        var fp=grid.facePoint(cx,cz);
        double pgx=(fp.u()+1)*grid.n*.5-.5,pgz=(fp.v()+1)*grid.n*.5-.5;
        double halo=Math.hypot(length/2+14,width/2+14),margin=halo/config.cellWidth()+2;
        if(pgx-margin<0||pgz-margin<0||pgx+margin>grid.n-1||pgz+margin>grid.n-1) return 3;
        double lowest=centre.height(),highest=centre.height();
        for(int ring=0;ring<2;ring++) {
            int points=ring==0?8:16;
            for(int k=0;k<points;k++) {
                double a=2*Math.PI*(k+.5*ring)/points,ca=Math.cos(a),sa=Math.sin(a);
                double ra=(length/2+(ring==0?0:14))*(ring==0?.5:1),rb=(width/2+(ring==0?0:14))*(ring==0?.5:1);
                double px=cx+fx*ra*ca-fz*rb*sa,pz=cz+fz*ra*ca+fx*rb*sa;
                if(grid.facePoint(px,pz).face()!=fp.face()) return 3;
                var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
                if(!sea(s,sea)||sea-s.height()<DEPTH_MIN-12) return 0;
                lowest=Math.min(lowest,s.height());highest=Math.max(highest,s.height());
            }
        }
        if(highest-lowest>STEEP) return 2;
        int floor=(int)Math.floor(centre.height());
        var field=new Field(id,segmentId,cell,fp.face(),cx,cz,fx,fz,length,width,sea-centre.height(),heat,floor,(int)Math.floor(lowest),seed);
        layout(field);
        if(field.chimneys.stream().noneMatch(Chimney::smoker)) return 5;
        field.crown=field.chimneys.stream().mapToInt(c->Math.max(c.top,c.branches.stream().mapToInt(Branch::top).max().orElse(c.top))).max().orElse(floor);
        return field;
    }
    private static boolean sea(PlanetModel.Sample s,int sea) {
        return Double.isFinite(s.water())&&s.water()<=sea+.01&&s.height()<sea&&s.channelDistance()>=3&&s.wetland()<Wetlands.BIOME_BAR;
    }

    /** The field's vents: fissures, hot spots, edifices and their chimneys. Pure in the field's seed and the model's floor. */
    private void layout(Field f) {
        int sea=model.config.seaLevel();long seed=f.seed;
        double nx=-f.fz,nz=f.fx;
        int fissures=1+(Noise.unit(seed^0x61)<.55?1:0)+(Noise.unit(seed^0x62)<.2?1:0);
        double[] offset=new double[fissures],bend=new double[fissures];
        for(int i=0;i<fissures;i++) {offset[i]=i==0?gauss(seed^0x63)*2:gauss(seed^(0x64+i))*f.width*.22;bend[i]=(Noise.unit(seed^(0x68+i))-.5)*.006;}
        int spots=1+(Noise.unit(seed^0x71)<.5?1:0)+(f.length>120&&Noise.unit(seed^0x72)<.4?1:0);
        double[] spot=new double[spots],strength=new double[spots];double strengthTotal=0;
        for(int j=0;j<spots;j++) {
            spot[j]=(Noise.unit(seed^(0x73+j))-.5)*.7*f.length;
            strength[j]=j==0?1:.35+.6*Noise.unit(seed^(0x78+j));strengthTotal+=strength[j];
        }
        int count=(int)Noise.clamp(Math.round(2+f.length/22*(.6+.8*Noise.unit(seed^0x80))),2,16);
        record Draft(double x,double z,double vigor,long seed) {}
        var drafts=new ArrayList<Draft>();
        for(int e=0;e<count;e++) {
            long es=Noise.mix(seed^(e+1)*0x9E3779B97F4A7C15L);
            double pick=Noise.unit(es^1)*strengthTotal;int j=0;
            while(j<spots-1&&pick>strength[j]) {pick-=strength[j];j++;}
            double along=Noise.clamp(spot[j]+gauss(es^2)*f.length*.2,-.5*f.length,.5*f.length);
            int fissure=(int)Math.min(fissures-1,Noise.unit(es^3)*fissures);
            double across=offset[fissure]+bend[fissure]*along*along+gauss(es^4)*1.6;
            double closeness=Math.exp(-Math.pow((along-spot[j])/(f.length*.24),2)/2);
            double vigor=f.heat*strength[j]*closeness*(.55+.45*Noise.unit(es^5));
            drafts.add(new Draft(f.x+f.fx*along+nx*across,f.z+f.fz*along+nz*across,vigor,es));
        }
        double hottest=drafts.stream().mapToDouble(Draft::vigor).max().orElse(0);
        double reach=Math.hypot(f.length/2+14,f.width/2+12);
        // The mounds first, so every chimney stands on the ground all of them build together.
        for(var d:drafts) {
            long es=d.seed();
            boolean top=d.vigor()==hottest;
            Activity activity=top||d.vigor()>.5&&Noise.unit(es^6)>.15?Activity.ACTIVE:d.vigor()>.26?Activity.WANING:Activity.EXTINCT;
            double u=Noise.unit(es^7);
            double radius=2+9*Math.pow(u,1.8)*(.55+.45*Math.min(1,d.vigor()/.6))+(top?2:0)+(activity==Activity.EXTINCT?1.5*Noise.unit(es^8):0);
            double height=Noise.clamp(radius*(.2+.22*Noise.unit(es^9)),.8,6);
            f.edifices.add(new Edifice(f.edifices.size(),f.id,d.x(),d.z(),radius,height,d.vigor(),activity,es));
        }
        for(var ed:f.edifices) {
            long es=ed.seed;var activity=ed.activity;
            boolean top=ed.vigor==hottest;
            int n=switch(activity) {
                case ACTIVE -> 1+(int)Math.floor(-Math.log(1-Noise.unit(es^10))*2.2);
                case WANING -> 1+(int)Math.floor(-Math.log(1-Noise.unit(es^10))*1.2);
                case EXTINCT -> (int)Math.floor(-Math.log(1-Noise.unit(es^10))*1.5);
            };
            n=Math.min(9,n);
            var centres=new ArrayList<double[]>();
            for(int c=0;c<n;c++) {
                long cs=Noise.mix(es^(c+1)*0xD6E8FEB86659FD93L);
                double h=Noise.unit(cs^1);
                if(activity==Activity.ACTIVE&&top&&c==0) h=Math.max(h,.93);
                double vig=Noise.clamp(ed.vigor*1.35,0,1);
                int tall=switch(activity) {
                    case ACTIVE -> 2+(int)Math.floor((TALLEST-2)*Math.max(vig,top&&c==0?.75:0)*Math.pow(h,5));
                    case WANING -> 1+(int)Math.floor(12*Math.pow(h,2.5));
                    case EXTINCT -> 1+(int)Math.floor(6*Math.pow(h,1.6));
                };
                double r=(activity==Activity.EXTINCT?.6:.55)+.065*tall+.45*Noise.unit(cs^2);
                double cx=ed.x,cz=ed.z;boolean ok=false;
                for(int attempt=0;attempt<5&&!ok;attempt++) {
                    double sd=Math.max(.6,ed.radius*.35);
                    cx=ed.x+Noise.clamp(gauss(cs^(3+attempt*2L)),-2.2,2.2)*sd;cz=ed.z+Noise.clamp(gauss(cs^(4+attempt*2L)),-2.2,2.2)*sd;
                    ok=true;
                    for(double[] o:centres) if(Math.hypot(o[0]-cx,o[1]-cz)<o[2]+r+.8) {ok=false;break;}
                }
                if(!ok) continue;
                var s=model.column((int)Math.floor(cx),(int)Math.floor(cz));
                if(!sea(s,sea)) continue;
                int ground=(int)Math.floor(s.height());
                int base=ground+(int)Math.floor(moundAt(f,cx,cz));
                int topY=Math.min(base+tall,sea-WATER_OVER-1);
                if(topY<=base) continue;
                tall=topY-base;
                int cap=activity==Activity.ACTIVE&&tall>=5&&Noise.unit(cs^20)<.3?2+(Noise.unit(cs^21)<.5?1:0)+(tall>14?1:0):0;
                var flanges=new ArrayList<Flange>();
                if(tall>=8&&activity!=Activity.EXTINCT) {
                    int k=(int)Math.min(3,Math.floor(Noise.unit(cs^22)*(1+tall/10.0)));
                    for(int i=0;i<k;i++) {
                        long fs=Noise.mix(cs^(0x30+i));
                        flanges.add(new Flange(base+(int)Math.round(tall*(.3+.55*Noise.unit(fs^1))),2*Math.PI*Noise.unit(fs^2),
                                Math.PI*(.4+.8*Noise.unit(fs^3)),1.2+2.3*Noise.unit(fs^4),fs));
                    }
                }
                var branches=new ArrayList<Branch>();
                if(tall>=10&&activity!=Activity.EXTINCT) {
                    int k=(Noise.unit(cs^23)<.45?1:0)+(Noise.unit(cs^24)<.2?1:0);
                    for(int i=0;i<k;i++) {
                        long bs=Noise.mix(cs^(0x40+i));
                        int from=base+(int)Math.round(tall*(.3+.35*Noise.unit(bs^1)));
                        double out=1.5+2.5*Noise.unit(bs^2),rise=2.2*out+1;
                        int btop=from+(int)Math.round((topY-from)*(.35+.5*Noise.unit(bs^3)));
                        btop=Math.max(btop,from+(int)Math.ceil(rise)+1);
                        if(btop>=sea-WATER_OVER) continue;
                        branches.add(new Branch(from,btop,2*Math.PI*Noise.unit(bs^4),out,rise,.55+.3*Noise.unit(bs^5),bs));
                    }
                }
                // A small chimney of a smoking edifice has often stopped smoking and only seeps: the edifice smokes from its big ones.
                var own=activity==Activity.ACTIVE&&tall<=3&&Noise.unit(cs^25)<.55?Activity.WANING:activity;
                var chimney=new Chimney(f.chimneys.size(),ed.id,f.id,cx,cz,base,topY,r,own,own==Activity.ACTIVE?cap:0,flanges,branches,cs);
                centres.add(new double[]{cx,cz,r});
                ed.chimneys.add(chimney);f.chimneys.add(chimney);
                reach=Math.max(reach,Math.hypot(cx-f.x,cz-f.z)+chimney.extent+2);
            }
            reach=Math.max(reach,Math.hypot(ed.x-f.x,ed.z-f.z)+ed.reach());
        }
        f.reach=reach;
    }
    private static double moundAt(Field f,double px,double pz) {
        double h=0;
        for(var e:f.edifices) h=Math.max(h,e.mound(px,pz));
        return h;
    }

    public List<Field> fields() {return fields;}
    public int segments() {return segments;}
    public int hotSegments() {return hotSegments;}
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}

    /** Every field whose reach touches the block rectangle, inclusive. */
    public List<Field> near(int minX,int minZ,int maxX,int maxZ) {
        if(fields.isEmpty()) return List.of();
        List<Field> found=null;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(maxZ,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(maxX,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    var f=fields.get(id);
                    if(f.x+f.reach<minX||f.x-f.reach>maxX+1||f.z+f.reach<minZ||f.z-f.reach>maxZ+1) continue;
                    if(found==null) found=new ArrayList<>(2);
                    if(!found.contains(f)) found.add(f);
                }
            }
        return found==null?List.of():found;
    }

    /** The biome claim at a block (a quart's centre): the water over a field's floor outline or round an edifice, from a
     *  little under the floor to a little over the tallest crown. The sea over it keeps the ocean's biome. */
    public boolean claims(int blockX,int y,int blockZ) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids==null) return false;
        for(int id:ids) {
            var f=fields.get(id);
            if(y<f.floorLow-6||y>f.crown+14) continue;
            if(Math.hypot(blockX+.5-f.x,blockZ+.5-f.z)>f.reach) continue;
            if(f.outline(blockX,blockZ)<1.1) return true;
            for(var e:f.edifices) if(Math.hypot(blockX+.5-e.x,blockZ+.5-e.z)<e.reach()) return true;
        }
        return false;
    }

    // ---- The blocks. ----
    /** Height of the field's sulfide mounds over the floor at a column, in whole blocks. */
    public static int mound(Field f,int x,int z) {return (int)Math.floor(moundAt(f,x+.5,z+.5));}
    /** The edifice nearest a column whose warm water or mound reaches it, or null. */
    public static Edifice edifice(Field f,int x,int z) {
        Edifice best=null;double bestT=Double.POSITIVE_INFINITY;
        for(var e:f.edifices) {
            double d=Math.hypot(x+.5-e.x,z+.5-e.z),t=d/e.reach();
            if(t<1&&t<bestT) {bestT=t;best=e;}
        }
        return best;
    }
    /** What the floor of a column is laid with: the field's fresh basalt inside its ragged outline, and sulfide rubble round
     *  a mound. */
    public static Ground ground(Field f,int x,int z) {
        Ground g=Ground.KEEP;
        double t=f.outline(x,z);
        if(t<1) g=SulfurDressing.blob(f.seed^0xBA5L,x,z,6)>.38?Ground.BLACKSTONE:Ground.BASALT;
        for(var e:f.edifices) {
            double dx=x+.5-e.x,dz=z+.5-e.z,d=Math.hypot(dx,dz);
            if(d>e.reach()) continue;
            double edge=e.outline(Math.atan2(dz,dx));
            if(d<edge*1.35&&SulfurDressing.blob(e.seed^0x70BL,x,z,3)>-.35) g=Ground.RUBBLE;
        }
        return g;
    }
    /** Blocks of loose rock heaped on the floor at a column off every mound, 0 to 2: the pieces a chimney sheds as it grows
     *  and falls, and the pillow basalt the field is built of, lying round each edifice out to a band that is wider round a
     *  big or an active one. A heap is where a turned blob field clears a bar that rises with the distance, so heaps crowd
     *  the mound's foot and thin to nothing; the band is itself wider on one side of each edifice than the other (where its
     *  chimneys fell), so the rock never lies in a ring. Two high only close in, where the blob is strongest. Extinct
     *  edifices shed it too: a dead chimney breaks up faster than a live one. */
    public static int debris(Field f,int x,int z) {
        int best=0;
        for(var e:f.edifices) {
            double dx=x+.5-e.x,dz=z+.5-e.z,d=Math.hypot(dx,dz);
            if(d>e.reach()+DEBRIS_REACH) continue;
            double bearing=Math.atan2(dz,dx),edge=e.outline(bearing);
            double beyond=d-edge;
            double side=.55+.9*(.5+.5*Noise.value(e.seed^0x5E7L,Math.cos(bearing)*1.3+5,0,Math.sin(bearing)*1.3+5));
            double band=(2.5+.4*e.radius+(e.activity==Activity.ACTIVE?1.5:0))*side;
            if(beyond<-.5||beyond>band) continue;
            double heap=SulfurDressing.blob(e.seed^0x5E4L,x,z,2.4)+.35*(SubBiomes.roll(e.seed,x,z,0x5E5L)-.5);
            double bar=.12+.6*Noise.clamp(beyond/band,0,1);
            if(heap<=bar) continue;
            best=Math.max(best,heap>bar+.32&&beyond<band*.45?2:1);
        }
        return best;
    }
    /** The most blocks past an edifice's reach its debris can lie: the band's widest. */
    static final double DEBRIS_REACH=8;
    /** The rock of a debris block: fallen chimney -- sulfide and blackstone, and on a dead edifice grey leached tuff -- or a
     *  pillow of the field's basalt, by a three-dimensional field so a heap is mixed and no two are alike. */
    public static Rock debrisRock(Field f,Edifice e,int x,int y,int z) {
        double p=Noise.value(f.seed^0x5E6L,x/2.9,y/2.2,z/2.9);
        boolean dead=e!=null&&e.activity==Activity.EXTINCT;
        if(p>.22) return Rock.BASALT;
        if(p<-.38) return Rock.BLACKSTONE;
        return dead&&p>-.05?Rock.TUFF:Rock.SULFIDE;
    }
    /** Whether tube worms stand on this column: in bushes nearest an active or waning edifice, where the warm water seeps out
     *  closest to the chimneys, on the floor, on a heap of its rock and on an active mound's flanks. */
    public static boolean worms(Field f,int x,int z) {
        for(var e:f.edifices) {
            if(e.activity==Activity.EXTINCT) continue;
            double dx=x+.5-e.x,dz=z+.5-e.z,d=Math.hypot(dx,dz);
            double edge=e.outline(Math.atan2(dz,dx)),beyond=d-edge*.55;
            double band=(e.activity==Activity.ACTIVE?4.5:2.5)+.15*e.radius;
            if(beyond<-edge*.2||beyond>band) continue;
            double bush=SulfurDressing.blob(e.seed^0x7B3L,x,z,2.2)+.35*(SubBiomes.roll(e.seed,x,z,0x7B4L)-.5);
            if(bush>.28+.45*Noise.clamp(beyond/band,0,1)) return true;
        }
        return false;
    }
    /** The rock of a mound block at height {@code above} over the floor: sulfide rubble, with blackstone and, on a dead mound,
     *  grey leached tuff. */
    public static Rock moundRock(Field f,Edifice e,int x,int y,int z) {
        double p=Noise.value(f.seed^0x40DL,x/2.7,y/2.1,z/2.7);
        boolean dead=e!=null&&e.activity==Activity.EXTINCT;
        if(dead&&p>.3) return Rock.TUFF;
        return p<-.25?Rock.BLACKSTONE:Rock.SULFIDE;
    }
    /** The floor's own rock for a ground class. */
    public static Rock groundRock(Field f,Ground g,int x,int z) {
        return switch(g) {
            case KEEP -> null;
            case BASALT -> Rock.BASALT;
            case BLACKSTONE -> Rock.BLACKSTONE;
            case RUBBLE -> SulfurDressing.blob(f.seed^0x80BL,x,z,2.2)>0?Rock.SULFIDE:Rock.BLACKSTONE;
        };
    }

    /** Where the stem's axis passes at height y. */
    public static double axisX(Chimney c,int y) {return c.x+c.leanX*Math.max(0,y+.5-c.base)+WANDER*Noise.value(c.seed^0x3A1L,.5,(y-c.base)/5.0,.5);}
    public static double axisZ(Chimney c,int y) {return c.z+c.leanZ*Math.max(0,y+.5-c.base)+WANDER*Noise.value(c.seed^0x3A2L,.5,(y-c.base)/5.0,.5);}
    /** Where a branch's axis passes at height y: from the stem at its root, bending out, then straight up. */
    static double branchX(Chimney c,Branch b,int y) {return axisX(c,b.from())+Math.cos(b.bearing())*b.out()*Noise.smooth(Noise.clamp((y-b.from())/b.rise(),0,1));}
    static double branchZ(Chimney c,Branch b,int y) {return axisZ(c,b.from())+Math.sin(b.bearing())*b.out()*Noise.smooth(Noise.clamp((y-b.from())/b.rise(),0,1));}

    /** Whether the chimney fills the block at (x, y, z).
     *
     *  A stem that tapers, swells and pinches along its height and bulges into lobes about it, with a flared foot and a
     *  rounded crown, or a beehive; ledges of flange round tall ones, and candelabra arms. Nothing floats, by construction:
     *  the block holding the axis is always filled, and where the axis moves into a new block the block over the old axis
     *  is filled too, and where it moves diagonally the corner between, so the stem's axis blocks run face to face from its
     *  foot to its crown however thin it is. Every other block of a slice is within the radius of that axis, so joined to
     *  it. A branch starts inside the stem and follows the same rule; a flange and a beehive are slices round the stem. */
    public static boolean solid(Chimney c,int x,int y,int z) {
        if(y<c.base-2) return false;
        if(y<=c.top&&stem(c,x,y,z)) return true;
        for(var b:c.branches) if(y>=b.from()&&y<=b.top()&&branch(c,b,x,y,z)) return true;
        for(var f:c.flanges) if(y==f.y()&&flange(c,f,x,y,z)) return true;
        return false;
    }
    private static boolean stem(Chimney c,int x,int y,int z) {
        double ax=axisX(c,y),az=axisZ(c,y);
        if(axisPath(x,z,ax,az,axisX(c,y-1),axisZ(c,y-1))) return true;
        double dx=x+.5-ax,dz=z+.5-az,d2=dx*dx+dz*dz;
        double reach=c.radius*2.3+.8;
        if(d2>=reach*reach) return false;
        double d=Math.sqrt(d2),ux=d>1e-6?dx/d:1,uz=d>1e-6?dz/d:0;
        double r=radius(c,y,ux,uz);
        if(d<r) return true;
        if(c.cap>0&&y>c.top-c.cap) {
            // The beehive: a lumpy bulb over the stem's top blocks, wider than the stem under it.
            double hh=c.cap/2.0,cy=c.top-hh+.5,bulb=Math.max(1.3,c.radius*(1.5+.4*Noise.unit(c.seed^0xBEEL)));
            double v=(y+.5-cy)/(hh+.5);
            double rb=bulb*Math.sqrt(Math.max(0,1-v*v))*(1+.18*Noise.value(c.seed^0xBE1L,ux*1.3+5,y/1.5,uz*1.3+5));
            return d<rb;
        }
        return false;
    }
    /** The stem's radius at height y along a bearing: tapering, swelling and pinching, lobed, flared at the foot, domed at
     *  the crown. A dead chimney keeps its broken top. */
    static double radius(Chimney c,int y,double ux,double uz) {
        double above=y+.5-c.base,t=Noise.clamp(above/(c.top+1-c.base),0,1);
        double r=c.radius*(1-.42*t)*(1+.22*Noise.value(c.seed,.5,y/3.2,.5))*(1+.5*Noise.clamp(1-above/2.2,0,1));
        r*=1+.2*Noise.value(c.seed^0x6B3L,ux*1.1+7,y/3.0,uz*1.1+7);
        if(c.activity!=Activity.EXTINCT&&c.cap==0) {
            double crown=(c.top+1-(y+.5))/Math.max(1.2,.8*c.radius);
            if(crown<1) r*=Math.sqrt(crown);
        }
        return r;
    }
    private static boolean branch(Chimney c,Branch b,int x,int y,int z) {
        double ax=branchX(c,b,y),az=branchZ(c,b,y);
        if(y>b.from()&&axisPath(x,z,ax,az,branchX(c,b,y-1),branchZ(c,b,y-1))) return true;
        double dx=x+.5-ax,dz=z+.5-az,d=Math.hypot(dx,dz);
        double t=Noise.clamp((y+.5-b.from())/(b.top()+1-b.from()),0,1);
        double r=b.radius()*(1-.35*t)*(1+.2*Noise.value(b.seed(),.5,y/2.6,.5));
        double crown=(b.top()+1-(y+.5))/1.2;
        if(crown<1) r*=Math.sqrt(crown);
        return d<r;
    }
    /** A flange block: on the shelf, and joined to the stem through the shelf, stepping toward the axis along the larger offset
     *  until the stem is met. A thin crown's shelf would otherwise leave its inner corner touching the stem only at an edge. */
    private static boolean flange(Chimney c,Flange f,int x,int y,int z) {
        if(!shelf(c,f,x,y,z)) return false;
        double ax=axisX(c,y),az=axisZ(c,y);
        int px=x,pz=z;
        for(int step=0;step<12;step++) {
            if(y<=c.top&&stem(c,px,y,pz)) return true;
            double dx=px+.5-ax,dz=pz+.5-az;
            if(Math.abs(dx)>=Math.abs(dz)) px-=(int)Math.signum(dx);else pz-=(int)Math.signum(dz);
            if(!(y<=c.top&&stem(c,px,y,pz))&&!shelf(c,f,px,y,pz)) return false;
        }
        return false;
    }
    private static boolean shelf(Chimney c,Flange f,int x,int y,int z) {
        double ax=axisX(c,y),az=axisZ(c,y),dx=x+.5-ax,dz=z+.5-az,d=Math.hypot(dx,dz);
        double off=Math.abs(Math.IEEEremainder(Math.atan2(dz,dx)-f.bearing(),2*Math.PI)),half=f.span()/2;
        if(off>half) return false;
        double ux=d>1e-6?dx/d:1,uz=d>1e-6?dz/d:0;
        double stem=radius(c,y,ux,uz);
        double shelf=f.reach()*Math.sqrt(1-Math.pow(off/half,2))*(.7+.3*Noise.value(f.seed(),x/1.7,0,z/1.7));
        return d<stem+shelf;
    }
    /** Whether (x, z) is one of the blocks that keeps an axis joined face to face between y-1 and y: the axis block at y, the
     *  block over the axis at y-1, and where the axis stepped diagonally, the corner between them. */
    private static boolean axisPath(int x,int z,double ax,double az,double px,double pz) {
        int bx=(int)Math.floor(ax),bz=(int)Math.floor(az),qx=(int)Math.floor(px),qz=(int)Math.floor(pz);
        if(x==bx&&z==bz) return true;
        if(x==qx&&z==qz) return true;
        return bx!=qx&&bz!=qz&&x==bx&&z==qz;
    }

    /** The orifices smoke pours from: the crown of an active chimney's stem, and of each of its arms, as {x, y, z}. */
    public static List<int[]> orifices(Chimney c) {
        if(!c.smoker()) return List.of();
        var out=new ArrayList<int[]>();
        out.add(new int[]{(int)Math.floor(axisX(c,c.top)),c.top,(int)Math.floor(axisZ(c,c.top))});
        for(var b:c.branches) out.add(new int[]{(int)Math.floor(branchX(c,b,b.top())),b.top(),(int)Math.floor(branchZ(c,b,b.top()))});
        return out;
    }
    /** The rock of a chimney block. Sulfide, black, with blackstone; white anhydrite (gypsum's water-free twin, the same
     *  calcium sulfate) crusting round an active orifice, where sea water heated by the fluid drops it; a dead chimney grey
     *  where its sulfide has leached away. The orifice itself is the vent block. */
    public static Rock chimneyRock(Chimney c,int x,int y,int z) {
        if(c.smoker()) for(int[] o:orifices(c)) if(o[0]==x&&o[1]==y&&o[2]==z) return Rock.VENT;
        double p=Noise.value(c.seed^0xC0CL,x/2.3,y/1.8,z/2.3);
        if(c.activity==Activity.EXTINCT) return p>.2?Rock.TUFF:p<-.45?Rock.BLACKSTONE:Rock.SULFIDE;
        if(c.smoker()&&y>=c.top-1&&SubBiomes.roll(c.seed,x*31+y,z,0xA4D1L)<.22) return Rock.GYPSUM;
        return p<-.5?Rock.BLACKSTONE:Rock.SULFIDE;
    }

    /** What the fields put in one block column whose ground (its top solid block) is at {@code ground}: entry 0 is the ground
     *  block, entry k the block k over it, and null leaves a block as it is. The ground takes the field's floor, or the mound's
     *  rock where a mound stands; the mound is built up from it; chimneys stand in the water over the mound; tube worms stand
     *  on the top of the column where they live. Null where no field reaches the column. The decoration writes exactly this,
     *  and the report draws it. */
    public static Rock[] column(List<Field> fields,int x,int z,int ground) {
        Rock[] out=null;
        for(var f:fields) {
            if(Math.abs(x+.5-f.x)>f.reach||Math.abs(z+.5-f.z)>f.reach) continue;
            var g=ground(f,x,z);
            int h=mound(f,x,z);
            // Loose rock heaped off the mounds; a mound's own rubble is the mound.
            int heap=h>0?0:debris(f,x,z);
            List<Chimney> here=null;int top=ground+Math.max(h,heap);
            for(var c:f.chimneys) {
                if(Math.abs(x+.5-c.x)>c.extent||Math.abs(z+.5-c.z)>c.extent) continue;
                if(here==null) here=new ArrayList<>(3);
                here.add(c);
                top=Math.max(top,Math.max(c.top,c.branches.stream().mapToInt(Branch::top).max().orElse(c.top)));
            }
            if(g==Ground.KEEP&&h==0&&heap==0&&here==null) continue;
            if(out==null||out.length<top-ground+2) out=out==null?new Rock[top-ground+2]:Arrays.copyOf(out,top-ground+2);
            var e=edifice(f,x,z);
            if(h>0) for(int k=0;k<=h;k++) out[k]=moundRock(f,e,x,ground+k,z);
            else if(g!=Ground.KEEP&&out[0]==null) out[0]=groundRock(f,g,x,z);
            // The heap stands on the floor, stacked from it, so no block of it can hang.
            for(int k=1;k<=heap;k++) if(out[k]==null) out[k]=debrisRock(f,e,x,ground+k,z);
            int highest=Math.max(h,heap);
            if(here!=null) for(int y=ground+h+1;y<=top;y++) {
                Rock rock=null;
                // Where two chimneys meet, an orifice keeps its vent; otherwise the first chimney's rock.
                for(var c:here) if(solid(c,x,y,z)) {
                    var r=chimneyRock(c,x,y,z);
                    if(rock==null||r==Rock.VENT) rock=r;
                    if(r==Rock.VENT) break;
                }
                if(rock!=null) {out[y-ground]=rock;highest=Math.max(highest,y-ground);}
            }
            // A stub's orifice that the mound grew up to is still open at the mound's top.
            if(here!=null&&h>0) for(var c:here) for(int[] o:orifices(c)) if(o[0]==x&&o[2]==z&&o[1]==ground+h) out[h]=Rock.VENT;
            // An orifice another chimney has grown over is sealed: it smokes no more.
            for(int k=1;k+1<out.length;k++) if(out[k]==Rock.VENT&&out[k+1]!=null&&out[k+1]!=Rock.WORMS) out[k]=Rock.SULFIDE;
            // Worms stand on the ground, a heap or a mound top in the open, never on a chimney or under one.
            int stand=Math.max(h,heap);
            if(out[stand]!=Rock.VENT&&stand+1<out.length&&out[stand+1]==null&&worms(f,x,z)) out[stand+1]=Rock.WORMS;
            else if(out[stand]!=Rock.VENT&&stand+1>=out.length&&worms(f,x,z)) {out=Arrays.copyOf(out,stand+2);out[stand+1]=Rock.WORMS;}
        }
        return out;
    }

    private static double gauss(long seed) {
        double u1=1-Noise.unit(seed^0xA1L),u2=Noise.unit(seed^0xA2L);
        return Math.sqrt(-2*Math.log(u1))*Math.cos(2*Math.PI*u2);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
    private static long bin(double x,double z) {return ((long)Math.floorDiv((int)Math.floor(x),256)<<32)+Math.floorDiv((int)Math.floor(z),256);}
}
