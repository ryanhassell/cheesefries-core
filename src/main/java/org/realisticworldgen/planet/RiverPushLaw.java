package org.realisticworldgen.planet;

/**
 * The river push law (design 3.3.1), pure: drag RELATIVE to the water, tuned so that the entity's POSITION (its per-tick
 * displacement) settles on the water velocity instead of its velocity doing so.
 *
 * <p>Vanilla runs one tick as: push ({@code baseTick}), a pre-move factor {@code a}, the entity's own propulsion
 * ({@code moveRelative}, size {@code eA}), {@code move} by the velocity, then a post-move factor {@code b}. So the
 * displacement is {@code D = a (v + dv) + eA} and the next velocity is {@code v' = b D}. With
 * {@code dv = c (1 - a b) / a} (kappa 0) the steady displacement is {@code D = c + eA / (1 - a b)}: a passive body drifts
 * at exactly {@code c}, a swimmer moves at the river's speed plus exactly their own lake speed, and {@code c = 0} adds
 * exactly nothing, so calm water is vanilla.</p>
 *
 * <p>Every constant below was read out of the 26.3 bytecode (javap, RL-14a) and is pinned against it by
 * {@code RiverMixinTargetTests}: {@code LivingEntity.travelInWater} (sprint 0.9, {@code getWaterSlowDown} 0.8,
 * propulsion 0.02, efficiency target 0.546, Dolphin's Grace 0.96), {@code ItemEntity} and {@code ExperienceOrb}
 * ({@code setUnderwaterMovement} 0.99 before {@code move}, {@code getAirDrag} 0.98 after it), {@code AbstractBoat.floatBoat}
 * (0.9 in water, applied before {@code controlBoat} and {@code move}, nothing after) and {@code AbstractFish.travel}
 * (0.9 after {@code move}). No Minecraft class is referenced here.</p>
 */
public final class RiverPushLaw {
    private RiverPushLaw() {}

    /** Entity classes the law handles (3.3.1 table); the coupling column is the seam of RL-14b, not a field here. */
    public enum Kind {
        /** Players and every other {@code LivingEntity}: post-move factor from {@code travelInWater}. */
        LIVING(1.0,0.0),
        /** {@code #minecraft:aquatic}: fish, squid, dolphins, turtles, axolotls: post-move factor 0.9 (AbstractFish). */
        AQUATIC(1.0,0.0),
        /** Item entities and experience orbs: 0.99 before the move, 0.98 after, and a kappa pull (about 1 s to reach c). */
        ITEM(ITEM_PRE,ITEM_KAPPA),
        /** A boat in water: the {@code floatBoat} drag before the move, nothing after. */
        BOAT(BOAT_PRE,0.0);

        public final double a,kappa;
        Kind(double a,double kappa) {this.a=a;this.kappa=kappa;}
    }

    /** {@code setUnderwaterMovement} of ItemEntity and ExperienceOrb: the double constant 0.9900000095367432. */
    public static final double ITEM_PRE=0.9900000095367432;
    /** {@code getAirDrag} of ItemEntity and ExperienceOrb: the float 0.98f, applied after the move. */
    public static final double ITEM_POST=0.98f;
    /** How hard an item is pulled toward the displacement it should have (about one second to reach c). */
    public static final double ITEM_KAPPA=0.04;
    /** {@code floatBoat} in IN_WATER and UNDER_FLOWING_WATER: the float 0.9f. */
    public static final double BOAT_PRE=0.9f;
    /** {@code AbstractFish.travel}: {@code scale(0.9)} after the move. */
    public static final double AQUATIC_POST=0.9;

    /** Vanilla sprint-swim and ordinary post-move drag of a {@code LivingEntity} in water (float constants). */
    public static final double SPRINT_DRAG=0.9f,WATER_SLOW_DOWN=0.8f,SWIM_ACCEL=0.02f,EFFICIENCY_DRAG=0.54600006f,DOLPHIN_DRAG=0.96f;
    /** Horizontal vanilla propulsion of a walking player (forward input is scaled by 0.98). */
    public static final double WALK_INPUT=0.98;

    /** Below this weighted authored speed (blocks per tick) vanilla runs instead of the law. */
    public static final double MIN_PUSH_SPEED=1e-4;

    /**
     * Post-move horizontal drag of a {@code LivingEntity} in water, transcribed from {@code travelInWater}:
     * {@code f = sprinting ? 0.9 : slowDown}; {@code eff = efficiency (halved off the ground)}; with {@code eff > 0},
     * {@code f += (0.546 - f) eff}; Dolphin's Grace forces 0.96.
     */
    public static double livingDrag(boolean sprinting,double slowDown,double efficiency,boolean onGround,boolean dolphinsGrace) {
        double f=sprinting?SPRINT_DRAG:slowDown;
        double eff=onGround?efficiency:efficiency*0.5f;
        if(eff>0)f+=(EFFICIENCY_DRAG-f)*eff;
        return dolphinsGrace?DOLPHIN_DRAG:f;
    }

