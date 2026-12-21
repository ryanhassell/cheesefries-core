package org.realisticworldgen.planet;

import java.util.*;

/**
 * The Quicksilver Caves as an underground biome REGION, a 3D volume like vanilla's dripstone and lush caves (design:
 * MERCURY-CAVES.md, REGION REVISION R.2). The region invents no geometry: it only names the caves that already exist, and
 * its centre is sited by geology (cinnabar districts, young volcanic ground, hydrothermal margins) with a planet-wide
 * guarantee of at least two regions whenever there is dry land.
 *
 * <p>Membership {@code m(x,y,z)} in [0,1] is a ragged, domain-warped horizontal outline (see {@link Region}) times a depth band that follows the terrain
 * (28..120 blocks under the ground, never below {@link #FLOOR_Y}). A quart with {@code m >= .5} is the biome; the dress
 * intensity fades from .1 at the line to 1 in the core.</p>
 */
public final class QuicksilverRegions {
    public static final double SPACING=2048,SCORE_BAR=.30,CLAIM=.5,CORE=.85,POOL_M=.70;
    public static final int TOP=MercuryCaves.ROOF_MIN,BOTTOM=120,FLOOR_Y=MercuryCaves.MIN_FLOOR_Y+8;
    /** Hearts per region by radius: one always, a second from R 450, a third from R 650. */
    public static final double SECOND_HEART_R=450,THIRD_HEART_R=650;
    private static final long SALT=0x5155_4943_4b53_494cL;
    private static final int BIN=512;
    private static final double LOBE=.30;

    /** The terrain height the vertical band follows. */
    @FunctionalInterface public interface Ground {double height(int x,int z);}

