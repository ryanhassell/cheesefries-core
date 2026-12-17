package org.realisticworldgen.planet;

/** RIVER-GOLD 6.2, 6.4, 6.6, 6.7 and the prefilter bound of 6.8: where a river drops its gold, as a pure function of the model.
 *
 *  <p>The flat lottery of the old placer becomes a richness field per column,
 *  {@code R = P * S * G * Gr * C}: P the strength of the source drainage ({@link Deposits#placer}), S the strongest TRAP the
 *  column is in (inside of a bend, behind a boulder, the pool below a fall, the run-out below a rapid, a braid bar, rapid gravel,
 *  a riffle tail; {@link PlacerTraps}), damped on a cut bank; G a competence window on the reach's gradient; Gr a coarse lag; C
 *  the boost below a junction that brings gold in ({@link Confluences}). Mud and clay take the slack-water variant
 *  {@code R_fine}. Sinuous black-sand streaks mark the richest bar heads. The chance of a gilded block at a depth is then
 *  {@link #chance}, its loot table {@link #tier}.
 *
 *  <p>Nothing here reads a chunk, a block or the ocean current of a sample, and nothing here uses a transcendental function (only
 *  arithmetic, {@code sqrt}, clamps and {@link Noise}), so the rule is bit-reproducible on any JVM
 *  ({@code PlacerGoldTests.noTranscendentalMath}). Nothing reads this class yet: no world changes (RG-7). */
public final class PlacerGold {
    private PlacerGold() {}

    // ------------------------------------------------------------------------------------------ constants (RG-8 sets four)

    /** The least source strength that counts as a gold river (as the old placer's gate). */
    public static final double P_MIN=.04;
    /** The chance's base, the inside-of-bend ramp, the streak band and the streak floor, set ONCE by RG-8's census on SMALL 847
     *  (docs/river-gold-previews/rg8/census.txt, all 9,074 gold-river chunks): BEND_FULL is the measured 80th percentile of -bend over
     *  inside-of-bend channel columns (.53); BASE .40 puts D1 at a median of 2 and D2 at a p90 near 17; STREAK_BAND .035 keeps D6 under
     *  its 10 % ceiling (.045 measured 10.3 %); SS_MIN stays .35 because D10 (at least 5 streak bends) already holds there. */
    public static final double BASE=.40,BEND_FULL=.53,STREAK_BAND=.035,SS_MIN=.35;
    /** The ceiling on the chance of any one block. */
    public static final double CAP=.60;
    /** The floor a straight, trapless reach keeps. */
    public static final double STRAIGHT_FLOOR=.12;
    /** Trap weights (6.4). */
    public static final double W_BAR=1.00,W_LEE=.90,W_PLUNGE=.85,W_RUNOUT=.80,W_BRAID=.70,W_RAPID=.55,W_RIFFLE=.45;
    /** Chance by depth below the bed top, d = 0..3 (the visible top first). */
    private static final double[] DEPTH={1.00,.55,.35,.35};
    /** The lag on bedrock: a block resting on a solid non-host. */
    public static final double LAG=1.6;
    /** A distal host (flour only far down the river) is cut by this. */
    public static final double DISTAL_CUT=.6;
    /** Fining classes by cells from the source (6.2): PROXIMAL up to the first, DISTAL from the second. */
    public static final int PROXIMAL_MAX=6,DISTAL_MIN=25;
    /** Salts of the position hashes. */
    public static final long SALT_LOTTERY=0x601D5A17L,SALT_POCKET=0x90C4E7L,SALT_CLUSTER=0x601D5EEDL,SALT_STREAK=0xB1AC5A4DL;

    /** The strongest trap at a column. */
    public enum Trap {BAR,LEE,PLUNGE,RUNOUT,BRAID,RAPID,RIFFLE,STRAIGHT}
    /** How far down a gold river a cell is (6.2). */
    public enum Fining {PROXIMAL,MEDIAL,DISTAL}

    // ------------------------------------------------------------------------------------------ helpers