    /** Post-move factor b of a class; {@code livingDrag} is the already computed drag of a LIVING entity. */
    public static double post(Kind kind,double livingDrag) {
        return switch(kind) {
            case LIVING->livingDrag;
            case AQUATIC->AQUATIC_POST;
            case ITEM->ITEM_POST;
            case BOAT->1.0;
        };
    }

    /** The effective water velocity along one axis: {@code sigma x modifier x c}; modifier is the lee and coupling seam (RL-14b). */
    public static double effective(double c,double sigma,double modifier) {return sigma*modifier*c;}

    /** The lee and blocked part of the modifier (3.3.3): {@code (1 - 0.8 L)(1 - B)}; RL-14b feeds it, RL-14a passes 0 and 0. */
    public static double leeModifier(double lee,boolean blocked) {return blocked?0:1-0.8*clamp01(lee);}

    /**
     * The velocity change to add this tick along one axis, {@code phi (c_eff (1 - a b)/a + kappa (c_eff - v / b))}. {@code v}
     * is the entity's velocity before the push; {@code v / b} is the displacement of the previous tick.
     */
    public static double dv(double cEff,double v,double a,double b,double kappa,double phi) {
        double drag=cEff*(1-a*b)/a;
        double pull=kappa==0?0:kappa*(cEff-v/b);
        return phi*(drag+pull);
    }

    /** Immersed fraction of the body where the push starts (about 0.27 block of a 1.8 tall player: ankle deep) and is full (0.63 block: a knee). */
    public static final double IMMERSION_LO=0.15,IMMERSION_HI=0.35;

    /**
     * {@code smoothstep(0.15, 0.35, immersedHeight / bbHeight)}: standing on the bed in ankle-deep water is hardly pushed, but a
     * body that is half in the water (a surface swimmer holding space, a jump-swimmer bobbing, a wader to the knee) gets the
     * whole push. (User, 2026-10-20: the push must not need more than one block of depth; it was {@code smoothstep(0.2, 0.7)},
     * which gave a one-block-deep body 0.65 and a bobbing body next to nothing.)
     */
    public static double immersion(double immersedHeight,double bbHeight) {
        if(!(bbHeight>0))return 1;
        return smoothstep(IMMERSION_LO,IMMERSION_HI,immersedHeight/bbHeight);
    }

    /** Knots of {@link #rapidPush}: stored effective speed to the speed a living body is carried at, blocks per tick. */
    private static final double[] PUSH_IN={0,0.055,0.085,0.13,0.19,0.30};
    private static final double[] PUSH_OUT={0,0.055,0.10,0.25,0.32,0.38};

    /**
     * The speed a LIVING body is carried at by water whose stored effective speed is {@code u}: the identity up to the RUN
     * boundary, then rising faster than the stored speed so that a rapid sweeps a player along (RAPID boundary 0.13 b/t stored
     * becomes 0.25 b/t of drift, TORRENT 0.19 becomes 0.32, the {@link RiverFlowLaw#ABS_CAP} 0.30 becomes 0.38). Piecewise linear,
     * monotone, continuous. Only the push reads it: the stored speed, the sprite class, the stroke and the aeration do not.
     */
    public static double rapidPush(double u) {
        if(!(u>0))return 0;
        if(u>=PUSH_IN[PUSH_IN.length-1])return PUSH_OUT[PUSH_OUT.length-1];
        int i=1;
        while(u>PUSH_IN[i])i++;
        double t=(u-PUSH_IN[i-1])/(PUSH_IN[i]-PUSH_IN[i-1]);
        return PUSH_OUT[i-1]+t*(PUSH_OUT[i]-PUSH_OUT[i-1]);
    }

    /** The scale (at least 1) that turns an effective water velocity of length {@code len} into its {@link #rapidPush} length. */
    public static double rapidPushScale(double len) {return len>0?rapidPush(len)/len:1;}

    public static double smoothstep(double edge0,double edge1,double x) {
        double t=clamp01((x-edge0)/(edge1-edge0));
        return t*t*(3-2*t);
    }

    /** Steady per-tick displacement of an entity that pushes with {@code dv = c (1 - a b) / a} and propels with {@code eA}. */
    public static double steadyDisplacement(double cEff,double propulsion,double a,double b) {
        return cEff+propulsion/(1-a*b);
    }

    // ------------------------------------------------------------------ RS-5: the stroke law and aerated water

    /** Effective water speed (blocks per tick) below which a swimmer's upstream effort is untouched, and where it is cut to the floor. */
    public static final double STROKE_LO=0.08,STROKE_HI=0.19;
    /** The share of upstream effort that survives in a torrent (the RAPID boundary, 0.13 b/t, keeps 0.70). */
    public static final double STROKE_FLOOR=0.30;
    /** Downward velocity added per tick in aerated water (steady sink {@code AERATION / (1 - 0.8)} = 0.03 b/t), and its speed window. */
    public static final double AERATION=0.006,AERATION_LO=0.16,AERATION_HI=0.26;

