package org.realisticworldgen.surf;

import java.util.ArrayList;
import java.util.List;

import org.realisticworldgen.planet.RiverFlowSample;

/** RL-13. THE SPRAY OF A RAPID, as arithmetic and a recipe and nothing else: no level, no particle class, no client
 *  class. {@code client/RapidSpray} is a thin {@code AirEffect} that asks this for how many particles it wants and then
 *  spawns what this hands back, and {@code tools/RapidPreviewMain} runs the very same code to draw its pictures, so what
 *  the pictures show is what the game throws.
 *
 *  The chain: {@link RapidEmitters} finds WHERE (built once with each surf field, see {@link #plan}); {@link SprayRules}
 *  says how much each is worth right now; this class sums that into {@link #want}, builds an alias table over the
 *  weights every {@link #REBUILD} ticks and, in {@link #emit}, draws emitters from it and spawns each draw's
 *  particles by the type's recipe. A draw gives more than one particle, so the number of DRAWS is the share divided by
 *  the mean particles per draw {@code m}, and the tick also stops once it has spawned the share, so the particle count
 *  (not the draw count) is what the cap and the budget see. */
public final class RapidSprayModel {
    /** Particles a tick this effect may take, whatever it wants: the cap on the one {@code Air.install} line. */
    public static final int CAP=40;
    /** Emitters kept near the player, and how often they are re-picked and the alias table is rebuilt, in ticks. */
    public static final int NEAREST=256,RESORT=20,REBUILD=10;
    /** Spray is full inside {@link #NEAR} blocks and gone at {@link #FAR}; the sum of weights is scaled by {@link #WANT_GAIN}. */
    public static final double NEAR=20,FAR=56,WANT_GAIN=2.2;
    /** Under water deeper than this the player sees no spray. */
    public static final double DEEPEST_UNDER=4;
    /** The mean particles of one HOLE and one LIP draw; a ROCK draw's depends on its {@code q}. */
    public static final double HOLE_MEAN=1.25,LIP_MEAN=1.5;

    /** What is thrown: the water's own droplets, or a white puff (vanilla sea foam until RL-24 adds its own). */
    public enum Kind {SPLASH,PUFF}
    /** Where one particle goes. */
    @FunctionalInterface public interface Sink {
        /** Recheck a selected lip against the resident terrain. Offline sinks use the surveyed plan. */
        default boolean lipCell(int x,int z) {return true;}
        void particle(Kind kind,double x,double y,double z,double dx,double dy,double dz);
    }
    /** A uniform random number in [0, 1). */
    @FunctionalInterface public interface Rng {double next();}
    /** Whether a point is worth drawing at all (in front of the camera or close). */
    @FunctionalInterface public interface Sight {boolean sees(double x,double y,double z);}

    /** What is true of an emitter right now: the water's speed in blocks a second, the live scale of the river (1 is
     *  its authored size) and the gain of its reach's class. */
    public record Factors(double v,double s,double gain) {}
    /** Reads the live factors of an emitter. {@code binGain} is the gain the field itself gives its bin, for a source
     *  with no class of its own. Before RL-32 the field's speed and {@code s = 1} are used: {@link #FIELD}. */
    @FunctionalInterface public interface Live {
        Factors of(RapidEmitters.Emitter e,double binGain);
        Live FIELD=(e,g)->new Factors(e.speed(),1,g);

        /** RS-6. The factors with the live river flow: where {@code sampler} has a sample at the emitter's cell,
         *  {@code v = max(field speed, 20 u)} (u in blocks a tick, v in blocks a second), {@code s = 1} and the bin's gain
         *  grows to {@code 1 + WHITE_GAIN} (2x) between {@link #WHITE_FROM} and {@link #WHITE_TO} blocks a tick, so a
         *  torrent throws twice the spray of a run. With no sample (or a sample that is not a finite speed) the result
         *  is {@link #FIELD}'s exactly. The sampler is {@code (x, z) -> RiverFlow.sampleColumn(level, x, z)}. */
        static Live of(FlowSampler sampler) {
            return (e,g)->{
                RiverFlowSample s=sampler.at(e.x(),e.z());
                if(s==null) return FIELD.of(e,g);
                double u=s.speed();
                if(!(u>=0)||Double.isInfinite(u)) return FIELD.of(e,g);
                return new Factors(Math.max(e.speed(),20*u),1,g*(1+WHITE_GAIN*smoothstep(WHITE_FROM,WHITE_TO,u)));
            };
        }
    }