    /** {@code smooth(clamp((v - a) / (b - a), 0, 1))}. */
    public static double up(double v,double a,double b) {return Noise.smooth(Noise.clamp((v-a)/(b-a),0,1));}
    /** Rises over a..b, falls over c..d. */
    public static double band(double v,double a,double b,double c,double d) {return up(v,a,b)*(1-up(v,c,d));}
    /** The position hash of a block, 0..1 (6.1). */
    public static double u(long seed,long salt,int x,int y,int z) {
        return Noise.unit(Noise.mix(seed^salt^x*0x9E3779B97F4A7C15L^y*0x632BE59BD9B4E019L^z*0x85157AF5D66D8415L));
    }
    /** The fining class of a reach byte. */
    public static Fining fining(int reach) {return reach<=PROXIMAL_MAX?Fining.PROXIMAL:reach>=DISTAL_MIN?Fining.DISTAL:Fining.MEDIAL;}
    /** The depth weight D[d], d = 0..3. */
    public static double depthWeight(int depth) {return DEPTH[depth];}

    // ------------------------------------------------------------------------------------------ the model's inputs

    /** What the rule reads, so tests and the pass can drive it without a planet (6.8). Production: {@link #of}. */
    public interface Inputs {
        long seed();
        int seaLevel();
        /** The coarse cell of a block column. */
        int cell(int x,int z);
        /** Gold placer strength of a cell, 0..1. */
        double gold(int cell);
        /** Cells downstream of the source that set the cell's gold strength, 0..47. */
        int reach(int cell);
        double diamond(int cell);
        PlanetModel.Sample column(int x,int z);
        PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s);
        /** The junction boost of a cell, 0..1. */
        double confluence(int cell);
        /** Whether the column is a BOULDER cover of a rapid (RiverRapidBeds): the bed there is rock, never gilded (6.6). */
        default boolean boulder(int x,int z,PlanetModel.Sample s) {return false;}

