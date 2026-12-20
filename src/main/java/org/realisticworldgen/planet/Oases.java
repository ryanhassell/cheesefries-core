package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicIntegerArray;

public final class Oases {
    /** How far apart two oases stand at least, in metres, capped by the planet. */
    static final double SPACING_METRES=5000;
    /** Groundwater (the model's own surfacing-water field, 0..1) an oasis needs, times dryness. */
    public static final double WATER_MIN=.10;
    /** The ground is desert only drier than this (the dune seas' own line) and not frozen. */
    static final double WET=Dunes.WET;
    /** The dune field's own strength at a cell at which the ground under an oasis is SAND rather than a stony reg. */
    static final double DUNE_GROUND=.25;
    /** Pond radius range, in blocks, how much longer it is along the wind, and the green's reach past the shore. */
    static final double POND_MIN=8,POND_SPREAD=16,STRETCH=1.35,GREEN_MIN=42,GREEN_SPREAD=70;

    static final double BOWL=.10,BOWL_CURVE=1.35,BOWL_WANDER=.45,BOWL_WOBBLE=.30,BOWL_WOBBLE_LONG=37;
    /** Gradient the cut may steepen to past the green, and the blocks over which it then LETS GO of the ground entirely.
     *
     *  The letting-go is the point. A cut that keeps climbing at a fixed gradient however far out it is read draws a CONE:
     *  on MEDIUM's oasis 1 the section showed the desert's own hillside sliced into a dead straight ramp for two hundred
     *  blocks, which is a machine-made edge (R168) and a rampart in reverse. Past the green the cut fades to nothing over
     *  {@link #OUT_FADE} blocks, so the hollow ends in the desert and the desert beyond it is its own ground. It only ever
     *  takes ground DOWN, at either end of the fade. */
    static final double OUTWARD=.25,OUT_FADE=110;
    static final int RIM=3;
    /** The slope the dunes grow back at beyond the green, as a tangent: a dune's own windward slope. */
    static final double CLEAR=DesertDunes.TAN_STOSS;
    /** The blocks of pond a column's influence can be read over: the green, the bowl and the dunes growing back beyond it. */
    static final double INFLUENCE=POND_MIN+POND_SPREAD+GREEN_MIN+GREEN_SPREAD+DesertDunes.HEIGHT_LINEAR/DesertDunes.TAN_STOSS+40;
    /** How far from an oasis's middle its green at the water can be, in blocks: the widest pond along its stretch, and more. */
    public static final double POND_REACH=(POND_MIN+POND_SPREAD)*2*STRETCH+24;
    private static final long SALT=0x0A515L;

    /** What desert an oasis stands in. */
    public enum Ground {DUNES,STONY}
    /** One oasis, in face-local blocks (x, z), with its world position (wx, wz) for the locator. */
    public record Oasis(int id,int face,double x,double z,double wx,double wz,double radius,double heading,double green,
                        int depth,double water,Ground ground) {}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    private final double half;
    private final List<Oasis> oases;
    /** Per cell, the oases whose influence reaches it. */
    private final int[][] index;
    /** The pond level per oasis, read off the sampler the first time it is needed: MIN_VALUE until then. One int written
     *  once. Concurrent samples may overlap, and the first completed value wins. */
    private final AtomicIntegerArray levels;
    private final String census;

    public static Oases of(PlanetModel model) {return model.oases();}