    /** RS-6. The live river flow at a block column, or null where there is no river sample. Server side this is the
     *  planet's field; on the client it is what {@code river_currents_v2} delivered. Shared with {@link RapidVoice}. */
    @FunctionalInterface public interface FlowSampler {
        RiverFlowSample at(int x,int z);
    }
    /** RS-6. The extra gain at full whitewater: gain x (1 + WHITE_GAIN) from {@link #WHITE_TO} blocks a tick on, rising
     *  by smoothstep from {@link #WHITE_FROM} (the RAPID class starts at 0.13, a torrent at 0.19). */
    public static final double WHITE_GAIN=1.0,WHITE_FROM=.10,WHITE_TO=.24;
    /** The GLSL smoothstep: 0 below {@code a}, 1 above {@code b}, 3t^2 - 2t^3 between. */
    public static double smoothstep(double a,double b,double x) {
        double t=Math.clamp((x-a)/(b-a),0,1);
        return t*t*(3-2*t);
    }

    /** The emitters of one field and the gain of the bin each stands in. Built on the surf thread with the field.
     *  A null mask means all draws are exposed. Keep the two-argument constructor for existing callers. */
    public record Plan(List<RapidEmitters.Emitter> emitters,double[] gain,boolean[] blocked) {
        public Plan(List<RapidEmitters.Emitter> emitters,double[] gain) {this(emitters,gain,null);}
        public static final Plan EMPTY=new Plan(List.of(),new double[0]);
        public boolean isEmpty() {return emitters.isEmpty();}
    }

    /** The plan of a field: its emitters, and for each the {@link SprayRules#gainOfPower gain} of its 16-block bin read
     *  from the same {@link RapidVoice} the sound uses (a bin is asked once). */
    public static Plan plan(SurfField f) {
        var emitters=RapidEmitters.of(f);
        if(emitters.isEmpty()) return Plan.EMPTY;
        // Keep the original order and weights. Redistributing covered slots concentrates the spray
        // along the remaining open edge. No extra array on a fully exposed rapid.
        boolean[] blocked=null;
        int visible=0;
        for(int k=0;k<emitters.size();k++) {
            var e=emitters.get(k);
            int i=f.index(e.x(),e.z());
            boolean lip=e.type()==RapidEmitters.Type.LIP;
            if((f.flags[i]&SurfField.COVERED)==0 &&
                    (lip ? clearLip(f,e) : hasExposedStep(f,i,true)||hasExposedStep(f,i,false))) {
                visible++;
            } else {
                if(blocked==null) blocked=new boolean[emitters.size()];
                blocked[k]=true;
            }
        }
        if(visible==0) return Plan.EMPTY;
        int bins=(f.size+RapidVoice.BIN-1)/RapidVoice.BIN;
        double[] perBin=new double[bins*bins];
        java.util.Arrays.fill(perBin,Double.NaN);
        double[] gain=new double[emitters.size()];
        for(int k=0;k<gain.length;k++) {
            var e=emitters.get(k);
            int bx=Math.clamp((e.x()-f.originX)/RapidVoice.BIN,0,bins-1),bz=Math.clamp((e.z()-f.originZ)/RapidVoice.BIN,0,bins-1);
            int b=bz*bins+bx;
            if(Double.isNaN(perBin[b])) {
                double cx=f.originX+bx*RapidVoice.BIN+RapidVoice.BIN/2.,cz=f.originZ+bz*RapidVoice.BIN+RapidVoice.BIN/2.;
                var voice=RapidVoice.of(f,cx,cz,RapidVoice.BIN,2);
                perBin[b]=SprayRules.gainOfPower(voice==null?0:voice.power());
            }
            gain[k]=perBin[b];
        }
        return new Plan(List.copyOf(emitters),gain,blocked);
    }