        static Inputs of(PlanetModel model) {
            var deposits=Deposits.of(model);var traps=PlacerTraps.of(model);var confluences=Confluences.of(model);
            return new Inputs() {
                @Override public long seed() {return model.seed;}
                @Override public int seaLevel() {return model.config.seaLevel();}
                @Override public int cell(int x,int z) {return model.grid.cellAt(x,z);}
                @Override public double gold(int cell) {return deposits.placer(Deposits.Ore.GOLD,cell);}
                @Override public int reach(int cell) {return deposits.placerReach(Deposits.Ore.GOLD,cell);}
                @Override public double diamond(int cell) {return deposits.placer(Deposits.Ore.DIAMOND,cell);}
                @Override public PlanetModel.Sample column(int x,int z) {return model.column(x,z);}
                @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s) {return traps.at(x,z,s);}
                @Override public double confluence(int cell) {return confluences.junction(cell);}
                @Override public boolean boulder(int x,int z,PlanetModel.Sample s) {
                    return RiverRapidBeds.at(model,x,z,s).kind()==RiverRapidBeds.Kind.BOULDER;
                }
            };
        }
    }

    /** The river's own water at a column (6.8 step 3): within the bar band, over the sea, never a lake or the sea. Gold under river
     *  ice is fine (the margin test without its inner bound and without the freezing refusal). */
    public static boolean wet(int seaLevel,PlanetModel.Sample s) {
        if(s.channelDistance()>1.30) return false;
        if(!(s.riverWater()>seaLevel+1)) return false;
        return !Double.isFinite(s.water())||Math.abs(s.water()-s.riverWater())<.5;
    }
    public static boolean wet(PlanetModel m,PlanetModel.Sample s) {return wet(m.config.seaLevel(),s);}

    // ------------------------------------------------------------------------------------------ the richness field

    /** Everything the rule says about one wet column of a gold river (the pan seam answers with this, 5.5). Read-only data, never a
     *  roll. {@code k} is the paystreak cluster factor K, {@code ss} the streak strength, {@code n2} the streak field. */
    public record Reading(double gold,int reach,Fining fining,PlacerTraps.Site site,Trap trap,double junction,double competence,
                          double lag,double rCoarse,double rSand,double rFine,double ss,double k,double n2) {
        /** The richness for a host class: sand takes R_sand, mud and clay R_fine, everything else (and black sand) R_coarse. */
        public double richness(PlacerHost host) {
            return switch(host) {case SAND->rSand;case FINE->rFine;case COARSE,BLACK_SAND->rCoarse;};
        }
    }

    /** The competence window on gradient (6.4): lean in dead slack water, best between slack and steep, lean again in a torrent. */
    public static double competence(double gradient) {
        return .35+.65*up(gradient,.0008,.003)*(1-.6*up(gradient,.025,.06));
    }
    /** A coarse lag holds gold. */
    public static double lag(double grain) {return .60+.40*up(grain,.20,.70);}
    /** Paystreak clusters (the K of 6.4): 7-block patches of a value field, .35 to 1.65. */
    public static double k(long seed,int x,int z) {
        return .35+1.30*up(.5+.5*Noise.value(seed^SALT_CLUSTER,x/7.0,0,z/7.0),.45,.80);
    }
    /** The streak field N2 of 6.6, 0..1. */
    public static double n2(long seed,int x,int z) {
        return .5+.5*Noise.value(seed^SALT_STREAK,x/14.0,0,z/14.0);
    }

    private static final Trap[] KINDS={Trap.BAR,Trap.LEE,Trap.PLUNGE,Trap.RUNOUT,Trap.BRAID,Trap.RAPID,Trap.RIFFLE};
    private static double[] weighted(PlacerTraps.Site t) {
        return new double[]{W_BAR*t.bar(),W_LEE*t.lee(),W_PLUNGE*t.plunge(),W_RUNOUT*t.runout(),W_BRAID*t.braid(),W_RAPID*t.rapidGravel(),W_RIFFLE*t.riffleTail()};
    }

    /** The richness of a wet column from the cell's gold {@code p}, its reach byte, the site, the junction boost and the seed (6.4, 6.6). */
    public static Reading read(long seed,int x,int z,double p,int reach,PlacerTraps.Site t,double junction) {
        var w=weighted(t);
        double best=STRAIGHT_FLOOR;Trap kind=Trap.STRAIGHT;
        for(int i=0;i<w.length;i++) if(w[i]>best) {best=w[i];kind=KINDS[i];}
        double sc=best*(1-.6*up(t.bend(),.15,.50));       // cut-bank damping: the outside of a bend keeps no gold
        double sf=Math.max(.60*Noise.clamp(t.shelter()/.6,0,1)*t.slack(),.30*sc);   // flour settles in slack, sheltered water
        double g=competence(t.gradient()),gr=lag(t.grain()),c=1+.5*junction;
        double rc=Noise.clamp(p*sc*g*gr*c,0,1);
        double rf=Noise.clamp(p*sf*c,0,1);
        double ss=p*Math.max(Math.max(t.bar(),t.braid()),Math.max(t.runout(),t.lee()))*g;
        return new Reading(p,reach,fining(reach),t,kind,junction,g,gr,rc,rc,rf,ss,k(seed,x,z),n2(seed,x,z));
    }

    /** The reading at a wet column, or null where the cell holds no gold, the column is not the river's own water, or no channel governs it. */
    public static Reading evaluate(Inputs in,int x,int z,PlanetModel.Sample s) {
        int cell=in.cell(x,z);double p=in.gold(cell);
        if(p<P_MIN||!wet(in.seaLevel(),s)) return null;
        var t=in.traps(x,z,s);
        if(t==null) return null;
        return read(in.seed(),x,z,p,in.reach(cell),t,in.confluence(cell));
    }

    /** THE PAN SEAM (5.5): what the model says about any water column. NEVER a free roll: a pan's yield must come from consuming a
     *  block, which is the caller's contract. Null away from a river's own water. */
    public static Reading at(PlanetModel model,int x,int z) {
        var in=Inputs.of(model);
        return evaluate(in,x,z,in.column(x,z));
    }

    // ------------------------------------------------------------------------------------------ streaks

    /** Whether a column of streak strength {@code ss} and field value {@code n2} is a black-sand streak (6.6): the isoline band of N2,
     *  wider in richer water. Needs {@code Ss >= SS_MIN}. */
    public static boolean streak(double ss,double n2) {
        if(ss<SS_MIN) return false;
        return Math.abs(n2-.5)<STREAK_BAND+.05*(ss-SS_MIN)/(1-SS_MIN);
    }
    public static boolean streak(Reading r) {return streak(r.ss(),r.n2());}
    /** Whether a streak is still possible at a cell of gold {@code p} with this N2 (the prefilter's exact exclusion, 6.8 step 5):
     *  none when {@code P < SS_MIN} (because {@code Ss <= P}) or when N2 is outside the widest band. */
    public static boolean streakPossible(double p,double n2) {
        return p>=SS_MIN&&Math.abs(n2-.5)<STREAK_BAND+.05;
    }
    /** Streaks take the second layer too in the richest water. */
    public static boolean streakSecondLayer(double ss) {return ss>=.60;}

    // ------------------------------------------------------------------------------------------ the chance

    /** The host-class multiplier H (6.6). */
    public static double hostFactor(PlacerHost host) {
        return switch(host) {case COARSE->1.0;case SAND->.8;case FINE->.6;case BLACK_SAND->1.5;};
    }
    /** The distal cut F: .6 for a DISTAL non-fine host, else 1. */
    public static double distalFactor(Fining fining,PlacerHost host) {
        return fining==Fining.DISTAL&&host!=PlacerHost.FINE?DISTAL_CUT:1;
    }
    /** The lag factor L: 1.6 when the block below is a solid non-host (rock, or clay under sand or gravel), else 1. */
    public static double lagFactor(boolean belowSolidNonHost) {return belowSolidNonHost?LAG:1;}

    /** {@code min(CAP, BASE * R * K * D[d] * L * H * F)} for depth {@code d} 0..3 (6.6). */
    public static double chance(double r,double k,int depth,double lagFactor,PlacerHost host,Fining fining) {
        return Math.min(CAP,BASE*r*k*DEPTH[depth]*lagFactor*hostFactor(host)*distalFactor(fining,host));
    }
    public static double chance(Reading r,int depth,boolean belowSolidNonHost,PlacerHost host) {
        return chance(r.richness(host),r.k(),depth,lagFactor(belowSolidNonHost),host,r.fining());
    }

    /** The exact UPPER BOUND of {@link #chance} that needs no trap call (6.8 step 5): every R is at most {@code min(1, 1.5 P)}
     *  (S, G, Gr and S_fine/.6 are at most 1 and C at most 1.5), and H is raised to black sand's 1.5 at d = 0 and 1 when a streak may
     *  still turn the block into black sand. {@code k} is the exact K of the column. */
    public static double pmax(double p,double k,int depth,double lagFactor,PlacerHost host,Fining fining,boolean streakPossible) {
        double h=hostFactor(host);
        if(streakPossible&&depth<=1) h=Math.max(h,hostFactor(PlacerHost.BLACK_SAND));
        return Math.min(CAP,BASE*Math.min(1,1.5*p)*k*DEPTH[depth]*lagFactor*h*distalFactor(fining,host));
    }

    // ------------------------------------------------------------------------------------------ tier (first match wins)

    /** The loot tier of a gilded block (6.7). {@code pocketRoll} is {@code u(seed, SALT_POCKET, x, y, z)}. */
    public static PlacerTier tier(PlacerHost host,Fining fining,Trap trap,double rCoarse,double rSand,double k,double pocketRoll) {
        if(host==PlacerHost.FINE) return PlacerTier.LEAN;
        if(host==PlacerHost.BLACK_SAND) return PlacerTier.BLACK_SAND;
        if(fining==Fining.DISTAL) return PlacerTier.LEAN;
        if(host==PlacerHost.COARSE) {
            boolean trapped=trap==Trap.LEE||trap==Trap.PLUNGE||trap==Trap.RUNOUT||trap==Trap.RAPID;
            if(fining==Fining.PROXIMAL&&trapped&&rCoarse*k>=.55&&pocketRoll<.25) return PlacerTier.POCKET;
            if(rCoarse>=.15) return PlacerTier.PAYSTREAK;
        } else if(rSand>=.45) return PlacerTier.PAYSTREAK;
        return PlacerTier.LEAN;
    }
    public static PlacerTier tier(Reading r,PlacerHost host,double pocketRoll) {
        return tier(host,r.fining(),r.trap(),r.rCoarse(),r.rSand(),r.k(),pocketRoll);
    }
}