    /**
     * One region. Its horizontal shape is not a disc: the plan is domain-warped by a fractal vector field (lobes, embayments,
     * and tongues that nearly detach into outliers), stretched along the rock's strike with the area kept, its edge is
     * roughened by fractal noise, and where the model knows the rock (cinnabar, young volcanic ground, hydrothermal margins)
     * the outline is pushed out over it and pulled in off barren ground. Everything fades to nothing at the centre, so the
     * core and the heart galleries stay put. {@code radius} is the nominal radius the siting chose, not a bound on the shape.
     */
    public static final class Region {
        public final int id,cell;public final double x,z,radius,score,heat,district,strike;public final boolean promoted;public final long seed;
        /** The farthest distance from the centre at which any membership was found, with a margin: a hard bound for the bins and the hook gate. */
        public final double reach;
        private final double a,b,c,stretch,cosStrike,sinStrike;
        private final long warpX,warpZ,edge;
        /** The rock raster over [-RASTER_SPAN, RASTER_SPAN] radii either way (RASTER_N^2 values in [0,1]), or null for a fixture. */
        private final float[] rock;
        Region(int id,int cell,double x,double z,double radius,double score,boolean promoted,double heat,double district,double strike,long seed) {
            this(id,cell,x,z,radius,score,promoted,heat,district,strike,seed,null);
        }
        Region(int id,int cell,double x,double z,double radius,double score,boolean promoted,double heat,double district,double strike,long seed,float[] rock) {
            this.id=id;this.cell=cell;this.x=x;this.z=z;this.radius=radius;this.score=score;this.promoted=promoted;this.heat=heat;
            this.district=district;this.strike=strike;this.seed=seed;this.rock=rock;
            a=Noise.unit(seed^0xA1L)*Math.PI*2;b=Noise.unit(seed^0xB2L)*Math.PI*2;c=Noise.unit(seed^0xC3L)*Math.PI*2;
            stretch=Math.sqrt(1.45+.65*Noise.unit(seed^0xE5L));cosStrike=Math.cos(strike);sinStrike=Math.sin(strike);
            warpX=Noise.mix(seed^0x5701L);warpZ=Noise.mix(seed^0x5702L);edge=Noise.mix(seed^0x5703L);
            this.reach=scanReach();
        }
        /** The round-lobed base factor at a bearing, in [1-LOBE, 1+LOBE]; the raw shape the warp then tears. */
        public double outline(double bearing) {
            return 1+LOBE*(.45*Math.sin(2*bearing+a)+.35*Math.sin(3*bearing+b)+.20*Math.sin(5*bearing+c));
        }
        /**
         * Normalised distance in the region's own shape: 0 at the centre, 1 on the outline, and not monotone along a ray (the
         * shape is irregular, so a ray may leave the region and meet a lobe of it again).
         */
        public double q(double bx,double bz) {
            double ux=(bx-x)/radius,uz=(bz-z)/radius,d0=Math.hypot(ux,uz);
            if(d0>=SCAN_MAX)return d0+1;
            double fade=smoothstep(.04,.42,d0),edgeFade=smoothstep(.08,.5,d0);
            // The domain warp: a fractal vector field, faded out to nothing at the centre.
            double wx=fbm(warpX,ux,uz,WARP_FREQ,3,.5),wz=fbm(warpZ,ux,uz,WARP_FREQ,3,.5);
            double px=ux+WARP*fade*wx,pz=uz+WARP*fade*wz;
            // Stretch along the strike, area preserved.
            double along=(px*cosStrike+pz*sinStrike)/stretch,across=(-px*sinStrike+pz*cosStrike)*stretch;
            double d=Math.hypot(along,across);
            double bearing=Math.atan2(across,along);
            // Rough edge, and the rock: out over cinnabar and young volcanic ground, in off barren ground.
            double bump=EDGE*fbm(edge,ux,uz,EDGE_FREQ,3,.5);
            if(rock!=null)bump+=ROCK*(2*rockAt(ux,uz)-1);
            double scale=Math.max(.45,1+edgeFade*bump);
            return d/(outline(bearing)*scale*SIZE);
        }
        /** The horizontal part of membership: 1 for q <= .64, 0 for q >= 1. */
        public double horizontal(double bx,double bz) {
            double dx=bx-x,dz=bz-z,dist=Math.hypot(dx,dz);
            if(dist>=reach)return 0;
            return smoothstep(1.0,.64,q(bx,bz));
        }
        private double rockAt(double ux,double uz) {
            double gx=(ux+RASTER_SPAN)/(2*RASTER_SPAN)*(RASTER_N-1),gz=(uz+RASTER_SPAN)/(2*RASTER_SPAN)*(RASTER_N-1);
            if(gx<0||gz<0||gx>=RASTER_N-1||gz>=RASTER_N-1)return 0;
            int i=(int)gx,j=(int)gz;double fx=gx-i,fz=gz-j;
            double top=rock[j*RASTER_N+i]*(1-fx)+rock[j*RASTER_N+i+1]*fx,bottom=rock[(j+1)*RASTER_N+i]*(1-fx)+rock[(j+1)*RASTER_N+i+1]*fx;
            return top*(1-fz)+bottom*fz;
        }
        /** The farthest block from the centre with q < 1, found on a coarse polar scan, plus a margin. Done once per region. */
        private double scanReach() {
            double far=0;
            for(int k=0;k<SCAN_BEARINGS;k++) {
                double t=k*2*Math.PI/SCAN_BEARINGS,ct=Math.cos(t),st=Math.sin(t);
                for(double r=SCAN_MAX;r>far/radius;r-=1.0/SCAN_STEPS) {
                    if(q(x+ct*r*radius,z+st*r*radius)<1.02){far=Math.max(far,r*radius);break;}
                }
            }
            return far*1.06+40;
        }
    }
    private static final double WARP=1.15,EDGE=.20,WARP_FREQ=1.1,EDGE_FREQ=2.0,ROCK=.25,SIZE=1.04,SCAN_MAX=3.2;
    private static final int RASTER_N=33,SCAN_BEARINGS=120,SCAN_STEPS=34;
    private static final double RASTER_SPAN=1.5;

