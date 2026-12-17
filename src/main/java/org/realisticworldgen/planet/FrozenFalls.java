package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R214. Frozen waterfalls: the falls the river network already builds, in a climate cold enough to freeze moving water.
 *
 *  Nothing is placed that the waterfall system did not place. A fall is frozen when every column it pours through freezes
 *  moving water by the model's one line ({@link Freezing#freezesMovingWater}): the lip, the curtain and the plunge pool down to
 *  the tail of its gorge. A column's temperature falls with its ground, so the pool at the foot is the warmest part of a fall
 *  and a fall straddling the line runs; and each block of ice is laid only in a column that freezes by itself as well, so no
 *  ice stands anywhere warmer than the line. How hard the freeze is ({@link Freezing#hardness} of the warmest column) says how
 *  much ice the winter has built, never whether there is any.
 *
 *  The frozen fall stands at the lip the river cut: {@link RiverNetwork#fallParameter} bends the frame the ice is laid in
 *  exactly as it bends the lip, the sheet and the pool, and the rock, the recess and the scoured pool are the running fall's
 *  own ({@link FallBlocks}). What changes is the water:
 *  <ul>
 *  <li>the water that ran over the brink freezes where it left the rock, as deep as the river above ran and lumpy, never a
 *      slab; below it the curtain freezes into draperies hanging from the lip, each its own width, reach and bulges, fluted
 *      down their length, thin at the lip and thick at the foot, the long ones reaching the pool and standing on a cone of
 *      spray ice, the short ones tapering out part way down. They thicken the frozen backing where the actual water ran;
 *      gaps between the extra draperies never erase that flowing curtain. A hard freeze adds more overlapping relief;</li>
 *  <li>its skin is white packed ice streaked down its length with clear glaze and, low on a hard fall, blue; its core is
 *      packed and blue ice;</li>
 *  <li>icicles fringe the overflow, the ends of short draperies, the undersides of bulges and the roof of the recess;</li>
 *  <li>the plunge pool and the river above ice over, clear ice drifted with snow (powder snow where the ice lies on the
 *      bed), packed spray ice round the foot, the water under the ice left still; and a block of ice holds back any water
 *      that the frozen curtain used to wall in.</li>
 *  </ul>
 *  Then no water in a frozen fall moves, so a frozen fall throws no spray and makes no sound: the client reads its spray and
 *  roar from moving water standing on a pool ({@code WaterfallSpray}), and there is none.
 *
 *  Vanilla blocks where vanilla is honest (R225): {@code ice}, {@code packed_ice}, {@code blue_ice}, {@code snow_block},
 *  {@code snow} and {@code powder_snow}; the icicle is R210's {@code realistic_worldgen:icicle}, which is what a frozen drip is. */
public final class FrozenFalls {
    /** A fall the climate freezes: where its first lip stands, the warmest and coldest temperature read over it, and the
     *  freeze's hardness. */
    public record Frozen(RiverNetwork.Waterfall fall,int x,int z,double warmest,double coldest,double hardness,int probes) {}
    /** Metres of river above the first lip iced over, before a ragged edge of up to {@link #RAGGED} more. */
    static final double UPSTREAM=22,RAGGED=7;
    /** Metres past the last tier's pool the gorge is iced, before its ragged edge. */
    static final double GORGE=12;
    private static final Object RUNNING=new Object();
    private final PlanetModel model;
    private final Map<Integer,Object> decided=new ConcurrentHashMap<>();
    private final Map<Integer,Curtain[]> curtains=new ConcurrentHashMap<>();
    private volatile List<Frozen> all;

    FrozenFalls(PlanetModel model) {this.model=model;}
    public static FrozenFalls of(PlanetModel model) {return model.frozenFalls();}

    /** The frozen fall this is, or null where it runs. */
    public Frozen frozen(RiverNetwork.Waterfall fall) {
        Object d=decided.get(fall.from());
        if(d==null) {d=decide(fall);decided.putIfAbsent(fall.from(),d);}
        return d instanceof Frozen f?f:null;
    }
    /** Every frozen fall on the planet, in the network's order. */
    public List<Frozen> falls() {
        var built=all;
        if(built==null) synchronized(this) {
            built=all;
            if(built==null) all=built=model.rivers.waterfalls().parallelStream().map(this::frozen).filter(Objects::nonNull).toList();
        }
        return built;
    }

    // ---------------------------------------------------------------- the decision
    /** The alongs, in metres past a tier's lip, and the acrosses, as shares of the pool's half-width, a fall is read at. */
    private static final double[] ACROSS={0,-.55,.55,-.9,.9};
    private Object decide(RiverNetwork.Waterfall fall) {
        var rivers=model.rivers;double L=fall.reachLength();int last=fall.tiers().size()-1;
        // The last pool lies lowest and is warmest: one column says no for most falls.
        if(!Freezing.freezesMovingWater(temperature(fall,fall.tiers().get(last).parameter()+rivers.landing(fall,last)/L,0))) return RUNNING;
        double warmest=Double.NEGATIVE_INFINITY,coldest=Double.POSITIVE_INFINITY;int probes=0;
        for(int k=0;k<=last;k++) {
            var tier=fall.tiers().get(k);
            double landing=rivers.landing(fall,k),length=rivers.poolLength(fall,k),pool=rivers.poolHalfWidth(fall,k),half=rivers.curtainHalfWidth(fall);
            double[] alongs=k==0?new double[]{-UPSTREAM,-8,-2,.5,1.5,RiverNetwork.SHEET,landing,landing+2,(landing+length)/2,length}
                    :new double[]{-2,.5,1.5,RiverNetwork.SHEET,landing,landing+2,(landing+length)/2,length};
            for(double along:alongs) for(double share:ACROSS) {
                double t=tier.parameter()+along/L;
                if(t<=0||t>=1) continue;
                double across=share*(along<=RiverNetwork.SHEET?half:pool);
                double temperature=temperature(fall,t,across);probes++;
                warmest=Math.max(warmest,temperature);coldest=Math.min(coldest,temperature);
                if(!Freezing.freezesMovingWater(temperature)) return RUNNING;
            }
            // Every column of water round the curtain, where the running fall's water moves: sheet, pours and the brink. Were
            // one of them warmer than the line it would run beside the ice.
            double[] climate={warmest,coldest,probes};
            if(!visitCurtainColumns(fall,k,(x,z,along,across)->{
                var column=model.column(x,z);
                if(!Double.isFinite(column.water()))return true;
                double temperature=column.temperature();
                climate[0]=Math.max(climate[0],temperature);climate[1]=Math.min(climate[1],temperature);climate[2]++;
                return Freezing.freezesMovingWater(temperature);
            }))return RUNNING;
            warmest=climate[0];coldest=climate[1];probes=(int)climate[2];
            if(k==last) for(double share:ACROSS) {
                double t=tier.parameter()+(length+GORGE)/L;
                if(t>=1) break;
                double temperature=temperature(fall,t,share*pool);probes++;
                warmest=Math.max(warmest,temperature);coldest=Math.min(coldest,temperature);
                if(!Freezing.freezesMovingWater(temperature)) return RUNNING;
            }
        }
        double[] at=block(fall.from(),fall.parameter(),0);
        return new Frozen(fall,(int)Math.floor(at[0]),(int)Math.floor(at[1]),warmest,coldest,Freezing.hardness(warmest),probes);
    }
    private double temperature(RiverNetwork.Waterfall fall,double t,double across) {
        double[] at=block(fall.from(),Noise.clamp(t,0,1),across);
        return model.column((int)Math.floor(at[0]),(int)Math.floor(at[1])).temperature();
    }
    /** Absolute bound in RiverNetwork.lipOffset: horseshoe <=5 times <=1.8, plus two joint
     *  amplitudes <=4. This expands only the candidate envelope, never the physical membership. */
    static final double LIP_OFFSET_BOUND=17;
    @FunctionalInterface interface CurtainVisitor {boolean visit(int x,int z,double along,double across);}
    /** Wide enough for both tapered channel ends and the tier's plunge; head/rapid factors only
     *  narrow a fall, and falls cannot acquire a migrated/braided centreline. */
    double curtainScanHalfWidth(RiverNetwork.Waterfall fall,int k) {
        var r=model.rivers;
        double widest=Math.max(Math.max(r.width(fall.from(),0,0),r.width(fall.from(),1,0)),
                Math.max(3,1.4*r.curtainHalfWidth(fall)));
        // The channel first incorporates poolCore, then applies its full thread envelope.
        // A neighboring tier's pool can still hold water just above this tier's lip.
        for(int tier=0;tier<fall.tiers().size();tier++)widest=Math.max(widest,r.poolHalfWidth(fall,tier));
        return r.effectiveWidth(fall.from(),widest)+2.5;
    }
    /** Visit actual integer columns in one tier's bent curtain window. The hard nearest-segment
     *  projection can jump, so its synthetic along/across coordinates have no continuous inverse.
     *  Clip the stored segments to a conservatively expanded raw-parameter window, inflate their
     *  box by the bounded lateral swing and width, then ask that very projection for membership.
     *  Only accepted columns reach the expensive sampler. The existing fall-decision cache owns
     *  the result; this adds neither another cache nor a search outside the one tier. */
    boolean visitCurtainColumns(RiverNetwork.Waterfall fall,int k,CurtainVisitor visitor) {
        var r=model.rivers;var grid=model.grid;var tier=fall.tiers().get(k);
        double wide=curtainScanHalfWidth(fall,k),far=Math.max(r.landing(fall,k),RiverNetwork.SHEET)+1.5,L=fall.reachLength();
        double low=Noise.clamp(tier.parameter()+(-1.5-LIP_OFFSET_BOUND)/L,0,1),
                high=Noise.clamp(tier.parameter()+(far+LIP_OFFSET_BOUND)/L,0,1);
        int slot=r.reachSlot(fall.from()),face=grid.face(fall.from());
        double x0=Double.POSITIVE_INFINITY,x1=Double.NEGATIVE_INFINITY,z0=x0,z1=x1;
        for(int j=0;j<RiverNetwork.STEPS;j++) {
            double a=Math.max(low*RiverNetwork.STEPS,j),b=Math.min(high*RiverNetwork.STEPS,j+1);
            if(a>b)continue;
            for(double at:new double[]{a-j,b-j}) {
                double gx=Noise.lerp(r.smX(slot,j),r.smX(slot,j+1),at),gz=Noise.lerp(r.smZ(slot,j),r.smZ(slot,j+1),at);
                double[] p=grid.block(face,gx,gz);
                x0=Math.min(x0,p[0]);x1=Math.max(x1,p[0]);z0=Math.min(z0,p[1]);z1=Math.max(z1,p[1]);
            }
        }
        double margin=wide+RiverNetwork.MEANDER_CAP*model.config.cellWidth()+1;
        for(int z=(int)Math.floor(z0-margin);z<=(int)Math.ceil(z1+margin);z++)
            for(int x=(int)Math.floor(x0-margin);x<=(int)Math.ceil(x1+margin);x++) {
                var p=grid.facePoint(x,z);if(p.face()!=face)continue;
                double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
                long projection=r.project(fall.from(),gx,gz);
                double along=(r.fallParameter(fall.from(),projection)-tier.parameter())*L;
                if(along< -1.5||along>far)continue;
                double across=RiverNetwork.side(projection)*Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
                if(Math.abs(across)>wide)continue;
                if(!visitor.visit(x,z,along,across))return false;
            }
        return true;
    }
    /** The block position a reach parameter and a signed distance across the channel stand at. */
    double[] block(int from,double t,double across) {
        var rivers=model.rivers;var grid=model.grid;int face=grid.face(from);double L=rivers.reachLength(from);
        var p=rivers.point(from,t);var a=rivers.point(from,Math.max(0,t-2/L));var b=rivers.point(from,Math.min(1,t+2/L));
        double[] P=grid.block(face,p.x(),p.z()),A=grid.block(face,a.x(),a.z()),B=grid.block(face,b.x(),b.z());
        double tx=B[0]-A[0],tz=B[1]-A[1],len=Math.max(1e-9,Math.hypot(tx,tz));
        return new double[]{P[0]-tz/len*across,P[1]+tx/len*across};
    }

    // ---------------------------------------------------------------- where a column stands in a frozen fall
    /** A column inside a frozen fall's reach: the fall, its curtains, and the column's frame, as metres along the river past the
     *  first lip (negative above it, on the fall's own reach or the reach flowing into it) and signed metres across. */
    record Place(Frozen frozen,Curtain[] curtains,double metres,double across) {
        double along(int k) {
            var tiers=frozen.fall.tiers();
            return metres-(tiers.get(k).parameter()-tiers.getFirst().parameter())*frozen.fall.reachLength();
        }
        /** Whether the column lies where any tier's curtain, cone or icicles can stand. */
        boolean curtain() {
            for(int k=0;k<curtains.length;k++) if(curtains[k].near(along(k),across)) return true;
            return false;
        }
        /** Whether the column lies on the iced reach: the river above the first lip to the gorge past the last pool, each end
         *  ragged, as ice on a river ends. */
        boolean iced(PlanetModel model,int x,int z) {
            double edge=Noise.value(frozen.fall.from()*0x2545F4914F6CDD1DL,x/9.,.5,z/9.)*.5+.5;
            int last=curtains.length-1;
            return along(0)>-UPSTREAM-RAGGED*edge&&along(last)<model.rivers.poolLength(frozen.fall,last)+GORGE+RAGGED*edge;
        }
    }
    /** The frozen fall a column stands in, found the way the recess behind a fall is: the fall cells of the seven by seven cells
     *  round it. A lip often stands a few metres below the head of its reach, so the river above it is the reach that flows in,
     *  and the gorge below the last pool can run on into the reach it flows on to: both are read too. */
    Place locate(int x,int z) {
        var grid=model.grid;var rivers=model.rivers;var drainage=model.drainage;
        var point=grid.facePoint(x,z);int face=point.face();
        double gx=(point.u()+1)*grid.n*.5-.5,gz=(point.v()+1)*grid.n*.5-.5;
        double width=model.config.cellWidth();
        Place best=null;
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int cell=grid.index(face,(int)Math.round(gx)+dx,(int)Math.round(gz)+dz);
            if(!rivers.contains(cell)||grid.face(cell)!=face) continue;
            var own=rivers.waterfall(cell);var frozen=own==null?null:frozen(own);
            if(frozen!=null) {
                long projection=rivers.project(cell,gx,gz);
                double t=rivers.fallParameter(cell,projection);
                if(t>0&&t<1) best=nearer(best,frozen,(t-own.parameter())*own.reachLength(),projection,width);
                // The gorge running on past the reach's end.
                int below=drainage.downstream(cell);
                if(below>=0&&rivers.contains(below)&&grid.face(below)==face) {
                    var last=own.tiers().getLast();int k=own.tiers().size()-1;
                    if((1-last.parameter())*own.reachLength()<rivers.poolLength(own,k)+GORGE+RAGGED+1) {
                        long p=rivers.project(below,gx,gz);double tb=rivers.fallParameter(below,p);
                        if(tb>0&&tb<1) best=nearer(best,frozen,(1-own.parameter())*own.reachLength()+tb*rivers.reachLength(below),p,width);
                    }
                }
            }
            // The river above a lip near its reach's head.
            int into=drainage.downstream(cell);
            if(into<0||!rivers.contains(into)||grid.face(into)!=face) continue;
            var fall=rivers.waterfall(into);
            if(fall==null||fall.parameter()*fall.reachLength()>UPSTREAM+RAGGED+1) continue;
            var above=frozen(fall);
            if(above==null) continue;
            long projection=rivers.project(cell,gx,gz);
            double t=rivers.fallParameter(cell,projection);
            if(t>0&&t<1) best=nearer(best,above,-(1-t)*rivers.reachLength(cell)-fall.parameter()*fall.reachLength(),projection,width);
        }
        return best;
    }
    private Place nearer(Place best,Frozen frozen,double metres,long projection,double cellWidth) {
        double across=RiverNetwork.side(projection)*Math.sqrt(RiverNetwork.distanceSquared(projection))*cellWidth;
        var set=curtains(frozen);var place=new Place(frozen,set,metres,across);
        int last=set.length-1;
        if(place.along(0)<-UPSTREAM-RAGGED-1||place.along(last)>model.rivers.poolLength(frozen.fall,last)+GORGE+RAGGED+1) return best;
        double wide=0;for(var c:set) wide=Math.max(wide,Math.max(c.pool,c.reachAcross));
        if(Math.abs(across)>wide+4) return best;
        return best==null||Math.abs(across)<Math.abs(best.across)?place:best;
    }
    /** The frozen fall whose iced reach holds a column, or null: its curtain, its pools and the river above and the gorge below
     *  it that the winter ices over. Whether the column itself freezes is its own temperature's to say. */
    public Frozen at(int x,int z) {
        if(!model.rivers.nearFall(model.grid.cellAt(x,z))) return null;
        var place=locate(x,z);
        return place==null||!place.iced(model,x,z)&&!place.curtain()?null:place.frozen;
    }
    /** Metres above a lip a running fall keeps its water open. */
    public static final double BRINK=8;
    /** Whether a column lies at the brink of a fall that runs: from {@link #BRINK} metres above any tier's lip to just past it,
     *  across its curtain and a few metres either side. Near the line the river above a fall can freeze while the fall itself,
     *  lower and warmer, runs; the fast water at the brink stays open, which the biome source keeps by not naming that water a
     *  frozen river, whose winter would freeze the still water feeding the curtain and drain it. */
    public boolean openBrink(int x,int z) {
        var grid=model.grid;var rivers=model.rivers;var drainage=model.drainage;
        if(!rivers.nearFall(grid.cellAt(x,z))) return false;
        var point=grid.facePoint(x,z);int face=point.face();
        double gx=(point.u()+1)*grid.n*.5-.5,gz=(point.v()+1)*grid.n*.5-.5;
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int cell=grid.index(face,(int)Math.round(gx)+dx,(int)Math.round(gz)+dz);
            if(!rivers.contains(cell)||grid.face(cell)!=face) continue;
            var own=rivers.waterfall(cell);
            if(own!=null&&frozen(own)==null&&brink(own,cell,gx,gz,false)) return true;
            int into=drainage.downstream(cell);
            if(into<0||!rivers.contains(into)||grid.face(into)!=face) continue;
            var fall=rivers.waterfall(into);
            if(fall!=null&&fall.parameter()*fall.reachLength()<=BRINK+1&&frozen(fall)==null&&brink(fall,cell,gx,gz,true)) return true;
        }
        return false;
    }
    private boolean brink(RiverNetwork.Waterfall fall,int reach,double gx,double gz,boolean above) {
        var rivers=model.rivers;
        long projection=rivers.project(reach,gx,gz);
        double t=rivers.fallParameter(reach,projection);
        if(t<=0||t>=1) return false;
        double across=Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
        if(across>rivers.curtainHalfWidth(fall)+4) return false;
        double first=fall.tiers().getFirst().parameter(),L=fall.reachLength();
        double metres=above?-(1-t)*rivers.reachLength(reach)-first*L:(t-first)*L;
        for(var tier:fall.tiers()) {
            double along=metres-(tier.parameter()-first)*L;
            if(along>=-BRINK&&along<=RiverNetwork.SHEET+2) return true;
        }
        return false;
    }
    Curtain[] curtains(Frozen frozen) {
        var set=curtains.get(frozen.fall.from());
        if(set==null) {
            set=new Curtain[frozen.fall.tiers().size()];
            for(int k=0;k<set.length;k++) set[k]=new Curtain(model,frozen,k);
            curtains.putIfAbsent(frozen.fall.from(),set);
        }
        return set;
    }

    // ---------------------------------------------------------------- the form of one tier's frozen curtain
    /** One tier's ice, in its lip's frame: along is metres past the bent lip, across metres from the centreline. */
    static final class Curtain {
        final int top,bottom,height,brink;
        final double half,landing,pool,hardness,reachAlong,reachAcross;
        final long seed;
        final double[] centre,width,reach,thin,thick,coneAlong,coneRadius,coneHeight;
        final boolean[] main;
        Curtain(PlanetModel model,Frozen frozen,int k) {
            var fall=frozen.fall;var rivers=model.rivers;var tier=fall.tiers().get(k);
            top=tier.top();bottom=tier.bottom();height=top-bottom;hardness=frozen.hardness;
            half=rivers.curtainHalfWidth(fall);landing=rivers.landing(fall,k);pool=rivers.poolHalfWidth(fall,k);
            seed=Noise.mix(model.seed*0x6C8E9CF570932BD5L^fall.from()*0x9E3779B97F4A7C15L^(k+1)*0xD1B54A32D192ED03L);
            // How deep the river ran over the brink: the bed of the pool above, a metre and a half behind the lip.
            double[] behind=model.frozenFalls().block(fall.from(),Noise.clamp(tier.parameter()-1.5/fall.reachLength(),0,1),0);
            brink=Math.clamp(top-(int)Math.floor(model.column((int)Math.floor(behind[0]),(int)Math.floor(behind[1])).height()),1,Math.max(1,height-1));
            var cs=new ArrayList<double[]>();
            // Draperies across the lip, left to right: each its own half-width, and either a long column reaching the pool or a
            // short drapery that tapers out part way down. Where the water ran thin between them there is air, more of it near
            // the line; a hard freeze overlaps them into a wall.
            double u=-half-.4-.8*r(0);int i=1;
            while(u<half+.4&&i<200) {
                double w=(.6+1.4*r(i*8+1))*(.8+.4*hardness);
                boolean full=height>=3&&r(i*8+2)<.3+.55*hardness;
                double reach=full?1:.18+.62*r(i*8+3);
                double thin=.7+.8*r(i*8+4);
                double thick=full?Math.min(7.5,1.4+.11*height*(.45+.75*hardness)+1.2*r(i*8+5)):thin+.9*reach;
                double c=u+w;
                double gap=hardness>.75&&r(i*8+6)<.6?-.5*w:r(i*8+6)<.25+.45*(1-hardness)?.5+1.5*r(i*8+7):0;
                double along=Math.min(thick*.7+.5,Math.max(landing,1.5));
                double radius=Math.min(6.5,1+w*.8+.07*height*(.4+.8*hardness));
                double rise=Math.min(.55*height,1+.2*height*(.5+.5*hardness));
                cs.add(new double[]{c,w,reach,thin,thick,full?1:0,along,full&&height>=4?radius:0,rise});
                u=c+w+gap;i++;
            }
            int n=cs.size();
            centre=new double[n];width=new double[n];reach=new double[n];thin=new double[n];thick=new double[n];main=new boolean[n];
            coneAlong=new double[n];coneRadius=new double[n];coneHeight=new double[n];
            double far=1.8,wide=half+1;
            for(int j=0;j<n;j++) {
                double[] c=cs.get(j);
                centre[j]=c[0];width[j]=c[1];reach[j]=c[2];thin[j]=c[3];thick[j]=c[4];main[j]=c[5]>0;coneAlong[j]=c[6];coneRadius[j]=c[7];coneHeight[j]=c[8];
                far=Math.max(far,Math.max(thick[j]*1.3,coneAlong[j]+coneRadius[j]*1.2));
                wide=Math.max(wide,Math.abs(centre[j])+Math.max(width[j]*1.9*1.2,coneRadius[j]*1.2));
            }
            reachAlong=far+1;reachAcross=wide+1;
        }
        private double r(int k) {return Noise.unit(seed^k*0x94D049BB133111EBL);}
        /** Whether a column's frame can hold any of this tier's curtain, cone or icicles. */
        boolean near(double along,double across) {
            return along>-4.8&&along<reachAlong&&Math.abs(across)<reachAcross;
        }
        /** Metres out from the lip the curtain's ice stands at this across and level; 0 where there is none. */
        double out(double across,int y) {
            if(y>top||y<=bottom) return 0;
            int d=top-y;double s=height<=1?1:d/(double)(height-1);
            double best=0;
            for(int i=0;i<centre.length;i++) {
                if(!main[i]&&s>=reach[i]) continue;
                double taper=main[i]?1:Math.sqrt(Math.max(0,1-Math.pow(s/reach[i],3)));
                double hw=width[i]*(1+(main[i]?.9:.35)*s)*(.55+.45*taper)*(1+.18*Noise.value(seed^i*0x3C6EF372FE94F82BL,y/3.1,.3,.7));
                double x=(across-centre[i])/hw;
                if(Math.abs(x)>=1) continue;
                double lobe=1+.28*Noise.value(seed^i*0xA54FF53A5F1D36F1L,y/2.6,.5,.1);
                best=Math.max(best,(thin[i]+(thick[i]-thin[i])*Math.pow(s,1.6))*lobe*Math.sqrt(1-x*x)*taper);
            }
            // The overflow: the water that ran over the brink, as deep as the river above it was, frozen where it left the rock.
            // Lumpy both across and down, so its face is bulges and hollows and never a slab.
            if(d<=brink&&Math.abs(across)<=half+.3) {
                double lump=.5+.5*Noise.value(seed^0x51L,across/2.,y/1.7,.4);
                best=Math.max(best,(d==0?1.:.6)+(.4+2.4*lump*lump)*(.75+.35*hardness)*(1-.35*d/(double)(brink+1)));
            }
            return best;
        }
        /** Whether the cone of spray ice at a long column's foot stands at this frame and level. */
        boolean cone(double along,double across,int y) {
            int z=y-bottom;
            if(z<0) return false;
            for(int i=0;i<centre.length;i++) {
                if(coneRadius[i]<=0||z>coneHeight[i]) continue;
                double da=along-coneAlong[i],du=across-centre[i];
                double wobble=1+.15*Noise.value(seed^i*0x510E527FADE682D1L,Math.atan2(da,du)*1.3,z/2.,.2);
                if(Math.hypot(da,du)<coneRadius[i]*Math.pow(1-z/(coneHeight[i]+1),.9)*wobble) return true;
            }
            return false;
        }
    }

    // ---------------------------------------------------------------- blocks
    private static final int NONE=0,SKIN=1,CORE=2,CONE=3;
    private static int form(Place place,int y) {
        int best=NONE;
        for(int k=0;k<place.curtains.length;k++) {
            var c=place.curtains[k];double along=place.along(k);
            if(!c.near(along,place.across)) continue;
            if(along>-.5&&y>c.bottom&&y<=c.top) {
                double out=c.out(place.across,y);
                if(along<out) return along>out-1.1?SKIN:CORE;
            }
            if(c.cone(along,place.across,y)) best=CONE;
        }
        return best;
    }
    /** The codes a column of a frozen fall lays, from the running fall's codes; the running codes where the column is not in a
     *  frozen fall or does not itself freeze moving water. */
    FallBlocks.Column freeze(int x,int z,PlanetModel.Sample s,FallBlocks.Column liquid) {
        if(!Freezing.freezesMovingWater(s.temperature())) return liquid;
        var place=locate(x,z);
        if(place==null) return liquid;
        var frozen=place.frozen;var fall=frozen.fall;
        int ground=(int)Math.floor(s.height());
        boolean wet=Double.isFinite(s.water())&&s.water()>s.height();
        int level=wet?(int)Math.floor(Double.isFinite(s.fallingWater())?s.riverWater():s.water()):ground;
        int lo=level-1,hi=level+2;
        if(liquid!=null) {lo=Math.min(lo,liquid.lo());hi=Math.max(hi,liquid.hi()+1);}
        boolean curtain=false;
        for(int k=0;k<place.curtains.length;k++) {
            var c=place.curtains[k];
            if(c.near(place.along(k),place.across)) {hi=Math.max(hi,c.top+1);curtain=true;}
        }
        boolean iced=place.iced(model,x,z);
        if(!iced&&!curtain) return liquid;
        int n=hi-lo+1;
        int[] base=new int[n],codes=new int[n];boolean[] explicit=new boolean[n];
        for(int y=lo;y<=hi;y++) {
            int c=liquid==null?-1:liquid.at(y);
            explicit[y-lo]=c>=0;base[y-lo]=c>=0?c:FallBlocks.ordinary(s,y);
        }
        double hardness=frozen.hardness;
        for(int y=hi;y>=lo;y--) {
            int b=base[y-lo],code;
            if(b==FallBlocks.ROCK) code=b;
            else if(b==FallBlocks.SOURCE) {
                int above=y<hi?base[y+1-lo]:FallBlocks.ordinary(s,y+1);
                if(above==FallBlocks.SOURCE||above==FallBlocks.ROCK||!iced&&form(place,y)==NONE) code=b;
                else code=surface(place,x,y,z,y>lo&&base[y-1-lo]==FallBlocks.ROCK);
            } else {
                int form=form(place,y);
                if(form!=NONE) code=material(place,form,x,y,z);
                else if(FallBlocks.water(b)) {
                    // Freeze the water the running fall actually placed, across its real bent lip and
                    // all the way to its pool. Optional short draperies used to replace the remaining
                    // moving water with AIR: a near-line fall could lose both lower wings entirely.
                    // The stochastic forms add relief to this backing; they do not decide whether a
                    // physically flowing part of a completely frozen fall has any ice at all.
                    code=material(place,SKIN,x,y,z);
                } else code=b;
            }
            codes[y-lo]=code;
        }
        // A hard winter thickens the ice on still water to two blocks.
        if(hardness>.55) for(int y=hi;y>lo;y--)
            if(FallBlocks.frozen(codes[y-lo])&&base[y-lo]==FallBlocks.SOURCE&&base[y-1-lo]==FallBlocks.SOURCE&&codes[y-1-lo]==FallBlocks.SOURCE) codes[y-1-lo]=FallBlocks.ICE;
        // Snow drifted deeper on the drifts, and icicles under the ice and the rock.
        long seed=Noise.mix(model.seed^fall.from()*0xC2B2AE3D27D4EB4FL);
        for(int y=hi-1;y>lo;y--) {
            int above=codes[y+1-lo];
            if(codes[y-lo]!=FallBlocks.AIR) continue;
            int below=codes[y-1-lo];
            if(below==FallBlocks.SNOW_BLOCK&&base[y-1-lo]==FallBlocks.SOURCE) {
                double drift=drift(seed,x,y-1,z);
                if(drift>.82-.1*hardness) {codes[y-lo]=FallBlocks.SNOW+1+(drift>.9?1:0);continue;}
            }
            if(!curtain||!(FallBlocks.frozen(above)&&above!=FallBlocks.POWDER_SNOW||above==FallBlocks.ROCK)) continue;
            if(!icicleZone(place,y)) continue;
            double chance=above==FallBlocks.ROCK?.3+.35*hardness:.6+.2*(1-hardness);
            if(Noise.unit(seed^x*0x9E3779B97F4A7C15L^y*0x632BE59BD9B4E019L^z*0x85157AF5D66D8415L)>=chance) continue;
            int length=1+(int)(3*Noise.unit(seed*31^x*0x85157AF5D66D8415L^y*0x9E3779B97F4A7C15L^z*0x632BE59BD9B4E019L));
            int room=0;
            while(room<length&&y-room>lo&&codes[y-room-lo]==FallBlocks.AIR&&codes[y-room-1-lo]==FallBlocks.AIR) room++;
            if(room==0) continue;
            for(int j=0;j<room;j++)
                codes[y-j-lo]=j==room-1?FallBlocks.ICICLE_TIP:j==0?FallBlocks.ICICLE_BASE:FallBlocks.ICICLE_MIDDLE;
            y-=room;
        }
        boolean any=false;
        for(int i=0;i<n;i++) {
            if(!explicit[i]&&codes[i]==base[i]) codes[i]=-1; else any=true;
        }
        return any?new FallBlocks.Column(lo,hi,codes):liquid;
    }
    /** Where under a curtain icicles hang: the overflow and the draperies over the pool, and the recess behind. */
    private static boolean icicleZone(Place place,int y) {
        for(int k=0;k<place.curtains.length;k++) {
            var c=place.curtains[k];double along=place.along(k);
            if(y>c.bottom+1&&y<c.top&&along>-4.8&&along<c.reachAlong&&Math.abs(place.across)<=c.half+1.5) return true;
        }
        return false;
    }
    private static double drift(long seed,int x,int y,int z) {
        return Noise.clamp(.5+.5*Noise.value(seed^0xD71F7L,x/6.5,y/4.,z/6.5)+.18*(Noise.unit(seed^x*0x9E3779B97F4A7C15L^z*0x632BE59BD9B4E019L)-.5),0,1);
    }
    /** The top of still water in a frozen fall: packed spray ice round the curtain's foot, clear ice, and snow drifted over it. */
    private int surface(Place place,int x,int y,int z,boolean onBed) {
        var frozen=place.frozen;
        for(int k=0;k<place.curtains.length;k++) {
            var c=place.curtains[k];double along=place.along(k);
            if(y!=c.bottom||!c.near(along,place.across)) continue;
            if(c.cone(along,place.across,y+1)||along>-.5&&along<c.out(place.across,y+1)+1.5&&Math.abs(place.across)<=c.half+1) return FallBlocks.PACKED_ICE;
        }
        long seed=Noise.mix(model.seed^frozen.fall.from()*0xC2B2AE3D27D4EB4FL);
        double drift=drift(seed,x,y,z),snowy=.38+.22*frozen.hardness;
        if(drift<=1-snowy) return FallBlocks.ICE;
        return onBed&&drift>.93?FallBlocks.POWDER_SNOW:FallBlocks.SNOW_BLOCK;
    }
    /** The ice of a curtain or a cone at a block. */
    private int material(Place place,int form,int x,int y,int z) {
        var frozen=place.frozen;
        long seed=Noise.mix(model.seed^frozen.fall.from()*0x9FB21C651E98DF25L);
        if(form==CONE) {
            // Spray freezes white over the foot and snow lies on its upper face.
            int above=form(place,y+1);
            if(above==NONE&&Noise.unit(seed^x*0x9E3779B97F4A7C15L^y*0x85157AF5D66D8415L^z*0x632BE59BD9B4E019L)<.55) return FallBlocks.SNOW_BLOCK;
            return FallBlocks.PACKED_ICE;
        }
        double share=0;
        for(int k=0;k<place.curtains.length;k++) {
            var c=place.curtains[k];
            if(y>c.bottom&&y<=c.top&&c.near(place.along(k),place.across)) share=Math.max(share,(c.top-y)/(double)Math.max(1,c.height));
        }
        if(form==CORE) return share>.35&&frozen.hardness>.3?FallBlocks.BLUE_ICE:FallBlocks.PACKED_ICE;
        // Streaks down the face: slow in height, quick across, so each runs down a column of the curtain.
        double streak=.5+.5*Noise.value(seed^0x57EAL,x/1.3,y/5.5,z/1.3);
        if(streak<.3) return FallBlocks.ICE;
        if(streak>.74-.3*frozen.hardness*share) return FallBlocks.BLUE_ICE;
        // Snow caught on the overflow's top.
        if(form(place,y+1)==NONE&&y==topOf(place,y)&&Noise.unit(seed^x*0x632BE59BD9B4E019L^z*0x9E3779B97F4A7C15L)<.45) return FallBlocks.SNOW_BLOCK;
        return FallBlocks.PACKED_ICE;
    }
    private static int topOf(Place place,int y) {
        for(var c:place.curtains) if(c.top==y) return y;
        return Integer.MIN_VALUE;
    }
}
