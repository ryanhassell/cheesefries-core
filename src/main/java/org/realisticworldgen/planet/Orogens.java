package org.realisticworldgen.planet;

import java.util.Arrays;

/** R240: mountain ranges BUILT as massifs rather than drawn as ridge noise.
 *
 *  WHAT WAS WRONG. Ranges were a fold-ridge stack, {@code 1-|noise|} raised to a power above a bar, laid over
 *  every piece of land more than ninety metres up at no less than ninety-six metres of amplitude. Rendered, that
 *  is a field of knife-thin fins a few hundred metres apart winding along the zero contours of the noise: arcs
 *  and crescents in plan, a comb of needles in section, standing on a base that never rose (the coarse field is
 *  knee-capped two hundred metres above the sea), and spread over interior uplands as much as over collision
 *  belts. The width of the ground above 80% of the highest peak's rise over its lowland measured 35-60 m.
 *
 *  WHAT A RANGE IS HERE. Two parts, built at the two scales that can carry them.
 *
 *  The BODY is in the coarse height field, so drainage, climate, ice, lakes and rivers all see it: a massif
 *  envelope grown from the plate model's uplift, spread to at least a massif's width, broken along strike into
 *  separate massifs with lower gaps between them and given lobed, spurred margins, then raised as a roof over the
 *  range's ground that climbs with the distance in from its foot, so it falls one way everywhere off its crest.
 *
 *  The PEAKS are added by the sampler ({@link #relief}): a structural swell on the flanks, a glacial horn field
 *  of cirques, arêtes, cols and horns on the high ground, a valley cut along every traced channel, and three
 *  scales of gullies over the whole range: a parent valley and two tiers of tributaries anchored to its walls.
 *  The term carries its own mean, like every other sampler term whose
 *  coarse share is only partly resolved.
 *
 *  R240, second pass. Summits stood about 200 m over the ground within 1.5 km of them and the skyline of a long
 *  range read level, because a clamp and a knee planed the body's upper half into one table about 270 m over the
 *  sea, and the horns were budgeted onto that table. And every range looked sawn into blocks by great valleys,
 *  though the coarse drainage seldom carried outside water through one (0.8-10% of the channels leaving a range):
 *  the sampler stood every horn down in a band a coarse cell wide either side of every channel, including the
 *  channels a massif's own high ground drained through, so each was a smooth corridor up to two kilometres wide
 *  cut straight through arêtes and horns, and a stream on the flat table wandered along the crest.
 *
 *  Everything is derived from the persisted uplift and the seed, so a restored planet rebuilds it exactly. */
public final class Orogens {
    /** Height of the body's roof at a full crest, metres at relief 1, before the land ramp at the coast. */
    static final double BODY_METRES=360;
    private final long seed;
    private final PlanetConfig config;
    private final PlanetGrid grid;
    /** 0 outside a range, towards 1 on a massif's high ground and past it towards the belt's axis; per cell,
     *  interpolated by the sampler. */
    private final float[] envelope;
    /** Metres of body per cell at relief 1, before the room scaling of {@link #raise}. */
    private final float[] body;
    /** R240, second pass: the traced channels the horn field cuts its valleys along, bound once drainage exists
     *  ({@link #bindChannels}); null before, so the coarse pass builds the peaks without them. */
    private boolean[] channel;
    private int[] downstream;
    private float[] accumulation;