    /**
     * The share of a swimmer's own upstream effort that survives in water of effective speed {@code u = |c_eff|} (after the rule
     * strength, the boulder lee and the entity's coupling, clamped to {@link RiverFlowLaw#ABS_CAP}): 1 up to FAST, 0.70 at the
     * RAPID boundary, 0.30 from TORRENT on. Exactly 1 at or below {@link #STROKE_LO}.
     */
    public static double strokeFactor(double u) {return 1-(1-STROKE_FLOOR)*smoothstep(STROKE_LO,STROKE_HI,u);}

    /**
     * The multiplier {@code m = min(1/k - 1, ab / (1 - ab))} of the upstream term. The first bound gives the steady upstream
     * share {@code k}; the second keeps the per-tick iteration factor {@code ab - m (1 - ab)} out of the negative (an
     * oscillating step) for every drag, at the cost that a very light drag keeps {@code max(k, 1 - ab)}.
     */
    public static double strokeGain(double a,double b,double k) {
        if(!(k<1))return 0;
        double ab=a*b;
        return Math.min(1/k-1,ab/(1-ab));
    }

    /** The factor by which the relative upstream displacement shrinks each tick with the stroke on; always in [0, 1). */
    public static double strokeIteration(double a,double b,double k) {
        double ab=a*b;
        return ab-strokeGain(a,b,k)*(1-ab);
    }

    /**
     * The velocity change along the flow unit (positive downstream) that cuts upstream effort: {@code rPar} is the previous tick's
     * displacement relative to the water along the flow ({@code v / b - c_eff}, dotted with the flow unit). Zero when the body is
     * not moving upstream relative to the water or when {@code k} is 1, so cross-stream and downstream effort are never touched.
     * Steady state: {@code D - c = k' eA / (1 - ab)}, {@code k' = max(k, 1 - ab)}.
     */
    public static double strokeDv(double rPar,double a,double b,double k,double phi) {
        if(!(rPar<0)||!(k<1))return 0;
        return phi*strokeGain(a,b,k)*(1-a*b)/a*(-rPar);
    }

    /** The vertical velocity change (negative) of aerated water at effective speed {@code u}: a pull that fades in over [0.16, 0.26]. */
    public static double aerationDv(double u,double phi) {return -AERATION*smoothstep(AERATION_LO,AERATION_HI,u)*phi;}

    /** The scale (at most 1) that brings an effective water velocity to a length of {@link RiverFlowLaw#ABS_CAP}. */
    public static double capScale(double x,double z) {
        double len=Math.hypot(x,z);
        return len>RiverFlowLaw.ABS_CAP?RiverFlowLaw.ABS_CAP/len:1;
    }

    /** One tick's velocity change: {@code push} is the length of the plain push part (what the entity state records). */
    public record Step(double dx,double dy,double dz,double push) {}

    /**
     * The whole velocity change of one tick for one body in river water: the displacement-true push of {@link #dv}, and, when
     * {@code danger} is on, the upstream stroke (LIVING and BOAT) and the aeration sink (LIVING). {@code cx, cz} is the
     * EFFECTIVE water velocity (already scaled by strength, lee and coupling and capped, see {@link #capScale});
     * {@code vx, vz} the velocity before the push. With {@code danger} off, or for AQUATIC and ITEM, this is {@link #dv} exactly.
     */
    public static Step step(Kind kind,double cx,double cz,double vx,double vz,double a,double b,double phi,boolean danger) {
        return step(kind,cx,cz,vx,vz,a,b,phi,danger,Math.hypot(cx,cz));
    }

    /**
     * {@link #step(Kind,double,double,double,double,double,double,double,boolean)} where the water carries the body at
     * {@code (cx, cz)} (a {@link #rapidPush} velocity for a player) but the stroke and the aeration windows read the stored
     * effective speed {@code strokeU}, so a harder carry does not also cut the swimmer's effort harder.
     */
    public static Step step(Kind kind,double cx,double cz,double vx,double vz,double a,double b,double phi,boolean danger,double strokeU) {
        double dx=dv(cx,vx,a,b,kind.kappa,phi),dz=dv(cz,vz,a,b,kind.kappa,phi);
        double push=Math.hypot(dx,dz),dy=0;
        if(danger&&(kind==Kind.LIVING||kind==Kind.BOAT)) {
            double u=strokeU;
            double uc=Math.hypot(cx,cz);
            if(u>0&&uc>0) {
                double k=strokeFactor(u);
                if(k<1) {
                    double ux=cx/uc,uz=cz/uc;
                    double rPar=(vx/b-cx)*ux+(vz/b-cz)*uz;
                    double s=strokeDv(rPar,a,b,k,phi);
                    dx+=s*ux;dz+=s*uz;
                }
                if(kind==Kind.LIVING)dy=aerationDv(u,phi);
            }
        }
        return new Step(dx,dy,dz,push);
    }

    private static double clamp01(double v) {return v>0?Math.min(1,v):0;}
}
