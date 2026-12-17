package org.realisticworldgen.surf;

import org.realisticworldgen.planet.RiverFlowSample;

/** R396, R372. WHAT A RAPID SOUNDS LIKE FROM WHERE A PLAYER IS STANDING, worked out from the whitewater field.
 *
 *  This is the arithmetic of the rapid's voice and nothing else -- no level, no sound manager, no client class -- so
 *  the game plays exactly what {@code gradlew rapidPreview} measures on R396's study reach, and a number argued with in
 *  one place is the number heard in the other.
 *
 *  <h2>How loud</h2>
 *  A river makes noise by losing height. The rate it does that is rho g Q S, discharge times energy slope: here the
 *  DISCHARGE OF ITS BROKEN WATER (broken times depth times speed, summed) times the MEAN SLOPE of the reach round it
 *  (fall over all its water). Broken, because smooth water at the same discharge and slope is nearly silent, and that is
 *  the difference between a tongue and the hole below it. Eddies and pools need no clause of their own: slack water is
 *  not broken and adds nothing, which is R396's "and {@code slack} for where it does not" coming out of the arithmetic
 *  instead of out of a rule.
 *
 *  <h2>Which rapid</h2>
 *  A river has more than one. The first version of this took ONE power-weighted centre over the whole box round the
 *  player, and with a riffle above a pool and a boulder rapid below it that centre landed in the silent pool between
 *  them -- a voice coming out of flat water. So the box is cut into {@link #BIN}-block bins, the bin a listener would
 *  actually hear is chosen by INTENSITY (its power over the square of its distance, which is what an ear receives),
 *  and the source is that bin and its eight neighbours: a reach about fifty blocks across, which holds one rapid.
 *
 *  <h2>Heard before it is seen, and CALIBRATED rather than derived</h2>
 *  For one tone from one point, how far a source carries goes as the root of its power. That law was tried first and it
 *  is not what a player on this river would hear, for a reason worth writing down: the field's power is COMPRESSED at
 *  the top. Depth, fall and broken all cap ({@link #CARRY}, {@link #STEEPEST}, and one), so on R396's study reach the
 *  whole boulder rapid measures only about twice the riffle, where a real one dissipates many times as much; and the
 *  root of two is a riffle and a rapid heard from nearly the same distance. What carries is also the LOW end, which a big
 *  reach puts out disproportionately more of while a riffle is mostly hiss the air eats. So the hearing radius goes
 *  LINEARLY with power and the volume as its power to one and a half, both set against the study reach by
 *  {@code gradlew rapidPreview}'s table of what is heard: a riffle at a third of a rapid's loudness and half its reach.
 *  Past {@link #FAR} blocks, and past {@link #FAR_SHARE} of its own hearing radius, a rapid speaks with the distant
 *  voice: the roar without its top. */
public record RapidVoice(double power,double x,double y,double z,double fall,double speed,double broken) {
    /** Bin size in blocks: about the length of one riffle or one boulder rapid. */
    public static final int BIN=16;
    /** The most depth and the most fall a cell is credited with. A RISER in this game's staircase river is where both
     *  are singular: its depth is the depth of the POOL above it, and its fall is a whole block over a few blocks of
     *  tread. Uncapped, measured on R396's study reach, a one-block ledge out of a five-block pool summed to more power
     *  than the entire boulder rapid below it (21 against 10), and every reach on the river roared. The depth cap is the
     *  stream stage's own, the one its Manning speed is worked out with; the fall cap is a steep boulder rapid. */
    public static final double CARRY=1.8,STEEPEST=.08;
    /** Below this much power there is no rapid, only a river. */
    public static final double POWER_FLOOR=.05;
    /** Blocks of hearing per unit of power, and the power that plays at full volume. Measured on the study reach, where
     *  its riffle reads about 4, its boulder rapid and the lip of its drop about 8.4 and the water below the drop about
     *  9: those put the rapid at about ninety blocks and the riffle at about forty, with the riffle a third as loud. */
    public static final double HEAR=10.5,FULL=8.5;
    /** The power below which a reach is a riffle, and a run, and above which it roars. The riffle reach reads 4.1 and
     *  the pool beside it 2.4; the foot of the rapid and the water above the lip read 5.8 and 6.0 and are running
     *  water; the rapid itself, the lip and the broken water below it read 6.7 to 9. */
    public static final double RIFFLE_BELOW=5,RUN_BELOW=6.5;
    /** Past this far, and this share of its own hearing radius, the distant voice. */
    public static final double FAR=30,FAR_SHARE=.40;
    /** The shortest and longest a rapid may be heard from, in blocks. */
    public static final double LEAST_HEARD=12,MOST_HEARD=102;