    // A lip on open water can still spray into the next cell. Allow the .35 edge scatter
    // plus .10 jitter on either axis, including diagonal ties. Check at most four cells.
    private static final double LIP_REACH=.45;
    private static boolean clearLip(SurfField f,RapidEmitters.Emitter e) {
        boolean drop=false;
        for(int z=(int)Math.floor(e.pz()-LIP_REACH);z<=Math.floor(e.pz()+LIP_REACH);z++)
            for(int x=(int)Math.floor(e.px()-LIP_REACH);x<=Math.floor(e.px()+LIP_REACH);x++) {
                if(!f.holds(x,z)) return false;
                int j=f.index(x,z);
                if((f.flags[j]&(SurfField.COVERED|SurfField.UNLOADED))!=0) return false;
                if(f.water(j)?f.surface[j]>e.py():f.ground[j]>=e.py()) return false;
                if(f.water(j)?f.surface[j]<e.py():f.ground[j]<e.py()-1.2F) drop=true;
            }
        return drop;
    }

    // A missing column has ground=0, and ice can lower the sampled water top by one block.
    // Both can mimic a fall, even lending speed to rocks several blocks back. Follow the field's
    // decreasing tread distance to check the actual step. A hole can also lie BELOW a real drop.
    private static boolean hasExposedStep(SurfField f,int i,boolean down) {
        float[] distance=down?f.toLip:f.fromLip;
        if(distance[i]>2*f.size) return false; // includes the field's unreachable sentinel
        for(int left=2*f.size;left>=0;left--) {
            int x=i%f.size,z=i/f.size,next=i;
            for(int nz=Math.max(0,z-1);nz<=Math.min(f.size-1,z+1);nz++)
                for(int nx=Math.max(0,x-1);nx<=Math.min(f.size-1,x+1);nx++) {
                    int j=nz*f.size+nx;
                    if((f.flags[j]&(SurfField.COVERED|SurfField.UNLOADED))!=0) continue;
                    if(distance[i]==0) {
                        if(f.water(j)) {
                            if(down?f.surface[j]<f.surface[i]:f.surface[j]>f.surface[i]) return true;
                        } else if(down&&f.ground[j]<f.surface[i]-1.2F) return true;
                    } else if(f.water(j)&&f.surface[j]==f.surface[i]&&distance[j]<distance[next]) next=j;
                }
            if(next==i) return false;
            i=next;
        }
        return false;
    }

    /** {@code 1} within {@code near}, {@code 0} beyond {@code far}, smooth between (the curve every Air effect uses). */
    public static double fade(double distance,double near,double far) {
        if(distance<=near) return 1;
        if(distance>=far) return 0;
        double t=1-(distance-near)/(far-near);
        return t*t*(3-2*t);
    }

    /** {@code ramp(v, 1, 5) x s^.3}: how hard a particle is thrown. */
    public static double q(double v,double s) {
        return SprayRules.ramp(v,1,5)*Math.pow(SprayRules.clampScale(s),.3);
    }

    /** The mean particles of one draw of this type at throw strength {@code q}. */
    public static double mean(RapidEmitters.Type type,double q) {
        return switch(type) {case ROCK->1+.35+.4*q;case LIP->LIP_MEAN;case HOLE->HOLE_MEAN;};
    }

    /** Whole draws from a real number: the fraction left over is a chance. */
    public static int count(double share,Rng rng) {
        if(!(share>0)) return 0;
        int whole=(int)share;
        return rng.next()<share-whole?whole+1:whole;
    }

    /** Vose's alias method: a pick in constant time with the probability of each weight's share. */
    static final class Alias {
        final double[] prob;final int[] alias;
        Alias(double[] weights) {
            int n=weights.length;
            double sum=0;
            for(double w:weights) sum+=w;
            prob=new double[n];alias=new int[n];
            double[] scaled=new double[n];
            int[] small=new int[n],large=new int[n];int ns=0,nl=0;
            for(int i=0;i<n;i++) {
                scaled[i]=weights[i]/sum*n;
                if(scaled[i]<1) small[ns++]=i; else large[nl++]=i;
            }
            while(ns>0&&nl>0) {
                int s=small[--ns],l=large[--nl];
                prob[s]=scaled[s];alias[s]=l;
                scaled[l]=scaled[l]+scaled[s]-1;
                if(scaled[l]<1) small[ns++]=l; else large[nl++]=l;
            }
            while(nl>0) prob[large[--nl]]=1;
            while(ns>0) prob[small[--ns]]=1;
        }
        int pick(Rng rng) {
            int n=prob.length;
            double u=rng.next()*n;
            int i=Math.min(n-1,(int)u);
            return u-i<prob[i]?i:alias[i];
        }
    }