    Orogens(long seed,PlanetGrid grid,float[] uplift,float[] continental) {
        this.seed=seed;this.grid=grid;config=grid.config;int count=grid.count;
        // 1. What the plates pushed up, without the broad low swell every boundary carries.
        float[] load=new float[count];
        for(int i=0;i<count;i++) load[i]=(float)Math.max(0,uplift[i]-22);
        // 2. Spread to a massif's width. A collision belt is a few hundred metres across on SMALL and ten
        //    kilometres on VERY_LARGE, while a massif is kilometres wide at any size; iterated 3x3 means are a
        //    Gaussian of sigma ~ sqrt(2k/3) cells that crosses cube edges through grid.neighbor like every
        //    other coarse pass.
        double sigma=Noise.clamp(650/config.cellWidth(),.8,9);
        int passes=(int)Math.ceil(1.5*sigma*sigma);
        float[] next=new float[count];
        for(int p=0;p<passes;p++) {
            for(int i=0;i<count;i++) {
                double sum=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) sum+=load[grid.neighbor(i,dx,dz)]*(dx==0&&dz==0?4:dx==0||dz==0?2:1);
                next[i]=(float)(sum/16);
            }
            float[] t=load;load=next;next=t;
        }
        // 3. Normalised on the planet's own continental ground, so a range takes the same SHARE of the land on
        //    every preset whatever width its plates give a boundary. Normalised on loaded ground instead, the
        //    massifs of SMALL, whose belts spread over most of a sixteen-kilometre planet, covered 70% of its
        //    land and left no plain for them to rise from. The 60th percentile of land load is the foot of a
        //    range and the 95th its crest (R240, second pass: wider ranges), each with a floor so a quiet planet is not forced to
        //    grow mountains out of noise.
        int land=0;for(int i=0;i<count;i++) if(continental[i]>.5) land++;
        float[] sorted=new float[Math.max(1,land)];int k=0;
        for(int i=0;i<count;i++) if(continental[i]>.5) sorted[k++]=load[i];
        Arrays.sort(sorted);
        double foot=Math.max(FOOT_FLOOR,sorted[(int)(RANGE_FOOT*(sorted.length-1))]);
        double top=Math.max(foot+30,sorted[(int)(RANGE_TOP*(sorted.length-1))]);
        envelope=new float[count];
        double cells=config.cellWidth();
        for(int i=0;i<count;i++) {
            double e=(load[i]-foot)/(top-foot);
            if(e<=.02) continue;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            // Along strike a belt breaks into massifs with lower ground between them: the wavelength is at
            // least nine kilometres and at least ten cells, so it is resolved on every preset.
            double segment=RegionalTerrain.field(seed+971,config,face,u,v,Math.max(9000,10*cells));
            // Lobes and spurs on the margin: a finer field that only moves ground already in a belt.
            double lobe=RegionalTerrain.field(seed+977,config,face,u,v,Math.max(2600,4.5*cells));
            // The lobes stay on the margin. On the high ground they raised knolls and sank hollows across a body
            // that should fall one way, off its crest, and drainage wandered between them.
            double shaped=e*(.62+.62*Noise.smooth(Noise.clamp((segment+.55)/1.1,0,1)))
                    +.22*lobe*Noise.smooth(Noise.clamp(e/.45,0,1))*(1-.8*Noise.smooth(Noise.clamp((e-.55)/.6,0,1)));
            envelope[i]=(float)crestward((shaped-.06)/.94);
        }
        // 4. The body is a ROOF over the range's own ground: it climbs with the distance in from the range's foot, so
        //    its crest runs along the middle of the massif and it falls one way everywhere off it. Built from the
        //    envelope alone it was a Gaussian swell whose top a clamp and a knee planed into one level table, and
        //    drainage on that table wandered along and across the crest. Distance keeps climbing to the middle,
        //    whatever the width, and where two margins meet it folds into a ridge instead of rounding into a dome;
        //    a lobed margin gives the crest its spurs. The foot ramp takes the slope to nothing at the plain.
        float[] reach=footDistance();
        // How far in a range's crest lies is a property of the planet's belts, a kilometre on SMALL and several on
        // VERY_LARGE, so the climb is scaled on the planet's own ranges: a fixed distance left SMALL's massifs a
        // third of their height and would plane VERY_LARGE's broad cores into tables.
        int ranged=0;for(int i=0;i<count;i++) if(envelope[i]>=FOOT_ENVELOPE) ranged++;
        float[] depths=new float[Math.max(1,ranged)];int m=0;
        for(int i=0;i<count;i++) if(envelope[i]>=FOOT_ENVELOPE) depths[m++]=reach[i];
        Arrays.sort(depths);
        roofMetres=Noise.clamp(ROOF_SHARE*depths[(int)(.9*(depths.length-1))],ROOF_MIN,ROOF_MAX);
        float[] roof=new float[count];
        for(int i=0;i<count;i++) {
            double e=envelope[i];if(e<=0) continue;
            double base=Noise.smooth(Noise.clamp(e/FOOT_RAMP,0,1));
            // Along strike the crest rises to massifs and sags between them on the segment field the envelope was
            // broken by. Carried by the envelope alone it saturated on a broad core, and a long range's crest ran level.
            double segment=RegionalTerrain.field(seed+971,config,grid.face(i),grid.u(i),grid.v(i),Math.max(9000,10*cells));
            double strength=(.55+.45*Noise.smooth(Noise.clamp(e/1.5,0,1)))*(.8+.3*Noise.smooth(Noise.clamp((segment+.45)/.9,0,1)));
            // Where the sampler's summit hierarchy raises its tallest horns the body gives up some of its height, so
            // those horns have room under the ceiling: base height traded for summit height, not the reverse, which
            // is what bent the tallest summits over into rounded tops.
            double rank=Noise.smooth(Noise.clamp(RegionalTerrain.field(seed+1031,config,grid.face(i),grid.u(i),grid.v(i),3200)*2+.5,0,1));
            strength*=1+RANK_TRADE*(.5-rank);
            roof[i]=(float)(BODY_METRES*base*strength*roofProfile(reach[i]/roofMetres,e));
        }
        // One binomial pass takes the crease a distance field folds along its middle off the cell scale, so the
        // cubic interpolation the sampler reads rounds a crest over a cell or two rather than printing the grid.
        body=new float[count];
        for(int i=0;i<count;i++) {
            double sum=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) sum+=roof[grid.neighbor(i,dx,dz)]*(dx==0&&dz==0?4:dx==0||dz==0?2:1);
            body[i]=(float)(sum/16);
        }
    }
    /** Where a range's foot lies, as an envelope, and the envelope over which the body's foothills rise from it. */
    static final double FOOT_ENVELOPE=.08,FOOT_RAMP=.45;
    /** The percentile of continental load at a range's foot: a lower one gives the ranges more of the land. */
    static final double RANGE_FOOT=.6,RANGE_TOP=.95,FOOT_FLOOR=2.5;
    /** The share of the body traded from the tallest ranks of the summit hierarchy to the lowest, about its mean. */
    static final double RANK_TRADE=.2;
    /** The body's climb from its foot, metres of distance for 63% of its height: this share of the distance the
     *  deepest tenth of the planet's range ground lies from a foot, within bounds. */
    static final double ROOF_SHARE=.38,ROOF_MIN=400,ROOF_MAX=2800;
    /** The climb this planet's ranges got. */
    final double roofMetres;
    /** Upper massifs retain a narrower load-bearing crest above their shoulders. The old exponential
     *  spends nearly all its relief before it reaches a wide massif's divide. Lowering its shoulders
     *  by f(1-f), rather than raising or clipping the crest, keeps the same foot and height budget and
     *  leaves the relief monotone towards the divide. Foothills keep their former profile. This is part
     *  of the built coarse ground, before erosion or drainage, so rivers see the changed shoulders. */
    static double roofProfile(double distance,double envelope) {
        double rise=-Math.expm1(-Math.max(0,distance));
        double upper=Noise.smooth(Noise.clamp((rise-.45)/.35,0,1));
        return rise-.6*peakWeight(envelope)*upper*rise*(1-rise);
    }
    /** Metres from each cell to the nearest cell outside the range, by nearest-foot propagation: each cell carries the
     *  foot cell it was reached from and measures its true straight distance to it, so the distance is Euclidean to
     *  within a cell rather than the octagons a chamfer walk draws (whose crests would run on the grid's diagonals).
     *  The walk crosses cube edges and a WRAPPED seam through grid.neighbor, and measures across them in space. */
    private float[] footDistance() {
        int count=grid.count,n=grid.n;boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        float[] px=null,py=null,pz=null;
        if(cube) {
            px=new float[count];py=new float[count];pz=new float[count];double r=config.side()/2.;
            for(int i=0;i<count;i++) {Vec3 d=CubeProjection.direction(grid.face(i),grid.u(i),grid.v(i));px[i]=(float)(d.x()*r);py[i]=(float)(d.y()*r);pz[i]=(float)(d.z()*r);}
        }
        float[] dist=new float[count];int[] from=new int[count];
        long[] heap=new long[1024];int size=0;
        for(int i=0;i<count;i++) {
            from[i]=i;
            if(envelope[i]>=FOOT_ENVELOPE) {dist[i]=Float.POSITIVE_INFINITY;continue;}
            boolean edge=false;
            for(int dz=-1;dz<=1&&!edge;dz++) for(int dx=-1;dx<=1;dx++) if(envelope[grid.neighbor(i,dx,dz)]>=FOOT_ENVELOPE) {edge=true;break;}
            if(edge) {if(size+1>=heap.length) heap=Arrays.copyOf(heap,heap.length*2);heap[++size]=key(0,i);up(heap,size);}
        }
        double cw=config.cellWidth();
        while(size>0) {
            long top=heap[1];heap[1]=heap[size--];if(size>0) down(heap,1,size);
            int c=(int)(top&0xFFFFFFFFL);
            if(Float.intBitsToFloat((int)(top>>>32))>dist[c]) continue;
            int s=from[c];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int j=grid.neighbor(c,dx,dz);if(j==c||dist[j]<=dist[c]) continue;
                double d;
                if(cube) {double ax=px[j]-px[s],ay=py[j]-py[s],az=pz[j]-pz[s];d=Math.sqrt(ax*ax+ay*ay+az*az);}
                else {
                    int ddx=grid.x(j)-grid.x(s),ddz=grid.z(j)-grid.z(s);
                    if(config.topology()==PlanetConfig.Topology.WRAPPED) {ddx-=n*Math.round((double)ddx/n);ddz-=n*Math.round((double)ddz/n);}
                    d=Math.hypot(ddx,ddz)*cw;
                }
                // Compared in float, as stored: a double under its own float rounding re-queued the same cell forever.
                if((float)d<dist[j]) {
                    dist[j]=(float)d;from[j]=s;
                    if(size+1>=heap.length) heap=Arrays.copyOf(heap,heap.length*2);
                    heap[++size]=key((float)d,j);up(heap,size);
                }
            }
        }
        for(int i=0;i<count;i++) if(!Float.isFinite(dist[i])) dist[i]=0;
        return dist;
    }
    /** A non-negative distance in the high word, the cell in the low one: longs order as (distance, cell). */
    private static long key(float d,int cell) {return ((long)Float.floatToIntBits(d)<<32)|(cell&0xFFFFFFFFL);}
    private static void up(long[] heap,int i) {long v=heap[i];while(i>1&&heap[i>>1]>v) {heap[i]=heap[i>>1];i>>=1;}heap[i]=v;}
    private static void down(long[] heap,int i,int size) {
        long v=heap[i];
        for(int child=i<<1;child<=size;i=child,child=i<<1) {if(child<size&&heap[child+1]<heap[child]) child++;if(heap[child]>=v) break;heap[i]=heap[child];}
        heap[i]=v;
    }
    /** The normalised load past a range's 97.5th percentile keeps climbing, logarithmically, to the belt's axis. It
     *  was clamped at 1.2: every core past that was one flat top (a fifth of VERY_LARGE's range cells, 3,206 cells
     *  on LARGE), the coarse body over the upper half of the envelope rose 70 m, and drainage on that level ground
     *  wandered along and across the crest, so a range's rivers ran through its middle rather than off its flanks.
     *  The join at 1 matches value and slope. */
    static double crestward(double x) {return x<=0?0:x<=1?x:1+Math.log(x);}
    /** The envelope at a cell. */
    double envelope(int cell) {return envelope[cell];}
    /** The envelope interpolated at face coordinates. Cubic, not bilinear: a bilinear field is continuous but its
     *  slope breaks at every cell wall, and multiplied into three hundred metres of peaks that break printed the
     *  coarse grid across the massif as straight creases in the hillshade. */
    double envelope(int face,double u,double v) {return grid.interpolateCubic(envelope,face,u,v);}
    /** Metres of body at a cell, at relief 1: the roof over the range's ground (see the constructor). */
    double body(int cell) {return body[cell];}
    /** The coarse elevation of a range: ground plus body, the body SCALED by the room its ground leaves under
     *  {@link #CREST_TOP}, so the peaks the sampler adds keep the vertical budget under the ceiling.
     *
     *  Scaled, never bent at the top. The knee this replaces folded every massif top into the same hundred metres
     *  (the coarse body rose 70 m over the upper half of the envelope), which planed the crest the range's drainage
     *  divide should run along and stood the peaks on a level wall. Scaled, a range on high ground is lower all
     *  through and keeps its crest; the ground under a massif changes over tens of kilometres, so the scale never
     *  creases it. Ground with no massif on it comes back exactly as it went in. */
    static double raise(double ground,double body,int sea,double relief) {
        double room=Math.max(0,sea+CREST_TOP-ground)/(BODY_METRES*Math.max(.25,relief));
        return ground+body*room/Math.sqrt(Math.sqrt(1+Math.pow(room,4)));
    }
    /** The height over the sea a full body's crest reaches on low ground. The peaks take the rest of the column. */
    static final double CREST_TOP=395;
    /** Weight of the horn field at an envelope: none on foothills, full on high ground. */
    static double peakWeight(double e) {return Noise.smooth(Noise.clamp((e-.28)/.55,0,1));}
    /** Weight of the gullies at an envelope: the whole range, fading out across its foot. */
    static double gullyWeight(double e) {return Noise.smooth(Noise.clamp(e/.22,0,1));}
    /** Weight of the structural swell: the flanks, giving way to the horns on the high ground, whose budget it took. */
    static double swellWeight(double e) {return gullyWeight(e)*(1-.7*peakWeight(e));}

    // ---------------------------------------------------------------- the sampler's massif term
    /** Horn relief over the body at a full envelope, metres at relief 1. */
    static final double HORN_METRES=260;
    /** How far the horn field reaches above its mean at its highest, as a multiple of the amplitude. */
    static final double HORN_REACH=1.45;
    /** Site spacing of the major horns and of the subsidiary summits, metres. */
    static final double HORN_SPACING=720,SUMMIT_SPACING=300;
    /** How hard a sloping flank tilts its cirques downhill: the fraction of the cone's slope added uphill of a
     *  site and taken away below it. */
    static final double TILT=.45;
    /** The share of the lean kept uphill of a site, and the width, in spacings, of the blend between the two sides. */
    static final double UPHILL_LEAN=.3,LEAN_BLEND=.08;
    /** The drift the lean follows on flat cores: a field of this wavelength whose slope, at this amplitude, runs to
     *  about .1, as a flank's does. */
    static final double DRIFT_WAVELENGTH=2600,DRIFT_METRES=140;
    /** How much faster the horn profile climbs past the arête, towards the vertices. */
    static final double HORN_SPIKE=2.2;
    /** The structural swell: kilometres-long sub-massifs inside a range, amplitude in metres and wavelength. */
    static final double SWELL_METRES=45,SWELL_WAVELENGTH=5200;
    /** Gully octaves, coarse to fine: wavelength and depth in metres. */
    static final double[] GULLY_WAVELENGTH={1500,640,270},GULLY_METRES={85,38,15};
    /** The mountain ribs use the same smooth, mean-free cross-profile as the smaller eroded ravines:
     *  broad interfluves, a long wall and a narrow concave foot. Normalising the harmonic bound keeps
     *  its amplitude within the old gully budget; no extra roughness or vertical room is introduced. */
    private static final double GULLY_PROFILE_BOUND=Arrays.stream(RegionalTerrain.PROFILE_NARROW).map(Math::abs).sum();
    static double gullyProfile(double real,double imaginary) {
        double pr=real,pi=imaginary,shape=0;
        for(double coefficient:RegionalTerrain.PROFILE_NARROW) {
            shape+=coefficient*pr;
            double r=pr*real-pi*imaginary;pi=pr*imaginary+pi*real;pr=r;
        }
        return shape/GULLY_PROFILE_BOUND;
    }
    /** What the horn budget sets aside for gully crests, metres at a gully scale of 1: half of the most all three
     *  octaves can raise one column at once, since their crests seldom coincide. */
    static final double GULLY_CREST=(GULLY_METRES[0]+GULLY_METRES[1]+GULLY_METRES[2])*.64;
    /** Horn means, measured over whole planets (see {@link #hornMean}). Gully harmonics carry no constant. */
    static final double HORN_MEAN_PLANE=.774,HORN_MEAN_CUBE=1.027;
    /** A tilted cone reaches lower on average, by close to a square of the tilt; measured, see the constants. */
    double hornMean(double tilt) {
        return config.topology()==PlanetConfig.Topology.CUBE?HORN_MEAN_CUBE-HORN_TILT_CUBE*tilt*tilt:HORN_MEAN_PLANE-HORN_TILT_PLANE*tilt*tilt;
    }
    static final double HORN_TILT_PLANE=.85,HORN_TILT_CUBE=1.05;

    /** The massif's relief at a column, in metres and free of its own mean: horns, cirques and arêtes on the high
     *  ground, a structural swell, and branching gullies over the whole range.
     *
     *  The terms are built in order. The slopes of the body and the swell tilt the horn field and orient the
     *  first gully. Its phase defines the floor and walls to which the second tier attaches; the second tier
     *  supplies the third tier's parent. Independent finer waves merely aimed downhill and could stay parallel
     *  without ever meeting. Here each branch climbs upstream from its parent's floor and dies before its divide.
     *  Only the smooth body and valley slopes guide the network: horn-wall coupling changed the range's
     *  drainage and silhouette too strongly in rendered comparisons, even when confined to finer tributaries.
     *
     *  HORNS: an additively weighted Voronoi distance. Distance to the nearest site is least in a cirque bowl and
     *  climbs to the Voronoi edges, which are sharp arêtes, and to the vertices where three or four bowls meet,
     *  which are horns with as many faces; along an edge it dips between vertices, which is a col. A second,
     *  finer set of sites serrates the arêtes. On a sloping flank every cone is TILTED, steeper uphill and eased
     *  below, so a bowl loses its downhill rim and runs out as a trough and its cell stretches down the fall line.
     *  Untilted, the high ground was a honeycomb of closed bowls with flat floors, which read as craters.
     *
     *  GULLIES: phase-blended oriented waves (the phacelle construction). Each of the nearest lattice points carries
     *  a wave across the local downslope direction, measured from its own jittered origin rather than from the
     *  planet's, so a turning slope bends a gully without shearing it. The blend's phase is read
     *  through a mean-free harmonic profile with a broad rib and a narrow concave foot. Fine tributaries use
     *  along-valley station waves rotated by their upstream travel across the parent wall. Each uses the same
     *  height budget as the independent octave it replaces; slow control fields vary branch reach and strength.
     *
     *  {@code horns} is the horn amplitude in metres (zero off the high ground) and {@code gullies} the gully
     *  scale, both already reduced by the caller for the ceiling and for water. */
    double relief(int face,double u,double v,double envelope,double horns,double gullies,double ridges,double hollow) {
        return relief(face,u,v,envelope,horns,gullies,ridges,hollow,null);
    }
    /** Optional component sink for bounded morphology probes: horn, swell, three gully tiers,
     *  broad fall, and the primary flow's X/Z direction. Does not alter the sampled relief. */
    double relief(int face,double u,double v,double envelope,double horns,double gullies,double ridges,double hollow,double[] terms) {
        double metres=config.side()/2.,h=2.0/grid.n;
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        int period=config.topology()==PlanetConfig.Topology.WRAPPED?config.side():0;
        // Frame: position in metres, the ground normal, and the two tangent directions a step in u and v moves.
        double px,py,pz,nx,ny,nz,ax,ay,az,bx,by,bz;
        // TOPOLOGY. On a cube the slopes below are taken along a basis that belongs to the POINT, as RegionalTerrain.ravines
        // takes its own, each offset read on its canonical face. Taken along each face's constant axes, a slope read from
        // the two sides of a rotated edge came out in two frames a quarter turn apart out of the ground's plane, and the
        // horn field it tilts (and the gullies it orients) stepped across the edge: 62 m at the face 1 / face 4 edge on
        // CubeTopologyTests' planet, against 9.5 m between neighbouring columns anywhere inside a face.
        Vec3 point=null;
        if(cube) {
            point=CubeProjection.direction(face,u,v);
            px=point.x()*metres;py=point.y()*metres;pz=point.z()*metres;nx=point.x();ny=point.y();nz=point.z();
            double rx=.41,ry=.83,rz=.37;
            ax=ry*nz-rz*ny;ay=rz*nx-rx*nz;az=rx*ny-ry*nx;double al=Math.sqrt(ax*ax+ay*ay+az*az);
            if(al<1e-6) {ax=0;ay=nz;az=-ny;al=Math.sqrt(ay*ay+az*az);}
            ax/=al;ay/=al;az/=al;
            bx=ny*az-nz*ay;by=nz*ax-nx*az;bz=nx*ay-ny*ax;
        } else {
            px=(u+1)*metres;py=0;pz=(v+1)*metres;nx=0;ny=1;nz=0;ax=1;ay=0;az=0;bx=0;by=0;bz=1;
        }
        Vec3 ea=new Vec3(ax,ay,az),eb=new Vec3(bx,by,bz);
        // The body's slope, metres per metre, from the roof the coarse field was raised with (at the typical share of
        // it the room leaves).
        double gu,gv;
        if(cube) {
            gu=(bodyAt(point,ea,h)-bodyAt(point,ea,-h))/(2*h*metres)*config.relief()*BODY_SHARE;
            gv=(bodyAt(point,eb,h)-bodyAt(point,eb,-h))/(2*h*metres)*config.relief()*BODY_SHARE;
        } else {
            gu=(grid.interpolate(body,face,u+h,v)-grid.interpolate(body,face,u-h,v))/(2*h*metres)*config.relief()*BODY_SHARE;
            gv=(grid.interpolate(body,face,u,v+h)-grid.interpolate(body,face,u,v-h))/(2*h*metres)*config.relief()*BODY_SHARE;
        }
        double total=0,horned=0;
        // Sub-massifs: a broad core has no slope of its own, and there the horn field fell back to one honeycomb
        // of equal bowls across twenty kilometres. The swell gives it ridge systems falling in every direction.
        double swellWeight=swellWeight(envelope);
        if(swellWeight>0) {
            double step=150/metres;
            double swell=RegionalTerrain.field(seed+1041,config,face,u,v,SWELL_WAVELENGTH),su,sv;
            if(cube) {
                su=(fieldAt(seed+1041,point,ea,step,SWELL_WAVELENGTH)-fieldAt(seed+1041,point,ea,-step,SWELL_WAVELENGTH))/300;
                sv=(fieldAt(seed+1041,point,eb,step,SWELL_WAVELENGTH)-fieldAt(seed+1041,point,eb,-step,SWELL_WAVELENGTH))/300;
            } else {
                su=(RegionalTerrain.field(seed+1041,config,face,u+step,v,SWELL_WAVELENGTH)-RegionalTerrain.field(seed+1041,config,face,u-step,v,SWELL_WAVELENGTH))/300;
                sv=(RegionalTerrain.field(seed+1041,config,face,u,v+step,SWELL_WAVELENGTH)-RegionalTerrain.field(seed+1041,config,face,u,v-step,SWELL_WAVELENGTH))/300;
            }
            total+=SWELL_METRES*swellWeight*swell;gu+=SWELL_METRES*swellWeight*su;gv+=SWELL_METRES*swellWeight*sv;
        }
        double gx=ax*gu+bx*gv,gy=ay*gu+by*gv,gz=az*gu+bz*gv;
        double frameMass=Math.sqrt(gx*gx+gy*gy+gz*gz);
        if(terms!=null)terms[1]=total;
        if(horns>0) {
            // The lean follows the ground's fall and, where a broad core has almost none, a slow drift of its own, so
            // every bowl opens somewhere into a trough. Where the lean gave out, a core was a honeycomb of closed round
            // bowls of one size, the horn field's lattice printed in plan (VERY_LARGE, first pass).
            double step=180/metres;
            double du,dv;
            if(cube) {
                du=(fieldAt(seed+1061,point,ea,step,DRIFT_WAVELENGTH)-fieldAt(seed+1061,point,ea,-step,DRIFT_WAVELENGTH))/360*DRIFT_METRES;
                dv=(fieldAt(seed+1061,point,eb,step,DRIFT_WAVELENGTH)-fieldAt(seed+1061,point,eb,-step,DRIFT_WAVELENGTH))/360*DRIFT_METRES;
            } else {
                du=(RegionalTerrain.field(seed+1061,config,face,u+step,v,DRIFT_WAVELENGTH)-RegionalTerrain.field(seed+1061,config,face,u-step,v,DRIFT_WAVELENGTH))/360*DRIFT_METRES;
                dv=(RegionalTerrain.field(seed+1061,config,face,u,v+step,DRIFT_WAVELENGTH)-RegionalTerrain.field(seed+1061,config,face,u,v-step,DRIFT_WAVELENGTH))/360*DRIFT_METRES;
            }
            double lx=gx+ax*du+bx*dv,ly=gy+ay*du+by*dv,lz=gz+az*du+bz*dv;
            double slope=Math.sqrt(lx*lx+ly*ly+lz*lz),tilt=TILT*Noise.smooth(Noise.clamp(slope/.12,0,1));
            double ux=slope>0?lx/slope:0,uy=slope>0?ly/slope:0,uz=slope>0?lz/slope:0;
            double wx=warp(seed+983,face,u,v),wy=cube?warp(seed+985,face,u,v):0,wz=warp(seed+987,face,u,v);
            double[] major=f1(seed+991,px+wx,py+wy,pz+wz,HORN_SPACING,cube,period,ux*tilt,uy*tilt,uz*tilt);
            double[] minor=f1(seed+997,px+wx,py+wy,pz+wz,SUMMIT_SPACING,cube,period,ux*tilt*.6,uy*tilt*.6,uz*tilt*.6);
            double field=horn(major[0],minor[0]),mean=hornMean(tilt),sites=field-mean;
            // A cirque stands down along a channel where the coarse grade never saw it (the hollow share), and the
            // channel's own valley is cut wherever the channel runs: see valleyLine.
            double cut=0;
            if(channel!=null) {
                double[] line=valleyLine(face,u,v,px,py,pz,cube,period,mean,field,horns);
                if(line[0]>0) {
                    cut=line[0];
                    // The valley's walls fall to its floor, so the gullies run down them into the channel.
                    gx+=line[1];gy+=line[2];gz+=line[3];
                    frameMass+=line[5];
                }
                // Gully crests stand down on the valley floor, where the channel runs, and not across its walls.
                // R404: eased in with the valley's own cut (RIDGE_CUT metres to full) rather than switched on wherever a reach is
                // in reach: switched, the crests stood up across a valley's wall in one step where its cut began, up to 77 m
                // on SMALL's massifs, since the crests there were otherwise held down by the channel beside them.
                ridges=Noise.lerp(ridges,Noise.smooth(Noise.clamp((line[4]-.3)/.9,0,1)),Noise.smooth(Noise.clamp(line[0]/RIDGE_CUT,0,1)));
            }
            horned=horns*(sites<0?sites*hollow:sites)-cut;
        }
        double radial=gx*nx+gy*ny+gz*nz;
        gx-=radial*nx;gy-=radial*ny;gz-=radial*nz;
        double fall=Math.sqrt(gx*gx+gy*gy+gz*gz);
        // A divide between opposing valley walls has no reliable downslope axis. Normalising their
        // small residual rotated a kilometre-scale gully through a right angle in one metre, creating
        // tall zipper ribs. Keep all coherent wall profiles unchanged; only unsupported relief fades.
        double frameSupport=MountainTributaries.frameSupport(fall,frameMass);
        double flowX=fall>1e-9?gx/fall:ax,flowY=fall>1e-9?gy/fall:ay,flowZ=fall>1e-9?gz/fall:az;
        if(terms!=null){terms[0]=horned;terms[5]=fall;terms[6]=flowX;terms[7]=flowZ;terms[8]=frameMass;terms[9]=frameSupport;}
        double parentReal=0,parentImaginary=0,parentWavelength=0,parentSupport=1;
        double parentCrossX=0,parentCrossY=0,parentCrossZ=0;
        if(gullies>0) for(int k=0;k<GULLY_WAVELENGTH.length;k++) {
            double cx,cy,cz,wavelength=GULLY_WAVELENGTH[k],support=1,strength=1;
            double[] wave;
            if(k==0) {
                cx=ny*flowZ-nz*flowY;cy=nz*flowX-nx*flowZ;cz=nx*flowY-ny*flowX;
                wave=cube?wave3(seed+1013,px,py,pz,cx,cy,cz,wavelength):wave2(seed+1013,px,pz,cx,cz,wavelength,period);
            } else {
                // Stations run ALONG the parent, while the branch's phase travels uphill as it leaves
                // the floor. This gives actual mouths, unequal branch heads, and acute confluences.
                double spacing=wavelength*.65;
                double[] along=cube?wave3(seed+1013+k*6L,px,py,pz,flowX,flowY,flowZ,spacing)
                        :wave2(seed+1013+k*6L,px,pz,flowX,flowZ,spacing,period);
                double control=RegionalTerrain.field(seed+1087+k*12L,config,face,u,v,GULLY_WAVELENGTH[k-1]*2.4);
                var branch=MountainTributaries.branch(parentReal,parentImaginary,along[0],along[1],parentWavelength,spacing,control);
                support=parentSupport*branch.support();strength=branch.strength();
                if(support<=0)break;
                wave=new double[]{branch.real(),branch.imaginary()};
                double lean=branch.crossLean();
                cx=flowX+lean*parentCrossX;cy=flowY+lean*parentCrossY;cz=flowZ+lean*parentCrossZ;
                double length=Math.sqrt(cx*cx+cy*cy+cz*cz);cx/=length;cy/=length;cz/=length;
                wavelength=spacing/length;
            }
            double depth=GULLY_METRES[k]*gullies*Noise.smooth(Noise.clamp(fall/.25,0,1))*frameSupport*support*strength;
            double carved=depth*gullyProfile(wave[0],wave[1]);
            total+=carved;
            if(terms!=null)terms[2+k]=carved;
            parentReal=wave[0];parentImaginary=wave[1];parentWavelength=wavelength;parentSupport=support;
            parentCrossX=cx;parentCrossY=cy;parentCrossZ=cz;
            double fx=cy*nz-cz*ny,fy=cz*nx-cx*nz,fz=cx*ny-cy*nx;
            double sign=fx*flowX+fy*flowY+fz*flowZ<0?-1:1;
            flowX=fx*sign;flowY=fy*sign;flowZ=fz*sign;
        }
        // The swell and the gullies stand their ridges down along a channel and keep the resolved share of their
        // hollows, as every mean-free term does; the horns have already cut their own valley.
        return horned+(total>0?total*ridges:total*hollow);
    }
    /** On a cube: the body's roof, and a noise field, a step {@code t} (in units of the sphere's radius) along a tangent
     *  of the point, read on the canonical face of wherever that lands. */
    private double bodyAt(Vec3 point,Vec3 along,double t) {
        var p=CubeProjection.project(point.add(along.scale(t)));
        return grid.interpolate(body,p.face(),p.u(),p.v());
    }
    private double fieldAt(long salt,Vec3 point,Vec3 along,double t,double wavelength) {
        var p=CubeProjection.project(point.add(along.scale(t)));
        return RegionalTerrain.field(salt,config,p.face(),p.u(),p.v(),wavelength);
    }
    /** The share of the roof's slope the room scaling typically leaves, for the tilt and the gully orientation. */
    static final double BODY_SHARE=.75;
    /** Binds the traced channels, once drainage exists and before the rivers grade their water on the surface. */
    void bindChannels(boolean[] traced,Drainage drainage) {
        int count=grid.count;boolean[] fed=new boolean[count];
        for(int i=0;i<count;i++) if(traced[i]&&drainage.downstream[i]>=0) fed[drainage.downstream[i]]=true;
        boolean[] heads=new boolean[count];
        for(int i=0;i<count;i++) heads[i]=traced[i]&&!fed[i];
        // Each reach's curve, exactly as RiverNetwork traces it before the meander is chosen: a cubic from the cell's
        // centre to its receiver's, leaving and arriving along the mean of the largest inflow's direction and the
        // outflow's. A valley centred on the straight chord would leave the traced water up to a third of a cell out on
        // its wall, above the floor beside it.
        int[] up=new int[count];Arrays.fill(up,-1);
        for(int i=0;i<count;i++) {int to=drainage.downstream[i];if(to>=0&&(up[to]<0||drainage.accumulation[i]>drainage.accumulation[up[to]])) up[to]=i;}
        int[] off=new int[count];Arrays.fill(off,-1);int reaches=0;
        for(int i=0;i<count;i++) if(traced[i]&&drainage.downstream[i]>=0) off[i]=reaches++*(CURVE+1);
        float[] x=new float[reaches*(CURVE+1)],y=new float[x.length],z=new float[x.length];
        float[] limits=new float[reaches];
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;double r=config.side()/2.,cw=config.cellWidth();int n=grid.n;
        for(int i=0;i<count;i++) if(off[i]>=0) {
            int to=drainage.downstream[i];
            double ax=grid.x(i),az=grid.z(i),bx=ax+RiverNetwork.step(grid,grid.x(i),grid.x(to)),bz=az+RiverNetwork.step(grid,grid.z(i),grid.z(to));
            double dx=bx-ax,dz=bz-az,length=Math.hypot(dx,dz);
            double[] ta=tangent(i,up,drainage),tb=tangent(to,up,drainage);
            if(ta[0]*dx+ta[1]*dz<length*.1) {ta[0]=dx/length;ta[1]=dz/length;}
            if(tb[0]*dx+tb[1]*dz<length*.1) {tb[0]=dx/length;tb[1]=dz/length;}
            if(heads[i]) {double[] s=headStart(i,ax,az,ta[0],ta[1]);ax=s[0];az=s[1];dx=bx-ax;dz=bz-az;length=Math.hypot(dx,dz);}
            double c1x=ax+ta[0]*length*.3,c1z=az+ta[1]*length*.3,c2x=bx-tb[0]*length*.3,c2z=bz-tb[1]*length*.3;
            for(int j=0;j<=CURVE;j++) {
                double t=(double)j/CURVE,s=1-t;
                double gx=s*s*s*ax+3*s*s*t*c1x+3*s*t*t*c2x+t*t*t*bx,gz=s*s*s*az+3*s*s*t*c1z+3*s*t*t*c2z+t*t*t*bz;
                int k=off[i]+j;
                if(cube) {Vec3 d=CubeProjection.direction(grid.face(i),2*(gx+.5)/n-1,2*(gz+.5)/n-1);x[k]=(float)(d.x()*r);y[k]=(float)(d.y()*r);z[k]=(float)(d.z()*r);}
                else {x[k]=(float)((gx+.5)*cw);z[k]=(float)((gz+.5)*cw);}
            }
            limits[off[i]/(CURVE+1)]=cutLimitSquared(x,y,z,off[i],cw);
        }
        curveX=x;curveY=y;curveZ=z;curveLimitSquared=limits;curve=off;
        downstream=drainage.downstream;accumulation=drainage.accumulation;head=heads;channel=traced;
    }
    /** Where a channel head begins, in grid coordinates (RiverNetwork's {@link RiverNetwork.Terrain#headStart}): of the
     *  cell's centre and six points back up the cell from it (a quarter and nearly half a cell, straight up the inflow
     *  and 35 degrees either side), the one where the horn field stands nearest a level high on the flank, under
     *  the arêtes and over the cirque floors. On a massif the coarse head lies near its ridge but the horns around it
     *  carry half the relief, so a head at the cell's centre, wherever the lattice happened to put it, sat in a bowl
     *  as often as not; placed like this a stream rises on the mountainside. Off a massif, a fixed way back up the
     *  cell. Every point stays inside the head's own cell. */
    double[] headStart(int cell,double gx,double gz,double tx,double tz) {
        double bx=gx-tx*RiverNetwork.HEAD_BACK,bz=gz-tz*RiverNetwork.HEAD_BACK;
        if(envelope[cell]<.3) return new double[]{bx,bz};
        int face=grid.face(cell),n=grid.n;boolean wrapped=config.topology()==PlanetConfig.Topology.WRAPPED;
        double target=(config.topology()==PlanetConfig.Topology.CUBE?HORN_MEAN_CUBE:HORN_MEAN_PLANE)+HEAD_PERCH;
        double bestScore=Double.NEGATIVE_INFINITY;double[] best={bx,bz};
        for(double back:new double[]{0,.25,.45}) for(double turn:back==0?new double[]{0}:new double[]{-.61,0,.61}) {
            double c=Math.cos(turn),s=Math.sin(turn),dx=-(tx*c-tz*s),dz=-(tx*s+tz*c);
            double px=gx+dx*back,pz=gz+dz*back,u=2*(px+.5)/n-1,v=2*(pz+.5)/n-1;
            if(wrapped) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
            double score=-Math.abs(hornField(face,u,v)-target)+.04*back;
            if(score>bestScore) {bestScore=score;best=new double[]{px,pz};}
        }
        return best;
    }
    /** The horn field's level, over its mean, a head is placed nearest. */
    static final double HEAD_PERCH=.45;
    /** RiverNetwork's tangent at a node: the mean of the directions in from its largest inflow and out to its receiver. */
    private double[] tangent(int node,int[] up,Drainage drainage) {
        int from=up[node],to=drainage.downstream[node];double dx=0,dz=0;
        if(from>=0&&RiverNetwork.adjacent(grid,from,node)) {dx=RiverNetwork.step(grid,grid.x(from),grid.x(node));dz=RiverNetwork.step(grid,grid.z(from),grid.z(node));double len=Math.hypot(dx,dz);dx/=len;dz/=len;}
        if(to>=0&&RiverNetwork.adjacent(grid,node,to)) {double vx=RiverNetwork.step(grid,grid.x(node),grid.x(to)),vz=RiverNetwork.step(grid,grid.z(node),grid.z(to)),len=Math.hypot(vx,vz);dx+=vx/len;dz+=vz/len;}
        double len=Math.hypot(dx,dz);return len<1e-9?new double[]{1,0}:new double[]{dx/len,dz/len};
    }
    /** Segments per traced curve, as RiverNetwork.STEPS. */
    static final int CURVE=RiverNetwork.STEPS;
    /** Metres over which the nearest point of a traced curve is blended between segments almost equally near (valleyLine). */
    static final double SEGMENT_BLEND=3;
    /** Metres of a traced valley's cut over which its walls take back their gully crests (relief). */
    static final double RIDGE_CUT=4;
    /** Heads of traced channels, and each reach's curve in metres (in space on a cube), from {@code curve[cell]}. */
    private boolean[] head;
    private int[] curve;
    private float[] curveX,curveY,curveZ,curveLimitSquared;
    private static final double VALLEY_REACH=1.05;

    /** A ball about the middle sample containing all nodes also contains every straight segment.
     * Expand by the entire cutting distance. One extra metre covers the float subtraction in
     * valleyLine (under .25 m in three axes even at the maximum planet size). Round outward. */
    static float cutLimitSquared(float[] x,float[] y,float[] z,int base,double cellWidth) {
        int mid=base+CURVE/2;
        double radius2=0;
        for(int j=base;j<=base+CURVE;j++) {
            double dx=(double)x[j]-x[mid],dy=(double)y[j]-y[mid],dz=(double)z[j]-z[mid];
            radius2=Math.max(radius2,dx*dx+dy*dy+dz*dz);
        }
        double limit=Math.sqrt(radius2)+VALLEY_REACH*cellWidth+1;
        return Math.nextUp((float)(limit*limit));
    }
    /** The deepest a valley may be cut below the horn field at its line, metres, and the slope of its walls. */
    static final double VALLEY_DEPTH=420,VALLEY_WALL=.8;
    /** Rounding of the valley's floor, metres: the width of the V's bottom, where the channel wanders. */
    static final double VALLEY_FLOOR=40;
    /** Metres by which a valley's cut must exceed its wall before the wall's slope is handed on in full (valleyLine), at
     *  the least. The wall's slope is what the gullies' depth reads (relief: deep on steep ground, fading onto the flats),
     *  so the width of this ramp is the width over which a valley floor's edge switches a gully octave on, and the
     *  coarsest of them stands forty metres. At 3 m a floor's edge put a 1,500 m gully's crest up 27 m in three blocks on
     *  the cube (CubeTopologyTests, crossing a face edge) and a LARGE coast's refinement stopped converging at .60
     *  (CoastalFormTests); at 12 m the cube's worst seam step is 6.4 m against 9.4 m inside a face and the coast .37. */
    static final double BINDING_METRES=12;
    /** A shallow cut cannot suddenly take over a kilometre-scale drainage frame. Weighting by
     *  lowering^8 over a half-metre denominator made that takeover occur within one block. The
     *  guidance now acquires authority over the same physical depth as the wall's binding ramp.
     *  Only the direction blend changes: the valley's actual cut remains the maximum below. */
    static double guidanceWeight(double lowering) {
        double depth=Math.max(0,lowering)/BINDING_METRES;
        return depth*depth;
    }
    /** The share of the cut-away relief a valley floor keeps well away from its channel. */
    static final double FLOOR_KEEP=.45,FLOOR_KEEP_LINE=.15;
    /** Catchment, km2, at which a valley's floor starts to sink below the massif's mean ground and where it is fully
     *  sunk, in horn amplitudes; and how far over that mean a head's floor stands. */
    static final double HEAD_AREA=.3,TRUNK_AREA=40,TRUNK_DEPTH=.5,HEAD_LIFT=.35;
    /** How much more the distance counts along a valley past its head than across it. */
    static final double HEAD_POINT=2.2;
    /** The deepest a head's ravine is cut, metres, and the catchments (km2) over which a reach's cut grows from that
     *  to the full valley depth. */
    static final double HEAD_CUT=22,CUT_AREA=.05,DEEP_AREA=6;
    /** How far the traced channels lower the horn field here, in metres, with the slope of that lowering's walls and
     *  how near the column lies to a valley floor: {lowering, slope x, slope y, slope z, proximity,
     *  mean tangent slope magnitude before opposing walls cancel}.
     *
     *  R240, second pass. The horn field's sites were placed with no regard to the channels, and the sampler stood
     *  every ridge down in a band one coarse cell wide either side of each one: a smooth corridor from 130 m wide
     *  on SMALL to two kilometres on VERY_LARGE wherever a channel ran, whatever it carried, cut straight through arêtes and horns. On a
     *  massif, where one cell in seven is a channel, that sawed the range into blocks and left streams at the bottom
     *  of trenches. Now each reach cuts its OWN valley, a V: the horn field above the valley's floor is taken down
     *  by at most what walls of slope {@link #VALLEY_WALL} allow at that distance from the channel, so where a
     *  channel meets an arête it notches it with open walls, and where it runs through a cirque it changes nothing.
     *  The floor stands over the massif's mean ground at a head and sinks with catchment below it, so a stream rises
     *  high, in a shallow ravine under the ridge, and only a trunk river opens a deep valley.
     *
     *  Rejected on renders: the field's minimum with a line site whose walls rose as a parabola over a width grown
     *  with catchment. Its floor was level with the massif's mean ground wherever the horns stood over it, which
     *  printed tables between the peaks in section and a spoon, a flat floor under round cliffs, at every head.
     *
     *  Distance is to the reach's traced curve (see {@link #bindChannels}); past a head's end it counts double along
     *  the valley, so a valley closes in a point rather than a round end. A reach's cut is gone by 1.05 cells, before
     *  the scan edge: the curves of the reaches the 5x5 scan cannot see stay at least 1.5 cells from the column at
     *  their cells' centres and bow at most a third of a cell off their chords, so none of them could have cut. */
    private double[] valleyLine(int face,double u,double v,double px,double py,double pz,boolean cube,int period,double mean,double field,double horns) {
        int n=grid.n;double cw=config.cellWidth(),metres=config.side()/2.,km2=cw*cw/1e6;
        int cx=(int)Math.round((u+1)*.5*n-.5),cz=(int)Math.round((v+1)*.5*n-.5);
        double best=0,proximity=10,slopeX=0,slopeY=0,slopeZ=0,slopeMass=0,weights=0,reach=VALLEY_REACH*cw;
        double wallSlope=0;
        // The deepest cut whose walls are open before the fade begins, at the gentlest slope, so the fade never
        // steepens one.
        double depth=Math.min(VALLEY_DEPTH,VALLEY_WALL*.65*.7*reach);
        // Complete by construction: a reach's traced curve stays within 1.425 cells of its own cell (the Bezier hull RiverNetwork
        // documents), it cuts to 1.05 cells from the curve, and the rounded cell costs .5, so any reach that can reach the
        // column has its cell within 2.975 of the rounded one. R404: the scan was +-2, and a reach three cells off came into
        // it with its cut and its valley floor already under way whenever the rounded cell changed -- a step, up to 77 m in
        // the massifs of SMALL, on 18 of 344 lines.
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int c=grid.index(face,cx+dx,cz+dz);if(!channel[c]||curve[c]<0) continue;
            int base=curve[c];
            // The whole curve moved by whole planet widths to lie nearest the column, on a torus.
            double shiftX=0,shiftZ=0;
            if(period>0) {shiftX=period*Math.rint((curveX[base]-px)/period);shiftZ=period*Math.rint((curveZ[base]-pz)/period);}
            // Use the very same translated curve as the projection, including across the torus seam.
            int mid=base+CURVE/2;
            double mx=curveX[mid]-shiftX-px,my=curveY[mid]-py,mz=curveZ[mid]-shiftZ-pz;
            if(mx*mx+my*my+mz*mz>curveLimitSquared[base/(CURVE+1)]) continue;
            // Nearest point on the traced curve's eight segments, with the curve parameter there and, past the head's
            // end, how far beyond it along the first segment. R404: the distance is the exact minimum, but the point,
            // its parameter and the overshoot are blended over the segments by a soft minimum of their distances
            // (SEGMENT_BLEND metres). Taken from the nearest segment alone they jumped where two segments are equally
            // near -- the inside of every bend -- and moved the valley floor, its cut and the gully crests in a step.
            double dist=Double.POSITIVE_INFINITY,fx=0,fy=0,fz=0,free=0,beyond=0,sum=0;
            // The blend is taken only for a reach within cutting distance: most of the 7x7 scan is not, and its exponentials
            // were a good part of the sampler's time on high ground.
            for(int pass=0;pass<2;pass++) for(int j=0;j<CURVE;j++) {
                if(pass==1&&j==0&&dist>=reach) break;
                double ax=curveX[base+j]-shiftX-px,ay=curveY[base+j]-py,az=curveZ[base+j]-shiftZ-pz;
                double vx=curveX[base+j+1]-curveX[base+j],vy=curveY[base+j+1]-curveY[base+j],vz=curveZ[base+j+1]-curveZ[base+j],vv=vx*vx+vy*vy+vz*vz;
                double raw=vv>0?-(ax*vx+ay*vy+az*vz)/vv:0,t=Noise.clamp(raw,0,1);
                double qx=ax+vx*t,qy=ay+vy*t,qz=az+vz*t,d=Math.sqrt(qx*qx+qy*qy+qz*qz);
                if(pass==0) {dist=Math.min(dist,d);continue;}
                double w=Math.exp(-(d-dist)/SEGMENT_BLEND);sum+=w;
                fx+=w*qx;fy+=w*qy;fz+=w*qz;free+=w*(j+t)/CURVE;beyond+=w*(j==0&&raw<0?-raw*Math.sqrt(vv):0);
            }
            if(dist>=reach) continue;
            fx/=sum;fy/=sum;fz/=sum;free/=sum;beyond=Math.min(beyond/sum,dist);
            double measured=dist;
            if(head[c]&&beyond>0) {double across=Math.sqrt(Math.max(0,dist*dist-beyond*beyond)),point=HEAD_POINT*beyond;measured=Math.sqrt(across*across+point*point);free=-beyond;}
            // The catchment the valley is cut for grows along the reach to its receiver's, so a tributary's valley sinks
            // to the floor of the valley it joins before the junction instead of hanging over it: cut for its own
            // catchment to the end, a LARGE tributary stood 27 m over its river on the last few tens of metres of its
            // line, and its water stood there as a wall.
            double own=Math.max(1e-4,accumulation[c]*km2),into=Math.max(own,accumulation[downstream[c]]*km2);
            double area=Math.exp(Noise.lerp(Math.log(own),Math.log(into),Noise.smooth(Noise.clamp((Math.max(0,free)-.3)/.7,0,1))));
            double sink=Noise.smooth(Noise.clamp(Math.log(area/HEAD_AREA)/Math.log(TRUNK_AREA/HEAD_AREA),0,1));
            double floor=mean+HEAD_LIFT-(HEAD_LIFT+TRUNK_DEPTH)*sink;
            // How deep this reach may cut at all: a ravine at a small catchment and a valley at a large one, and over a
            // head's own reach shallower still towards its end. Cut to its floor right from the head, every stream
            // that rose under a horn began in a flat-floored spoon under a round cliff; limited, it begins on the
            // mountain's face and sinks into it as it gathers water.
            double limit=HEAD_CUT+(depth-HEAD_CUT)*Noise.smooth(Noise.clamp(Math.log(area/CUT_AREA)/Math.log(DEEP_AREA/CUT_AREA),0,1));
            if(head[c]) limit=HEAD_CUT+(limit-HEAD_CUT)*Noise.smooth(Noise.clamp(free,0,1));
            double excess=Math.min(horns*Math.max(0,field-floor),limit);
            if(excess<=0) continue;
            // The slope wanders across the valley to break up planar walls. It is positive and
            // shared by all reaches here, so evaluate the two fields only for an actual cut.
            if(wallSlope==0) wallSlope=VALLEY_WALL*(.65+.7*Noise.smooth(Noise.clamp(.5+.9*RegionalTerrain.field(seed+1051,config,face,u,v,640)
                    +.5*RegionalTerrain.field(seed+1057,config,face,u,v,230),0,1)));
            // The V: full depth on the line, open walls away from it, rounded at the bottom, and faded out before the
            // scan edge.
            double rounded=Math.sqrt(measured*measured+VALLEY_FLOOR*VALLEY_FLOOR)-VALLEY_FLOOR;
            double fade=1-Noise.smooth(Noise.clamp((dist-.7*reach)/(.3*reach),0,1));
            double wall=Math.max(0,depth-wallSlope*rounded)*fade;
            // Faded out towards the scan edge and as the cut vanishes, like the lowering, so a reach coming into reach or out
            // of its cut cannot move the nearest valley floor in a step (R404; it sets the gully crests, see relief).
            proximity=Math.min(proximity,measured/Math.max(VALLEY_FLOOR,excess/wallSlope)/Math.max(1e-9,fade*Noise.smooth(Noise.clamp(excess,0,1))));
            // The floor keeps a share of the relief it was cut from, growing away from the channel, so a valley floor is
            // broken ground rather than a smooth sheet laid down the body; the channel's own line is cut clean.
            double keep=FLOOR_KEEP_LINE+(FLOOR_KEEP-FLOOR_KEEP_LINE)*Noise.smooth(Noise.clamp((measured-VALLEY_FLOOR)/(3*VALLEY_FLOOR),0,1));
            double lowering=Math.min(excess*(1-keep),wall);
            best=Math.max(best,lowering);
            // Where the wall binds, the ground climbs away from the channel at the wall's slope. R404: blended over the reaches
            // by their lowering and eased in as the wall comes to bind, not taken from the deepest reach alone and switched
            // on where the wall binds: that slope orients the gullies, and either switch turned them in a step -- 44 m on
            // MountainGrainTests' refinement lines on SMALL, and on 19 of 342 massif lines there a step of over a metre
            // in 6 cm, the worst 64 m, before the ravines were added. R405: eased over at least BINDING_METRES of binding
            // however shallow the cut, or a shallow valley still switches in a step -- a 19.7 m cliff across a coast on
            // LARGE once the erosion core moved a channel beside it (CoastalFormTests), and the gullies with it.
            if(dist>1e-6) {
                double bound=excess*(1-keep),binds=Noise.smooth(Noise.clamp((bound-wall)/Math.max(BINDING_METRES,.25*bound),0,1));
                double k=wallSlope*fade*(measured/(rounded+VALLEY_FLOOR))*(measured/dist)/dist*binds,weight=guidanceWeight(lowering);
                slopeX-=fx*k*weight;slopeY-=fy*k*weight;slopeZ-=fz*k*weight;weights+=weight;
                double tangentX=fx,tangentY=fy,tangentZ=fz;
                if(cube) {
                    double radial=(fx*px+fy*py+fz*pz)/(metres*metres);
                    tangentX-=radial*px;tangentY-=radial*py;tangentZ-=radial*pz;
                }
                slopeMass+=Math.sqrt(tangentX*tangentX+tangentY*tangentY+tangentZ*tangentZ)*k*weight;
            }
        }
        // The unit denominator represents BINDING_METRES of lowering, since the weights use that scale.
        // Its square gives a broad, continuous takeover and avoids winner-like high-power normal selection.
        double norm=1/(weights+1);
        return new double[]{best,slopeX*norm,slopeY*norm,slopeZ*norm,proximity,slopeMass*norm};
    }
    /** Horns and arêtes from the major sites' distance, serrated by the minor ones where the ground is already
     *  high. The major profile is flat-floored in a cirque and steepens to the arête, and past a typical horn it
     *  bends over smoothly, so a rare far-flung vertex is a tall horn and not a spire. No clamp anywhere: a floor
     *  clamped to zero printed every cirque as a flat disc, which is how the first version made craters. */
    static double horn(double major,double minor) {
        double r1=major/.66,r2=minor/.66;
        // Convex all the way up: the profile steepens to the arête and only the rare tail past 2 bends. A
        // saturating curve from zero rounded every summit into a dome, which is the semicircle R240 forbids.
        // R240, second pass: past the arête the profile climbs faster (a square added from r1 .95, which joins with
        // no break of slope) and bends only much later, so the vertices where bowls meet stand up as pyramids over
        // their arêtes while the bowls keep the rounded floors of the first pass. A steeper power throughout was
        // rendered and rejected: its broad flat floors under sharp rims printed every core as a honeycomb of craters.
        double past=Math.max(0,r1-.95);
        double h1=Math.pow(r1,2.1)+HORN_SPIKE*past*past,h2=Math.pow(r2,1.5);
        h1=h1<2.1?h1:2.1+.45*Math.tanh((h1-2.1)/.45);
        h2=h2<1?h2:1+.3*Math.tanh((h2-1)/.3);
        return .8*h1+.34*h2*(.3+.7*Math.min(1,r1));
    }
    /** Domain warp in metres at two scales. A warp longer than a Voronoi cell is locally a translation and leaves
     *  every arête ruler-straight (the lesson MaterialBoundary learned), so the finer term is shorter than the
     *  horn spacing and bends each edge along its own length. */
    private double warp(long salt,int face,double u,double v) {
        return RegionalTerrain.field(salt,config,face,u,v,1900)*230+RegionalTerrain.field(salt+7,config,face,u,v,560)*110;
    }
    /** The untilted horn field at a column, for measuring its mean: see {@link #relief}. */
    double hornField(int face,double u,double v) {
        double metres=config.side()/2.;boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        int period=config.topology()==PlanetConfig.Topology.WRAPPED?config.side():0;
        double px,py,pz;
        if(cube) {Vec3 n=CubeProjection.direction(face,u,v);px=n.x()*metres;py=n.y()*metres;pz=n.z()*metres;}
        else {px=(u+1)*metres;py=0;pz=(v+1)*metres;}
        double wx=warp(seed+983,face,u,v),wy=cube?warp(seed+985,face,u,v):0,wz=warp(seed+987,face,u,v);
        return horn(f1(seed+991,px+wx,py+wy,pz+wz,HORN_SPACING,cube,period,0,0,0)[0],f1(seed+997,px+wx,py+wy,pz+wz,SUMMIT_SPACING,cube,period,0,0,0)[0]);
    }
    /** Nearest additively weighted site distance in units of the spacing, with its gradient per metre:
     *  {d, dd/dx, dd/dy, dd/dz}. On a torus the lattice holds a whole number of cells per side and indices wrap,
     *  so the field closes exactly across the seam. */
    private static double[] f1(long salt,double x,double y,double z,double spacing,boolean volume,int period,double tx,double ty,double tz) {
        int cellsPerSide=period>0?Math.max(1,(int)Math.round(period/spacing)):0;
        double s=period>0?(double)period/cellsPerSide:spacing;
        double gx=x/s,gy=y/s,gz=z/s;int ix=(int)Math.floor(gx),iy=(int)Math.floor(gy),iz=(int)Math.floor(gz);
        double best=1e9,bx=0,by=0,bz=0;
        int yr=volume?1:0;
        for(int dy=-yr;dy<=yr;dy++) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int cx=ix+dx,cy=iy+dy,cz=iz+dz;
            int hx=cellsPerSide>0?Math.floorMod(cx,cellsPerSide):cx,hz=cellsPerSide>0?Math.floorMod(cz,cellsPerSide):cz;
            long h=Noise.mix(salt^(hx*0x9e3779b97f4a7c15L)^(cy*0x632be59bd9b4e019L)^(hz*0x85157af5d66d8415L));
            double sx=cx+.1+.8*Noise.unit(h),sy=volume?cy+.1+.8*Noise.unit(h+1):gy,sz=cz+.1+.8*Noise.unit(h+2);
            double ddx=gx-sx,ddy=gy-sy,ddz=gz-sz,r=Math.sqrt(ddx*ddx+ddy*ddy+ddz*ddz);
            // A larger weight widens a bowl at its neighbours' expense: bowls, horns and cols of every size. Added
            // rather than subtracted, so the distance never goes negative and needs no clamp to a floor. The tilt,
            // under 1 in length, leans the cone: steeper uphill of its site, gentler below.
            // R240, second pass: the lean opens a bowl downhill in full but steepens it uphill only by a third,
            // blended through a hyperbola so no crease runs through the site. Leaning uphill in full carried every
            // bowl's upper rim far past the profile's bend, and each rim was planed into a table in section.
            double lean=ddx*tx+ddy*ty+ddz*tz,e=LEAN_BLEND;
            double d=r+(1+UPHILL_LEAN)/2*lean-(1-UPHILL_LEAN)/2*(Math.sqrt(lean*lean+e*e)-e)+.22*(1-Noise.unit(h+3));
            if(d<best) {
                best=d;double inv=r>1e-9?1/r:0,dl=(1+UPHILL_LEAN)/2-(1-UPHILL_LEAN)/2*lean/Math.sqrt(lean*lean+e*e);
                bx=(ddx*inv+tx*dl)/s;by=(ddy*inv+ty*dl)/s;bz=(ddz*inv+tz*dl)/s;
            }
        }
        return new double[]{best,bx,by,bz};
    }
    /** A wave across the unit direction (ax,az), phase-blended over the four nearest lattice points: {cos sum,
     *  sin sum, length}. Each point's wave is measured from a jittered origin rather than given a random phase:
     *  a slope reverses across every ridge, and a random phase would then change the wave there and print a
     *  step along the crest, while a cosine of a reversed distance is the same cosine (and the sine only flips
     *  sign, which the caller's |phase| cannot see). */
    static double[] wave2(long salt,double x,double z,double ax,double az,double wavelength,int period) {
        return wave2(salt,x,z,ax,az,wavelength,period,new double[3]);
    }
    static double[] wave2(long salt,double x,double z,double ax,double az,double wavelength,int period,double[] out) {
        int cellsPerSide=period>0?Math.max(1,(int)Math.round(period/wavelength)):0;
        double s=period>0?(double)period/cellsPerSide:wavelength;
        double gx=x/s,gz=z/s;int ix=(int)Math.floor(gx),iz=(int)Math.floor(gz);double fx=gx-ix,fz=gz-iz;
        double c=0,sn=0;
        for(int dz=0;dz<=1;dz++) for(int dx=0;dx<=1;dx++) {
            int cx=ix+dx,cz=iz+dz;
            int hx=cellsPerSide>0?Math.floorMod(cx,cellsPerSide):cx,hz=cellsPerSide>0?Math.floorMod(cz,cellsPerSide):cz;
            double w=Noise.smooth(dx==0?1-fx:fx)*Noise.smooth(dz==0?1-fz:fz);
            long hash=Noise.mix(salt^(hx*0x9e3779b97f4a7c15L)^(hz*0x85157af5d66d8415L));
            double ox=(cx+Noise.unit(hash)-.5)*s,oz=(cz+Noise.unit(hash+1)-.5)*s;
            double phase=((x-ox)*ax+(z-oz)*az)/wavelength*2*Math.PI;
            c+=w*Math.cos(phase);sn+=w*Math.sin(phase);
        }
        out[0]=c;out[1]=sn;out[2]=Math.sqrt(c*c+sn*sn);return out;
    }
    /** The same on a cube, over the eight nearest points of a volume lattice around the sphere. */
    static double[] wave3(long salt,double x,double y,double z,double ax,double ay,double az,double wavelength) {
        return wave3(salt,x,y,z,ax,ay,az,wavelength,new double[3]);
    }
    static double[] wave3(long salt,double x,double y,double z,double ax,double ay,double az,double wavelength,double[] out) {
        double gx=x/wavelength,gy=y/wavelength,gz=z/wavelength;
        int ix=(int)Math.floor(gx),iy=(int)Math.floor(gy),iz=(int)Math.floor(gz);double fx=gx-ix,fy=gy-iy,fz=gz-iz;
        double c=0,sn=0;
        for(int dy=0;dy<=1;dy++) for(int dz=0;dz<=1;dz++) for(int dx=0;dx<=1;dx++) {
            int cx=ix+dx,cy=iy+dy,cz=iz+dz;
            double w=Noise.smooth(dx==0?1-fx:fx)*Noise.smooth(dy==0?1-fy:fy)*Noise.smooth(dz==0?1-fz:fz);
            long hash=Noise.mix(salt^(cx*0x9e3779b97f4a7c15L)^(cy*0x632be59bd9b4e019L)^(cz*0x85157af5d66d8415L));
            double ox=(cx+Noise.unit(hash)-.5)*wavelength,oy=(cy+Noise.unit(hash+1)-.5)*wavelength,oz=(cz+Noise.unit(hash+2)-.5)*wavelength;
            double phase=((x-ox)*ax+(y-oy)*ay+(z-oz)*az)/wavelength*2*Math.PI;
            c+=w*Math.cos(phase);sn+=w*Math.sin(phase);
        }
        out[0]=c;out[1]=sn;out[2]=Math.sqrt(c*c+sn*sn);return out;
    }
}