    /** The rapid a listener at (px, pz) hears, summing a box of {@code reach} blocks on a {@code stride}; null where
     *  there is none. Distances are taken in the horizontal, which is what decides which reach dominates. */
    public static RapidVoice of(SurfField field,double px,double pz,int reach,int stride) {
        return of(field,px,pz,reach,stride,LiveScale.ONE);
    }

    /** RL-3. How much bigger or smaller than its authored size the river is right now, at a block: the flow field's
     *  scale (a storm-swollen run is above 1, a drought below). Each cell's broken discharge is multiplied by its scale
     *  to the {@link #LIVE_POWER}, so a river twice its size carries about 1.68 times the power and a run crosses into
     *  a roar. */
    @FunctionalInterface public interface LiveScale {
        double at(int x,int z);
        /** The authored river: the scale is one everywhere. */
        LiveScale ONE=(x,z)->1;
        /** The field's own per-bin live scale, as the client refreshes it each tick. */
        static LiveScale of(SurfField field) {return field::liveAt;}
        /** RS-6. The live river's own speed against the field's: at a cell with a flow sample (u, blocks a tick) the
         *  scale is {@code clamp(20 u / max(1, field speed), 0.5, 3)}, so a torrent running twice the field's speed
         *  sounds {@code 2^LIVE_POWER} (1.68) times the power. A ratio within {@link #SNAP} of one is exactly one (the
         *  sample's float against the field's float), which keeps the result bit-identical to {@link #ONE} when the
         *  two agree. Where there is no sample, or the field holds no water there, the field's own live scale. */
        static LiveScale ofSpeed(SurfField field,RapidSprayModel.FlowSampler sampler) {
            return (x,z)->{
                RiverFlowSample s=sampler.at(x,z);
                if(s==null||!field.holds(x,z)) return field.liveAt(x,z);
                double u=s.speed();
                if(!(u>=0)||Double.isInfinite(u)) return field.liveAt(x,z);
                double ratio=20*u/Math.max(1,field.speed[field.index(x,z)]);
                if(Math.abs(ratio-1)<SNAP) return 1;
                return Math.clamp(ratio,SCALE_MIN,SCALE_MAX);
            };
        }
        /** The lowest and highest scale {@link #ofSpeed} gives, and the float noise it treats as agreement. */
        double SCALE_MIN=.5,SCALE_MAX=3,SNAP=1e-6;
    }
    /** The exponent of the live scale in a cell's broken discharge (C21). */
    public static final double LIVE_POWER=.75;

    /** As {@link #of(SurfField,double,double,int,int)}, with the live scale applied to every cell's broken discharge.
     *  With {@link LiveScale#ONE}, or any scale of exactly 1, the result is bit-identical to the old call. */
    public static RapidVoice of(SurfField field,double px,double pz,int reach,int stride,LiveScale live) {
        int bins=(2*reach)/BIN+1,n=bins*bins;
        // Per bin: the DISCHARGE of its broken water (broken x depth x speed, summed) with its position and speed, and
        // the SLOPE of all its water, broken or not (fall summed, and a count of wet samples).
        double[] flow=new double[n],sx=new double[n],sy=new double[n],sz=new double[n],ss=new double[n],slope=new double[n];
        int[] wet=new int[n],white=new int[n];
        int ox=(int)Math.floor(px)-reach,oz=(int)Math.floor(pz)-reach;
        boolean any=false;
        for(int dz=0;dz<=2*reach;dz+=stride) for(int dx=0;dx<=2*reach;dx+=stride) {
            int x=ox+dx,z=oz+dz;
            if(!field.holds(x,z)) continue;
            int i=field.index(x,z);
            if((field.flags[i]&SurfField.UNLOADED)!=0||!field.water(i)) continue;
            int b=(dz/BIN)*bins+dx/BIN;
            wet[b]++;
            slope[b]+=Math.min(STEEPEST,field.fall[i]);
            float broken=field.broken[i];
            if(broken<=.04F) continue;
            double q=broken*Math.min(CARRY,field.depth[i])*field.speed[i];
            if(!(q>0)) continue;
            double scale=live.at(x,z);
            if(scale!=1) {q*=Math.pow(scale,LIVE_POWER);if(!(q>0)) continue;}
            white[b]++;
            flow[b]+=q;
            sx[b]+=q*(x+.5);sz[b]+=q*(z+.5);
            sy[b]+=q*(Float.isNaN(field.surface[i])?field.ground[i]:field.surface[i]);
            ss[b]+=q*field.speed[i];
            any=true;
        }
        if(!any) return null;
        // The source an ear would pick out: of every bin's NEIGHBOURHOOD (the bin and its eight), the one with the most
        // power over the square of its distance -- intensity, which is what arrives. The neighbourhood and not the bin,
        // because a boulder rapid is fifty blocks long and lies across three bins while a one-block ledge sits in one.
        //
        // And the power is that neighbourhood's broken DISCHARGE times its MEAN SLOPE over all its water. Not each
        // broken cell's own fall: broken water is by its nature where the local fall is steep -- at a riser, over a
        // cobble -- so crediting each broken cell with its own fall made a riffle's broken water as steep as a rapid's,
        // and on R396's study reach the riffle measured 7 against the boulder rapid's 9. What makes a riffle a riffle is
        // that the REACH is gentle, and the mean over all its water is what says so.
        double best=0,p=0,x=0,y=0,z=0,f=0,s=0,br=0;
        for(int bz=0;bz<bins;bz++) for(int bx=0;bx<bins;bx++) {
            if(flow[bz*bins+bx]<=0) continue;
            double wq=0,wx=0,wy=0,wz=0,ws=0,wf=0;int ww=0,wb=0;
            for(int j=Math.max(0,bz-1);j<=Math.min(bins-1,bz+1);j++) for(int i=Math.max(0,bx-1);i<=Math.min(bins-1,bx+1);i++) {
                int b=j*bins+i;
                wq+=flow[b];wx+=sx[b];wy+=sy[b];wz+=sz[b];ws+=ss[b];wf+=slope[b];ww+=wet[b];wb+=white[b];
            }
            double meanSlope=wf/Math.max(1,ww),wp=wq*meanSlope;
            double cx=wx/wq,cz=wz/wq;
            // Held off zero, so standing in a rapid does not make it infinitely loud.
            double heard=wp/Math.max(16,(cx-px)*(cx-px)+(cz-pz)*(cz-pz));
            if(heard<=best) continue;
            best=heard;p=wp;x=wx/wq;y=wy/wq;z=wz/wq;f=meanSlope;s=ws/wq;br=wb/(double)Math.max(1,ww);
        }
        if(p<=POWER_FLOOR) return null;
        return new RapidVoice(p,x,y,z,f,s,br);
    }

