package org.realisticworldgen.planet;

import java.util.*;

/** SURFACE-BIOMES-SIX, SB-GS1. The gale steppe: Patagonia and the Falklands, the Mongolian plateau in a gale -- treeless grass combed
 *  one way, deflation hollows with sand lunettes on their downwind rim, and a wind you hear everywhere. This class is the LAW only
 *  (where, and where the blowouts are); the biome JSON is registered, and the chunk pass, the block and the claim order are SB-GS2.
 *
 *  THE CAUSE. Five clauses, all fields the model already holds, MULTIPLIED, so no clause carries a cell alone:
 *  <ul>
 *  <li>THE WIND: {@link Winds#speed} in the top band of THIS planet's land winds. The two ends are percentiles of the land cells'
 *      own speeds, computed once per planet ({@link #windLow()} the {@link #Q_LOW}, {@link #windFull()} the {@link #Q_FULL}), as
 *      {@code KelpForests#upwellingScale} reads a coast against its own planet: a fixed number of metres a second would be a gale
 *      on one planet and a breeze on the next.</li>
 *  <li>STEADINESS ({@link Winds#steadiness}, {@link #STEADY_FROM} to {@link #STEADY_FULL}): one wind most of the year, which is what
 *      combs a grass one way. A bimodal or all-quarters wind, however strong, combs nothing.</li>
 *  <li>COOL: {@link Ecoregions#thermal} between {@link #COOL_LOW} and {@link #COOL_HIGH}: not frozen, not warm.</li>
 *  <li>STEPPE RAIN: the REGIONAL moisture ({@link PlanetModel#regionalMoisture}, not the stored field, whose orographic lift flips with
 *      every ridge) between {@link #WET_LOW} and {@link #WET_HIGH}: grass grows, trees do not. A rain shadow
 *      ({@link PlanetModel#orographicLift} negative) amplifies the cell by up to {@link #SHADOW_GAIN}.</li>
 *  <li>OPEN GROUND: coarse relief under {@link #RELIEF_FULL} metres ({@link #RELIEF_GONE} gone), off every river and lake cell.</li>
 *  </ul>
 *  and, at a column, the refusals: water, a channel, a wetland, the shore, any wind-blown sand, and every desert the stony desert,
 *  the hyperarid desert and the dune seas have claimed ({@link #weight}). Every threshold is a starting number, NOT VERIFIED against
 *  a render.
 *
 *  BLOWOUTS ({@link Blowout}): hollows 20-120 long and 10-60 wide, {@link #ASPECT_MIN} to {@link #ASPECT_MAX} times longer ALONG the
 *  wind than across it, 2-6 deep, with a sand lunette 2-5 high on the downwind rim only. The outline is a hashed harmonic field with a
 *  downwind skew, never an ellipse. One site per 0.5-2 km2 of qualifying ground: a jittered grid of {@link #SITE_CELL} metres whose
 *  cells each keep their site with a hashed chance. Sites are pure functions of the planet and the block, with a bounded cache.
 *
 *  Not terrain in the sampler's sense, and not stored: built once per planet beside it. */
public final class GaleSteppe {
    /** The percentiles of land wind speed at which the gale begins to count and at which it is full. */
    public static final double Q_LOW=.85,Q_FULL=.95;

    public static final double STEADY_FROM=.55,STEADY_FULL=.85;
    /** The cool band of the thermal axis, and the width of the fade INSIDE each end (so a cell at the end is zero). */
    public static final double COOL_LOW=-.30,COOL_HIGH=.15,COOL_FADE=.06;
    /** The regional moisture band: semi-arid to subhumid, and the fade inside each end. */
    public static final double WET_LOW=.20,WET_HIGH=.48,WET_FADE=.05;
    /** Coarse relief in metres at which ground is wholly open, and at which it is gone. */
    public static final double RELIEF_FULL=90,RELIEF_GONE=120;
    /** The most a full rain shadow amplifies a cell. */
    public static final double SHADOW_GAIN=1.3;
    /** The least a cell's potential must be for a column to be steppe, how far a column reads from, in blocks. */
    public static final double BAR=.12,WARP=70;
    /** Blocks over the sea under which a column is the shore's. */
    public static final int SHORE_CLEAR=14;
    /** The blowouts' aspect along the wind, and the spacing of the site grid in blocks (0.49 km2 a cell, kept with chance .25-1). */
    public static final double ASPECT_MIN=1.6,ASPECT_MAX=3.0;
    public static final int SITE_CELL=700;
    public static final int HEADINGS=8;
    private static final long SALT=0x6A1E57E99EL;