    // ---------------------------------------------------------------- one player's spray

    private Plan plan=Plan.EMPTY;
    private int[] nearIndex=new int[0];
    private long sortedAt=Long.MIN_VALUE,tableAt=Long.MIN_VALUE;
    private double[] weight=new double[0],throwQ=new double[0];
    private Alias table;
    private int[] tableIndex=new int[0];
    private double[] tableQ=new double[0];
    private double meanPerDraw;
    private int holeDraws;

    /** How many particles this tick would like, as a real number, given the plan the surf thread built and where the
     *  player is. 0 with no plan, no emitters or a player {@code deepUnder} water (see {@link #DEEPEST_UNDER}).
     *  {@code tick} is the game clock; the nearest {@link #NEAREST} emitters are re-picked every {@link #RESORT} ticks
     *  and the alias table rebuilt every {@link #REBUILD}. */
    public double want(Plan plan,double px,double py,double pz,boolean deepUnder,Live live,Sight sight,long tick) {
        if(plan==null||plan.isEmpty()||deepUnder) {table=null;weight=new double[0];return 0;}
        if(plan!=this.plan||tick-sortedAt>=RESORT||tick<sortedAt) resort(plan,px,py,pz,tick);
        double sum=0;
        boolean exposed=false;
        int n=nearIndex.length;
        if(weight.length!=n) {weight=new double[n];throwQ=new double[n];}
        for(int k=0;k<n;k++) {
            int idx=nearIndex[k];
            var e=plan.emitters().get(idx);
            var f=live.of(e,plan.gain()[idx]);
            double b=SprayRules.liveBroken(e.broken(),f.s());
            double w=SprayRules.weight(e.type(),e.base(b),f.gain(),f.v());
            double dx=e.px()-px,dy=e.py()-py,dz=e.pz()-pz;
            double fade=w>0?fade(Math.sqrt(dx*dx+dy*dy+dz*dz),NEAR,FAR):0;
            weight[k]=fade>0&&sight.sees(e.px(),e.py(),e.pz())?w*fade:0;
            throwQ[k]=q(f.v(),f.s());
            sum+=weight[k];
            if(weight[k]>0&&(plan.blocked==null||!plan.blocked[idx])) exposed=true;
        }
        if(!exposed) {table=null;return 0;}
        if(table==null||tick-tableAt>=REBUILD||tick<tableAt) rebuild(tick);
        return sum*WANT_GAIN;
    }

    private void resort(Plan plan,double px,double py,double pz,long tick) {
        this.plan=plan;sortedAt=tick;table=null;
        var all=plan.emitters();
        int n=all.size();
        double[] d=new double[n];
        List<Integer> keep=new ArrayList<>();
        for(int i=0;i<n;i++) {
            var e=all.get(i);
            double dx=e.px()-px,dy=e.py()-py,dz=e.pz()-pz;
            d[i]=dx*dx+dy*dy+dz*dz;
            if(d[i]<FAR*FAR) keep.add(i);
        }
        keep.sort((a,b)->Double.compare(d[a],d[b]));
        int m=Math.min(NEAREST,keep.size());
        nearIndex=new int[m];
        for(int k=0;k<m;k++) nearIndex[k]=keep.get(k);
    }

    private void rebuild(long tick) {
        tableAt=tick;
        int n=weight.length;
        tableIndex=nearIndex.clone();
        tableQ=throwQ.clone();
        double[] w=weight.clone();
        table=new Alias(w);
        double sum=0,m=0;
        for(double x:w) sum+=x;
        for(int k=0;k<n;k++) m+=w[k]/sum*mean(plan.emitters().get(tableIndex[k]).type(),tableQ[k]);
        meanPerDraw=m;
    }

    /** The mean particles per draw of the table now standing (about 1.6 in a rapid); 0 with no table. */
    public double meanPerDraw() {return table==null?0:meanPerDraw;}