    /** Fractal noise in [-1,1] over unit-radius coordinates: {@code octaves} octaves from {@code freq} features per radius, each {@code lacunarity} finer and {@code persistence} weaker. */
    private static double fbm(long seed,double ux,double uz,double freq,int octaves,double persistence) {
        double sum=0,norm=0,amp=.5;
        for(int o=0;o<octaves;o++) {
            sum+=amp*value2(seed+o*0x9E3779B1L,ux*freq+o*17.31,uz*freq-o*9.77);norm+=amp;amp*=persistence;freq*=2.1;
        }
        return sum/norm;
    }
    private static double value2(long seed,double x,double z) {
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);double u=Noise.smooth(x-ix),w=Noise.smooth(z-iz);
        double c00=cornerValue(seed,ix,iz),c10=cornerValue(seed,ix+1,iz),c01=cornerValue(seed,ix,iz+1),c11=cornerValue(seed,ix+1,iz+1);
        return (c00+(c10-c00)*u)*(1-w)+(c01+(c11-c01)*u)*w;
    }
    private static double cornerValue(long seed,int x,int z){return Noise.unit(seed^(x*0x9e3779b97f4a7c15L)^(z*0x85157af5d66d8415L))*2-1;}

    /** What the siting measured for one grid cell that could carry a region (weight above zero). */
    record Stat(int cell,double weight,double heat,double district,double score,double x,double z) {}

    private final List<Region> regions;
    private final Map<Long,int[]> bins;
    private final Ground ground;
    private final Map<Integer,Stat> stats;
    private final String census;
    private final long millis;

    public static final QuicksilverRegions EMPTY=new QuicksilverRegions(List.of(),(x,z)->0,Map.of(),"no regions",0);

    /** Fixture constructor: regions and a ground function, no planet. */
    public QuicksilverRegions(List<Region> regions,Ground ground) {
        this(regions,ground,Map.of(),"fixture:"+regions.size(),0);
    }
    private QuicksilverRegions(List<Region> regions,Ground ground,Map<Integer,Stat> stats,String census,long millis) {
        this.regions=List.copyOf(regions);this.ground=ground;this.stats=stats;this.census=census;this.millis=millis;
        var building=new HashMap<Long,List<Integer>>();
        for(var r:this.regions) {
            double reach=r.reach+16;
            for(int bz=Math.floorDiv((int)Math.floor(r.z-reach),BIN);bz<=Math.floorDiv((int)Math.ceil(r.z+reach),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(r.x-reach),BIN);bx<=Math.floorDiv((int)Math.ceil(r.x+reach),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(r.id);
        }
        var out=new HashMap<Long,int[]>();
        for(var e:building.entrySet())out.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        bins=Map.copyOf(out);
    }

    /** Sites the regions of one planet. Deterministic: a pure function of the planet's seed and its geology. */
    public static QuicksilverRegions of(PlanetModel model) {
        long start=System.nanoTime();
        var grid=model.grid;int sea=model.config.seaLevel();
        var heatCache=new HashMap<Integer,double[]>();var stats=new HashMap<Integer,Stat>();
        long dry=0;
        for(int cell=0;cell<grid.count;cell++) {
            double height=model.height(cell);if(!(height>sea+12))continue;
            dry++;
            var province=model.geology.province(cell);
            double w=switch(province) {
                case CINNABAR->1.0;
                case VOLCANIC->model.geology.edifice(cell)>0?.55:0;
                default->Geology.hydrothermal(height-sea,model.continental(cell),model.age(cell),model.uplift(cell),model.boundary(cell),1.0)?.35:0;
            };
            if(w<=0)continue;
            stats.put(cell,stat(model,cell,w,heatCache));
        }
        double landKm2=dry*Math.pow(grid.config.cellWidth(),2)/1.0e6;
        int minRegions=Math.max(2,(int)Math.round(landKm2/40.0));
        var picked=new ArrayList<Pick>();
        var ranked=new ArrayList<>(stats.values());
        ranked.sort(Comparator.comparingDouble(Stat::score).reversed().thenComparingInt(Stat::cell));
        // Strict regions first, in descending score while the bar holds.
        for(var s:ranked) {if(s.score<SCORE_BAR)break;tryPick(model,picked,s,SPACING,false);}
        int strict=picked.size();
        // Never zero: keep picking below the bar at the same spacing, then by heat over any dry land, then closer together.
        if(picked.size()<minRegions)for(var s:ranked){if(picked.size()>=minRegions)break;if(s.score>0)tryPick(model,picked,s,SPACING,true);}
        if(picked.size()<minRegions) {
            var rest=new ArrayList<Stat>();
            for(int cell=0;cell<grid.count;cell++) {
                if(stats.containsKey(cell)||!(model.height(cell)>sea+12))continue;
                double heat=SulfurFlats.heat(model,cell,heatCache)[0];
                rest.add(new Stat(cell,0,heat,0,heat,0,0));
            }
            rest.sort(Comparator.comparingDouble(Stat::score).reversed().thenComparingInt(Stat::cell));
            for(var s:rest){if(picked.size()>=minRegions)break;tryPick(model,picked,s,SPACING,true);}
        }
        for(double spacing=SPACING/2;picked.size()<minRegions&&spacing>=1;spacing/=2) {
            for(var s:ranked){if(picked.size()>=minRegions)break;tryPick(model,picked,s,spacing,true);}
            if(picked.size()<minRegions)for(int cell=0;cell<grid.count&&picked.size()<minRegions;cell++)
                if(!stats.containsKey(cell)&&model.height(cell)>sea+12) {
                    double heat=SulfurFlats.heat(model,cell,heatCache)[0];
                    tryPick(model,picked,new Stat(cell,0,heat,0,heat,0,0),spacing,true);
                }
        }
        var regions=new ArrayList<Region>();
        for(var p:picked) {
            var s=p.stat;long seed=Noise.mix(model.seed^SALT^(long)s.cell*0x9E3779B97F4A7C15L);
            double u=Noise.unit(seed^0x1L);
            double radius=p.promoted?200+120*u:200+550*Math.pow(Math.clamp(s.score,0,1),.7)*(.6+.4*u);
            int x=(int)Math.floor(p.x),z=(int)Math.floor(p.z);
            var fabric=Structure.of(model).at(x,model.column(x,z).height()-70,z);
            double strike=fabric.faulted()?Math.atan2(fabric.faultZ(),fabric.faultX())
                    :fabric.bedValid()?Math.atan2(fabric.strikeZ(),fabric.strikeX()):Noise.unit(seed^7)*Math.PI*2;
            regions.add(new Region(regions.size(),s.cell,p.x,p.z,radius,s.score,p.promoted,s.heat,s.district,strike,seed,rockRaster(model,p.x,p.z,radius)));
        }
        long ms=(System.nanoTime()-start)/1_000_000;
        double rmin=Double.MAX_VALUE,rmax=0,smin=1;int promoted=0,onCinnabar=0,onVolcanic=0;
        for(var r:regions) {
            rmin=Math.min(rmin,r.radius);rmax=Math.max(rmax,r.radius);smin=Math.min(smin,r.score);if(r.promoted)promoted++;
            var province=model.geology.province(r.cell);if(province==Geology.Province.CINNABAR)onCinnabar++;else if(province==Geology.Province.VOLCANIC)onVolcanic++;
        }
        int candidates=stats.size();
        String text=String.format(Locale.ROOT,"%d quicksilver regions (%d promoted; at least %d wanted for %.0f km2 of land; %d on cinnabar, %d on volcanic ground; %d candidate cells, lowest score %.2f), radius %.0f..%.0f, strict %d, built in %d ms",
                regions.size(),promoted,minRegions,landKm2,onCinnabar,onVolcanic,candidates,regions.isEmpty()?0:smin,regions.isEmpty()?0:rmin,rmax,strict,ms);
        return new QuicksilverRegions(regions,(bx,bz)->model.column(bx,bz).height(),Map.copyOf(stats),text,ms);
    }

    /** How much the ground around a region is the rock that makes the biome (1 cinnabar, a volcanic edifice less, other dry ground little, sea none), on a coarse raster. */
    private static float[] rockRaster(PlanetModel model,double cx,double cz,double radius) {
        var grid=model.grid;int sea=model.config.seaLevel();float[] out=new float[RASTER_N*RASTER_N];
        for(int j=0;j<RASTER_N;j++)for(int i=0;i<RASTER_N;i++) {
            double bx=cx+((double)i/(RASTER_N-1)*2-1)*RASTER_SPAN*radius,bz=cz+((double)j/(RASTER_N-1)*2-1)*RASTER_SPAN*radius;
            int cell=grid.cellAt(bx,bz);
            float v;
            if(!(model.height(cell)>sea+12))v=0;
            else v=switch(model.geology.province(cell)) {
                case CINNABAR->1f;
                case VOLCANIC->model.geology.edifice(cell)>0?.8f:.45f;
                default->.2f;
            };
            out[j*RASTER_N+i]=v;
        }
        return out;
    }
    private record Pick(Stat stat,double x,double z,boolean promoted) {}
    private static Stat stat(PlanetModel model,int cell,double w,Map<Integer,double[]> heatCache) {
        var grid=model.grid;
        double heat=SulfurFlats.heat(model,cell,heatCache)[0];
        double district=model.fumaroles.district(grid.face(cell),grid.u(cell),grid.v(cell));
        double[] block=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        return new Stat(cell,w,heat,district,w*heat*(.65+.35*district),block[0],block[1]);
    }
    private static void tryPick(PlanetModel model,List<Pick> picked,Stat s,double spacing,boolean promoted) {
        var grid=model.grid;double x=s.x,z=s.z;
        if(s.weight<=0){double[] block=grid.block(grid.face(s.cell),grid.x(s.cell),grid.z(s.cell));x=block[0];z=block[1];}
        x=Math.floorDiv((int)Math.floor(x),16)*16+8;z=Math.floorDiv((int)Math.floor(z),16)*16+8;
        for(var p:picked)if(Math.hypot(p.x-x,p.z-z)<spacing)return;
        var column=model.column((int)x,(int)z);
        if(Double.isFinite(column.water())||!(column.height()>model.config.seaLevel()+12))return;
        picked.add(new Pick(s,x,z,promoted));
    }

    // A packed Long hashes to x ^ z, clustering whole diagonals in the immutable map.
    // Noise.mix permutes all 64 bits without merging bins. The keys are local to this index.
    private static long key(int x,int z){return Noise.mix((long)x<<32^(z&0xffffffffL));}
    static double smoothstep(double a,double b,double x) {
        double t=Math.clamp((x-a)/(b-a),0,1);return t*t*(3-2*t);
    }
    /** The vertical part of membership from the depth under the ground and the absolute level. */
    public static double vertical(double depth,double y) {
        return smoothstep(TOP,TOP+8,depth)*(1-smoothstep(BOTTOM-8,BOTTOM,depth))*smoothstep(FLOOR_Y-8,FLOOR_Y,y);
    }

    public List<Region> regions(){return regions;}
    public boolean isEmpty(){return regions.isEmpty();}
    public String census(){return census;}
    public long buildMillis(){return millis;}
    /** The siting's per-cell numbers (heat, district, score) for the heart galleries to read; empty for fixtures. */
    Map<Integer,Stat> stats(){return stats;}

    /** Regions whose bounding circle reaches this block, by 512-block bin. */
    public List<Region> near(int bx,int bz) {
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null)return List.of();
        var out=new ArrayList<Region>(ids.length);for(int id:ids)out.add(regions.get(id));
        return out;
    }
    // A worker can outlive the save. Key its memo by identity without retaining this index, whose Ground captures the planet.
    private final Object memoKey=new Object();
    /** Keep one section's 4 by 4 quart columns per worker. Section filling can
     *  visit all sixteen before coming back to the same column at another y. */
    private static final class Memo {
        Object owner;
        long bin;
        int[] ids; // Only primitive ids, never the regions or their planet.
        static final int LIMIT=8;
        int valid;
        final long[] columns=new long[16];
        final double[] h=new double[16*LIMIT];
    }
    private static final ThreadLocal<Memo> MEMO=ThreadLocal.withInitial(Memo::new);
    /** Membership in [0,1]: the strongest region's ragged outline times the depth band under the ground. */
    public double membership(int bx,int y,int bz) {
        double best=0;
        // Biome fill revisits the same bin for many columns and sections. Reuse its
        // immutable id array (including a miss) without building a list per quart.
        var memo=MEMO.get();
        long bin=key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN));
        if(memo.owner!=memoKey||memo.bin!=bin) {
            memo.ids=bins.get(bin);
            memo.owner=memoKey;
            memo.bin=bin;
            memo.valid=0;
        }
        int[] ids=memo.ids;
        if(ids==null)return 0;
        boolean cached=ids.length<=Memo.LIMIT;
        int slot=((bx>>2)&3)|(((bz>>2)&3)<<2), offset=slot*Memo.LIMIT;
        // Non-biome callers can sample several blocks in one quart. Match the full column.
        long column=(long)bx<<32^(bz&0xffffffffL);
        if(cached&&((memo.valid&(1<<slot))==0||memo.columns[slot]!=column)) {
            for(int i=0;i<ids.length;i++)memo.h[offset+i]=regions.get(ids[i]).horizontal(bx+.5,bz+.5);
            memo.columns[slot]=column;
            memo.valid|=1<<slot;
        }
        // The ground is read at the quart's corner column, the one the biome source has already sampled, so a quart is one band
        // (as in vanilla, where a biome is chosen per 4x4x4) and a biome query costs no extra terrain column.
        int gx=Math.floorDiv(bx,4)*4,gz=Math.floorDiv(bz,4)*4;
        for(int i=0;i<ids.length;i++) {
            double h=cached?memo.h[offset+i]:regions.get(ids[i]).horizontal(bx+.5,bz+.5);if(h<=best)continue;
            double depth=ground.height(gx,gz)-y;
            double m=h*vertical(depth,y);
            if(m>best)best=m;
        }
        return best;
    }
    public boolean claims(int bx,int y,int bz){return membership(bx,y,bz)>=CLAIM;}
    /** The terrain height the vertical band follows, read at the quart's corner column as {@link #membership} reads it. */
    public double ground(int bx,int bz){return ground.height(Math.floorDiv(bx,4)*4,Math.floorDiv(bz,4)*4);}
    /** Test and picture fixture: one region, a flat ground of the given height. {@code radius} is the mean outline radius. */
    public static QuicksilverRegions fixture(double x,double z,double radius,double strike,double heat,long seed,double groundY) {
        var region=new Region(0,0,x,z,radius,1,false,heat,.8,strike,seed);
        return new QuicksilverRegions(List.of(region),(bx,bz)->groundY);
    }
    /** The region whose core column holds this block with the highest horizontal membership, or null. */
    public Region strongest(double bx,double bz) {
        Region best=null;double bh=0;
        for(var r:near((int)Math.floor(bx),(int)Math.floor(bz))){double h=r.horizontal(bx,bz);if(h>bh){bh=h;best=r;}}
        return best;
    }
    /** True when a region's outline can reach this chunk (the hook gate): a conservative superset of {@code claims}. */
    public boolean touches(int minX,int minZ) {
        double cx=minX+8,cz=minZ+8;
        for(var r:near((int)cx,(int)cz)) {
            if(Math.hypot(cx-r.x,cz-r.z)-12<r.reach)return true;
        }
        return false;
    }
    /** The region a chunk belongs to by its centre, for tests and pictures. */
    public Region regionOf(int minX,int minZ){return strongest(minX+8,minZ+8);}
}