    Oases(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;half=config.side()*.5;
        int count=grid.count,sea=config.seaLevel();double cw=config.cellWidth();
        var dunes=model.dunes();
        int[] channel=new int[count];Arrays.fill(channel,9);
        {
            int[] queue=new int[count];int head=0,tail=0;
            for(int i=0;i<count;i++) if(model.rivers.contains(i)||model.lakes.lake(i)>=0) {channel[i]=0;queue[tail++]=i;}
            while(head<tail) {
                int at=queue[head++];
                if(channel[at]>=8) continue;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(channel[to]<=channel[at]+1) continue;
                    channel[to]=channel[at]+1;queue[tail++]=to;
                }
            }
        }
        // Channels and lakes kept this many cells off: at least two, and at least 150 m, so the pond's bowl and its
        // green are never inside a valley the river network will re-grade.
        int clear=(int)Math.max(2,Math.ceil(150/cw));
        double[] score=new double[count];
        int[] stage=new int[5];// land, dry desert, off water, with groundwater, sited
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea+Shores.BERM+4) continue;
            stage[0]++;
            double dry=Noise.clamp((WET-model.moisture(i))/(WET*.5),0,1);
            double unfrozen=Noise.smooth(Noise.clamp((model.temperature(i)-SubBiomes.SALT_FROST)/Yardangs.FROST_BAND,0,1));
            if(dry<=0||unfrozen<=0) continue;
            if(model.sediment(i)==Sediment.EVAPORITE.ordinal()) continue;
            // A desert: a dune field's sand, or a reg -- dry, gentle ground the dry-country line calls desert.
            boolean sand=dunes.cellField(i)>=DUNE_GROUND;
            if(!sand&&loose(model,i)<.5) continue;
            stage[1]++;
            if(channel[i]<clear) continue;
            stage[2]++;
            double water=model.geology.groundwater(i)*dry*unfrozen;
            if(water<WATER_MIN) continue;
            stage[3]++;
            score[i]=water;
        }
        int spacing=(int)Math.clamp(Math.round(Math.min(SPACING_METRES,config.side()/8.0)/cw),2,40);
        var found=new ArrayList<Oasis>();
        for(int i=0;i<count;i++) {
            if(score[i]<=0) continue;
            boolean top=true;
            for(int dz=-spacing;dz<=spacing&&top;dz++) for(int dx=-spacing;dx<=spacing;dx++) {
                if(dx*dx+dz*dz>spacing*spacing) continue;
                int j=grid.neighbor(i,dx,dz);
                if(j==i) continue;
                if(score[j]>score[i]||score[j]==score[i]&&j<i) {top=false;break;}
            }
            if(!top) continue;
            long h=Noise.mix(seed^SALT^(long)i*0x9E3779B97F4A7C15L);
            double jitter=Math.min(.3*cw,90);
            double x=grid.u(i)*half+(Noise.unit(h^1)-.5)*2*jitter,z=grid.v(i)*half+(Noise.unit(h^2)-.5)*2*jitter;
            double strength=Noise.clamp((score[i]-WATER_MIN)/.5,0,1);
            double radius=POND_MIN+POND_SPREAD*(.35*strength+.65*Noise.unit(h^3));
            double green=radius+GREEN_MIN+GREEN_SPREAD*(.5*strength+.5*Noise.unit(h^4));
            int depth=2+(int)Math.round(2*strength+Noise.unit(h^5));
            boolean sand=dunes.cellField(i)>=DUNE_GROUND;
            double[] world=config.topology()==PlanetConfig.Topology.CUBE
                    ?grid.block(grid.face(i),(x/half+1)*grid.n*.5-.5,(z/half+1)*grid.n*.5-.5):new double[]{x,z};
            found.add(new Oasis(found.size(),grid.face(i),x,z,world[0],world[1],radius,Winds.headingAt(model,i),green,depth,
                    score[i],sand?Ground.DUNES:Ground.STONY));
        }
        oases=List.copyOf(found);
        stage[4]=oases.size();
        levels=new AtomicIntegerArray(oases.size());
        for(int i=0;i<levels.length();i++) levels.set(i,Integer.MIN_VALUE);
        var lists=new ArrayList<List<Integer>>(count);
        index=new int[count][];
        var building=new java.util.HashMap<Integer,List<Integer>>();
        int r=(int)Math.ceil(INFLUENCE/cw)+1;
        for(var o:oases) {
            int cell=grid.index(o.face(),(int)Math.floor((o.x()/half+1)*.5*grid.n),(int)Math.floor((o.z()/half+1)*.5*grid.n));
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
                int j=grid.neighbor(cell,dx,dz);
                if(config.topology()==PlanetConfig.Topology.CUBE&&grid.face(j)!=o.face()) continue;
                building.computeIfAbsent(j,k->new ArrayList<>()).add(o.id());
            }
        }
        for(var e:building.entrySet()) index[e.getKey()]=e.getValue().stream().mapToInt(Integer::intValue).distinct().toArray();
        int inErg=0;for(var o:oases) if(o.ground()==Ground.DUNES) inErg++;
        census=String.format(Locale.ROOT,"%d oases from %d land cells, %d dry unfrozen desert off every pan, %d clear of every "
                        +"channel and lake, %d where the water table surfaces; %d in a dune field, %d on stony desert",
                oases.size(),stage[0],stage[1],stage[2],stage[3],inErg,oases.size()-inErg);
        lists.clear();
    }

    public List<Oasis> oases() {return oases;}
    public String census() {return census;}
    public boolean touches(int cell) {return index[cell]!=null;}
    public boolean touches(double blockX,double blockZ) {return index[grid.cellAt(blockX,blockZ)]!=null;}

    // ================================================================== geometry
    /** A column's place relative to an oasis: {@code r} is its distance from the centre over the pond's own radius in
     *  that direction (under one is water), {@code shore} the blocks from the waterline outward (negative inside), and
     *  {@code out} the blocks from the waterline to the green's edge in that direction. */
    public record Place(Oasis oasis,double r,double shore,double out) {}
    /** The oasis a column is nearest the water of, and where the column is relative to it, or null off every oasis. */
    public Place place(int face,double u,double v) {
        int cell=grid.index(face,(int)Math.round((u+1)*grid.n*.5-.5),(int)Math.round((v+1)*grid.n*.5-.5));
        int[] list=index[cell];
        if(list==null) return null;
        Place best=null;
        for(int id:list) {
            var o=oases.get(id);
            if(config.topology()==PlanetConfig.Topology.CUBE&&face!=o.face()) continue;
            var p=place(o,u*half,v*half);
            if(best==null||p.shore()<best.shore()) best=p;
        }
        return best;
    }
    public Place place(double blockX,double blockZ) {var p=grid.facePoint(blockX,blockZ);return place(p.face(),p.u(),p.v());}
    private Place place(Oasis o,double lx,double lz) {
        double dx=lx-o.x(),dz=lz-o.z();
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            int side=config.side();dx-=side*Math.rint(dx/side);dz-=side*Math.rint(dz/side);
        }
        double cs=Math.cos(o.heading()),sn=Math.sin(o.heading());
        double along=(dx*cs+dz*sn)/STRETCH,across=-dx*sn+dz*cs;
        double dist=Math.hypot(along,across);
        double ux=dist<1e-6?1:along/dist,uz=dist<1e-6?0:across/dist;
        long s=seed^SALT^(long)o.id()*0x632BE59BD9B4E019L;
        // The outline: a radius that wanders with direction, read on the unit circle so it closes on itself, two octaves
        // so a pond has bays and a spit rather than the ellipse the stretch alone would draw (R168).
        double outline=o.radius()*(1+.24*Noise.value(s,ux*1.1+7,uz*1.1+3,0)+.11*Noise.value(s^0x2L,ux*2.9+1,uz*2.9+5,0));
        double reach=(o.green()-o.radius())*(1+.30*Noise.value(s^0x4L,ux*1.4+2,uz*1.4+9,0)
                +.14*Noise.value(s^0x6L,ux*4.1+3,uz*4.1+1,0));
        // Blocks along the ground, not along the stretched axis: the stretch is the pond's shape, not a unit of length.
        double scale=Math.hypot(ux*STRETCH,uz);
        double shore=(dist-outline)*scale;
        return new Place(o,dist/outline,shore,Math.max(8,reach));
    }

    /** The level of an oasis's water: ONE whole block for the whole pond, a block under the lowest ground the model has
     *  across the hollow, read off the sampler with this rule left out of it. */
    public int level(Oasis o) {
        int id=o.id();
        int known=levels.get(id);
        if(known!=Integer.MIN_VALUE) return known;
        // The level slot belongs to this planet. Resolve the same local pond on a cold
        // lookup as on a cache hit, even if the caller retained a different world's ID.
        o=oases.get(id);
        // A read of the sampler that came back round to this oasis before its level was known -- some rule inside the
        // sampler asking for a column in the pond -- is given the coarse ground's level rather than recursing for ever.
        // Nothing here should do it (the read below leaves the oasis out), and a level made this way is never stored.
        if(computing.get()[0]) {
            int cell=grid.index(o.face(),(int)Math.floor((o.x()/half+1)*.5*grid.n),(int)Math.floor((o.z()/half+1)*.5*grid.n));
            return Math.max(config.seaLevel()+2,(int)Math.floor(model.height(cell))-1);
        }
        // Sampling can wait for erosion work queued on the same pool as other
        // pond readers. Never hold a lock across that wait. Concurrent readers
        // share the erosion tiles and publish only a complete water level.
        computing.get()[0]=true;
        try {
            double low=Double.POSITIVE_INFINITY;
            double cs=Math.cos(o.heading()),sn=Math.sin(o.heading());
            for(int ring=0;ring<=2;ring++) {
                int n=ring==0?1:12;
                for(int k=0;k<n;k++) {
                    double t=2*Math.PI*k/n,rr=ring*.55*o.radius();
                    double along=Math.cos(t)*rr*STRETCH,across=Math.sin(t)*rr;
                    double lx=o.x()+along*cs-across*sn,lz=o.z()+along*sn+across*cs;
                    var dunes=model.dunes();double ground=dunes.surface(o.face(),lx/half,lz/half,dunes.ground(o.face(),lx/half,lz/half));
                    low=Math.min(low,ground);
                }
            }
            int level=Math.max(config.seaLevel()+2,(int)Math.floor(low)-1);
            int previous=levels.compareAndExchange(id,Integer.MIN_VALUE,level);
            return previous==Integer.MIN_VALUE?level:previous;
        } finally {computing.get()[0]=false;}
    }
    private final ThreadLocal<boolean[]> computing=ThreadLocal.withInitial(()->new boolean[1]);

    /** The sampler's ground at a column the oasis reaches: the bed cut under the level inside the pond, the bowl drawn
     *  down to the waterline round it, and the rim held at the water's own level so nothing round the water is lower
     *  than it. Exactly h off every oasis. */
    public double shape(int face,double u,double v,double h) {
        var p=place(face,u,v);
        if(p==null) return h;
        int level=level(p.oasis());
        if(p.r()<1) {
            double floor=level-1-(p.oasis().depth()-1)*(1-p.r()*p.r());
            return Math.min(h,floor);
        }
        // The bowl is the green's own floor; past the green the cut steepens and then lets go of the ground altogether, so
        // the hollow ends inside the reach this rule is read over without drawing a cone on the way out (a cone at the
        // bowl's gradient all the way out still bit a hundred blocks off any ground that high at the edge of the index,
        // and stopped there; a cone at OUTWARD sliced a hillside into a straight ramp).
        double beyond=Math.max(0,p.shore()-p.out());
        double inside=Math.min(p.shore(),p.out());
        // The hollow's own floor: nearly level at the water, tilting as it goes out, and at a gradient that wanders with
        // the direction out of the pond and with the ground, so the cut is a hollow and never a cone.
        long sw=seed^SALT^(long)p.oasis().id()*0x9E3779B97F4A7C15L;
        double dir=1+BOWL_WANDER*Noise.value(sw^0x8L,u*half/(p.out()*3+1)+5,0,v*half/(p.out()*3+1)+2);
        double wobble=1+BOWL_WOBBLE*Noise.value(sw^0xAL,u*half/BOWL_WOBBLE_LONG,0,v*half/BOWL_WOBBLE_LONG);
        double rise=BOWL*p.out()*Math.pow(inside/Math.max(1e-6,p.out()),BOWL_CURVE)*Math.max(.25,dir*wobble);
        double bowl=level+rise+OUTWARD*beyond;
        double let=Noise.smooth(Noise.clamp(beyond/OUT_FADE,0,1));
        double out=Math.min(h,bowl+(h-bowl)*let);
        // The rim: the first blocks round the water never lower than the water, whatever the ground did there.
        if(p.shore()<=RIM) out=Math.max(out,level);
        return out;
    }
    /** The water level over a pond column, or NaN off every pond. */
    public double water(int face,double u,double v) {
        var p=place(face,u,v);
        if(p==null||p.r()>=1) return Double.NaN;
        return level(p.oasis());
    }
    /** Whether a block column is pond (under the water) and, if it is, the whole-block level of the water over it; MIN_VALUE
     *  otherwise. What the chunk generator lays, from the same place the sampler cut. */
    public int pond(int blockX,int blockZ) {
        var p=place(blockX,blockZ);
        return p==null||p.r()>=1?Integer.MIN_VALUE:level(p.oasis());
    }
    /** The level a column beside the water must be held up to (its own water's level, or a neighbouring pond's), or
     *  MIN_VALUE where it holds none: the rim, and any column four-adjacent to a pond column. */
    public int rim(int blockX,int blockZ) {
        var p=place(blockX,blockZ);
        if(p==null||p.r()<1) return Integer.MIN_VALUE;
        int need=p.shore()<=RIM?level(p.oasis()):Integer.MIN_VALUE;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) need=Math.max(need,pond(blockX+d[0],blockZ+d[1]));
        return need;
    }

    /** How much of the green stands at a column, 0..1: dense at the shore and thinning to nothing at the green's ragged
     *  edge. Zero in the water and off every oasis. */
    public double green(int blockX,int blockZ) {
        var p=place(blockX,blockZ);
        if(p==null||p.r()<1) return 0;
        double t=p.shore()/p.out();
        return Math.pow(Noise.clamp(1-t,0,1),1.4);
    }
    /** Whether a column at the waterline is salt: the rim the water leaves as it evaporates, a few blocks wide and broken
     *  into crusts rather than drawn as a ring. */
    public boolean salt(int blockX,int blockZ) {
        blockX=grid.wrapBlock(blockX);blockZ=grid.wrapBlock(blockZ);
        var p=place(blockX,blockZ);
        if(p==null||p.r()<1) return false;
        double width=1.2+2.6*(.5+.5*Noise.value(seed^SALT^0x9L,blockX/19.0,0,blockZ/19.0));
        if(p.shore()>width) return false;
        return Noise.value(seed^SALT^0xBL,blockX/5.0,0,blockZ/5.0)+.4*Noise.value(seed^SALT^0xDL,blockX/2.2,0,blockZ/2.2)>-.15;
    }
    /** How low the dunes must stand at a column so an oasis's hollow is a floor and not a pit: nothing within the green,
     *  rising beyond it at a dune's windward slope. Positive infinity where no oasis reaches. */
    public double clearance(int face,double u,double v) {
        int cell=grid.index(face,(int)Math.round((u+1)*grid.n*.5-.5),(int)Math.round((v+1)*grid.n*.5-.5));
        int[] list=index[cell];
        if(list==null) return Double.POSITIVE_INFINITY;
        double cap=Double.POSITIVE_INFINITY;
        for(int id:list) {
            var o=oases.get(id);
            if(config.topology()==PlanetConfig.Topology.CUBE&&face!=o.face()) continue;
            var p=place(o,u*half,v*half);
            cap=Math.min(cap,CLEAR*Math.max(0,p.shore()-p.out()-6));
        }
        return cap;
    }

    /** Whether a column is the oasis's biome: the water and its green, to where the green gives out. */
    public boolean oasis(PlanetModel.Sample s,int blockX,int blockZ) {
        blockX=grid.wrapBlock(blockX);blockZ=grid.wrapBlock(blockZ);
        var p=place(blockX,blockZ);
        if(p==null) return false;
        if(p.r()<1) return true;
        return p.shore()<=p.out()*(1+.08*Noise.value(seed^SALT^0xFL,blockX/9.0,0,blockZ/9.0));
    }
    /** The biome's claim at a block: the pond and its green, from eight blocks under the ground to the palm tops. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        if(!touches(blockX,blockZ)) return false;
        var s=model.column(blockX,blockZ);
        if(blockY<s.height()-8||blockY>s.height()+32) return false;
        return oasis(s,blockX,blockZ);
    }
    public PlanetModel model() {return model;}

    /** How loose a cell's ground is, 0..1: dry ({@link Dunes#WET}'s line), unfrozen and gentle. A REG is ground like
     *  this with no dune field on it, and an oasis in one is as much an oasis as an oasis in the sand.
     *
     *  NOT {@link Dunes#aridity}, whose WARMTH clause closes the gate on every desert colder than a mild one: what stops
     *  a desert holding a pool is water and frost, not latitude. (The dunes themselves DO need the warm band, because
     *  the biome they must agree with does; a stony desert's oasis does not, because the biome there is its own.) */
    static double loose(PlanetModel model,int cell) {
        double dry=Noise.clamp((Dunes.WET-model.moisture(cell))/(Dunes.WET*.6),0,1);
        if(dry<=0) return 0;
        double unfrozen=Noise.smooth(Noise.clamp((model.temperature(cell)-SubBiomes.SALT_FROST)/Yardangs.FROST_BAND,0,1));
        double gentle=1-Noise.smooth(Noise.clamp((model.relief(cell)/Math.max(1e-6,model.typicalRelief)-DesertDunes.FLAT_FROM)
                /(DesertDunes.FLAT_GONE-DesertDunes.FLAT_FROM),0,1));
        return dry*unfrozen*gentle;
    }
}