    /** What a mutant of the law changes: the real law is NONE. A test proves a clause or a shape necessary by dropping it. */
    public enum Law {NONE,NO_WIND,NO_STEADINESS,NO_COOL,NO_STEPPE_RAIN,NO_OPEN_GROUND,ISOTROPIC,SMOOTH}
    /** The five clauses, in the order {@link #factors} returns them. */
    public static final String[] CLAUSES={"wind","steadiness","cool","steppe rain","open ground"};

    /** One deflation hollow, SB-GS2 shape. Lengths are in blocks; {@code heading} is the downwind bearing in radians (x=cos, z=sin);
     *  {@code turf} is how broken the grass is at the site, 0 (tight sod) to 1 (thin and patchy), and decides how many pans the wind
     *  has coalesced. NEVER an ellipse, never a capsule (rivers-not-circular-or-perfect): the hollow is the UNION of a main pan, up to
     *  three smaller pans of other sizes that the wind has opened and joined to it, and, where the sod was breached, a narrow trough
     *  running UPWIND from it (the break in the turf the gale found), the whole outline warped by two scales of noise. Every number
     *  of every pan comes from the blowout's own hash, so no two are alike, and the long axis is the wind's. */
    public record Blowout(double x,double z,double heading,double length,double width,double depth,double lunette,long hash,double turf) {
        public Blowout(double x,double z,double heading,double length,double width,double depth,double lunette,long hash) {
            this(x,z,heading,length,width,depth,lunette,hash,.5);
        }
        /** One pan in the unit frame (1 = the half length along the wind, the half width across it). */
        record Pan(double cx,double cz,double ra,double rb,double rot,double deep) {
            double r(double a,double b) {
                double dx=a-cx,dz=b-cz,c=Math.cos(rot),s=Math.sin(rot);
                return Math.hypot((dx*c+dz*s)/ra,(-dx*s+dz*c)/rb);
            }
        }
        /** The pans, a pure function of the hash and the turf: the main pan, the coalesced pans, the upwind trough. */
        List<Pan> pans() {
            var out=new ArrayList<Pan>(5);
            // turf < 0 is the SMOOTH mutant of the law (a test's proof that the irregularity check checks something): one plain ellipse.
            if(turf<0) return List.of(new Pan(0,0,.9,.9,0,1));
            out.add(new Pan((GaleSteppe.unit(hash,10)-.5)*.3,(GaleSteppe.unit(hash,11)-.5)*.3,.55+.25*GaleSteppe.unit(hash,12),.62+.25*GaleSteppe.unit(hash,13),
                    (GaleSteppe.unit(hash,14)-.5)*.6,1));
            int extra=Math.min(3,1+(int)Math.floor(GaleSteppe.unit(hash,15)*(1+2*turf))+(GaleSteppe.unit(hash,16)>.5?1:0));
            for(int i=0;i<extra;i++) {
                int s=20+i*8;
                double side=GaleSteppe.unit(hash,s)<.5?-1:1,along=-.8+1.7*GaleSteppe.unit(hash,s+1);
                out.add(new Pan(along,side*(.25+.4*GaleSteppe.unit(hash,s+2)),.22+.3*GaleSteppe.unit(hash,s+3),.28+.32*GaleSteppe.unit(hash,s+4),
                        (GaleSteppe.unit(hash,s+5)-.5)*1.4,.4+.5*GaleSteppe.unit(hash,s+6)));
            }
            if(extra==0||GaleSteppe.unit(hash,50)>.4)
                out.add(new Pan(-(.9+.4*GaleSteppe.unit(hash,51)),(GaleSteppe.unit(hash,52)-.5)*.6,.5+.3*GaleSteppe.unit(hash,53),.16+.12*GaleSteppe.unit(hash,54),
                        (GaleSteppe.unit(hash,55)-.5)*.9,.35+.25*GaleSteppe.unit(hash,56)));
            return out;
        }
        private double[] local(double bx,double bz) {
            double dx=bx-x,dz=bz-z,c=Math.cos(heading),s=Math.sin(heading);
            return new double[]{dx*c+dz*s,-dx*s+dz*c};
        }
        /** {minimum normalised radius over the pans, the deepest pan's depth share} at a point, after the warp. Under 1 radius is hollow. */
        private double[] eval(double bx,double bz) {
            double[] p=local(bx,bz);
            double a=p[0]/(length*.5),b=p[1]/(width*.5);
            double wa=.25*Noise.value(hash,a*1.6+3.1,0,b*1.6)+.09*Noise.value(hash^0x55L,a*5.0,0,b*5.0+7);
            double wb=.28*Noise.value(hash^0x33L,a*1.6,0,b*1.6+9.7)+.10*Noise.value(hash^0x77L,a*5.0+4,0,b*5.0);
            if(turf>=0) {a+=wa;b+=wb;}
            double rMin=1e9,share=0;
            for(var pan:pans()) {
                double r=pan.r(a,b);
                rMin=Math.min(rMin,r);
                if(r<1) {double t=1-r*r;share=Math.max(share,pan.deep()*(t*t*(3-2*t)*.5+.5*t));}
            }
            return new double[]{rMin,share};
        }
        /** The hollow's normalised radius at a point: under 1 inside the rim (the nearest pan's). */
        public double radius(double bx,double bz) {return eval(bx,bz)[0];}
        /** How deep the hollow is at a point, in blocks (0 outside the rim): the deepest pan's bowl, so the pans have floors of their own. */
        public double depthAt(double bx,double bz) {
            double[] e=eval(bx,bz);
            return e[0]>=1?0:depth*e[1];
        }
        /** The lunette's height at a point, in blocks: a ragged, broken crescent hugging the DOWNWIND rim only. */
        public double lunetteAt(double bx,double bz) {
            double[] p=local(bx,bz);
            if(p[0]<=0) return 0;
            double r=eval(bx,bz)[0];
            // How far the heap reaches from the rim varies along it: a gust drops its sand wide in one place and hardly at all in the next.
            double reachR=1+.6*(.55+.9*(.5+.5*Noise.value(hash^0x2BL,bx/13.0,0,bz/13.0)));
            if(r<1||r>reachR) return 0;
            double across=Math.abs(Math.atan2(p[1]/(width*.5),p[0]/(length*.5)));
            if(across>Math.toRadians(80)) return 0;
            double radial=Math.sin(Math.PI*(r-1)/(reachR-1));
            // The crest is not a smooth ridge: sand piles where the gust dropped it, so it swells and breaks along its length.
            double crest=.5+.5*Noise.value(hash^0x1C5L,bx/7.0,0,bz/7.0);
            double broken=Noise.smooth(Noise.clamp((crest-.22)/.3,0,1));
            return Math.min(lunette,lunette*Math.max(0,radial)*Math.cos(across/Math.toRadians(80)*Math.PI/2)*(.55+.45*crest)*broken*1.1);
        }
        /** How sheltered a point is from the gale by this hollow's lunette, 0 to 1: the lee band just past the crest, downwind, in a cone. */
        public double lee(double bx,double bz) {
            double[] p=local(bx,bz);
            if(p[0]<=0) return 0;
            double r=radius(bx,bz);
            if(r<1.5||r>2.7) return 0;
            double across=Math.abs(Math.atan2(p[1]/(width*.5),p[0]/(length*.5)));
            if(across>Math.toRadians(65)) return 0;
            return Math.sin(Math.PI*(r-1.5)/1.2)*(1-across/Math.toRadians(65));
        }
        /** The raster extents of the hollow in the wind's frame: {along min, along max, across min, across max}, in blocks. */
        public double[] extents() {
            double step=Math.max(1,length/50),aLim=length*1.5,bLim=Math.max(width,length*.45)*1.1;
            double c=Math.cos(heading),s=Math.sin(heading);
            double aMin=1e9,aMax=-1e9,bMin=1e9,bMax=-1e9;
            for(double bb=-bLim;bb<=bLim;bb+=step) for(double aa=-aLim;aa<=aLim;aa+=step)
                if(radius(x+aa*c-bb*s,z+aa*s+bb*c)<1) {aMin=Math.min(aMin,aa);aMax=Math.max(aMax,aa);bMin=Math.min(bMin,bb);bMax=Math.max(bMax,bb);}
            return new double[]{aMin,aMax,bMin,bMax};
        }
        /** The measured aspect: the hollow's extent along the wind over its extent across it, read off the raster. */
        public double aspect() {
            double[] e=extents();
            return (e[1]-e[0])/Math.max(1e-9,e[3]-e[2]);
        }
        /** How far the hollow is from an ellipse: one minus the overlap of its raster with the ellipse of the same area, centre and second
         *  moments (0 for an ellipse, up to 1). The measure of "nothing perfect": a capsule scores about .05, these score well above. */
        public double ellipseMismatch() {
            double step=Math.max(1,length/60),lim=length*1.5;double c=Math.cos(heading),s=Math.sin(heading);
            int n=(int)(2*lim/step)+1;
            boolean[] in=new boolean[n*n];
            double sum=0,sx=0,sz=0,sxx=0,szz=0,sxz=0;
            for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
                double aa=-lim+i*step,bb=-lim+j*step;
                if(radius(x+aa*c-bb*s,z+aa*s+bb*c)>=1) continue;
                in[j*n+i]=true;sum++;sx+=aa;sz+=bb;sxx+=aa*aa;szz+=bb*bb;sxz+=aa*bb;
            }
            if(sum<8) return 1;
            double mx=sx/sum,mz=sz/sum,cxx=sxx/sum-mx*mx,czz=szz/sum-mz*mz,cxz=sxz/sum-mx*mz;
            double tr=cxx+czz,det=cxx*czz-cxz*cxz,disc=Math.sqrt(Math.max(0,tr*tr/4-det));
            double l1=tr/2+disc,l2=Math.max(1e-9,tr/2-disc);
            double ang=.5*Math.atan2(2*cxz,cxx-czz),ca=Math.cos(ang),sa=Math.sin(ang);
            double inter=0,union=0;
            for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
                double aa=-lim+i*step-mx,bb=-lim+j*step-mz;
                double u=(aa*ca+bb*sa)/(2*Math.sqrt(l1)),v=(-aa*sa+bb*ca)/(2*Math.sqrt(l2));
                boolean e=u*u+v*v<=1;
                if(in[j*n+i]&&e) inter++;
                if(in[j*n+i]||e) union++;
            }
            return 1-inter/union;
        }
        /** The silhouette: the distance from the raster's centroid to its edge at {@code bearings} bearings (the wind's frame), over the
         *  equal-area radius. Two hollows with the same silhouette are alike. */
        public double[] silhouette(int bearings) {
            double step=Math.max(1,length/60),lim=length*1.5;double c=Math.cos(heading),s=Math.sin(heading);
            double sum=0,mx=0,mz=0;
            for(double bb=-lim;bb<=lim;bb+=step) for(double aa=-lim;aa<=lim;aa+=step)
                if(radius(x+aa*c-bb*s,z+aa*s+bb*c)<1) {sum++;mx+=aa;mz+=bb;}
            mx/=Math.max(1,sum);mz/=Math.max(1,sum);
            double eq=Math.sqrt(sum*step*step/Math.PI);
            double[] out=new double[bearings];
            for(int k=0;k<bearings;k++) {
                double th=k*Math.PI*2/bearings,last=0;
                for(double d=step*.5;d<lim*1.5;d+=step*.5) {
                    double aa=mx+d*Math.cos(th),bb=mz+d*Math.sin(th);
                    if(radius(x+aa*c-bb*s,z+aa*s+bb*c)<1) last=d;
                }
                out[k]=last/Math.max(1e-9,eq);
            }
            return out;
        }
        /** The reach of the hollow and its lunette from the site, in blocks, for a bounding test (a safe over-estimate). */
        public double reach() {return Math.max(length,width)*1.5;}
    }

    private final PlanetModel model;
    private final Law law;
    private final float[] potential;
    private final int cells,landCells;
    private final double windLow,windFull;
    private final String census;
    private final Map<Long,List<Blowout>> siteCache=new LinkedHashMap<>(256,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long,List<Blowout>> e) {return size()>1024;}
    };

    public static GaleSteppe of(PlanetModel model) {
        var built=model.derived(GaleSteppe.class);
        if(built!=null) return built;
        return model.derive(GaleSteppe.class,new GaleSteppe(model,Law.NONE));
    }
    /** A mutant of the law, never cached on the planet: for the proofs that a clause or a shape is necessary. */
    public static GaleSteppe withLaw(PlanetModel model,Law law) {return new GaleSteppe(model,law);}

    GaleSteppe(PlanetModel model,Law law) {
        this.model=model;this.law=law;
        var grid=model.grid;int sea=model.config.seaLevel();
        // The planet's own land winds: a percentile of what blows over THIS planet's land, once.
        float[] speeds=new float[grid.count];int land=0;
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea) continue;
            speeds[land++]=(float)Winds.speed(model,grid.face(i),grid.u(i),grid.v(i));
        }
        landCells=land;
        if(land==0) {windLow=windFull=Double.POSITIVE_INFINITY;}
        else {
            float[] sorted=Arrays.copyOf(speeds,land);Arrays.sort(sorted);
            windLow=percentile(sorted,Q_LOW);windFull=Math.max(windLow+1e-6,percentile(sorted,Q_FULL));
        }
        potential=new float[grid.count];
        int any=0;int[] pass=new int[CLAUSES.length];
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+SHORE_CLEAR) continue;
            if(model.rivers.contains(i)||model.lakes.lake(i)>=0) continue;
            double[] f=factors(i);
            for(int k=0;k<f.length;k++) if(f[k]>0) pass[k]++;
            double p=1;for(double x:f) p*=x;
            if(p<=0) continue;
            p*=shadow(i);
            potential[i]=(float)p;
            if(p>BAR) any++;
        }
        cells=any;
        census=String.format(Locale.ROOT,"%d cells of gale steppe (wind %.2f..%.2f m/s = p%.0f..p%.0f of %d land cells; cells passing: %s %d, %s %d, %s %d, %s %d, %s %d)",
                any,windLow,windFull,Q_LOW*100,Q_FULL*100,landCells,CLAUSES[0],pass[0],CLAUSES[1],pass[1],CLAUSES[2],pass[2],CLAUSES[3],pass[3],CLAUSES[4],pass[4]);
    }

    private static double percentile(float[] sorted,double q) {return sorted[(int)Math.min(sorted.length-1,Math.floor(sorted.length*q))];}
    private static double ramp(double v,double from,double full) {return Noise.smooth(Noise.clamp((v-from)/(full-from),0,1));}

    /** The five clauses at a coarse cell, each 0 to 1, in the order of {@link #CLAUSES}. A dropped clause (a mutant) reads 1. */
    public double[] factors(int cell) {
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double[] f=new double[5];
        f[0]=law==Law.NO_WIND?1:ramp(Winds.speed(model,face,u,v),windLow,windFull);
        f[1]=law==Law.NO_STEADINESS?1:ramp(Winds.steadiness(model,face,u,v),STEADY_FROM,STEADY_FULL);
        if(law==Law.NO_COOL) f[2]=1;
        else {
            double t=model.ecoregions().thermal(face,u,v,model.height(cell));
            f[2]=ramp(t,COOL_LOW,COOL_LOW+COOL_FADE)*(1-ramp(t,COOL_HIGH-COOL_FADE,COOL_HIGH));
        }
        if(law==Law.NO_STEPPE_RAIN) f[3]=1;
        else {
            double m=model.regionalMoisture(face,u,v,model.continental(cell));
            f[3]=ramp(m,WET_LOW,WET_LOW+WET_FADE)*(1-ramp(m,WET_HIGH-WET_FADE,WET_HIGH));
        }
        f[4]=law==Law.NO_OPEN_GROUND?1:1-ramp(model.relief(cell),RELIEF_FULL,RELIEF_GONE);
        return f;
    }
    /** The rain-shadow amplifier, 1 to {@link #SHADOW_GAIN}. */
    public double shadow(int cell) {return 1+(SHADOW_GAIN-1)*Noise.clamp(-model.orographicLift(cell)/.55,0,1);}

    public double cellPotential(int cell) {return potential[cell];}
    public int cells() {return cells;}
    public int landCells() {return landCells;}
    public String census() {return census;}
    /** The land wind speed at which the gale starts to count on this planet, and at which it is full, in metres a second. */
    public double windLow() {return windLow;}
    public double windFull() {return windFull;}

    /** The steppe's weight at a column, 0 to 1 (0 under {@link #BAR}). */
    public double weight(PlanetModel.Sample s,double blockX,double blockZ) {
        double w=potentialWeight(s,blockX,blockZ);
        if(w<=BAR) return 0;
        int bx=(int)Math.floor(blockX),bz=(int)Math.floor(blockZ),by=(int)Math.floor(s.height());
        // The deserts the steppe never takes, last because they are the dear reads: the stony desert's pavement, the hyperarid
        // coast, the dune seas.
        if(Hyperarid.of(model).strength(blockX,blockZ)>0) return 0;
        if(DesertDunes.of(model).claims(bx,by,bz)) return 0;
        if(StonyDesert.of(model).weight(s,blockX,blockZ)>0) return 0;
        return Math.min(1,(w-BAR)/(1-BAR)*1.5);
    }
    /** The column's potential before the desert refusals of {@link #weight}: the cell field warped and ragged, 0 for water, channel, wetland, shore, blown sand. */
    double potentialWeight(PlanetModel.Sample s,double blockX,double blockZ) {
        if(cells==0) return 0;
        int sea=model.config.seaLevel();
        if(s.height()<=sea+SHORE_CLEAR||Double.isFinite(s.water())||s.channelDistance()<1.5||s.wetland()>=Wetlands.BIOME_BAR) return 0;
        if(s.sand()>=StonyDesert.SAND_FREE) return 0;
        var grid=model.grid;
        double wx=blockX+WARP*Noise.value(model.seed^SALT,blockX/310.0,0,blockZ/310.0)+WARP*.3*Noise.value(model.seed^(SALT+1),blockX/97.0,0,blockZ/97.0);
        double wz=blockZ+WARP*Noise.value(model.seed^(SALT+2),blockX/310.0+9,0,blockZ/310.0-3)+WARP*.3*Noise.value(model.seed^(SALT+3),blockX/97.0+4,0,blockZ/97.0+6);
        var p=grid.facePoint(wx,wz);
        double base=grid.interpolate(potential,p.face(),p.u(),p.v());
        if(base<=0) return 0;
        double ragged=.6+.8*(.5+.5*(.6*Noise.value(model.seed^(SALT+4),blockX/53.0,0,blockZ/53.0)+.4*Noise.value(model.seed^(SALT+5),blockX/19.0,0,blockZ/19.0)));
        return base*ragged;
    }
    /** The biome claim at a block (a quart's centre): the ground, a little under it to a little over the tallest lunette. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(cells==0||!reaches(blockX,blockZ)) return false;
        var s=model.column(blockX,blockZ);
        return y>=s.height()-8&&y<=s.height()+8&&weight(s,blockX,blockZ)>0;
    }
    /** Whether a coarse cell can reach steppe: potential in it or within three cells of it (the column read warps up to 91 blocks). */
    public boolean reaches(double blockX,double blockZ) {
        if(cells==0) return false;
        var grid=model.grid;int c=grid.cellAt(blockX,blockZ);
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) if(potential[grid.neighbor(c,dx,dz)]>0) return true;
        return false;
    }

    /** The grass's lean at a column: the planet's wind heading quantised to one of {@link #HEADINGS}, 0 to 7 (45 degrees each). */
    public int headingIndex(double blockX,double blockZ) {
        double a=Winds.heading(model,blockX,blockZ);
        int k=(int)Math.round(a/(Math.PI*2/HEADINGS));
        return Math.floorMod(k,HEADINGS);
    }
    /** The heading a quantised index stands for, in radians. */
    public static double headingOf(int index) {return index*Math.PI*2/HEADINGS;}

    // ---------------------------------------------------------------- blowouts
    /** A hash in [0,1) of a salt and a slot. */
    static double unit(long h,int slot) {
        long z=h+slot*0x9E3779B97F4A7C15L;
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L;z=(z^(z>>>27))*0x94D049BB133111EBL;z^=z>>>31;
        return (z>>>11)*(1.0/(1L<<53));
    }
    private long mix(long cx,long cz) {
        long h=model.seed^SALT^(cx*0x9E3779B97F4A7C15L)^(cz*0xC2B2AE3D27D4EB4FL);
        h^=h>>>29;h*=0xBF58476D1CE4E5B9L;h^=h>>>32;
        return h;
    }
    /** The blowouts whose jittered site lies in the site cell (cx, cz): zero or one. Pure in the planet. */
    private List<Blowout> sitesOf(int cx,int cz) {
        long key=((long)cx<<32)^(cz&0xFFFFFFFFL);
        synchronized(siteCache) {
            var hit=siteCache.get(key);
            if(hit!=null) return hit;
        }
        List<Blowout> made=build(cx,cz);
        synchronized(siteCache) {siteCache.put(key,made);}
        return made;
    }
    private List<Blowout> build(int cx,int cz) {
        long h=mix(cx,cz);
        // One site per 0.49-1.96 km2: the cell keeps its site with a hashed chance of .25 to 1.
        if(unit(h,0)>.25+.75*unit(h,1)) return List.of();
        double x=(cx+.15+.7*unit(h,2))*SITE_CELL,z=(cz+.15+.7*unit(h,3))*SITE_CELL;
        if(cells==0) return List.of();
        var s=model.column((int)x,(int)z);
        double w=weight(s,x,z);
        if(w<.35) return List.of();
        // Sandy soil and thin grass: a loose, dry-end ground. The soil is the cell's own sediment, the grass thin where the regional
        // rain is on the dry half of the band and a hashed patch field is low.
        var grid=model.grid;int cell=grid.cellAt(x,z);
        var sed=Sediment.values()[model.sediment(cell)];
        if(sed!=Sediment.SAND&&sed!=Sediment.SILT&&sed!=Sediment.GRAVEL) return List.of();
        var pt=grid.facePoint(x,z);
        double rain=model.regionalMoisture(pt.face(),pt.u(),pt.v(),model.continental(cell));
        double dryEnd=1-Noise.clamp((rain-WET_LOW)/(WET_HIGH-WET_LOW),0,1);
        double patch=.5+.5*Noise.value(model.seed^(SALT+20),x/240.0,0,z/240.0);
        if(dryEnd*(.4+.6*patch)<.18) return List.of();
        double heading=Winds.heading(model,x,z);
        double aspect=law==Law.ISOTROPIC?1.0:ASPECT_MIN+.25+(ASPECT_MAX-ASPECT_MIN-.25)*unit(h,4);
        double width=10+(Math.min(60,100/Math.max(1,aspect))-10)*unit(h,5);
        double length=Math.max(20,aspect*width);
        // How broken the sod is here (the dry end of the rain band, a patch field): the cause of how many pans the wind has joined.
        double turf=law==Law.SMOOTH?-1:Noise.clamp(dryEnd*(.4+.6*patch)*1.6,0,1);
        double depth=2+4*unit(h,6),lunette=2+3*unit(h,7);
        // The pans, the trough and the warp move the measured extents, so the frame is scaled until the MEASURED extents are the ones drawn.
        var probe=new Blowout(x,z,heading,length,width,depth,lunette,h,turf);
        double[] e=probe.extents();
        double along=Math.max(1,e[1]-e[0]),across=Math.max(1,e[3]-e[2]);
        // Extents are linear in length (along) and in width (across): rescale each so the measured extent IS the drawn one.
        length=length*length/along;width=width*width/across;
        // Over 120 long the hollow shrinks whole (width with length), so the aspect drawn is never the clamp's.
        if(length>120) {width*=120/length;length=120;}
        if(length<20) {width*=20/length;length=20;}
        if(width>60) {length*=60/width;width=60;}
        return List.of(new Blowout(x,z,heading,length,width,depth,lunette,h,turf));
    }
    /** Every blowout within reach of a block. */
    public List<Blowout> blowoutsNear(double blockX,double blockZ) {
        int cx=(int)Math.floor(blockX/SITE_CELL),cz=(int)Math.floor(blockZ/SITE_CELL);
        var out=new ArrayList<Blowout>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            for(var b:sitesOf(cx+dx,cz+dz)) if(Math.hypot(b.x()-blockX,b.z()-blockZ)<=b.reach()) out.add(b);
        return out;
    }
    /** Every blowout whose site lies in the square of site cells {@code cx0..cx1}, {@code cz0..cz1}. */
    public List<Blowout> blowoutsIn(int cx0,int cz0,int cx1,int cz1) {
        var out=new ArrayList<Blowout>();
        for(int cz=cz0;cz<=cz1;cz++) for(int cx=cx0;cx<=cx1;cx++) out.addAll(sitesOf(cx,cz));
        return out;
    }
}