    // The destination can still be open after the other side of a step freezes or unloads.
    // Check the same footprint as clearLip once per selected lip, never the whole plan.
    private static boolean stillOpen(RapidEmitters.Emitter e,Sink sink) {
        for(int z=(int)Math.floor(e.pz()-LIP_REACH);z<=Math.floor(e.pz()+LIP_REACH);z++)
            for(int x=(int)Math.floor(e.px()-LIP_REACH);x<=Math.floor(e.px()+LIP_REACH);x++)
                if(!sink.lipCell(x,z)) return false;
        return true;
    }

    private static final Sink DISCARD=(kind,x,y,z,dx,dy,dz)->{};

    /** Spend {@code share} particles. Draws {@code count(share / m)} emitters from the alias table, stops once it has
     *  spent the share (including blocked slots), and never spawns more than {@code min(CAP, ceil(share))}. Returns the particles spawned. */
    public int emit(double share,Rng rng,Sink sink) {
        if(table==null||!(meanPerDraw>0)||!(share>0)) return 0;
        int limit=(int)Math.min(CAP,Math.ceil(share-1e-9));
        int draws=count(share/meanPerDraw,rng);
        int spent=0,spawned=0;
        for(int d=0;d<draws&&spent<share&&spent<limit;d++) {
            int k=table.pick(rng),idx=tableIndex[k];
            // A hidden draw consumes its normal recipe, RNG and slots. Never retry it.
            boolean skip=plan.blocked!=null&&plan.blocked[idx];
            var e=plan.emitters().get(idx);
            if(!skip&&e.type()==RapidEmitters.Type.LIP&&!stillOpen(e,sink)) skip=true;
            int n=draw(e,tableQ[k],rng,skip?DISCARD:sink,limit-spent);
            spent+=n;
            if(!skip) spawned+=n;
        }
        return spawned;
    }

    /** One draw of one emitter by its type's recipe, at most {@code room} particles. Returns how many it spawned. */
    int draw(RapidEmitters.Emitter e,double q,Rng rng,Sink sink,int room) {
        double fx=e.flowX(),fz=e.flowZ();
        // Along the face or the cell edge the spray is born on, so a run of rock faces is not a row of dots.
        double nx=e.px()-(e.x()+.5),nz=e.pz()-(e.z()+.5);
        double tx=Math.abs(nz)>Math.abs(nx)?1:0,tz=1-tx;
        double j=(rng.next()-.5)*.7;
        double x=e.px()+tx*j,z=e.pz()+tz*j,y=e.py();
        int n=0;
        switch(e.type()) {
            case ROCK -> {
                // The face is the edge of the cell the rock is in: step back into the water so a drop is not born in stone.
                double bx=x-nx*.2,bz=z-nz*.2;
                sink.particle(Kind.SPLASH,bx,y+.05,bz,fx*.08+(rng.next()-.5)*.1,.18+.25*q,fz*.08+(rng.next()-.5)*.1);
                n=1;
                if(n<room&&rng.next()<.35+.4*q) {
                    sink.particle(Kind.PUFF,bx,y+.1+.3*rng.next(),bz,fx*.03,.02,fz*.03);
                    n++;
                }
            }
            case LIP -> {
                int count=rng.next()<.5?2:1;
                for(int i=0;i<count&&n<room;i++) {
                    // Vanilla SplashParticle only accepts signed X/Z with a zero Y argument.
                    // It supplies the upward kick itself. A positive Y randomizes all three axes.
                    sink.particle(Kind.SPLASH,x+(rng.next()-.5)*.2,y+.05,z+(rng.next()-.5)*.2,
                            fx*.10+(rng.next()-.5)*.04,0,fz*.10+(rng.next()-.5)*.04);
                    n++;
                }
            }
            case HOLE -> {
                double hx=e.px()+(rng.next()-.5)*.6,hz=e.pz()+(rng.next()-.5)*.6;
                sink.particle(Kind.PUFF,hx,y+.05,hz,0,.01,0);
                n=1;
                if(++holeDraws%4==0&&n<room) {
                    sink.particle(Kind.SPLASH,hx,y+.05,hz,-fx*.06,.12+.1*q,-fz*.06);
                    n++;
                }
            }
        }
        return n;
    }
}