    /** How far this rapid can be heard, in blocks. */
    public double hear() {return Math.clamp(HEAR*power,LEAST_HEARD,MOST_HEARD);}
    /** Whether a listener this far off hears only what is left after the air has taken the top of the band. */
    public boolean far(double distance) {return distance>FAR&&distance>hear()*FAR_SHARE;}

    /** The authored loop a listener this far off hears, or null past hearing. Near, R396's own three -- "a riffle
     *  whispers, a rapid roars" with the run between -- divided by POWER. A first version divided them by how broken
     *  the water was, and the power weighting pulled every reach's average up to its broken cells, so a riffle whose
     *  head was a white ledge read as a run; the energy the reach is putting into the air is the one number that says
     *  which of the three it is. */
    public String sound(double distance) {
        if(distance>hear()) return null;
        if(far(distance)) return "water.rapid.distant";
        return power<RIFFLE_BELOW?"water.rapid.riffle":power<RUN_BELOW?"water.rapid.run":"water.rapid.roar";
    }
    /** Volume at this distance, before the game's own falloff: power to the one and a half against {@link #FULL}, faded
     *  out over the outer two thirds of the hearing radius. */
    public float volume(double distance) {
        double h=hear();
        if(distance>=h) return 0;
        double t=distance<=h*.3?1:1-(distance-h*.3)/(h*.7);
        return (float)(Math.clamp(Math.pow(power/FULL,1.5),.05,1.1)*t*t*(3-2*t));
    }
    /** A bigger reach speaks lower -- more of its noise is the slow roar of heavy water -- and the distant voice lower
     *  again, because that is the part of it that got here. */
    public float pitch(double distance) {
        return (float)Math.clamp(1.18-.045*power-(far(distance)?.10:0),.70,1.15);
    }

    /** How near the listener the voice is PLACED, in blocks. The game's own falloff for a positioned sound is linear to
     *  sixteen blocks at a volume of one, so a voice placed at a rapid ninety blocks away is simply silent, whatever it
     *  is asked for -- and "heard before it is seen" would be a number nobody hears. So a rapid further off than this is
     *  voiced from this far along the line to it: the direction is the rapid's, the loudness is {@link #volume}'s. */
    public static final double PLACE=6;
    /** Where to put the voice for a listener at (px, py, pz): at the rapid if it is close, else {@link #PLACE} blocks
     *  toward it. */
    public double[] placed(double px,double py,double pz) {
        double dx=x-px,dy=y-py,dz=z-pz,d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(d<=PLACE) return new double[]{x,y,z};
        double k=PLACE/d;
        return new double[]{px+dx*k,py+dy*k,pz+dz*k};
    }
}
